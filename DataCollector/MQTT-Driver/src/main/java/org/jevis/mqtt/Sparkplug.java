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

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Sparkplug B: topics ({@code spBv1.0/<group>/<type>/<edge node>[/<device>]}) and payloads, decoded by hand from the
 * field numbers of the Sparkplug B specification (Payload: 1 timestamp, 2 metrics, 3 seq, 4 uuid, 5 body; Metric:
 * 1 name, 2 alias, 3 timestamp, 4 datatype, 5 is_historical, 6 is_transient, 7 is_null, 10 int_value, 11 long_value,
 * 12 float_value, 13 double_value, 14 boolean_value, 15 string_value, 16 bytes_value; other fields are skipped).
 */
public final class Sparkplug {

    private Sparkplug() {
    }

    public static final String NAMESPACE = "spBv1.0";

    /* data types of the specification */
    public static final int INT8 = 1, INT16 = 2, INT32 = 3, INT64 = 4, UINT8 = 5, UINT16 = 6, UINT32 = 7, UINT64 = 8,
            FLOAT = 9, DOUBLE = 10, BOOLEAN = 11, STRING = 12, DATETIME = 13, TEXT = 14, UUID = 15;

    // ---------------------------------------------------------------- topics

    /** a parsed Sparkplug topic */
    public static final class Topic {
        public final String group;
        public final String type;
        public final String edgeNode;
        public final String device;

        Topic(String group, String type, String edgeNode, String device) {
            this.group = group;
            this.type = type;
            this.edgeNode = edgeNode;
            this.device = device;
        }

        public boolean isBirth() {
            return "NBIRTH".equals(type) || "DBIRTH".equals(type);
        }

        public boolean isData() {
            return "NDATA".equals(type) || "DDATA".equals(type);
        }

        /** the key of the alias scope: group, edge node and device (birth and data of the same node/device share it) */
        public String aliasKey() {
            return group + "/" + edgeNode + (device != null ? "/" + device : "");
        }
    }

    /** the parsed topic, null if it is not a Sparkplug B topic of a node or device */
    public static Topic topic(String topic) {
        if (topic == null || !topic.startsWith(NAMESPACE + "/")) return null;
        String[] p = topic.split("/", -1);
        if (p.length < 4 || p.length > 5) return null;
        return new Topic(p[1], p[2], p[3], p.length == 5 ? p[4] : null);
    }

    public static boolean isSparkplugTopic(String topic) {
        return topic != null && topic.startsWith(NAMESPACE + "/");
    }

    /**
     * The birth filter that belongs to a data filter ({@code …/DDATA/…} gives {@code …/DBIRTH/…}, NDATA gives NBIRTH),
     * null if the filter needs none (no Sparkplug filter, or the type level is a wildcard that covers births anyway).
     */
    public static String birthFilter(String filter) {
        if (!isSparkplugTopic(filter)) return null;
        String[] p = filter.split("/", -1);
        if (p.length < 3) return null;
        String birth;
        if ("NDATA".equals(p[2])) birth = "NBIRTH";
        else if ("DDATA".equals(p[2])) birth = "DBIRTH";
        else return null;
        p[2] = birth;
        return String.join("/", p);
    }

    /** the data topic of a birth topic (NBIRTH gives NDATA, DBIRTH gives DDATA), else the topic itself */
    public static String dataTopic(String topic) {
        if (!isSparkplugTopic(topic)) return topic;
        String[] p = topic.split("/", -1);
        if (p.length < 3) return topic;
        if ("NBIRTH".equals(p[2])) p[2] = "NDATA";
        else if ("DBIRTH".equals(p[2])) p[2] = "DDATA";
        return String.join("/", p);
    }

    // ---------------------------------------------------------------- payloads

    /** one metric; {@code value} is a Double, Boolean, String or null (is_null or unsupported type) */
    public static final class Metric {
        public String name;
        public Long alias;
        public Long timestamp;
        public int datatype;
        public boolean isNull;
        public boolean historical;
        public Object value;
        /** set when the type is not supported (DataSet, Template, Bytes, File, …) */
        public boolean unsupported;

        @Override
        public String toString() {
            return "Metric{" + name + ", alias=" + alias + ", type=" + datatype + ", value=" + value + "}";
        }
    }

    public static final class Payload {
        public Long timestamp;
        public Long seq;
        public String uuid;
        public final List<Metric> metrics = new ArrayList<>();
    }

    /** raw field values of a metric before the type is applied */
    private static final class Raw {
        Long intValue, longValue;
        Float floatValue;
        Double doubleValue;
        Boolean boolValue;
        String stringValue;
        boolean hasBytes;
    }

    /**
     * Decodes a payload.
     *
     * @throws IOException if it is not a valid protobuf message
     */
    public static Payload decode(byte[] bytes) throws IOException {
        Payload payload = new Payload();
        CodedInputStream in = CodedInputStream.newInstance(bytes);
        while (true) {
            int tag = in.readTag();
            if (tag == 0) break;
            switch (WireFormat.getTagFieldNumber(tag)) {
                case 1:
                    if (WireFormat.getTagWireType(tag) != WireFormat.WIRETYPE_VARINT) throw wrongType("timestamp");
                    payload.timestamp = in.readUInt64();
                    break;
                case 2:
                    if (WireFormat.getTagWireType(tag) != WireFormat.WIRETYPE_LENGTH_DELIMITED) throw wrongType("metric");
                    payload.metrics.add(metric(in.readByteArray()));
                    break;
                case 3:
                    if (WireFormat.getTagWireType(tag) != WireFormat.WIRETYPE_VARINT) throw wrongType("seq");
                    payload.seq = in.readUInt64();
                    break;
                case 4:
                    if (WireFormat.getTagWireType(tag) != WireFormat.WIRETYPE_LENGTH_DELIMITED) throw wrongType("uuid");
                    payload.uuid = in.readStringRequireUtf8();
                    break;
                default:
                    if (!in.skipField(tag)) return payload;
            }
        }
        if ("SPBV1.0_COMPRESSED".equals(payload.uuid)) throw new IOException("compressed Sparkplug payloads are not supported");
        return payload;
    }

    private static IOException wrongType(String field) {
        return new IOException("not a Sparkplug B payload (" + field + ")");
    }

    private static Metric metric(byte[] bytes) throws IOException {
        Metric m = new Metric();
        Raw raw = new Raw();
        CodedInputStream in = CodedInputStream.newInstance(bytes);
        while (true) {
            int tag = in.readTag();
            if (tag == 0) break;
            int wire = WireFormat.getTagWireType(tag);
            switch (WireFormat.getTagFieldNumber(tag)) {
                case 1:
                    m.name = in.readStringRequireUtf8();
                    break;
                case 2:
                    m.alias = in.readUInt64();
                    break;
                case 3:
                    m.timestamp = in.readUInt64();
                    break;
                case 4:
                    m.datatype = in.readUInt32();
                    break;
                case 5:
                    m.historical = in.readBool();
                    break;
                case 7:
                    m.isNull = in.readBool();
                    break;
                case 10:
                    raw.intValue = in.readUInt32() & 0xFFFFFFFFL;
                    break;
                case 11:
                    raw.longValue = in.readUInt64();
                    break;
                case 12:
                    if (wire != WireFormat.WIRETYPE_FIXED32) throw wrongType("float_value");
                    raw.floatValue = in.readFloat();
                    break;
                case 13:
                    if (wire != WireFormat.WIRETYPE_FIXED64) throw wrongType("double_value");
                    raw.doubleValue = in.readDouble();
                    break;
                case 14:
                    raw.boolValue = in.readBool();
                    break;
                case 15:
                    raw.stringValue = in.readStringRequireUtf8();
                    break;
                case 16:
                    in.skipField(tag);
                    raw.hasBytes = true;
                    break;
                default:
                    if (!in.skipField(tag)) return finish(m, raw);
            }
        }
        return finish(m, raw);
    }

    private static Metric finish(Metric m, Raw raw) {
        if (m.isNull) return m;
        switch (m.datatype) {
            case INT8:
                if (raw.intValue != null) m.value = (double) (byte) raw.intValue.longValue();
                break;
            case INT16:
                if (raw.intValue != null) m.value = (double) (short) raw.intValue.longValue();
                break;
            case INT32:
                if (raw.intValue != null) m.value = (double) (int) raw.intValue.longValue();
                break;
            case UINT8:
            case UINT16:
            case UINT32:
                if (raw.intValue != null) m.value = (double) raw.intValue;
                else if (raw.longValue != null) m.value = (double) raw.longValue;
                break;
            case INT64:
            case DATETIME:
                if (raw.longValue != null) m.value = (double) raw.longValue;
                break;
            case UINT64:
                if (raw.longValue != null) m.value = Double.parseDouble(Long.toUnsignedString(raw.longValue));
                break;
            case FLOAT:
                /* the shortest decimal of the float (4.876, not 4.875999927520752) */
                if (raw.floatValue != null) m.value = Double.parseDouble(Float.toString(raw.floatValue));
                break;
            case DOUBLE:
                if (raw.doubleValue != null) m.value = raw.doubleValue;
                break;
            case BOOLEAN:
                if (raw.boolValue != null) m.value = raw.boolValue;
                break;
            case STRING:
            case TEXT:
            case UUID:
                if (raw.stringValue != null) m.value = raw.stringValue;
                break;
            default:
                m.unsupported = true;
        }
        return m;
    }

    /** alias to name of the metrics of a birth payload */
    public static Map<Long, String> aliases(Payload birth) {
        Map<Long, String> aliases = new java.util.HashMap<>();
        for (Metric m : birth.metrics) {
            if (m.alias != null && m.name != null) aliases.put(m.alias, m.name);
        }
        return Collections.unmodifiableMap(aliases);
    }

    /** the name of the metric: its own, else the one of its alias, else null */
    public static String name(Metric m, Map<Long, String> aliases) {
        if (m.name != null && !m.name.isEmpty()) return m.name;
        if (m.alias != null && aliases != null) return aliases.get(m.alias);
        return null;
    }
}
