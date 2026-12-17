/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.Chart.data;

import org.jevis.commons.chart.ChartSample;
import org.jevis.commons.chart.FormulaColumnDefinition;
import org.jevis.commons.chart.FormulaColumnResult;
import org.jevis.jeconfig.application.Chart.ChartType;
import org.joda.time.DateTime;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class FormulaColumnSupportTest {

    private static ChartData row(long id, String attribute, String name) {
        ChartData row = new ChartData();
        row.setId(id);
        row.setAttributeString(attribute);
        row.setName(name);
        return row;
    }

    private static List<ChartSample> samples(double... values) {
        List<ChartSample> samples = new ArrayList<>();
        DateTime start = new DateTime(2026, 11, 2, 0, 0);
        for (int i = 0; i < values.length; i++) {
            samples.add(new ChartSample(start.plusDays(i), Double.isNaN(values[i]) ? null : values[i], null));
        }
        return samples;
    }

    @Test
    public void referencesAndReadableNames() {
        ChartData halle1 = row(2001, "Value", "Halle 1");
        ChartData halle2 = row(2002, "Other", "Halle 2");
        List<ChartData> rows = Arrays.asList(halle1, halle2);
        assertEquals("[2001]", FormulaColumnSupport.reference(halle1));
        assertEquals("[2002:Other]", FormulaColumnSupport.reference(halle2));
        assertEquals("[Halle 1] - [Halle 2:Other] * 2 + [9]",
                FormulaColumnSupport.readable("[2001:Value] - [2002:Other] * 2 + [9]", rows));
        assertEquals("\u0192 Differenz [kWh]", FormulaColumnSupport.header("Differenz", "kWh"));
        assertEquals("\u0192 Anteil", FormulaColumnSupport.header("Anteil", ""));
    }

    @Test
    public void insertKeepsSpaces() {
        FormulaColumnSupport.Insertion insertion = FormulaColumnSupport.insert("[1]-", "[2]", 4, 4);
        assertEquals("[1]- [2]", insertion.getText());
        assertEquals(8, insertion.getCaret());
        assertEquals("([2] )", FormulaColumnSupport.insert("( )", "[2]", 1, 1).getText().replace("  ", " "));
    }

    @Test
    public void checkFindsTheProblems() {
        List<ChartData> rows = Arrays.asList(row(2001, "Value", "Halle 1"), row(2002, "", "Halle 2"));
        FormulaColumnDefinition other = new FormulaColumnDefinition("f1", "Summe", "[2001] + [2002]");
        List<FormulaColumnDefinition> others = Collections.singletonList(other);

        assertTrue(FormulaColumnSupport.check(new FormulaColumnDefinition("f2", "Differenz", "[2001] - [2002]"), others, rows, null).isEmpty());
        assertEquals(FormulaColumnSupport.Problem.NAME_TAKEN,
                FormulaColumnSupport.check(new FormulaColumnDefinition("f2", "summe", "[2001]"), others, rows, null).get(0).getProblem());
        assertEquals(FormulaColumnSupport.Problem.EXPRESSION_EMPTY,
                FormulaColumnSupport.check(new FormulaColumnDefinition("f2", "A", " "), others, rows, null).get(0).getProblem());
        FormulaColumnSupport.Check syntax = FormulaColumnSupport.check(new FormulaColumnDefinition("f2", "A", "[2001] +"), others, rows, null).get(0);
        assertEquals(FormulaColumnSupport.Problem.SYNTAX, syntax.getProblem());
        assertEquals("9", syntax.getDetail());
        assertEquals(FormulaColumnSupport.Problem.NO_REFERENCE,
                FormulaColumnSupport.check(new FormulaColumnDefinition("f2", "A", "1 + 2"), others, rows, null).get(0).getProblem());
        FormulaColumnSupport.Check unknown = FormulaColumnSupport.check(new FormulaColumnDefinition("f2", "A", "[2003]"), others, rows, null).get(0);
        assertEquals(FormulaColumnSupport.Problem.UNKNOWN_REFERENCE, unknown.getProblem());
        assertEquals("[2003]", unknown.getDetail());
        assertEquals(FormulaColumnSupport.Problem.TEXT_REFERENCE,
                FormulaColumnSupport.check(new FormulaColumnDefinition("f2", "A", "[2002]"), others, rows, r -> r.getId() == 2002).get(0).getProblem());
    }

    @Test
    public void evaluatePerTimestampWithTheSumRule() {
        ChartData halle1 = row(2001, "Value", "Halle 1");
        ChartData halle2 = row(2002, "Value", "Halle 2");
        List<FormulaColumnSupport.RowValues> rows = Arrays.asList(
                new FormulaColumnSupport.RowValues(halle1, "kWh", false, true, samples(10, 20, 30)),
                new FormulaColumnSupport.RowValues(halle2, "kWh", false, true, samples(4, Double.NaN, 5)));
        FormulaColumnDefinition difference = new FormulaColumnDefinition("f1", "Differenz", "[2001] - [2002]");
        FormulaColumnDefinition ratio = new FormulaColumnDefinition("f2", "Anteil", "[2001] / [2002] * 100");
        ratio.setUnit("%");

        List<FormulaColumnResult> results = FormulaColumnSupport.evaluate(Arrays.asList(difference, ratio), rows);
        FormulaColumnResult first = results.get(0);
        assertEquals("kWh", first.getUnit());
        assertEquals(2, first.getSamples().size());
        assertEquals(6d, ((Number) first.getSamples().get(0).getValue()).doubleValue(), 1e-9);
        assertEquals(25d, ((Number) first.getSamples().get(1).getValue()).doubleValue(), 1e-9);
        assertTrue(FormulaColumnSupport.isSummable(first));
        assertEquals(31d, first.getStats().getSum(), 1e-9);
        assertEquals(6d, first.getStats().getFirst(), 1e-9);
        assertEquals(25d, first.getStats().getLast(), 1e-9);

        FormulaColumnResult second = results.get(1);
        assertEquals("%", second.getUnit());
        assertFalse(FormulaColumnSupport.isSummable(second));
        assertEquals(250d, ((Number) second.getSamples().get(0).getValue()).doubleValue(), 1e-9);
    }

    @Test
    public void evaluateSingleValues() {
        List<ChartData> rows = Arrays.asList(row(2001, "Value", "Halle 1"), row(2002, "Value", "Halle 2"));
        assertEquals(7d, FormulaColumnSupport.evaluateSingle("[2001] - [2002]", rows, r -> r.getId() == 2001 ? 10d : 3d), 1e-9);
        assertNull(FormulaColumnSupport.evaluateSingle("[2001] / ([2002] - 3)", rows, r -> r.getId() == 2001 ? 10d : 3d));
        assertNull(FormulaColumnSupport.evaluateSingle("[2009]", rows, r -> 1d));
        assertTrue(FormulaColumnSupport.isSumOfReferences("[2001] - ([2002] + [2001])"));
        assertFalse(FormulaColumnSupport.isSumOfReferences("[2001] * 2"));
    }

    @Test
    public void chartTypes() {
        assertTrue(FormulaColumnSupport.shows(ChartType.TABLE_V));
        assertTrue(FormulaColumnSupport.drawsInChart(ChartType.LINE));
        assertTrue(FormulaColumnSupport.drawsInChart(ChartType.BAR));
        assertFalse(FormulaColumnSupport.shows(ChartType.PIE));
        assertFalse(FormulaColumnSupport.shows(ChartType.HEAT_MAP));
    }

    private static ChartDataRow unitRow(String unit, int axis) {
        ChartDataRow row = new ChartDataRow(null);
        row.setUnit(new org.jevis.commons.unit.JEVisUnitImp(unit, unit, ""));
        row.setAxis(axis);
        return row;
    }

    @Test
    public void axisOfCalculatedColumns() {
        List<ChartDataRow> rows = Arrays.asList(unitRow("kWh", 0), unitRow("°C", 1));
        assertEquals(0, FormulaColumnSupport.axisFor("kWh", rows));
        assertEquals(1, FormulaColumnSupport.axisFor("°C", rows));
        /* another unit: the right axis while it is free, else the left one */
        assertEquals(1, FormulaColumnSupport.axisFor("MWh", Collections.singletonList(unitRow("kWh", 0))));
        assertEquals(0, FormulaColumnSupport.axisFor("MWh", rows));
    }
}
