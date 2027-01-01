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

import org.jevis.commons.dataprocessing.ValueMarks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Combines several sources of the same consumption into one series (R07, docs/CANONICAL-SERIES.md). Pure arithmetic
 * without JEVis objects: grid cells (built in local time by the caller), sources with consumption values over time
 * spans, out: one value per cell with the amount per source.
 * <ul>
 * <li>A source value lying inside one cell is <em>fine</em>; a cell is covered by a source when its fine values fill
 * the whole cell. A value spanning more than one cell (monthly reading, invoice, daily value into 15 minutes) is
 * <em>coarse</em>.</li>
 * <li>Sources are taken in priority order, all {@link Source#invoice invoice} sources after the row sources. Per
 * source: first its fine values take the free cells they cover, then its coarse values fill the rest of their span,
 * keeping their total: remainder = value − the cells of the span already taken, spread over the free part weighted by
 * the first row source (validity ignored) with fine values on at least 90 % of the free cells (the others get its
 * mean), else by time. A negative remainder
 * counts as 0 and gives a warning.</li>
 * <li>Validity: fine values outside [from, until) are ignored; a coarse value is used only when it lies completely
 * inside.</li>
 * <li>A cell not filled completely stays empty.</li>
 * <li>Provisional: a cell whose end is later than {@code now − wait} while a higher-priority source valid for the
 * cell has not delivered up to the cell end yet.</li>
 * </ul>
 */
public final class SeriesMerge {

    public static final String TOKEN_SOURCE = "src";
    private static final double EPS = 1e-9;

    private SeriesMerge() {
    }

    /** a consumption value of a source over [start, end) */
    public static final class Value {
        public final long start;
        public final long end;
        public final double amount;

        public Value(long start, long end, double amount) {
            this.start = start;
            this.end = end;
            this.amount = amount;
        }
    }

    /** a grid cell [start, end) */
    public static final class Cell {
        public final long start;
        public final long end;

        public Cell(long start, long end) {
            this.start = start;
            this.end = end;
        }

        long length() {
            return end - start;
        }
    }

    /** a source in priority order */
    public static final class Source {
        public final String key;
        public final boolean invoice;
        public final Long from;
        public final Long until;
        public final List<Value> values;

        /**
         * @param key     short key used in the marks
         * @param invoice an invoice source (ranks after all row sources)
         * @param from    validity start (inclusive), null = open
         * @param until   validity end (exclusive), null = open
         * @param values  consumption values (any order)
         */
        public Source(String key, boolean invoice, Long from, Long until, List<Value> values) {
            this.key = key;
            this.invoice = invoice;
            this.from = from;
            this.until = until;
            List<Value> sorted = new ArrayList<>(values);
            sorted.sort((a, b) -> Long.compare(a.start, b.start));
            this.values = sorted;
        }

        boolean valid(long start, long end) {
            return (from == null || start >= from) && (until == null || end <= until);
        }

        /** end of the last value, Long.MIN_VALUE without values */
        long lastEnd() {
            long last = Long.MIN_VALUE;
            for (Value v : values) last = Math.max(last, v.end);
            return last;
        }
    }

    /** the merged value of a cell */
    public static final class Result {
        public final Cell cell;
        /** null = gap */
        public final Double value;
        /** amount per source key, in priority order */
        public final Map<String, Double> amounts;
        /** amount that came from coarse values (spread) */
        public final double coarseAmount;
        /** coarse values were spread linearly although a weighting was possible ('l'), weighted ('w') or null */
        public final Character weighting;
        public final boolean provisional;

        Result(Cell cell, Double value, Map<String, Double> amounts, double coarseAmount, Character weighting, boolean provisional) {
            this.cell = cell;
            this.value = value;
            this.amounts = amounts;
            this.coarseAmount = coarseAmount;
            this.weighting = weighting;
            this.provisional = provisional;
        }

        /** the note of the value: {@code src(…)} and, when coarse values were spread, {@code split(p[,w])} */
        public String note() {
            if (value == null) return "";
            String note = sourceToken(amounts);
            if (coarseAmount != 0 || weighting != null) {
                double abs = 0;
                for (double a : amounts.values()) abs += Math.abs(a);
                double share = abs > 0 ? Math.abs(coarseAmount) / abs : 1;
                note = ValueMarks.append(note, ValueMarks.splitToken(share, weighting != null && weighting == ValueMarks.WEIGHTED ? weighting : null));
            }
            return note;
        }
    }

    /** the merge of all cells plus warnings */
    public static final class Outcome {
        public final List<Result> results;
        public final List<String> warnings;

        Outcome(List<Result> results, List<String> warnings) {
            this.results = results;
            this.warnings = warnings;
        }
    }

    /** {@code src(A)} for one source, else {@code src(A:72,B:28)} with value-weighted shares in percent */
    public static String sourceToken(Map<String, Double> amounts) {
        List<String> keys = new ArrayList<>();
        double abs = 0;
        for (Map.Entry<String, Double> e : amounts.entrySet()) {
            keys.add(e.getKey());
            abs += Math.abs(e.getValue());
        }
        if (keys.isEmpty()) return "";
        if (keys.size() == 1) return TOKEN_SOURCE + "(" + keys.get(0) + ")";
        StringBuilder sb = new StringBuilder(TOKEN_SOURCE).append('(');
        int i = 0;
        for (Map.Entry<String, Double> e : amounts.entrySet()) {
            if (i++ > 0) sb.append(',');
            long p = abs > 0 ? Math.round(Math.abs(e.getValue()) * 100 / abs) : Math.round(100d / keys.size());
            sb.append(e.getKey()).append(':').append(p);
        }
        return sb.append(')').toString();
    }

    /**
     * @param cells   grid cells, ascending, not overlapping
     * @param sources sources in priority order (list order); invoice sources are moved behind the row sources
     * @param now     current time (for provisional cells)
     * @param wait    wait time in milliseconds
     */
    public static Outcome merge(List<Cell> cells, List<Source> sources, long now, long wait) {
        List<Source> order = new ArrayList<>();
        for (Source s : sources) if (!s.invoice) order.add(s);
        for (Source s : sources) if (s.invoice) order.add(s);
        int n = cells.size();
        double[] fill = new double[n];
        double[] value = new double[n];
        double[] coarse = new double[n];
        Character[] weighting = new Character[n];
        List<Map<String, Double>> amounts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) amounts.add(new LinkedHashMap<>());
        List<String> warnings = new ArrayList<>();

        for (Source source : order) {
            /* fine values: cells they cover completely */
            double[] fineSum = new double[n];
            double[] fineLen = new double[n];
            List<Value> coarseValues = new ArrayList<>();
            fineCoverage(cells, source, true, fineSum, fineLen, coarseValues);
            for (int i = 0; i < n; i++) {
                if (fill[i] > EPS) continue;
                if (Math.abs(fineLen[i] - cells.get(i).length()) < 1) {
                    fill[i] = 1;
                    value[i] = fineSum[i];
                    amounts.get(i).merge(source.key, fineSum[i], Double::sum);
                }
            }
            /* coarse values: fill the free part of their span keeping their total */
            for (Value v : coarseValues) {
                if (!source.valid(v.start, v.end)) continue;
                List<Integer> idx = new ArrayList<>();
                List<Double> overlap = new ArrayList<>();
                double taken = 0;
                for (int i = 0; i < n; i++) {
                    Cell c = cells.get(i);
                    long o = Math.min(c.end, v.end) - Math.max(c.start, v.start);
                    if (o <= 0) continue;
                    double f = (double) o / c.length();
                    double free = Math.max(0, Math.min(f, 1 - fill[i]));
                    /* the part of the cell already filled counts as taken from this span */
                    double takenPart = Math.min(f, fill[i]);
                    if (fill[i] > EPS) taken += value[i] * takenPart / fill[i];
                    if (free > EPS) {
                        idx.add(i);
                        overlap.add(free);
                    }
                }
                if (idx.isEmpty()) continue;
                double rest = v.amount - taken;
                if (rest < 0) {
                    warnings.add("negativeRemainder:" + source.key + ":" + v.start + ":" + v.end + ":" + rest);
                    rest = 0;
                }
                /* weights: first row source (validity ignored) with fine values on every free cell */
                double[] w = null;
                for (Source ref : order) {
                    if (ref == source || ref.invoice) continue;
                    double[] rs = new double[n];
                    double[] rl = new double[n];
                    fineCoverage(cells, ref, false, rs, rl, null);
                    /* the reference must cover at least 90 % of the free cells; the others get its mean weight */
                    int covered = 0;
                    double coveredSum = 0;
                    boolean[] has = new boolean[idx.size()];
                    for (int k = 0; k < idx.size(); k++) {
                        int i = idx.get(k);
                        if (Math.abs(rl[i] - cells.get(i).length()) < 1) {
                            has[k] = true;
                            covered++;
                            coveredSum += Math.max(0, rs[i]);
                        }
                    }
                    if (covered > 0 && covered >= 0.9 * idx.size()) {
                        double mean = coveredSum / covered;
                        double total = 0;
                        double[] cand = new double[idx.size()];
                        for (int k = 0; k < idx.size(); k++) {
                            cand[k] = (has[k] ? Math.max(0, rs[idx.get(k)]) : mean) * overlap.get(k);
                            total += cand[k];
                        }
                        if (total > 0) {
                            w = cand;
                            break;
                        }
                    }
                }
                boolean weighted = w != null;
                if (!weighted) {
                    w = new double[idx.size()];
                    for (int k = 0; k < idx.size(); k++) w[k] = overlap.get(k) * cells.get(idx.get(k)).length();
                }
                double total = 0;
                for (double x : w) total += x;
                for (int k = 0; k < idx.size(); k++) {
                    int i = idx.get(k);
                    double part = total > 0 ? rest * w[k] / total : 0;
                    value[i] += part;
                    coarse[i] += part;
                    fill[i] = Math.min(1, fill[i] + overlap.get(k));
                    amounts.get(i).merge(source.key, part, Double::sum);
                    if (weighted) weighting[i] = ValueMarks.WEIGHTED;
                }
            }
        }

        List<Result> results = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Cell c = cells.get(i);
            boolean complete = fill[i] > 1 - 1e-6;
            boolean provisional = c.end > now - wait && waitingFor(order, amounts.get(i), c);
            results.add(new Result(c, complete ? value[i] : null,
                    complete ? Collections.unmodifiableMap(amounts.get(i)) : Collections.emptyMap(),
                    complete ? coarse[i] : 0, complete ? weighting[i] : null, provisional));
        }
        return new Outcome(results, warnings);
    }

    /**
     * Sums the cell results into target periods (days into months): a period gets a value only when every cell inside
     * it has one; amounts, coarse amounts and provisional flags are combined.
     *
     * @param results cell results, ascending
     * @param periods target periods, ascending; each is a union of whole cells
     */
    public static List<Result> aggregate(List<Result> results, List<Cell> periods) {
        List<Result> out = new ArrayList<>(periods.size());
        int i = 0;
        for (Cell p : periods) {
            while (i < results.size() && results.get(i).cell.end <= p.start) i++;
            double sum = 0, coarse = 0;
            long covered = 0;
            boolean gap = false, provisional = false;
            Character weighting = null;
            Map<String, Double> amounts = new LinkedHashMap<>();
            int j = i;
            while (j < results.size() && results.get(j).cell.start < p.end) {
                Result r = results.get(j);
                if (r.cell.start >= p.start && r.cell.end <= p.end) {
                    covered += r.cell.length();
                    if (r.value == null) gap = true;
                    else {
                        sum += r.value;
                        coarse += r.coarseAmount;
                        for (Map.Entry<String, Double> e : r.amounts.entrySet()) amounts.merge(e.getKey(), e.getValue(), Double::sum);
                        if (r.weighting != null) weighting = r.weighting;
                    }
                    provisional |= r.provisional;
                }
                j++;
            }
            boolean complete = !gap && covered == p.length();
            out.add(new Result(p, complete ? sum : null, complete ? Collections.unmodifiableMap(amounts) : Collections.emptyMap(),
                    complete ? coarse : 0, complete ? weighting : null, provisional));
        }
        return out;
    }

    /** whether a source ranking above the winner(s) of the cell and valid for it has not delivered up to its end */
    private static boolean waitingFor(List<Source> order, Map<String, Double> amounts, Cell c) {
        for (Source s : order) {
            if (amounts.containsKey(s.key)) return false;
            if (s.valid(c.start, c.end) && s.lastEnd() < c.end) return true;
        }
        return false;
    }

    /**
     * Sums the fine values of a source per cell (amount and covered length); values spanning more than one cell go to
     * {@code coarseOut} (when not null).
     */
    private static void fineCoverage(List<Cell> cells, Source source, boolean checkValidity, double[] sum, double[] len,
                                     List<Value> coarseOut) {
        int i = 0;
        for (Value v : source.values) {
            if (v.end <= v.start) continue;
            while (i < cells.size() && cells.get(i).end <= v.start) i++;
            if (i >= cells.size()) {
                if (coarseOut != null && v.end > v.start) coarseOut.add(v);
                continue;
            }
            Cell c = cells.get(i);
            if (v.end <= c.start && v.start < cells.get(0).start) continue;
            if (v.start >= c.start && v.end <= c.end) {
                if (checkValidity && !source.valid(v.start, v.end)) continue;
                sum[i] += v.amount;
                len[i] += v.end - v.start;
            } else if (coarseOut != null) {
                coarseOut.add(v);
            }
        }
    }
}
