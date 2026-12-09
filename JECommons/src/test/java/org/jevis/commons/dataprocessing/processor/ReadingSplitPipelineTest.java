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
package org.jevis.commons.dataprocessing.processor;

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisSample;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Reading rows through the clean pipeline in batches (R12): off-boundary readings (03.02./06.03.), irregular readings
 * into days, months and quarter hours with the service's batch size and small batches, a meter exchange, summer time,
 * user data, a reference row and a later run after a new reading. Month sums are calculated by hand.
 */
public class ReadingSplitPipelineTest {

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

    private static DateTime d(int y, int m, int day) {
        return new DateTime(y, m, day, 0, 0, Z);
    }

    private static JEVisSample s(DateTime t, double v) {
        return s(t, v, "");
    }

    private static JEVisSample s(DateTime t, double v, String note) {
        VirtualSample sample = new VirtualSample(t.withZone(DateTimeZone.UTC), v);
        sample.setNote(note);
        return sample;
    }

    /** readings of the contract: 10 per day until 06.03., then 1 per hour (839 hours to 10.04. across summer time) */
    private static List<JEVisSample> example() {
        return new ArrayList<>(Arrays.asList(
                s(d(2025, 1, 1), 1000), s(d(2025, 2, 3), 1330), s(d(2025, 3, 6), 1640), s(d(2025, 4, 10), 2479)));
    }

    /** sums of the clean values per local month; values shorter than a day are stamped at their end */
    private static TreeMap<DateTime, Double> perMonth(TreeMap<DateTime, Double> clean, Period cleanPeriod) {
        boolean endStamped = cleanPeriod.getDays() == 0 && cleanPeriod.getWeeks() == 0 && cleanPeriod.getMonths() == 0 && cleanPeriod.getYears() == 0;
        TreeMap<DateTime, Double> months = new TreeMap<>();
        for (Map.Entry<DateTime, Double> e : clean.entrySet()) {
            DateTime t = e.getKey().withZone(Z);
            if (endStamped) t = t.minusMillis(1);
            DateTime month = new DateTime(t.getYear(), t.getMonthOfYear(), 1, 0, 0, Z);
            months.merge(month, e.getValue(), Double::sum);
        }
        return months;
    }

    @Test
    public void contractExampleMonthsDaysQuarterHours() throws Exception {
        Object[][] cases = {
                {Period.months(1), 50000}, {Period.months(1), 3},
                {Period.days(1), 50000}, {Period.days(1), 7},
                {Period.minutes(15), 50000}, {Period.minutes(15), 997},
                {Period.hours(1), 50000}, {Period.hours(1), 100},
        };
        for (Object[] c : cases) {
            Period cleanPeriod = (Period) c[0];
            int batch = (Integer) c[1];
            String label = cleanPeriod + " batch " + batch;
            CleanPipelineHarness h = new CleanPipelineHarness(example(), Period.ZERO, cleanPeriod, true, true, batch);
            TreeMap<DateTime, Double> clean = h.run();
            assertTrue(label, h.readingSplit);
            TreeMap<DateTime, Double> months = perMonth(clean, cleanPeriod);
            /* by hand: January 31 × 10, February 2 × 10 + 26 × 10, March 5 × 10 + 623 hours */
            assertEquals(label, 310, months.get(d(2025, 1, 1)), 1e-6);
            assertEquals(label, 280, months.get(d(2025, 2, 1)), 1e-6);
            assertEquals(label, 673, months.get(d(2025, 3, 1)), 1e-6);
            if (cleanPeriod.getMonths() > 0) {
                /* April is open: the last reading is 10.04. */
                assertNull(label, months.get(d(2025, 4, 1)));
                assertEquals(3, clean.size());
            } else {
                /* 1 per hour until the last reading */
                assertEquals(label, 216, months.get(d(2025, 4, 1)), 1e-6);
                assertFalse(label, clean.lastKey().isAfter(d(2025, 4, 10)));
            }
            if (cleanPeriod.getDays() > 0) {
                assertEquals(label, 23, clean.get(d(2025, 3, 30)), 1e-6);
                assertEquals(label, 10, clean.get(d(2025, 2, 3)), 1e-6);
            }
            for (String note : h.notes.values()) {
                assertTrue(label + " " + note, note.contains("split("));
                assertTrue(label + " " + note, note.contains("scale("));
            }
        }
    }

    @Test
    public void notesOfMonthValues() throws Exception {
        CleanPipelineHarness h = new CleanPipelineHarness(example(), Period.ZERO, Period.months(1), true, true, 50000);
        h.run();
        String feb = h.notes.get(d(2025, 2, 1));
        assertTrue(feb, feb.startsWith("diff,split(100)"));
        assertEquals(1, ValueMarks.of(feb).getEstimatedShare(), 1e-9);
    }

    /**
     * The counter setting starts at the first reading (settings saved on the day of the first reading, R05 demo):
     * the clean period before it is not a counter period, but holds no reading either, so the batch is still split.
     */
    @Test
    public void counterSettingStartsAtTheFirstReading() throws Exception {
        List<JEVisSample> raw = new ArrayList<>(Arrays.asList(
                s(d(2025, 11, 1), 100), s(d(2025, 12, 1), 160), s(d(2026, 1, 1), 250), s(d(2026, 1, 20), 300)));
        CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.months(1), Period.months(1), true, true, 50000);
        h.differentialStart = d(2025, 11, 1);
        TreeMap<DateTime, Double> clean = h.run();
        assertTrue("reading split", h.readingSplit);
        assertEquals(60, clean.get(d(2025, 11, 1)), 1e-6);
        assertEquals(90, clean.get(d(2025, 12, 1)), 1e-6);
        assertFalse(clean.containsKey(d(2026, 1, 1)));
        assertFalse(clean.containsKey(d(2025, 10, 1)));
        assertTrue(h.notes.get(d(2025, 11, 1)), h.notes.get(d(2025, 11, 1)).startsWith("diff,split(0)"));
    }

    /** readings before the counter setting: the batch keeps the former steps */
    @Test
    public void readingsBeforeTheCounterSettingKeepTheFormerSteps() throws Exception {
        List<JEVisSample> raw = new ArrayList<>(Arrays.asList(
                s(d(2025, 10, 1), 40), s(d(2025, 11, 1), 100), s(d(2025, 12, 1), 160)));
        CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.months(1), Period.months(1), true, true, 50000);
        h.differentialStart = d(2025, 11, 1);
        h.run();
        assertFalse("former steps", h.readingSplit);
    }

    @Test
    public void laterRunAfterANewReading() throws Exception {
        List<JEVisSample> raw = example();
        JEVisSample last = raw.remove(raw.size() - 1);
        CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.ZERO, Period.months(1), true, true, 50000);
        TreeMap<DateTime, Double> clean = h.run();
        /* the last reading is 06.03.: March is open */
        assertEquals(2, clean.size());
        assertEquals(280, clean.get(d(2025, 2, 1)), 1e-6);
        raw.add(last);
        h.run(clean);
        assertEquals(3, clean.size());
        assertEquals(673, clean.get(d(2025, 3, 1)), 1e-6);
    }

    @Test
    public void meterExchangeInFebruary() throws Exception {
        DateTime ts = d(2025, 2, 15).plusHours(12);
        List<JEVisSample> raw = new ArrayList<>(Arrays.asList(
                s(d(2025, 1, 1), 1000), s(d(2025, 2, 3), 1330),
                s(ts.minusSeconds(1), 1450, ReadingSplit.NOTE_EXCHANGE), s(ts, 7, ReadingSplit.NOTE_EXCHANGE),
                s(d(2025, 3, 6), 207), s(d(2025, 4, 1), 467)));
        for (int batch : new int[]{50000, 3}) {
            CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.ZERO, Period.months(1), true, true, batch);
            TreeMap<DateTime, Double> clean = h.run();
            /* January 310; February 20 + 120 (old meter 03.02. – 15.02.) + 200 × 13.5/18.5 (new meter); March rest */
            double newMeterFeb = 200 * 13.5 / 18.5;
            assertEquals(310, clean.get(d(2025, 1, 1)), 1e-6);
            assertEquals(20 + 120 + newMeterFeb, clean.get(d(2025, 2, 1)), 1e-6);
            assertEquals(200 - newMeterFeb + 260, clean.get(d(2025, 3, 1)), 1e-6);
            assertTrue(h.notes.get(d(2025, 2, 1)).contains(",mx"));
            assertFalse(h.notes.get(d(2025, 3, 1)).contains("mx"));
        }
        /* days: the exchange day carries the mark, the sum is kept */
        CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.ZERO, Period.days(1), true, true, 10);
        TreeMap<DateTime, Double> clean = h.run();
        assertTrue(h.notes.get(d(2025, 2, 15)).contains("mx"));
        double sum = 0;
        for (double v : clean.values()) sum += v;
        assertEquals(330 + 120 + 200 + 260, sum, 1e-6);
    }

    @Test
    public void irregularReadingsInBatches() throws Exception {
        List<JEVisSample> raw = new ArrayList<>();
        DateTime t = d(2025, 1, 7).plusHours(9).plusMinutes(41);
        double v = 50;
        long seed = 11;
        while (t.isBefore(d(2025, 12, 20))) {
            raw.add(s(t, v));
            seed = (seed * 1103515245 + 12345) & 0x7fffffff;
            t = t.plusMinutes(600 + (int) (seed % 9000));
            v += 1 + (seed % 700) / 10d;
        }
        Object[][] cases = {
                {Period.days(1), 50000}, {Period.days(1), 13},
                {Period.months(1), 50000}, {Period.months(1), 3},
                {Period.minutes(15), 50000}, {Period.minutes(15), 997},
        };
        for (Object[] c : cases) {
            Period cleanPeriod = (Period) c[0];
            int batch = (Integer) c[1];
            String label = cleanPeriod + " batch " + batch;
            CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.ZERO, cleanPeriod, true, true, batch);
            TreeMap<DateTime, Double> clean = h.run();
            /* the first period starts before the first reading and gets the part after it; the sum runs from the
               first reading to the end of the last closed period */
            DateTime lastKey = clean.lastKey().withZone(Z);
            DateTime closedEnd = cleanPeriod.getMinutes() > 0 ? lastKey : lastKey.plus(cleanPeriod);
            double sum = 0;
            for (double x : clean.values()) sum += x;
            assertEquals(label, interpolate(raw, closedEnd) - raw.get(0).getValueAsDouble(), sum, 1e-6);
            /* the next period would end after the last reading */
            assertTrue(label, closedEnd.plus(cleanPeriod).isAfter(raw.get(raw.size() - 1).getTimestamp()));
            assertFalse(label, closedEnd.isAfter(raw.get(raw.size() - 1).getTimestamp()));
        }
    }

    /** raw period of a day, readings at 06:00 instead of midnight: now split, before they were moved */
    @Test
    public void dailyReadingsOffMidnight() throws Exception {
        List<JEVisSample> raw = new ArrayList<>();
        double v = 0;
        for (DateTime t = d(2025, 10, 20).plusHours(6); t.isBefore(d(2025, 11, 3)); t = t.plusDays(1)) {
            raw.add(s(t, v));
            v += 24;
        }
        CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.days(1), Period.days(1), true, true, 50000);
        TreeMap<DateTime, Double> clean = h.run();
        assertTrue(h.readingSplit);
        /* 24 per reading interval: 1 per hour, but the interval 25.10. 06:00 – 26.10. 06:00 has 25 hours (end of
           summer time); 25.10.: 6 hours of the interval before + 18 hours; 26.10. (25 hours): 7 hours until 06:00 +
           18 hours of the next interval */
        double perHour25 = 24d / 25d;
        assertEquals(6 + 18 * perHour25, clean.get(d(2025, 10, 25)), 1e-6);
        assertEquals(7 * perHour25 + 18, clean.get(d(2025, 10, 26)), 1e-6);
        assertEquals(24, clean.get(d(2025, 10, 27)), 1e-6);
        /* the first day gets 18 hours (from 06:00), the last closed day ends before the last reading */
        assertEquals(18, clean.get(d(2025, 10, 20)), 1e-6);
        assertEquals(d(2025, 11, 1), clean.lastKey().withZone(Z));
    }

    @Test
    public void userDataReplacesAReading() throws Exception {
        List<JEVisSample> raw = example();
        CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.ZERO, Period.months(1), true, true, 50000);
        /* the reading of 03.02. corrected by hand to 1363: 11 per day until 03.02., 277 in the 31 days after */
        h.userData.put(d(2025, 2, 3).withZone(DateTimeZone.UTC), new VirtualSample(d(2025, 2, 3), 1363d));
        TreeMap<DateTime, Double> clean = h.run();
        assertEquals(310 + 31, clean.get(d(2025, 1, 1)), 1e-6);
        assertEquals(2 * 11 + 277d * 26 / 31, clean.get(d(2025, 2, 1)), 1e-6);
        assertTrue(h.notes.get(d(2025, 1, 1)).contains("userValue"));
    }

    private static JEVisAttribute referenceAttribute(List<JEVisSample> values) {
        JEVisAttribute attribute = mock(JEVisAttribute.class);
        when(attribute.getSamples(any(DateTime.class), any(DateTime.class))).thenAnswer(inv -> {
            DateTime from = inv.getArgument(0);
            DateTime to = inv.getArgument(1);
            List<JEVisSample> list = new ArrayList<>();
            for (JEVisSample s : values) {
                if (!s.getTimestamp().isBefore(from) && !s.getTimestamp().isAfter(to)) list.add(s);
            }
            return list;
        });
        return attribute;
    }

    @Test
    public void weightedByAReferenceRow() throws Exception {
        /* reference without period (instants at noon): February 1 per day, March 3 per day */
        List<JEVisSample> ref = new ArrayList<>();
        for (DateTime t = d(2025, 1, 1).plusHours(12); t.isBefore(d(2025, 4, 1)); t = t.plusDays(1)) {
            ref.add(new VirtualSample(t, t.getMonthOfYear() == 3 ? 3d : 1d));
        }
        List<JEVisSample> raw = new ArrayList<>(Arrays.asList(
                s(d(2025, 2, 1), 0), s(d(2025, 2, 3), 20), s(d(2025, 3, 6), 430), s(d(2025, 4, 1), 530)));
        CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.ZERO, Period.months(1), true, true, 50000);
        h.reference = referenceAttribute(ref);
        TreeMap<DateTime, Double> clean = h.run();
        /* W(03.02. – 06.03.) = 26 + 15 = 41, c = 410: February 20 + 260, March 150 + 100 */
        assertEquals(280, clean.get(d(2025, 2, 1)), 1e-6);
        assertEquals(250, clean.get(d(2025, 3, 1)), 1e-6);
        assertTrue(h.notes.get(d(2025, 2, 1)), h.notes.get(d(2025, 2, 1)).contains("split(93,w)"));

        /* a reference without values in the range: linear, marked l */
        CleanPipelineHarness empty = new CleanPipelineHarness(raw, Period.ZERO, Period.months(1), true, true, 50000);
        empty.reference = referenceAttribute(new ArrayList<>());
        TreeMap<DateTime, Double> linear = empty.run();
        assertEquals(20 + 410 * 26d / 31d, linear.get(d(2025, 2, 1)), 1e-6);
        assertTrue(empty.notes.get(d(2025, 2, 1)).contains(",l)"));

        /* an unreadable reference: linear without mark */
        JEVisAttribute broken = mock(JEVisAttribute.class);
        when(broken.getSamples(any(DateTime.class), any(DateTime.class))).thenThrow(new IllegalStateException("no access"));
        CleanPipelineHarness unreadable = new CleanPipelineHarness(raw, Period.ZERO, Period.months(1), true, true, 50000);
        unreadable.reference = broken;
        TreeMap<DateTime, Double> plain = unreadable.run();
        assertEquals(20 + 410 * 26d / 31d, plain.get(d(2025, 2, 1)), 1e-6);
        String note = unreadable.notes.get(d(2025, 2, 1));
        assertTrue(note, note.matches(".*split\\(\\d+\\).*"));
    }

    @Test
    public void quarterHourCountersKeepTheOldPath() throws Exception {
        List<JEVisSample> raw = new ArrayList<>();
        double v = 0;
        for (DateTime t = d(2025, 3, 1); !t.isAfter(d(2025, 3, 3)); t = t.plusMinutes(15)) {
            raw.add(s(t, v));
            v += 1;
        }
        CleanPipelineHarness h = new CleanPipelineHarness(raw, Period.minutes(15), Period.days(1), true, true, 50000);
        TreeMap<DateTime, Double> clean = h.run();
        assertFalse(h.readingSplit);
        assertEquals(96, clean.get(d(2025, 3, 1)), 1e-6);
    }

    private static double interpolate(List<JEVisSample> raw, DateTime t) throws Exception {
        for (int i = 0; i + 1 < raw.size(); i++) {
            JEVisSample a = raw.get(i), b = raw.get(i + 1);
            if (!a.getTimestamp().isAfter(t) && !b.getTimestamp().isBefore(t)) {
                return a.getValueAsDouble() + (b.getValueAsDouble() - a.getValueAsDouble())
                        * (t.getMillis() - a.getTimestamp().getMillis()) / (double) (b.getTimestamp().getMillis() - a.getTimestamp().getMillis());
            }
        }
        throw new IllegalArgumentException("no readings around " + t);
    }
}
