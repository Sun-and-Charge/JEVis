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

import java.util.*;

/**
 * R08: days with fewer values than the period of a row requires (e.g. 96 quarter hours, 92/100 on the daylight saving
 * days), from the first to the day of the newest value in the window. Values stamped at the start (00:00-23:45) and at the end (00:15-24:00) of
 * their interval are both counted right: the counting that gives more complete days is used.
 */
public final class MissingDays {

    public static final class Day {
        public final LocalDate date;
        public final int found;
        public final int expected;

        Day(LocalDate date, int found, int expected) {
            this.date = date;
            this.found = found;
            this.expected = expected;
        }

        @Override
        public String toString() {
            return date + " " + found + "/" + expected;
        }
    }

    private MissingDays() {
    }

    /** the period in milliseconds when a day consists of whole periods (1 min to 1 day), else 0 */
    public static long step(Period period) {
        if (period == null) return 0;
        if (period.getYears() != 0 || period.getMonths() != 0 || period.getWeeks() != 0) return 0;
        long millis = period.toStandardDuration().getMillis();
        if (millis <= 0 || millis > 86_400_000L || 86_400_000L % millis != 0) return 0;
        return millis;
    }

    /** values the day needs: its length in the zone (23, 24 or 25 hours) divided by the period; one for daily rows */
    static int expected(LocalDate day, long step, DateTimeZone zone) {
        if (step == 86_400_000L) return 1;
        long length = day.plusDays(1).toDateTimeAtStartOfDay(zone).getMillis() - day.toDateTimeAtStartOfDay(zone).getMillis();
        return (int) (length / step);
    }

    /**
     * @param times time stamps of the row in [from 00:00, until + 1 day 00:00] (millis, any order)
     * @param from  first day checked
     * @param until last day checked (e.g. yesterday)
     * @return the incomplete days in order; empty when the period does not divide a day or there are no values
     */
    public static List<Day> of(Collection<Long> times, Period period, DateTimeZone zone, LocalDate from, LocalDate until) {
        long step = step(period);
        if (step == 0 || times.isEmpty()) return Collections.emptyList();
        List<Day> start = count(times, step, zone, from, until, 0);
        List<Day> end = step == 86_400_000L ? start : count(times, step, zone, from, until, 1);
        return end.size() < start.size() ? end : start;
    }

    private static List<Day> count(Collection<Long> times, long step, DateTimeZone zone, LocalDate from, LocalDate until, long shift) {
        Map<LocalDate, Set<Long>> perDay = new HashMap<>();
        long newest = Long.MIN_VALUE, oldest = Long.MAX_VALUE;
        for (long t : times) {
            LocalDate day = new DateTime(t - shift, zone).toLocalDate();
            perDay.computeIfAbsent(day, d -> new HashSet<>()).add(t);
            newest = Math.max(newest, t - shift);
            oldest = Math.min(oldest, t - shift);
        }
        /* a row that starts inside the window is checked from its first day; days after its newest value are "late",
           not missing (ReadoutCheck) */
        LocalDate first = new DateTime(oldest, zone).toLocalDate();
        if (first.isBefore(from)) first = from;
        LocalDate last = new DateTime(newest, zone).toLocalDate();
        if (last.isAfter(until)) last = until;
        List<Day> result = new ArrayList<>();
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            int expected = expected(day, step, zone);
            Set<Long> found = perDay.get(day);
            int n = found == null ? 0 : found.size();
            if (n < expected) result.add(new Day(day, n, expected));
        }
        return result;
    }
}
