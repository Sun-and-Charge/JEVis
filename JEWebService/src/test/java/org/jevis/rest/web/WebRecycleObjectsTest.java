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
import org.jevis.api.JEVisException;
import org.jevis.commons.ws.json.JsonI18nClass;
import org.jevis.commons.ws.json.JsonObject;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.FakeEditStore.json;
import static org.jevis.rest.web.WebObjectsTest.cls;
import static org.jevis.rest.web.WebObjectsTest.classRel;
import static org.junit.Assert.*;

/**
 * The recycle bin of the web app for all objects (kind {@code objects}); neutral test data.
 */
public class WebRecycleObjectsTest {

    static final long ROOT = 1, ORG = 10, DIR = 11, ARCHIVE = 12, USER = 70;
    static final long METER_A = 20, CLEAN_A = 21, CLEAN_B = 22, OLD_DIR = 30, METER_B = 31, METER_C = 32;
    static final long SECRET = 40, LIVE = 50;

    interface Call {
        WebEdit.Reply apply() throws Exception;
    }

    private WebObjectsTest.Fake env;
    private WebObjects.Ctx ctx;

    private JsonObject deleted(long id, String name, String jevisClass, Long parent, String time) {
        JsonObject object = env.add(id, name, jevisClass, parent);
        object.setDeleteTS(time.substring(0, 10));
        object.setDeleted(time);
        object.setDeletedBy(USER);
        return object;
    }

    /**
     * "Musterwerk" (10) with the data directories "Messwerte" (11) and "Archiv" (12). In the bin: "Zähler A" (20, from
     * 11) with the clean data rows 21 and 22 deleted with it; the directory "Alter Ordner" (30, from 11, newest) with
     * "Zähler B" (31) deleted with it; "Zähler C" (32, deleted from 30 before 30 itself, oldest); the unreadable
     * "Geheim" (40). "Live" (50) is not deleted.
     */
    @Before
    public void setUp() {
        env = new WebObjectsTest.Fake();
        for (String c : Arrays.asList("System", "Directory", "Organization", "Data Directory", "Data", "Clean Data", "User")) {
            cls(env, c, false);
        }
        classRel(env, "Data Directory", "Directory", ClassRelationship.INHERIT);
        classRel(env, "Data Directory", "Organization", ClassRelationship.OK_PARENT);
        classRel(env, "Organization", "System", ClassRelationship.OK_PARENT);
        classRel(env, "Data", "Data Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Clean Data", "Data", ClassRelationship.OK_PARENT);
        JsonI18nClass dataI18n = new JsonI18nClass();
        dataI18n.setJevisclass("Data");
        dataI18n.getNames().put("de", "Daten");
        env.i18n.add(dataI18n);

        env.add(ROOT, "System", "System", null);
        env.add(ORG, "Musterwerk", "Organization", ROOT);
        env.add(DIR, "Messwerte", "Data Directory", ORG);
        env.add(ARCHIVE, "Archiv", "Data Directory", ORG);
        env.add(USER, "max.muster", "User", ROOT);
        env.add(LIVE, "Live", "Data", DIR);
        deleted(METER_A, "Zähler A", "Data", null, "2026-11-20T10:00:00.000+01:00");
        deleted(CLEAN_A, "Bereinigt A", "Clean Data", METER_A, "2026-11-20T10:00:00.000+01:00");
        deleted(CLEAN_B, "Bereinigt B", "Clean Data", METER_A, "2026-11-20T10:00:00.000+01:00");
        deleted(OLD_DIR, "Alter Ordner", "Data Directory", null, "2026-11-21T10:00:00.000+01:00");
        deleted(METER_B, "Zähler B", "Data", OLD_DIR, "2026-11-21T10:00:00.000+01:00");
        deleted(METER_C, "Zähler C", "Data", null, "2026-11-19T10:00:00.000+01:00");
        deleted(SECRET, "Geheim", "Data", null, "2026-11-22T10:00:00.000+01:00");
        env.deletedParents.put(METER_A, new ArrayList<>(Collections.singletonList(DIR)));
        env.deletedParents.put(OLD_DIR, new ArrayList<>(Collections.singletonList(DIR)));
        env.deletedParents.put(METER_C, new ArrayList<>(Collections.singletonList(OLD_DIR)));
        env.deletedParents.put(SECRET, new ArrayList<>(Collections.singletonList(DIR)));
        env.unreadable.addAll(Arrays.asList(SECRET, USER));
        env.deletable.addAll(Arrays.asList(METER_A, OLD_DIR, METER_C, CLEAN_A, SECRET, LIVE));
        ctx = new WebObjects.Ctx(env, "de");
    }

    private static int status(Call call) throws Exception {
        try {
            return call.apply().status;
        } catch (WebEdit.Stop stop) {
            return stop.reply.status;
        }
    }

    private JsonNode list(String q, Integer limit, Integer offset) throws Exception {
        WebEdit.Reply reply = WebRecycleObjects.list(ctx, q, limit, offset);
        assertEquals(200, reply.status);
        return json(reply);
    }

    private static List<Long> ids(JsonNode list) {
        List<Long> ids = new ArrayList<>();
        list.get("items").forEach(entry -> ids.add(entry.get("id").asLong()));
        return ids;
    }

    private static JsonNode byId(JsonNode list, long id) {
        for (JsonNode entry : list.get("items")) {
            if (entry.get("id").asLong() == id) return entry;
        }
        return null;
    }

    // ---------------------------------------------------------------- list

    @Test
    public void listsOnlyReadableRootsNewestFirst() throws Exception {
        JsonNode list = list(null, null, null);
        assertEquals(Arrays.asList(OLD_DIR, METER_A, METER_C), ids(list));
        assertEquals(3, list.get("total").asInt());
        assertEquals(WebRecycleObjects.DEFAULT_LIMIT, list.get("limit").asInt());
    }

    @Test
    public void entryHasClassPlaceSubtreeAndRights() throws Exception {
        JsonNode meter = byId(list(null, null, null), METER_A);
        assertEquals("Zähler A", meter.get("name").asText());
        assertEquals("objects", meter.get("kind").asText());
        assertEquals("Data", meter.get("jevisClass").asText());
        assertEquals("Daten", meter.get("classLabel").asText());
        assertEquals(2, meter.get("subtreeCount").asInt());
        assertEquals("System / Musterwerk / Messwerte", meter.get("path").asText());
        assertEquals(DIR, meter.get("parentId").asLong());
        assertEquals(DIR, meter.get("openAt").asLong());
        assertFalse(meter.get("parentGone").asBoolean());
        assertEquals("2026-11-20T10:00:00.000+01:00", meter.get("deletedAt").asText());
        assertEquals("max.muster", meter.get("deletedBy").asText());
        assertTrue(meter.get("canRestore").asBoolean());
        assertTrue(meter.get("canDeleteForever").asBoolean());

        assertEquals(1, byId(list(null, null, null), OLD_DIR).get("subtreeCount").asInt());
    }

    @Test
    public void originalPlaceInTheBinIsGoneAndTheTreeOpensAboveIt() throws Exception {
        JsonNode meter = byId(list(null, null, null), METER_C);
        assertTrue(meter.get("parentGone").asBoolean());
        assertTrue(meter.get("path").isNull());
        assertTrue(meter.get("parentId").isNull());
        assertEquals(DIR, meter.get("openAt").asLong());
        assertEquals(0, meter.get("subtreeCount").asInt());
    }

    @Test
    public void searchesNamesAndIdsAndPages() throws Exception {
        assertEquals(Arrays.asList(METER_A, METER_C), ids(list("zähler", null, null)));
        assertEquals(Collections.singletonList(OLD_DIR), ids(list(" 30 ", null, null)));
        assertTrue(ids(list("Bereinigt", null, null)).isEmpty());
        JsonNode page = list(null, 1, 1);
        assertEquals(Collections.singletonList(METER_A), ids(page));
        assertEquals(3, page.get("total").asInt());
        assertTrue(ids(list(null, 10, 5)).isEmpty());
    }

    @Test
    public void listUsesTheClassNameWithoutTranslation() throws Exception {
        assertEquals("Data Directory", byId(list(null, null, null), OLD_DIR).get("classLabel").asText());
    }

    // ---------------------------------------------------------------- restore

    @Test
    public void restoresToTheOriginalPlace() throws Exception {
        WebEdit.Reply reply = WebRecycleObjects.restore(ctx, METER_A, null);
        assertEquals(200, reply.status);
        JsonNode json = json(reply);
        assertEquals(DIR, json.get("parentId").asLong());
        assertEquals("objects", json.get("kind").asText());
        assertEquals("System / Musterwerk / Messwerte", json.get("path").asText());
        assertEquals(Long.valueOf(DIR), env.parents.get(METER_A));
        assertFalse(WebObjects.deleted(env.object(METER_A)));
        assertEquals(Collections.singletonList("UPDATE_OBJECT restore 20:Zähler A|web:recycle-restore"), env.log);
    }

    @Test
    public void goneOriginalPlaceNeedsATarget() throws Exception {
        WebEdit.Reply reply = WebRecycleObjects.restore(ctx, METER_C, "{}");
        assertEquals(409, reply.status);
        assertTrue(json(reply).get("parentGone").asBoolean());
        assertTrue(env.log.isEmpty());
    }

    @Test
    public void restoresBelowAChosenObject() throws Exception {
        env.creatable.add(ARCHIVE);
        WebEdit.Reply reply = WebRecycleObjects.restore(ctx, METER_C, "{\"parent\":12}");
        assertEquals(200, reply.status);
        assertEquals(ARCHIVE, json(reply).get("parentId").asLong());
        assertEquals("System / Musterwerk / Archiv", json(reply).get("path").asText());
        assertEquals(Long.valueOf(ARCHIVE), env.parents.get(METER_C));
    }

    @Test
    public void chosenTargetNeedsOkParentAndTheCreateRight() throws Exception {
        env.creatable.add(ORG);
        assertEquals(400, status(() -> WebRecycleObjects.restore(ctx, METER_C, "{\"parent\":10}")));
        assertEquals(403, status(() -> WebRecycleObjects.restore(ctx, METER_C, "{\"parent\":12}")));
        assertTrue(env.log.isEmpty());
        assertTrue(WebObjects.deleted(env.object(METER_C)));
    }

    @Test
    public void chosenTargetMustBeReadableAndLive() throws Exception {
        env.creatable.addAll(Arrays.asList(OLD_DIR, USER));
        env.unreadable.add(ARCHIVE);
        env.creatable.add(ARCHIVE);
        for (long parent : new long[]{OLD_DIR, ARCHIVE, 999}) {
            assertEquals("parent " + parent, 404, status(() -> WebRecycleObjects.restore(ctx, METER_C, "{\"parent\":" + parent + "}")));
        }
        assertTrue(env.log.isEmpty());
    }

    @Test
    public void onlyReadableBinRootsAreRestored() throws Exception {
        for (long id : new long[]{CLEAN_A, SECRET, LIVE, 999}) {
            assertEquals("object " + id, 404, status(() -> WebRecycleObjects.restore(ctx, id, null)));
        }
        assertTrue(env.log.isEmpty());
    }

    @Test
    public void restoreNeedsTheDeleteRightAndALogin() throws Exception {
        env.deletable.remove(METER_A);
        assertEquals(403, status(() -> WebRecycleObjects.restore(ctx, METER_A, null)));
        env.deletable.add(METER_A);
        env.interactive = false;
        assertEquals(403, status(() -> WebRecycleObjects.restore(ctx, METER_A, null)));
        assertTrue(env.log.isEmpty());
    }

    @Test
    public void invalidParentIsRejected() throws Exception {
        assertEquals(400, status(() -> WebRecycleObjects.restore(ctx, METER_A, "{\"parent\":\"x\"}")));
    }

    @Test
    public void conflictOfTheDatabaseIsParentGone() throws Exception {
        /* the database refuses: 409 from SQLDataSource.restoreObject */
        WebObjects.Env refusing = (WebObjects.Env) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebObjects.Env.class}, (proxy, method, args) -> {
                    if (method.getName().equals("restore")) throw new JEVisException("The original parent no longer exists", 409);
                    try {
                        return method.invoke(env, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        WebEdit.Reply reply = WebRecycleObjects.restore(new WebObjects.Ctx(refusing, "de"), METER_A, null);
        assertEquals(409, reply.status);
        assertTrue(json(reply).get("parentGone").asBoolean());
        assertTrue(env.log.isEmpty());
    }

    // ---------------------------------------------------------------- delete forever

    @Test
    public void deletesBinRootsForGood() throws Exception {
        assertEquals(204, WebRecycleObjects.delete(ctx, METER_A).status);
        assertEquals(Collections.singletonList(METER_A), env.deletedForever);
        assertEquals(Collections.singletonList("DELETE_OBJECT 20:Zähler A|web:recycle-delete"), env.log);
    }

    @Test
    public void deleteForeverNeedsTheDeleteRightAndABinRoot() throws Exception {
        env.deletable.remove(METER_C);
        assertEquals(403, status(() -> WebRecycleObjects.delete(ctx, METER_C)));
        for (long id : new long[]{CLEAN_A, SECRET, LIVE, 999}) {
            assertEquals("object " + id, 404, status(() -> WebRecycleObjects.delete(ctx, id)));
        }
        assertTrue(env.deletedForever.isEmpty());
        assertTrue(env.log.isEmpty());
    }
}
