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
package org.jevis.commons.dataprocessing.function;

import org.jevis.api.JEVisObject;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.json.JsonUnit;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * The aggregation covers the request [from, to): the value stamped at "to" itself belongs to the next period. Weeks
 * whose last bucket reached past "to" took it (+1 day value in the last week, 2026-12-15), days and months did not.
 */
public class AggregationRequestEndTest {

    private static final DateTimeZone Z = DateTimeZone.forID("Europe/Berlin");
    private DateTimeZone previous;

    @Before
    public void zone() {
        previous = DateTimeZone.getDefault();
        DateTimeZone.setDefault(Z);
    }

    @After
    public void restore() {
        DateTimeZone.setDefault(previous);
    }

    private static JsonAttribute kWh() {
        JsonUnit json = new JsonUnit();
        json.setLabel("kWh");
        json.setFormula("kWh");
        json.setPrefix("");
        JsonAttribute attribute = new JsonAttribute();
        attribute.setDisplayUnit(json);
        return attribute;
    }

    private static double total(AggregationPeriod period, DateTime from, DateTime to, List<JsonSample> samples) {
        WorkDays workDays = new WorkDays((JEVisObject) null);
        AggregationTools tools = new AggregationTools(Z, workDays, period);
        List<JsonSample> result = new AggregationProcessor(null, tools, workDays, period).getJsonResult(samples, kWh(), from, to);
        double sum = 0;
        for (JsonSample s : result) sum += Double.parseDouble(s.getValue());
        return sum;
    }

    @Test
    public void theValueAtTheEndOfTheRequestIsNotCounted() {
        /* daily values 1 kWh at 00:00 from Monday 02.11.2026 to Tuesday 01.12.2026 (the value at "to" included, as the
           sample query returns it) */
        DateTime from = new DateTime(2026, 11, 2, 0, 0, Z);
        DateTime to = new DateTime(2026, 12, 1, 0, 0, Z);
        List<JsonSample> samples = new ArrayList<>();
        for (DateTime t = from; !t.isAfter(to); t = t.plusDays(1)) {
            JsonSample s = new JsonSample();
            s.setTs(t.toString());
            s.setValue("1");
            samples.add(s);
        }
        for (AggregationPeriod period : new AggregationPeriod[]{AggregationPeriod.DAILY, AggregationPeriod.WEEKLY, AggregationPeriod.MONTHLY}) {
            assertEquals(period.toString(), 29, total(period, from, to, samples), 1e-9);
        }
    }
}
