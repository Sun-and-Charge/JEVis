/**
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
package org.jevis.commons.dataprocessing.processor;

import org.jevis.api.JEVisSample;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;

/**
 * Raw values that come from the web service carry the zone of the server (e.g. +01:00), the clean intervals are in
 * UTC. Day values into day values (equal periods) were matched with {@code DateTime.equals}, which also compares the
 * zone: no raw value was assigned and every clean day was 0 (regression model rows, 2026-12-15).
 */
public class CleanZoneOfRawValuesTest {

    @Test
    public void dailyValuesInAnotherZoneAreAssigned() throws Exception {
        DateTimeZone server = DateTimeZone.forID("Europe/Berlin");
        for (boolean quantity : new boolean[]{true, false}) {
            List<JEVisSample> raw = new ArrayList<>();
            for (int i = 0; i < 20; i++) raw.add(new VirtualSample(new DateTime(2026, 3, 1, 0, 0, server).plusDays(i), 300.0 + i));
            TreeMap<DateTime, Double> clean = new CleanPipelineHarness(raw, Period.days(1), Period.days(1), false, quantity, 50000).run();
            assertEquals(20, clean.size());
            int i = 0;
            for (Double v : clean.values()) assertEquals("day " + i + (quantity ? " quantity" : " mean"), 300.0 + i++, v, 1e-9);
        }
    }
}
