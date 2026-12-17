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

import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Quick values of selected table cells (item 04 C): sum, average, min, max, count, first, last and last − first of the
 * numbers in selection order (column by column, each from top to bottom). Also builds the tab-separated copy text.
 */
public final class QuickValues {
    private final int count;
    private final double sum;
    private final double min;
    private final double max;
    private final Double first;
    private final Double last;

    private QuickValues(int count, double sum, double min, double max, Double first, Double last) {
        this.count = count;
        this.sum = sum;
        this.min = min;
        this.max = max;
        this.first = first;
        this.last = last;
    }

    /**
     * @param values the numbers in selection order; null, NaN and infinite values are left out
     */
    public static QuickValues of(List<Double> values) {
        int count = 0;
        double sum = 0d;
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        Double first = null;
        Double last = null;
        for (Double value : values) {
            if (value == null || value.isNaN() || value.isInfinite()) continue;
            count++;
            sum += value;
            min = Math.min(min, value);
            max = Math.max(max, value);
            if (first == null) first = value;
            last = value;
        }
        return new QuickValues(count, sum, min, max, first, last);
    }

    public int getCount() {
        return count;
    }

    public Double getSum() {
        return count > 0 ? sum : null;
    }

    public Double getAvg() {
        return count > 0 ? sum / count : null;
    }

    public Double getMin() {
        return count > 0 ? min : null;
    }

    public Double getMax() {
        return count > 0 ? max : null;
    }

    public Double getFirst() {
        return first;
    }

    public Double getLast() {
        return last;
    }

    /**
     * @return last − first, null without numbers
     */
    public Double getDiff() {
        return count > 0 ? last - first : null;
    }

    /**
     * Tab-separated text of selected cells: the rectangle from the first to the last selected line and column, cells
     * that are not selected stay empty; lines end with a line feed.
     *
     * @param cells text by line index, then by column index
     */
    public static String copyText(SortedMap<Integer, SortedMap<Integer, String>> cells) {
        if (cells.isEmpty()) return "";
        SortedMap<Integer, Boolean> columns = new TreeMap<>();
        for (SortedMap<Integer, String> line : cells.values()) {
            for (Integer column : line.keySet()) columns.put(column, true);
        }
        int firstColumn = columns.firstKey();
        int lastColumn = columns.lastKey();
        StringBuilder out = new StringBuilder();
        for (int line = cells.firstKey(); line <= cells.lastKey(); line++) {
            Map<Integer, String> texts = cells.get(line);
            if (texts == null) continue;
            for (int column = firstColumn; column <= lastColumn; column++) {
                if (column > firstColumn) out.append('\t');
                String text = texts.get(column);
                if (text != null) out.append(text.replace('\t', ' ').replace('\n', ' '));
            }
            out.append('\n');
        }
        return out.toString();
    }
}
