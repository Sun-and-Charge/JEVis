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
package org.jevis.commons.export;

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.joda.time.LocalTime;

/**
 * When a "Data Export Job" runs and which period it exports (docs/EXPORT-HANDOVER.md "Scheduled exports").
 */
public final class ExportSchedule {

    /** a missed run is caught up only within this time */
    public static final long CATCH_UP_MILLIS = 2L * 24 * 3600 * 1000;

    public enum Frequency {DAILY, WEEKLY, MONTHLY}

    public enum Period {LAST_DAY, LAST_WEEK, LAST_MONTH, LAST_YEAR}

    public final Frequency frequency;
    public final LocalTime time;
    /** weekly: 1 = Monday … 7 = Sunday; monthly: 1 … 28; daily: ignored */
    public final int day;
    public final DateTimeZone zone;

    public ExportSchedule(Frequency frequency, LocalTime time, int day, DateTimeZone zone) {
        this.frequency = frequency;
        this.time = time;
        this.day = day;
        this.zone = zone;
    }

    /**
     * @throws ExportRequest.Invalid with code {@code SCHEDULE} for unknown or out of range values
     */
    public static ExportSchedule parse(String frequency, String time, String day, String zone) {
        Frequency f;
        try {
            f = Frequency.valueOf(frequency == null ? "" : frequency.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ExportRequest.Invalid("SCHEDULE", "Schedule must be DAILY, WEEKLY or MONTHLY");
        }
        LocalTime t;
        try {
            t = time == null || time.trim().isEmpty() ? new LocalTime(2, 0) : LocalTime.parse(time.trim());
        } catch (IllegalArgumentException e) {
            throw new ExportRequest.Invalid("SCHEDULE", "Time must be HH:mm");
        }
        int d = 1;
        if (f != Frequency.DAILY) {
            try {
                d = day == null || day.trim().isEmpty() ? 1 : Integer.parseInt(day.trim());
            } catch (NumberFormatException e) {
                throw new ExportRequest.Invalid("SCHEDULE", "Day must be a number");
            }
            if (f == Frequency.WEEKLY && (d < 1 || d > 7)) throw new ExportRequest.Invalid("SCHEDULE", "Day must be 1 to 7");
            if (f == Frequency.MONTHLY && (d < 1 || d > 28)) throw new ExportRequest.Invalid("SCHEDULE", "Day must be 1 to 28");
        }
        DateTimeZone z;
        try {
            z = zone == null || zone.trim().isEmpty() ? DateTimeZone.getDefault() : DateTimeZone.forID(zone.trim());
        } catch (IllegalArgumentException e) {
            throw new ExportRequest.Invalid("SCHEDULE", "Unknown time zone");
        }
        return new ExportSchedule(f, t, d, z);
    }

    /** @return the planned run of the day, null if the schedule does not run on that day */
    private DateTime on(LocalDate date) {
        switch (frequency) {
            case WEEKLY:
                if (date.getDayOfWeek() != day) return null;
                break;
            case MONTHLY:
                if (date.getDayOfMonth() != day) return null;
                break;
            default:
                break;
        }
        return date.toLocalDateTime(time).toDateTime(zone);
    }

    /** @return the latest planned run at or before now */
    public DateTime lastPlanned(DateTime now) {
        LocalDate date = now.withZone(zone).toLocalDate();
        for (int i = 0; i < 32; i++) {
            DateTime planned = on(date.minusDays(i));
            if (planned != null && !planned.isAfter(now)) return planned;
        }
        return null;
    }

    /** @return the next planned run after now */
    public DateTime nextPlanned(DateTime now) {
        LocalDate date = now.withZone(zone).toLocalDate();
        for (int i = 0; i < 33; i++) {
            DateTime planned = on(date.plusDays(i));
            if (planned != null && planned.isAfter(now)) return planned;
        }
        return null;
    }

    /**
     * @param lastRun planned time of the last run, null if it never ran
     * @return the planned time that is due now, null if none (already run, or older than {@link #CATCH_UP_MILLIS})
     */
    public DateTime due(DateTime now, DateTime lastRun) {
        DateTime planned = lastPlanned(now);
        if (planned == null) return null;
        if (lastRun != null && !lastRun.isBefore(planned)) return null;
        if (now.getMillis() - planned.getMillis() > CATCH_UP_MILLIS) return null;
        return planned;
    }

    /**
     * @return {from, until} (inclusive) of the period before the planned run, in the zone
     */
    public static DateTime[] period(Period period, DateTime planned, DateTimeZone zone) {
        LocalDate today = planned.withZone(zone).toLocalDate();
        LocalDate from, to;
        switch (period) {
            case LAST_WEEK:
                LocalDate monday = today.withDayOfWeek(1);
                from = monday.minusWeeks(1);
                to = monday;
                break;
            case LAST_MONTH:
                LocalDate first = today.withDayOfMonth(1);
                from = first.minusMonths(1);
                to = first;
                break;
            case LAST_YEAR:
                LocalDate jan = today.withDayOfYear(1);
                from = jan.minusYears(1);
                to = jan;
                break;
            default:
                from = today.minusDays(1);
                to = today;
                break;
        }
        return new DateTime[]{from.toDateTimeAtStartOfDay(zone), to.toDateTimeAtStartOfDay(zone).minusMillis(1)};
    }

    /** @return the period rule, LAST_DAY for unknown text */
    public static Period periodOf(String text) {
        try {
            return Period.valueOf(text == null ? "" : text.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
