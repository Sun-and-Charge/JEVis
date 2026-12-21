/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.Chart.ChartElements;

import de.gsi.dataset.DataSet;
import de.gsi.dataset.spi.DoubleErrorDataSet;
import org.jevis.commons.chart.AnalysisChartType;
import org.jevis.commons.chart.EvaluationSettings;
import org.jevis.commons.chart.RowDefinition;
import org.jevis.commons.chart.TimeOffset;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.jeconfig.application.Chart.ChartType;
import org.jevis.jeconfig.application.Chart.data.ChartData;
import org.joda.time.DateTime;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class ExpectedBandSupportTest {

    private static ExpectedBandSupport.Point point(DateTime ts, double expected, double lower, double upper) {
        return new ExpectedBandSupport.Point(ts.getMillis(), expected, lower, upper);
    }

    @Test
    public void rowDefinitionFromChartRow() {
        ChartData row = new ChartData();
        row.setId(1234);
        row.setAttributeString("Value");
        row.setName("Meter A");
        row.setUnitPrefix("KILO");
        row.setUnitFormula("Wh");
        row.setUnitLabel("kWh");
        row.setAxis(1);
        row.setCalculation(true);
        row.setCalculationId(77);
        row.setChartType(ChartType.LINE);
        row.setAggregationPeriod(AggregationPeriod.HOURLY);
        row.setManipulationMode(ManipulationMode.NONE);
        row.setTimeOffsetAmount(-1);
        row.setTimeOffsetUnit("YEARS");

        RowDefinition def = ExpectedBandSupport.rowDefinition(row);
        assertEquals(1234, def.getObjectId());
        assertEquals("Value", def.getAttribute());
        assertEquals("Meter A", def.getName());
        assertEquals("KILO", def.getUnitPrefix());
        assertEquals("Wh", def.getUnitFormula());
        assertEquals("kWh", def.getUnitLabel());
        assertEquals(1, def.getAxis());
        assertTrue(def.isCalculation());
        assertEquals(77, def.getCalculationId());
        assertEquals(AnalysisChartType.LINE, def.getChartType());
        assertEquals(AggregationPeriod.HOURLY, def.getAggregation());
        assertFalse("the band needs the history before the shown period", def.isIntervalEnabled());
        assertEquals(new TimeOffset(-1, TimeOffset.Unit.YEARS), def.getTimeOffset());
        assertNotNull(def.getKey());
    }

    @Test
    public void ownTimeFrameIgnoresTheOffset() {
        ChartData row = new ChartData();
        row.setId(5);
        row.setIntervalEnabled(true);
        row.setTimeOffsetAmount(-2);
        row.setTimeOffsetUnit("HOURS");
        RowDefinition def = ExpectedBandSupport.rowDefinition(row);
        assertFalse(def.isIntervalEnabled());
        assertTrue(def.getTimeOffset().isZero());
    }

    @Test
    public void offsetUnitFallback() {
        assertEquals(TimeOffset.Unit.MINUTES, ExpectedBandSupport.offsetUnit(null));
        assertEquals(TimeOffset.Unit.MINUTES, ExpectedBandSupport.offsetUnit("FORTNIGHTS"));
        assertEquals(TimeOffset.Unit.WEEKS, ExpectedBandSupport.offsetUnit("weeks"));
    }

    @Test
    public void evaluationSettings() {
        EvaluationSettings s = ExpectedBandSupport.evaluationSettings(AggregationPeriod.DAILY, ManipulationMode.CUMULATE, false);
        assertEquals(AggregationPeriod.DAILY, s.getAggregation());
        assertEquals(ManipulationMode.CUMULATE, s.getManipulation());
        assertFalse(s.isCustomWorkDay());
        assertNotNull(s.getZone());
        EvaluationSettings defaults = ExpectedBandSupport.evaluationSettings(null, null, true);
        assertEquals(AggregationPeriod.NONE, defaults.getAggregation());
        assertEquals(ManipulationMode.NONE, defaults.getManipulation());
    }

    @Test
    public void supportedTypes() {
        assertTrue(ExpectedBandSupport.supports(ChartType.LINE));
        assertTrue(ExpectedBandSupport.supports(ChartType.AREA));
        assertTrue(ExpectedBandSupport.supports(ChartType.COLUMN));
        assertTrue(ExpectedBandSupport.supports(ChartType.SCATTER));
        assertFalse(ExpectedBandSupport.supports(ChartType.STACKED_AREA));
        assertFalse(ExpectedBandSupport.supports(ChartType.PIE));
        assertFalse(ExpectedBandSupport.supports(ChartType.LOGICAL));
        assertFalse(ExpectedBandSupport.supports(null));
        assertEquals(ChartType.COLUMN, ExpectedBandSupport.effectiveType(ChartType.DEFAULT, ChartType.COLUMN));
        assertEquals(ChartType.LINE, ExpectedBandSupport.effectiveType(ChartType.LINE, ChartType.COLUMN));
        assertEquals(AnalysisChartType.COLUMN, ExpectedBandSupport.analysisChartType(ChartType.COLUMN));
        assertTrue(ExpectedBandController.supportsChart(ChartType.LINE));
        assertFalse(ExpectedBandController.supportsChart(ChartType.TABLE));
        assertFalse(ExpectedBandController.supportsChart(ChartType.HEAT_MAP));
    }

    @Test
    public void gapsSplitTheBand() {
        DateTime t0 = new DateTime(2026, 3, 2, 0, 0);
        List<ExpectedBandSupport.Point> points = new ArrayList<>();
        for (int i = 0; i < 4; i++) points.add(point(t0.plusMinutes(15 * i), 10, 8, 12));
        /* slots without a band (too few reference values) are missing: 2 hours gap */
        for (int i = 12; i < 15; i++) points.add(point(t0.plusMinutes(15 * i), 20, 15, 25));
        points.add(point(t0.plusMinutes(15 * 20), Double.NaN, 1, 2));

        List<ExpectedBandSupport.Segment> segments = ExpectedBandSupport.segmentsOf(points);
        assertEquals(2, segments.size());
        assertEquals(4, segments.get(0).size());
        assertEquals(3, segments.get(1).size());
        assertEquals(t0.getMillis() / 1000d, segments.get(0).x[0], 0);
        assertEquals(20, segments.get(1).expected[0], 0);
        assertEquals(15, segments.get(1).lower[0], 0);
        assertEquals(25, segments.get(1).upper[0], 0);
    }

    @Test
    public void unsortedAndEmptyInput() {
        assertTrue(ExpectedBandSupport.segments(null).isEmpty());
        assertTrue(ExpectedBandSupport.segmentsOf(new ArrayList<>()).isEmpty());
        DateTime t0 = new DateTime(2026, 3, 2, 0, 0);
        List<ExpectedBandSupport.Point> points = new ArrayList<>();
        points.add(point(t0.plusHours(1), 2, 1, 3));
        points.add(point(t0, 1, 0, 2));
        List<ExpectedBandSupport.Segment> segments = ExpectedBandSupport.segmentsOf(points);
        assertEquals(1, segments.size());
        assertTrue(segments.get(0).x[0] < segments.get(0).x[1]);
        /* a single point is its own segment */
        assertEquals(1, ExpectedBandSupport.segmentsOf(points.subList(0, 1)).get(0).size());
    }

    @Test
    public void dataSetCarriesTheBandAsErrors() {
        DateTime t0 = new DateTime(2026, 3, 2, 0, 0);
        List<ExpectedBandSupport.Point> points = new ArrayList<>();
        points.add(point(t0, 10, 7, 14));
        points.add(point(t0.plusMinutes(15), 11, 9, 13));
        DoubleErrorDataSet set = ExpectedBandSupport.dataSet(ExpectedBandSupport.segmentsOf(points).get(0), "band");
        assertEquals(2, set.getDataCount());
        assertEquals(t0.getMillis() / 1000d, set.get(DataSet.DIM_X, 0), 0);
        assertEquals(10, set.get(DataSet.DIM_Y, 0), 0);
        assertEquals(3, set.getErrorNegative(DataSet.DIM_Y, 0), 0);
        assertEquals(4, set.getErrorPositive(DataSet.DIM_Y, 0), 0);
        set.recomputeLimits(DataSet.DIM_Y);
        assertEquals(7, set.getAxisDescription(DataSet.DIM_Y).getMin(), 0);
        assertEquals(14, set.getAxisDescription(DataSet.DIM_Y).getMax(), 0);
    }

    @Test
    public void outsideValuesForTheMarkers() {
        org.joda.time.DateTime t = new org.joda.time.DateTime(2026, 11, 25, 1, 0, org.joda.time.DateTimeZone.UTC);
        List<org.jevis.commons.alarm.PatternCheck.BandPoint> points = new ArrayList<>();
        points.add(new org.jevis.commons.alarm.PatternCheck.BandPoint(t, 10, 8, 12, 13d));
        points.add(new org.jevis.commons.alarm.PatternCheck.BandPoint(t.plusMinutes(15), 10, 8, 12, 11d));
        points.add(new org.jevis.commons.alarm.PatternCheck.BandPoint(t.plusMinutes(30), 10, 8, 12, 7d));
        points.add(new org.jevis.commons.alarm.PatternCheck.BandPoint(t.plusMinutes(45), 10, 8, 12, null));
        double[][] outside = ExpectedBandSupport.outside(points);
        assertArrayEquals(new double[]{t.getMillis() / 1000d, t.plusMinutes(30).getMillis() / 1000d}, outside[0], 1e-9);
        assertArrayEquals(new double[]{13, 7}, outside[1], 1e-9);
        assertEquals(0, ExpectedBandSupport.outside(null)[0].length);
    }

    @Test
    public void modelNote() {
        assertEquals("temperaturbereinigt (Heizung, R² 0,87)",
                ExpectedBandSupport.modelNote(org.jevis.commons.alarm.TemperatureModel.Mode.HEATING, 0.8712, true));
        assertEquals("temperature-adjusted (cooling, R² 0.50)",
                ExpectedBandSupport.modelNote(org.jevis.commons.alarm.TemperatureModel.Mode.COOLING, 0.5, false));
        assertEquals("temperaturbereinigt (Heizung und Kühlung)",
                ExpectedBandSupport.modelNote(org.jevis.commons.alarm.TemperatureModel.Mode.BOTH, Double.NaN, true));
        assertNull(ExpectedBandSupport.modelNote(org.jevis.commons.alarm.TemperatureModel.Mode.NONE, 0.9, true));
        assertNull(ExpectedBandSupport.modelNote(org.jevis.commons.alarm.TemperatureModel.NONE, true));
        assertNull(ExpectedBandSupport.modelNote((org.jevis.commons.alarm.TemperatureModel) null, true));
    }

    @Test
    public void pointNote() {
        assertEquals("Tagesmittel 2,4 °C · erwartet +18 %", ExpectedBandSupport.pointNote(2.4, 1.18, true));
        assertEquals("Daily mean -3.0 °C · expected +42 %", ExpectedBandSupport.pointNote(-3.0, 1.4204, false));
        assertEquals("Tagesmittel 24,0 °C · erwartet −10 %", ExpectedBandSupport.pointNote(24.0, 0.9, true));
        assertEquals("Tagesmittel 16,0 °C · erwartet ±0 %", ExpectedBandSupport.pointNote(16.0, 1.0, true));
        assertNull("no temperature of the day", ExpectedBandSupport.pointNote(null, 1.2, true));
    }
}
