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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.api.JEVisConstants.ObjectRelationship;
import org.jevis.commons.classes.JC;
import org.jevis.commons.ws.json.JsonObject;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/**
 * Tender point 14: "Bedienen" released on a single control point ({@link OperationRelease}): who may change it, the
 * group "&lt;point&gt; – Bedienen" (created once, next to the area groups), adding and removing users, the access group.
 */
public class OperationReleaseTest {

    static final long ORG = 10, ADMIN_DIR = 12, GROUP_DIR = 13, USER_DIR = 14, DIR = 40, HEATING = 41, FAN = 42;
    static final long MANAGE = 20, OPERATION = 24, ACCESS = 25;
    static final long BARE = 70, BARE_POINT = 71;
    static final long ME = 100, ERIKA = 101, MAX = 102, OTTO = 103;
    static final ObjectMapper MAPPER = new ObjectMapper();

    private WebAdminTest.Fake env;
    private final Set<Long> executable = new HashSet<>();

    private void member(long user, long group, int... types) {
        for (int type : types) env.rel(user, group, type);
    }

    private static int[] all() {
        return new int[]{ObjectRelationship.MEMBER_READ, ObjectRelationship.MEMBER_WRITE, ObjectRelationship.MEMBER_EXECUTE,
                ObjectRelationship.MEMBER_CREATE, ObjectRelationship.MEMBER_DELETE};
    }

    @Before
    public void setUp() {
        env = new WebAdminTest.Fake();
        env.add(ORG, "Musterwerk", "Organization", null);
        env.add(ADMIN_DIR, "Administration", "Administration Directory", ORG);
        env.add(GROUP_DIR, "Gruppen", "Group Directory", ADMIN_DIR);
        env.add(USER_DIR, "Benutzer", "User Directory", ADMIN_DIR);
        env.add(MANAGE, "Musterwerk – Verwalten", "Group", GROUP_DIR);
        env.add(OPERATION, "Musterwerk – Bedienung", "Group", GROUP_DIR);
        env.add(ACCESS, "Musterwerk – Zugang", "Group", GROUP_DIR);
        env.add(DIR, "Steuerungen", "Control Point Directory", ORG);
        env.add(HEATING, "Heizung – Sollwert", JC.ControlPoint.name, DIR);
        env.add(FAN, "Lüftung – Freigabe", JC.ControlPoint.name, DIR);
        env.add(ME, "verwalter", "User", USER_DIR);
        env.add(ERIKA, "erika", "User", USER_DIR);
        env.add(MAX, "max", "User", USER_DIR);
        env.add(OTTO, "otto", "User", null);
        env.add(BARE, "Kunde ohne Freigaben", "Organization", null);
        env.add(BARE_POINT, "Pumpe", JC.ControlPoint.name, BARE);
        env.rel(ORG, MANAGE, ObjectRelationship.OWNER);
        env.rel(GROUP_DIR, MANAGE, ObjectRelationship.OWNER);
        env.rel(OPERATION, MANAGE, ObjectRelationship.OWNER);
        env.rel(ACCESS, MANAGE, ObjectRelationship.OWNER);
        env.rel(DIR, OPERATION, ObjectRelationship.OWNER);
        env.rel(HEATING, OPERATION, ObjectRelationship.OWNER);
        env.rel(FAN, OPERATION, ObjectRelationship.OWNER);
        /* the caller manages the site; Erika operates via the area */
        member(ME, MANAGE, all());
        member(ERIKA, OPERATION, ObjectRelationship.MEMBER_READ, ObjectRelationship.MEMBER_EXECUTE);
        member(ERIKA, ACCESS, ObjectRelationship.MEMBER_READ);
        /* Max belongs to the site (another area), Otto is outside and unreadable */
        member(MAX, ACCESS, ObjectRelationship.MEMBER_READ);
        env.unreadable.add(OTTO);
    }

    private OperationRelease.Ctx ctx() {
        return new OperationRelease.Ctx(env, o -> env.sysAdmin || executable.contains(o.getId()));
    }

    private WebEdit.Reply put(long point, String users) throws Exception {
        try {
            return OperationRelease.put(ctx(), point, MAPPER.readTree("{\"users\":" + users + "}"));
        } catch (WebEdit.Stop stop) {
            return stop.reply;
        }
    }

    private Map<String, Object> get(long point) throws Exception {
        return OperationRelease.get(ctx(), point);
    }

    private static Object code(WebEdit.Reply reply) {
        return reply.body instanceof Map ? ((Map<?, ?>) reply.body).get("code") : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Long> ids(Object list) {
        List<Long> ids = new ArrayList<>();
        for (Map<String, Object> m : (List<Map<String, Object>>) list) ids.add(((Number) m.get("id")).longValue());
        return ids;
    }

    private List<JsonObject> releaseGroups() {
        List<JsonObject> groups = new ArrayList<>();
        for (JsonObject o : env.objects()) if ("Group".equals(o.getJevisClass()) && o.getName().endsWith("– Bedienen")) groups.add(o);
        return groups;
    }

    private int bits(long user, long group) {
        return WebAdmin.membersOf(env, group).getOrDefault(user, 0);
    }

    @Test
    public void managerReleasesUsersAndTheGroupIsCreatedOnce() throws Exception {
        Map<String, Object> before = get(HEATING);
        assertNull(before.get("group"));
        assertTrue(ids(before.get("users")).isEmpty());
        assertEquals(Collections.singletonList(ERIKA), ids(before.get("viaArea")));
        assertEquals("OPERATE", ((List<Map<String, Object>>) (List<?>) before.get("viaArea")).get(0).get("level"));
        List<Long> candidates = ids(before.get("candidates"));
        assertTrue(candidates.contains(MAX) && candidates.contains(ERIKA));
        assertFalse("managers do not release themselves", candidates.contains(ME));
        assertFalse("unreadable users outside the site", candidates.contains(OTTO));

        WebEdit.Reply first = put(HEATING, "[" + MAX + "]");
        assertEquals(200, first.status);
        List<JsonObject> groups = releaseGroups();
        assertEquals(1, groups.size());
        JsonObject group = groups.get(0);
        assertEquals("Heizung – Sollwert – Bedienen", group.getName());
        assertEquals("next to the area groups", Long.valueOf(GROUP_DIR), env.parent(group.getId()));
        assertTrue("the group owns the point", env.has(HEATING, group.getId(), ObjectRelationship.OWNER));
        assertTrue("managed by Verwalten", env.has(group.getId(), MANAGE, ObjectRelationship.OWNER));
        assertEquals(OperationRelease.RIGHTS, bits(MAX, group.getId()));
        assertEquals(Collections.singletonList(MAX), ids(((Map<?, ?>) first.body).get("users")));
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("CREATE_OBJECT") && l.contains("operation-release")));
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("CREATE_RELATIONSHIP " + MAX + "-" + group.getId() + "-" + ObjectRelationship.MEMBER_EXECUTE)));

        /* a second user: same group */
        assertEquals(200, put(HEATING, "[" + MAX + "," + ERIKA + "]").status);
        assertEquals(1, releaseGroups().size());
        assertEquals(OperationRelease.RIGHTS, bits(ERIKA, group.getId()));

        /* removal removes the membership; the group stays */
        int logged = env.log.size();
        assertEquals(200, put(HEATING, "[" + ERIKA + "]").status);
        assertEquals(0, bits(MAX, group.getId()));
        assertEquals(OperationRelease.RIGHTS, bits(ERIKA, group.getId()));
        assertTrue(env.log.subList(logged, env.log.size()).stream().anyMatch(l -> l.startsWith("DELETE_RELATIONSHIP " + MAX + "-" + group.getId())));
        assertEquals(200, put(HEATING, "[]").status);
        assertEquals(1, releaseGroups().size());
        assertTrue(ids(get(HEATING).get("users")).isEmpty());

        /* another point gets its own group */
        assertEquals(200, put(FAN, "[" + MAX + "]").status);
        assertEquals(2, releaseGroups().size());
    }

    @Test
    public void releasedUsersGetAccessToTheSiteAndLoseItOnlyWithoutOtherReasons() throws Exception {
        env.relationships.removeIf(r -> r.getFrom() == MAX && r.getTo() == ACCESS);
        env.add(104, "lena", "User", USER_DIR);
        long lena = 104;
        assertEquals(200, put(HEATING, "[" + lena + "," + MAX + "]").status);
        assertEquals(1, bits(lena, ACCESS) & 1);
        assertEquals(200, put(FAN, "[" + lena + "]").status);
        /* still released on the fan: access stays */
        assertEquals(200, put(HEATING, "[" + MAX + "]").status);
        assertEquals(1, bits(lena, ACCESS) & 1);
        assertEquals(200, put(FAN, "[]").status);
        assertEquals("no reason left", 0, bits(lena, ACCESS));
        /* Erika keeps the access of her area level */
        assertEquals(200, put(HEATING, "[" + ERIKA + "]").status);
        assertEquals(200, put(HEATING, "[]").status);
        assertEquals(1, bits(ERIKA, ACCESS));
    }

    @Test
    public void onlySysAdminsManagersAndOperationEditorsWhoOperateMayChange() throws Exception {
        /* Erika: only "Bedienen" via the area */
        env.me = ERIKA;
        executable.add(HEATING);
        assertEquals(OperationRelease.CODE_RIGHTS, code(put(HEATING, "[" + MAX + "]")));
        try {
            get(HEATING);
            fail("no release information for operators");
        } catch (WebEdit.Stop stop) {
            assertEquals(403, stop.reply.status);
        }
        assertTrue(releaseGroups().isEmpty());

        /* Max with "Bedienung" = "Bearbeiten": may release when he operates the point himself */
        env.me = MAX;
        member(MAX, OPERATION, ObjectRelationship.MEMBER_READ, ObjectRelationship.MEMBER_WRITE, ObjectRelationship.MEMBER_EXECUTE,
                ObjectRelationship.MEMBER_CREATE);
        executable.clear();
        assertEquals(OperationRelease.CODE_RIGHTS, code(put(HEATING, "[" + ERIKA + "]")));
        executable.add(HEATING);
        assertEquals(200, put(HEATING, "[" + ERIKA + "]").status);
        assertEquals(OperationRelease.CODE_SELF, code(put(HEATING, "[" + ERIKA + "," + MAX + "]")));

        /* a manager with a partial membership in "Verwalten" (no delete right) is no manager */
        env.me = ME;
        env.relationships.removeIf(r -> r.getFrom() == ME && r.getTo() == MANAGE && r.getType() == ObjectRelationship.MEMBER_DELETE);
        assertEquals(OperationRelease.CODE_RIGHTS, code(put(HEATING, "[]")));

        /* Sys Admins always, also for themselves */
        env.sysAdmin = true;
        assertEquals(200, put(HEATING, "[" + ERIKA + "," + ME + "]").status);
        assertEquals(OperationRelease.RIGHTS, bits(ME, releaseGroups().get(0).getId()));
    }

    @Test
    public void refusals() throws Exception {
        assertEquals(OperationRelease.CODE_SELF, code(put(HEATING, "[" + ME + "]")));
        assertEquals(404, put(HEATING, "[" + OTTO + "]").status);
        assertEquals(404, put(HEATING, "[" + ORG + "]").status);
        assertEquals(400, put(HEATING, "[\"x\"]").status);
        assertEquals(404, put(DIR, "[" + MAX + "]").status);
        env.unreadable.add(FAN);
        assertEquals(404, put(FAN, "[" + MAX + "]").status);
        env.interactive = false;
        assertEquals(403, put(HEATING, "[" + MAX + "]").status);
        env.interactive = true;
        /* a site without area groups: set up the sharing first */
        env.sysAdmin = true;
        assertEquals(OperationRelease.CODE_NO_SHARING, code(put(BARE_POINT, "[" + MAX + "]")));
        assertTrue(releaseGroups().isEmpty());
        assertTrue(env.log.isEmpty());
    }

    @Test
    public void releaseGroupNames() {
        assertTrue(OperationRelease.isReleaseGroupName("Heizung – Bedienen"));
        assertTrue(OperationRelease.isReleaseGroupName("Heating - Operate"));
        assertFalse(OperationRelease.isReleaseGroupName("Musterwerk – Bedienung"));
        assertFalse(OperationRelease.isReleaseGroupName(null));
        /* not an area group: the manager rule of E10.0 does not apply to it */
        assertNull(org.jevis.commons.permission.SiteAreas.areaOfGroupName("Heizung – Bedienen"));
    }
}
