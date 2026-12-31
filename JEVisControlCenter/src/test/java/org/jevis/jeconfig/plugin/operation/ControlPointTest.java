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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.*;

public class ControlPointTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    static JsonNode json(String text) throws Exception {
        return MAPPER.readTree(text.replace('\'', '"'));
    }

    static ControlPoint number(Double min, Double max, Double step) throws Exception {
        String body = "{'id':9001,'name':'Heizung','path':'Musterwerk / Steuerungen','valueType':'NUMBER','unit':'°C'"
                + ",'min':" + min + ",'max':" + max + ",'step':" + step + ",'enabled':true,'confirm':true,'canOperate':true}";
        return ControlPoint.of(json(body));
    }

    @Test
    public void readsTheListOfTheServer() throws Exception {
        JsonNode list = json("{'site':null,'available':true,'points':["
                + "{'id':9001,'name':'Heizung Verwaltung – Sollwert','path':'Musterwerk / Steuerungen','site':12,'valueType':'NUMBER',"
                + "'unit':'°C','min':16.0,'max':24.0,'step':0.5,'labels':{'on':'Ein','off':'Aus'},'enabled':true,'confirm':true,"
                + "'canOperate':true,'canEdit':false,'connection':8800,'notifier':null,'unavailable':null,"
                + "'setpoint':{'value':'21.5','ts':'2026-12-31T10:00:00+01:00'},'actual':null,'actualHidden':true,"
                + "'openCommand':{'id':77,'status':'PENDING'},'last':null},"
                + "{'id':9002,'name':'Lüftung Halle – Freigabe','valueType':'BOOLEAN','labels':{'on':'An','off':'Zu'},"
                + "'enabled':false,'confirm':false,'canOperate':false,'unavailable':'DISABLED','setpoint':{'value':'1'}}]}");
        ControlPoint heating = ControlPoint.find(list, 9001);
        assertNotNull(heating);
        assertEquals("Heizung Verwaltung – Sollwert", heating.name);
        assertFalse(heating.isBoolean());
        assertEquals(16.0, heating.min, 0);
        assertEquals(24.0, heating.max, 0);
        assertEquals(0.5, heating.step, 0);
        assertEquals("°C", heating.unit);
        assertTrue(heating.confirm);
        assertTrue(heating.canOperate);
        assertNull(heating.unavailable);
        assertEquals("21.5", heating.setpoint);
        assertEquals(21.5, heating.setpointNumber(), 0);
        assertNull(heating.actual);
        assertEquals(Long.valueOf(77), heating.openCommand);
        assertEquals("Musterwerk / Steuerungen / Heizung Verwaltung – Sollwert", heating.label());

        ControlPoint fan = ControlPoint.find(list, 9002);
        assertTrue(fan.isBoolean());
        assertEquals("An", fan.labelOn);
        assertEquals("Zu", fan.labelOff);
        assertFalse(fan.enabled);
        assertFalse(fan.canOperate);
        assertEquals("DISABLED", fan.unavailable);
        assertNull(fan.min);
        assertNull(fan.openCommand);
        assertEquals(1.0, fan.setpointNumber(), 0);
        assertEquals("An", ControlPointValues.display(fan, fan.setpoint, Locale.GERMAN));

        assertNull("not readable", ControlPoint.find(list, 1));
        assertNull(ControlPoint.find(null, 9001));
    }

    @Test
    public void defaultsForMissingFields() throws Exception {
        ControlPoint p = ControlPoint.of(json("{'id':5}"));
        assertEquals(ControlPoint.NUMBER, p.valueType);
        assertEquals("Ein", p.labelOn);
        assertEquals("Aus", p.labelOff);
        assertTrue("confirm is on unless the server says otherwise", p.confirm);
        assertFalse("operating needs the server's yes", p.canOperate);
        assertNull(p.setpoint);
        assertEquals("#5", p.label());
        assertNull(ControlPoint.of(json("{'name':'x'}")));
    }
}
