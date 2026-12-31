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

import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.jeconfig.plugin.dashboard.config2.ConfigTab;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetJson;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetPojo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The setting "Auf Anlage schreiben" of a dashboard input widget (Toggle, Slider, PlusMinus, Value Editor;
 * docs/WRITE-BACK.md section 7): the control point id (widget JSON {@value WidgetJson#CONTROL_POINT}), its settings
 * tab and the loading of the point. Without a point the widget stores a sample in its data row as before.
 */
public final class ControlPointBinding {

    private static final Logger logger = LogManager.getLogger(ControlPointBinding.class);

    private Long pointId;
    private volatile ControlPoint point;

    public ControlPointBinding(WidgetPojo config) {
        this.pointId = config != null ? WidgetJson.controlPoint(config.getJsonNode()) : null;
    }

    /** true if the widget writes to a device */
    public boolean isActive() {
        return pointId != null;
    }

    public Long getPointId() {
        return pointId;
    }

    /** the point as last loaded, null before {@link #load} */
    public ControlPoint getPoint() {
        return point;
    }

    public void toJson(ObjectNode widget) {
        WidgetJson.putControlPoint(widget, pointId);
    }

    /** loads the point in the background and hands it (or null) to the FX thread; nothing if not active */
    public void load(JEVisDataSource ds, Consumer<ControlPoint> onLoaded) {
        if (!isActive()) return;
        Long id = pointId;
        Thread thread = new Thread(() -> {
            ControlPoint loaded = null;
            try {
                OperationClient client = OperationClient.of(ds);
                if (client != null) loaded = client.point(id);
            } catch (Exception e) {
                logger.warn("Could not load control point {}: {}", id, e.getMessage());
            }
            point = loaded;
            ControlPoint result = loaded;
            Platform.runLater(() -> onLoaded.accept(result));
        }, "control-point-load-" + id);
        thread.setDaemon(true);
        thread.start();
    }

    /** writes the value through the point; the widget must be {@link #isActive() active} */
    public void write(JEVisDataSource ds, double value, ControlPointWrite.Listener listener) {
        ControlPointWrite.write(ds, pointId, value, new ControlPointWrite.Listener() {
            @Override
            public void busy(boolean busy) {
                listener.busy(busy);
            }

            @Override
            public void done(boolean written, ControlPoint p, OperationCommand command) {
                if (p != null) point = p;
                listener.done(written, p, command);
            }
        });
    }

    /**
     * "Wert setzen" of the Value Editor with a point: a short form with the value (number with unit and limits, or the
     * two labels of a boolean point), checked like the server before it is written.
     */
    public void askAndWrite(JEVisDataSource ds, ControlPointWrite.Listener listener) {
        if (point == null) {
            load(ds, loaded -> {
                if (loaded != null) {
                    askAndWrite(ds, listener);
                } else {
                    org.jevis.jeconfig.application.ui.Notify.error(ControlPointWrite.t("plugin.operation.error.notfound"));
                }
            });
            return;
        }
        ControlPoint p = point;
        String name = p.name != null ? p.name : "#" + p.id;
        org.jevis.jeconfig.application.ui.SucDialog<ButtonType> dialog = new org.jevis.jeconfig.application.ui.SucDialog<>(
                ControlPointWrite.t("plugin.operation.value.title", name), p.path, org.jevis.jeconfig.application.ui.SucDialog.Size.S);
        Label label = new Label(ControlPointWrite.t("plugin.operation.value.label"));
        Label error = new Label();
        error.getStyleClass().add("suc-field-error");
        error.setStyle("-fx-text-fill: -color-danger-fg;");
        error.setWrapText(true);
        VBox box = new VBox(6, label);
        ChoiceBox<String> bool = new ChoiceBox<>();
        TextField number = new TextField();
        if (p.isBoolean()) {
            bool.getItems().addAll(p.labelOn, p.labelOff);
            Boolean current = ControlPointValues.toBoolean(p.setpoint);
            bool.getSelectionModel().select(current != null && !current ? 1 : 0);
            box.getChildren().add(bool);
        } else {
            Double current = p.setpointNumber();
            if (current != null) number.setText(ControlPointValues.number(current, ControlPointWrite.locale()));
            number.setPromptText(limits(p));
            Label hint = new Label(limits(p));
            hint.setStyle("-fx-opacity: 0.75;");
            box.getChildren().addAll(number, hint);
        }
        box.getChildren().add(error);
        error.setVisible(false);
        error.setManaged(false);
        dialog.setBody(box);
        ButtonType set = new ButtonType(ControlPointWrite.t("plugin.operation.confirm.action"), ButtonBar.ButtonData.OK_DONE);
        Button setButton = dialog.addPrimary(set);
        dialog.addCancel();
        final double[] value = new double[1];
        setButton.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            if (p.isBoolean()) {
                value[0] = bool.getSelectionModel().getSelectedIndex() == 1 ? 0 : 1;
                return;
            }
            Double typed = org.jevis.jeconfig.dialog.WebApi.parse(number.getText());
            String check = typed == null ? ControlPointValues.NOT_A_NUMBER : ControlPointValues.check(p, typed);
            if (check != null) {
                error.setText(ControlPointWrite.checkText(p, check));
                error.setVisible(true);
                error.setManaged(true);
                event.consume();
                return;
            }
            value[0] = typed;
        });
        Platform.runLater(p.isBoolean() ? bool::requestFocus : number::requestFocus);
        if (dialog.showAndWait().map(r -> r == set).orElse(false)) {
            write(ds, value[0], listener);
        }
    }

    /** "16 °C – 24 °C, Schritt 0,5" for the hint of the value form */
    private static String limits(ControlPoint p) {
        List<String> parts = new ArrayList<>();
        java.util.Locale locale = ControlPointWrite.locale();
        if (p.min != null || p.max != null) {
            parts.add((p.min != null ? ControlPointValues.display(p, String.valueOf(p.min), locale) : "…") + " – "
                    + (p.max != null ? ControlPointValues.display(p, String.valueOf(p.max), locale) : "…"));
        }
        if (p.step != null && p.step > 0) {
            parts.add(ControlPointWrite.t("plugin.operation.value.step", ControlPointValues.display(p, String.valueOf(p.step), locale)));
        }
        return String.join(", ", parts);
    }

    /**
     * The settings tab: a check box "Auf Anlage schreiben" and the choice of a control point the user can read (path /
     * name), loaded in the background.
     */
    public Tab configTab(JEVisDataSource ds) {
        return new SettingsTab(ds);
    }

    private final class SettingsTab extends Tab implements ConfigTab {
        private final CheckBox enabled = new CheckBox(ControlPointWrite.t("plugin.operation.widget.enable"));
        private final ComboBox<ControlPoint> choice = new ComboBox<>();
        private final Label status = new Label();

        SettingsTab(JEVisDataSource ds) {
            super(ControlPointWrite.t("plugin.operation.widget.tab"));
            setClosable(false);
            Label intro = new Label(ControlPointWrite.t("plugin.operation.widget.intro"));
            intro.setWrapText(true);
            Label choiceLabel = new Label(ControlPointWrite.t("plugin.operation.widget.point"));
            choice.setMaxWidth(Double.MAX_VALUE);
            choice.setConverter(new StringConverter<ControlPoint>() {
                @Override
                public String toString(ControlPoint p) {
                    return p == null ? "" : p.label();
                }

                @Override
                public ControlPoint fromString(String string) {
                    return null;
                }
            });
            choice.disableProperty().bind(enabled.selectedProperty().not());
            choiceLabel.disableProperty().bind(enabled.selectedProperty().not());
            status.setWrapText(true);
            enabled.setSelected(pointId != null);
            VBox box = new VBox(8, intro, enabled, choiceLabel, choice, status);
            box.setPadding(new Insets(12));
            box.setFillWidth(true);
            setContent(box);
            OperationClient client = OperationClient.of(ds);
            if (client == null) {
                enabled.setDisable(!enabled.isSelected());
                status.setText(ControlPointWrite.t("plugin.operation.error.nows"));
                return;
            }
            status.setText(ControlPointWrite.t("plugin.operation.widget.loading"));
            Thread thread = new Thread(() -> {
                List<ControlPoint> points = new ArrayList<>();
                String error = null;
                try {
                    points.addAll(client.points());
                } catch (Exception e) {
                    logger.warn("Could not list the control points: {}", e.getMessage());
                    error = ControlPointWrite.t("plugin.operation.error.request", String.valueOf(e.getMessage()));
                }
                String shown = error;
                Platform.runLater(() -> fill(points, shown));
            }, "control-point-list");
            thread.setDaemon(true);
            thread.start();
        }

        private void fill(List<ControlPoint> points, String error) {
            choice.setItems(FXCollections.observableArrayList(points));
            ControlPoint selected = null;
            for (ControlPoint p : points) if (pointId != null && p.id == pointId) selected = p;
            if (selected != null) {
                choice.getSelectionModel().select(selected);
            } else if (pointId != null && error == null) {
                status.setText(ControlPointWrite.t("plugin.operation.widget.missing", String.valueOf(pointId)));
                return;
            }
            if (error != null) {
                status.setText(error);
            } else if (points.isEmpty()) {
                status.setText(ControlPointWrite.t("plugin.operation.widget.none"));
            } else {
                status.setText("");
            }
        }

        @Override
        public void commitChanges() {
            if (!enabled.isSelected()) {
                pointId = null;
                point = null;
                return;
            }
            ControlPoint selected = choice.getValue();
            /* a point that is not listed (no read right now, server not reachable) stays as it was */
            if (selected != null) {
                pointId = selected.id;
                point = selected;
            }
        }
    }
}
