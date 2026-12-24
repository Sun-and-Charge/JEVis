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

import javafx.event.ActionEvent;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.commons.classes.JC;
import org.jevis.commons.object.MeterRegisters;
import org.jevis.commons.object.ValueFormat;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.jevistree.UserSelection;
import org.jevis.jeconfig.application.jevistree.filter.JEVisTreeFilter;
import org.jevis.jeconfig.application.navigation.PluginSidebar;
import org.jevis.jeconfig.application.ui.FormLayout;
import org.jevis.jeconfig.application.ui.Notify;
import org.jevis.jeconfig.application.ui.SucDialog;
import org.jevis.jeconfig.dialog.SelectTargetDialog;
import org.jevis.jeconfig.plugin.meters.data.MeterRegisterData;
import org.joda.time.DateTime;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Creates or edits one register of a meter (R05, class "Meter Register"): name, code, kind, data row (target
 * selection as for "Online ID"), counts to consumption, decimal places and remarks. Saves on the primary button.
 */
public class MeterRegisterDialog extends SucDialog<ButtonType> {

    private static final Logger logger = LogManager.getLogger(MeterRegisterDialog.class);

    private final JEVisDataSource ds;
    private final JEVisObject meter;
    private final MeterRegisterData register;
    private final List<MeterRegisterData> others;

    private final TextField name = new TextField();
    private final TextField code = new TextField();
    private final ComboBox<MeterRegisters.Kind> kind = new ComboBox<>();
    private final Label rowName = new Label();
    private final CheckBox counts = new CheckBox();
    private final TextField decimals = new TextField();
    private final TextArea remarks = new TextArea();
    private Long rowId;
    private boolean countsTouched;
    private JEVisObject saved;

    /**
     * @param register the register to edit, null for a new one
     * @param others   the other registers of the meter (for the default of "Counts to Consumption")
     */
    public MeterRegisterDialog(JEVisDataSource ds, JEVisObject meter, MeterRegisterData register, List<MeterRegisterData> others) {
        super(register == null ? text("plugin.meters.register.new", "Zählwerk hinzufügen", "Add register")
                        : String.format(text("plugin.meters.register.edit.title", "Zählwerk „%s“ bearbeiten", "Edit register “%s”"), register.getName()),
                meter.getName(), Size.M);
        this.ds = ds;
        this.meter = meter;
        this.register = register;
        this.others = others;

        kind.getItems().addAll(MeterRegisters.Kind.values());
        kind.setConverter(new StringConverter<MeterRegisters.Kind>() {
            @Override
            public String toString(MeterRegisters.Kind value) {
                return kindLabel(value);
            }

            @Override
            public MeterRegisters.Kind fromString(String string) {
                return null;
            }
        });

        if (register != null) {
            name.setText(register.getName());
            code.setText(register.getCode() == null ? "" : register.getCode());
            kind.setValue(register.getKind());
            rowId = register.getRowId();
            rowName.setText(register.getRow() != null ? register.getRow().getName() : "");
            counts.setSelected(register.isCountsToConsumption());
            decimals.setText(register.getDecimals() == null ? "" : register.getDecimals().toString());
            remarks.setText(register.getRemarks() == null ? "" : register.getRemarks());
            countsTouched = true;
        } else {
            kind.setValue(MeterRegisters.Kind.OTHER);
            counts.setSelected(defaultCounts(MeterRegisters.Kind.OTHER));
        }
        if (rowName.getText().isEmpty()) setNoRow();

        kind.valueProperty().addListener((o, a, b) -> {
            /* a new register follows the default until the user sets the box himself */
            if (!countsTouched && b != null) counts.setSelected(defaultCounts(b));
            dirtyProperty().set(true);
        });
        counts.setOnAction(event -> {
            countsTouched = true;
            dirtyProperty().set(true);
        });
        name.textProperty().addListener((o, a, b) -> dirtyProperty().set(true));
        code.textProperty().addListener((o, a, b) -> dirtyProperty().set(true));
        decimals.textProperty().addListener((o, a, b) -> dirtyProperty().set(true));
        remarks.textProperty().addListener((o, a, b) -> dirtyProperty().set(true));

        Button choose = new Button("", JEConfig.getSVGImage(Icon.TREE, 18, 18));
        choose.setTooltip(new Tooltip(text("plugin.meters.form.target", "Datenreihe wählen", "Choose data row")));
        choose.setOnAction(event -> chooseRow());
        HBox row = new HBox(8, choose, rowName);
        row.setAlignment(Pos.CENTER_LEFT);

        counts.setText(text("plugin.meters.register.counts", "Zählt zum Verbrauch", "Counts to consumption"));
        counts.setTooltip(new Tooltip(text("plugin.meters.register.counts.tooltip",
                "HT und NT zählen, das Gesamtzählwerk dann nicht – sonst wird doppelt gezählt.",
                "HT and NT count, the total register then does not, otherwise it is counted twice.")));
        remarks.setPrefRowCount(3);
        remarks.setWrapText(true);
        decimals.setPromptText(text("plugin.meters.register.decimals.prompt", "wie die Messstelle", "as the meter"));

        FormLayout form = new FormLayout();
        form.section(text("dialog.ui.form.general", "Allgemein", "General"))
                .add(text("newobject.name.label", "Name", "Name") + " *", name)
                .add(text("plugin.meters.register.code", "Code (OBIS, M-Bus, Index)", "Code (OBIS, M-Bus, index)"), code)
                .add(text("plugin.meters.register.kind", "Art", "Kind"), kind)
                .add(text("plugin.meters.register.row", "Datenreihe", "Data row"), row)
                .addWide("", counts);
        form.collapsed(text("plugin.meters.form.more", "Weitere Angaben", "More details"))
                .add(text("plugin.meters.register.decimals", "Nachkommastellen", "Decimal places"), decimals)
                .addWide(text("plugin.meters.register.remarks", "Bemerkungen", "Remarks"), remarks);
        setBody(form);

        ButtonType save = addFormPrimary(register == null ? text("plugin.meters.register.create", "Anlegen", "Create")
                : text("dialog.ui.save", "Speichern", "Save"));
        addCancel();
        Button saveButton = (Button) getDialogPane().lookupButton(save);
        saveButton.addEventFilter(ActionEvent.ACTION, event -> {
            if (!save()) event.consume();
        });
        dirtyProperty().set(false);
    }

    /**
     * @return the saved register object after "Speichern"/"Anlegen", null otherwise
     */
    public JEVisObject getSaved() {
        return saved;
    }

    private void setNoRow() {
        rowName.setText(text("plugin.meters.register.norow", "Keine Datenreihe", "No data row"));
    }

    private boolean defaultCounts(MeterRegisters.Kind value) {
        List<MeterRegisters.Kind> kinds = new ArrayList<>();
        for (MeterRegisterData other : others) {
            if (register == null || other.getObject() == null || !Objects.equals(other.getObject().getID(), register.getObject().getID())) {
                kinds.add(other.getKind());
            }
        }
        kinds.add(value);
        return MeterRegisters.defaultCounts(value, kinds);
    }

    private void chooseRow() {
        List<JEVisTreeFilter> allFilter = new ArrayList<>();
        JEVisTreeFilter allDataFilter = SelectTargetDialog.buildAllDataFilter();
        allFilter.add(allDataFilter);
        List<UserSelection> openList = new ArrayList<>();
        try {
            if (rowId != null) {
                JEVisObject current = ds.getObject(rowId);
                if (current != null) openList.add(new UserSelection(UserSelection.SelectionType.Object, current));
            }
        } catch (Exception e) {
            logger.debug("Row {} not readable", rowId);
        }
        SelectTargetDialog dialog = new SelectTargetDialog(allFilter, allDataFilter, null, SelectionMode.SINGLE, ds, openList);
        dialog.showAndWait();
        if (dialog.getResponse() != SelectTargetDialog.Response.OK) return;
        for (UserSelection selection : dialog.getUserSelection()) {
            JEVisObject selected = selection.getSelectedObject();
            if (selected == null) continue;
            rowId = selected.getID();
            rowName.setText(selected.getName());
            if (name.getText().trim().isEmpty()) name.setText(selected.getName());
            dirtyProperty().set(true);
            break;
        }
    }

    private boolean save() {
        String newName = name.getText().trim();
        if (newName.isEmpty()) {
            Notify.error(text("dialog.ui.error.name", "Bitte einen Namen eingeben.", "Please enter a name."));
            return false;
        }
        if (newName.length() > 128) {
            Notify.error(text("plugin.meters.register.error.name", "Der Name darf höchstens 128 Zeichen lang sein.", "The name may have at most 128 characters."));
            return false;
        }
        Long places = null;
        String placesText = decimals.getText().trim();
        if (!placesText.isEmpty()) {
            try {
                places = Long.parseLong(placesText);
            } catch (NumberFormatException e) {
                places = -1L;
            }
            if (places < 0 || places > 10) {
                Notify.error(text("plugin.meters.register.error.decimals", "Nachkommastellen: eine ganze Zahl von 0 bis 10 eingeben oder leer lassen.",
                        "Decimal places: enter a whole number from 0 to 10 or leave it empty."));
                return false;
            }
        }
        try {
            JEVisObject object;
            DateTime now = DateTime.now();
            if (register == null) {
                JEVisClass registerClass = ds.getJEVisClass(JC.MeterRegister.name);
                if (registerClass == null || !ds.getCurrentUser().canCreate(meter.getID(), JC.MeterRegister.name)) {
                    Notify.error(text("plugin.meters.register.error.create", "Keine Berechtigung, hier ein Zählwerk anzulegen.", "No permission to create a register here."));
                    return false;
                }
                object = meter.buildObject(newName, registerClass);
                if (!object.isAllowedUnder(meter)) {
                    Notify.error(text("plugin.meters.register.error.create", "Keine Berechtigung, hier ein Zählwerk anzulegen.", "No permission to create a register here."));
                    return false;
                }
                object.commit();
            } else {
                object = register.getObject();
                if (!newName.equals(object.getName())) {
                    object.setName(newName);
                    object.commit();
                }
            }
            boolean isNew = register == null;
            String oldCode = isNew ? "" : nullToEmpty(register.getCode());
            write(object, JC.MeterRegister.a_Code, now, code.getText().trim(), isNew || !oldCode.equals(code.getText().trim()));
            MeterRegisters.Kind newKind = kind.getValue() == null ? MeterRegisters.Kind.OTHER : kind.getValue();
            write(object, JC.MeterRegister.a_Kind, now, newKind.name(), isNew || register.getKind() != newKind);
            String target = rowId == null ? "" : rowId + ":Value";
            write(object, JC.MeterRegister.a_Target, now, target, isNew ? rowId != null : !Objects.equals(rowId, register.getRowId()));
            write(object, JC.MeterRegister.a_CountsToConsumption, now, counts.isSelected(), isNew || register.isCountsToConsumption() != counts.isSelected());
            Integer oldPlaces = isNew ? null : register.getDecimals();
            boolean placesChanged = !Objects.equals(oldPlaces == null ? null : oldPlaces.longValue(), places);
            write(object, JC.MeterRegister.a_DecimalPlaces, now, places == null ? "" : places, isNew ? places != null : placesChanged);
            String oldRemarks = isNew ? "" : nullToEmpty(register.getRemarks());
            write(object, JC.MeterRegister.a_Remarks, now, remarks.getText(), isNew ? !remarks.getText().isEmpty() : !oldRemarks.equals(remarks.getText()));
            ValueFormat.invalidateCache(ds);
            saved = object;
            dirtyProperty().set(false);
            Notify.success(text("plugin.meters.register.saved", "Zählwerk gespeichert", "Register saved"));
            return true;
        } catch (Exception e) {
            logger.error("Could not save the register of {}", meter.getID(), e);
            Notify.error(text("dialog.ui.error.save", "Der Wert konnte nicht gespeichert werden. Verbindung prüfen und erneut versuchen.",
                    "The value could not be saved. Check the connection and try again."));
            return false;
        }
    }

    private static void write(JEVisObject object, String attributeName, DateTime now, Object value, boolean changed) throws Exception {
        if (!changed) return;
        JEVisAttribute attribute = object.getAttribute(attributeName);
        if (attribute == null) {
            logger.warn("Attribute {} missing on {}", attributeName, object.getID());
            return;
        }
        attribute.buildSample(now, value).commit();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /**
     * @return the readable label of a register kind
     */
    static String kindLabel(MeterRegisters.Kind value) {
        if (value == null) return "";
        switch (value) {
            case TOTAL:
                return text("plugin.meters.register.kind.total", "Gesamt", "Total");
            case HT:
                return text("plugin.meters.register.kind.ht", "HT (Hochtarif)", "HT (peak tariff)");
            case NT:
                return text("plugin.meters.register.kind.nt", "NT (Niedertarif)", "NT (off-peak tariff)");
            case ENERGY:
                return text("plugin.meters.register.kind.energy", "Energie", "Energy");
            case VOLUME:
                return text("plugin.meters.register.kind.volume", "Volumen", "Volume");
            case REACTIVE:
                return text("plugin.meters.register.kind.reactive", "Blindenergie", "Reactive energy");
            case FLOW:
                return text("plugin.meters.register.kind.flow", "Durchfluss", "Flow");
            case TEMPERATURE:
                return text("plugin.meters.register.kind.temperature", "Temperatur", "Temperature");
            default:
                return text("plugin.meters.register.kind.other", "Sonstiges", "Other");
        }
    }

    static String text(String key, String german, String english) {
        return PluginSidebar.text(key, german, english);
    }
}
