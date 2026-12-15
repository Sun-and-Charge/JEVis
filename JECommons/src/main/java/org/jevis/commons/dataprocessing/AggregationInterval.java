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
import org.joda.time.DateTimeConstants;
import org.joda.time.DateTimeZone;
import org.joda.time.Interval;
import org.joda.time.Period;
import org.joda.time.PeriodType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * An aggregation step: one of the fixed {@link AggregationPeriod}s or a free interval (item 04 B), stored as an ISO 8601
 * duration with exactly one unit: {@code PT17M}, {@code PT3H}, {@code P10D}, {@code P2W}, {@code P2M}.
 * <p>
 * The free interval is stored in the same places as the fixed steps (analysis/dashboard key "aggregationPeriod", REST
 * parameter "ap", report attribute "Aggregation"); readers that only know {@link AggregationPeriod#parseAggregation}
 * see it as NONE.
 * <p>
 * Buckets of a free interval have a fixed anchor, independent of the requested period: minutes and hours restart at
 * every 00:00 (the last bucket of a day may be shorter), days at the 1st of every month (the last bucket of a month may
 * be shorter), months at every January 1st, weeks run on from Monday 1970-01-05 without restart.
 */
public final class AggregationInterval {

    /** a free interval must not be shorter */
    public static final int MIN_MINUTES = 1;
    /** at most this many buckets per request (a longer request is refused instead of looping for long) */
    public static final int MAX_BUCKETS = 250_000;

    public enum Unit {MINUTES, HOURS, DAYS, WEEKS, MONTHS}

    public static final AggregationInterval NONE = new AggregationInterval(AggregationPeriod.NONE, null, 0);

    /** Monday 1970-01-05, the anchor of the week grid */
    private static final int WEEK_ANCHOR_YEAR = 1970, WEEK_ANCHOR_MONTH = 1, WEEK_ANCHOR_DAY = 5;

    private final AggregationPeriod fixed;
    private final Unit unit;
    private final int amount;

    private AggregationInterval(AggregationPeriod fixed, Unit unit, int amount) {
        this.fixed = fixed;
        this.unit = unit;
        this.amount = amount;
    }

    public static AggregationInterval of(AggregationPeriod period) {
        return period == null || period == AggregationPeriod.NONE ? NONE : new AggregationInterval(period, null, 0);
    }

    /**
     * @throws IllegalArgumentException if the amount is below 1 (or minutes below {@link #MIN_MINUTES})
     */
    public static AggregationInterval free(int amount, Unit unit) {
        Objects.requireNonNull(unit, "unit");
        if (amount < 1 || (unit == Unit.MINUTES && amount < MIN_MINUTES)) {
            throw new IllegalArgumentException("interval amount must be at least 1: " + amount);
        }
        return new AggregationInterval(null, unit, amount);
    }

    /**
     * An ISO duration with one unit (see the class comment) becomes a free interval, everything else a fixed step via
     * {@link AggregationPeriod#parseAggregation} (unknown text = NONE). An ISO text with several units, seconds or an
     * amount below 1 is refused.
     *
     * @throws IllegalArgumentException for an ISO text that is not a valid free interval
     */
    public static AggregationInterval parse(String text) {
        if (text == null || text.trim().isEmpty()) return NONE;
        String t = text.trim();
        if (!isIsoText(t)) return of(AggregationPeriod.parseAggregation(t));
        Period p;
        try {
            p = Period.parse(t.toUpperCase(Locale.ROOT));
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("not an ISO interval: " + text, ex);
        }
        Unit unit = null;
        int amount = 0;
        int units = 0;
        if (p.getMinutes() != 0) { unit = Unit.MINUTES; amount = p.getMinutes(); units++; }
        if (p.getHours() != 0) { unit = Unit.HOURS; amount = p.getHours(); units++; }
        if (p.getDays() != 0) { unit = Unit.DAYS; amount = p.getDays(); units++; }
        if (p.getWeeks() != 0) { unit = Unit.WEEKS; amount = p.getWeeks(); units++; }
        if (p.getMonths() != 0) { unit = Unit.MONTHS; amount = p.getMonths(); units++; }
        if (p.getYears() != 0 || p.getSeconds() != 0 || p.getMillis() != 0 || units != 1) {
            throw new IllegalArgumentException("a free interval needs exactly one of minutes, hours, days, weeks, months: " + text);
        }
        return free(amount, unit);
    }

    /** like {@link #parse} but an invalid ISO text gives NONE */
    public static AggregationInterval parseOrNone(String text) {
        try {
            return parse(text);
        } catch (IllegalArgumentException ex) {
            return NONE;
        }
    }

    /** whether the text is written as an ISO duration ("P…"); says nothing about its validity */
    public static boolean isIsoText(String text) {
        return text != null && text.trim().length() > 1 && (text.trim().charAt(0) == 'P' || text.trim().charAt(0) == 'p');
    }

    public boolean isFree() {
        return unit != null;
    }

    public boolean isNone() {
        return !isFree() && fixed == AggregationPeriod.NONE;
    }

    /** the fixed step; {@link AggregationPeriod#CUSTOM} for a free interval (only "not NONE" matters there) */
    public AggregationPeriod getAggregationPeriod() {
        return isFree() ? AggregationPeriod.CUSTOM : fixed;
    }

    public Unit getUnit() {
        return unit;
    }

    public int getAmount() {
        return amount;
    }

    /** the length of one bucket (for a fixed step as {@link AggregationPeriod#getJodaPeriod}) */
    public Period getPeriod() {
        if (!isFree()) return AggregationPeriod.getJodaPeriod(fixed);
        switch (unit) {
            case MINUTES:
                return Period.minutes(amount);
            case HOURS:
                return Period.hours(amount);
            case DAYS:
                return Period.days(amount);
            case WEEKS:
                return Period.weeks(amount);
            default:
                return Period.months(amount);
        }
    }

    /** whether a bucket covers whole days or more (as DAILY and coarser: work days apply, units are sums per day…) */
    public boolean isDayOrLonger() {
        if (isFree()) return unit != Unit.MINUTES && unit != Unit.HOURS;
        switch (fixed) {
            case DAILY:
            case WEEKLY:
            case MONTHLY:
            case QUARTERLY:
            case YEARLY:
            case THREEYEARS:
            case FIVEYEARS:
            case TENYEARS:
                return true;
            default:
                return false;
        }
    }

    /** the stored text: the enum name or the ISO duration */
    @Override
    public String toString() {
        if (!isFree()) return fixed.name();
        return getPeriod().normalizedStandard(periodType()).toString();
    }

    private PeriodType periodType() {
        switch (unit) {
            case MINUTES:
                return PeriodType.minutes();
            case HOURS:
                return PeriodType.hours();
            case DAYS:
                return PeriodType.days();
            case WEEKS:
                return PeriodType.weeks();
            default:
                return PeriodType.months();
        }
    }

    /** the start of the anchor span that contains {@code t}: the day (minutes, hours), month (days), year (months) */
    private DateTime spanStart(DateTime t) {
        switch (unit) {
            case MINUTES:
            case HOURS:
                return t.withTimeAtStartOfDay();
            case DAYS:
                return t.withDayOfMonth(1).withTimeAtStartOfDay();
            case MONTHS:
                return t.withDayOfYear(1).withTimeAtStartOfDay();
            default:
                return weekStart(t);
        }
    }

    private DateTime nextSpan(DateTime spanStart) {
        switch (unit) {
            case MINUTES:
            case HOURS:
                return spanStart.plusDays(1).withTimeAtStartOfDay();
            case DAYS:
                return spanStart.plusMonths(1).withDayOfMonth(1).withTimeAtStartOfDay();
            case MONTHS:
                return spanStart.plusYears(1).withDayOfYear(1).withTimeAtStartOfDay();
            default:
                return null;
        }
    }

    /** weeks: the Monday 00:00 that starts the bucket of {@code t}, counted in whole buckets from 1970-01-05 */
    private DateTime weekStart(DateTime t) {
        DateTime anchor = new DateTime(WEEK_ANCHOR_YEAR, WEEK_ANCHOR_MONTH, WEEK_ANCHOR_DAY, 0, 0, t.getZone());
        DateTime monday = t.withDayOfWeek(DateTimeConstants.MONDAY).withTimeAtStartOfDay();
        int weeks = org.joda.time.Weeks.weeksBetween(anchor.toLocalDate(), monday.toLocalDate()).getWeeks();
        int back = Math.floorMod(weeks, amount);
        return monday.minusWeeks(back);
    }

    private DateTime step(DateTime t) {
        switch (unit) {
            case MINUTES:
                return t.plusMinutes(amount);
            case HOURS:
                return t.plusHours(amount);
            case DAYS:
                return t.plusDays(amount).withTimeAtStartOfDay();
            case WEEKS:
                return t.plusWeeks(amount).withTimeAtStartOfDay();
            default:
                return t.plusMonths(amount).withTimeAtStartOfDay();
        }
    }

    /** the start of the bucket that contains {@code t} (free intervals; a fixed step returns {@code t}) */
    public DateTime bucketStart(DateTime t, DateTimeZone zone) {
        if (!isFree() || t == null) return t;
        DateTime local = t.withZone(zone);
        DateTime start = spanStart(local);
        if (unit == Unit.WEEKS) return start;
        DateTime end = nextSpan(start);
        DateTime b = start;
        for (;;) {
            DateTime n = step(b);
            if (n.isAfter(end)) n = end;
            if (n.isAfter(local)) return b;
            b = n;
        }
    }

    /**
     * The buckets of a free interval that overlap [from, to): the first one may start before {@code from}, the last one
     * may end after {@code to}.
     *
     * @throws IllegalArgumentException for a fixed step or more than {@link #MAX_BUCKETS} buckets
     */
    public List<Interval> buckets(DateTime from, DateTime to, DateTimeZone zone) {
        if (!isFree()) throw new IllegalArgumentException("buckets() is for free intervals: " + this);
        List<Interval> result = new ArrayList<>();
        if (from == null || to == null || !from.isBefore(to)) return result;
        /* the grid is fixed, the first and last bucket are clipped to [from, to): no value contains data outside */
        DateTime start = from.withZone(zone);
        DateTime end = to.withZone(zone);
        DateTime b = bucketStart(from, zone);
        DateTime spanEnd = unit == Unit.WEEKS ? null : nextSpan(spanStart(b));
        while (b.isBefore(end)) {
            DateTime n = step(b);
            if (spanEnd != null && !n.isBefore(spanEnd)) {
                n = spanEnd;
                spanEnd = nextSpan(spanEnd);
            }
            DateTime s = b.isBefore(start) ? start : b;
            DateTime e = n.isAfter(end) ? end : n;
            if (s.isBefore(e)) result.add(new Interval(s, e));
            if (result.size() > MAX_BUCKETS) {
                throw new IllegalArgumentException("too many buckets (> " + MAX_BUCKETS + ") for " + this + " between " + from + " and " + to);
            }
            b = n;
        }
        return result;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AggregationInterval)) return false;
        AggregationInterval that = (AggregationInterval) o;
        return amount == that.amount && fixed == that.fixed && unit == that.unit;
    }

    @Override
    public int hashCode() {
        return Objects.hash(fixed, unit, amount);
    }
}
