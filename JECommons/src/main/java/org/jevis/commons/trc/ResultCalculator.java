/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.trc;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.calculation.CalcExpressions;
import org.jevis.commons.chart.TimeRange;
import org.jevis.commons.datetime.HolidayCalendar;
import org.jevis.commons.datetime.PeriodHelper;
import org.jevis.commons.object.plugin.RangingValues;
import org.jevis.commons.unit.ChartUnits.QuantityUnits;
import org.joda.time.DateTime;
import org.joda.time.Days;
import org.joda.time.LocalDate;
import org.joda.time.LocalDateTime;
import org.joda.time.Period;

import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Evaluates a result calculation template ({@link RCTemplate}) for a time frame: the calculation of the Control
 * Center's {@code OutputView} ("Template Result Calculation" and the view of the "Accounting Plugin"), ported from
 * {@code OutputView.buildOutput} and {@code TemplateInput.CreateValues/getValue}. Shared by the Control Center and the
 * web service.
 * <p>
 * The objects of the inputs must be set ({@link TemplateInput#getObjectID()}, see
 * {@link #link(RCTemplate, SelectionTemplate, Map)}). Objects the data source does not return (missing or not readable)
 * are never read; the input counts as having no values and a warning is added.
 *
 * <h2>Per formula</h2>
 * <ol>
 *     <li>Time frame: the requested one, or with a time restriction (fixed and reducing time frame, both among the time
 *     frames enabled in the template) from the start of the fixed time frame to the end reduced by the reducing time
 *     frame.</li>
 *     <li>Inputs (in the order of the template): {@code STRING} inputs and the attribute {@code Name} make the formula a
 *     text formula; {@code SUM/AVG/MIN/MAX} are aggregated over the time frame (each with its own time restriction) and
 *     have one value at its start; {@code NON_PERIODIC} has the last value at or before the start (its dependency adds
 *     time steps); {@code LAST} the latest value; {@code YEARLY_VALUE} the last value inside the calendar year of the
 *     start (a sample of an earlier year is not used, as in the Control Center), prorated to the whole days of the time
 *     frame ({@link #daysOfInterval}); {@code RANGING_VALUE} the value of the ranging table for the value of its
 *     dependency. The time steps are all time stamps of these values; {@code NON_PERIODIC} is carried forward,
 *     {@code LAST} repeated and {@code YEARLY_VALUE} spread (divided by the number of time steps).</li>
 *     <li>Per time step at which all inputs have a value, all inputs and the results of the formulas used as inputs
 *     are substituted (whole variable names only) and the formula is evaluated ({@link CalcExpressions}). The results
 *     are summed if the unit of the output is a quantity unit, else averaged.</li>
 *     <li>If no time step could be evaluated or the result is {@code 0}, the formula is evaluated once with the first
 *     value of every input (the old behaviour).</li>
 *     <li>NaN/infinite results are {@code 0}; formulas that cannot be evaluated have no result ({@code 0} for the
 *     formulas using them).</li>
 * </ol>
 * The old Control Center substituted only the last input per time step (so the time steps failed and the first
 * values were used) and replaced variable names inside longer names. It also prorated {@code YEARLY_VALUE} to one day
 * less than the time frame (a month ending at 23:59:59.999 counted 29 of 30 days) and ignored a time restriction whose
 * reducing time frame is "none" (its code for that case was never reached, because "none" is not among the time
 * frames of the selector); now a fixed time frame with reducing time frame {@link TrcTimeFrames#NONE} runs from the
 * start of the fixed time frame to the end of the requested one (e.g. the peak of the year up to the end of the
 * month).
 *
 * <h2>Price periods (R06)</h2>
 * When a {@code NON_PERIODIC} or {@code YEARLY_VALUE} input changes its value inside the time frame (a sample with a
 * different value, valid from the start of its day in the time zone of the time frame) or a time frame with
 * {@code YEARLY_VALUE} inputs crosses a new year, the time frame is split at these days into price periods
 * ({@link #segmentBounds}). The whole template is evaluated per period as above, prices and yearly values with the
 * value valid at the start of the period ({@code YEARLY_VALUE}: the last value at or before it, else the first of its
 * year; prorated by the days of the period and of its year). Inside a period:
 * <ul>
 *     <li>{@code SUM}/{@code AVG} inputs with values of at most one day apart use the values of the period; coarser
 *     values (e.g. one invoice value or monthly readings) are taken for the whole time frame, sums of quantity inputs
 *     shared by days ({@code days of the period / days of the time frame});</li>
 *     <li>{@code MIN}/{@code MAX} inputs and inputs or formulas with a time restriction use the whole time frame.</li>
 * </ul>
 * The cells and formula results are then combined: formulas with a time restriction keep their value; formulas that
 * depend on a quantity {@code SUM} or a {@code YEARLY_VALUE} input (directly or through summed formulas) and whose
 * output has a quantity unit (e.g. kWh, €) or no unit are summed; all others (prices such as ct/kWh or €/a, peaks in
 * kW, constant values) are averaged weighted by days. The periods are in {@link TrcResult#getSegments()}.
 *
 * <h2>Tariff zones (HT/NT)</h2>
 * A {@code SUM}, {@code AVG}, {@code MIN} or {@code MAX} input with {@link TemplateInput#getTariffZone()} uses only the
 * values in the high (HT) or the low (NT) tariff times or in the high-load time windows (HLZF, R15) ({@link TariffTimes},
 * from its dependency, e.g. "HT Times" of the contract or "High Load Time Windows" of the grid operator); holidays of the
 * site of the input's object are outside (NT). A value counts to the time just before its time stamp (values are
 * stamped at the end of their interval). Values coarser than one hour cannot be split and count to HT/HLZF
 * ({@link TrcResult.WarningType#TARIFF_ZONE_COARSE}). HLZF without readable windows has no values
 * ({@link TrcResult.WarningType#TARIFF_TIMES_INVALID}).
 * <p>
 * {@code MAX}/{@code MIN} inputs record their value and the start of its interval in {@link TrcResult#getExtremes()}.
 */
public class ResultCalculator {
    /**
     * Attribute name of the "name" inputs ({@code JEVisNameType})
     */
    public static final String NAME_ATTRIBUTE = "name";
    /**
     * Attribute name that makes a formula a text formula (as the Control Center checks it)
     */
    static final String TEXT_NAME_ATTRIBUTE = "Name";
    private static final Logger logger = LogManager.getLogger(ResultCalculator.class);
    private static final String IDENTIFIER_CHAR = "[\\p{L}\\p{N}_]";

    private final JEVisDataSource ds;
    private final TrcTimeFrames timeFrames;
    private final QuantityUnits quantityUnits = new QuantityUnits();
    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT, true);

    /**
     * @param ds         data source with the rights of the user
     * @param timeFrames time zone and "now" for the time restrictions
     */
    public ResultCalculator(JEVisDataSource ds, TrcTimeFrames timeFrames) {
        this.ds = ds;
        this.timeFrames = timeFrames != null ? timeFrames : new TrcTimeFrames(null, null);
    }

    /**
     * Binds the inputs of the template to the objects of an accounting configuration
     * ({@code OutputView.linkConfiguredToTemplate}): inputs of the template that the configuration does not have are
     * added to it; every template input gets the object of the configured input with the same id.
     *
     * @param translation filled with template input to configured input, may be {@code null}
     */
    public static void link(RCTemplate template, SelectionTemplate selection, Map<TemplateInput, TemplateInput> translation) {
        if (template == null || selection == null) return;
        for (TemplateInput templateInput : template.getTemplateInputs()) {
            if (!selection.getSelectedInputs().contains(templateInput)) selection.getSelectedInputs().add(templateInput);
        }
        for (TemplateInput templateInput : template.getTemplateInputs()) {
            for (TemplateInput input : selection.getSelectedInputs()) {
                if (templateInput.equals(input)) {
                    if (translation != null) translation.put(templateInput, input);
                    templateInput.setObjectID(input.getObjectID());
                    break;
                }
            }
        }
        for (TemplateOutput templateOutput : template.getTemplateOutputs()) {
            if (!selection.getLinkedOutputs().contains(templateOutput)) selection.getLinkedOutputs().add(templateOutput);
        }
        for (TemplateOutput templateOutput : template.getTemplateOutputs()) {
            for (TemplateOutput output : selection.getLinkedOutputs()) {
                if (templateOutput.equals(output)) {
                    templateOutput.setTarget(output.getTarget());
                    break;
                }
            }
        }
    }

    /**
     * @return the formula whose output is the given one (the first, as the Control Center), or {@code null}
     */
    public static TemplateFormula formulaOf(RCTemplate template, TemplateOutput output) {
        if (output == null || output.getId() == null) return null;
        for (TemplateFormula formula : template.getTemplateFormulas()) {
            if (output.getId().equals(formula.getOutput())) return formula;
        }
        return null;
    }

    /**
     * @param template the template with the objects of the inputs set
     * @param start    start of the time frame
     * @param end      end of the time frame
     */
    public TrcResult calculate(RCTemplate template, DateTime start, DateTime end) {
        if (template == null || start == null || end == null || !end.isAfter(start)) {
            return new Run(template, start, end, start, end).execute();
        }
        List<DateTime> bounds = segmentBounds(template, start, end);
        if (bounds.isEmpty()) return new Run(template, start, end, start, end).execute();
        List<DateTime[]> periods = new ArrayList<>();
        DateTime from = start;
        for (DateTime bound : bounds) {
            periods.add(new DateTime[]{from, bound.minusMillis(1)});
            from = bound;
        }
        periods.add(new DateTime[]{from, end});
        List<TrcResult> parts = new ArrayList<>();
        for (DateTime[] period : periods) {
            parts.add(new Run(template, period[0], period[1], start, end).execute());
        }
        return combine(template, start, end, parts);
    }

    /**
     * @return the starts of the price periods after the first one (days at which a {@code NON_PERIODIC} or
     * {@code YEARLY_VALUE} input without time restriction changes its value, and new years if there is a
     * {@code YEARLY_VALUE} input), in time order; empty if nothing changes inside the time frame
     */
    List<DateTime> segmentBounds(RCTemplate template, DateTime start, DateTime end) {
        TreeSet<DateTime> bounds = new TreeSet<>();
        boolean yearly = false;
        for (TemplateInput input : template.getTemplateInputs()) {
            String type = input.getVariableType();
            boolean nonPeriodic = is(type, InputVariableType.NON_PERIODIC);
            boolean yearlyValue = is(type, InputVariableType.YEARLY_VALUE);
            if (!nonPeriodic && !yearlyValue) continue;
            if (Boolean.TRUE.equals(input.getTimeRestrictionEnabled())) continue;
            yearly |= yearlyValue;
            JEVisAttribute attribute = readableAttribute(input);
            if (attribute == null) continue;
            try {
                List<JEVisSample> samples = attribute.getSamples(new DateTime(1990, 1, 1, 0, 0, 0, start.getZone()), end);
                Double previous = null;
                for (JEVisSample sample : samples) {
                    Double value = sample.getValueAsDouble();
                    if (value == null) continue;
                    DateTime day = sample.getTimestamp().withZone(start.getZone()).withTimeAtStartOfDay();
                    if (day.isAfter(start) && day.isBefore(end) && previous != null && Math.abs(previous - value) > 1e-12) {
                        bounds.add(day);
                    }
                    previous = value;
                }
            } catch (Exception e) {
                logger.debug("Could not read the price changes of {}", input.getVariableName(), e);
            }
        }
        if (yearly) {
            DateTime year = new DateTime(start.getYear() + 1, 1, 1, 0, 0, 0, 0, start.getZone());
            while (year.isBefore(end)) {
                bounds.add(year);
                year = year.plusYears(1);
            }
        }
        return new ArrayList<>(bounds);
    }

    private JEVisAttribute readableAttribute(TemplateInput input) {
        Long id = input.getObjectID();
        if (id == null || id <= 0 || input.getAttributeName() == null || NAME_ATTRIBUTE.equals(input.getAttributeName())) {
            return null;
        }
        try {
            JEVisObject object = ds.getObject(id);
            return object != null ? object.getAttribute(input.getAttributeName()) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Combines the results of the price periods (see the class description).
     */
    private TrcResult combine(RCTemplate template, DateTime start, DateTime end, List<TrcResult> parts) {
        TrcResult result = new TrcResult(start, end);
        double[] weights = new double[parts.size()];
        boolean allZero = true;
        for (int i = 0; i < parts.size(); i++) {
            TrcResult part = parts.get(i);
            int days = daysOfInterval(part.getFrom(), part.getTo());
            weights[i] = days;
            if (days > 0) allZero = false;
            TrcResult.Segment segment = new TrcResult.Segment(part.getFrom(), part.getTo(), days);
            for (TrcResult.Cell cell : part.getCells()) {
                if (cell.getKind() == TrcResult.Kind.VALUE) segment.getValues().put(cell.getOutput().getId(), cell.getValue());
            }
            segment.getFormulaResults().putAll(part.getFormulaResults());
            result.getSegments().add(segment);
            for (TrcResult.Warning warning : part.getWarnings()) result.addWarning(warning);
            result.getExtremes().putAll(part.getExtremes());
        }
        if (allZero) {
            for (int i = 0; i < parts.size(); i++) {
                weights[i] = parts.get(i).getTo().getMillis() - parts.get(i).getFrom().getMillis();
            }
        }
        Map<String, Mode> modes = new HashMap<>();
        TrcResult first = parts.get(0);
        TrcResult last = parts.get(parts.size() - 1);
        for (int c = 0; c < first.getCells().size(); c++) {
            TrcResult.Cell model = first.getCells().get(c);
            TrcResult.Cell cell = new TrcResult.Cell(model.getOutput(), model.getKind());
            if (model.getKind() == TrcResult.Kind.TEXT) {
                cell.setText(model.getText());
            } else if (model.getKind() == TrcResult.Kind.VALUE) {
                TemplateFormula formula = formulaOf(template, model.getOutput());
                Mode mode = formula != null ? mode(template, formula, modes, new HashSet<>()) : Mode.AVERAGE;
                List<Double> values = new ArrayList<>();
                for (TrcResult part : parts) values.add(part.getCells().get(c).getValue());
                cell.setValue(combine(mode, values, weights));
                if (model.getAnalysisObjectId() != null) {
                    TrcResult.Cell lastCell = last.getCells().get(c);
                    cell.setAnalysis(model.getAnalysisObjectId(), model.getAnalysisAttribute(), model.getAnalysisFrom(),
                            lastCell.getAnalysisTo() != null ? lastCell.getAnalysisTo() : model.getAnalysisTo());
                }
            }
            result.getCells().add(cell);
        }
        for (TemplateFormula formula : template.getTemplateFormulas()) {
            String id = formula.getId();
            if (id == null || !first.getFormulaResults().containsKey(id)) continue;
            List<Double> values = new ArrayList<>();
            for (TrcResult part : parts) values.add(part.getFormulaResults().get(id));
            Double value = combine(mode(template, formula, modes, new HashSet<>()), values, weights);
            result.getFormulaResults().put(id, value != null ? value : 0d);
        }
        return result;
    }

    private enum Mode {SUM, AVERAGE, WHOLE}

    private static Double combine(Mode mode, List<Double> values, double[] weights) {
        if (mode == Mode.WHOLE) {
            for (Double value : values) if (value != null) return value;
            return null;
        }
        double sum = 0d;
        double weight = 0d;
        boolean any = false;
        for (int i = 0; i < values.size(); i++) {
            Double value = values.get(i);
            if (value == null) continue;
            any = true;
            if (mode == Mode.SUM) {
                sum += value;
            } else {
                sum += value * weights[i];
                weight += weights[i];
            }
        }
        if (!any) return null;
        if (mode == Mode.SUM) return sum;
        return weight > 0 ? sum / weight : null;
    }

    private Mode mode(RCTemplate template, TemplateFormula formula, Map<String, Mode> known, Set<String> visiting) {
        String key = formula.getId();
        Mode mode = key != null ? known.get(key) : null;
        if (mode != null) return mode;
        if (Boolean.TRUE.equals(formula.getTimeRestrictionEnabled())) {
            mode = Mode.WHOLE;
        } else {
            String unit = null;
            for (TemplateOutput output : template.getTemplateOutputs()) {
                if (formula.getOutput() != null && formula.getOutput().equals(output.getId())) {
                    unit = output.getUnit();
                    break;
                }
            }
            boolean quantityOrNone = unit == null || unit.trim().isEmpty() || quantityUnits.isQuantityUnit(unit.trim());
            mode = quantityOrNone && periodDependent(template, formula, known, visiting) ? Mode.SUM : Mode.AVERAGE;
        }
        if (key != null) known.put(key, mode);
        return mode;
    }

    /**
     * @return true if the formula uses a quantity {@code SUM} or a {@code YEARLY_VALUE} input without time restriction,
     * directly or through a summed formula (its value grows with the length of the period)
     */
    private boolean periodDependent(RCTemplate template, TemplateFormula formula, Map<String, Mode> known, Set<String> visiting) {
        if (formula.getId() != null && !visiting.add(formula.getId())) return false;
        List<String> ids = formula.getInputIds() != null ? formula.getInputIds() : Collections.<String>emptyList();
        for (TemplateInput input : template.getTemplateInputs()) {
            if (!ids.contains(input.getId()) || Boolean.TRUE.equals(input.getTimeRestrictionEnabled())) continue;
            String type = input.getVariableType();
            if ((is(type, InputVariableType.SUM) && Boolean.TRUE.equals(input.isQuantity()))
                    || is(type, InputVariableType.YEARLY_VALUE)) {
                return true;
            }
        }
        for (TemplateFormula other : template.getTemplateFormulas()) {
            if (ids.contains(other.getId()) && mode(template, other, known, visiting) == Mode.SUM) return true;
        }
        return false;
    }

    /**
     * Replaces whole variable names (not preceded or followed by a letter, digit or {@code _}), longest names first,
     * in one pass (substituted values are not substituted again).
     */
    static String substitute(String formula, Map<String, String> values) {
        if (formula == null) return "";
        List<String> names = new ArrayList<>();
        for (String name : values.keySet()) {
            if (name != null && !name.isEmpty()) names.add(name);
        }
        if (names.isEmpty()) return formula;
        names.sort((a, b) -> Integer.compare(b.length(), a.length()));
        StringBuilder alternatives = new StringBuilder();
        for (String name : names) {
            if (alternatives.length() > 0) alternatives.append('|');
            alternatives.append(Pattern.quote(name));
        }
        Pattern pattern = Pattern.compile("(?<!" + IDENTIFIER_CHAR + ")(?:" + alternatives + ")(?!" + IDENTIFIER_CHAR + ")");
        Matcher matcher = pattern.matcher(formula);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(result, Matcher.quoteReplacement(String.valueOf(values.get(matcher.group()))));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    /**
     * @return the value of the expression, {@code null} if it cannot be evaluated
     */
    static Double eval(String expression) {
        try {
            return CalcExpressions.create(expression).eval().doubleValue();
        } catch (RuntimeException e) {
            logger.debug("Formula evaluation failed for '{}': {}", expression, e.getMessage());
            return null;
        }
    }

    private static boolean is(String type, InputVariableType expected) {
        return expected.toString().equals(type);
    }

    private static boolean isPeriodic(String type) {
        return is(type, InputVariableType.SUM) || is(type, InputVariableType.AVG)
                || is(type, InputVariableType.MIN) || is(type, InputVariableType.MAX);
    }

    private static Period period(String id) {
        try {
            return new Period(id);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Whole days of a time frame for prorating {@code YEARLY_VALUE}: from the day of {@code from} to the day of
     * {@code to}, where the day of {@code to} counts unless {@code to} is exactly its start (an exclusive end at
     * midnight). November from the 1st 00:00 to the 30th 23:59:59.999 (or to 1 December 00:00) has 30 days, a whole
     * year 365 or 366.
     */
    static int daysOfInterval(DateTime from, DateTime to) {
        if (from == null || to == null || !to.isAfter(from)) return 0;
        LocalDate first = from.toLocalDate();
        LocalDate end = to.toLocalDate();
        if (to.isAfter(to.withTimeAtStartOfDay())) end = end.plusDays(1);
        return Math.max(0, Days.daysBetween(first, end).getDays());
    }

    /**
     * @return the value prorated from the year of {@code from} to the whole days of the time frame
     */
    static double prorate(double yearlyValue, DateTime from, DateTime to) {
        LocalDate ld = new LocalDate(from.getYear(), 1, 1);
        int daysOfYear = Days.daysBetween(ld, ld.plusYears(1)).getDays();
        return yearlyValue / daysOfYear * daysOfInterval(from, to);
    }

    /**
     * Result of one formula.
     */
    private static final class Outcome {
        final Double value;
        final String text;
        final boolean isText;
        final DateTime from;
        final DateTime to;

        Outcome(Double value, String text, boolean isText, DateTime from, DateTime to) {
            this.value = value;
            this.text = text;
            this.isText = isText;
            this.from = from;
            this.to = to;
        }

        /**
         * @return the value the other formulas use
         */
        double forOthers() {
            return !isText && value != null ? value : 0d;
        }
    }

    private final class Run {
        private final RCTemplate template;
        private final DateTime start;
        private final DateTime end;
        /**
         * the whole time frame when this run is one price period of it, else {@link #start}/{@link #end}
         */
        private final DateTime outerStart;
        private final DateTime outerEnd;
        private final boolean segmented;
        private final TrcResult result;
        private final List<String> enabled;
        private final Map<String, Outcome> outcomes = new HashMap<>();
        private final Set<String> inProgress = new HashSet<>();

        Run(RCTemplate template, DateTime start, DateTime end, DateTime outerStart, DateTime outerEnd) {
            this.template = template;
            this.start = start;
            this.end = end;
            this.outerStart = outerStart;
            this.outerEnd = outerEnd;
            this.segmented = start != null && end != null && (!start.equals(outerStart) || !end.equals(outerEnd));
            this.result = new TrcResult(start, end);
            this.enabled = TrcTimeFrames.enabled(template);
        }

        TrcResult execute() {
            if (template == null) return result;
            for (TemplateOutput output : template.getTemplateOutputs()) {
                if (Boolean.TRUE.equals(output.getSeparator())) {
                    result.getCells().add(new TrcResult.Cell(output, TrcResult.Kind.SEPARATOR));
                    continue;
                }
                TemplateFormula formula = formulaOf(template, output);
                if (formula == null) {
                    result.getCells().add(new TrcResult.Cell(output, TrcResult.Kind.LABEL));
                    continue;
                }
                Outcome outcome = evaluate(formula);
                TrcResult.Cell cell = new TrcResult.Cell(output, outcome.isText ? TrcResult.Kind.TEXT : TrcResult.Kind.VALUE);
                if (outcome.isText) {
                    cell.setText(outcome.text);
                } else {
                    cell.setValue(outcome.value);
                }
                analysisLink(cell, output, formula, outcome);
                result.getCells().add(cell);
            }
            return result;
        }

        /**
         * The analysis button of the Control Center: "show analysis link" and exactly one input (not a formula, not the
         * name), whose object can be read.
         */
        private void analysisLink(TrcResult.Cell cell, TemplateOutput output, TemplateFormula formula, Outcome outcome) {
            if (!Boolean.TRUE.equals(output.getShowAnalysisLink()) || inputIds(formula).size() != 1) return;
            TemplateInput input = input(inputIds(formula).get(0));
            if (input == null || NAME_ATTRIBUTE.equals(input.getAttributeName()) || input.getAttributeName() == null) return;
            Long id = input.getObjectID();
            if (id == null || id <= 0) return;
            try {
                if (ds.getObject(id) == null) return;
            } catch (Exception e) {
                return;
            }
            cell.setAnalysis(id, input.getAttributeName(), outcome.from, outcome.to);
        }

        private List<String> inputIds(TemplateFormula formula) {
            return formula.getInputIds() != null ? formula.getInputIds() : Collections.<String>emptyList();
        }

        private TemplateInput input(String id) {
            if (id == null) return null;
            for (TemplateInput input : template.getTemplateInputs()) {
                if (id.equals(input.getId())) return input;
            }
            return null;
        }

        private TemplateOutput outputOf(TemplateFormula formula) {
            if (formula.getOutput() == null) return null;
            for (TemplateOutput output : template.getTemplateOutputs()) {
                if (formula.getOutput().equals(output.getId())) return output;
            }
            return null;
        }

        private void warn(TrcResult.WarningType type, TemplateFormula formula, TemplateInput input) {
            result.addWarning(new TrcResult.Warning(type, formula != null ? formula.getName() : null,
                    input != null ? input.getVariableName() : null));
        }

        private Outcome evaluate(TemplateFormula formula) {
            String key = formula.getId();
            Outcome known = outcomes.get(key);
            if (known != null) return known;
            if (!inProgress.add(key)) {
                warn(TrcResult.WarningType.FORMULA_CYCLE, formula, null);
                return new Outcome(null, null, false, start, end);
            }
            Outcome outcome;
            try {
                outcome = compute(formula);
            } catch (Exception e) {
                logger.error("Error in formula {}", formula.getName(), e);
                warn(TrcResult.WarningType.FORMULA_FAILED, formula, null);
                outcome = new Outcome(null, null, false, start, end);
            } finally {
                inProgress.remove(key);
            }
            outcomes.put(key, outcome);
            result.getFormulaResults().put(key, outcome.forOthers());
            return outcome;
        }

        private Outcome compute(TemplateFormula formula) {
            DateTime[] range = restrictFormula(formula);
            DateTime from = range[0];
            DateTime to = range[1];
            String expression = formula.getFormula() != null ? formula.getFormula() : "";
            List<String> ids = inputIds(formula);

            boolean isText = false;
            Map<String, String> fixed = new LinkedHashMap<>();
            LinkedHashMap<TemplateInput, Map<DateTime, Double>> stepInputs = new LinkedHashMap<>();
            TreeSet<DateTime> timestamps = new TreeSet<>();

            for (TemplateInput input : template.getTemplateInputs()) {
                if (!ids.contains(input.getId())) continue;
                String type = input.getVariableType();
                if (is(type, InputVariableType.STRING) || TEXT_NAME_ATTRIBUTE.equals(input.getAttributeName())) {
                    isText = true;
                    putIfAbsent(fixed, input.getVariableName(), value(input, formula, from, to, null));
                } else if (isPeriodic(type) || is(type, InputVariableType.LAST) || is(type, InputVariableType.YEARLY_VALUE)) {
                    Map<DateTime, Double> values = createValues(input, formula, from, to);
                    timestamps.addAll(values.keySet());
                    stepInputs.put(input, values);
                } else if (is(type, InputVariableType.NON_PERIODIC)) {
                    Map<DateTime, Double> values = createValues(input, formula, from, to);
                    timestamps.addAll(values.keySet());
                    stepInputs.put(input, values);
                    TemplateInput dependency = input(input.getDependency());
                    if (dependency != null) {
                        timestamps.addAll(createValues(dependency, formula, from, to).keySet());
                    }
                } else if (is(type, InputVariableType.RANGING_VALUE)) {
                    Double determination = null;
                    TemplateInput dependency = input(input.getDependency());
                    if (dependency != null) {
                        try {
                            determination = Double.parseDouble(value(dependency, formula, from, to, null));
                        } catch (NumberFormatException e) {
                            logger.debug("Determination value of {} is no number", input.getVariableName());
                        }
                    }
                    timestamps.add(from);
                    putIfAbsent(fixed, input.getVariableName(), value(input, formula, from, to, determination));
                }
            }

            fill(stepInputs, timestamps);

            for (TemplateFormula other : template.getTemplateFormulas()) {
                if (ids.contains(other.getId())) {
                    putIfAbsent(fixed, other.getName(), String.valueOf(evaluate(other).forOthers()));
                }
            }

            Map<String, String> firstValues = new LinkedHashMap<>(fixed);
            for (Map.Entry<TemplateInput, Map<DateTime, Double>> entry : stepInputs.entrySet()) {
                Iterator<Double> values = entry.getValue().values().iterator();
                if (values.hasNext()) putIfAbsent(firstValues, entry.getKey().getVariableName(), String.valueOf(values.next()));
            }

            if (isText) {
                return new Outcome(null, substitute(expression, firstValues), true, from, to);
            }

            List<Double> stepResults = new ArrayList<>();
            for (DateTime ts : timestamps) {
                Map<String, String> values = new LinkedHashMap<>(fixed);
                boolean complete = true;
                for (Map.Entry<TemplateInput, Map<DateTime, Double>> entry : stepInputs.entrySet()) {
                    Double value = entry.getValue().get(ts);
                    if (value == null) {
                        complete = false;
                        break;
                    }
                    putIfAbsent(values, entry.getKey().getVariableName(), String.valueOf(value));
                }
                if (!complete) continue;
                Double value = eval(substitute(expression, values));
                if (value != null && !value.isNaN()) stepResults.add(value);
            }

            Double calculate = null;
            if (!stepResults.isEmpty()) {
                double sum = 0d;
                for (Double value : stepResults) sum += value;
                TemplateOutput output = outputOf(formula);
                if (output == null || !quantityUnits.isQuantityUnit(output.getUnit())) {
                    sum = sum / stepResults.size();
                }
                calculate = sum;
            }

            if (calculate == null || calculate == 0d) {
                String single = substitute(expression, firstValues);
                Double value = null;
                if (ids.isEmpty()) {
                    try {
                        value = Double.parseDouble(single.trim());
                    } catch (NumberFormatException e) {
                        logger.debug("Formula {} without inputs is no number", formula.getName());
                    }
                }
                if (value == null) value = eval(single);
                if (value != null) calculate = value;
            }

            if (calculate == null) {
                warn(TrcResult.WarningType.FORMULA_FAILED, formula, null);
                return new Outcome(null, null, false, from, to);
            }
            if (calculate.isNaN() || calculate.isInfinite()) calculate = 0d;
            return new Outcome(calculate, null, false, from, to);
        }

        private void putIfAbsent(Map<String, String> map, String name, String value) {
            if (name != null && !name.isEmpty() && !map.containsKey(name)) map.put(name, value);
        }

        /**
         * {@code NON_PERIODIC} carried forward, {@code LAST} repeated, {@code YEARLY_VALUE} spread over the time steps.
         */
        private void fill(Map<TemplateInput, Map<DateTime, Double>> stepInputs, TreeSet<DateTime> timestamps) {
            for (Map.Entry<TemplateInput, Map<DateTime, Double>> entry : stepInputs.entrySet()) {
                String type = entry.getKey().getVariableType();
                Map<DateTime, Double> values = entry.getValue();
                if (values.isEmpty()) continue;
                if (is(type, InputVariableType.NON_PERIODIC)) {
                    Double last = values.values().iterator().next();
                    for (DateTime ts : timestamps) {
                        if (!values.containsKey(ts)) {
                            values.put(ts, last);
                        } else {
                            last = values.get(ts);
                        }
                    }
                } else if (is(type, InputVariableType.LAST)) {
                    Double value = values.values().iterator().next();
                    for (DateTime ts : timestamps) values.put(ts, value);
                } else if (is(type, InputVariableType.YEARLY_VALUE)) {
                    Double value = values.values().iterator().next() / timestamps.size();
                    for (DateTime ts : timestamps) values.put(ts, value);
                }
            }
        }

        // ------------------------------------------------------------ time restrictions

        /**
         * @return {fixed, reducing} time frame ids if both are among the enabled time frames (as the Control Center
         * looks them up in its time frame box), else {@code null}
         */
        private String[] restriction(String fixedId, String reducingId) {
            String fixed = null;
            String reducing = TrcTimeFrames.NONE.equals(reducingId) ? TrcTimeFrames.NONE : null;
            for (String id : enabled) {
                if (id.equals(fixedId)) {
                    fixed = id;
                } else if (id.equals(reducingId)) {
                    reducing = id;
                }
            }
            return fixed != null && reducing != null ? new String[]{fixed, reducing} : null;
        }

        private DateTime[] restrictFormula(TemplateFormula formula) {
            if (!Boolean.TRUE.equals(formula.getTimeRestrictionEnabled())) return new DateTime[]{start, end};
            DateTime start = outerStart;
            DateTime from = outerStart;
            DateTime to = outerEnd;
            String[] restriction = restriction(formula.getFixedTimeFrame(), formula.getReducingTimeFrame());
            if (restriction == null) return new DateTime[]{from, to};
            TimeRange fixedRange = timeFrames.interval(restriction[0], start);
            if (fixedRange == null) return new DateTime[]{from, to};
            from = fixedRange.getStart();
            if (TrcTimeFrames.NONE.equals(restriction[1])) return new DateTime[]{from, to};

            DateTime previousEndDate;
            Period p = period(restriction[1]);
            if (p != null) {
                DateTime minusPeriodToDate = PeriodHelper.minusPeriodToDate(to, p);
                boolean followUp = false;
                if (p.equals(Period.years(1))) {
                    minusPeriodToDate = minusPeriodToDate.withMonthOfYear(12);
                    followUp = true;
                }
                if (followUp || p.equals(Period.months(1))) {
                    minusPeriodToDate = minusPeriodToDate.withDayOfMonth(minusPeriodToDate.dayOfMonth().getMaximumValue());
                    followUp = true;
                }
                if (followUp || p.equals(Period.days(1))) {
                    minusPeriodToDate = minusPeriodToDate.withHourOfDay(23);
                    followUp = true;
                }
                if (followUp || p.equals(Period.hours(1))) {
                    minusPeriodToDate = minusPeriodToDate.withMinuteOfHour(59);
                    followUp = true;
                }
                if (followUp || p.equals(Period.minutes(1))) {
                    minusPeriodToDate = minusPeriodToDate.withSecondOfMinute(59);
                }
                previousEndDate = minusPeriodToDate;
            } else {
                TimeRange reducingRange = timeFrames.interval(restriction[1], start);
                if (reducingRange == null) return new DateTime[]{from, to};
                previousEndDate = to.minus(reducingRange.getEnd().getMillis() - reducingRange.getStart().getMillis());
            }

            if (previousEndDate.isAfter(from)) {
                to = previousEndDate;
            } else {
                from = from.plusSeconds(1);
                to = from;
            }
            return new DateTime[]{from, to};
        }

        private DateTime[] restrictInput(TemplateInput input, DateTime from, DateTime to) {
            if (!Boolean.TRUE.equals(input.getTimeRestrictionEnabled())) return new DateTime[]{from, to};
            String[] restriction = restriction(input.getFixedTimeFrame(), input.getReducingTimeFrame());
            if (restriction == null) return new DateTime[]{from, to};
            TimeRange fixedRange = timeFrames.interval(restriction[0], from);
            if (fixedRange == null) return new DateTime[]{from, to};
            from = fixedRange.getStart();
            if (TrcTimeFrames.NONE.equals(restriction[1])) return new DateTime[]{from, to};
            DateTime previousEndDate;
            Period p = period(restriction[1]);
            if (p != null) {
                previousEndDate = PeriodHelper.minusPeriodToDate(to, p);
            } else {
                TimeRange reducingRange = timeFrames.interval(restriction[1], from);
                if (reducingRange == null) return new DateTime[]{from, to};
                previousEndDate = to.minus(reducingRange.getEnd().getMillis() - reducingRange.getStart().getMillis());
            }
            if (previousEndDate.isAfter(from)) to = previousEndDate;
            return new DateTime[]{from, to};
        }

        // ------------------------------------------------------------ inputs

        private JEVisObject object(TemplateInput input, TemplateFormula formula) {
            Long id = input.getObjectID();
            if (id == null || id <= 0) {
                warn(TrcResult.WarningType.INPUT_NO_OBJECT, formula, input);
                return null;
            }
            JEVisObject object = null;
            try {
                object = ds.getObject(id);
            } catch (Exception e) {
                logger.debug("Could not get object {}", id, e);
            }
            if (object == null) warn(TrcResult.WarningType.INPUT_NOT_READABLE, formula, input);
            return object;
        }

        private JEVisAttribute attribute(TemplateInput input, TemplateFormula formula) {
            JEVisObject object = object(input, formula);
            if (object == null) return null;
            JEVisAttribute attribute = null;
            try {
                attribute = input.getAttributeName() != null ? object.getAttribute(input.getAttributeName()) : null;
            } catch (Exception e) {
                logger.debug("Could not get attribute {} of {}", input.getAttributeName(), input.getObjectID(), e);
            }
            if (attribute == null) warn(TrcResult.WarningType.INPUT_NO_VALUES, formula, input);
            return attribute;
        }

        /**
         * {@code TemplateInput.CreateValues}: the values of the input by time stamp.
         */
        private Map<DateTime, Double> createValues(TemplateInput input, TemplateFormula formula, DateTime from, DateTime to) {
            Map<DateTime, Double> values = new TreeMap<>();
            boolean restricted = Boolean.TRUE.equals(input.getTimeRestrictionEnabled());
            if (segmented && restricted) {
                from = outerStart;
                to = outerEnd;
            }
            DateTime[] range = restrictInput(input, from, to);
            from = range[0];
            to = range[1];
            if (input.getAttributeName() == null || NAME_ATTRIBUTE.equals(input.getAttributeName())) return values;
            JEVisAttribute attribute = attribute(input, formula);
            if (attribute == null) return values;
            String type = input.getVariableType();
            try {
                if (isPeriodic(type)) {
                    DateTime key = from;
                    double share = 1d;
                    List<JEVisSample> samples;
                    if (segmented && !restricted) {
                        boolean whole = is(type, InputVariableType.MIN) || is(type, InputVariableType.MAX);
                        List<JEVisSample> all = attribute.getSamples(outerStart, outerEnd);
                        if (!whole && !finerThan(all, 24L * 3600 * 1000)) {
                            whole = true;
                            if (is(type, InputVariableType.SUM) && Boolean.TRUE.equals(input.isQuantity())) share = share();
                        }
                        samples = whole ? all : attribute.getSamples(from, to);
                    } else {
                        samples = attribute.getSamples(from, to);
                    }
                    /* values outside the tariff zone only (e.g. a month without high-load windows): no warning */
                    int unzoned = samples.size();
                    samples = tariffZone(input, formula, samples);
                    boolean outsideZone = unzoned > 0 && samples.isEmpty();
                    double sum = 0d;
                    double min = Double.MAX_VALUE;
                    double max = -Double.MAX_VALUE;
                    DateTime minAt = null;
                    DateTime maxAt = null;
                    int count = 0;
                    for (JEVisSample sample : samples) {
                        Double d = sample.getValueAsDouble();
                        if (d == null) continue;
                        sum += d;
                        if (d < min) {
                            min = d;
                            minAt = sample.getTimestamp();
                        }
                        if (d > max) {
                            max = d;
                            maxAt = sample.getTimestamp();
                        }
                        count++;
                    }
                    if (count > 0 && (is(type, InputVariableType.MAX) || is(type, InputVariableType.MIN))) {
                        boolean isMax = is(type, InputVariableType.MAX);
                        DateTime at = isMax ? maxAt : minAt;
                        org.joda.time.Duration step = step(samples);
                        result.getExtremes().put(input.getVariableName(), new TrcResult.Extreme(isMax ? max : min,
                                (step != null ? at.minus(step) : at).withZone(start.getZone())));
                    }
                    if (count == 0 && !outsideZone) warn(TrcResult.WarningType.INPUT_NO_VALUES, formula, input);
                    if ((!Boolean.TRUE.equals(input.isQuantity()) || is(type, InputVariableType.AVG)) && count > 0) {
                        sum = sum / count;
                    } else {
                        sum = sum * share;
                    }
                    if (is(type, InputVariableType.AVG) || is(type, InputVariableType.SUM)) {
                        values.put(key, sum);
                    } else if (is(type, InputVariableType.MIN)) {
                        values.put(key, min == Double.MAX_VALUE ? 0d : min);
                    } else {
                        values.put(key, max == -Double.MAX_VALUE ? 0d : max);
                    }
                } else if (is(type, InputVariableType.NON_PERIODIC)) {
                    JEVisSample sample = validAt(attribute, from);
                    if (sample != null) values.put(sample.getTimestamp(), sample.getValueAsDouble());
                } else if (is(type, InputVariableType.LAST)) {
                    JEVisSample sample = attribute.getLatestSample();
                    if (sample != null) values.put(from, sample.getValueAsDouble());
                } else if (is(type, InputVariableType.YEARLY_VALUE)) {
                    DateTime ydt = new DateTime(from.getYear(), 1, 1, 0, 0, 0, 0, from.getZone());
                    JEVisSample sample = yearlyValue(attribute, from);
                    if (sample != null) values.put(ydt, prorate(sample.getValueAsDouble(), from, to));
                }
            } catch (Exception e) {
                logger.error("Could not get template input value for {}", input.getVariableName(), e);
            }
            values.values().removeIf(Objects::isNull);
            if (values.isEmpty() && !isPeriodic(type)) warn(TrcResult.WarningType.INPUT_NO_VALUES, formula, input);
            return values;
        }

        /**
         * @return share of this price period in the whole time frame by days (by time if the time frame is shorter
         * than a day)
         */
        private double share() {
            int days = daysOfInterval(outerStart, outerEnd);
            if (days > 0) return (double) daysOfInterval(start, end) / days;
            long whole = outerEnd.getMillis() - outerStart.getMillis();
            return whole > 0 ? (double) (end.getMillis() - start.getMillis() + 1) / whole : 1d;
        }

        /**
         * @return the last sample valid at {@code from}: at or before it, or, if {@code from} is the start of a day, on
         * that day (a price changed during a day is valid for the whole day); {@code null} if there is none
         */
        private JEVisSample validAt(JEVisAttribute attribute, DateTime from) throws Exception {
            DateTime cutoff = from.equals(from.withTimeAtStartOfDay()) ? from.plusDays(1).minusMillis(1) : from;
            List<JEVisSample> samples = attribute.getSamples(new DateTime(1990, 1, 1, 0, 0, 0, from.getZone()), cutoff);
            for (int i = samples.size() - 1; i > -1; i--) {
                JEVisSample sample = samples.get(i);
                if (sample.getValueAsDouble() != null && !sample.getTimestamp().isAfter(cutoff)) return sample;
            }
            return null;
        }

        /**
         * @return the yearly value valid at {@code from} ({@link #validAt}), else the first value of the year of
         * {@code from} (a value dated later in the first year of a contract)
         */
        private JEVisSample yearlyValue(JEVisAttribute attribute, DateTime from) throws Exception {
            JEVisSample sample = validAt(attribute, from);
            if (sample != null) return sample;
            DateTime ydt = new DateTime(from.getYear(), 1, 1, 0, 0, 0, 0, from.getZone());
            for (JEVisSample s : attribute.getSamples(ydt, ydt.plusYears(1).minusMillis(1))) {
                if (s.getValueAsDouble() != null) return s;
            }
            return null;
        }

        /**
         * @return median distance of the values (the period of the row), {@code null} with fewer than two values
         */
        private org.joda.time.Duration step(List<JEVisSample> samples) {
            if (samples.size() < 2) return null;
            List<Long> gaps = new ArrayList<>();
            try {
                for (int i = 1; i < samples.size(); i++) {
                    gaps.add(samples.get(i).getTimestamp().getMillis() - samples.get(i - 1).getTimestamp().getMillis());
                }
            } catch (Exception e) {
                return null;
            }
            Collections.sort(gaps);
            long median = gaps.get(gaps.size() / 2);
            return median > 0 ? new org.joda.time.Duration(median) : null;
        }

        /**
         * @return true if the values are at most {@code millis} apart (median distance; at least two values)
         */
        private boolean finerThan(List<JEVisSample> samples, long millis) {
            if (samples.size() < 2) return false;
            List<Long> gaps = new ArrayList<>();
            try {
                for (int i = 1; i < samples.size(); i++) {
                    gaps.add(samples.get(i).getTimestamp().getMillis() - samples.get(i - 1).getTimestamp().getMillis());
                }
            } catch (Exception e) {
                return false;
            }
            Collections.sort(gaps);
            return gaps.get(gaps.size() / 2) <= millis;
        }

        private final Map<Long, Predicate<java.time.LocalDate>> holidays = new HashMap<>();

        /**
         * @return the samples of the input's tariff zone (all samples if it has none)
         */
        private List<JEVisSample> tariffZone(TemplateInput input, TemplateFormula formula, List<JEVisSample> samples) {
            String zone = input.getTariffZone();
            boolean hlzf = TemplateInput.TARIFF_HLZF.equalsIgnoreCase(zone);
            boolean ht = hlzf || TemplateInput.TARIFF_HT.equalsIgnoreCase(zone);
            boolean nt = TemplateInput.TARIFF_NT.equalsIgnoreCase(zone);
            String type = input.getVariableType();
            boolean zoned = is(type, InputVariableType.SUM) || is(type, InputVariableType.AVG)
                    || is(type, InputVariableType.MIN) || is(type, InputVariableType.MAX);
            if ((!ht && !nt) || !zoned) return samples;
            if (!samples.isEmpty() && !finerThan(samples, 3600L * 1000)) {
                warn(TrcResult.WarningType.TARIFF_ZONE_COARSE, formula, input);
                return ht ? samples : Collections.<JEVisSample>emptyList();
            }
            TariffTimes times = null;
            TemplateInput dependency = input(input.getDependency());
            if (dependency != null) {
                String text = null;
                try {
                    JEVisAttribute attribute = attribute(dependency, formula);
                    JEVisSample latest = attribute != null ? attribute.getLatestSample() : null;
                    text = latest != null ? latest.getValueAsString() : null;
                } catch (Exception e) {
                    logger.debug("Could not read the tariff times of {}", input.getVariableName(), e);
                }
                times = hlzf && (text == null || text.trim().isEmpty()) ? null : TariffTimes.tryParse(text);
                if (times == null) warn(TrcResult.WarningType.TARIFF_TIMES_INVALID, formula, input);
            } else if (hlzf) {
                warn(TrcResult.WarningType.TARIFF_TIMES_INVALID, formula, input);
            }
            if (times == null && hlzf) return Collections.emptyList();
            if (times == null) times = TariffTimes.parse(TariffTimes.DEFAULT);
            Predicate<java.time.LocalDate> holiday = holidays(input);
            List<JEVisSample> zoneSamples = new ArrayList<>();
            for (JEVisSample sample : samples) {
                try {
                    LocalDateTime local = sample.getTimestamp().minusMillis(1).withZone(start.getZone()).toLocalDateTime();
                    if (times.isHighTariff(local, holiday) == ht) zoneSamples.add(sample);
                } catch (Exception e) {
                    logger.debug("Could not classify a sample of {}", input.getVariableName(), e);
                }
            }
            return zoneSamples;
        }

        private Predicate<java.time.LocalDate> holidays(TemplateInput input) {
            Long id = input.getObjectID();
            if (id == null) return null;
            if (holidays.containsKey(id)) return holidays.get(id);
            Predicate<java.time.LocalDate> calendar = null;
            try {
                JEVisObject object = ds.getObject(id);
                if (object != null) calendar = HolidayCalendar.forObject(object);
            } catch (Exception e) {
                logger.debug("Could not read the holidays of {}", id, e);
            }
            holidays.put(id, calendar);
            return calendar;
        }

        /**
         * {@code TemplateInput.getValue}: the value of the input as text ({@code "0"} if it cannot be read).
         */
        private String value(TemplateInput input, TemplateFormula formula, DateTime from, DateTime to, Double determinationValue) {
            try {
                if (NAME_ATTRIBUTE.equals(input.getAttributeName())) {
                    JEVisObject object = object(input, formula);
                    return object != null ? object.getName() : "0";
                }
                JEVisAttribute attribute = attribute(input, formula);
                if (attribute == null) return "0";
                String type = input.getVariableType();
                if (type == null) return "0";
                String returnValue = "-";
                if (isPeriodic(type)) {
                    boolean quantity = quantityUnits.isQuantityUnit(attribute.getInputUnit());
                    quantity = quantityUnits.isQuantityIfCleanData(attribute, quantity);
                    List<JEVisSample> samples = attribute.getSamples(from, to);
                    double sum = 0d;
                    double min = Double.MAX_VALUE;
                    double max = -Double.MAX_VALUE;
                    for (JEVisSample sample : samples) {
                        Double d = sample.getValueAsDouble();
                        sum += d;
                        min = Math.min(min, d);
                        max = Math.max(max, d);
                    }
                    if (samples.isEmpty()) warn(TrcResult.WarningType.INPUT_NO_VALUES, formula, input);
                    if (!quantity || is(type, InputVariableType.AVG)) sum = sum / samples.size();
                    if (is(type, InputVariableType.AVG) || is(type, InputVariableType.SUM)) {
                        returnValue = String.valueOf(sum);
                    } else if (is(type, InputVariableType.MIN)) {
                        returnValue = String.valueOf(min == Double.MAX_VALUE ? 0d : min);
                    } else {
                        returnValue = String.valueOf(max == -Double.MAX_VALUE ? 0d : max);
                    }
                } else if (is(type, InputVariableType.NON_PERIODIC)) {
                    returnValue = String.valueOf(validAt(attribute, from).getValueAsDouble());
                } else if (is(type, InputVariableType.LAST)) {
                    returnValue = String.valueOf(attribute.getLatestSample().getValueAsDouble());
                } else if (is(type, InputVariableType.YEARLY_VALUE)) {
                    JEVisSample sample = yearlyValue(attribute, from);
                    returnValue = String.valueOf(prorate(sample.getValueAsDouble(), from, to));
                } else if (is(type, InputVariableType.STRING)) {
                    returnValue = attribute.getLatestSample().getValueAsString();
                } else if (is(type, InputVariableType.RANGING_VALUE) && determinationValue != null) {
                    JEVisSample latestSample = attribute.getLatestSample();
                    RangingValues rangingValues = new RangingValues();
                    try {
                        mapper.readerForUpdating(rangingValues).readValue(latestSample.getValueAsString());
                    } catch (Exception e) {
                        logger.error("Could not parse json model", e);
                    }
                    Double value = rangingValues.getValue(determinationValue);
                    if (value != null) returnValue = String.valueOf(value);
                }
                if (returnValue == null || returnValue.equals("NaN") || returnValue.equals("")) returnValue = "0";
                return returnValue;
            } catch (Exception e) {
                logger.debug("Could not get template input value for {}", input.getVariableName(), e);
                warn(TrcResult.WarningType.INPUT_NO_VALUES, formula, input);
            }
            return "0";
        }
    }
}
