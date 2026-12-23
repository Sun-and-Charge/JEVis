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

import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Routing, buffering and one run without a broker (messages handed to the connection directly). */
class MqttRunTest {

    static ChannelSettings channel(long id, String topic, ChannelSettings.Format format, String path, long interval) {
        return new ChannelSettings(id, "Kanal " + id, topic, format, path, null, null, interval, null, id + "00:Value", false);
    }

    static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** a connection that is never started: messages go in through onMessage */
    static MqttConnection connection(List<ChannelSettings> channels, int capacity) {
        MqttConnection c = new MqttConnection(1, MqttSettings.builder().host("broker.example").build(), capacity);
        c.updateChannels(channels);
        return c;
    }

    @Test
    void messagesGoToEveryMatchingChannel() {
        ChannelSettings strom = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null, 0);
        ChannelSettings alle = channel(2, "werk/+/strom", ChannelSettings.Format.PLAIN, null, 0);
        MqttConnection c = connection(Arrays.asList(strom, alle), 100);
        assertEquals("werk/+/strom", c.subscriptionFingerprint());
        c.onMessage("werk/halle1/strom", b("1"), false);
        c.onMessage("werk/halle2/strom", b("2"), false);
        c.onMessage("lager/temp", b("3"), false);
        assertEquals(1, c.drain(1).size());
        assertEquals(2, c.drain(2).size());
        assertEquals(0, c.drain(2).size());
        assertEquals(1, c.takeUnmatched());
    }

    @Test
    void channelChangesUpdateRoutesAndSubscriptions() {
        ChannelSettings a = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null, 0);
        ChannelSettings b = channel(2, "lager/temp", ChannelSettings.Format.PLAIN, null, 0);
        MqttConnection c = connection(Arrays.asList(a, b), 100);
        String before = c.subscriptionFingerprint();
        c.onMessage("lager/temp", b("1"), false);
        c.updateChannels(Collections.singletonList(a));
        assertNotEquals(before, c.subscriptionFingerprint());
        assertEquals("werk/halle1/strom", c.subscriptionFingerprint());
        assertTrue(c.drain(2).isEmpty(), "the buffer of a removed channel is dropped");
        c.onMessage("lager/temp", b("2"), false);
        assertEquals(1, c.takeUnmatched());
        /* an invalid channel is not routed */
        c.updateChannels(Arrays.asList(a, channel(3, "werk/#/x", ChannelSettings.Format.PLAIN, null, 0)));
        assertEquals("werk/halle1/strom", c.subscriptionFingerprint());
    }

    @Test
    void fullBufferDropsTheOldest() {
        ChannelBuffer buffer = new ChannelBuffer(3);
        for (int i = 1; i <= 5; i++) buffer.add(new MqttMessage("t", b(String.valueOf(i)), i));
        List<MqttMessage> drained = buffer.drain();
        assertEquals(3, drained.size());
        assertEquals("3", new String(drained.get(0).payload, StandardCharsets.UTF_8));
        assertEquals(2, buffer.takeDropped());
        assertEquals(0, buffer.takeDropped());
        buffer.add(new MqttMessage("t", b("6"), 6));
        buffer.requeue(drained);
        assertEquals(3, buffer.size());
        assertEquals(1, buffer.takeDropped());
        assertEquals("4", new String(buffer.drain().get(0).payload, StandardCharsets.UTF_8));
    }

    @Test
    void runImportsParsesAndReports() {
        ChannelSettings json = channel(1, "werk/halle1/strom", ChannelSettings.Format.JSON, "ENERGY.Total", 0);
        ChannelSettings noTarget = new ChannelSettings(2, "Ohne Ziel", "werk/x", ChannelSettings.Format.PLAIN, null, null, null, 0, null, null, false);
        MqttConnection c = connection(Arrays.asList(json, noTarget), 2);
        c.onMessage("werk/halle1/strom", b("{\"ENERGY\":{\"Total\":1}}"), false);
        c.onMessage("werk/halle1/strom", b("{\"ENERGY\":{\"Today\":1}}"), false);
        c.onMessage("werk/halle1/strom", b("{\"ENERGY\":{\"Total\":3}}"), false);
        Map<Long, List<ParsedValue>> imported = new HashMap<>();
        MqttRun.Report report = MqttRun.process(c, Arrays.asList(json, noTarget), DateTimeZone.UTC, (ch, values) -> {
            imported.computeIfAbsent(ch.id, k -> new ArrayList<>()).addAll(values);
            return true;
        }, System.currentTimeMillis());
        assertEquals(1, imported.get(1L).size(), "the first message was dropped (buffer of 2), the second could not be read");
        assertEquals(3.0, imported.get(1L).get(0).value);
        assertEquals(1, report.imported);
        assertEquals(1, report.unreadable);
        assertEquals(1, report.dropped);
        assertTrue(report.hasProblems());
        String summary = report.summary();
        assertTrue(summary.startsWith("1 message could not be read, 1 message dropped (buffer full), e.g. Kanal 1 (1): value path 'ENERGY.Total' not found"), summary);
        assertTrue(summary.endsWith("(+1 more channels)"), summary);
    }

    @Test
    void failedImportKeepsTheMessages() {
        ChannelSettings plain = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null, 0);
        MqttConnection c = connection(Collections.singletonList(plain), 100);
        c.onMessage("werk/halle1/strom", b("5"), false);
        MqttRun.Report report = MqttRun.process(c, Collections.singletonList(plain), DateTimeZone.UTC, (ch, values) -> false, System.currentTimeMillis());
        assertEquals(1, report.failedImports);
        assertEquals("1 import failed, e.g. Kanal 1 (1): import into the target failed", report.summary());
        List<ParsedValue> again = new ArrayList<>();
        report = MqttRun.process(c, Collections.singletonList(plain), DateTimeZone.UTC, (ch, values) -> again.addAll(values), System.currentTimeMillis());
        assertFalse(report.hasProblems());
        assertEquals(1, again.size());
    }

    @Test
    void minimumIntervalAcrossRuns() {
        ChannelSettings plain = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null, 3600);
        MqttConnection c = connection(Collections.singletonList(plain), 100);
        c.onMessage("werk/halle1/strom", b("5"), false);
        c.onMessage("werk/halle1/strom", b("6"), false);
        List<ParsedValue> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        MqttRun.process(c, Collections.singletonList(plain), DateTimeZone.UTC, (ch, values) -> out.addAll(values), now);
        assertTrue(out.isEmpty(), "the running hour is kept back");
        MqttRun.process(c, Collections.singletonList(plain), DateTimeZone.UTC, (ch, values) -> out.addAll(values), now + 3_600_000);
        assertEquals(1, out.size());
        assertEquals(6.0, out.get(0).value);
    }

    @Test
    void failedImportWithMinimumIntervalKeepsTheValues() {
        ChannelSettings plain = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null, 3600);
        MqttConnection c = connection(Collections.singletonList(plain), 100);
        c.onMessage("werk/halle1/strom", b("5"), false);
        long now = System.currentTimeMillis();
        MqttRun.Report report = MqttRun.process(c, Collections.singletonList(plain), DateTimeZone.UTC, (ch, values) -> false, now + 3_600_000);
        assertEquals(1, report.failedImports);
        List<ParsedValue> out = new ArrayList<>();
        report = MqttRun.process(c, Collections.singletonList(plain), DateTimeZone.UTC, (ch, values) -> out.addAll(values), now + 3_600_000);
        assertFalse(report.hasProblems());
        assertEquals(1, out.size(), "the value of the ended hour is imported on the next run");
        assertEquals(5.0, out.get(0).value);
    }

    @Test
    void newConnectionTakesOverTheBufferedMessages() {
        ChannelSettings plain = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null, 0);
        MqttConnection old = connection(Collections.singletonList(plain), 100);
        old.onMessage("werk/halle1/strom", b("5"), false);
        old.onMessage("werk/halle1/strom", b("6"), false);
        old.close();
        MqttConnection replacement = connection(Collections.singletonList(plain), 100);
        replacement.adopt(old);
        List<ParsedValue> out = new ArrayList<>();
        MqttRun.process(replacement, Collections.singletonList(plain), DateTimeZone.UTC, (ch, values) -> out.addAll(values), System.currentTimeMillis());
        assertEquals(2, out.size());
        assertEquals(5.0, out.get(0).value);
        assertEquals(6.0, out.get(1).value);
    }

    @Test
    void sparkplugBirthAliasesAreKeptForLaterData() throws Exception {
        ChannelSettings sp = new ChannelSettings(1, "Strom", "spBv1.0/Werk/DDATA/edge1/z1", ChannelSettings.Format.SPARKPLUG_B,
                null, null, null, 0, "Strom", "100:Value", false);
        MqttConnection c = connection(Collections.singletonList(sp), 100);
        assertEquals("spBv1.0/Werk/DBIRTH/edge1/z1\nspBv1.0/Werk/DDATA/edge1/z1", c.subscriptionFingerprint());
        c.onMessage("spBv1.0/Werk/DBIRTH/edge1/z1", SparkplugTest.payload(1000L, new SparkplugTest.M("Strom", 4L, Sparkplug.DOUBLE, 1.0)), false);
        c.onMessage("spBv1.0/Werk/DDATA/edge1/z1", SparkplugTest.payload(2000L, new SparkplugTest.M(null, 4L, Sparkplug.DOUBLE, 2.0)), false);
        List<ParsedValue> out = new ArrayList<>();
        MqttRun.process(c, Collections.singletonList(sp), DateTimeZone.UTC, (ch, values) -> out.addAll(values), System.currentTimeMillis());
        assertEquals(2, out.size());
        assertEquals(2.0, out.get(1).value);
        assertEquals(2000L, out.get(1).timestamp.getMillis());
    }
}
