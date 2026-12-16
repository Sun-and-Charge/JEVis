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
package org.jevis.commons.dataprocessing;

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A gap in the raw data longer than one batch window: the clean data stood still for years (live demo, 2026-12-16:
 * one old raw value, then about four years without data, then new values every day).
 */
public class CleanDataObjectLongGapTest {

    private static final DateTime EPOCH = new DateTime(1990, 1, 1, 0, 0, DateTimeZone.UTC);
    private static final DateTime OLD = new DateTime(2021, 8, 31, 21, 45, DateTimeZone.UTC);

    private final AtomicInteger queries = new AtomicInteger();

    private static JEVisAttribute periodAttribute(String period) throws Exception {
        JEVisAttribute attribute = mock(JEVisAttribute.class);
        JEVisSample sample = mock(JEVisSample.class);
        when(sample.getTimestamp()).thenReturn(EPOCH);
        when(sample.getValueAsString()).thenReturn(period);
        when(sample.getValue()).thenReturn(period);
        when(attribute.getAllSamples()).thenReturn(Collections.singletonList(sample));
        when(attribute.getLatestSample()).thenReturn(sample);
        return attribute;
    }

    private CleanDataObject cleanData(List<JEVisSample> raw, DateTime lastClean) throws Exception {
        return cleanData(raw, lastClean, "PT15M");
    }

    private CleanDataObject cleanData(List<JEVisSample> raw, DateTime lastClean, String rawPeriodText) throws Exception {
        JEVisDataSource ds = mock(JEVisDataSource.class);
        JEVisObject cleanObject = mock(JEVisObject.class);
        JEVisObject rawObject = mock(JEVisObject.class);
        when(cleanObject.getDataSource()).thenReturn(ds);
        when(cleanObject.getID()).thenReturn(4711L);
        when(cleanObject.getName()).thenReturn("Bereinigte Daten");
        when(cleanObject.getParents()).thenReturn(Collections.singletonList(rawObject));
        when(rawObject.getDataSource()).thenReturn(ds);

        JEVisAttribute cleanPeriod = periodAttribute("PT15M");
        JEVisAttribute rawPeriod = periodAttribute(rawPeriodText);
        when(cleanObject.getAttribute("Period")).thenReturn(cleanPeriod);
        when(rawObject.getAttribute("Period")).thenReturn(rawPeriod);

        JEVisAttribute cleanValue = mock(JEVisAttribute.class);
        JEVisSample last = new VirtualSample(lastClean, 1.0);
        when(cleanValue.getLatestSample()).thenReturn(last);
        when(cleanObject.getAttribute("Value")).thenReturn(cleanValue);

        JEVisAttribute rawValue = mock(JEVisAttribute.class);
        when(rawValue.hasSample()).thenReturn(true);
        when(rawValue.getTimestampOfFirstSample()).thenReturn(raw.get(0).getTimestamp());
        when(rawValue.getTimestampOfLastSample()).thenReturn(raw.get(raw.size() - 1).getTimestamp());
        when(rawValue.getLatestSample()).thenReturn(raw.get(raw.size() - 1));
        when(rawValue.getSamples(any(DateTime.class), any(DateTime.class))).thenAnswer(inv -> {
            queries.incrementAndGet();
            DateTime from = inv.getArgument(0);
            DateTime to = inv.getArgument(1);
            List<JEVisSample> list = new ArrayList<>();
            for (JEVisSample s : raw) {
                if (!s.getTimestamp().isBefore(from) && !s.getTimestamp().isAfter(to)) list.add(s);
            }
            return list;
        });
        when(rawObject.getAttribute("Value")).thenReturn(rawValue);

        CleanDataObject cleanData = new CleanDataObject(cleanObject);
        cleanData.getRawAttribute();
        return cleanData;
    }

    private static List<JEVisSample> quarterHours(DateTime from, int count) {
        List<JEVisSample> list = new ArrayList<>();
        for (int i = 0; i < count; i++) list.add(new VirtualSample(from.plusMinutes(15 * i), 1.0 + i));
        return list;
    }

    @Test
    public void processingGoesOnBehindAGapLongerThanOneBatch() throws Exception {
        DateTime afterGap = new DateTime(2025, 11, 12, 22, 45, DateTimeZone.UTC);
        List<JEVisSample> raw = new ArrayList<>();
        raw.add(new VirtualSample(OLD, 63.1));
        raw.addAll(quarterHours(afterGap, 300));
        CleanDataObject cleanData = cleanData(raw, OLD);

        List<JEVisSample> window = cleanData.getRawSamplesDown();

        assertEquals("the run starts one clean period before the first value after the gap",
                afterGap.minusMinutes(15), cleanData.getFirstDate());
        assertFalse("the window holds the values after the gap", window.isEmpty());
        assertTrue(window.get(window.size() - 1).getTimestamp().isAfter(afterGap));
        assertTrue("there is something to calculate", cleanData.getMaxEndDate().isAfter(cleanData.getFirstDate()));
    }

    @Test
    public void withoutGapNothingChangesAndNoExtraQuery() throws Exception {
        DateTime from = new DateTime(2026, 12, 1, 0, 0, DateTimeZone.UTC);
        List<JEVisSample> raw = quarterHours(from, 500);
        DateTime lastClean = from.plusMinutes(15 * 200);
        CleanDataObject cleanData = cleanData(raw, lastClean);

        cleanData.getRawSamplesDown();

        assertEquals(lastClean, cleanData.getFirstDate());
        assertEquals("only the window itself is read", 1, queries.get());
    }

    @Test
    public void upToDateRowStaysAsItIs() throws Exception {
        DateTime from = new DateTime(2026, 12, 1, 0, 0, DateTimeZone.UTC);
        List<JEVisSample> raw = quarterHours(from, 100);
        DateTime lastClean = raw.get(raw.size() - 1).getTimestamp();
        CleanDataObject cleanData = cleanData(raw, lastClean);

        cleanData.getRawSamplesDown();

        assertEquals(lastClean, cleanData.getFirstDate());
    }

    @Test
    public void asynchronousRawDataGoOnBehindALongGap() throws Exception {
        DateTime old = new DateTime(2022, 12, 5, 15, 22, 38, DateTimeZone.UTC);
        DateTime afterGap = new DateTime(2025, 11, 12, 5, 0, DateTimeZone.UTC);
        List<JEVisSample> raw = new ArrayList<>();
        raw.add(new VirtualSample(old, 1.0));
        for (int i = 0; i < 60; i++) raw.add(new VirtualSample(afterGap.plusHours(12 * i), (double) (i % 2)));
        CleanDataObject cleanData = cleanData(raw, old, "PT0S");

        List<JEVisSample> window = cleanData.getRawSamplesDown();

        assertEquals(afterGap.minusMinutes(15), cleanData.getFirstDate());
        assertFalse(window.isEmpty());
        assertTrue(cleanData.getMaxEndDate().isAfter(cleanData.getFirstDate()));
    }
}
