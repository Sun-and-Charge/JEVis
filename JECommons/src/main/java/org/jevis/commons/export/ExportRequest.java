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
import org.joda.time.format.ISODateTimeFormat;

import java.util.EnumSet;
import java.util.Set;

/**
 * What to export (docs/EXPORT-HANDOVER.md): scope, parts, period, aggregation and formats.
 */
public final class ExportRequest {

    /** longest period of one export */
    public static final int MAX_YEARS = 20;

    /** aggregation of clean and calculated values */
    public enum Aggregation {
        NONE, QUARTER_HOUR, HOUR, DAY, MONTH, YEAR;

        public static Aggregation of(String text) {
            if (text == null || text.trim().isEmpty()) return NONE;
            for (Aggregation a : values()) if (a.name().equalsIgnoreCase(text.trim())) return a;
            return null;
        }

        /** @return the start of the bucket holding the time stamp, in the zone */
        public long bucket(long millis, DateTimeZone zone) {
            DateTime time = new DateTime(millis, zone);
            switch (this) {
                case QUARTER_HOUR:
                    time = time.withMillisOfSecond(0).withSecondOfMinute(0);
                    return time.withMinuteOfHour(time.getMinuteOfHour() / 15 * 15).getMillis();
                case HOUR:
                    return time.withMillisOfSecond(0).withSecondOfMinute(0).withMinuteOfHour(0).getMillis();
                case DAY:
                    return time.withTimeAtStartOfDay().getMillis();
                case MONTH:
                    return time.withDayOfMonth(1).withTimeAtStartOfDay().getMillis();
                case YEAR:
                    return time.withDayOfYear(1).withTimeAtStartOfDay().getMillis();
                default:
                    return millis;
            }
        }
    }

    /** the error of an invalid request, with a code of the contract */
    public static final class Invalid extends IllegalArgumentException {
        public final String code;

        public Invalid(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    public long scope;
    public Set<ExportPart> parts = EnumSet.noneOf(ExportPart.class);
    /** inclusive bounds, null if no selected part uses the period or for the whole period */
    public DateTime from, until;
    /** whole period: all values and entries regardless of time (from/until stay null) */
    public boolean allTime;
    public DateTimeZone zone = DateTimeZone.getDefault();
    public Aggregation aggregation = Aggregation.NONE;
    public boolean xlsx = true;
    public String language = "de";
    /** display name of the export (file name), null for the scope name */
    public String name;

    /** @return whether a selected part uses the period */
    public boolean needsPeriod() {
        for (ExportPart part : parts) if (part.usesPeriod()) return true;
        return false;
    }

    /**
     * Parses a bound: a date (whole day in the zone; {@code until} = end of that day) or an ISO time stamp.
     *
     * @return null for blank text
     */
    public static DateTime bound(String text, DateTimeZone zone, boolean end) {
        if (text == null || text.trim().isEmpty()) return null;
        String t = text.trim();
        try {
            if (t.length() == 10) {
                LocalDate day = LocalDate.parse(t);
                DateTime start = day.toDateTimeAtStartOfDay(zone);
                return end ? day.plusDays(1).toDateTimeAtStartOfDay(zone).minusMillis(1) : start;
            }
            return ISODateTimeFormat.dateTimeParser().withOffsetParsed().parseDateTime(t).withZone(zone);
        } catch (IllegalArgumentException e) {
            throw new Invalid("PERIOD", "Invalid time: " + t);
        }
    }

    /**
     * @throws Invalid if the period is missing although needed, reversed or too long
     */
    public void validate() {
        if (parts == null || parts.isEmpty()) throw new Invalid("PARTS", "No export part selected");
        if (aggregation == null) throw new Invalid("AGGREGATION", "Unknown aggregation");
        if (allTime) {
            from = null;
            until = null;
        } else if (needsPeriod()) {
            if (from == null || until == null) throw new Invalid("PERIOD", "from and until are required");
            if (until.isBefore(from)) throw new Invalid("PERIOD", "until is before from");
            if (from.plusYears(MAX_YEARS).isBefore(until)) throw new Invalid("PERIOD", "At most " + MAX_YEARS + " years");
        }
        if (language == null || !("de".equals(language) || "en".equals(language))) language = "de";
    }
}
