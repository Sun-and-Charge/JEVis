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
import org.jevis.api.JEVisConstants.ObjectRelationship;
import org.jevis.commons.classes.JC;
import org.jevis.commons.permission.Rights;
import org.jevis.commons.permission.RightsModel;
import org.jevis.commons.permission.SiteAreas;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.ws.json.JsonI18n;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonRelationship;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.rest.RelationshipGrant;

import java.util.*;
import java.util.function.Predicate;

/**
 * Tender point 14: "Bedienen" released on a single control point ("Steuerung") for single users (docs/WRITE-BACK.md
 * section 2). Every point gets, when it is first released, its own group "&lt;point&gt; – Bedienen" next to the area
 * groups of its site; the group owns the point and the released users are members with READ + EXECUTE (and READ in
 * the access group "– Zugang" of the site, so that they see the site).
 * <p>
 * Who may change the release: Sys Admins, the managers of the site ("Verwalten") and users with "Bedienung" ≥
 * "Bearbeiten" on the site who may operate the point themselves (the E10.0 grant rule: only rights one holds). As for
 * the area levels, only Sys Admins change their own release.
 */
final class OperationRelease {

    static final String WORD_DE = "Bedienen";
    static final String WORD_EN = "Operate";
    static final String SEPARATOR = " – ";
    static final List<String> SEPARATORS = Collections.unmodifiableList(Arrays.asList(" – ", " - ", " — "));
    /** membership bits of a released user */
    static final int RIGHTS = Rights.READ | Rights.EXECUTE;
    static final String ACTION = "operation-release";

    static final String CODE_RIGHTS = "RIGHTS";
    static final String CODE_SELF = "SELF";
    static final String CODE_NO_SHARING = "NO_SHARING";

    private OperationRelease() {
    }

    /** the data access of one request plus the execute right of the caller */
    static final class Ctx {
        final WebAdmin.Env env;
        final Predicate<JsonObject> canExecute;
        private RightsModel model;
        private Map<Long, Set<Integer>> held;
        private final Map<Long, SiteAreas> areas = new HashMap<>();

        Ctx(WebAdmin.Env env, Predicate<JsonObject> canExecute) {
            this.env = env;
            this.canExecute = canExecute;
        }

        /** all objects and relationships (also those the caller cannot read: the area groups are below the administration) */
        RightsModel model() {
            if (model == null) {
                model = new RightsModel();
                Set<Long> ids = new HashSet<>();
                for (JsonObject object : env.objects()) {
                    if (object == null) continue;
                    RightsModel.Node node = model.addObject(object.getId(), object.getName(), object.getJevisClass());
                    if (object.getI18n() != null) {
                        for (JsonI18n i18n : object.getI18n()) {
                            if (i18n.getKey() != null && i18n.getValue() != null) node.localName(i18n.getKey(), i18n.getValue());
                        }
                    }
                    node.setDeleted(WebAdmin.deleted(object));
                    ids.add(object.getId());
                }
                for (JsonRelationship rel : env.relationships()) {
                    if (ids.contains(rel.getFrom()) && ids.contains(rel.getTo())) model.addRelationship(rel.getFrom(), rel.getTo(), rel.getType());
                }
            }
            return model;
        }

        SiteAreas areas(long site) {
            return areas.computeIfAbsent(site, id -> new SiteAreas(model(), id, null));
        }

        /** group id → membership bits of the caller */
        int heldBits(long group) {
            if (held == null) held = WebAdmin.held(env);
            int bits = 0;
            for (int type : held.getOrDefault(group, Collections.emptySet())) bits |= Rights.bitOfMemberType(type);
            return bits;
        }
    }

    // ---------------------------------------------------------------- rules

    /** the control point outside the recycle bin the caller can read, else {@code 404} */
    static JsonObject point(Ctx ctx, long id) throws WebEdit.Stop {
        JsonObject object = ctx.env.object(id);
        if (WebAdmin.deleted(object) || !ctx.env.canRead(object) || !JC.ControlPoint.name.equals(object.getJevisClass())) {
            throw WebEdit.Stop.notFound("Control point not found");
        }
        return object;
    }

    /** whether the caller is a site manager: {@link RelationshipGrant#MANAGER_RIGHT} in the "– Verwalten" group */
    static boolean manages(Ctx ctx, SiteAreas areas) {
        RightsModel.Node manage = areas != null ? areas.getManageGroup() : null;
        return manage != null && (ctx.heldBits(manage.id) & Rights.bitOfMemberType(RelationshipGrant.MANAGER_RIGHT)) != 0;
    }

    /** whether the caller has "Bedienung" ≥ "Bearbeiten" on the site */
    static boolean editsOperation(Ctx ctx, SiteAreas areas) {
        RightsModel.Node group = areas != null ? areas.getGroup(SiteAreas.Area.OPERATION) : null;
        if (group == null) return false;
        int bits = ctx.heldBits(group.id);
        return (bits & SiteAreas.Level.EDIT.mask) == SiteAreas.Level.EDIT.mask;
    }

    /** whether the caller may change the release of the point */
    static boolean mayChange(Ctx ctx, JsonObject point) {
        if (point == null) return false;
        if (ctx.env.sysAdmin()) return true;
        JsonObject site = WebAdmin.site(ctx.env, point.getId());
        if (site == null) return false;
        SiteAreas areas = ctx.areas(site.getId());
        if (manages(ctx, areas)) return true;
        return editsOperation(ctx, areas) && ctx.canExecute.test(point);
    }

    static boolean isReleaseGroupName(String name) {
        if (name == null) return false;
        String lower = name.trim().toLowerCase(Locale.ROOT);
        for (String separator : SEPARATORS) {
            if (lower.endsWith((separator + WORD_DE).toLowerCase(Locale.ROOT)) || lower.endsWith((separator + WORD_EN).toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** the release group of the point: a group "… – Bedienen" that owns it, null if none */
    static JsonObject group(WebAdmin.Env env, long point) {
        for (JsonRelationship rel : env.relationships()) {
            if (rel.getFrom() != point || rel.getType() != ObjectRelationship.OWNER) continue;
            JsonObject group = env.object(rel.getTo());
            if (!WebAdmin.deleted(group) && WebAdmin.CLASS_GROUP.equals(group.getJevisClass()) && isReleaseGroupName(group.getName())) {
                return group;
            }
        }
        return null;
    }

    /** the users of the group with READ and EXECUTE */
    static Set<Long> released(WebAdmin.Env env, JsonObject group) {
        Set<Long> result = new LinkedHashSet<>();
        if (group == null) return result;
        for (Map.Entry<Long, Integer> e : WebAdmin.membersOf(env, group.getId()).entrySet()) {
            JsonObject user = env.object(e.getKey());
            if (WebAdmin.deleted(user) || !WebAdmin.CLASS_USER.equals(user.getJevisClass())) continue;
            if ((e.getValue() & Rights.EXECUTE) != 0) result.add(e.getKey());
        }
        return result;
    }

    /** user id → level ≥ "Bedienen" of the "Bedienung" group of the site */
    static Map<Long, SiteAreas.Level> viaArea(Ctx ctx, SiteAreas areas) {
        Map<Long, SiteAreas.Level> result = new LinkedHashMap<>();
        RightsModel.Node group = areas != null ? areas.getGroup(SiteAreas.Area.OPERATION) : null;
        if (group == null) return result;
        for (Map.Entry<Long, Integer> e : WebAdmin.membersOf(ctx.env, group.id).entrySet()) {
            JsonObject user = ctx.env.object(e.getKey());
            if (WebAdmin.deleted(user) || !WebAdmin.CLASS_USER.equals(user.getJevisClass())) continue;
            SiteAreas.Level level = SiteAreas.Level.ofMask(SiteAreas.Area.OPERATION, e.getValue());
            if (level.ordinal() >= SiteAreas.Level.OPERATE.ordinal()) result.put(e.getKey(), level);
        }
        return result;
    }

    /**
     * The users the caller may release: the users he can read plus the users who already belong to the site (members
     * of a group below it), without the caller himself (except Sys Admins).
     */
    static Set<Long> candidates(Ctx ctx, JsonObject site) {
        Set<Long> result = new LinkedHashSet<>();
        for (JsonObject object : ctx.env.objects()) {
            if (WebAdmin.deleted(object) || !WebAdmin.CLASS_USER.equals(object.getJevisClass())) continue;
            if (ctx.env.canRead(object)) result.add(object.getId());
        }
        if (site != null) {
            Set<Long> siteGroups = new HashSet<>();
            for (RightsModel.Node node : ctx.model().getDescendants(site.getId())) {
                if (RightsModel.CLASS_GROUP.equals(node.className) && !node.isDeleted()) siteGroups.add(node.id);
            }
            for (JsonRelationship rel : ctx.env.relationships()) {
                if (!Rights.isMemberType(rel.getType()) || !siteGroups.contains(rel.getTo())) continue;
                JsonObject user = ctx.env.object(rel.getFrom());
                if (!WebAdmin.deleted(user) && WebAdmin.CLASS_USER.equals(user.getJevisClass())) result.add(user.getId());
            }
        }
        if (!ctx.env.sysAdmin()) result.remove(ctx.env.userId());
        return result;
    }

    // ---------------------------------------------------------------- answers

    private static List<Map<String, Object>> users(WebAdmin.Env env, Collection<Long> ids) throws Exception {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Long id : ids) {
            JsonObject user = env.object(id);
            if (user != null) list.add(WebAdmin.userRef(env, user));
        }
        list.sort(Comparator.comparing((Map<String, Object> u) -> String.valueOf(u.get("account")), NaturalOrder.NAMES)
                .thenComparing(u -> String.valueOf(u.get("id"))));
        return list;
    }

    /**
     * {@code GET /web/operation/{id}/release}: {@code point, site, group, canChange, users} (direct release),
     * {@code viaArea} (users who may operate through the area "Bedienung", read-only, with {@code level}) and
     * {@code candidates} (users who can be released). Only for callers who may change the release ({@code 403} else).
     */
    static Map<String, Object> get(Ctx ctx, long id) throws Exception {
        JsonObject point = point(ctx, id);
        if (!mayChange(ctx, point)) throw rightsStop();
        return answer(ctx, point);
    }

    static Map<String, Object> answer(Ctx ctx, JsonObject point) throws Exception {
        JsonObject site = WebAdmin.site(ctx.env, point.getId());
        SiteAreas areas = site != null ? ctx.areas(site.getId()) : null;
        JsonObject group = group(ctx.env, point.getId());
        Set<Long> direct = released(ctx.env, group);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("point", WebAdmin.ref(point));
        json.put("site", WebAdmin.ref(site));
        json.put("group", WebAdmin.ref(group));
        json.put("canChange", true);
        json.put("users", users(ctx.env, direct));
        List<Map<String, Object>> via = new ArrayList<>();
        Map<Long, SiteAreas.Level> levels = viaArea(ctx, areas);
        for (Map<String, Object> user : users(ctx.env, levels.keySet())) {
            user.put("level", levels.get(((Number) user.get("id")).longValue()).name());
            via.add(user);
        }
        json.put("viaArea", via);
        Set<Long> candidates = candidates(ctx, site);
        candidates.removeAll(direct);
        json.put("candidates", users(ctx.env, candidates));
        return json;
    }

    private static WebEdit.Stop selfStop() {
        return WebAdmin.stop(403, CODE_SELF, "Only a Sys Admin or another manager can change your own release");
    }

    private static WebEdit.Stop rightsStop() {
        return WebAdmin.stop(403, CODE_RIGHTS, "Only Sys Admins, site managers and users with Bedienung ≥ Bearbeiten who may operate"
                + " the control point can release it");
    }

    /**
     * {@code PUT /web/operation/{id}/release {users: [ids]}}: replaces the direct release list. Creates the group
     * "&lt;point&gt; – Bedienen" when the first user is released (once; it stays when the list becomes empty).
     */
    static WebEdit.Reply put(Ctx ctx, long id, JsonNode body) throws Exception {
        if (!ctx.env.interactive()) throw new WebEdit.Stop(WebEdit.Reply.forbidden("Not allowed for API keys"));
        JsonObject point = point(ctx, id);
        if (!mayChange(ctx, point)) throw rightsStop();
        JsonNode list = body.get("users");
        if (list == null || !list.isArray()) throw WebEdit.Stop.badRequest("users missing");
        JsonObject site = WebAdmin.site(ctx.env, point.getId());
        JsonObject group = group(ctx.env, point.getId());
        Set<Long> current = released(ctx.env, group);
        Set<Long> allowed = candidates(ctx, site);
        allowed.addAll(current);
        Set<Long> wanted = new LinkedHashSet<>();
        for (JsonNode entry : list) {
            JsonNode idNode = entry != null && entry.isObject() ? entry.get("id") : entry;
            if (idNode == null || !(idNode.isIntegralNumber() && idNode.canConvertToLong() || idNode.isTextual() && idNode.asText().trim().matches("\\d{1,18}"))) {
                throw WebEdit.Stop.badRequest("Invalid user");
            }
            long userId = idNode.isTextual() ? Long.parseLong(idNode.asText().trim()) : idNode.asLong();
            JsonObject user = ctx.env.object(userId);
            if (WebAdmin.deleted(user) || !WebAdmin.CLASS_USER.equals(user.getJevisClass())) throw WebEdit.Stop.notFound("User not found: " + userId);
            if (!allowed.contains(userId)) {
                if (userId == ctx.env.userId()) throw selfStop();
                throw WebEdit.Stop.notFound("User not found: " + userId);
            }
            wanted.add(userId);
        }
        Set<Long> add = new LinkedHashSet<>(wanted);
        add.removeAll(current);
        Set<Long> remove = new LinkedHashSet<>(current);
        remove.removeAll(wanted);
        if (!ctx.env.sysAdmin() && (add.contains(ctx.env.userId()) || remove.contains(ctx.env.userId()))) throw selfStop();
        if (add.isEmpty() && remove.isEmpty()) return WebEdit.Reply.ok(answer(ctx, point));

        SiteAreas areas = site != null ? ctx.areas(site.getId()) : null;
        if (!add.isEmpty() && group == null) group = createGroup(ctx, point, areas);
        for (Long userId : add) {
            int bits = WebAdmin.membersOf(ctx.env, group.getId()).getOrDefault(userId, 0);
            for (int type : Rights.memberTypes(RIGHTS & ~bits)) addRelationship(ctx.env, userId, group.getId(), type);
            /* the site itself: READ in "– Zugang" */
            RightsModel.Node access = areas != null ? areas.getAccessGroup() : null;
            if (access != null && (WebAdmin.membersOf(ctx.env, access.id).getOrDefault(userId, 0) & Rights.READ) == 0) {
                addRelationship(ctx.env, userId, access.id, ObjectRelationship.MEMBER_READ);
            }
        }
        for (Long userId : remove) {
            int bits = WebAdmin.membersOf(ctx.env, group.getId()).getOrDefault(userId, 0);
            for (int type : Rights.memberTypes(bits)) {
                if (ctx.env.removeRelationship(userId, group.getId(), type)) {
                    ctx.env.log(SQLDataSource.LOG_EVENT.DELETE_RELATIONSHIP, WebAdmin.relationshipLog(userId, group.getId(), type, ACTION));
                }
            }
            removeAccessIfUnused(ctx, areas, site, userId);
        }
        return WebEdit.Reply.ok(answer(ctx, point));
    }

    private static void addRelationship(WebAdmin.Env env, long from, long to, int type) throws Exception {
        env.addRelationship(from, to, type);
        env.log(SQLDataSource.LOG_EVENT.CREATE_RELATIONSHIP, WebAdmin.relationshipLog(from, to, type, ACTION));
    }

    /**
     * The group "&lt;point&gt; – Bedienen" in the directory of the site's area groups ("Bedienung", else "Zugang",
     * "Verwalten" or another area group); it owns the point and is owned by "– Verwalten".
     */
    static JsonObject createGroup(Ctx ctx, JsonObject point, SiteAreas areas) throws Exception {
        Long directory = null;
        List<RightsModel.Node> candidates = new ArrayList<>();
        if (areas != null) {
            candidates.add(areas.getGroup(SiteAreas.Area.OPERATION));
            candidates.add(areas.getAccessGroup());
            candidates.add(areas.getManageGroup());
            for (SiteAreas.Area area : SiteAreas.Area.values()) candidates.add(areas.getGroup(area));
        }
        for (RightsModel.Node node : candidates) {
            if (node == null) continue;
            directory = ctx.env.parent(node.id);
            if (directory != null) break;
        }
        if (directory == null) {
            throw WebAdmin.stop(409, CODE_NO_SHARING, "The site of the control point has no area groups yet: set up the sharing of the"
                    + " site first (Verwaltung → Freigaben)");
        }
        String name = point.getName();
        Map<String, String> names = new LinkedHashMap<>();
        names.put("en", WebObjects.localName(point, "en") + SEPARATOR + WORD_EN);
        names.put("de", WebObjects.localName(point, "de") + SEPARATOR + WORD_DE);
        JsonObject group = ctx.env.create(directory, WebAdmin.CLASS_GROUP, name + SEPARATOR + WORD_DE, names);
        ctx.env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(group.getId(), group.getName(), ACTION));
        if (!has(ctx.env, point.getId(), group.getId(), ObjectRelationship.OWNER)) {
            addRelationship(ctx.env, point.getId(), group.getId(), ObjectRelationship.OWNER);
        }
        RightsModel.Node manage = areas.getManageGroup();
        if (manage != null && !has(ctx.env, group.getId(), manage.id, ObjectRelationship.OWNER)) {
            addRelationship(ctx.env, group.getId(), manage.id, ObjectRelationship.OWNER);
        }
        return group;
    }

    static boolean has(WebAdmin.Env env, long from, long to, int type) {
        for (JsonRelationship rel : env.relationships()) {
            if (rel.getFrom() == from && rel.getTo() == to && rel.getType() == type) return true;
        }
        return false;
    }

    /**
     * Removes READ in "– Zugang" when the user has nothing else at the site: no area level, not "Verwalten", no other
     * control point released.
     */
    private static void removeAccessIfUnused(Ctx ctx, SiteAreas areas, JsonObject site, long userId) throws Exception {
        RightsModel.Node access = areas != null ? areas.getAccessGroup() : null;
        if (access == null || site == null) return;
        if (areas.current().containsKey(userId)) return;
        for (Map.Entry<Long, Integer> e : WebAdmin.groupsOf(ctx.env, userId).entrySet()) {
            if (e.getKey() == access.id || e.getValue() == 0) continue;
            JsonObject other = ctx.env.object(e.getKey());
            if (WebAdmin.deleted(other) || !isReleaseGroupName(other.getName())) continue;
            for (JsonRelationship rel : ctx.env.relationships()) {
                if (rel.getTo() == other.getId() && rel.getType() == ObjectRelationship.OWNER
                        && WebAdmin.below(ctx.env, rel.getFrom(), site.getId())) {
                    return;
                }
            }
        }
        int bits = WebAdmin.membersOf(ctx.env, access.id).getOrDefault(userId, 0);
        for (int type : Rights.memberTypes(bits)) {
            if (ctx.env.removeRelationship(userId, access.id, type)) {
                ctx.env.log(SQLDataSource.LOG_EVENT.DELETE_RELATIONSHIP, WebAdmin.relationshipLog(userId, access.id, type, ACTION));
            }
        }
    }
}
