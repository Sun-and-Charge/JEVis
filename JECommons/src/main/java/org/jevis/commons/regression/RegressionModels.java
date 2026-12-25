/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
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
package org.jevis.commons.regression;

import org.joda.time.DateTime;
import org.joda.time.DateTimeConstants;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.joda.time.Period;

import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Logic of saved regression models (item 04 A): the formulas of the two calculations, the model period (fixed or
 * moving to the latest data), the fit over that period and a fingerprint of its data that shows when the data the
 * model was fitted on have changed.
 */
public final class RegressionModels {

    public static final String TARGET_IDENTIFIER = "y";
    public static final List<String> AGGREGATIONS = Collections.unmodifiableList(Arrays.asList("DAILY", "WEEKLY", "MONTHLY"));
    public static final int MAX_DRIVERS = 10;
    private static final MathContext DIGITS = new MathContext(12);

    private RegressionModels() {
    }

    /** identifier of driver {@code index} (0-based): x1, x2, … */
    public static String driverIdentifier(int index) {
        return "x" + (index + 1);
    }

    /** a number for the formula: 12 significant digits, no exponent */
    static String number(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("not a finite coefficient: " + value);
        BigDecimal d = new BigDecimal(value).round(DIGITS).stripTrailingZeros();
        if (d.signum() == 0) return "0";
        String text = d.toPlainString();
        return text;
    }

    /**
     * {@code MAX(0, c0 + c1*#{x1} - c2*#{x2} …)}: the expected value of a consumption is never negative (user decision
     * 2026-12-25), so a linear model below zero gives 0.
     */
    public static String expectedExpression(double[] coefficients, List<String> identifiers) {
        return "MAX(0, " + linearExpression(coefficients, identifiers) + ")";
    }

    /** the expected value from the coefficients and the driver values, cut at 0 like {@link #expectedExpression} */
    public static double expected(double[] coefficients, double[] drivers) {
        if (coefficients.length != drivers.length + 1) throw new IllegalArgumentException("one coefficient per driver plus the intercept");
        double v = coefficients[0];
        for (int i = 0; i < drivers.length; i++) v += coefficients[i + 1] * drivers[i];
        return Math.max(0, v);
    }

    /** {@code c0 + c1*#{x1} - c2*#{x2} …} (the plain linear model, not cut at 0) */
    public static String linearExpression(double[] coefficients, List<String> identifiers) {
        if (coefficients.length != identifiers.size() + 1) throw new IllegalArgumentException("one coefficient per driver plus the intercept");
        StringBuilder sb = new StringBuilder(number(coefficients[0]));
        for (int i = 0; i < identifiers.size(); i++) {
            double c = coefficients[i + 1];
            sb.append(c < 0 ? " - " : " + ").append(number(Math.abs(c))).append(" * #{").append(identifiers.get(i)).append('}');
        }
        return sb.toString();
    }

    /** {@code #{y} - MAX(0, …)} */
    public static String deviationExpression(double[] coefficients, List<String> identifiers) {
        return "#{" + TARGET_IDENTIFIER + "} - " + expectedExpression(coefficients, identifiers);
    }

    /** the length of one aggregation step */
    public static Period step(String aggregation) {
        switch (aggregation) {
            case "DAILY":
                return Period.days(1);
            case "WEEKLY":
                return Period.weeks(1);
            case "MONTHLY":
                return Period.months(1);
            default:
                throw new IllegalArgumentException("aggregation " + aggregation);
        }
    }

    /** the start of the aggregation step containing {@code date} */
    public static LocalDate stepStart(LocalDate date, String aggregation) {
        switch (aggregation) {
            case "WEEKLY":
                return date.withDayOfWeek(DateTimeConstants.MONDAY);
            case "MONTHLY":
                return date.withDayOfMonth(1);
            default:
                return date;
        }
    }

    /**
     * The period to fit over, [from, to) as local dates on step boundaries.
     *
     * @param latestComplete the start of the newest complete aggregation step with values of the target and every
     *                       driver (relative periods end after it); may be null for fixed periods
     */
    public static LocalDate[] resolve(RegressionModel.ModelPeriod period, String aggregation, LocalDate latestComplete) {
        if (period == null) throw new IllegalArgumentException("no model period");
        if (RegressionModel.MODE_RELATIVE.equals(period.mode)) {
            if (latestComplete == null) return null;
            LocalDate to = stepStart(latestComplete, aggregation).plus(step(aggregation));
            LocalDate from = to;
            if (period.months != null) from = from.minusMonths(period.months);
            if (period.weeks != null) from = from.minusWeeks(period.weeks);
            if (period.days != null) from = from.minusDays(period.days);
            if (!from.isBefore(to)) throw new IllegalArgumentException("relative period without a length");
            return new LocalDate[]{stepStart(from, aggregation), to};
        }
        LocalDate from = LocalDate.parse(period.from);
        LocalDate to = LocalDate.parse(period.to);
        if (!from.isBefore(to)) throw new IllegalArgumentException("model period: from must be before to");
        return new LocalDate[]{from, to};
    }

    /** the values with timestamps in [from, to) (local dates in {@code zone}) */
    public static SortedMap<Long, Double> within(Map<Long, Double> values, LocalDate from, LocalDate to, DateTimeZone zone) {
        long start = from.toDateTimeAtStartOfDay(zone).getMillis();
        long end = to.toDateTimeAtStartOfDay(zone).getMillis();
        SortedMap<Long, Double> result = new TreeMap<>();
        for (Map.Entry<Long, Double> e : values.entrySet()) {
            if (e.getKey() >= start && e.getKey() < end && e.getValue() != null && Double.isFinite(e.getValue())) result.put(e.getKey(), e.getValue());
        }
        return result;
    }

    /** the newest timestamp at which the target and every driver have a value, or null */
    public static Long latestCommon(SortedMap<Long, Double> target, List<? extends Map<Long, Double>> drivers) {
        List<Long> keys = new ArrayList<>(target.keySet());
        for (int i = keys.size() - 1; i >= 0; i--) {
            Long ts = keys.get(i);
            Double y = target.get(ts);
            if (y == null || !Double.isFinite(y)) continue;
            boolean all = true;
            for (Map<Long, Double> d : drivers) {
                Double x = d.get(ts);
                if (x == null || !Double.isFinite(x)) {
                    all = false;
                    break;
                }
            }
            if (all) return ts;
        }
        return null;
    }

    /**
     * Start of the newest complete step with values for all series: the step of {@link #latestCommon}, or an earlier
     * one, whose end is not after {@code now} nor after {@code dataEnd}.
     *
     * @param dataEnd where the data of the rows ends (the earliest of "newest raw timestamp + period" over the
     *                rows), null if unknown; a step that ends later holds only part of its values
     */
    public static LocalDate latestComplete(SortedMap<Long, Double> target, List<? extends Map<Long, Double>> drivers, String aggregation, DateTimeZone zone,
                                           DateTime now, DateTime dataEnd) {
        Long latest = latestCommon(target, drivers);
        if (latest == null) return null;
        DateTime limit = dataEnd != null && dataEnd.isBefore(now) ? dataEnd : now;
        LocalDate start = stepStart(new DateTime(latest, zone).toLocalDate(), aggregation);
        while (start.plus(step(aggregation)).toDateTimeAtStartOfDay(zone).isAfter(limit)) start = start.minus(step(aggregation));
        return start;
    }

    public static LocalDate latestComplete(SortedMap<Long, Double> target, List<? extends Map<Long, Double>> drivers, String aggregation, DateTimeZone zone, DateTime now) {
        return latestComplete(target, drivers, aggregation, zone, now, null);
    }

    /** hash over n and the sums of the aligned values (rounded to 9 significant digits) */
    public static String fingerprint(SortedMap<Long, Double> target, List<? extends Map<Long, Double>> drivers) {
        int n = 0;
        double[] sums = new double[drivers.size() + 1];
        for (Map.Entry<Long, Double> e : target.entrySet()) {
            if (e.getValue() == null || !Double.isFinite(e.getValue())) continue;
            double[] row = new double[drivers.size()];
            boolean all = true;
            for (int j = 0; j < drivers.size() && all; j++) {
                Double x = drivers.get(j).get(e.getKey());
                if (x == null || !Double.isFinite(x)) all = false;
                else row[j] = x;
            }
            if (!all) continue;
            n++;
            sums[0] += e.getValue();
            for (int j = 0; j < row.length; j++) sums[j + 1] += row[j];
        }
        StringBuilder sb = new StringBuilder().append(n);
        for (double s : sums) sb.append('|').append(new BigDecimal(s).round(new MathContext(9)).stripTrailingZeros().toPlainString());
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 16; i++) hex.append(String.format("%02x", hash[i]));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** fits the model over [from, to) and writes the figures into {@code model} (also on a problem: none) */
    public static MultipleRegression fit(RegressionModel model, SortedMap<Long, Double> target, List<? extends Map<Long, Double>> drivers,
                                         LocalDate from, LocalDate to, DateTimeZone zone) {
        SortedMap<Long, Double> y = within(target, from, to, zone);
        List<SortedMap<Long, Double>> xs = new ArrayList<>();
        for (Map<Long, Double> d : drivers) xs.add(within(d, from, to, zone));
        MultipleRegression fit = MultipleRegression.fit(y, xs);
        if (model.period == null) model.period = new RegressionModel.ModelPeriod();
        model.period.from = from.toString();
        model.period.to = to.toString();
        model.fingerprint = fingerprint(y, xs);
        if (fit.getProblem() == null) {
            model.coefficients = fit.getCoefficients();
            model.standardErrors = fit.getStandardErrors();
            model.p = fit.getP();
            model.n = fit.getN();
            model.rSquared = finite(fit.getRSquared());
            model.adjustedRSquared = finite(fit.getAdjustedRSquared());
            model.rmse = finite(fit.getRmse());
            model.cvRmse = fit.getCvRmse();
        }
        return fit;
    }

    private static Double finite(double v) {
        return Double.isFinite(v) ? v : null;
    }

    /** the identifiers x1…xk of the model's drivers */
    public static List<String> identifiers(RegressionModel model) {
        List<String> ids = new ArrayList<>();
        for (RegressionModel.Driver d : model.drivers) ids.add(d.identifier);
        return ids;
    }

    /** monthly sums of measured and expected at their common timestamps, with Δ, Δ % (null for expected 0) and CUSUM */
    public static final class MonthRow {
        public final String month;
        public final double measured, expected, delta, cusum;
        public final Double deltaPercent;

        MonthRow(String month, double measured, double expected, double cusum) {
            this.month = month;
            this.measured = measured;
            this.expected = expected;
            this.delta = measured - expected;
            this.deltaPercent = expected != 0 ? delta / Math.abs(expected) : null;
            this.cusum = cusum;
        }
    }

    /** the running sum of measured − expected at the common timestamps (the CUSUM curve) */
    public static SortedMap<Long, Double> cusum(Map<Long, Double> measured, Map<Long, Double> expected) {
        SortedMap<Long, Double> result = new TreeMap<>();
        double sum = 0;
        for (Map.Entry<Long, Double> m : new TreeMap<>(measured).entrySet()) {
            Double e = expected.get(m.getKey());
            if (m.getValue() == null || e == null || m.getValue().isNaN() || e.isNaN()) continue;
            sum += m.getValue() - e;
            result.put(m.getKey(), sum);
        }
        return result;
    }

    public static List<MonthRow> monthlyTable(Map<Long, Double> measured, Map<Long, Double> expected, DateTimeZone zone) {
        SortedMap<String, double[]> months = new TreeMap<>();
        for (Map.Entry<Long, Double> m : measured.entrySet()) {
            Double e = expected.get(m.getKey());
            if (m.getValue() == null || e == null || m.getValue().isNaN() || e.isNaN()) continue;
            String key = new DateTime(m.getKey(), zone).toString("yyyy-MM");
            double[] sums = months.computeIfAbsent(key, k -> new double[2]);
            sums[0] += m.getValue();
            sums[1] += e;
        }
        List<MonthRow> rows = new ArrayList<>();
        double cusum = 0;
        for (Map.Entry<String, double[]> month : months.entrySet()) {
            cusum += month.getValue()[0] - month.getValue()[1];
            rows.add(new MonthRow(month.getKey(), month.getValue()[0], month.getValue()[1], cusum));
        }
        return rows;
    }
}
