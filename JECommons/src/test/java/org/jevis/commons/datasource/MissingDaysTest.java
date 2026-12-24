/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVis.
 * <p>
 * JEVis is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation in version 3.
 * <p>
 * JEVis is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with JEVis. If not, see
 * <http://www.gnu.org/licenses/>.
 */
package org.jevis.commons.datasource;

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.joda.time.Period;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MissingDaysTest {
    static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");
    static final Period QH = Period.minutes(15);

    /** quarter hours from the start of the first to the end of the last day, stamped at start (or end) */
    static List<Long> quarterHours(LocalDate first, LocalDate last, boolean endStamped) {
        List<Long> times = new ArrayList<>();
        long t = first.toDateTimeAtStartOfDay(BERLIN).getMillis(), end = last.plusDays(1).toDateTimeAtStartOfDay(BERLIN).getMillis();
        for (; t < end; t += 900_000L) times.add(endStamped ? t + 900_000L : t);
        return times;
    }

    @Test
    public void completeMonthAcrossTheAutumnChangeHasNoMissingDay() {
        LocalDate from = new LocalDate(2026, 10, 1), until = new LocalDate(2026, 10, 31);
        assertTrue(MissingDays.of(quarterHours(from, until, false), QH, BERLIN, from, until).isEmpty());
        assertTrue(MissingDays.of(quarterHours(from, until, true), QH, BERLIN, from, until).isEmpty());
    }

    @Test
    public void aDayWithoutValuesAndAPartialDay() {
        LocalDate from = new LocalDate(2026, 3, 25), until = new LocalDate(2026, 3, 31);
        List<Long> times = quarterHours(from, until, false);
        long d27 = new LocalDate(2026, 3, 27).toDateTimeAtStartOfDay(BERLIN).getMillis();
        times.removeIf(t -> t >= d27 && t < d27 + 86_400_000L);
        times.remove(new DateTime(2026, 3, 29, 12, 0, BERLIN).getMillis());
        List<MissingDays.Day> missing = MissingDays.of(times, QH, BERLIN, from, until);
        assertEquals(missing.toString(), 2, missing.size());
        assertEquals("2026-03-27 0/96", missing.get(0).toString());
        assertEquals("2026-03-29 91/92", missing.get(1).toString());
    }

    @Test
    public void daysAfterTheNewestValueAndBeforeTheFirstAreNotMissing() {
        LocalDate from = new LocalDate(2026, 12, 1), until = new LocalDate(2026, 12, 23);
        List<Long> times = quarterHours(new LocalDate(2026, 12, 10), new LocalDate(2026, 12, 20), false);
        assertTrue(MissingDays.of(times, QH, BERLIN, from, until).isEmpty());
    }

    @Test
    public void dailyAndUnsupportedPeriods() {
        LocalDate from = new LocalDate(2026, 12, 1), until = new LocalDate(2026, 12, 5);
        List<Long> days = new ArrayList<>();
        for (int d : new int[]{1, 2, 4, 5}) days.add(new LocalDate(2026, 12, d).toDateTimeAtStartOfDay(BERLIN).getMillis());
        assertEquals("[2026-12-03 0/1]", MissingDays.of(days, Period.days(1), BERLIN, from, until).toString());
        assertTrue(MissingDays.of(days, Period.months(1), BERLIN, from, until).isEmpty());
        assertTrue(MissingDays.of(days, Period.minutes(7), BERLIN, from, until).isEmpty());
    }
}
