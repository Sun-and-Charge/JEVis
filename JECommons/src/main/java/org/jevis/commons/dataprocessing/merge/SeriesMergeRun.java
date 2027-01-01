/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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
package org.jevis.commons.dataprocessing.merge;

import org.jevis.commons.dataprocessing.merge.SeriesMerge.Cell;
import org.jevis.commons.dataprocessing.merge.SeriesMerge.Result;
import org.jevis.commons.dataprocessing.merge.SeriesMergeDefinition.SourceDef;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.joda.time.Period;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One computation of a Series Merge over a time range: loads the sources through an {@link Env} (JEVis data source in
 * JEDataProcessor, SQL in the web service preview), brings them to time spans, merges on the grid and sums into the
 * target periods. Time stamps: values with a period shorter than a day are end-stamped (span = [ts − p, ts)), a day
 * and longer start-stamped (span = [ts, ts + p) in local time), as the clean data periods (R12).
 */
public final class SeriesMergeRun {

    /** how far before the range coarse source values are looked for (monthly readings, invoices) */
    static final int LOOKBACK_ROW_DAYS = 100;
    static final int LOOKBACK_INVOICE_DAYS = 400;

    private SeriesMergeRun() {
    }

    /** a value of a row as stored: time stamp and number */
    public static final class Sample {
        public final DateTime ts;
        public final double value;

        public Sample(DateTime ts, double value) {
            this.ts = ts;
            this.value = value;
        }
    }

    /** the values of a source row */
    public static final class RowData {
        public final Period period;
        public final String unit;
        public final List<Sample> samples;

        public RowData(Period period, String unit, List<Sample> samples) {
            this.period = period;
            this.unit = unit;
            this.samples = samples;
        }
    }

    /** an invoice of the meter point: dates inclusive */
    public static final class Invoice {
        public final LocalDate start;
        public final LocalDate end;
        public final double consumption;
        public final String unit;

        public Invoice(LocalDate start, LocalDate end, double consumption, String unit) {
            this.start = start;
            this.end = end;
            this.consumption = consumption;
            this.unit = unit;
        }
    }

    /** where the run gets its data */
    public interface Env {
        /** clean values of the row with time stamps in [from, to]; null when the row is missing or not readable */
        RowData row(long id, DateTime from, DateTime to) throws Exception;

        /** the invoices below the directory (any depth) with this meter point */
        List<Invoice> invoices(long directory, String meterPoint) throws Exception;
    }

    /** a value of the merged series */
    public static final class Out {
        public final DateTime ts;
        public final double value;
        public final String note;
        public final boolean provisional;
        public final Result result;

        Out(DateTime ts, Result result) {
            this.ts = ts;
            this.value = result.value;
            this.note = result.note();
            this.provisional = result.provisional;
            this.result = result;
        }
    }

    /** the result of a run */
    public static final class Computation {
        /** values of the target periods in [from, to), gaps left out */
        public final List<Out> values = new ArrayList<>();
        /** all target period results in [from, to), gaps included (value null) */
        public final List<Result> periods = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        /** time stamp of each entry of {@link #periods} */
        public final List<DateTime> periodStamps = new ArrayList<>();
    }

    /**
     * @param from first target period starting at or after this time (aligned down to the target period)
     * @param to   last time; only target periods ending at or before it are computed
     * @param now  current time (provisional cells)
     * @param waitMillis wait time
     */
    public static Computation compute(SeriesMergeDefinition def, Env env, DateTimeZone zone, DateTime from, DateTime to,
                                      long now, long waitMillis) throws Exception {
        Computation c = new Computation();
        Period target = def.targetPeriod();
        boolean subDaily = !isDayOrLonger(target);
        DateTime start = align(from.withZone(zone), target);
        if (def.start != null) {
            DateTime first = def.start.toDateTimeAtStartOfDay(zone);
            if (start.isBefore(first)) start = align(first, target);
        }
        DateTime end = to.withZone(zone);
        if (!start.isBefore(end)) return c;

        /* sources, loaded with a look-back for coarse values */
        List<SeriesMerge.Source> sources = new ArrayList<>();
        long earliest = start.getMillis();
        for (SourceDef s : def.sources) {
            Long validFrom = s.from != null ? s.from.toDateTimeAtStartOfDay(zone).getMillis() : null;
            Long validUntil = s.until != null ? s.until.toDateTimeAtStartOfDay(zone).getMillis() : null;
            List<SeriesMerge.Value> values = new ArrayList<>();
            if (s.isInvoice()) {
                List<Invoice> invoices = env.invoices(s.directory, s.meterPoint);
                if (invoices == null) invoices = Collections.emptyList();
                for (Invoice inv : invoices) {
                    if (inv.start == null || inv.end == null || inv.end.isBefore(inv.start)) continue;
                    long a = inv.start.toDateTimeAtStartOfDay(zone).getMillis();
                    long b = inv.end.plusDays(1).toDateTimeAtStartOfDay(zone).getMillis();
                    if (b <= start.getMillis() - LOOKBACK_INVOICE_DAYS * 86_400_000L || a >= end.getMillis()) continue;
                    Double f = factor(s, inv.unit, def.unit, c);
                    if (f == null) continue;
                    values.add(new SeriesMerge.Value(a, b, inv.consumption * f));
                }
            } else {
                RowData row = env.row(s.row, start.minusDays(LOOKBACK_ROW_DAYS), end.plus(target));
                if (row == null) {
                    c.warnings.add("rowMissing:" + s.key + ":" + s.row);
                    continue;
                }
                if (row.period == null || isZero(row.period)) {
                    c.warnings.add("rowWithoutPeriod:" + s.key + ":" + s.row);
                    continue;
                }
                Double f = factor(s, row.unit, def.unit, c);
                if (f == null) continue;
                for (Sample sample : row.samples) {
                    long[] span = span(sample.ts.withZone(zone), row.period);
                    values.add(new SeriesMerge.Value(span[0], span[1], sample.value * f));
                }
            }
            for (SeriesMerge.Value v : values) if (v.end > start.getMillis()) earliest = Math.min(earliest, v.start);
            sources.add(new SeriesMerge.Source(s.key, s.isInvoice(), validFrom, validUntil, values));
        }

        /* grid from the earliest coarse value reaching into the range (so its remainder is right) */
        DateTime gridStart = new DateTime(earliest, zone).withTimeAtStartOfDay();
        if (gridStart.isAfter(start)) gridStart = start;
        List<Cell> cells = new ArrayList<>();
        Period step = subDaily ? target : Period.days(1);
        for (DateTime t = gridStart; !t.plus(step).isAfter(end); t = t.plus(step)) cells.add(new Cell(t.getMillis(), t.plus(step).getMillis()));
        if (cells.isEmpty()) return c;
        SeriesMerge.Outcome outcome = SeriesMerge.merge(cells, sources, now, waitMillis);
        c.warnings.addAll(outcome.warnings);

        List<Result> results;
        if (subDaily || target.getDays() == 1) {
            results = outcome.results;
        } else {
            List<Cell> periods = new ArrayList<>();
            for (DateTime t = align(gridStart, target); !t.plus(target).isAfter(end); t = t.plus(target)) {
                periods.add(new Cell(t.getMillis(), t.plus(target).getMillis()));
            }
            results = SeriesMerge.aggregate(outcome.results, periods);
        }
        for (Result r : results) {
            if (r.cell.start < start.getMillis()) continue;
            DateTime ts = subDaily ? new DateTime(r.cell.end, zone) : new DateTime(r.cell.start, zone);
            c.periods.add(r);
            c.periodStamps.add(ts);
            if (r.value != null) c.values.add(new Out(ts, r));
        }
        return c;
    }

    /** the time span of a stored value (end-stamped below a day, start-stamped from a day on) */
    static long[] span(DateTime ts, Period period) {
        if (isDayOrLonger(period)) return new long[]{ts.getMillis(), ts.plus(period).getMillis()};
        return new long[]{ts.minus(period).getMillis(), ts.getMillis()};
    }

    static boolean isDayOrLonger(Period p) {
        if (p.getYears() > 0 || p.getMonths() > 0 || p.getWeeks() > 0 || p.getDays() > 0) return true;
        return p.toStandardDuration().getMillis() >= 86_400_000L;
    }

    static boolean isZero(Period p) {
        return p.getYears() == 0 && p.getMonths() == 0 && p.getWeeks() == 0 && p.getDays() == 0 && p.toStandardDuration().getMillis() == 0;
    }

    /** start of the target period containing t */
    static DateTime align(DateTime t, Period target) {
        if (target.getMonths() > 0) return t.withDayOfMonth(1).withTimeAtStartOfDay();
        if (target.getDays() > 0) return t.withTimeAtStartOfDay();
        long minutes = target.toStandardDuration().getStandardMinutes();
        DateTime day = t.withTimeAtStartOfDay();
        long since = (t.getMillis() - day.getMillis()) / 60_000L;
        return day.plusMinutes((int) (since - since % minutes));
    }

    private static Double factor(SourceDef s, String unit, String targetUnit, Computation c) {
        if (s.factor != null) return s.factor;
        Double f = UnitScale.factor(unit, targetUnit);
        if (f == null) c.warnings.add("unit:" + s.key + ":" + unit + ":" + targetUnit);
        return f;
    }
}
