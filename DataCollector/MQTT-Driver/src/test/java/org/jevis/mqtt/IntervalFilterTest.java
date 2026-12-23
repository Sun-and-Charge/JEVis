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

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IntervalFilterTest {

    static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");
    static final DateTime T0 = new DateTime(2026, 12, 1, 10, 0, 0, 0, BERLIN);

    static ParsedValue v(int secondsAfterT0, double value) {
        return new ParsedValue(T0.plusSeconds(secondsAfterT0), value);
    }

    @Test
    void keepsTheLastValueOfEachEndedInterval() {
        IntervalFilter f = new IntervalFilter(60, BERLIN);
        List<ParsedValue> out = f.apply(Arrays.asList(v(5, 1), v(50, 2), v(65, 3), v(119, 4), v(130, 5)), T0.plusSeconds(200).getMillis());
        assertEquals(Arrays.asList(2.0, 4.0, 5.0), values(out));
        assertEquals(T0.plusSeconds(50), out.get(0).timestamp);
    }

    @Test
    void theRunningIntervalIsKeptBackUntilItEnds() {
        IntervalFilter f = new IntervalFilter(900, BERLIN);
        /* 10:00:10 and 10:05 in the running quarter hour (now 10:10): nothing yet */
        assertTrue(f.apply(Arrays.asList(v(10, 1), v(300, 2)), T0.plusMinutes(10).getMillis()).isEmpty());
        assertEquals(2.0, f.pending().value);
        /* 10:12 replaces it; at 10:16 the quarter hour has ended */
        List<ParsedValue> out = f.apply(Collections.singletonList(v(720, 3)), T0.plusMinutes(16).getMillis());
        assertEquals(Collections.singletonList(3.0), values(out));
        assertNull(f.pending());
        /* a late value for the quarter hour already passed on is dropped */
        assertTrue(f.apply(Collections.singletonList(v(800, 9)), T0.plusMinutes(20).getMillis()).isEmpty());
        assertNull(f.pending());
    }

    @Test
    void sameTimestampKeepsTheLaterMessage() {
        IntervalFilter f = new IntervalFilter(60, DateTimeZone.UTC);
        List<ParsedValue> out = f.apply(Arrays.asList(v(10, 1), v(10, 2)), T0.plusMinutes(5).getMillis());
        assertEquals(Collections.singletonList(2.0), values(out));
    }

    @Test
    void intervalsAreAlignedToLocalMidnight() {
        IntervalFilter day = new IntervalFilter(86400, BERLIN);
        DateTime midnight = new DateTime(2026, 12, 2, 0, 0, 0, 0, BERLIN);
        assertEquals(midnight.getMillis(), day.intervalEnd(T0.getMillis()));
        IntervalFilter quarter = new IntervalFilter(900, BERLIN);
        assertEquals(T0.plusMinutes(15).getMillis(), quarter.intervalEnd(T0.plusMinutes(3).getMillis()));
        assertEquals(quarter.interval(T0.getMillis()) + 1, quarter.interval(T0.plusMinutes(15).getMillis()));
    }

    private static List<Double> values(List<ParsedValue> list) {
        Double[] d = new Double[list.size()];
        for (int i = 0; i < d.length; i++) d[i] = (Double) list.get(i).value;
        return Arrays.asList(d);
    }
}
