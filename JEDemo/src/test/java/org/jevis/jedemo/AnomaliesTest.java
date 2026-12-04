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

import org.jevis.jedemo.ReplayPlanner.Sample;
import org.junit.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** Planned deviations in replayed rows (docs/DEMO.md "Anomalies"). */
public class AnomaliesTest {

    /* Wednesday 2026-11-25 is in ISO week 48 (a multiple of 4) */
    private static Instant local(int day, int hour, int minute) {
        return LocalDateTime.of(2026, 11, day, hour, minute).atZone(ReplayPlanner.ZONE).toInstant();
    }

    private static List<Sample> quarterHours(int day, int fromHour, int toHour, double value) {
        List<Sample> result = new ArrayList<>();
        for (int h = fromHour; h < toHour; h++) {
            for (int m = 0; m < 60; m += 15) result.add(new Sample(local(day, h, m), value));
        }
        return result;
    }

    private static List<Anomalies.Anomaly> entry() {
        return Anomalies.parse("[{\"row\": 7, \"factor\": 1.5, \"weekday\": 3, \"from\": \"01:00\", \"to\": \"03:00\", \"everyWeeks\": 4}]");
    }

    @Test
    public void parsesValidEntriesOnly() {
        assertEquals(1, entry().size());
        List<Anomalies.Anomaly> defaults = Anomalies.parse("[{\"row\": 7}]");
        assertEquals(1.6, defaults.get(0).factor, 1e-9);
        assertEquals("01:00", defaults.get(0).from);
        assertTrue(Anomalies.parse("[{\"row\": 7, \"from\": \"05:00\", \"to\": \"04:00\"}, {\"factor\": 2}]").isEmpty());
        assertTrue(Anomalies.parse("not json").isEmpty());
        assertTrue(Anomalies.parse(null).isEmpty());
    }

    @Test
    public void raisesIntervalValuesInTheWindowOnly() {
        List<Sample> planned = quarterHours(25, 0, 4, 10);
        List<Sample> result = Anomalies.apply(planned, 10d, false, entry());
        assertEquals(16, result.size());
        for (Sample s : result) {
            int hour = s.getTimestamp().atZone(ReplayPlanner.ZONE).getHour();
            assertEquals(s.getTimestamp().toString(), hour >= 1 && hour < 3 ? 15 : 10, ((Number) s.getValue()).doubleValue(), 1e-9);
        }
    }

    @Test
    public void otherWeeksAndDaysAreUnchanged() {
        /* Wednesday 2026-11-18 is in week 47, Thursday 2026-11-26 is the wrong weekday */
        List<Sample> week47 = quarterHours(18, 0, 4, 10);
        assertSame(week47, Anomalies.apply(week47, 10d, false, entry()));
        List<Sample> thursday = quarterHours(26, 0, 4, 10);
        assertSame(thursday, Anomalies.apply(thursday, 10d, false, entry()));
        assertSame(week47, Anomalies.apply(week47, 10d, false, new ArrayList<>()));
        /* with weekOffset 3, week 47 (47 % 4 = 3) is a deviation week and week 48 is not */
        List<Anomalies.Anomaly> offset = Anomalies.parse("[{\"row\": 7, \"factor\": 1.5, \"from\": \"01:00\", \"to\": \"03:00\", \"weekOffset\": 3}]");
        assertNotSame(week47, Anomalies.apply(week47, 10d, false, offset));
        List<Sample> week48 = quarterHours(25, 0, 4, 10);
        assertSame(week48, Anomalies.apply(week48, 10d, false, offset));
    }

    @Test
    public void counterKeepsRisingWithScaledIncrements() {
        /* reading +1 per quarter hour from 100; in the window (8 quarter hours) +1.5 */
        List<Sample> planned = new ArrayList<>();
        double reading = 100;
        for (int h = 0; h < 4; h++) {
            for (int m = 0; m < 60; m += 15) planned.add(new Sample(local(25, h, m), ++reading));
        }
        List<Sample> result = Anomalies.apply(planned, 100d, true, entry());
        double previous = 100;
        for (Sample s : result) {
            double v = ((Number) s.getValue()).doubleValue();
            int hour = s.getTimestamp().atZone(ReplayPlanner.ZONE).getHour();
            assertEquals(s.getTimestamp().toString(), hour >= 1 && hour < 3 ? 1.5 : 1, v - previous, 1e-9);
            previous = v;
        }
        assertEquals(116 + 8 * 0.5, previous, 1e-9);
    }
}
