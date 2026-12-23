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

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The collection of the topic browser without a broker. */
class MqttBrowserTest {

    static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void collectsTopicsWithLastPayloadAndPaths() throws Exception {
        MqttBrowser.Collector c = new MqttBrowser.Collector();
        c.message("werk/halle1/strom", b("{\"ENERGY\":{\"Total\":1},\"Name\":\"x\"}"), true);
        c.message("werk/halle1/strom", b("{\"ENERGY\":{\"Total\":2,\"Power\":[5,6]},\"on\":true}"), false);
        c.message("werk/halle1/temp", b("21,5"), false);
        c.message("werk/halle1/status", b("ON"), false);
        c.message("werk/bin", new byte[]{0, 1, (byte) 0xff}, false);
        MqttBrowser.Result r = c.result("werk/#", 5);
        assertEquals(5, r.messages);
        assertFalse(r.more);
        assertEquals(4, r.topics.size());
        MqttBrowser.TopicInfo bin = r.topics.get(0);
        assertEquals("werk/bin", bin.topic);
        assertEquals("hex", bin.encoding());
        assertEquals("0001ff", bin.payloadText());
        assertEquals("PLAIN", bin.format());

        MqttBrowser.TopicInfo strom = r.topics.get(2);
        assertEquals("werk/halle1/strom", strom.topic);
        assertEquals(2, strom.count);
        assertFalse(strom.retained);
        assertEquals("JSON", strom.format());
        List<MqttBrowser.Item> paths = strom.paths();
        assertEquals(3, paths.size());
        assertEquals("ENERGY.Total", paths.get(0).name);
        assertEquals(2.0, paths.get(0).value);
        assertEquals("ENERGY.Power.1", paths.get(2).name);
        assertNull(strom.numeric());

        MqttBrowser.TopicInfo temp = r.topics.get(3);
        assertEquals(21.5, temp.numeric());
        assertEquals("PLAIN", temp.format());
        assertTrue(temp.paths().isEmpty());
        assertNull(r.topics.get(1).numeric());
    }

    @Test
    void longPayloadsAreTruncated() {
        MqttBrowser.Collector c = new MqttBrowser.Collector();
        c.message("t", b("x".repeat(800)), false);
        MqttBrowser.TopicInfo t = c.result("#", 5).topics.get(0);
        assertEquals(500, t.payloadText().length());
        assertTrue(t.truncated());
        byte[] binary = new byte[400];
        c.message("u", binary, false);
        MqttBrowser.TopicInfo u = c.result("#", 5).topics.get(1);
        assertEquals("hex", u.encoding());
        assertEquals(500, u.payloadText().length());
        assertTrue(u.truncated());
    }

    @Test
    void topicLimit() {
        MqttBrowser.Collector c = new MqttBrowser.Collector();
        for (int i = 0; i < MqttBrowser.MAX_TOPICS + 10; i++) c.message("t/" + i, b("1"), false);
        c.message("t/0", b("2"), false);
        MqttBrowser.Result r = c.result("#", 5);
        assertEquals(MqttBrowser.MAX_TOPICS, r.topics.size());
        assertTrue(r.more);
        assertEquals(MqttBrowser.MAX_TOPICS + 11, r.messages);
    }

    @Test
    void sparkplugMetricsWithAliasesFromBirth() throws Exception {
        MqttBrowser.Collector c = new MqttBrowser.Collector();
        c.message("spBv1.0/Werk/DBIRTH/edge1/z1", SparkplugTest.payload(1L, new SparkplugTest.M("Halle1/Strom", 1L, Sparkplug.DOUBLE, 1.0),
                new SparkplugTest.M("Halle1/Pumpe", 2L, Sparkplug.BOOLEAN, true)), false);
        c.message("spBv1.0/Werk/DDATA/edge1/z1", SparkplugTest.payload(2L, new SparkplugTest.M(null, 1L, Sparkplug.DOUBLE, 2.0)), false);
        MqttBrowser.Result r = c.result("spBv1.0/#", 5);
        MqttBrowser.TopicInfo data = r.topics.get(1);
        assertEquals("spBv1.0/Werk/DDATA/edge1/z1", data.topic);
        assertEquals("SPARKPLUG_B", data.format());
        List<MqttBrowser.Item> metrics = r.metrics(data);
        assertEquals(1, metrics.size());
        assertEquals("Halle1/Strom", metrics.get(0).name);
        assertEquals(2.0, metrics.get(0).value);
        List<MqttBrowser.Item> birth = r.metrics(r.topics.get(0));
        assertEquals(2, birth.size());
        assertEquals("boolean", birth.get(1).type);
    }

    @Test
    void invalidFilterIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> MqttBrowser.browse(MqttSettings.builder().host("broker.example").build(), "a/#/b", 1));
    }
}
