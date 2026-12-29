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

import java.util.*;

/**
 * What "delete organisation" removes (tender point 16, docs/EXPORT-HANDOVER.md section 5): the organisation with its
 * whole subtree (also the parts in the recycle bin), and users outside the subtree whose every group membership is
 * in a group of the subtree. Nothing else; {@link #deleteRoots()} is checked against the subtree.
 */
public final class PurgePlan {

    public static final String CLASS_ORGANISATION = "Organization";
    public static final String CLASS_USER = "User";
    public static final String CLASS_GROUP = "Group";

    /** a reason why the purge cannot run */
    public static final class Blocker {
        public final String code;
        public final Long id;
        public final String name;
        public final String message;

        Blocker(String code, Long id, String name, String message) {
            this.code = code;
            this.id = id;
            this.name = name;
            this.message = message;
        }

        public Map<String, Object> json() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("code", code);
            json.put("id", id);
            json.put("name", name);
            json.put("message", message);
            return json;
        }
    }

    /** a user touched by the purge */
    public static final class User {
        public final long id;
        public final String account;
        /** the user object is inside the subtree */
        public final boolean inside;
        /** every membership of the user is in a group of the subtree */
        public final boolean exclusive;
        /** "delete" or "keep" */
        public final String action;

        User(long id, String account, boolean inside, boolean exclusive, String action) {
            this.id = id;
            this.account = account;
            this.inside = inside;
            this.exclusive = exclusive;
            this.action = action;
        }
    }

    /** a group of the subtree */
    public static final class Group {
        public final long id;
        public final String name;
        public final int membersOutside;

        Group(long id, String name, int membersOutside) {
            this.id = id;
            this.name = name;
            this.membersOutside = membersOutside;
        }
    }

    public final long organisation;
    /** the organisation and every object below it (parents and recycle bin parents) */
    public final Set<Long> subtree = new LinkedHashSet<>();
    public final List<User> users = new ArrayList<>();
    public final List<Group> groups = new ArrayList<>();
    public final List<Blocker> blockers = new ArrayList<>();

    private PurgePlan(long organisation) {
        this.organisation = organisation;
    }

    /**
     * @param objects     all objects by id (also those in the recycle bin)
     * @param children    child ids by parent id, from PARENT and DELETED_PARENT relationships
     * @param parents     parent id by object id (PARENT), to tell a root
     * @param memberships all membership relationships (user → group, MEMBER_READ … MEMBER_DELETE)
     * @param sysAdmins   ids of the Sys Admin users
     * @param caller      id of the user who purges
     */
    public static PurgePlan plan(long organisation, Map<Long, JsonObject> objects, Map<Long, List<Long>> children,
                                 Map<Long, Long> parents, Collection<JsonRelationship> memberships, Set<Long> sysAdmins,
                                 long caller) {
        PurgePlan plan = new PurgePlan(organisation);
        JsonObject org = objects.get(organisation);
        if (org == null) {
            plan.blockers.add(new Blocker("NOT_FOUND", organisation, null, "The object does not exist"));
            return plan;
        }
        if (!CLASS_ORGANISATION.equals(org.getJevisClass())) {
            plan.blockers.add(new Blocker("NOT_ORGANISATION", organisation, org.getName(), "Only an organisation can be deleted"));
        }
        if (parents.get(organisation) == null) {
            plan.blockers.add(new Blocker("ROOT", organisation, org.getName(), "The organisation has no parent (root object)"));
        }
        Deque<Long> stack = new ArrayDeque<>();
        stack.push(organisation);
        while (!stack.isEmpty()) {
            long id = stack.pop();
            if (!plan.subtree.add(id)) continue;
            for (Long child : children.getOrDefault(id, Collections.emptyList())) stack.push(child);
        }

        Map<Long, Set<Long>> groupsOfUser = new HashMap<>();
        Map<Long, Set<Long>> membersOfGroup = new HashMap<>();
        for (JsonRelationship rel : memberships) {
            if (!isMembership(rel.getType())) continue;
            groupsOfUser.computeIfAbsent(rel.getFrom(), k -> new HashSet<>()).add(rel.getTo());
            membersOfGroup.computeIfAbsent(rel.getTo(), k -> new HashSet<>()).add(rel.getFrom());
        }

        for (long id : plan.subtree) {
            JsonObject object = objects.get(id);
            if (object == null) continue;
            if (CLASS_USER.equals(object.getJevisClass())) {
                Set<Long> outside = new TreeSet<>();
                for (Long group : groupsOfUser.getOrDefault(id, Collections.emptySet())) {
                    if (!plan.subtree.contains(group)) outside.add(group);
                }
                plan.users.add(new User(id, object.getName(), true, outside.isEmpty(), "delete"));
                if (id == caller) {
                    plan.blockers.add(new Blocker("SELF", id, object.getName(), "The caller's own user is inside the organisation"));
                } else if (sysAdmins.contains(id)) {
                    plan.blockers.add(new Blocker("SYS_ADMIN", id, object.getName(), "A Sys Admin user is inside the organisation"));
                } else if (!outside.isEmpty()) {
                    plan.blockers.add(new Blocker("SHARED_USER", id, object.getName(),
                            "The user is also a member of groups outside the organisation " + outside));
                }
            } else if (CLASS_GROUP.equals(object.getJevisClass())) {
                int outside = 0;
                for (Long member : membersOfGroup.getOrDefault(id, Collections.emptySet())) {
                    if (!plan.subtree.contains(member)) outside++;
                }
                plan.groups.add(new Group(id, object.getName(), outside));
            }
        }

        Set<Long> outsideUsers = new TreeSet<>();
        for (long group : plan.subtree) {
            for (Long member : membersOfGroup.getOrDefault(group, Collections.emptySet())) {
                if (!plan.subtree.contains(member)) outsideUsers.add(member);
            }
        }
        for (Long userId : outsideUsers) {
            JsonObject user = objects.get(userId);
            if (user == null || !CLASS_USER.equals(user.getJevisClass())) continue;
            boolean exclusive = true;
            for (Long group : groupsOfUser.getOrDefault(userId, Collections.emptySet())) {
                if (!plan.subtree.contains(group)) {
                    exclusive = false;
                    break;
                }
            }
            boolean delete = exclusive && userId != caller && !sysAdmins.contains(userId);
            plan.users.add(new User(userId, user.getName(), false, exclusive, delete ? "delete" : "keep"));
        }
        return plan;
    }

    static boolean isMembership(int type) {
        return type >= JEVisConstants.ObjectRelationship.MEMBER_READ && type <= JEVisConstants.ObjectRelationship.MEMBER_DELETE;
    }

    /** @return whether the purge may run */
    public boolean allowed() {
        return blockers.isEmpty();
    }

    /**
     * @return the objects to delete with their subtrees: the organisation and the exclusive users outside it
     */
    public List<Long> deleteRoots() {
        List<Long> roots = new ArrayList<>();
        roots.add(organisation);
        for (User user : users) if (!user.inside && "delete".equals(user.action)) roots.add(user.id);
        return roots;
    }

    /**
     * Guard before deleting: every id that the database deletion computed must be in the subtree or be an exclusive
     * user of the plan.
     *
     * @throws IllegalStateException otherwise
     */
    public void check(Collection<Long> toDelete) {
        Set<Long> allowed = new HashSet<>(subtree);
        for (User user : users) if (!user.inside && "delete".equals(user.action)) allowed.add(user.id);
        for (Long id : toDelete) {
            if (!allowed.contains(id)) throw new IllegalStateException("Object " + id + " is outside the organisation " + organisation);
        }
    }
}
