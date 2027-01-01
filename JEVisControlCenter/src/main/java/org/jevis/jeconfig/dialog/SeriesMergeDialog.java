/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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
package org.jevis.jeconfig.dialog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.TreeSelectionDialog;
import org.jevis.jeconfig.application.ui.Confirm;
import org.jevis.jeconfig.application.ui.Notify;
import org.jevis.jeconfig.application.ui.SucDialog;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.*;

import static org.jevis.jeconfig.dialog.WebApi.text;

/**
 * R07 merged series in the Control Center (docs/CANONICAL-SERIES.md section 8): sources in priority order with
 * validity and factor, target period and unit, preview with the share per source, and for a stored series its
 * "Herkunft" (share per source and month or year, CSV/Excel export). Stored by the web service ({@code /web/merges});
 * JEDataProcessor computes the output row.
 */
public final class SeriesMergeDialog {
    public static final String CLASS_MERGE = "Series Merge";
    private static final Logger logger = LogManager.getLogger(SeriesMergeDialog.class);
    private static final List<String> PERIODS = Arrays.asList("PT15M", "PT1H", "P1D", "P1M");
    private static final List<String> UNITS = Arrays.asList("kWh", "MWh", "Wh", "m³", "l");

    private final JEVisDataSource ds;
    private final JEVisDataSourceWS ws;
    private final JsonNode existing;
    private final Long mergeId;
    private final Long parent;

    private final TextField name = new TextField();
    private final VBox sourceBox = new VBox(6);
    private final List<SourceRow> sources = new ArrayList<>();
    private final ComboBox<String> period = new ComboBox<>();
    private final ComboBox<String> unit = new ComboBox<>();
    private final DatePicker start = new DatePicker();
    private final TextField waitHours = new TextField("48");
    private final CheckBox takeOver = new CheckBox();
    private final CheckBox enabled = new CheckBox();
    private final TableView<JsonNode> shareTable = new TableView<>();
    private final Label summary = new Label();
    private final Label error = new Label();
    private SucDialog<ButtonType> dialog;

    /** one source line of the editor */
    final class SourceRow {
        final TextField key = new TextField();
        final TextField label = new TextField();
        final String type;
        Long row;
        Long directory;
        final TextField meterPoint = new TextField();
        final Label target = new Label();
        final DatePicker from = new DatePicker();
        final DatePicker until = new DatePicker();
        final TextField factor = new TextField();
        final HBox box;

        SourceRow(String type) {
            this.type = type;
            key.setPrefColumnCount(7);
            label.setPromptText(text("plugin.merge.label", "Bezeichnung", "Label"));
            label.setPrefColumnCount(12);
            meterPoint.setPromptText(text("plugin.merge.meterpoint", "Zählpunkt", "Meter point"));
            meterPoint.setPrefColumnCount(14);
            from.setPromptText(text("plugin.merge.from", "gültig ab", "valid from"));
            until.setPromptText(text("plugin.merge.until", "gültig bis", "valid until"));
            from.setPrefWidth(130);
            until.setPrefWidth(130);
            factor.setPromptText(text("plugin.merge.factor", "Faktor", "Factor"));
            factor.setPrefColumnCount(5);
            Button up = new Button("↑");
            Button down = new Button("↓");
            Button remove = new Button("×");
            up.setOnAction(e -> move(this, -1));
            down.setOnAction(e -> move(this, 1));
            remove.setOnAction(e -> {
                sources.remove(this);
                redrawSources();
            });
            up.setTooltip(new Tooltip(text("plugin.merge.up", "Höherer Rang", "Higher priority")));
            down.setTooltip(new Tooltip(text("plugin.merge.down", "Niedrigerer Rang", "Lower priority")));
            remove.setTooltip(new Tooltip(text("plugin.merge.remove", "Quelle entfernen", "Remove source")));
            /* line 1: key, label, source, order buttons; line 2: meter point (invoices), validity, factor */
            HBox first = new HBox(6, key, label, target, up, down, remove);
            first.setAlignment(Pos.CENTER_LEFT);
            HBox.setHgrow(target, Priority.ALWAYS);
            target.setMaxWidth(Double.MAX_VALUE);
            HBox second = "INVOICE".equals(type) ? new HBox(6, meterPoint, from, until, factor) : new HBox(6, from, until, factor);
            second.setAlignment(Pos.CENTER_LEFT);
            second.setPadding(new Insets(0, 0, 0, 16));
            VBox lines = new VBox(4, first, second);
            lines.setPadding(new Insets(6));
            lines.setStyle("-fx-border-color: -suc-border; -fx-border-radius: 4;");
            box = new HBox(lines);
            HBox.setHgrow(lines, Priority.ALWAYS);
            javafx.beans.InvalidationListener changed = o -> dirty();
            for (TextField f : Arrays.asList(key, label, meterPoint, factor)) f.textProperty().addListener(changed);
            from.valueProperty().addListener(changed);
            until.valueProperty().addListener(changed);
        }
    }

    private SeriesMergeDialog(JEVisDataSource ds, JsonNode existing, Long mergeId, Long parent) {
        this.ds = ds;
        this.ws = WebApi.ws(ds);
        this.existing = existing;
        this.mergeId = mergeId;
        this.parent = parent;
    }

    /** whether a merged series can be created below the tree object (meter or data folder) */
    public static boolean canHold(JEVisObject object) {
        try {
            String c = object.getJEVisClassName();
            return c.endsWith("Measurement Instrument") || "Data Directory".equals(c);
        } catch (Exception e) {
            return false;
        }
    }

    public static void create(JEVisObject place) {
        if (WebApi.ws(WebApi.ds(place)) == null) {
            Notify.error(text("plugin.merge.nows", "Zusammengeführte Reihen brauchen die Verbindung zum Webservice.", "Merged series need the connection to the web service."));
            return;
        }
        new SeriesMergeDialog(WebApi.ds(place), null, null, place.getID()).open();
    }

    public static void edit(JEVisObject merge) {
        JEVisDataSourceWS ws = WebApi.ws(WebApi.ds(merge));
        if (ws == null) {
            Notify.error(text("plugin.merge.nows", "Zusammengeführte Reihen brauchen die Verbindung zum Webservice.", "Merged series need the connection to the web service."));
            return;
        }
        try {
            JsonNode read = ws.getJson("web/merges/" + merge.getID() + "?lang=" + WebApi.lang());
            new SeriesMergeDialog(WebApi.ds(merge), read, merge.getID(), null).open();
        } catch (JEVisException e) {
            Notify.error(text("plugin.merge.readerror", "Die Reihe kann nicht gelesen werden: ", "The series cannot be read: ") + e.getMessage());
        }
    }

    private void dirty() {
        if (dialog != null) dialog.dirtyProperty().set(true);
    }

    private void open() {
        boolean edit = existing != null;
        dialog = new SucDialog<>(edit ? text("plugin.merge.edittitle", "Zusammengeführte Reihe bearbeiten", "Edit merged series")
                : text("plugin.merge.title", "Zusammengeführte Reihe anlegen", "Create merged series"),
                text("plugin.merge.hint", "Führt die Verbrauchswerte mehrerer Quellen zu einer Reihe zusammen: je Zeitraum gilt die ranghöchste gültige Quelle mit Wert, Lücken füllt die nächste Quelle. Rechnungen füllen nur, wo keine feinere Quelle Werte hat. Jeder Wert merkt sich seine Herkunft.",
                        "Merges the consumption of several sources into one series: per period the highest valid source with a value wins, gaps are filled from the next source. Invoices only fill where no finer source has values. Every value keeps its origin."),
                SucDialog.Size.L);
        period.getItems().addAll(PERIODS);
        period.setConverter(converter(SeriesMergeDialog::periodText));
        unit.getItems().addAll(UNITS);
        unit.setEditable(true);
        error.setWrapText(true);
        error.setStyle("-fx-text-fill: -suc-error;");
        summary.setWrapText(true);
        takeOver.setText(text("plugin.merge.takeover", "Als Summenzähler übernehmen (die Quellen zählen dann nicht mehr zur Summe)", "Take over as the counted row (the sources no longer count to the total)"));
        enabled.setText(text("plugin.merge.enabled", "Aktiv (JEDataProcessor berechnet die Reihe)", "Enabled (JEDataProcessor computes the series)"));
        buildShareTable();

        Button addRow = new Button(text("plugin.merge.addrow", "Datenreihe hinzufügen …", "Add row …"));
        Button addInvoice = new Button(text("plugin.merge.addinvoice", "Rechnungen hinzufügen …", "Add invoices …"));
        addRow.setOnAction(e -> addRows());
        addInvoice.setOnAction(e -> addInvoices());
        Button preview = new Button(text("plugin.merge.preview", "Vorschau (letzte Tage)", "Preview (last days)"));
        preview.setOnAction(e -> preview());

        if (edit) {
            fill(existing);
        } else {
            period.setValue("PT15M");
            unit.setValue("kWh");
            takeOver.setSelected(true);
            enabled.setSelected(true);
        }
        redrawSources();

        VBox body = new VBox(12,
                labeled(text("plugin.merge.name", "Name", "Name"), name),
                labeled(text("plugin.merge.sources", "Quellen in Rangfolge (oben = höchster Rang)", "Sources in priority order (top = highest)"),
                        new VBox(6, sourceBox, new HBox(8, addRow, addInvoice))),
                new HBox(12, labeled(text("plugin.merge.period", "Zielperiode", "Target period"), period),
                        labeled(text("plugin.merge.unit", "Einheit", "Unit"), unit),
                        labeled(text("plugin.merge.start", "Beginn (optional)", "Start (optional)"), start),
                        labeled(text("plugin.merge.wait", "Wartezeit (h)", "Wait time (h)"), waitHours)),
                edit ? enabled : new VBox(6, takeOver, enabled),
                preview, summary, shareTable, error);
        if (edit) {
            Button origin = new Button(text("plugin.merge.origin", "Herkunft …", "Origin …"));
            origin.setOnAction(e -> showOrigin());
            body.getChildren().add(origin);
            if (existing.hasNonNull("status")) {
                Label status = new Label(text("plugin.merge.status", "Letzter Lauf: ", "Last run: ") + existing.get("status").asText());
                status.setWrapText(true);
                body.getChildren().add(1, status);
            }
        }
        body.setPadding(new Insets(4, 0, 4, 0));
        dialog.setBody(body);

        Button save = dialog.addPrimary(edit ? text("plugin.merge.save", "Speichern", "Save") : text("plugin.merge.create", "Reihe anlegen", "Create series"));
        if (edit && existing.path("canDelete").asBoolean(false)) {
            Button delete = dialog.addDestructive(new ButtonType(text("plugin.merge.delete", "Löschen", "Delete"), ButtonBar.ButtonData.LEFT));
            delete.addEventFilter(ActionEvent.ACTION, e -> {
                if (!delete()) e.consume();
            });
        }
        dialog.addCancel();
        if (edit && !existing.path("canWrite").asBoolean(true)) {
            save.setDisable(true);
            error.setText(text("plugin.merge.readonly", "Keine Schreibberechtigung.", "No write permission."));
        }
        save.addEventFilter(ActionEvent.ACTION, e -> {
            if (!save()) e.consume();
        });
        javafx.beans.InvalidationListener changed = o -> dirty();
        name.textProperty().addListener(changed);
        period.valueProperty().addListener(changed);
        unit.valueProperty().addListener(changed);
        start.valueProperty().addListener(changed);
        waitHours.textProperty().addListener(changed);
        enabled.selectedProperty().addListener(changed);
        dialog.dirtyProperty().set(false);
        dialog.open();
    }

    private void fill(JsonNode m) {
        name.setText(m.path("name").asText(""));
        period.setValue(m.path("period").asText("PT15M"));
        unit.setValue(m.path("unit").asText(""));
        if (m.hasNonNull("start")) start.setValue(LocalDate.parse(m.get("start").asText()));
        waitHours.setText(String.valueOf(m.path("waitHours").asInt(48)));
        enabled.setSelected(m.path("enabled").asBoolean(true));
        for (JsonNode s : m.path("sources")) {
            SourceRow r = new SourceRow(s.path("type").asText("ROW"));
            r.key.setText(s.path("key").asText(""));
            r.label.setText(s.hasNonNull("label") ? s.get("label").asText() : "");
            if ("INVOICE".equals(r.type)) {
                r.directory = s.path("directory").asLong();
                r.meterPoint.setText(s.path("meterPoint").asText(""));
            } else {
                r.row = s.path("row").asLong();
            }
            String t = s.hasNonNull("name") ? s.get("name").asText() : "#" + (r.row != null ? r.row : r.directory);
            if (s.path("missing").asBoolean(false)) t += text("plugin.merge.missing", " (fehlt)", " (missing)");
            r.target.setText(t);
            if (s.hasNonNull("from")) r.from.setValue(LocalDate.parse(s.get("from").asText()));
            if (s.hasNonNull("until")) r.until.setValue(LocalDate.parse(s.get("until").asText()));
            if (s.hasNonNull("factor")) r.factor.setText(s.get("factor").asText());
            sources.add(r);
        }
    }

    private void redrawSources() {
        sourceBox.getChildren().clear();
        if (sources.isEmpty()) {
            sourceBox.getChildren().add(new Label(text("plugin.merge.nosources", "Noch keine Quellen", "No sources yet")));
        }
        for (SourceRow r : sources) sourceBox.getChildren().add(r.box);
        dirty();
    }

    private void move(SourceRow r, int delta) {
        int i = sources.indexOf(r), j = i + delta;
        if (i < 0 || j < 0 || j >= sources.size()) return;
        Collections.swap(sources, i, j);
        redrawSources();
    }

    private String nextKey(String base) {
        Set<String> used = new HashSet<>();
        for (SourceRow r : sources) used.add(r.key.getText().trim().toUpperCase(Locale.ROOT));
        String key = base;
        for (int n = 2; used.contains(key.toUpperCase(Locale.ROOT)); n++) key = base + n;
        return key;
    }

    private void addRows() {
        try {
            List<JEVisClass> classes = new ArrayList<>();
            JEVisClass clean = ds.getJEVisClass("Clean Data");
            if (clean != null) classes.add(clean);
            TreeSelectionDialog selection = new TreeSelectionDialog(ds, classes, SelectionMode.MULTIPLE);
            selection.showAndWait();
            if (selection.getResponse() != Response.OK) return;
            for (org.jevis.jeconfig.application.jevistree.UserSelection s : selection.getUserSelection()) {
                JEVisObject o = s.getSelectedObject();
                if (o == null) continue;
                SourceRow r = new SourceRow("ROW");
                r.row = o.getID();
                String label = o.getName();
                if ("Clean Data".equals(o.getJEVisClassName()) && !o.getParents().isEmpty()) label = o.getParents().get(0).getName();
                r.target.setText(label);
                r.label.setText(label);
                r.key.setText(nextKey("Q" + (sources.size() + 1)));
                sources.add(r);
            }
            redrawSources();
        } catch (Exception e) {
            logger.error("Could not add rows", e);
        }
    }

    private void addInvoices() {
        try {
            List<JEVisClass> classes = new ArrayList<>();
            JEVisClass dir = ds.getJEVisClass("Energy Invoices Directory");
            if (dir != null) classes.add(dir);
            TreeSelectionDialog selection = new TreeSelectionDialog(ds, classes, SelectionMode.SINGLE);
            selection.showAndWait();
            if (selection.getResponse() != Response.OK || selection.getUserSelection().isEmpty()) return;
            JEVisObject o = selection.getUserSelection().get(0).getSelectedObject();
            if (o == null) return;
            SourceRow r = new SourceRow("INVOICE");
            r.directory = o.getID();
            r.target.setText(o.getName());
            r.label.setText(text("plugin.merge.invoices", "Rechnungen", "Invoices"));
            r.key.setText(nextKey("RECHNUNG"));
            sources.add(r);
            redrawSources();
        } catch (Exception e) {
            logger.error("Could not add invoices", e);
        }
    }

    private ObjectNode definition(List<String> problems) {
        ObjectNode d = JsonNodeFactory.instance.objectNode();
        d.put("period", period.getValue());
        String u = unit.isEditable() && unit.getEditor() != null ? unit.getEditor().getText() : unit.getValue();
        if (u == null || u.trim().isEmpty()) problems.add(text("plugin.merge.problem.unit", "Bitte eine Einheit angeben.", "Please give a unit."));
        else d.put("unit", u.trim());
        if (start.getValue() != null) d.put("start", start.getValue().toString());
        ArrayNode list = d.putArray("sources");
        if (sources.isEmpty()) problems.add(text("plugin.merge.problem.sources", "Bitte mindestens eine Quelle hinzufügen.", "Please add at least one source."));
        for (SourceRow r : sources) {
            ObjectNode s = list.addObject();
            s.put("key", r.key.getText().trim());
            if (!r.label.getText().trim().isEmpty()) s.put("label", r.label.getText().trim());
            s.put("type", r.type);
            if ("INVOICE".equals(r.type)) {
                if (r.directory != null) s.put("directory", r.directory);
                s.put("meterPoint", r.meterPoint.getText().trim());
                if (r.meterPoint.getText().trim().isEmpty()) problems.add(text("plugin.merge.problem.meterpoint", "Bitte den Zählpunkt der Rechnungen angeben.", "Please give the meter point of the invoices."));
            } else if (r.row != null) {
                s.put("row", r.row);
            }
            if (r.from.getValue() != null) s.put("from", r.from.getValue().toString());
            if (r.until.getValue() != null) s.put("until", r.until.getValue().toString());
            if (!r.factor.getText().trim().isEmpty()) {
                Double f = WebApi.parse(r.factor.getText());
                if (f == null) problems.add(text("plugin.merge.problem.factor", "Faktor ist keine Zahl: ", "Factor is not a number: ") + r.factor.getText());
                else s.put("factor", f);
            }
        }
        return d;
    }

    private int waitValue(List<String> problems) {
        try {
            return Math.max(0, Integer.parseInt(waitHours.getText().trim()));
        } catch (NumberFormatException e) {
            problems.add(text("plugin.merge.problem.wait", "Wartezeit in ganzen Stunden angeben.", "Give the wait time in whole hours."));
            return 48;
        }
    }

    private void preview() {
        error.setText("");
        List<String> problems = new ArrayList<>();
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.set("definition", definition(problems));
        body.put("waitHours", waitValue(problems));
        if (parent != null) body.put("parent", parent);
        else if (existing != null && existing.hasNonNull("parent")) body.put("parent", existing.get("parent").asLong());
        if (!problems.isEmpty()) {
            error.setText(String.join("\n", problems));
            return;
        }
        try {
            JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer("web/merges/preview?lang=" + WebApi.lang(), body);
            if (answer.code != 200) {
                error.setText(WebApi.errorText(answer));
                return;
            }
            JsonNode p = answer.body;
            List<JsonNode> shares = new ArrayList<>();
            p.path("shares").forEach(shares::add);
            shareTable.getItems().setAll(shares);
            StringJoiner text = new StringJoiner("\n");
            text.add(p.path("values").size() + text("plugin.merge.values", " Werte, Summe ", " values, total ")
                    + WebApi.number(p.get("total"), 2) + " " + p.path("unit").asText("")
                    + ", " + p.path("gaps").asInt() + text("plugin.merge.gaps", " Lücken, ", " gaps, ")
                    + p.path("provisional").asInt() + text("plugin.merge.provisional", " vorläufig", " provisional"));
            for (JsonNode w : p.path("warnings")) text.add("⚠ " + w.path("text").asText());
            summary.setText(text.toString());
        } catch (JEVisException e) {
            error.setText(e.getMessage());
        }
    }

    private void buildShareTable() {
        TableColumn<JsonNode, String> source = new TableColumn<>(text("plugin.merge.col.source", "Quelle", "Source"));
        source.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().path("label").asText("")));
        source.setPrefWidth(280);
        TableColumn<JsonNode, String> amount = new TableColumn<>(text("plugin.merge.col.amount", "Menge", "Amount"));
        amount.setCellValueFactory(c -> new ReadOnlyStringWrapper(WebApi.number(c.getValue().get("amount"), 2)));
        amount.setPrefWidth(140);
        TableColumn<JsonNode, String> share = new TableColumn<>(text("plugin.merge.col.share", "Anteil", "Share"));
        share.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().path("share").isNumber()
                ? WebApi.number(JsonNodeFactory.instance.numberNode(c.getValue().get("share").asDouble() * 100), 1) + " %" : "–"));
        share.setPrefWidth(100);
        shareTable.getColumns().setAll(Arrays.asList(source, amount, share));
        shareTable.setPrefHeight(150);
        shareTable.setPlaceholder(new Label(text("plugin.merge.nopreview", "„Vorschau“ zeigt den Anteil jeder Quelle.", "“Preview” shows the share of each source.")));
    }

    private boolean save() {
        error.setText("");
        List<String> problems = new ArrayList<>();
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        if (name.getText().trim().isEmpty()) problems.add(text("plugin.merge.problem.name", "Bitte einen Namen eingeben.", "Please enter a name."));
        body.put("name", name.getText().trim());
        body.set("definition", definition(problems));
        body.put("waitHours", waitValue(problems));
        body.put("enabled", enabled.isSelected());
        if (existing != null) {
            body.put("version", existing.path("version").asText(""));
        } else {
            body.put("parent", parent);
            body.put("takeOverTotal", takeOver.isSelected());
        }
        if (!problems.isEmpty()) {
            error.setText(String.join("\n", problems));
            return false;
        }
        try {
            JEVisDataSourceWS.JsonAnswer answer = existing == null
                    ? ws.postJsonAnswer("web/merges?lang=" + WebApi.lang(), body)
                    : ws.putJsonAnswer("web/merges/" + mergeId + "?lang=" + WebApi.lang(), body);
            if (answer.code == 409) {
                error.setText(text("plugin.merge.conflict", "Die Reihe wurde inzwischen geändert. Bitte schließen und neu öffnen.", "The series was changed meanwhile. Please close and open it again."));
                return false;
            }
            if (answer.code != 200 && answer.code != 201) {
                error.setText(WebApi.errorText(answer));
                return false;
            }
            dialog.dirtyProperty().set(false);
            try {
                List<Long> ids = new ArrayList<>();
                WebApi.collectIds(answer.body, ids, "id", "output", "outputClean");
                ws.refreshObjects(ids);
            } catch (Exception e) {
                logger.error("Could not load the merged series objects", e);
            }
            Notify.success(existing == null
                    ? text("plugin.merge.created", "Die Reihe wurde angelegt. JEDataProcessor füllt sie im nächsten Lauf.", "The series was created. JEDataProcessor fills it in its next run.")
                    : text("plugin.merge.saved", "Die Reihe wurde gespeichert und wird neu berechnet.", "The series was saved and is computed again."));
            return true;
        } catch (JEVisException e) {
            error.setText(e.getMessage());
            return false;
        }
    }

    private boolean delete() {
        if (!Confirm.ask(text("plugin.merge.deleteq", "Reihe löschen?", "Delete the series?"),
                text("plugin.merge.deletec", "Die zusammengeführte Reihe kommt mit ihrer Ergebnisreihe in den Papierkorb. Die Quellen bleiben unverändert.",
                        "The merged series and its output row go to the recycle bin. The sources stay unchanged."),
                text("plugin.merge.delete", "Löschen", "Delete"), true)) return false;
        try {
            String version = URLEncoder.encode(existing.path("version").asText(""), StandardCharsets.UTF_8.name());
            JEVisDataSourceWS.JsonAnswer answer = ws.deleteJsonAnswer("web/merges/" + mergeId + "?version=" + version + "&lang=" + WebApi.lang());
            if (answer.code != 204 && answer.code != 200) {
                error.setText(WebApi.errorText(answer));
                return false;
            }
            dialog.dirtyProperty().set(false);
            List<Long> gone = new ArrayList<>(Collections.singletonList(mergeId));
            if (existing.path("output").isNumber()) gone.add(existing.get("output").asLong());
            if (existing.path("outputClean").isNumber()) gone.add(existing.get("outputClean").asLong());
            ws.deletedOnServer(gone);
            Notify.success(text("plugin.merge.deleted", "Die Reihe wurde gelöscht.", "The series was deleted."));
            return true;
        } catch (Exception e) {
            error.setText(e.getMessage());
            return false;
        }
    }

    /** share of each source per month or year of the stored output, with CSV/Excel export */
    private void showOrigin() {
        SucDialog<ButtonType> origin = new SucDialog<>(text("plugin.merge.origintitle", "Herkunft: ", "Origin: ") + name.getText(),
                text("plugin.merge.originhint", "Anteil jeder Quelle an der zusammengeführten Reihe, aus den Herkunftsmarken der gespeicherten Werte.",
                        "Share of each source in the merged series, from the origin marks of the stored values."), SucDialog.Size.L);
        ComboBox<String> by = new ComboBox<>();
        by.getItems().addAll("MONTH", "YEAR");
        by.setConverter(converter(b -> "YEAR".equals(b) ? text("plugin.merge.byyear", "Je Jahr", "Per year") : text("plugin.merge.bymonth", "Je Monat (letzte 12)", "Per month (last 12)")));
        by.setValue("MONTH");
        TableView<JsonNode> table = new TableView<>();
        table.setPrefHeight(360);
        Label info = new Label();
        Runnable load = () -> {
            try {
                String from = "YEAR".equals(by.getValue()) ? "&from=2000-01-01T00:00:00" : "";
                JsonNode t = ws.getJson("web/merges/" + mergeId + "/shares?by=" + by.getValue() + from + "&lang=" + WebApi.lang());
                fillOrigin(table, t);
                info.setText(text("plugin.merge.unitinfo", "Einheit: ", "Unit: ") + t.path("unit").asText(""));
            } catch (JEVisException e) {
                info.setText(e.getMessage());
            }
        };
        by.valueProperty().addListener(o -> load.run());
        Button csv = new Button(text("plugin.merge.csv", "CSV …", "CSV …"));
        Button xlsx = new Button(text("plugin.merge.xlsx", "Excel …", "Excel …"));
        csv.setOnAction(e -> export(by.getValue(), "csv"));
        xlsx.setOnAction(e -> export(by.getValue(), "xlsx"));
        origin.setBody(new VBox(10, new HBox(8, by, csv, xlsx), info, table));
        origin.addCancel().setText(text("plugin.merge.close", "Schließen", "Close"));
        load.run();
        origin.open();
    }

    private void fillOrigin(TableView<JsonNode> table, JsonNode t) {
        List<TableColumn<JsonNode, String>> columns = new ArrayList<>();
        TableColumn<JsonNode, String> periodCol = new TableColumn<>(text("plugin.merge.col.period", "Zeitraum", "Period"));
        periodCol.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().hasNonNull("period") ? c.getValue().get("period").asText() : text("plugin.merge.total", "Gesamt", "Total")));
        columns.add(periodCol);
        TableColumn<JsonNode, String> totalCol = new TableColumn<>(text("plugin.merge.col.total", "Summe", "Total"));
        totalCol.setCellValueFactory(c -> new ReadOnlyStringWrapper(WebApi.number(c.getValue().get("total"), 2)));
        columns.add(totalCol);
        for (JsonNode s : t.path("sources")) {
            String key = s.path("key").asText();
            TableColumn<JsonNode, String> col = new TableColumn<>(s.path("label").asText(key));
            col.setCellValueFactory(c -> {
                JsonNode share = c.getValue().path("shares").get(key);
                String amount = WebApi.number(c.getValue().path("amounts").get(key), 2);
                return new ReadOnlyStringWrapper(share != null && share.isNumber()
                        ? amount + " (" + WebApi.number(JsonNodeFactory.instance.numberNode(share.asDouble() * 100), 1) + " %)" : amount);
            });
            col.setPrefWidth(180);
            columns.add(col);
        }
        table.getColumns().setAll(columns);
        List<JsonNode> lines = new ArrayList<>();
        t.path("lines").forEach(lines::add);
        if (t.has("total")) lines.add(t.get("total"));
        table.getItems().setAll(lines);
    }

    private void export(String by, String format) {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName(text("plugin.merge.filename", "Quellenanteile", "Source_shares") + "_" + mergeId + "." + format);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(format.toUpperCase(Locale.ROOT), "*." + format));
        File file = chooser.showSaveDialog(org.jevis.jeconfig.JEConfig.getStage());
        if (file == null) return;
        try {
            String from = "YEAR".equals(by) ? "&from=2000-01-01T00:00:00" : "";
            byte[] bytes = ws.getBytes("web/merges/" + mergeId + "/shares?by=" + by + from + "&format=" + format + "&lang=" + WebApi.lang());
            Files.write(file.toPath(), bytes);
            Notify.success(text("plugin.merge.exported", "Gespeichert: ", "Saved: ") + file.getName());
        } catch (Exception e) {
            Notify.error(e.getMessage());
        }
    }

    static String periodText(String p) {
        if (p == null) return "";
        switch (p) {
            case "PT15M":
                return text("plugin.merge.p15", "Viertelstunde", "Quarter hour");
            case "PT1H":
                return text("plugin.merge.p1h", "Stunde", "Hour");
            case "P1D":
                return text("plugin.merge.p1d", "Tag", "Day");
            default:
                return text("plugin.merge.p1m", "Monat", "Month");
        }
    }

    private static <T> StringConverter<T> converter(java.util.function.Function<T, String> toText) {
        return new StringConverter<T>() {
            @Override
            public String toString(T t) {
                return toText.apply(t);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }

    private static VBox labeled(String label, javafx.scene.Node field) {
        return new VBox(4, new Label(label), field);
    }
}
