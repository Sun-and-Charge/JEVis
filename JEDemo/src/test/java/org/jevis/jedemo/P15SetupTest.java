/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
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

import org.jevis.jedemo.P15Setup.Node;
import org.jevis.jedemo.P15Setup.Plan;
import org.jevis.jedemo.P15Setup.Step;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

/** Plan of the tender point 15 demo setup on a small copy of the demo tree. */
public class P15SetupTest {

    private static final Set<String> EQUIPMENT = new HashSet<>(Arrays.asList("Building Equipment", "Compressor", "Heat Generation"));
    private long next = 1000;

    private Node node(Node parent, String name, String cls) {
        return parent.add(new Node(next++, name, cls, null));
    }

    /** organisation with Musterwerk (rows, plants) and Außenlager Süd (district heating) */
    private Node demo() {
        Node org = new Node(1, "Sun and Charge Demo", "Organization", null);
        Node sites = node(org, "Standorte", "Organization Directory");
        Node site = node(sites, "Musterwerk", "Building");
        Node data = node(site, "Daten", "Data Directory");
        for (String row : new String[]{"Strom - Gesamt", "Strom - Verwaltung - Administration", "Strom - Verwaltung - Sales & Marketing",
                "Gas - Verwaltung", "Strom - Produktion - Fertigung", "Strom - Produktion - Verpackung", "Strom - Produktion - QS-Labor",
                "Strom - Produktion - Logistik", "Gas - Hauptzähler (Energie)"}) {
            Node r = node(data, row, "Data");
            node(r, "Bereinigte Daten", "Clean Data");
        }
        Node plants = node(site, "Anlagen", "Equipment Directory");
        node(plants, "Heizkessel 1", "Heat Generation");
        node(plants, "Kompressor 1", "Compressor");
        Node south = node(sites, "Außenlager Süd", "Building");
        node(node(south, "Wärme", "Data Directory"), "Fernwärme - Außenlager Süd", "Data");
        return org;
    }

    @Test
    public void firstRunCreatesFoldersCostCentresViewsAndLinks() {
        Plan plan = P15Setup.plan(demo(), EQUIPMENT);
        plan.lines.forEach(System.out::println);
        assertEquals(0, plan.problems);
        long objects = plan.steps.stream().filter(s -> "OBJECT".equals(s.kind)).count();
        long links = plan.steps.stream().filter(s -> "LINK".equals(s.kind)).count();
        /* Kostenstellen + 3 cost centres + Sichten + 3 views */
        assertEquals(8, objects);
        /* 3 + 3 + 1 cost centre rows, 3 main meters, 2 plants */
        assertEquals(12, links);
        /* no area groups visible: ownership via "Freigaben" (2) + the five accounts */
        assertEquals(7, plan.manual.size());
        assertTrue(plan.manual.get(0).contains("Kostenstellen") && plan.manual.get(0).contains("Finanzen"));
        assertTrue(plan.manual.get(1).contains("Sichten") && plan.manual.get(1).contains("Auswertungen"));
        assertTrue(plan.manual.get(2).contains("demo-standortleitung"));
        /* the cost centres hang below the planned folder, their links below the planned cost centre */
        Step kst100 = plan.steps.get(1);
        assertEquals("KST 100 Verwaltung", kst100.name);
        assertEquals("100", kst100.number);
        assertNull(kst100.parentId);
        assertEquals(Integer.valueOf(0), kst100.parentStep);
        assertEquals(Integer.valueOf(1), plan.steps.get(2).parentStep);
        /* the compressor gets the production row, the boiler the gas meter */
        assertTrue(plan.lines.stream().anyMatch(l -> l.contains("below plant \"Kompressor 1\"") && l.contains("Fertigung")));
        assertTrue(plan.lines.stream().anyMatch(l -> l.contains("below plant \"Heizkessel 1\"") && l.contains("Gas - Hauptzähler")));
        /* district heating of the other site is linked into the view of Musterwerk */
        assertTrue(plan.lines.stream().anyMatch(l -> l.contains("Fernwärme - Außenlager Süd") && l.contains("Sichten / Wärme")));
    }

    @Test
    public void secondRunSkipsEverything() {
        Node org = demo();
        Plan first = P15Setup.plan(org, EQUIPMENT);
        apply(org, first);
        Plan second = P15Setup.plan(org, EQUIPMENT);
        assertEquals(0, second.problems);
        assertTrue(second.steps.isEmpty());
        assertTrue(second.lines.stream().noneMatch(l -> l.startsWith("CREATE")));
        assertEquals(7, second.manual.size());
    }

    @Test
    public void areaGroupsOwnTheNewFoldersBeforeTheirLinks() {
        Node org = demo();
        Node site = P15Setup.find(org, "Building", "Musterwerk");
        Node groups = node(node(site, "Administration", "Administration Directory"), "Gruppen", "Group Directory");
        Node finance = node(groups, "Musterwerk – Finanzen", "Group");
        Node analysis = node(groups, "Musterwerk – Auswertungen", "Group");
        node(groups, "Musterwerk – Daten", "Group");
        Plan plan = P15Setup.plan(org, EQUIPMENT);
        plan.lines.stream().filter(l -> l.contains("owner")).forEach(System.out::println);
        assertEquals(0, plan.problems);
        assertEquals(5, plan.manual.size());
        /* the owner step comes right after its folder, so the cost centres and links created later inherit it */
        Step owner = plan.steps.get(1);
        assertEquals("OWNER", owner.kind);
        assertEquals(Long.valueOf(finance.id), owner.target);
        assertEquals(Integer.valueOf(0), owner.parentStep);
        assertEquals("KST 100 Verwaltung", plan.steps.get(2).name);
        Step viewOwner = plan.steps.stream().filter(s -> "OWNER".equals(s.kind) && s.target == analysis.id).findFirst().orElse(null);
        assertNotNull(viewOwner);
        assertEquals("Sichten", plan.steps.get(viewOwner.parentStep).name);
        /* second run: the owners exist */
        apply(org, plan);
        Plan second = P15Setup.plan(org, EQUIPMENT);
        assertTrue(second.steps.isEmpty());
        assertEquals(2, second.lines.stream().filter(l -> l.startsWith("SKIP") && l.contains(" owns ")).count());
    }

    @Test
    public void missingRowsAndSiteAreReported() {
        Node org = new Node(1, "Sun and Charge Demo", "Organization", null);
        assertEquals(1, P15Setup.plan(org, EQUIPMENT).problems);
        node(org, "Musterwerk", "Building");
        Plan plan = P15Setup.plan(org, EQUIPMENT);
        assertEquals(0, plan.problems);
        assertTrue(plan.lines.stream().anyMatch(l -> l.startsWith("WARN") && l.contains("Strom - Gesamt")));
        assertTrue(plan.lines.stream().anyMatch(l -> l.startsWith("INFO") && l.contains("no plant matching")));
        assertTrue(plan.steps.stream().noneMatch(s -> "LINK".equals(s.kind)));
    }

    /** writes the plan into the copy as the data source would */
    private void apply(Node org, Plan plan) {
        Node[] created = new Node[plan.steps.size()];
        for (int i = 0; i < plan.steps.size(); i++) {
            Step s = plan.steps.get(i);
            Node parent = s.parentId != null ? byId(org, s.parentId) : created[s.parentStep];
            if ("OWNER".equals(s.kind)) {
                parent.owners.add(s.target);
                continue;
            }
            created[i] = parent.add(new Node(next++, s.name, s.cls, s.target));
        }
    }

    private static Node byId(Node n, long id) {
        if (n.id == id) return n;
        for (Node c : n.children) {
            Node hit = byId(c, id);
            if (hit != null) return hit;
        }
        return null;
    }
}
