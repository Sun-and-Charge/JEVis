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

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/**
 * Seasons and outside temperature of the rule "Erwartungswert" (docs/ALARMS-OUTAGE.md "Seasons and outside
 * temperature"), with synthetic hourly rows.
 */
public class TemperatureModelTest {

    private static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");

    /** daily mean temperature: about 0 °C in mid January, 20 °C in mid July, ±3 °C from day to day */
    private static Map<LocalDate, Double> climate(LocalDate from, LocalDate to, long seed) {
        Random random = new Random(seed);
        Map<LocalDate, Double> temperatures = new HashMap<>();
        for (LocalDate d = from; d.isBefore(to); d = d.plusDays(1)) {
            double season = 10 - 10 * Math.cos(2 * Math.PI * (d.getDayOfYear() - 15) / 365.0);
            temperatures.put(d, season + (random.nextDouble() - 0.5) * 6);
        }
        return temperatures;
    }

    /** office shape: day 06-18 h 3 units, night 1 unit; the whole day scaled by the heating demand (1 + 0.1 × HDD) */
    private static double heating(DateTime ts, Map<LocalDate, Double> temperatures) {
        DateTime local = ts.withZone(BERLIN);
        boolean work = ExpectedProfile.dayType(local.toLocalDate(), null) == ExpectedProfile.DayType.WORKDAY;
        double shape = work && local.getHourOfDay() >= 6 && local.getHourOfDay() < 18 ? 3 : 1;
        double hdd = Math.max(0, 15 - temperatures.get(local.toLocalDate()));
        return shape * (1 + 0.1 * hdd);
    }

    private static List<AlarmRuleEvaluator.Point> hourly(DateTime start, DateTime end, DoubleUnaryOperatorAt value) {
        Random random = new Random(7);
        List<AlarmRuleEvaluator.Point> points = new ArrayList<>();
        for (DateTime ts = start; ts.isBefore(end); ts = ts.plusHours(1)) {
            points.add(new AlarmRuleEvaluator.Point(ts, value.at(ts) * (1 + (random.nextDouble() - 0.5) * 0.02)));
        }
        return points;
    }

    interface DoubleUnaryOperatorAt {
        double at(DateTime ts);
    }

    private static PatternCheck.Settings settings() {
        PatternCheck.Settings settings = new PatternCheck.Settings();
        settings.temperatureRow = 1L;
        settings.dailyPercent = null;
        return settings;
    }

    @Test
    public void seasons() {
        assertEquals(TemperatureModel.Season.WINTER, TemperatureModel.Season.of(new LocalDate(2026, 12, 1)));
        assertEquals(TemperatureModel.Season.WINTER, TemperatureModel.Season.of(new LocalDate(2026, 2, 28)));
        assertEquals(TemperatureModel.Season.TRANSITION, TemperatureModel.Season.of(new LocalDate(2026, 3, 1)));
        assertEquals(TemperatureModel.Season.TRANSITION, TemperatureModel.Season.of(new LocalDate(2026, 11, 30)));
        assertEquals(TemperatureModel.Season.SUMMER, TemperatureModel.Season.of(new LocalDate(2026, 6, 1)));
        assertEquals(TemperatureModel.Season.SUMMER, TemperatureModel.Season.of(new LocalDate(2026, 8, 31)));
        assertEquals(TemperatureModel.Season.TRANSITION, TemperatureModel.Season.of(new LocalDate(2026, 9, 1)));
    }

    @Test
    public void heatingSlopeIsFound() {
        Map<LocalDate, Double> temperatures = climate(new LocalDate(2025, 12, 1), new LocalDate(2026, 3, 1), 1);
        List<AlarmRuleEvaluator.Point> history = hourly(new DateTime(2025, 12, 1, 0, 0, BERLIN),
                new DateTime(2026, 3, 1, 0, 0, BERLIN), ts -> heating(ts, temperatures));
        TemperatureModel model = TemperatureModel.fit(history, temperatures, BERLIN, null, 15, 18, 24);
        assertEquals(TemperatureModel.Mode.HEATING, model.getMode());
        assertTrue("R² " + model.getR2(), model.getR2() > 0.9);
        /* a day at -10 °C needs more than the season's mean (about 2 °C), a day at 10 °C less */
        LocalDate cold = new LocalDate(2026, 1, 14);
        LocalDate mild = new LocalDate(2026, 1, 15);
        temperatures.put(cold, -10.0);
        temperatures.put(mild, 10.0);
        assertTrue("cold " + model.factor(cold), model.factor(cold) > 1.4);
        assertTrue(model.factor(mild) < 0.7);
        /* without a temperature the day is not adjusted */
        assertEquals(1, model.factor(new LocalDate(2027, 1, 1)), 0);
    }

    @Test
    public void coolingSlopeIsFound() {
        Map<LocalDate, Double> temperatures = climate(new LocalDate(2025, 6, 1), new LocalDate(2025, 9, 1), 2);
        /* warmer summer so most days are above the cooling base */
        temperatures.replaceAll((d, t) -> t + 4);
        List<AlarmRuleEvaluator.Point> history = hourly(new DateTime(2025, 6, 1, 0, 0, BERLIN),
                new DateTime(2025, 9, 1, 0, 0, BERLIN), ts -> 2 * (1 + 0.2 * Math.max(0, temperatures.get(ts.withZone(BERLIN).toLocalDate()) - 18)));
        TemperatureModel model = TemperatureModel.fit(history, temperatures, BERLIN, null, 15, 18, 24);
        assertEquals(TemperatureModel.Mode.COOLING, model.getMode());
        assertTrue(model.getCooling() > 0);
    }

    @Test
    public void rowWithoutTemperatureDependencyGetsNoModel() {
        Map<LocalDate, Double> temperatures = climate(new LocalDate(2025, 12, 1), new LocalDate(2026, 3, 1), 3);
        Random random = new Random(4);
        List<AlarmRuleEvaluator.Point> history = hourly(new DateTime(2025, 12, 1, 0, 0, BERLIN),
                new DateTime(2026, 3, 1, 0, 0, BERLIN), ts -> 5 + random.nextDouble());
        assertEquals(TemperatureModel.Mode.NONE,
                TemperatureModel.fit(history, temperatures, BERLIN, null, 15, 18, 24).getMode());
        /* too few days */
        List<AlarmRuleEvaluator.Point> shortHistory = hourly(new DateTime(2026, 1, 1, 0, 0, BERLIN),
                new DateTime(2026, 1, 10, 0, 0, BERLIN), ts -> heating(ts, temperatures));
        assertEquals(TemperatureModel.Mode.NONE,
                TemperatureModel.fit(shortHistory, temperatures, BERLIN, null, 15, 18, 24).getMode());
    }

    @Test
    public void coldSnapIsNoAlarmWithTemperatureButAFaultStillIs() {
        LocalDate checked = new LocalDate(2026, 1, 12);
        DateTime week = checked.toDateTimeAtStartOfDay(BERLIN);
        Map<LocalDate, Double> temperatures = climate(new LocalDate(2023, 12, 1), checked.plusDays(7), 5);
        /* the checked week is very cold */
        for (int i = 0; i < 7; i++) temperatures.put(checked.plusDays(i), -14.0);
        List<AlarmRuleEvaluator.Point> points = hourly(new DateTime(2023, 12, 4, 0, 0, BERLIN), week.plusWeeks(1),
                ts -> heating(ts, temperatures));

        PatternCheck.Settings without = settings();
        without.temperatureRow = null;
        assertFalse("without temperature the cold week is a deviation",
                PatternCheck.evaluate(AlarmRule.pattern(without), points, week, week.plusWeeks(1), BERLIN, null, null).hits.isEmpty());

        PatternCheck.Result adjusted = PatternCheck.evaluate(AlarmRule.pattern(settings()), points, week, week.plusWeeks(1),
                BERLIN, null, null, temperatures);
        assertEquals(Collections.emptyList(), adjusted.hits);

        /* Wednesday night 01-05 h twice the load despite the cold: still an alarm */
        DateTime faultStart = week.plusDays(2).plusHours(1);
        List<AlarmRuleEvaluator.Point> fault = new ArrayList<>();
        for (AlarmRuleEvaluator.Point p : points) {
            boolean in = !p.ts.isBefore(faultStart) && p.ts.isBefore(faultStart.plusHours(4));
            fault.add(new AlarmRuleEvaluator.Point(p.ts, in ? p.value * 2 : p.value));
        }
        PatternCheck.Result faulty = PatternCheck.evaluate(AlarmRule.pattern(settings()), fault, week, week.plusWeeks(1),
                BERLIN, null, null, temperatures);
        assertEquals(1, faulty.hits.size());
        assertEquals(faultStart.plusHours(3), faulty.hits.get(0).ts);
    }

    @Test
    public void dailyTotalFollowsTheTemperature() {
        LocalDate checked = new LocalDate(2026, 1, 12);
        DateTime week = checked.toDateTimeAtStartOfDay(BERLIN);
        Map<LocalDate, Double> temperatures = climate(new LocalDate(2023, 12, 1), checked.plusDays(7), 6);
        for (int i = 0; i < 7; i++) temperatures.put(checked.plusDays(i), -14.0);
        List<AlarmRuleEvaluator.Point> points = hourly(new DateTime(2023, 12, 4, 0, 0, BERLIN), week.plusWeeks(1),
                ts -> heating(ts, temperatures));
        PatternCheck.Settings settings = settings();
        settings.slots = 0;
        settings.dailyPercent = 25.0;
        assertEquals(Collections.emptyList(), PatternCheck.evaluate(AlarmRule.pattern(settings), points, week,
                week.plusWeeks(1), BERLIN, null, null, temperatures).hits);
        settings.temperatureRow = null;
        assertFalse(PatternCheck.evaluate(AlarmRule.pattern(settings), points, week, week.plusWeeks(1), BERLIN, null, null).hits.isEmpty());
    }

    @Test
    public void bandsCarryFactorAndTemperature() {
        LocalDate checked = new LocalDate(2026, 1, 12);
        DateTime week = checked.toDateTimeAtStartOfDay(BERLIN);
        Map<LocalDate, Double> temperatures = climate(new LocalDate(2023, 12, 1), checked.plusDays(7), 8);
        temperatures.put(checked.plusDays(1), -14.0);
        List<AlarmRuleEvaluator.Point> history = hourly(new DateTime(2023, 12, 4, 0, 0, BERLIN), week,
                ts -> heating(ts, temperatures));
        DateTime noon = week.plusDays(1).plusHours(12);
        List<PatternCheck.BandPoint> bands = PatternCheck.bands(history, Collections.singletonList(noon), settings(),
                BERLIN, null, temperatures);
        assertEquals(1, bands.size());
        assertEquals(-14.0, bands.get(0).temperature, 0);
        assertTrue(bands.get(0).factor > 1.5);
        /* 3 × (1 + 0.1 × 29) = 11.7 */
        assertEquals(11.7, bands.get(0).expected, 0.6);
    }

    @Test
    public void winterLearnsFromLastWinter() {
        /* nights are heated in winter only (3 instead of 1); in the first winter week the last 4 weeks (November)
           would expect 1 */
        DoubleUnaryOperatorAt value = ts -> {
            DateTime local = ts.withZone(BERLIN);
            boolean winter = TemperatureModel.Season.of(local.toLocalDate()) == TemperatureModel.Season.WINTER;
            boolean night = local.getHourOfDay() < 6;
            return night ? (winter ? 3 : 1) : 2;
        };
        DateTime week = new DateTime(2025, 12, 1, 0, 0, BERLIN);
        List<AlarmRuleEvaluator.Point> points = hourly(new DateTime(2024, 9, 2, 0, 0, BERLIN), week.plusWeeks(1), value);
        PatternCheck.Settings season = new PatternCheck.Settings();
        season.dailyPercent = null;
        assertEquals(Collections.emptyList(), PatternCheck.evaluate(AlarmRule.pattern(season), points, week,
                week.plusWeeks(1), BERLIN, null, null).hits);
        PatternCheck.Settings weeks = new PatternCheck.Settings();
        weeks.dailyPercent = null;
        weeks.learning = PatternCheck.Learning.WEEKS;
        assertFalse(PatternCheck.evaluate(AlarmRule.pattern(weeks), points, week, week.plusWeeks(1), BERLIN, null, null).hits.isEmpty());
    }

    @Test
    public void shortSeasonFallsBackToTheLastWeeks() {
        /* history starts in October: the first winter week has no winter history and learns from November */
        DateTime week = new DateTime(2025, 12, 1, 0, 0, BERLIN);
        List<AlarmRuleEvaluator.Point> points = hourly(new DateTime(2025, 10, 6, 0, 0, BERLIN), week, ts -> 2);
        List<PatternCheck.BandPoint> bands = PatternCheck.bands(points, Collections.singletonList(week.plusDays(1).plusHours(3)),
                new PatternCheck.Settings(), BERLIN, null);
        assertEquals(1, bands.size());
        assertEquals(2, bands.get(0).expected, 0.05);
        assertEquals(1, bands.get(0).factor, 0);
    }
}
