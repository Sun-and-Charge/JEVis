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
package org.jevis.jeconfig.application.Chart.data;

import javafx.scene.paint.Color;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.chart.ChartSample;
import org.jevis.commons.chart.FormulaColumnDefinition;
import org.jevis.commons.chart.FormulaColumnResult;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.jevis.jeconfig.application.Chart.ChartType;

import java.util.ArrayList;
import java.util.List;

/**
 * A calculated column (item 04 C) as a data row: fixed values from {@link FormulaColumnSupport}, no object, no
 * attribute and nothing to load. Used for the dashed series of line, area and column charts and for the export.
 */
public class FormulaDataRow extends ChartDataRow {
    private final FormulaColumnDefinition column;
    private final FormulaColumnResult result;
    private final List<JEVisSample> fixedSamples = new ArrayList<>();

    /**
     * @param ds       the data source
     * @param column   the column definition
     * @param result   the computed values
     * @param color    the colour (the column's or a default)
     * @param decimals the decimal digits of the values
     */
    public FormulaDataRow(JEVisDataSource ds, FormulaColumnDefinition column, FormulaColumnResult result, Color color, int decimals) {
        super(ds);
        this.column = column;
        this.result = result;
        setName(FormulaColumnSupport.MARK + " " + column.getName());
        setColor(color);
        setChartType(ChartType.LINE);
        setAxis(0);
        setDecimalDigits(decimals);
        String unit = result.getUnit();
        if (unit != null && !unit.trim().isEmpty()) {
            try {
                setUnit(unit.trim());
            } catch (Exception e) {
                setUnitLabel(unit.trim());
            }
        }
        if (result.getSamples() != null) {
            for (ChartSample sample : result.getSamples()) {
                if (!(sample.getValue() instanceof Number)) continue;
                VirtualSample virtualSample = new VirtualSample(sample.getTimestamp(), ((Number) sample.getValue()).doubleValue());
                virtualSample.setNote("");
                fixedSamples.add(virtualSample);
            }
        }
        setSomethingChanged(false);
    }

    /**
     * @return a colour from {@code #rrggbb}, the default grey when it is missing or invalid
     */
    public static Color color(String webColor) {
        try {
            if (webColor != null && !webColor.trim().isEmpty()) return Color.web(webColor.trim());
        } catch (Exception ignored) {
        }
        return Color.web(FormulaColumnSupport.DEFAULT_COLOR);
    }

    public FormulaColumnDefinition getColumn() {
        return column;
    }

    public FormulaColumnResult getResult() {
        return result;
    }

    /**
     * @return the unit label of the column ({@link FormulaColumnResult#getUnit()}), empty if none
     */
    public String getUnitText() {
        return result.getUnit() != null ? result.getUnit() : "";
    }

    @Override
    public List<JEVisSample> getSamples() {
        return fixedSamples;
    }

    @Override
    public JEVisObject getObject() {
        return null;
    }

    @Override
    public JEVisObject getDataProcessor() {
        return null;
    }

    @Override
    public JEVisAttribute getAttribute() {
        return null;
    }

    @Override
    public java.util.Map<org.joda.time.DateTime, JEVisSample> getNoteSamples() {
        return new java.util.TreeMap<>();
    }

    @Override
    public java.util.Map<org.joda.time.DateTime, JEVisSample> getUserDataMap() {
        return new java.util.TreeMap<>();
    }

    @Override
    public java.util.Map<Long, List<org.jevis.jeapi.ws.SampleHistoryEntry>> getCorrections() {
        return new java.util.HashMap<>();
    }

    @Override
    public boolean isStringData() {
        return false;
    }
}
