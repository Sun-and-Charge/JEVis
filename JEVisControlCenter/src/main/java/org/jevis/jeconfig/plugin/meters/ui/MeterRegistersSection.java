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
package org.jevis.jeconfig.plugin.meters.ui;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;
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
import org.jevis.api.JEVisObject;
import org.jevis.commons.classes.JC;
import org.jevis.commons.object.MeterRegisters;
import org.jevis.commons.object.ValueFormat;
import org.jevis.jeconfig.application.ui.Confirm;
import org.jevis.jeconfig.application.ui.Notify;
import org.jevis.jeconfig.application.ui.SucDialog;
import org.jevis.jeconfig.plugin.meters.data.MeterRegisterCandidates;
import org.jevis.jeconfig.plugin.meters.data.MeterRegisterData;
import org.joda.time.DateTime;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.jevis.jeconfig.plugin.meters.ui.MeterRegisterDialog.kindLabel;
import static org.jevis.jeconfig.plugin.meters.ui.MeterRegisterDialog.text;

/**
 * Section "Zählwerke" of the meter side panel (R05, docs/METER-REGISTERS.md): the registers of the meter (name, code,
 * kind, counts to consumption, data row, last value) with add, edit, delete and "Aus Datenquelle übernehmen". Changes
 * are saved directly (own dialogs), independent of the panel's "Speichern".
 */
public class MeterRegistersSection extends VBox {

    private static final Logger logger = LogManager.getLogger(MeterRegistersSection.class);

    private final JEVisDataSource ds;
    private final JEVisObject meter;
    private final TableView<MeterRegisterData> table = new TableView<>();
    private final Label hint = new Label();
    private final Button add = new Button(text("plugin.meters.register.new", "Zählwerk hinzufügen", "Add register"));
    private final Button edit = new Button(text("plugin.meters.register.edit", "Bearbeiten", "Edit"));
    private final Button delete = new Button(text("dialog.ui.delete", "Löschen", "Delete"));
    private final Button takeOver = new Button(text("plugin.meters.register.takeover", "Aus Datenquelle übernehmen", "Take over from data source"));
    private boolean canEdit;

    public MeterRegistersSection(JEVisDataSource ds, JEVisObject meter) {
        super(8);
        this.ds = ds;
        this.meter = meter;

        TableColumn<MeterRegisterData, String> nameColumn = column(text("newobject.name.label", "Name", "Name"), 130, r -> {
            String name = r.getName();
            if (r.isMain()) name += " (" + text("plugin.meters.register.main", "Hauptzählwerk", "main register") + ")";
            if (r.isDuplicate()) name += " – " + text("plugin.meters.register.duplicate", "doppelt, wird ignoriert", "duplicate, ignored");
            return name;
        });
        TableColumn<MeterRegisterData, String> codeColumn = column(text("plugin.meters.register.code.short", "Code", "Code"), 90,
                r -> r.getCode() == null ? "" : r.getCode());
        TableColumn<MeterRegisterData, String> kindColumn = column(text("plugin.meters.register.kind", "Art", "Kind"), 100,
                r -> kindLabel(r.getKind()));
        TableColumn<MeterRegisterData, String> countsColumn = column(text("plugin.meters.register.counts.short", "Verbrauch", "Consumption"), 80,
                r -> r.isCountsToConsumption() ? text("plugin.meters.register.yes", "Ja", "Yes") : text("plugin.meters.register.no", "Nein", "No"));
        TableColumn<MeterRegisterData, String> rowColumn = column(text("plugin.meters.register.row", "Datenreihe", "Data row"), 140,
                r -> r.getRow() != null ? r.getRow().getName()
                        : (r.getRowId() != null ? "#" + r.getRowId() : text("plugin.meters.register.norow", "Keine Datenreihe", "No data row")));
        TableColumn<MeterRegisterData, String> lastColumn = column(text("plugin.meters.register.last", "Letzter Wert", "Last value"), 110,
                MeterRegisterData::lastValueText);
        lastColumn.setStyle("-fx-alignment: CENTER-RIGHT;");
        table.getColumns().addAll(List.of(nameColumn, codeColumn, kindColumn, countsColumn, rowColumn, lastColumn));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label(text("plugin.meters.register.empty",
                "Keine Zählwerke – die Messstelle hat nur die Datenreihe der Online-ID.",
                "No registers – the meter only has the data row of its Online ID.")));
        table.setPrefHeight(190);
        table.setRowFactory(view -> {
            TableRow<MeterRegisterData> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty() && !edit.isDisabled() && edit.isVisible()) editSelected();
            });
            return row;
        });

        hint.setWrapText(true);
        hint.getStyleClass().add("suc-form-hint");
        hint.setVisible(false);
        hint.setManaged(false);

        add.setOnAction(event -> openDialog(null));
        edit.setOnAction(event -> editSelected());
        delete.setOnAction(event -> deleteSelected());
        takeOver.setOnAction(event -> takeOver());
        delete.getStyleClass().add("danger");
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> updateButtons());

        HBox buttons = new HBox(8, add, edit, delete, takeOver);
        buttons.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(table, hint, buttons);
        VBox.setVgrow(table, Priority.ALWAYS);

        try {
            canEdit = ds.getCurrentUser().canCreate(meter.getID(), JC.MeterRegister.name) && ds.getCurrentUser().canWrite(meter.getID())
                    && ds.getJEVisClass(JC.MeterRegister.name) != null;
        } catch (Exception e) {
            logger.error("Could not check the rights on {}", meter.getID(), e);
            canEdit = false;
        }
        /* without the rights the editing controls are hidden, as the form hides "Speichern" */
        for (Button button : List.of(add, takeOver)) {
            button.setVisible(canEdit);
            button.setManaged(canEdit);
        }
        reload();
    }

    private TableColumn<MeterRegisterData, String> column(String title, double width, java.util.function.Function<MeterRegisterData, String> value) {
        TableColumn<MeterRegisterData, String> column = new TableColumn<>(title);
        column.setPrefWidth(width);
        column.setCellValueFactory(features -> new ReadOnlyStringWrapper(value.apply(features.getValue())));
        return column;
    }

    /**
     * Reads the registers of the meter again.
     */
    public void reload() {
        List<MeterRegisterData> registers = MeterRegisterData.load(ds, meter);
        table.getItems().setAll(registers);
        boolean split = registers.stream().anyMatch(r -> !r.isDuplicate() && r.isCountsToConsumption()
                && (r.getKind() == MeterRegisters.Kind.HT || r.getKind() == MeterRegisters.Kind.NT));
        boolean total = registers.stream().anyMatch(r -> !r.isDuplicate() && r.isCountsToConsumption() && r.getKind() == MeterRegisters.Kind.TOTAL);
        hint.setText(text("plugin.meters.register.double",
                "HT/NT und das Gesamtzählwerk zählen beide zum Verbrauch – er wird doppelt gezählt.",
                "HT/NT and the total register both count to the consumption – it is counted twice."));
        hint.setVisible(split && total);
        hint.setManaged(split && total);
        updateButtons();
    }

    private void updateButtons() {
        MeterRegisterData selected = table.getSelectionModel().getSelectedItem();
        boolean write = false;
        boolean remove = false;
        if (selected != null) {
            try {
                write = ds.getCurrentUser().canWrite(selected.getObject().getID());
                remove = ds.getCurrentUser().canDelete(selected.getObject().getID());
            } catch (Exception e) {
                logger.error(e);
            }
        }
        /* edit and delete are shown when the user could change some register, enabled per selection */
        boolean any = canEdit || table.getItems().stream().anyMatch(r -> {
            try {
                return ds.getCurrentUser().canWrite(r.getObject().getID());
            } catch (Exception e) {
                return false;
            }
        });
        edit.setVisible(any);
        edit.setManaged(any);
        delete.setVisible(any);
        delete.setManaged(any);
        edit.setDisable(!write);
        delete.setDisable(!remove);
    }

    private void editSelected() {
        MeterRegisterData selected = table.getSelectionModel().getSelectedItem();
        if (selected != null) openDialog(selected);
    }

    private void openDialog(MeterRegisterData register) {
        MeterRegisterDialog dialog = new MeterRegisterDialog(ds, meter, register, new ArrayList<>(table.getItems()));
        dialog.showAndWait();
        if (dialog.getSaved() != null) reload();
    }

    private void deleteSelected() {
        MeterRegisterData selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        if (!Confirm.ask(String.format(text("plugin.meters.register.delete.question", "Zählwerk „%s“ löschen?", "Delete register “%s”?"), selected.getName()),
                text("plugin.meters.register.delete.consequence", "Das Zählwerk kommt in den Papierkorb. Die Datenreihe bleibt erhalten.",
                        "The register moves to the recycle bin. The data row is kept."),
                text("dialog.ui.delete", "Löschen", "Delete"), true)) return;
        try {
            selected.getObject().delete();
            ValueFormat.invalidateCache(ds);
            Notify.success(text("plugin.meters.register.deleted", "Zählwerk gelöscht", "Register deleted"));
        } catch (Exception e) {
            logger.error("Could not delete register {}", selected.getObject().getID(), e);
            Notify.error(text("dialog.ui.error.generic", "Das hat nicht geklappt. Verbindung prüfen und erneut versuchen.",
                    "That did not work. Check the connection and try again."));
        }
        reload();
    }

    private void takeOver() {
        List<MeterRegisterData> registers = new ArrayList<>(table.getItems());
        takeOver.setDisable(true);
        Task<List<MeterRegisterCandidates.Candidate>> task = new Task<>() {
            @Override
            protected List<MeterRegisterCandidates.Candidate> call() throws Exception {
                return MeterRegisterCandidates.find(ds, meter, registers);
            }
        };
        task.setOnSucceeded(event -> {
            takeOver.setDisable(false);
            List<MeterRegisterCandidates.Candidate> candidates = task.getValue();
            if (candidates.isEmpty()) {
                Notify.info(text("plugin.meters.register.takeover.none",
                        "Keine weiteren Kanäle gefunden. Die Online-ID muss auf eine Datenreihe zeigen, die ein Kanal einer Datenquelle schreibt.",
                        "No further channels found. The Online ID must point to a data row written by a channel of a data source."));
                return;
            }
            showCandidates(candidates);
        });
        task.setOnFailed(event -> {
            takeOver.setDisable(false);
            logger.error("Could not search the data sources of {}", meter.getID(), task.getException());
            Notify.error(text("dialog.ui.error.generic", "Das hat nicht geklappt. Verbindung prüfen und erneut versuchen.",
                    "That did not work. Check the connection and try again."));
        });
        Thread thread = new Thread(task, "meter-register-candidates");
        thread.setDaemon(true);
        thread.start();
    }

    private void showCandidates(List<MeterRegisterCandidates.Candidate> candidates) {
        SucDialog<ButtonType> dialog = new SucDialog<>(text("plugin.meters.register.takeover", "Aus Datenquelle übernehmen", "Take over from data source"),
                text("plugin.meters.register.takeover.description",
                        "Kanäle neben dem Kanal dieser Messstelle. Gleiches Gerät ist vorausgewählt.",
                        "Channels next to the channel of this meter. The same device is preselected."),
                SucDialog.Size.L);
        GridPane grid = new GridPane();
        grid.setHgap(16);
        grid.setVgap(8);
        grid.setPadding(new Insets(8, 20, 20, 20));
        String[] headers = {"", text("newobject.name.label", "Name", "Name"), text("plugin.meters.register.code.short", "Code", "Code"),
                text("plugin.meters.register.kind", "Art", "Kind"), text("plugin.meters.register.row", "Datenreihe", "Data row"),
                text("plugin.meters.register.channel", "Kanal", "Channel"), text("plugin.meters.register.match", "Zuordnung", "Match")};
        for (int i = 0; i < headers.length; i++) {
            Label header = new Label(headers[i]);
            header.getStyleClass().add("suc-form-label");
            grid.add(header, i, 0);
        }
        Map<CheckBox, MeterRegisterCandidates.Candidate> boxes = new LinkedHashMap<>();
        int row = 1;
        for (MeterRegisterCandidates.Candidate candidate : candidates) {
            CheckBox box = new CheckBox();
            box.setSelected(candidate.getMatch() == MeterRegisters.Match.DEVICE);
            boxes.put(box, candidate);
            String name = candidate.getName();
            if (candidate.isMain()) name += " (" + text("plugin.meters.register.main", "Hauptzählwerk", "main register") + ")";
            String rowText = candidate.getRowName() + (candidate.getUnit() == null || candidate.getUnit().isEmpty() ? "" : " [" + candidate.getUnit() + "]");
            grid.addRow(row++, box, new Label(name), new Label(candidate.getCode() == null ? "" : candidate.getCode()),
                    new Label(kindLabel(candidate.getKind())), new Label(rowText), new Label(candidate.getChannelName()),
                    new Label(candidate.getMatch() == MeterRegisters.Match.DEVICE
                            ? text("plugin.meters.register.match.device", "gleiches Gerät", "same device")
                            : text("plugin.meters.register.match.source", "gleiche Datenquelle", "same data source")));
        }
        dialog.setBody(grid);
        ButtonType create = dialog.addFormPrimary(text("plugin.meters.register.takeover.create", "Zählwerke anlegen", "Create registers"));
        dialog.addCancel();
        Button createButton = (Button) dialog.getDialogPane().lookupButton(create);
        createButton.addEventFilter(ActionEvent.ACTION, event -> {
            if (boxes.keySet().stream().noneMatch(CheckBox::isSelected)) {
                Notify.error(text("plugin.meters.register.takeover.select", "Mindestens einen Kanal auswählen.", "Select at least one channel."));
                event.consume();
            }
        });
        if (dialog.showAndWait().orElse(null) != create) return;

        int created = 0;
        try {
            JEVisClass registerClass = ds.getJEVisClass(JC.MeterRegister.name);
            DateTime now = DateTime.now();
            for (Map.Entry<CheckBox, MeterRegisterCandidates.Candidate> entry : boxes.entrySet()) {
                if (!entry.getKey().isSelected()) continue;
                MeterRegisterCandidates.Candidate candidate = entry.getValue();
                JEVisObject object = meter.buildObject(candidate.getName(), registerClass);
                if (!object.isAllowedUnder(meter)) continue;
                object.commit();
                if (candidate.getCode() != null) object.getAttribute(JC.MeterRegister.a_Code).buildSample(now, candidate.getCode()).commit();
                object.getAttribute(JC.MeterRegister.a_Kind).buildSample(now, candidate.getKind().name()).commit();
                object.getAttribute(JC.MeterRegister.a_Target).buildSample(now, candidate.getRowId() + ":Value").commit();
                object.getAttribute(JC.MeterRegister.a_CountsToConsumption).buildSample(now, candidate.isCountsToConsumption()).commit();
                created++;
            }
        } catch (Exception e) {
            logger.error("Could not create the registers of {}", meter.getID(), e);
            Notify.error(text("dialog.ui.error.generic", "Das hat nicht geklappt. Verbindung prüfen und erneut versuchen.",
                    "That did not work. Check the connection and try again."));
        }
        ValueFormat.invalidateCache(ds);
        if (created > 0) {
            Notify.success(String.format(text("plugin.meters.register.takeover.done", "%d Zählwerke angelegt", "%d registers created"), created));
        }
        reload();
    }
}
