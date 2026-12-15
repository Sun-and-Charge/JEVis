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
package org.jevis.jeconfig.application.Chart.ChartPluginElements.SelectionTable;

import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.util.Callback;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.Boxes.AggregationPeriodBox;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.Boxes.FreeIntervalPane;
import org.jevis.jeconfig.application.Chart.data.ChartData;

/**
 * Aggregation of a row in the widget/analysis row table: the fixed steps plus "Eigenes Intervall …" with amount and
 * unit (item 04 B). A free interval is stored on the {@link ChartData} and the cell value is CUSTOM then.
 */
public class AggregationPeriodTableCell extends TableCell<ChartData, AggregationPeriod> {

    private AggregationPeriodBox box;
    private FreeIntervalPane freePane;
    private HBox editor;
    private boolean updating;

    public AggregationPeriodTableCell() {
        super();
    }

    public static Callback<TableColumn<ChartData, AggregationPeriod>, TableCell<ChartData, AggregationPeriod>> forTableColumn() {
        return list -> new AggregationPeriodTableCell();
    }

    private ChartData row() {
        return getTableRow() != null ? getTableRow().getItem() : null;
    }

    private void buildEditor() {
        box = new AggregationPeriodBox(AggregationPeriod.NONE, true);
        freePane = new FreeIntervalPane();
        editor = new HBox(6, box, freePane);
        box.setOnAction(event -> {
            if (updating) return;
            int index = box.getSelectionModel().getSelectedIndex();
            if (index == AggregationPeriodBox.FREE_INTERVAL_INDEX) {
                showFree(true);
                commitFree();
            } else {
                commitEdit(AggregationPeriod.parseAggregationIndex(index));
            }
            event.consume();
        });
        freePane.intervalProperty().addListener((o, a, b) -> {
            if (!updating && box.getSelectionModel().getSelectedIndex() == AggregationPeriodBox.FREE_INTERVAL_INDEX) commitFree();
        });
        editor.setOnKeyReleased(t -> {
            if (t.getCode() == KeyCode.ESCAPE) {
                cancelEdit();
                t.consume();
            }
        });
    }

    private void commitFree() {
        ChartData data = row();
        if (data != null) data.setAggregationInterval(freePane.getInterval());
        commitEdit(AggregationPeriod.CUSTOM);
    }

    private void showFree(boolean show) {
        freePane.setVisible(show);
        freePane.setManaged(show);
    }

    private void syncEditor() {
        ChartData data = row();
        updating = true;
        try {
            if (data != null && data.getFreeInterval() != null) {
                freePane.setInterval(data.getFreeInterval());
                box.getSelectionModel().select(AggregationPeriodBox.FREE_INTERVAL_INDEX);
                showFree(true);
            } else {
                box.getSelectionModel().select(AggregationPeriod.parseAggregationIndex(getItem()));
                showFree(false);
            }
        } finally {
            updating = false;
        }
    }

    private String displayText() {
        ChartData data = row();
        if (data != null && data.getFreeInterval() != null) return FreeIntervalPane.label(data.getFreeInterval());
        return AggregationPeriod.getListNamesAggregationPeriods().get(AggregationPeriod.parseAggregationIndex(getItem()));
    }

    @Override
    public void startEdit() {
        if (!isEditable() || !getTableView().isEditable() || !getTableColumn().isEditable()) {
            return;
        }
        super.startEdit();
        if (isEditing()) {
            if (editor == null) buildEditor();
            syncEditor();
            setText(null);
            setGraphic(editor);
            box.requestFocus();
        }
    }

    @Override
    public void cancelEdit() {
        super.cancelEdit();
        setText(displayText());
        setGraphic(null);
    }

    @Override
    public void updateItem(AggregationPeriod item, boolean empty) {
        super.updateItem(item, empty);
        if (empty) {
            setText(null);
            setGraphic(null);
        } else if (isEditing() && editor != null) {
            syncEditor();
            setText(null);
            setGraphic(editor);
        } else {
            setText(displayText());
            setGraphic(null);
        }
    }
}
