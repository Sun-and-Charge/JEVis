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
package org.jevis.commons.dataprocessing.function;

import org.jevis.api.JEVisObject;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.json.JsonUnit;
import org.joda.time.DateTime;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * R12: the note of an aggregated value keeps the marks of its parts as {@code est(p,kinds)}; an empty period of a
 * sum is 0, of a mean value it stays empty.
 */
public class AggregationProcessorMarksTest {

    private static final DateTime DAY = new DateTime(2026, 3, 2, 0, 0);

    private static AggregationProcessor daily() {
        WorkDays workDays = new WorkDays((JEVisObject) null);
        AggregationTools tools = new AggregationTools(workDays.getDateTimeZone(), workDays, AggregationPeriod.DAILY);
        return new AggregationProcessor(null, tools, workDays, AggregationPeriod.DAILY);
    }

    private static JsonAttribute attribute(String unit) {
        JsonUnit json = new JsonUnit();
        json.setLabel(unit);
        json.setFormula(unit);
        json.setPrefix("");
        JsonAttribute attribute = new JsonAttribute();
        attribute.setDisplayUnit(json);
        return attribute;
    }

    private static JsonSample sample(DateTime ts, double value, String note) {
        JsonSample sample = new JsonSample();
        sample.setTs(ts.toString());
        sample.setValue(Double.toString(value));
        sample.setNote(note);
        return sample;
    }

    /** four 6 hour values of one day, the first two split, the last a filled gap */
    private static List<JsonSample> day() {
        List<JsonSample> samples = new ArrayList<>();
        samples.add(sample(DAY, 10, "split(50)"));
        samples.add(sample(DAY.plusHours(6), 10, "split(100,w)"));
        samples.add(sample(DAY.plusHours(12), 10, null));
        samples.add(sample(DAY.plusHours(18), 10, "gap(Interpolation)"));
        return samples;
    }

    @Test
    public void sumKeepsTheMarks() {
        List<JsonSample> result = daily().getJsonResult(day(), attribute("kWh"), DAY, DAY.plusDays(1));
        assertEquals(1, result.size());
        assertEquals(40d, Double.parseDouble(result.get(0).getValue()), 1e-9);
        String note = result.get(0).getNote();
        assertTrue(note, note.startsWith("Aggregation("));
        /* (10*0.5 + 10*1 + 0 + 10*1) / 40 = 62.5 % -> 63 */
        assertTrue(note, note.endsWith(",est(63,split,gap)"));
        ValueMarks marks = ValueMarks.of(note);
        assertEquals(0.63, marks.getEstimatedShare(), 1e-9);
        assertTrue(marks.getKinds().contains(ValueMarks.KIND_SPLIT));
        assertTrue(marks.getKinds().contains(ValueMarks.KIND_GAP));
    }

    @Test
    public void unmarkedValuesGetNoEstToken() {
        List<JsonSample> samples = new ArrayList<>();
        samples.add(sample(DAY, 5, null));
        samples.add(sample(DAY.plusHours(12), 5, ""));
        List<JsonSample> result = daily().getJsonResult(samples, attribute("kWh"), DAY, DAY.plusDays(1));
        assertEquals(1, result.size());
        assertFalse(result.get(0).getNote(), result.get(0).getNote().contains("est("));
        assertTrue(ValueMarks.of(result.get(0).getNote()).isEmpty());
    }

    @Test
    public void emptyPeriodOfASumIsZero() {
        List<JsonSample> result = daily().getJsonResult(day(), attribute("kWh"), DAY, DAY.plusDays(2));
        assertEquals(2, result.size());
        assertEquals(0d, Double.parseDouble(result.get(1).getValue()), 0);
        assertTrue(ValueMarks.of(result.get(1).getNote()).isEmpty());
    }

    @Test
    public void emptyPeriodOfAMeanStaysEmpty() {
        List<JsonSample> result = daily().getJsonResult(day(), attribute("kW"), DAY, DAY.plusDays(2));
        assertEquals(1, result.size());
        assertEquals(10d, Double.parseDouble(result.get(0).getValue()), 1e-9);
        assertTrue(result.get(0).getNote(), result.get(0).getNote().endsWith(",est(63,split,gap)"));
    }
}
