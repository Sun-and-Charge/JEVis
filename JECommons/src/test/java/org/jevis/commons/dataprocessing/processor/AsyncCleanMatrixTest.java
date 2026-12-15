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
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.*;

import static org.junit.Assert.*;

/**
 * DataProcessor with asynchronous raw rows (raw period PT0S, user 2026-12-15): irregular time stamps (jitter, one long
 * gap, the March DST change) converted to the usual clean periods, as consumption values, counter readings and
 * average values, in the service's batch size and in small batches.
 * <p>
 * Checks: the clean values add up to the raw consumption (counter: last − first reading); no clean value lies before
 * the first raw value (minus one clean period); average values of a constant row stay constant; every clean period
 * between the first and the last raw value has a value when the clean period is longer than the largest raw spacing.
 */
@RunWith(Parameterized.class)
public class AsyncCleanMatrixTest {

    enum Mode {CONSUMPTION, COUNTER, AVERAGE}

    /** mean spacing of the raw values in seconds and the clean periods tried with it */
    enum Density {
        DENSE(20, "PT1M", "PT5M", "PT15M", "PT1H", "P1D"),
        MEDIUM(240, "PT1M", "PT5M", "PT15M", "PT1H", "P1D", "P1W", "P1M"),
        SPARSE(3 * 3600, "PT15M", "PT1H", "P1D", "P1W", "P1M"),
        VERY_SPARSE(2 * 86400, "PT1H", "P1D", "P1W", "P1M");

        final int seconds;
        final String[] clean;

        Density(int seconds, String... clean) {
            this.seconds = seconds;
            this.clean = clean;
        }
    }

    private static final DateTimeZone Z = CleanPipelineHarness.ZONE;

    @Parameterized.Parameters(name = "{0} -> {1} {2} batch {3}")
    public static Collection<Object[]> cases() {
        List<Object[]> list = new ArrayList<>();
        for (Density d : Density.values()) {
            for (String clean : d.clean) {
                for (Mode m : Mode.values()) {
                    list.add(new Object[]{d, clean, m, 50000});
                    list.add(new Object[]{d, clean, m, 997});
                }
            }
        }
        return list;
    }

    private final Density density;
    private final Period cleanPeriod;
    private final Mode mode;
    private final int batchSize;
    private DateTimeZone previousDefault;

    public AsyncCleanMatrixTest(Density density, String clean, Mode mode, int batchSize) {
        this.density = density;
        this.cleanPeriod = Period.parse(clean);
        this.mode = mode;
        this.batchSize = batchSize;
    }

    @Before
    public void zone() {
        previousDefault = DateTimeZone.getDefault();
        DateTimeZone.setDefault(Z);
    }

    @After
    public void restore() {
        DateTimeZone.setDefault(previousDefault);
    }

    /** range of the raw data: about 10000 values at most, over the March DST change */
    private DateTime[] range() {
        switch (density) {
            case DENSE:
                return cleanPeriod.getDays() > 0
                        ? new DateTime[]{new DateTime(2025, 3, 27, 0, 0, Z), new DateTime(2025, 4, 2, 0, 0, Z)}
                        : new DateTime[]{new DateTime(2025, 3, 29, 0, 0, Z), new DateTime(2025, 3, 31, 0, 0, Z)};
            case MEDIUM:
                return cleanPeriod.getMonths() > 0
                        ? new DateTime[]{new DateTime(2025, 2, 1, 0, 0, Z), new DateTime(2025, 5, 1, 0, 0, Z)}
                        : new DateTime[]{new DateTime(2025, 3, 20, 0, 0, Z), new DateTime(2025, 4, 10, 0, 0, Z)};
            default:
                return new DateTime[]{new DateTime(2025, 1, 1, 0, 0, Z), new DateTime(2026, 1, 1, 0, 0, Z)};
        }
    }

    /** irregular time stamps: mean spacing ± 50 %, whole seconds, one gap of 12 spacings in the middle */
    static List<DateTime> stamps(DateTime from, DateTime to, int seconds, long seed) {
        Random random = new Random(seed);
        List<DateTime> list = new ArrayList<>();
        long mid = (from.getMillis() + to.getMillis()) / 2;
        boolean gap = false;
        /* the first value a little after the start, not on a period boundary */
        DateTime t = from.plusSeconds(Math.max(1, seconds / 3));
        while (t.isBefore(to)) {
            list.add(t);
            int step = (int) Math.max(1, Math.round(seconds * (0.5 + random.nextDouble())));
            if (!gap && t.getMillis() > mid) {
                step = seconds * 12;
                gap = true;
            }
            t = t.plusSeconds(step);
        }
        return list;
    }

    @Test
    public void cleanValuesAddUp() throws Exception {
        String only = System.getenv("HARNESS_ONLY");
        if (only != null && !only.isEmpty()) {
            org.junit.Assume.assumeTrue((density + " " + cleanPeriod + " " + mode + " " + batchSize).equals(only));
            System.setProperty("harness.debug", "true");
        }
        DateTime[] r = range();
        List<DateTime> stamps = stamps(r[0], r[1], density.seconds, 42L + density.ordinal());
        List<JEVisSample> raw = new ArrayList<>();
        double total = 0;
        double reading = 1000;
        for (int i = 0; i < stamps.size(); i++) {
            DateTime t = stamps.get(i).withZone(DateTimeZone.UTC);
            double v = 1 + (i % 5);
            switch (mode) {
                case CONSUMPTION:
                    raw.add(new VirtualSample(t, v));
                    total += v;
                    break;
                case COUNTER:
                    if (i > 0) reading += v;
                    raw.add(new VirtualSample(t, reading));
                    break;
                case AVERAGE:
                    raw.add(new VirtualSample(t, 20.0));
                    break;
            }
        }
        if (mode == Mode.COUNTER) total = reading - 1000;

        CleanPipelineHarness harness = new CleanPipelineHarness(raw, Period.ZERO, cleanPeriod, mode == Mode.COUNTER, mode != Mode.AVERAGE, batchSize);
        TreeMap<DateTime, Double> clean = harness.run();
        String label = density + " -> " + cleanPeriod + " " + mode + " batch " + batchSize + " (" + raw.size() + " raw, "
                + harness.batches + " batches, " + clean.size() + " clean" + (harness.readingSplit ? ", reading split" : "");
        StringBuilder ends = new StringBuilder();
        int k = 0;
        for (Map.Entry<DateTime, Double> e : clean.entrySet()) {
            if (k < 2 || k >= clean.size() - 2) ends.append(" ").append(e.getKey().withZone(Z).toString("MM-dd HH:mm")).append("=").append(Math.round(e.getValue() * 1000) / 1000.0);
            if (k == 2 && clean.size() > 4) ends.append(" …");
            k++;
        }
        System.out.println("CASE " + label + "):" + ends);
        assertFalse(label + "): no clean values", clean.isEmpty());

        DateTime first = stamps.get(0);
        DateTime last = stamps.get(stamps.size() - 1);
        List<String> problems = new ArrayList<>();
        DateTime earliestAllowed = first.minus(cleanPeriod).minusMillis(1);
        for (Map.Entry<DateTime, Double> e : clean.headMap(earliestAllowed, false).entrySet()) {
            if (e.getValue() != 0d) problems.add("value " + e.getValue() + " at " + e.getKey().withZone(Z) + " before the first raw value");
        }

        /* the clean periods between the first and the last raw value (complete ones) */
        List<DateTime> periods = new ArrayList<>();
        DateTime p = first.withZone(Z).withTimeAtStartOfDay();
        if (cleanPeriod.getWeeks() > 0) p = p.withDayOfWeek(1);
        if (cleanPeriod.getMonths() > 0) p = p.withDayOfMonth(1);
        while (!p.plus(cleanPeriod).isAfter(first)) p = p.plus(cleanPeriod);
        DateTime firstComplete = p.plus(cleanPeriod);
        for (DateTime q = firstComplete; !q.plus(cleanPeriod).isAfter(last); q = q.plus(cleanPeriod)) periods.add(q);

        /* expected value per complete period */
        /* clean values shorter than a day carry the end of their period, longer ones the start (JEVis convention) */
        boolean endStamped = cleanPeriod.getDays() == 0 && cleanPeriod.getWeeks() == 0 && cleanPeriod.getMonths() == 0;
        Map<DateTime, Double> expected = new LinkedHashMap<>();
        Map<DateTime, DateTime> startOf = new HashMap<>();
        for (DateTime q : periods) {
            DateTime e = q.plus(cleanPeriod);
            double v = 0;
            int inside = 0;
            for (DateTime t : stamps) {
                if (inPeriod(t, q, e, endStamped)) inside++;
            }
            if (mode == Mode.AVERAGE && inside == 0) continue;
            switch (mode) {
                case CONSUMPTION:
                    for (int i = 0; i < stamps.size(); i++) {
                        if (inPeriod(stamps.get(i), q, e, endStamped)) v += raw.get(i).getValueAsDouble();
                    }
                    break;
                case COUNTER:
                    v = interpolate(stamps, raw, e) - interpolate(stamps, raw, q);
                    break;
                case AVERAGE:
                    v = 20;
                    break;
            }
            DateTime key = endStamped ? e : q;
            expected.put(key, v);
            startOf.put(key, q);
        }
        /* consumption: the other convention (end-stamped raw values, (start, end]) for comparison */
        int wrong = 0, empty = 0;
        List<String> examples = new ArrayList<>();
        for (Map.Entry<DateTime, Double> e : expected.entrySet()) {
            Double got = clean.get(e.getKey());
            if (got == null) {
                if (mode == Mode.AVERAGE || Math.abs(e.getValue()) > 1e-9) {
                    empty++;
                    if (examples.size() < 4) examples.add(e.getKey().toString("MM-dd HH:mm") + " empty (exp " + r3(e.getValue()) + ")");
                }
                continue;
            }
            if (Math.abs(got - e.getValue()) > 1e-6 * Math.max(1, Math.abs(e.getValue()))) {
                wrong++;
                if (examples.size() < 4) examples.add(e.getKey().toString("MM-dd HH:mm") + " " + r3(got) + " exp " + r3(e.getValue()));
            }
        }
        double sumGot = 0, sumExp = 0;
        for (Map.Entry<DateTime, Double> e : expected.entrySet()) {
            sumExp += e.getValue();
            Double got = clean.get(e.getKey());
            if (got != null) sumGot += got;
        }
        String summary = "periods " + expected.size() + ", wrong " + wrong
                + ", empty " + empty + ", sum " + r3(sumGot) + " exp " + r3(sumExp) + " " + examples;
        System.out.println("RESULT " + label + "): " + summary);
        if (wrong > 0 || empty > 0) problems.add(summary);
        assertTrue(label + "): " + problems, problems.isEmpty());
    }

    /** sub-daily clean values hold the raw values in (start, end], longer ones those in [start, end) */
    private static boolean inPeriod(DateTime t, DateTime start, DateTime end, boolean endStamped) {
        return endStamped ? t.isAfter(start) && !t.isAfter(end) : !t.isBefore(start) && t.isBefore(end);
    }

    private static double r3(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    /** counter reading at {@code t}, linear between the two readings around it */
    private static double interpolate(List<DateTime> stamps, List<JEVisSample> raw, DateTime t) throws Exception {
        int i = Collections.binarySearch(stamps, t, Comparator.comparingLong(DateTime::getMillis));
        if (i >= 0) return raw.get(i).getValueAsDouble();
        int after = -i - 1;
        DateTime a = stamps.get(after - 1), b = stamps.get(after);
        double va = raw.get(after - 1).getValueAsDouble(), vb = raw.get(after).getValueAsDouble();
        return va + (vb - va) * (t.getMillis() - a.getMillis()) / (double) (b.getMillis() - a.getMillis());
    }
}
