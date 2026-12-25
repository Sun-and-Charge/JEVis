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
package org.jevis.jedemo.costs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonUnit;
import org.jevis.jedemo.costs.FakeTree.Node;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * The cost demo setup against an in-memory demo organisation that looks like the live one (objects referenced by the
 * plan, old templates, invoice folders, dashboard, JEDemo service object outside the organisation).
 */
public class CostSetupTest {

    static final long ORG = 23500;
    static final long OTHER_ORG = 30000;
    static final long SERVICE = 5000;
    static final Instant NOW = Instant.parse("2026-11-13T10:05:00Z");
    static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");
    static final DateTime T0 = new DateTime(2026, 11, 6, 0, 0, BERLIN);
    static final String DASHBOARD = "{\"version\":\"1.1\",\"width\":1863.0,\"Dash Board Color\":\"#f4f4f4\",\"Zoom Factor\":1.0,"
            + "\"widget\":[{\"uuid\":20,\"WidgetType\":\"Value Widget\",\"title\":\"Bezug\",\"dataHandler\":{\"objectID\":23734}},"
            + "{\"uuid\":21,\"WidgetType\":\"Image\",\"title\":\"Neues Bild\",\"image\":{\"objectID\":23723,\"dashboardLinker\":{\"dashboardObject\":0}}},"
            + "{\"uuid\":22,\"WidgetType\":\"Image\",\"title\":\"Logo\",\"image\":{\"objectID\":23999}}],\"Update Rate\":900}";

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, String> files = CostDemoGenerator.files();
    private JsonNode plan;
    private FakeTree tree;
    private Node org;
    private int backups;

    @Before
    public void setUp() throws Exception {
        plan = mapper.readTree(files.get("setup-plan.json"));
        tree = world("Sun and Charge Demo");
        org = tree.node(ORG);
    }

    /**
     * The demo organisation before the setup.
     */
    private FakeTree world(String organisationName) {
        FakeTree t = new FakeTree();
        Node organisation = t.add(ORG, organisationName, "Organization", null);
        String prefix = plan.path("organisation").asText();
        for (String section : new String[]{"objects", "configurations"}) {
            for (JsonNode o : plan.path(section)) {
                String path = o.path("parent").path("path").asText(null);
                if (path != null) ensure(t, organisation, path.replace(prefix, organisationName));
            }
        }
        Node contracts = t.path(organisation, CostCases.MW_CONTRACTS);
        Node musterwerk = t.path(organisation, CostCases.MUSTERWERK);
        Node partners = ensure(t, organisation, CostCases.MW_CONTRACTS + " / Vertragspartner");
        for (JsonNode o : plan.path("objects")) {
            if ("update".equals(o.path("action").asText())) {
                t.add(o.path("id").asLong(), o.path("name").asText(), o.path("class").asText(), partners);
            }
        }
        /* the dues have last year's VAT already, the work price of the supplier a different value */
        t.node(CostCases.DUES).set("VAT Electricity", new DateTime(2025, 1, 1, 0, 0, BERLIN), "19.0");
        t.node(CostCases.SUPPLIER_ELECTRICITY).set("Energy Price HT", new DateTime(2025, 1, 1, 0, 0, BERLIN), "15.5");
        Node data = t.add("Daten", "Data Directory", musterwerk);
        t.add(CostCases.CLEAN_GAS_ENERGY, "Bereinigte Daten", "Clean Data", t.add("Gas - Hauptzähler (Energie)", "Data", data));
        t.add(CostCases.HOURLY_MODEL, "Stundenwerte", "Clean Data", data)
                .set("Enabled", T0, true).set("Period", T0, "PT1H").set("Period Alignment", T0, "{\"aggregation\":\"HOURLY\"}")
                .set("Value is a Quantity", T0, true).set("Value", T0, 12.5);
        t.add(23723, "Bereinigte Daten", "Clean Data", data);
        /* the grid purchase of case A (R15: the reactive row is created next to it) */
        Node purchase = t.add(CostCases.GRID_PURCHASE, "Strom - Bezug", "Data", t.add("Strom", "Data Directory", data));
        t.add(CostCases.CLEAN_GRID_PURCHASE, "Bereinigte Daten", "Clean Data", purchase);
        chargePoints(t, data, organisation);
        /* the meter of the Musterwerk round, found by name (its id is not known in advance) */
        Node meters = t.add("Messstellen", "Measurement Directory", musterwerk);
        t.add(MANUAL_METER_ID, CostCases.MANUAL_METER, "Electricity Measurement Instrument", t.add("Strom", "Directory", meters))
                .set("Online ID", T0, "23730:Value");
        t.add(MAIN_METER_ID, CostCases.MAIN_METER, "Electricity Measurement Instrument", meters)
                .set("Online ID", T0, CostCases.GRID_PURCHASE + ":Value");

        Node templates = t.add("Vorlagen", "Result Calculation Template Directory", contracts);
        t.add(CostCases.OLD_TEMPLATE, "stromrechnung", "Result Calculation Template", templates)
                .file("Template File", T0, "stromrechnung.json", "{\"inputs\":[{\"objectID\":23950},{\"objectID\":23517}]}");
        t.add(23951, "Kostenrechnung - E-Mobilität", "Result Calculation Template", templates)
                .file("Template File", T0, "emob.json", "{\"inputs\":[{\"objectID\":23948}]}");
        t.add(23518, "Strom - Gesamt", "Accounting Configuration", t.path(organisation, CostCases.MW_CONTRACTS + " / Verträge"))
                .file("Template File", T0, "gesamt.json", "{\"templateSelection\":23952,\"selectedInputs\":[{\"objectID\":23517}]}");
        t.add(23517, "Netzbetreiber Nord", "Electricity Grid Operator", contracts);
        Node values = t.add(23943, "Rechnungswerte", "Base Data Directory", t.path(organisation, CostCases.MUSTERWERK + " / Stammdaten"));
        t.add(23950, "Strom - Hauptzähler", "Base Data", values).set("Value", T0, 1234.5);
        t.add(23948, "Strom - Ladestrom", "Base Data", values).set("Value", T0, 99.0);

        Node invoices = ensure(t, organisation, CostCases.MW_CONTRACTS + " / Energierechnungen");
        Node electricity = t.add(24598, "Electricity", "Energy Invoices Directory", invoices);
        Node gas = t.add(24593, "Gas", "Energy Invoices Directory", invoices);
        for (int month = 1; month <= 3; month++) {
            String m = String.format("2026%02d", month);
            invoice(t, electricity, "EN-" + m + "-S");
            invoice(t, gas, "EN-" + m + "-G");
        }
        t.add("Kosten netto laut Rechnung", "Energy Invoice Data", electricity).set("Value", T0, 100.0);
        t.add("Kosten netto laut Rechnung", "Energy Invoice Data", gas).set("Value", T0, 50.0);

        Node dashboards = t.add("Dashboards", "Dashboard Directory", organisation);
        t.add(24054, "01 - Übersicht", "Dashboard Analysis", dashboards).file("Data Model File", T0, "Uebersicht.json", DASHBOARD);

        /* outside: another organisation and the service object */
        Node other = t.add(OTHER_ORG, "Kunde Nord", "Organization", null);
        t.add("Zähler", "Data", other);
        Node system = t.add(1, "System", "Organization", null);
        Node services = t.add(2, "Service Directory", "Service Directory", system);
        t.add(SERVICE, "JEDemo", "JEDemo", services).set("Organization", T0, String.valueOf(ORG));
        return t;
    }

    static final long CALCULATION = 24500;
    static final long MANUAL_METER_ID = 23731;
    static final long MAIN_METER_ID = 23073;
    static final long[][] CHARGE = {{CostCases.CHARGE_POINT_1, CostCases.CLEAN_CHARGE_POINT_1},
            {CostCases.CHARGE_POINT_2, CostCases.CLEAN_CHARGE_POINT_2}, {CostCases.CHARGE_POINT_3, CostCases.CLEAN_CHARGE_POINT_3}};

    /**
     * Case F as on live: the charge point rows with unusable hourly values, their clean rows (point 1 converted to
     * differential), the sum of the calculation and its clean row.
     */
    private static void chargePoints(FakeTree t, Node data, Node organisation) {
        DateTime config = CostSetup.CONFIG_TIMESTAMP;
        Node parent = t.add(CostCases.CHARGE_POINT_PARENT, "Ladestrom", "Data Directory", data);
        for (int i = 0; i < CHARGE.length; i++) {
            Node raw = t.add(CHARGE[i][0], CostCases.CHARGE_POINT_NAME + (i + 1), "Data", parent);
            /* point 3 got its period only later */
            raw.set("Period", i == 2 ? new DateTime(2026, 5, 1, 0, 0, BERLIN) : config, "PT15M");
            for (DateTime ts = new DateTime(2025, 11, 5, 0, 0, BERLIN); ts.isBefore(T0); ts = ts.plusHours(1)) {
                raw.set("Value", ts, 0.0000955 * (i + 1));
            }
            /* as on live: points 1 and 3 converted to differential since 2001 and 2000, point 2 not since 2023 */
            DateTime differential = i == 0 ? new DateTime(2001, 9, 13, 17, 15, BERLIN) : i == 2 ? new DateTime(2001, 1, 1, 0, 0, BERLIN)
                    : new DateTime(2023, 2, 16, 14, 42, BERLIN);
            Node clean = t.add(CHARGE[i][1], "Bereinigte Daten", "Clean Data", raw)
                    .set("Enabled", config, "true").set("Conversion to Differential", differential, i == 1 ? "false" : "true")
                    .set("Value is a Quantity", config, "true").set("Period", config, "PT15M");
            for (DateTime ts = new DateTime(2025, 11, 5, 0, 0, BERLIN); ts.isBefore(T0); ts = ts.plusDays(1)) clean.set("Value", ts, 0.01);
        }
        Node sum = t.add(CostCases.CHARGE_SUM, CostCases.CHARGE_SUM_NAME, "Data", parent).set("Value", T0, 0.5);
        t.add(CostCases.CHARGE_SUM_CLEAN, "Bereinigte Daten", "Clean Data", sum)
                .set("Enabled", config, "true").set("Conversion to Differential", config, "false")
                .set("Value is a Quantity", config, "true").set("Period", config, "PT15M").set("Value", T0, 0.5);
        Node calculations = t.add("Berechnungen", "Calculation Directory", organisation);
        Node calculation = t.add(CALCULATION, "Ladestrom Summe", "Calculation", calculations);
        t.add("Output", "Output", calculation).set("Output", T0, CostCases.CHARGE_SUM + ":Value");
    }

    private static void invoice(FakeTree t, Node folder, String number) {
        t.add(number + " Energieversorger Nord", "Energy Invoice", folder)
                .set("Invoice Number", T0, number).file("Invoice File", T0, number + ".pdf", "%PDF " + number);
    }

    private static Node ensure(FakeTree t, Node organisation, String path) {
        String[] parts = path.split(" / ");
        Node x = organisation;
        for (int i = 1; i < parts.length; i++) {
            Node next = t.child(x, parts[i]);
            x = next != null ? next : t.add(parts[i], "Directory", x);
        }
        return x;
    }

    /** JEVis stores booleans as 1/0 (live 2026-11-13): a stored "1" must count as true, or reruns repair settings again */
    @Test
    public void storedBooleansAsOneAndZeroMatch() {
        CostSetup setup = new CostSetup(tree.ds, false, Clock.fixed(NOW, ZoneOffset.UTC), plan, name -> null, temp.getRoot().toPath());
        com.fasterxml.jackson.databind.node.JsonNodeFactory f = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance;
        assertTrue(setup.same("1", f.booleanNode(true)));
        assertTrue(setup.same("0", f.booleanNode(false)));
        assertTrue(setup.same("true", f.booleanNode(true)));
        assertFalse(setup.same("1", f.booleanNode(false)));
        assertFalse(setup.same("0", f.booleanNode(true)));
        assertTrue("numbers still compare as numbers", setup.same("1", f.numberNode(1)));
        assertEquals(Boolean.TRUE, CostSetup.asBoolean(" 1 "));
        assertNull(CostSetup.asBoolean("2"));
    }

    private SetupReport run(boolean apply) throws Exception {
        return run(apply, NOW, temp.getRoot().toPath().resolve("backup" + (++backups)));
    }

    private SetupReport run(boolean apply, Instant now, Path backup) {
        return run(apply, now, backup, null);
    }

    private SetupReport run(boolean apply, Instant now, Path backup, List<String> only) {
        CostSetup setup = new CostSetup(tree.ds, apply, Clock.fixed(now, ZoneOffset.UTC), plan,
                name -> files.containsKey(name) ? files.get(name).getBytes(StandardCharsets.UTF_8) : null, backup);
        setup.setOnly(only);
        return setup.run(ORG);
    }

    private static String problems(SetupReport report) {
        List<String> list = new ArrayList<>();
        for (SetupReport.Entry e : report.entries(SetupReport.Kind.PROBLEM)) list.add(e.getText());
        return list.toString();
    }

    private static String actions(SetupReport report) {
        List<String> list = new ArrayList<>();
        for (SetupReport.Entry e : report.getEntries()) if (e.getKind().isAction()) list.add(e.toString());
        return list.toString();
    }

    private static boolean has(SetupReport report, SetupReport.Kind kind, String text) {
        for (SetupReport.Entry e : report.entries(kind)) if (e.getText().contains(text)) return true;
        return false;
    }

    private int creates() {
        int n = 0;
        for (JsonNode o : plan.path("objects")) if ("create".equals(o.path("action").asText())) n++;
        return n + plan.path("templates").size() + plan.path("configurations").size();
    }

    // ================================================================================================ dry run

    @Test
    public void dryRunWritesNothingAndReportsEveryAction() throws Exception {
        SetupReport report = run(false);
        assertFalse(problems(report), report.hasProblems());
        assertTrue(tree.writes.toString(), tree.writes.isEmpty());
        assertTrue(report.getResult(), report.getResult().startsWith("dry run"));
        assertNull("no backup in a dry run", report.getBackupDirectory());
        assertFalse(Files.exists(temp.getRoot().toPath().resolve("backup1")));

        assertEquals(creates(), report.count(SetupReport.Kind.CREATE));
        assertTrue(has(report, SetupReport.Kind.CREATE, "Building 'Außenlager Süd' below 'Sun and Charge Demo / Standorte'"));
        assertTrue(has(report, SetupReport.Kind.WRITE, "Fernwärme - Außenlager Süd · Value: history HEAT_COUNTER, "));
        assertTrue(has(report, SetupReport.Kind.WRITE, "· Value: history GAS_PRICE_INDEX, 84 samples"));
        assertTrue("old → new", has(report, SetupReport.Kind.UPDATE, "Energy Price HT @ 2025-01-01T00:00:00.000+01:00: 15.5 → 14.8"));
        assertFalse("equal value is not written again", has(report, SetupReport.Kind.UPDATE, "VAT Electricity @ 2025"));
        assertTrue(has(report, SetupReport.Kind.WRITE, "Stundenwerte · Period Alignment = {\"aggregation\":\"HOURLY\"} (copied from 23686)"));
        assertTrue(has(report, SetupReport.Kind.WRITE, "'Invoice Cases': (empty) → 5 cases [A, B, C, D, E]"));
        assertTrue(has(report, SetupReport.Kind.UPDATE, "remove widget 21 (Image, 'Neues Bild', image.objectID = 23723, a Clean Data)"));

        Set<Long> deletes = new HashSet<>();
        for (SetupReport.Entry e : report.entries(SetupReport.Kind.DELETE)) deletes.add(e.getData().get("id").asLong());
        long electricityFolder = tree.path(org, CostCases.MW_CONTRACTS + " / Energierechnungen / Electricity").id;
        assertEquals(new HashSet<>(java.util.Arrays.asList(23951L, 23952L, 23518L, 23517L, 23950L, 23948L, 23943L,
                electricityFolder, 24593L)), deletes);
        assertTrue(has(report, SetupReport.Kind.CHECK, "23943 (Base Data Directory 'Rechnungswerte'): NO_CHILDREN passed"));
        assertTrue(has(report, SetupReport.Kind.CHECK, "NOT_REFERENCED passed"));
        assertTrue(has(report, SetupReport.Kind.CHECK, "AFTER_CREATED passed: 6 replacement(s) exist or are created before"));

        report.write(java.nio.file.Paths.get("target"), "costdemo-setup-dryrun-example");
        Path file = report.write(temp.getRoot().toPath().resolve("log"), "costdemo-setup-dryrun");
        String md = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(md.contains("# Cost demo setup - dry run (nothing written)"));
        assertTrue(md.contains("## Manual steps afterwards"));
        assertTrue(md.contains("-o invoicesFrom=2025-01 -o invoicesOnly=true -o dryrun=true"));
        JsonNode json = mapper.readTree(temp.getRoot().toPath().resolve("log").resolve("costdemo-setup-dryrun.json").toFile());
        assertEquals("dryrun", json.get("mode").asText());
        assertEquals(report.getEntries().size(), json.get("entries").size());
    }

    // ================================================================================================ apply

    @Test
    public void applyCreatesEverythingWithResolvedIdsAndASecondRunIsANoOp() throws Exception {
        SetupReport report = run(true);
        assertFalse(problems(report), report.hasProblems());
        assertTrue(report.getResult(), report.getResult().startsWith("applied"));

        /* every object of the plan was created once */
        assertEquals(creates(), tree.writes.stream().filter(w -> w.startsWith("create ")).count());
        Node site = tree.path(org, "Sun and Charge Demo / Standorte / Außenlager Süd");
        assertEquals("Building", site.jevisClass);
        assertEquals("Lagerweg 5, 54321 Musterstadt", site.latest("Address"));
        Node heat = tree.path(org, "Sun and Charge Demo / Standorte / Außenlager Süd / Daten / Wärme / Fernwärme - Außenlager Süd");
        assertEquals("kWh", heat.att("Value").inputUnit.getLabel());
        assertTrue(heat.att("Value").samples.size() > 16000);
        assertTrue(heat.att("Value").samples.lastKey() <= NOW.toEpochMilli());
        Node hourly = tree.child(tree.node(CostCases.CLEAN_GAS_ENERGY), "Stundenwerte");
        assertEquals("{\"aggregation\":\"HOURLY\"}", hourly.latest("Period Alignment"));
        assertEquals("PT1H", hourly.latest("Period"));
        assertNull("the values of the model are not copied", hourly.latest("Value"));
        long y2025 = new DateTime(2025, 1, 1, 0, 0, BERLIN).getMillis();
        assertEquals("old → new", "14.8", tree.node(CostCases.SUPPLIER_ELECTRICITY).att("Energy Price HT").samples.get(y2025)[0].toString());

        /* configuration A: keys resolved, template selection = the new template A */
        Node templateA = find("Result Calculation Template", "Kostenrechnung Strom RLM");
        assertEquals(tree.node(CostCases.OLD_TEMPLATE).parent.name, templateA.parent.name);
        Node configurationB = find("Accounting Configuration", "Strom SLP - Außenlager Süd");
        JsonNode config = mapper.readTree(configurationB.latestFile("Template File"));
        assertFalse(config.toString(), config.toString().contains("\"@"));
        assertEquals(find("Result Calculation Template", "Kostenrechnung Strom SLP").id.longValue(), config.get("templateSelection").asLong());
        Node cleanB = tree.path(org, "Sun and Charge Demo / Standorte / Außenlager Süd / Daten / Strom / Strom - Außenlager Süd / Bereinigte Daten");
        boolean found = false;
        for (JsonNode input : config.get("selectedInputs")) found |= input.path("objectID").asLong() == cleanB.id;
        assertTrue("clean row of B is an input", found);

        /* service: invoice cases with ids */
        JsonNode cases = mapper.readTree((String) tree.node(SERVICE).latest("Invoice Cases"));
        assertEquals(5, cases.size());
        assertEquals(find("Energy Invoices Directory", "Strom RLM Hauptanschluss").id.longValue(), cases.get(0).get("directory").asLong());
        assertFalse(cases.toString().contains("\"@"));
        /* R15: the reactive row next to the grid purchase, its register below the main meter, the service mapping */
        Node reactive = tree.child(tree.node(CostCases.GRID_PURCHASE).parent, "Strom - Blindarbeit (Bezug)");
        assertNotNull(reactive);
        assertEquals("[{\"source\":" + CostCases.GRID_PURCHASE + ",\"target\":" + reactive.id + "}]",
                tree.node(SERVICE).latest("Reactive Rows"));
        Node register = tree.child(tree.node(MAIN_METER_ID), "Blindarbeit");
        assertNotNull(register);
        assertEquals(reactive.id + ":Value", register.latest("Target"));
        assertEquals("REACTIVE", register.latest("Kind"));

        /* fix: widget 21 removed, everything else kept */
        JsonNode dashboard = mapper.readTree(tree.node(24054).latestFile("Data Model File"));
        ObjectNode expected = (ObjectNode) mapper.readTree(DASHBOARD);
        ((com.fasterxml.jackson.databind.node.ArrayNode) expected.get("widget")).remove(1);
        assertEquals(expected, dashboard);

        /* deletes: recycle bin only, after all writes */
        int lastWrite = -1, firstDelete = Integer.MAX_VALUE;
        for (int i = 0; i < tree.writes.size(); i++) {
            String w = tree.writes.get(i);
            assertFalse(w, w.startsWith("deleteForever"));
            if (w.startsWith("delete ")) firstDelete = Math.min(firstDelete, i);
            else lastWrite = i;
        }
        assertTrue("deletions come last", lastWrite < firstDelete);
        for (long id : new long[]{23951, 23952, 23518, 23517, 23950, 23948, 23943, 24593}) {
            assertTrue(id + " deleted", tree.node(id).deleted);
        }
        assertNull(tree.child(tree.path(org, CostCases.MW_CONTRACTS + " / Energierechnungen"), "Electricity"));
        assertFalse("the other organisation is untouched", tree.writes.stream().anyMatch(w -> w.contains(" " + OTHER_ORG)));
        for (String w : tree.writes) {
            if (w.startsWith("sample " + SERVICE)) assertTrue(w, w.contains("Invoice Cases") || w.contains("Reactive Rows"));
        }

        /* backup before the changes */
        Path backup = java.nio.file.Paths.get(report.getBackupDirectory());
        assertTrue(Files.exists(backup.resolve("manifest.json")));
        JsonNode supplier = mapper.readTree(backup.resolve("objects").resolve(CostCases.SUPPLIER_ELECTRICITY + ".json").toFile());
        assertEquals("15.5", supplier.get("attributes").get("Energy Price HT").get("samples").get(0).get("value").asText());
        JsonNode dash = mapper.readTree(backup.resolve("objects").resolve("24054.json").toFile());
        String file = dash.get("attributes").get("Data Model File").get("samples").get(0).get("file").asText();
        assertEquals(DASHBOARD, new String(Files.readAllBytes(backup.resolve(file)), StandardCharsets.UTF_8));
        assertTrue(Files.exists(backup.resolve("objects").resolve(SERVICE + ".json")));
        for (long id : new long[]{23951, 23952, 23518, 23517, 23950, 23948, 23943, 24593}) {
            assertTrue(id + " backed up", Files.exists(backup.resolve("objects").resolve(id + ".json")));
        }
        assertTrue("invoice PDFs backed up", Files.list(backup.resolve("files")).count() >= 6);

        /* second run: nothing to do, nothing written */
        int writes = tree.writeCount();
        SetupReport again = run(true, NOW.plusSeconds(600), temp.getRoot().toPath().resolve("again"));
        assertFalse(problems(again), again.hasProblems());
        assertEquals(actions(again), 0, again.actions());
        assertTrue(again.getResult(), again.getResult().startsWith("nothing to do"));
        assertEquals(tree.writes.subList(writes, tree.writeCount()).toString(), writes, tree.writeCount());
        assertFalse("no backup when nothing changes", Files.exists(temp.getRoot().toPath().resolve("again")));
        assertTrue(has(again, SetupReport.Kind.SKIP, "widget 21 is no longer in the dashboard"));
        assertTrue(has(again, SetupReport.Kind.SKIP, "23943 (Base Data Directory 'Rechnungswerte'): not found (already deleted)"));
    }

    private Node find(String jevisClass, String name) {
        Node found = null;
        for (Node n : tree.nodes.values()) {
            if (!n.deleted && n.jevisClass.equals(jevisClass) && n.name.equals(name)) {
                assertNull("unique " + jevisClass + " " + name, found);
                found = n;
            }
        }
        return found;
    }

    @Test
    public void aFailureStopsBeforeTheDeletionsAndTheNextRunContinues() throws Exception {
        tree.failCreate.add("Community Heating Supply Contractor");
        SetupReport report = run(true);
        assertTrue(report.getResult(), report.getResult().startsWith("stopped at step"));
        assertTrue(problems(report), has(report, SetupReport.Kind.PROBLEM, "were not carried out"));
        assertFalse("no deletion", tree.writes.stream().anyMatch(w -> w.startsWith("delete")));
        assertNotNull("objects before the failure exist", find("Building", "Außenlager Süd"));

        tree.failCreate.clear();
        SetupReport second = run(true);
        assertFalse(problems(second), second.hasProblems());
        assertTrue(second.getResult(), second.getResult().startsWith("applied"));
        assertTrue(has(second, SetupReport.Kind.REUSE, "@S.site = Building 'Sun and Charge Demo / Standorte / Außenlager Süd'"));
        assertNotNull(find("Community Heating Supply Contractor", "Wärmeversorgung Nord - Fernwärme Außenlager Süd"));
        assertTrue(tree.node(23518).deleted);
        SetupReport third = run(false);
        assertEquals(actions(third), 0, third.actions());
    }

    // ================================================================================================ safety

    @Test
    public void refusesAnOrganisationWithoutDemoInItsName() throws Exception {
        tree = world("Sun and Charge");
        SetupReport report = run(true);
        assertTrue(report.hasProblems());
        assertTrue(problems(report), has(report, SetupReport.Kind.PROBLEM, "the name does not contain \"Demo\""));
        assertTrue(report.getResult().startsWith("refused"));
        assertTrue(tree.writes.isEmpty());
    }

    @Test
    public void refusesAnObjectOutsideTheOrganisation() throws Exception {
        Node supplier = tree.node(CostCases.SUPPLIER_ELECTRICITY);
        supplier.parent.children.remove(supplier);
        supplier.parent = tree.node(OTHER_ORG);
        tree.node(OTHER_ORG).children.add(supplier);
        SetupReport report = run(true);
        assertTrue(problems(report), has(report, SetupReport.Kind.PROBLEM, "@A.supplier: object 23510 is not below the organisation"));
        assertTrue(report.getResult().startsWith("refused"));
        assertTrue(tree.writes.toString(), tree.writes.isEmpty());
    }

    @Test
    public void refusesToDeleteOutsideTheOrganisation() throws Exception {
        Node grid = tree.node(23517);
        grid.parent.children.remove(grid);
        grid.parent = tree.node(OTHER_ORG);
        tree.node(OTHER_ORG).children.add(grid);
        SetupReport report = run(true);
        assertTrue(problems(report), has(report, SetupReport.Kind.PROBLEM, "23517 (Electricity Grid Operator 'Netzbetreiber Nord'): the object is not below the organisation"));
        assertTrue(tree.writes.isEmpty());
    }

    @Test
    public void aFailedBackupAbortsBeforeAnyWrite() throws Exception {
        Path notADirectory = temp.newFile("backup-file").toPath();
        SetupReport report = run(true, NOW, notADirectory);
        assertTrue(report.getResult(), report.getResult().startsWith("aborted: the backup failed"));
        assertTrue(has(report, SetupReport.Kind.PROBLEM, "Nothing was written"));
        assertTrue(tree.writes.toString(), tree.writes.isEmpty());
    }

    // ================================================================================================ checks

    @Test
    public void deleteChecksKeepWhatIsStillUsed() throws Exception {
        /* 23948 still named by a dashboard, so it stays, and so does its folder 23943 */
        tree.add("Ladestrom", "Dashboard Analysis", tree.node(24054).parent)
                .file("Data Model File", T0, "lade.json", "{\"widget\":[{\"uuid\":1,\"dataHandler\":{\"objectID\":23948}}]}");
        /* a manual invoice in the gas folder: only the old invoices go, the folder stays */
        invoice(tree, tree.node(24593), "RE-4711");
        /* an old credit note of the fixed JEDemo invoices goes with them */
        invoice(tree, tree.node(24593), "EN-202602-G-GS1");
        SetupReport report = run(true);
        assertFalse(problems(report), report.hasProblems());
        assertTrue(has(report, SetupReport.Kind.CHECK, "23948 (Base Data 'Strom - Ladestrom'): NOT_REFERENCED failed: named in [Dashboard Analysis 'Ladestrom'"));
        assertTrue(has(report, SetupReport.Kind.CHECK, "23943 (Base Data Directory 'Rechnungswerte'): NO_CHILDREN failed: has 1 child(ren): ['Strom - Ladestrom' [23948]]"));
        assertFalse(tree.node(23948).deleted);
        assertFalse(tree.node(23943).deleted);
        assertTrue(tree.node(23950).deleted);

        Node gas = tree.node(24593);
        assertFalse(gas.deleted);
        List<String> left = new ArrayList<>();
        for (Node c : gas.children) if (!c.deleted) left.add(c.name);
        assertEquals("[Kosten netto laut Rechnung, RE-4711 Energieversorger Nord]", left.toString());
        assertTrue(has(report, SetupReport.Kind.CHECK, "4 invoice(s) matching EN-[0-9]{6}-G(-GS[0-9]+)? are deleted; the folder and its 1 series are kept"));
        assertNull("the electricity folder held only old invoices", tree.child(tree.path(org, CostCases.MW_CONTRACTS + " / Energierechnungen"), "Electricity"));

        /* again: nothing to do, the kept objects are reported */
        SetupReport again = run(true);
        assertEquals(actions(again), 0, again.actions());
        assertTrue(has(again, SetupReport.Kind.SKIP, "24593 (Energy Invoices Directory 'Gas'): not deleted, OLD_INVOICES failed"));
    }

    @Test
    public void aDeletionWithAnotherObjectThanPlannedIsSkipped() throws Exception {
        Node renamed = tree.node(23950);
        tree.nodes.remove(23950L);
        renamed.parent.children.remove(renamed);
        tree.add(23950, "Strom - Hauptzähler 2027", "Base Data", renamed.parent);
        SetupReport report = run(false);
        assertTrue(has(report, SetupReport.Kind.WARNING, "23950 (Base Data 'Strom - Hauptzähler'): is named 'Strom - Hauptzähler 2027', the plan expects 'Strom - Hauptzähler'; not deleted"));
        assertTrue(has(report, SetupReport.Kind.CHECK, "23943 (Base Data Directory 'Rechnungswerte'): NO_CHILDREN failed"));
    }

    // ================================================================================================ settings

    private Node row(String path) {
        Node n = tree.path(org, "Sun and Charge Demo / Standorte / " + path);
        assertNotNull(path, n);
        return n;
    }

    @Test
    public void rowSettingsHoldFromTheStartOfTheHistory() throws Exception {
        SetupReport report = run(true);
        assertFalse(problems(report), report.hasProblems());
        long config = CostSetup.CONFIG_TIMESTAMP.getMillis();
        assertEquals(Instant.parse("1989-12-31T23:00:00Z").toEpochMilli(), config);
        Node rawB = row("Außenlager Süd / Daten / Strom / Strom - Außenlager Süd");
        Node cleanB = tree.child(rawB, "Bereinigte Daten");
        assertEquals("P1M", rawB.att("Period").samples.get(config)[0]);
        assertEquals(1, rawB.att("Period").samples.size());
        for (String setting : new String[]{"Enabled", "Conversion to Differential", "Value is a Quantity", "Period"}) {
            assertEquals(setting, new java.util.TreeSet<>(java.util.Collections.singleton(config)), cleanB.att(setting).samples.keySet());
        }
        assertEquals("true", cleanB.att("Conversion to Differential").samples.get(config)[0]);
        Node hourly = tree.child(tree.node(CostCases.CLEAN_GAS_ENERGY), "Stundenwerte");
        assertTrue(hourly.att("Period Alignment").samples.containsKey(config));
        assertTrue(hourly.att("Period").samples.containsKey(config));
        /* settings of other objects at the time of the run, dated prices at their dates */
        assertTrue(row("Außenlager Süd").att("Address").samples.containsKey(NOW.toEpochMilli()));
        assertEquals(2, find("Electricity Supply Contractor", "Energieversorger Nord - Gewerbestrom").att("Energy Price HT").samples.size());
    }

    /**
     * The state on live after the first apply: settings of the new rows dated at the time of the setup, the clean rows
     * computed without them.
     */
    @Test
    public void repairWritesTheSettingsEarlyAndClearsTheComputedValues() throws Exception {
        assertFalse(run(true).hasProblems());
        long config = CostSetup.CONFIG_TIMESTAMP.getMillis();
        long setup = NOW.toEpochMilli();
        Node rawB = row("Außenlager Süd / Daten / Strom / Strom - Außenlager Süd");
        Node cleanB = tree.child(rawB, "Bereinigte Daten");
        Node cleanD = tree.child(row("Außenlager Süd / Daten / Gas / Gas - Außenlager Süd (Volumen)"), "Bereinigte Daten");
        Node hourly = tree.child(tree.node(CostCases.CLEAN_GAS_ENERGY), "Stundenwerte");
        for (Node n : new Node[]{rawB, cleanB, cleanD, hourly}) {
            for (FakeTree.Att a : n.attributes.values()) {
                Object[] early = a.samples.remove(config);
                if (early != null) a.samples.put(setup, early);
            }
        }
        /* clean B computed without the differential conversion: the counter readings */
        cleanB.set("Value", new DateTime(2025, 1, 1, 0, 0, BERLIN), 15000.0).set("Value", new DateTime(2025, 2, 1, 0, 0, BERLIN), 17959.0);

        int writes = tree.writeCount();
        SetupReport dry = run(false);
        assertFalse(problems(dry), dry.hasProblems());
        assertEquals(writes, tree.writeCount());
        assertTrue(has(dry, SetupReport.Kind.WRITE, "Bereinigte Daten · Conversion to Differential: no value at the start of the history"));
        assertTrue(has(dry, SetupReport.Kind.WRITE, "Strom - Außenlager Süd · Period: no value at the start of the history"));
        assertTrue(actions(dry), has(dry, SetupReport.Kind.UPDATE, "@B.clean 'Sun and Charge Demo / Standorte / Außenlager Süd / Daten / Strom / Strom - Außenlager Süd / Bereinigte Daten' ["
                + cleanB.id + "] · Value: delete all 2 samples"));
        assertTrue(has(dry, SetupReport.Kind.SKIP, "@D.clean '"));
        assertTrue(has(dry, SetupReport.Kind.SKIP, "no values yet, nothing to delete"));
        assertTrue(has(dry, SetupReport.Kind.SKIP, "@E.clean '"));

        SetupReport apply = run(true);
        assertFalse(problems(apply), apply.hasProblems());
        assertEquals("true", cleanB.att("Conversion to Differential").samples.get(config)[0]);
        assertEquals("the later sample stays", "true", cleanB.att("Conversion to Differential").samples.get(setup)[0]);
        assertEquals("P1M", rawB.att("Period").samples.get(config)[0]);
        assertTrue(hourly.att("Period").samples.containsKey(config));
        assertTrue("clean values deleted", cleanB.att("Value").samples.isEmpty());
        assertTrue(tree.writes.contains("deleteSamples " + cleanB.id + " Value"));
        assertTrue("values backed up first", Files.exists(java.nio.file.Paths.get(apply.getBackupDirectory()).resolve("objects").resolve(cleanB.id + ".json")));

        /* again: nothing to do, also after the processor has computed the row again */
        cleanB.set("Value", new DateTime(2025, 1, 1, 0, 0, BERLIN), 2959.0);
        SetupReport again = run(true);
        assertEquals(actions(again), 0, again.actions());
        assertTrue(again.getResult().startsWith("nothing to do"));
    }

    // ================================================================================================ units

    @Test
    public void unitsOfThePlanAreStoredLikeTheDemoStoresThem() throws Exception {
        Map<String, String[]> expected = new java.util.LinkedHashMap<>();
        expected.put("kWh", new String[]{"kW·h", "kWh"});
        expected.put("MWh", new String[]{"MW·h", "MWh"});
        expected.put("kW", new String[]{"kW", "kW"});
        expected.put("m³", new String[]{"㎥", "m³"});
        expected.put("%", new String[]{"%", "%"});
        Set<String> labels = new java.util.TreeSet<>();
        for (JsonNode o : plan.path("objects")) {
            o.path("attributes").forEach(a -> {
                if (a.has("unit") && !a.get("unit").asText().isEmpty()) labels.add(a.get("unit").asText());
            });
        }
        assertTrue(labels.toString(), labels.containsAll(java.util.Arrays.asList("kWh", "m³", "%", "ct/kWh", "EUR/kW/a", "EUR/a", "kW")));
        labels.addAll(expected.keySet());
        labels.add("kWh/m³");
        for (String label : labels) {
            String[] spec = expected.getOrDefault(label, new String[]{"one", label});
            assertArrayEquals(label, spec, CostSetup.unitFormula(label));
            /* what the web service client sends (JEVisAttributeWS.setInputUnit → JsonFactory.buildUnit) */
            JsonUnit json = JsonFactory.buildUnit(CostSetup.jevisUnit(label));
            assertEquals(label + " formula", spec[0], json.getFormula());
            assertEquals(label + " label", spec[1], json.getLabel());
            assertEquals(label + " prefix", "NONE", json.getPrefix());
        }

        /* the setup writes input and display unit alike */
        run(true);
        FakeTree.Att price = tree.node(CostCases.SUPPLIER_ELECTRICITY).att("Energy Price HT");
        assertEquals("ct/kWh", price.inputUnit.getLabel());
        assertEquals("one", price.inputUnit.getFormula());
        assertEquals("ct/kWh", price.displayUnit.getLabel());
        Node volume = tree.path(org, "Sun and Charge Demo / Standorte / Außenlager Süd / Daten / Gas / Gas - Außenlager Süd (Volumen)");
        assertEquals("m³", volume.att("Value").inputUnit.getLabel());
        assertEquals("㎥", volume.att("Value").displayUnit.getFormula());
    }

    // ================================================================================================ dashboard fix

    @Test
    public void dashboardFixKeepsEveryOtherKey() throws Exception {
        JsonNode fix = plan.path("fixes").get(0);
        JsonNode root = mapper.readTree(DASHBOARD);
        DashboardWidgetFix.Result result = DashboardWidgetFix.apply(root, fix, id -> id == 23723 ? "Clean Data" : "Image");
        assertNotNull(result.reason, result.updated);
        assertEquals(2, result.updated.get("widget").size());
        assertEquals(20, result.updated.get("widget").get(0).get("uuid").asInt());
        assertEquals(22, result.updated.get("widget").get(1).get("uuid").asInt());
        List<String> keys = new ArrayList<>();
        result.updated.fieldNames().forEachRemaining(keys::add);
        List<String> before = new ArrayList<>();
        root.fieldNames().forEachRemaining(before::add);
        assertEquals(before, keys);
        assertEquals(3, root.get("widget").size());
    }

    @Test
    public void dashboardFixSkipsAWidgetThatNoLongerMatches() throws Exception {
        JsonNode fix = plan.path("fixes").get(0);
        String retargeted = DASHBOARD.replace("\"objectID\":23723", "\"objectID\":23999");
        assertNull(DashboardWidgetFix.apply(mapper.readTree(retargeted), fix, id -> "Clean Data").updated);
        assertNull(DashboardWidgetFix.apply(mapper.readTree(DASHBOARD), fix, id -> "Image File").updated);
        String other = DASHBOARD.replace("{\"uuid\":21,\"WidgetType\":\"Image\"", "{\"uuid\":21,\"WidgetType\":\"Value Widget\"");
        DashboardWidgetFix.Result result = DashboardWidgetFix.apply(mapper.readTree(other), fix, id -> "Clean Data");
        assertNull(result.updated);
        assertTrue(result.reason, result.reason.contains("now of type 'Value Widget'"));

        /* in the setup: a skip line, the dashboard is not written */
        tree.node(24054).file("Data Model File", T0.plusDays(1), "Uebersicht2.json", retargeted);
        SetupReport report = run(true);
        assertFalse(problems(report), report.hasProblems());
        assertTrue(has(report, SetupReport.Kind.SKIP, "dashboard 24054 '01 - Übersicht', widget 21: widget 21 image.objectID is now '23999', not 23723"));
        assertFalse(tree.writes.stream().anyMatch(w -> w.startsWith("sample 24054 ")));
    }

    // ================================================================================================ charge points (case F)

    private static String manual(SetupReport report) {
        return String.join("\n", report.getManualSteps());
    }

    private int firstWrite(String prefix) {
        for (int i = 0; i < tree.writes.size(); i++) if (tree.writes.get(i).startsWith(prefix)) return i;
        return -1;
    }

    @Test
    public void chargePointsDryRunReportsTheReplacement() throws Exception {
        int old = tree.node(CostCases.CHARGE_POINT_1).att("Value").samples.size();
        SetupReport report = run(false);
        assertFalse(problems(report), report.hasProblems());
        assertTrue(tree.writes.isEmpty());
        assertTrue(actions(report), has(report, SetupReport.Kind.UPDATE, "REPLACE_HISTORY row 23922 'Strom - Ladestrom - Ladepunkt 1' [23922] · Value: no value at "));
        assertTrue(actions(report), has(report, SetupReport.Kind.UPDATE, "delete all " + old + " samples"));
        assertTrue(actions(report), has(report, SetupReport.Kind.UPDATE, "samples CHARGING_POINT 2025-10-31T23:00:00Z .. 2026-11-13T10:00:00Z (monthly "));
        assertTrue(actions(report), has(report, SetupReport.Kind.UPDATE, "Bereinigte Daten · Conversion to Differential: value at the start of the history true → false"));
        assertTrue(actions(report), has(report, SetupReport.Kind.WRITE, "Strom - Ladestrom - Ladepunkt 3 · Period: no value at the start of the history"));
        for (long id : new long[]{CostCases.CLEAN_CHARGE_POINT_1, CostCases.CLEAN_CHARGE_POINT_2, CostCases.CLEAN_CHARGE_POINT_3,
                CostCases.CHARGE_SUM, CostCases.CHARGE_SUM_CLEAN}) {
            assertTrue(id + " " + actions(report), has(report, SetupReport.Kind.UPDATE, "[" + id + "] · Value: delete all"));
        }
        assertTrue(has(report, SetupReport.Kind.INFO, "is the output of the Calculation 'Sun and Charge Demo / Berechnungen / Ladestrom Summe' [24500]"));
        String manual = manual(report);
        assertTrue(manual, manual.contains("-sm single -jid 23925,23927,23923`"));
        assertTrue(manual, manual.contains("JECalc-1.0.1-jar-with-dependencies.jar -c etc/jevis.xml -sm single -jid 24500`"));
        assertTrue(manual, manual.contains("-sm single -jid 23924`"));
    }

    @Test
    public void chargePointsApplyReplacesTheHistoryAndASecondRunIsANoOp() throws Exception {
        int oldCount = tree.node(CostCases.CHARGE_POINT_1).att("Value").samples.size();
        SetupReport report = run(true);
        assertFalse(problems(report), report.hasProblems());
        assertTrue(report.getResult(), report.getResult().startsWith("applied"));
        Instant from = CostCases.CHARGE_FROM.toInstant();
        for (long[] cp : CHARGE) {
            FakeTree.Att value = tree.node(cp[0]).att("Value");
            List<History.Point> expected = History.chargingPoint(cp[0], from, NOW);
            assertEquals(expected.size(), value.samples.size());
            assertEquals(from.toEpochMilli(), (long) value.samples.firstKey());
            for (History.Point p : expected) {
                assertEquals(p.toString(), p.getValue(), (Double) value.samples.get(p.getTs().toEpochMilli())[0], 0);
            }
            for (double kWh : History.monthlySums(expected).values()) assertTrue("month " + kWh, kWh > 0);
            assertTrue(cp[1] + " clean values deleted", tree.node(cp[1]).att("Value").samples.isEmpty());
            /* the clean values were deleted before the replacement (nothing computed from half-written rows) */
            assertTrue(firstWrite("deleteSamples " + cp[1] + " Value") < firstWrite("deleteSamples " + cp[0] + " Value"));
        }
        long config = CostSetup.CONFIG_TIMESTAMP.getMillis();
        assertEquals("overwritten at its own time stamp", "false", tree.node(CostCases.CLEAN_CHARGE_POINT_1)
                .att("Conversion to Differential").samples.get(new DateTime(2001, 9, 13, 17, 15, BERLIN).getMillis())[0]);
        assertEquals("false", tree.node(CostCases.CLEAN_CHARGE_POINT_3)
                .att("Conversion to Differential").samples.get(new DateTime(2001, 1, 1, 0, 0, BERLIN).getMillis())[0]);
        for (long[] cp : CHARGE) {
            assertTrue(cp[1] + " no value 'true' left", tree.node(cp[1]).att("Conversion to Differential").samples.values().stream()
                    .noneMatch(v -> "true".equals(v[0])));
        }
        assertEquals("PT15M", tree.node(CostCases.CHARGE_POINT_3).att("Period").samples.get(config)[0]);
        assertTrue(tree.node(CostCases.CHARGE_SUM).att("Value").samples.isEmpty());
        assertTrue(tree.node(CostCases.CHARGE_SUM_CLEAN).att("Value").samples.isEmpty());
        assertTrue("the calculation is not touched", tree.writes.stream().noneMatch(w -> w.contains(" " + CALCULATION + " ")));
        Path backup = java.nio.file.Paths.get(report.getBackupDirectory()).resolve("objects");
        for (long id : new long[]{CostCases.CHARGE_POINT_1, CostCases.CLEAN_CHARGE_POINT_1, CostCases.CHARGE_SUM, CostCases.CHARGE_SUM_CLEAN}) {
            assertTrue(id + " backed up", Files.exists(backup.resolve(id + ".json")));
        }
        JsonNode old = mapper.readTree(backup.resolve(CostCases.CHARGE_POINT_1 + ".json").toFile());
        assertEquals(oldCount, old.get("attributes").get("Value").get("samples").size());

        /* the services compute the rows again, the JEDemo job continues the raw rows: still nothing to do */
        for (long[] cp : CHARGE) {
            tree.node(cp[1]).set("Value", new DateTime(2025, 11, 3, 8, 0, BERLIN), 2.75);
            tree.node(cp[0]).set("Value", new DateTime(NOW.toEpochMilli()).plusHours(1), 1.5);
        }
        tree.node(CostCases.CHARGE_SUM).set("Value", T0, 4.0);
        int writes = tree.writeCount();
        SetupReport again = run(true, NOW.plusSeconds(600), temp.getRoot().toPath().resolve("again"));
        assertFalse(problems(again), again.hasProblems());
        assertEquals(actions(again), 0, again.actions());
        assertTrue(again.getResult(), again.getResult().startsWith("nothing to do"));
        assertEquals(writes, tree.writeCount());
        assertTrue(has(again, SetupReport.Kind.SKIP, "REPLACE_HISTORY row 23922 'Strom - Ladestrom - Ladepunkt 1': history CHARGING_POINT in place (2688 values"));
    }

    /**
     * Live after the first charging apply (2026-11-13): "false" written at the configuration time stamp and at the
     * time of the run, the "true" of 2001 between them still in force; the clean values computed with it.
     */
    @Test
    public void aLaterSettingBeforeTheStartIsOverwrittenAndTheCleanRowComputedAgain() throws Exception {
        assertFalse(run(true).hasProblems());
        long config = CostSetup.CONFIG_TIMESTAMP.getMillis();
        DateTime old = new DateTime(2001, 9, 13, 17, 15, BERLIN);
        Node clean1 = tree.node(CostCases.CLEAN_CHARGE_POINT_1);
        FakeTree.Att conversion = clean1.att("Conversion to Differential");
        conversion.samples.clear();
        conversion.samples.put(config, new Object[]{"false", null});
        conversion.samples.put(old.getMillis(), new Object[]{"true", null});
        conversion.samples.put(NOW.toEpochMilli() - 60000, new Object[]{"false", null});
        clean1.set("Value", new DateTime(2026, 10, 20, 0, 0, BERLIN), 0.0);
        tree.node(CostCases.CHARGE_SUM_CLEAN).set("Value", new DateTime(2026, 10, 20, 0, 0, BERLIN), 0.0);

        SetupReport dry = run(false, NOW.plusSeconds(600), temp.getRoot().toPath().resolve("dry"));
        assertFalse(problems(dry), dry.hasProblems());
        assertTrue(actions(dry), has(dry, SetupReport.Kind.UPDATE, "Bereinigte Daten · Conversion to Differential: value at the start of the history true → false @ 2001-09-13T15:15:00.000Z (time stamp of that value)"));
        assertTrue(actions(dry), has(dry, SetupReport.Kind.UPDATE, "[" + CostCases.CLEAN_CHARGE_POINT_1 + "] · Value: delete all 1 samples"));
        assertTrue(actions(dry), has(dry, SetupReport.Kind.UPDATE, "[" + CostCases.CHARGE_SUM_CLEAN + "] · Value: delete all"));

        SetupReport apply = run(true, NOW.plusSeconds(1200), temp.getRoot().toPath().resolve("apply"));
        assertFalse(problems(apply), apply.hasProblems());
        assertEquals("false", conversion.samples.get(old.getMillis())[0]);
        assertTrue(clean1.att("Value").samples.isEmpty());
        SetupReport again = run(true, NOW.plusSeconds(1800), temp.getRoot().toPath().resolve("again"));
        assertEquals(actions(again), 0, again.actions());
    }

    // ================================================================================================ dashboard rows

    private static String sankeyWidget(String uuid, long id) {
        return "{\"uuid\":" + uuid + ",\"WidgetType\":\"Value\",\"title\":\"t" + uuid + "\",\"dataHandler\":{\"type\":"
                + "\"AnalysisHandler\",\"chartModels\":[{\"chartId\":-1,\"chartData\":[{\"id\":" + id + ",\"calculation\":true,"
                + "\"calculationId\":5}]}]},\"percent\":{\"source\":70}}";
    }

    @Test
    public void sankeyRowsGetTheRightObjects() throws Exception {
        Node site = tree.path(org, CostCases.MUSTERWERK);
        Node verwaltung = ensure(tree, site, "x / Daten / Strom / Verwaltung");
        Node data = tree.add(23704, "Strom - Verwaltung", "Data", verwaltung);
        Node clean = tree.add(23716, "Bereinigte Daten", "Clean Data", data);
        Node gesamt = ensure(tree, site, "x / Daten / Gesamtenergie");
        Node gData = tree.add(23938, "Gesamtenergie", "Data", gesamt);
        tree.add(23939, "Bereinigte Daten", "Clean Data", gData);
        /* 25: wrong id → right one; 70: already right; 338: another id now; 396: the target is missing */
        String file = "{\"version\":\"1.2\",\"Zoom Factor\":1.0,\"widget\":[" + sankeyWidget("25", 23393) + ","
                + sankeyWidget("70", 23939) + "," + sankeyWidget("338", 999) + "," + sankeyWidget("396", 23607) + "]}";
        Node dashboards = ensure(tree, site, "x / Dashboards");
        Node sankey = tree.add(24057, "Sankey", "Dashboard Analysis", dashboards).file("Data Model File", T0, "Sankey.json", file);

        int writes = tree.writeCount();
        SetupReport dry = run(false);
        assertFalse(problems(dry), dry.hasProblems());
        assertEquals(writes, tree.writeCount());
        assertTrue(actions(dry), has(dry, SetupReport.Kind.UPDATE, "[24057] · Data Model File: 1 row(s) [widget 25 row 0 "
                + "(Daten/Strom/Verwaltung/Strom - Verwaltung/Bereinigte Daten): 23393 → 23716]"));
        assertTrue(has(dry, SetupReport.Kind.SKIP, "widget 338 row 0 (Daten/Strom/Strom - Gesamt/Bereinigte Daten): now 999, not 23578"));
        assertTrue(has(dry, SetupReport.Kind.SKIP, "widget 396 row 0 (Daten/Strom/Drittmengen/Strom - Drittmengen/Bereinigte Daten): the target 23756 does not match"));

        assertFalse(run(true).hasProblems());
        JsonNode written = mapper.readTree(sankey.latestFile("Data Model File"));
        assertEquals(23716, written.get("widget").get(0).at("/dataHandler/chartModels/0/chartData/0/id").asLong());
        assertEquals(5, written.get("widget").get(0).at("/dataHandler/chartModels/0/chartData/0/calculationId").asLong());
        assertEquals(70, written.get("widget").get(0).at("/percent/source").asInt());
        assertEquals(999, written.get("widget").get(2).at("/dataHandler/chartModels/0/chartData/0/id").asLong());
        assertEquals(4, written.get("widget").size());

        SetupReport again = run(true, NOW.plusSeconds(600), temp.getRoot().toPath().resolve("again"));
        assertFalse(problems(again), again.hasProblems());
        assertFalse(has(again, SetupReport.Kind.UPDATE, "[24057]"));
    }

    // ================================================================================================ invoices issued again

    private Node gasInvoice(Node folder, String number, String items, double net, double gross, double kWh) {
        return tree.add(number + " Energieversorger Nord", "Energy Invoice", folder)
                .set("Invoice Number", T0, number).set("Line Items", T0, items)
                .set("Net Amount", T0, String.valueOf(net)).set("Gross Amount", T0, String.valueOf(gross))
                .set("Consumption", T0, String.valueOf(kWh));
    }

    private static void seriesSample(Node series, DateTime ts, double value, String note) {
        series.att("Value").samples.put(ts.getMillis(), new Object[]{value, note});
    }

    @Test
    public void gasInvoicesWithoutTheStorageLevyAreIssuedAgain() throws Exception {
        assertFalse(run(true).hasProblems());
        Node rlm = find("Energy Invoices Directory", "Gas RLM Musterwerk");
        Node slp = find("Energy Invoices Directory", "Gas SLP Außenlager Süd");
        String without = "[{\"description\":\"Arbeitspreis\"},{\"description\":\"CO2-Preis (BEHG)\"}]";
        String with = "[{\"description\":\"Arbeitspreis\"},{\"description\":\"Gasspeicherumlage\"}]";
        Node nov = gasInvoice(rlm, "EN-202511-GR", without, 1000.0, 1190.0, 20000.0);
        Node jan = gasInvoice(rlm, "EN-202601-GR", without, 900.0, 1071.0, 18000.0);
        Node mar = gasInvoice(slp, "EN-202503-GS", without, 100.0, 119.0, 1500.0);
        Node apr = gasInvoice(slp, "EN-202504-GS", with, 80.0, 95.2, 1200.0);
        DateTime novTs = new DateTime(2025, 11, 1, 0, 0, BERLIN);
        DateTime marTs = new DateTime(2025, 3, 1, 0, 0, BERLIN);
        Node rlmNet = tree.child(rlm, "Kosten netto laut Rechnung");
        Node slpNet = tree.child(slp, "Kosten netto laut Rechnung");
        Node slpGross = tree.child(slp, "Kosten brutto laut Rechnung");
        seriesSample(rlmNet, novTs, 1000.0, "EN-202511-GR");
        seriesSample(rlmNet, new DateTime(2026, 1, 1, 0, 0, BERLIN), 900.0, "EN-202601-GR");
        /* a sample shared with another invoice of the month: reduced, the other number stays */
        seriesSample(slpNet, marTs, 130.0, "EN-202503-GS, EN-202503-GS-K");
        seriesSample(slpGross, marTs, 119.0, "EN-202503-GS");

        int writes = tree.writeCount();
        SetupReport dry = run(false, NOW.plusSeconds(600), temp.getRoot().toPath().resolve("dry"));
        assertFalse(problems(dry), dry.hasProblems());
        assertEquals(writes, tree.writeCount());
        assertTrue(actions(dry), has(dry, SetupReport.Kind.DELETE, "[" + nov.id + "] EN-202511-GR: without 'Gasspeicherumlage', to the recycle bin"));
        assertTrue(actions(dry), has(dry, SetupReport.Kind.DELETE, "[" + mar.id + "] EN-202503-GS"));
        assertTrue(actions(dry), has(dry, SetupReport.Kind.DELETE, "130.0 - 100.0 = 30.0"));
        assertTrue(has(dry, SetupReport.Kind.SKIP, "1 invoice(s) matching"));
        assertFalse(has(dry, SetupReport.Kind.DELETE, "EN-202601-GR"));
        assertFalse(has(dry, SetupReport.Kind.DELETE, "EN-202504-GS"));

        SetupReport apply = run(true, NOW.plusSeconds(1200), temp.getRoot().toPath().resolve("apply"));
        assertFalse(problems(apply), apply.hasProblems());
        assertTrue(nov.deleted);
        assertTrue(mar.deleted);
        assertFalse(jan.deleted);
        assertFalse(apr.deleted);
        assertFalse(rlmNet.att("Value").samples.containsKey(novTs.getMillis()));
        assertTrue(rlmNet.att("Value").samples.containsKey(new DateTime(2026, 1, 1, 0, 0, BERLIN).getMillis()));
        Object[] reduced = slpNet.att("Value").samples.get(marTs.getMillis());
        assertEquals(30.0, ((Number) reduced[0]).doubleValue(), 1e-9);
        assertEquals("EN-202503-GS-K", reduced[1]);
        assertFalse(slpGross.att("Value").samples.containsKey(marTs.getMillis()));
        assertTrue(Files.exists(java.nio.file.Paths.get(apply.getBackupDirectory()).resolve("objects").resolve(nov.id + ".json")));

        /* the backfill issues them again with the line: nothing more to do */
        gasInvoice(rlm, "EN-202511-GR", with, 1060.0, 1261.4, 20000.0);
        SetupReport again = run(true, NOW.plusSeconds(1800), temp.getRoot().toPath().resolve("again"));
        assertFalse(problems(again), again.hasProblems());
        assertEquals(actions(again), 0, again.actions());
    }

    @Test
    public void chargePointsThatDoNotMatchAreSkipped() throws Exception {
        /* point 1 renamed, point 2 another class, point 3 moved to another folder; the clean row of point 2 elsewhere */
        rebuild(CostCases.CHARGE_POINT_1, "Strom - Ladestrom - Ladepunkt 1 (alt)", "Data");
        rebuild(CostCases.CHARGE_POINT_2, CostCases.CHARGE_POINT_NAME + "2", "Base Data");
        Node p3 = tree.node(CostCases.CHARGE_POINT_3);
        p3.parent.children.remove(p3);
        p3.parent = tree.node(CostCases.CHARGE_POINT_PARENT).parent;
        p3.parent.children.add(p3);
        SetupReport report = run(true);
        assertFalse(problems(report), report.hasProblems());
        assertTrue(has(report, SetupReport.Kind.SKIP, "row 23922 'Strom - Ladestrom - Ladepunkt 1': is named 'Strom - Ladestrom - Ladepunkt 1 (alt)'"));
        assertTrue(has(report, SetupReport.Kind.SKIP, "row 23920 'Strom - Ladestrom - Ladepunkt 2': is a 'Base Data', the plan expects 'Data'"));
        assertTrue(has(report, SetupReport.Kind.SKIP, "row 23919 'Strom - Ladestrom - Ladepunkt 3': has the parent"));
        for (long[] cp : CHARGE) {
            for (long id : cp) assertTrue(tree.writes.stream().noneMatch(w -> w.startsWith("sample " + id + " ") || w.startsWith("deleteSamples " + id + " ")));
        }
        assertTrue("nothing replaced, the sum stays", tree.writes.stream().noneMatch(w -> w.contains(" " + CostCases.CHARGE_SUM + " ")));
    }

    @Test
    public void chargePointsOutsideTheOrganisationAreSkipped() throws Exception {
        Node folder = tree.node(CostCases.CHARGE_POINT_PARENT);
        folder.parent.children.remove(folder);
        folder.parent = tree.node(OTHER_ORG);
        tree.node(OTHER_ORG).children.add(folder);
        SetupReport report = run(true);
        assertFalse(problems(report), report.hasProblems());
        assertTrue(has(report, SetupReport.Kind.SKIP, "row 23922 'Strom - Ladestrom - Ladepunkt 1': is not below the organisation"));
        assertTrue(has(report, SetupReport.Kind.SKIP, "derived row 23921 'Strom - Ladestrom Summe': is not below the organisation"));
        assertTrue(tree.writes.stream().noneMatch(w -> w.matches("(sample|deleteSamples|unit) 239(19|2[0-7]) .*")));
    }

    // ================================================================================================ reading rounds

    static final String SITE_S = "Sun and Charge Demo / Standorte / Außenlager Süd";
    static final String MAIL_STATE_2026_11_13 = "{\"dueMailSentFor\":\"2026-12-01\",\"reminderSentFor\":\"2026-12-01\","
            + "\"escalationSentFor\":\"2026-11-01\"}";

    private JsonNode planObject(String key) {
        for (JsonNode o : plan.path("objects")) if (key.equals(o.path("key").asText())) return o;
        throw new AssertionError("no plan object " + key);
    }

    @Test
    public void planHasTheMetersAndRoundsWithKeysThatResolveToIds() {
        JsonNode strom = planObject("S.meter.strom");
        assertEquals("create", strom.path("action").asText());
        assertEquals("Electricity Measurement Instrument", strom.path("class").asText());
        assertEquals("S.meters", strom.at("/parent/key").asText());
        assertEquals("@B.row:Value", strom.at("/attributes/Online ID/value").asText());
        assertEquals("@D.row:Value", planObject("S.meter.gas").at("/attributes/Online ID/value").asText());
        assertEquals("@E.row:Value", planObject("S.meter.waerme").at("/attributes/Online ID/value").asText());
        assertEquals("Measurement Directory", planObject("S.meters").path("class").asText());

        JsonNode manual = planObject("M.meter.manual");
        assertEquals("find", manual.path("action").asText());
        assertTrue(manual.path("subclasses").asBoolean());
        assertEquals(CostCases.MUSTERWERK, manual.at("/parent/path").asText());

        JsonNode round = planObject("S.round");
        assertEquals("Reading Round", round.path("class").asText());
        assertEquals(SetupPlan.MAIL_STATE_NO_MAILS, round.path("mailState").asText());
        assertEquals("2026-01-01", round.at("/attributes/Start Date/value").asText());
        assertEquals("P1M", round.at("/attributes/Period/value").asText());
        assertEquals(7, round.at("/attributes/Escalation Days/value").asInt());
        assertEquals("Schlüssel beim Empfang abholen.", round.at("/attributes/Remarks/value").asText());
        assertEquals("Reading Round Directory", planObject("M.rounds").path("class").asText());
        assertEquals(CostCases.MUSTERWERK, planObject("M.rounds").at("/parent/path").asText());

        /* keys inside a text (target "@key:Value") and in JSON arrays resolve to ids */
        java.util.function.Function<String, Long> ids = key -> key.equals("B.row") ? Long.valueOf(4711L) : key.startsWith("S.meter.") ? Long.valueOf(100L + key.length()) : null;
        assertEquals("4711:Value", SetupPlan.resolveKeys(strom.at("/attributes/Online ID/value"), ids).asText());
        assertEquals("[113,111,114]", SetupPlan.resolveKeys(round.at("/attributes/Meters/value"), ids).toString());
        assertEquals("[24497]", SetupPlan.resolveKeys(round.at("/attributes/Readers/value"), ids).toString());
        assertEquals("[]", round.at("/attributes/Supervisor/value").toString());
        assertEquals("[24497,24499]", planObject("M.round").at("/attributes/Readers/value").toString());
        assertEquals("[\"@M.meter.manual\"]", planObject("M.round").at("/attributes/Meters/value").toString());
        assertEquals("unknown keys stay", "@X.y:Value", SetupPlan.resolveKeys(mapper.getNodeFactory().textNode("@X.y:Value"), ids).asText());
        assertEquals("B.row", SetupPlan.planKey("@B.row:Value"));
        assertEquals("B.row", SetupPlan.planKey("@B.row"));
        assertNull(SetupPlan.planKey("@:Value"));
        assertNull(SetupPlan.planKey("B.row"));
    }

    @Test
    public void dryRunListsTheMetersAndRounds() throws Exception {
        SetupReport report = run(false);
        assertFalse(problems(report), report.hasProblems());
        assertTrue(tree.writes.isEmpty());
        assertTrue(has(report, SetupReport.Kind.CREATE, "@S.meters: Measurement Directory 'Messstellen' below '" + SITE_S + "'"));
        assertTrue(has(report, SetupReport.Kind.CREATE, "@S.meter.strom: Electricity Measurement Instrument 'Stromzähler SLP' below '" + SITE_S + " / Messstellen'"));
        assertTrue(has(report, SetupReport.Kind.CREATE, "@S.meter.waerme: Heat Measurement Instrument 'Wärmemengenzähler Fernwärme'"));
        assertTrue(has(report, SetupReport.Kind.CREATE, "@S.round: Reading Round 'Monatsablesung Außenlager Süd' below '" + SITE_S + " / Ableserunden'"));
        assertTrue(has(report, SetupReport.Kind.CREATE, "@M.rounds: Reading Round Directory 'Ableserunden' below '" + CostCases.MUSTERWERK + "'"));
        assertTrue(has(report, SetupReport.Kind.CREATE, "@M.round: Reading Round 'Monatsablesung Musterwerk'"));
        assertTrue(has(report, SetupReport.Kind.REUSE, "@M.meter.manual = Electricity Measurement Instrument '" + CostCases.MUSTERWERK
                + " / Messstellen / Strom / " + CostCases.MANUAL_METER + "' [" + MANUAL_METER_ID + "] found by name"));
        assertTrue(has(report, SetupReport.Kind.WRITE, "Stromzähler SLP · Online ID = @B.row:Value"));
        assertTrue(has(report, SetupReport.Kind.WRITE, "Monatsablesung Außenlager Süd · Meters = [\"@S.meter.strom\",\"@S.meter.gas\",\"@S.meter.waerme\"]"));
        assertTrue(has(report, SetupReport.Kind.WRITE, "Monatsablesung Musterwerk · Meters = [\"@M.meter.manual\"]"));
        assertTrue(has(report, SetupReport.Kind.WRITE, "Monatsablesung Musterwerk · Mail State = "));
        assertTrue(has(report, SetupReport.Kind.WRITE, "(demo rounds send no mails)"));
    }

    @Test
    public void applyCreatesTheMetersAndRoundsWithIdsAndASecondRunIsANoOp() throws Exception {
        SetupReport report = run(true);
        assertFalse(problems(report), report.hasProblems());
        Node rowB = tree.path(org, SITE_S + " / Daten / Strom / Strom - Außenlager Süd");
        Node rowD = tree.path(org, SITE_S + " / Daten / Gas / Gas - Außenlager Süd (Volumen)");
        Node rowE = tree.path(org, SITE_S + " / Daten / Wärme / Fernwärme - Außenlager Süd");
        Node strom = tree.path(org, SITE_S + " / Messstellen / Stromzähler SLP");
        Node gas = tree.path(org, SITE_S + " / Messstellen / Gaszähler SLP");
        Node heat = tree.path(org, SITE_S + " / Messstellen / Wärmemengenzähler Fernwärme");
        assertEquals("Measurement Directory", strom.parent.jevisClass);
        assertEquals(rowB.id + ":Value", strom.latest("Online ID"));
        assertEquals(rowD.id + ":Value", gas.latest("Online ID"));
        assertEquals(rowE.id + ":Value", heat.latest("Online ID"));
        assertEquals("1ESY1160-0001", strom.latest("Serial Number"));
        assertEquals("Heizraum", heat.latest("Location"));
        assertEquals("Gas Measurement Instrument", gas.jevisClass);

        Node roundS = tree.path(org, SITE_S + " / Ableserunden / Monatsablesung Außenlager Süd");
        assertEquals("Reading Round Directory", roundS.parent.jevisClass);
        assertEquals("[" + strom.id + "," + gas.id + "," + heat.id + "]", roundS.latest("Meters"));
        assertEquals("[24497]", roundS.latest("Readers"));
        assertEquals("[]", roundS.latest("Supervisor"));
        assertEquals("2026-01-01", roundS.latest("Start Date"));
        assertEquals("P1M", roundS.latest("Period"));
        assertEquals("3", String.valueOf(roundS.latest("Lead Days")));
        assertEquals("true", String.valueOf(roundS.latest("Enabled")));
        assertEquals("Schlüssel beim Empfang abholen.", roundS.latest("Remarks"));
        assertEquals(mapper.readTree(MAIL_STATE_2026_11_13), mapper.readTree((String) roundS.latest("Mail State")));

        Node roundM = tree.path(org, CostCases.MUSTERWERK + " / Ableserunden / Monatsablesung Musterwerk");
        assertEquals("[" + MANUAL_METER_ID + "]", roundM.latest("Meters"));
        assertEquals("[24497,24499]", roundM.latest("Readers"));
        assertEquals("Ablesung auch per App möglich.", roundM.latest("Remarks"));
        assertEquals(mapper.readTree(MAIL_STATE_2026_11_13), mapper.readTree((String) roundM.latest("Mail State")));
        /* the Mail State is written before the round is enabled */
        int mail = -1, enabled = -1;
        for (int i = 0; i < tree.writes.size(); i++) {
            if (tree.writes.get(i).startsWith("sample " + roundM.id + " Mail State")) mail = i;
            if (tree.writes.get(i).startsWith("sample " + roundM.id + " Enabled")) enabled = i;
        }
        assertTrue(tree.writes.toString(), mail >= 0 && mail < enabled);
        assertTrue("the found meter is only referenced", tree.writes.stream().noneMatch(w -> w.contains(" " + MANUAL_METER_ID + " ")));

        int writes = tree.writeCount();
        SetupReport again = run(true, NOW.plusSeconds(600), temp.getRoot().toPath().resolve("again"));
        assertFalse(problems(again), again.hasProblems());
        assertEquals(actions(again), 0, again.actions());
        assertEquals(writes, tree.writeCount());
        assertTrue(has(again, SetupReport.Kind.REUSE, "@S.round = Reading Round '" + SITE_S + " / Ableserunden / Monatsablesung Außenlager Süd'"));
    }

    @Test
    public void aMissingOrAmbiguousMeterOfTheMusterwerkRoundIsAProblem() throws Exception {
        Node meter = tree.node(MANUAL_METER_ID);
        meter.deleted = true;
        SetupReport report = run(true);
        assertTrue(problems(report), has(report, SetupReport.Kind.PROBLEM, "@M.meter.manual: no Measurement Instrument (or subclass) '"
                + CostCases.MANUAL_METER + "' below '" + CostCases.MUSTERWERK + "'"));
        assertTrue(report.getResult().startsWith("refused"));
        assertTrue(tree.writes.isEmpty());

        meter.deleted = false;
        tree.add(CostCases.MANUAL_METER, "Water Measurement Instrument", tree.path(org, CostCases.MUSTERWERK));
        tree.add(CostCases.MANUAL_METER, "Data", tree.path(org, CostCases.MUSTERWERK));
        report = run(false);
        assertTrue(problems(report), has(report, SetupReport.Kind.PROBLEM, "@M.meter.manual: 2 objects Measurement Instrument"));
    }

    @Test
    public void anExistingRoundGetsItsMailStateOnlyWhenItDiffers() throws Exception {
        run(true);
        Node round = tree.path(org, SITE_S + " / Ableserunden / Monatsablesung Außenlager Süd");
        /* a mail of the JENotifier for the current due date: the setup marks the next one again and clears the last mail */
        round.set("Mail State", new DateTime(2026, 11, 13, 12, 0, BERLIN),
                "{\"dueMailSentFor\":\"2026-11-01\",\"reminderSentFor\":\"2026-11-01\",\"escalationSentFor\":\"2026-11-01\","
                        + "\"lastMail\":\"2026-11-08T06:00:00\",\"lastMailKind\":\"REMINDER\"}");
        SetupReport report = run(false, NOW.plusSeconds(600), temp.getRoot().toPath().resolve("x"));
        assertEquals(actions(report), 1, report.actions());
        assertTrue(has(report, SetupReport.Kind.UPDATE, "Monatsablesung Außenlager Süd · Mail State: {"));
    }

    // ================================================================================================ live 2026-12-25

    @Test
    public void roundMetersOnlyGainTheMissingEntries() throws Exception {
        run(true);
        Node round = tree.path(org, CostCases.MUSTERWERK + " / Ableserunden / Monatsablesung Musterwerk");
        /* meters added on the live system later (R05 demo meters) stay */
        round.set("Meters", new DateTime(NOW.toEpochMilli() + 300_000L), "[" + MANUAL_METER_ID + ",30937,30940,30945]");
        SetupReport report = run(false, NOW.plusSeconds(600), temp.getRoot().toPath().resolve("a"));
        assertFalse(actions(report), report.entries(SetupReport.Kind.UPDATE).stream().anyMatch(e -> e.getText().contains("· Meters")));

        /* the planned meter is missing: it is added, the others stay */
        round.set("Meters", new DateTime(NOW.toEpochMilli() + 900_000L), "[30937,30940,30945]");
        report = run(true, NOW.plusSeconds(1200), temp.getRoot().toPath().resolve("b"));
        assertFalse(problems(report), report.hasProblems());
        assertTrue(actions(report), has(report, SetupReport.Kind.UPDATE, "Monatsablesung Musterwerk · Meters: [30937,30940,30945] → [30937,30940,30945,\"@M.meter.manual\"]"));
        assertEquals(mapper.readTree("[30937,30940,30945," + MANUAL_METER_ID + "]"), mapper.readTree((String) round.latest("Meters")));
    }

    @Test
    public void anAttributeWithoutUnitGetsTheUnitOfThePlan() throws Exception {
        FakeTree.Att share = tree.node(CostCases.GRID_ELECTRICITY).att("Reactive Energy Free Share");
        share.inputUnit = CostSetup.jevisUnit("one");
        share.displayUnit = CostSetup.jevisUnit("one");
        SetupReport report = run(true);
        assertFalse(problems(report), report.hasProblems());
        assertFalse(report.entries(SetupReport.Kind.WARNING).stream().anyMatch(e -> e.getText().contains("Reactive Energy Free Share")));
        assertTrue(has(report, SetupReport.Kind.WRITE, "Netzbetreiber Nord · Reactive Energy Free Share: unit % (had none)"));
        assertEquals("%", share.inputUnit.getLabel());
        assertEquals("%", share.displayUnit.getLabel());
    }

    @Test
    public void onlyTheNamedPartsAreWritten() throws Exception {
        List<String> only = CostSetup.parseOnly("A.grid,A.reactive, A.reactive.clean,A.meter,A.register.reactive,service:ReactiveRows");
        SetupReport report = run(true, NOW, temp.getRoot().toPath().resolve("o"), only);
        assertFalse(problems(report), report.hasProblems());
        Node register = tree.path(org, CostCases.MUSTERWERK + " / Messstellen / " + CostCases.MAIN_METER + " / Blindarbeit");
        assertEquals("REACTIVE", register.latest("Kind"));
        assertNotNull(tree.path(org, CostCases.MUSTERWERK + " / Daten / Strom / Strom - Blindarbeit (Bezug) / Bereinigte Daten"));
        assertEquals("50.0", String.valueOf(tree.node(CostCases.GRID_ELECTRICITY).latest("Reactive Energy Free Share")));
        /* nothing else: no round, no other case, no template, no fix, no deletion, no invoice cases */
        assertTrue(has(report, SetupReport.Kind.SKIP, "@M.round Reading Round 'Monatsablesung Musterwerk'"));
        assertTrue(has(report, SetupReport.Kind.SKIP, "fix(es): not part of costSetupOnly"));
        assertTrue(has(report, SetupReport.Kind.SKIP, "'Invoice Cases': not part of costSetupOnly"));
        assertEquals(0, report.count(SetupReport.Kind.DELETE));
        for (SetupReport.Entry e : report.entries(SetupReport.Kind.CREATE)) {
            assertTrue(e.getText(), e.getText().startsWith("@A.reactive") || e.getText().startsWith("@A.register.reactive"));
        }
        for (SetupReport.Kind kind : new SetupReport.Kind[]{SetupReport.Kind.WRITE, SetupReport.Kind.UPDATE}) {
            for (SetupReport.Entry e : report.entries(kind)) {
                assertTrue(e.getText(), e.getText().contains("Netzbetreiber Nord ·") || e.getText().contains("Blindarbeit")
                        || e.getText().startsWith("'Reactive Rows'"));
            }
        }
    }

    @Test
    public void anAllowedPartThatRefersToASkippedMissingObjectIsAProblem() throws Exception {
        SetupReport report = run(false, NOW, temp.getRoot().toPath().resolve("p"), CostSetup.parseOnly("T.A,K.A"));
        assertTrue(problems(report), has(report, SetupReport.Kind.PROBLEM, "which does not exist and is not part of costSetupOnly"));
        assertTrue(report.getResult().startsWith("refused"));
    }

    private void rebuild(long id, String name, String jevisClass) {
        Node old = tree.node(id);
        tree.nodes.remove(id);
        old.parent.children.remove(old);
        Node n = tree.add(id, name, jevisClass, old.parent);
        for (Node c : old.children) {
            c.parent = n;
            n.children.add(c);
        }
        n.attributes.putAll(old.attributes);
    }
}
