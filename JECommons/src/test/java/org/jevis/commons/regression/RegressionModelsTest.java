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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.udojava.evalex.Expression;
import org.jevis.commons.calculation.CalcExpressions;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.junit.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.Assert.*;

public class RegressionModelsTest {

    private static final DateTimeZone Z = DateTimeZone.forID("Europe/Berlin");

    private static double evaluate(String formula, Map<String, Double> values) {
        String plain = formula.replaceAll("#\\{(\\w+)}", "$1");
        Expression e = CalcExpressions.create(plain);
        for (Map.Entry<String, Double> v : values.entrySet()) e.with(v.getKey(), new BigDecimal(v.getValue()));
        return e.eval().doubleValue();
    }

    @Test
    public void formulas() {
        double[] c = {12.5, 3.41, -0.000012345678901234, 0};
        List<String> ids = Arrays.asList("x1", "x2", "x3");
        String expected = RegressionModels.expectedExpression(c, ids);
        assertEquals("MAX(0, 12.5 + 3.41 * #{x1} - 0.0000123456789012 * #{x2} + 0 * #{x3})", expected);
        assertEquals("#{y} - " + expected, RegressionModels.deviationExpression(c, ids));
        Map<String, Double> v = new HashMap<>();
        v.put("x1", 10.0);
        v.put("x2", 1000.0);
        v.put("x3", 7.0);
        v.put("y", 50.0);
        double model = 12.5 + 34.1 - 0.0123456789012;
        assertEquals(model, evaluate(expected, v), 1e-9);
        assertEquals(50 - model, evaluate(RegressionModels.deviationExpression(c, ids), v), 1e-9);
        assertEquals(model, RegressionModels.expected(c, new double[]{10, 1000, 7}), 1e-9);
        /* below zero the expected value is 0 (user decision 2026-12-25), the deviation is the measured value */
        v.put("x1", -10.0);
        assertEquals(0, evaluate(expected, v), 1e-9);
        assertEquals(50, evaluate(RegressionModels.deviationExpression(c, ids), v), 1e-9);
        assertEquals(0, RegressionModels.expected(c, new double[]{-10, 1000, 7}), 1e-9);
        assertEquals("-1500000", RegressionModels.number(-1.5e6));
        try {
            RegressionModels.expectedExpression(new double[]{1}, ids);
            fail();
        } catch (IllegalArgumentException expectedProblem) {
            /* ok */
        }
    }

    @Test
    public void periods() {
        RegressionModel.ModelPeriod fixed = new RegressionModel.ModelPeriod();
        fixed.from = "2025-01-01";
        fixed.to = "2026-01-01";
        LocalDate[] r = RegressionModels.resolve(fixed, "DAILY", null);
        assertEquals(new LocalDate(2025, 1, 1), r[0]);
        assertEquals(new LocalDate(2026, 1, 1), r[1]);

        RegressionModel.ModelPeriod months = new RegressionModel.ModelPeriod();
        months.mode = RegressionModel.MODE_RELATIVE;
        months.months = 12;
        /* newest complete month November 2026: Dec 2025 – Nov 2026 */
        r = RegressionModels.resolve(months, "MONTHLY", new LocalDate(2026, 11, 1));
        assertEquals(new LocalDate(2025, 12, 1), r[0]);
        assertEquals(new LocalDate(2026, 12, 1), r[1]);
        /* weeks: ends after the week of the newest complete day, starts on a Monday */
        r = RegressionModels.resolve(months, "WEEKLY", new LocalDate(2026, 12, 7));
        assertEquals(new LocalDate(2026, 12, 14), r[1]);
        assertEquals(1, r[0].getDayOfWeek());
        assertFalse(r[0].isAfter(new LocalDate(2025, 12, 14)));
        RegressionModel.ModelPeriod days = new RegressionModel.ModelPeriod();
        days.mode = RegressionModel.MODE_RELATIVE;
        days.days = 90;
        r = RegressionModels.resolve(days, "DAILY", new LocalDate(2026, 12, 14));
        assertEquals(new LocalDate(2026, 12, 15), r[1]);
        assertEquals(new LocalDate(2026, 9, 16), r[0]);
        assertNull(RegressionModels.resolve(days, "DAILY", null));
    }

    @Test
    public void latestCompleteStep() {
        SortedMap<Long, Double> y = new TreeMap<>();
        Map<Long, Double> x = new HashMap<>();
        for (int d = 1; d <= 15; d++) {
            long t = new DateTime(2026, 12, d, 0, 0, Z).getMillis();
            y.put(t, 1.0 * d);
            if (d <= 14) x.put(t, 2.0);
        }
        DateTime now = new DateTime(2026, 12, 15, 10, 0, Z);
        /* the driver has no 15th: the 14th is the newest common day and complete */
        assertEquals(new LocalDate(2026, 12, 14), RegressionModels.latestComplete(y, Collections.singletonList(x), "DAILY", Z, now));
        x.put(new DateTime(2026, 12, 15, 0, 0, Z).getMillis(), 2.0);
        /* the 15th is common but not over yet */
        assertEquals(new LocalDate(2026, 12, 14), RegressionModels.latestComplete(y, Collections.singletonList(x), "DAILY", Z, now));
        /* December is running: November */
        assertEquals(new LocalDate(2026, 11, 1), RegressionModels.latestComplete(y, Collections.singletonList(x), "MONTHLY", Z, now));
        assertNull(RegressionModels.latestComplete(new TreeMap<>(), Collections.singletonList(x), "DAILY", Z, now));
        /* the data of a row ends inside a step: that step is not complete */
        assertEquals(new LocalDate(2026, 12, 13), RegressionModels.latestComplete(y, Collections.singletonList(x), "DAILY", Z, now, new DateTime(2026, 12, 14, 1, 0, Z)));
        assertEquals(new LocalDate(2026, 12, 14), RegressionModels.latestComplete(y, Collections.singletonList(x), "DAILY", Z, now, new DateTime(2026, 12, 15, 0, 0, Z)));
    }

    @Test
    public void fitAndFingerprint() throws Exception {
        /* y = 10 + 2 x1 - 0.5 x2 exactly, daily 2025 */
        SortedMap<Long, Double> y = new TreeMap<>();
        Map<Long, Double> x1 = new HashMap<>(), x2 = new HashMap<>();
        Random random = new Random(7);
        for (LocalDate d = new LocalDate(2024, 12, 1); d.isBefore(new LocalDate(2026, 2, 1)); d = d.plusDays(1)) {
            long t = d.toDateTimeAtStartOfDay(Z).getMillis();
            double a = random.nextDouble() * 20, b = random.nextDouble() * 100;
            x1.put(t, a);
            x2.put(t, b);
            y.put(t, 10 + 2 * a - 0.5 * b);
        }
        RegressionModel model = new RegressionModel();
        model.aggregation = "DAILY";
        model.drivers.add(new RegressionModel.Driver(1, "x1"));
        model.drivers.add(new RegressionModel.Driver(2, "x2"));
        MultipleRegression fit = RegressionModels.fit(model, y, Arrays.asList(x1, x2), new LocalDate(2025, 1, 1), new LocalDate(2026, 1, 1), Z);
        assertNull(fit.getProblem());
        assertEquals(365, (int) model.n);
        assertEquals(10, model.coefficients[0], 1e-6);
        assertEquals(2, model.coefficients[1], 1e-6);
        assertEquals(-0.5, model.coefficients[2], 1e-6);
        assertEquals("2025-01-01", model.period.from);
        String before = model.fingerprint;
        assertNotNull(before);

        /* a value outside the period does not change the fingerprint, one inside does */
        y.put(new LocalDate(2026, 1, 5).toDateTimeAtStartOfDay(Z).getMillis(), 999.0);
        RegressionModels.fit(model, y, Arrays.asList(x1, x2), new LocalDate(2025, 1, 1), new LocalDate(2026, 1, 1), Z);
        assertEquals(before, model.fingerprint);
        y.put(new LocalDate(2025, 6, 5).toDateTimeAtStartOfDay(Z).getMillis(), 999.0);
        RegressionModels.fit(model, y, Arrays.asList(x1, x2), new LocalDate(2025, 1, 1), new LocalDate(2026, 1, 1), Z);
        assertNotEquals(before, model.fingerprint);

        /* JSON round trip keeps the figures and ignores unknown keys */
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(model);
        RegressionModel back = mapper.readValue(json.replace("{\"version\"", "{\"future\":1,\"version\""), RegressionModel.class);
        assertArrayEquals(model.coefficients, back.coefficients, 0);
        assertEquals("x2", back.drivers.get(1).identifier);
        assertEquals(model.fingerprint, back.fingerprint);
    }

    @Test
    public void tooFewPoints() {
        SortedMap<Long, Double> y = new TreeMap<>();
        y.put(new LocalDate(2025, 1, 1).toDateTimeAtStartOfDay(Z).getMillis(), 1.0);
        RegressionModel model = new RegressionModel();
        MultipleRegression fit = RegressionModels.fit(model, y, Collections.singletonList(new HashMap<>()), new LocalDate(2025, 1, 1), new LocalDate(2025, 2, 1), Z);
        assertEquals(MultipleRegression.Problem.TOO_FEW_POINTS, fit.getProblem());
        assertNull(model.coefficients);
        assertNotNull(model.fingerprint);
    }

    @Test
    public void monthlyTableAndCusum() {
        DateTimeZone zone = DateTimeZone.forID("Europe/Berlin");
        Map<Long, Double> measured = new java.util.HashMap<>(), expected = new java.util.HashMap<>();
        long jan30 = new DateTime(2026, 1, 30, 0, 0, zone).getMillis(), jan31 = new DateTime(2026, 1, 31, 0, 0, zone).getMillis();
        long feb1 = new DateTime(2026, 2, 1, 0, 0, zone).getMillis(), feb2 = new DateTime(2026, 2, 2, 0, 0, zone).getMillis();
        measured.put(jan30, 10.0);
        measured.put(jan31, 12.0);
        measured.put(feb1, 8.0);
        measured.put(feb2, 9.0);
        expected.put(jan30, 11.0);
        expected.put(jan31, 10.0);
        expected.put(feb1, 10.0);
        java.util.List<RegressionModels.MonthRow> rows = RegressionModels.monthlyTable(measured, expected, zone);
        assertEquals(2, rows.size());
        assertEquals("2026-01", rows.get(0).month);
        assertEquals(22, rows.get(0).measured, 1e-9);
        assertEquals(1, rows.get(0).delta, 1e-9);
        assertEquals(1.0 / 21, rows.get(0).deltaPercent, 1e-9);
        assertEquals(-2, rows.get(1).delta, 1e-9);
        assertEquals(-1, rows.get(1).cusum, 1e-9);
        java.util.SortedMap<Long, Double> cusum = RegressionModels.cusum(measured, expected);
        assertEquals(java.util.Arrays.asList(-1.0, 1.0, -1.0), new java.util.ArrayList<>(cusum.values()));
        expected.put(feb2, 0.0);
        measured.clear();
        measured.put(feb2, 1.0);
        assertNull(RegressionModels.monthlyTable(measured, expected, zone).get(0).deltaPercent);
    }
}
