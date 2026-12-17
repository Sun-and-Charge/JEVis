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

import java.util.ArrayList;
import java.util.List;

/**
 * Data of one chart of an analysis.
 */
public class ChartResult {
    private int id;
    private List<RowResult> rows = new ArrayList<>();
    private List<FormulaColumnResult> formulas = new ArrayList<>();

    public ChartResult() {
    }

    public ChartResult(int id) {
        this.id = id;
    }

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public List<RowResult> getRows() {
        return rows;
    }

    public void setRows(List<RowResult> rows) {
        this.rows = rows;
    }

    /**
     * @return the values of the formula columns of the chart (item 04 C)
     */
    public List<FormulaColumnResult> getFormulas() {
        return formulas;
    }

    public void setFormulas(List<FormulaColumnResult> formulas) {
        this.formulas = formulas != null ? formulas : new ArrayList<>();
    }
}
