/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.export;

import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonRelationship;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class PurgePlanTest {

    private final Map<Long, JsonObject> objects = new HashMap<>();
    private final Map<Long, List<Long>> children = new HashMap<>();
    private final Map<Long, Long> parents = new HashMap<>();
    private final List<JsonRelationship> memberships = new ArrayList<>();

    private void object(long id, Long parent, String name, String cls) {
        JsonObject o = new JsonObject();
        o.setId(id);
        o.setName(name);
        o.setJevisClass(cls);
        objects.put(id, o);
        if (parent != null) {
            parents.put(id, parent);
            children.computeIfAbsent(parent, k -> new ArrayList<>()).add(id);
        }
    }

    private void member(long user, long group) {
        JsonRelationship r = new JsonRelationship();
        r.setFrom(user);
        r.setTo(group);
        r.setType(JEVisConstants.ObjectRelationship.MEMBER_READ);
        memberships.add(r);
    }

    /**
     * 1 System / 10 Musterwerk (org) / 11 Daten / 12 Reihe, 13 Verwaltung / 14 Gruppe, 15 Benutzer intern;
     * 20 Andere Organisation / 21 Gruppe B; 30 Benutzer extern exklusiv, 31 Benutzer extern gemischt;
     * 16 im Papierkorb (deleted parent 11)
     */
    private void fixture() {
        object(1, null, "System", "System");
        object(10, 1L, "Musterwerk", "Organization");
        object(11, 10L, "Daten", "Data Directory");
        object(12, 11L, "Reihe", "Data");
        object(13, 10L, "Verwaltung", "Administration Directory");
        object(14, 13L, "Musterwerk – Daten", "Group");
        object(15, 13L, "intern", "User");
        object(20, 1L, "Andere Organisation", "Organization");
        object(21, 20L, "Gruppe B", "Group");
        object(30, 1L, "extern-exklusiv", "User");
        object(31, 1L, "extern-gemischt", "User");
        object(16, null, "Gelöscht", "Data");
        children.computeIfAbsent(11L, k -> new ArrayList<>()).add(16L);
        member(15, 14);
        member(30, 14);
        member(31, 14);
        member(31, 21);
    }

    @Test
    public void subtreeAndExclusiveUsersOnly() {
        fixture();
        PurgePlan plan = PurgePlan.plan(10, objects, children, parents, memberships, Collections.emptySet(), 99);
        assertTrue(plan.allowed());
        assertEquals(new HashSet<>(Arrays.asList(10L, 11L, 12L, 13L, 14L, 15L, 16L)), plan.subtree);
        assertFalse(plan.subtree.contains(20L));
        assertFalse(plan.subtree.contains(1L));
        assertEquals(Arrays.asList(10L, 30L), plan.deleteRoots());
        Map<Long, String> actions = new HashMap<>();
        for (PurgePlan.User u : plan.users) actions.put(u.id, u.action);
        assertEquals("delete", actions.get(15L));
        assertEquals("delete", actions.get(30L));
        assertEquals("keep", actions.get(31L));
        assertEquals(1, plan.groups.size());
        assertEquals(2, plan.groups.get(0).membersOutside);

        plan.check(Arrays.asList(10L, 11L, 12L, 16L, 30L));
        try {
            plan.check(Arrays.asList(10L, 20L));
            fail("object outside the organisation must be refused");
        } catch (IllegalStateException expected) {
            /* 20 is another organisation */
        }
        try {
            plan.check(Collections.singletonList(31L));
            fail("a kept user must not be deleted");
        } catch (IllegalStateException expected) {
            /* 31 has memberships elsewhere */
        }
    }

    @Test
    public void blockers() {
        fixture();
        member(15, 21);
        PurgePlan plan = PurgePlan.plan(10, objects, children, parents, memberships, Collections.singleton(30L), 15);
        Set<String> codes = new HashSet<>();
        for (PurgePlan.Blocker b : plan.blockers) codes.add(b.code);
        assertEquals(Collections.singleton("SELF"), codes);
        /* a Sys Admin outside is never deleted, even if exclusive */
        for (PurgePlan.User u : plan.users) if (u.id == 30L) assertEquals("keep", u.action);

        PurgePlan shared = PurgePlan.plan(10, objects, children, parents, memberships, Collections.emptySet(), 99);
        assertEquals("SHARED_USER", shared.blockers.get(0).code);
        assertFalse(shared.allowed());

        PurgePlan notOrg = PurgePlan.plan(11, objects, children, parents, memberships, Collections.emptySet(), 99);
        assertEquals("NOT_ORGANISATION", notOrg.blockers.get(0).code);
        object(40, null, "Wurzel", "Organization");
        assertEquals("ROOT", PurgePlan.plan(40, objects, children, parents, memberships, Collections.emptySet(), 99).blockers.get(0).code);
    }
}
