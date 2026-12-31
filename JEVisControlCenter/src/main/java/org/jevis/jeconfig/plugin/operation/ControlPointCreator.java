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
package org.jevis.jeconfig.plugin.operation;

import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.classes.JC;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.TreeSelectionDialog;
import org.jevis.jeconfig.application.ui.Notify;
import org.jevis.jeconfig.application.ui.SucDialog;
import org.jevis.jeconfig.dialog.Response;
import org.joda.time.DateTime;

import java.util.ArrayList;
import java.util.List;

/**
 * "Als Steuerung anlegen" of the OPC browser (docs/WRITE-BACK.md section 7): a short form that creates a Control Point
 * below a chosen "Steuerungen" directory with Connection (the OPC UA Server object), Address (the node id), Value Type
 * and Data Type prefilled. Limits, labels and rights are set afterwards in the object editor. Needs the create right on
 * the directory.
 */
public final class ControlPointCreator {

    private static final Logger logger = LogManager.getLogger(ControlPointCreator.class);

    private ControlPointCreator() {
    }

    /**
     * @param connection  the OPC UA Server object
     * @param nodeId      the node id ({@code ns=2;s=Setpoint})
     * @param displayName the node's name, the default name of the point
     * @param dataType    the node's OPC UA data type, may be null
     * @return the created point, null if cancelled or failed
     */
    public static JEVisObject create(JEVisDataSource ds, JEVisObject connection, String nodeId, String displayName, String dataType) {
        JEVisClass pointClass;
        JEVisClass directoryClass;
        try {
            pointClass = ds.getJEVisClass(JC.ControlPoint.name);
            directoryClass = ds.getJEVisClass(JC.Directory.ControlPointDirectory.name);
        } catch (Exception e) {
            pointClass = null;
            directoryClass = null;
        }
        if (pointClass == null || directoryClass == null) {
            Notify.error(ControlPointWrite.t("plugin.operation.create.noclass"));
            return null;
        }

        SucDialog<ButtonType> dialog = new SucDialog<>(ControlPointWrite.t("plugin.operation.create.title"),
                ControlPointWrite.t("plugin.operation.create.description"), SucDialog.Size.M);
        TextField name = new TextField(ControlPointDefaults.name(displayName, nodeId));
        Label directoryText = new Label(ControlPointWrite.t("plugin.operation.create.nodirectory"));
        directoryText.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(directoryText, Priority.ALWAYS);
        Button chooseDirectory = new Button(ControlPointWrite.t("plugin.operation.create.choose"));
        ComboBox<String> valueType = new ComboBox<>(FXCollections.observableArrayList(ControlPoint.NUMBER, ControlPoint.BOOLEAN));
        valueType.setConverter(new StringConverter<String>() {
            @Override
            public String toString(String type) {
                return type == null ? "" : ControlPointWrite.t(ControlPoint.BOOLEAN.equals(type)
                        ? "plugin.operation.create.valuetype.boolean" : "plugin.operation.create.valuetype.number");
            }

            @Override
            public String fromString(String string) {
                return null;
            }
        });
        valueType.setValue(ControlPointDefaults.valueType(dataType));
        valueType.setMaxWidth(Double.MAX_VALUE);
        Label target = new Label(connection.getName() + " · " + nodeId
                + (dataType != null ? " · " + dataType : ""));
        target.setWrapText(true);
        Label error = new Label();
        error.setWrapText(true);
        error.setStyle("-fx-text-fill: -color-danger-fg;");
        error.setVisible(false);
        error.setManaged(false);

        final JEVisObject[] directory = new JEVisObject[1];
        JEVisClass dirClass = directoryClass;
        chooseDirectory.setOnAction(e -> {
            List<JEVisClass> filter = new ArrayList<>();
            filter.add(dirClass);
            TreeSelectionDialog select = new TreeSelectionDialog(ds, filter, SelectionMode.SINGLE);
            select.showAndWait();
            if (select.getResponse() != Response.OK) return;
            for (JEVisObject object : select.getTreeView().getSelectedObjects()) {
                if (object != null && JC.Directory.ControlPointDirectory.name.equals(className(object))) {
                    directory[0] = object;
                    directoryText.setText(path(object));
                }
            }
        });

        VBox body = new VBox(6,
                new Label(ControlPointWrite.t("plugin.operation.create.name")), name,
                new Label(ControlPointWrite.t("plugin.operation.create.directory")), new HBox(8, directoryText, chooseDirectory),
                new Label(ControlPointWrite.t("plugin.operation.create.valuetype")), valueType,
                new Label(ControlPointWrite.t("plugin.operation.create.target")), target,
                error);
        dialog.setBody(body);
        ButtonType createType = new ButtonType(ControlPointWrite.t("plugin.operation.create.action"), ButtonBar.ButtonData.OK_DONE);
        Button create = dialog.addPrimary(createType);
        dialog.addCancel();
        final JEVisObject[] created = new JEVisObject[1];
        JEVisClass cls = pointClass;
        create.addEventFilter(ActionEvent.ACTION, event -> {
            String problem = null;
            if (name.getText() == null || name.getText().trim().isEmpty()) {
                problem = ControlPointWrite.t("plugin.operation.create.error.name");
            } else if (directory[0] == null) {
                problem = ControlPointWrite.t("plugin.operation.create.error.directory");
            } else if (!canCreate(ds, directory[0])) {
                problem = ControlPointWrite.t("plugin.operation.create.error.right");
            }
            if (problem == null) {
                try {
                    created[0] = build(directory[0], cls, name.getText().trim(), connection, nodeId, valueType.getValue(),
                            ControlPointDefaults.opcDataType(dataType));
                } catch (Exception ex) {
                    logger.error("Could not create the control point", ex);
                    problem = ControlPointWrite.t("plugin.operation.create.error.failed", String.valueOf(ex.getMessage()));
                }
            }
            if (problem != null) {
                error.setText(problem);
                error.setVisible(true);
                error.setManaged(true);
                event.consume();
            }
        });
        dialog.showAndWait();
        if (created[0] != null) {
            Notify.success(ControlPointWrite.t("plugin.operation.create.done", created[0].getName()));
        }
        return created[0];
    }

    private static boolean canCreate(JEVisDataSource ds, JEVisObject directory) {
        try {
            JEVisUser user = ds.getCurrentUser();
            return user.isSysAdmin() || user.canCreate(directory.getID(), JC.ControlPoint.name);
        } catch (Exception e) {
            return false;
        }
    }

    private static JEVisObject build(JEVisObject directory, JEVisClass pointClass, String name, JEVisObject connection,
                                     String nodeId, String valueType, String dataType) throws JEVisException {
        JEVisObject point = directory.buildObject(name, pointClass);
        point.commit();
        DateTime now = new DateTime();
        set(point, JC.ControlPoint.a_Connection, String.valueOf(connection.getID()), now);
        set(point, JC.ControlPoint.a_Address, nodeId, now);
        set(point, JC.ControlPoint.a_ValueType, valueType != null ? valueType : ControlPoint.NUMBER, now);
        if (dataType != null) set(point, JC.ControlPoint.a_DataType, dataType, now);
        return point;
    }

    private static void set(JEVisObject object, String attribute, Object value, DateTime ts) throws JEVisException {
        JEVisAttribute att = object.getAttribute(attribute);
        if (att == null) {
            logger.warn("Control point {} has no attribute {}", object.getID(), attribute);
            return;
        }
        att.buildSample(ts, value).commit();
    }

    private static String className(JEVisObject object) {
        try {
            return object.getJEVisClassName();
        } catch (Exception e) {
            return null;
        }
    }

    private static String path(JEVisObject object) {
        List<String> names = new ArrayList<>();
        JEVisObject current = object;
        try {
            for (int i = 0; current != null && i < 6; i++) {
                names.add(0, current.getName());
                List<JEVisObject> parents = current.getParents();
                current = parents == null || parents.isEmpty() ? null : parents.get(0);
            }
        } catch (Exception e) {
            /* the names so far */
        }
        return String.join(" / ", names);
    }
}
