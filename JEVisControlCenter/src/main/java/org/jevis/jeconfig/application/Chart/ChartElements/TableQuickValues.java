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
package org.jevis.jeconfig.application.Chart.ChartElements;

import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import org.jevis.commons.i18n.I18n;

import com.ibm.icu.text.NumberFormat;
import java.util.*;

/**
 * Cell selection with quick values for the table charts (item 04 C): several cells can be selected (drag, Shift +
 * click, Ctrl + A), a bar below the table shows sum, average, minimum, maximum, count, first, last and last − first of
 * the selected numbers, Ctrl + C copies the selection tab-separated in the number format of the language.
 *
 * @param <S> the item type of the table
 */
public class TableQuickValues<S> {

    /**
     * What a cell holds; the sum line and the date column give no number.
     */
    public interface CellSource<S> {
        /** the number of a cell, null if it has none */
        Double number(S item, TableColumn<S, ?> column);

        /** the unit of the number of a cell, empty if none */
        String unit(S item, TableColumn<S, ?> column);

        /** the copied text of a number (decimals of the cell), null for the format of the bar */
        String copyNumber(S item, TableColumn<S, ?> column, double value);

        /** the copied text of a cell without number, null for the cell data */
        default String text(S item, TableColumn<S, ?> column) {
            return null;
        }

        /** true if a table column holds one data row over time (first, last and last − first only make sense there) */
        default boolean seriesInColumns() {
            return true;
        }
    }

    private final TableView<S> table;
    private final CellSource<S> source;
    private final NumberFormat barFormat;
    private final Label label = new Label();
    private final HBox bar = new HBox(label);

    /**
     * @param table     the table
     * @param source    the numbers of the cells
     * @param barFormat the format of the quick values: the language and the decimals of the chart
     */
    public TableQuickValues(TableView<S> table, CellSource<S> source, NumberFormat barFormat) {
        this.table = table;
        this.source = source;
        this.barFormat = barFormat;
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(4, 8, 4, 8));
        bar.setMinHeight(24);
        label.setWrapText(true);
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.getSelectionModel().setCellSelectionEnabled(true);
        table.getSelectionModel().getSelectedCells().addListener((ListChangeListener<TablePosition>) change -> update());
        table.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.isShortcutDown() && event.getCode() == KeyCode.C) {
                copy();
                event.consume();
            }
        });
        update();
    }

    /**
     * @return the bar below the table
     */
    public Node getBar() {
        return bar;
    }

    private static String text(String key, Object... args) {
        return I18n.getInstance().getString(key, args);
    }

    private List<TablePosition> positions() {
        List<TablePosition> positions = new ArrayList<>(table.getSelectionModel().getSelectedCells());
        positions.removeIf(position -> position.getTableColumn() == null || position.getRow() < 0
                || position.getRow() >= table.getItems().size());
        /* column by column, each from top to bottom: first and last follow the time */
        positions.sort(Comparator.<TablePosition>comparingInt(position -> table.getVisibleLeafIndex(position.getTableColumn()))
                .thenComparingInt(TablePosition::getRow));
        return positions;
    }

    @SuppressWarnings("unchecked")
    private void update() {
        List<TablePosition> positions = positions();
        if (positions.isEmpty()) {
            label.setText(text("plugin.graph.quick.hint"));
            label.getStyleClass().setAll("label", "suc-form-empty");
            return;
        }
        label.getStyleClass().setAll("label");
        List<Double> values = new ArrayList<>();
        Set<String> units = new HashSet<>();
        Set<TableColumn<?, ?>> columns = new HashSet<>();
        for (TablePosition position : positions) {
            S item = table.getItems().get(position.getRow());
            TableColumn<S, ?> column = (TableColumn<S, ?>) position.getTableColumn();
            Double number = source.number(item, column);
            if (number == null) continue;
            values.add(number);
            columns.add(column);
            String unit = source.unit(item, column);
            units.add(unit != null ? unit.trim() : "");
        }
        QuickValues quick = QuickValues.of(values);
        if (quick.getCount() == 0) {
            label.setText(text("plugin.graph.quick.nonumbers"));
            return;
        }
        String unit = units.size() == 1 ? units.iterator().next() : "";
        java.text.NumberFormat count = java.text.NumberFormat.getIntegerInstance(I18n.getInstance().getLocale());
        String separator = "   \u00b7   ";
        List<String> parts = new ArrayList<>(java.util.Arrays.asList(
                text("plugin.graph.quick.sum") + " " + format(quick.getSum(), unit),
                text("plugin.graph.quick.avg") + " " + format(quick.getAvg(), unit),
                text("plugin.graph.quick.min") + " " + format(quick.getMin(), unit),
                text("plugin.graph.quick.max") + " " + format(quick.getMax(), unit),
                text("plugin.graph.quick.count") + " " + count.format(quick.getCount())));
        /* first, last and their difference only within one data row (one column of a table with time lines) */
        if (source.seriesInColumns() && columns.size() == 1) {
            parts.add(text("plugin.graph.quick.first") + " " + format(quick.getFirst(), unit));
            parts.add(text("plugin.graph.quick.last") + " " + format(quick.getLast(), unit));
            parts.add(text("plugin.graph.quick.diff") + " " + format(quick.getDiff(), unit));
        }
        label.setText(String.join(separator, parts));
    }

    private String format(Double value, String unit) {
        if (value == null) return "\u2013";
        String text = barFormat.format(value);
        return unit == null || unit.isEmpty() ? text : text + " " + unit;
    }

    /**
     * Copies the selected cells: numbers in the number format of the language without unit, other cells as shown.
     */
    @SuppressWarnings("unchecked")
    public void copy() {
        List<TablePosition> positions = positions();
        if (positions.isEmpty()) return;
        SortedMap<Integer, SortedMap<Integer, String>> cells = new TreeMap<>();
        for (TablePosition position : positions) {
            S item = table.getItems().get(position.getRow());
            TableColumn<S, Object> column = (TableColumn<S, Object>) position.getTableColumn();
            String text;
            Double number = source.number(item, column);
            if (number != null) {
                text = source.copyNumber(item, column, number);
                if (text == null) text = barFormat.format(number);
            } else {
                text = source.text(item, column);
                if (text == null) {
                    Object data = column.getCellData(position.getRow());
                    text = data != null ? String.valueOf(data) : "";
                }
            }
            cells.computeIfAbsent(position.getRow(), row -> new TreeMap<>()).put(table.getVisibleLeafIndex(column), text);
        }
        ClipboardContent content = new ClipboardContent();
        content.putString(QuickValues.copyText(cells));
        Clipboard.getSystemClipboard().setContent(content);
    }
}
