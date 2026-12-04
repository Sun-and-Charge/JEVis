/**
 * Copyright (C) JEVis contributors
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
package org.jevis.jeconfig.plugin.alarms;

import javafx.application.Platform;
import javafx.beans.property.*;
import javafx.scene.control.Alert;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.alarm.Alarm;
import org.jevis.commons.alarm.AlarmAcknowledgements;
import org.jevis.commons.alarm.AlarmConfiguration;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.relationship.ObjectRelations;
import org.jevis.commons.unit.UnitManager;
import org.jevis.jeconfig.application.Chart.ChartTools;
import org.joda.time.DateTime;

import java.util.*;

import static org.jevis.jeconfig.application.navigation.PluginSidebar.text;

/**
 * One alarm line of the plugin: the log entries of all shown configurations with the same alarm key
 * ({@link AlarmLines}), acknowledged per alarm in each of its configurations.
 */
public class AlarmRow {

    private static final Logger logger = LogManager.getLogger(AlarmRow.class);
    private final AlarmConfiguration alarmConfiguration;
    /** the configurations that reported the alarm, in the order of {@link AlarmLines.Line#states} */
    private final List<AlarmConfiguration> configurations;
    private final AlarmLines.Line line;
    private final ObjectProperty<DateTime> dateTime;
    private final ObjectProperty<Alarm> alarm;
    private final StringProperty location;
    private final StringProperty configName;
    private final ObjectProperty<JEVisObject> objectName;
    private final DoubleProperty isValue;
    private final DoubleProperty setValue;
    private final StringProperty unit;
    private final StringProperty operator;
    private final IntegerProperty logValue;
    private final DoubleProperty tolerance;
    private final StringProperty alarmType;
    private final BooleanProperty checked;
    private final Boolean isLinkDisabled;
    private final String formatString;

    /**
     * @param configurations the configurations of the line, in the order of its states (at least one)
     * @param formatString   date format of the row's period at the alarm time
     */
    public AlarmRow(ObjectRelations objectRelations, AlarmLines.Line line, List<AlarmConfiguration> configurations,
                    Alarm alarm, String formatString) {
        this.line = line;
        this.configurations = new ArrayList<>(configurations);
        AlarmConfiguration alarmConfiguration = configurations.get(0);
        this.alarmConfiguration = alarmConfiguration;
        this.dateTime = new SimpleObjectProperty<>(this, "dateTime", alarm.getTimeStamp());
        StringJoiner names = new StringJoiner(", ");
        for (AlarmConfiguration configuration : configurations) names.add(configuration.getName());
        this.configName = new SimpleStringProperty(this, "configName", names.toString());
        this.objectName = new SimpleObjectProperty<>(this, "objectName", alarm.getObject());
        this.isLinkDisabled = alarmConfiguration.isLinkDisabled();

        this.isValue = new SimpleDoubleProperty(this, "isValue");
        try {
            if (alarm.getIsValue() != null) this.isValue.set(alarm.getIsValue());
        } catch (Exception e) {
            logger.error(e);
        }

        this.setValue = new SimpleDoubleProperty(this, "setValue");
        try {
            if (alarm.getSetValue() != null) this.setValue.set(alarm.getSetValue());
        } catch (Exception e) {
            logger.error(e);
        }

        this.unit = new SimpleStringProperty(this, "unit");
        try {
            if (alarm.getAttribute() != null)
                unit.set(UnitManager.getInstance().format(alarm.getAttribute().getDisplayUnit()));
        } catch (Exception e) {
            logger.error(e);
        }

        this.operator = new SimpleStringProperty(this, "operator");
        try {
            this.operator.set(alarm.getOperator());
        } catch (Exception e) {
            logger.error(e);
        }

        this.logValue = new SimpleIntegerProperty(this, "logValue");
        try {
            if (alarm.getLogValue() != null) this.logValue.set(alarm.getLogValue());
        } catch (Exception e) {
            logger.error(e);
        }

        this.tolerance = new SimpleDoubleProperty(this, "tolerance");
        try {
            if (alarm.getTolerance() != null) this.tolerance.set(alarm.getTolerance());
        } catch (Exception e) {
            logger.error(e);
        }

        this.alarmType = new SimpleStringProperty(this, "alarmType", alarm.getTranslatedTypeName());
        this.checked = new SimpleBooleanProperty(this, "confirmation", line.checked());
        this.alarm = new SimpleObjectProperty<>(this, "alarm", alarm);

        JEVisDataSource ds = alarmConfiguration.getDs();

        this.formatString = formatString;

        String location = "";

        if (ChartTools.isMultiSite(ds)) {
            location += objectRelations.getObjectPath(alarmConfiguration.getObject());
        }
        if (ChartTools.isMultiDir(ds, alarmConfiguration.getObject())) {
            location += objectRelations.getRelativePath(alarmConfiguration.getObject());
        }

        this.location = new SimpleStringProperty(this, "location", location);
    }

    public Boolean isLinkDisabled() {
        return isLinkDisabled;
    }

    public DateTime getDateTime() {
        return dateTime.get();
    }

    public ObjectProperty<DateTime> dateTimeProperty() {
        return dateTime;
    }

    public String getConfigName() {
        return configName.get();
    }

    public StringProperty configNameProperty() {
        return configName;
    }

    public JEVisObject getObjectName() {
        return objectName.get();
    }

    public ObjectProperty<JEVisObject> objectNameProperty() {
        return objectName;
    }

    public String getLocation() {
        return location.get();
    }

    public StringProperty locationProperty() {
        return location;
    }

    public double getIsValue() {
        return isValue.get();
    }

    public DoubleProperty isValueProperty() {
        return isValue;
    }

    public String getUnit() {
        return unit.get();
    }

    public StringProperty unitProperty() {
        return unit;
    }

    public Alarm getAlarm() {
        return alarm.get();
    }

    public ObjectProperty<Alarm> alarmProperty() {
        return alarm;
    }

    public double getSetValue() {
        return setValue.get();
    }

    public DoubleProperty setValueProperty() {
        return setValue;
    }

    public String getOperator() {
        return operator.get();
    }

    public StringProperty operatorProperty() {
        return operator;
    }

    public int getLogValue() {
        return logValue.get();
    }

    public IntegerProperty logValueProperty() {
        return logValue;
    }

    public double getTolerance() {
        return tolerance.get();
    }

    public DoubleProperty toleranceProperty() {
        return tolerance;
    }

    public String getAlarmType() {
        return alarmType.get();
    }

    public StringProperty alarmTypeProperty() {
        return alarmType;
    }

    public boolean isChecked() {
        return checked.get();
    }

    /**
     * Acknowledges ({@code ack}) or reopens ({@code undo}) this alarm: one sample of "Alarm Acknowledgements" in each
     * configuration of the line the user may confirm; the others are skipped. Shows a warning if none was written.
     */
    public void setChecked(Boolean checked) {
        boolean value = Boolean.TRUE.equals(checked);
        JEVisDataSource ds = alarmConfiguration.getDs();
        DateTime now = new DateTime();
        String account = account(ds);
        int written = 0;
        for (AlarmConfiguration configuration : configurations) {
            if (acknowledge(ds, configuration, value, Collections.singletonList(line.key), now)) {
                AlarmLines.ConfigState state = line.states.get(configuration.getId());
                if (state != null) state.set(value, account, now.getMillis());
                written++;
            }
        }
        this.checked.set(line.checked());
        if (written == 0) {
            Platform.runLater(() -> org.jevis.jeconfig.application.ui.Notify.error(I18n.getInstance().getString("dialog.warning.notallowed")));
        }
    }

    /** @return true if the user may confirm alarms of the configuration (write or execute right) */
    static boolean canConfirm(JEVisDataSource ds, AlarmConfiguration configuration) {
        try {
            long id = configuration.getId();
            return ds.getCurrentUser().canWrite(id) || ds.getCurrentUser().canExecute(id);
        } catch (Exception e) {
            logger.error("Could not check the rights for {}", configuration.getName(), e);
            return false;
        }
    }

    static String account(JEVisDataSource ds) {
        try {
            return ds.getCurrentUser().getAccountName();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Writes one sample of "Alarm Acknowledgements" ({@link AlarmAcknowledgements#actionJson}) at {@code now}.
     *
     * @return false without the right, without the attribute (server without the new class file) or on errors
     */
    static boolean acknowledge(JEVisDataSource ds, AlarmConfiguration configuration, boolean ack,
                               Collection<String> keys, DateTime now) {
        if (keys.isEmpty() || !canConfirm(ds, configuration)) return false;
        try {
            JEVisAttribute attribute = configuration.getObject().getAttribute(AlarmAcknowledgements.ATTRIBUTE);
            if (attribute == null) {
                logger.warn("Configuration {} has no attribute '{}'", configuration.getName(), AlarmAcknowledgements.ATTRIBUTE);
                return false;
            }
            JEVisSample sample = attribute.buildSample(now, AlarmAcknowledgements.actionJson(ack, keys),
                    AlarmAcknowledgements.note(ack, account(ds)));
            sample.commit();
            return true;
        } catch (Exception e) {
            logger.error("Could not acknowledge alarms of {}:{}", configuration.getName(), configuration.getId(), e);
            return false;
        }
    }

    /** @return per configuration "Quittiert von X am dd.MM.yyyy HH:mm" or "Offen", one per line */
    public String getConfirmationDetails() {
        StringBuilder text = new StringBuilder();
        for (AlarmConfiguration configuration : configurations) {
            AlarmLines.ConfigState state = line.states.get(configuration.getId());
            if (text.length() > 0) text.append('\n');
            text.append(configuration.getName()).append(": ").append(stateText(state, configuration));
        }
        return text.toString();
    }

    private static String stateText(AlarmLines.ConfigState state, AlarmConfiguration configuration) {
        if (state == null || !state.checked) return text("plugin.alarms.ack.open", "Offen", "Open");
        String at = state.at != null ? new DateTime(state.at, configuration.getDateTimeZone()).toString("dd.MM.yyyy HH:mm") : "";
        if (state.by == null || state.by.isEmpty()) {
            return String.format(text("plugin.alarms.ack.checked", "Quittiert am %s", "Acknowledged on %s"), at);
        }
        return String.format(text("plugin.alarms.ack.checkedby", "Quittiert von %s am %s", "Acknowledged by %s on %s"), state.by, at);
    }

    AlarmLines.Line getLine() {
        return line;
    }

    List<AlarmConfiguration> getConfigurations() {
        return Collections.unmodifiableList(configurations);
    }

    public BooleanProperty checkedProperty() {
        return checked;
    }

    public String getFormatString() {
        return formatString;
    }

    public AlarmConfiguration getAlarmConfiguration() {
        return alarmConfiguration;
    }
}
