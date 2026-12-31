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

import org.jevis.api.JEVisConstants.ObjectRelationship;
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonRelationship;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/** E10.1 web administration of users, groups and site sharing with a fake environment; neutral test data. */
public class WebAdminTest {

    static final long ORG = 10, HALL = 11, ADMIN_DIR = 12, GROUP_DIR = 13, USER_DIR = 14, OTHER_DIR = 30;
    static final long MANAGE = 20, VIEW = 21, FOREIGN = 22, EMPTY = 23;
    static final long ME = 100, ERIKA = 101, MAX = 102;

    static final class Fake implements WebAdmin.Env {
        long me = ME;
        boolean sysAdmin;
        boolean interactive = true;
        final Map<Long, JsonObject> objects = new LinkedHashMap<>();
        final List<JsonRelationship> relationships = new ArrayList<>();
        final Set<Long> unreadable = new HashSet<>();
        final Set<Long> writable = new HashSet<>();
        final Set<Long> creatable = new HashSet<>();
        final Set<Long> deletable = new HashSet<>();
        final Map<Long, Map<String, String>> attributes = new HashMap<>();
        final List<String> written = new ArrayList<>();
        final List<String> log = new ArrayList<>();
        /** the server's full view of whether a site uses areas (null: unknown) */
        Boolean usesAreasFull;

        @Override
        public Boolean usesAreas(long siteId) {
            return usesAreasFull;
        }
        final Set<Long> recycled = new HashSet<>();
        final Set<Integer> failingTypes = new HashSet<>();
        long nextId = 1000;

        JsonObject add(long id, String name, String jevisClass, Long parent) {
            JsonObject object = new JsonObject();
            object.setId(id);
            object.setName(name);
            object.setJevisClass(jevisClass);
            objects.put(id, object);
            if (parent != null) rel(id, parent, ObjectRelationship.PARENT);
            return object;
        }

        void rel(long from, long to, int type) {
            JsonRelationship rel = new JsonRelationship();
            rel.setFrom(from);
            rel.setTo(to);
            rel.setType(type);
            relationships.add(rel);
        }

        boolean has(long from, long to, int type) {
            for (JsonRelationship rel : relationships) {
                if (rel.getFrom() == from && rel.getTo() == to && rel.getType() == type) return true;
            }
            return false;
        }

        @Override
        public long userId() {
            return me;
        }

        @Override
        public boolean sysAdmin() {
            return sysAdmin;
        }

        @Override
        public boolean interactive() {
            return interactive;
        }

        @Override
        public Collection<JsonObject> objects() {
            return objects.values();
        }

        @Override
        public JsonObject object(long id) {
            return objects.get(id);
        }

        @Override
        public Long parent(long id) {
            for (JsonRelationship rel : relationships) {
                if (rel.getFrom() == id && rel.getType() == ObjectRelationship.PARENT) return rel.getTo();
            }
            return null;
        }

        @Override
        public boolean canRead(JsonObject object) {
            return sysAdmin || !unreadable.contains(object.getId());
        }

        @Override
        public boolean canWrite(JsonObject object) {
            return sysAdmin || writable.contains(object.getId());
        }

        @Override
        public boolean canCreate(JsonObject parent, String jevisClass) {
            return sysAdmin || creatable.contains(parent.getId());
        }

        @Override
        public boolean canDelete(JsonObject object) {
            return sysAdmin || deletable.contains(object.getId());
        }

        @Override
        public List<JsonRelationship> relationships() {
            return relationships;
        }

        @Override
        public Map<String, String> userAttributes(long id) {
            return new HashMap<>(attributes.getOrDefault(id, Collections.emptyMap()));
        }

        @Override
        public boolean hasMfa(long userId) {
            return userId == ERIKA;
        }

        @Override
        public void setAttribute(JsonObject object, String attribute, int primitiveType, String value) {
            written.add(object.getId() + ":" + attribute + ":" + primitiveType);
            if (!WebAdmin.ATTRIBUTE_PASSWORD.equals(attribute)) {
                attributes.computeIfAbsent(object.getId(), k -> new HashMap<>()).put(attribute, value);
            }
        }

        @Override
        public JsonObject create(long parent, String jevisClass, String name, Map<String, String> localNames) {
            long id = nextId++;
            JsonObject created = add(id, name, jevisClass, parent);
            /* owners of the parent are copied (as ObjectTable.insertObject) */
            for (JsonRelationship owner : new ArrayList<>(relationships)) {
                if (owner.getType() == ObjectRelationship.OWNER && owner.getFrom() == parent) {
                    rel(id, owner.getTo(), ObjectRelationship.OWNER);
                }
            }
            if (writable.contains(parent)) writable.add(id);
            if (creatable.contains(parent)) creatable.add(id);
            return created;
        }

        @Override
        public void rename(JsonObject object, String name) {
            object.setName(name);
        }

        @Override
        public void recycle(JsonObject object) {
            recycled.add(object.getId());
        }

        @Override
        public void deleteObject(JsonObject object) {
            objects.remove(object.getId());
        }

        @Override
        public void addRelationship(long from, long to, int type) throws Exception {
            if (failingTypes.contains(type)) throw new Exception("database error");
            /* the relationship table has a unique key */
            for (JsonRelationship rel : relationships) {
                if (rel.getFrom() == from && rel.getTo() == to && rel.getType() == type) throw new Exception("Could not create the relationship");
            }
            rel(from, to, type);
        }

        @Override
        public boolean removeRelationship(long from, long to, int type) {
            return relationships.removeIf(rel -> rel.getFrom() == from && rel.getTo() == to && rel.getType() == type);
        }

        @Override
        public void resetMfa(long userId) {
            written.add(userId + ":mfa-reset");
        }

        @Override
        public void log(SQLDataSource.LOG_EVENT event, String details) {
            log.add(event + " " + details);
        }
    }

    private Fake env;

    @Before
    public void setUp() {
        env = new Fake();
        env.add(ORG, "Musterwerk", "Organization", null);
        env.add(HALL, "Halle Nord", "Building", ORG);
        env.add(ADMIN_DIR, "Administration", "Administration Directory", ORG);
        env.add(GROUP_DIR, "Gruppen", "Group Directory", ADMIN_DIR);
        env.add(USER_DIR, "Benutzer", "User Directory", ADMIN_DIR);
        env.add(OTHER_DIR, "Andere Gruppen", "Group Directory", null);
        env.add(MANAGE, "Musterwerk – Verwalten", "Group", GROUP_DIR);
        env.add(VIEW, "Musterwerk – Ansehen", "Group", GROUP_DIR);
        env.add(EMPTY, "Leer", "Group", GROUP_DIR);
        env.add(FOREIGN, "Fremde Gruppe", "Group", OTHER_DIR);
        env.add(ME, "verwalter", "User", USER_DIR);
        env.add(ERIKA, "erika", "User", USER_DIR);
        env.add(MAX, "max", "User", USER_DIR);
        env.attributes.put(ME, new HashMap<>(Map.of("Enabled", "true", "First Name", "Vera", "Last Name", "Walter")));
        env.attributes.put(ERIKA, new HashMap<>(Map.of("Enabled", "true", "First Name", "Erika", "Last Name", "Muster", "E-Mail", "erika@example.com")));
        env.attributes.put(MAX, new HashMap<>(Map.of("Enabled", "true")));
        /* the caller manages the site: all rights on MANAGE, only read on VIEW */
        for (int type = ObjectRelationship.MEMBER_READ; type <= ObjectRelationship.MEMBER_DELETE; type++) env.rel(ME, MANAGE, type);
        env.rel(ME, VIEW, ObjectRelationship.MEMBER_READ);
        env.rel(ERIKA, VIEW, ObjectRelationship.MEMBER_READ);
        env.rel(ERIKA, FOREIGN, ObjectRelationship.MEMBER_READ);
        env.rel(ORG, MANAGE, ObjectRelationship.OWNER);
        env.writable.addAll(Arrays.asList(ORG, HALL, ADMIN_DIR, GROUP_DIR, USER_DIR, MANAGE, VIEW, EMPTY, ME, ERIKA, MAX));
        env.creatable.addAll(Arrays.asList(ORG, ADMIN_DIR, GROUP_DIR, USER_DIR));
        env.deletable.addAll(Arrays.asList(VIEW, EMPTY));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object body) {
        return (Map<String, Object>) body;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object body) {
        return (List<Map<String, Object>>) body;
    }

    private static WebEdit.Reply call(WebEdit.Action action) throws Exception {
        return WebEdit.call(null, action);
    }

    private String version(long user) throws Exception {
        return WebAdmin.userVersion(env, env.object(user));
    }

    // ---------------------------------------------------------------- scope

    @Test
    public void scopeListsSitesWithDirectoriesAndManageFlag() {
        Map<String, Object> scope = WebAdmin.scope(env);
        assertEquals(false, scope.get("sysAdmin"));
        List<Map<String, Object>> sites = list(scope.get("sites"));
        assertEquals(2, sites.size());
        /* in tree order: the organisation before the hall below it */
        Map<String, Object> org = sites.get(0);
        Map<String, Object> hall = sites.get(1);
        assertEquals("Halle Nord", hall.get("name"));
        assertNull(hall.get("groupDirectory"));
        assertEquals(false, hall.get("canManage"));
        assertEquals(GROUP_DIR, map(org.get("groupDirectory")).get("id"));
        assertEquals(USER_DIR, map(org.get("userDirectory")).get("id"));
        assertEquals(true, org.get("canManage"));

        env.writable.remove(GROUP_DIR);
        env.creatable.remove(USER_DIR);
        Map<String, Object> reduced = list(WebAdmin.scope(env).get("sites")).get(1);
        assertEquals(false, reduced.get("canManage"));
        assertNull(reduced.get("userDirectory"));
    }

    @Test
    public void managesSomethingForNavigation() {
        assertTrue(WebAdmin.managesSomething(true, Collections.emptyList(), o -> false));
        assertTrue(WebAdmin.managesSomething(false, env.objects(), env::canWrite));
        assertFalse(WebAdmin.managesSomething(false, env.objects(), o -> o.getJevisClass().equals("Group")));
    }

    // ---------------------------------------------------------------- users

    @Test
    public void listsUsersWithGroupsAndFilters() throws Exception {
        env.unreadable.add(FOREIGN);
        List<Map<String, Object>> users = WebAdmin.users(env, "muster", null);
        assertEquals(1, users.size());
        Map<String, Object> erika = users.get(0);
        assertEquals("erika", erika.get("account"));
        assertEquals("erika@example.com", erika.get("email"));
        assertEquals(true, erika.get("mfa"));
        assertEquals(false, erika.get("sysAdmin"));
        List<Map<String, Object>> groups = list(erika.get("groups"));
        assertEquals(1, groups.size());
        assertEquals(Collections.singletonList("READ"), groups.get(0).get("rights"));
        assertNotNull(erika.get("version"));
        assertFalse(erika.containsKey("password"));
        assertEquals(3, WebAdmin.users(env, null, ORG).size());
        assertEquals(0, WebAdmin.users(env, null, HALL).size());
    }

    @Test
    public void createsUserWithHashedPasswordAndLog() throws Exception {
        String body = "{\"directory\":" + USER_DIR + ",\"account\":\"neu\",\"firstName\":\"Nora\",\"lastName\":\"Neu\","
                + "\"email\":\"nora@example.com\",\"enabled\":true,\"password\":\"geheim-12345\"}";
        WebEdit.Reply reply = call(s -> WebAdmin.createUser(env, body));
        assertEquals(201, reply.status);
        Map<String, Object> user = map(reply.body);
        assertEquals("neu", user.get("account"));
        assertEquals("Nora", user.get("firstName"));
        long id = (Long) user.get("id");
        assertEquals(USER_DIR, (long) env.parent(id));
        assertTrue(env.written.contains(id + ":Password:" + PrimitiveType.PASSWORD_PBKDF2));
        for (String entry : env.log) assertFalse(entry.contains("geheim"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("web:admin-user-create")));

        WebEdit.Reply exists = call(s -> WebAdmin.createUser(env, body.replace("\"neu\"", "\"ERIKA\"")));
        assertEquals(409, exists.status);
        assertEquals(WebAdmin.CODE_ACCOUNT_EXISTS, map(exists.body).get("code"));

        WebEdit.Reply weak = call(s -> WebAdmin.createUser(env, body.replace("geheim-12345", "kurz").replace("\"neu\"", "\"neu2\"")));
        assertEquals(400, weak.status);
        assertEquals(WebAdmin.CODE_PASSWORD, map(weak.body).get("code"));

        env.creatable.remove(USER_DIR);
        assertEquals(403, call(s -> WebAdmin.createUser(env, body.replace("\"neu\"", "\"neu3\""))).status);

        env.creatable.add(USER_DIR);
        env.interactive = false;
        assertEquals(403, call(s -> WebAdmin.createUser(env, body.replace("\"neu\"", "\"neu4\""))).status);
    }

    @Test
    public void editsUserAndChecksVersion() throws Exception {
        String body = "{\"version\":\"" + version(ERIKA) + "\",\"firstName\":\"Erika\",\"lastName\":\"Beispiel\",\"enabled\":false}";
        WebEdit.Reply reply = call(s -> WebAdmin.updateUser(env, ERIKA, body));
        assertEquals(200, reply.status);
        assertEquals("Beispiel", map(reply.body).get("lastName"));
        assertEquals(false, map(reply.body).get("enabled"));
        assertTrue(env.written.contains(ERIKA + ":Last Name:" + PrimitiveType.STRING));
        assertFalse(env.written.contains(ERIKA + ":First Name:" + PrimitiveType.STRING));

        /* the old version is outdated now */
        WebEdit.Reply conflict = call(s -> WebAdmin.updateUser(env, ERIKA, body));
        assertEquals(409, conflict.status);
        assertEquals("Beispiel", map(conflict.body).get("lastName"));
    }

    @Test
    public void nobodyDisablesOrDemotesHimselfAndOnlySysAdminsSetTheFlag() throws Exception {
        WebEdit.Reply self = call(s -> WebAdmin.updateUser(env, ME, "{\"version\":\"" + version(ME) + "\",\"enabled\":false}"));
        assertEquals(400, self.status);
        assertEquals(WebAdmin.CODE_SELF, map(self.body).get("code"));

        WebEdit.Reply flag = call(s -> WebAdmin.updateUser(env, ERIKA, "{\"version\":\"" + version(ERIKA) + "\",\"sysAdmin\":true}"));
        assertEquals(403, flag.status);
        assertEquals(WebAdmin.CODE_SYS_ADMIN, map(flag.body).get("code"));

        env.sysAdmin = true;
        env.attributes.get(ME).put("Sys Admin", "true");
        WebEdit.Reply demote = call(s -> WebAdmin.updateUser(env, ME, "{\"version\":\"" + version(ME) + "\",\"sysAdmin\":false}"));
        assertEquals(400, demote.status);
        WebEdit.Reply promote = call(s -> WebAdmin.updateUser(env, ERIKA, "{\"version\":\"" + version(ERIKA) + "\",\"sysAdmin\":true}"));
        assertEquals(200, promote.status);
        assertEquals(true, map(promote.body).get("sysAdmin"));

        /* unchanged flags of oneself are fine */
        env.sysAdmin = false;
        assertEquals(200, call(s -> WebAdmin.updateUser(env, ME, "{\"version\":\"" + version(ME) + "\",\"enabled\":true,\"lastName\":\"Walther\"}")).status);
    }

    @Test
    public void passwordAndMfaReset() throws Exception {
        assertEquals(204, call(s -> WebAdmin.setPassword(env, ERIKA, "{\"password\":\"neues-passwort\"}")).status);
        assertTrue(env.written.contains(ERIKA + ":Password:" + PrimitiveType.PASSWORD_PBKDF2));
        assertEquals(400, call(s -> WebAdmin.setPassword(env, ERIKA, "{\"password\":\"x\"}")).status);
        assertEquals(400, call(s -> WebAdmin.setPassword(env, ME, "{\"password\":\"neues-passwort\"}")).status);
        env.writable.remove(MAX);
        assertEquals(403, call(s -> WebAdmin.setPassword(env, MAX, "{\"password\":\"neues-passwort\"}")).status);

        assertEquals(403, call(s -> WebAdmin.resetMfa(env, ERIKA)).status);
        env.sysAdmin = true;
        assertEquals(204, call(s -> WebAdmin.resetMfa(env, ERIKA)).status);
        assertTrue(env.written.contains(ERIKA + ":mfa-reset"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("web:admin-mfa-reset")));
    }

    // ---------------------------------------------------------------- memberships

    @Test
    public void membershipDiffLeavesGroupsTheCallerMayNotWrite() throws Exception {
        String body = "{\"version\":\"" + version(ERIKA) + "\",\"groups\":["
                + "{\"id\":" + MANAGE + ",\"rights\":[\"READ\",\"WRITE\"]},"
                + "{\"id\":" + FOREIGN + ",\"rights\":[\"READ\",\"DELETE\"]}]}";
        WebEdit.Reply reply = call(s -> WebAdmin.setUserGroups(env, ERIKA, body));
        assertEquals(200, reply.status);
        assertTrue(env.has(ERIKA, MANAGE, ObjectRelationship.MEMBER_READ));
        assertTrue(env.has(ERIKA, MANAGE, ObjectRelationship.MEMBER_WRITE));
        assertFalse(env.has(ERIKA, MANAGE, ObjectRelationship.MEMBER_DELETE));
        /* removed from VIEW (writable), FOREIGN untouched (not writable) */
        assertFalse(env.has(ERIKA, VIEW, ObjectRelationship.MEMBER_READ));
        assertTrue(env.has(ERIKA, FOREIGN, ObjectRelationship.MEMBER_READ));
        assertFalse(env.has(ERIKA, FOREIGN, ObjectRelationship.MEMBER_DELETE));
        List<Map<String, Object>> unchanged = list(map(reply.body).get("unchanged"));
        assertEquals(1, unchanged.size());
        assertEquals(FOREIGN, unchanged.get(0).get("id"));
        assertEquals("erika", map(reply.body).get("account"));
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("DELETE_RELATIONSHIP " + ERIKA + "-" + VIEW + "-101|web:admin-membership")));
    }

    @Test
    public void rightsTheCallerDoesNotHoldCannotBeGranted() throws Exception {
        int before = env.relationships.size();
        String body = "{\"version\":\"" + version(MAX) + "\",\"groups\":["
                + "{\"id\":" + MANAGE + ",\"rights\":[\"READ\"]},"
                + "{\"id\":" + VIEW + ",\"rights\":[\"READ\",\"WRITE\"]}]}";
        WebEdit.Reply reply = call(s -> WebAdmin.setUserGroups(env, MAX, body));
        assertEquals(403, reply.status);
        assertEquals(WebAdmin.CODE_GRANT, map(reply.body).get("code"));
        assertEquals(Collections.singletonList("WRITE"), map(reply.body).get("rights"));
        assertEquals(before, env.relationships.size());

        /* Sys Admins grant everything */
        env.sysAdmin = true;
        assertEquals(200, call(s -> WebAdmin.setUserGroups(env, MAX, body)).status);
        assertTrue(env.has(MAX, VIEW, ObjectRelationship.MEMBER_WRITE));
    }

    @Test
    public void groupMembersFromTheGroupSide() throws Exception {
        String version = WebAdmin.groupVersion(env, env.object(VIEW));
        String body = "{\"version\":\"" + version + "\",\"members\":[{\"user\":" + MAX + ",\"rights\":[\"READ\"]},"
                + "{\"user\":{\"id\":" + ME + "},\"rights\":[\"READ\"]}]}";
        WebEdit.Reply reply = call(s -> WebAdmin.setMembers(env, VIEW, body));
        assertEquals(200, reply.status);
        assertTrue(env.has(MAX, VIEW, ObjectRelationship.MEMBER_READ));
        assertFalse(env.has(ERIKA, VIEW, ObjectRelationship.MEMBER_READ));
        assertEquals(2, list(map(reply.body).get("members")).size());
        assertEquals(409, call(s -> WebAdmin.setMembers(env, VIEW, body)).status);
    }

    // ---------------------------------------------------------------- groups

    @Test
    public void groupCreateRenameDelete() throws Exception {
        WebEdit.Reply created = call(s -> WebAdmin.createGroup(env, "{\"directory\":" + GROUP_DIR + ",\"name\":\"Technik\"}"));
        assertEquals(201, created.status);
        Map<String, Object> group = map(created.body);
        assertEquals("Musterwerk", map(group.get("site")).get("name"));
        long id = (Long) group.get("id");
        /* a site manager who creates a group holds all rights in it, so he can add others */
        for (int type = ObjectRelationship.MEMBER_READ; type <= ObjectRelationship.MEMBER_DELETE; type++) {
            assertTrue(env.has(ME, id, type));
        }

        WebEdit.Reply renamed = call(s -> WebAdmin.renameGroup(env, id, "{\"version\":\"" + group.get("version") + "\",\"name\":\"Technik Nord\"}"));
        assertEquals(200, renamed.status);
        assertEquals("Technik Nord", map(renamed.body).get("name"));
        assertEquals(409, call(s -> WebAdmin.renameGroup(env, id, "{\"version\":\"" + group.get("version") + "\",\"name\":\"X\"}")).status);

        WebEdit.Reply withMembers = call(s -> WebAdmin.deleteGroup(env, VIEW, null));
        assertEquals(409, withMembers.status);
        assertEquals(WebAdmin.CODE_HAS_MEMBERS, map(withMembers.body).get("code"));
        assertEquals(2, map(withMembers.body).get("members"));
        assertFalse(env.recycled.contains(VIEW));

        assertEquals(403, call(s -> WebAdmin.deleteGroup(env, MANAGE, null)).status);
        assertEquals(204, call(s -> WebAdmin.deleteGroup(env, EMPTY, WebAdmin.groupVersion(env, env.object(EMPTY)))).status);
        assertTrue(env.recycled.contains(EMPTY));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("web:admin-group-delete")));
    }

    // ---------------------------------------------------------------- sharing

    @Test
    public void sharingShowsGroupsAndPresets() throws Exception {
        Map<String, Object> sharing = WebAdmin.sharing(env, ORG);
        Map<String, Object> groups = map(sharing.get("groups"));
        assertEquals(MANAGE, map(groups.get("MANAGE")).get("id"));
        assertEquals(VIEW, map(groups.get("VIEW")).get("id"));
        assertNull(groups.get("EDIT"));
        List<Map<String, Object>> users = list(sharing.get("users"));
        assertEquals(2, users.size());
        assertEquals("erika", users.get(0).get("account"));
        assertEquals("VIEW", users.get(0).get("preset"));
        assertEquals("MANAGE", users.get(1).get("preset"));
    }

    @Test
    public void sharingPreviewAndApplyListFailedActions() throws Exception {
        String body = "{\"assignments\":{\"" + MAX + "\":\"VIEW\",\"" + ERIKA + "\":\"EDIT\"},\"includeSubtree\":false}";
        Map<String, Object> preview = WebAdmin.preview(env, ORG, body);
        List<Map<String, Object>> planned = list(preview.get("actions"));
        assertFalse(planned.isEmpty());
        assertEquals(1, map(preview.get("counts")).get("createObjects"));
        /* the caller holds no rights on the new EDIT group, so the memberships there are refused */
        assertTrue(planned.stream().anyMatch(a -> Boolean.FALSE.equals(a.get("allowed")) && WebAdmin.CODE_GRANT.equals(a.get("reason"))));
        assertTrue(env.log.isEmpty());

        env.failingTypes.add(ObjectRelationship.ROOT);
        WebEdit.Reply reply = call(s -> WebAdmin.apply(env, ORG, body));
        assertEquals(200, reply.status);
        Map<String, Object> result = map(reply.body);
        List<Map<String, Object>> failed = list(result.get("failed"));
        assertTrue((Integer) result.get("done") > 0);
        assertTrue(failed.stream().anyMatch(f -> "database error".equals(f.get("error"))));
        assertTrue(failed.stream().anyMatch(f -> WebAdmin.CODE_GRANT.equals(f.get("error"))));
        /* the new EDIT group was created in the group directory, MAX became a VIEW member, ERIKA left VIEW */
        JsonObject edit = env.objects.values().stream().filter(o -> o.getName().endsWith("Bearbeiten")).findFirst().orElse(null);
        assertNotNull(edit);
        assertEquals(GROUP_DIR, (long) env.parent(edit.getId()));
        assertTrue(env.has(MAX, VIEW, ObjectRelationship.MEMBER_READ));
        assertFalse(env.has(ERIKA, VIEW, ObjectRelationship.MEMBER_READ));
        assertFalse(env.has(ERIKA, edit.getId(), ObjectRelationship.MEMBER_READ));
        assertTrue(env.has(ORG, edit.getId(), ObjectRelationship.OWNER));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("web:admin-sharing")));

        env.interactive = false;
        assertEquals(403, call(s -> WebAdmin.apply(env, ORG, body)).status);
    }

    /** the "– Bearbeiten" group of the site; the caller holds read, write, execute and create in it */
    private long addEditGroup(boolean callerIsMember) {
        long edit = 24;
        env.add(edit, "Musterwerk – Bearbeiten", "Group", GROUP_DIR);
        if (callerIsMember) {
            for (int type = ObjectRelationship.MEMBER_READ; type <= ObjectRelationship.MEMBER_CREATE; type++) env.rel(ME, edit, type);
        }
        env.writable.add(edit);
        return edit;
    }

    private static boolean managerEdit(Map<String, Object> action) {
        return "MANAGER_EDIT".equals(action.get("category"));
    }

    @Test
    public void siteManagerMakesAnotherManagerWhoEditsTheSite() throws Exception {
        /* 2026-12-02: "Verwalten" implies read, write, execute and create in "Bearbeiten"; the caller holds them */
        long edit = addEditGroup(true);
        String body = "{\"assignments\":{\"" + MAX + "\":\"MANAGE\"},\"includeSubtree\":false}";
        List<Map<String, Object>> planned = list(WebAdmin.preview(env, ORG, body).get("actions"));
        List<Map<String, Object>> implied = planned.stream().filter(WebAdminTest::managerEdit).collect(java.util.stream.Collectors.toList());
        assertEquals(implied.toString(), 4, implied.size());
        assertTrue(implied.stream().allMatch(a -> map(a.get("to")).get("id").equals(edit) && map(a.get("from")).get("id").equals(MAX)));
        assertTrue(implied.stream().noneMatch(a -> "DELETE".equals(a.get("right"))));
        assertTrue(planned.toString(), planned.stream().allMatch(a -> Boolean.TRUE.equals(a.get("allowed"))));

        Map<String, Object> result = map(call(s -> WebAdmin.apply(env, ORG, body)).body);
        assertTrue(list(result.get("failed")).toString(), list(result.get("failed")).isEmpty());
        assertTrue(env.has(MAX, edit, ObjectRelationship.MEMBER_WRITE));
        assertTrue(env.has(MAX, edit, ObjectRelationship.MEMBER_CREATE));
        assertFalse(env.has(MAX, edit, ObjectRelationship.MEMBER_DELETE));
        assertFalse(env.has(MAX, VIEW, ObjectRelationship.MEMBER_READ));
        assertTrue(env.has(MAX, MANAGE, ObjectRelationship.MEMBER_DELETE));
        List<Map<String, Object>> users = list(WebAdmin.sharing(env, ORG).get("users"));
        assertEquals("MANAGE", users.stream().filter(u -> "max".equals(u.get("account"))).findFirst().get().get("preset"));
        /* nothing left to do */
        assertTrue(list(WebAdmin.preview(env, ORG, body).get("actions")).isEmpty());
        assertTrue(list(WebAdmin.preview(env, ORG, "{\"assignments\":{}}").get("actions")).isEmpty());

        /* to "Bearbeiten" the rights stay; to "Ansehen" or no access they are removed */
        Map<String, Object> toEdit = WebAdmin.preview(env, ORG, "{\"assignments\":{\"" + MAX + "\":\"EDIT\"}}");
        assertTrue(list(toEdit.get("actions")).stream().noneMatch(WebAdminTest::managerEdit));
        for (String preset : new String[]{"\"VIEW\"", "null"}) {
            Map<String, Object> leave = WebAdmin.preview(env, ORG, "{\"assignments\":{\"" + MAX + "\":" + preset + "}}");
            assertEquals(4, list(leave.get("actions")).stream().filter(a -> managerEdit(a)
                    && "REMOVE_RELATIONSHIP".equals(a.get("type")) && Boolean.TRUE.equals(a.get("allowed"))).count());
        }
    }

    @Test
    public void managerWithoutEditRightsCannotGrantThem() throws Exception {
        /* a manager set up before 2026-12-02: the completeness check plans the edit rights, but only a Sys Admin may grant them */
        List<Map<String, Object>> planned = list(WebAdmin.preview(env, ORG, "{\"assignments\":{}}").get("actions"));
        List<Map<String, Object>> implied = planned.stream().filter(WebAdminTest::managerEdit).collect(java.util.stream.Collectors.toList());
        assertEquals(planned.toString(), 4, implied.size());
        for (Map<String, Object> action : implied) {
            assertEquals(ME, map(action.get("from")).get("id"));
            assertEquals(Boolean.FALSE, action.get("allowed"));
            assertEquals(WebAdmin.CODE_GRANT, action.get("reason"));
        }
        env.sysAdmin = true;
        Map<String, Object> result = map(call(s -> WebAdmin.apply(env, ORG, "{\"assignments\":{}}")).body);
        assertTrue(list(result.get("failed")).toString(), list(result.get("failed")).isEmpty());
        JsonObject edit = env.objects.values().stream().filter(o -> o.getName().endsWith("Bearbeiten")).findFirst().orElse(null);
        assertNotNull(edit);
        assertTrue(env.has(ME, edit.getId(), ObjectRelationship.MEMBER_CREATE));
        assertFalse(env.has(ME, edit.getId(), ObjectRelationship.MEMBER_DELETE));
        assertTrue("the old read in Ansehen stays in a completeness run", env.has(ME, VIEW, ObjectRelationship.MEMBER_READ));
    }

    @Test
    public void newGroupKeepsTheOwnerItInheritsFromItsDirectory() throws Exception {
        /* live 2026-12-02: no "Bearbeiten" group yet, the group directory belongs to "Verwalten"; the new group inherits
           that owner, so the planned owner relationship already exists and must not be reported as failed */
        env.rel(GROUP_DIR, MANAGE, ObjectRelationship.OWNER);
        env.sysAdmin = true;
        Map<String, Object> result = map(call(s -> WebAdmin.apply(env, ORG, "{\"assignments\":{},\"includeSubtree\":true}")).body);
        assertEquals(list(result.get("failed")).toString(), 0, list(result.get("failed")).size());
        JsonObject edit = env.objects.values().stream().filter(o -> o.getName().endsWith("Bearbeiten")).findFirst().orElse(null);
        assertNotNull(edit);
        assertTrue(env.has(edit.getId(), MANAGE, ObjectRelationship.OWNER));
        assertTrue(env.has(ME, edit.getId(), ObjectRelationship.MEMBER_READ));
        assertTrue(list(WebAdmin.preview(env, ORG, "{\"assignments\":{}}").get("actions")).isEmpty());
    }

    // ---------------------------------------------------------------- finer site roles: areas

    static final long DATA_DIR = 40, ROW = 41;

    private Map<String, Object> user(Map<String, Object> sharing, String account) {
        return list(sharing.get("users")).stream().filter(u -> account.equals(u.get("account"))).findFirst().orElse(null);
    }

    private JsonObject named(String suffix) {
        return env.objects.values().stream().filter(o -> o.getName().endsWith(suffix)).findFirst().orElse(null);
    }

    @Test
    public void readersWhoCannotSeeTheAreaGroupsStillSeeThatTheSiteUsesAreas() throws Exception {
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        env.usesAreasFull = true;
        assertEquals(Boolean.TRUE, WebAdmin.sharing(env, ORG).get("usesAreas"));
        env.usesAreasFull = null;
        assertEquals(Boolean.FALSE, WebAdmin.sharing(env, ORG).get("usesAreas"));
    }

    @Test
    public void sharingShowsAreasBeforeTheyAreUsed() throws Exception {
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        Map<String, Object> sharing = WebAdmin.sharing(env, ORG);
        assertEquals(Boolean.FALSE, sharing.get("usesAreas"));
        assertNull(sharing.get("access"));
        List<Map<String, Object>> areas = list(sharing.get("areas"));
        assertEquals(7, areas.size());
        Map<String, Object> data = areas.stream().filter(a -> "DATA".equals(a.get("key"))).findFirst().get();
        assertEquals("Daten", data.get("name"));
        assertNull(data.get("group"));
        assertEquals(Arrays.asList("NONE", "VIEW", "EDIT", "DELETE"), data.get("levels"));
        Map<String, Object> operation = areas.stream().filter(a -> "OPERATION".equals(a.get("key"))).findFirst().get();
        assertEquals(Arrays.asList("NONE", "VIEW", "OPERATE", "EDIT", "DELETE"), operation.get("levels"));
        assertEquals(Boolean.FALSE, operation.get("presets"));
        List<Map<String, Object>> dirs = list(data.get("directories"));
        assertEquals(1, dirs.size());
        assertEquals(DATA_DIR, dirs.get(0).get("id"));
        assertEquals("Data Directory", dirs.get(0).get("className"));
        Map<String, Object> erika = user(sharing, "erika");
        assertEquals("VIEW", erika.get("preset"));
        assertEquals("NONE", map(erika.get("areas")).get("DATA"));
        assertEquals(7, map(erika.get("areas")).size());
        assertEquals(Boolean.FALSE, erika.get("manage"));
        assertTrue(((List<?>) erika.get("implied")).isEmpty());
        assertEquals(Boolean.TRUE, user(sharing, "verwalter").get("manage"));
        assertEquals("MANAGE", user(sharing, "verwalter").get("preset"));
    }

    @Test
    public void areaAssignmentsArePlannedAndApplied() throws Exception {
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        env.add(ROW, "Zähler", "Data", DATA_DIR);
        String body = "{\"assignments\":{\"" + MAX + "\":{\"areas\":{\"DATA\":\"EDIT\",\"analysis\":\"VIEW\"}}},\"includeSubtree\":true}";
        Map<String, Object> preview = WebAdmin.preview(env, ORG, body);
        List<Map<String, Object>> planned = list(preview.get("actions"));
        Set<Object> categories = new HashSet<>();
        for (Map<String, Object> action : planned) categories.add(action.get("category"));
        assertTrue(categories.toString(), categories.containsAll(Arrays.asList("AREA_GROUP", "AREA_OWNER", "AREA_MEMBERSHIP", "ACCESS")));
        assertTrue(env.log.isEmpty());

        env.sysAdmin = true;
        Map<String, Object> result = map(call(s -> WebAdmin.apply(env, ORG, body)).body);
        assertTrue(list(result.get("failed")).toString(), list(result.get("failed")).isEmpty());
        JsonObject data = named("– Daten");
        JsonObject access = named("– Zugang");
        assertNotNull(data);
        assertNotNull(access);
        assertTrue(env.has(DATA_DIR, data.getId(), ObjectRelationship.OWNER));
        assertTrue(env.has(ROW, data.getId(), ObjectRelationship.OWNER));
        assertTrue(env.has(MAX, data.getId(), ObjectRelationship.MEMBER_CREATE));
        assertTrue(env.has(MAX, access.getId(), ObjectRelationship.MEMBER_READ));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("web:admin-sharing")));

        Map<String, Object> sharing = WebAdmin.sharing(env, ORG);
        assertEquals(Boolean.TRUE, sharing.get("usesAreas"));
        assertEquals(access.getId(), map(sharing.get("access")).get("id"));
        Map<String, Object> max = user(sharing, "max");
        assertEquals("EDIT", map(max.get("areas")).get("DATA"));
        assertEquals("VIEW", map(max.get("areas")).get("ANALYSIS"));
        assertEquals("NONE", map(max.get("areas")).get("ISO"));
        assertEquals("CUSTOM", max.get("preset"));
        assertEquals(Boolean.FALSE, max.get("manage"));

        /* the site uses areas now: the shorthand is planned with areas (all areas VIEW) */
        Map<String, Object> all = map(call(s -> WebAdmin.apply(env, ORG, "{\"assignments\":{\"" + MAX + "\":\"VIEW\"}}")).body);
        assertTrue(list(all.get("failed")).toString(), list(all.get("failed")).isEmpty());
        max = user(WebAdmin.sharing(env, ORG), "max");
        assertEquals("VIEW", max.get("preset"));
        assertFalse(env.has(MAX, data.getId(), ObjectRelationship.MEMBER_WRITE));
        /* missing keys stay unchanged */
        call(s -> WebAdmin.apply(env, ORG, "{\"assignments\":{\"" + MAX + "\":{\"areas\":{\"ISO\":\"EDIT\"}}}}"));
        max = user(WebAdmin.sharing(env, ORG), "max");
        assertEquals("EDIT", map(max.get("areas")).get("ISO"));
        assertEquals("VIEW", map(max.get("areas")).get("OPERATIONS"));
        assertEquals("CUSTOM", max.get("preset"));
        /* null = no access */
        call(s -> WebAdmin.apply(env, ORG, "{\"assignments\":{\"" + MAX + "\":null}}"));
        assertNull(user(WebAdmin.sharing(env, ORG), "max"));
    }

    @Test
    public void rightsMatrixListsAccountsAgainstAreas() throws Exception {
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        env.sysAdmin = true;
        String body = "{\"assignments\":{\"" + MAX + "\":{\"areas\":{\"DATA\":\"EDIT\",\"FINANCE\":\"DELETE\"}},"
                + "\"" + ERIKA + "\":{\"areas\":{\"ANALYSIS\":\"VIEW\"}}}}";
        Map<String, Object> result = map(call(s -> WebAdmin.apply(env, ORG, body)).body);
        assertTrue(list(result.get("failed")).toString(), list(result.get("failed")).isEmpty());

        Map<String, Object> matrix = WebAdmin.rightsMatrix(env, ORG);
        assertEquals(Boolean.TRUE, matrix.get("usesAreas"));
        assertEquals(7, list(matrix.get("areas")).size());
        Map<String, Object> max = user(matrix, "max");
        assertEquals("EDIT", map(map(max.get("areas")).get("DATA")).get("level"));
        assertEquals(Boolean.FALSE, map(map(max.get("areas")).get("DATA")).get("implied"));
        assertEquals("DELETE", map(map(max.get("areas")).get("FINANCE")).get("level"));
        assertEquals("NONE", map(map(max.get("areas")).get("ISO")).get("level"));
        assertFalse(list(max.get("groups")).isEmpty());
        /* Auswertungen Ansehen includes Daten Ansehen */
        Map<String, Object> erika = user(matrix, "erika");
        assertEquals("VIEW", map(map(erika.get("areas")).get("DATA")).get("level"));
        assertEquals(Boolean.TRUE, map(map(erika.get("areas")).get("DATA")).get("implied"));

        /* readers who do not manage the site get 403 */
        env.sysAdmin = false;
        env.writable.remove(ORG);
        try {
            WebAdmin.rightsMatrix(env, ORG);
            fail("403 expected");
        } catch (WebEdit.Stop stop) {
            assertEquals(403, stop.reply.status);
        }
    }

    @Test
    public void managersGrantAreaLevelsToOthersOnly() throws Exception {
        /* user decision 2026-12-17 "others only": the caller manages the site ("– Verwalten" with all rights, which
           owns the group directory and so the area groups) and holds nothing in the area groups */
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        env.add(ROW, "Zähler", "Data", DATA_DIR);
        env.rel(GROUP_DIR, MANAGE, ObjectRelationship.OWNER);
        env.writable.addAll(Arrays.asList(DATA_DIR, ROW));
        String forMax = "{\"assignments\":{\"" + MAX + "\":{\"areas\":{\"DATA\":\"EDIT\"}}},\"includeSubtree\":true}";
        /* the area groups are still planned: judged by their name and the owners of the group directory */
        List<Map<String, Object>> planned = list(WebAdmin.preview(env, ORG, forMax).get("actions"));
        assertTrue(planned.toString(), planned.stream().anyMatch(a -> "AREA_MEMBERSHIP".equals(a.get("category"))));
        assertTrue(planned.toString(), planned.stream().allMatch(a -> Boolean.TRUE.equals(a.get("allowed"))));

        Map<String, Object> result = map(call(s -> WebAdmin.apply(env, ORG, forMax)).body);
        assertTrue(list(result.get("failed")).toString(), list(result.get("failed")).isEmpty());
        JsonObject data = named("– Daten");
        JsonObject access = named("– Zugang");
        assertTrue(env.has(data.getId(), MANAGE, ObjectRelationship.OWNER));
        assertTrue(env.has(MAX, data.getId(), ObjectRelationship.MEMBER_WRITE));
        assertTrue(env.has(MAX, data.getId(), ObjectRelationship.MEMBER_CREATE));
        assertTrue(env.has(MAX, access.getId(), ObjectRelationship.MEMBER_READ));
        assertFalse(env.has(ME, data.getId(), ObjectRelationship.MEMBER_READ));

        /* existing area groups: another level for another user, and taking it away again */
        Map<String, Object> more = map(call(s -> WebAdmin.apply(env, ORG,
                "{\"assignments\":{\"" + ERIKA + "\":{\"areas\":{\"DATA\":\"DELETE\"}}}}")).body);
        assertTrue(list(more.get("failed")).toString(), list(more.get("failed")).isEmpty());
        assertTrue(env.has(ERIKA, data.getId(), ObjectRelationship.MEMBER_DELETE));
        Map<String, Object> less = map(call(s -> WebAdmin.apply(env, ORG,
                "{\"assignments\":{\"" + MAX + "\":{\"areas\":{\"DATA\":\"NONE\"}}}}")).body);
        assertTrue(list(less.get("failed")).toString(), list(less.get("failed")).isEmpty());
        assertFalse(env.has(MAX, data.getId(), ObjectRelationship.MEMBER_READ));

        /* not to himself: a Sys Admin or another manager must */
        String forMe = "{\"assignments\":{\"" + ME + "\":{\"areas\":{\"DATA\":\"EDIT\"}}}}";
        List<Map<String, Object>> own = list(WebAdmin.preview(env, ORG, forMe).get("actions"));
        List<Map<String, Object>> memberships = own.stream().filter(a -> "AREA_MEMBERSHIP".equals(a.get("category")))
                .collect(java.util.stream.Collectors.toList());
        assertFalse(own.toString(), memberships.isEmpty());
        for (Map<String, Object> action : memberships) {
            assertEquals(Boolean.FALSE, action.get("allowed"));
            assertEquals(WebAdmin.CODE_GRANT, action.get("reason"));
        }
        Map<String, Object> refused = map(call(s -> WebAdmin.apply(env, ORG, forMe)).body);
        assertTrue(list(refused.get("failed")).stream().anyMatch(f -> WebAdmin.CODE_GRANT.equals(f.get("error"))));
        assertFalse(env.has(ME, data.getId(), ObjectRelationship.MEMBER_WRITE));
    }

    @Test
    public void conversionMovesPresetsToAreas() throws Exception {
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        Map<String, Object> preview = WebAdmin.convertPreview(env, ORG, "{\"includeSubtree\":false}");
        List<Map<String, Object>> planned = list(preview.get("actions"));
        assertTrue(planned.stream().anyMatch(a -> "LEGACY".equals(a.get("category"))
                && map(a.get("from")).get("id").equals(ERIKA) && map(a.get("to")).get("id").equals(VIEW)));
        assertTrue(planned.stream().allMatch(a -> a.containsKey("allowed")));
        assertEquals(planned.size(), list(WebAdmin.convertPreview(env, ORG, null).get("actions")).size());

        env.interactive = false;
        assertEquals(403, call(s -> WebAdmin.convertApply(env, ORG, "{}")).status);
        env.interactive = true;
        env.sysAdmin = true;
        Map<String, Object> result = map(call(s -> WebAdmin.convertApply(env, ORG, "{}")).body);
        assertTrue(list(result.get("failed")).toString(), list(result.get("failed")).isEmpty());
        assertTrue(env.log.stream().anyMatch(l -> l.contains("web:admin-sharing-convert")));
        assertFalse(env.has(ERIKA, VIEW, ObjectRelationship.MEMBER_READ));
        Map<String, Object> sharing = WebAdmin.sharing(env, ORG);
        Map<String, Object> erika = user(sharing, "erika");
        assertEquals("VIEW", erika.get("preset"));
        assertEquals("VIEW", map(erika.get("areas")).get("ISO"));
        assertEquals(Boolean.TRUE, user(sharing, "verwalter").get("manage"));
        assertEquals("MANAGE", user(sharing, "verwalter").get("preset"));
        assertEquals("EDIT", map(user(sharing, "verwalter").get("areas")).get("CONFIG"));
        /* nothing left to convert */
        assertTrue(list(WebAdmin.convertPreview(env, ORG, "{}").get("actions")).isEmpty());
    }

    @Test
    public void invalidAreaAssignments() throws Exception {
        for (String value : new String[]{"{\"areas\":{\"NOPE\":\"VIEW\"}}", "{\"areas\":{\"DATA\":\"ALL\"}}",
                "{\"manage\":\"yes\"}", "{\"areas\":[]}", "5"}) {
            String body = "{\"assignments\":{\"" + MAX + "\":" + value + "}}";
            assertEquals(value, 400, call(s -> WebEdit.Reply.ok(WebAdmin.preview(env, ORG, body))).status);
        }
        assertEquals(404, call(s -> WebEdit.Reply.ok(WebAdmin.convertPreview(env, GROUP_DIR, "{}"))).status);
    }

    @Test
    public void derivedPresets() {
        org.jevis.commons.permission.SiteAreas.UserAreas levels = new org.jevis.commons.permission.SiteAreas.UserAreas();
        assertEquals("EDIT", WebAdmin.derivedPreset(levels, org.jevis.commons.permission.SiteSharing.Preset.EDIT));
        assertEquals("NONE", WebAdmin.derivedPreset(levels, null));
        for (org.jevis.commons.permission.SiteAreas.Area area : org.jevis.commons.permission.SiteAreas.Area.values()) {
            levels.level(area, org.jevis.commons.permission.SiteAreas.Level.EDIT);
        }
        assertEquals("EDIT", WebAdmin.derivedPreset(levels, null));
        levels.level(org.jevis.commons.permission.SiteAreas.Area.ISO, org.jevis.commons.permission.SiteAreas.Level.DELETE);
        assertEquals("CUSTOM", WebAdmin.derivedPreset(levels, null));
        levels.manage = true;
        assertEquals("MANAGE", WebAdmin.derivedPreset(levels, null));
    }

    @Test
    public void sharingOfUnknownSite() throws Exception {
        assertEquals(404, call(s -> WebEdit.Reply.ok(WebAdmin.sharing(env, GROUP_DIR))).status);
        assertEquals(400, call(s -> WebEdit.Reply.ok(WebAdmin.preview(env, ORG, "{\"assignments\":{\"" + MAX + "\":\"ALL\"}}"))).status);
    }
}
