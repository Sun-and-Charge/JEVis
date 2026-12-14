/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.co2;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

/** Comparison maths: deltas, percentages with 0/null references, year to date, sums (R17). */
public class CompareTest {

    static Double[] months(Double... values) {
        Double[] result = new Double[12];
        System.arraycopy(values, 0, result, 0, values.length);
        return result;
    }

    @Test
    public void deltasAndPercent() {
        assertEquals(10d, Compare.delta(110d, 100d), 1e-9);
        assertEquals(10d, Compare.pct(110d, 100d), 1e-9);
        assertEquals("negative reference: |X|", 10d, Compare.pct(-90d, -100d), 1e-9);
        assertNull("reference 0", Compare.pct(5d, 0d));
        assertEquals(5d, Compare.delta(5d, 0d), 1e-9);
        assertNull(Compare.pct(5d, null));
        assertNull(Compare.pct(null, 5d));
        assertNull(Compare.delta(null, 5d));
        assertNull(Compare.delta(5d, null));
    }

    @Test
    public void yearToDate() {
        Double[] actual = months(100d, 120d, 80d);
        Double[] previous = months(90d, 100d, 100d, 100d, 100d, 100d, 100d, 100d, 100d, 100d, 100d, 100d);
        Double[] target = new Double[12];
        Arrays.fill(target, 95d);
        Double[] est = months(null, 0.5d, null);
        Compare.Result r = Compare.compute(actual, previous, target, est);
        assertEquals(12, r.months.size());
        assertEquals(2, r.lastMonth);
        Compare.Line jan = r.months.get(0);
        assertEquals(10d, jan.deltaPrevious, 1e-9);
        assertEquals(100d / 9, jan.deltaPreviousPct, 1e-9);
        assertEquals(5d, jan.deltaTarget, 1e-9);
        assertNull(jan.est);
        assertEquals(0.5d, r.months.get(1).est, 1e-9);
        Compare.Line apr = r.months.get(3);
        assertNull("no actual value: null, not 0", apr.actual);
        assertEquals(100d, apr.previousYear, 1e-9);
        assertNull(apr.deltaPrevious);
        assertNull(apr.deltaPreviousPct);
        Compare.Line year = r.year;
        assertEquals(300d, year.actual, 1e-9);
        assertEquals("previous year over the same months", 290d, year.previousYear, 1e-9);
        assertEquals(285d, year.target, 1e-9);
        assertEquals(15d, year.deltaTarget, 1e-9);
        assertEquals(15d / 285 * 100, year.deltaTargetPct, 1e-9);
        assertEquals("est weighted by the values", 0.5 * 120 / 300, year.est, 1e-9);
    }

    @Test
    public void missingReferences() {
        Compare.Result r = Compare.compute(months(100d, 50d), months(0d), null, null);
        assertEquals(100d, r.months.get(0).deltaPrevious, 1e-9);
        assertNull("previous year 0", r.months.get(0).deltaPreviousPct);
        assertNull(r.months.get(1).previousYear);
        assertNull(r.months.get(0).target);
        assertNull(r.months.get(0).deltaTargetPct);
        assertNull("February has no previous year: no like-for-like year comparison", r.year.previousYear);
        assertNull(r.year.deltaPrevious);
        assertNull(r.year.target);
        assertNull(r.year.est);

        r = Compare.compute(months(100d, 50d), months(0d, 0d), null, null);
        assertEquals(0d, r.year.previousYear, 1e-9);
        assertEquals(150d, r.year.deltaPrevious, 1e-9);
        assertNull("previous year 0", r.year.deltaPreviousPct);
    }

    @Test
    public void noActualValues() {
        Compare.Result r = Compare.compute(new Double[12], months(1d), months(1d), null);
        assertEquals(-1, r.lastMonth);
        assertNull(r.year.actual);
        assertNull(r.year.previousYear);
        assertNull(r.year.deltaPrevious);
    }

    @Test
    public void sums() {
        Double[] sum = Compare.sum(Arrays.asList(months(1d, null, 3d), months(2d, null), null));
        assertEquals(3d, sum[0], 1e-9);
        assertNull("no row has a value", sum[1]);
        assertEquals(3d, sum[2], 1e-9);
        assertNull("one row without target", Compare.sumAll(Arrays.asList(months(1d), null)));
        assertNull(Compare.sumAll(Collections.emptyList()));
        assertEquals(2d, Compare.sumAll(Arrays.asList(months(1d), months(1d)))[0], 1e-9);
    }

    @Test
    public void runningMonthIsShownButNotCompared() {
        /* December runs until the 14th: half a month against a whole previous December */
        Double[] actual = months(100d, 100d, 100d, 100d, 100d, 100d, 100d, 100d, 100d, 100d, 100d, 40d);
        Double[] previous = months(110d, 110d, 110d, 110d, 110d, 110d, 110d, 110d, 110d, 110d, 110d, 110d);
        Compare.Result r = Compare.compute(actual, previous, previous, null, 11, null, 0);
        Compare.Line december = r.months.get(11);
        assertEquals(Compare.RUNNING, december.status);
        assertEquals("the value is shown", 40d, december.actual, 1e-9);
        assertEquals(110d, december.previousYear, 1e-9);
        assertNull("no deviation for a running month", december.deltaPrevious);
        assertNull(december.deltaPreviousPct);
        assertNull(december.deltaTarget);
        assertNull("single row: no row counts", december.rowCount);
        assertEquals("the year ends with November", 10, r.lastMonth);
        assertEquals(1100d, r.year.actual, 1e-9);
        assertEquals(1210d, r.year.previousYear, 1e-9);
        assertEquals(-10d, r.months.get(0).deltaPrevious, 1e-9);
    }

    @Test
    public void incompleteMonthOfATotal() {
        /* two rows: October and November only one of them has a value */
        Double[] actual = months(10d, 10d, 10d, 10d, 10d, 10d, 10d, 10d, 10d, 4d, 6d, null);
        Double[] previous = months(11d, 11d, 11d, 11d, 11d, 11d, 11d, 11d, 11d, 11d, 11d, 11d);
        int[] present = {2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 0};
        Compare.Result r = Compare.compute(actual, previous, null, null, -1, present, 2);
        assertEquals(Compare.INCOMPLETE, r.months.get(9).status);
        assertEquals(Integer.valueOf(1), r.months.get(9).rowsWithValue);
        assertEquals(Integer.valueOf(2), r.months.get(9).rowCount);
        assertNull(r.months.get(9).deltaPrevious);
        assertNull("complete month", r.months.get(8).status);
        assertEquals(Integer.valueOf(2), r.months.get(8).rowsWithValue);
        assertNull("no value at all: not marked", r.months.get(11).status);
        assertEquals("the year ends with September", 8, r.lastMonth);
        assertEquals(90d, r.year.actual, 1e-9);
        assertEquals(99d, r.year.previousYear, 1e-9);
    }
}
