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
package org.jevis.jeconfig.application.Chart.ChartPluginElements.Boxes;

import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.Cell;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.application.tools.DisabledItemsComboBox;

public class AggregationPeriodBox extends DisabledItemsComboBox<String> {


    /** index of the entry "Eigenes Intervall …" in a box built with {@code withFreeInterval} (item 04 B) */
    public static final int FREE_INTERVAL_INDEX = AggregationPeriod.getListNamesAggregationPeriods().size();

    public AggregationPeriodBox(AggregationPeriod aggregationPeriod) {
        this(aggregationPeriod, false);
    }

    /** with {@code withFreeInterval} the last entry is "Eigenes Intervall …" ({@link #FREE_INTERVAL_INDEX}) */
    public AggregationPeriodBox(AggregationPeriod aggregationPeriod, boolean withFreeInterval) {
        super(FXCollections.observableArrayList(AggregationPeriod.getListNamesAggregationPeriods()));
        if (withFreeInterval) getItems().add(I18n.getInstance().getString("plugin.graph.freeinterval"));

        getSelectionModel().select(AggregationPeriod.parseAggregationIndex(aggregationPeriod));
    }

    private static String getItemText(Cell<AggregationPeriod> cell) {
        return AggregationPeriod.getListNamesAggregationPeriods().get(AggregationPeriod.parseAggregationIndex(cell.getItem()));
    }

    public static AggregationPeriodBox createComboBox(final Cell<AggregationPeriod> cell) {
        AggregationPeriod item = cell.getItem();
        final AggregationPeriodBox comboBox = new AggregationPeriodBox(item);

        // Use onAction here rather than onKeyReleased (with check for Enter),
        // as otherwise we encounter RT-34685
        comboBox.setOnAction(event -> {

            cell.commitEdit(AggregationPeriod.parseAggregationIndex(comboBox.getSelectionModel().getSelectedIndex()));
            event.consume();
        });
        comboBox.setOnKeyReleased(t -> {
            if (t.getCode() == KeyCode.ESCAPE) {
                cell.cancelEdit();
                t.consume();
            }
        });
        return comboBox;
    }

    public static void startEdit(final Cell<AggregationPeriod> cell,
                                 final HBox hbox,
                                 final Node graphic,
                                 final AggregationPeriodBox comboBox) {
        if (comboBox != null) {
            comboBox.getSelectionModel().select(AggregationPeriod.parseAggregationIndex(cell.getItem()));
        }
        cell.setText(null);

        if (graphic != null) {
            hbox.getChildren().setAll(graphic, comboBox);
            cell.setGraphic(hbox);
        } else {
            cell.setGraphic(comboBox);
        }

        // requesting focus so that key input can immediately go into the
        // TextField (see RT-28132)
        comboBox.requestFocus();
    }

    public static void cancelEdit(Cell<AggregationPeriod> cell, Node graphic) {
        cell.setText(getItemText(cell));
        cell.setGraphic(graphic);
    }

    public static void updateItem(final Cell<AggregationPeriod> cell,
                                  final HBox hbox,
                                  final Node graphic,
                                  final AggregationPeriodBox comboBox) {
        if (cell.isEmpty()) {
            cell.setText(null);
            cell.setGraphic(null);
        } else {
            if (cell.isEditing()) {
                if (comboBox != null) {
                    comboBox.getSelectionModel().select(AggregationPeriod.parseAggregationIndex(cell.getItem()));
                }
                cell.setText(null);

                if (graphic != null) {
                    hbox.getChildren().setAll(graphic, comboBox);
                    cell.setGraphic(hbox);
                } else {
                    cell.setGraphic(comboBox);
                }
            } else {
                cell.setText(getItemText(cell));
                cell.setGraphic(graphic);
            }
        }
    }
}
