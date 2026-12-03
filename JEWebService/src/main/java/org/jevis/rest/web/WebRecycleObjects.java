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
import org.jevis.api.JEVisException;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.sql.SQLDataSource;

import java.util.*;

/**
 * The recycle bin of the web app for all objects ({@code kind=objects}, E10.2, docs/WEB-API.md "Recycle bin for all
 * objects"): the bin roots the user may read (an object deleted together with a deleted object above it is not listed
 * on its own), restoring them to the original place or below a chosen object, and deleting them for good.
 * <p>
 * Restoring and deleting for good need the delete right on the object; restoring below a chosen object also needs
 * OK_PARENT (as moving in the object administration) and the create right for the class there. The owners of the
 * restored objects are not changed.
 */
final class WebRecycleObjects {

    static final int DEFAULT_LIMIT = 200;
    static final int MAX_LIMIT = 1000;

    private WebRecycleObjects() {
    }

    /** a deleted object whose parent (if any) is not deleted: deleted on its own */
    static boolean isRoot(WebObjects.Env env, JsonObject object) {
        if (!WebObjects.deleted(object)) return false;
        Long parent = env.parent(object.getId());
        if (parent == null) return true;
        JsonObject p = env.object(parent);
        return p == null || !WebObjects.deleted(p);
    }

    /** the readable bin root, else null */
    static JsonObject binRoot(WebObjects.Env env, long id) {
        JsonObject object = env.object(id);
        if (object == null || !env.canRead(object) || !isRoot(env, object)) return null;
        return object;
    }

    /**
     * {@code GET /web/recycle?kind=objects&q=&limit=&offset=}: {@code {total, items}} with the readable bin roots,
     * newest first
     */
    static WebEdit.Reply list(WebObjects.Ctx ctx, String q, Integer limit, Integer offset) {
        WebObjects.Env env = ctx.env;
        String query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<JsonObject> roots = new ArrayList<>();
        for (JsonObject object : env.objects()) {
            if (!env.canRead(object) || !isRoot(env, object)) continue;
            if (!query.isEmpty() && !matches(object, query)) continue;
            roots.add(object);
        }
        roots.sort(Comparator.comparingLong(ResourceWebRecycleBin::deletedMillis).reversed()
                .thenComparing(o -> String.valueOf(WebObjects.localName(o, ctx.lang)).toLowerCase(Locale.ROOT))
                .thenComparing(JsonObject::getId));
        int from = Math.max(0, offset != null ? offset : 0);
        int size = limit == null || limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = from; i < roots.size() && items.size() < size; i++) items.add(entry(ctx, roots.get(i)));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("total", roots.size());
        json.put("offset", from);
        json.put("limit", size);
        json.put("items", items);
        return WebEdit.Reply.ok(json);
    }

    private static boolean matches(JsonObject object, String query) {
        if (String.valueOf(object.getId()).equals(query)) return true;
        if (object.getName() != null && object.getName().toLowerCase(Locale.ROOT).contains(query)) return true;
        for (String name : WebObjects.localNames(object).values()) {
            if (name != null && name.toLowerCase(Locale.ROOT).contains(query)) return true;
        }
        return false;
    }

    /** one entry: name, class, original place, deletion, size of the deleted subtree and the rights */
    static Map<String, Object> entry(WebObjects.Ctx ctx, JsonObject object) {
        WebObjects.Env env = ctx.env;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", object.getId());
        json.put("name", WebObjects.localName(object, ctx.lang));
        json.put("kind", ResourceWebRecycleBin.KIND_OBJECTS);
        json.put("jevisClass", object.getJevisClass());
        json.put("classLabel", ctx.classLabel(object.getJevisClass()));
        json.put("isDirectory", ctx.isDirectory(object.getJevisClass()));
        json.put("deletedAt", ResourceWebRecycleBin.deletedAt(object));
        json.put("deletedBy", deletedBy(env, object));
        json.put("subtreeCount", subtreeCount(env, object.getId()));
        JsonObject parent = originalParent(env, object);
        JsonObject readableParent = parent != null && env.canRead(parent) ? parent : null;
        json.put("parentId", readableParent != null ? readableParent.getId() : null);
        json.put("path", readableParent != null ? path(ctx, readableParent) : null);
        json.put("parentGone", parent == null);
        Long open = nearestLiveAncestor(env, object);
        json.put("openAt", open);
        boolean canDelete = env.canDelete(object);
        json.put("canRestore", canDelete);
        json.put("canDeleteForever", canDelete);
        return json;
    }

    /** number of objects deleted together with the object (deleted descendants along PARENT) */
    static int subtreeCount(WebObjects.Env env, long id) {
        int count = 0;
        Set<Long> seen = new HashSet<>(Collections.singletonList(id));
        Deque<Long> todo = new ArrayDeque<>(Collections.singletonList(id));
        while (!todo.isEmpty()) {
            for (Long child : env.children(todo.pop())) {
                JsonObject object = env.object(child);
                if (object == null || !WebObjects.deleted(object) || !seen.add(child)) continue;
                count++;
                todo.push(child);
            }
        }
        return count;
    }

    /** the first original parent that exists outside the recycle bin, null if there is none */
    static JsonObject originalParent(WebObjects.Env env, JsonObject object) {
        for (Long id : env.deletedParents(object.getId())) {
            JsonObject parent = env.object(id);
            if (parent != null && !WebObjects.deleted(parent)) return parent;
        }
        Long id = env.parent(object.getId());
        JsonObject parent = id != null ? env.object(id) : null;
        return parent != null && !WebObjects.deleted(parent) ? parent : null;
    }

    /**
     * Where a target tree opens: the original parent, or (if it is in the bin as well) its nearest ancestor outside
     * the bin the user may read; null if there is none
     */
    static Long nearestLiveAncestor(WebObjects.Env env, JsonObject object) {
        Set<Long> seen = new HashSet<>(Collections.singletonList(object.getId()));
        Long current = up(env, object.getId());
        while (current != null && seen.add(current)) {
            JsonObject o = env.object(current);
            if (o == null) return null;
            if (!WebObjects.deleted(o) && env.canRead(o)) return current;
            current = up(env, current);
        }
        return null;
    }

    private static Long up(WebObjects.Env env, long id) {
        Long parent = env.parent(id);
        if (parent != null) return parent;
        List<Long> deleted = env.deletedParents(id);
        return deleted.isEmpty() ? null : deleted.get(0);
    }

    /** the local names from the top down to the object */
    static String path(WebObjects.Ctx ctx, JsonObject object) {
        List<String> names = new ArrayList<>();
        for (JsonObject a : WebObjects.ancestors(ctx.env, object.getId())) names.add(WebObjects.localName(a, ctx.lang));
        names.add(WebObjects.localName(object, ctx.lang));
        return String.join(" / ", names);
    }

    static String deletedBy(WebObjects.Env env, JsonObject object) {
        Long user = object.getDeletedBy();
        if (user == null) return null;
        JsonObject userObject = env.object(user);
        return userObject != null ? userObject.getName() : null;
    }

    /** {@code POST /web/recycle/{id}/restore?kind=objects} with an optional {@code {"parent": id}} */
    static WebEdit.Reply restore(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.Env env = ctx.env;
        if (!env.interactive()) return WebEdit.Reply.forbidden("Not allowed for API keys");
        JsonObject object = binRoot(env, id);
        if (object == null) return WebEdit.Reply.notFound("Not in the recycle bin");
        if (!env.canDelete(object)) {
            throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "Restoring needs the delete right on the object");
        }
        Long parentId = body != null && !body.trim().isEmpty() ? parent(WebEdit.body(body)) : null;
        JsonObject target;
        if (parentId != null) {
            target = WebObjects.readable(env, parentId);
            if (target == null) return WebEdit.Reply.notFound("Target not found");
            if (!WebObjects.allowedUnder(ctx, object, target)) {
                throw WebAdmin.stop(400, WebObjects.CODE_CLASS_NOT_ALLOWED, "This class is not allowed below " + target.getName());
            }
            if (!env.canCreate(target, object.getJevisClass())) {
                throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No right to create this class below the target");
            }
        } else {
            target = originalParent(env, object);
            if (target == null) return parentGone();
        }
        try {
            env.restore(object, target.getId());
        } catch (JEVisException e) {
            if (e.getCode() == 409) return parentGone();
            if (e.getCode() == 3021) return WebEdit.Reply.forbidden("Not allowed to restore this object");
            throw e;
        }
        env.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT,
                "restore " + WebEdit.objectLog(id, object.getName(), ResourceWebRecycleBin.ACTION_RESTORE));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", object.getId());
        json.put("name", WebObjects.localName(object, ctx.lang));
        json.put("kind", ResourceWebRecycleBin.KIND_OBJECTS);
        json.put("parentId", target.getId());
        json.put("path", env.canRead(target) ? path(ctx, target) : null);
        return WebEdit.Reply.ok(json);
    }

    /** {@code DELETE /web/recycle/{id}?kind=objects}: the bin root and its subtree for good */
    static WebEdit.Reply delete(WebObjects.Ctx ctx, long id) throws Exception {
        WebObjects.Env env = ctx.env;
        if (!env.interactive()) return WebEdit.Reply.forbidden("Not allowed for API keys");
        JsonObject object = binRoot(env, id);
        if (object == null) return WebEdit.Reply.notFound("Not in the recycle bin");
        if (!env.canDelete(object)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No delete right on this object");
        env.log(SQLDataSource.LOG_EVENT.DELETE_OBJECT, WebEdit.objectLog(id, object.getName(), ResourceWebRecycleBin.ACTION_DELETE));
        env.deleteForever(object);
        return WebEdit.Reply.noContent();
    }

    private static WebEdit.Reply parentGone() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("parentGone", true);
        return WebEdit.Reply.conflict(json);
    }

    private static Long parent(JsonNode body) throws WebEdit.Stop {
        JsonNode node = body.get("parent");
        if (node == null || node.isNull()) return null;
        if (!node.isIntegralNumber() || !node.canConvertToLong()) throw WebEdit.Stop.badRequest("Invalid parent");
        return node.asLong();
    }
}
