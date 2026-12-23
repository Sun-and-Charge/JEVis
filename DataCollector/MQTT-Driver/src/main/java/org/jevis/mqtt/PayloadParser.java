/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MQTT-Driver.
 * <p>
 * MQTT-Driver is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * MQTT-Driver is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MQTT-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MQTT-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Reads the values of a message for a channel (formats PLAIN, JSON and SPARKPLUG_B).
 */
public final class PayloadParser {

    private PayloadParser() {
    }

    static final ObjectMapper MAPPER = new ObjectMapper();

    /** a message that can not be read for the channel; the message has no secrets */
    public static final class PayloadException extends Exception {
        public PayloadException(String message) {
            super(message);
        }
    }

    /**
     * The values of the message for the channel: usually one, several for Sparkplug payloads with historical values
     * of the metric, none if the message has nothing for the channel (Sparkplug payload without the metric, null
     * value, retained message without its own time stamp).
     */
    public static List<ParsedValue> parse(MqttMessage message, ChannelSettings channel, DateTimeZone zone) throws PayloadException {
        DateTime received = new DateTime(message.receivedMillis, zone);
        switch (channel.format) {
            case JSON:
                return json(message, channel, zone, received);
            case SPARKPLUG_B:
                return sparkplug(message, channel, zone, received);
            default:
                if (message.retained) return Collections.emptyList();
                String text = new String(message.payload, StandardCharsets.UTF_8).trim();
                if (text.isEmpty()) return Collections.emptyList();
                return Collections.singletonList(new ParsedValue(received, convert(text, channel), true));
        }
    }

    // ---------------------------------------------------------------- JSON

    private static List<ParsedValue> json(MqttMessage message, ChannelSettings channel, DateTimeZone zone, DateTime received) throws PayloadException {
        if (message.payload.length == 0 || new String(message.payload, StandardCharsets.UTF_8).trim().isEmpty()) {
            return Collections.emptyList();
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(message.payload);
        } catch (IOException e) {
            throw new PayloadException("not JSON");
        }
        if (root == null || root.isMissingNode()) throw new PayloadException("not JSON");
        DateTime timestamp = received;
        if (channel.timestampPath != null) {
            JsonNode ts = JsonPath.resolve(root, channel.timestampPath);
            if (ts == null || ts.isNull() || ts.isMissingNode()) {
                throw new PayloadException("timestamp path '" + channel.timestampPath + "' not found");
            }
            try {
                timestamp = ts.isNumber() ? new DateTime(Timestamps.epochMillis(ts.asDouble()), zone) : Timestamps.parse(ts.asText(), zone);
            } catch (IllegalArgumentException e) {
                throw new PayloadException(e.getMessage());
            }
        } else if (message.retained) {
            return Collections.emptyList();
        }
        JsonNode node = JsonPath.resolve(root, channel.valuePath);
        if (node == null || node.isMissingNode()) {
            throw new PayloadException("value path '" + (channel.valuePath != null ? channel.valuePath : "") + "' not found");
        }
        if (node.isNull()) return Collections.emptyList();
        Object value;
        if (node.isNumber()) value = convert(node.asDouble(), channel);
        else if (node.isBoolean()) value = convert(node.asBoolean(), channel);
        else if (node.isTextual()) value = convert(node.asText(), channel);
        else throw new PayloadException("value path '" + (channel.valuePath != null ? channel.valuePath : "") + "' is not a single value");
        return Collections.singletonList(new ParsedValue(timestamp, value, channel.timestampPath == null));
    }

    // ---------------------------------------------------------------- Sparkplug B

    private static List<ParsedValue> sparkplug(MqttMessage message, ChannelSettings channel, DateTimeZone zone, DateTime received) throws PayloadException {
        Sparkplug.Payload payload;
        try {
            payload = Sparkplug.decode(message.payload);
        } catch (IOException e) {
            throw new PayloadException(e.getMessage() != null && e.getMessage().startsWith("compressed")
                    ? e.getMessage() : "not a Sparkplug B payload");
        }
        Map<Long, String> aliases = new HashMap<>(message.aliases);
        Sparkplug.Topic topic = Sparkplug.topic(message.topic);
        /* commands (NCMD/DCMD) and states are not measured values */
        if (topic != null && !topic.isBirth() && !topic.isData()) return Collections.emptyList();
        if (topic != null && topic.isBirth()) aliases.putAll(Sparkplug.aliases(payload));
        List<ParsedValue> values = new ArrayList<>();
        boolean unresolved = false;
        for (Sparkplug.Metric metric : payload.metrics) {
            String name = Sparkplug.name(metric, aliases);
            if (name == null && metric.alias != null) unresolved = true;
            if (!channel.metric.equals(name)) continue;
            if (metric.isNull) continue;
            if (metric.unsupported) throw new PayloadException("metric '" + channel.metric + "' has the unsupported data type " + metric.datatype);
            if (metric.value == null) continue;
            Long millis = metric.timestamp != null ? metric.timestamp : payload.timestamp;
            if (millis == null && message.retained) continue;
            DateTime timestamp = millis != null ? new DateTime(millis, zone) : received;
            boolean atReceiveTime = millis == null;
            Object value;
            if (metric.value instanceof Double) value = convert((Double) metric.value, channel);
            else if (metric.value instanceof Boolean) value = convert((Boolean) metric.value, channel);
            else value = convert(String.valueOf(metric.value), channel);
            values.add(new ParsedValue(timestamp, value, atReceiveTime));
        }
        if (values.isEmpty() && unresolved) {
            /* after a restart the aliases are unknown until the device sends its next birth message */
            throw new PayloadException("metrics sent only with an alias, waiting for the birth message (NBIRTH/DBIRTH) of the device");
        }
        return values;
    }

    // ---------------------------------------------------------------- values

    /** a number: as Double, as text for text targets */
    static Object convert(double number, ChannelSettings channel) throws PayloadException {
        if (!Double.isFinite(number)) throw new PayloadException("value " + number + " is not a finite number");
        return channel.textTarget ? numberText(number) : (Object) number;
    }

    /** a boolean: through the text mapping, else 1/0 (text targets: true/false) */
    static Object convert(boolean value, ChannelSettings channel) throws PayloadException {
        String mapped = channel.textMapping.map(String.valueOf(value));
        if (mapped != null) return mappedValue(String.valueOf(value), mapped, channel);
        if (channel.textTarget) return String.valueOf(value);
        return value ? 1d : 0d;
    }

    /** a text: through the text mapping, else a number, else true/false, else the text (text targets only) */
    static Object convert(String raw, ChannelSettings channel) throws PayloadException {
        String text = raw.trim();
        String mapped = channel.textMapping.map(text);
        if (mapped != null) return mappedValue(text, mapped, channel);
        Double number = number(text);
        if (number != null) return channel.textTarget ? text : (Object) number;
        if (channel.textTarget) return text;
        if (text.equalsIgnoreCase("true")) return 1d;
        if (text.equalsIgnoreCase("false")) return 0d;
        throw new PayloadException("'" + Timestamps.shorten(text) + "' is not a number" + (channel.textMapping.isEmpty() ? "" : " and not in the text mapping"));
    }

    private static Object mappedValue(String text, String mapped, ChannelSettings channel) throws PayloadException {
        if (channel.textTarget) return mapped;
        Double number = number(mapped);
        if (number == null) throw new PayloadException("'" + Timestamps.shorten(text) + "' is mapped to '" + Timestamps.shorten(mapped) + "', which is not a number");
        return number;
    }

    /** a number in the text ({@code 21.5}, {@code -3e2}, also {@code 21,5}), null if it is none */
    static Double number(String text) {
        if (text == null || text.isEmpty()) return null;
        String t = text.trim();
        if (t.matches("[+-]?\\d+,\\d+")) t = t.replace(',', '.');
        if (!t.matches("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")) return null;
        try {
            double d = Double.parseDouble(t);
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String numberText(double number) {
        BigDecimal d = BigDecimal.valueOf(number).stripTrailingZeros();
        return d.scale() < 0 ? d.setScale(0).toPlainString() : d.toPlainString();
    }
}
