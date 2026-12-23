/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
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
package org.jevis.commons.dataprocessing.processor;

import org.jevis.api.JEVisSample;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;

/** Monthly rows that get one new value per month: every service run must bring the clean data up to the newest month. */
public class MonthlyIncrementalTest {

    private static final DateTimeZone Z = CleanPipelineHarness.ZONE;
    private DateTimeZone previousDefault;

    @Before
    public void zone() {
        previousDefault = DateTimeZone.getDefault();
        DateTimeZone.setDefault(Z);
    }

    @After
    public void restore() {
        DateTimeZone.setDefault(previousDefault);
    }

    private static DateTime month(int i) {
        return new DateTime(2025, 1, 1, 0, 0, Z).plusMonths(i);
    }

    private static DateTime utc(DateTime t) {
        return t.withZone(DateTimeZone.UTC);
    }

    @Test
    public void consumptionValuesReachTheNewestMonthOnEveryRun() throws Exception {
        List<JEVisSample> raw = new ArrayList<>();
        TreeMap<DateTime, Double> clean = new TreeMap<>();
        for (int i = 0; i < 24; i++) {
            raw.add(new VirtualSample(utc(month(i)), 100d + i));
            if (i < 6) continue;
            new CleanPipelineHarness(raw, Period.months(1), Period.months(1), false, true, 50000).run(clean);
            assertEquals("after the value of " + month(i), utc(month(i)), clean.lastKey());
            assertEquals(100d + i, clean.get(utc(month(i))), 1e-9);
        }
    }

    @Test
    public void counterReadingsReachTheLastCompleteMonthOnEveryRun() throws Exception {
        List<JEVisSample> raw = new ArrayList<>();
        TreeMap<DateTime, Double> clean = new TreeMap<>();
        double reading = 5000;
        for (int i = 0; i < 24; i++) {
            raw.add(new VirtualSample(utc(month(i)), reading));
            reading += 100 + i;
            if (i < 6) continue;
            new CleanPipelineHarness(raw, Period.months(1), Period.months(1), true, true, 50000).run(clean);
            assertEquals("after the reading of " + month(i), utc(month(i - 1)), clean.lastKey());
            assertEquals(100d + i - 1, clean.get(utc(month(i - 1))), 1e-9);
        }
    }
}
