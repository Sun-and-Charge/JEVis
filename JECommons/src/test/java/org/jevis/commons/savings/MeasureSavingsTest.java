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
package org.jevis.commons.savings;

import org.joda.time.LocalDate;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class MeasureSavingsTest {

    static Map<String, Double> months(Object... keyAndValue) {
        Map<String, Double> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyAndValue.length; i += 2) map.put((String) keyAndValue[i], ((Number) keyAndValue[i + 1]).doubleValue());
        return map;
    }

    @Test
    public void monthlySavingsAndCusumWithoutTheRunningMonth() {
        Map<String, Double> expected = months("2026-03", 1200, "2026-04", 1000, "2026-05", 800, "2026-06", 500);
        Map<String, Double> measured = months("2026-03", 1010, "2026-04", 900, "2026-05", 820, "2026-06", 100);
        MeasureSavings.Result r = MeasureSavings.compute(expected, measured, new LocalDate(2026, 3, 1), new LocalDate(2026, 6, 10),
                new LocalDate(2026, 6, 10), new LocalDate[]{new LocalDate(2025, 1, 1), new LocalDate(2026, 1, 1)});
        assertEquals(MeasureSavings.OK, r.status);
        assertEquals(4, r.months.size());
        assertEquals(190, r.months.get(0).saving, 1e-9);
        assertEquals(190d / 1200 * 100, r.months.get(0).savingPct, 1e-9);
        assertEquals(290, r.months.get(1).cumulative, 1e-9);
        assertEquals(270, r.months.get(2).cumulative, 1e-9);
        assertEquals(MeasureSavings.RUNNING, r.months.get(3).status);
        assertNull(r.months.get(3).cumulative);
        assertEquals(270, r.saving, 1e-9);
        assertEquals(270d / 3000 * 100, r.savingPct, 1e-9);
        assertEquals(31 + 30 + 31, r.days);
        assertEquals(270d / 92 * 365, r.perYear, 1e-9);
    }

    @Test
    public void statuses() {
        LocalDate today = new LocalDate(2026, 12, 25);
        assertEquals(MeasureSavings.NOT_STARTED, MeasureSavings.compute(null, null, new LocalDate(2027, 1, 1), today, today, null).status);
        assertEquals(MeasureSavings.NO_DATA, MeasureSavings.compute(new HashMap<>(), new HashMap<>(), new LocalDate(2026, 3, 1), today, today, null).status);
        MeasureSavings.Result outside = MeasureSavings.compute(months("2026-03", 10), months("2026-03", 8), new LocalDate(2026, 3, 1),
                today, today, new LocalDate[]{new LocalDate(2025, 6, 1), new LocalDate(2026, 6, 1)});
        assertEquals(MeasureSavings.MODEL_OUTSIDE, outside.status);
        assertEquals(2, outside.saving, 1e-9);
        assertEquals(MeasureSavings.NO_BASELINE, MeasureSavings.compute(null, null, null, today, today, null).status);
    }

    @Test
    public void monthWithoutValueKeepsTheCusumAndPartialMonthsCountByDays() {
        Map<String, Double> expected = months("2026-03", 100, "2026-05", 100);
        Map<String, Double> measured = months("2026-03", 90, "2026-04", 50, "2026-05", 80);
        MeasureSavings.Result r = MeasureSavings.compute(expected, measured, new LocalDate(2026, 3, 16), new LocalDate(2026, 5, 31),
                new LocalDate(2026, 12, 1), null);
        assertEquals(MeasureSavings.NO_DATA, r.months.get(1).status);
        assertEquals(10, r.months.get(1).cumulative, 1e-9);
        assertEquals(30, r.months.get(2).cumulative, 1e-9);
        assertEquals(16 + 31, r.days);
    }

    @Test
    public void rowBaseline() {
        Map<String, Double> monthly = months("2025-01", 100, "2025-02", 200, "2025-03", 999);
        assertEquals(150, MeasureSavings.baseline(monthly, new LocalDate(2025, 3, 10), 12), 1e-9);
        assertNull(MeasureSavings.baseline(monthly, new LocalDate(2025, 1, 10), 1));
        java.util.Map<String, Double> negative = new java.util.HashMap<>();
        negative.put("2025-02", -20.0);
        assertEquals(0, MeasureSavings.baseline(negative, new LocalDate(2025, 3, 10), 1), 1e-9);
        Map<String, Double> expected = MeasureSavings.rowExpected(310, new LocalDate(2025, 3, 17), new LocalDate(2025, 4, 30));
        assertEquals(150, expected.get("2025-03"), 1e-9);
        assertEquals(310, expected.get("2025-04"), 1e-9);
    }
}
