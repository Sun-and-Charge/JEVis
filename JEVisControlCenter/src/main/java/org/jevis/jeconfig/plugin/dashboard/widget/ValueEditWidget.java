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
package org.jevis.jeconfig.plugin.dashboard.widget;

import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisSample;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.Chart.data.ChartDataRow;
import org.jevis.jeconfig.application.tools.ColorHelper;
import org.jevis.jeconfig.dialog.EnterDataDialog;
import org.jevis.jeconfig.plugin.dashboard.DashboardControl;
import org.jevis.jeconfig.plugin.dashboard.config2.*;
import org.jevis.jeconfig.plugin.dashboard.datahandler.DataModelDataHandler;
import org.jevis.jeconfig.plugin.dashboard.datahandler.DataModelWidget;
import org.jevis.jeconfig.plugin.operation.ControlPoint;
import org.jevis.jeconfig.plugin.operation.ControlPointBinding;
import org.jevis.jeconfig.plugin.operation.ControlPointValues;
import org.jevis.jeconfig.plugin.operation.ControlPointWrite;
import org.jevis.jeconfig.plugin.operation.OperationCommand;
import org.joda.time.DateTime;
import org.joda.time.Interval;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ValueEditWidget extends Widget implements DataModelWidget {

    private static final Logger logger = LogManager.getLogger(ValueEditWidget.class);
    public static String WIDGET_ID = "Value Editor";
    private final TextField labelValue = new TextField();
    private final Label labelTimeStamp = new Label();
    private static final DateTimeFormatter fmt = DateTimeFormat.forPattern("yyyy-MM-dd HH:mm");
    //private DataModelDataHandler sampleHandler;
    private final NumberFormat nf = NumberFormat.getInstance();
    private final DoubleProperty displayedSample = new SimpleDoubleProperty(Double.NaN);
    private Limit limit;
    private Interval lastInterval = null;
    private EnterDataDialog enterDataDialog = null;
    private final Button addButton = new Button("", JEConfig.getSVGImage(Icon.PLUS_CIRCLE, 34, 34));
    private final boolean forceLastValue = true;
    private JEVisSample lastSample = null;
    private Boolean customWorkday = true;
    /** "Auf Anlage schreiben" (tender point 14): with a control point a click sets the value on the device */
    private final ControlPointBinding controlPoint;


    public ValueEditWidget(DashboardControl control, WidgetPojo config) {
        super(control, config);
        controlPoint = new ControlPointBinding(config);
    }


    @Override
    public WidgetPojo createDefaultConfig() {
        WidgetPojo widgetPojo = new WidgetPojo();
        widgetPojo.setTitle(I18n.getInstance().getString("plugin.dashboard.valuewidget.newname"));
        widgetPojo.setType(typeID());
        widgetPojo.setSize(new Size(control.getActiveDashboard().yGridInterval * 1, control.getActiveDashboard().xGridInterval * 6));


        return widgetPojo;
    }


    @Override
    public void updateData(Interval interval) {
        logger.debug("Value.Update: {}", interval);
        lastInterval = interval;
        if (controlPoint.isActive()) {
            /* the value of the device: the setpoint of the control point */
            controlPoint.load(getDataSource(), this::showControlPoint);
            return;
        }
        //setCurrentInterval(interval);

        Platform.runLater(() -> {
            showAlertOverview(false, "");
        });

        if (sampleHandler == null || sampleHandler.getChartDataRows().isEmpty()) {
            return;
        } else {
            showProgressIndicator(true);
        }


        Platform.runLater(() -> {
            this.labelValue.setText(I18n.getInstance().getString("plugin.dashboard.loading"));
        });

        String widgetUUID = "-1";

        this.nf.setMinimumFractionDigits(this.config.getDecimals());
        this.nf.setMaximumFractionDigits(this.config.getDecimals());

        try {
            widgetUUID = getConfig().getUuid() + "";

            if (forceLastValue) {
                try {
                    lastSample = sampleHandler.getChartDataRows().get(0).getAttribute().getLatestSample();
                } catch (Exception ex) {
                    logger.error("Failed to get last sample for value edit widget", ex);
                }
            } else {
                this.sampleHandler.setAutoAggregation(true);
                this.sampleHandler.update(interval);

                if (!this.sampleHandler.getChartDataRows().isEmpty()) {
                    ChartDataRow dataModel = this.sampleHandler.getChartDataRows().get(0);
                    dataModel.setCustomWorkDay(customWorkday);
                    List<JEVisSample> results = dataModel.getSamples();
                    lastSample = results.get(results.size() - 1);
                }
            }

            if (lastSample != null) {
                String unit = lastSample.getUnit().toString();
                displayedSample.setValue(lastSample.getValueAsDouble());
                enterDataDialog.setSample(lastSample);

                Platform.runLater(() -> {
                    try {
                        this.labelValue.setText((this.nf.format(displayedSample.get())) + " " + unit);
                        labelTimeStamp.setText(fmt.print(lastSample.getTimestamp()));
                    } catch (Exception ex) {
                        logger.error(ex);
                    }
                });
            } else {
                Platform.runLater(() -> {
                    this.labelValue.setText("-");
                    labelTimeStamp.setText("-");
                });

                displayedSample.set(Double.NaN);//or NaN?
            }

        } catch (Exception ex) {
            logger.error("Error while updating ValueWidget: [ID:{}]:{}", widgetUUID, ex);
            Platform.runLater(() -> {
                this.labelValue.setText("error");
                showAlertOverview(true, ex.getMessage());
            });
        }

        Platform.runLater(() -> showProgressIndicator(false));
    }


    @Override
    public DataModelDataHandler getDataHandler() {
        return this.sampleHandler;
    }

    @Override
    public void setDataHandler(DataModelDataHandler dataHandler) {
        this.sampleHandler = dataHandler;
    }

    @Override
    public void setCustomWorkday(Boolean customWorkday) {
        this.customWorkday = customWorkday;
    }

    @Override
    public void debug() {
        this.sampleHandler.debug();
    }

    @Override
    public void updateLayout() {

    }

    @Override
    public void openConfig() {
//        System.out.println("The Thread name is0 " + Thread.currentThread().getName());
        WidgetConfigDialog widgetConfigDialog = new WidgetConfigDialog(this);
        widgetConfigDialog.addGeneralTabsDataModel(this.sampleHandler);
        sampleHandler.setAutoAggregation(true);

        logger.error("Value.openConfig() [{}] limit ={}", config.getUuid(), limit);
        if (limit != null) {
            widgetConfigDialog.addTab(limit.getConfigTab());
        }
        widgetConfigDialog.addTab(controlPoint.configTab(getDataSource()));
        widgetConfigDialog.requestFirstTabFocus();

        Optional<ButtonType> result = widgetConfigDialog.showAndWait();
        if (result.isPresent() && result.get() == ButtonType.OK) {
            try {
                widgetConfigDialog.commitSettings();
                control.updateWidget(this);


            } catch (Exception ex) {
                logger.error(ex);
            }
        }


    }


    @Override
    public void updateConfig() {
        Platform.runLater(() -> {
            Platform.runLater(() -> {
                Background bgColor = new Background(new BackgroundFill(this.config.getBackgroundColor(), CornerRadii.EMPTY, Insets.EMPTY));
                //Background bgColor = new Background(new BackgroundFill(Color.RED, CornerRadii.EMPTY, Insets.EMPTY));
                //this.labelValue.setBackground(bgColor);
                //this.labelValue.setTextFill(this.config.getFontColor());
                // this.labelValue.setContentDisplay(ContentDisplay.LEFT);

                //this.labelValue.setStyle("-fx-text-inner-color: "+this.config.getFontColor()+";");

                Color oldFont = ColorHelper.getHighlightColor(this.config.getBackgroundColor());
                this.labelTimeStamp.setBackground(bgColor);
                //this.labelTimeStamp.setTextFill(Color.GREY);
                this.labelTimeStamp.setTextFill(oldFont);
                this.labelTimeStamp.setContentDisplay(ContentDisplay.LEFT);
                //Font oldFont = labelTimeStamp.getFont();


                labelTimeStamp.setFont(new Font(labelValue.getFont().getSize() * 0.7));

                if (sampleHandler != null && sampleHandler.getDataModel() != null && !sampleHandler.getChartDataRows().isEmpty()) {
                    enterDataDialog.setTarget(false, sampleHandler.getChartDataRows().get(0).getAttribute());
                    enterDataDialog.setShowValuePrompt(true);
                }

            });
        });


    }

    @Override
    public boolean isStatic() {
        return false;
    }


    @Override
    public List<DateTime> getMaxTimeStamps() {
        if (sampleHandler != null) {
            return sampleHandler.getMaxTimeStamps();
        } else {
            return new ArrayList<>();
        }
    }


    @Override
    public void init() {
        logger.debug("init Value Widget: " + getConfig().getUuid());

        this.sampleHandler = new DataModelDataHandler(getDataSource(), this.control, this.config, WIDGET_ID);
        this.sampleHandler.setMultiSelect(false);

        GridPane gridPane = new GridPane();
        gridPane.setPadding(new Insets(8));
        gridPane.add(labelTimeStamp, 0, 0);
        gridPane.addRow(1, labelValue);

        GridPane.setHgrow(labelValue, Priority.ALWAYS);
        setGraphic(gridPane);

        enterDataDialog = new EnterDataDialog(getDataSource());
        enterDataDialog.setShowDetailedTarget(false);
        enterDataDialog.getNewSampleProperty().addListener((observable, oldValue, newValue) -> {
            this.updateData(lastInterval);
        });

        labelValue.setOnMouseClicked(event -> {
            if (event.getButton() == MouseButton.PRIMARY && controlPoint.isActive()) {
                controlPoint.askAndWrite(getDataSource(), new ControlPointWrite.Listener() {
                    @Override
                    public void busy(boolean busy) {
                        showProgressIndicator(busy);
                    }

                    @Override
                    public void done(boolean written, ControlPoint point, OperationCommand command) {
                        controlPoint.load(getDataSource(), ValueEditWidget.this::showControlPoint);
                    }
                });
            } else if (event.getButton() == MouseButton.PRIMARY) {
                enterDataDialog.show();
            }

        });

    }


    @Override
    public String typeID() {
        return WIDGET_ID;
    }

    @Override
    public ObjectNode toNode() {

        ObjectNode dashBoardNode = super.createDefaultNode();
        dashBoardNode
                .set(JsonNames.Widget.DATA_HANDLER_NODE, this.sampleHandler.toJsonNode());
        controlPoint.toJson(dashBoardNode);

        return dashBoardNode;
    }

    @Override
    public ImageView getImagePreview() {
        return JEConfig.getImage(Icon.PNG_GAUGE, this.previewSize.getHeight(), this.previewSize.getWidth());
    }


    /** the setpoint of the control point as value, the time of the last command as time stamp */
    private void showControlPoint(ControlPoint point) {
        if (point == null) {
            labelValue.setText("-");
            labelTimeStamp.setText("-");
            showAlertOverview(true, I18n.getInstance().getString("plugin.operation.error.notfound"));
            return;
        }
        showAlertOverview(false, "");
        Double setpoint = point.setpointNumber();
        displayedSample.set(setpoint != null ? setpoint : Double.NaN);
        labelValue.setText(ControlPointValues.display(point, point.setpoint, I18n.getInstance().getLocale()));
        labelTimeStamp.setText(point.name != null ? point.name : "");
        labelValue.setEditable(false);
    }

    public DoubleProperty getDisplayedSampleProperty() {
        return displayedSample;
    }


}
