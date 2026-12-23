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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

import static org.jevis.mqtt.MqttRunTest.b;
import static org.jevis.mqtt.MqttRunTest.channel;
import static org.jevis.mqtt.MqttRunTest.connection;
import static org.junit.jupiter.api.Assertions.*;

class MqttSpoolTest {

    @AfterEach
    void resetDirectory() {
        MqttSpool.setDirectory(Paths.get(System.getProperty("user.home"), ".jevis", "mqtt-spool"));
    }

    @Test
    void messagesNotImportedSurviveARestartOfTheCollector(@TempDir Path dir) throws Exception {
        MqttSpool.setDirectory(dir);
        ChannelSettings plain = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null, 0);
        MqttConnection before = connection(Collections.singletonList(plain), 100);
        before.onMessage("werk/halle1/strom", b("5"), false);
        before.onMessage("werk/halle1/strom", b("6"), false);
        before.close();
        MqttSpool.write(1, before.drainAll());
        assertTrue(Files.exists(MqttSpool.file(1)));

        MqttConnection after = connection(Collections.singletonList(plain), 100);
        after.restore(MqttSpool.take(1));
        assertFalse(Files.exists(MqttSpool.file(1)), "read once only");
        after.onMessage("werk/halle1/strom", b("7"), false);
        List<ParsedValue> out = new ArrayList<>();
        MqttRun.process(after, Collections.singletonList(plain), DateTimeZone.UTC, (ch, values) -> out.addAll(values), System.currentTimeMillis());
        assertEquals(Arrays.asList(5.0, 6.0, 7.0), Arrays.asList(out.get(0).value, out.get(1).value, out.get(2).value));
        assertTrue(MqttSpool.take(1).isEmpty());
    }

    @Test
    void sparkplugAliasesAndFlagsAreKept(@TempDir Path dir) throws Exception {
        MqttSpool.setDirectory(dir);
        Map<Long, String> aliases = new HashMap<>();
        aliases.put(1L, "Halle1/Strom");
        MqttMessage m = new MqttMessage("spBv1.0/Werk/DDATA/edge1/zaehler1", new byte[]{1, 2, 3}, 1234L, true, aliases, true);
        MqttSpool.write(9, Collections.singletonMap(4L, Collections.singletonList(m)));
        MqttMessage r = MqttSpool.take(9).get(4L).get(0);
        assertEquals(m.topic, r.topic);
        assertArrayEquals(m.payload, r.payload);
        assertEquals(1234L, r.receivedMillis);
        assertTrue(r.retained);
        assertTrue(r.queued);
        assertEquals("Halle1/Strom", r.aliases.get(1L));
    }

    @Test
    void noMessagesNoFileAndABrokenFileIsSetAside(@TempDir Path dir) throws Exception {
        MqttSpool.setDirectory(dir);
        MqttSpool.write(2, Collections.emptyMap());
        assertFalse(Files.exists(MqttSpool.file(2)));
        Files.write(MqttSpool.file(3), new byte[]{1, 2});
        assertTrue(MqttSpool.take(3).isEmpty());
        assertFalse(Files.exists(MqttSpool.file(3)));
        assertTrue(Files.exists(dir.resolve("3.spool.bad")));
    }

    @Test
    void lateValuesWithoutOwnTimestampAreCountedInTheStatus() {
        ChannelSettings plain = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null, 0);
        MqttConnection c = connection(Collections.singletonList(plain), 100);
        c.requeue(1, Arrays.asList(new MqttMessage("werk/halle1/strom", b("5"), 1000, false, null, true),
                new MqttMessage("werk/halle1/strom", b("6"), 1001, false, null, true),
                new MqttMessage("werk/halle1/strom", b("7"), 5000, false, null, false)));
        MqttRun.Report report = MqttRun.process(c, Collections.singletonList(plain), DateTimeZone.UTC, (ch, values) -> true, System.currentTimeMillis());
        assertEquals(2, report.queuedAtReceiveTime);
        assertFalse(report.hasProblems(), "a note, not a failed run");
        assertTrue(c.statusText(DateTimeZone.UTC).contains("2 values delivered late"), c.statusText(DateTimeZone.UTC));
    }
}
