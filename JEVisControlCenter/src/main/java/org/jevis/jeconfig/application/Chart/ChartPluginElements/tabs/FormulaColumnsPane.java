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
package org.jevis.jeconfig.application.Chart.ChartPluginElements.tabs;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisConstants;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.commons.chart.FormulaColumnDefinition;
import org.jevis.commons.chart.FormulaColumns;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.application.Chart.ChartType;
import org.jevis.jeconfig.application.Chart.data.ChartData;
import org.jevis.jeconfig.application.Chart.data.ChartModel;
import org.jevis.jeconfig.application.Chart.data.FormulaColumnSupport;
import org.jevis.jeconfig.application.Chart.data.FormulaDataRow;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Section "Berechnete Spalten" of a chart in the analysis settings (item 04 C): the calculated columns of the chart
 * with add, edit and remove. Changes go directly into the {@link ChartModel}, like the other chart settings.
 */
public class FormulaColumnsPane extends VBox {
    private static final Logger logger = LogManager.getLogger(FormulaColumnsPane.class);
    private final JEVisDataSource ds;
    private final ChartModel chartModel;
    private final ListView<FormulaColumnDefinition> list = new ListView<>();
    private final Label hint = new Label();
    private final Button addButton = new Button(text("plugin.graph.formula.add"));
    private final Button editButton = new Button(text("plugin.graph.formula.edit"));
    private final Button removeButton = new Button(text("plugin.graph.formula.remove"));
    private final Map<String, Boolean> textRows = new HashMap<>();

    public FormulaColumnsPane(JEVisDataSource ds, ChartModel chartModel) {
        super(6);
        this.ds = ds;
        this.chartModel = chartModel;

        Label heading = new Label(text("plugin.graph.formula.section"));
        heading.getStyleClass().add("suc-form-section");
        hint.setWrapText(true);
        hint.getStyleClass().add("suc-form-empty");

        list.setPrefHeight(110);
        list.setMinHeight(70);
        list.setPlaceholder(new Label(text("plugin.graph.formula.none")));
        list.setCellFactory(view -> new ListCell<FormulaColumnDefinition>() {
            @Override
            protected void updateItem(FormulaColumnDefinition item, boolean empty) {
                super.updateItem(item, empty);
                if (item == null || empty) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                Rectangle swatch = new Rectangle(10, 10, FormulaDataRow.color(item.getColor()));
                setGraphic(swatch);
                setText(FormulaColumnSupport.header(item.getName(), item.getUnit()) + "  =  "
                        + FormulaColumnSupport.readable(item.getExpression(), chartModel.getChartData()));
            }
        });
        list.setOnMouseClicked(event -> {
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) edit();
        });

        editButton.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        removeButton.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        addButton.setOnAction(event -> add());
        editButton.setOnAction(event -> edit());
        removeButton.setOnAction(event -> remove());

        HBox buttons = new HBox(6, addButton, editButton, removeButton);
        buttons.setAlignment(Pos.CENTER_LEFT);

        getChildren().setAll(heading, hint, list, buttons);
        refresh();
        setChartType(chartModel.getChartType());
    }

    private static String text(String key, Object... args) {
        return I18n.getInstance().getString(key, args);
    }

    /**
     * Shows the hint for the chart type: pie, heat map and other types ignore calculated columns.
     */
    public void setChartType(ChartType type) {
        hint.setText(text(FormulaColumnSupport.shows(type) ? "plugin.graph.formula.hint" : "plugin.graph.formula.ignored"));
    }

    /**
     * Shows the columns again, e.g. after rows were added or removed (the readable formulas use the row names).
     */
    public void refresh() {
        FormulaColumnDefinition selected = list.getSelectionModel().getSelectedItem();
        list.getItems().setAll(chartModel.getFormulaColumns());
        if (selected != null) list.getSelectionModel().select(selected);
        addButton.setDisable(chartModel.getFormulaColumns().size() >= FormulaColumns.MAX_COLUMNS);
    }

    /**
     * @return true for rows with text values (String Data), which cannot be calculated
     */
    private Predicate<ChartData> textRows() {
        return row -> textRows.computeIfAbsent(row.getId() + ":" + FormulaColumnSupport.attributeOf(row), key -> {
            try {
                JEVisObject object = ds.getObject(row.getId());
                if (object == null) return false;
                if ("String Data".equals(object.getJEVisClassName())) return true;
                JEVisAttribute attribute = object.getAttribute(FormulaColumnSupport.attributeOf(row));
                return attribute != null && attribute.getPrimitiveType() == JEVisConstants.PrimitiveType.STRING;
            } catch (Exception e) {
                logger.debug("Could not check the type of row {}", key, e);
                return false;
            }
        });
    }

    private void add() {
        List<FormulaColumnDefinition> columns = chartModel.getFormulaColumns();
        Set<String> ids = columns.stream().map(FormulaColumnDefinition::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<String> names = columns.stream().map(c -> c.getName() == null ? "" : c.getName().trim().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        int n = columns.size() + 1;
        while (names.contains(text("plugin.graph.formula.newname", n).toLowerCase(Locale.ROOT))) n++;
        FormulaColumnDefinition column = new FormulaColumnDefinition(FormulaColumns.nextId(ids), text("plugin.graph.formula.newname", n), "");
        column.setColor(FormulaColumnSupport.DEFAULT_COLOR);
        FormulaColumnDialog dialog = new FormulaColumnDialog(column, new ArrayList<>(columns), chartModel.getChartData(), textRows(), true);
        dialog.showAndWait();
        if (dialog.isApplied()) {
            columns.add(dialog.getColumn());
            refresh();
            list.getSelectionModel().selectLast();
        }
    }

    private void edit() {
        FormulaColumnDefinition selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        List<FormulaColumnDefinition> columns = chartModel.getFormulaColumns();
        List<FormulaColumnDefinition> others = new ArrayList<>(columns);
        others.remove(selected);
        FormulaColumnDialog dialog = new FormulaColumnDialog(selected, others, chartModel.getChartData(), textRows(), false);
        dialog.showAndWait();
        if (dialog.isApplied()) {
            FormulaColumnDefinition edited = dialog.getColumn();
            columns.set(columns.indexOf(selected), edited);
            refresh();
            list.getSelectionModel().select(edited);
        }
    }

    private void remove() {
        FormulaColumnDefinition selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        chartModel.getFormulaColumns().remove(selected);
        refresh();
    }
}
