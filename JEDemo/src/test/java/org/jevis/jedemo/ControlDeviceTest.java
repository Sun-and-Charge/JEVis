/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** The demo control device of tender point 14: checks, topics, delayed retained state, initial states. */
public class ControlDeviceTest {

    private static final String HEAT_SET = "demo/musterwerk/steuerung/heizung-verwaltung-sollwert/set";
    private static final String HEAT_STATE = "demo/musterwerk/steuerung/heizung-verwaltung-sollwert/state";
    private static final String AIR_SET = "demo/musterwerk/steuerung/lueftung-halle-freigabe/set";
    private static final String AIR_STATE = "demo/musterwerk/steuerung/lueftung-halle-freigabe/state";

    /** published messages "topic=payload retain" and the delays asked for */
    private final List<String> out = new ArrayList<>();
    private final List<Long> delays = new ArrayList<>();
    private final List<Runnable> pending = new ArrayList<>();

    private ControlDevice device() {
        return new ControlDevice((topic, payload, retain) -> out.add(topic + "=" + payload + (retain ? " retain" : "")),
                (ms, task) -> {
                    delays.add(ms);
                    pending.add(task);
                }, ControlDevice.DELAY_MS);
    }

    private void runPending() {
        List<Runnable> tasks = new ArrayList<>(pending);
        pending.clear();
        tasks.forEach(Runnable::run);
    }

    @Test
    public void numberLimitsAndStep() {
        ControlDevice.Point p = ControlDevice.HEATING;
        assertEquals("21.0", ControlDevice.check(p, "21").value);
        assertEquals("21.5", ControlDevice.check(p, "21.50").value);
        assertEquals("16.0", ControlDevice.check(p, "16").value);
        assertEquals("24.0", ControlDevice.check(p, " 24.0 ").value);
        assertEquals("22.5", ControlDevice.check(p, "{\"value\": 22.5}").value);
        assertTrue(ControlDevice.check(p, "15.5").problem.contains("minimum"));
        assertTrue(ControlDevice.check(p, "24.5").problem.contains("maximum"));
        assertTrue(ControlDevice.check(p, "21.25").problem.contains("step"));
        assertTrue(ControlDevice.check(p, "21,5").problem.contains("number"));
        assertTrue(ControlDevice.check(p, "abc").problem.contains("number"));
        assertFalse(ControlDevice.check(p, "").accepted());
        assertFalse(ControlDevice.check(p, null).accepted());
        assertFalse(ControlDevice.check(p, "{kaputt").accepted());
    }

    @Test
    public void booleanValues() {
        ControlDevice.Point p = ControlDevice.VENTILATION;
        assertEquals("true", ControlDevice.check(p, "true").value);
        assertEquals("true", ControlDevice.check(p, "TRUE").value);
        assertEquals("true", ControlDevice.check(p, "1").value);
        assertEquals("false", ControlDevice.check(p, "false").value);
        assertEquals("false", ControlDevice.check(p, "0").value);
        assertEquals("false", ControlDevice.check(p, "{\"value\": false}").value);
        assertFalse(ControlDevice.check(p, "2").accepted());
        assertFalse(ControlDevice.check(p, "ein").accepted());
    }

    @Test
    public void topics() {
        assertEquals("heizung-verwaltung-sollwert", ControlDevice.nameOf(HEAT_SET, ControlDevice.SET));
        assertEquals("lueftung-halle-freigabe", ControlDevice.nameOf(AIR_STATE, ControlDevice.STATE));
        assertNull(ControlDevice.nameOf(HEAT_SET, ControlDevice.STATE));
        assertNull(ControlDevice.nameOf("demo/musterwerk/steuerung//set", ControlDevice.SET));
        assertNull(ControlDevice.nameOf("demo/musterwerk/steuerung/a/b/set", ControlDevice.SET));
        assertNull(ControlDevice.nameOf("demo/andere/steuerung/x/set", ControlDevice.SET));
        assertNull(ControlDevice.nameOf("demo/musterwerk/steuerung/set", ControlDevice.SET));
        assertNull(ControlDevice.nameOf(null, ControlDevice.SET));
        assertEquals(HEAT_SET, ControlDevice.HEATING.setTopic());
        assertEquals(AIR_STATE, ControlDevice.VENTILATION.stateTopic());
        assertEquals("demo/musterwerk/steuerung/+/set", ControlDevice.SET_FILTER);
        assertNotNull(ControlDevice.point("heizung-verwaltung-sollwert"));
        assertNull(ControlDevice.point("unbekannt"));
    }

    @Test
    public void acceptedValueIsPublishedRetainedAfterTheDelay() {
        ControlDevice d = device();
        d.onMessage(HEAT_STATE, "21.0");
        d.onMessage(HEAT_SET, "22.5");
        assertTrue("not before the delay", out.isEmpty());
        assertEquals(Long.valueOf(1000), delays.get(0));
        runPending();
        assertEquals(1, out.size());
        assertEquals(HEAT_STATE + "=22.5 retain", out.get(0));
        assertEquals("22.5", d.state("heizung-verwaltung-sollwert"));

        d.onMessage(AIR_SET, "0");
        runPending();
        assertEquals(AIR_STATE + "=false retain", out.get(1));
    }

    @Test
    public void invalidValueKeepsTheState() {
        ControlDevice d = device();
        d.onMessage(HEAT_STATE, "21.0");
        d.onMessage(HEAT_SET, "30");
        d.onMessage(HEAT_SET, "21.3");
        d.onMessage(AIR_SET, "vielleicht");
        d.onMessage("demo/musterwerk/steuerung/unbekannt/set", "1");
        runPending();
        assertTrue(out.isEmpty());
        assertTrue(pending.isEmpty());
        assertEquals("21.0", d.state("heizung-verwaltung-sollwert"));
    }

    @Test
    public void initialStatesOnlyWhereNoRetainedStateExists() {
        ControlDevice d = device();
        d.onMessage(AIR_STATE, "false");
        assertEquals(1, d.publishInitialStates());
        assertEquals(1, out.size());
        assertEquals(HEAT_STATE + "=21.0 retain", out.get(0));
        assertEquals("false", d.state("lueftung-halle-freigabe"));
        /* a reconnect publishes nothing: the states are known now */
        assertEquals(0, d.publishInitialStates());
        assertEquals(1, out.size());

        out.clear();
        ControlDevice fresh = device();
        assertEquals(2, fresh.publishInitialStates());
        assertTrue(out.contains(HEAT_STATE + "=21.0 retain"));
        assertTrue(out.contains(AIR_STATE + "=true retain"));
    }

    @Test
    public void switchAndClientIdFromMqttPublications() {
        List<String> problems = new ArrayList<>();
        MqttPlan.Config on = MqttPlan.parse("{\"host\":\"127.0.0.1\",\"port\":1883,\"clientId\":\"jedemo-live\",\"controlDevice\":true}", problems);
        assertTrue(ControlDeviceRunner.enabled(on));
        assertEquals("jedemo-live-steuerung", ControlDeviceRunner.clientId(on));
        MqttPlan.Config off = MqttPlan.parse("{\"host\":\"127.0.0.1\",\"publications\":[]}", problems);
        assertFalse(ControlDeviceRunner.enabled(off));
        assertEquals("jedemo-steuerung", ControlDeviceRunner.clientId(off));
        assertFalse(ControlDeviceRunner.enabled(MqttPlan.parse("{\"controlDevice\":true}", problems)));
        assertFalse(ControlDeviceRunner.enabled(null));
        assertNotEquals(ControlDeviceRunner.fingerprint(on, "a"), ControlDeviceRunner.fingerprint(on, "b"));
        assertTrue(problems.isEmpty());
    }
}
