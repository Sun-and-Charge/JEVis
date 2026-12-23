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

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PayloadParserTest {

    static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");
    static final long RECEIVED = new DateTime(2026, 12, 1, 10, 0, 7, 0, DateTimeZone.UTC).getMillis();

    static ChannelSettings channel(ChannelSettings.Format format, String valuePath, String timestampPath, String mapping, boolean textTarget) {
        return new ChannelSettings(5, "Strom", "werk/halle1/strom", format, valuePath, timestampPath, mapping, 0, null, "100:Value", textTarget);
    }

    static MqttMessage message(String payload) {
        return new MqttMessage("werk/halle1/strom", payload.getBytes(StandardCharsets.UTF_8), RECEIVED);
    }

    static ParsedValue one(ChannelSettings channel, String payload) throws Exception {
        List<ParsedValue> values = PayloadParser.parse(message(payload), channel, BERLIN);
        assertEquals(1, values.size(), payload);
        return values.get(0);
    }

    @Test
    void plainNumbers() throws Exception {
        ChannelSettings c = channel(ChannelSettings.Format.PLAIN, null, null, null, false);
        ParsedValue v = one(c, " 21.5\n");
        assertEquals(21.5, v.value);
        assertEquals(RECEIVED, v.timestamp.getMillis());
        assertEquals(-3.25, one(c, "-3,25").value);
        assertEquals(1200.0, one(c, "1.2e3").value);
        assertEquals(1.0, one(c, "true").value);
        assertEquals(0.0, one(c, "FALSE").value);
        PayloadParser.PayloadException e = assertThrows(PayloadParser.PayloadException.class, () -> one(c, "ON"));
        assertTrue(e.getMessage().contains("'ON' is not a number"));
        assertTrue(PayloadParser.parse(message("  "), c, BERLIN).isEmpty());
    }

    @Test
    void plainTextMapping() throws Exception {
        ChannelSettings c = channel(ChannelSettings.Format.PLAIN, null, null, "ON=1;OFF=0; true = 1 ;false=0", false);
        assertEquals(1.0, one(c, "on").value);
        assertEquals(0.0, one(c, "OFF").value);
        assertEquals(1.0, one(c, "true").value);
        assertThrows(PayloadParser.PayloadException.class, () -> one(c, "STANDBY"));
        ChannelSettings bad = channel(ChannelSettings.Format.PLAIN, null, null, "ON=an", false);
        assertThrows(PayloadParser.PayloadException.class, () -> one(bad, "ON"));
    }

    @Test
    void textTargetsGetText() throws Exception {
        ChannelSettings c = channel(ChannelSettings.Format.PLAIN, null, null, "1=Ein;0=Aus", true);
        assertEquals("Ein", one(c, "1").value);
        assertEquals("Störung", one(c, "Störung").value);
        assertEquals("21.5", one(c, "21.5").value);
        ChannelSettings json = channel(ChannelSettings.Format.JSON, "a", null, null, true);
        assertEquals("21.5", one(json, "{\"a\":21.50}").value);
        assertEquals("1000", one(json, "{\"a\":1e3}").value);
        assertEquals("true", one(json, "{\"a\":true}").value);
    }

    @Test
    void jsonPaths() throws Exception {
        String payload = "{\"Time\":\"2026-12-01T11:00:00\",\"ENERGY\":{\"Total\":1234.5,\"Power\":[10,20,30]},\"state\":\"ON\",\"ok\":true,\"none\":null}";
        assertEquals(1234.5, one(channel(ChannelSettings.Format.JSON, "ENERGY.Total", null, null, false), payload).value);
        assertEquals(20.0, one(channel(ChannelSettings.Format.JSON, "ENERGY.Power.1", null, null, false), payload).value);
        assertEquals(30.0, one(channel(ChannelSettings.Format.JSON, "ENERGY.Power[2]", null, null, false), payload).value);
        assertEquals(30.0, one(channel(ChannelSettings.Format.JSON, "ENERGY.Power.-1", null, null, false), payload).value);
        assertEquals(1.0, one(channel(ChannelSettings.Format.JSON, "state", null, "ON=1;OFF=0", false), payload).value);
        assertEquals(1.0, one(channel(ChannelSettings.Format.JSON, "ok", null, null, false), payload).value);
        assertEquals(1.0, one(channel(ChannelSettings.Format.JSON, "[0]", null, null, false), "[1, 2]").value);
        assertEquals(7.0, one(channel(ChannelSettings.Format.JSON, null, null, null, false), "7").value);
        assertEquals(8.0, one(channel(ChannelSettings.Format.JSON, "v", null, null, false), "{\"v\":\"8\"}").value);
        assertTrue(PayloadParser.parse(message(payload), channel(ChannelSettings.Format.JSON, "none", null, null, false), BERLIN).isEmpty());

        PayloadParser.PayloadException missing = assertThrows(PayloadParser.PayloadException.class,
                () -> one(channel(ChannelSettings.Format.JSON, "ENERGY.Today", null, null, false), payload));
        assertEquals("value path 'ENERGY.Today' not found", missing.getMessage());
        assertThrows(PayloadParser.PayloadException.class, () -> one(channel(ChannelSettings.Format.JSON, "ENERGY", null, null, false), payload));
        assertThrows(PayloadParser.PayloadException.class, () -> one(channel(ChannelSettings.Format.JSON, "a", null, null, false), "not json {"));
    }

    @Test
    void jsonTimestamps() throws Exception {
        String path = "ts";
        ChannelSettings c = channel(ChannelSettings.Format.JSON, "v", path, null, false);
        DateTime expected = new DateTime(2026, 12, 1, 10, 0, 0, 0, DateTimeZone.UTC);
        /* ISO with offset, with Z, without offset (in the source's zone: Berlin = UTC+1 in December) */
        assertEquals(expected.getMillis(), one(c, "{\"v\":1,\"ts\":\"2026-12-01T11:00:00+01:00\"}").timestamp.getMillis());
        assertEquals(expected.getMillis(), one(c, "{\"v\":1,\"ts\":\"2026-12-01T10:00:00Z\"}").timestamp.getMillis());
        assertEquals(expected.getMillis(), one(c, "{\"v\":1,\"ts\":\"2026-12-01T11:00:00\"}").timestamp.getMillis());
        assertEquals(expected.getMillis(), one(c, "{\"v\":1,\"ts\":\"2026-12-01 11:00:00\"}").timestamp.getMillis());
        assertEquals(expected.plusMillis(250).getMillis(), one(c, "{\"v\":1,\"ts\":\"2026-12-01T10:00:00.250Z\"}").timestamp.getMillis());
        /* epoch seconds, milliseconds (number and text), fractional seconds */
        long s = expected.getMillis() / 1000;
        assertEquals(expected.getMillis(), one(c, "{\"v\":1,\"ts\":" + s + "}").timestamp.getMillis());
        assertEquals(expected.getMillis(), one(c, "{\"v\":1,\"ts\":" + expected.getMillis() + "}").timestamp.getMillis());
        assertEquals(expected.getMillis(), one(c, "{\"v\":1,\"ts\":\"" + expected.getMillis() + "\"}").timestamp.getMillis());
        assertEquals(expected.getMillis() + 500, one(c, "{\"v\":1,\"ts\":" + s + ".5}").timestamp.getMillis());
        assertEquals(expected.getMillis(), one(c, "{\"v\":1,\"ts\":" + expected.getMillis() * 1000 + "}").timestamp.getMillis());

        assertThrows(PayloadParser.PayloadException.class, () -> one(c, "{\"v\":1}"));
        assertThrows(PayloadParser.PayloadException.class, () -> one(c, "{\"v\":1,\"ts\":\"gestern\"}"));
    }

    @Test
    void emptyJsonPayloadClearsATopicAndIsNoError() throws Exception {
        ChannelSettings c = channel(ChannelSettings.Format.JSON, "v", null, null, false);
        assertTrue(PayloadParser.parse(message(""), c, BERLIN).isEmpty());
        assertTrue(PayloadParser.parse(message("  "), c, BERLIN).isEmpty());
        assertThrows(PayloadParser.PayloadException.class, () -> PayloadParser.parse(message("kein json"), c, BERLIN));
    }

    @Test
    void retainedMessagesNeedTheirOwnTimestamp() throws Exception {
        MqttMessage retained = new MqttMessage("werk/halle1/strom", "{\"v\":3,\"ts\":1764583200}".getBytes(StandardCharsets.UTF_8), RECEIVED, true, null);
        assertTrue(PayloadParser.parse(retained, channel(ChannelSettings.Format.JSON, "v", null, null, false), BERLIN).isEmpty());
        assertEquals(1, PayloadParser.parse(retained, channel(ChannelSettings.Format.JSON, "v", "ts", null, false), BERLIN).size());
        MqttMessage plain = new MqttMessage("werk/halle1/strom", "3".getBytes(StandardCharsets.UTF_8), RECEIVED, true, null);
        assertTrue(PayloadParser.parse(plain, channel(ChannelSettings.Format.PLAIN, null, null, null, false), BERLIN).isEmpty());
    }

    @Test
    void timestampUnits() {
        assertEquals(1_764_583_200_000L, Timestamps.epochMillis(1_764_583_200d));
        assertEquals(1_764_583_200_000L, Timestamps.epochMillis(1_764_583_200_000d));
        assertEquals(1_764_583_200_000L, Timestamps.epochMillis(1_764_583_200_000_000d));
        assertEquals(1_764_583_200_000L, Timestamps.epochMillis(1_764_583_200_000_000_000d));
    }

    @Test
    void numbers() {
        assertEquals(21.5, PayloadParser.number("21.5"));
        assertEquals(21.5, PayloadParser.number("21,5"));
        assertEquals(0.5, PayloadParser.number(".5"));
        assertNull(PayloadParser.number("1.234,5"));
        assertNull(PayloadParser.number("NaN"));
        assertNull(PayloadParser.number("Infinity"));
        assertNull(PayloadParser.number("0x10"));
        assertEquals("21.5", PayloadParser.numberText(21.50));
        assertEquals("1000", PayloadParser.numberText(1e3));
    }
}
