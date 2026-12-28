/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.data.reportlink;

import java.util.List;
import java.util.Map;

/**
 * Tender point 07: summary fields of a report link, next to {@code value} (the list of {timestamp, value, unit}):
 * {@code sum}, {@code avg}, {@code min}, {@code max}, {@code first}, {@code last} (Double, null without numeric
 * values), {@code count} (number of numeric values) and {@code unit} (of the first value, "" without one). Templates
 * use {@code ${r1.sum}} etc. (the standard template's overview).
 */
public final class LinkSummary {

    public static final String SUM = "sum";
    public static final String AVG = "avg";
    public static final String MIN = "min";
    public static final String MAX = "max";
    public static final String COUNT = "count";
    public static final String FIRST = "first";
    public static final String LAST = "last";
    public static final String UNIT = "unit";
    static final String VALUES = "value";
    /** unit of the placeholder sample of a period without data ({@code ProcessHelper.defSampleMap}) */
    static final String NO_UNIT = "NO UNIT";

    private LinkSummary() {
    }

    /** adds the summary fields to the link map (a field the map already has, e.g. an attribute "Unit", is kept) */
    public static void put(Map<String, Object> linkMap) {
        Object values = linkMap.get(VALUES);
        double sum = 0;
        Double min = null, max = null, first = null, last = null;
        int count = 0;
        String unit = "";
        if (values instanceof List) {
            for (Object entry : (List<?>) values) {
                if (!(entry instanceof Map)) continue;
                Map<?, ?> sample = (Map<?, ?>) entry;
                Object value = sample.get("value");
                if (!(value instanceof Number)) continue;
                double v = ((Number) value).doubleValue();
                if (Double.isNaN(v) || Double.isInfinite(v)) continue;
                if (count == 0) {
                    first = v;
                    Object u = sample.get("unit");
                    unit = u != null && !NO_UNIT.equals(u) ? u.toString() : "";
                }
                last = v;
                min = min == null ? v : Math.min(min, v);
                max = max == null ? v : Math.max(max, v);
                sum += v;
                count++;
            }
        }
        putIfAbsent(linkMap, SUM, count > 0 ? sum : null);
        putIfAbsent(linkMap, AVG, count > 0 ? sum / count : null);
        putIfAbsent(linkMap, MIN, min);
        putIfAbsent(linkMap, MAX, max);
        putIfAbsent(linkMap, COUNT, count);
        putIfAbsent(linkMap, FIRST, first);
        putIfAbsent(linkMap, LAST, last);
        putIfAbsent(linkMap, UNIT, unit);
    }

    /** a null value is left out (a ConcurrentHashMap takes none; JXLS shows a missing field as empty cell) */
    private static void putIfAbsent(Map<String, Object> map, String key, Object value) {
        if (value != null && !map.containsKey(key)) map.put(key, value);
    }
}
