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
package org.jevis.commons.co2;

import java.util.ArrayList;
import java.util.List;

/**
 * Maths of the target comparison (tender point R17, docs/CO2-TARGETS.md 2.2): per month actual, previous year and
 * target with the deviations, and a year row over the months that have an actual value (year to date).
 * <p>
 * {@code deltaX = actual − X}; {@code deltaXPct = deltaX / |X| × 100}, null when X is 0 or null (the UI shows "–").
 * A missing value is null, never 0.
 */
public final class Compare {

    private Compare() {
    }

    /** one line of the comparison (a month or the year) */
    public static final class Line {
        public final Double actual;
        public final Double previousYear;
        public final Double target;
        public final Double deltaPrevious;
        public final Double deltaPreviousPct;
        public final Double deltaTarget;
        public final Double deltaTargetPct;
        /** estimated share of the actual value 0..1, null if none is estimated or there is no actual value */
        public final Double est;

        public Line(Double actual, Double previousYear, Double target, Double est) {
            this.actual = actual;
            this.previousYear = previousYear;
            this.target = target;
            this.deltaPrevious = delta(actual, previousYear);
            this.deltaPreviousPct = pct(actual, previousYear);
            this.deltaTarget = delta(actual, target);
            this.deltaTargetPct = pct(actual, target);
            this.est = actual != null ? est : null;
        }
    }

    /** the months and the year row */
    public static final class Result {
        public final List<Line> months;
        public final Line year;
        /** index (0..11) of the last month with an actual value, -1 if none */
        public final int lastMonth;

        Result(List<Line> months, Line year, int lastMonth) {
            this.months = months;
            this.year = year;
            this.lastMonth = lastMonth;
        }
    }

    /** @return actual − reference, null if one is null */
    public static Double delta(Double actual, Double reference) {
        return actual == null || reference == null ? null : actual - reference;
    }

    /** @return (actual − reference) / |reference| × 100, null if one is null or the reference is 0 */
    public static Double pct(Double actual, Double reference) {
        if (actual == null || reference == null || reference == 0 || !Double.isFinite(reference)) return null;
        return (actual - reference) / Math.abs(reference) * 100d;
    }

    /**
     * @param actual   12 monthly actual values (null = no value)
     * @param previous 12 monthly values of the previous year
     * @param target   12 monthly targets, or null if there is no target
     * @param est      12 estimated shares (0..1, null = none), or null
     */
    public static Result compute(Double[] actual, Double[] previous, Double[] target, Double[] est) {
        List<Line> months = new ArrayList<>();
        int last = -1;
        double sumActual = 0, sumPrevious = 0, sumTarget = 0, weighted = 0, weight = 0;
        boolean anyPrevious = false, anyTarget = false, anyEst = false, allTarget = true, allPrevious = true;
        int count = 0;
        for (int m = 0; m < 12; m++) {
            Double a = at(actual, m), p = at(previous, m), t = at(target, m), e = at(est, m);
            months.add(new Line(a, p, t, e));
            if (a == null) continue;
            last = m;
            count++;
            sumActual += a;
            if (p != null) {
                sumPrevious += p;
                anyPrevious = true;
            } else {
                allPrevious = false;
            }
            if (t != null) {
                sumTarget += t;
                anyTarget = true;
            } else {
                allTarget = false;
            }
            if (e != null) {
                anyEst = true;
                weighted += Math.abs(a) * e;
            }
            weight += Math.abs(a);
        }
        Line year;
        if (count == 0) {
            year = new Line(null, null, null, null);
        } else {
            Double yearEst = anyEst ? (weight > 0 ? weighted / weight : null) : null;
            /* like for like: the year compares only if every month with an actual value has a previous year / target */
            year = new Line(sumActual, anyPrevious && allPrevious ? sumPrevious : null, anyTarget && allTarget ? sumTarget : null, yearEst);
        }
        return new Result(months, year, last);
    }

    private static Double at(Double[] values, int index) {
        return values != null && index < values.length ? values[index] : null;
    }

    /**
     * @return the sum of the rows per month; a month is null if no row has a value; null rows are left out
     */
    public static Double[] sum(List<Double[]> rows) {
        Double[] result = new Double[12];
        for (Double[] row : rows) {
            if (row == null) continue;
            for (int m = 0; m < 12; m++) {
                Double v = at(row, m);
                if (v == null) continue;
                result[m] = result[m] == null ? v : result[m] + v;
            }
        }
        return result;
    }

    /**
     * @return the sum of the rows per month, null if one row is null (e.g. a row without target)
     */
    public static Double[] sumAll(List<Double[]> rows) {
        for (Double[] row : rows) {
            if (row == null) return null;
        }
        return rows.isEmpty() ? null : sum(rows);
    }
}
