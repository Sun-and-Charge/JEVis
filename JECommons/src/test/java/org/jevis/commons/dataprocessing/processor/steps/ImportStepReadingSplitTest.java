/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.dataprocessing.processor.steps;

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.jevis.commons.dataprocessing.processor.workflow.CleanInterval;
import org.jevis.commons.dataprocessing.processor.workflow.ResourceManager;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Interval;
import org.joda.time.Period;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ImportStep after the reading split (R12): the old values of exactly the batch's time stamps are replaced, also for
 * months (other monthly rows keep the old behaviour without deleting), so that a period without a new value loses
 * its old one.
 */
public class ImportStepReadingSplitTest {

    private static final DateTimeZone Z = DateTimeZone.forID("Europe/Berlin");

    private static CleanInterval month(int m, Double value) {
        DateTime start = new DateTime(2025, m, 1, 0, 0, Z);
        CleanInterval interval = new CleanInterval(new Interval(start.plusSeconds(1), start.plusMonths(1)), start);
        interval.getResult().setTimeStamp(start);
        interval.getResult().setValue(value);
        interval.getResult().setNote("diff,split(0)");
        interval.setOutputPeriod(Period.months(1));
        return interval;
    }

    private ResourceManager resources(JEVisAttribute value, List<CleanInterval> intervals) throws Exception {
        JEVisObject cleanObject = mock(JEVisObject.class);
        when(cleanObject.getID()).thenReturn(4711L);
        when(cleanObject.getAttribute(CleanDataObject.VALUE_ATTRIBUTE_NAME)).thenReturn(value);
        CleanDataObject cdo = mock(CleanDataObject.class);
        when(cdo.getCleanObject()).thenReturn(cleanObject);
        when(cdo.getPeriodOffset()).thenReturn(0);
        ResourceManager rm = new ResourceManager();
        rm.setCleanDataObject(cdo);
        rm.setIntervals(intervals);
        return rm;
    }

    @Test
    public void monthsOfTheReadingSplitReplaceTheirTimeStamps() throws Exception {
        JEVisAttribute value = mock(JEVisAttribute.class);
        when(value.hasSample()).thenReturn(true);
        List<JEVisSample> old = new ArrayList<>();
        old.add(new VirtualSample(new DateTime(2025, 3, 1, 0, 0, Z), 99d));
        when(value.getSamples(any(DateTime.class), any(DateTime.class))).thenReturn(old);
        when(value.buildSample(any(DateTime.class), any(), any(String.class))).thenAnswer(inv -> new VirtualSample(inv.getArgument(0), (Double) inv.getArgument(1)));

        List<CleanInterval> intervals = new ArrayList<>();
        intervals.add(month(1, 310d));
        intervals.add(month(2, 280d));
        /* March is open now: its old value must go */
        intervals.add(month(3, null));
        ResourceManager rm = resources(value, intervals);
        rm.setReadingSplit(true);

        new ImportStep().run(rm);

        verify(value).deleteSamplesBetween(new DateTime(2025, 1, 1, 0, 0, Z), new DateTime(2025, 3, 1, 0, 0, Z));
        verify(value, times(1)).addSamples(any());
    }

    @Test
    public void otherMonthlyRowsDoNotDelete() throws Exception {
        JEVisAttribute value = mock(JEVisAttribute.class);
        when(value.hasSample()).thenReturn(true);
        when(value.getSamples(any(DateTime.class), any(DateTime.class))).thenReturn(Collections.singletonList(new VirtualSample(new DateTime(2025, 1, 1, 0, 0, Z), 1d)));
        when(value.buildSample(any(DateTime.class), any(), any(String.class))).thenAnswer(inv -> new VirtualSample(inv.getArgument(0), (Double) inv.getArgument(1)));
        List<CleanInterval> intervals = new ArrayList<>();
        intervals.add(month(1, 310d));
        new ImportStep().run(resources(value, intervals));
        verify(value, never()).deleteSamplesBetween(any(), any());
    }
}
