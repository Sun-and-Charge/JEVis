/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the terms of the GNU General Public
 * License as published by the Free Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with JECommons. If not, see
 * <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.dataprocessing.forecast;

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisSample;
import org.jevis.commons.constants.GapFillingBoundToSpecific;
import org.jevis.commons.constants.GapFillingType;
import org.jevis.commons.constants.NoteConstants;
import org.jevis.commons.dataprocessing.ForecastDataObject;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.jevis.commons.dataprocessing.processor.steps.ForecastStep;
import org.jevis.commons.dataprocessing.processor.workflow.CleanInterval;
import org.jevis.commons.dataprocessing.processor.workflow.ResourceManager;
import org.jevis.commons.json.JsonGapFillingConfig;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Interval;
import org.joda.time.Period;
import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Forecast of the data processor with many slots and a long reference period: same values as the plain calculation,
 * fast enough to stay far below the service's time limit, and stoppable when the service cancels the job.
 * Neutral generated data.
 */
public class ForecastPerformanceTest {

    private static final DateTimeZone ZONE = DateTimeZone.forID("Europe/Berlin");
    private static final double DELTA = 1e-9;

    /** quarter-hour values over {@code days} days before {@code end}, with a day profile and noise */
    private static List<JEVisSample> quarterHours(DateTime end, int days, long seed) {
        Random random = new Random(seed);
        List<JEVisSample> samples = new ArrayList<>();
        DateTime ts = end.minusDays(days);
        while (ts.isBefore(end)) {
            double profile = 50 + 30 * Math.sin(ts.getMinuteOfDay() / 1440d * 2 * Math.PI);
            samples.add(new VirtualSample(ts, profile + random.nextDouble() * 10));
            ts = ts.plusMinutes(15);
        }
        return samples;
    }

    private static List<DateTime> slots(DateTime start, int count) {
        List<DateTime> slots = new ArrayList<>();
        for (int i = 0; i < count; i++) slots.add(start.plusMinutes(15 * i));
        return slots;
    }

    @Test
    public void indexedForecastGivesTheSameValuesAsThePlainCalculation() {
        DateTime start = new DateTime(2026, 3, 1, 0, 0, ZONE);
        List<JEVisSample> samples = quarterHours(start, 120, 1);
        Predicate<LocalDate> holidays = d -> d.getMonthValue() == 1 && d.getDayOfMonth() == 6;
        ForecastCalculator.References references = ForecastCalculator.index(samples);
        assertEquals(samples.size(), references.size());

        for (GapFillingBoundToSpecific bind : GapFillingBoundToSpecific.values()) {
            for (GapFillingType type : new GapFillingType[]{GapFillingType.MINIMUM, GapFillingType.MAXIMUM,
                    GapFillingType.MEDIAN, GapFillingType.AVERAGE, GapFillingType.REGRESSION}) {
                for (DateTime target : slots(start, 4 * 24 * 3)) {
                    Double plain = ForecastCalculator.forecastValue(samples, target, type, bind, holidays);
                    Double indexed = ForecastCalculator.forecastValue(references, target, type, bind, holidays);
                    assertEquals(bind + " " + type + " " + target, plain, indexed);
                }
            }
        }
    }

    @Test
    public void slotsWithoutReferencesGiveNoValue() {
        DateTime start = new DateTime(2026, 3, 1, 0, 0, ZONE);
        List<JEVisSample> hourly = new ArrayList<>();
        for (int h = 0; h < 48; h++) hourly.add(new VirtualSample(start.minusHours(48 - h), 10d));
        ForecastCalculator.References references = ForecastCalculator.index(hourly);

        assertEquals(10d, ForecastCalculator.forecastValue(references, start.plusHours(1), GapFillingType.AVERAGE,
                GapFillingBoundToSpecific.NONE, null), DELTA);
        assertNull(ForecastCalculator.forecastValue(references, start.plusMinutes(15), GapFillingType.AVERAGE,
                GapFillingBoundToSpecific.NONE, null));
        assertNull(ForecastCalculator.forecastValue(ForecastCalculator.index(null), start, GapFillingType.AVERAGE,
                GapFillingBoundToSpecific.NONE, null));
    }

    private static ResourceManager forecastOf(List<JEVisSample> cache, List<DateTime> targets, String type,
                                              String bind) throws Exception {
        ForecastDataObject forecast = mock(ForecastDataObject.class);
        JEVisAttribute typeAttribute = mock(JEVisAttribute.class);
        when(typeAttribute.hasSample()).thenReturn(true);
        when(typeAttribute.getLatestSample()).thenReturn(new VirtualSample(new DateTime(2020, 1, 1, 0, 0), type));
        when(forecast.getTypeAttribute()).thenReturn(typeAttribute);
        JsonGapFillingConfig config = new JsonGapFillingConfig();
        config.setBindtospecific(bind);
        when(forecast.getJsonGapFillingConfig()).thenReturn(config);
        when(forecast.getSampleCache()).thenReturn(cache);
        when(forecast.getName()).thenReturn("Prognose:1");

        List<CleanInterval> intervals = new ArrayList<>();
        for (DateTime target : targets) {
            CleanInterval interval = new CleanInterval(new Interval(target, target.plusMinutes(15).minusMillis(1)), target);
            interval.setInputPeriod(Period.minutes(15));
            intervals.add(interval);
        }
        ResourceManager resourceManager = new ResourceManager();
        resourceManager.setForecastDataObject(forecast);
        resourceManager.setIntervals(intervals);
        return resourceManager;
    }

    @Test(timeout = 20_000)
    public void monthOfQuarterHoursFromTwoYearsOfReferencesIsFast() throws Exception {
        DateTime start = new DateTime(2026, 11, 1, 0, 0, ZONE);
        List<JEVisSample> cache = quarterHours(start, 730, 2); /* 70,080 reference values */
        List<DateTime> targets = slots(start, 4 * 24 * 30); /* 2,880 forecast slots */
        ResourceManager resourceManager = forecastOf(cache, targets, "AVERAGE", "WEEKDAY");

        long t0 = System.nanoTime();
        new ForecastStep().run(resourceManager);
        long millis = (System.nanoTime() - t0) / 1_000_000;

        /* the plain scan needed 200 million comparisons here; the time-of-day index about 2 million */
        System.out.println("Forecast of 2,880 slots from 70,080 reference values: " + millis + " ms");
        assertTrue("forecast took " + millis + " ms", millis < 10_000);
        List<CleanInterval> intervals = resourceManager.getIntervals();
        for (int i = 0; i < intervals.size(); i += 97) {
            CleanInterval interval = intervals.get(i);
            Double expected = ForecastCalculator.forecastValue(cache, interval.getDate(), GapFillingType.AVERAGE,
                    GapFillingBoundToSpecific.WEEKDAY, null);
            assertEquals(expected, interval.getResult().getValueAsDouble(), DELTA);
        }
        assertTrue(intervals.get(0).getResult().getNote().contains(NoteConstants.Forecast.FORECAST_1));
        assertTrue(intervals.get(intervals.size() - 1).getResult().getNote().contains(NoteConstants.Forecast.FORECAST_2));
    }

    @Test
    public void cancelledForecastStopsInsteadOfRunningOn() throws Exception {
        DateTime start = new DateTime(2026, 11, 1, 0, 0, ZONE);
        ResourceManager resourceManager = forecastOf(quarterHours(start, 7, 3), slots(start, 96), "AVERAGE", "NONE");

        Thread.currentThread().interrupt();
        try {
            new ForecastStep().run(resourceManager);
            fail("an interrupted forecast must stop");
        } catch (InterruptedException expected) {
            /* the service cancelled the job (time limit): the step ends instead of computing on */
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void forecastWithoutReferenceValuesWritesZero() throws Exception {
        DateTime start = new DateTime(2026, 11, 1, 0, 0, ZONE);
        ResourceManager resourceManager = forecastOf(new ArrayList<>(), slots(start, 4), "MEDIAN", "NONE");

        new ForecastStep().run(resourceManager);

        for (CleanInterval interval : resourceManager.getIntervals()) {
            assertEquals(0d, interval.getResult().getValueAsDouble(), DELTA);
        }
    }
}
