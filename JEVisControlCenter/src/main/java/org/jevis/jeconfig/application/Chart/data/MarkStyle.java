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

import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.i18n.I18n;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How the Control Center shows the marks of estimated values (R12): texts for tooltips and tables, the short chart
 * label and the style of marked points. The marks themselves are parsed by {@link ValueMarks} only.
 */
public final class MarkStyle {

    /** style of a table cell with an estimated value: lighter and italic, like the web app */
    public static final String ESTIMATED_CELL_STYLE = "-fx-font-style: italic; -fx-text-fill: #6b6b6b;";
    /** dash pattern of the chart marker of an estimated value (chartfx data style) */
    public static final String ESTIMATED_DASH = "strokeDashPattern=4, 3";
    public static final String SOLID_DASH = "strokeDashPattern=0";

    private MarkStyle() {
    }

    /** the language of the Control Center ("de", "en", ...), English when unknown */
    public static String language() {
        try {
            Locale locale = I18n.getInstance().getLocale();
            if (locale != null && !locale.getLanguage().isEmpty()) return locale.getLanguage();
        } catch (Exception ignored) {
            /* no language files loaded (tests) */
        }
        return "en";
    }

    private static boolean de(String language) {
        return language != null && language.toLowerCase(Locale.ROOT).startsWith("de");
    }

    /**
     * The marks of a value as shown: the row (analysis key "showEstimated") or dashboard widget switches them on, off
     * by default; switched off the value shows no tag, no grey italic style and no mark text.
     *
     * @param note the raw note of the value
     * @param show the switch of the row or widget
     * @return the marks, {@link ValueMarks#NONE} when switched off or unmarked
     */
    public static ValueMarks marks(String note, boolean show) {
        return show ? ValueMarks.of(note) : ValueMarks.NONE;
    }

    private static final java.util.concurrent.ConcurrentHashMap<Long, Object[]> LABELS = new java.util.concurrent.ConcurrentHashMap<>();

    /** R07: the source labels of a merged series' row (cached 5 minutes), empty for other rows */
    public static java.util.Map<String, String> labels(org.jevis.api.JEVisObject row) {
        if (row == null) return java.util.Collections.emptyMap();
        long now = System.currentTimeMillis();
        Object[] cached = LABELS.get(row.getID());
        if (cached != null && now - (Long) cached[0] < 300_000L) {
            @SuppressWarnings("unchecked") java.util.Map<String, String> labels = (java.util.Map<String, String>) cached[1];
            return labels;
        }
        java.util.Map<String, String> labels = org.jevis.commons.dataprocessing.merge.SeriesMergeJob.labelsOf(row);
        LABELS.put(row.getID(), new Object[]{now, labels});
        return labels;
    }

    /** R07: the readable mark text with the source labels of the row (keys when it is no merged series) */
    public static String text(ValueMarks marks, org.jevis.api.JEVisObject row) {
        if (marks.getSources().isEmpty()) return marks.text(language());
        return marks.text(language(), labels(row));
    }

    /**
     * The text of a dashboard value with the tag of its marks: "10,00 kWh · verteilt 38 %"; the text alone when the
     * widget does not show marks ("showEstimated") or the value is unmarked.
     */
    public static String withTag(String text, String note, boolean show, String language) {
        String tag = tag(marks(note, show), language);
        if (tag.isEmpty() || text == null || text.isEmpty()) return text;
        return text + " \u00b7 " + tag;
    }

    /** a share 0..1 in whole percent; a tiny share is still at least 1 % (like ValueMarks) */
    public static long percent(double share) {
        double clamped = Math.max(0, Math.min(1, share));
        long percent = Math.round(clamped * 100);
        if (percent == 0 && clamped > 0) percent = 1;
        return percent;
    }

    /**
     * the tag of a table: "verteilt 38 %" / "distributed 38 %" when the value was only distributed from meter readings,
     * "geschätzt 38 %" / "estimated 38 %" when values were filled or replaced, "markiert" / "marked" without share,
     * "" unmarked
     */
    public static String tag(ValueMarks marks, String language) {
        if (marks == null || marks.isEmpty()) return "";
        boolean de = de(language);
        if (!marks.isEstimated()) return de ? "markiert" : "marked";
        if (marks.isDistributedOnly()) return (de ? "verteilt " : "distributed ") + percent(marks.getEstimatedShare()) + " %";
        return (de ? "geschätzt " : "estimated ") + percent(marks.getEstimatedShare()) + " %";
    }

    /**
     * The short chart label of the marks that the classic note labels (G, L1, L2, D1, D2, U, ...) do not cover: a split
     * or aggregated estimated value gets "~38%", a meter exchange "MX". Null when there is nothing to add.
     *
     * @param note the raw note of the value
     */
    public static String chartLabel(String note) {
        ValueMarks marks = ValueMarks.of(note);
        if (marks.isEmpty()) return null;
        boolean aggregated = note.toLowerCase(Locale.ROOT).contains("est(");
        List<String> labels = new ArrayList<>();
        if ((aggregated || marks.getKinds().contains(ValueMarks.KIND_SPLIT)) && marks.isEstimated()) {
            labels.add("~" + percent(marks.getEstimatedShare()) + "%");
        }
        if (marks.getKinds().contains(ValueMarks.KIND_EXCHANGE)) labels.add("MX");
        return labels.isEmpty() ? null : String.join(", ", labels);
    }

    /** joins the non-empty parts with the separator; null when all are empty */
    public static String join(String separator, String... parts) {
        List<String> list = new ArrayList<>();
        for (String part : parts) {
            if (part != null && !part.trim().isEmpty()) list.add(part);
        }
        return list.isEmpty() ? null : String.join(separator, list);
    }

    /**
     * "davon nicht gemessen 12 %" / "of which not measured 12 %" (distributed and filled values together); "" when
     * nothing is estimated
     */
    public static String shareText(double share, String language) {
        if (!(share > 0)) return "";
        return (de(language) ? "davon nicht gemessen " : "of which not measured ") + percent(share) + " %";
    }

    /** the value-weighted estimated share of a series (0..1), values and notes in the same order */
    public static double estimatedShare(List<Double> values, List<String> notes) {
        List<ValueMarks> marks = new ArrayList<>(notes.size());
        for (String note : notes) marks.add(ValueMarks.of(note));
        return ValueMarks.combine(values, marks).getEstimatedShare();
    }

    /** the chartfx data style of the note marker of a value: lighter and dashed when estimated */
    public static String markerStyle(String color, String lighterColor, boolean estimated) {
        if (estimated) return "strokeColor=" + lighterColor + "; fillColor= " + lighterColor + ";" + ESTIMATED_DASH;
        return "strokeColor=" + color + "; fillColor= " + color + ";" + SOLID_DASH;
    }
}
