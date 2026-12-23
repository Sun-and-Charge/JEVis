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
package org.jevis.jeconfig.plugin.dashboard.widget;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisSample;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.Chart.data.ChartDataRow;
import org.jevis.jeconfig.application.navigation.PluginSidebar;
import org.jevis.jeconfig.application.ui.SucDialog;
import org.jevis.jeconfig.plugin.AnalysisRequest;
import org.jevis.jeconfig.plugin.charts.ChartPlugin;
import org.joda.time.DateTime;
import org.joda.time.Interval;
import org.joda.time.format.DateTimeFormat;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * History popup of a dashboard value widget (tender point 06): last value, faults and a line chart of a row over the
 * widget's interval, with "In Analyse öffnen". Several rows: a list to choose the row first.
 */
public final class HistoryDialog {

    private static final Logger logger = LogManager.getLogger(HistoryDialog.class);
    /** at most this many points in the chart (bucket means) */
    static final int MAX_POINTS = 600;
    /** up to this number of points they are drawn as dots too */
    static final int FEW_POINTS = 60;

    private HistoryDialog() {
    }

    static String text(String key, String de, String en) {
        return PluginSidebar.text(key, de, en);
    }

    public static void open(Widget widget) {
        List<ChartDataRow> rows = widget.faultRows();
        if (rows.isEmpty()) return;
        Interval interval = interval(widget);
        String title = widget.getConfig().getTitle();
        if (title == null || title.trim().isEmpty()) title = rows.get(0).getName();
        SucDialog<ButtonType> dialog = SucDialog.result(title, null, SucDialog.Size.M);
        ButtonType analysis = dialog.addFormPrimary(text("plugin.dashboard.history.analysis", "In Analyse öffnen", "Open in analysis"));

        VBox body = new VBox(10);
        body.setPadding(new Insets(4, 0, 4, 0));
        VBox detail = new VBox(8);
        final ChartDataRow[] selected = {rows.get(0)};
        if (rows.size() > 1) {
            ListView<ChartDataRow> list = new ListView<>();
            list.getItems().setAll(rows);
            list.setPrefHeight(Math.min(6, rows.size()) * 28 + 4);
            list.setCellFactory(v -> new ListCell<ChartDataRow>() {
                @Override
                protected void updateItem(ChartDataRow item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : item.getName());
                }
            });
            list.getSelectionModel().selectedItemProperty().addListener((o, oldValue, row) -> {
                if (row == null) return;
                selected[0] = row;
                fill(detail, widget, row, interval);
            });
            body.getChildren().add(list);
            list.getSelectionModel().selectFirst();
        } else {
            fill(detail, widget, rows.get(0), interval);
        }
        body.getChildren().add(detail);
        dialog.setBody(body);
        Button open = (Button) dialog.getDialogPane().lookupButton(analysis);
        open.setOnAction(event -> {
            try {
                if (selected[0].getObject() != null) {
                    JEConfig.openObjectInPlugin(ChartPlugin.PLUGIN_NAME, new AnalysisRequest(selected[0].getObject(),
                            AggregationPeriod.NONE, ManipulationMode.NONE, interval.getStart(), interval.getEnd()));
                }
            } catch (Exception ex) {
                logger.error("Could not open the analysis of the row", ex);
            }
        });
        dialog.open();
    }

    /** the widget's last interval, else the last 7 days */
    static Interval interval(Widget widget) {
        Interval i = null;
        try {
            if (widget.sampleHandler != null) i = widget.sampleHandler.getDuration();
        } catch (Exception ex) {
            logger.debug("No interval of widget {}", widget.getConfig().getUuid(), ex);
        }
        return untilNow(i, DateTime.now());
    }

    /**
     * The widget's interval, but never beyond now: a period running into the future (e.g. "this week" up to Sunday)
     * would show the hours without data as consumption 0. Without a usable interval: the last 7 days.
     */
    static Interval untilNow(Interval interval, DateTime now) {
        if (interval != null && interval.toDurationMillis() > 0 && interval.getStart().isBefore(now)) {
            return interval.getEnd().isAfter(now) ? new Interval(interval.getStart(), now) : interval;
        }
        return new Interval(now.minusDays(7), now);
    }

    /** the automatic aggregation of dashboards: under 6 days none, under 27 days hourly, under 364 days daily, else weekly */
    static AggregationPeriod aggregation(Interval interval) {
        long days = interval.toDuration().getStandardDays();
        if (days < 6) return AggregationPeriod.NONE;
        if (days < 27) return AggregationPeriod.HOURLY;
        if (days < 364) return AggregationPeriod.DAILY;
        return AggregationPeriod.WEEKLY;
    }

    private static void fill(VBox detail, Widget widget, ChartDataRow row, Interval interval) {
        Label value = new Label(text("plugin.dashboard.history.loading", "Wird geladen …", "Loading …"));
        value.getStyleClass().add("suc-heading");
        VBox faults = new VBox(4);
        Long id = null;
        try {
            id = row.getObject() != null ? row.getObject().getID() : null;
        } catch (Exception ignored) {
        }
        List<Long> ids = new ArrayList<>();
        if (id != null) ids.add(id);
        for (Faults.Fault f : Faults.of(ids, widget.getFaultsById())) {
            Region dot = new Region();
            dot.setMinSize(10, 10);
            dot.setMaxSize(10, 10);
            dot.setStyle("-fx-background-color: " + Faults.color(f.kind) + "; -fx-background-radius: 5;");
            Label label = new Label(f.text);
            label.setWrapText(true);
            HBox line = new HBox(6, dot, label);
            line.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            faults.getChildren().add(line);
        }
        NumberAxis x = new NumberAxis();
        x.setForceZeroInRange(false);
        x.setAutoRanging(false);
        x.setLowerBound(interval.getStartMillis());
        x.setUpperBound(interval.getEndMillis());
        x.setTickUnit(Math.max(1, (interval.getEndMillis() - interval.getStartMillis()) / 6d));
        String pattern = interval.toDuration().getStandardDays() < 2 ? "HH:mm" : "dd.MM.";
        x.setTickLabelFormatter(new StringConverter<Number>() {
            @Override
            public String toString(Number n) {
                return DateTimeFormat.forPattern(pattern).print(n.longValue());
            }

            @Override
            public Number fromString(String s) {
                return 0;
            }
        });
        NumberAxis y = new NumberAxis();
        y.setForceZeroInRange(false);
        LineChart<Number, Number> chart = new LineChart<>(x, y);
        chart.setCreateSymbols(false);
        chart.setLegendVisible(false);
        chart.setAnimated(false);
        chart.setPrefHeight(260);
        detail.getChildren().setAll(value, faults, chart);

        Thread thread = new Thread(() -> {
            try {
                ChartDataRow copy = row.clone();
                copy.setAbsolute(false);
                copy.setManipulationMode(ManipulationMode.NONE);
                copy.setAggregationPeriod(aggregation(interval));
                copy.setSelectedStart(interval.getStart());
                copy.setSelectedEnd(interval.getEnd());
                copy.setSomethingChanged(true);
                List<JEVisSample> samples = copy.getSamples();
                List<double[]> points = new ArrayList<>();
                for (JEVisSample s : samples) {
                    try {
                        points.add(new double[]{s.getTimestamp().getMillis(), s.getValueAsDouble()});
                    } catch (Exception ignored) {
                    }
                }
                List<double[]> reduced = reduce(points, MAX_POINTS);
                String unit = row.getUnitLabel() != null ? row.getUnitLabel() : "";
                String last = text("plugin.dashboard.history.novalue", "Keine Werte im Zeitraum", "No values in the period");
                if (!points.isEmpty()) {
                    double[] p = points.get(points.size() - 1);
                    NumberFormat format = NumberFormat.getNumberInstance(Locale.GERMANY);
                    format.setMaximumFractionDigits(2);
                    last = format.format(p[1]) + (unit.isEmpty() ? "" : " " + unit) + "  ·  "
                            + DateTimeFormat.forPattern("dd.MM.yyyy HH:mm").print((long) p[0]);
                }
                String shown = last;
                XYChart.Series<Number, Number> series = new XYChart.Series<>();
                for (double[] p : reduced) series.getData().add(new XYChart.Data<>(p[0], p[1]));
                Platform.runLater(() -> {
                    value.setText(shown);
                    y.setLabel(unit);
                    /* few points (e.g. a monthly EnPI): dots, else a single value would not be visible */
                    chart.setCreateSymbols(reduced.size() <= FEW_POINTS);
                    chart.getData().setAll(series);
                });
            } catch (Exception ex) {
                logger.warn("Could not load the history of a row", ex);
                Platform.runLater(() -> value.setText(text("plugin.dashboard.history.error", "Die Werte können nicht geladen werden.", "The values cannot be loaded.")));
            }
        }, "dashboard-history");
        thread.setDaemon(true);
        thread.start();
    }

    /** @return at most {@code max} points: the means of equal-sized buckets (time and value) */
    static List<double[]> reduce(List<double[]> points, int max) {
        if (points.size() <= max) return points;
        List<double[]> out = new ArrayList<>();
        double size = points.size() / (double) max;
        for (int b = 0; b < max; b++) {
            int from = (int) Math.floor(b * size);
            int to = (int) Math.min(points.size(), Math.floor((b + 1) * size));
            if (to <= from) continue;
            double t = 0, v = 0;
            for (int i = from; i < to; i++) {
                t += points.get(i)[0];
                v += points.get(i)[1];
            }
            out.add(new double[]{t / (to - from), v / (to - from)});
        }
        return out;
    }
}
