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
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;

import java.util.*;
import java.util.function.Predicate;

/**
 * Seasons and the outside temperature for the rule "Erwartungswert" (docs/ALARMS-OUTAGE.md "Seasons and outside
 * temperature"): daily totals of a row, relative to the mean total of their day type, against the daily mean
 * temperature, fitted on heating and/or cooling degree days. The model gives a factor per day that scales the learned
 * profile, so a cold day is not a deviation by itself.
 */
public final class TemperatureModel {

    public enum Season {
        WINTER, TRANSITION, SUMMER;

        /** winter December–February, summer June–August, transition the rest */
        public static Season of(LocalDate date) {
            int month = date.getMonthOfYear();
            if (month == 12 || month <= 2) return WINTER;
            if (month >= 6 && month <= 8) return SUMMER;
            return TRANSITION;
        }
    }

    public enum Mode {NONE, HEATING, COOLING, BOTH}

    public static final double DEFAULT_HEATING_BASE = 15;
    public static final double DEFAULT_COOLING_BASE = 18;
    /** a candidate model needs so many complete days with a temperature */
    static final int MIN_DAYS = 14;
    static final double MIN_R2 = 0.3;
    static final double MIN_FACTOR = 0.2;
    static final double MAX_FACTOR = 5;
    /** share of the usual values a day needs to count as complete */
    static final double DAY_COMPLETENESS = 0.9;

    /** a model that changes nothing */
    public static final TemperatureModel NONE = new TemperatureModel(Mode.NONE, 1, 0, 0, 0, 0, 0, Double.NaN,
            Collections.emptyMap(), null);

    private final Mode mode;
    /** relative daily total (1 = mean of the day type) without degree days */
    private final double intercept;
    private final double heating;
    private final double cooling;
    private final double heatingBase;
    private final double coolingBase;
    private final double meanTemperature;
    private final double r2;
    private final Map<LocalDate, Double> temperatures;
    private final DateTimeZone zone;

    private TemperatureModel(Mode mode, double intercept, double heating, double cooling, double heatingBase,
                             double coolingBase, double meanTemperature, double r2, Map<LocalDate, Double> temperatures,
                             DateTimeZone zone) {
        this.mode = mode;
        this.intercept = intercept;
        this.heating = heating;
        this.cooling = cooling;
        this.heatingBase = heatingBase;
        this.coolingBase = coolingBase;
        this.meanTemperature = meanTemperature;
        this.r2 = r2;
        this.temperatures = temperatures;
        this.zone = zone;
    }

    public Mode getMode() {
        return mode;
    }

    /** share of the day-to-day variation (beyond the day types) explained by the temperature, NaN without a model */
    public double getR2() {
        return r2;
    }

    public double getHeating() {
        return heating;
    }

    public double getCooling() {
        return cooling;
    }

    /** @return the daily mean temperature of the local day, null if there is none */
    public Double temperature(LocalDate day) {
        return temperatures.get(day);
    }

    /** @return the factor of the local day: predicted total at its temperature / at the season's mean temperature */
    public double factor(LocalDate day) {
        if (mode == Mode.NONE) return 1;
        Double t = temperatures.get(day);
        if (t == null) return 1;
        double reference = predict(meanTemperature);
        if (reference <= 0) return 1;
        double f = predict(t) / reference;
        return Math.max(MIN_FACTOR, Math.min(MAX_FACTOR, f));
    }

    public double factor(DateTime ts) {
        return zone == null ? 1 : factor(ts.withZone(zone).toLocalDate());
    }

    private double predict(double t) {
        return intercept + heating * Math.max(0, heatingBase - t) + cooling * Math.max(0, t - coolingBase);
    }

    /** @return the mean of the values per local day */
    public static Map<LocalDate, Double> dailyMeans(Collection<AlarmRuleEvaluator.Point> points, DateTimeZone zone) {
        Map<LocalDate, double[]> sums = new HashMap<>();
        for (AlarmRuleEvaluator.Point p : points) {
            if (!Double.isFinite(p.value)) continue;
            double[] sum = sums.computeIfAbsent(p.ts.withZone(zone).toLocalDate(), k -> new double[2]);
            sum[0] += p.value;
            sum[1]++;
        }
        Map<LocalDate, Double> means = new HashMap<>();
        for (Map.Entry<LocalDate, double[]> e : sums.entrySet()) means.put(e.getKey(), e.getValue()[0] / e.getValue()[1]);
        return means;
    }

    /**
     * @param history      the learning values of the row (one season), sorted or not
     * @param temperatures daily mean temperatures by local day (may cover more days)
     * @param valuesPerDay the row's usual number of values per day (for the completeness of a day)
     */
    public static TemperatureModel fit(Collection<AlarmRuleEvaluator.Point> history, Map<LocalDate, Double> temperatures,
                                       DateTimeZone zone, Predicate<java.time.LocalDate> holiday, double heatingBase,
                                       double coolingBase, double valuesPerDay) {
        if (temperatures == null || temperatures.isEmpty() || history.isEmpty()) return NONE;
        Map<LocalDate, double[]> days = new TreeMap<>();
        for (AlarmRuleEvaluator.Point p : history) {
            if (!Double.isFinite(p.value)) continue;
            double[] day = days.computeIfAbsent(p.ts.withZone(zone).toLocalDate(), k -> new double[2]);
            day[0] += p.value;
            day[1]++;
        }
        List<LocalDate> dates = new ArrayList<>();
        List<Double> totals = new ArrayList<>();
        List<Double> temps = new ArrayList<>();
        for (Map.Entry<LocalDate, double[]> e : days.entrySet()) {
            Double t = temperatures.get(e.getKey());
            if (t == null || !Double.isFinite(t) || e.getValue()[1] < DAY_COMPLETENESS * valuesPerDay) continue;
            dates.add(e.getKey());
            totals.add(e.getValue()[0]);
            temps.add(t);
        }
        int n = dates.size();
        if (n < MIN_DAYS) return NONE;

        /* relative to the mean total of the day type, so working days and weekends share one sensitivity */
        Map<ExpectedProfile.DayType, double[]> typeSums = new EnumMap<>(ExpectedProfile.DayType.class);
        for (int i = 0; i < n; i++) {
            double[] sum = typeSums.computeIfAbsent(ExpectedProfile.dayType(dates.get(i), holiday), k -> new double[2]);
            sum[0] += totals.get(i);
            sum[1]++;
        }
        double[] y = new double[n];
        double meanY = 0;
        for (int i = 0; i < n; i++) {
            double[] sum = typeSums.get(ExpectedProfile.dayType(dates.get(i), holiday));
            double typeMean = sum[0] / sum[1];
            if (Math.abs(typeMean) < 1e-12) return NONE;
            y[i] = totals.get(i) / typeMean;
            meanY += y[i];
        }
        meanY /= n;
        double base = 0;
        for (double v : y) base += (v - meanY) * (v - meanY);
        if (base <= 1e-12) return NONE;
        double meanT = 0;
        for (double t : temps) meanT += t;
        meanT /= n;

        TemperatureModel best = NONE;
        double bestAdjusted = Double.NEGATIVE_INFINITY;
        for (Mode mode : new Mode[]{Mode.HEATING, Mode.COOLING, Mode.BOTH}) {
            boolean h = mode != Mode.COOLING;
            boolean c = mode != Mode.HEATING;
            int p = (h ? 1 : 0) + (c ? 1 : 0);
            if (n <= 1 + p) continue;
            double[][] x = new double[n][1 + p];
            boolean hasH = false;
            boolean hasC = false;
            for (int i = 0; i < n; i++) {
                x[i][0] = 1;
                int col = 1;
                double t = temps.get(i);
                if (h) {
                    x[i][col] = Math.max(0, heatingBase - t);
                    hasH |= x[i][col] > 0;
                    col++;
                }
                if (c) {
                    x[i][col] = Math.max(0, t - coolingBase);
                    hasC |= x[i][col] > 0;
                }
            }
            if ((h && !hasH) || (c && !hasC)) continue;
            double[] beta = leastSquares(x, y);
            if (beta == null) continue;
            double hs = h ? beta[1] : 0;
            double cs = c ? beta[h ? 2 : 1] : 0;
            if (hs < 0 || cs < 0) continue;
            double sse = 0;
            for (int i = 0; i < n; i++) {
                double fitted = 0;
                for (int j = 0; j < 1 + p; j++) fitted += x[i][j] * beta[j];
                sse += (y[i] - fitted) * (y[i] - fitted);
            }
            double r2 = 1 - sse / base;
            if (r2 < MIN_R2) continue;
            double adjusted = 1 - (1 - r2) * (n - 1) / (double) (n - 1 - p);
            if (adjusted <= bestAdjusted) continue;
            bestAdjusted = adjusted;
            best = new TemperatureModel(mode, beta[0], hs, cs, heatingBase, coolingBase, meanT, r2, temperatures, zone);
        }
        return best;
    }

    /** @return the coefficients minimising the squared error, null if the system is singular */
    static double[] leastSquares(double[][] x, double[] y) {
        int m = x[0].length;
        double[][] a = new double[m][m + 1];
        for (int i = 0; i < x.length; i++) {
            for (int r = 0; r < m; r++) {
                for (int c = 0; c < m; c++) a[r][c] += x[i][r] * x[i][c];
                a[r][m] += x[i][r] * y[i];
            }
        }
        for (int col = 0; col < m; col++) {
            int pivot = col;
            for (int r = col + 1; r < m; r++) if (Math.abs(a[r][col]) > Math.abs(a[pivot][col])) pivot = r;
            if (Math.abs(a[pivot][col]) < 1e-9) return null;
            double[] tmp = a[col];
            a[col] = a[pivot];
            a[pivot] = tmp;
            for (int r = 0; r < m; r++) {
                if (r == col) continue;
                double f = a[r][col] / a[col][col];
                for (int c = col; c <= m; c++) a[r][c] -= f * a[col][c];
            }
        }
        double[] beta = new double[m];
        for (int r = 0; r < m; r++) beta[r] = a[r][m] / a[r][r];
        return beta;
    }
}
