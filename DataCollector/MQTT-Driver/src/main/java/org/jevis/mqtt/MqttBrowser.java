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

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * The topic browser: a short connection with a temporary client id and clean session
 * that collects the topics below a filter with the number of messages, the last payload and the numeric JSON paths or
 * Sparkplug metrics.
 */
public final class MqttBrowser {

    private MqttBrowser() {
    }

    public static final int MAX_TOPICS = 500;
    public static final int MAX_PAYLOAD_CHARS = 500;
    public static final int MAX_PATHS = 200;

    /** the broker could not be reached or refused the connection or subscription; the message has no secrets */
    public static final class BrowseException extends Exception {
        public BrowseException(String message) {
            super(message);
        }
    }

    /** a value found in a payload: a JSON path or a Sparkplug metric */
    public static final class Item {
        public final String name;
        public final Object value;
        public final String type;

        Item(String name, Object value, String type) {
            this.name = name;
            this.value = value;
            this.type = type;
        }
    }

    /** one topic seen */
    public static final class TopicInfo {
        public final String topic;
        public int count;
        public boolean retained;
        public byte[] lastPayload;

        TopicInfo(String topic) {
            this.topic = topic;
        }

        /** the payload as text: UTF-8 if valid, else hex; at most {@link #MAX_PAYLOAD_CHARS} characters */
        public String payloadText() {
            String text = utf8(lastPayload);
            if (text == null) text = HexFormat.of().formatHex(lastPayload, 0, Math.min(lastPayload.length, MAX_PAYLOAD_CHARS / 2 + 1));
            return text.length() > MAX_PAYLOAD_CHARS ? text.substring(0, MAX_PAYLOAD_CHARS) : text;
        }

        public String encoding() {
            return utf8(lastPayload) != null ? "utf8" : "hex";
        }

        public boolean truncated() {
            String text = utf8(lastPayload);
            return text != null ? text.length() > MAX_PAYLOAD_CHARS : lastPayload.length * 2 > MAX_PAYLOAD_CHARS;
        }

        /** suggested format: SPARKPLUG_B, JSON or PLAIN */
        public String format() {
            if (Sparkplug.isSparkplugTopic(topic) && sparkplug() != null) return ChannelSettings.Format.SPARKPLUG_B.name();
            return json() != null ? ChannelSettings.Format.JSON.name() : ChannelSettings.Format.PLAIN.name();
        }

        /** the payload as number (PLAIN), null if it is none */
        public Double numeric() {
            String text = utf8(lastPayload);
            return text != null ? PayloadParser.number(text.trim()) : null;
        }

        /** the numeric leaves of a JSON object or array payload */
        public List<Item> paths() {
            JsonNode root = json();
            List<Item> items = new ArrayList<>();
            if (root == null) return items;
            for (JsonPath.Leaf leaf : JsonPath.numericLeaves(root, MAX_PATHS)) items.add(new Item(leaf.path, leaf.value, "number"));
            return items;
        }

        /** the metrics of a Sparkplug payload (names; aliases resolved from births seen) */
        List<Item> metrics(Map<Long, String> aliases) {
            Sparkplug.Payload payload = sparkplug();
            List<Item> items = new ArrayList<>();
            if (payload == null) return items;
            Map<Long, String> all = new HashMap<>(aliases != null ? aliases : Collections.emptyMap());
            all.putAll(Sparkplug.aliases(payload));
            for (Sparkplug.Metric m : payload.metrics) {
                String name = Sparkplug.name(m, all);
                if (name == null || m.unsupported) continue;
                items.add(new Item(name, m.value, typeName(m.datatype)));
            }
            return items;
        }

        private JsonNode json() {
            String text = utf8(lastPayload);
            if (text == null) return null;
            String t = text.trim();
            if (!t.startsWith("{") && !t.startsWith("[")) return null;
            try {
                return PayloadParser.MAPPER.readTree(t);
            } catch (Exception e) {
                return null;
            }
        }

        private Sparkplug.Payload sparkplug() {
            try {
                return Sparkplug.decode(lastPayload);
            } catch (Exception e) {
                return null;
            }
        }
    }

    /** the result of a browse */
    public static final class Result {
        public final String filter;
        public final int seconds;
        public final List<TopicInfo> topics;
        public final Map<String, Map<Long, String>> aliases;
        public final long messages;
        public final boolean more;

        Result(String filter, int seconds, List<TopicInfo> topics, Map<String, Map<Long, String>> aliases, long messages, boolean more) {
            this.filter = filter;
            this.seconds = seconds;
            this.topics = topics;
            this.aliases = aliases;
            this.messages = messages;
            this.more = more;
        }

        /** the metrics of a topic with aliases resolved from births of this browse */
        public List<Item> metrics(TopicInfo info) {
            Sparkplug.Topic t = Sparkplug.topic(info.topic);
            if (t == null) return new ArrayList<>();
            return info.metrics(aliases.get(t.aliasKey()));
        }
    }

    /** collects the messages of a browse (also used by the tests without a broker) */
    public static final class Collector implements MqttClients.MessageHandler {
        private final Map<String, TopicInfo> topics = new TreeMap<>();
        private final Map<String, Map<Long, String>> aliases = new HashMap<>();
        private long messages;
        private boolean more;

        @Override
        public synchronized void message(String topic, byte[] payload, boolean retained) {
            messages++;
            TopicInfo info = topics.get(topic);
            if (info == null) {
                if (topics.size() >= MAX_TOPICS) {
                    more = true;
                    return;
                }
                info = new TopicInfo(topic);
                topics.put(topic, info);
            }
            info.count++;
            info.retained = retained;
            info.lastPayload = payload != null ? payload : new byte[0];
            Sparkplug.Topic sp = Sparkplug.topic(topic);
            if (sp != null && sp.isBirth()) {
                try {
                    aliases.put(sp.aliasKey(), Sparkplug.aliases(Sparkplug.decode(info.lastPayload)));
                } catch (Exception ignore) {
                    /* not a Sparkplug payload */
                }
            }
        }

        public synchronized Result result(String filter, int seconds) {
            return new Result(filter, seconds, new ArrayList<>(topics.values()), new HashMap<>(aliases), messages, more);
        }
    }

    /**
     * Browses the broker for the given seconds.
     *
     * @throws BrowseException if the connection or subscription fails
     */
    public static Result browse(MqttSettings settings, String filter, int seconds) throws BrowseException, InterruptedException {
        String problem = TopicFilter.problem(filter);
        if (problem != null) throw new IllegalArgumentException(problem);
        Collector collector = new Collector();
        MqttClients.Transport transport;
        try {
            transport = MqttClients.create(settings, "jevis-browse-" + randomId(), false, collector, new MqttClients.Listener() {
                @Override
                public void connected(boolean sessionPresent) {
                }

                @Override
                public void disconnected(Throwable cause) {
                }
            });
        } catch (Exception e) {
            throw new BrowseException(MqttConnection.message(e));
        }
        long timeout = settings.connectTimeoutSeconds + 5L;
        try {
            transport.connect(true, 0).get(timeout, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            quietDisconnect(transport);
            throw e;
        } catch (Exception e) {
            /* a connect that completes after the timeout must not leave a connection open */
            quietDisconnect(transport);
            throw new BrowseException("Connection to " + settings.address() + " failed: " + MqttConnection.message(e)
                    + MqttConnection.versionHint(settings, e));
        }
        try {
            try {
                transport.subscribe(Collections.singletonList(filter), 0).get(timeout, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                throw new BrowseException("Subscription failed: " + MqttConnection.message(e));
            }
            Thread.sleep(seconds * 1000L);
        } finally {
            try {
                transport.disconnect().get(5, TimeUnit.SECONDS);
            } catch (Exception ignore) {
                /* the result counts */
            }
        }
        return collector.result(filter, seconds);
    }

    private static void quietDisconnect(MqttClients.Transport transport) {
        try {
            transport.disconnect();
        } catch (Exception ignore) {
            /* nothing to close */
        }
    }

    static String randomId() {
        byte[] b = new byte[6];
        new SecureRandom().nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    /** the text if the bytes are valid UTF-8 without control characters other than white space, else null */
    static String utf8(byte[] bytes) {
        if (bytes == null) return "";
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c < 0x20 && c != '\n' && c != '\r' && c != '\t') return null;
            }
            return text;
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    static String typeName(int datatype) {
        switch (datatype) {
            case Sparkplug.BOOLEAN:
                return "boolean";
            case Sparkplug.STRING:
            case Sparkplug.TEXT:
            case Sparkplug.UUID:
                return "string";
            case Sparkplug.DATETIME:
                return "datetime";
            default:
                return "number";
        }
    }
}
