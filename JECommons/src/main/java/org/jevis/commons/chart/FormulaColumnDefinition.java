/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 *
 * This file is part of JECommons.
 *
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 *
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 *
 * JECommons is part of the JEVis project, see
 * <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.chart;

/**
 * A formula column of a chart (item 04 C, table calculations): basic arithmetic over rows of the same chart, see
 * {@link FormulaColumns}. Stored in the analysis file as chart key {@code formulaColumns}.
 */
public class FormulaColumnDefinition {
    private String id;
    private String name = "";
    private String expression = "";
    private String unit;
    private int decimalDigits = -1;
    private String color;
    private boolean showInChart = true;

    public FormulaColumnDefinition() {
    }

    public FormulaColumnDefinition(String id, String name, String expression) {
        this.id = id;
        this.name = name;
        this.expression = expression;
    }

    /**
     * @return the id, unique within the chart ({@code f1}, {@code f2}, ...), stable across renames
     */
    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    /**
     * @return the expression, e.g. {@code [2001] - [2002:Value]}
     */
    public String getExpression() {
        return expression;
    }

    public void setExpression(String expression) {
        this.expression = expression;
    }

    /**
     * @return a free unit label, {@code null} for the unit of the first referenced row
     */
    public String getUnit() {
        return unit;
    }

    public void setUnit(String unit) {
        this.unit = unit;
    }

    /**
     * @return decimal digits, -1 = as the chart
     */
    public int getDecimalDigits() {
        return decimalDigits;
    }

    public void setDecimalDigits(int decimalDigits) {
        this.decimalDigits = decimalDigits;
    }

    /**
     * @return {@code #rrggbb}, {@code null} for the client's default
     */
    public String getColor() {
        return color;
    }

    public void setColor(String color) {
        this.color = color;
    }

    /**
     * @return also drawn as a series in line, area, column and bar charts (tables always show the column)
     */
    public boolean isShowInChart() {
        return showInChart;
    }

    public void setShowInChart(boolean showInChart) {
        this.showInChart = showInChart;
    }

    public FormulaColumnDefinition copy() {
        FormulaColumnDefinition copy = new FormulaColumnDefinition(id, name, expression);
        copy.setUnit(unit);
        copy.setDecimalDigits(decimalDigits);
        copy.setColor(color);
        copy.setShowInChart(showInChart);
        return copy;
    }

    @Override
    public String toString() {
        return "FormulaColumnDefinition{id='" + id + "', name='" + name + "', expression='" + expression + "'}";
    }
}
