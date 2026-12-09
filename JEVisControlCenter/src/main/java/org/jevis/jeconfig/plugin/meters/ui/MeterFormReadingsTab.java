/**
 * Copyright (C) JEVis contributors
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

import javafx.scene.control.DatePicker;
import org.jevis.jeconfig.application.control.TimePicker;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.classes.JC;
import org.jevis.commons.constants.EnterDataTypes;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.object.plugin.TargetHelper;
import org.jevis.jeconfig.application.control.DataTypeBox;
import org.jevis.jeconfig.application.control.DayBox;
import org.jevis.jeconfig.application.control.MonthBox;
import org.jevis.jeconfig.application.control.YearBox;
import org.jevis.jeconfig.plugin.meters.data.JEVisTypeWrapper;
import org.jevis.jeconfig.plugin.meters.data.MeterData;
import org.jevis.jeconfig.application.navigation.PluginSidebar;
import org.jevis.jeconfig.application.ui.Confirm;
import org.jevis.jeconfig.application.ui.Notify;
import org.jevis.jeconfig.plugin.meters.data.MeterRegisterData;
import org.joda.time.DateTime;

import java.time.LocalDate;
import java.time.LocalTime;


public class MeterFormReadingsTab extends Tab implements MeterFormTab {

    private static final Logger logger = LogManager.getLogger(MeterForm.class);

    private final MeterData meterData;
    private final JEVisDataSource ds;
    private final GridPane gridPane = new GridPane();
    private final DataTypeBox dataTypeBox = new DataTypeBox();
    private final YearBox yearBox = new YearBox(null);
    private final DayBox dayBox = new DayBox();
    private final MonthBox monthBox = new MonthBox();
    private final DatePicker datePicker = new DatePicker(LocalDate.now());
    private final TimePicker timePicker = new TimePicker(LocalTime.of(0, 0, 0));

    private final Label dateLabel = new Label(I18n.getInstance().getString("graph.dialog.column.timestamp"));
    private final TargetHelper targetHelper;

    private TextField oldMainValue;
    private TextField newMainValue;
    /* R05: old/new reading per further read register: register -> {old, new} */
    private final java.util.Map<MeterRegisterData, TextField[]> registerFields = new java.util.LinkedHashMap<>();

    public MeterFormReadingsTab(MeterData meterData, JEVisDataSource ds, String name) throws JEVisException {

        super(name);
        this.meterData = meterData;
        this.ds = ds;

        setContent(gridPane);


        JEVisTypeWrapper targetType = new JEVisTypeWrapper(getJEVisType(JC.MeasurementInstrument.a_OnlineID));
        this.targetHelper = createTargetHelper(targetType);


        gridPane.addRow(0, dataTypeBox);

        setMeterValueTimeIntervall(dataTypeBox.getValue());
        buildReplaceMeterDialog();

        replacementGridPane(true);


    }

    private DateTime getDate(EnterDataTypes enterDataTypes) {
        DateTime ts = null;
        Integer year = yearBox.getSelectionModel().getSelectedItem();
        Integer month = monthBox.getSelectionModel().getSelectedIndex() + 1;
        Integer day = dayBox.getSelectionModel().getSelectedItem();

        switch (enterDataTypes) {
            case YEAR:
                ts = new DateTime(year,
                        1,
                        1,
                        0, 0, 0);
                break;
            case MONTH:
                ts = new DateTime(year,
                        month,
                        1,
                        0, 0, 0);
                break;
            case DAY:
                ts = new DateTime(year,
                        month,
                        day,
                        0, 0, 0);
                break;
            case SPECIFIC_DATETIME:
                ts = new DateTime(
                        datePicker.valueProperty().get().getYear(),
                        datePicker.valueProperty().get().getMonthValue(),
                        datePicker.valueProperty().get().getDayOfMonth(),
                        timePicker.valueProperty().get().getHour(),
                        timePicker.valueProperty().get().getMinute(),
                        timePicker.valueProperty().get().getSecond());
                break;
        }
        return ts;
    }

    private void setMeterValueTimeIntervall(EnterDataTypes enterDataTypes) {
        switch (enterDataTypes) {
            case YEAR:
                Platform.runLater(() -> gridPane.getChildren().removeAll(dateLabel, datePicker, timePicker, yearBox, monthBox, dayBox));
                Platform.runLater(() -> gridPane.add(yearBox, 1, 1, 3, 1));
                break;
            case MONTH:
                Platform.runLater(() -> gridPane.getChildren().removeAll(dateLabel, datePicker, timePicker, yearBox, monthBox, dayBox));
                Platform.runLater(() -> gridPane.add(yearBox, 1, 1, 1, 1));
                Platform.runLater(() -> gridPane.add(monthBox, 2, 1, 1, 1));
                break;
            case DAY:
                Platform.runLater(() -> gridPane.getChildren().removeAll(dateLabel, datePicker, timePicker, yearBox, monthBox, dayBox));
                Platform.runLater(() -> gridPane.add(yearBox, 1, 1, 1, 1));
                Platform.runLater(() -> gridPane.add(monthBox, 2, 1, 1, 1));
                Platform.runLater(() -> gridPane.add(dayBox, 3, 1, 1, 1));
                break;
            case SPECIFIC_DATETIME:
                Platform.runLater(() -> gridPane.getChildren().removeAll(dateLabel, datePicker, timePicker, yearBox, monthBox, dayBox));
                Platform.runLater(() -> gridPane.addRow(1, dateLabel, datePicker, timePicker));
                break;
        }
    }


    private void replacementGridPane(boolean visible) {
        if (visible) {
            gridPane.setVisible(true);
        } else {
            gridPane.setVisible(false);
        }
    }

    private JEVisType getJEVisType(String string) throws JEVisException {

        JEVisClass jeVisClass = ds.getJEVisClass(JC.MeasurementInstrument.name);
        JEVisType jeVisType = jeVisClass.getType(string);
        return jeVisType;


    }

    private void buildReplaceMeterDialog() {

        gridPane.setPrefHeight(900);
        gridPane.setPrefWidth(800);
        gridPane.setHgap(10);
        gridPane.setVgap(10);
        gridPane.setPadding(new Insets(30, 30, 30, 30));

        Label oldMeter_Label = new Label("Alter Zählerstand");

        Label newMeter_Label = new Label("Neuer Zählerstand");


        TextField oldMeter_Value = new TextField();

        TextField newMeter_Value = new TextField();


        // gridPane.add(gridPane, 0, rowcount, 4, 1);


        gridPane.addRow(4, oldMeter_Label, oldMeter_Value);
        gridPane.addRow(5, newMeter_Label, newMeter_Value);
        this.oldMainValue = oldMeter_Value;
        this.newMainValue = newMeter_Value;
        addRegisterRows(6);


        dataTypeBox.valueProperty().addListener((observableValue, enterDataTypes, t1) -> {
            setMeterValueTimeIntervall(t1);

        });


    }

    /**
     * R05: one old/new reading pair per read register of the meter other than the main register (row of the
     * "Online ID"), written like the main row on commit.
     */
    private void addRegisterRows(int firstRow) {
        Long mainRow = MeterRegisterData.mainRowId(meterData.getJeVisObject());
        java.util.Set<Long> rows = new java.util.HashSet<>();
        if (mainRow != null) rows.add(mainRow);
        int row = firstRow;
        for (MeterRegisterData register : MeterRegisterData.load(ds, meterData.getJeVisObject())) {
            if (register.isMain() || register.isDuplicate() || register.getRow() == null) continue;
            if (!rows.add(register.getRowId()) || !register.isRead(ds)) continue;
            String title = register.getName() + (register.getCode() == null || register.getCode().isEmpty() ? "" : " (" + register.getCode() + ")");
            String unit = MeterRegisterData.unit(register.getRow());
            if (!unit.isEmpty()) title += " [" + unit + "]";
            Label heading = new Label(title);
            heading.getStyleClass().add("suc-form-label");
            gridPane.add(heading, 0, row++, 2, 1);
            TextField oldValue = new TextField();
            TextField newValue = new TextField();
            gridPane.addRow(row++, new Label(I18n.getInstance().getString("plugin.meters.meterdialog.oldcountervalue")), oldValue);
            gridPane.addRow(row++, new Label(I18n.getInstance().getString("plugin.meters.meterdialog.newcountervalue")), newValue);
            registerFields.put(register, new TextField[]{oldValue, newValue});
        }
    }

    private static Double parseNumber(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            return Double.valueOf(text.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /**
     * @return null when the input can be saved, otherwise the message to show: with a meter exchange (main readings
     * entered) every further read register needs an old and a new reading
     */
    public String validate() {
        if (registerFields.isEmpty()) return null;
        boolean anyEntered = !oldMainValue.getText().trim().isEmpty() || !newMainValue.getText().trim().isEmpty();
        for (TextField[] fields : registerFields.values()) {
            for (TextField field : fields) {
                if (!field.getText().trim().isEmpty()) anyEntered = true;
            }
        }
        if (!anyEntered) return null;
        java.util.List<TextField> all = new java.util.ArrayList<>(java.util.List.of(oldMainValue, newMainValue));
        registerFields.values().forEach(fields -> all.addAll(java.util.List.of(fields)));
        for (TextField field : all) {
            Double value = parseNumber(field.getText());
            if (value == null) {
                return org.jevis.jeconfig.application.navigation.PluginSidebar.text("plugin.meters.register.exchange.missing",
                        "Zählerstände für alle Zählwerke angeben.", "Readings for all registers required.");
            }
            if (value.isNaN()) {
                return org.jevis.jeconfig.application.navigation.PluginSidebar.text("dialog.ui.error.number", "Bitte eine Zahl eingeben, z. B. 12,5.", "Please enter a number, e.g. 12.5.");
            }
        }
        return null;
    }

    private int getMaxRow() {
        int rowcount = gridPane.getChildren().stream().mapToInt(value -> {
            Integer row = GridPane.getRowIndex(value);
            Integer rowSpan = GridPane.getRowSpan(value);
            return (row == null ? 0 : row) + (rowSpan == null ? 0 : rowSpan - 1);
        }).max().orElse(-1);
        return rowcount;
    }

    private TargetHelper createTargetHelper(JEVisTypeWrapper jeVisTypeWrapper) throws JEVisException {

        JEVisAttribute onlineIdAttribute = meterData.getJeVisObject().getAttribute(jeVisTypeWrapper.getJeVisType());
        TargetHelper targetHelper = new TargetHelper(ds, onlineIdAttribute);
        return targetHelper;

    }


    /**
     * Writes a meter exchange through the web service's exchange ({@code POST web/registers/meters/{id}/exchange}),
     * exactly as the web app: plausibility warnings to confirm ("Trotzdem speichern"), all registers or nothing,
     * dependent rows reset from the exchange, logged as {@code web:meter-exchange}. Runs on the FX thread before the
     * dialog closes.
     *
     * @return true when nothing was to exchange or the exchange was written; false keeps the dialog open
     */
    public boolean exchange() {
        if (!gridPane.isVisible()) return true;
        Double oldMain = parseNumber(oldMainValue.getText());
        Double newMain = parseNumber(newMainValue.getText());
        if (oldMain == null && newMain == null) return true;
        if (!(ds instanceof org.jevis.jeapi.ws.JEVisDataSourceWS)) {
            Notify.error("Meter exchange needs the web service connection.");
            return false;
        }
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("timestamp", getDate(dataTypeBox.getValue()).toString());
        body.put("oldReading", oldMain);
        body.put("newReading", newMain);
        if (!registerFields.isEmpty()) {
            java.util.List<java.util.Map<String, Object>> registers = new java.util.ArrayList<>();
            for (java.util.Map.Entry<MeterRegisterData, TextField[]> entry : registerFields.entrySet()) {
                java.util.Map<String, Object> register = new java.util.LinkedHashMap<>();
                register.put("row", entry.getKey().getRowId());
                register.put("oldReading", parseNumber(entry.getValue()[0].getText()));
                register.put("newReading", parseNumber(entry.getValue()[1].getText()));
                registers.add(register);
            }
            body.put("registers", registers);
        }
        String resource = "web/registers/meters/" + meterData.getJeVisObject().getID() + "/exchange?lang="
                + I18n.getInstance().getLocale().getLanguage();
        try {
            org.jevis.jeapi.ws.JEVisDataSourceWS ws = (org.jevis.jeapi.ws.JEVisDataSourceWS) ds;
            body.put("confirm", false);
            org.jevis.jeapi.ws.JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer(resource, body);
            if (answer.code == 409) {
                StringBuilder warnings = new StringBuilder();
                answer.body.path("warnings").forEach(w -> warnings.append("\u2022 ").append(w.asText()).append('\n'));
                boolean save = Confirm.ask(PluginSidebar.text("plugin.meters.exchange.warnings", "Zählerwechsel trotzdem speichern?", "Save the meter exchange anyway?"),
                        warnings.toString().trim(),
                        PluginSidebar.text("plugin.meters.exchange.saveanyway", "Trotzdem speichern", "Save anyway"), false);
                if (!save) return false;
                body.put("confirm", true);
                answer = ws.postJsonAnswer(resource, body);
            }
            if (answer.code >= 200 && answer.code < 300) {
                /* the written samples are read again from the server next time */
                if (!targetHelper.getObject().isEmpty()) reload(targetHelper.getObject().get(0));
                registerFields.keySet().forEach(register -> reload(register.getRow()));
                return true;
            }
            Notify.error(errorText(answer));
        } catch (JEVisException e) {
            logger.error("Meter exchange failed", e);
            Notify.error(e.getMessage());
        }
        return false;
    }

    private void reload(JEVisObject row) {
        try {
            JEVisAttribute value = row != null ? row.getAttribute("Value") : null;
            if (value != null) ds.reloadAttribute(value);
        } catch (Exception e) {
            logger.warn("Could not reload {}", row, e);
        }
    }

    private static String errorText(org.jevis.jeapi.ws.JEVisDataSourceWS.JsonAnswer answer) {
        StringBuilder text = new StringBuilder();
        answer.body.path("messages").forEach(m -> text.append(text.length() > 0 ? "\n" : "").append(m.asText()));
        if (text.length() == 0 && answer.body.hasNonNull("message")) text.append(answer.body.get("message").asText());
        if (answer.code == 403) {
            return PluginSidebar.text("plugin.meters.exchange.forbidden", "Keine Berechtigung für den Zählerwechsel.", "No permission for the meter exchange.");
        }
        return text.length() > 0 ? text.toString() : "HTTP " + answer.code;
    }

    @Override
    public void commit() {
        /* the meter exchange is written by exchange() before the dialog closes */
    }
}
