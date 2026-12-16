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
package org.jevis.commons.datasource;

import org.joda.time.DateTime;
import org.joda.time.Period;
import org.joda.time.format.DateTimeFormat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one rule for "is the readout of a data source overdue?", used by the JEStatus mail ("Auslesung") and the web
 * service (data sources page, services page), so both list the same entries.
 * <ul>
 *     <li>Only enabled data sources are checked; data sources below a data source are checked on their own.</li>
 *     <li>Checked are the <b>target objects</b> below the data source: every object with a "Target", "Target ID" or
 *     "Target Id" attribute (channels with their own target such as OPC UA, Loytec, SQL, DWD, as well as the CSV,
 *     XML, JSON, XLSX and MSCONS data points of file channels) that points to at least one row. Channels without
 *     a target object (e.g. e-invoice parsers) are not checked.</li>
 *     <li>Limit: "Latest reported" of the data source in hours; without a value the "Latest reported" of the JEStatus
 *     service ({@value #DEFAULT_HOURS} h without one); 0 or less switches the check off for the data source.</li>
 *     <li>A target object is overdue if the "Last Readout" of its nearest channel is missing or older than the limit
 *     plus two periods of its longest row period (the drivers write the time of the newest value, not the time of
 *     the run, so a working channel with daily values has a "Last Readout" of the day before), or if one of its rows has a newest value older than the limit plus two periods of the row (a value is often
 *     stamped at the start of its period and the last complete period may still wait for delivery, so daily or
 *     monthly rows with data of the day or month before are not overdue). Rows without a period (asynchronous) and
 *     rows without any value are judged by "Last Readout" only.</li>
 * </ul>
 */
public final class ReadoutCheck {

    public static final long DEFAULT_HOURS = 24;
    public static final String CLASS_DATA_SOURCE = "Data Source";
    public static final String CLASS_CHANNEL = "Channel";
    public static final String CLASS_SERVICE = "JEStatus";
    public static final String ATTRIBUTE_ENABLED = "Enabled";
    public static final String ATTRIBUTE_LATEST_REPORTED = "Latest reported";
    public static final String ATTRIBUTE_LAST_READOUT = "Last Readout";
    public static final String ATTRIBUTE_PERIOD = "Period";
    public static final String ATTRIBUTE_VALUE = "Value";
    /** the attributes that make an object below a data source a target object (first one the class has) */
    public static final List<String> TARGET_ATTRIBUTES = Collections.unmodifiableList(Arrays.asList("Target", "Target ID", "Target Id"));

    private static final Pattern TARGET_PART = Pattern.compile("^\\s*(\\d+)\\s*(?::(.*))?$");

    private ReadoutCheck() {
    }

    /**
     * The limit in hours: the value of the data source, else the value of the service, else {@value #DEFAULT_HOURS};
     * null (no check) if the chosen value is 0 or less.
     */
    public static Long limitHours(Long sourceHours, Long serviceHours) {
        Long hours = sourceHours != null ? sourceHours : serviceHours != null ? serviceHours : DEFAULT_HOURS;
        return hours > 0 ? hours : null;
    }

    /** a number of hours from a stored value ("24", "24.0"), null if empty or not a number */
    public static Long hours(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            try {
                return (long) Double.parseDouble(raw.trim());
            } catch (NumberFormatException e2) {
                return null;
            }
        }
    }

    /** an ISO date-time (as the drivers write "Last Readout") or "yyyy-MM-dd HH:mm:ss", null if neither */
    public static DateTime time(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String value = text.trim();
        try {
            return new DateTime(value);
        } catch (Exception e) {
            /* next format */
        }
        try {
            return DateTimeFormat.forPattern("yyyy-MM-dd HH:mm:ss").parseDateTime(value);
        } catch (Exception e) {
            return null;
        }
    }

    /** the period of a row ("PT15M", "P1M"), null if missing, unreadable or zero (asynchronous row) */
    public static Period period(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            Period period = Period.parse(raw.trim());
            for (int value : period.getValues()) {
                if (value > 0) return period;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** "Last Readout" missing or older than the limit plus two times the grace period (null = none) */
    public static boolean readoutLate(DateTime lastReadout, long hours, Period grace, DateTime now) {
        if (lastReadout == null) return true;
        DateTime limit = now.minusHours((int) hours);
        if (grace != null) limit = limit.minus(grace).minus(grace);
        return lastReadout.isBefore(limit);
    }

    /** the longest period of the rows, null if none has one */
    public static Period longestPeriod(List<Row> rows, DateTime now) {
        Period longest = null;
        for (Row row : rows) {
            if (row.period != null && (longest == null || now.minus(row.period).isBefore(now.minus(longest)))) longest = row.period;
        }
        return longest;
    }

    /** the newest value of a row with a period is older than the limit plus two periods */
    public static boolean rowLate(DateTime newest, Period period, long hours, DateTime now) {
        if (newest == null || period == null) return false;
        return newest.isBefore(now.minusHours((int) hours).minus(period).minus(period));
    }

    /** a row of a target object: newest value (null = none) and period (null = asynchronous) */
    public static final class Row {
        public final long id;
        public final String attribute;
        public final DateTime newest;
        public final Period period;

        public Row(long id, String attribute, DateTime newest, Period period) {
            this.id = id;
            this.attribute = attribute;
            this.newest = newest;
            this.period = period;
        }
    }

    /** why a target object is overdue */
    public enum Reason {NO_READOUT, READOUT_LATE, ROW_LATE}

    /**
     * The reason a target object is overdue, null if it is not (or the limit is off). The readout is checked only
     * when the target object has a channel.
     */
    public static Reason overdue(Long hours, boolean hasChannel, DateTime lastReadout, List<Row> rows, DateTime now) {
        if (hours == null || rows == null || rows.isEmpty()) return null;
        if (hasChannel) {
            if (lastReadout == null) return Reason.NO_READOUT;
            if (readoutLate(lastReadout, hours, longestPeriod(rows, now), now)) return Reason.READOUT_LATE;
        }
        for (Row row : rows) {
            if (rowLate(row.newest, row.period, hours, now)) return Reason.ROW_LATE;
        }
        return null;
    }

    /** a row a target points to; attribute null = "Value" */
    public static final class Target {
        public final long id;
        public final String attribute;

        public Target(long id, String attribute) {
            this.id = id;
            this.attribute = attribute;
        }

        public String attributeOrValue() {
            return attribute != null ? attribute : ATTRIBUTE_VALUE;
        }
    }

    /** "id", "id:attribute", several separated by ";"; empty for an empty value, null if not readable */
    public static List<Target> targets(String value) {
        List<Target> targets = new ArrayList<>();
        if (value == null) return targets;
        for (String part : value.split(";")) {
            if (part.trim().isEmpty()) continue;
            Matcher m = TARGET_PART.matcher(part);
            if (!m.matches()) return null;
            String attribute = m.group(2) != null && !m.group(2).trim().isEmpty() ? m.group(2).trim() : null;
            targets.add(new Target(Long.parseLong(m.group(1)), attribute));
        }
        return targets;
    }

    /** how the object tree below a data source is read (JEStatus: JEVis API, web service: its own tables) */
    public interface Tree<T> {
        long id(T object);

        List<T> children(T object);

        boolean isDataSource(T object);

        boolean isChannel(T object);

        /** the target attribute of the object (one of {@link #TARGET_ATTRIBUTES}), null if it has none */
        String targetAttribute(T object);
    }

    /** a target object with its nearest channel (null if none) */
    public static final class Found<T> {
        public final T object;
        public final String attribute;
        public final T channel;
        public final List<String> path;

        Found(T object, String attribute, T channel, List<String> path) {
            this.object = object;
            this.attribute = attribute;
            this.channel = channel;
            this.path = path;
        }
    }

    /**
     * The target objects below the data source in the order of {@link Tree#children}, each with its nearest channel
     * (itself if it is one); data sources below are skipped (they are checked on their own).
     */
    public static <T> List<Found<T>> targetObjects(Tree<T> tree, T source, java.util.function.Function<T, String> name) {
        List<Found<T>> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        seen.add(tree.id(source));
        collect(tree, source, null, new ArrayList<>(), name, result, seen);
        return result;
    }

    private static <T> void collect(Tree<T> tree, T parent, T channel, List<String> path, java.util.function.Function<T, String> name,
                                    List<Found<T>> result, Set<Long> seen) {
        for (T child : tree.children(parent)) {
            if (!seen.add(tree.id(child))) continue;
            if (tree.isDataSource(child)) continue;
            T nearest = tree.isChannel(child) ? child : channel;
            String attribute = tree.targetAttribute(child);
            if (attribute != null) result.add(new Found<>(child, attribute, nearest, new ArrayList<>(path)));
            List<String> below = new ArrayList<>(path);
            below.add(name.apply(child));
            collect(tree, child, nearest, below, name, result, seen);
        }
    }
}
