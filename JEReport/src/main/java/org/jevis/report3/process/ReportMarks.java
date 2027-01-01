/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.process;

import org.jevis.commons.dataprocessing.ValueMarks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Marks of estimated values in reports (R12). Every value map of a report link ({value, unit, timestamp}) gets
 * {@code est} (estimated share 0..1) and {@code mark} (readable text) when its note is marked; the
 * {@link MarkingPoiTransformer} uses them to style the filled cells.
 */
public final class ReportMarks {

    /** context key of the estimated share 0..1 of a value */
    public static final String EST = "est";
    /** context key of the readable mark text of a value */
    public static final String MARK = "mark";
    /** reports have no language setting; their texts are German like the report info (ReportInfo) */
    public static final String LANGUAGE = "de";

    /** a cell that shows exactly one value: {@code ${link.value[0].value}}, {@code ${s.value}} */
    private static final Pattern VALUE_EXPRESSION = Pattern.compile("^\\$\\{\\s*([^{}]+)\\.value\\s*}$");

    private ReportMarks() {
    }

    /** context key of the source text of a value of a merged series (R07), only when it has source shares */
    public static final String SOURCE = "src";

    /** puts est and mark of the note into the value map; nothing when unmarked */
    public static void put(Map<String, Object> valueMap, String note) {
        put(valueMap, note, java.util.Collections.emptyMap());
    }

    /**
     * Like {@link #put(Map, String)}; R07: the source shares of a merged series' value ({@code src}/{@code srcs}) go
     * into the mark text with the labels of its sources and into {@link #SOURCE}.
     */
    public static void put(Map<String, Object> valueMap, String note, Map<String, String> labels) {
        ValueMarks marks = ValueMarks.of(note);
        if (marks.isEmpty()) return;
        valueMap.put(EST, Math.round(marks.getEstimatedShare() * 1000) / 1000d);
        String text = marks.text(LANGUAGE, labels);
        valueMap.put(MARK, text);
        if (!marks.getSources().isEmpty()) valueMap.put(SOURCE, text);
    }

    private static final java.util.concurrent.ConcurrentHashMap<Long, Object[]> LABELS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long LABELS_TTL = 10 * 60_000L;

    /** the source labels of a merged series' row (cached 10 minutes), empty for other rows */
    public static Map<String, String> labels(org.jevis.api.JEVisObject row) {
        if (row == null) return java.util.Collections.emptyMap();
        long now = System.currentTimeMillis();
        Object[] cached = LABELS.get(row.getID());
        if (cached != null && now - (Long) cached[0] < LABELS_TTL) {
            @SuppressWarnings("unchecked") Map<String, String> labels = (Map<String, String>) cached[1];
            return labels;
        }
        Map<String, String> labels = org.jevis.commons.dataprocessing.merge.SeriesMergeJob.labelsOf(row);
        LABELS.put(row.getID(), new Object[]{now, labels});
        return labels;
    }

    /**
     * The note of a value summed or averaged by the report itself: {@code est(p,kinds)} weighted by the values,
     * null when none of the parts is marked.
     */
    public static String combinedNote(List<Double> values, List<String> notes) {
        List<ValueMarks> marks = new ArrayList<>(notes.size());
        for (String note : notes) marks.add(ValueMarks.of(note));
        ValueMarks combined = ValueMarks.combine(values, marks);
        String est = combined.toEstToken();
        String src = combined.toSourceToken();
        if (src == null || src.isEmpty()) return est;
        return est == null || est.isEmpty() ? src : est + "," + src;
    }

    /**
     * The expression of the value map of a template cell that shows a single value, e.g. {@code link.value[0]} for
     * {@code ${link.value[0].value}}; null for any other cell.
     */
    public static String valueOwner(Object templateCellValue) {
        if (!(templateCellValue instanceof String)) return null;
        Matcher matcher = VALUE_EXPRESSION.matcher(((String) templateCellValue).trim());
        return matcher.matches() ? matcher.group(1).trim() : null;
    }

    /** the estimated share of an evaluated {@code est}, 0 when it is none */
    public static double share(Object est) {
        if (est instanceof Number) return ((Number) est).doubleValue();
        if (est instanceof String) {
            try {
                return Double.parseDouble((String) est);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }
}
