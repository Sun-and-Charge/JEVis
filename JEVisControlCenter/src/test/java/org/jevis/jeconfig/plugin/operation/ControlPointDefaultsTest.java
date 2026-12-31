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

import static org.junit.Assert.*;

public class ControlPointDefaultsTest {

    @Test
    public void prefillsFromTheNode() {
        assertEquals(ControlPoint.BOOLEAN, ControlPointDefaults.valueType("Boolean"));
        assertEquals(ControlPoint.NUMBER, ControlPointDefaults.valueType("Double"));
        assertEquals(ControlPoint.NUMBER, ControlPointDefaults.valueType(null));
        assertEquals("UInt16", ControlPointDefaults.opcDataType("uint16"));
        assertEquals("Float", ControlPointDefaults.opcDataType("Float"));
        assertNull("auto", ControlPointDefaults.opcDataType("Int64"));
        assertNull(ControlPointDefaults.opcDataType(null));
        assertTrue(ControlPointDefaults.writable("Int64"));
        assertTrue(ControlPointDefaults.writable("Boolean"));
        assertFalse(ControlPointDefaults.writable("String"));
        assertEquals("Setpoint", ControlPointDefaults.name(" Setpoint ", "ns=2;s=Setpoint"));
        assertEquals("ns=2;s=Setpoint", ControlPointDefaults.name("", "ns=2;s=Setpoint"));
    }
}
