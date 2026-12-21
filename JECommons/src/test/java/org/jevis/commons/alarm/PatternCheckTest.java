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
package org.jevis.commons.alarm;

import org.jevis.commons.json.JsonAlarmConfig;
import org.jevis.commons.json.JsonTools;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Predicate;

import static org.junit.Assert.*;

public class PatternCheckTest {

    private static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");

    /** night 10 kW, working days 06:00-18:00 50 kW, weekends and holidays 10 kW, ±1 % noise */
    private static double usual(DateTime ts, Predicate<java.time.LocalDate> holiday) {
        DateTime local = ts.withZone(BERLIN);
        boolean work = ExpectedProfile.dayType(local.toLocalDate(), holiday) == ExpectedProfile.DayType.WORKDAY;
        return work && local.getHourOfDay() >= 6 && local.getHourOfDay() < 18 ? 50 : 10;
    }

    /** 15-minute values from start (inclusive) to end (exclusive) */
    private static List<AlarmRuleEvaluator.Point> series(DateTime start, DateTime end, Predicate<java.time.LocalDate> holiday,
                                                         DoubleUnaryOperator change, Predicate<DateTime> changed) {
        Random random = new Random(42);
        List<AlarmRuleEvaluator.Point> points = new ArrayList<>();
        for (DateTime ts = start; ts.isBefore(end); ts = ts.plusMinutes(15)) {
            double v = usual(ts, holiday) * (1 + (random.nextDouble() - 0.5) * 0.02);
            if (changed != null && changed.test(ts)) v = change.applyAsDouble(v);
            points.add(new AlarmRuleEvaluator.Point(ts, v));
        }
        return points;
    }

    private static AlarmRule rule() {
        return AlarmRule.pattern(new PatternCheck.Settings());
    }

    /* Monday 2026-02-02 + 10 weeks of history; the checked week starts Monday 2026-04-13 */
    private static final DateTime HISTORY = new DateTime(2026, 2, 2, 0, 0, BERLIN);
    private static final DateTime WEEK = new DateTime(2026, 4, 13, 0, 0, BERLIN);

    @Test
    public void dayTypes() {
        Predicate<java.time.LocalDate> holiday = d -> d.equals(java.time.LocalDate.of(2026, 4, 6));
        assertEquals(ExpectedProfile.DayType.SUNDAY_HOLIDAY, ExpectedProfile.dayType(new LocalDate(2026, 4, 5), holiday));
        assertEquals(ExpectedProfile.DayType.SUNDAY_HOLIDAY, ExpectedProfile.dayType(new LocalDate(2026, 4, 6), holiday));
        assertEquals(ExpectedProfile.DayType.SATURDAY, ExpectedProfile.dayType(new LocalDate(2026, 4, 4), holiday));
        assertEquals(ExpectedProfile.DayType.WORKDAY, ExpectedProfile.dayType(new LocalDate(2026, 4, 8), holiday));
        assertEquals(ExpectedProfile.DayType.WORKDAY, ExpectedProfile.dayType(new LocalDate(2026, 4, 6), null));
    }

    @Test
    public void bandOfNonNegativeValuesStaysAtOrAboveZero() {
        /* small values with a wide spread: the band would reach below zero */
        List<AlarmRuleEvaluator.Point> history = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            DateTime day = WEEK.minusWeeks(6 - i).plusDays(2).plusHours(3);
            history.add(new AlarmRuleEvaluator.Point(day, i % 2 == 0 ? 0.1 : 1.0));
        }
        ExpectedProfile profile = ExpectedProfile.learn(history, BERLIN, null, ExpectedProfile.Sensitivity.MEDIUM, null);
        ExpectedProfile.Band band = profile.bandAt(WEEK.plusDays(2).plusHours(3));
        assertEquals(0, band.lower, 0);
        /* with a negative reference value the band may go below zero */
        history.set(0, new AlarmRuleEvaluator.Point(history.get(0).ts, -0.1));
        band = ExpectedProfile.learn(history, BERLIN, null, ExpectedProfile.Sensitivity.MEDIUM, null).bandAt(WEEK.plusDays(2).plusHours(3));
        assertTrue(band.lower < 0);
    }

    @Test
    public void usualWeekGivesNoAlarm() {
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), null, null, null);
        PatternCheck.Result result = PatternCheck.evaluate(rule(), points, WEEK, WEEK.plusWeeks(1), BERLIN, null, null);
        assertFalse(result.learning);
        assertEquals(Collections.emptyList(), result.hits);
    }

    @Test
    public void higherNightBaseLoadGivesOneCurveAlarm() {
        /* Wednesday 01:00-03:00 40 % more: 8 values outside the band, one alarm at the 4th value (01:45) */
        DateTime from = WEEK.plusDays(2).plusHours(1);
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), null, v -> v * 1.4,
                ts -> !ts.isBefore(from) && ts.isBefore(from.plusHours(2)));
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.dailyPercent = null;
        PatternCheck.Result result = PatternCheck.evaluate(AlarmRule.pattern(settings), points, WEEK, WEEK.plusWeeks(1), BERLIN, null, null);
        assertEquals(1, result.hits.size());
        AlarmRuleEvaluator.Hit hit = result.hits.get(0);
        assertEquals(from.plusMinutes(45), hit.ts);
        assertEquals(AlarmType.PATTERN, hit.type);
        assertEquals(">", hit.operator);
        assertTrue(hit.setValue > 10 && hit.setValue < 12);
    }

    @Test
    public void atMostOneCurveAlarmPerDay() {
        /* Wednesday two deviations (01:00-03:00 and 14:00-16:00), Thursday one: one alarm per day */
        DateTime wed = WEEK.plusDays(2);
        DateTime thu = WEEK.plusDays(3);
        Predicate<DateTime> off = ts -> (!ts.isBefore(wed.plusHours(1)) && ts.isBefore(wed.plusHours(3)))
                || (!ts.isBefore(wed.plusHours(14)) && ts.isBefore(wed.plusHours(16)))
                || (!ts.isBefore(thu.plusHours(1)) && ts.isBefore(thu.plusHours(3)));
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), null, v -> v * 1.4, off);
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.dailyPercent = null;
        AlarmRule rule = AlarmRule.pattern(settings);
        List<AlarmRuleEvaluator.Hit> hits = PatternCheck.evaluate(rule, points, WEEK, WEEK.plusWeeks(1), BERLIN, null, null).hits;
        assertEquals(2, hits.size());
        assertEquals(wed.plusHours(1).plusMinutes(45), hits.get(0).ts);
        assertEquals(thu.plusHours(1).plusMinutes(45), hits.get(1).ts);
        /* a later check of the same day (from 12:00) does not alarm the afternoon deviation again */
        for (AlarmRuleEvaluator.Hit hit : PatternCheck.evaluate(rule, points, wed.plusHours(12), wed.plusDays(1), BERLIN, null, null).hits) {
            assertFalse(hit.ts.toString(), hit.ts.isBefore(thu));
        }
    }

    @Test
    public void shortSpikeGivesNoAlarm() {
        DateTime from = WEEK.plusDays(2).plusHours(1);
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), null, v -> v * 3,
                ts -> !ts.isBefore(from) && ts.isBefore(from.plusMinutes(45)));
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.dailyPercent = null;
        assertTrue(PatternCheck.evaluate(AlarmRule.pattern(settings), points, WEEK, WEEK.plusWeeks(1), BERLIN, null, null).hits.isEmpty());
    }

    @Test
    public void runStartedBeforeTheCheckDoesNotAlarmAgain() {
        DateTime from = WEEK.plusDays(2).plusHours(1);
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), null, v -> v * 1.4,
                ts -> !ts.isBefore(from) && ts.isBefore(from.plusHours(2)));
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.dailyPercent = null;
        /* the previous check ran until 02:00 and already reported the run */
        PatternCheck.Result result = PatternCheck.evaluate(AlarmRule.pattern(settings), points, from.plusHours(1),
                WEEK.plusWeeks(1), BERLIN, null, null);
        assertTrue(result.hits.isEmpty());
    }

    @Test
    public void lowerValuesAlarmBelowTheBand() {
        DateTime from = WEEK.plusDays(1).plusHours(9);
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), null, v -> v * 0.5,
                ts -> !ts.isBefore(from) && ts.isBefore(from.plusHours(1)));
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.dailyPercent = null;
        List<AlarmRuleEvaluator.Hit> hits = PatternCheck.evaluate(AlarmRule.pattern(settings), points, WEEK, WEEK.plusWeeks(1), BERLIN, null, null).hits;
        assertEquals(1, hits.size());
        assertEquals("<", hits.get(0).operator);
    }

    @Test
    public void holidayIsComparedWithSundays() {
        /* Wednesday is a holiday and looks like a Sunday */
        java.time.LocalDate wednesday = java.time.LocalDate.of(2026, 4, 15);
        Predicate<java.time.LocalDate> holiday = d -> d.equals(wednesday);
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), holiday, null, null);
        assertTrue(PatternCheck.evaluate(rule(), points, WEEK, WEEK.plusWeeks(1), BERLIN, holiday, null).hits.isEmpty());
        /* without the holiday calendar the day is a working day with far too little consumption */
        assertFalse(PatternCheck.evaluate(rule(), points, WEEK, WEEK.plusWeeks(1), BERLIN, null, null).hits.isEmpty());
    }

    @Test
    public void tooLittleHistoryIsLearning() {
        List<AlarmRuleEvaluator.Point> points = series(WEEK.minusWeeks(3), WEEK.plusWeeks(1), null, v -> v * 3,
                ts -> ts.isAfter(WEEK.plusDays(2)));
        PatternCheck.Result result = PatternCheck.evaluate(rule(), points, WEEK, WEEK.plusWeeks(1), BERLIN, null, null);
        assertTrue(result.learning);
        assertTrue(result.hits.isEmpty());
    }

    @Test
    public void dailyTotal() {
        /* Thursday: every value 30 % higher; Friday 15 % higher (inside ±25 %) */
        DateTime thursday = WEEK.plusDays(3);
        DateTime friday = WEEK.plusDays(4);
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), null,
                v -> v, null);
        List<AlarmRuleEvaluator.Point> changed = new ArrayList<>();
        for (AlarmRuleEvaluator.Point p : points) {
            double f = !p.ts.isBefore(thursday) && p.ts.isBefore(friday) ? 1.3
                    : !p.ts.isBefore(friday) && p.ts.isBefore(friday.plusDays(1)) ? 1.15 : 1;
            changed.add(new AlarmRuleEvaluator.Point(p.ts, p.value * f));
        }
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.slots = 0;
        List<AlarmRuleEvaluator.Hit> hits = PatternCheck.evaluate(AlarmRule.pattern(settings), changed, WEEK,
                WEEK.plusWeeks(1), BERLIN, null, null).hits;
        assertEquals(1, hits.size());
        assertEquals(AlarmType.PATTERN_DAY, hits.get(0).type);
        assertEquals(friday.minusMinutes(15), hits.get(0).ts);
        /* expected total 48 × 50 + 48 × 10 = 2880, limit +25 % = 3600 */
        assertEquals(3600, hits.get(0).setValue, 30);
    }

    @Test
    public void alarmedDayIsNotTotalledAgain() {
        /* JEAlarm continues 1 s after the last alarm (the day's last value) */
        DateTime friday = WEEK.plusDays(4);
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), null, v -> v * 1.3,
                ts -> !ts.isBefore(WEEK.plusDays(3)) && ts.isBefore(friday));
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.slots = 0;
        assertTrue(PatternCheck.evaluate(AlarmRule.pattern(settings), points, friday.minusMinutes(15).plusSeconds(1),
                WEEK.plusWeeks(1), BERLIN, null, null).hits.isEmpty());
    }

    @Test
    public void unfinishedDayIsNotTotalled() {
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusDays(3).plusHours(12), null, v -> v * 2,
                ts -> ts.isAfter(WEEK.plusDays(3)));
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.slots = 0;
        assertTrue(PatternCheck.evaluate(AlarmRule.pattern(settings), points, WEEK, WEEK.plusDays(3).plusHours(12),
                BERLIN, null, null).hits.isEmpty());
    }

    @Test
    public void weeksWithDaylightSavingChangeGiveNoAlarm() {
        /* clocks go forward on 2026-03-29 and back on 2026-10-25 */
        DateTime march = new DateTime(2026, 3, 23, 0, 0, BERLIN);
        List<AlarmRuleEvaluator.Point> points = series(march.minusWeeks(8), march.plusWeeks(2), null, null, null);
        assertTrue(PatternCheck.evaluate(rule(), points, march, march.plusWeeks(2), BERLIN, null, null).hits.isEmpty());
        DateTime october = new DateTime(2026, 10, 19, 0, 0, BERLIN);
        points = series(october.minusWeeks(8), october.plusWeeks(2), null, null, null);
        assertTrue(PatternCheck.evaluate(rule(), points, october, october.plusWeeks(2), BERLIN, null, null).hits.isEmpty());
    }

    @Test
    public void constantZeroGetsAMinimumBand() {
        /* a row that is 0 at night: 0.3 is a tiny change compared with the 50 kW of the day */
        List<AlarmRuleEvaluator.Point> points = new ArrayList<>();
        for (AlarmRuleEvaluator.Point p : series(HISTORY, WEEK.plusWeeks(1), null, null, null)) {
            boolean night = p.ts.withZone(BERLIN).getHourOfDay() < 6;
            double v = night ? (p.ts.isBefore(WEEK) ? 0 : 0.3) : p.value;
            points.add(new AlarmRuleEvaluator.Point(p.ts, v));
        }
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.dailyPercent = null;
        assertTrue(PatternCheck.evaluate(AlarmRule.pattern(settings), points, WEEK, WEEK.plusWeeks(1), BERLIN, null, null).hits.isEmpty());
    }

    @Test
    public void excludedValuesAreNotLearned() {
        /* the previous week had a fault at night (3 × base load); learning from it would hide the same fault now */
        Predicate<DateTime> fault = ts -> ts.withZone(BERLIN).getHourOfDay() < 6 && !ts.isBefore(WEEK.minusWeeks(3));
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK.plusWeeks(1), null, v -> v * 3, fault);
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.dailyPercent = null;
        /* the last 4 weeks only: with the whole season the fault would be a minority and not learned anyway */
        settings.learning = PatternCheck.Learning.WEEKS;
        AlarmRule rule = AlarmRule.pattern(settings);
        assertTrue(PatternCheck.evaluate(rule, points, WEEK, WEEK.plusWeeks(1), BERLIN, null, null).hits.isEmpty());
        Predicate<DateTime> acknowledged = ts -> ts.isBefore(WEEK) && fault.test(ts);
        assertFalse(PatternCheck.evaluate(rule, points, WEEK, WEEK.plusWeeks(1), BERLIN, null, acknowledged).hits.isEmpty());
    }

    @Test
    public void bandsForCharts() {
        List<AlarmRuleEvaluator.Point> points = series(HISTORY, WEEK, null, null, null);
        DateTime noon = WEEK.plusDays(1).plusHours(12);
        DateTime sunday = WEEK.plusDays(6).plusHours(12);
        List<PatternCheck.BandPoint> bands = PatternCheck.bands(points, java.util.Arrays.asList(noon, sunday),
                new PatternCheck.Settings(), BERLIN, null);
        assertEquals(2, bands.size());
        assertEquals(50, bands.get(0).expected, 0.5);
        assertTrue(bands.get(0).lower < 50 && bands.get(0).upper > 50);
        assertEquals(10, bands.get(1).expected, 0.2);
        /* seasonal learning loads 3 years, learning by weeks only the weeks */
        assertEquals(WEEK.minusYears(3), PatternCheck.historyStart(noon, new PatternCheck.Settings(), BERLIN));
        PatternCheck.Settings weeks = new PatternCheck.Settings();
        weeks.learning = PatternCheck.Learning.WEEKS;
        assertEquals(WEEK.minusWeeks(4), PatternCheck.historyStart(noon, weeks, BERLIN));
    }

    @Test
    public void storedRule() throws Exception {
        String json = "{\"name\":\"Muster\",\"pattern\":{\"weeks\":6,\"sensitivity\":\"HIGH\",\"dailyPercent\":0}}";
        JsonAlarmConfig config = JsonTools.objectMapper().readValue(json, JsonAlarmConfig.class);
        AlarmRule rule = AlarmRule.parse(config);
        assertEquals(AlarmRule.Kind.PATTERN, rule.getKind());
        assertEquals(6, rule.getPattern().weeks);
        assertEquals(ExpectedProfile.Sensitivity.HIGH, rule.getPattern().sensitivity);
        assertEquals(PatternCheck.DEFAULT_SLOTS, rule.getPattern().slots);
        assertNull(rule.getPattern().dailyPercent);
        String written = JsonTools.objectMapper().writeValueAsString(config);
        assertTrue(written, written.contains("\"pattern\":{\"weeks\":6,\"sensitivity\":\"HIGH\",\"dailyPercent\":0.0}"));
        assertFalse(written, written.contains("\"slots\""));
    }
}
