/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 *
 * This file is part of JECommons.
 *
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 *
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 *
 * JECommons is part of the JEVis project, see
 * <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.chart;

import org.jevis.commons.chart.FormulaColumns.Reference;
import org.jevis.commons.chart.FormulaColumns.SyntaxException;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class FormulaColumnsTest {
    private static final double DELTA = 1e-9;
    private static final DateTime T0 = new DateTime(2026, 12, 1, 0, 0, DateTimeZone.forID("Europe/Berlin"));

    private static Double eval(String expression, Object... values) throws SyntaxException {
        Map<Reference, Double> map = new HashMap<>();
        for (int i = 0; i < values.length; i += 2) {
            map.put(new Reference((Long) values[i], "Value"), (Double) values[i + 1]);
        }
        return FormulaColumns.parse(expression).evaluate(map::get);
    }

    private static int errorPosition(String expression) {
        try {
            FormulaColumns.parse(expression);
        } catch (SyntaxException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("Syntax error at position " + e.getPosition() + ": "));
            return e.getPosition();
        }
        fail("no syntax error: " + expression);
        return -1;
    }

    // ---------------------------------------------------------------- parser

    @Test
    public void precedenceAndBrackets() throws Exception {
        assertEquals(14d, eval("2 + 3 * 4"), DELTA);
        assertEquals(20d, eval("(2 + 3) * 4"), DELTA);
        assertEquals(2d, eval("8 / 2 / 2"), DELTA);
        assertEquals(5d, eval("10 - 3 - 2"), DELTA);
        assertEquals(1d, eval("10 - (3 + 6)"), DELTA);
    }

    @Test
    public void unaryMinus() throws Exception {
        assertEquals(-5d, eval("-5"), DELTA);
        assertEquals(-6d, eval("2 * -3"), DELTA);
        assertEquals(5d, eval("--5"), DELTA);
        assertEquals(-1d, eval("-(2 - 1)"), DELTA);
        assertEquals(1d, eval("3 - -[1] * 2", 1L, -1d), DELTA);
    }

    @Test
    public void commaAndDotDecimals() throws Exception {
        assertEquals(1.5d, eval("1,5"), DELTA);
        assertEquals(1.5d, eval("1.5"), DELTA);
        assertEquals(3.75d, eval("1,5 * 2.5"), DELTA);
    }

    @Test
    public void unicodeOperators() throws Exception {
        assertEquals(6d, eval("2 × 3"), DELTA);
        assertEquals(2d, eval("6 ÷ 3"), DELTA);
        assertEquals(1d, eval("3 − 2"), DELTA);
        assertEquals(-2d, eval("−2"), DELTA);
    }

    @Test
    public void references() throws Exception {
        FormulaColumns.Expression expression = FormulaColumns.parse("[2001] - [ 2002 : Value ] + [2001] * [2003:Other]");
        assertEquals(Arrays.asList(new Reference(2001, "Value"), new Reference(2002, "Value"),
                new Reference(2003, "Other")), expression.getReferences());
        assertEquals("[2001]", new Reference(2001, null).toString());
        assertEquals("[2003:Other]", new Reference(2003, "Other").toString());
        assertEquals(7d, eval("[1] - [2]", 1L, 10d, 2L, 3d), DELTA);
    }

    @Test
    public void syntaxErrorsWithPosition() {
        assertEquals(1, errorPosition(""));
        assertEquals(1, errorPosition("   "));
        assertEquals(4, errorPosition("1 +"));
        assertEquals(8, errorPosition("(1 + 2 "));
        assertEquals(3, errorPosition("1 ) + 2"));
        assertEquals(3, errorPosition("1 2"));
        assertEquals(6, errorPosition("[2001"));
        assertEquals(2, errorPosition("[x]"));
        assertEquals(7, errorPosition("[2001:]"));
        assertEquals(3, errorPosition("1,"));
        assertEquals(4, errorPosition("1,2,3"));
        assertEquals(1, errorPosition("sum([1])"));
        assertEquals(5, errorPosition("2 * * 3"));
        assertEquals(1, errorPosition("+1"));
        assertEquals(1, errorPosition(",5"));
        assertEquals(5, errorPosition("[1] [2]"));
        try {
            FormulaColumns.parse("abs([1])");
            fail();
        } catch (SyntaxException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("functions"));
        }
    }

    @Test
    public void missingValuesAndDivisionByZero() throws Exception {
        assertNull(eval("[1] + [2]", 1L, 1d));
        assertNull(eval("[1] / [2]", 1L, 1d, 2L, 0d));
        assertNull(eval("0 * ([1] / 0)", 1L, 1d));
        assertNull(eval("1 / 0"));
        assertEquals(0d, eval("0 / [1]", 1L, 5d), DELTA);
    }

    @Test
    public void sumOfReferences() throws Exception {
        assertTrue(FormulaColumns.parse("[1] - [2]").isSumOfReferences());
        assertTrue(FormulaColumns.parse("-([1] + [2]) - [3]").isSumOfReferences());
        assertFalse(FormulaColumns.parse("[1] * 2").isSumOfReferences());
        assertFalse(FormulaColumns.parse("[1] + 1").isSumOfReferences());
        assertFalse(FormulaColumns.parse("[1] / [2]").isSumOfReferences());
    }

    @Test
    public void linearExpressions() throws Exception {
        assertTrue(FormulaColumns.parse("[1] / 1000").isLinear());
        assertTrue(FormulaColumns.parse("([1] + [2]) * 0,4").isLinear());
        assertTrue(FormulaColumns.parse("2 * [1] - [2] / 4").isLinear());
        assertTrue(FormulaColumns.parse("[1] - [2]").isLinear());
        assertTrue(FormulaColumns.parse("[1] * (2 + 3)").isLinear());
        assertFalse(FormulaColumns.parse("[1] + 1").isLinear());
        assertFalse(FormulaColumns.parse("[1] * [2]").isLinear());
        assertFalse(FormulaColumns.parse("[1] / [2]").isLinear());
        assertFalse(FormulaColumns.parse("1000 / [1]").isLinear());
    }

    // ---------------------------------------------------------------- validation

    private static RowDefinition row(long id, String attribute) {
        RowDefinition row = new RowDefinition();
        row.setObjectId(id);
        row.setAttribute(attribute);
        return row;
    }

    private static ChartDefinition chart(FormulaColumnDefinition... columns) {
        ChartDefinition chart = new ChartDefinition();
        chart.setId(0);
        chart.setType(AnalysisChartType.TABLE_V);
        chart.getRows().add(row(2001, "Value"));
        chart.getRows().add(row(2002, "Value"));
        chart.getRows().add(row(2003, "Value"));
        chart.getFormulaColumns().addAll(Arrays.asList(columns));
        return chart;
    }

    @Test
    public void validation() {
        ChartDefinition chart = chart(
                new FormulaColumnDefinition("f1", "Differenz", "[2001] - [2002:Value]"),
                new FormulaColumnDefinition("f1", "Summe", "[2001] + [2002]"),
                new FormulaColumnDefinition("f2", "differenz", "[2001] * 2"),
                new FormulaColumnDefinition("f3", "Unbekannt", "[2001] + [9999]"),
                new FormulaColumnDefinition("f4", "Text", "[2003] + 1"),
                new FormulaColumnDefinition("f5", "Fehler", "[2001] +"),
                new FormulaColumnDefinition("f6", "", "[2001]"),
                new FormulaColumnDefinition("f 7", "Konstante", "2"));
        List<String> messages = FormulaColumns.validate(chart, row -> row.getObjectId() == 2003, "charts[0].");
        assertTrue(messages.toString(), messages.contains("Duplicate formula column id: f1"));
        assertTrue(messages.toString(), messages.contains("Duplicate formula column name: differenz"));
        assertTrue(messages.toString(), messages.contains(
                "charts[0].formulaColumns[3].expression: unknown reference [9999] (no row of this chart)"));
        assertTrue(messages.toString(), messages.contains("charts[0].formulaColumns[4].expression: reference [2003] is a text row"));
        assertTrue(messages.toString(), messages.contains(
                "charts[0].formulaColumns[5].expression: Syntax error at position 9: unexpected end, number, reference or '(' expected"));
        assertTrue(messages.toString(), messages.contains("Missing charts[0].formulaColumns[6].name"));
        assertTrue(messages.toString(), messages.stream().anyMatch(m -> m.startsWith("Invalid charts[0].formulaColumns[7].id")));
        assertTrue(messages.toString(), messages.contains(
                "charts[0].formulaColumns[7].expression: at least one row reference [id] expected"));
        assertEquals(messages.toString(), 8, messages.size());

        assertTrue(FormulaColumns.validate(chart(new FormulaColumnDefinition("f1", "A", "[2001]/[2002]")), null, "").isEmpty());
    }

    @Test
    public void atMostTwentyColumns() {
        ChartDefinition chart = chart();
        for (int i = 1; i <= 21; i++) chart.getFormulaColumns().add(new FormulaColumnDefinition("f" + i, "F" + i, "[2001]"));
        List<String> messages = FormulaColumns.validate(chart, null, "charts[0].");
        assertEquals(Collections.singletonList("More than 20 formula columns in charts[0].formulaColumns"), messages);
    }

    @Test
    public void nextId() {
        assertEquals("f1", FormulaColumns.nextId(Collections.emptySet()));
        assertEquals("f3", FormulaColumns.nextId(new HashSet<>(Arrays.asList("f1", "f2", "f4"))));
    }

    // ---------------------------------------------------------------- evaluation

    private static RowResult result(String unit, Double sum, String sumUnit, Object... values) {
        RowResult result = new RowResult();
        result.setStatus(RowStatus.OK);
        result.setUnit(unit);
        List<ChartSample> samples = new ArrayList<>();
        double total = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == null) continue;
            samples.add(new ChartSample(T0.plusDays(i), values[i], "note"));
            if (values[i] instanceof Double) total += (Double) values[i];
        }
        result.setSamples(samples);
        RowStatistics stats = new RowStatistics();
        stats.setSum(sum != null ? (sum == -1d ? total : sum) : null);
        stats.setSumUnit(sum != null ? sumUnit : null);
        result.setStats(stats);
        return result;
    }

    @Test
    public void evaluatesPerTimestampOnlyWhereAllRowsHaveValues() {
        ChartDefinition chart = chart(new FormulaColumnDefinition("f1", "Differenz", "[2001] - [2002]"));
        RowResult a = result("kWh", -1d, "kWh", 10d, 20d, 30d, 40d);
        RowResult b = result("kWh", -1d, "kWh", 4d, null, 5d, 1d);
        RowResult c = result("kWh", null, null);
        List<FormulaColumnResult> results = FormulaColumns.evaluate(chart, Arrays.asList(a, b, c));
        assertEquals(1, results.size());
        FormulaColumnResult f = results.get(0);
        assertEquals("0-f1", f.getKey());
        assertEquals("f1", f.getId());
        assertEquals("Differenz", f.getName());
        assertEquals(RowStatus.OK, f.getStatus());
        assertEquals("kWh", f.getUnit());
        assertEquals(3, f.getSamples().size());
        assertEquals(T0.getMillis(), f.getSamples().get(0).getMillis());
        assertEquals(6d, (Double) f.getSamples().get(0).getValue(), DELTA);
        assertNull(f.getSamples().get(0).getNote());
        assertEquals(T0.plusDays(2).getMillis(), f.getSamples().get(1).getMillis());
        assertEquals(39d, (Double) f.getSamples().get(2).getValue(), DELTA);

        RowStatistics stats = f.getStats();
        assertEquals(6d, stats.getMin(), DELTA);
        assertEquals(39d, stats.getMax(), DELTA);
        assertEquals(70d / 3, stats.getAvg(), DELTA);
        assertEquals(70d, stats.getSum(), DELTA);
        assertEquals(3, stats.getCount());
        assertEquals(6d, stats.getFirst(), DELTA);
        assertEquals(Long.valueOf(T0.getMillis()), stats.getFirstTs());
        assertEquals(39d, stats.getLast(), DELTA);
        assertEquals(Long.valueOf(T0.plusDays(3).getMillis()), stats.getLastTs());
    }

    @Test
    public void divisionByZeroGivesNoValueAndNoSum() {
        FormulaColumnDefinition column = new FormulaColumnDefinition("f1", "Quote", "[2001] / [2002]");
        column.setUnit("%");
        ChartDefinition chart = chart(column);
        RowResult a = result("kWh", -1d, "kWh", 10d, 20d);
        RowResult b = result("kWh", -1d, "kWh", 0d, 4d);
        FormulaColumnResult f = FormulaColumns.evaluate(chart, Arrays.asList(a, b, result("x", null, null))).get(0);
        assertEquals("%", f.getUnit());
        assertEquals(1, f.getSamples().size());
        assertEquals(5d, (Double) f.getSamples().get(0).getValue(), DELTA);
        assertNull(f.getStats().getSum());
    }

    @Test
    public void noSumWhenARowHasNoSumOrScalesDifferently() {
        ChartDefinition chart = chart(new FormulaColumnDefinition("f1", "S", "[2001] + [2002]"));
        RowResult a = result("kWh", -1d, "kWh", 1d, 2d);
        RowResult b = result("°C", null, null, 1d, 2d);
        assertNull(FormulaColumns.evaluate(chart, Arrays.asList(a, b, b)).get(0).getStats().getSum());

        /* power rows of quarter hours: sum scaled by 0.25 to kWh */
        RowResult p1 = result("kW", 0.75d, "kWh", 1d, 2d);
        RowResult p2 = result("kW", 1.75d, "kWh", 3d, 4d);
        FormulaColumnResult f = FormulaColumns.evaluate(chart, Arrays.asList(p1, p2, b)).get(0);
        assertEquals(2.5d, f.getStats().getSum(), DELTA);
        assertEquals("kWh", f.getStats().getSumUnit());

        /* different scales: no sum */
        RowResult p3 = result("kW", 3.5d, "kWh", 3d, 4d);
        assertNull(FormulaColumns.evaluate(chart, Arrays.asList(p1, p3, b)).get(0).getStats().getSum());
    }

    @Test
    public void scaledSumOfQuantitiesAddsUpInTheColumnUnit() {
        FormulaColumnDefinition mwh = new FormulaColumnDefinition("f1", "MWh", "[2001] / 1000");
        mwh.setUnit("MWh");
        RowResult a = result("kWh", -1d, "kWh", 1000d, 3000d);
        RowResult x = result("x", null, null);
        FormulaColumnResult f = FormulaColumns.evaluate(chart(mwh), Arrays.asList(a, x, x)).get(0);
        assertEquals(4d, f.getStats().getSum(), DELTA);
        assertNull(f.getStats().getSumUnit());

        /* power rows (sum scaled from the values) keep no sum when scaled again */
        RowResult p1 = result("kW", 0.75d, "kWh", 1d, 2d);
        assertNull(FormulaColumns.evaluate(chart(new FormulaColumnDefinition("f1", "W", "[2001] * 1000")),
                Arrays.asList(p1, x, x)).get(0).getStats().getSum());
        /* a constant term: no sum */
        assertNull(FormulaColumns.evaluate(chart(new FormulaColumnDefinition("f1", "P", "[2001] + 5")),
                Arrays.asList(a, x, x)).get(0).getStats().getSum());
    }

    @Test
    public void statusOfReferencedRows() {
        ChartDefinition chart = chart(new FormulaColumnDefinition("f1", "D", "[2001] - [2002]"),
                new FormulaColumnDefinition("f2", "Kaputt", "[2001] -"),
                new FormulaColumnDefinition("f3", "Fehlt", "[2001] - [9999]"),
                new FormulaColumnDefinition("f4", "Text", "[2003] * 2"));
        RowResult a = result("kWh", null, null, 1d);
        RowResult denied = new RowResult("0-2002-Value", RowStatus.NO_PERMISSION, null);
        RowResult text = result(null, null, null, "an");
        text.setStringData(true);
        List<FormulaColumnResult> results = FormulaColumns.evaluate(chart, Arrays.asList(a, denied, text));
        assertEquals(RowStatus.NO_PERMISSION, results.get(0).getStatus());
        assertNull(results.get(0).getUnit());
        assertTrue(results.get(0).getSamples().isEmpty());
        assertEquals(RowStatus.ERROR, results.get(1).getStatus());
        assertTrue(results.get(1).getMessage().startsWith("Syntax error at position"));
        assertEquals(RowStatus.ERROR, results.get(2).getStatus());
        assertEquals("Unknown reference [9999]", results.get(2).getMessage());
        assertEquals(RowStatus.ERROR, results.get(3).getStatus());

        RowResult broken = new RowResult("0-2002-Value", RowStatus.ERROR, "IOException");
        FormulaColumnResult error = FormulaColumns.evaluate(chart, Arrays.asList(a, broken, text)).get(0);
        assertEquals(RowStatus.ERROR, error.getStatus());
        assertEquals("Row [2002]: IOException", error.getMessage());

        RowResult empty = new RowResult("0-2002-Value", RowStatus.NO_DATA, null);
        assertEquals(RowStatus.NO_DATA, FormulaColumns.evaluate(chart, Arrays.asList(a, empty, text)).get(0).getStatus());
    }

    @Test
    public void pieChartsHaveNoFormulaColumns() {
        ChartDefinition chart = chart(new FormulaColumnDefinition("f1", "D", "[2001]"));
        chart.setType(AnalysisChartType.PIE);
        assertTrue(FormulaColumns.evaluate(chart, Arrays.asList(result("kWh", null, null, 1d))).isEmpty());
    }
}
