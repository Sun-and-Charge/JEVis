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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisSample;
import org.jevis.api.JEVisUnit;
import org.jevis.commons.chart.*;
import org.jevis.commons.unit.ChartUnits.QuantityUnits;
import org.jevis.jeconfig.application.Chart.ChartType;
import org.joda.time.DateTime;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Calculated columns of a chart in the Control Center (item 04 C, "Berechnete Spalten"). Parsing, checking and
 * computing are done by JECommons {@link FormulaColumns} (the same rules as the web app); this class connects them to
 * the rows of a {@link ChartModel} ({@link ChartData}, {@link ChartDataRow}).
 * <ul>
 *   <li>A reference {@code [objectId]} or {@code [objectId:attribute]} points to the first row of the chart with that
 *   object id and attribute (no attribute = {@code Value}).</li>
 *   <li>Tables (vertical and horizontal) always show the columns; line, area, column and bar charts draw those with
 *   "Auch im Diagramm zeigen" as a dashed line; the other chart types ignore them.</li>
 *   <li>A total of a column is the sum when the expression only adds and subtracts summing rows (quantities), otherwise
 *   the average, like the sum line of the vertical table.</li>
 * </ul>
 */
public final class FormulaColumnSupport {

    /** mark of a calculated column in headings and legends */
    public static final String MARK = "ƒ";
    /** colour of a new calculated column (neutral grey, as the web app) */
    public static final String DEFAULT_COLOR = "#8a94a6";
    private static final Logger logger = LogManager.getLogger(FormulaColumnSupport.class);
    private static final Pattern REFERENCE = Pattern.compile("\\[\\s*(\\d+)\\s*(?::\\s*([^\\]]*?)\\s*)?\\]");

    private FormulaColumnSupport() {
    }

    // ---------------------------------------------------------------- chart types

    /**
     * @return true for chart types that draw calculated columns with "Auch im Diagramm zeigen" as a series
     */
    public static boolean drawsInChart(ChartType type) {
        if (type == null) return false;
        switch (type) {
            case LINE:
            case AREA:
            case COLUMN:
            case STACKED_AREA:
            case STACKED_COLUMN:
            case BAR:
                return true;
            default:
                return false;
        }
    }

    /**
     * @return true for chart types that show calculated columns at all (the tables and {@link #drawsInChart})
     */
    public static boolean shows(ChartType type) {
        return type == ChartType.TABLE_V || type == ChartType.TABLE_H || drawsInChart(type);
    }

    // ---------------------------------------------------------------- references and texts

    /**
     * @return the attribute of a row, {@code Value} when it has none
     */
    public static String attributeOf(ChartData row) {
        String attribute = row.getAttributeString();
        return attribute == null || attribute.trim().isEmpty() ? FormulaColumns.DEFAULT_ATTRIBUTE : attribute.trim();
    }

    /**
     * @return the reference of a row as it is written in an expression: {@code [2001]} or {@code [2001:Other]}
     */
    public static String reference(ChartData row) {
        String attribute = attributeOf(row);
        return FormulaColumns.DEFAULT_ATTRIBUTE.equals(attribute)
                ? "[" + row.getId() + "]"
                : "[" + row.getId() + ":" + attribute + "]";
    }

    /**
     * @return the first row of the list a reference points to, null if none
     */
    public static <T extends ChartData> T row(List<T> rows, long objectId, String attribute) {
        String wanted = attribute == null || attribute.trim().isEmpty() ? FormulaColumns.DEFAULT_ATTRIBUTE : attribute.trim();
        for (T row : rows) {
            if (row != null && row.getId() == objectId && attributeOf(row).equals(wanted)) return row;
        }
        return null;
    }

    /**
     * @return the name of a row as the charts show it (its own name, else the object name, else the reference)
     */
    public static String displayName(ChartData row) {
        if (row.getName() != null && !row.getName().trim().isEmpty()) return row.getName();
        try {
            if (row.getObjectName() != null) return row.getObjectName().getName();
        } catch (Exception ignored) {
        }
        return reference(row);
    }

    /**
     * The expression with row names instead of ids: {@code [2001] - [2002]} becomes {@code [Halle 1] - [Halle 2]};
     * references without a row of the chart stay as they are.
     */
    public static String readable(String expression, List<? extends ChartData> rows) {
        if (expression == null) return "";
        Matcher matcher = REFERENCE.matcher(expression);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String replacement = matcher.group();
            try {
                long id = Long.parseLong(matcher.group(1));
                String attribute = matcher.group(2) == null || matcher.group(2).isEmpty() ? FormulaColumns.DEFAULT_ATTRIBUTE : matcher.group(2);
                ChartData row = row(rows, id, attribute);
                if (row != null) {
                    String name = displayName(row);
                    replacement = FormulaColumns.DEFAULT_ATTRIBUTE.equals(attribute) ? "[" + name + "]" : "[" + name + ":" + attribute + "]";
                }
            } catch (NumberFormatException ignored) {
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /**
     * @return the heading of a calculated column: {@code ƒ name [unit]}
     */
    public static String header(String name, String unit) {
        String text = MARK + " " + (name != null ? name : "");
        return unit != null && !unit.trim().isEmpty() ? text + " [" + unit.trim() + "]" : text;
    }

    /**
     * Inserts a text at the caret (replacing the selection) and keeps a space to the neighbouring tokens.
     *
     * @return the new text and the caret behind the inserted text
     */
    public static Insertion insert(String value, String text, int selectionStart, int selectionEnd) {
        String current = value != null ? value : "";
        int from = Math.max(0, Math.min(selectionStart, current.length()));
        int to = Math.max(from, Math.min(selectionEnd, current.length()));
        String before = current.substring(0, from);
        String after = current.substring(to);
        String lead = !before.isEmpty() && !Character.isWhitespace(before.charAt(before.length() - 1))
                && before.charAt(before.length() - 1) != '(' ? " " : "";
        String trail = !after.isEmpty() && !Character.isWhitespace(after.charAt(0)) && after.charAt(0) != ')' ? " " : "";
        String result = before + lead + text + trail + after;
        return new Insertion(result, (before + lead + text).length());
    }

    /**
     * Result of {@link #insert}.
     */
    public static final class Insertion {
        private final String text;
        private final int caret;

        Insertion(String text, int caret) {
            this.text = text;
            this.caret = caret;
        }

        public String getText() {
            return text;
        }

        public int getCaret() {
            return caret;
        }
    }

    // ---------------------------------------------------------------- checking one column

    /**
     * A problem of a calculated column in the editor.
     */
    public enum Problem {
        NAME_EMPTY, NAME_LENGTH, NAME_TAKEN, TOO_MANY,
        EXPRESSION_EMPTY, EXPRESSION_LENGTH, SYNTAX, NO_REFERENCE, UNKNOWN_REFERENCE, TEXT_REFERENCE
    }

    /**
     * A problem with its detail: the position (1 = first character) for {@link Problem#SYNTAX}, the reference for
     * {@link Problem#UNKNOWN_REFERENCE} and {@link Problem#TEXT_REFERENCE}.
     */
    public static final class Check {
        private final Problem problem;
        private final String detail;

        Check(Problem problem, String detail) {
            this.problem = problem;
            this.detail = detail;
        }

        public Problem getProblem() {
            return problem;
        }

        public String getDetail() {
            return detail;
        }

        /** @return true for a problem of the name field, false for one of the formula */
        public boolean isName() {
            return problem == Problem.NAME_EMPTY || problem == Problem.NAME_LENGTH || problem == Problem.NAME_TAKEN
                    || problem == Problem.TOO_MANY;
        }

        @Override
        public String toString() {
            return problem + (detail != null ? " " + detail : "");
        }
    }

    /**
     * Checks a column before it is taken over (same rules as {@link FormulaColumns#validate}).
     *
     * @param column the edited column
     * @param others the other columns of the chart (without the edited one)
     * @param rows   the rows of the chart
     * @param isText true for text rows (String Data), may be null
     * @return the problems, empty if the column is fine
     */
    public static List<Check> check(FormulaColumnDefinition column, List<FormulaColumnDefinition> others,
                                    List<? extends ChartData> rows, Predicate<ChartData> isText) {
        List<Check> checks = new ArrayList<>();
        String name = column.getName() != null ? column.getName().trim() : "";
        if (name.isEmpty()) {
            checks.add(new Check(Problem.NAME_EMPTY, null));
        } else if (name.length() > FormulaColumns.MAX_NAME_LENGTH) {
            checks.add(new Check(Problem.NAME_LENGTH, String.valueOf(FormulaColumns.MAX_NAME_LENGTH)));
        } else if (others.stream().anyMatch(other -> other.getName() != null
                && other.getName().trim().equalsIgnoreCase(name))) {
            checks.add(new Check(Problem.NAME_TAKEN, null));
        }
        if (others.size() >= FormulaColumns.MAX_COLUMNS) {
            checks.add(new Check(Problem.TOO_MANY, String.valueOf(FormulaColumns.MAX_COLUMNS)));
        }

        String expression = column.getExpression() != null ? column.getExpression() : "";
        if (expression.trim().isEmpty()) {
            checks.add(new Check(Problem.EXPRESSION_EMPTY, null));
            return checks;
        }
        if (expression.length() > FormulaColumns.MAX_EXPRESSION_LENGTH) {
            checks.add(new Check(Problem.EXPRESSION_LENGTH, String.valueOf(FormulaColumns.MAX_EXPRESSION_LENGTH)));
            return checks;
        }
        FormulaColumns.Expression parsed;
        try {
            parsed = FormulaColumns.parse(expression);
        } catch (FormulaColumns.SyntaxException e) {
            checks.add(new Check(Problem.SYNTAX, String.valueOf(e.getPosition())));
            return checks;
        }
        if (parsed.getReferences().isEmpty()) {
            checks.add(new Check(Problem.NO_REFERENCE, null));
        }
        for (FormulaColumns.Reference reference : parsed.getReferences()) {
            ChartData row = row(rows, reference.getObjectId(), reference.getAttribute());
            if (row == null) {
                checks.add(new Check(Problem.UNKNOWN_REFERENCE, reference.toString()));
            } else if (isText != null && isText.test(row)) {
                checks.add(new Check(Problem.TEXT_REFERENCE, reference.toString()));
            }
        }
        return checks;
    }

    // ---------------------------------------------------------------- computing

    /**
     * The values of a row as input of {@link #evaluate(List, List)}.
     */
    public static final class RowValues {
        private final ChartData row;
        private final String unit;
        private final boolean stringData;
        private final boolean quantity;
        private final List<ChartSample> samples;

        /**
         * @param row        the row (object id and attribute)
         * @param unit       the unit label of the shown values
         * @param stringData true for text rows
         * @param quantity   true if the values add up (energy, volume), false for e.g. power or temperature
         * @param samples    the shown (aggregated, manipulated) values
         */
        public RowValues(ChartData row, String unit, boolean stringData, boolean quantity, List<ChartSample> samples) {
            this.row = row;
            this.unit = unit;
            this.stringData = stringData;
            this.quantity = quantity;
            this.samples = samples != null ? samples : new ArrayList<>();
        }

        public ChartData getRow() {
            return row;
        }
    }

    /**
     * Computes calculated columns per timestamp from the values of the rows (see {@link FormulaColumns#evaluate}).
     *
     * @param columns the columns of the chart
     * @param rows    the values of the rows of the chart, in chart order
     * @return one result per column with samples, unit and statistics; the statistics have a sum only for columns
     * that add up ({@link #isSummable})
     */
    public static List<FormulaColumnResult> evaluate(List<FormulaColumnDefinition> columns, List<RowValues> rows) {
        if (columns == null || columns.isEmpty()) return new ArrayList<>();
        ChartDefinition chart = new ChartDefinition();
        chart.setId(0);
        List<RowDefinition> definitions = new ArrayList<>();
        List<RowResult> results = new ArrayList<>();
        for (RowValues values : rows) {
            RowDefinition definition = new RowDefinition();
            definition.setObjectId(values.row.getId());
            definition.setAttribute(attributeOf(values.row));
            definitions.add(definition);

            RowResult result = new RowResult();
            result.setStatus(RowStatus.OK);
            result.setUnit(values.unit);
            result.setStringData(values.stringData);
            result.setSamples(values.samples);
            RowStatistics stats = FormulaColumns.statistics(values.samples);
            if (stats != null && values.quantity && !values.stringData) {
                double sum = 0d;
                for (ChartSample sample : values.samples) {
                    if (sample.getValue() instanceof Number) sum += ((Number) sample.getValue()).doubleValue();
                }
                stats.setSum(sum);
            }
            result.setStats(stats);
            results.add(result);
        }
        chart.setRows(definitions);
        chart.setFormulaColumns(columns);
        return FormulaColumns.evaluate(chart, results);
    }

    /**
     * Computes the calculated columns of a chart from its loaded rows (the values the chart shows).
     */
    public static List<FormulaColumnResult> evaluate(ChartModel chartModel, List<ChartDataRow> rows) {
        if (chartModel == null || chartModel.getFormulaColumns().isEmpty() || rows == null) return new ArrayList<>();
        List<RowValues> values = new ArrayList<>();
        QuantityUnits quantityUnits = new QuantityUnits();
        for (ChartDataRow row : rows) {
            if (row instanceof FormulaDataRow) continue;
            try {
                List<ChartSample> samples = new ArrayList<>();
                boolean stringData = row.isStringData();
                for (JEVisSample sample : row.getSamples()) {
                    try {
                        Object value = stringData ? sample.getValueAsString() : sample.getValueAsDouble();
                        samples.add(new ChartSample(sample.getTimestamp(), value, null));
                    } catch (Exception e) {
                        logger.debug("Skipping sample of {}", row.getName(), e);
                    }
                }
                JEVisUnit unit = row.getUnit();
                boolean quantity = false;
                try {
                    quantity = quantityUnits.isQuantityUnit(unit);
                    quantity = quantityUnits.isQuantityIfCleanData(row.getAttribute(), quantity);
                } catch (Exception e) {
                    logger.debug("Could not check the unit of {}", row.getName(), e);
                }
                values.add(new RowValues(row, unitText(unit), stringData, quantity, samples));
            } catch (Exception e) {
                logger.error("Could not read the values of {} for calculated columns", row.getName(), e);
            }
        }
        return evaluate(chartModel.getFormulaColumns(), values);
    }

    /**
     * Computes an expression once from one value per row (horizontal table, bar chart).
     *
     * @return the value, null if the expression is invalid, a referenced row has no value or it divides by zero
     */
    public static Double evaluateSingle(String expression, List<? extends ChartData> rows, Function<ChartData, Double> value) {
        try {
            FormulaColumns.Expression parsed = FormulaColumns.parse(expression);
            if (parsed.getReferences().isEmpty()) return null;
            for (FormulaColumns.Reference reference : parsed.getReferences()) {
                if (row(rows, reference.getObjectId(), reference.getAttribute()) == null) return null;
            }
            return parsed.evaluate(reference -> {
                ChartData row = row(rows, reference.getObjectId(), reference.getAttribute());
                Double v = row != null ? value.apply(row) : null;
                return v == null || v.isNaN() || v.isInfinite() ? null : v;
            });
        } catch (FormulaColumns.SyntaxException e) {
            return null;
        }
    }

    /**
     * The axis of a calculated column in a chart, as in the web app: the axis of a row with the same unit; another unit
     * gets the right axis while no row uses it (MWh next to kWh would lie flat on the left axis), else the left one.
     */
    public static int axisFor(String unit, List<ChartDataRow> rows) {
        String wanted = unit != null ? unit.trim() : "";
        boolean rightUsed = false;
        for (ChartDataRow row : rows) {
            if (row instanceof FormulaDataRow) continue;
            if (unitText(row.getUnit()).trim().equals(wanted)) return row.getAxis() == 1 ? 1 : 0;
            if (row.getAxis() == 1) rightUsed = true;
        }
        return rightUsed ? 0 : 1;
    }

    /**
     * @return true if the column adds up: its total is the sum (else the average)
     */
    public static boolean isSummable(FormulaColumnResult result) {
        return result != null && result.getStats() != null && result.getStats().getSum() != null;
    }

    /**
     * @return true if the expression adds up for one value per row: it only adds and subtracts references
     */
    public static boolean isSumOfReferences(String expression) {
        try {
            return FormulaColumns.parse(expression).isSumOfReferences();
        } catch (FormulaColumns.SyntaxException e) {
            return false;
        }
    }

    /**
     * @return the first row of the chart the expression references, null if none
     */
    public static <T extends ChartData> T firstReferencedRow(String expression, List<T> rows) {
        try {
            for (FormulaColumns.Reference reference : FormulaColumns.parse(expression).getReferences()) {
                T row = row(rows, reference.getObjectId(), reference.getAttribute());
                if (row != null) return row;
            }
        } catch (FormulaColumns.SyntaxException ignored) {
        }
        return null;
    }

    /**
     * @return the unit label of a unit as the charts show it
     */
    public static String unitText(JEVisUnit unit) {
        if (unit == null) return "";
        String text = String.valueOf(unit);
        if (text.isEmpty() || "null".equals(text)) text = unit.getLabel();
        return text != null ? text : "";
    }

    /**
     * @return the samples of a result between two timestamps (both included); all samples if a bound is null
     */
    public static List<ChartSample> between(List<ChartSample> samples, DateTime from, DateTime until) {
        List<ChartSample> out = new ArrayList<>();
        for (ChartSample sample : samples) {
            DateTime ts = sample.getTimestamp();
            if ((from == null || !ts.isBefore(from)) && (until == null || !ts.isAfter(until))) out.add(sample);
        }
        return out;
    }
}
