/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JENotifier.
 * <p>
 * JENotifier is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JENotifier is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JENotifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JENotifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier.command;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.*;

public class ControlValuesTest {

    private static String payload(String template, Object value, boolean asNumber) {
        return new String(ControlValues.mqttPayload(template, value, asNumber), StandardCharsets.UTF_8);
    }

    @Test
    public void booleans() {
        assertTrue(ControlValues.parseBoolean("true"));
        assertTrue(ControlValues.parseBoolean(" TRUE "));
        assertTrue(ControlValues.parseBoolean("1"));
        assertFalse(ControlValues.parseBoolean("false"));
        assertFalse(ControlValues.parseBoolean("0"));
        for (String bad : new String[]{null, "", "yes", "2", "1.0", "ein"}) {
            try {
                ControlValues.parseBoolean(bad);
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                /* ok */
            }
        }
    }

    @Test
    public void numbers() {
        assertEquals(21.5, ControlValues.parseNumber("21.5"), 0);
        assertEquals(-3, ControlValues.parseNumber(" -3 "), 0);
        assertEquals(1000, ControlValues.parseNumber("1e3"), 0);
        for (String bad : new String[]{null, "", "21,5", "abc", "NaN", "Infinity", "1d", "2f"}) {
            try {
                ControlValues.parseNumber(bad);
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                /* ok */
            }
        }
        assertEquals(Boolean.TRUE, ControlValues.parse(Command.ValueType.BOOLEAN, "1"));
        assertEquals(21.5, ControlValues.parse(Command.ValueType.NUMBER, "21.5"));
    }

    @Test
    public void format() {
        assertEquals("21", ControlValues.format(21.0));
        assertEquals("21.5", ControlValues.format(21.5));
        assertEquals("21.1", ControlValues.format(21.1f));
        assertEquals("1000000", ControlValues.format(1e6));
        assertEquals("0.0001", ControlValues.format(0.0001));
        assertEquals("42", ControlValues.format(42L));
        assertEquals("true", ControlValues.format(true));
        assertNull(ControlValues.format(null));
        assertTrue(ControlValues.isIntegral(21.0));
        assertFalse(ControlValues.isIntegral(21.5));
    }

    @Test
    public void mqttPayloads() {
        assertEquals("21.5", payload(null, 21.5, false));
        assertEquals("21", payload("{value}", 21.0, false));
        assertEquals("{\"value\": 21.5}", payload("{\"value\": {value}}", 21.5, false));
        assertEquals("true", payload("", true, false));
        assertEquals("0", payload("{value}", false, true));
        assertEquals("{\"on\": 1}", payload("{\"on\": {value}}", true, true));
    }

    @Test
    public void payloadTextAndTruncate() {
        assertEquals("21.5", ControlValues.payloadText(" 21.5\n".getBytes(StandardCharsets.UTF_8)));
        String longText = "x".repeat(100);
        assertEquals(64, ControlValues.payloadText(longText.getBytes(StandardCharsets.UTF_8)).length());
        CommandResult r = CommandResult.failed("m".repeat(600));
        assertEquals(CommandResult.MAX_MESSAGE_LENGTH, r.message.length());
    }

    @Test
    public void commandFromJson() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Command c = Command.fromJson(mapper.readTree("{\"id\":4711,\"value\":\"true\",\"requestedAt\":\"2026-12-31T10:00:00.000Z\","
                + "\"controlPoint\":{\"id\":9001,\"name\":\"Lüftung Halle – Freigabe\",\"valueType\":\"BOOLEAN\",\"dataType\":null,"
                + "\"address\":\"demo/musterwerk/bedienung/lueftung/set\",\"payload\":\"{\\\"on\\\": {value}}\",\"booleanAsNumber\":true,"
                + "\"retain\":true,\"qos\":2,\"readBackTopic\":\"demo/musterwerk/bedienung/lueftung/state\",\"timeout\":15},"
                + "\"connection\":{\"id\":8800,\"className\":\"MQTT Broker\"}}"));
        assertEquals(4711, c.id);
        assertEquals(9001, c.controlPointId);
        assertEquals(Command.ValueType.BOOLEAN, c.valueType);
        assertEquals(Boolean.TRUE, c.parsedValue());
        assertNull(c.dataType);
        assertTrue(c.booleanAsNumber);
        assertTrue(c.retain);
        assertEquals(2, c.qos);
        assertEquals(15, c.timeoutSeconds);
        assertEquals(13_000, c.budgetMillis());
        assertEquals("demo/musterwerk/bedienung/lueftung/state", c.readBackTopic);
        assertEquals(Long.valueOf(8800), c.connectionId);
        assertEquals("MQTT Broker", c.connectionClass);

        Command d = Command.fromJson(mapper.readTree("{\"id\":1,\"value\":\"20\",\"controlPoint\":{\"id\":2,\"address\":\"1:holding:9\"}}"));
        assertEquals(Command.ValueType.NUMBER, d.valueType);
        assertEquals(Command.DEFAULT_PAYLOAD, d.payload);
        assertEquals(1, d.qos);
        assertFalse(d.retain);
        assertEquals(30, d.timeoutSeconds);
        assertNull(d.connectionId);
        assertNull(d.readBackTopic);
    }

    @Test
    public void pollAnswers() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        List<Command> a = WsCommandClient.parseCommands(mapper.readTree("[{\"id\":1,\"value\":\"1\"},{\"value\":\"no id\"},{\"id\":2,\"value\":\"2\"}]"));
        assertEquals(2, a.size());
        assertEquals(2, a.get(1).id);
        assertEquals(1, WsCommandClient.parseCommands(mapper.readTree("{\"commands\":[{\"id\":5}]}")).size());
        assertTrue(WsCommandClient.parseCommands(mapper.readTree("{}")).isEmpty());
        assertTrue(WsCommandClient.parseCommands(null).isEmpty());
    }
}
