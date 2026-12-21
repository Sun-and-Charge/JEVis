/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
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
package org.jevis.commons.chart;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.commons.alarm.AlarmRule;
import org.jevis.commons.alarm.AlarmRuleEvaluator;
import org.jevis.commons.alarm.PatternCheck;
import org.jevis.commons.alarm.PatternTemperatures;
import org.jevis.commons.alarm.TemperatureModel;
import org.jevis.commons.datetime.HolidayCalendar;
import org.jevis.commons.utils.CommonMethods;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.util.ArrayList;
import java.util.List;

/**
 * The expected band ("Erwartungsbereich") of an analysis row for the web app and the Control Center: the row is
 * loaded like the chart does it (same aggregation, manipulation and unit) over the learning history before the shown
 * period (seasons, temperature row: docs/ALARMS-OUTAGE.md), and {@link PatternCheck#bands} gives the expected value and band at every shown time stamp. With an alarm
 * rule "Erwartungswert" on the row (or its clean data), its weeks and sensitivity are used, so the band matches the
 * alarm; otherwise the defaults.
 */
public final class ExpectedBand {
    private static final Logger logger = LogManager.getLogger(ExpectedBand.class);

    private ExpectedBand() {
    }

    public static final class Result {
        /** too little history before the shown period */
        public boolean learning;
        public PatternCheck.Settings settings;
        /** the row has an alarm rule "Erwartungswert" whose settings are used */
        public boolean fromRule;
        public final List<PatternCheck.BandPoint> points = new ArrayList<>();
        public RowStatus status = RowStatus.OK;
        /** the temperature model of the newest shown time stamp, {@link TemperatureModel#NONE} without one */
        public TemperatureModel model = TemperatureModel.NONE;
    }

    /**
     * @return the band, {@link RowStatus#NO_PERMISSION} / {@link RowStatus#NO_DATA} as the row loader reports them
     */
    public static Result forRow(JEVisDataSource ds, RowDataLoader loader, RowDefinition row, AnalysisChartType chartType,
                                TimeRange range, EvaluationSettings settings) {
        Result result = new Result();
        JEVisObject object;
        try {
            object = ds.getObject(row.getObjectId());
        } catch (Exception e) {
            logger.error("Could not get object {}", row.getObjectId(), e);
            object = null;
        }
        if (object == null) {
            result.status = RowStatus.NO_PERMISSION;
            return result;
        }
        result.settings = ruleSettings(object);
        result.fromRule = result.settings != null;
        if (result.settings == null) result.settings = new PatternCheck.Settings();

        /* day types and time of day in the site's time zone, as JEAlarm checks them (the chart's zone only loads) */
        DateTimeZone zone = CommonMethods.getTimeZone(object);
        DateTime historyStart = PatternCheck.historyStart(range.getStart(), result.settings, zone);
        RowResult loaded = loader.load(row, chartType, new TimeRange(historyStart, range.getEnd()), null, settings);
        if (loaded.getStatus() != RowStatus.OK || loaded.isStringData()) {
            result.status = loaded.getStatus() == RowStatus.OK ? RowStatus.NO_DATA : loaded.getStatus();
            return result;
        }
        List<AlarmRuleEvaluator.Point> history = new ArrayList<>();
        List<DateTime> shown = new ArrayList<>();
        java.util.Map<Long, Double> shownValues = new java.util.HashMap<>();
        for (ChartSample sample : loaded.getSamples()) {
            double value = sample.getDouble();
            if (Double.isNaN(value)) continue;
            history.add(new AlarmRuleEvaluator.Point(sample.getTimestamp(), value));
            if (!sample.getTimestamp().isBefore(range.getStart()) && !sample.getTimestamp().isAfter(range.getEnd())) {
                shown.add(sample.getTimestamp());
                shownValues.put(sample.getTimestamp().getMillis(), value);
            }
        }
        DateTime newest = shown.isEmpty() ? range.getEnd() : shown.get(shown.size() - 1);
        result.learning = PatternCheck.learning(history.isEmpty() ? null : history.get(0).ts, newest, result.settings, zone);
        /* with the shown value, so charts can mark the values outside the band */
        java.util.Map<org.joda.time.LocalDate, Double> temperatures = PatternTemperatures.load(ds, result.settings,
                historyStart, range.getEnd().plusDays(1), zone);
        java.util.function.Predicate<java.time.LocalDate> holiday = HolidayCalendar.forObject(object);
        for (PatternCheck.BandPoint p : PatternCheck.bands(history, shown, result.settings, zone, holiday, temperatures)) {
            result.points.add(new PatternCheck.BandPoint(p.ts, p.expected, p.lower, p.upper, shownValues.get(p.ts.getMillis()),
                    p.factor, p.temperature));
        }
        if (!temperatures.isEmpty() && !result.learning) {
            /* the model of the newest adjusted time stamp (the newest one may lie in a season without a model) */
            DateTime adjusted = null;
            for (PatternCheck.BandPoint p : result.points) if (p.factor != 1) adjusted = p.ts;
            result.model = PatternCheck.model(history, adjusted != null ? adjusted : newest, result.settings, zone,
                    holiday, temperatures);
        }
        return result;
    }

    /** @return the settings of the row's (or its clean data's) first rule "Erwartungswert", null if there is none */
    static PatternCheck.Settings ruleSettings(JEVisObject object) {
        try {
            List<JEVisObject> candidates = new ArrayList<>();
            candidates.add(object);
            for (JEVisObject child : object.getChildren()) {
                if (RowDataLoader.CLEAN_DATA_CLASS.equals(child.getJEVisClassName())) candidates.add(child);
            }
            for (JEVisObject candidate : candidates) {
                if (candidate.getAttribute("Alarm Config") == null) continue;
                for (AlarmRule rule : AlarmRule.ofRow(candidate)) {
                    if (rule.getKind() == AlarmRule.Kind.PATTERN) return rule.getPattern();
                }
            }
        } catch (Exception e) {
            logger.debug("Could not read the alarm rules of {}", object, e);
        }
        return null;
    }
}
