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

import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.util.StringConverter;
import org.jevis.commons.chart.FormulaColumnDefinition;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.application.Chart.data.ChartData;
import org.jevis.jeconfig.application.Chart.data.FormulaColumnSupport;
import org.jevis.jeconfig.application.Chart.data.FormulaDataRow;
import org.jevis.jeconfig.application.ui.FormLayout;
import org.jevis.jeconfig.application.ui.SucDialog;

import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Form of one calculated column (item 04 C): name, formula with "Datenreihe einfügen" and a readable preview, unit,
 * decimal places, colour and "Auch im Diagramm zeigen". The formula is checked with {@link FormulaColumnSupport}
 * (JECommons {@code FormulaColumns}); problems are shown below the field and keep the dialog open.
 */
public class FormulaColumnDialog extends SucDialog<ButtonType> {
    private static final int MAX_DECIMALS = 6;
    private final FormulaColumnDefinition column;
    private final List<FormulaColumnDefinition> others;
    private final List<ChartData> rows;
    private final Predicate<ChartData> isText;
    private final TextField nameField = new TextField();
    private final TextField expressionField = new TextField();
    private final ComboBox<ChartData> insertBox = new ComboBox<>();
    private final Label readable = new Label();
    private final Label nameError = error();
    private final Label expressionError = error();
    private final TextField unitField = new TextField();
    private final ComboBox<Integer> decimalsBox = new ComboBox<>();
    private final ColorPicker colorPicker = new ColorPicker();
    private final CheckBox showInChart = new CheckBox(text("plugin.graph.formula.showinchart"));
    private final ButtonType applyType;
    private boolean checked = false;

    /**
     * @param column the column to edit (a copy is changed; see {@link #getColumn()})
     * @param others the other columns of the chart
     * @param rows   the rows of the chart
     * @param isText true for text rows, which cannot be calculated
     * @param isNew  true for a new column
     */
    public FormulaColumnDialog(FormulaColumnDefinition column, List<FormulaColumnDefinition> others, List<ChartData> rows,
                               Predicate<ChartData> isText, boolean isNew) {
        super(text(isNew ? "plugin.graph.formula.dialog.new" : "plugin.graph.formula.dialog.edit"),
                text("plugin.graph.formula.dialog.description"), Size.M);
        this.column = column.copy();
        this.others = others;
        this.rows = rows;
        this.isText = isText;

        nameField.setText(column.getName());
        expressionField.setText(column.getExpression());
        expressionField.setPromptText("[2001] - [2002]");
        unitField.setText(column.getUnit() != null ? column.getUnit() : "");
        unitField.setPromptText(text("plugin.graph.formula.unitprompt"));
        colorPicker.setValue(FormulaDataRow.color(column.getColor()));
        showInChart.setSelected(column.isShowInChart());

        decimalsBox.getItems().add(-1);
        for (int i = 0; i <= MAX_DECIMALS; i++) decimalsBox.getItems().add(i);
        if (column.getDecimalDigits() > MAX_DECIMALS) decimalsBox.getItems().add(column.getDecimalDigits());
        decimalsBox.setConverter(new StringConverter<Integer>() {
            @Override
            public String toString(Integer value) {
                return value == null || value < 0 ? text("plugin.graph.formula.decimalsauto") : String.valueOf(value);
            }

            @Override
            public Integer fromString(String string) {
                return null;
            }
        });
        decimalsBox.getSelectionModel().select(Integer.valueOf(Math.max(-1, column.getDecimalDigits())));

        /* "Datenreihe einfügen": the numeric rows of this chart, inserted at the caret as [objectId] / [objectId:attribute] */
        insertBox.setPromptText(text("plugin.graph.formula.insertrow"));
        insertBox.getItems().setAll(rows.stream().filter(row -> isText == null || !isText.test(row)).collect(Collectors.toList()));
        insertBox.setCellFactory(list -> new RowCell(null));
        insertBox.setButtonCell(new RowCell(text("plugin.graph.formula.insertrow")));
        insertBox.setDisable(insertBox.getItems().isEmpty());
        insertBox.setOnAction(event -> {
            ChartData row = insertBox.getValue();
            if (row == null) return;
            int start = expressionField.getSelection().getStart();
            int end = expressionField.getSelection().getEnd();
            if (!expressionField.isFocused() && start == 0 && end == 0) {
                start = end = expressionField.getText().length();
            }
            FormulaColumnSupport.Insertion insertion = FormulaColumnSupport.insert(expressionField.getText(),
                    FormulaColumnSupport.reference(row), start, end);
            expressionField.setText(insertion.getText());
            Platform.runLater(() -> {
                insertBox.getSelectionModel().clearSelection();
                insertBox.setValue(null);
                expressionField.requestFocus();
                expressionField.positionCaret(insertion.getCaret());
            });
        });

        Label help = new Label(text("plugin.graph.formula.expressionhelp"));
        help.getStyleClass().add("suc-form-empty");
        help.setWrapText(true);
        readable.setWrapText(true);

        HBox.setHgrow(expressionField, Priority.ALWAYS);
        HBox expressionLine = new HBox(8, expressionField, insertBox);
        expressionLine.setAlignment(Pos.CENTER_LEFT);
        VBox expressionCell = new VBox(4, expressionLine, help, readable, expressionError);
        VBox nameCell = new VBox(4, nameField, nameError);

        FormLayout form = new FormLayout();
        form.section(text("plugin.graph.formula.section.formula"))
                .addWide(text("plugin.graph.formula.name"), nameCell)
                .addWide(text("plugin.graph.formula.expression"), expressionCell);
        form.section(text("plugin.graph.formula.section.display"))
                .add(text("plugin.graph.formula.unit"), unitField)
                .add(text("plugin.graph.formula.decimals"), decimalsBox)
                .add(text("plugin.graph.formula.color"), colorPicker)
                .add("", showInChart);
        setBody(form);

        updateReadable();
        expressionField.textProperty().addListener((observable, oldValue, newValue) -> {
            updateReadable();
            if (checked) check();
        });
        nameField.textProperty().addListener((observable, oldValue, newValue) -> {
            if (checked) check();
        });
        nameField.textProperty().addListener(o -> dirtyProperty().set(true));
        expressionField.textProperty().addListener(o -> dirtyProperty().set(true));
        unitField.textProperty().addListener(o -> dirtyProperty().set(true));
        decimalsBox.valueProperty().addListener(o -> dirtyProperty().set(true));
        colorPicker.valueProperty().addListener(o -> dirtyProperty().set(true));
        showInChart.selectedProperty().addListener(o -> dirtyProperty().set(true));

        applyType = new ButtonType(text("plugin.graph.formula.apply"), ButtonBar.ButtonData.OK_DONE);
        Button apply = addPrimary(applyType);
        addCancel();
        apply.addEventFilter(ActionEvent.ACTION, event -> {
            checked = true;
            if (!check()) event.consume();
        });
        Platform.runLater(nameField::requestFocus);
    }

    private static String text(String key, Object... args) {
        return I18n.getInstance().getString(key, args);
    }

    private static Label error() {
        Label label = new Label();
        label.getStyleClass().add("suc-inline-error");
        label.setWrapText(true);
        label.setVisible(false);
        label.setManaged(false);
        return label;
    }

    private static void show(Label label, String message) {
        label.setText(message != null ? message : "");
        label.setVisible(message != null);
        label.setManaged(message != null);
    }

    private void updateReadable() {
        String expression = expressionField.getText();
        boolean empty = expression == null || expression.trim().isEmpty();
        readable.setText(empty ? "" : text("plugin.graph.formula.readable", FormulaColumnSupport.readable(expression, rows)));
        readable.setVisible(!empty);
        readable.setManaged(!empty);
    }

    private FormulaColumnDefinition current() {
        FormulaColumnDefinition result = column.copy();
        result.setName(nameField.getText() != null ? nameField.getText().trim() : "");
        result.setExpression(expressionField.getText() != null ? expressionField.getText().trim() : "");
        String unit = unitField.getText() != null ? unitField.getText().trim() : "";
        result.setUnit(unit.isEmpty() ? null : unit);
        Integer decimals = decimalsBox.getValue();
        result.setDecimalDigits(decimals == null ? -1 : decimals);
        Color color = colorPicker.getValue();
        result.setColor(color != null ? String.format("#%02x%02x%02x", Math.round(color.getRed() * 255),
                Math.round(color.getGreen() * 255), Math.round(color.getBlue() * 255)) : FormulaColumnSupport.DEFAULT_COLOR);
        result.setShowInChart(showInChart.isSelected());
        return result;
    }

    /**
     * Shows the problems below the fields.
     *
     * @return true without problems
     */
    private boolean check() {
        List<FormulaColumnSupport.Check> checks = FormulaColumnSupport.check(current(), others, rows, isText);
        String name = null;
        String expression = null;
        for (FormulaColumnSupport.Check check : checks) {
            String message = message(check);
            if (check.isName()) {
                if (name == null) name = message;
            } else if (expression == null) {
                expression = message;
            }
        }
        show(nameError, name);
        show(expressionError, expression);
        return checks.isEmpty();
    }

    static String message(FormulaColumnSupport.Check check) {
        switch (check.getProblem()) {
            case NAME_EMPTY:
                return text("plugin.graph.formula.error.nameempty");
            case NAME_LENGTH:
                return text("plugin.graph.formula.error.namelength", check.getDetail());
            case NAME_TAKEN:
                return text("plugin.graph.formula.error.nametaken");
            case TOO_MANY:
                return text("plugin.graph.formula.error.toomany", check.getDetail());
            case EXPRESSION_EMPTY:
                return text("plugin.graph.formula.error.expressionempty");
            case EXPRESSION_LENGTH:
                return text("plugin.graph.formula.error.expressionlength", check.getDetail());
            case SYNTAX:
                return text("plugin.graph.formula.error.syntax", check.getDetail());
            case NO_REFERENCE:
                return text("plugin.graph.formula.error.noreference");
            case UNKNOWN_REFERENCE:
                return text("plugin.graph.formula.error.unknownreference", check.getDetail());
            case TEXT_REFERENCE:
            default:
                return text("plugin.graph.formula.error.textreference", check.getDetail());
        }
    }

    /**
     * @return true if the dialog was closed with "Übernehmen"
     */
    public boolean isApplied() {
        return getResult() == applyType;
    }

    /**
     * @return the edited column
     */
    public FormulaColumnDefinition getColumn() {
        return current();
    }

    private static final class RowCell extends ListCell<ChartData> {
        private final String prompt;

        RowCell(String prompt) {
            this.prompt = prompt;
        }

        @Override
        protected void updateItem(ChartData item, boolean empty) {
            super.updateItem(item, empty);
            setText(item == null || empty ? prompt : FormulaColumnSupport.displayName(item) + "  " + FormulaColumnSupport.reference(item));
        }
    }
}
