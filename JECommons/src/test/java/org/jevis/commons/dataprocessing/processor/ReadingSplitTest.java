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

import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.dataprocessing.processor.ReadingSplit.Reading;
import org.jevis.commons.dataprocessing.processor.ReadingSplit.Result;
import org.jevis.commons.dataprocessing.processor.ReadingSplit.Slot;
import org.jevis.commons.dataprocessing.processor.ReadingSplit.Span;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/**
 * The pure distribution of counter readings to clean periods (R12, docs/DATA-PROCESSING.md "Readings split
 * day-exactly"). Values are calculated by hand in the comments.
 */
public class ReadingSplitTest {

    private static final DateTimeZone Z = DateTimeZone.forID("Europe/Berlin");
    private static final double EPS = 1e-9;

    private static DateTime d(int y, int m, int day) {
        return new DateTime(y, m, day, 0, 0, Z);
    }

    private static Reading r(DateTime t, double v) {
        return new Reading(t, v, "");
    }

    private static Reading r(DateTime t, double v, String note) {
        return new Reading(t, v, note);
    }

    private static List<Slot> months(int year, int from, int count) {
        return ReadingSplit.slots(d(year, from, 1), d(year, from, 1).plusMonths(count), Period.months(1), Z);
    }

    private static List<Result> split(List<Reading> readings, List<Slot> slots) {
        return new ReadingSplit(Z).split(readings, slots, null);
    }

    private static double sum(List<Result> results) {
        double s = 0;
        for (Result r : results) if (r.getValue() != null) s += r.getValue();
        return s;
    }

    /** the example of the contract: readings on 03.02. and 06.03. (10 per day), then 1 per hour across summer time */
    private static List<Reading> example() {
        return Arrays.asList(
                r(d(2025, 1, 1), 1000),
                /* 01.01. – 03.02.: 33 days, 330 */
                r(d(2025, 2, 3), 1330),
                /* 03.02. – 06.03.: 31 days, 310 */
                r(d(2025, 3, 6), 1640),
                /* 06.03. – 10.04.: 35 days − 1 hour (30.03.) = 839 hours, 839 */
                r(d(2025, 4, 10), 2479));
    }

    @Test
    public void monthsOfTheContractExample() {
        List<Result> res = split(example(), months(2025, 1, 4));
        /* January 31 × 10; February 2 × 10 + 26 × 10; March 5 × 10 + 623 hours (06.03. – 01.04. without the lost hour) */
        assertEquals(310, res.get(0).getValue(), EPS);
        assertEquals(280, res.get(1).getValue(), EPS);
        assertEquals(673, res.get(2).getValue(), EPS);
        /* April: the last reading is 10.04., the month is open */
        assertNull(res.get(3).getValue());
        assertNull(res.get(3).getNote());
        /* every value comes from intervals reaching beyond its month */
        assertEquals(1, res.get(0).getShare(), EPS);
        assertEquals("diff,split(100)", res.get(1).getNote());
        /* sums kept: up to 01.04. = 1000 + 330 + 310 + 623 */
        assertEquals(1263, sum(res), EPS);
    }

    @Test
    public void daysOfTheContractExampleAcrossSummerTime() {
        List<Slot> days = ReadingSplit.slots(d(2025, 1, 1), d(2025, 4, 12), Period.days(1), Z);
        List<Result> res = split(example(), days);
        assertEquals(10, value(res, days, d(2025, 1, 31)), EPS);
        assertEquals(10, value(res, days, d(2025, 2, 2)), EPS);
        assertEquals(10, value(res, days, d(2025, 2, 3)), EPS);
        assertEquals(10, value(res, days, d(2025, 3, 5)), EPS);
        assertEquals(24, value(res, days, d(2025, 3, 6)), EPS);
        /* 30.03.2025 has 23 hours */
        assertEquals(23, value(res, days, d(2025, 3, 30)), EPS);
        assertEquals(24, value(res, days, d(2025, 4, 9)), EPS);
        /* the day of the last reading and later are open */
        assertNull(result(res, days, d(2025, 4, 10)).getValue());
        assertNull(result(res, days, d(2025, 4, 11)).getValue());
        assertEquals(1479, sum(res), EPS);
    }

    @Test
    public void partialShare() {
        List<Reading> readings = Arrays.asList(
                r(d(2025, 1, 1), 0), r(d(2025, 1, 10), 90), r(d(2025, 1, 20), 190), r(d(2025, 2, 5), 350));
        List<Result> res = split(readings, months(2025, 1, 2));
        /* January: 90 + 100 inside, 12 of 16 days of 160 = 120 from the interval into February */
        assertEquals(310, res.get(0).getValue(), EPS);
        assertEquals(120d / 310d, res.get(0).getShare(), EPS);
        assertEquals("diff,split(39)", res.get(0).getNote());
        assertEquals(0.39, ValueMarks.of(res.get(0).getNote()).getEstimatedShare(), EPS);
        /* February is open (last reading 05.02.) */
        assertNull(res.get(1).getValue());
    }

    @Test
    public void periodsBeforeTheFirstReadingStayEmptyAndThePartialFirstPeriodGetsItsPart() {
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 3), 0), r(d(2025, 3, 6), 310), r(d(2025, 4, 1), 570));
        List<Result> res = split(readings, months(2025, 1, 3));
        assertNull(res.get(0).getValue());
        /* February from the first reading on: 26 of 31 days */
        assertEquals(260, res.get(1).getValue(), EPS);
        assertEquals(50 + 260, res.get(2).getValue(), EPS);
    }

    @Test
    public void quarterHoursAcrossWinterTime() {
        /* 25.10. – 28.10.2025: 73 hours (26.10. has 25), 1 per hour */
        List<Reading> readings = Arrays.asList(r(d(2025, 10, 25), 0), r(d(2025, 10, 28), 73));
        List<Slot> qh = ReadingSplit.slots(d(2025, 10, 25), d(2025, 10, 28), Period.minutes(15), Z);
        assertEquals(292, qh.size());
        List<Result> res = split(readings, qh);
        for (Result r : res) assertEquals(0.25, r.getValue(), EPS);
        assertEquals(73, sum(res), EPS);
        /* the readings cover the three days completely, but each quarter hour is a part of a longer interval */
        assertEquals("diff,split(100)", res.get(0).getNote());

        List<Slot> days = ReadingSplit.slots(d(2025, 10, 25), d(2025, 10, 28), Period.days(1), Z);
        List<Result> perDay = split(readings, days);
        assertEquals(24, perDay.get(0).getValue(), EPS);
        assertEquals(25, perDay.get(1).getValue(), EPS);
        assertEquals(24, perDay.get(2).getValue(), EPS);
    }

    @Test
    public void irregularReadingsKeepTheSum() {
        List<Reading> readings = new ArrayList<>();
        DateTime t = d(2025, 1, 1);
        double v = 0;
        long seed = 7;
        while (t.isBefore(d(2026, 1, 1))) {
            readings.add(r(t, v));
            seed = (seed * 1103515245 + 12345) & 0x7fffffff;
            t = t.plusMinutes(97 + (int) (seed % 5000));
            v += (seed % 1000) / 10d;
        }
        Reading lastReading = readings.get(readings.size() - 1);
        for (Period p : new Period[]{Period.minutes(15), Period.hours(1), Period.days(1), Period.months(1)}) {
            List<Slot> slots = ReadingSplit.slots(d(2025, 1, 1), d(2026, 1, 2), p, Z);
            List<Result> res = split(readings, slots);
            long closedEnd = Long.MIN_VALUE;
            for (int i = 0; i < slots.size(); i++) {
                if (res.get(i).getValue() != null) closedEnd = slots.get(i).getEnd();
                else assertTrue(p + " open period before the last reading", slots.get(i).getEnd() > lastReading.getTime());
            }
            /* the sum is the linearly interpolated reading at the end of the last closed period minus the first */
            assertEquals(p.toString(), interpolate(readings, closedEnd), sum(res), 1e-6);
        }
    }

    private static double interpolate(List<Reading> readings, long t) {
        for (int i = 0; i + 1 < readings.size(); i++) {
            Reading a = readings.get(i), b = readings.get(i + 1);
            if (a.getTime() <= t && t <= b.getTime()) {
                return a.getValue() + (b.getValue() - a.getValue()) * (t - a.getTime()) / (double) (b.getTime() - a.getTime());
            }
        }
        throw new IllegalArgumentException();
    }

    // ------------------------------------------------------------------------------------------------ weighted

    /** reference per day: February 1, March 3 */
    private static List<Span> dailyReference() {
        List<Span> ref = new ArrayList<>();
        for (DateTime t = d(2025, 2, 1); t.isBefore(d(2025, 4, 1)); t = t.plusDays(1)) {
            ref.add(new Span(t, t.plusDays(1), t.getMonthOfYear() == 2 ? 1 : 3));
        }
        return ref;
    }

    @Test
    public void weightedByReference() {
        List<Reading> readings = Arrays.asList(
                r(d(2025, 2, 1), 0), r(d(2025, 2, 3), 20), r(d(2025, 3, 6), 430), r(d(2025, 4, 1), 530));
        List<Result> res = new ReadingSplit(Z).split(readings, months(2025, 2, 2), dailyReference());
        /* 03.02. – 06.03.: W = 26 × 1 + 5 × 3 = 41, c = 410: February 260, March 150 */
        assertEquals(20 + 260, res.get(0).getValue(), EPS);
        assertEquals(150 + 100, res.get(1).getValue(), EPS);
        assertEquals("diff,split(93,w)", res.get(0).getNote());
        assertEquals("diff,split(60,w)", res.get(1).getNote());
        assertEquals(Character.valueOf('w'), res.get(1).getWeighting());
    }

    @Test
    public void referenceSpansCountWithTheirOverlappingShare() {
        /* monthly reference: January 31 (1 per day), February 56 (2 per day) */
        List<Span> ref = Arrays.asList(new Span(d(2025, 1, 1), d(2025, 2, 1), 31), new Span(d(2025, 2, 1), d(2025, 3, 1), 56));
        List<Reading> readings = Arrays.asList(r(d(2025, 1, 20), 0), r(d(2025, 2, 6), 220), r(d(2025, 3, 1), 260));
        List<Result> res = new ReadingSplit(Z).split(readings, months(2025, 1, 2), ref);
        /* W = 31 × 12/31 + 56 × 5/28 = 12 + 10 = 22: January 120, February 100 + 40 */
        assertEquals(120, res.get(0).getValue(), EPS);
        assertEquals(140, res.get(1).getValue(), EPS);
    }

    @Test
    public void fullCoverageStaysWeighted() {
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 3), 0), r(d(2025, 3, 6), 410), r(d(2025, 4, 1), 500));
        List<Result> res = new ReadingSplit(Z).split(readings, months(2025, 2, 2), dailyReference());
        assertEquals(260, res.get(0).getValue(), EPS);
        assertEquals("diff,split(100,w)", res.get(0).getNote());
    }

    @Test
    public void partialCoverageFallsBackToLinear() {
        /* the reference starts on 10.02.: the interval 03.02. – 06.03. is not covered */
        List<Span> ref = new ArrayList<>();
        for (Span span : dailyReference()) if (span.start >= d(2025, 2, 10).getMillis()) ref.add(span);
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 3), 0), r(d(2025, 3, 6), 310), r(d(2025, 4, 1), 570));
        List<Result> res = new ReadingSplit(Z).split(readings, months(2025, 2, 2), ref);
        assertEquals(260, res.get(0).getValue(), EPS);
        assertEquals("diff,split(100,l)", res.get(0).getNote());
        /* 06.03. – 01.04. lies inside March and is covered; March has 50 of 310 from the linear interval */
        assertEquals("diff,split(16,l)", res.get(1).getNote());
    }

    @Test
    public void gapInsideFallsBackToLinear() {
        /* no value for 20.02. */
        List<Span> ref = new ArrayList<>();
        for (Span span : dailyReference()) if (span.start != d(2025, 2, 20).getMillis()) ref.add(span);
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 3), 0), r(d(2025, 3, 6), 310), r(d(2025, 4, 1), 570));
        List<Result> res = new ReadingSplit(Z).split(readings, months(2025, 2, 2), ref);
        assertEquals(260, res.get(0).getValue(), EPS);
        assertEquals(Character.valueOf('l'), res.get(0).getWeighting());
        /* an interval that does not contain the gap stays weighted */
        List<Reading> later = Arrays.asList(r(d(2025, 2, 25), 0), r(d(2025, 3, 6), 410), r(d(2025, 4, 1), 500));
        List<Result> res2 = new ReadingSplit(Z).split(later, months(2025, 2, 2), ref);
        /* W = 4 × 1 + 5 × 3 = 19: February 410 × 4/19 */
        assertEquals(410d * 4 / 19, res2.get(0).getValue(), EPS);
        assertEquals(Character.valueOf('w'), res2.get(0).getWeighting());
    }

    @Test
    public void referenceWithoutValuesFallsBackToLinear() {
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 3), 0), r(d(2025, 3, 6), 310), r(d(2025, 4, 1), 570));
        List<Result> res = new ReadingSplit(Z).split(readings, months(2025, 2, 2), ReadingSplit.noReferenceValues());
        assertEquals(260, res.get(0).getValue(), EPS);
        assertEquals("diff,split(100,l)", res.get(0).getNote());
        /* March: 50 of 310 from outside */
        assertEquals("diff,split(16,l)", res.get(1).getNote());
        ValueMarks marks = ValueMarks.of(res.get(1).getNote());
        assertTrue(marks.text("en").contains("linear"));
    }

    @Test
    public void referenceSumZeroFallsBackToLinear() {
        List<Span> zeros = new ArrayList<>();
        for (DateTime t = d(2025, 2, 1); t.isBefore(d(2025, 4, 1)); t = t.plusDays(1)) zeros.add(new Span(t, t.plusDays(1), 0));
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 3), 0), r(d(2025, 3, 6), 310), r(d(2025, 4, 1), 570));
        List<Result> res = new ReadingSplit(Z).split(readings, months(2025, 2, 2), zeros);
        assertEquals(260, res.get(0).getValue(), EPS);
        assertEquals(Character.valueOf('l'), res.get(0).getWeighting());
    }

    @Test
    public void instantReferenceValues() {
        /* reference values at instants (no period): 1 on each day of February at noon, 3 in March */
        List<Span> ref = new ArrayList<>();
        for (DateTime t = d(2025, 2, 1).plusHours(12); t.isBefore(d(2025, 4, 1)); t = t.plusDays(1)) {
            ref.add(new Span(t, t, t.getMonthOfYear() == 2 ? 1 : 3));
        }
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 3), 0), r(d(2025, 3, 6), 410), r(d(2025, 4, 1), 500));
        List<Result> res = new ReadingSplit(Z).split(readings, months(2025, 2, 2), ref);
        assertEquals(260, res.get(0).getValue(), EPS);
        assertEquals(150 + 90, res.get(1).getValue(), EPS);
    }

    @Test
    public void weightedKeepsTheSumOfEachInterval() {
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 1), 0), r(d(2025, 2, 17).plusHours(5), 333), r(d(2025, 3, 20).plusHours(7), 1000), r(d(2025, 4, 1), 1111));
        List<Slot> days = ReadingSplit.slots(d(2025, 2, 1), d(2025, 4, 1), Period.days(1), Z);
        List<Result> res = new ReadingSplit(Z).split(readings, days, dailyReference());
        assertEquals(1111, sum(res), 1e-6);
        /* inside a reference day the weight is constant: a day of March in the second interval gets 3 / W share */
        assertEquals(result(res, days, d(2025, 3, 10)).getValue(), result(res, days, d(2025, 3, 11)).getValue(), 1e-9);
    }

    // ------------------------------------------------------------------------------------------------ exchange etc.

    @Test
    public void meterExchangePair() {
        DateTime ts = d(2025, 2, 15).plusHours(12);
        List<Reading> readings = Arrays.asList(
                r(d(2025, 2, 1), 1000),
                r(ts.minusSeconds(1), 1140, ReadingSplit.NOTE_EXCHANGE),
                r(ts, 5, ReadingSplit.NOTE_EXCHANGE),
                r(d(2025, 3, 1), 140));
        List<Result> res = split(readings, months(2025, 2, 1));
        /* old meter 140, no consumption between the two readings, new meter 135 */
        assertEquals(275, res.get(0).getValue(), EPS);
        assertTrue(res.get(0).getNote().contains(",mx"));
        assertTrue(ValueMarks.of(res.get(0).getNote()).getKinds().contains(ValueMarks.KIND_EXCHANGE));

        List<Slot> days = ReadingSplit.slots(d(2025, 2, 1), d(2025, 3, 1), Period.days(1), Z);
        List<Result> perDay = split(readings, days);
        assertEquals(275, sum(perDay), EPS);
        assertTrue(result(perDay, days, d(2025, 2, 15)).getNote().contains("mx"));
        assertFalse(result(perDay, days, d(2025, 2, 14)).getNote().contains("mx"));
        assertFalse(result(perDay, days, d(2025, 2, 16)).getNote().contains("mx"));
        /* the new meter: 135 over 13.5 days, 10 per day */
        assertEquals(10, result(perDay, days, d(2025, 2, 20)).getValue(), EPS);
    }

    @Test
    public void exchangePairsAreNotChained() {
        /* two exchanges in a row: new start of the first and old final of the second are a normal interval */
        List<Reading> readings = Arrays.asList(
                r(d(2025, 2, 1), 100),
                r(d(2025, 2, 10).minusSeconds(1), 190, "Meter Tausch"),
                r(d(2025, 2, 10), 0, "meter tausch"),
                r(d(2025, 2, 20).minusSeconds(1), 100, "Meter Tausch"),
                r(d(2025, 2, 20), 0, "Meter Tausch"),
                r(d(2025, 3, 1), 90));
        List<Result> res = split(readings, months(2025, 2, 1));
        assertEquals(90 + 100 + 90, res.get(0).getValue(), EPS);
    }

    @Test
    public void counterChangeToken() {
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 1), 100), r(d(2025, 2, 10), 50, "cc"), r(d(2025, 3, 1), 80));
        List<Result> res = split(readings, months(2025, 2, 1));
        assertEquals(30, res.get(0).getValue(), EPS);
        assertTrue(res.get(0).getNote().contains("mx"));
        /* "acc" is not a counter change */
        List<Reading> other = Arrays.asList(r(d(2025, 2, 1), 100), r(d(2025, 2, 10), 150, "acc"), r(d(2025, 3, 1), 180));
        assertEquals(80, split(other, months(2025, 2, 1)).get(0).getValue(), EPS);
    }

    @Test
    public void counterOverflow() {
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 1), 990), r(d(2025, 3, 1), 10));
        List<Result> res = new ReadingSplit(Z).counterOverflow(d(2000, 1, 1).getMillis(), 1000).split(readings, months(2025, 2, 1), null);
        assertEquals(20, res.get(0).getValue(), EPS);
        assertEquals("diff,cof,split(0)", res.get(0).getNote());
    }

    @Test
    public void resetByPeriod() {
        /* reset on 01.02.: 30 since then, distributed over the interval 20.01. – 10.02. (21 days) */
        List<Reading> readings = Arrays.asList(r(d(2025, 1, 1), 300), r(d(2025, 1, 20), 500), r(d(2025, 2, 10), 30), r(d(2025, 3, 1), 220));
        List<Result> res = new ReadingSplit(Z).resetByPeriod(Period.months(1)).split(readings, months(2025, 1, 2), null);
        assertEquals(200 + 30d * 12 / 21, res.get(0).getValue(), EPS);
        assertEquals(30d * 9 / 21 + 190, res.get(1).getValue(), EPS);
        assertTrue(res.get(0).getNote().contains("rbp"));
        /* without a reset boundary between the readings: a wrong counter value */
        List<Reading> noBoundary = Arrays.asList(r(d(2025, 1, 5), 300), r(d(2025, 1, 20), 200), r(d(2025, 2, 1), 260));
        List<Result> res2 = new ReadingSplit(Z).resetByPeriod(Period.months(1)).split(noBoundary, months(2025, 1, 1), null);
        assertEquals(60, res2.get(0).getValue(), EPS);
        assertTrue(res2.get(0).getNote().contains("wcv"));
    }

    @Test
    public void negativeDifferenceGivesNoConsumption() {
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 1), 100), r(d(2025, 3, 1), 90), r(d(2025, 4, 1), 120));
        List<Result> res = split(readings, months(2025, 2, 2));
        assertEquals(0, res.get(0).getValue(), EPS);
        assertEquals("diff,wcv,split(0)", res.get(0).getNote());
        assertEquals(30, res.get(1).getValue(), EPS);
        assertEquals("diff,split(0)", res.get(1).getNote());
    }

    @Test
    public void zeroAfterPositiveReadingIsWrong() {
        /* even with an overflow value: 0 after 990 is a wrong reading, as in the differential step */
        List<Reading> readings = Arrays.asList(r(d(2025, 2, 1), 990), r(d(2025, 3, 1), 0));
        List<Result> res = new ReadingSplit(Z).counterOverflow(0, 1000).split(readings, months(2025, 2, 1), null);
        assertEquals(0, res.get(0).getValue(), EPS);
        assertTrue(res.get(0).getNote().contains("wcv"));
        assertFalse(res.get(0).getNote().contains("cof"));
    }

    @Test
    public void userValueIsMarked() {
        List<Reading> readings = Arrays.asList(r(d(2025, 1, 1), 0), r(d(2025, 2, 1), 31, "userValue"), r(d(2025, 3, 1), 59), r(d(2025, 4, 1), 90));
        List<Result> res = split(readings, months(2025, 1, 3));
        assertTrue(res.get(0).getNote().contains("userValue"));
        assertTrue(res.get(1).getNote().contains("userValue"));
        assertFalse(res.get(2).getNote().contains("userValue"));
        assertTrue(ValueMarks.of(res.get(0).getNote()).getKinds().contains(ValueMarks.KIND_USER));
    }

    @Test
    public void duplicateTimesAndUnsortedInput() {
        List<Reading> readings = new ArrayList<>(Arrays.asList(r(d(2025, 3, 1), 59), r(d(2025, 2, 1), 30), r(d(2025, 2, 1), 31), r(d(2025, 1, 1), 0)));
        List<Result> res = split(readings, months(2025, 1, 2));
        assertEquals(31, res.get(0).getValue(), EPS);
        assertEquals(28, res.get(1).getValue(), EPS);
    }

    @Test
    public void noReadingsOrOneReading() {
        assertNull(split(Collections.emptyList(), months(2025, 1, 1)).get(0).getValue());
        assertNull(split(Collections.singletonList(r(d(2025, 1, 1), 5)), months(2025, 1, 1)).get(0).getValue());
    }

    @Test
    public void slotsInLocalTime() {
        List<Slot> days = ReadingSplit.slots(d(2025, 3, 1), d(2025, 4, 1), Period.days(1), Z);
        assertEquals(31, days.size());
        assertEquals(23 * 3600000L, days.get(29).getEnd() - days.get(29).getStart());
        List<Slot> m = ReadingSplit.slots(d(2025, 1, 1), d(2026, 1, 1), Period.months(1), Z);
        assertEquals(12, m.size());
        assertEquals(d(2025, 11, 1).getMillis(), m.get(10).getStart());
    }

    private static Result result(List<Result> res, List<Slot> slots, DateTime start) {
        for (int i = 0; i < slots.size(); i++) if (slots.get(i).getStart() == start.getMillis()) return res.get(i);
        throw new IllegalArgumentException("no slot " + start);
    }

    private static double value(List<Result> res, List<Slot> slots, DateTime start) {
        Double v = result(res, slots, start).getValue();
        assertNotNull("value at " + start, v);
        return v;
    }
}
