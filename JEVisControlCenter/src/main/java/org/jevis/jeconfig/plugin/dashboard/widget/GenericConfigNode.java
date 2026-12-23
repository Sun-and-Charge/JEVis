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

import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TextField;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderWidths;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.util.Callback;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.application.control.ColorPickerAdv;
import org.jevis.jeconfig.plugin.dashboard.config2.ConfigTab;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetPojo;
import org.jevis.jeconfig.plugin.dashboard.controls.FontPostureBox;
import org.jevis.jeconfig.plugin.dashboard.controls.FontWeightBox;
import org.jevis.jeconfig.plugin.dashboard.datahandler.DataModelDataHandler;
import org.jevis.jeconfig.plugin.dashboard.datahandler.DataModelWidget;
import org.jevis.jeconfig.plugin.dashboard.timeframe.TimeFactoryBox;
import org.jevis.jeconfig.plugin.dashboard.timeframe.TimeFrame;

public class GenericConfigNode extends Tab implements ConfigTab {
    private static final Logger logger = LogManager.getLogger(GenericConfigNode.class);
    private final Label nameLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.title"));
    private final Label tooltipLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.tooltip"));
    private final Label bgColorLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.color"));
    private final Label fColorLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.fontcolor"));
    private final Label idLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.id"));
    private final Label idField = new Label("");
    private final Label shadowLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.shadow"));
    private final Label yPosLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.ypos"));
    private final Label xPosLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.xpos"));
    private final Label timeFrameLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.forcedtime"));
    private final Label fontSizeLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.fontsize"));
    private final Label fontWeightLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.fontweight"));
    private final Label fontPostureLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.fontposture"));
    private final Label borderSizeLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.bordersize"));
    private final Label borderColorLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.bordercolor"));
    private final Label cornerRadiusLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.cornerradius"));
    private final Label alignmentLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.alignment"));
    private final Label precisionLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.precision"));
    private final Label showValueLabel = new Label(I18n.getInstance().getString("plugin.dashboard.edit.general.showvalue"));


    private final TextField nameField = new TextField();
    private final TextField tooltipField = new TextField();
    private final TextField yPosField = new TextField();
    private final TextField xPosField = new TextField();
    private final CheckBox showShadowField = new CheckBox();
    private final CheckBox showValueField = new CheckBox();
    /* R12: Value and Table widgets: marks of values with estimated shares (tag, grey italic), off by default */
    private final CheckBox showEstimatedField = new CheckBox(I18n.getInstance().getString("plugin.dashboard.edit.general.showestimated"));
    private final Spinner<Integer> fontSizeSpinner = new Spinner<Integer>(5, 50, 12);
    private final FontWeightBox fontWeightBox = new FontWeightBox();
    private final FontPostureBox fontPostureBox = new FontPostureBox();
    private final CheckBox fontUnderlined = new CheckBox(I18n.getInstance().getString("plugin.dashboard.controls.fontunderlined"));
    private final Spinner<Integer> borderSizeSpinner = new Spinner<Integer>(0, 20, 0);
    private final ColorPickerAdv borderColorPicker = new ColorPickerAdv();
    private final Spinner<Integer> cornerRadiusSpinner = new Spinner<Integer>(0, 100, 0);
    private final Spinner<Integer> precisionSpinner = new Spinner<Integer>(0, 20, 2);
    /* values are shown with the decimal places of their data row instead of the widget decimals (#1194) */
    private final CheckBox decimalsAutoField = new CheckBox(I18n.getInstance().getString("plugin.dashboard.edit.general.decimalsauto"));
    private final ColorPickerAdv bgColorPicker = new ColorPickerAdv();
    private final ColorPickerAdv fColorPicker = new ColorPickerAdv();
    private final CheckBox fixedTimeFrame = new CheckBox(I18n.getInstance().getString("plugin.dashboard.controls.fixedtimeframe"));
    private final TimeFactoryBox timeFrameBox;
    private final Widget widget;
    private final DataModelDataHandler dataModelDataHandler;
    private final ComboBox<Pos> alignmentBox;

    public GenericConfigNode(JEVisDataSource ds, Widget widget, DataModelDataHandler dataModelDataHandler) {
        super(I18n.getInstance().getString("plugin.dashboard.edit.general.tab"));
        this.widget = widget;
        this.dataModelDataHandler = dataModelDataHandler;

        ObservableList<TimeFrame> timeFrames = FXCollections.observableArrayList(widget.getControl().getAllTimeFrames().getAll());
        timeFrameBox = new TimeFactoryBox(true);
        timeFrameBox.setPrefWidth(200);
        timeFrameBox.setMinWidth(200);
        timeFrameBox.getItems().addAll(timeFrames);

        alignmentBox = new ComboBox<>(FXCollections.observableArrayList(Pos.TOP_LEFT, Pos.TOP_CENTER, Pos.TOP_RIGHT, Pos.CENTER_LEFT, Pos.CENTER, Pos.CENTER_RIGHT, Pos.BOTTOM_LEFT, Pos.BOTTOM_CENTER, Pos.BOTTOM_RIGHT));
        alignmentBox.setPrefWidth(200);
        alignmentBox.setMinWidth(200);

        Callback<ListView<Pos>, ListCell<Pos>> cellFactory = new Callback<ListView<Pos>, ListCell<Pos>>() {
            @Override
            public ListCell<Pos> call(ListView<Pos> param) {
                final ListCell<Pos> cell = new ListCell<Pos>() {

                    @Override
                    protected void updateItem(Pos item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item != null && !empty) {
                            switch (item) {
                                case CENTER:
                                    setText(I18n.getInstance().getString("javafx.pos.center"));
                                    break;
                                case CENTER_LEFT:
                                    setText(I18n.getInstance().getString("javafx.pos.centerleft"));
                                    break;
                                case CENTER_RIGHT:
                                    setText(I18n.getInstance().getString("javafx.pos.centerright"));
                                    break;
                                case BOTTOM_RIGHT:
                                    setText(I18n.getInstance().getString("javafx.pos.bottomright"));
                                    break;
                                case BOTTOM_LEFT:
                                    setText(I18n.getInstance().getString("javafx.pos.bottomleft"));
                                    break;
                                case BOTTOM_CENTER:
                                    setText(I18n.getInstance().getString("javafx.pos.bottomcenter"));
                                    break;
                                /**
                                 case BASELINE_LEFT:
                                 setText(I18n.getInstance().getString("javafx.pos.center"));
                                 break;
                                 case BASELINE_RIGHT:
                                 setText(I18n.getInstance().getString("javafx.pos.center"));
                                 break;
                                 case BASELINE_CENTER:
                                 setText(I18n.getInstance().getString("javafx.pos.center"));
                                 break;
                                 **/
                                case TOP_LEFT:
                                    setText(I18n.getInstance().getString("javafx.pos.topleft"));
                                    break;
                                case TOP_RIGHT:
                                    setText(I18n.getInstance().getString("javafx.pos.topright"));
                                    break;
                                case TOP_CENTER:
                                    setText(I18n.getInstance().getString("javafx.pos.topcenter"));
                                    break;
                                default:
                                    setText(item.toString());


                            }


                        } else {
                            setText(null);
                        }
                    }
                };

                return cell;
            }
        };

        alignmentBox.setCellFactory(cellFactory);
        alignmentBox.setButtonCell(cellFactory.call(null));
        alignmentBox.getSelectionModel().select(Pos.CENTER);

        bgColorPicker.setStyle("-fx-color-label-visible: false ;");
        fColorPicker.setStyle("-fx-color-label-visible: false ;");
        borderColorPicker.setStyle("-fx-color-label-visible: false ;");

        GridPane gridPane = new GridPane();
        gridPane.setPadding(new Insets(10));
        gridPane.setVgap(8);
        gridPane.setHgap(8);

        fontSizeSpinner.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.UP) {
                fontSizeSpinner.getValueFactory().setValue(fontSizeSpinner.valueProperty().getValue() + 1);
                event.consume();
            } else if (event.getCode() == KeyCode.DOWN) {
                fontSizeSpinner.getValueFactory().setValue(fontSizeSpinner.valueProperty().getValue() - 1);
                event.consume();
            }
        });
        borderSizeSpinner.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.UP) {
                borderSizeSpinner.getValueFactory().setValue(borderSizeSpinner.valueProperty().getValue() + 1);
                event.consume();
            } else if (event.getCode() == KeyCode.DOWN) {
                borderSizeSpinner.getValueFactory().setValue(borderSizeSpinner.valueProperty().getValue() - 1);
                event.consume();
            }
        });

        cornerRadiusSpinner.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.UP) {
                cornerRadiusSpinner.getValueFactory().setValue(cornerRadiusSpinner.valueProperty().getValue() + 1);
                event.consume();
            } else if (event.getCode() == KeyCode.DOWN) {
                cornerRadiusSpinner.getValueFactory().setValue(cornerRadiusSpinner.valueProperty().getValue() - 1);
                event.consume();
            }
        });

        precisionSpinner.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.UP) {
                precisionSpinner.getValueFactory().setValue(precisionSpinner.valueProperty().getValue() + 1);
                event.consume();
            } else if (event.getCode() == KeyCode.DOWN) {
                precisionSpinner.getValueFactory().setValue(precisionSpinner.valueProperty().getValue() - 1);
                event.consume();
            }
        });

        precisionSpinner.disableProperty().bind(decimalsAutoField.selectedProperty());
        HBox precisionBox = new HBox(8, precisionSpinner, decimalsAutoField);
        precisionBox.setAlignment(Pos.CENTER_LEFT);

        gridPane.addColumn(0, idLabel, nameLabel, tooltipLabel, bgColorLabel, fColorLabel, yPosLabel, xPosLabel,
                shadowLabel, showValueLabel, borderSizeLabel, borderColorLabel, cornerRadiusLabel, precisionLabel, fontSizeLabel, fontWeightLabel, fontPostureLabel, fontUnderlined, alignmentLabel, timeFrameLabel);
        gridPane.addColumn(1, idField, nameField, tooltipField, bgColorPicker, fColorPicker, yPosField, xPosField,
                showShadowField, showValueField, borderSizeSpinner, borderColorPicker, cornerRadiusSpinner, precisionBox, fontSizeSpinner, fontWeightBox, fontPostureBox, new Region(), alignmentBox, timeFrameBox, fixedTimeFrame);
        if (WidgetPojo.showsMarks(widget.getConfig().getType())) {
            gridPane.add(showEstimatedField, 1, gridPane.getRowCount());
        }

        /* J25.5: scrollable, the last fields were cut off in the dialog without a scroll bar */
        javafx.scene.control.ScrollPane scroll = new javafx.scene.control.ScrollPane(gridPane);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.NEVER);
        setContent(scroll);

        updateData();

    }

    public void updateData() {
        /** ----------------------------------- set Values ---------------------------------------------**/
        nameField.setText(widget.getConfig().getTitle());
        tooltipField.setText(widget.getConfig().getTooltip());
        idField.setText(widget.getConfig().getUuid() + "");
        bgColorPicker.setValue(widget.getConfig().getBackgroundColor());
        fColorPicker.setValue(widget.getConfig().getFontColor());
        yPosField.setText(widget.getConfig().getyPosition() + "");
        xPosField.setText(widget.getConfig().getxPosition() + "");

        showShadowField.setSelected(widget.getConfig().getShowShadow());
        showValueField.setSelected(widget.getConfig().getShowValue());
        showEstimatedField.setSelected(widget.getConfig().getShowEstimated());
        //showShadowField.setSelected(widget.getConfig().getShowShadow());


        if (dataModelDataHandler == null) {
            timeFrameBox.setDisable(true);
            fixedTimeFrame.setDisable(true);
        } else if (dataModelDataHandler.isForcedInterval()) {
            timeFrameBox.setDisable(false);
            fixedTimeFrame.setDisable(false);
            timeFrameBox.selectValue(dataModelDataHandler.getTimeFrameFactory());
        }
        fixedTimeFrame.setSelected(widget.getConfig().getFixedTimeframe());


        fontSizeSpinner.getValueFactory().setValue(widget.getConfig().getFontSize().intValue());
        fontWeightBox.getSelectionModel().select(widget.getConfig().getFontWeight());
        fontPostureBox.getSelectionModel().select(widget.getConfig().getFontPosture());
        fontUnderlined.selectedProperty().setValue(widget.getConfig().getFontUnderlined());
        borderSizeSpinner.getValueFactory().setValue((int) widget.getConfig().getBorderSize().getTop());
        borderColorPicker.setValue(widget.getConfig().getBorderColor());
        cornerRadiusSpinner.getValueFactory().setValue((int) Math.round(widget.getConfig().getCornerRadius()));
        alignmentBox.getSelectionModel().select(widget.getConfig().getTitlePosition());
        precisionSpinner.getValueFactory().setValue(widget.getConfig().getDecimals().intValue());
        decimalsAutoField.setSelected(widget.getConfig().isDecimalsAuto());
    }

    @Override
    public void commitChanges() {
        try {
            widget.getConfig().setShowShadow(showShadowField.isSelected());
        } catch (Exception ex) {
            logger.error("Failed to set show shadow", ex);
        }

        try {
            widget.getConfig().setShowValue(showValueField.isSelected());
        } catch (Exception ex) {
            logger.error("Failed to set show value", ex);
        }

        if (WidgetPojo.showsMarks(widget.getConfig().getType())) {
            widget.getConfig().setShowEstimated(showEstimatedField.isSelected());
        }

        try {
            widget.getConfig().setTitle(nameField.getText());
        } catch (Exception ex) {
            logger.error("Failed to set widget title", ex);
        }

        try {
            widget.getConfig().setTooltip(tooltipField.getText());
        } catch (Exception ex) {
            logger.error("Failed to set widget tooltip", ex);
        }

        try {
            widget.getConfig().setxPosition(Double.parseDouble(xPosField.getText()));
            widget.getConfig().setyPosition(Double.parseDouble(yPosField.getText()));
        } catch (Exception ex) {
            logger.error("Failed to parse widget position", ex);
        }

        try {
            widget.getConfig().setBackgroundColor(bgColorPicker.getValue());
            widget.getConfig().setFontColor(fColorPicker.getValue());
        } catch (Exception ex) {
            logger.error("Failed to set widget colors", ex);
        }

        try {
            widget.getConfig().setBorderSize(new BorderWidths(borderSizeSpinner.getValue()));
        } catch (Exception ex) {
            logger.error("Failed to set border size", ex);
        }

        try {
            widget.getConfig().setBorderColor(borderColorPicker.getValue());
            widget.getConfig().setCornerRadius(cornerRadiusSpinner.getValue());
        } catch (Exception ex) {
            logger.error("Failed to set border color or corner radius", ex);
        }

        try {
            widget.getConfig().setDecimals(precisionSpinner.getValue());
            widget.getConfig().setDecimalsAuto(decimalsAutoField.isSelected());
        } catch (Exception ex) {
            logger.error("Failed to set decimals", ex);
        }


        try {
            widget.getConfig().setFontSize(fontSizeSpinner.getValueFactory().getValue().doubleValue());
        } catch (Exception ex) {
            logger.error("Failed to set font size", ex);
        }

        try {
            widget.getConfig().setFontWeight(fontWeightBox.getSelectionModel().getSelectedItem());
        } catch (Exception ex) {
            logger.error("Failed to set font weight", ex);
        }

        try {
            widget.getConfig().setFontPosture(fontPostureBox.getSelectionModel().getSelectedItem());
        } catch (Exception ex) {
            logger.error("Failed to set font posture", ex);
        }

        try {
            widget.getConfig().setFontUnderlined(fontUnderlined.isSelected());
        } catch (Exception ex) {
            logger.error("Failed to set font underlined", ex);
        }

        try {
            widget.getConfig().setFixedTimeframe(fixedTimeFrame.isSelected());
        } catch (Exception ex) {
            logger.error("Failed to set fixed timeframe", ex);
        }

        try {
            TimeFrame timeFrame = timeFrameBox.getValue();
            if (widget instanceof DataModelWidget) {
                DataModelDataHandler dataModelDataHandler = ((DataModelWidget) widget).getDataHandler();

                if (timeFrameBox.isOffValue()) {
                    dataModelDataHandler.setForcedInterval(false);
                    dataModelDataHandler.setForcedPeriod("");
                } else {
                    dataModelDataHandler.setForcedPeriod(timeFrame);
                }
            }
        } catch (Exception ex) {
            logger.error("Failed to set forced time period", ex);
        }
        try {
            widget.getConfig().setTitlePosition(alignmentBox.getValue());
        } catch (Exception ex) {
            logger.error("Failed to set title position", ex);
        }
    }
}
