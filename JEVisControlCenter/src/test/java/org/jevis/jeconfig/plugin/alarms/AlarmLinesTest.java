/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.alarms;

import org.jevis.commons.alarm.AlarmAcknowledgements;
import org.jevis.commons.alarm.AlarmType;
import org.jevis.commons.json.JsonAlarm;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class AlarmLinesTest {

    private static final long CONFIG_A = 100, CONFIG_B = 200;
    private static final DateTime T1 = new DateTime(2026, 11, 2, 8, 0, DateTimeZone.UTC);
    private static final DateTime T2 = new DateTime(2026, 11, 2, 9, 0, DateTimeZone.UTC);

    private static JsonAlarm alarm(long object, DateTime time, AlarmType type) {
        JsonAlarm json = new JsonAlarm();
        json.setObject(object);
        json.setAttribute("Value");
        json.setTimeStamp(time.toString());
        json.setAlarmType(type);
        return json;
    }

    private static AlarmLines.Entry entry(long configuration, DateTime logged, JsonAlarm json) {
        return new AlarmLines.Entry(configuration, logged.getMillis(), json);
    }

    private static AlarmAcknowledgements acks(String action, DateTime at, String note, String... keys) {
        return AlarmAcknowledgements.of(Collections.singletonList(new AlarmAcknowledgements.Sample(at.getMillis(),
                AlarmAcknowledgements.actionJson(AlarmAcknowledgements.ACK.equals(action), Arrays.asList(keys)), note)), null);
    }

    @Test
    public void sameAlarmOfTwoConfigurationsIsOneLine() {
        List<AlarmLines.Entry> entries = Arrays.asList(
                entry(CONFIG_A, T1.plusHours(2), alarm(1, T1, AlarmType.L1)),
                entry(CONFIG_B, T1.plusHours(1), alarm(1, T1, AlarmType.L1)),
                entry(CONFIG_B, T2.plusHours(1), alarm(1, T2, AlarmType.L1)));
        List<AlarmLines.Line> lines = AlarmLines.lines(entries, Collections.emptyMap());
        assertEquals(2, lines.size());
        assertEquals(T2.getMillis(), lines.get(0).millis);
        AlarmLines.Line merged = lines.get(1);
        assertEquals(Arrays.asList(CONFIG_A, CONFIG_B), new ArrayList<>(merged.states.keySet()));
        assertEquals("earliest log sample", T1.plusHours(1).getMillis(), merged.logged);
        assertFalse(merged.checked());
    }

    @Test
    public void otherTypeOrRowIsAnotherLine() {
        List<AlarmLines.Entry> entries = Arrays.asList(
                entry(CONFIG_A, T2, alarm(1, T1, AlarmType.L1)),
                entry(CONFIG_A, T2, alarm(1, T1, AlarmType.L2)),
                entry(CONFIG_A, T2, alarm(2, T1, AlarmType.L1)));
        assertEquals(3, AlarmLines.lines(entries, Collections.emptyMap()).size());
    }

    @Test
    public void lineIsCheckedWhenEveryConfigurationAcknowledgedIt() {
        JsonAlarm json = alarm(1, T1, AlarmType.L1);
        String key = AlarmLines.key(json);
        List<AlarmLines.Entry> entries = Arrays.asList(entry(CONFIG_A, T1, json), entry(CONFIG_B, T1, json));

        Map<Long, AlarmAcknowledgements> acks = new HashMap<>();
        acks.put(CONFIG_A, acks(AlarmAcknowledgements.ACK, T2, "Checked by alice", key));
        AlarmLines.Line line = AlarmLines.lines(entries, acks).get(0);
        assertFalse(line.checked());
        assertTrue(line.states.get(CONFIG_A).checked);
        assertEquals("alice", line.states.get(CONFIG_A).by);
        assertEquals(Long.valueOf(T2.getMillis()), line.states.get(CONFIG_A).at);
        assertFalse(line.states.get(CONFIG_B).checked);
        assertTrue(AlarmLines.matches(line, AlarmLines.OPEN));
        assertFalse(AlarmLines.matches(line, AlarmLines.CHECKED));

        acks.put(CONFIG_B, acks(AlarmAcknowledgements.ACK, T2, "Checked by bob", key));
        line = AlarmLines.lines(entries, acks).get(0);
        assertTrue(line.checked());
        assertTrue(AlarmLines.matches(line, AlarmLines.CHECKED));
        assertTrue(AlarmLines.matches(line, AlarmLines.ALL));
    }

    @Test
    public void legacyCheckedAcknowledgesEarlierLogsOnly() {
        JsonAlarm old = alarm(1, T1, AlarmType.L1);
        JsonAlarm young = alarm(1, T2, AlarmType.L1);
        List<AlarmLines.Entry> entries = Arrays.asList(entry(CONFIG_A, T1, old), entry(CONFIG_A, T2.plusMinutes(5), young));
        Map<Long, AlarmAcknowledgements> acks = Collections.singletonMap(CONFIG_A, AlarmAcknowledgements.of(null,
                Collections.singletonList(new AlarmAcknowledgements.Sample(T1.plusMinutes(30).getMillis(), "true", "Checked by carol"))));
        List<AlarmLines.Line> lines = AlarmLines.lines(entries, acks);
        assertFalse("logged after the check", lines.get(0).checked());
        assertTrue(lines.get(1).checked());
        assertEquals("carol", lines.get(1).states.get(CONFIG_A).by);
    }

    @Test
    public void openKeysPerConfigurationForConfirmAll() {
        JsonAlarm a = alarm(1, T1, AlarmType.L1), b = alarm(2, T1, AlarmType.L1);
        List<AlarmLines.Entry> entries = Arrays.asList(entry(CONFIG_A, T1, a), entry(CONFIG_B, T1, a), entry(CONFIG_B, T1, b));
        Map<Long, AlarmAcknowledgements> acks = Collections.singletonMap(CONFIG_A,
                acks(AlarmAcknowledgements.ACK, T2, "Checked by alice", AlarmLines.key(a)));
        List<AlarmLines.Line> lines = AlarmLines.lines(entries, acks);
        Map<Long, List<String>> open = AlarmLines.openKeys(lines, new HashSet<>(Arrays.asList(CONFIG_A, CONFIG_B)));
        assertFalse(open.containsKey(CONFIG_A));
        assertEquals(new HashSet<>(Arrays.asList(AlarmLines.key(a), AlarmLines.key(b))), new HashSet<>(open.get(CONFIG_B)));

        assertTrue(AlarmLines.openKeys(lines, Collections.singleton(CONFIG_A)).isEmpty());
    }

    @Test
    public void localAcknowledgementUpdatesTheLine() {
        JsonAlarm json = alarm(1, T1, AlarmType.L1);
        AlarmLines.Line line = AlarmLines.lines(Collections.singletonList(entry(CONFIG_A, T1, json)), Collections.emptyMap()).get(0);
        line.states.get(CONFIG_A).set(true, "dave", T2.getMillis());
        assertTrue(line.checked());
        line.states.get(CONFIG_A).set(false, "dave", T2.getMillis());
        assertFalse(line.checked());
        assertNull(line.states.get(CONFIG_A).by);
    }

    @Test
    public void entriesWithoutValidTimeAreSkipped() {
        JsonAlarm json = alarm(1, T1, AlarmType.L1);
        json.setTimeStamp("not a time");
        assertNull(AlarmLines.key(json));
        assertTrue(AlarmLines.lines(Collections.singletonList(entry(CONFIG_A, T1, json)), Collections.emptyMap()).isEmpty());
    }
}
