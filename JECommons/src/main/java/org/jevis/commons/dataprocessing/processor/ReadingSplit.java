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
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Distributes the consumption between counter readings day-exactly to clean periods (R12, docs/DATA-PROCESSING.md
 * "Readings split day-exactly"). Pure arithmetic without JEVis objects: readings (time, value, note), the clean periods
 * (any length, built in local time by the caller) and optionally the values of a reference row in, values with notes
 * out.
 * <ul>
 * <li>The consumption c = r2 − r1 of two consecutive readings goes to every clean period P overlapping [t1, t2):
 * linear c × |P ∩ [t1, t2)| / (t2 − t1) in real time, or weighted by the reference c × W(P ∩ [t1, t2)) / W([t1, t2)),
 * a reference value counting with the overlapping share of its span. Without reference values in the interval,
 * with W ≤ 0, or when reference values with a period do not cover the whole interval (a missing value is a gap), the
 * interval falls back to linear ({@code split(p,l)}).</li>
 * <li>Negative c: counter overflow ({@code cof}) or reset by period ({@code rbp}) like the differential step, else no
 * consumption and {@code wcv} on the periods the interval covers.</li>
 * <li>Meter exchange: two consecutive readings with the note "Meter Tausch" (old final, new start) or a reading with
 * the token {@code cc}: the interval before it has no consumption, the periods it touches get {@code mx}.</li>
 * <li>Open period: a period gets a value only when its end is not after the last reading; periods without any
 * reading interval stay empty.</li>
 * <li>Mark {@code split(p)}: p = the share of the value that came from reading intervals not lying completely inside
 * the period (absolute values; for a value of 0 the share of time).</li>
 * </ul>
 */
public final class ReadingSplit {

    /** note of the two readings of a meter exchange (web app, Control Center meter change) */
    public static final String NOTE_EXCHANGE = "Meter Tausch";
    /** token of a counter change reading (the interval ending with it has no consumption) */
    public static final String TOKEN_COUNTER_CHANGE = "cc";
    public static final String TOKEN_DIFFERENTIAL = "diff";
    public static final String TOKEN_COUNTER_OVERFLOW = "cof";
    public static final String TOKEN_RESET_BY_PERIOD = "rbp";
    public static final String TOKEN_WRONG_COUNTER_VALUE = "wcv";
    public static final String TOKEN_USER_VALUE = "userValue";

    /** a counter reading */
    public static final class Reading {
        final long time;
        final double value;
        final String note;

        public Reading(long time, double value, String note) {
            this.time = time;
            this.value = value;
            this.note = note;
        }

        public Reading(DateTime time, double value, String note) {
            this(time.getMillis(), value, note);
        }

        public long getTime() {
            return time;
        }

        public double getValue() {
            return value;
        }

        public String getNote() {
            return note;
        }
    }

    /** a clean period [start, end) */
    public static final class Slot {
        final long start;
        final long end;

        public Slot(long start, long end) {
            this.start = start;
            this.end = end;
        }

        public Slot(DateTime start, DateTime end) {
            this(start.getMillis(), end.getMillis());
        }

        public long getStart() {
            return start;
        }

        public long getEnd() {
            return end;
        }
    }

    /** a value of the reference row covering [start, end), or the instant start when start == end */
    public static final class Span {
        final long start;
        final long end;
        final double value;

        public Span(long start, long end, double value) {
            this.start = start;
            this.end = Math.max(start, end);
            this.value = value;
        }

        public Span(DateTime start, DateTime end, double value) {
            this(start.getMillis(), end.getMillis(), value);
        }
    }

    /** the clean value of one slot */
    public static final class Result {
        private Double value;
        private String note;
        private double share;
        private Character weighting;

        /** @return the consumption of the period, null when the period stays empty (open or no readings) */
        public Double getValue() {
            return value;
        }

        /** @return the note ({@code diff}, flags, {@code split(...)}), null when the period stays empty */
        public String getNote() {
            return note;
        }

        /** @return 0..1, the share of the value distributed from reading intervals reaching beyond the period */
        public double getShare() {
            return share;
        }

        /** @return 'w' weighted, 'l' linear fallback, null linear without reference */
        public Character getWeighting() {
            return weighting;
        }
    }

    private final DateTimeZone zone;
    private final List<Long> overflowFrom = new ArrayList<>();
    private final List<Double> overflowValue = new ArrayList<>();
    private Period resetPeriod;

    /** @param zone the local time zone (reset by period) */
    public ReadingSplit(DateTimeZone zone) {
        this.zone = zone != null ? zone : DateTimeZone.getDefault();
    }

    /** a counter overflow value valid for readings after {@code from} (like the attribute "Counter Overflow") */
    public ReadingSplit counterOverflow(long from, double value) {
        overflowFrom.add(from);
        overflowValue.add(value);
        return this;
    }

    /** the counter is reset at the start of every such period (P1Y, P1M, P1W, P1D); null for no reset */
    public ReadingSplit resetByPeriod(Period period) {
        this.resetPeriod = period;
        return this;
    }

    /**
     * Consecutive clean periods in local time from {@code from} (inclusive) until {@code to} is reached.
     */
    public static List<Slot> slots(DateTime from, DateTime to, Period period, DateTimeZone zone) {
        List<Slot> list = new ArrayList<>();
        DateTime t = from.withZone(zone);
        while (t.isBefore(to)) {
            DateTime next = t.plus(period);
            if (!next.isAfter(t)) break;
            list.add(new Slot(t, next));
            t = next;
        }
        return list;
    }

    // ------------------------------------------------------------------------------------------------ split

    private static final class Accumulator {
        double value;
        double abs;
        double estAbs;
        long time;
        long estTime;
        boolean weighted;
        boolean fallback;
        boolean exchange;
        boolean overflow;
        boolean reset;
        boolean wrong;
        boolean user;
    }

    /**
     * @param readings  the counter readings (any order; equal times: the last one wins)
     * @param slots     the clean periods, sorted, not overlapping
     * @param reference the values of the reference row, null for linear distribution without reference
     * @return one result per slot, same order
     */
    public List<Result> split(List<Reading> readings, List<Slot> slots, List<Span> reference) {
        List<Reading> sorted = new ArrayList<>();
        for (Reading r : readings) {
            if (r != null && !Double.isNaN(r.value) && !Double.isInfinite(r.value)) sorted.add(r);
        }
        sorted.sort(Comparator.comparingLong(r -> r.time));
        List<Reading> rs = new ArrayList<>();
        for (Reading r : sorted) {
            if (!rs.isEmpty() && rs.get(rs.size() - 1).time == r.time) rs.set(rs.size() - 1, r);
            else rs.add(r);
        }

        List<Span> refs = null;
        long[] maxEnd = null;
        boolean spansWithPeriod = false;
        if (reference != null) {
            refs = new ArrayList<>(reference);
            refs.sort(Comparator.comparingLong(s -> s.start));
            maxEnd = new long[refs.size()];
            long m = Long.MIN_VALUE;
            for (int i = 0; i < refs.size(); i++) {
                m = Math.max(m, refs.get(i).end);
                maxEnd[i] = m;
                if (refs.get(i).end > refs.get(i).start) spansWithPeriod = true;
            }
        }

        Accumulator[] acc = new Accumulator[slots.size()];
        long[] slotStarts = new long[slots.size()];
        long[] slotEnds = new long[slots.size()];
        for (int i = 0; i < slots.size(); i++) {
            slotStarts[i] = slots.get(i).start;
            slotEnds[i] = slots.get(i).end;
        }

        boolean secondOfPair = false;
        for (int k = 0; k + 1 < rs.size(); k++) {
            Reading r1 = rs.get(k);
            Reading r2 = rs.get(k + 1);
            long t1 = r1.time, t2 = r2.time;

            boolean pair = !secondOfPair && isExchange(r1) && isExchange(r2);
            boolean exchange = pair || hasToken(r2.note, TOKEN_COUNTER_CHANGE);
            secondOfPair = pair;

            double c = r2.value - r1.value;
            boolean overflow = false, reset = false, wrong = false;
            if (exchange) {
                c = 0;
            } else if (c < 0) {
                if (resetPeriod == null) {
                    for (int o = 0; o < overflowFrom.size(); o++) {
                        double ov = overflowValue.get(o);
                        if (t2 > overflowFrom.get(o) && ov != 0d) {
                            c = (ov - r1.value) + r2.value;
                            overflow = true;
                            break;
                        }
                    }
                } else {
                    long boundary = resetStart(t2);
                    if (boundary >= t1 && boundary <= t2) {
                        c = r2.value;
                        reset = true;
                    }
                }
                /* a reading of 0 after a positive one is a wrong value, as in the differential step */
                if (r1.value > 0 && r2.value == 0) {
                    c = 0;
                    overflow = false;
                    reset = false;
                    wrong = true;
                }
                if (c < 0) {
                    c = 0;
                    overflow = false;
                    reset = false;
                    wrong = true;
                }
            }
            boolean user = hasToken(r1.note, TOKEN_USER_VALUE) || hasToken(r2.note, TOKEN_USER_VALUE);

            /* weights of the interval */
            boolean weighted = false;
            double total = 0;
            if (refs != null && !exchange && !wrong) {
                double[] w = weight(refs, maxEnd, t1, t2);
                if (w[1] > 0 && w[0] > 0 && (!spansWithPeriod || covers(refs, maxEnd, t1, t2))) {
                    weighted = true;
                    total = w[0];
                }
            }
            boolean fallback = refs != null && !weighted && !exchange && !wrong;

            int first = firstSlotEndingAfter(slotEnds, t1);
            for (int s = first; s < slots.size() && slotStarts[s] < t2; s++) {
                long from = Math.max(slotStarts[s], t1);
                long to = Math.min(slotEnds[s], t2);
                if (to <= from) continue;
                double share;
                if (weighted) {
                    share = weight(refs, maxEnd, from, to)[0] / total;
                } else {
                    share = (double) (to - from) / (double) (t2 - t1);
                }
                double part = c * share;
                boolean inside = t1 >= slotStarts[s] && t2 <= slotEnds[s];
                Accumulator a = acc[s];
                if (a == null) acc[s] = a = new Accumulator();
                a.value += part;
                a.abs += Math.abs(part);
                a.time += to - from;
                if (!inside) {
                    a.estAbs += Math.abs(part);
                    a.estTime += to - from;
                    if (weighted) a.weighted = true;
                    if (fallback) a.fallback = true;
                }
                a.exchange |= exchange;
                a.overflow |= overflow;
                a.reset |= reset;
                a.wrong |= wrong;
                a.user |= user;
            }
        }

        long last = rs.isEmpty() ? Long.MIN_VALUE : rs.get(rs.size() - 1).time;
        List<Result> results = new ArrayList<>(slots.size());
        for (int s = 0; s < slots.size(); s++) {
            Result result = new Result();
            Accumulator a = acc[s];
            if (a != null && a.time > 0 && slotEnds[s] <= last) {
                double share = a.abs > 0 ? a.estAbs / a.abs : (double) a.estTime / (double) a.time;
                Character weighting = null;
                if (reference != null && share > 0) {
                    weighting = a.fallback ? ValueMarks.LINEAR_FALLBACK : a.weighted ? ValueMarks.WEIGHTED : null;
                }
                String note = TOKEN_DIFFERENTIAL;
                if (a.overflow) note = ValueMarks.append(note, TOKEN_COUNTER_OVERFLOW);
                if (a.reset) note = ValueMarks.append(note, TOKEN_RESET_BY_PERIOD);
                if (a.wrong) note = ValueMarks.append(note, TOKEN_WRONG_COUNTER_VALUE);
                if (a.exchange) note = ValueMarks.append(note, ValueMarks.TOKEN_EXCHANGE);
                if (a.user) note = ValueMarks.append(note, TOKEN_USER_VALUE);
                note = ValueMarks.append(note, ValueMarks.splitToken(share, weighting));
                result.value = a.value;
                result.note = note;
                result.share = share;
                result.weighting = weighting;
            }
            results.add(result);
        }
        return results;
    }

    /** the start of the reset period containing t (local time) */
    private long resetStart(long t) {
        DateTime local = new DateTime(t, zone);
        DateTime start;
        if (resetPeriod.getYears() > 0) {
            start = local.withDayOfYear(1).withTimeAtStartOfDay();
        } else if (resetPeriod.getMonths() > 0) {
            start = local.withDayOfMonth(1).withTimeAtStartOfDay();
        } else if (resetPeriod.getWeeks() > 0) {
            start = local.withDayOfWeek(1).withTimeAtStartOfDay();
        } else if (resetPeriod.getDays() > 0) {
            start = local.withTimeAtStartOfDay();
        } else {
            return Long.MIN_VALUE;
        }
        return start.getMillis();
    }

    /** index of the first slot whose end is after t (slots sorted and not overlapping) */
    private static int firstSlotEndingAfter(long[] ends, long t) {
        int lo = 0, hi = ends.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ends[mid] > t) hi = mid;
            else lo = mid + 1;
        }
        return lo;
    }

    /**
     * @return {sum of the reference values in [from, to) with their overlapping share, number of values touching it}
     */
    private static double[] weight(List<Span> refs, long[] maxEnd, long from, long to) {
        int lo = firstTouching(maxEnd, from);
        double sum = 0;
        int count = 0;
        for (int i = lo; i < refs.size(); i++) {
            Span span = refs.get(i);
            if (span.start >= to) break;
            if (span.end == span.start) {
                if (span.start >= from) {
                    sum += span.value;
                    count++;
                }
                continue;
            }
            long a = Math.max(span.start, from), b = Math.min(span.end, to);
            if (b <= a) continue;
            sum += span.value * (double) (b - a) / (double) (span.end - span.start);
            count++;
        }
        return new double[]{sum, count};
    }

    /** index of the first reference value whose span may reach from (running maximum of the ends) */
    private static int firstTouching(long[] maxEnd, long from) {
        int lo = 0, hi = maxEnd.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (maxEnd[mid] >= from) hi = mid;
            else lo = mid + 1;
        }
        return lo;
    }

    /**
     * Whether the reference values with a period cover [from, to) without a gap (e.g. daily degree days: every day of
     * the interval has a value). Values without period (instants) do not cover time and are not counted here.
     */
    private static boolean covers(List<Span> refs, long[] maxEnd, long from, long to) {
        long pos = from;
        for (int i = firstTouching(maxEnd, from); i < refs.size() && pos < to; i++) {
            Span span = refs.get(i);
            if (span.end <= span.start || span.end <= pos) continue;
            if (span.start > pos) return false;
            pos = span.end;
        }
        return pos >= to;
    }

    /** @return whether the note of a reading marks a meter exchange ("Meter Tausch", any case) */
    public static boolean isExchange(Reading reading) {
        return reading.note != null && reading.note.toLowerCase(Locale.ROOT).contains(NOTE_EXCHANGE.toLowerCase(Locale.ROOT));
    }

    /** @return whether the comma separated note contains the token (exact, trimmed) */
    static boolean hasToken(String note, String token) {
        if (note == null || note.isEmpty()) return false;
        for (String part : note.split(",")) {
            if (part.trim().equals(token)) return true;
        }
        return false;
    }

    /** an unmodifiable empty reference: weighting configured but the reference row has no values */
    public static List<Span> noReferenceValues() {
        return Collections.emptyList();
    }
}
