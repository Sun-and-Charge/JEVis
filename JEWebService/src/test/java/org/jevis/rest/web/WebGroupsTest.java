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

import java.util.ArrayList;
import java.util.List;

import static org.jevis.rest.web.ResourceWebCo2Test.*;
import static org.jevis.rest.web.WebObjectsTest.cls;
import static org.jevis.rest.web.WebObjectsTest.classRel;
import static org.jevis.rest.web.WebObjectsTest.type;
import static org.junit.Assert.*;

/**
 * Free object groups (R19 part 2) on the fake environment of the CO₂ tests: the organisation holds the counted
 * electricity rows main (kWh) and sub (kWh, below main), the building "Halle 1" a counted electricity row in MWh.
 */
public class WebGroupsTest {

    static final long HALL_DIR = 90, HALL = 91, HALL_CLEAN = 92, AREA_OFFICE = 93;

    WebObjectsTest.Fake env;
    WebObjects.Ctx ctx;
    DateTimeZone zone;
    /** the real clock: the automatic sync of the web endpoints writes at the current time */
    final DateTime now = DateTime.now().withMillisOfSecond(0);

    static void groupClasses(WebObjectsTest.Fake env) {
        WebAllocationsTest.r19Classes(env);
        cls(env, "Object Group", false, type("Object Group", "Definition", PrimitiveType.STRING, "Text Area", 0),
                type("Object Group", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 1));
        cls(env, "Object Group Directory", false);
        classRel(env, "Object Group", "Object Group Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Object Group Directory", "Directory", ClassRelationship.INHERIT);
        classRel(env, "Object Group Directory", "Organization", ClassRelationship.OK_PARENT);
        classRel(env, "Object Group Directory", "Building", ClassRelationship.OK_PARENT);
    }

    @Before
    public void setUp() {
        env = fixture();
        groupClasses(env);
        zone = DateTimeZone.getDefault();
        ctx = new WebObjects.Ctx(env, "de");
        env.add(HALL_DIR, "Daten", "Data Directory", BUILDING);
        row(env, HALL, HALL_CLEAN, "Halle Strom", HALL_DIR, "ELECTRICITY", "MWh", true);
        WebAllocationsTest.area(env, AREA_OFFICE, "Fläche – Büro", day(zone, 2025, 1, 1), "100", day(zone, 2026, 6, 1), "200");
        for (long id : new long[]{HALL_DIR, HALL, HALL_CLEAN}) env.rights(id, true, true, true, true);
    }

    static String body(String name, String members) {
        return "{" + (name != null ? "\"name\":\"" + name + "\"," : "") + "\"medium\":\"ELECTRICITY\",\"unit\":\"kWh\",\"members\":" + members + "}";
    }

    static final String ORG_MEMBER = "[{\"id\":" + ORG + ",\"kind\":\"OBJECT\"}]";

    @Test
    public void previewResolvesCountedRowsWithUnitFactors() throws Exception {
        JsonNode p = json(WebGroups.preview(ctx, body(null, ORG_MEMBER)));
        assertEquals(0, p.get("problems").size());
        List<Long> ids = new ArrayList<>();
        for (JsonNode r : p.get("rows")) ids.add(r.get("id").asLong());
        assertTrue(ids.toString(), ids.contains(MAIN_CLEAN) && ids.contains(SUB_CLEAN) && ids.contains(HALL_CLEAN));
        assertFalse("gas has another medium", ids.contains(GAS_CLEAN));
        for (JsonNode r : p.get("rows")) {
            if (r.get("id").asLong() == HALL_CLEAN) assertEquals(1000, r.get("factor").asDouble(), 0);
        }
        assertEquals("QUARTER_HOURLY", p.get("aggregation").asText());
        assertTrue(p.get("notes").toString().contains("NESTED"));

        /* a row twice counts once */
        p = json(WebGroups.preview(ctx, body(null, "[{\"id\":" + ORG + ",\"kind\":\"OBJECT\"},{\"id\":" + MAIN + ",\"kind\":\"ROW\"}]")));
        assertEquals(3, p.get("rows").size());
        assertTrue(p.get("notes").toString().contains("DUPLICATE"));

        /* water does not convert to kWh */
        p = json(WebGroups.preview(ctx, body(null, "[{\"id\":" + MAIN + ",\"kind\":\"ROW\"},{\"id\":" + WATER + ",\"kind\":\"ROW\"}]")));
        assertEquals("UNITS", p.get("problems").get(0).get("code").asText());
        WebEdit.Reply reply = call(store -> WebGroups.create(ctx, body("Falsch", "[{\"id\":" + MAIN + ",\"kind\":\"ROW\"},{\"id\":" + WATER + ",\"kind\":\"ROW\"}]"), now));
        assertEquals(400, reply.status);
        assertEquals("UNITS", json(reply.body).get("code").asText());
        assertTrue(json(reply.body).get("units").toString().contains("m³"));

        /* an object without medium */
        p = json(WebGroups.preview(ctx, "{\"members\":" + ORG_MEMBER + "}"));
        assertEquals("NO_MEDIUM", p.get("problems").get(0).get("code").asText());
    }

    @Test
    public void createReadSyncAndDelete() throws Exception {
        WebEdit.Reply reply = call(store -> WebGroups.create(ctx, body("Bürogebäude", ORG_MEMBER).replace("}", ",\"area\":" + AREA_OFFICE + "}"), now));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        JsonNode g = json(reply.body);
        assertEquals("OK", g.get("status").asText());
        assertEquals(3, g.get("resolved").size());
        assertEquals(ORG, g.get("scope").asLong());

        JsonObject groups = env.child(ORG, "Gruppen");
        assertEquals("Object Group Directory", groups.getJevisClass());
        JsonObject group = env.child(groups.getId(), "Bürogebäude");
        assertEquals(group.getId(), g.get("id").asLong());
        JsonObject calc = env.child(env.child(env.child(ORG, "Berechnungen").getId(), "Gruppen").getId(), "Gruppe – Bürogebäude");
        String expression = env.latest(calc.getId(), "Expression");
        assertTrue(expression, expression.matches("#\\{x1}.*#\\{x2}.*#\\{x3}.*") && expression.contains("* 1000"));
        assertEquals("QUARTER_HOURLY", env.latest(env.child(calc.getId(), "x1").getId(), "Aggregation Period"));
        JsonObject row = env.child(env.child(DATA_DIR, "Gruppen").getId(), "Gruppe – Bürogebäude");
        assertEquals(row.getId(), g.get("output").asLong());
        assertEquals("false", env.latest(row.getId(), "Counts to Total"));
        assertEquals("ELECTRICITY", env.latest(row.getId(), "Medium"));
        assertEquals("kWh", env.settings.get(row.getId() + ":Value").getInputUnit().getLabel());
        assertTrue(env.log.stream().anyMatch(l -> l.contains("group-create")));

        /* the sum row itself does not count, so a second resolution finds the same rows */
        assertEquals("OK", json(WebGroups.read(ctx, group.getId())).get("status").asText());

        /* counts-to-total through the web app: the group follows at once */
        WebEdit.Reply counts = call(store -> ResourceWebCo2.countsToTotal(ctx, SUB, "{\"value\":false}"));
        assertEquals(200, counts.status);
        JsonNode read = json(WebGroups.read(ctx, group.getId()));
        assertEquals("OK", read.get("status").asText());
        assertEquals(2, read.get("resolved").size());
        assertFalse(env.latest(calc.getId(), "Expression").contains("x3"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("group-sync")));

        /* a change in the CC is seen on the next read */
        env.sample(SUB, "Counts to Total", now.plusMinutes(5), "true");
        read = json(WebGroups.read(ctx, group.getId()));
        assertEquals("CHANGED", read.get("status").asText());
        assertEquals("[" + SUB_CLEAN + "]", read.get("added").toString());
        String version = read.get("version").asText();
        assertEquals(409, call(store -> WebGroups.sync(ctx, group.getId(), "{\"version\":\"alt\"}", now)).status);
        reply = call(store -> WebGroups.sync(ctx, group.getId(), "{\"version\":\"" + version + "\"}", now.plusMinutes(6)));
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        assertEquals("OK", json(reply.body).get("status").asText());

        /* list */
        JsonNode list = json(WebGroups.list(ctx, ORG));
        assertEquals(1, list.get("groups").size());
        assertEquals(3, list.get("groups").get(0).get("rows").asInt());

        /* update: name and members */
        String v2 = json(reply.body).get("version").asText();
        reply = call(store -> WebGroups.update(ctx, group.getId(), "{\"version\":\"" + v2 + "\",\"name\":\"Verwaltung\",\"medium\":\"ELECTRICITY\",\"unit\":\"MWh\","
                + "\"members\":[{\"id\":" + MAIN + ",\"kind\":\"ROW\"}]}", now.plusMinutes(7)));
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        assertEquals("Gruppe – Verwaltung", env.object(calc.getId()).getName());
        assertEquals("#{x1} * 0.001", env.latest(calc.getId(), "Expression"));
        assertEquals("MWh", env.settings.get(row.getId() + ":Value").getInputUnit().getLabel());
        assertEquals("Verwaltung", group.getName());

        /* delete: group and calculation to the bin, the row stays */
        String v3 = json(reply.body).get("version").asText();
        assertEquals(204, call(store -> WebGroups.delete(ctx, group.getId(), v3, false)).status);
        assertNotNull(group.getDeleteTS());
        assertNotNull(env.object(calc.getId()).getDeleteTS());
        assertNull(env.object(row.getId()).getDeleteTS());
    }

    @Test
    public void compareTwoGroups() throws Exception {
        /* last year (no running month), the area changes in June */
        int year = now.getYear() - 1;
        env.sample(AREA_OFFICE, "Value", day(zone, year, 1, 1), "100");
        env.sample(AREA_OFFICE, "Value", day(zone, year, 6, 1), "200");
        for (int m = 1; m <= 12; m++) {
            env.sample(MAIN_CLEAN, "Value", day(zone, year - 1, m, 2), "10");
            env.sample(MAIN_CLEAN, "Value", day(zone, year, m, 2), "8");
            env.sample(HALL_CLEAN, "Value", day(zone, year, m, 2), "1");
        }
        long office = json(call(store -> WebGroups.create(ctx, body("Büro", "[{\"id\":" + MAIN + ",\"kind\":\"ROW\"}]").replace("}", ",\"area\":" + AREA_OFFICE + "}"), now)).body).get("id").asLong();
        long hall = json(call(store -> WebGroups.create(ctx, body("Halle", "[{\"id\":" + BUILDING + ",\"kind\":\"OBJECT\"}]"), now)).body).get("id").asLong();
        WebEdit.Reply bad = call(store -> WebEdit.Reply.ok(WebGroups.compare(ctx, "{\"groupIds\":[" + office + "],\"year\":2025,\"kind\":\"CONSUMPTION\"}")));
        assertEquals(400, bad.status);

        JsonNode c = json(WebGroups.compare(ctx, "{\"groupIds\":[" + office + "," + hall + "],\"year\":" + year + ",\"kind\":\"CONSUMPTION\",\"perArea\":true}"));
        assertEquals("kWh", c.get("unit").asText());
        JsonNode o = c.get("groups").get(0);
        JsonNode jan = o.get("months").get(0);
        assertEquals(8, jan.get("actual").asDouble(), 1e-9);
        assertEquals(10, jan.get("previousYear").asDouble(), 1e-9);
        assertEquals(-20, jan.get("deltaPreviousPct").asDouble(), 1e-9);
        assertEquals(0.08, jan.get("perArea").asDouble(), 1e-9);
        assertEquals(0.04, o.get("months").get(6).get("perArea").asDouble(), 1e-9);
        assertTrue(o.get("months").get(11).get("status").isNull());
        assertEquals(96, o.get("year").get("actual").asDouble(), 1e-9);
        assertEquals(5 * 0.08 + 7 * 0.04, o.get("year").get("perArea").asDouble(), 1e-9);
        JsonNode h = c.get("groups").get(1);
        assertEquals(1000, h.get("months").get(0).get("actual").asDouble(), 1e-9);
        assertTrue(h.get("months").get(0).get("previousYear").isNull());
        assertTrue(c.get("notes").toString(), c.get("notes").toString().contains("Halle: keine Fläche"));
    }

    @Test
    public void rightsAndHiddenMembers() throws Exception {
        long id = json(call(store -> WebGroups.create(ctx, body("Büro", "[{\"id\":" + MAIN + ",\"kind\":\"ROW\"},{\"id\":" + HALL + ",\"kind\":\"ROW\"}]"), now)).body).get("id").asLong();
        env.unreadable.add(HALL);
        JsonNode read = json(WebGroups.read(ctx, id));
        assertEquals(1, read.get("hiddenMembers").asInt());
        assertEquals(1, read.get("members").size());
        assertFalse(read.get("canWrite").asBoolean());
        WebEdit.Reply reply = call(store -> WebGroups.update(ctx, id, "{\"version\":\"" + read.get("version").asText() + "\",\"name\":\"X\",\"members\":[{\"id\":" + MAIN + ",\"kind\":\"ROW\"}]}", now));
        assertEquals(403, reply.status);

        env.unreadable.clear();
        env.writable.clear();
        env.creatable.clear();
        env.deletable.clear();
        reply = call(store -> WebGroups.create(ctx, body("Neu", ORG_MEMBER), now));
        assertEquals(403, reply.status);
    }
}
