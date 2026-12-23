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

import org.jevis.api.*;
import org.jevis.commons.database.ObjectHandler;
import org.jevis.commons.dataprocessing.processor.workflow.PeriodRule;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

/**
 * The DataProcessor creates its clean data objects with the ObjectHandler constructor, which had no time zone: on a
 * server running in UTC the month was added in UTC (1 Dec local = 30 Nov 23:00 UTC, plus one month = 30 Dec) and the
 * last month of monthly rows was never calculated (2026-12-23).
 */
public class CleanDataObjectZoneTest {

    private static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");
    private DateTimeZone previousDefault;

    @Before
    public void serverInUtc() {
        previousDefault = DateTimeZone.getDefault();
        DateTimeZone.setDefault(DateTimeZone.UTC);
    }

    @After
    public void restore() {
        DateTimeZone.setDefault(previousDefault);
    }

    private static JEVisAttribute attribute(String value) throws JEVisException {
        JEVisAttribute a = mock(JEVisAttribute.class);
        when(a.hasSample()).thenReturn(value != null);
        if (value != null) {
            JEVisSample s = mock(JEVisSample.class);
            when(s.getValueAsString()).thenReturn(value);
            when(a.getLatestSample()).thenReturn(s);
        }
        return a;
    }

    private static CleanDataObject processorObject() throws Exception {
        JEVisDataSource ds = mock(JEVisDataSource.class);
        JEVisClass buildingClass = mock(JEVisClass.class);
        JEVisClass dataClass = mock(JEVisClass.class);
        when(ds.getJEVisClass("Building")).thenReturn(buildingClass);
        when(ds.getJEVisClass("Organization")).thenReturn(mock(JEVisClass.class));

        JEVisObject building = mock(JEVisObject.class);
        when(building.getJEVisClass()).thenReturn(buildingClass);
        when(building.getDataSource()).thenReturn(ds);
        JEVisAttribute none = attribute(null);
        when(building.getAttribute("Workday Beginning")).thenReturn(none);
        when(building.getAttribute("Workday End")).thenReturn(none);
        JEVisAttribute zone = attribute("Europe/Berlin");
        when(building.getAttribute("Timezone")).thenReturn(zone);

        JEVisObject raw = mock(JEVisObject.class);
        when(raw.getJEVisClass()).thenReturn(dataClass);
        when(raw.getParents()).thenReturn(Collections.singletonList(building));
        when(raw.getDataSource()).thenReturn(ds);

        JEVisObject clean = mock(JEVisObject.class);
        when(clean.getJEVisClass()).thenReturn(dataClass);
        when(clean.getParents()).thenReturn(Collections.singletonList(raw));
        when(clean.getDataSource()).thenReturn(ds);

        ObjectHandler handler = mock(ObjectHandler.class);
        when(handler.getFirstParent(clean)).thenReturn(raw);
        return new CleanDataObject(clean, handler);
    }

    @Test
    public void theProcessorConstructorTakesTheSiteZone() throws Exception {
        assertEquals(BERLIN, processorObject().getZone());
    }

    @Test
    public void theLastMonthIsAddedInLocalTime() throws Exception {
        CleanDataObject cdo = spy(processorObject());
        List<PeriodRule> monthly = Collections.singletonList(new PeriodRule(new DateTime(1990, 1, 1, 0, 0, DateTimeZone.UTC), Period.months(1)));
        doReturn(monthly).when(cdo).getCleanDataPeriodAlignment();
        /* the December value of a monthly row: 1 Dec 00:00 in Berlin */
        DateTime december = new DateTime(2026, 12, 1, 0, 0, BERLIN).withZone(DateTimeZone.UTC);
        List<JEVisSample> raw = Collections.singletonList(new VirtualSample(december, 1d));
        Field field = CleanDataObject.class.getDeclaredField("rawSamplesDown");
        field.setAccessible(true);
        field.set(cdo, raw);
        doReturn(raw).when(cdo).getRawSamplesDown();
        /* the interval of December must fit: the end is 1 Jan 00:00 local, not 31 Dec (30 Nov 23:00 UTC + 1 month) */
        assertEquals(new DateTime(2027, 1, 1, 0, 0, BERLIN).getMillis(), cdo.getMaxEndDate().getMillis());
    }
}
