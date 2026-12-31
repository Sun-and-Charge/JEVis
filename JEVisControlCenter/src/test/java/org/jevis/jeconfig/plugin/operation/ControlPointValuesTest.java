/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.operation;

import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.*;

public class ControlPointValuesTest {

    @Test
    public void checksLikeTheServer() throws Exception {
        ControlPoint p = ControlPointTest.number(16d, 24d, 0.5);
        assertNull(ControlPointValues.check(p, 21.5));
        assertNull(ControlPointValues.check(p, 16));
        assertNull(ControlPointValues.check(p, 24));
        assertEquals(ControlPointValues.BELOW_MIN, ControlPointValues.check(p, 15.5));
        assertEquals(ControlPointValues.ABOVE_MAX, ControlPointValues.check(p, 24.5));
        assertEquals(ControlPointValues.STEP, ControlPointValues.check(p, 21.3));
        assertEquals(ControlPointValues.NOT_A_NUMBER, ControlPointValues.check(p, Double.NaN));
        /* step counted from min */
        ControlPoint odd = ControlPointTest.number(0.25, null, 0.5);
        assertNull(ControlPointValues.check(odd, 0.75));
        assertEquals(ControlPointValues.STEP, ControlPointValues.check(odd, 1.0));
        /* no limits, step 0 = any */
        ControlPoint free = ControlPointTest.number(null, null, 0d);
        assertNull(ControlPointValues.check(free, -12345.678));
        /* floating point noise is no step error */
        ControlPoint tenth = ControlPointTest.number(0d, 10d, 0.1);
        assertNull(ControlPointValues.check(tenth, 0.1 + 0.2));
    }

    @Test
    public void snapsToStepAndLimits() throws Exception {
        ControlPoint p = ControlPointTest.number(16d, 24d, 0.5);
        assertEquals(21.5, ControlPointValues.snap(p, 21.37), 1e-9);
        assertEquals(21.0, ControlPointValues.snap(p, 21.2), 1e-9);
        assertEquals(16.0, ControlPointValues.snap(p, 3), 1e-9);
        assertEquals(24.0, ControlPointValues.snap(p, 99), 1e-9);
        /* max that is no step: the highest step below it */
        ControlPoint uneven = ControlPointTest.number(0d, 10.3, 1d);
        assertEquals(10.0, ControlPointValues.snap(uneven, 10.3), 1e-9);
        assertNull(ControlPointValues.check(uneven, ControlPointValues.snap(uneven, 11)));
        ControlPoint free = ControlPointTest.number(null, null, null);
        assertEquals(3.14159, ControlPointValues.snap(free, 3.14159), 0);
    }

    @Test
    public void commandValuesArePlain() throws Exception {
        ControlPoint p = ControlPointTest.number(null, null, null);
        assertEquals("21.5", ControlPointValues.commandValue(p, 21.50));
        assertEquals("20", ControlPointValues.commandValue(p, 20.0));
        assertEquals("0", ControlPointValues.commandValue(p, -0.0));
        assertEquals("1000000", ControlPointValues.commandValue(p, 1e6));
        assertEquals("0.0001", ControlPointValues.commandValue(p, 1e-4));
        ControlPoint b = ControlPoint.of(ControlPointTest.json("{'id':1,'valueType':'BOOLEAN'}"));
        assertEquals("true", ControlPointValues.commandValue(b, 1));
        assertEquals("false", ControlPointValues.commandValue(b, 0));
        assertEquals(1.0, ControlPointValues.snap(b, 0.7), 0);
        assertNull("booleans are always valid", ControlPointValues.check(b, 5));
    }

    @Test
    public void displaysWithUnitAndLabels() throws Exception {
        ControlPoint p = ControlPointTest.number(16d, 24d, 0.5);
        assertEquals("21,5 °C", ControlPointValues.display(p, "21.5", Locale.GERMAN));
        assertEquals("21.5 °C", ControlPointValues.display(p, "21.5", Locale.ENGLISH));
        assertEquals("1250 °C", ControlPointValues.display(p, "1250", Locale.GERMAN));
        assertEquals("–", ControlPointValues.display(p, null, Locale.GERMAN));
        assertEquals("abc", ControlPointValues.display(p, "abc", Locale.GERMAN));
        ControlPoint b = ControlPoint.of(ControlPointTest.json("{'id':1,'valueType':'BOOLEAN','labels':{'on':'Ein','off':'Aus'}}"));
        assertEquals("Ein", ControlPointValues.display(b, "true", Locale.GERMAN));
        assertEquals("Aus", ControlPointValues.display(b, "0", Locale.GERMAN));
        assertEquals("Ein", ControlPointValues.display(b, "1.0", Locale.GERMAN));
    }

    @Test
    public void parsesServerValues() {
        assertEquals(Boolean.TRUE, ControlPointValues.toBoolean("TRUE"));
        assertEquals(Boolean.FALSE, ControlPointValues.toBoolean("0.0"));
        assertNull(ControlPointValues.toBoolean("2"));
        assertNull(ControlPointValues.toBoolean(null));
        assertEquals(1.0, ControlPointValues.toNumber("true"), 0);
        assertEquals(-3.5, ControlPointValues.toNumber(" -3.5 "), 0);
        assertNull(ControlPointValues.toNumber("NaN"));
        assertNull(ControlPointValues.toNumber("x"));
    }
}
