/**
 * Copyright (C) JEVis contributors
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
package org.jevis.commons.ws.sql;

import org.junit.Test;

import java.util.List;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** R11: plausibility of imported values. */
public class SamplePlausibilityTest {

    private static TreeMap<Long, Double> values(double... v) {
        TreeMap<Long, Double> map = new TreeMap<>();
        for (int i = 0; i < v.length; i++) map.put(1000L * (i + 1), v[i]);
        return map;
    }

    @Test
    public void counterFallingInTheFileAndAgainstTheStoredReading() {
        List<SamplePlausibility.Warning> warnings = SamplePlausibility.check(values(100, 110, 105, 120), 101.0, true, null, null, "de");
        assertEquals(2, warnings.size());
        assertEquals(1000L, warnings.get(0).timestamp);
        assertEquals(SamplePlausibility.CODE_COUNTER_FALLING, warnings.get(0).code);
        assertEquals("Zählerstand fällt: 100 < 101", warnings.get(0).text);
        assertEquals(3000L, warnings.get(1).timestamp);
        assertEquals("Counter reading falls: 105 < 110",
                SamplePlausibility.check(values(110, 105), null, true, null, null, "en").get(0).text);
    }

    @Test
    public void counterDifferenceOutsideTheLimits() {
        List<SamplePlausibility.Warning> warnings = SamplePlausibility.check(values(100, 150, 151), 90.0, true, 0.0, 20.0, "de");
        assertEquals(1, warnings.size());
        assertEquals(2000L, warnings.get(0).timestamp);
        assertEquals(SamplePlausibility.CODE_OUT_OF_LIMITS, warnings.get(0).code);
        assertEquals("außerhalb der Grenzwerte: Differenz 50 > 20", warnings.get(0).text);
    }

    @Test
    public void valuesOutsideTheLimits() {
        List<SamplePlausibility.Warning> warnings = SamplePlausibility.check(values(-1, 5, 12.25), null, false, 0.0, 10.0, "en");
        assertEquals(2, warnings.size());
        assertEquals("outside the limits: -1 < 0", warnings.get(0).text);
        assertEquals("outside the limits: 12.25 > 10", warnings.get(1).text);
        assertTrue(SamplePlausibility.check(values(-1, 50), null, false, null, null, "en").isEmpty());
    }
}
