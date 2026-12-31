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
package org.jevis.jedemo.costs;

import org.jevis.jedemo.P14Setup;
import org.joda.time.DateTime;
import org.junit.Test;

import static org.junit.Assert.*;

/** The tender point 14 demo setup against the in-memory tree: dry run, apply, second run. */
public class P14SetupRunTest {

    private static final DateTime T = new DateTime(2026, 12, 1, 0, 0);

    private FakeTree tree;
    private FakeTree.Node org;
    private FakeTree.Node site;
    private FakeTree.Node rows;
    private FakeTree.Node channels;
    private FakeTree.Node broker;
    private FakeTree.Node service;

    private void demo(String orgName) {
        tree = new FakeTree();
        org = tree.add(1, orgName, "Organization", null);
        site = tree.add(10, "Musterwerk", "Building", org);
        FakeTree.Node data = tree.add(11, "Daten", "Data Directory", site);
        rows = tree.add(12, "MQTT", "Data Directory", data);
        FakeTree.Node power = tree.add(13, "Wallbox Leistung (MQTT)", "Data", rows);
        tree.add(14, "Bereinigte Daten", "Clean Data", power);
        broker = tree.add(20, "Demo-Broker", "MQTT Broker", org);
        channels = tree.add(21, "Kanäle", "MQTT Channel Directory", broker);
        tree.add(22, "Wallbox Leistung", "MQTT Channel", channels)
                .set("Topic", T, "demo/musterwerk/wallbox/leistung").set("Target ID", T, "13:Value");
        service = tree.add(30, "JEDemo", "JEDemo", null)
                .set("MQTT Publications", T, "{\"host\":\"127.0.0.1\",\"port\":1883,\"controlDevice\":true,\"publications\":[]}");
    }

    private P14Setup run(boolean apply) throws Exception {
        P14Setup setup = new P14Setup(tree.ds, apply);
        setup.run(1, service.proxy);
        setup.getReport().forEach(System.out::println);
        return setup;
    }

    @Test
    public void dryRunWritesNothingApplyCreatesSecondRunNothing() throws Exception {
        demo("Sun and Charge Demo");
        P14Setup dry = run(false);
        assertEquals(0, dry.getProblems());
        assertEquals(0, tree.writeCount());
        assertEquals(11, dry.getReport().stream().filter(l -> l.startsWith("CREATE")).count());
        assertTrue(dry.getReport().stream().anyMatch(l -> l.startsWith("SKIP") && l.contains("control demo device is switched on")));
        assertEquals(1, dry.getManualSteps().size());

        P14Setup apply = run(true);
        assertEquals(0, apply.getProblems());
        assertEquals(11, tree.writes.stream().filter(w -> w.startsWith("create")).count());

        FakeTree.Node dir = tree.child(site, "Steuerungen");
        assertEquals("Control Point Directory", dir.jevisClass);
        FakeTree.Node heating = tree.child(dir, "Heizung Verwaltung – Sollwert");
        FakeTree.Node row = tree.child(rows, "Heizung Verwaltung – Sollwert (Rückmeldung)");
        assertNotNull(tree.child(row, "Bereinigte Daten"));
        assertEquals("PT0S", row.latest("Period"));
        assertTrue(tree.writes.contains("unit " + row.id + " Value °C"));
        long airRow = tree.child(rows, "Lüftung Halle – Freigabe (Rückmeldung)").id;
        assertTrue(tree.writes.stream().noneMatch(w -> w.startsWith("unit " + airRow + " ")));
        assertEquals(String.valueOf(row.id), heating.latest("Read Back Row"));
        assertEquals("20", heating.latest("Connection"));
        assertEquals("0.5", heating.latest("Step"));
        assertNull(heating.latest("JENotifier"));
        assertNotNull(tree.child(heating, "Sollwert"));
        FakeTree.Node channel = tree.child(channels, "Heizung Verwaltung – Sollwert (Rückmeldung)");
        assertEquals("MQTT Channel", channel.jevisClass);
        assertEquals(row.id + ":Value", channel.latest("Target ID"));
        assertEquals("demo/musterwerk/steuerung/heizung-verwaltung-sollwert/state", channel.latest("Topic"));
        FakeTree.Node air = tree.child(dir, "Lüftung Halle – Freigabe");
        assertEquals("BOOLEAN", air.latest("Value Type"));
        assertEquals("true=1;false=0", tree.child(channels, "Lüftung Halle – Freigabe (Rückmeldung)").latest("Text Mapping"));

        int writes = tree.writeCount();
        P14Setup again = run(true);
        assertEquals(0, again.getProblems());
        assertEquals("second run writes nothing", writes, tree.writeCount());
        assertEquals(0, again.getReport().stream().filter(l -> l.startsWith("CREATE")).count());
    }

    @Test
    public void refusedOutsideADemoOrganisation() throws Exception {
        demo("Kunde GmbH");
        P14Setup setup = run(true);
        assertEquals(1, setup.getProblems());
        assertEquals(0, tree.writeCount());
    }

    @Test
    public void deviceSwitchOffIsAManualStep() throws Exception {
        demo("Sun and Charge Demo");
        service.set("MQTT Publications", T.plusDays(1), "{\"host\":\"127.0.0.1\",\"publications\":[]}");
        P14Setup setup = run(false);
        assertEquals(2, setup.getManualSteps().size());
        assertTrue(setup.getManualSteps().stream().anyMatch(s -> s.contains("controlDevice")));
    }
}
