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
package org.jevis.jeconfig.application.Chart.ChartPluginElements.Boxes;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.i18n.I18n;

/**
 * Amount and unit of a free aggregation interval (item 04 B), shown next to the aggregation box when "Eigenes
 * Intervall …" is chosen. {@link #intervalProperty()} holds the interval (never {@code null}).
 */
public class FreeIntervalPane extends HBox {

    public static final int MAX_AMOUNT = 999;

    private final Spinner<Integer> amount = new Spinner<>();
    private final ComboBox<AggregationInterval.Unit> unit = new ComboBox<>(FXCollections.observableArrayList(AggregationInterval.Unit.values()));
    private final ObjectProperty<AggregationInterval> interval = new SimpleObjectProperty<>(this, "interval",
            AggregationInterval.free(30, AggregationInterval.Unit.MINUTES));
    private boolean updating;

    public FreeIntervalPane() {
        super(6);
        setAlignment(Pos.CENTER_LEFT);
        amount.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(1, MAX_AMOUNT, 30));
        amount.setEditable(true);
        amount.setPrefWidth(90);
        amount.setAccessibleText(I18n.getInstance().getString("plugin.graph.freeinterval.amount"));
        unit.setAccessibleText(I18n.getInstance().getString("plugin.graph.freeinterval.unit"));
        unit.setCellFactory(list -> new UnitCell());
        unit.setButtonCell(new UnitCell());
        unit.getSelectionModel().select(AggregationInterval.Unit.MINUTES);
        Tooltip hint = new Tooltip(I18n.getInstance().getString("plugin.graph.freeinterval.hint"));
        amount.setTooltip(hint);
        unit.setTooltip(hint);
        getChildren().setAll(amount, unit);

        amount.valueProperty().addListener((o, a, b) -> publish());
        unit.valueProperty().addListener((o, a, b) -> publish());
    }

    private void publish() {
        if (updating || amount.getValue() == null || unit.getValue() == null) return;
        interval.set(AggregationInterval.free(amount.getValue(), unit.getValue()));
    }

    public ObjectProperty<AggregationInterval> intervalProperty() {
        return interval;
    }

    public AggregationInterval getInterval() {
        return interval.get();
    }

    /** shows a free interval; a fixed step or {@code null} is ignored */
    public void setInterval(AggregationInterval value) {
        if (value == null || !value.isFree()) return;
        updating = true;
        try {
            amount.getValueFactory().setValue(Math.min(MAX_AMOUNT, value.getAmount()));
            unit.getSelectionModel().select(value.getUnit());
        } finally {
            updating = false;
        }
        interval.set(value);
    }

    /** "alle 17 Minuten" */
    public static String label(AggregationInterval value) {
        if (value == null || !value.isFree()) return value != null ? value.toString() : "";
        return I18n.getInstance().getString("plugin.graph.freeinterval.label", value.getAmount(),
                I18n.getInstance().getString("plugin.graph.freeinterval.unit." + value.getUnit().name()));
    }

    private static class UnitCell extends ListCell<AggregationInterval.Unit> {
        @Override
        protected void updateItem(AggregationInterval.Unit item, boolean empty) {
            super.updateItem(item, empty);
            setText(empty || item == null ? null : I18n.getInstance().getString("plugin.graph.freeinterval.unit." + item.name()));
        }
    }
}
