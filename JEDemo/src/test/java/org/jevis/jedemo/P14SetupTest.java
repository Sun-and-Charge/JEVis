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

import org.jevis.jedemo.P14Setup.Node;
import org.jevis.jedemo.P14Setup.Plan;
import org.jevis.jedemo.P14Setup.Step;
import org.jevis.jedemo.P14Setup.StepRef;
import org.junit.Test;

import static org.junit.Assert.*;

/** Plan of the tender point 14 demo setup on a small copy of the demo tree. */
public class P14SetupTest {

    private long next = 1000;
    private Node broker;
    private Node rows;
    private Node site;

    private Node node(Node parent, String name, String cls) {
        return parent.add(new Node(next++, name, cls));
    }

    /** organisation with Musterwerk and the point 13 demo source with one channel into a row with clean data */
    private Node demo() {
        Node org = new Node(1, "Sun and Charge Demo", "Organization");
        Node sites = node(org, "Standorte", "Organization Directory");
        site = node(sites, "Musterwerk", "Building");
        Node data = node(site, "Daten", "Data Directory");
        rows = node(data, "MQTT", "Data Directory");
        Node power = node(rows, "Wallbox Leistung (MQTT)", "Data");
        node(power, "Bereinigte Daten", "Clean Data");
        Node sources = node(org, "Datenquellen", "Data Source Directory");
        broker = node(sources, "Demo-Broker", "MQTT Broker");
        Node channels = node(broker, "Kanäle", "MQTT Channel Directory");
        node(channels, "Wallbox Leistung", "MQTT Channel").set("Topic", "demo/musterwerk/wallbox/leistung").set("Target ID", power.id + ":Value");
        return org;
    }

    @Test
    public void firstRunCreatesDirectoryPointsChannelsAndRows() {
        Node org = demo();
        Plan plan = P14Setup.plan(org, null);
        plan.lines.forEach(System.out::println);
        assertEquals(0, plan.problems);
        /* directory + 2 × (row, clean data, channel, point, Sollwert) */
        assertEquals(11, plan.steps.size());
        Step dir = plan.steps.get(0);
        assertEquals("Control Point Directory", dir.cls);
        assertEquals("Steuerungen", dir.name);
        assertEquals(Long.valueOf(site.id), dir.parentId);

        Step row = plan.steps.get(1);
        assertEquals("Data", row.cls);
        assertEquals("Heizung Verwaltung – Sollwert (Rückmeldung)", row.name);
        assertEquals("rows next to the demo channel's row", Long.valueOf(rows.id), row.parentId);
        assertEquals("PT0S", row.values.get("Period"));
        /* the heating read-back row gets the point's unit, the boolean one none */
        assertEquals(1, plan.units.size());
        assertEquals(Integer.valueOf(1), plan.units.get(0).step);
        assertNull(plan.units.get(0).objectId);
        assertEquals("°C", plan.units.get(0).unit);
        Step clean = plan.steps.get(2);
        assertEquals("Clean Data", clean.cls);
        assertEquals("Bereinigte Daten", clean.name);
        assertEquals(Integer.valueOf(1), clean.parentStep);

        Step channel = plan.steps.get(3);
        assertEquals("MQTT Channel", channel.cls);
        assertEquals("channel next to the demo channel", Long.valueOf(broker.children.get(0).id), channel.parentId);
        assertEquals("demo/musterwerk/steuerung/heizung-verwaltung-sollwert/state", channel.values.get("Topic"));
        assertEquals("PLAIN", channel.values.get("Format"));
        StepRef target = (StepRef) channel.values.get("Target ID");
        assertEquals(1, target.step);
        assertEquals(":Value", target.suffix);

        Step point = plan.steps.get(4);
        assertEquals("Control Point", point.cls);
        assertEquals("Heizung Verwaltung – Sollwert", point.name);
        assertEquals(Integer.valueOf(0), point.parentStep);
        assertEquals("NUMBER", point.values.get("Value Type"));
        assertEquals("16", point.values.get("Minimum"));
        assertEquals("24", point.values.get("Maximum"));
        assertEquals("0.5", point.values.get("Step"));
        assertEquals("°C", point.values.get("Unit"));
        assertEquals("demo/musterwerk/steuerung/heizung-verwaltung-sollwert/set", point.values.get("Address"));
        assertEquals("demo/musterwerk/steuerung/heizung-verwaltung-sollwert/state", point.values.get("Read Back Topic"));
        assertEquals("{value}", point.values.get("Payload"));
        assertEquals(String.valueOf(broker.id), point.values.get("Connection"));
        assertEquals("30", point.values.get("Timeout"));
        assertEquals("true", point.values.get("Confirm"));
        assertEquals("true", point.values.get("Enabled"));
        assertFalse("JENotifier empty = default instance", point.values.containsKey("JENotifier"));
        assertEquals(1, ((StepRef) point.values.get("Read Back Row")).step);
        Step setpoint = plan.steps.get(5);
        assertEquals("Sollwert", setpoint.name);
        assertEquals(Integer.valueOf(4), setpoint.parentStep);

        Step air = plan.steps.get(9);
        assertEquals("Lüftung Halle – Freigabe", air.name);
        assertEquals("BOOLEAN", air.values.get("Value Type"));
        assertEquals("Ein", air.values.get("Label On"));
        assertEquals("Aus", air.values.get("Label Off"));
        assertEquals("false", air.values.get("Boolean As Number"));
        assertEquals("demo/musterwerk/steuerung/lueftung-halle-freigabe/set", air.values.get("Address"));
        assertEquals("true=1;false=0", plan.steps.get(8).values.get("Text Mapping"));

        /* only the rights hint, nothing changed there */
        assertEquals(1, plan.manual.size());
        assertTrue(plan.manual.get(0).contains("demo-verwalter") && plan.manual.get(0).contains("Bedienen")
                && plan.manual.get(0).contains("Freigaben"));
    }

    @Test
    public void secondRunCreatesNothing() {
        Node org = demo();
        Node dir = node(site, "Steuerungen", "Control Point Directory");
        Node channels = broker.children.get(0);
        for (P14Setup.Demo d : P14Setup.POINTS) {
            Node row = node(rows, d.rowName, "Data").unit(d.rowUnit);
            node(row, "Bereinigte Daten", "Clean Data");
            node(channels, d.rowName, "MQTT Channel").set("Topic", d.device.stateTopic()).set("Target ID", row.id + ":Value");
            Node point = node(dir, d.name, "Control Point");
            node(point, "Sollwert", "Data");
        }
        Plan plan = P14Setup.plan(org, null);
        plan.lines.forEach(System.out::println);
        assertEquals(0, plan.problems);
        assertEquals(0, plan.steps.size());
        assertEquals(0, plan.units.size());
        assertEquals(8, plan.lines.stream().filter(l -> l.startsWith("SKIP")).count());
    }

    @Test
    public void existingReadBackRowWithoutUnitGetsTheUnitOnlyOnce() {
        Node org = demo();
        Node heating = node(rows, P14Setup.POINTS.get(0).rowName, "Data");
        node(heating, "Bereinigte Daten", "Clean Data");
        Plan plan = P14Setup.plan(org, null);
        assertEquals(0, plan.problems);
        assertEquals(1, plan.units.size());
        assertEquals(Long.valueOf(heating.id), plan.units.get(0).objectId);
        assertEquals("°C", plan.units.get(0).unit);
        assertTrue(plan.lines.stream().anyMatch(l -> l.startsWith("UNIT") && l.contains("°C")));

        heating.unit("one");
        assertEquals("unit-less label counts as none", 1, P14Setup.plan(org, null).units.size());
        heating.unit("°C");
        assertEquals(0, P14Setup.plan(org, null).units.size());
        heating.unit("K");
        Plan other = P14Setup.plan(org, null);
        assertEquals(0, other.units.size());
        assertTrue(other.lines.stream().anyMatch(l -> l.startsWith("WARN") && l.contains("unit K")));
    }

    @Test
    public void existingDirectoryWithAnotherNameIsUsed() {
        Node org = demo();
        Node dir = node(site, "Control Points", "Control Point Directory");
        Plan plan = P14Setup.plan(org, null);
        assertEquals(0, plan.problems);
        assertEquals(10, plan.steps.size());
        assertEquals(Long.valueOf(dir.id), plan.steps.get(3).parentId);
    }

    @Test
    public void missingSiteBrokerOrSeveralBrokersAreProblems() {
        Node org = new Node(1, "Sun and Charge Demo", "Organization");
        assertEquals(1, P14Setup.plan(org, null).problems);

        Node withSite = new Node(1, "Sun and Charge Demo", "Organization");
        node(withSite, "Musterwerk", "Building");
        Plan noBroker = P14Setup.plan(withSite, null);
        assertEquals(1, noBroker.problems);
        assertTrue(noBroker.lines.get(1).contains("no MQTT Broker"));

        Node two = demo();
        Node second = node(two, "Zweiter Broker", "MQTT Broker");
        Plan several = P14Setup.plan(two, null);
        assertEquals(1, several.problems);
        assertTrue(several.lines.get(1).contains("-o p14Broker"));
        assertTrue(several.steps.isEmpty());

        /* chosen broker without channels: channels below it, rows in the site's data folder */
        Plan chosen = P14Setup.plan(two, second.id);
        assertEquals(0, chosen.problems);
        assertEquals(Long.valueOf(second.id), chosen.steps.get(2).parentId);
        assertEquals(Long.valueOf(rows.parent.id), chosen.steps.get(1).parentId);
        assertEquals(9, chosen.steps.size());

        assertEquals(1, P14Setup.plan(two, 999L).problems);
    }

    @Test
    public void channelWithAnotherTargetIsOnlyReported() {
        Node org = demo();
        Node row = node(rows, P14Setup.POINTS.get(0).rowName, "Data");
        node(row, "Bereinigte Daten", "Clean Data");
        node(broker.children.get(0), "Alt", "MQTT Channel").set("Topic", ControlDevice.HEATING.stateTopic()).set("Target ID", "4711:Value");
        Plan plan = P14Setup.plan(org, null);
        assertEquals(0, plan.problems);
        assertTrue(plan.lines.stream().anyMatch(l -> l.startsWith("WARN") && l.contains("4711")));
        /* heating: no row, no channel; the control point still points to the existing row */
        Step heating = plan.steps.stream().filter(s -> s.name.equals("Heizung Verwaltung – Sollwert")).findFirst().get();
        assertEquals(String.valueOf(row.id), heating.values.get("Read Back Row"));
    }

    @Test
    public void targetIds() {
        assertEquals(Long.valueOf(12), P14Setup.targetId("12:Value"));
        assertEquals(Long.valueOf(12), P14Setup.targetId(" 12 "));
        assertNull(P14Setup.targetId(""));
        assertNull(P14Setup.targetId("x:Value"));
        assertNull(P14Setup.targetId(null));
    }
}
