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

import de.gsi.chart.axes.Axis;
import de.gsi.chart.renderer.Renderer;
import de.gsi.dataset.DataSet;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.concurrent.Task;
import javafx.geometry.Orientation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.commons.chart.ExpectedBand;
import org.jevis.commons.chart.RowDataLoader;
import org.jevis.commons.chart.RowStatus;
import org.jevis.commons.chart.TimeRange;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.Chart.ChartType;
import org.jevis.jeconfig.application.Chart.Charts.XYChart;
import org.jevis.jeconfig.application.Chart.data.ChartDataRow;
import org.jevis.jeconfig.application.navigation.PluginSidebar;
import org.jevis.jeconfig.application.ui.Notify;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * "Erwartungsbereich anzeigen" of the rows of one analysis chart (docs/ALARMS-OUTAGE.md "Learned pattern"): computes
 * the band with {@link ExpectedBand} through the data source of the Control Center in a background task and draws it
 * behind the row. A view option: not saved with the analysis, gone when the chart is built again.
 */
public class ExpectedBandController {
    private static final Logger logger = LogManager.getLogger(ExpectedBandController.class);

    private final XYChart chart;
    private final Map<XYChartSerie, Shown> shown = new IdentityHashMap<>();
    private final Map<XYChartSerie, Task<?>> running = new IdentityHashMap<>();
    /** per shown row: note of the band at a time stamp (temperature adjustment), read by the chart table at the cursor */
    private final Map<XYChartSerie, Map<Long, String>> notes = java.util.Collections.synchronizedMap(new IdentityHashMap<>());

    private static final class Shown {
        final ExpectedBandRenderer renderer;
        final ExpectedBandRenderer markers;
        final List<DataSet> dataSets;
        final ChangeListener<Boolean> visibility;

        Shown(ExpectedBandRenderer renderer, ExpectedBandRenderer markers, List<DataSet> dataSets, ChangeListener<Boolean> visibility) {
            this.renderer = renderer;
            this.markers = markers;
            this.dataSets = dataSets;
            this.visibility = visibility;
        }
    }

    public ExpectedBandController(XYChart chart) {
        this.chart = chart;
    }

    /** rows of numeric charts over time; not forecasts, sums or text rows */
    public boolean isAvailable(XYChartSerie serie) {
        if (serie == null || serie.getSingleRow() == null || serie.getValueDataSetRenderer() == null) return false;
        ChartDataRow row = serie.getSingleRow();
        if (serie.forecast || row.getId() <= 0 || row.isStringData()) return false;
        return ExpectedBandSupport.supports(ExpectedBandSupport.effectiveType(row.getChartType(), chart.getChartType()));
    }

    /** the band is drawn (or being computed) for the row */
    public boolean isShown(XYChartSerie serie) {
        if (running.containsKey(serie)) return true;
        Shown s = shown.get(serie);
        return s != null && chart.getChart() != null && chart.getChart().getRenderers().contains(s.renderer);
    }

    public void setShown(XYChartSerie serie, boolean show) {
        if (show) show(serie);
        else hide(serie);
    }

    public void hide(XYChartSerie serie) {
        Task<?> task = running.remove(serie);
        if (task != null) task.cancel();
        notes.remove(serie);
        Shown s = shown.remove(serie);
        if (s == null) return;
        serie.shownInRendererProperty().removeListener(s.visibility);
        if (chart.getChart() != null) chart.getChart().getRenderers().removeAll(s.renderer, s.markers);
    }

    private void show(XYChartSerie serie) {
        if (isShown(serie) || !isAvailable(serie)) return;
        ChartDataRow row = serie.getSingleRow();
        if (row.getSelectedStart() == null || row.getSelectedEnd() == null) {
            Notify.info(text("plugin.graph.expected.nodata", "Erwartungsbereich: keine Daten im gezeigten Zeitraum.", "Expected band: no data in the shown period."));
            return;
        }
        /* everything the task needs is read here, on the FX thread */
        org.jevis.commons.chart.RowDefinition definition = ExpectedBandSupport.rowDefinition(row);
        org.jevis.commons.chart.AnalysisChartType type = ExpectedBandSupport.analysisChartType(
                ExpectedBandSupport.effectiveType(row.getChartType(), chart.getChartType()));
        TimeRange range = new TimeRange(row.getSelectedStart(), row.getSelectedEnd());
        org.jevis.commons.chart.EvaluationSettings settings = ExpectedBandSupport.evaluationSettings(
                row.getAggregationPeriod(), row.getManipulationMode(), row.isCustomWorkDay());
        String name = row.getName();

        Task<ExpectedBand.Result> task = new Task<ExpectedBand.Result>() {
            @Override
            protected ExpectedBand.Result call() {
                JEVisDataSource ds = JEConfig.getDataSource();
                return ExpectedBand.forRow(ds, new RowDataLoader(ds), definition, type, range, settings);
            }
        };
        task.setOnSucceeded(event -> {
            if (running.remove(serie) != task) return;
            apply(serie, task.getValue(), name);
        });
        task.setOnFailed(event -> {
            running.remove(serie);
            logger.error("Could not compute the expected band of {}", name, task.getException());
            Notify.error(text("plugin.graph.expected.error", "Erwartungsbereich konnte nicht berechnet werden.", "Could not compute the expected band."), task.getException());
        });
        task.setOnCancelled(event -> running.remove(serie, task));
        running.put(serie, task);
        JEConfig.getStatusBar().addTask(XYChart.class.getName(), task, XYChart.taskImage, true);
    }

    private void apply(XYChartSerie serie, ExpectedBand.Result result, String name) {
        if (result == null || result.status != RowStatus.OK) {
            RowStatus status = result != null ? result.status : RowStatus.ERROR;
            Notify.info(status == RowStatus.NO_PERMISSION
                    ? text("plugin.graph.expected.nopermission", "Erwartungsbereich: kein Leserecht auf die Datenreihe.", "Expected band: no read permission on the data row.")
                    : text("plugin.graph.expected.nodata", "Erwartungsbereich: keine Daten im gezeigten Zeitraum.", "Expected band: no data in the shown period."));
            return;
        }
        List<ExpectedBandSupport.Segment> segments = ExpectedBandSupport.segments(result.points);
        if (segments.isEmpty()) {
            Notify.info(name + ": " + (result.learning
                    ? text("plugin.graph.expected.learning", "Erwartungsbereich lernt noch (weniger als 4 Wochen Verlauf).", "Expected band is still learning (less than 4 weeks of history).")
                    : text("plugin.graph.expected.nohistory", "zu wenig Verlauf für einen Erwartungsbereich.", "too little history for an expected band.")));
            return;
        }
        if (result.learning) {
            Notify.info(name + ": " + text("plugin.graph.expected.learning", "Erwartungsbereich lernt noch (weniger als 4 Wochen Verlauf).", "Expected band is still learning (less than 4 weeks of history)."));
        }
        if (chart.getChart() == null) return;

        List<DataSet> dataSets = new ArrayList<>();
        String bandName = text("plugin.graph.expected.name", "Erwartungsbereich", "Expected band");
        String modelNote = ExpectedBandSupport.modelNote(result.model, german());
        String setName = name + " – " + bandName + (modelNote != null ? " " + modelNote : "");
        if (modelNote != null) Notify.info(name + ": " + bandName + " " + modelNote);
        for (ExpectedBandSupport.Segment segment : segments) dataSets.add(ExpectedBandSupport.dataSet(segment, setName));

        Axis yAxis = verticalAxis(serie);
        ExpectedBandRenderer renderer = new ExpectedBandRenderer(serie.getSingleRow().getColor(), serie.getXAxis(), yAxis);
        /* red markers on the values outside the band, drawn last (above the values) */
        ExpectedBandRenderer markers = ExpectedBandRenderer.markers(ExpectedBandSupport.outside(result.points), serie.getXAxis(), yAxis);
        if (serie.isShownInRenderer()) {
            renderer.getDatasets().addAll(dataSets);
            markers.getDatasets().addAll(dataSets);
        }
        /* hidden with the row (click on the legend marker) */
        ChangeListener<Boolean> visibility = (o, wasShown, isShown) -> {
            if (isShown) {
                renderer.getDatasets().setAll(dataSets);
                markers.getDatasets().setAll(dataSets);
            } else {
                renderer.getDatasets().clear();
                markers.getDatasets().clear();
            }
        };
        serie.shownInRendererProperty().addListener(visibility);
        shown.put(serie, new Shown(renderer, markers, dataSets, visibility));
        notes.put(serie, pointNotes(result, bandName, modelNote));
        /* first renderer: drawn behind the values */
        chart.getChart().getRenderers().add(0, renderer);
        chart.getChart().getRenderers().add(markers);
    }

    /** "Erwartungsbereich temperaturbereinigt (…)" and "Tagesmittel … · erwartet …" by time stamp, empty without temperatures */
    private static Map<Long, String> pointNotes(ExpectedBand.Result result, String bandName, String modelNote) {
        Map<Long, String> byTime = new java.util.HashMap<>();
        for (org.jevis.commons.alarm.PatternCheck.BandPoint p : result.points) {
            String point = ExpectedBandSupport.pointNote(p.temperature, p.factor, german());
            if (p.ts == null || (point == null && modelNote == null)) continue;
            byTime.put(p.ts.getMillis(), org.jevis.jeconfig.application.Chart.data.MarkStyle.join("\n",
                    modelNote != null ? bandName + " " + modelNote : null, point));
        }
        return byTime;
    }

    /** note of the shown band at the time stamp (tooltip of the value in the chart table), null without one */
    public String noteAt(XYChartSerie serie, org.joda.time.DateTime ts) {
        if (serie == null || ts == null) return null;
        Map<Long, String> byTime = notes.get(serie);
        return byTime == null ? null : byTime.get(ts.getMillis());
    }

    private static boolean german() {
        return "de".equals(org.jevis.commons.i18n.I18n.getInstance().getLocale().getLanguage());
    }

    /** the y axis of the row's renderer (left or right), the chart's first y axis otherwise */
    private Axis verticalAxis(XYChartSerie serie) {
        Renderer valueRenderer = serie.getValueDataSetRenderer();
        if (valueRenderer != null) {
            for (Axis axis : valueRenderer.getAxes()) {
                if (axis.getSide() != null && axis.getSide().isVertical()) return axis;
            }
        }
        return chart.getChart() instanceof de.gsi.chart.XYChart ? ((de.gsi.chart.XYChart) chart.getChart()).getFirstAxis(Orientation.VERTICAL) : null;
    }

    private static String text(String key, String german, String english) {
        return PluginSidebar.text(key, german, english);
    }

    /** chart types for which the row menu offers the band */
    public static boolean supportsChart(ChartType chartType) {
        return chartType != ChartType.PIE && chartType != ChartType.HEAT_MAP && chartType != ChartType.BAR
                && chartType != ChartType.BUBBLE && chartType != ChartType.LOGICAL && chartType != ChartType.TABLE
                && chartType != ChartType.TABLE_V && chartType != ChartType.TABLE_H && chartType != ChartType.REGRESSION;
    }
}
