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
 * Checks the values of a row against its learned pattern ({@link ExpectedProfile}). The band at a time stamp comes
 * from the {@code weeks} weeks before the start (Monday 00:00 local) of its week, so the alarm check and the band in
 * the charts always agree, whatever period is looked at.
 * <ul>
 *     <li>curve: {@code slots} values in a row above (or below) the band give one alarm, at the value that completes
 *     the run; a run that continues does not alarm again. Silent/standby/validity times apply as for other rules;</li>
 *     <li>daily total: the sum of a completed day deviates by more than {@code dailyPercent} from the sum of the
 *     expected values (the day must have at least 90 % of its expected values); the alarm sits on the day's last
 *     value. Silent/standby/validity times do not apply to the daily total;</li>
 *     <li>learning: while the history before a week covers less than {@code minHistoryWeeks}, nothing is checked.</li>
 * </ul>
 */
public final class PatternCheck {

    public static final int DEFAULT_WEEKS = 4;
    public static final int DEFAULT_SLOTS = 4;
    public static final double DEFAULT_DAILY_PERCENT = 25;
    public static final int MIN_HISTORY_WEEKS = 4;
    /** share of the expected values a day needs for the daily total check */
    static final double DAY_COMPLETENESS = 0.9;

    private PatternCheck() {
    }

    /** settings of a rule "Erwartungswert" */
    public static final class Settings {
        public int weeks = DEFAULT_WEEKS;
        public ExpectedProfile.Sensitivity sensitivity = ExpectedProfile.Sensitivity.MEDIUM;
        /** values in a row outside the band for a curve alarm, 0 = no curve check */
        public int slots = DEFAULT_SLOTS;
        /** allowed deviation of the daily total in percent, null = no daily check */
        public Double dailyPercent = DEFAULT_DAILY_PERCENT;
        /** leave acknowledged alarms out of the learning */
        public boolean excludeAcknowledged = false;
        public int minHistoryWeeks = MIN_HISTORY_WEEKS;
    }

    /** the result of a check */
    public static final class Result {
        public final List<AlarmRuleEvaluator.Hit> hits = new ArrayList<>();
        /** the newest checked week had too little history ("lernt noch") */
        public boolean learning;
    }

    /** expected value and band at a time stamp of a row, for charts */
    public static final class BandPoint {
        public final DateTime ts;
        public final double expected;
        public final double lower;
        public final double upper;
        /** the shown value at this time stamp, null if not known */
        public final Double value;

        BandPoint(DateTime ts, ExpectedProfile.Band band) {
            this(ts, band.expected, band.lower, band.upper, null);
        }

        public BandPoint(DateTime ts, double expected, double lower, double upper, Double value) {
            this.ts = ts;
            this.expected = expected;
            this.lower = lower;
            this.upper = upper;
            this.value = value;
        }

        /** @return 1 above the band, -1 below, 0 inside or without value */
        public int side() {
            if (value == null) return 0;
            return value > upper ? 1 : value < lower ? -1 : 0;
        }
    }

    /** @return the first moment of the history needed to check or show values from {@code from} */
    public static DateTime historyStart(DateTime from, Settings settings, DateTimeZone zone) {
        return weekStart(from, zone).minusWeeks(settings.weeks);
    }

    /**
     * @param points   the values of the row sorted by time, from {@link #historyStart} up to now; values before
     *                 {@code from} are only used for learning and for runs that started earlier
     * @param from     first time stamp to report (inclusive)
     * @param now      the end of the check; days that ended after it are not totalled
     * @param excluded time stamps not to learn from, may be null
     */
    public static Result evaluate(AlarmRule rule, List<AlarmRuleEvaluator.Point> points, DateTime from, DateTime now,
                                  DateTimeZone zone, Predicate<java.time.LocalDate> holiday, Predicate<DateTime> excluded) {
        Settings settings = rule.getPattern() != null ? rule.getPattern() : new Settings();
        Result result = new Result();
        Profiles profiles = new Profiles(points, settings, zone, holiday, excluded);
        if (points.isEmpty()) return result;

        if (settings.slots > 0) curve(rule, settings, points, from, profiles, result);
        if (settings.dailyPercent != null) daily(rule, settings, points, from, now, zone, profiles, result);
        DateTime last = points.get(points.size() - 1).ts;
        result.learning = last.isBefore(from) ? profiles.learning(from) : profiles.learning(last);
        return result;
    }

    /** @return the band at each time stamp (time stamps without a band are left out) */
    public static List<BandPoint> bands(List<AlarmRuleEvaluator.Point> history, List<DateTime> timestamps, Settings settings,
                                        DateTimeZone zone, Predicate<java.time.LocalDate> holiday) {
        Profiles profiles = new Profiles(history, settings, zone, holiday, null);
        List<BandPoint> bands = new ArrayList<>();
        for (DateTime ts : timestamps) {
            if (profiles.learning(ts)) continue;
            ExpectedProfile.Band band = profiles.at(ts).bandAt(ts);
            if (band != null) bands.add(new BandPoint(ts, band));
        }
        return bands;
    }

    private static void curve(AlarmRule rule, Settings settings, List<AlarmRuleEvaluator.Point> points, DateTime from,
                              Profiles profiles, Result result) {
        long maxGap = (long) (2.5 * typicalStep(points));
        /* at most one curve alarm per row and local day: the runs are rebuilt from the whole history in every
           check, so a run completed earlier that day (also before from) blocks the later ones */
        org.joda.time.LocalDate alarmedDay = null;
        int side = 0;
        int length = 0;
        DateTime previous = null;
        for (AlarmRuleEvaluator.Point p : points) {
            boolean usable = !profiles.learning(p.ts) && (rule.getValid() == null || rule.getValid().test(p.ts));
            ExpectedProfile.Band band = usable ? profiles.at(p.ts).bandAt(p.ts) : null;
            int now = band == null ? 0 : p.value > band.upper ? 1 : p.value < band.lower ? -1 : 0;
            boolean continues = previous != null && p.ts.getMillis() - previous.getMillis() <= maxGap;
            if (now == 0) {
                length = 0;
            } else if (now == side && continues && length > 0) {
                length++;
            } else {
                length = 1;
            }
            side = now;
            previous = p.ts;
            if (length == settings.slots) {
                int log = AlarmRuleEvaluator.logValue(rule, p.ts);
                if (log == AlarmRuleEvaluator.LOG_STANDBY) continue;
                org.joda.time.LocalDate day = p.ts.withZone(profiles.zone).toLocalDate();
                if (day.equals(alarmedDay)) continue;
                alarmedDay = day;
                if (p.ts.isBefore(from)) continue;
                result.hits.add(new AlarmRuleEvaluator.Hit(p.ts, p.value, side > 0 ? band.upper : band.lower,
                        side > 0 ? ">" : "<", log, AlarmType.PATTERN, rule));
            }
        }
    }

    private static void daily(AlarmRule rule, Settings settings, List<AlarmRuleEvaluator.Point> points, DateTime from,
                              DateTime now, DateTimeZone zone, Profiles profiles, Result result) {
        /* sum, count and last time stamp per local day */
        Map<LocalDate, double[]> days = new TreeMap<>();
        for (AlarmRuleEvaluator.Point p : points) {
            double[] day = days.computeIfAbsent(p.ts.withZone(zone).toLocalDate(), k -> new double[3]);
            day[0] += p.value;
            day[1]++;
            day[2] = Math.max(day[2], p.ts.getMillis());
        }
        for (Map.Entry<LocalDate, double[]> entry : days.entrySet()) {
            DateTime start = entry.getKey().toDateTimeAtStartOfDay(zone);
            DateTime end = entry.getKey().plusDays(1).toDateTimeAtStartOfDay(zone);
            /* only days with values of this check (last value not before from) that have ended; JEAlarm continues
               after the last alarm, so a day alarmed at its last value is not checked again */
            DateTime last = new DateTime((long) entry.getValue()[2], zone);
            if (last.isBefore(from) || end.isAfter(now) || profiles.learning(start)) continue;
            SortedMap<Integer, ExpectedProfile.Band> slots = profiles.at(start).slots(ExpectedProfile.dayType(entry.getKey(), profiles.holiday));
            if (slots.isEmpty() || entry.getValue()[1] < DAY_COMPLETENESS * slots.size()) continue;
            double expected = 0;
            for (ExpectedProfile.Band band : slots.values()) expected += band.expected;
            if (Math.abs(expected) < 1e-9) continue;
            double actual = entry.getValue()[0];
            double limit = settings.dailyPercent / 100d;
            double deviation = (actual - expected) / Math.abs(expected);
            if (Math.abs(deviation) <= limit) continue;
            boolean above = deviation > 0;
            result.hits.add(new AlarmRuleEvaluator.Hit(last, actual, expected + (above ? 1 : -1) * limit * Math.abs(expected),
                    above ? ">" : "<", AlarmRuleEvaluator.LOG_NORMAL, AlarmType.PATTERN_DAY, rule));
        }
    }

    /** @return whether the history starting at {@code first} is too short for the week of {@code ts} */
    public static boolean learning(DateTime first, DateTime ts, Settings settings, DateTimeZone zone) {
        return first == null || first.isAfter(weekStart(ts, zone).minusWeeks(settings.minHistoryWeeks));
    }

    static DateTime weekStart(DateTime ts, DateTimeZone zone) {
        return ts.withZone(zone).toLocalDate().withDayOfWeek(DateTimeConstants.MONDAY).toDateTimeAtStartOfDay(zone);
    }

    /** median distance between neighbouring values (the row's period), at least one minute */
    static long typicalStep(List<AlarmRuleEvaluator.Point> points) {
        if (points.size() < 2) return 60_000L;
        List<Double> steps = new ArrayList<>();
        for (int i = 1; i < points.size(); i++) {
            steps.add((double) (points.get(i).ts.getMillis() - points.get(i - 1).ts.getMillis()));
        }
        return Math.max(60_000L, (long) ExpectedProfile.median(steps));
    }

    /** the profiles per week, learned on first use */
    private static final class Profiles {
        private final List<AlarmRuleEvaluator.Point> points;
        private final Settings settings;
        private final DateTimeZone zone;
        private final Predicate<java.time.LocalDate> holiday;
        private final Predicate<DateTime> excluded;
        private final Map<DateTime, ExpectedProfile> byWeek = new HashMap<>();
        private final DateTime first;

        Profiles(List<AlarmRuleEvaluator.Point> points, Settings settings, DateTimeZone zone,
                 Predicate<java.time.LocalDate> holiday, Predicate<DateTime> excluded) {
            this.points = points;
            this.settings = settings;
            this.zone = zone;
            this.holiday = holiday;
            this.excluded = excluded;
            this.first = points.isEmpty() ? null : points.get(0).ts;
        }

        /** too little history before the week of the time stamp */
        boolean learning(DateTime ts) {
            return PatternCheck.learning(first, ts, settings, zone);
        }

        ExpectedProfile at(DateTime ts) {
            DateTime week = weekStart(ts, zone);
            return byWeek.computeIfAbsent(week, w -> {
                DateTime start = w.minusWeeks(settings.weeks);
                List<AlarmRuleEvaluator.Point> history = new ArrayList<>();
                for (AlarmRuleEvaluator.Point p : points) {
                    if (!p.ts.isBefore(start) && p.ts.isBefore(w)) history.add(p);
                }
                return ExpectedProfile.learn(history, zone, holiday, settings.sensitivity, excluded);
            });
        }
    }
}
