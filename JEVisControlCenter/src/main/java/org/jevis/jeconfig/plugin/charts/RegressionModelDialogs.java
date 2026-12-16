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
package org.jevis.jeconfig.plugin.charts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisSample;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.regression.RegressionModels;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.application.Chart.Charts.RegressionChart;
import org.jevis.jeconfig.application.Chart.data.ChartDataRow;
import org.jevis.jeconfig.application.ui.Notify;
import org.jevis.jeconfig.application.ui.SucDialog;
import org.joda.time.DateTimeZone;

import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Consumer;

/**
 * Item 04 A in the Control Center: "Als Modell speichern …" for a regression chart and the details of a model shown
 * in a chart (quality, change note, "Neu berechnen", CUSUM and monthly table). The model is created, read and fitted
 * again by the web service ({@code /web/regression-models}, docs/WEB-API.md "Regression model rows"), as in the web
 * app.
 */
public final class RegressionModelDialogs {
    private static final Logger logger = LogManager.getLogger(RegressionModelDialogs.class);
    private static final List<String> AGGREGATIONS = RegressionModels.AGGREGATIONS;

    private RegressionModelDialogs() {
    }

    static String text(String key, String german, String english) {
        return RegressionChart.text(key, german, english);
    }

    private static String lang() {
        return I18n.getInstance().getLocale().getLanguage();
    }

    private static JEVisDataSourceWS ws(JEVisDataSource ds) {
        return ds instanceof JEVisDataSourceWS ? (JEVisDataSourceWS) ds : null;
    }

    /** the messages of an error answer */
    static String errorText(JEVisDataSourceWS.JsonAnswer answer) {
        StringBuilder text = new StringBuilder();
        answer.body.path("messages").forEach(m -> text.append(text.length() > 0 ? "\n" : "").append(m.asText()));
        if (text.length() == 0 && answer.body.hasNonNull("message")) text.append(answer.body.get("message").asText());
        if (answer.code == 403 && text.length() == 0) {
            return text("plugin.graph.model.forbidden", "Keine Berechtigung.", "No permission.");
        }
        return text.length() > 0 ? text.toString() : "HTTP " + answer.code;
    }

    // ---------------------------------------------------------------- the models of a chart

    /** the models whose target, driver or output rows are among the object ids (empty without a web service) */
    public static List<JsonNode> modelsFor(JEVisDataSource ds, Collection<Long> rowIds) {
        JEVisDataSourceWS ws = ws(ds);
        List<JsonNode> models = new ArrayList<>();
        Set<Long> ids = new TreeSet<>(rowIds);
        ids.removeIf(id -> id == null || id <= 0);
        if (ws == null || ids.isEmpty()) return models;
        StringBuilder query = new StringBuilder("web/regression-models?lang=").append(lang());
        for (Long id : ids) query.append("&row=").append(id);
        try {
            ws.getJson(query.toString()).path("models").forEach(models::add);
        } catch (JEVisException e) {
            logger.debug("No regression models for {}: {}", ids, e.getMessage());
        }
        return models;
    }

    static boolean contains(JsonNode ids, long id) {
        for (JsonNode n : ids) if (n.asLong() == id) return true;
        return false;
    }

    // ---------------------------------------------------------------- save

    /** "Als Modell speichern …": name, aggregation and model period, preview, create */
    /** DAILY, WEEKLY or MONTHLY from the input period of the row, "" for other periods */
    static String aggregationOfRow(ChartDataRow row) {
        try {
            /* the "Period" attribute of the row (clean data: its own), else the input sample rate of the value */
            String fromPeriod = aggregationOfPeriod(row.getPeriod());
            if (!fromPeriod.isEmpty()) return fromPeriod;
            return aggregationOfPeriod(row.getAttribute() != null ? row.getAttribute().getInputSampleRate() : null);
        } catch (Exception e) {
            return "";
        }
    }

    static String aggregationOfPeriod(org.joda.time.Period period) {
        if (period == null) return "";
        if (period.equals(org.joda.time.Period.days(1))) return "DAILY";
        if (period.equals(org.joda.time.Period.weeks(1))) return "WEEKLY";
        if (period.equals(org.joda.time.Period.months(1))) return "MONTHLY";
        return "";
    }

    public static void save(JEVisDataSource ds, ChartDataRow target, List<ChartDataRow> drivers, Runnable created) {
        JEVisDataSourceWS ws = ws(ds);
        if (ws == null || target.getObject() == null || drivers.stream().anyMatch(d -> d.getObject() == null)) {
            Notify.error(text("plugin.graph.model.nows", "Modelle können nur mit gespeicherten Datenreihen angelegt werden.", "Models need stored data rows."));
            return;
        }
        StringJoiner names = new StringJoiner(", ");
        drivers.forEach(d -> names.add(d.getName()));
        SucDialog<ButtonType> dialog = new SucDialog<>(text("plugin.graph.model.savetitle", "Regression als Modell speichern", "Save regression as a model"),
                text("plugin.graph.model.savehint", "Zielgröße: ", "Target: ") + target.getName() + ". "
                        + text("plugin.graph.model.drivers", "Einflussgrößen: ", "Drivers: ") + names + ". "
                        + text("plugin.graph.model.savehint2", "Der Server berechnet das Modell über den Modellzeitraum und legt die Reihen „Erwartungswert“ und „Abweichung“ mit festen Koeffizienten an.",
                        "The server fits the model over the model period and creates the rows “Expected” and “Deviation” with fixed coefficients."),
                SucDialog.Size.M);

        TextField name = new TextField(target.getName());
        ComboBox<String> aggregation = new ComboBox<>();
        aggregation.getItems().addAll(AGGREGATIONS);
        aggregation.setConverter(new javafx.util.StringConverter<String>() {
            @Override
            public String toString(String a) {
                return a == null ? "" : aggregationText(a);
            }

            @Override
            public String fromString(String s) {
                return s;
            }
        });
        String agg = target.getAggregationPeriod() != null ? target.getAggregationPeriod().name() : "";
        /* without an aggregation in the analysis: the period of the row (monthly readings -> month) */
        if (!AGGREGATIONS.contains(agg)) agg = aggregationOfRow(target);
        if (AGGREGATIONS.contains(agg)) aggregation.getSelectionModel().select(agg);
        ToggleGroup mode = new ToggleGroup();
        RadioButton fixed = new RadioButton(text("plugin.graph.model.fixed", "Feste Daten", "Fixed dates"));
        RadioButton relative = new RadioButton(text("plugin.graph.model.relative", "Die letzten …", "The last …"));
        fixed.setToggleGroup(mode);
        relative.setToggleGroup(mode);
        fixed.setSelected(true);
        DatePicker from = new DatePicker(target.getSelectedStart() != null ? LocalDate.of(target.getSelectedStart().getYear(), target.getSelectedStart().getMonthOfYear(), target.getSelectedStart().getDayOfMonth()) : null);
        DatePicker to = new DatePicker(target.getSelectedEnd() != null ? LocalDate.of(target.getSelectedEnd().getYear(), target.getSelectedEnd().getMonthOfYear(), target.getSelectedEnd().getDayOfMonth()).plusDays(1) : null);
        Spinner<Integer> count = new Spinner<>(1, 3660, 12);
        count.setEditable(true);
        ComboBox<String> unit = new ComboBox<>();
        unit.getItems().addAll("months", "weeks", "days");
        unit.getSelectionModel().select("months");
        unit.setConverter(new javafx.util.StringConverter<String>() {
            @Override
            public String toString(String u) {
                return "weeks".equals(u) ? text("plugin.graph.model.weeks", "Wochen", "weeks")
                        : "days".equals(u) ? text("plugin.graph.model.days", "Tage", "days") : text("plugin.graph.model.months", "Monate", "months");
            }

            @Override
            public String fromString(String s) {
                return s;
            }
        });
        /* labels above the fields (docs/DESIGN-CC.md "Forms"): beside them they were cut off in the M dialog */
        HBox fixedRow = new HBox(12, new VBox(4, new Label(text("plugin.graph.model.from", "Von", "From")), from),
                new VBox(4, new Label(text("plugin.graph.model.to", "Bis (ausschließlich)", "To (exclusive)")), to));
        HBox relativeRow = new HBox(8, count, unit);
        fixedRow.disableProperty().bind(relative.selectedProperty());
        relativeRow.disableProperty().bind(fixed.selectedProperty());

        Label result = new Label();
        result.setWrapText(true);
        Label error = new Label();
        error.setWrapText(true);
        error.setStyle("-fx-text-fill: -suc-error;");
        Button preview = new Button(text("plugin.graph.model.preview", "Vorschau", "Preview"));

        VBox grid = new VBox(12,
                new VBox(4, new Label(text("plugin.graph.model.name", "Name des Modells", "Model name")), name),
                new VBox(4, new Label(text("plugin.graph.model.aggregation", "Aggregation", "Aggregation")), aggregation),
                new VBox(4, new Label(text("plugin.graph.model.period", "Modellzeitraum", "Model period")), new VBox(6, fixed, fixedRow, relative, relativeRow)));
        VBox body = new VBox(10, grid, preview, result, error);
        body.setPadding(new Insets(4, 0, 4, 0));
        dialog.setBody(body);
        Button create = dialog.addPrimary(text("plugin.graph.model.create", "Modell anlegen", "Create model"));
        dialog.addCancel();
        /* only a changed dialog asks "Änderungen verwerfen?" */
        javafx.beans.InvalidationListener changed = o -> dialog.dirtyProperty().set(true);
        name.textProperty().addListener(changed);
        aggregation.valueProperty().addListener(changed);
        mode.selectedToggleProperty().addListener(changed);
        from.valueProperty().addListener(changed);
        to.valueProperty().addListener(changed);
        count.valueProperty().addListener(changed);
        unit.valueProperty().addListener(changed);

        java.util.function.Function<Boolean, ObjectNode> request = withName -> {
            List<String> problems = new ArrayList<>();
            if (withName && name.getText().trim().isEmpty()) problems.add(text("plugin.graph.model.problem.name", "Bitte einen Namen eingeben.", "Please enter a name."));
            if (aggregation.getValue() == null) problems.add(text("plugin.graph.model.problem.aggregation", "Bitte eine Aggregation wählen (Tag, Woche oder Monat).", "Please choose an aggregation (day, week or month)."));
            ObjectNode period = JsonNodeFactory.instance.objectNode();
            if (fixed.isSelected()) {
                if (from.getValue() == null || to.getValue() == null || !from.getValue().isBefore(to.getValue())) {
                    problems.add(text("plugin.graph.model.problem.dates", "Bitte Von und Bis angeben; Von muss vor Bis liegen.", "Please enter From and To; From must be before To."));
                } else {
                    period.put("mode", "FIXED").put("from", from.getValue().toString()).put("to", to.getValue().toString());
                }
            } else {
                period.put("mode", "RELATIVE").put(unit.getValue(), count.getValue());
            }
            if (!problems.isEmpty()) {
                error.setText(String.join("\n", problems));
                return null;
            }
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            if (withName) node.put("name", name.getText().trim());
            node.put("target", target.getObject().getID());
            ArrayNode ids = node.putArray("drivers");
            drivers.forEach(d -> ids.add(d.getObject().getID()));
            node.put("aggregation", aggregation.getValue());
            node.set("period", period);
            return node;
        };

        preview.setOnAction(e -> {
            error.setText("");
            ObjectNode body1 = request.apply(false);
            if (body1 == null) return;
            try {
                JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer("web/regression-models/preview?lang=" + lang(), body1);
                if (answer.code != 200) {
                    error.setText(errorText(answer));
                    return;
                }
                result.setText(fitText(answer.body));
            } catch (JEVisException ex) {
                error.setText(ex.getMessage());
            }
        });
        create.addEventFilter(ActionEvent.ACTION, e -> {
            error.setText("");
            ObjectNode body1 = request.apply(true);
            if (body1 == null) {
                e.consume();
                return;
            }
            try {
                JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer("web/regression-models?lang=" + lang(), body1);
                if (answer.code != 201 && answer.code != 200) {
                    error.setText(errorText(answer));
                    e.consume();
                    return;
                }
                dialog.dirtyProperty().set(false);
                Notify.success(text("plugin.graph.model.created", "Das Modell wurde angelegt. Die Reihen „Erwartungswert“ und „Abweichung“ werden im nächsten Lauf gefüllt.",
                        "The model was created. The rows “Expected” and “Deviation” are filled in the next run."));
                if (created != null) created.run();
            } catch (JEVisException ex) {
                error.setText(ex.getMessage());
                e.consume();
            }
        });
        dialog.open();
    }

    static String aggregationText(String a) {
        switch (a) {
            case "WEEKLY":
                return text("plugin.graph.model.agg.weekly", "Woche", "Week");
            case "MONTHLY":
                return text("plugin.graph.model.agg.monthly", "Monat", "Month");
            default:
                return text("plugin.graph.model.agg.daily", "Tag", "Day");
        }
    }

    static String fitText(JsonNode fit) {
        if (!fit.path("ok").asBoolean()) {
            String problem = fit.path("problem").asText("");
            switch (problem) {
                case "NO_TARGET":
                    return text("plugin.graph.model.fit.no_target", "Die Zielgröße hat im Modellzeitraum keine Werte.", "The target has no values in the model period.");
                case "TOO_FEW_POINTS":
                    return text("plugin.graph.model.fit.too_few", "Zu wenige gemeinsame Werte im Modellzeitraum.", "Too few common values in the model period.");
                case "COLLINEAR":
                    return text("plugin.graph.model.fit.collinear", "Die Einflussgrößen hängen linear voneinander ab (oder sind konstant).", "The drivers depend linearly on each other (or are constant).");
                default:
                    return problem;
            }
        }
        return text("plugin.graph.model.periodlabel", "Modellzeitraum", "Model period") + ": " + fit.path("period").path("from").asText() + " – " + fit.path("period").path("to").asText()
                + "\n" + quality(fit) + "\n" + text("plugin.graph.model.formula", "Formel", "Formula") + ": " + fit.path("expression").asText();
    }

    static String quality(JsonNode model) {
        NumberFormat q = NumberFormat.getNumberInstance(I18n.getInstance().getLocale());
        q.setMinimumFractionDigits(3);
        q.setMaximumFractionDigits(3);
        NumberFormat pct = NumberFormat.getPercentInstance(I18n.getInstance().getLocale());
        pct.setMaximumFractionDigits(1);
        String cv = model.hasNonNull("cvRmse") ? pct.format(model.get("cvRmse").asDouble()) : "–";
        return "R² " + (model.hasNonNull("rSquared") ? q.format(model.get("rSquared").asDouble()) : "–") + " · CV(RMSE) " + cv + " · n = " + model.path("n").asInt();
    }

    // ---------------------------------------------------------------- details

    /** the details of a model: quality, change note, "Neu berechnen", CUSUM and monthly table of the chart rows */
    public static void show(JEVisDataSource ds, JsonNode listed, List<ChartDataRow> chartRows, Consumer<JsonNode> refitted) {
        JEVisDataSourceWS ws = ws(ds);
        if (ws == null) return;
        long calc = listed.path("calc").asLong();
        JsonNode model;
        try {
            model = ws.getJson("web/regression-models/" + calc + "?lang=" + lang());
        } catch (JEVisException e) {
            Notify.error(e.getMessage());
            return;
        }
        SucDialog<ButtonType> dialog = SucDialog.result(text("plugin.graph.model.title", "Modell: ", "Model: ") + model.path("name").asText(), null, SucDialog.Size.L);
        VBox body = new VBox(10);
        body.setPadding(new Insets(4, 0, 4, 0));

        JsonNode period = model.path("period");
        String periodText = period.path("from").asText("") + " – " + period.path("to").asText("");
        if ("RELATIVE".equals(period.path("mode").asText())) {
            String unitKey = period.hasNonNull("months") ? "months" : period.hasNonNull("weeks") ? "weeks" : "days";
            periodText = text("plugin.graph.model.last", "letzte ", "last ") + period.path(unitKey).asInt() + " "
                    + text("plugin.graph.model." + unitKey, "months".equals(unitKey) ? "Monate" : "weeks".equals(unitKey) ? "Wochen" : "Tage", unitKey) + " (" + periodText + ")";
        }
        Label facts = new Label(quality(model) + " · " + text("plugin.graph.model.periodlabel", "Modellzeitraum", "Model period") + ": " + periodText
                + "\n" + text("plugin.graph.model.fitted", "berechnet am ", "fitted on ") + model.path("fittedAt").asText("") + " · " + model.path("fittedBy").asText(""));
        facts.setWrapText(true);
        body.getChildren().add(facts);

        boolean changed = model.path("changed").asBoolean(false);
        JsonNode current = model.path("current");
        boolean moves = "RELATIVE".equals(period.path("mode").asText()) && current.isObject()
                && (!current.path("from").asText().equals(period.path("from").asText()) || !current.path("to").asText().equals(period.path("to").asText()));
        if (changed) {
            Label note = new Label(text("plugin.graph.model.changed", "Die Daten im Modellzeitraum haben sich seit der Berechnung geändert.", "Data in the model period changed since the fit."));
            note.setStyle("-fx-background-color: #fff8d6; -fx-border-color: #e6c200; -fx-padding: 6 8;");
            note.setWrapText(true);
            body.getChildren().add(note);
        }
        if (moves) {
            body.getChildren().add(new Label(text("plugin.graph.model.moves", "„Neu berechnen“ verwendet den Zeitraum ", "“Recalculate” uses the period ")
                    + current.path("from").asText() + " – " + current.path("to").asText() + "."));
        }
        if (model.path("canWrite").asBoolean(false) && (changed || moves)) {
            Button refit = new Button(text("plugin.graph.model.refit", "Neu berechnen", "Recalculate"));
            refit.getStyleClass().add("primary");
            refit.setOnAction(e -> {
                ObjectNode request = JsonNodeFactory.instance.objectNode();
                request.put("version", model.path("version").asText(null));
                try {
                    JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer("web/regression-models/" + calc + "/refit?lang=" + lang(), request);
                    if (answer.code == 200) {
                        Notify.success(text("plugin.graph.model.refitted", "Das Modell wurde neu berechnet. Die Reihen „Erwartungswert“ und „Abweichung“ werden im nächsten Lauf neu gefüllt.",
                                "The model was recalculated. The rows “Expected” and “Deviation” are filled again in the next run."));
                        dialog.close();
                        if (refitted != null) refitted.accept(answer.body);
                    } else if (answer.code == 409) {
                        Notify.error(text("plugin.graph.model.conflict", "Das Modell wurde inzwischen geändert. Bitte die Details erneut öffnen.", "The model was changed meanwhile. Please open the details again."));
                        dialog.close();
                    } else {
                        Notify.error(errorText(answer));
                    }
                } catch (JEVisException ex) {
                    Notify.error(ex.getMessage());
                }
            });
            body.getChildren().add(refit);
        }

        ChartDataRow measured = null, expected = null;
        for (ChartDataRow row : chartRows) {
            if (row.getObject() == null) continue;
            long id = row.getObject().getID();
            if (contains(model.path("targetRows"), id)) measured = row;
            if ("EXPECTED".equals(model.path("outputRows").path(String.valueOf(id)).asText())) expected = row;
        }
        if (measured == null || expected == null) {
            Label missing = new Label(text("plugin.graph.model.needsrows", "Für CUSUM und Monatstabelle die gemessene Reihe und die Reihe „Erwartungswert“ in dieses Diagramm aufnehmen.",
                    "For CUSUM and the monthly table, add the measured row and the “Expected” row to this chart."));
            missing.setWrapText(true);
            body.getChildren().add(missing);
        } else {
            Map<Long, Double> m = values(measured), x = values(expected);
            DateTimeZone zone = DateTimeZone.forID(model.path("zone").asText(DateTimeZone.getDefault().getID()));
            body.getChildren().addAll(cusumChart(RegressionModels.cusum(m, x)), monthlyTable(RegressionModels.monthlyTable(m, x, zone), measured.getUnit() != null ? measured.getUnit().getLabel() : ""));
            Label hint = new Label(text("plugin.graph.model.cusumhint", "Abweichung = gemessen − erwartet. CUSUM ist die laufende Summe der Abweichungen ab Beginn des angezeigten Zeitraums; ein fallender Verlauf zeigt Einsparungen.",
                    "Deviation = measured − expected. CUSUM is the running sum of the deviations from the start of the shown period; a falling curve shows savings."));
            hint.setWrapText(true);
            body.getChildren().add(hint);
        }
        dialog.setBody(body);
        dialog.open();
    }

    private static Map<Long, Double> values(ChartDataRow row) {
        Map<Long, Double> map = new TreeMap<>();
        try {
            for (JEVisSample sample : row.getSamples()) {
                try {
                    map.put(sample.getTimestamp().getMillis(), sample.getValueAsDouble());
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            logger.warn("Could not read the samples of {}", row.getName(), e);
        }
        return map;
    }

    private static LineChart<Number, Number> cusumChart(SortedMap<Long, Double> cusum) {
        NumberAxis x = new NumberAxis();
        x.setForceZeroInRange(false);
        x.setTickLabelsVisible(false);
        x.setTickMarkVisible(false);
        NumberAxis y = new NumberAxis();
        y.setForceZeroInRange(false);
        LineChart<Number, Number> chart = new LineChart<>(x, y);
        chart.setCreateSymbols(false);
        chart.setAnimated(false);
        chart.setLegendVisible(false);
        chart.setTitle("CUSUM");
        chart.setPrefHeight(220);
        javafx.scene.chart.XYChart.Series<Number, Number> series = new javafx.scene.chart.XYChart.Series<>();
        cusum.forEach((ts, v) -> series.getData().add(new javafx.scene.chart.XYChart.Data<>(ts, v)));
        chart.getData().add(series);
        return chart;
    }

    private static TableView<RegressionModels.MonthRow> monthlyTable(List<RegressionModels.MonthRow> rows, String unit) {
        NumberFormat nf = NumberFormat.getNumberInstance(I18n.getInstance().getLocale());
        nf.setMinimumFractionDigits(1);
        nf.setMaximumFractionDigits(1);
        String u = unit == null || unit.isEmpty() ? "" : " " + unit;
        TableView<RegressionModels.MonthRow> table = new TableView<>();
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getColumns().add(column(text("plugin.graph.model.month", "Monat", "Month"), r -> r.month));
        table.getColumns().add(column(text("plugin.graph.model.measured", "Gemessen", "Measured"), r -> nf.format(r.measured) + u));
        table.getColumns().add(column(text("plugin.graph.model.expected", "Erwartet", "Expected"), r -> nf.format(r.expected) + u));
        table.getColumns().add(column("Δ", r -> nf.format(r.delta) + u));
        table.getColumns().add(column("Δ %", r -> r.deltaPercent == null ? "–" : nf.format(r.deltaPercent * 100) + " %"));
        table.getColumns().add(column("CUSUM", r -> nf.format(r.cusum) + u));
        table.getItems().setAll(rows);
        table.setPrefHeight(Math.min(420, 32 + 28 * Math.max(1, rows.size())));
        return table;
    }

    private static TableColumn<RegressionModels.MonthRow, String> column(String title, java.util.function.Function<RegressionModels.MonthRow, String> value) {
        TableColumn<RegressionModels.MonthRow, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setSortable(false);
        return column;
    }

    /** loads the models of the rows in the background and calls back on the FX thread */
    public static void loadModels(JEVisDataSource ds, Collection<Long> rowIds, Consumer<List<JsonNode>> done) {
        Thread thread = new Thread(() -> {
            List<JsonNode> models = modelsFor(ds, rowIds);
            Platform.runLater(() -> done.accept(models));
        }, "regression-models");
        thread.setDaemon(true);
        thread.start();
    }
}
