/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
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

import org.jevis.jedemo.ReplayAdjustments.Adjustment;
import org.jevis.jedemo.ReplayPlanner.Offset;
import org.jevis.jedemo.ReplayPlanner.Sample;
import org.junit.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/** Lasting change of replayed rows from a date (R19 demo of a measure). */
public class ReplayAdjustmentsTest {

    private static final Offset YEAR = Offset.weeks(52);
    private static final List<Adjustment> GAS = Collections.singletonList(new Adjustment(7, "2026-04-01", 0.88));

    private static Instant day(String date) {
        return LocalDate.parse(date).atStartOfDay(ReplayPlanner.ZONE).toInstant().plusSeconds(6 * 3600);
    }

    private static List<Sample> daily(String from, int days, double value) {
        List<Sample> result = new ArrayList<>();
        Instant t = day(from);
        for (int i = 0; i < days; i++) result.add(new Sample(t.plusSeconds(86400L * i), value));
        return result;
    }

    @Test
    public void parsesValidEntriesOnly() {
        List<Adjustment> list = ReplayAdjustments.parse("[{\"row\":7,\"from\":\"2026-04-01\",\"factor\":0.88},"
                + "{\"row\":8,\"from\":\"April\",\"factor\":0.5},{\"row\":9,\"from\":\"2026-01-01\",\"factor\":0},"
                + "{\"row\":10,\"from\":\"2026-01-01\",\"factor\":1.1,\"note\":\"x\"}]");
        assertEquals(2, list.size());
        assertEquals(7, list.get(0).row);
        assertEquals(0.88, list.get(0).factor, 0);
        assertEquals(10, list.get(1).row);
        assertTrue(ReplayAdjustments.parse("").isEmpty());
        assertTrue(ReplayAdjustments.parse("{not json").isEmpty());
        assertEquals(list.size(), ReplayAdjustments.parse(ReplayAdjustments.format(list)).size());
    }

    @Test
    public void scalesIntervalValuesFromTheDateOnly() {
        List<Sample> planned = daily("2026-03-30", 4, 100);
        List<Sample> out = ReplayAdjustments.apply(planned, 100, false, YEAR, GAS);
        assertEquals(100.0, ((Number) out.get(0).getValue()).doubleValue(), 1e-9);
        assertEquals(100.0, ((Number) out.get(1).getValue()).doubleValue(), 1e-9);
        assertEquals(88.0, ((Number) out.get(2).getValue()).doubleValue(), 1e-9);
        assertEquals(88.0, ((Number) out.get(3).getValue()).doubleValue(), 1e-9);
    }

    @Test
    public void notAppliedTwiceOnceTheSourceIsLowered() {
        /* one offset (52 weeks) after the date the source values are already the lowered copies */
        Instant late = day("2026-04-01").plusSeconds(86400L * 7 * 52);
        assertEquals(1.0, ReplayAdjustments.factor(late, YEAR, GAS), 0);
        assertEquals(0.88, ReplayAdjustments.factor(late.minusSeconds(86400), YEAR, GAS), 1e-12);
        assertEquals(1.0, ReplayAdjustments.factor(day("2026-03-31"), YEAR, GAS), 0);
    }

    @Test
    public void countersScaleTheirIncrements() {
        List<Sample> planned = Arrays.asList(new Sample(day("2026-03-31"), 1010.0), new Sample(day("2026-04-01"), 1020.0),
                new Sample(day("2026-04-02"), 1030.0), new Sample(day("2026-04-03"), 1030.0));
        List<Sample> out = ReplayAdjustments.apply(planned, 1000.0, true, YEAR, GAS);
        assertEquals(1010.0, ((Number) out.get(0).getValue()).doubleValue(), 1e-9);
        assertEquals(1018.8, ((Number) out.get(1).getValue()).doubleValue(), 1e-9);
        assertEquals(1027.6, ((Number) out.get(2).getValue()).doubleValue(), 1e-9);
        assertEquals(1027.6, ((Number) out.get(3).getValue()).doubleValue(), 1e-9);
    }

    @Test
    public void otherRowsAndEmptyListsUnchanged() {
        List<Sample> planned = daily("2026-04-02", 3, 50);
        assertSame(planned, ReplayAdjustments.apply(planned, 50, false, YEAR, ReplayAdjustments.of(8, GAS)));
        assertSame(planned, ReplayAdjustments.apply(planned, 50, false, YEAR, Collections.emptyList()));
        assertEquals(1, ReplayAdjustments.of(7, GAS).size());
    }

    @Test
    public void rewriteCorrectsWrittenValuesOnce() {
        List<Sample> written = daily("2026-04-01", 3, 200);
        List<Sample> changed = ReplayAdjustments.rewrite(written, 190, false, GAS.get(0));
        assertEquals(3, changed.size());
        assertEquals(176.0, ((Number) changed.get(0).getValue()).doubleValue(), 1e-9);

        /* a counter: increments since the date ×0.88, readings before untouched */
        List<Sample> counter = Arrays.asList(new Sample(day("2026-04-01"), 110.0), new Sample(day("2026-04-02"), 120.0));
        List<Sample> fixed = ReplayAdjustments.rewrite(counter, 100.0, true, GAS.get(0));
        assertEquals(108.8, ((Number) fixed.get(0).getValue()).doubleValue(), 1e-9);
        assertEquals(117.6, ((Number) fixed.get(1).getValue()).doubleValue(), 1e-9);
    }

    @Test
    public void deterministic() {
        List<Sample> planned = daily("2026-03-25", 20, 33.3);
        List<Sample> a = ReplayAdjustments.apply(planned, 33.3, false, YEAR, GAS);
        List<Sample> b = ReplayAdjustments.apply(planned, 33.3, false, YEAR, GAS);
        for (int i = 0; i < a.size(); i++) assertEquals(a.get(i).getValue(), b.get(i).getValue());
    }
}
