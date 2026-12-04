/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.alarm;

import org.jevis.commons.alarm.AlarmAcknowledgements.Sample;
import org.jevis.commons.alarm.AlarmAcknowledgements.State;
import org.jevis.commons.json.JsonAlarm;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class AlarmAcknowledgementsTest {

    private static final String A = AlarmKey.of(100, "Value", 1_000, AlarmType.L1);
    private static final String B = AlarmKey.of(100, "Value", 2_000, AlarmType.L1);

    private static Sample ack(long at, String... keys) {
        return new Sample(at, AlarmAcknowledgements.actionJson(true, Arrays.asList(keys)), AlarmAcknowledgements.note(true, "anna"));
    }

    private static Sample undo(long at, String... keys) {
        return new Sample(at, AlarmAcknowledgements.actionJson(false, Arrays.asList(keys)), AlarmAcknowledgements.note(false, "bert"));
    }

    @Test
    public void keyOfALogEntry() {
        JsonAlarm alarm = new JsonAlarm();
        alarm.setObject(100L);
        alarm.setAttribute("Value");
        alarm.setTimeStamp("1970-01-01T00:00:01.000Z");
        alarm.setAlarmType(AlarmType.L1);
        assertEquals(A, AlarmKey.of(alarm));
        assertEquals("100|Value|1000|L1", A);
        assertTrue(AlarmKey.isValid(A));
        assertEquals(Long.valueOf(100), AlarmKey.object(A));
        assertEquals(Long.valueOf(1000), AlarmKey.time(A));
        assertFalse(AlarmKey.isValid("100|Value|x|L1"));
        assertFalse(AlarmKey.isValid("100|Va|lue|1000|L1"));
        alarm.setTimeStamp("kaputt");
        assertNull(AlarmKey.of(alarm));
    }

    @Test
    public void eachAlarmIsAcknowledgedOnItsOwn() {
        AlarmAcknowledgements acks = AlarmAcknowledgements.of(Collections.singletonList(ack(5_000, A)), null);
        State a = acks.state(A, 3_000);
        assertTrue(a.checked);
        assertEquals("anna", a.by);
        assertEquals(Long.valueOf(5_000), a.at);
        assertFalse(acks.state(B, 3_000).checked);
        assertEquals(Collections.singleton(A), acks.acknowledgedKeys());
    }

    @Test
    public void theLatestActionWins() {
        List<Sample> samples = Arrays.asList(undo(7_000, A), ack(5_000, A, B));
        AlarmAcknowledgements acks = AlarmAcknowledgements.of(samples, null);
        assertFalse(acks.state(A, 3_000).checked);
        assertTrue(acks.state(B, 3_000).checked);
    }

    @Test
    public void legacyCheckAcknowledgesWhatWasLoggedBefore() {
        List<Sample> checked = Arrays.asList(new Sample(4_000, "true", "Checked by carl"),
                new Sample(6_000, "false", "Unchecked by jealarm"));
        AlarmAcknowledgements acks = AlarmAcknowledgements.of(null, checked);
        State before = acks.state(A, 3_000);
        assertTrue(before.checked);
        assertEquals("carl", before.by);
        // logged after the check, JEAlarm's false does not reopen the old one
        assertFalse(acks.state(B, 6_000).checked);
        assertEquals(Long.valueOf(4_000), acks.lastLegacyCheck());
    }

    @Test
    public void undoAfterALegacyCheckReopens() {
        AlarmAcknowledgements acks = AlarmAcknowledgements.of(Collections.singletonList(undo(8_000, A)),
                Collections.singletonList(new Sample(4_000, "1", null)));
        assertFalse(acks.state(A, 3_000).checked);
        assertTrue(acks.state(B, 3_000).checked);
        assertNull(acks.state(B, 3_000).by);
    }

    @Test
    public void unreadableSamplesAreIgnored() {
        AlarmAcknowledgements acks = AlarmAcknowledgements.of(Arrays.asList(new Sample(1, "{kaputt", null),
                new Sample(2, "{\"action\":\"other\",\"alarms\":[\"" + A + "\"]}", null)), null);
        assertFalse(acks.state(A, 0).checked);
    }
}
