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

import de.gsi.dataset.spi.DoubleErrorDataSet;
import org.jevis.commons.alarm.PatternCheck;
import org.jevis.commons.alarm.TemperatureModel;
import org.jevis.commons.chart.AnalysisChartType;
import org.jevis.commons.chart.EvaluationSettings;
import org.jevis.commons.chart.RowDefinition;
import org.jevis.commons.chart.TimeOffset;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.jeconfig.application.Chart.ChartType;
import org.jevis.jeconfig.application.Chart.data.ChartData;
import org.joda.time.DateTimeZone;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Bridge from a Control Center chart row to the headless {@code org.jevis.commons.chart} model for the expected band
 * ("Erwartungsbereich", {@link org.jevis.commons.chart.ExpectedBand}, docs/ALARMS-OUTAGE.md), and the conversion of
 * the band to chart data sets. Without JavaFX, so that it can be tested.
 */
public final class ExpectedBandSupport {

    private ExpectedBandSupport() {
    }

    /** chart types whose rows are drawn as values over a time axis (not stacked: the band would not match) */
    public static boolean supports(ChartType type) {
        if (type == null) return false;
        switch (type) {
            case AREA:
            case LINE:
            case COLUMN:
            case SCATTER:
                return true;
            default:
                return false;
        }
    }

    /** the type of the row, the chart's type when the row has none of its own (as XYChart.addSeriesToChart) */
    public static ChartType effectiveType(ChartType rowType, ChartType chartType) {
        return rowType == null || rowType == ChartType.DEFAULT ? chartType : rowType;
    }

    public static AnalysisChartType analysisChartType(ChartType type) {
        return AnalysisChartType.parse(type == null ? null : type.name());
    }

    /**
     * The row as the web service reads it from the analysis: object, unit, calculation and time offset. The row's own
     * fixed time frame is not taken over: the band needs the learning weeks before the shown period, so the caller
     * passes the shown period of the row as range.
     */
    public static RowDefinition rowDefinition(ChartData row) {
        RowDefinition definition = new RowDefinition();
        definition.setKey("cc-" + row.getId());
        definition.setObjectId(row.getId());
        definition.setAttribute(row.getAttributeString() != null ? row.getAttributeString() : "");
        definition.setName(row.getName() != null ? row.getName() : "");
        definition.setUnitPrefix(row.getUnitPrefix());
        definition.setUnitFormula(row.getUnitFormula());
        definition.setUnitLabel(row.getUnitLabel());
        definition.setAxis(row.getAxis());
        definition.setCalculation(row.isCalculation());
        definition.setCalculationId(row.getCalculationId());
        definition.setDecimalDigits(row.getDecimalDigits());
        if (row.getChartType() != null) definition.setChartType(analysisChartType(row.getChartType()));
        definition.setIntervalEnabled(false);
        if (!row.isIntervalEnabled() && row.getTimeOffsetAmount() != 0) {
            definition.setTimeOffset(new TimeOffset(row.getTimeOffsetAmount(), offsetUnit(row.getTimeOffsetUnit())));
        }
        definition.setAggregation(row.getAggregationPeriod());
        definition.setManipulation(row.getManipulationMode());
        return definition;
    }

    static TimeOffset.Unit offsetUnit(String unit) {
        if (unit == null) return TimeOffset.Unit.MINUTES;
        try {
            return TimeOffset.Unit.valueOf(unit.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return TimeOffset.Unit.MINUTES;
        }
    }

    /** aggregation and manipulation of the shown row; the Control Center loads in the time zone of the computer */
    public static EvaluationSettings evaluationSettings(AggregationPeriod aggregation, ManipulationMode manipulation, boolean customWorkDay) {
        return new EvaluationSettings()
                .setAggregation(aggregation != null ? aggregation : AggregationPeriod.NONE)
                .setManipulation(manipulation != null ? manipulation : ManipulationMode.NONE)
                .setCustomWorkDay(customWorkDay)
                .setZone(DateTimeZone.getDefault());
    }

    /** a connected piece of the band; x in seconds as the chart's date axis */
    public static final class Segment {
        public final double[] x;
        public final double[] expected;
        public final double[] lower;
        public final double[] upper;

        Segment(int size) {
            x = new double[size];
            expected = new double[size];
            lower = new double[size];
            upper = new double[size];
        }

        public int size() {
            return x.length;
        }
    }

    /**
     * The band in connected pieces: a step of more than 1.5 times the usual step (slots without enough reference
     * values, missing values) starts a new piece, so the band does not bridge gaps.
     */
    public static List<Segment> segments(List<PatternCheck.BandPoint> points) {
        List<Point> converted = new ArrayList<>();
        if (points != null) {
            for (PatternCheck.BandPoint p : points) {
                if (p != null && p.ts != null) converted.add(new Point(p.ts.getMillis(), p.expected, p.lower, p.upper));
            }
        }
        return segmentsOf(converted);
    }

    /**
     * The shown values outside the band, for the red markers: {x in seconds as the chart's date axis, value}.
     */
    public static double[][] outside(List<PatternCheck.BandPoint> points) {
        List<double[]> found = new ArrayList<>();
        if (points != null) {
            for (PatternCheck.BandPoint p : points) {
                if (p != null && p.ts != null && p.side() != 0 && finite(p.value)) found.add(new double[]{p.ts.getMillis() / 1000d, p.value});
            }
        }
        double[][] result = new double[2][found.size()];
        for (int i = 0; i < found.size(); i++) {
            result[0][i] = found.get(i)[0];
            result[1][i] = found.get(i)[1];
        }
        return result;
    }

    /** one point of the band (tests build these instead of {@link PatternCheck.BandPoint}) */
    static final class Point {
        final long millis;
        final double expected;
        final double lower;
        final double upper;

        Point(long millis, double expected, double lower, double upper) {
            this.millis = millis;
            this.expected = expected;
            this.lower = lower;
            this.upper = upper;
        }
    }

    static List<Segment> segmentsOf(List<Point> points) {
        List<Point> valid = new ArrayList<>();
        for (Point p : points) {
            if (finite(p.expected) && finite(p.lower) && finite(p.upper)) valid.add(p);
        }
        valid.sort((a, b) -> Long.compare(a.millis, b.millis));
        List<Segment> result = new ArrayList<>();
        if (valid.isEmpty()) return result;

        double usualStep = usualStep(valid);
        int from = 0;
        for (int i = 1; i <= valid.size(); i++) {
            boolean end = i == valid.size()
                    || (usualStep > 0 && valid.get(i).millis - valid.get(i - 1).millis > usualStep * 1.5);
            if (end) {
                result.add(segment(valid.subList(from, i)));
                from = i;
            }
        }
        return result;
    }

    private static Segment segment(List<Point> points) {
        Segment s = new Segment(points.size());
        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            s.x[i] = p.millis / 1000d;
            s.expected[i] = p.expected;
            s.lower[i] = Math.min(p.lower, p.upper);
            s.upper[i] = Math.max(p.lower, p.upper);
        }
        return s;
    }

    /** median distance of neighbouring points in milliseconds, 0 for a single point */
    private static double usualStep(List<Point> points) {
        if (points.size() < 2) return 0;
        long[] steps = new long[points.size() - 1];
        for (int i = 1; i < points.size(); i++) steps[i - 1] = points.get(i).millis - points.get(i - 1).millis;
        Arrays.sort(steps);
        return steps[steps.length / 2];
    }

    private static boolean finite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    /**
     * Note on a temperature-adjusted band, e.g. "temperaturbereinigt (Heizung, R² 0,87)"; null without a model.
     */
    public static String modelNote(TemperatureModel model, boolean german) {
        return model == null ? null : modelNote(model.getMode(), model.getR2(), german);
    }

    static String modelNote(TemperatureModel.Mode fitted, double r2Value, boolean german) {
        if (fitted == null || fitted == TemperatureModel.Mode.NONE) return null;
        String mode;
        switch (fitted) {
            case HEATING:
                mode = german ? "Heizung" : "heating";
                break;
            case COOLING:
                mode = german ? "Kühlung" : "cooling";
                break;
            default:
                mode = german ? "Heizung und Kühlung" : "heating and cooling";
                break;
        }
        String r2 = finite(r2Value) ? ", R² " + String.format(locale(german), "%.2f", r2Value) : "";
        return (german ? "temperaturbereinigt (" : "temperature-adjusted (") + mode + r2 + ")";
    }

    /**
     * Temperature of the day of a band point, e.g. "Tagesmittel 2,4 °C · erwartet +18 %" (factor − 1); null if the
     * point has no temperature.
     */
    public static String pointNote(Double temperature, double factor, boolean german) {
        if (temperature == null || !finite(temperature)) return null;
        String text = (german ? "Tagesmittel " : "Daily mean ") + String.format(locale(german), "%.1f", temperature) + " °C";
        if (finite(factor)) {
            long percent = Math.round((factor - 1) * 100);
            text += " · " + (german ? "erwartet " : "expected ") + (percent > 0 ? "+" : percent < 0 ? "−" : "±") + Math.abs(percent) + " %";
        }
        return text;
    }

    private static Locale locale(boolean german) {
        return german ? Locale.GERMANY : Locale.ENGLISH;
    }

    /** expected value as y, the band as negative and positive error (so that the y axis range includes the band) */
    public static DoubleErrorDataSet dataSet(Segment segment, String name) {
        DoubleErrorDataSet set = new DoubleErrorDataSet(name, segment.size());
        for (int i = 0; i < segment.size(); i++) {
            set.add(segment.x[i], segment.expected[i], Math.max(0, segment.expected[i] - segment.lower[i]),
                    Math.max(0, segment.upper[i] - segment.expected[i]));
        }
        return set;
    }
}
