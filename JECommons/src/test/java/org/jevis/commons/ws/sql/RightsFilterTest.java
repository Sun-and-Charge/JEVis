/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 *
 * This file is part of JECommons.
 *
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 *
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 *
 * JECommons is part of the JEVis project, see
 * <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.ws.sql;

import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonRelationship;
import org.jevis.commons.ws.sql.tables.ObjectTable;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.util.*;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The set based rights filters of {@link UserRightManagerForWS} and the indexed relationship lookups of
 * {@link SQLDataSource} must give the same results as the former scans over all relationships.
 */
public class RightsFilterTest {

    private static final long USER = 9000L;
    private static final int OBJECTS = 400;
    private static final long[] GROUPS = {9100L, 9101L, 9102L, 9103L};
    private static final List<Long> READ_GROUPS = Arrays.asList(9100L, 9102L);

    private List<JsonObject> objects;
    private SQLDataSource.TrackedList<JsonRelationship> relationships;
    private UserRightManagerForWS um;

    private static JsonObject object(long id, boolean isPublic) {
        JsonObject object = new JsonObject();
        object.setId(id);
        object.setName("o" + id);
        object.setJevisClass("Folder");
        object.setisPublic(isPublic);
        return object;
    }

    private static JsonRelationship rel(long from, long to, int type) {
        JsonRelationship rel = new JsonRelationship();
        rel.setFrom(from);
        rel.setTo(to);
        rel.setType(type);
        return rel;
    }

    @Before
    public void setUp() throws Exception {
        Random random = new Random(4711);
        objects = new ArrayList<>();
        relationships = new SQLDataSource.TrackedList<>();
        for (long id = 1; id <= OBJECTS; id++) {
            objects.add(object(id, random.nextInt(20) == 0));
            if (id > 1) relationships.add(rel(id, 1 + random.nextInt((int) id - 1), JEVisConstants.ObjectRelationship.PARENT));
            int owners = random.nextInt(3);
            for (int i = 0; i < owners; i++) {
                relationships.add(rel(id, GROUPS[random.nextInt(GROUPS.length)], JEVisConstants.ObjectRelationship.OWNER));
            }
        }
        objects.add(object(USER, false));
        for (long group : GROUPS) {
            objects.add(object(group, false));
            relationships.add(rel(group, 1, JEVisConstants.ObjectRelationship.PARENT));
        }
        for (long group : READ_GROUPS) relationships.add(rel(USER, group, JEVisConstants.ObjectRelationship.MEMBER_READ));
        relationships.add(rel(USER, GROUPS[1], JEVisConstants.ObjectRelationship.MEMBER_WRITE));
        relationships.add(rel(5, 5, JEVisConstants.ObjectRelationship.LINK));

        SQLDataSource sql = mock(SQLDataSource.class);
        ObjectTable objectTable = mock(ObjectTable.class);
        when(objectTable.getAllPublicObjects()).thenAnswer(invocation -> {
            List<JsonObject> list = new ArrayList<>();
            for (JsonObject object : objects) if (object.getisPublic()) list.add(object);
            return list;
        });
        when(sql.getObjectTable()).thenReturn(objectTable);
        when(sql.getCurrentUser()).thenReturn(new JEVisUserSQL(sql, "user", USER, false, true));
        when(sql.getRelationships()).thenReturn(relationships);
        when(sql.relationshipVersion()).thenAnswer(invocation -> new SQLDataSource.ListVersion(relationships));

        um = new UserRightManagerForWS(sql, false);
        // memberships normally come from CachedAccessControl, which needs a database
        um.getReadGIDS().clear();
        um.getReadGIDS().addAll(READ_GROUPS);
    }

    /* ------------------------------------------------ the former implementations, as reference */

    private boolean oldIsReadOK(JsonObject obj) {
        if (READ_GROUPS.contains(obj.getId()) || USER == obj.getId()) return true;
        return relationships.stream().anyMatch(r -> r.getType() == JEVisConstants.ObjectRelationship.OWNER
                && r.getFrom() == obj.getId() && READ_GROUPS.contains(r.getTo()));
    }

    private Set<Long> oldFilterList() {
        Set<Long> ids = new TreeSet<>();
        for (JsonObject obj : objects) if (obj.getisPublic() || oldIsReadOK(obj)) ids.add(obj.getId());
        return ids;
    }

    private List<Long> publicIds() {
        List<Long> ids = new ArrayList<>();
        for (JsonObject obj : objects) if (obj.getisPublic()) ids.add(obj.getId());
        return ids;
    }

    private Set<String> oldFilterRelationships() {
        List<Long> visible = new ArrayList<>();
        visible.add(USER);
        visible.addAll(READ_GROUPS);
        for (JsonRelationship r : relationships) {
            if (r.getType() == JEVisConstants.ObjectRelationship.OWNER && READ_GROUPS.contains(r.getTo())) visible.add(r.getFrom());
        }
        visible.addAll(publicIds());
        Set<String> result = new TreeSet<>();
        for (JsonRelationship r : relationships) {
            if (visible.contains(r.getFrom()) && visible.contains(r.getTo())) result.add(r.toString());
        }
        return result;
    }

    private Set<String> oldFilterReadRelationships() {
        List<Long> owned = new ArrayList<>();
        for (JsonRelationship r : relationships) {
            if (r.getType() == JEVisConstants.ObjectRelationship.OWNER && READ_GROUPS.contains(r.getTo())) owned.add(r.getFrom());
        }
        owned.addAll(publicIds());
        Set<String> result = new TreeSet<>();
        for (JsonRelationship r : relationships) {
            if (owned.contains(r.getFrom()) || owned.contains(r.getTo())) result.add(r.toString());
        }
        return result;
    }

    private static Set<Long> ids(Collection<JsonObject> list) {
        Set<Long> ids = new TreeSet<>();
        for (JsonObject obj : list) ids.add(obj.getId());
        return ids;
    }

    private static List<String> strings(Collection<JsonRelationship> list) {
        List<String> result = new ArrayList<>();
        for (JsonRelationship r : list) result.add(r.toString());
        Collections.sort(result);
        return result;
    }

    /* ------------------------------------------------ tests */

    @Test
    public void filterListMatchesFormerScan() {
        Set<Long> expected = oldFilterList();
        assertEquals(expected, ids(um.filterList(objects)));
        assertTrue(expected.contains(USER));
        assertTrue(expected.contains(9100L));
        assertFalse(expected.contains(9101L));
        for (JsonObject obj : objects) {
            assertEquals("object " + obj.getId(), expected.contains(obj.getId()), um.filterObject(obj) != null);
        }
    }

    @Test
    public void filterRelationshipsMatchFormerScan() {
        assertEquals(oldFilterRelationships(), new TreeSet<>(strings(um.filterRelationships(relationships))));
        assertEquals(oldFilterReadRelationships(), new TreeSet<>(strings(um.filterReadRelationships(relationships))));
    }

    @Test
    public void filterListSeesChangesOfTheRelationshipCache() {
        JsonObject hidden = null;
        for (JsonObject obj : objects) {
            if (!oldFilterList().contains(obj.getId())) {
                hidden = obj;
                break;
            }
        }
        assertNotNull(hidden);
        assertFalse(ids(um.filterList(objects)).contains(hidden.getId()));
        // e.g. an object created in the same request gets the owners of its parent
        relationships.add(rel(hidden.getId(), READ_GROUPS.get(0), JEVisConstants.ObjectRelationship.OWNER));
        final long hiddenId = hidden.getId();
        assertTrue(ids(um.filterList(objects)).contains(hiddenId));
        assertEquals(oldFilterList(), ids(um.filterList(objects)));
        // and loses them again, e.g. on a move
        relationships.removeIf(r -> r.getFrom() == hiddenId && r.getType() == JEVisConstants.ObjectRelationship.OWNER);
        assertFalse(ids(um.filterList(objects)).contains(hiddenId));
        assertEquals(oldFilterList(), ids(um.filterList(objects)));
        // read groups changed on the rights manager
        um.getReadGIDS().add(9103L);
        Set<Long> withGroup = ids(um.filterList(objects));
        assertTrue(withGroup.contains(9103L));
        um.getReadGIDS().remove(Long.valueOf(9103L));
        assertFalse(ids(um.filterList(objects)).contains(9103L));
    }

    @Test
    public void indexedRelationshipLookupsMatchScan() throws Exception {
        SQLDataSource ds = new SQLDataSource((Connection) null);
        Field field = SQLDataSource.class.getDeclaredField("allRelationships");
        field.setAccessible(true);
        field.set(ds, relationships);

        // enough lookups that the index is built, then a change and again enough lookups
        for (int round = 0; round < 3; round++) {
            for (long id = 1; id <= OBJECTS + 1; id += 7) {
                for (int check = 0; check < 2; check++) {
                    assertEquals(scan(id, null), strings(ds.getRelationships(id)));
                    assertEquals(scan(id, null), strings(ds.getGroupOwnerRelationships(id)));
                    assertEquals(scan(id, null), strings(ds.getParentRelationships(id)));
                    assertEquals(scan(id, JEVisConstants.ObjectRelationship.OWNER),
                            strings(ds.getRelationships(id, JEVisConstants.ObjectRelationship.OWNER)));
                    assertEquals(scan(id, JEVisConstants.ObjectRelationship.PARENT),
                            strings(ds.getRelationships(id, JEVisConstants.ObjectRelationship.PARENT)));
                }
            }
            assertEquals(scan(5L, null), strings(ds.getRelationships(5L)));
            // changes through the list the data source hands out
            ds.getRelationships().add(rel(8 + round, GROUPS[3], JEVisConstants.ObjectRelationship.OWNER));
            assertEquals(scan(8 + round, JEVisConstants.ObjectRelationship.OWNER),
                    strings(ds.getRelationships(8 + round, JEVisConstants.ObjectRelationship.OWNER)));
            final long removed = 15 + round;
            ds.getRelationships().removeIf(r -> r.getFrom() == removed);
            assertEquals(scan(removed, JEVisConstants.ObjectRelationship.PARENT),
                    strings(ds.getRelationships(removed, JEVisConstants.ObjectRelationship.PARENT)));
            assertEquals(scan(removed, null), strings(ds.getRelationships(removed)));
        }
    }

    private List<String> scan(long id, Integer type) {
        List<String> result = new ArrayList<>();
        for (JsonRelationship r : relationships) {
            if ((r.getFrom() == id || r.getTo() == id) && (type == null || r.getType() == type)) result.add(r.toString());
        }
        Collections.sort(result);
        return result;
    }
}
