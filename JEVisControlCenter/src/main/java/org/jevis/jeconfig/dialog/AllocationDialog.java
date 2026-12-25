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
package org.jevis.jeconfig.dialog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.beans.InvalidationListener;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.*;

import static org.jevis.jeconfig.dialog.WebApi.text;

/**
 * R19 "Nach Fläche umlegen …" (docs R19 1.4): wizard that splits a consumption row into one stored row per target area
 * (shares from floor areas valid from a date, or fixed percentages) plus the rest row "Rest / Allgemeinfläche". The
 * allocation is previewed, created, changed and deleted by the web service ({@code /web/allocations}), as in the web
 * app; the dialog loads the new objects into the tree afterwards.
 */
public final class AllocationDialog {
    public static final String CLASS_ALLOCATION = "Allocation";
    private static final Logger logger = LogManager.getLogger(AllocationDialog.class);
    private static final String AREA = "AREA";
    private static final String PERCENT = "PERCENT";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);

    private final JEVisDataSource ds;
    private final JEVisDataSourceWS ws;
    /** the allocation as read ({@code GET allocations/{id}}), null for a new one */
    private final JsonNode existing;
    private final Long allocationId;
    private Long sourceId;
    private JEVisObject site;

    private final TextField name = new TextField();
    private final Label source = new Label();
    private final Button pickSource = new Button(text("plugin.allocation.picksource", "Quelle wählen …", "Choose source …"));
    private final RadioButton byArea = new RadioButton(text("plugin.allocation.byarea", "Nach Fläche (m²)", "By area (m²)"));
    private final RadioButton byPercent = new RadioButton(text("plugin.allocation.bypercent", "Nach festen Prozentsätzen", "By fixed percentages"));
    private final ComboBox<AreaOption> total = new ComboBox<>();
    private final Label suggestion = new Label();
    /** a new total area ("neue Gesamtfläche …"): name, value in m², valid from; prefilled from the building area */
    private final TextField totalNewName = new TextField();
    private final TextField totalNewValue = new TextField();
    private final DatePicker totalNewFrom = new DatePicker();
    private final HBox totalNewBox = new HBox(8);
    private String suggestedName;
    private Double suggestedValue;
    private final GridPane targetGrid = new GridPane();
    private final Label secondHeader = new Label();
    private final List<TargetRow> targets = new ArrayList<>();
    private final Button addTarget = new Button(text("plugin.allocation.addtarget", "Ziel hinzufügen", "Add target"));
    private final Button preview = new Button(text("plugin.allocation.preview", "Vorschau", "Preview"));
    private final TableView<JsonNode> shares = new TableView<>();
    private final Label notes = new Label();
    private final Label error = new Label();
    private final List<AreaOption> areaOptions = new ArrayList<>();
    private SucDialog<ButtonType> dialog;

    /** one area row (Base Data or data row), "new area" or "none" */
    static final class AreaOption {
        static final AreaOption NONE = new AreaOption(null, text("plugin.allocation.nototal", "Ohne Gesamtfläche (kein Rest, Anteile = Fläche / Summe der Flächen)",
                "Without total area (no rest, shares = area / sum of the areas)"));
        static final AreaOption NEW = new AreaOption(null, text("plugin.allocation.newarea", "Neue Fläche …", "New area …"));
        static final AreaOption NEW_TOTAL = new AreaOption(null, text("plugin.allocation.newtotal", "Neue Gesamtfläche …", "New total area …"));
        final Long id;
        final String label;

        AreaOption(Long id, String label) {
            this.id = id;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** one target line of the wizard */
    final class TargetRow {
        final String key;
        final TextField name = new TextField();
        final ComboBox<AreaOption> area = new ComboBox<>();
        final TextField newValue = new TextField();
        final DatePicker newFrom = new DatePicker(LocalDate.now().withDayOfYear(1));
        final TextField percent = new TextField();
        final Button remove = new Button("✕");

        TargetRow(String key) {
            this.key = key;
            name.setPromptText(text("plugin.allocation.targetname", "z. B. Büro EG", "e.g. Office ground floor"));
            area.getItems().add(AreaOption.NEW);
            area.getItems().addAll(areaOptions);
            area.setMaxWidth(Double.MAX_VALUE);
            newValue.setPromptText("m²");
            newValue.setPrefColumnCount(6);
            percent.setPromptText("%");
            percent.setPrefColumnCount(5);
            remove.setTooltip(new Tooltip(text("plugin.allocation.removetarget", "Ziel entfernen", "Remove target")));
            remove.setOnAction(e -> {
                targets.remove(this);
                layoutTargets();
                dialog.dirtyProperty().set(true);
            });
            area.valueProperty().addListener(o -> updateVisibility());
            InvalidationListener changed = o -> dialog.dirtyProperty().set(true);
            name.textProperty().addListener(changed);
            area.valueProperty().addListener(changed);
            newValue.textProperty().addListener(changed);
            newFrom.valueProperty().addListener(changed);
            percent.textProperty().addListener(changed);
        }

        void updateVisibility() {
            boolean areaMode = byArea.isSelected();
            boolean isNew = areaMode && area.getValue() == AreaOption.NEW;
            area.setVisible(areaMode);
            newValue.setVisible(isNew);
            newFrom.setVisible(isNew);
            percent.setVisible(!areaMode);
        }

        ObjectNode json(List<String> problems) {
            ObjectNode t = JsonNodeFactory.instance.objectNode();
            if (key != null) t.put("key", key);
            String n = name.getText().trim();
            t.put("name", n);
            if (n.isEmpty()) problems.add(text("plugin.allocation.problem.targetname", "Bitte jedem Ziel einen Namen geben.", "Please give every target a name."));
            if (byArea.isSelected()) {
                AreaOption a = area.getValue();
                if (a == AreaOption.NEW) {
                    Double v = WebApi.parse(newValue.getText());
                    if (v == null || v <= 0 || newFrom.getValue() == null) {
                        problems.add(text("plugin.allocation.problem.newarea", "Neue Fläche: bitte Fläche (> 0 m²) und Gültig-ab angeben: ", "New area: please enter the area (> 0 m²) and the valid-from date: ") + n);
                    } else {
                        ObjectNode na = t.putObject("newArea");
                        na.put("name", n);
                        na.put("value", v);
                        na.put("validFrom", newFrom.getValue().toString());
                    }
                } else if (a == null || a.id == null) {
                    problems.add(text("plugin.allocation.problem.area", "Bitte eine Flächenreihe wählen: ", "Please choose an area row: ") + n);
                } else {
                    t.put("area", a.id);
                }
            } else {
                Double p = WebApi.parse(percent.getText());
                if (p == null || p <= 0 || p > 100) {
                    problems.add(text("plugin.allocation.problem.percent", "Prozentsatz zwischen 0 und 100 angeben: ", "Enter a percentage between 0 and 100: ") + n);
                } else {
                    t.put("percent", p);
                }
            }
            return t;
        }
    }

    private AllocationDialog(JEVisDataSource ds, JsonNode existing, Long allocationId) {
        this.ds = ds;
        this.ws = WebApi.ws(ds);
        this.existing = existing;
        this.allocationId = allocationId;
    }

    // ---------------------------------------------------------------- entry points

    /** whether the tree object can start the wizard as its source (data and clean data rows) */
    public static boolean isSource(JEVisObject object) {
        try {
            String c = object.getJEVisClassName();
            return "Clean Data".equals(c) || "Data".equals(c);
        } catch (Exception e) {
            return false;
        }
    }

    /** the wizard for a row of the tree */
    public static void create(JEVisObject sourceRow) {
        AllocationDialog d = new AllocationDialog(WebApi.ds(sourceRow), null, null);
        if (d.ws == null) {
            Notify.error(text("plugin.allocation.nows", "Umlagen brauchen die Verbindung zum Webservice.", "Allocations need the connection to the web service."));
            return;
        }
        d.setSource(sourceRow);
        d.open();
    }

    /** the wizard from a Calculation Directory (the source is chosen in the dialog) */
    public static void createIn(JEVisObject calcDirectory) {
        AllocationDialog d = new AllocationDialog(WebApi.ds(calcDirectory), null, null);
        if (d.ws == null) {
            Notify.error(text("plugin.allocation.nows", "Umlagen brauchen die Verbindung zum Webservice.", "Allocations need the connection to the web service."));
            return;
        }
        d.site = WebApi.site(calcDirectory);
        d.loadAreas();
        d.open();
    }

    /** edit or delete an existing allocation */
    public static void edit(JEVisObject allocation) {
        JEVisDataSourceWS ws = WebApi.ws(WebApi.ds(allocation));
        if (ws == null) {
            Notify.error(text("plugin.allocation.nows", "Umlagen brauchen die Verbindung zum Webservice.", "Allocations need the connection to the web service."));
            return;
        }
        JsonNode read;
        try {
            read = ws.getJson("web/allocations/" + allocation.getID() + "?lang=" + WebApi.lang());
        } catch (JEVisException e) {
            Notify.error(text("plugin.allocation.readerror", "Die Umlage kann nicht gelesen werden: ", "The allocation cannot be read: ") + e.getMessage());
            return;
        }
        AllocationDialog d = new AllocationDialog(WebApi.ds(allocation), read, allocation.getID());
        d.sourceId = read.path("source").path("id").isNumber() ? read.path("source").path("id").asLong() : null;
        d.source.setText(rowLabel(read.path("source")));
        d.site = WebApi.site(allocation);
        d.loadAreas();
        d.open();
    }

    // ---------------------------------------------------------------- dialog

    private void setSource(JEVisObject row) {
        sourceId = row.getID();
        try {
            JEVisObject shown = row;
            /* a clean data row is named "Clean Data" or similar; the data row above names the consumption */
            if ("Clean Data".equals(row.getJEVisClassName()) && !row.getParents().isEmpty()) shown = row.getParents().get(0);
            source.setText(shown.getName());
        } catch (Exception e) {
            source.setText(row.getName());
        }
        site = WebApi.site(row);
        if (name.getText().trim().isEmpty()) name.setText(source.getText() + text("plugin.allocation.byareasuffix", " nach Fläche", " by area"));
        loadAreas();
        for (TargetRow t : targets) {
            AreaOption selected = t.area.getValue();
            t.area.getItems().setAll(AreaOption.NEW);
            t.area.getItems().addAll(areaOptions);
            t.area.setValue(selected);
        }
        refillTotal(total.getValue() != null ? total.getValue().id : null);
    }

    private void loadAreas() {
        areaOptions.clear();
        suggestion.setText("");
        suggestedName = null;
        suggestedValue = null;
        if (site == null) return;
        try {
            JsonNode answer = ws.getJson("web/allocations/areas?site=" + site.getID() + "&lang=" + WebApi.lang());
            for (JsonNode a : answer.path("areas")) {
                String label = a.path("name").asText("") + (a.hasNonNull("value") ? " · " + WebApi.number(a.get("value"), 1) + " " + a.path("unit").asText("m²") : "")
                        + (a.hasNonNull("path") ? " – " + a.get("path").asText() : "");
                areaOptions.add(new AreaOption(a.path("id").asLong(), label));
            }
            StringJoiner hints = new StringJoiner("\n");
            for (JsonNode s : answer.path("suggestions")) {
                if (suggestedName == null) {
                    suggestedName = s.path("name").asText("");
                    suggestedValue = s.path("value").isNumber() ? s.get("value").asDouble() : null;
                }
                hints.add(text("plugin.allocation.suggestion", "Fläche laut Gebäude „", "Area of the building “") + s.path("name").asText("")
                        + text("plugin.allocation.suggestion2", "“: ", "”: ") + WebApi.number(s.get("value"), 1) + " m²");
            }
            suggestion.setText(hints.toString());
        } catch (JEVisException e) {
            logger.warn("Could not read the area rows of {}: {}", site.getID(), e.getMessage());
        }
    }

    /** an area option for a row reference of the answer, added when it is not among the listed areas */
    private AreaOption option(JsonNode ref) {
        if (ref == null || !ref.path("id").isNumber()) return null;
        long id = ref.get("id").asLong();
        for (AreaOption o : areaOptions) if (o.id != null && o.id == id) return o;
        AreaOption o = new AreaOption(id, rowLabel(ref));
        areaOptions.add(o);
        return o;
    }

    private static String rowLabel(JsonNode ref) {
        if (ref == null || ref.isNull()) return "";
        String unit = ref.path("unit").asText("");
        return ref.path("name").asText("#" + ref.path("id").asText()) + (unit.isEmpty() ? "" : " (" + unit + ")");
    }

    private void refillTotal(Long selectedId) {
        total.getItems().setAll(AreaOption.NONE);
        total.getItems().addAll(areaOptions);
        total.getItems().add(AreaOption.NEW_TOTAL);
        AreaOption select = AreaOption.NONE;
        for (AreaOption o : areaOptions) if (selectedId != null && selectedId.equals(o.id)) select = o;
        total.setValue(select);
    }

    private void open() {
        boolean edit = existing != null;
        dialog = new SucDialog<>(edit ? text("plugin.allocation.edittitle", "Umlage bearbeiten", "Edit allocation")
                : text("plugin.allocation.title", "Nach Fläche umlegen", "Allocate by area"),
                text("plugin.allocation.hint", "Teilt eine Verbrauchsreihe auf Zielflächen auf. Für jedes Ziel und für den Rest (Allgemeinfläche) legt der Server eine Berechnung mit eigener Reihe an; die Summe aller Reihen ist immer die Quelle. Die neuen Reihen zählen nicht zur Summe (die Quelle zählt weiter).",
                        "Splits a consumption row into target areas. For each target and for the rest (common areas) the server creates a calculation with its own row; all rows always add up to the source. The new rows do not count to the total (the source keeps counting)."),
                SucDialog.Size.L);

        ToggleGroup basis = new ToggleGroup();
        byArea.setToggleGroup(basis);
        byPercent.setToggleGroup(basis);
        byArea.setSelected(true);
        source.setWrapText(true);
        pickSource.setVisible(!edit);
        pickSource.setManaged(!edit);
        pickSource.setOnAction(e -> chooseSource());
        if (sourceId == null && !edit) source.setText(text("plugin.allocation.nosource", "Noch keine Quelle gewählt", "No source chosen yet"));
        suggestion.setWrapText(true);
        suggestion.getStyleClass().add("suc-form-hint");
        total.setMaxWidth(Double.MAX_VALUE);
        notes.setWrapText(true);
        error.setWrapText(true);
        error.setStyle("-fx-text-fill: -suc-error;");
        targetGrid.setHgap(8);
        targetGrid.setVgap(6);
        buildSharesTable();

        Long totalId = null;
        if (edit) {
            name.setText(existing.path("name").asText(""));
            if (PERCENT.equals(existing.path("basis").asText())) byPercent.setSelected(true);
            if (existing.path("total").path("id").isNumber()) totalId = option(existing.get("total")).id;
            for (JsonNode t : existing.path("targets")) {
                TargetRow row = new TargetRow(t.path("key").asText(null));
                row.name.setText(t.path("name").asText(""));
                AreaOption a = option(t.get("area"));
                if (t.hasNonNull("percent")) row.percent.setText(WebApi.number(t.get("percent"), 2).replaceAll("[,.]?0+$", ""));
                targets.add(row);
                if (a != null) row.area.getItems().add(a);
                row.area.setValue(a);
            }
            for (TargetRow r : targets) {
                AreaOption selected = r.area.getValue();
                r.area.getItems().setAll(AreaOption.NEW);
                r.area.getItems().addAll(areaOptions);
                r.area.setValue(selected);
            }
        } else {
            targets.add(new TargetRow(null));
            targets.add(new TargetRow(null));
        }
        refillTotal(totalId);
        layoutTargets();

        addTarget.setOnAction(e -> {
            targets.add(new TargetRow(null));
            layoutTargets();
            dialog.dirtyProperty().set(true);
        });
        basis.selectedToggleProperty().addListener(o -> {
            targets.forEach(TargetRow::updateVisibility);
            updateHeader();
            total.setDisable(!byArea.isSelected());
            dialog.dirtyProperty().set(true);
        });
        total.setDisable(!byArea.isSelected());
        preview.setOnAction(e -> preview());

        Label status = new Label();
        status.setWrapText(true);
        if (edit) {
            String s = existing.path("status").asText("OK");
            if ("CHANGED".equals(s)) status.setText(text("plugin.allocation.changed", "Die Berechnungen wurden außerhalb der Umlage geändert. Speichern schreibt sie wieder nach der Umlage.",
                    "The calculations were changed outside the allocation. Saving writes them again from the allocation."));
            else if ("BROKEN".equals(s)) status.setText(text("plugin.allocation.broken", "Eine Reihe der Umlage fehlt (gelöscht?). Bitte Quelle und Flächen prüfen.",
                    "A row of the allocation is missing (deleted?). Please check source and areas."));
            status.setStyle("-fx-text-fill: -suc-warning;");
            status.setVisible(!status.getText().isEmpty());
            status.setManaged(status.isVisible());
        } else {
            status.setVisible(false);
            status.setManaged(false);
        }

        VBox body = new VBox(12,
                status,
                labeled(text("plugin.allocation.name", "Name der Umlage", "Allocation name"), name),
                labeled(text("plugin.allocation.source", "Quelle (Verbrauchsreihe)", "Source (consumption row)"), hbox(source, pickSource)),
                labeled(text("plugin.allocation.basis", "Aufteilung", "Split"), new HBox(16, byArea, byPercent)),
                labeled(text("plugin.allocation.total", "Gesamtfläche (für den Rest „Allgemeinfläche“)", "Total area (for the rest “common areas”)"), new VBox(4, total, totalNewBox, suggestion)),
                labeled(text("plugin.allocation.targets", "Ziele", "Targets"), new VBox(6, targetGrid, addTarget)),
                preview, notes, shares, error);
        body.setPadding(new Insets(4, 0, 4, 0));
        dialog.setBody(body);

        Button save = dialog.addPrimary(edit ? text("plugin.allocation.save", "Speichern", "Save") : text("plugin.allocation.create", "Umlage anlegen", "Create allocation"));
        if (edit && existing.path("canDelete").asBoolean(false)) {
            Button delete = dialog.addDestructive(new ButtonType(text("plugin.allocation.delete", "Löschen", "Delete"), ButtonBar.ButtonData.LEFT));
            delete.addEventFilter(ActionEvent.ACTION, e -> {
                if (!delete()) e.consume();
            });
        }
        dialog.addCancel();
        if (edit && !existing.path("canWrite").asBoolean(true)) {
            save.setDisable(true);
            error.setText(text("plugin.allocation.readonly", "Keine Schreibberechtigung für diese Umlage.", "No write permission for this allocation."));
        }
        name.textProperty().addListener(o -> dialog.dirtyProperty().set(true));
        total.valueProperty().addListener(o -> dialog.dirtyProperty().set(true));
        totalNewName.setPromptText(text("plugin.allocation.totalname", "Name der Gesamtfläche", "Name of the total area"));
        totalNewValue.setPromptText(text("plugin.allocation.totalvalue", "Fläche in m²", "Area in m²"));
        totalNewFrom.setPromptText(text("plugin.allocation.validfrom", "Gültig ab", "Valid from"));
        HBox.setHgrow(totalNewName, Priority.ALWAYS);
        totalNewBox.getChildren().setAll(totalNewName, totalNewValue, totalNewFrom);
        totalNewBox.visibleProperty().bind(total.valueProperty().isEqualTo(AreaOption.NEW_TOTAL));
        totalNewBox.managedProperty().bind(totalNewBox.visibleProperty());
        total.valueProperty().addListener((o, was, now) -> {
            if (now == AreaOption.NEW_TOTAL && totalNewName.getText().trim().isEmpty() && totalNewValue.getText().trim().isEmpty()) {
                if (suggestedName != null) totalNewName.setText(suggestedName + text("plugin.allocation.totalsuffix", " gesamt", " total"));
                // plain digits without a thousands separator ("3.250" would read back as 3.25)
                if (suggestedValue != null) totalNewValue.setText(java.math.BigDecimal.valueOf(Math.round(suggestedValue * 100) / 100.0).stripTrailingZeros().toPlainString());
            }
        });
        save.addEventFilter(ActionEvent.ACTION, e -> {
            if (!save()) e.consume();
        });
        dialog.dirtyProperty().set(false);
        dialog.open();
    }

    private static VBox labeled(String label, javafx.scene.Node field) {
        return new VBox(4, new Label(label), field);
    }

    private static HBox hbox(javafx.scene.Node... nodes) {
        HBox box = new HBox(8, nodes);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    private void layoutTargets() {
        targetGrid.getChildren().clear();
        targetGrid.add(new Label(text("plugin.allocation.col.name", "Ziel", "Target")), 0, 0);
        targetGrid.add(secondHeader, 1, 0);
        updateHeader();
        int r = 1;
        for (TargetRow t : targets) {
            t.updateVisibility();
            HBox newArea = hbox(t.newValue, t.newFrom);
            newArea.visibleProperty().bind(t.newValue.visibleProperty());
            newArea.managedProperty().bind(t.newValue.visibleProperty());
            VBox second = new VBox(4, t.area, newArea);
            t.area.managedProperty().bind(t.area.visibleProperty());
            t.percent.managedProperty().bind(t.percent.visibleProperty());
            HBox cell = new HBox(6, second, t.percent);
            HBox.setHgrow(second, Priority.ALWAYS);
            targetGrid.add(t.name, 0, r);
            targetGrid.add(cell, 1, r);
            targetGrid.add(t.remove, 2, r);
            GridPane.setHgrow(cell, Priority.ALWAYS);
            t.name.setPrefColumnCount(16);
            r++;
        }
    }

    private void updateHeader() {
        secondHeader.setText(byArea.isSelected() ? text("plugin.allocation.col.area", "Flächenreihe (oder neue Fläche mit Gültig-ab)", "Area row (or a new area with valid-from)")
                : text("plugin.allocation.col.percent", "Anteil in %", "Share in %"));
    }

    private void buildSharesTable() {
        TableColumn<JsonNode, String> col1 = new TableColumn<>(text("plugin.allocation.col.target", "Ziel", "Target"));
        col1.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().path("name").asText("")));
        col1.setPrefWidth(220);
        TableColumn<JsonNode, String> col2 = new TableColumn<>(text("plugin.allocation.col.share", "Anteil (ab Gültig-ab der Flächen)", "Share (from the valid-from of the areas)"));
        col2.setCellValueFactory(c -> new ReadOnlyStringWrapper(historyText(c.getValue().path("history"))));
        col2.setPrefWidth(560);
        shares.getColumns().setAll(Arrays.asList(col1, col2));
        shares.setPrefHeight(200);
        shares.setPlaceholder(new Label(text("plugin.allocation.nopreview", "„Vorschau“ zeigt die Anteile und den Rest.", "“Preview” shows the shares and the rest.")));
        if (existing != null) {
            List<JsonNode> rows = new ArrayList<>();
            for (JsonNode t : existing.path("targets")) rows.add(shareRow(t.path("name").asText(""), t.get("share")));
            if (existing.hasNonNull("rest")) rows.add(shareRow(existing.get("rest").path("name").asText(""), existing.get("rest").get("share")));
            shares.getItems().setAll(rows);
        }
    }

    private static JsonNode shareRow(String name, JsonNode history) {
        ObjectNode n = JsonNodeFactory.instance.objectNode();
        n.put("name", name);
        n.set("history", history != null ? history : JsonNodeFactory.instance.arrayNode());
        return n;
    }

    static String historyText(JsonNode history) {
        StringJoiner joiner = new StringJoiner(" · ");
        for (JsonNode step : history) {
            String pct = step.hasNonNull("percent") ? WebApi.number(step.get("percent"), 1) + " %" : "–";
            if (!step.hasNonNull("validFrom") || history.size() == 1) {
                joiner.add(pct);
            } else {
                String date = step.get("validFrom").asText();
                try {
                    date = LocalDate.parse(date.substring(0, 10)).format(DATE);
                } catch (Exception e) {
                    /* as sent */
                }
                joiner.add(text("plugin.allocation.from", "ab ", "from ") + date + ": " + pct);
            }
        }
        return joiner.toString();
    }

    private void chooseSource() {
        try {
            List<JEVisClass> classes = new ArrayList<>();
            for (String c : Arrays.asList("Clean Data", "Data")) {
                JEVisClass jc = ds.getJEVisClass(c);
                if (jc != null) classes.add(jc);
            }
            TreeSelectionDialog selection = new TreeSelectionDialog(ds, classes, SelectionMode.SINGLE);
            selection.showAndWait();
            if (selection.getResponse() == Response.OK && !selection.getUserSelection().isEmpty()) {
                JEVisObject picked = selection.getUserSelection().get(0).getSelectedObject();
                if (picked != null) {
                    setSource(picked);
                    dialog.dirtyProperty().set(true);
                }
            }
        } catch (Exception e) {
            logger.error("Could not choose the source", e);
        }
    }

    /** the request body, null (with the problems shown) if incomplete */
    private ObjectNode request(boolean withName) {
        List<String> problems = new ArrayList<>();
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        if (withName && name.getText().trim().isEmpty()) problems.add(text("plugin.allocation.problem.name", "Bitte einen Namen eingeben.", "Please enter a name."));
        body.put("name", name.getText().trim());
        if (sourceId == null) problems.add(text("plugin.allocation.problem.source", "Bitte eine Quelle wählen.", "Please choose a source."));
        else body.put("source", sourceId);
        body.put("basis", byArea.isSelected() ? AREA : PERCENT);
        if (byArea.isSelected() && total.getValue() == AreaOption.NEW_TOTAL) {
            Double v = WebApi.parse(totalNewValue.getText());
            if (v == null || v <= 0 || totalNewFrom.getValue() == null) {
                problems.add(text("plugin.allocation.problem.newtotal", "Neue Gesamtfläche: bitte Fläche (> 0 m²) und Gültig-ab angeben.", "New total area: please enter the area (> 0 m²) and the valid-from date."));
            } else {
                ObjectNode tn = body.putObject("totalNew");
                tn.put("name", totalNewName.getText().trim());
                tn.put("value", v);
                tn.put("validFrom", totalNewFrom.getValue().toString());
            }
        } else if (byArea.isSelected() && total.getValue() != null && total.getValue().id != null) body.put("total", total.getValue().id);
        if (targets.isEmpty()) problems.add(text("plugin.allocation.problem.targets", "Bitte mindestens ein Ziel angeben.", "Please add at least one target."));
        ArrayNode list = body.putArray("targets");
        for (TargetRow t : targets) list.add(t.json(problems));
        if (existing != null) body.put("version", existing.path("version").asText(""));
        if (!problems.isEmpty()) {
            error.setText(String.join("\n", new LinkedHashSet<>(problems)));
            return null;
        }
        return body;
    }

    private void preview() {
        error.setText("");
        notes.setText("");
        ObjectNode body = request(false);
        if (body == null) return;
        try {
            JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer("web/allocations/preview?lang=" + WebApi.lang(), body);
            if (answer.code != 200) {
                error.setText(WebApi.errorText(answer));
                return;
            }
            List<JsonNode> rows = new ArrayList<>();
            answer.body.path("shares").forEach(rows::add);
            if (answer.body.hasNonNull("rest")) rows.add(answer.body.get("rest"));
            shares.getItems().setAll(rows);
            StringJoiner text = new StringJoiner("\n");
            String warnings = WebApi.messages(answer.body.get("warnings"));
            if (!warnings.isEmpty()) text.add(warnings);
            List<String> objects = new ArrayList<>();
            for (JsonNode o : answer.body.path("objects")) {
                objects.add(("CREATE".equals(o.path("action").asText()) ? text("plugin.allocation.obj.create", "Neu: ", "New: ")
                        : text("plugin.allocation.obj.update", "Geändert: ", "Changed: ")) + o.path("path").asText("") + " / " + o.path("name").asText(""));
            }
            if (!objects.isEmpty()) text.add(String.join("\n", objects));
            notes.setText(text.toString());
            String problems = WebApi.messages(answer.body.get("problems"));
            if (!problems.isEmpty()) error.setText(problems);
        } catch (JEVisException e) {
            error.setText(e.getMessage());
        }
    }

    private boolean save() {
        error.setText("");
        ObjectNode body = request(true);
        if (body == null) return false;
        try {
            JEVisDataSourceWS.JsonAnswer answer = existing == null
                    ? ws.postJsonAnswer("web/allocations?lang=" + WebApi.lang(), body)
                    : ws.putJsonAnswer("web/allocations/" + allocationId + "?lang=" + WebApi.lang(), body);
            if (answer.code != 200 && answer.code != 201) {
                error.setText(WebApi.errorText(answer));
                return false;
            }
            dialog.dirtyProperty().set(false);
            refreshTree(answer.body);
            Notify.success(existing == null
                    ? text("plugin.allocation.created", "Die Umlage wurde angelegt. Die Reihen werden im nächsten Berechnungslauf gefüllt.", "The allocation was created. The rows are filled in the next calculation run.")
                    : text("plugin.allocation.saved", "Die Umlage wurde gespeichert.", "The allocation was saved."));
            return true;
        } catch (JEVisException e) {
            error.setText(e.getMessage());
            return false;
        }
    }

    private boolean delete() {
        if (!Confirm.ask(text("plugin.allocation.deleteq", "Umlage löschen?", "Delete the allocation?"),
                text("plugin.allocation.deletec", "Die Umlage und ihre Berechnungen kommen in den Papierkorb. Die Ergebnisreihen bleiben mit ihren Werten erhalten.",
                        "The allocation and its calculations go to the recycle bin. The result rows stay with their values."),
                text("plugin.allocation.delete", "Löschen", "Delete"), true)) return false;
        try {
            String version = URLEncoder.encode(existing.path("version").asText(""), StandardCharsets.UTF_8.name());
            JEVisDataSourceWS.JsonAnswer answer = ws.deleteJsonAnswer("web/allocations/" + allocationId + "?version=" + version + "&lang=" + WebApi.lang());
            if (answer.code != 204 && answer.code != 200) {
                error.setText(WebApi.errorText(answer));
                return false;
            }
            dialog.dirtyProperty().set(false);
            ws.deletedOnServer(Collections.singletonList(allocationId));
            Notify.success(text("plugin.allocation.deleted", "Die Umlage wurde gelöscht.", "The allocation was deleted."));
            return true;
        } catch (Exception e) {
            error.setText(e.getMessage());
            return false;
        }
    }

    /** loads the new and changed objects of the answer into the tree, marks removed calculations as deleted */
    private void refreshTree(JsonNode answer) {
        try {
            List<Long> ids = new ArrayList<>();
            WebApi.collectIds(answer, ids, "id", "dataDir", "total");
            for (JsonNode t : answer.path("targets")) WebApi.collectIds(t, ids, "area", "output", "outputClean", "calc");
            WebApi.collectIds(answer.get("rest"), ids, "output", "outputClean", "calc");
            if (existing != null) {
                Set<Long> calcs = new HashSet<>();
                for (JsonNode t : answer.path("targets")) if (t.path("calc").isNumber()) calcs.add(t.get("calc").asLong());
                if (answer.path("rest").path("calc").isNumber()) calcs.add(answer.get("rest").get("calc").asLong());
                List<Long> removed = new ArrayList<>();
                List<JsonNode> old = new ArrayList<>();
                existing.path("targets").forEach(old::add);
                if (existing.hasNonNull("rest")) old.add(existing.get("rest"));
                for (JsonNode t : old) {
                    if (t.path("calc").isNumber() && !calcs.contains(t.get("calc").asLong())) removed.add(t.get("calc").asLong());
                    /* removed targets keep their row, renamed "… (entfernt)" */
                    WebApi.collectIds(t, ids, "output", "outputClean");
                }
                ws.deletedOnServer(removed);
            }
            ws.refreshObjects(ids);
        } catch (Exception e) {
            logger.error("Could not load the allocation objects", e);
        }
    }
}
