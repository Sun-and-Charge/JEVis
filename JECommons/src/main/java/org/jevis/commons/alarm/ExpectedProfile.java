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
package org.jevis.commons.alarm;

import org.joda.time.DateTime;
import org.joda.time.DateTimeConstants;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;

import java.util.*;
import java.util.function.Predicate;

/**
 * The usual curve of a row learned from its own history (alarm rule "Erwartungswert", docs/ALARMS-OUTAGE.md): per day
 * type (working day, Saturday, Sunday/holiday) and local time of day, the expected value is the median of the
 * reference values and the band is the median ± the robust spread (1.4826 × median absolute deviation) times the
 * sensitivity factor, but at least a minimum width so that constant stretches (e.g. 0 at night) do not alarm on tiny
 * changes. Nothing is stored: the profile is computed from the history whenever it is needed.
 */
public final class ExpectedProfile {

    public enum DayType {WORKDAY, SATURDAY, SUNDAY_HOLIDAY}

    public enum Sensitivity {
        LOW(4.5, 0.20), MEDIUM(3.5, 0.10), HIGH(2.5, 0.05);

        /** multiple of the robust standard deviation */
        public final double factor;
        /** minimum half width of the band relative to the expected value */
        public final double relativeMinimum;

        Sensitivity(double factor, double relativeMinimum) {
            this.factor = factor;
            this.relativeMinimum = relativeMinimum;
        }

        public static Sensitivity parse(String value) {
            if (value == null) return MEDIUM;
            for (Sensitivity s : values()) if (s.name().equalsIgnoreCase(value.trim())) return s;
            return MEDIUM;
        }
    }

    /** scale of the median absolute deviation to the standard deviation of a normal distribution */
    static final double MAD_SCALE = 1.4826;
    /** minimum half width relative to the largest expected value of the profile (for slots with an expected 0) */
    static final double PROFILE_MINIMUM = 0.02;
    /** a slot needs at least this many reference values */
    public static final int MIN_REFERENCE_VALUES = 3;

    /** expected value and band of one slot */
    public static final class Band {
        public final double expected;
        public final double lower;
        public final double upper;
        /** number of reference values */
        public final int count;

        Band(double expected, double lower, double upper, int count) {
            this.expected = expected;
            this.lower = lower;
            this.upper = upper;
            this.count = count;
        }

        /** @return the band multiplied by a positive factor (temperature adjustment) */
        public Band scaled(double factor) {
            return new Band(expected * factor, lower * factor, upper * factor, count);
        }
    }

    private final DateTimeZone zone;
    private final Predicate<java.time.LocalDate> holiday;
    private final Map<DayType, Map<Integer, Band>> bands = new EnumMap<>(DayType.class);

    private ExpectedProfile(DateTimeZone zone, Predicate<java.time.LocalDate> holiday) {
        this.zone = zone;
        this.holiday = holiday;
    }

    /**
     * @param history  the reference values (any order); values outside the learning period must already be left out
     * @param zone     local time zone of the row (site)
     * @param holiday  holidays of the site, may be null
     * @param excluded time stamps not to learn from (e.g. acknowledged alarms), may be null
     */
    public static ExpectedProfile learn(Collection<AlarmRuleEvaluator.Point> history, DateTimeZone zone,
                                        Predicate<java.time.LocalDate> holiday, Sensitivity sensitivity,
                                        Predicate<DateTime> excluded) {
        ExpectedProfile profile = new ExpectedProfile(zone, holiday);
        Map<DayType, Map<Integer, List<Double>>> values = new EnumMap<>(DayType.class);
        for (AlarmRuleEvaluator.Point p : history) {
            if (Double.isNaN(p.value) || Double.isInfinite(p.value)) continue;
            if (excluded != null && excluded.test(p.ts)) continue;
            DateTime local = p.ts.withZone(zone);
            values.computeIfAbsent(dayType(local.toLocalDate(), holiday), k -> new HashMap<>())
                    .computeIfAbsent(local.getMinuteOfDay(), k -> new ArrayList<>()).add(p.value);
        }

        double largest = 0;
        Map<DayType, Map<Integer, double[]>> medians = new EnumMap<>(DayType.class);
        for (Map.Entry<DayType, Map<Integer, List<Double>>> day : values.entrySet()) {
            for (Map.Entry<Integer, List<Double>> slot : day.getValue().entrySet()) {
                List<Double> list = slot.getValue();
                if (list.size() < MIN_REFERENCE_VALUES) continue;
                double median = median(list);
                List<Double> deviations = new ArrayList<>(list.size());
                for (double v : list) deviations.add(Math.abs(v - median));
                double spread = MAD_SCALE * median(deviations);
                medians.computeIfAbsent(day.getKey(), k -> new HashMap<>()).put(slot.getKey(), new double[]{median, spread, list.size(), java.util.Collections.min(list)});
                largest = Math.max(largest, Math.abs(median));
            }
        }
        double profileMinimum = PROFILE_MINIMUM * largest;
        for (Map.Entry<DayType, Map<Integer, double[]>> day : medians.entrySet()) {
            Map<Integer, Band> slots = new HashMap<>();
            for (Map.Entry<Integer, double[]> slot : day.getValue().entrySet()) {
                double median = slot.getValue()[0];
                double half = Math.max(sensitivity.factor * slot.getValue()[1],
                        Math.max(sensitivity.relativeMinimum * Math.abs(median), profileMinimum));
                double lower = median - half;
                /* a slot that never went below zero (consumption) gets no band below zero */
                if (slot.getValue()[3] >= 0) lower = Math.max(0, lower);
                slots.put(slot.getKey(), new Band(median, lower, median + half, (int) slot.getValue()[2]));
            }
            profile.bands.put(day.getKey(), slots);
        }
        return profile;
    }

    public static DayType dayType(LocalDate date, Predicate<java.time.LocalDate> holiday) {
        if (date.getDayOfWeek() == DateTimeConstants.SUNDAY || (holiday != null && holiday.test(java.time.LocalDate.of(date.getYear(), date.getMonthOfYear(), date.getDayOfMonth())))) {
            return DayType.SUNDAY_HOLIDAY;
        }
        return date.getDayOfWeek() == DateTimeConstants.SATURDAY ? DayType.SATURDAY : DayType.WORKDAY;
    }

    /** @return the band at the time stamp, null if the slot has too few reference values */
    public Band bandAt(DateTime ts) {
        DateTime local = ts.withZone(zone);
        Map<Integer, Band> slots = bands.get(dayType(local.toLocalDate(), holiday));
        return slots == null ? null : slots.get(local.getMinuteOfDay());
    }

    /** @return the bands of a day type by minute of the day (sorted), empty if there are none */
    public SortedMap<Integer, Band> slots(DayType type) {
        Map<Integer, Band> slots = bands.get(type);
        return slots == null ? new TreeMap<>() : new TreeMap<>(slots);
    }

    public boolean isEmpty() {
        return bands.isEmpty();
    }

    static double median(List<Double> values) {
        double[] sorted = new double[values.size()];
        for (int i = 0; i < sorted.length; i++) sorted[i] = values.get(i);
        Arrays.sort(sorted);
        int mid = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2;
    }
}
