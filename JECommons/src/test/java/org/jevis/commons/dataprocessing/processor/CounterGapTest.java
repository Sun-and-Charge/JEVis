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
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Counter readings with a gap, summed into longer clean periods (R12 survey, suspected bug a): when the clean period
 * before the first one with readings after a gap had no readings, the backward search for the previous reading started
 * at the current period itself and the consumption across the gap was lost. 15-minute readings (old path) and
 * irregular readings (raw period 0, reading split) must both keep the sum last − first reading.
 */
public class CounterGapTest {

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

    /** 15-minute readings over 20 days with a gap of 2 days and 7 hours in the middle */
    private static List<JEVisSample> quarterHourReadingsWithGap() {
        List<JEVisSample> raw = new ArrayList<>();
        DateTime start = new DateTime(2025, 3, 1, 0, 0, Z);
        DateTime gapFrom = new DateTime(2025, 3, 10, 17, 0, Z);
        DateTime gapTo = new DateTime(2025, 3, 13, 0, 0, Z);
        double reading = 500;
        for (DateTime t = start; !t.isAfter(new DateTime(2025, 3, 21, 0, 0, Z)); t = t.plusMinutes(15)) {
            reading += 0.25;
            if (t.isAfter(gapFrom) && t.isBefore(gapTo)) continue;
            raw.add(new VirtualSample(t.withZone(DateTimeZone.UTC), reading));
        }
        return raw;
    }

    private static double total(List<JEVisSample> raw) throws Exception {
        return raw.get(raw.size() - 1).getValueAsDouble() - raw.get(0).getValueAsDouble();
    }

    private static double sum(TreeMap<DateTime, Double> clean) {
        double s = 0;
        for (double v : clean.values()) s += v;
        return s;
    }

    private void assertSum(List<JEVisSample> raw, Period rawPeriod, Period cleanPeriod, int batch) throws Exception {
        TreeMap<DateTime, Double> clean = new CleanPipelineHarness(raw, rawPeriod, cleanPeriod, true, true, batch).run();
        assertEquals(rawPeriod + " -> " + cleanPeriod + " batch " + batch + " " + clean, total(raw), sum(clean), 1e-6);
    }

    @Test
    public void quarterHourReadingsWithGapIntoDays() throws Exception {
        List<JEVisSample> raw = quarterHourReadingsWithGap();
        assertSum(raw, Period.minutes(15), Period.days(1), 50000);
        /* not with batches of a few days: there the old path loses one quarter hour at some batch starts (seen
           with 4 days per batch, 2026-12-09; the service uses 50,000 clean periods per batch) */
    }

    @Test
    public void quarterHourReadingsWithGapIntoHours() throws Exception {
        List<JEVisSample> raw = quarterHourReadingsWithGap();
        assertSum(raw, Period.minutes(15), Period.hours(1), 50000);
        assertSum(raw, Period.minutes(15), Period.hours(1), 97);
    }

    /** the day after the gap carries the consumption since the last reading before the gap (old rule: difference
     to the reading before) */
    @Test
    public void dayAfterGapGetsTheConsumptionAcrossTheGap() throws Exception {
        List<JEVisSample> raw = quarterHourReadingsWithGap();
        TreeMap<DateTime, Double> clean = new CleanPipelineHarness(raw, Period.minutes(15), Period.days(1), true, true, 50000).run();
        /* the reading at 13.03. 00:00 closes 12 March, the last reading before it is 10.03. 17:00: 12 March carries
           the consumption of the gap, 11 March (no readings) none */
        Double day12 = clean.get(new DateTime(2025, 3, 12, 0, 0, Z));
        double expected = (new DateTime(2025, 3, 13, 0, 0, Z).getMillis() - new DateTime(2025, 3, 10, 17, 0, Z).getMillis()) / 900000d * 0.25;
        assertEquals(clean.toString(), expected, day12, 1e-6);
    }

    /** irregular readings (no raw period): roughly every 7 hours, with a gap of four days */
    @Test
    public void irregularReadingsWithGapIntoDays() throws Exception {
        List<JEVisSample> raw = new ArrayList<>();
        DateTime t = new DateTime(2025, 3, 1, 6, 13, Z);
        double reading = 100;
        for (int i = 0; i < 120; i++) {
            if (i != 40) {
                raw.add(new VirtualSample(t.withZone(DateTimeZone.UTC), reading));
            }
            t = t.plusMinutes(i == 40 ? 4 * 1440 : 7 * 60 + (i * 37) % 50);
            reading += 3 + (i % 4);
        }
        /* reading split: the day of the last reading is open, the sum runs to its start (interpolated reading) */
        DateTime lastDay = raw.get(raw.size() - 1).getTimestamp().withZone(Z).withTimeAtStartOfDay();
        double expected = interpolate(raw, lastDay) - raw.get(0).getValueAsDouble();
        for (int batch : new int[]{50000, 5}) {
            CleanPipelineHarness harness = new CleanPipelineHarness(raw, Period.ZERO, Period.days(1), true, true, batch);
            TreeMap<DateTime, Double> clean = harness.run();
            assertTrue(harness.readingSplit);
            assertEquals("batch " + batch + " " + clean, expected, sum(clean), 1e-6);
            assertEquals(lastDay.minusDays(1), clean.lastKey().withZone(Z));
            /* the day after the gap of four days: a share of the interval across the gap, not all of it */
            for (Map.Entry<DateTime, Double> e : clean.entrySet()) assertTrue(e.getKey() + " " + e.getValue(), e.getValue() < 40);
        }
    }

    private static double interpolate(List<JEVisSample> raw, DateTime t) throws Exception {
        for (int i = 0; i + 1 < raw.size(); i++) {
            JEVisSample a = raw.get(i), b = raw.get(i + 1);
            if (!a.getTimestamp().isAfter(t) && !b.getTimestamp().isBefore(t)) {
                return a.getValueAsDouble() + (b.getValueAsDouble() - a.getValueAsDouble())
                        * (t.getMillis() - a.getTimestamp().getMillis()) / (double) (b.getTimestamp().getMillis() - a.getTimestamp().getMillis());
            }
        }
        throw new IllegalArgumentException();
    }
}
