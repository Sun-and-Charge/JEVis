/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.CodedOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * The demo values JEDemo sends to an MQTT broker ("MQTT Publications"), so the demo shows the MQTT data source: the
 * configuration and the messages of one run from the new values of the source rows. No network here.
 * <ul>
 *     <li>PLAIN: the newest value as text (the data source stores it at its receive time)</li>
 *     <li>TEXT: ON / OFF of the newest value against a threshold (for a channel with text mapping)</li>
 *     <li>JSON: every new value as {@code {"value": …, "ts": "…"}} (channel with value and timestamp path)</li>
 *     <li>SPARKPLUG_B: a DBIRTH with names and aliases of all metrics of the device, then DDATA with the new values
 *     by alias and their time stamps</li>
 * </ul>
 */
public final class MqttPlan {

    public enum Format {PLAIN, TEXT, JSON, SPARKPLUG_B}

    /** one row sent to one topic */
    public static final class Publication {
        public long row;
        public String topic;
        public Format format = Format.PLAIN;
        /** TEXT: values above are ON */
        public Double threshold;
        /** SPARKPLUG_B: metric name */
        public String metric;
        public int decimals = 3;

        String problem() {
            if (row <= 0) return "no row";
            if (topic == null || topic.trim().isEmpty()) return "no topic";
            if (topic.contains("+") || topic.contains("#")) return "topic with wildcards";
            if (format == Format.SPARKPLUG_B) {
                if (metric == null || metric.trim().isEmpty()) return "no metric";
                if (sparkplugTopic(topic) == null) return "not a Sparkplug DDATA topic (spBv1.0/<group>/DDATA/<node>/<device>)";
            }
            return null;
        }
    }

    /** "MQTT Publications" */
    public static final class Config {
        public String host;
        public int port = 1883;
        public String user;
        /** "5" (default) or "3.1.1" */
        public String version;
        public String clientId = "jedemo";
        /** tender point 14: run the demo control device on this broker ({@link ControlDeviceRunner}, service mode only) */
        public boolean controlDevice;
        public List<Publication> publications = new ArrayList<>();

        public boolean isEmpty() {
            return host == null || host.trim().isEmpty() || publications.isEmpty();
        }
    }

    /** a message to send */
    public static final class Message {
        public final String topic;
        public final byte[] payload;
        /** what the log shows (no secrets) */
        public final String text;

        Message(String topic, byte[] payload, String text) {
            this.topic = topic;
            this.payload = payload;
            this.text = text;
        }

        @Override
        public String toString() {
            return topic + " " + text;
        }
    }

    /** a value of a row */
    public static final class Value {
        public final Instant ts;
        public final double value;

        public Value(Instant ts, double value) {
            this.ts = ts;
            this.value = value;
        }
    }

    /** at most this many values per row and run (the first run after a long pause sends the newest ones) */
    static final int MAX_VALUES = 500;

    static final int SPARKPLUG_DOUBLE = 10;
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private MqttPlan() {
    }

    /** the configuration, null if empty; publications with a problem are left out (listed in {@code problems}) */
    static Config parse(String json, List<String> problems) {
        if (json == null || json.trim().isEmpty()) return null;
        Config config;
        try {
            config = MAPPER.readValue(json, Config.class);
        } catch (IOException e) {
            problems.add("not readable: " + (e.getMessage() != null ? e.getMessage().split("\n")[0] : e.toString()));
            return null;
        }
        if (config.publications == null) config.publications = new ArrayList<>();
        List<Publication> ok = new ArrayList<>();
        for (Publication p : config.publications) {
            String problem = p == null ? "empty entry" : p.problem();
            if (problem != null) problems.add((p != null ? "row " + p.row : "entry") + ": " + problem);
            else ok.add(p);
        }
        config.publications = ok;
        return config;
    }

    /** {group, node, device} of a Sparkplug DDATA topic, null if it is none */
    static String[] sparkplugTopic(String topic) {
        String[] parts = topic.split("/");
        if (parts.length != 5 || !"spBv1.0".equals(parts[0]) || !"DDATA".equals(parts[2])) return null;
        for (String part : parts) if (part.isEmpty()) return null;
        return new String[]{parts[1], parts[3], parts[4]};
    }

    static String number(double value, int decimals) {
        return new BigDecimal(value).setScale(Math.max(0, decimals), RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /**
     * The messages of one run.
     *
     * @param values per row the values after the last sent one, oldest first
     * @param seq    the Sparkplug sequence number to start with; the next one is returned in {@code seq[0]}
     */
    static List<Message> messages(List<Publication> publications, Map<Long, List<Value>> values, java.time.ZoneId zone, int[] seq)
            throws IOException {
        List<Message> out = new ArrayList<>();
        Map<String, List<Publication>> devices = new LinkedHashMap<>();
        for (Publication p : publications) {
            List<Value> list = values.getOrDefault(p.row, Collections.emptyList());
            if (list.isEmpty()) continue;
            Value newest = list.get(list.size() - 1);
            switch (p.format) {
                case PLAIN: {
                    String text = number(newest.value, p.decimals);
                    out.add(new Message(p.topic, text.getBytes(StandardCharsets.UTF_8), text));
                    break;
                }
                case TEXT: {
                    String text = newest.value > (p.threshold != null ? p.threshold : 0d) ? "ON" : "OFF";
                    out.add(new Message(p.topic, text.getBytes(StandardCharsets.UTF_8), text));
                    break;
                }
                case JSON:
                    for (Value v : last(list)) {
                        ObjectNode node = MAPPER.createObjectNode();
                        node.put("value", new BigDecimal(number(v.value, p.decimals)));
                        node.put("ts", v.ts.atZone(zone).format(ISO));
                        String text = node.toString();
                        out.add(new Message(p.topic, text.getBytes(StandardCharsets.UTF_8), text));
                    }
                    break;
                case SPARKPLUG_B:
                    devices.computeIfAbsent(p.topic, k -> new ArrayList<>()).add(p);
                    break;
            }
        }
        for (Map.Entry<String, List<Publication>> device : devices.entrySet()) {
            out.addAll(sparkplug(device.getKey(), device.getValue(), values, seq));
        }
        return out;
    }

    private static List<Value> last(List<Value> list) {
        return list.size() <= MAX_VALUES ? list : list.subList(list.size() - MAX_VALUES, list.size());
    }

    /** DBIRTH (names, aliases 1…n, newest values) and one DDATA per time stamp with the values by alias */
    private static List<Message> sparkplug(String topic, List<Publication> metrics, Map<Long, List<Value>> values, int[] seq)
            throws IOException {
        List<Message> out = new ArrayList<>();
        String birthTopic = topic.replace("/DDATA/", "/DBIRTH/");
        List<byte[]> birthMetrics = new ArrayList<>();
        TreeMap<Instant, List<byte[]>> data = new TreeMap<>();
        StringBuilder names = new StringBuilder();
        Instant newestOfAll = null;
        for (int i = 0; i < metrics.size(); i++) {
            Publication p = metrics.get(i);
            long alias = i + 1;
            List<Value> list = last(values.get(p.row));
            Value newest = list.get(list.size() - 1);
            if (newestOfAll == null || newest.ts.isAfter(newestOfAll)) newestOfAll = newest.ts;
            birthMetrics.add(metric(p.metric, alias, newest.ts.toEpochMilli(), round(newest.value, p.decimals)));
            names.append(names.length() > 0 ? ", " : "").append(p.metric).append("=").append(alias);
            for (Value v : list) {
                data.computeIfAbsent(v.ts, k -> new ArrayList<>()).add(metric(null, alias, v.ts.toEpochMilli(), round(v.value, p.decimals)));
            }
        }
        out.add(new Message(birthTopic, payload(newestOfAll.toEpochMilli(), birthMetrics, next(seq)), "DBIRTH " + names));
        for (Map.Entry<Instant, List<byte[]>> e : data.entrySet()) {
            out.add(new Message(topic, payload(e.getKey().toEpochMilli(), e.getValue(), next(seq)),
                    "DDATA " + e.getValue().size() + " metrics at " + e.getKey()));
        }
        return out;
    }

    private static double round(double value, int decimals) {
        return Double.parseDouble(number(value, decimals));
    }

    private static long next(int[] seq) {
        long s = seq[0] & 0xFF;
        seq[0] = (seq[0] + 1) & 0xFF;
        return s;
    }

    static byte[] metric(String name, long alias, long timestamp, double value) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream out = CodedOutputStream.newInstance(bytes);
        if (name != null) out.writeString(1, name);
        out.writeUInt64(2, alias);
        out.writeUInt64(3, timestamp);
        out.writeUInt32(4, SPARKPLUG_DOUBLE);
        out.writeDouble(13, value);
        out.flush();
        return bytes.toByteArray();
    }

    static byte[] payload(long timestamp, List<byte[]> metrics, long seq) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream out = CodedOutputStream.newInstance(bytes);
        out.writeUInt64(1, timestamp);
        for (byte[] m : metrics) out.writeByteArray(2, m);
        out.writeUInt64(3, seq);
        out.flush();
        return bytes.toByteArray();
    }

    /** "MQTT State": row id → ISO time stamp of the last value sent */
    static Map<Long, Instant> parseState(String json) {
        Map<Long, Instant> state = new TreeMap<>();
        if (json == null || json.trim().isEmpty()) return state;
        try {
            JsonNode node = MAPPER.readTree(json);
            node.fields().forEachRemaining(e -> {
                try {
                    state.put(Long.parseLong(e.getKey()), Instant.parse(e.getValue().asText()));
                } catch (RuntimeException ignored) {
                    /* skipped */
                }
            });
        } catch (IOException ignored) {
            /* empty state */
        }
        return state;
    }

    static String formatState(Map<Long, Instant> state) {
        ObjectNode node = MAPPER.createObjectNode();
        state.forEach((k, v) -> node.put(String.valueOf(k), v.toString()));
        return node.toString();
    }
}
