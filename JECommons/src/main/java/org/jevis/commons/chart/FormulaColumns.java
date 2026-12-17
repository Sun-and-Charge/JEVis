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

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Formula columns of a chart (item 04 C, table calculations): parser, validation and evaluation.
 * <p>
 * Expressions are basic arithmetic only: references {@code [objectId]} or {@code [objectId:attribute]} (attribute
 * default {@value #DEFAULT_ATTRIBUTE}) to rows of the same chart, decimal numbers ({@code .} or {@code ,} as decimal
 * separator), {@code + - * /} (also {@code ×}, {@code ÷}, {@code −}), unary minus and brackets. No functions, no
 * references to other formula columns.
 * <p>
 * Evaluation is per timestamp over the values of the rows as the data answer delivers them (aggregated, manipulated,
 * converted to the unit of the row): a timestamp gets a value only if every referenced row has a numeric value there;
 * division by zero or a non-finite result gives no value. Notes are not carried over.
 */
public final class FormulaColumns {
    public static final String DEFAULT_ATTRIBUTE = "Value";
    public static final int MAX_COLUMNS = 20;
    public static final int MAX_NAME_LENGTH = 100;
    public static final int MAX_EXPRESSION_LENGTH = 1000;
    public static final Pattern ID = Pattern.compile("[A-Za-z0-9_]{1,20}");
    private static final double SAME_FACTOR = 1e-9;

    private FormulaColumns() {
    }

    // ---------------------------------------------------------------- model

    /**
     * A reference to a row of the chart: object id and attribute.
     */
    public static final class Reference {
        private final long objectId;
        private final String attribute;

        public Reference(long objectId, String attribute) {
            this.objectId = objectId;
            this.attribute = attribute == null || attribute.trim().isEmpty() ? DEFAULT_ATTRIBUTE : attribute.trim();
        }

        public long getObjectId() {
            return objectId;
        }

        public String getAttribute() {
            return attribute;
        }

        /**
         * @return true if the row shows this object and attribute (a row without attribute counts as "Value")
         */
        public boolean matches(RowDefinition row) {
            String rowAttribute = row.getAttribute() == null || row.getAttribute().isEmpty() ? DEFAULT_ATTRIBUTE : row.getAttribute();
            return row.getObjectId() == objectId && rowAttribute.equals(attribute);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Reference)) return false;
            Reference that = (Reference) o;
            return objectId == that.objectId && attribute.equals(that.attribute);
        }

        @Override
        public int hashCode() {
            return Objects.hash(objectId, attribute);
        }

        @Override
        public String toString() {
            return DEFAULT_ATTRIBUTE.equals(attribute) ? "[" + objectId + "]" : "[" + objectId + ":" + attribute + "]";
        }
    }

    /**
     * A syntax error of an expression.
     */
    public static final class SyntaxException extends Exception {
        private final int position;
        private final String detail;

        SyntaxException(int position, String detail) {
            super("Syntax error at position " + position + ": " + detail);
            this.position = position;
            this.detail = detail;
        }

        /**
         * @return the position of the error, 1 = first character
         */
        public int getPosition() {
            return position;
        }

        /**
         * @return what is wrong, without the position
         */
        public String getDetail() {
            return detail;
        }
    }

    /**
     * A parsed expression.
     */
    public static final class Expression {
        private final Node root;
        private final List<Reference> references;

        private Expression(Node root, List<Reference> references) {
            this.root = root;
            this.references = Collections.unmodifiableList(references);
        }

        /**
         * @return the distinct references in the order of their first occurrence
         */
        public List<Reference> getReferences() {
            return references;
        }

        /**
         * @param values value of a reference, {@code null} if it has none
         * @return the result, {@code null} if a reference has no value, on division by zero or a non-finite result
         */
        public Double evaluate(Function<Reference, Double> values) {
            double result = root.eval(values);
            return Double.isNaN(result) || Double.isInfinite(result) ? null : result;
        }

        /**
         * @return true if the expression only adds and subtracts references (brackets and unary minus allowed, no
         * numbers): then the sum of the column is the sum of its values
         */
        public boolean isSumOfReferences() {
            return root.isSumOfReferences();
        }

        /**
         * @return true if the expression is a scaled sum of references: each reference times or divided by a constant,
         * added and subtracted, without a constant term (e.g. [1] / 1000, ([1] + [2]) * 0,4); its column adds up too
         */
        public boolean isLinear() {
            return root.isLinear();
        }
    }

    private interface Node {
        /**
         * @return the value, NaN if there is none
         */
        double eval(Function<Reference, Double> values);

        boolean isSumOfReferences();

        /** a linear form of references without a constant term */
        boolean isLinear();

        /** only numbers */
        boolean isConstant();
    }

    private static final class NumberNode implements Node {
        private final double value;

        NumberNode(double value) {
            this.value = value;
        }

        @Override
        public double eval(Function<Reference, Double> values) {
            return value;
        }

        @Override
        public boolean isSumOfReferences() {
            return false;
        }

        @Override
        public boolean isLinear() {
            return false;
        }

        @Override
        public boolean isConstant() {
            return true;
        }
    }

    private static final class ReferenceNode implements Node {
        private final Reference reference;

        ReferenceNode(Reference reference) {
            this.reference = reference;
        }

        @Override
        public double eval(Function<Reference, Double> values) {
            Double value = values.apply(reference);
            return value == null ? Double.NaN : value;
        }

        @Override
        public boolean isSumOfReferences() {
            return true;
        }

        @Override
        public boolean isLinear() {
            return true;
        }

        @Override
        public boolean isConstant() {
            return false;
        }
    }

    private static final class NegateNode implements Node {
        private final Node operand;

        NegateNode(Node operand) {
            this.operand = operand;
        }

        @Override
        public double eval(Function<Reference, Double> values) {
            return -operand.eval(values);
        }

        @Override
        public boolean isSumOfReferences() {
            return operand.isSumOfReferences();
        }

        @Override
        public boolean isLinear() {
            return operand.isLinear();
        }

        @Override
        public boolean isConstant() {
            return operand.isConstant();
        }
    }

    private static final class BinaryNode implements Node {
        private final char operator;
        private final Node left;
        private final Node right;

        BinaryNode(char operator, Node left, Node right) {
            this.operator = operator;
            this.left = left;
            this.right = right;
        }

        @Override
        public double eval(Function<Reference, Double> values) {
            double a = left.eval(values);
            if (Double.isNaN(a)) return Double.NaN;
            double b = right.eval(values);
            if (Double.isNaN(b)) return Double.NaN;
            switch (operator) {
                case '+':
                    return a + b;
                case '-':
                    return a - b;
                case '*':
                    return a * b;
                default:
                    /* division by zero gives no value */
                    return b == 0d ? Double.NaN : a / b;
            }
        }

        @Override
        public boolean isSumOfReferences() {
            return (operator == '+' || operator == '-') && left.isSumOfReferences() && right.isSumOfReferences();
        }

        @Override
        public boolean isLinear() {
            switch (operator) {
                case '+':
                case '-':
                    return left.isLinear() && right.isLinear();
                case '*':
                    return (left.isLinear() && right.isConstant()) || (left.isConstant() && right.isLinear());
                default:
                    return left.isLinear() && right.isConstant();
            }
        }

        @Override
        public boolean isConstant() {
            return left.isConstant() && right.isConstant();
        }
    }

    // ---------------------------------------------------------------- parser

    /**
     * Parses an expression.
     *
     * @throws SyntaxException with the position (1 = first character) of the problem
     */
    public static Expression parse(String text) throws SyntaxException {
        return new Parser(text != null ? text : "").parse();
    }

    private static final class Parser {
        private final String text;
        private final List<Reference> references = new ArrayList<>();
        private int pos = 0;

        Parser(String text) {
            this.text = text;
        }

        Expression parse() throws SyntaxException {
            skipSpaces();
            if (pos >= text.length()) throw new SyntaxException(1, "the expression is empty");
            Node root = sum();
            skipSpaces();
            if (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == ')') throw error("')' without '('");
                if (isOperandStart(c)) throw error("operator expected");
                throw unexpected();
            }
            return new Expression(root, references);
        }

        private Node sum() throws SyntaxException {
            Node node = product();
            while (true) {
                skipSpaces();
                if (pos >= text.length()) return node;
                char op = operator(text.charAt(pos));
                if (op != '+' && op != '-') return node;
                pos++;
                node = new BinaryNode(op, node, product());
            }
        }

        private Node product() throws SyntaxException {
            Node node = unary();
            while (true) {
                skipSpaces();
                if (pos >= text.length()) return node;
                char op = operator(text.charAt(pos));
                if (op != '*' && op != '/') return node;
                pos++;
                node = new BinaryNode(op, node, unary());
            }
        }

        private Node unary() throws SyntaxException {
            skipSpaces();
            if (pos < text.length() && operator(text.charAt(pos)) == '-') {
                pos++;
                return new NegateNode(unary());
            }
            return primary();
        }

        private Node primary() throws SyntaxException {
            skipSpaces();
            if (pos >= text.length()) throw new SyntaxException(text.length() + 1, "unexpected end, number, reference or '(' expected");
            char c = text.charAt(pos);
            if (c == '(') {
                pos++;
                Node inner = sum();
                skipSpaces();
                if (pos >= text.length()) throw new SyntaxException(text.length() + 1, "')' expected");
                if (text.charAt(pos) != ')') {
                    if (isOperandStart(text.charAt(pos))) throw error("operator or ')' expected");
                    throw error("')' expected");
                }
                pos++;
                return inner;
            }
            if (c == '[') return reference();
            if (isDigit(c)) return number();
            if (c == '.' || c == ',') throw error("digit expected before the decimal separator");
            if (operator(c) != 0 || c == ')') throw error("number, reference or '(' expected");
            throw unexpected();
        }

        private Node reference() throws SyntaxException {
            int start = pos;
            pos++;
            skipSpaces();
            int idStart = pos;
            while (pos < text.length() && isDigit(text.charAt(pos))) pos++;
            if (pos == idStart) {
                if (pos >= text.length()) throw new SyntaxException(text.length() + 1, "object id and ']' expected");
                throw error("object id expected");
            }
            long id;
            try {
                id = Long.parseLong(text.substring(idStart, pos));
            } catch (NumberFormatException e) {
                throw new SyntaxException(idStart + 1, "object id too large");
            }
            skipSpaces();
            String attribute = DEFAULT_ATTRIBUTE;
            if (pos < text.length() && text.charAt(pos) == ':') {
                pos++;
                int attributeStart = pos;
                while (pos < text.length() && text.charAt(pos) != ']' && text.charAt(pos) != '[') pos++;
                attribute = text.substring(attributeStart, pos).trim();
                if (attribute.isEmpty()) throw new SyntaxException(attributeStart + 1, "attribute expected");
            }
            if (pos >= text.length()) throw new SyntaxException(text.length() + 1, "']' expected (reference opened at position " + (start + 1) + ")");
            if (text.charAt(pos) != ']') throw error("']' expected");
            pos++;
            Reference reference = new Reference(id, attribute);
            if (!references.contains(reference)) references.add(reference);
            return new ReferenceNode(reference);
        }

        private Node number() throws SyntaxException {
            int start = pos;
            while (pos < text.length() && isDigit(text.charAt(pos))) pos++;
            if (pos < text.length() && (text.charAt(pos) == '.' || text.charAt(pos) == ',')) {
                pos++;
                int fraction = pos;
                while (pos < text.length() && isDigit(text.charAt(pos))) pos++;
                if (pos == fraction) throw new SyntaxException(pos + 1, "digit expected after the decimal separator");
                if (pos < text.length() && (text.charAt(pos) == '.' || text.charAt(pos) == ',')) {
                    throw error("only one decimal separator allowed");
                }
            }
            String number = text.substring(start, pos).replace(',', '.');
            return new NumberNode(Double.parseDouble(number));
        }

        private void skipSpaces() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
        }

        private SyntaxException error(String detail) {
            return new SyntaxException(pos + 1, detail);
        }

        private SyntaxException unexpected() {
            char c = text.charAt(pos);
            if (Character.isLetter(c)) return error("unexpected '" + c + "', functions and names are not allowed (rows as [id])");
            return error("unexpected '" + c + "'");
        }

        private static boolean isOperandStart(char c) {
            return c == '(' || c == '[' || isDigit(c);
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }

        /**
         * @return the operator of the character ({@code + - * /}), 0 if it is none
         */
        private static char operator(char c) {
            switch (c) {
                case '+':
                    return '+';
                case '-':
                case '−': /* − minus sign */
                    return '-';
                case '*':
                case '×': /* × */
                    return '*';
                case '/':
                case '÷': /* ÷ */
                    return '/';
                default:
                    return 0;
            }
        }
    }

    // ---------------------------------------------------------------- validation

    /**
     * Validates the formula columns of a chart against the rows of the chart.
     *
     * @param chart     the chart with its rows and formula columns
     * @param isTextRow true for rows with text values (String Data), may be {@code null}
     * @param prefix    prefix of the messages, e.g. {@code charts[0].}
     * @return the problems, empty if the columns are valid
     */
    public static List<String> validate(ChartDefinition chart, Predicate<RowDefinition> isTextRow, String prefix) {
        List<String> messages = new ArrayList<>();
        List<FormulaColumnDefinition> columns = chart.getFormulaColumns();
        if (columns == null || columns.isEmpty()) return messages;
        String p = prefix != null ? prefix : "";
        if (columns.size() > MAX_COLUMNS) {
            messages.add("More than " + MAX_COLUMNS + " formula columns in " + p + "formulaColumns");
        }
        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < columns.size(); i++) {
            FormulaColumnDefinition column = columns.get(i);
            String key = p + "formulaColumns[" + i + "].";
            if (column.getId() == null || !ID.matcher(column.getId()).matches()) {
                messages.add("Invalid " + key + "id (letters, digits and _, at most 20 characters)");
            } else if (!ids.add(column.getId())) {
                messages.add("Duplicate formula column id: " + column.getId());
            }
            String name = column.getName() != null ? column.getName().trim() : "";
            if (name.isEmpty()) {
                messages.add("Missing " + key + "name");
            } else if (name.length() > MAX_NAME_LENGTH) {
                messages.add(key + "name longer than " + MAX_NAME_LENGTH + " characters");
            } else if (!names.add(name.toLowerCase(Locale.ROOT))) {
                messages.add("Duplicate formula column name: " + name);
            }
            String expression = column.getExpression();
            if (expression != null && expression.length() > MAX_EXPRESSION_LENGTH) {
                messages.add(key + "expression longer than " + MAX_EXPRESSION_LENGTH + " characters");
                continue;
            }
            Expression parsed;
            try {
                parsed = parse(expression);
            } catch (SyntaxException e) {
                messages.add(key + "expression: " + e.getMessage());
                continue;
            }
            if (parsed.getReferences().isEmpty()) {
                messages.add(key + "expression: at least one row reference [id] expected");
            }
            for (Reference reference : parsed.getReferences()) {
                RowDefinition row = row(chart, reference);
                if (row == null) {
                    messages.add(key + "expression: unknown reference " + reference + " (no row of this chart)");
                } else if (isTextRow != null && isTextRow.test(row)) {
                    messages.add(key + "expression: reference " + reference + " is a text row");
                }
            }
        }
        return messages;
    }

    /**
     * @return the first row of the chart with the object and attribute of the reference, null if none
     */
    public static RowDefinition row(ChartDefinition chart, Reference reference) {
        for (RowDefinition row : chart.getRows()) {
            if (reference.matches(row)) return row;
        }
        return null;
    }

    /**
     * @return the next free id {@code f1}, {@code f2}, ... of the chart
     */
    public static String nextId(Collection<String> used) {
        int n = 1;
        while (used.contains("f" + n)) n++;
        return "f" + n;
    }

    // ---------------------------------------------------------------- evaluation

    /**
     * Computes the formula columns of a chart.
     *
     * @param chart the chart
     * @param rows  the results of the rows of the chart, in the order of {@link ChartDefinition#getRows()}
     * @return one result per formula column, empty for pie charts (their rows have no time series)
     */
    public static List<FormulaColumnResult> evaluate(ChartDefinition chart, List<RowResult> rows) {
        List<FormulaColumnResult> results = new ArrayList<>();
        if (chart.getFormulaColumns() == null || chart.getFormulaColumns().isEmpty()) return results;
        if (chart.getType() == AnalysisChartType.PIE) return results;
        Map<RowDefinition, RowResult> byRow = new IdentityHashMap<>();
        for (int i = 0; i < chart.getRows().size() && i < rows.size(); i++) {
            byRow.put(chart.getRows().get(i), rows.get(i));
        }
        for (FormulaColumnDefinition column : chart.getFormulaColumns()) {
            results.add(evaluate(chart, column, byRow));
        }
        return results;
    }

    private static FormulaColumnResult evaluate(ChartDefinition chart, FormulaColumnDefinition column,
                                                Map<RowDefinition, RowResult> byRow) {
        FormulaColumnResult result = new FormulaColumnResult();
        result.setKey(chart.getId() + "-" + column.getId());
        result.setId(column.getId());
        result.setName(column.getName());
        result.setColor(column.getColor());
        result.setDecimalDigits(column.getDecimalDigits());
        result.setShowInChart(column.isShowInChart());
        result.setUnit(column.getUnit() != null && !column.getUnit().trim().isEmpty() ? column.getUnit() : null);

        Expression expression;
        try {
            expression = parse(column.getExpression());
        } catch (SyntaxException e) {
            return fail(result, RowStatus.ERROR, e.getMessage());
        }
        if (expression.getReferences().isEmpty()) {
            return fail(result, RowStatus.ERROR, "No row reference");
        }

        List<RowResult> referenced = new ArrayList<>();
        String error = null;
        boolean noPermission = false;
        for (Reference reference : expression.getReferences()) {
            RowDefinition row = row(chart, reference);
            RowResult rowResult = row != null ? byRow.get(row) : null;
            if (rowResult == null) {
                if (error == null) error = "Unknown reference " + reference;
                continue;
            }
            if (rowResult.getStatus() == RowStatus.NO_PERMISSION) {
                noPermission = true;
            } else if (rowResult.getStatus() == RowStatus.ERROR) {
                if (error == null) error = "Row " + reference + ": " + (rowResult.getMessage() != null ? rowResult.getMessage() : "error");
            } else if (rowResult.isStringData()) {
                if (error == null) error = "Row " + reference + " is a text row";
            }
            referenced.add(rowResult);
        }
        if (noPermission) return fail(result, RowStatus.NO_PERMISSION, null);
        if (error != null) return fail(result, RowStatus.ERROR, error);
        if (result.getUnit() == null) result.setUnit(referenced.get(0).getUnit());

        /* numeric values by timestamp of every referenced row */
        List<Map<Long, Double>> values = new ArrayList<>();
        for (RowResult rowResult : referenced) values.add(numericValues(rowResult));
        Map<Reference, Integer> index = new HashMap<>();
        for (int i = 0; i < expression.getReferences().size(); i++) index.put(expression.getReferences().get(i), i);

        Map<Long, org.joda.time.DateTime> times = new TreeMap<>();
        for (ChartSample sample : referenced.get(0).getSamples()) {
            times.putIfAbsent(sample.getMillis(), sample.getTimestamp());
        }
        List<ChartSample> samples = new ArrayList<>();
        for (Map.Entry<Long, org.joda.time.DateTime> time : times.entrySet()) {
            long millis = time.getKey();
            Double value = expression.evaluate(reference -> values.get(index.get(reference)).get(millis));
            if (value != null) samples.add(new ChartSample(time.getValue(), value, null));
        }
        result.setSamples(samples);
        result.setCount(samples.size());
        if (samples.isEmpty()) {
            result.setStatus(RowStatus.NO_DATA);
            return result;
        }
        result.setStatus(RowStatus.OK);
        result.setLastTimestamp(samples.get(samples.size() - 1).getTimestamp());
        RowStatistics stats = statistics(samples);
        if (expression.isSumOfReferences()) sum(stats, samples, referenced, values, false);
        else if (expression.isLinear()) sum(stats, samples, referenced, values, true);
        result.setStats(stats);
        return result;
    }

    private static FormulaColumnResult fail(FormulaColumnResult result, RowStatus status, String message) {
        result.setStatus(status);
        result.setMessage(message);
        if (status == RowStatus.NO_PERMISSION) result.setUnit(null);
        result.setSamples(new ArrayList<>());
        result.setStats(null);
        return result;
    }

    private static Map<Long, Double> numericValues(RowResult row) {
        Map<Long, Double> values = new HashMap<>();
        if (row.getSamples() == null) return values;
        for (ChartSample sample : row.getSamples()) {
            Double value = number(sample);
            if (value != null) values.putIfAbsent(sample.getMillis(), value);
        }
        return values;
    }

    private static Double number(ChartSample sample) {
        Object value = sample.getValue();
        double d;
        if (value instanceof Number) {
            d = ((Number) value).doubleValue();
        } else if (value instanceof String) {
            try {
                d = Double.parseDouble((String) value);
            } catch (NumberFormatException e) {
                return null;
            }
        } else {
            return null;
        }
        return Double.isNaN(d) || Double.isInfinite(d) ? null : d;
    }

    /**
     * Min, max, average, count and first/last of samples with numeric values; no sum.
     *
     * @return the statistics, null without numeric values
     */
    public static RowStatistics statistics(List<ChartSample> samples) {
        RowStatistics stats = new RowStatistics();
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        double sum = 0d;
        int count = 0;
        for (ChartSample sample : samples) {
            Double value = number(sample);
            if (value == null) continue;
            min = Math.min(min, value);
            max = Math.max(max, value);
            sum += value;
            count++;
            stats.setLast(value, sample.getMillis());
            if (stats.getFirst() == null) stats.setFirst(value, sample.getMillis());
        }
        if (count == 0) return null;
        stats.setMin(min);
        stats.setMax(max);
        stats.setAvg(sum / count);
        stats.setCount(count);
        return stats;
    }

    /**
     * The sum rule of formula columns: a sum only if the expression adds and subtracts rows that have a sum, all with
     * the same sum unit and the same scale from values to sum (1 for quantities, e.g. 0.25 for kW of quarter hours to
     * kWh). A scaled sum ({@link Expression#isLinear()}, e.g. kWh / 1000) adds up only for rows whose sum is the sum of
     * their values (quantities); its sum has the unit of the column.
     */
    private static void sum(RowStatistics stats, List<ChartSample> samples, List<RowResult> referenced,
                            List<Map<Long, Double>> values, boolean scaled) {
        Double factor = null;
        String sumUnit = null;
        for (int i = 0; i < referenced.size(); i++) {
            RowResult row = referenced.get(i);
            RowStatistics rowStats = row.getStats();
            if (rowStats == null || rowStats.getSum() == null) return;
            double rowFactor;
            if (rowStats.getSumUnit() == null || rowStats.getSumUnit().equals(row.getUnit())) {
                rowFactor = 1d;
            } else {
                double raw = 0d;
                for (Double value : values.get(i).values()) raw += value;
                if (raw == 0d) return;
                rowFactor = rowStats.getSum() / raw;
            }
            if (factor == null) {
                factor = rowFactor;
                sumUnit = rowStats.getSumUnit();
            } else if (Math.abs(factor - rowFactor) > SAME_FACTOR * Math.max(1d, Math.abs(factor))
                    || !Objects.equals(sumUnit, rowStats.getSumUnit())) {
                return;
            }
        }
        if (factor == null) return;
        if (scaled && Math.abs(factor - 1d) > SAME_FACTOR) return;
        double sum = 0d;
        for (ChartSample sample : samples) sum += (Double) sample.getValue();
        stats.setSum(sum * factor);
        stats.setSumUnit(scaled ? null : sumUnit);
    }
}
