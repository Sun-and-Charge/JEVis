/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.action.ui.tab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Pos;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.TreeSelectionDialog;
import org.jevis.jeconfig.application.ui.FormLayout;
import org.jevis.jeconfig.dialog.Response;
import org.jevis.jeconfig.dialog.WebApi;
import org.jevis.jeconfig.plugin.action.data.ActionData;
import org.joda.time.DateTime;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.StringJoiner;

import static org.jevis.jeconfig.dialog.WebApi.text;

/**
 * R19 section "Einsparung (gemessen)" of the action details (docs R19 3.3): baseline (regression model of the site or
 * a normalised row), start, baseline months, note at the done date; the measured saving per month with the cumulative
 * saving (CUSUM) from {@code GET web/actions/items/{id}/savings}. The baseline is saved at once by the web service
 * ({@code PUT web/actions/items/{id}} with the field {@code Baseline}), which checks it and writes the Data Note; the
 * hand-entered consumption above stays the planned saving.
 */
public class SavingsSection {
    private static final Logger logger = LogManager.getLogger(SavingsSection.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM/yyyy");

    private final ActionData data;
    private final JEVisDataSourceWS ws;
    private final RadioButton modeModel = new RadioButton(text("plugin.action.savings.model", "Regressionsmodell (Erwartungswert)", "Regression model (expected value)"));
    private final RadioButton modeRow = new RadioButton(text("plugin.action.savings.row", "Normierte Verbrauchsreihe", "Normalised consumption row"));
    private final ComboBox<JsonNode> model = new ComboBox<>();
    private final Label row = new Label();
    private final Button pickRow = new Button(text("plugin.action.savings.pickrow", "Reihe wählen …", "Choose row …"));
    private Long rowId;
    private final Label measured = new Label();
    private final Button pickMeasured = new Button(text("plugin.action.savings.pickrow", "Reihe wählen …", "Choose row …"));
    private final Button clearMeasured = new Button(text("plugin.action.savings.clear", "Zielgröße des Modells", "Target of the model"));
    private Long measuredId;
    private final DatePicker from = new DatePicker();
    private final Spinner<Integer> baselineMonths = new Spinner<>(1, 36, 12);
    private final CheckBox writeNote = new CheckBox(text("plugin.action.savings.note", "Notiz am Umsetzungsdatum auf der gemessenen Reihe setzen", "Set a note at the done date on the measured row"));
    private final Button apply = new Button(text("plugin.action.savings.apply", "Basislinie übernehmen", "Apply baseline"));
    private final Button remove = new Button(text("plugin.action.savings.remove", "Basislinie entfernen", "Remove baseline"));
    private final Label message = new Label();
    private final Label summary = new Label();
    private final TableView<JsonNode> table = new TableView<>();
    private final LineChart<String, Number> chart = new LineChart<>(new CategoryAxis(), new NumberAxis());

    public SavingsSection(ActionData data) {
        this.data = data;
        this.ws = data.getObject() != null ? WebApi.ws(WebApi.ds(data.getObject())) : null;
        ToggleGroup mode = new ToggleGroup();
        modeModel.setToggleGroup(mode);
        modeRow.setToggleGroup(mode);
        modeModel.setSelected(true);
        model.setMaxWidth(Double.MAX_VALUE);
        model.setConverter(new StringConverter<JsonNode>() {
            @Override
            public String toString(JsonNode m) {
                if (m == null) return "";
                String q = m.hasNonNull("rSquared") ? " · R² " + WebApi.number(m.get("rSquared"), 2) : "";
                return m.path("name").asText("#" + m.path("calc").asText()) + q;
            }

            @Override
            public JsonNode fromString(String s) {
                return null;
            }
        });
        model.setPlaceholder(new Label(text("plugin.action.savings.nomodels", "Keine Regressionsmodelle am Standort (Analysen → „Als Modell speichern …“)",
                "No regression models at the site (analyses → “Save as model …”)")));
        row.setText(text("plugin.action.savings.norow", "Keine Reihe gewählt", "No row chosen"));
        measured.setText(text("plugin.action.savings.target", "Zielgröße des Modells", "Target of the model"));
        pickRow.setOnAction(e -> pickRow(true));
        pickMeasured.setOnAction(e -> pickRow(false));
        clearMeasured.setOnAction(e -> {
            measuredId = null;
            measured.setText(text("plugin.action.savings.target", "Zielgröße des Modells", "Target of the model"));
        });
        from.setPromptText(text("plugin.action.savings.donedate", "Umsetzungsdatum", "Done date"));
        baselineMonths.setEditable(true);
        baselineMonths.setPrefWidth(90);
        message.setWrapText(true);
        summary.setWrapText(true);
        apply.getStyleClass().add("primary");
        apply.setOnAction(e -> save(false));
        remove.setOnAction(e -> save(true));
        buildTable();
        chart.setAnimated(false);
        chart.setCreateSymbols(true);
        chart.setPrefHeight(260);
        chart.setVisible(false);
        chart.setManaged(false);
        mode.selectedToggleProperty().addListener(o -> updateMode());
        fillFromData();
        updateMode();
        if (ws == null) {
            apply.setDisable(true);
            remove.setDisable(true);
            message.setText(text("plugin.action.savings.nows", "Die gemessene Einsparung braucht die Verbindung zum Webservice.", "The measured saving needs the connection to the web service."));
        } else {
            loadAsync();
        }
    }

    /** adds the section to the form of the details tab */
    public void addTo(FormLayout form) {
        VBox modeBox = new VBox(6, modeModel, modeRow);
        form.section(text("plugin.action.savings.section", "Einsparung (gemessen)", "Saving (measured)"))
                .addWide(text("plugin.action.savings.baseline", "Basislinie", "Baseline"), modeBox)
                .addWide(text("plugin.action.savings.modelpick", "Modell", "Model"), model)
                .addWide(text("plugin.action.savings.rowpick", "Normierte Reihe", "Normalised row"), hbox(row, pickRow))
                .addWide(text("plugin.action.savings.measured", "Gemessene Reihe (optional, sonst die Zielgröße des Modells)", "Measured row (optional, else the model's target)"), hbox(measured, pickMeasured, clearMeasured))
                .add(text("plugin.action.savings.from", "Einsparung ab (leer = Umsetzungsdatum)", "Saving from (empty = done date)"), from)
                .add(text("plugin.action.savings.months", "Basismonate (normierte Reihe)", "Baseline months (normalised row)"), baselineMonths)
                .addWide("", writeNote)
                .addWide("", hbox(apply, remove))
                .addWide(text("plugin.action.savings.result", "Ergebnis", "Result"), new VBox(8, message, summary, chart, table));
    }

    private static HBox hbox(javafx.scene.Node... nodes) {
        HBox box = new HBox(8, nodes);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    private void updateMode() {
        boolean m = modeModel.isSelected();
        model.setDisable(!m);
        pickMeasured.setDisable(!m);
        clearMeasured.setDisable(!m);
        pickRow.setDisable(m);
        baselineMonths.setDisable(m);
    }

    private JsonNode stored() {
        try {
            return data.getBaseline() == null || data.getBaseline().isJsonNull() ? null : MAPPER.readTree(data.getBaseline().toString());
        } catch (Exception e) {
            return null;
        }
    }

    private void fillFromData() {
        JsonNode b = stored();
        if (b == null) return;
        if ("ROW".equals(b.path("mode").asText())) modeRow.setSelected(true);
        if (b.path("row").isNumber()) {
            rowId = b.get("row").asLong();
            row.setText(objectName(rowId));
        }
        if (b.path("measured").isNumber()) {
            measuredId = b.get("measured").asLong();
            measured.setText(objectName(measuredId));
        }
        if (b.hasNonNull("from")) {
            try {
                from.setValue(LocalDate.parse(b.get("from").asText()));
            } catch (Exception e) {
                /* not a date */
            }
        }
        if (b.path("baselineMonths").isInt()) baselineMonths.getValueFactory().setValue(b.get("baselineMonths").asInt());
    }

    private String objectName(long id) {
        try {
            JEVisObject o = WebApi.ds(data.getObject()).getObject(id);
            if (o == null) return "#" + id;
            if ("Clean Data".equals(o.getJEVisClassName()) && !o.getParents().isEmpty()) return o.getParents().get(0).getName() + " / " + o.getName();
            return o.getName();
        } catch (Exception e) {
            return "#" + id;
        }
    }

    private void pickRow(boolean baselineRow) {
        try {
            List<JEVisClass> classes = new ArrayList<>();
            for (String c : Arrays.asList("Data", "Clean Data")) {
                JEVisClass jc = WebApi.ds(data.getObject()).getJEVisClass(c);
                if (jc != null) classes.add(jc);
            }
            TreeSelectionDialog selection = new TreeSelectionDialog(WebApi.ds(data.getObject()), classes, SelectionMode.SINGLE);
            selection.showAndWait();
            if (selection.getResponse() == Response.OK && !selection.getUserSelection().isEmpty()) {
                JEVisObject o = selection.getUserSelection().get(0).getSelectedObject();
                if (o == null) return;
                if (baselineRow) {
                    rowId = o.getID();
                    row.setText(objectName(rowId));
                } else {
                    measuredId = o.getID();
                    measured.setText(objectName(measuredId));
                }
            }
        } catch (Exception e) {
            logger.error("Could not choose the row", e);
        }
    }

    // ---------------------------------------------------------------- loading

    private void loadAsync() {
        Long actionId = data.getObject().getID();
        JEVisObject site = WebApi.site(data.getObject());
        Thread thread = new Thread(() -> {
            List<JsonNode> models = new ArrayList<>();
            if (site != null) {
                try {
                    ws.getJson("web/regression-models?site=" + site.getID() + "&lang=" + WebApi.lang()).path("models").forEach(models::add);
                } catch (JEVisException e) {
                    logger.debug("No regression models for {}: {}", site.getID(), e.getMessage());
                }
            }
            JsonNode savings = null;
            String error = null;
            try {
                savings = ws.getJson("web/actions/items/" + actionId + "/savings?lang=" + WebApi.lang());
            } catch (JEVisException e) {
                error = e.getMessage();
            }
            JsonNode result = savings;
            String failure = error;
            Platform.runLater(() -> {
                JsonNode b = stored();
                Long storedModel = b != null && b.path("model").isNumber() ? b.get("model").asLong() : null;
                model.getItems().setAll(models);
                for (JsonNode m : models) if (storedModel != null && m.path("calc").asLong() == storedModel) model.setValue(m);
                if (storedModel != null && model.getValue() == null) {
                    ObjectNode unknown = JsonNodeFactory.instance.objectNode().put("calc", storedModel).put("name", objectName(storedModel));
                    model.getItems().add(unknown);
                    model.setValue(unknown);
                }
                if (result != null) show(result);
                else message.setText(failure);
            });
        }, "action-savings");
        thread.setDaemon(true);
        thread.start();
    }

    private void reloadSavings() {
        try {
            show(ws.getJson("web/actions/items/" + data.getObject().getID() + "/savings?lang=" + WebApi.lang()));
        } catch (JEVisException e) {
            message.setText(e.getMessage());
        }
    }

    // ---------------------------------------------------------------- saving

    /** the field "Baseline" of the PUT, null with a message if incomplete */
    private ObjectNode field() {
        ObjectNode b = JsonNodeFactory.instance.objectNode();
        if (modeModel.isSelected()) {
            if (model.getValue() == null) {
                message.setText(text("plugin.action.savings.problem.model", "Bitte ein Regressionsmodell wählen.", "Please choose a regression model."));
                return null;
            }
            b.put("mode", "MODEL");
            b.put("model", model.getValue().path("calc").asLong());
            if (measuredId != null) b.put("measured", measuredId);
        } else {
            if (rowId == null) {
                message.setText(text("plugin.action.savings.problem.row", "Bitte eine normierte Reihe wählen.", "Please choose a normalised row."));
                return null;
            }
            b.put("mode", "ROW");
            b.put("row", rowId);
        }
        if (from.getValue() != null) b.put("from", from.getValue().toString());
        else b.putNull("from");
        b.put("baselineMonths", baselineMonths.getValue());
        b.put("writeNote", writeNote.isSelected());
        return b;
    }

    /** the version of the action for the web service: the time of the latest sample of "Data" */
    private String version() throws JEVisException {
        JEVisAttribute attribute = data.getObject().getAttribute("Data");
        if (attribute == null) return null;
        WebApi.ds(data.getObject()).reloadAttribute(attribute);
        JEVisSample latest = attribute.getLatestSample();
        DateTime ts = latest != null ? latest.getTimestamp() : null;
        return ts != null ? ts.toString() : null;
    }

    private void save(boolean removeBaseline) {
        message.setText("");
        if (data.getObject() == null || data.getObject().getID() == null) return;
        ObjectNode field = removeBaseline ? null : field();
        if (!removeBaseline && field == null) return;
        try {
            String version = version();
            if (version == null) {
                message.setText(text("plugin.action.savings.problem.save", "Bitte die Maßnahme zuerst speichern.", "Please save the action first."));
                return;
            }
            ObjectNode body = JsonNodeFactory.instance.objectNode();
            body.put("version", version);
            ObjectNode fields = body.putObject("fields");
            if (field == null) fields.putNull("Baseline");
            else fields.set("Baseline", field);
            String resource = "web/actions/items/" + data.getObject().getID() + "?lang=" + WebApi.lang();
            JEVisDataSourceWS.JsonAnswer answer = ws.putJsonAnswer(resource, body);
            if (answer.code == 409 && answer.body.hasNonNull("version")) {
                /* only the baseline is sent, the server keeps the other fields: retry with the current version */
                body.put("version", answer.body.get("version").asText());
                answer = ws.putJsonAnswer(resource, body);
            }
            if (answer.code != 200) {
                message.setText(WebApi.errorText(answer));
                return;
            }
            JsonNode storedBaseline = answer.body.get("baseline");
            data.setBaselineSaved(storedBaseline == null || storedBaseline.isNull() ? null
                    : com.google.gson.JsonParser.parseString(storedBaseline.toString()));
            WebApi.ds(data.getObject()).reloadAttribute(data.getObject().getAttribute("Data"));
            writeNote.setSelected(false);
            if (removeBaseline) {
                rowId = null;
                measuredId = null;
                model.setValue(null);
                from.setValue(null);
                row.setText(text("plugin.action.savings.norow", "Keine Reihe gewählt", "No row chosen"));
                measured.setText(text("plugin.action.savings.target", "Zielgröße des Modells", "Target of the model"));
            }
            reloadSavings();
        } catch (JEVisException e) {
            message.setText(e.getMessage());
        }
    }

    // ---------------------------------------------------------------- result

    private void buildTable() {
        table.getColumns().setAll(Arrays.asList(
                column(text("plugin.action.savings.col.month", "Monat", "Month"), 90, n -> month(n.path("month").asText(""))),
                column(text("plugin.action.savings.col.expected", "Erwartet", "Expected"), 100, n -> WebApi.number(n.get("expected"), 1)),
                column(text("plugin.action.savings.col.measured", "Gemessen", "Measured"), 100, n -> WebApi.number(n.get("measured"), 1)),
                column(text("plugin.action.savings.col.saving", "Einsparung", "Saving"), 100, n -> WebApi.number(n.get("saving"), 1)),
                column(text("plugin.action.savings.col.pct", "%", "%"), 60, n -> WebApi.number(n.get("savingPct"), 1)),
                column(text("plugin.action.savings.col.cumulative", "Kumuliert", "Cumulative"), 100, n -> WebApi.number(n.get("cumulative"), 1)),
                column(text("plugin.action.savings.col.status", "Hinweis", "Note"), 120, n -> monthStatus(n.path("status").asText("")))));
        table.setPrefHeight(260);
        table.setPlaceholder(new Label(text("plugin.action.savings.nomonths", "Noch keine Monate", "No months yet")));
    }

    private static TableColumn<JsonNode, String> column(String title, double width, java.util.function.Function<JsonNode, String> value) {
        TableColumn<JsonNode, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        c.setPrefWidth(width);
        c.setSortable(false);
        return c;
    }

    private static String month(String yearMonth) {
        try {
            return YearMonth.parse(yearMonth).format(MONTH);
        } catch (Exception e) {
            return yearMonth;
        }
    }

    private static String monthStatus(String status) {
        switch (status) {
            case "RUNNING":
                return text("plugin.action.savings.running", "läuft noch", "running");
            case "NO_DATA":
                return text("plugin.action.savings.nodata", "keine Werte", "no values");
            default:
                return "";
        }
    }

    private static String date(String iso) {
        try {
            return LocalDate.parse(iso).format(DATE);
        } catch (Exception e) {
            return iso;
        }
    }

    /** shows a savings answer */
    void show(JsonNode s) {
        String unit = s.path("unit").asText("");
        String status = s.path("status").asText("");
        StringJoiner msg = new StringJoiner("\n");
        switch (status) {
            case "NO_BASELINE":
                msg.add(s.hasNonNull("mode")
                        ? text("plugin.action.savings.st.nobaseline", "Keine Basislinie berechenbar (Startdatum oder Werte vor dem Start fehlen).", "No baseline can be computed (start date or values before the start missing).")
                        : text("plugin.action.savings.st.none", "Noch keine Basislinie: Modell oder Reihe wählen und „Basislinie übernehmen“.", "No baseline yet: choose a model or row and “Apply baseline”."));
                break;
            case "NOT_STARTED":
                msg.add(s.path("forecastOnly").asBoolean(false)
                        ? text("plugin.action.savings.st.forecast", "Die Maßnahme ist noch nicht umgesetzt (kein Umsetzungsdatum); die Einsparung beginnt mit dem Umsetzungsdatum.", "The action is not done yet (no done date); the saving starts with the done date.")
                        : text("plugin.action.savings.st.notstarted", "Die Einsparung beginnt erst am ", "The saving starts only on ") + date(s.path("from").asText("")) + ".");
                break;
            case "NO_DATA":
                msg.add(text("plugin.action.savings.st.nodata", "Seit dem Start gibt es noch keine Werte.", "There are no values since the start yet."));
                break;
            default:
                break;
        }
        for (JsonNode w : s.path("warnings")) {
            if ("MODEL_OUTSIDE".equals(w.asText())) {
                msg.add(text("plugin.action.savings.st.outside", "Achtung: Der Modellzeitraum überschneidet sich mit dem Einsparzeitraum. Das Modell soll die Zeit vor der Maßnahme beschreiben.",
                        "Warning: the model period overlaps the saving period. The model should describe the time before the action."));
            } else {
                msg.add(w.asText());
            }
        }
        message.setText(msg.toString());
        message.setStyle(s.path("warnings").size() > 0 || "NO_BASELINE".equals(status) && s.hasNonNull("mode") ? "-fx-text-fill: -suc-warning;" : "");

        StringJoiner sum = new StringJoiner("\n");
        JsonNode total = s.get("total");
        if (total != null && total.hasNonNull("saving")) {
            sum.add(text("plugin.action.savings.total", "Gemessene Einsparung seit ", "Measured saving since ") + date(s.path("from").asText("")) + ": "
                    + WebApi.number(total.get("saving"), 1) + " " + unit
                    + (total.hasNonNull("savingPct") ? " (" + WebApi.number(total.get("savingPct"), 1) + " %)" : "")
                    + (total.hasNonNull("perYear") ? text("plugin.action.savings.peryear", ", hochgerechnet ", ", extrapolated ") + WebApi.number(total.get("perYear"), 0) + " " + unit
                    + text("plugin.action.savings.peryear2", "/Jahr", "/year") : ""));
        }
        JsonNode planned = s.path("planned");
        if (planned.hasNonNull("diff")) {
            String plannedUnit = data.consumptionProperty().get() != null ? data.consumptionProperty().get().unitProperty().get() : null;
            // the hand-entered consumption is kWh/a unless the action says otherwise
            if (plannedUnit == null || plannedUnit.trim().isEmpty()) plannedUnit = "kWh";
            plannedUnit = plannedUnit.trim();
            boolean comparable = unit.isEmpty() || unit.trim().equalsIgnoreCase(plannedUnit);
            sum.add(text("plugin.action.savings.planned", "Geplante Einsparung (Verbrauch oben): ", "Planned saving (consumption above): ")
                    + WebApi.number(planned.get("diff"), 1) + " " + plannedUnit + "/a"
                    + (comparable ? "" : " (" + text("plugin.action.savings.notcomparable", "nicht direkt vergleichbar: ", "not directly comparable: ")
                    + plannedUnit + "/a " + text("plugin.action.savings.versus", "gegenüber", "vs.") + " " + unit + ")"));
        }
        JsonNode m = s.get("model");
        if (m != null && m.isObject()) {
            sum.add(text("plugin.action.savings.modelinfo", "Modell: ", "Model: ") + m.path("name").asText("")
                    + (m.hasNonNull("rSquared") ? " · R² " + WebApi.number(m.get("rSquared"), 2) : "")
                    + (m.hasNonNull("cvRmse") ? " · CV(RMSE) " + WebApi.number(JsonNodeFactory.instance.numberNode(m.get("cvRmse").asDouble() * 100), 1) + " %" : "")
                    + (m.path("period").hasNonNull("from") ? " · " + text("plugin.action.savings.modelperiod", "Modellzeitraum ", "model period ")
                    + date(m.path("period").path("from").asText()) + " – " + date(m.path("period").path("to").asText()) : ""));
        }
        if (s.hasNonNull("baseline") && s.get("baseline").isNumber()) {
            sum.add(text("plugin.action.savings.baselinevalue", "Basislinie (Mittel je Monat): ", "Baseline (mean per month): ") + WebApi.number(s.get("baseline"), 1) + " " + unit);
        }
        if (s.hasNonNull("note")) sum.add(text("plugin.action.savings.noteset", "Notiz am Startdatum gesetzt.", "Note set at the start date."));
        summary.setText(sum.toString());

        List<JsonNode> months = new ArrayList<>();
        s.path("months").forEach(months::add);
        table.getItems().setAll(months);
        showChart(months, unit);
    }

    private void showChart(List<JsonNode> months, String unit) {
        chart.getData().clear();
        boolean any = !months.isEmpty();
        chart.setVisible(any);
        chart.setManaged(any);
        if (!any) return;
        XYChart.Series<String, Number> expected = new XYChart.Series<>();
        expected.setName(text("plugin.action.savings.col.expected", "Erwartet", "Expected"));
        XYChart.Series<String, Number> measuredSeries = new XYChart.Series<>();
        measuredSeries.setName(text("plugin.action.savings.col.measured", "Gemessen", "Measured"));
        XYChart.Series<String, Number> cumulative = new XYChart.Series<>();
        cumulative.setName(text("plugin.action.savings.col.cumulative", "Kumuliert", "Cumulative"));
        for (JsonNode n : months) {
            String label = month(n.path("month").asText(""));
            if (n.path("expected").isNumber()) expected.getData().add(new XYChart.Data<>(label, n.get("expected").asDouble()));
            if (n.path("measured").isNumber()) measuredSeries.getData().add(new XYChart.Data<>(label, n.get("measured").asDouble()));
            if (n.path("cumulative").isNumber()) cumulative.getData().add(new XYChart.Data<>(label, n.get("cumulative").asDouble()));
        }
        chart.getYAxis().setLabel(unit);
        chart.getData().addAll(Arrays.asList(expected, measuredSeries, cumulative));
    }
}
