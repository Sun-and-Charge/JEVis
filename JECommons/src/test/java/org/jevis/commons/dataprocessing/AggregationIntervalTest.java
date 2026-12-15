/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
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
package org.jevis.commons.dataprocessing;

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Interval;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class AggregationIntervalTest {

    private static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");

    private static DateTime at(int y, int m, int d, int h, int min) {
        return new DateTime(y, m, d, h, min, BERLIN);
    }

    @Test
    public void parsesFixedStepsAndIsoIntervals() {
        assertEquals(AggregationPeriod.DAILY, AggregationInterval.parse("DAILY").getAggregationPeriod());
        assertFalse(AggregationInterval.parse("DAILY").isFree());
        assertTrue(AggregationInterval.parse(null).isNone());
        assertTrue(AggregationInterval.parse("gibt es nicht").isNone());

        AggregationInterval m17 = AggregationInterval.parse("PT17M");
        assertTrue(m17.isFree());
        assertEquals(AggregationInterval.Unit.MINUTES, m17.getUnit());
        assertEquals(17, m17.getAmount());
        assertEquals("PT17M", m17.toString());
        assertEquals(AggregationPeriod.CUSTOM, m17.getAggregationPeriod());
        assertEquals("PT3H", AggregationInterval.parse("pt3h").toString());
        assertEquals("P10D", AggregationInterval.parse("P10D").toString());
        assertEquals("P2W", AggregationInterval.parse("P2W").toString());
        assertEquals("P2M", AggregationInterval.parse("P2M").toString());
        assertEquals(AggregationInterval.free(2, AggregationInterval.Unit.MONTHS), AggregationInterval.parse("P2M"));
        assertFalse(m17.isDayOrLonger());
        assertTrue(AggregationInterval.parse("P10D").isDayOrLonger());
    }

    @Test
    public void refusesInvalidIsoIntervals() {
        for (String bad : new String[]{"PT0M", "P1DT2H", "PT30S", "P1Y", "Pxyz", "P-2D"}) {
            try {
                AggregationInterval.parse(bad);
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                assertTrue(AggregationInterval.parseOrNone(bad).isNone());
            }
        }
    }

    @Test
    public void minutesRestartAtMidnight() {
        AggregationInterval m17 = AggregationInterval.parse("PT17M");
        List<Interval> b = m17.buckets(at(2026, 3, 2, 23, 0), at(2026, 3, 3, 0, 40), BERLIN);
        /* 23:00 lies in the bucket 22:57-23:14 (84 buckets of 17 min = 23:48, then 23:48-24:00), clipped to 23:00 */
        assertEquals(at(2026, 3, 2, 23, 0), b.get(0).getStart());
        assertEquals(at(2026, 3, 2, 23, 14), b.get(0).getEnd());
        Interval lastOfDay = b.stream().filter(i -> i.getEnd().equals(at(2026, 3, 3, 0, 0))).findFirst().orElseThrow();
        assertEquals(at(2026, 3, 2, 23, 48), lastOfDay.getStart());
        assertEquals(at(2026, 3, 3, 0, 0), b.get(b.indexOf(lastOfDay) + 1).getStart());
        assertEquals(at(2026, 3, 3, 0, 34), b.get(b.size() - 1).getStart());
        assertEquals(at(2026, 3, 3, 0, 40), b.get(b.size() - 1).getEnd());
        /* the same buckets for a later request start */
        assertEquals(at(2026, 3, 3, 0, 17), m17.bucketStart(at(2026, 3, 3, 0, 20), BERLIN));
    }

    @Test
    public void hoursAcrossTheChangeToSummerTime() {
        AggregationInterval h3 = AggregationInterval.parse("PT3H");
        /* 2026-03-29: 02:00 -> 03:00, the day has 23 hours */
        List<Interval> b = h3.buckets(at(2026, 3, 29, 0, 0), at(2026, 3, 30, 0, 0), BERLIN);
        assertEquals(8, b.size());
        assertEquals(at(2026, 3, 29, 0, 0), b.get(0).getStart());
        assertEquals(at(2026, 3, 29, 4, 0), b.get(1).getStart());
        assertEquals(at(2026, 3, 30, 0, 0), b.get(b.size() - 1).getEnd());
        long hours = b.stream().mapToLong(i -> i.toDurationMillis()).sum() / 3_600_000L;
        assertEquals(23, hours);
    }

    @Test
    public void daysRestartAtTheFirstOfTheMonth() {
        AggregationInterval d10 = AggregationInterval.parse("P10D");
        List<Interval> b = d10.buckets(at(2026, 2, 15, 0, 0), at(2026, 3, 12, 0, 0), BERLIN);
        assertEquals(at(2026, 2, 15, 0, 0), b.get(0).getStart());
        assertEquals(at(2026, 2, 21, 0, 0), b.get(1).getStart());
        assertEquals(at(2026, 3, 1, 0, 0), b.get(1).getEnd());
        assertEquals(at(2026, 3, 1, 0, 0), b.get(2).getStart());
        assertEquals(at(2026, 3, 11, 0, 0), b.get(3).getStart());
        assertEquals(at(2026, 3, 12, 0, 0), b.get(3).getEnd());
        assertEquals(4, b.size());
    }

    @Test
    public void weeksRunOnFromAFixedMonday() {
        AggregationInterval w2 = AggregationInterval.parse("P2W");
        DateTime s1 = w2.bucketStart(at(2026, 12, 15, 10, 0), BERLIN);
        assertEquals(1, s1.getDayOfWeek());
        List<Interval> b = w2.buckets(at(2026, 12, 1, 0, 0), at(2027, 1, 31, 0, 0), BERLIN);
        /* the first (from Tuesday 1.12.) and the last bucket are clipped to the request */
        for (Interval i : b.subList(1, b.size() - 1)) {
            assertEquals(1, i.getStart().getDayOfWeek());
            assertEquals(14, new org.joda.time.Period(i.getStart(), i.getEnd(), org.joda.time.PeriodType.days()).getDays());
        }
        /* a later request start gives the same grid */
        assertEquals(b.get(1).getStart(), w2.bucketStart(b.get(1).getStart().plusDays(9), BERLIN));
    }

    @Test
    public void edgeBucketsContainNoDataOutsideTheRequest() {
        /* 2 months over Dec 2025 .. Dec 2026: grid Nov-Dec, Jan-Feb, ..., Nov-Dec; first and last clipped */
        List<Interval> b = AggregationInterval.parse("P2M").buckets(at(2025, 12, 1, 0, 0), at(2026, 12, 1, 0, 0), BERLIN);
        assertEquals(7, b.size());
        assertEquals(new Interval(at(2025, 12, 1, 0, 0), at(2026, 1, 1, 0, 0)), b.get(0));
        assertEquals(new Interval(at(2026, 1, 1, 0, 0), at(2026, 3, 1, 0, 0)), b.get(1));
        assertEquals(new Interval(at(2026, 11, 1, 0, 0), at(2026, 12, 1, 0, 0)), b.get(6));
        /* a request on the grid is not clipped */
        assertEquals(new Interval(at(2026, 1, 1, 0, 0), at(2026, 3, 1, 0, 0)),
                AggregationInterval.parse("P2M").buckets(at(2026, 1, 1, 0, 0), at(2026, 3, 1, 0, 0), BERLIN).get(0));
    }

    @Test
    public void monthsRestartInJanuary() {
        AggregationInterval m2 = AggregationInterval.parse("P2M");
        List<Interval> b = m2.buckets(at(2026, 4, 10, 0, 0), at(2026, 9, 1, 0, 0), BERLIN);
        assertEquals(at(2026, 4, 10, 0, 0), b.get(0).getStart());
        assertEquals(at(2026, 5, 1, 0, 0), b.get(1).getStart());
        assertEquals(at(2026, 7, 1, 0, 0), b.get(2).getStart());
        assertEquals(at(2026, 9, 1, 0, 0), b.get(2).getEnd());
        AggregationInterval m5 = AggregationInterval.parse("P5M");
        List<Interval> c = m5.buckets(at(2026, 10, 1, 0, 0), at(2027, 2, 1, 0, 0), BERLIN);
        assertEquals(at(2026, 11, 1, 0, 0), c.get(0).getEnd());
        assertEquals(at(2027, 1, 1, 0, 0), c.get(1).getEnd());
        assertEquals(at(2027, 1, 1, 0, 0), c.get(2).getStart());
    }

    @Test
    public void refusesTooManyBuckets() {
        try {
            AggregationInterval.parse("PT1M").buckets(at(2000, 1, 1, 0, 0), at(2026, 1, 1, 0, 0), BERLIN);
            fail("no limit");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("too many buckets"));
        }
    }
}
