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

import com.google.protobuf.CodedOutputStream;
import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Sparkplug B payloads built by hand with the field numbers of the specification. */
class SparkplugTest {

    /** a metric of a hand-built payload */
    static final class M {
        String name;
        Long alias;
        Long timestamp;
        int datatype;
        Object value;
        boolean isNull;

        M(String name, Long alias, int datatype, Object value) {
            this.name = name;
            this.alias = alias;
            this.datatype = datatype;
            this.value = value;
        }

        M at(long ts) {
            timestamp = ts;
            return this;
        }

        M nul() {
            isNull = true;
            return this;
        }
    }

    static byte[] metric(M m) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream out = CodedOutputStream.newInstance(bytes);
        if (m.name != null) out.writeString(1, m.name);
        if (m.alias != null) out.writeUInt64(2, m.alias);
        if (m.timestamp != null) out.writeUInt64(3, m.timestamp);
        out.writeUInt32(4, m.datatype);
        if (m.isNull) out.writeBool(7, true);
        if (m.value != null) {
            switch (m.datatype) {
                case Sparkplug.INT8:
                case Sparkplug.INT16:
                case Sparkplug.INT32:
                case Sparkplug.UINT8:
                case Sparkplug.UINT16:
                case Sparkplug.UINT32:
                    out.writeUInt32(10, ((Number) m.value).intValue());
                    break;
                case Sparkplug.INT64:
                case Sparkplug.UINT64:
                case Sparkplug.DATETIME:
                    out.writeUInt64(11, ((Number) m.value).longValue());
                    break;
                case Sparkplug.FLOAT:
                    out.writeFloat(12, ((Number) m.value).floatValue());
                    break;
                case Sparkplug.DOUBLE:
                    out.writeDouble(13, ((Number) m.value).doubleValue());
                    break;
                case Sparkplug.BOOLEAN:
                    out.writeBool(14, (Boolean) m.value);
                    break;
                case 16: /* DataSet: some nested bytes */
                    out.writeByteArray(17, new byte[]{8, 1});
                    break;
                default:
                    out.writeString(15, (String) m.value);
            }
        }
        out.flush();
        return bytes.toByteArray();
    }

    static byte[] payload(Long timestamp, M... metrics) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream out = CodedOutputStream.newInstance(bytes);
        if (timestamp != null) out.writeUInt64(1, timestamp);
        for (M m : metrics) out.writeByteArray(2, metric(m));
        out.writeUInt64(3, 7);
        /* an unknown field is skipped */
        out.writeString(99, "extension");
        out.flush();
        return bytes.toByteArray();
    }

    static final long T = 1_764_583_200_000L;

    @Test
    void decodesAllScalarTypes() throws IOException {
        Sparkplug.Payload p = Sparkplug.decode(payload(T,
                new M("i8", null, Sparkplug.INT8, -5),
                new M("i16", null, Sparkplug.INT16, -300),
                new M("i32", null, Sparkplug.INT32, -70000),
                new M("i64", null, Sparkplug.INT64, -5_000_000_000L),
                new M("u32", null, Sparkplug.UINT32, (int) 4_000_000_000L),
                new M("u64", null, Sparkplug.UINT64, -1L),
                new M("f", null, Sparkplug.FLOAT, 1.5f),
                new M("f2", null, Sparkplug.FLOAT, 4.876f),
                new M("d", null, Sparkplug.DOUBLE, 2.25),
                new M("b", null, Sparkplug.BOOLEAN, true),
                new M("s", null, Sparkplug.STRING, "Ein"),
                new M("n", null, Sparkplug.DOUBLE, null).nul(),
                new M("ds", null, 16, "x")));
        assertEquals(T, p.timestamp);
        assertEquals(7L, p.seq);
        Map<String, Sparkplug.Metric> byName = new HashMap<>();
        for (Sparkplug.Metric m : p.metrics) byName.put(m.name, m);
        assertEquals(-5.0, byName.get("i8").value);
        assertEquals(-300.0, byName.get("i16").value);
        assertEquals(-70000.0, byName.get("i32").value);
        assertEquals(-5e9, byName.get("i64").value);
        assertEquals(4e9, byName.get("u32").value);
        assertEquals(1.8446744073709552E19, byName.get("u64").value);
        assertEquals(1.5, byName.get("f").value);
        assertEquals(4.876, byName.get("f2").value, "the decimal of the float, not 4.875999927520752");
        assertEquals(2.25, byName.get("d").value);
        assertEquals(Boolean.TRUE, byName.get("b").value);
        assertEquals("Ein", byName.get("s").value);
        assertTrue(byName.get("n").isNull);
        assertNull(byName.get("n").value);
        assertTrue(byName.get("ds").unsupported);
    }

    @Test
    void notAPayload() {
        assertThrows(IOException.class, () -> Sparkplug.decode("{\"v\":1}".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void topics() {
        Sparkplug.Topic t = Sparkplug.topic("spBv1.0/Werk/DDATA/edge1/zaehler1");
        assertEquals("Werk", t.group);
        assertTrue(t.isData());
        assertEquals("Werk/edge1/zaehler1", t.aliasKey());
        assertEquals("Werk/edge1", Sparkplug.topic("spBv1.0/Werk/NBIRTH/edge1").aliasKey());
        assertNull(Sparkplug.topic("werk/halle1"));
        assertNull(Sparkplug.topic("spBv1.0/STATE"));
        assertEquals("spBv1.0/Werk/DBIRTH/+/zaehler1", Sparkplug.birthFilter("spBv1.0/Werk/DDATA/+/zaehler1"));
        assertEquals("spBv1.0/Werk/NBIRTH/edge1", Sparkplug.birthFilter("spBv1.0/Werk/NDATA/edge1"));
        assertNull(Sparkplug.birthFilter("spBv1.0/Werk/+/edge1"));
        assertNull(Sparkplug.birthFilter("spBv1.0/#"));
        assertEquals("spBv1.0/Werk/DDATA/edge1/z", Sparkplug.dataTopic("spBv1.0/Werk/DBIRTH/edge1/z"));
        assertEquals("werk/a", Sparkplug.dataTopic("werk/a"));
    }

    static ChannelSettings channel(String metric, boolean textTarget) {
        return new ChannelSettings(9, "Strom", "spBv1.0/Werk/DDATA/edge1/zaehler1", ChannelSettings.Format.SPARKPLUG_B,
                null, null, null, 0, metric, "100:Value", textTarget);
    }

    @Test
    void channelSubscribesBirthAndReadsMetricByName() throws Exception {
        ChannelSettings c = channel("Halle1/Strom", false);
        assertEquals(Arrays.asList("spBv1.0/Werk/DDATA/edge1/zaehler1", "spBv1.0/Werk/DBIRTH/edge1/zaehler1"), c.filters());
        assertTrue(c.accepts("spBv1.0/Werk/DBIRTH/edge1/zaehler1"));

        /* birth: names, aliases and values */
        byte[] birth = payload(T, new M("Halle1/Strom", 1L, Sparkplug.DOUBLE, 12.5), new M("Halle1/Status", 2L, Sparkplug.STRING, "OK"));
        List<ParsedValue> v = PayloadParser.parse(new MqttMessage("spBv1.0/Werk/DBIRTH/edge1/zaehler1", birth, T + 5), c, DateTimeZone.UTC);
        assertEquals(1, v.size());
        assertEquals(12.5, v.get(0).value);
        assertEquals(T, v.get(0).timestamp.getMillis());

        /* data with aliases only: names from the birth; metric time stamp before payload time stamp; historical values */
        Map<Long, String> aliases = Sparkplug.aliases(Sparkplug.decode(birth));
        byte[] data = payload(T + 60_000, new M(null, 1L, Sparkplug.DOUBLE, 13.0).at(T + 30_000), new M(null, 1L, Sparkplug.DOUBLE, 14.0),
                new M(null, 2L, Sparkplug.STRING, "OK"));
        v = PayloadParser.parse(new MqttMessage("spBv1.0/Werk/DDATA/edge1/zaehler1", data, T + 70_000, false, aliases), c, DateTimeZone.UTC);
        assertEquals(2, v.size());
        assertEquals(13.0, v.get(0).value);
        assertEquals(T + 30_000, v.get(0).timestamp.getMillis());
        assertEquals(14.0, v.get(1).value);
        assertEquals(T + 60_000, v.get(1).timestamp.getMillis());

        /* without birth the alias is unknown: reported, not silently empty */
        PayloadParser.PayloadException waiting = assertThrows(PayloadParser.PayloadException.class,
                () -> PayloadParser.parse(new MqttMessage("spBv1.0/Werk/DDATA/edge1/zaehler1", data, T), c, DateTimeZone.UTC));
        assertTrue(waiting.getMessage().contains("birth"));

        /* commands are not measured values, even with a "+" message type */
        byte[] cmd = payload(T, new M("Halle1/Strom", null, Sparkplug.DOUBLE, 99.0));
        assertTrue(PayloadParser.parse(new MqttMessage("spBv1.0/Werk/DCMD/edge1/zaehler1", cmd, T), c, DateTimeZone.UTC).isEmpty());

        /* without any time stamp: receive time */
        byte[] noTs = payload(null, new M("Halle1/Strom", null, Sparkplug.INT32, 3));
        v = PayloadParser.parse(new MqttMessage("spBv1.0/Werk/DDATA/edge1/zaehler1", noTs, T + 1), c, DateTimeZone.UTC);
        assertEquals(T + 1, v.get(0).timestamp.getMillis());
    }

    @Test
    void booleansStringsAndErrors() throws Exception {
        byte[] data = payload(T, new M("Pumpe", null, Sparkplug.BOOLEAN, true), new M("Modus", null, Sparkplug.STRING, "AUTO"),
                new M("Tabelle", null, 16, "x"));
        MqttMessage m = new MqttMessage("spBv1.0/Werk/DDATA/edge1/zaehler1", data, T);
        assertEquals(1.0, PayloadParser.parse(m, channel("Pumpe", false), DateTimeZone.UTC).get(0).value);
        assertEquals("true", PayloadParser.parse(m, channel("Pumpe", true), DateTimeZone.UTC).get(0).value);
        assertEquals("AUTO", PayloadParser.parse(m, channel("Modus", true), DateTimeZone.UTC).get(0).value);
        assertThrows(PayloadParser.PayloadException.class, () -> PayloadParser.parse(m, channel("Modus", false), DateTimeZone.UTC));
        assertThrows(PayloadParser.PayloadException.class, () -> PayloadParser.parse(m, channel("Tabelle", false), DateTimeZone.UTC));
        MqttMessage json = new MqttMessage("spBv1.0/Werk/DDATA/edge1/zaehler1", "{\"a\":1}".getBytes(StandardCharsets.UTF_8), T);
        assertThrows(PayloadParser.PayloadException.class, () -> PayloadParser.parse(json, channel("Pumpe", false), DateTimeZone.UTC));
        assertEquals("Sparkplug Metric is empty", new ChannelSettings(1, "x", "spBv1.0/Werk/DDATA/e/d", ChannelSettings.Format.SPARKPLUG_B,
                null, null, null, 0, " ", "1:Value", false).problem());
    }
}
