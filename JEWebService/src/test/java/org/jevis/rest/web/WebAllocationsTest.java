/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.web;

import com.fasterxml.jackson.databind.JsonNode;
import org.jevis.api.JEVisConstants.ClassRelationship;
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonObject;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Before;
import org.junit.Test;

import static org.jevis.rest.web.ResourceWebCo2Test.*;
import static org.jevis.rest.web.WebObjectsTest.cls;
import static org.jevis.rest.web.WebObjectsTest.classRel;
import static org.jevis.rest.web.WebObjectsTest.type;
import static org.junit.Assert.*;

/**
 * Allocation by area or percentage (R19 part 1) on the fake environment of the CO₂ tests: the gas row (MWh) split by
 * the areas Büro EG (200 m²) and Büro OG (300 m², 400 m² from July 2026) of a total of 1000 m².
 */
public class WebAllocationsTest {

    static final long AREA_EG = 80, AREA_OG = 81, AREA_TOTAL = 82, AREA_LATE = 83;

    WebObjectsTest.Fake env;
    WebObjects.Ctx ctx;
    DateTimeZone zone;
    final DateTime now = new DateTime(2026, 12, 25, 10, 0, DateTimeZone.getDefault());

    /** the R19 classes on top of the CO₂ fixture */
    static void r19Classes(WebObjectsTest.Fake env) {
        env.classes.get("Calculation").getTypes().add(type("Calculation", "Allocation", PrimitiveType.STRING, "Text Area", 7));
        env.classes.get("Input").getTypes().add(type("Input", "Aggregation Period", PrimitiveType.STRING, "Dynamic Enum", 3));
        cls(env, "Allocation", false, type("Allocation", "Definition", PrimitiveType.STRING, "Text Area", 0),
                type("Allocation", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 1));
        cls(env, "Base Data", false, type("Base Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Base Data", "Value is a Quantity", PrimitiveType.BOOLEAN, "Check Box", 1),
                type("Base Data", "Conversion to Differential", PrimitiveType.BOOLEAN, "Check Box", 2));
        classRel(env, "Allocation", "Calculation Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Calculation", "Allocation", ClassRelationship.OK_PARENT);
        classRel(env, "Base Data", "Data", ClassRelationship.INHERIT);
        classRel(env, "Base Data", "Base Data Directory", ClassRelationship.OK_PARENT);
    }

    static void area(WebObjectsTest.Fake env, long id, String name, Object... tsAndValue) {
        env.add(id, name, "Base Data", BASE_DIR);
        for (int i = 0; i + 1 < tsAndValue.length; i += 2) env.sample(id, "Value", (DateTime) tsAndValue[i], (String) tsAndValue[i + 1]);
        unit(env, id, "m²");
        env.rights(id, true, true, true, true);
    }

    @Before
    public void setUp() {
        env = fixture();
        r19Classes(env);
        zone = DateTimeZone.getDefault();
        ctx = new WebObjects.Ctx(env, "de");
        area(env, AREA_EG, "Fläche – Büro EG", day(zone, 2025, 1, 1), "200");
        area(env, AREA_OG, "Fläche – Büro OG", day(zone, 2025, 1, 1), "300", day(zone, 2026, 7, 1), "400");
        area(env, AREA_TOTAL, "Fläche – Verwaltung gesamt", day(zone, 2025, 1, 1), "1000");
        area(env, AREA_LATE, "Fläche – Kantine", day(zone, 2026, 3, 1), "100");
        env.sample(GAS_CLEAN, "Value", day(zone, 2026, 1, 1), "5");
    }

    static String areaBody(String name, long... areas) {
        StringBuilder targets = new StringBuilder();
        String[] names = {"Büro EG", "Büro OG", "Kantine"};
        for (int i = 0; i < areas.length; i++) {
            if (i > 0) targets.append(',');
            targets.append("{\"name\":\"").append(names[i]).append("\",\"area\":").append(areas[i]).append('}');
        }
        return "{" + (name != null ? "\"name\":\"" + name + "\"," : "") + "\"source\":" + GAS + ",\"basis\":\"AREA\",\"total\":" + AREA_TOTAL
                + ",\"targets\":[" + targets + "]}";
    }

    @Test
    public void previewShowsTheShareHistoryAndTheRest() throws Exception {
        JsonNode p = json(WebAllocations.preview(ctx, areaBody(null, AREA_EG, AREA_OG, AREA_LATE)));
        JsonNode og = p.get("shares").get(1);
        assertEquals("Büro OG", og.get("name").asText());
        assertEquals("2025-01-01", og.get("history").get(0).get("validFrom").asText());
        assertEquals(30, og.get("history").get(0).get("percent").asDouble(), 1e-9);
        JsonNode last = og.get("history").get(og.get("history").size() - 1);
        assertEquals("2026-07-01", last.get("validFrom").asText());
        assertEquals(40, last.get("percent").asDouble(), 1e-9);
        JsonNode rest = p.get("rest").get("history");
        assertEquals(50, rest.get(0).get("percent").asDouble(), 1e-9);
        assertEquals(30, rest.get(rest.size() - 1).get("percent").asDouble(), 1e-9);
        assertEquals("Rest / Allgemeinfläche", p.get("rest").get("name").asText());
        assertEquals("MWh", p.get("unit").asText());
        /* the canteen area starts after the first gas value */
        assertEquals(1, p.get("warnings").size());
        assertEquals("AREA_MISSING", p.get("warnings").get(0).get("code").asText());
        assertEquals(0, p.get("problems").size());
        assertEquals(1 + 3 * 2 + 2, p.get("objects").size());
    }

    @Test
    public void createBuildsCalculationsAndRowsAllOrNothing() throws Exception {
        WebEdit.Reply reply = call(store -> WebAllocations.create(ctx, areaBody("Heizung Verwaltung", AREA_EG, AREA_OG), now));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        JsonNode a = json(reply.body);
        assertEquals("OK", a.get("status").asText());
        assertTrue(a.get("canWrite").asBoolean());

        JsonObject umlagen = env.child(env.child(ORG, "Berechnungen").getId(), "Umlagen");
        JsonObject allocation = env.child(umlagen.getId(), "Heizung Verwaltung");
        assertEquals("Allocation", allocation.getJevisClass());
        assertEquals(allocation.getId(), a.get("id").asLong());
        JsonObject calcEg = env.child(allocation.getId(), "Heizung Verwaltung – Büro EG");
        JsonObject calcRest = env.child(allocation.getId(), "Heizung Verwaltung – Rest / Allgemeinfläche");
        assertEquals("#{q} * #{a1} / #{total}", env.latest(calcEg.getId(), "Expression"));
        assertEquals("#{q} * (1 - (#{a1} + #{a2}) / #{total})", env.latest(calcRest.getId(), "Expression"));
        assertEquals("PERIODIC", env.latest(env.child(calcEg.getId(), "q").getId(), "Input Data Type"));
        assertEquals(GAS_CLEAN + ":Value", env.latest(env.child(calcEg.getId(), "q").getId(), "Input Data"));
        assertEquals("NON_PERIODIC", env.latest(env.child(calcEg.getId(), "a2").getId(), "Input Data Type"));
        assertEquals(AREA_TOTAL + ":Value", env.latest(env.child(calcRest.getId(), "total").getId(), "Input Data"));
        assertTrue(env.latest(calcEg.getId(), "Allocation").contains("\"key\":\"t1\""));
        assertEquals("true", env.latest(calcEg.getId(), "Enabled"));

        JsonObject dataDir = env.child(env.child(DATA_DIR, "Umlagen").getId(), "Heizung Verwaltung");
        JsonObject rowEg = env.child(dataDir.getId(), "Gas – Büro EG");
        assertNotNull(rowEg);
        assertNotNull(env.child(dataDir.getId(), "Gas – Rest / Allgemeinfläche"));
        assertEquals("false", env.latest(rowEg.getId(), "Counts to Total"));
        assertEquals("GAS", env.latest(rowEg.getId(), "Medium"));
        assertEquals("MWh", env.settings.get(rowEg.getId() + ":Value").getInputUnit().getLabel());
        JsonObject clean = childOfClass(env, rowEg.getId(), "Clean Data");
        assertEquals("PT15M", env.latest(clean.getId(), "Period"));
        assertEquals("true", env.latest(clean.getId(), "Value is a Quantity"));
        assertEquals("false", env.latest(clean.getId(), "Conversion to Differential"));
        assertEquals(rowEg.getId() + ":Value", env.latest(childOfClass(env, calcEg.getId(), "Output").getId(), "Output"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("allocation-create")));

        /* read: share history per target */
        JsonNode read = json(WebAllocations.read(ctx, allocation.getId()));
        assertEquals(20, read.get("targets").get(0).get("share").get(0).get("percent").asDouble(), 1e-9);
        assertEquals(clean.getId(), read.get("targets").get(0).get("outputClean").asLong());
        assertEquals(40, read.get("rest").get("share").get(1).get("percent").asDouble(), 1e-9);

        /* list */
        JsonNode list = json(WebAllocations.list(ctx, ORG));
        assertEquals(1, list.get("allocations").size());
        assertEquals(2, list.get("allocations").get(0).get("targets").asInt());
        assertTrue(list.get("allocations").get(0).get("rest").asBoolean());

        /* the same name again */
        reply = call(store -> WebAllocations.create(ctx, areaBody("heizung verwaltung", AREA_EG), now));
        assertEquals(400, reply.status);
        assertEquals("NAME_EXISTS", json(reply.body).get("code").asText());

        /* a failure on the way leaves nothing behind */
        env.failCreate.add("Input");
        int before = env.objects.size();
        try {
            call(store -> WebAllocations.create(ctx, areaBody("Zweite", AREA_EG), now));
            fail("expected the failure");
        } catch (IllegalStateException expected) {
            /* rolled back */
        }
        env.failCreate.clear();
        assertNull(env.child(umlagen.getId(), "Zweite"));
        assertTrue(env.objects.size() - before <= 2);
    }

    @Test
    public void sharesOver100AreRefused() throws Exception {
        env.sample(AREA_OG, "Value", day(zone, 2026, 9, 1), "900");
        WebEdit.Reply reply = call(store -> WebAllocations.create(ctx, areaBody("Zu viel", AREA_EG, AREA_OG), now));
        assertEquals(400, reply.status);
        assertEquals("SHARES_OVER_100", json(reply.body).get("code").asText());
        assertTrue(json(reply.body).get("messages").get(0).asText().contains("2026-09-01"));
        assertNull(env.child(ORG, "Berechnungen"));
        JsonNode preview = json(WebAllocations.preview(ctx, areaBody(null, AREA_EG, AREA_OG)));
        assertEquals("SHARES_OVER_100", preview.get("problems").get(0).get("code").asText());
    }

    @Test
    public void percentWithRestAndNewArea() throws Exception {
        String body = "{\"name\":\"Strom Mieter\",\"source\":" + MAIN + ",\"basis\":\"PERCENT\",\"targets\":["
                + "{\"name\":\"Mieter A\",\"percent\":30},{\"name\":\"Mieter B\",\"percent\":45.5}]}";
        WebEdit.Reply reply = call(store -> WebAllocations.create(ctx, body, now));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        JsonNode a = json(reply.body);
        assertEquals(24.5, a.get("rest").get("share").get(0).get("percent").asDouble(), 1e-9);
        assertEquals("#{q} * 45.5 / 100", env.latest(a.get("targets").get(1).get("calc").asLong(), "Expression"));
        assertEquals("#{q} * 24.5 / 100", env.latest(a.get("rest").get("calc").asLong(), "Expression"));
        assertEquals("ELECTRICITY", env.latest(a.get("targets").get(0).get("output").asLong(), "Medium"));

        String full = "{\"name\":\"Voll\",\"source\":" + MAIN + ",\"basis\":\"PERCENT\",\"targets\":[{\"name\":\"A\",\"percent\":60},{\"name\":\"B\",\"percent\":40}]}";
        assertTrue(json(call(store -> WebAllocations.create(ctx, full, now)).body).get("rest").isNull());

        String newArea = "{\"name\":\"Neu\",\"source\":" + GAS + ",\"basis\":\"AREA\",\"total\":" + AREA_TOTAL + ",\"targets\":["
                + "{\"name\":\"Lager\",\"newArea\":{\"name\":\"Lager\",\"value\":250,\"validFrom\":\"2025-01-01\"}}]}";
        reply = call(store -> WebAllocations.create(ctx, newArea, now));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        JsonObject areas = env.child(BASE_DIR, "Flächen");
        JsonObject lager = env.child(areas.getId(), "Fläche – Lager");
        assertEquals("250", env.latest(lager.getId(), "Value"));
        assertEquals("m²", env.settings.get(lager.getId() + ":Value").getInputUnit().getLabel());
        assertEquals(lager.getId(), json(reply.body).get("targets").get(0).get("area").get("id").asLong());
        assertEquals(25, json(reply.body).get("targets").get(0).get("share").get(0).get("percent").asDouble(), 1e-9);
    }

    @Test
    public void newTotalAreaGivesTheRestRow() throws Exception {
        String body = "{\"name\":\"Mit Gesamt\",\"source\":" + GAS + ",\"basis\":\"AREA\",\"totalNew\":{\"name\":\"Werk gesamt\",\"value\":1000,\"validFrom\":\"2025-01-01\"},\"targets\":["
                + "{\"name\":\"Halle\",\"newArea\":{\"name\":\"Halle\",\"value\":600,\"validFrom\":\"2025-01-01\"}}]}";
        JsonNode p = json(WebAllocations.preview(ctx, body));
        assertEquals(40, p.get("rest").get("history").get(0).get("percent").asDouble(), 1e-9);
        boolean listed = false;
        for (JsonNode o : p.get("objects")) listed |= "Fläche – Werk gesamt".equals(o.get("name").asText());
        assertTrue(listed);

        WebEdit.Reply reply = call(store -> WebAllocations.create(ctx, body, now));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        JsonNode a = json(reply.body);
        JsonObject total = env.child(env.child(BASE_DIR, "Flächen").getId(), "Fläche – Werk gesamt");
        assertEquals("1000", env.latest(total.getId(), "Value"));
        assertEquals(total.getId(), a.get("total").get("id").asLong());
        assertEquals(60, a.get("targets").get(0).get("share").get(0).get("percent").asDouble(), 1e-9);
        assertEquals("#{q} * (1 - (#{a1}) / #{total})", env.latest(a.get("rest").get("calc").asLong(), "Expression"));

        String both = "{\"name\":\"Beides\",\"source\":" + GAS + ",\"basis\":\"AREA\",\"total\":" + AREA_TOTAL
                + ",\"totalNew\":{\"name\":\"X\",\"value\":10,\"validFrom\":\"2025-01-01\"},\"targets\":[{\"name\":\"A\",\"area\":" + AREA_TOTAL + "}]}";
        assertEquals(400, call(store -> WebAllocations.create(ctx, both, now)).status);
    }

    @Test
    public void updateAddsRenamesAndRemovesTargets() throws Exception {
        JsonNode a = json(call(store -> WebAllocations.create(ctx, areaBody("Heizung", AREA_EG, AREA_OG), now)).body);
        long id = a.get("id").asLong();
        long ogCalc = a.get("targets").get(1).get("calc").asLong();
        long ogRow = a.get("targets").get(1).get("output").asLong();
        long egCalc = a.get("targets").get(0).get("calc").asLong();
        String version = a.get("version").asText();

        /* EG renamed, OG removed, Kantine added */
        String body = "{\"version\":\"" + version + "\",\"name\":\"Heizung\",\"source\":" + GAS + ",\"basis\":\"AREA\",\"total\":" + AREA_TOTAL
                + ",\"targets\":[{\"key\":\"t1\",\"name\":\"Büro Erdgeschoss\",\"area\":" + AREA_EG + "},{\"name\":\"Kantine\",\"area\":" + AREA_LATE + "}]}";
        WebEdit.Reply conflict = call(store -> WebAllocations.update(ctx, id, body.replace(version, "alt"), now));
        assertEquals(409, conflict.status);
        DateTime later = now.plusMinutes(1);
        WebEdit.Reply reply = call(store -> WebAllocations.update(ctx, id, body, later));
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        JsonNode u = json(reply.body);
        assertEquals("OK", u.get("status").asText());
        assertEquals(2, u.get("targets").size());
        assertEquals("t1", u.get("targets").get(0).get("key").asText());
        assertEquals(egCalc, u.get("targets").get(0).get("calc").asLong());
        assertEquals("t3", u.get("targets").get(1).get("key").asText());
        assertEquals("Heizung – Büro Erdgeschoss", env.object(egCalc).getName());
        assertEquals("Gas – Büro Erdgeschoss", env.object(u.get("targets").get(0).get("output").asLong()).getName());
        assertNotNull(env.object(ogCalc).getDeleteTS());
        assertEquals("Gas – Büro OG (entfernt)", env.object(ogRow).getName());
        assertNull(env.object(ogRow).getDeleteTS());
        assertEquals("#{q} * (1 - (#{a1} + #{a2}) / #{total})", env.latest(u.get("rest").get("calc").asLong(), "Expression"));
        assertEquals(AREA_LATE + ":Value", env.latest(env.child(egCalc, "a2").getId(), "Input Data"));
        assertNotEquals(version, u.get("version").asText());
        assertTrue(env.log.stream().anyMatch(l -> l.contains("allocation-update")));
    }

    @Test
    public void statusAndDelete() throws Exception {
        JsonNode a = json(call(store -> WebAllocations.create(ctx, areaBody("Heizung", AREA_EG, AREA_OG), now)).body);
        long id = a.get("id").asLong();
        long calc = a.get("targets").get(0).get("calc").asLong();
        /* edited in the CC */
        env.sample(calc, "Expression", now.plusMinutes(1), "#{q} * 0.5");
        assertEquals("CHANGED", json(WebAllocations.read(ctx, id)).get("status").asText());
        env.sample(calc, "Expression", now.plusMinutes(2), "#{q} * #{a1} / #{total}");
        assertEquals("OK", json(WebAllocations.read(ctx, id)).get("status").asText());
        env.object(AREA_OG).setDeleteTS("2026-12-25 11:00:00");
        assertEquals("BROKEN", json(WebAllocations.read(ctx, id)).get("status").asText());
        env.object(AREA_OG).setDeleteTS(null);

        String version = a.get("version").asText();
        assertEquals(409, call(store -> WebAllocations.delete(ctx, id, "alt", false)).status);
        long row = a.get("targets").get(0).get("output").asLong();
        assertEquals(204, call(store -> WebAllocations.delete(ctx, id, version, true)).status);
        assertNotNull(env.object(id).getDeleteTS());
        assertNotNull(env.object(row).getDeleteTS());
        assertNotNull(env.object(a.get("dataDir").asLong()).getDeleteTS());
        assertEquals(0, json(WebAllocations.list(ctx, ORG)).get("allocations").size());
    }

    @Test
    public void rightsAndAreas() throws Exception {
        JsonNode areas = json(WebAllocations.areas(ctx, ORG));
        assertEquals(4, areas.get("areas").size());
        assertEquals("m²", areas.get("areas").get(0).get("unit").asText());
        env.sample(BUILDING, "Building Area", day(zone, 2025, 1, 1), "1500");
        env.classes.put("Building", cls(env, "Building", false, type("Building", "Building Area", PrimitiveType.DOUBLE, "Number", 0)));
        areas = json(WebAllocations.areas(ctx, ORG));
        assertEquals(BUILDING, areas.get("suggestions").get(0).get("buildingId").asLong());
        assertEquals(1500, areas.get("suggestions").get(0).get("value").asDouble(), 0);

        env.writable.clear();
        env.creatable.clear();
        env.deletable.clear();
        WebEdit.Reply reply = call(store -> WebAllocations.create(ctx, areaBody("Heizung", AREA_EG), now));
        assertEquals(403, reply.status);
        assertNull(env.child(ORG, "Berechnungen"));
        /* not a quantity row */
        env.sample(WATER_CLEAN, "Value is a Quantity", day(zone, 2021, 1, 1), "false");
        reply = call(store -> WebAllocations.preview(ctx, areaBody(null, AREA_EG).replace(String.valueOf(GAS), String.valueOf(WATER))) != null ? WebEdit.Reply.ok(null) : null);
        assertEquals(400, reply.status);
    }
}
