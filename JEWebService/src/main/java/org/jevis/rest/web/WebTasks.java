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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.appointment.Appointment;
import org.jevis.commons.dashboard.DashboardReader;
import org.jevis.commons.iso.ActionItem;
import org.jevis.commons.iso.IsoJson;
import org.jevis.commons.iso.NonconformityItem;
import org.jevis.commons.maintenance.MaintenanceEntry;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The open entries of the modules for the dashboard widget "Tasks" and {@code GET /web/tasks} (tender point 05):
 * actions, nonconformities, maintenance, appointments and reading rounds the user may read, filtered by scope, status
 * and due date, overdue first, then by due date and title.
 */
final class WebTasks {

    private static final Logger logger = LogManager.getLogger(WebTasks.class);

    static final String ACTION = "ACTION";
    static final String NONCONFORMITY = "NONCONFORMITY";
    static final String MAINTENANCE = "MAINTENANCE";
    static final String APPOINTMENT = "APPOINTMENT";
    static final String READING = "READING";

    private WebTasks() {
    }

    /**
     * What to list (the normalised configuration of the widget, {@link DashboardReader#tasks}).
     */
    static final class Query {
        final Set<String> sources = new LinkedHashSet<>();
        Long scope;
        String status = "DUE";
        int days = DashboardReader.TASK_DEFAULT_DAYS;
        int limit = DashboardReader.TASK_DEFAULT_LIMIT;

        /**
         * @param config the normalised {@code config} of a Tasks widget
         */
        @SuppressWarnings("unchecked")
        static Query of(Map<String, Object> config) {
            Query query = new Query();
            Object sources = config.get("sources");
            if (sources instanceof List) {
                for (Object source : (List<Object>) sources) query.sources.add(String.valueOf(source));
            }
            if (config.get("objectId") instanceof Long) query.scope = (Long) config.get("objectId");
            if (config.get("status") instanceof String) query.status = (String) config.get("status");
            if (config.get("days") instanceof Integer) query.days = (Integer) config.get("days");
            if (config.get("limit") instanceof Integer) query.limit = (Integer) config.get("limit");
            return query;
        }

        /**
         * @throws WebEdit.Stop {@code 400} for unknown sources or status
         */
        static Query parse(String sources, Long scope, String status, Integer days, Integer limit) throws WebEdit.Stop {
            Query query = new Query();
            if (sources == null || sources.trim().isEmpty()) {
                query.sources.addAll(DashboardReader.TASK_SOURCES);
            } else {
                for (String source : sources.split(",")) {
                    String name = source.trim().toUpperCase(Locale.ROOT);
                    if (name.isEmpty()) continue;
                    if (!DashboardReader.TASK_SOURCES.contains(name)) throw WebEdit.Stop.badRequest("Unknown source: " + source.trim());
                    query.sources.add(name);
                }
            }
            query.scope = scope != null && scope > 0 ? scope : null;
            if (status != null && !status.trim().isEmpty()) {
                String name = status.trim().toUpperCase(Locale.ROOT);
                if (!DashboardReader.TASK_STATUS.contains(name)) throw WebEdit.Stop.badRequest("Unknown status: " + status.trim());
                query.status = name;
            }
            if (days != null) query.days = Math.max(0, Math.min(DashboardReader.TASK_MAX_DAYS, days));
            if (limit != null) query.limit = Math.max(1, Math.min(DashboardReader.TASK_MAX_LIMIT, limit));
            return query;
        }
    }

    /**
     * One open entry.
     */
    static final class Item {
        String kind;
        long id;
        Long planId;
        String number;
        String title;
        String detail;
        LocalDate due;
        boolean overdue;
        String status;
        String responsible;
        Map<String, Object> site;
        String route;
        final Map<String, String> query = new LinkedHashMap<>();

        Map<String, Object> toJson() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("kind", kind);
            json.put("id", id);
            json.put("planId", planId);
            json.put("number", number);
            json.put("title", title);
            json.put("detail", detail);
            json.put("due", due != null ? due.toString() : null);
            json.put("overdue", overdue);
            json.put("status", status);
            json.put("responsible", responsible);
            Map<String, Object> siteJson = null;
            if (site != null) {
                siteJson = new LinkedHashMap<>();
                siteJson.put("id", site.get("id"));
                siteJson.put("name", site.get("name"));
            }
            json.put("site", siteJson);
            Map<String, Object> link = new LinkedHashMap<>();
            link.put("name", route);
            link.put("query", query);
            json.put("link", link);
            return json;
        }
    }

    /**
     * @return {@code {items, total}}: at most {@code limit} items of all matching ones
     */
    static Map<String, Object> list(WebEdit.Store store, Query query, DateTime now) throws Exception {
        List<Item> items = new ArrayList<>();
        if (query.sources.contains(ACTION)) items.addAll(actions(store, query, now));
        if (query.sources.contains(NONCONFORMITY)) items.addAll(nonconformities(store, query, now));
        if (query.sources.contains(MAINTENANCE)) items.addAll(maintenance(store, query, now));
        if (query.sources.contains(APPOINTMENT)) items.addAll(appointments(store, query, now));
        if (query.sources.contains(READING)) items.addAll(readings(store, query, now));

        List<Item> matching = new ArrayList<>();
        for (Item item : items) {
            if (matches(item, query, store, now)) matching.add(item);
        }
        sort(matching);
        List<Map<String, Object>> json = new ArrayList<>();
        for (int i = 0; i < matching.size() && i < query.limit; i++) json.add(matching.get(i).toJson());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", json);
        result.put("total", matching.size());
        return result;
    }

    static void sort(List<Item> items) {
        items.sort(Comparator.comparing((Item i) -> !i.overdue)
                .thenComparing(i -> i.due, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(i -> i.title != null ? i.title.toLowerCase(Locale.ROOT) : "")
                .thenComparingLong(i -> i.id));
    }

    /**
     * Status filter: OPEN all, OVERDUE only overdue, DUE overdue or due within {@code days} (without due date: no)
     */
    private static boolean matches(Item item, Query query, WebEdit.Store store, DateTime now) {
        switch (query.status) {
            case "OPEN":
                return true;
            case "OVERDUE":
                return item.overdue;
            default:
                if (item.overdue) return true;
                if (item.due == null) return false;
                return !item.due.isAfter(today(store, item.id, now).plusDays(query.days));
        }
    }

    private static LocalDate today(WebEdit.Store store, long id, DateTime now) {
        return now.withZone(zone(store, id)).toLocalDate();
    }

    private static DateTimeZone zone(WebEdit.Store store, long id) {
        try {
            JsonObject object = store.lookup().object(id);
            return object != null ? store.workDay(object).zone : DateTimeZone.getDefault();
        } catch (Exception e) {
            return DateTimeZone.getDefault();
        }
    }

    /**
     * @return whether the object is the scope or below it (no scope: always)
     */
    static boolean inScope(ResourceWebModules.Lookup lookup, JsonObject object, Long scope) {
        if (scope == null) return true;
        Set<Long> visited = new HashSet<>();
        Long current = object.getId();
        while (current != null && visited.add(current)) {
            if (current.equals(scope)) return true;
            current = lookup.parent(current);
        }
        return false;
    }

    // ---------------------------------------------------------------- the sources

    private static String data(WebEdit.Store store, long id) {
        try {
            JsonSample sample = store.latest(id, IsoJson.ATTRIBUTE_DATA);
            if (sample == null) return null;
            byte[] bytes = store.file(id, IsoJson.ATTRIBUTE_DATA, sample);
            return bytes != null ? new String(bytes, StandardCharsets.UTF_8) : null;
        } catch (Exception e) {
            logger.debug("Could not read the data of {}", id, e);
            return null;
        }
    }

    private static String latestValue(WebEdit.Store store, long id, String attribute) {
        try {
            JsonSample sample = store.latest(id, attribute);
            return sample != null ? sample.getValue() : null;
        } catch (Exception e) {
            logger.debug("Could not read {} of {}", attribute, id, e);
            return null;
        }
    }

    private static String text(Object value) {
        if (value == null) return null;
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    @SuppressWarnings("unchecked")
    static List<Item> actions(WebEdit.Store store, Query query, DateTime now) throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        List<Item> items = new ArrayList<>();
        for (JsonObject planObject : ResourceWebIso.plans(lookup, ActionItem.PLAN_CLASS_NAME)) {
            List<JsonObject> objects = new ArrayList<>();
            for (JsonObject item : ResourceWebIso.itemsOf(planObject, ActionItem.CLASS_NAME, lookup)) {
                if (inScope(lookup, item, query.scope)) objects.add(item);
            }
            if (objects.isEmpty()) continue;
            ResourceWebEditIso.Plan plan = ResourceWebEditIso.plan(store, ResourceWebEditIso.Kind.ACTIONS, planObject);
            DateTimeZone zone = plan.zone;
            LocalDate today = now.withZone(zone).toLocalDate();
            Map<String, Object> planJson = ResourceWebIso.actionPlanJson(planObject, plan::attribute, objects,
                    id -> data(store, id), id -> null, id -> 0, lookup, today, zone);
            Map<String, Object> site = (Map<String, Object>) planJson.get("site");
            for (Map<String, Object> action : (List<Map<String, Object>>) planJson.get("actions")) {
                String status = text(action.get("status"));
                if ((status != null && ResourceWebEditIso.isDone(status)) || text(action.get("doneDate")) != null) continue;
                Item item = new Item();
                item.kind = ACTION;
                item.id = ((Number) action.get("id")).longValue();
                item.planId = planObject.getId();
                item.number = text(action.get("number"));
                item.title = text(action.get("title"));
                item.due = IsoJson.localDate((String) action.get("plannedDate"), zone);
                item.overdue = item.due != null && item.due.isBefore(today);
                item.status = status;
                item.responsible = text(action.get("responsible"));
                item.site = site;
                item.route = "actionPlans";
                item.query.put("plan", String.valueOf(item.planId));
                item.query.put("id", String.valueOf(item.id));
                items.add(item);
            }
        }
        return items;
    }

    @SuppressWarnings("unchecked")
    static List<Item> nonconformities(WebEdit.Store store, Query query, DateTime now) throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        List<Item> items = new ArrayList<>();
        for (JsonObject planObject : ResourceWebIso.plans(lookup, NonconformityItem.PLAN_CLASS_NAME)) {
            List<JsonObject> objects = new ArrayList<>();
            for (JsonObject item : ResourceWebIso.itemsOf(planObject, NonconformityItem.CLASS_NAME, lookup)) {
                if (inScope(lookup, item, query.scope)) objects.add(item);
            }
            if (objects.isEmpty()) continue;
            ResourceWebEditIso.Plan plan = ResourceWebEditIso.plan(store, ResourceWebEditIso.Kind.NONCONFORMITIES, planObject);
            DateTimeZone zone = plan.zone;
            Map<String, Object> planJson = ResourceWebIso.nonconformityPlanJson(planObject, plan::attribute, objects,
                    id -> data(store, id), id -> 0, lookup, now.withZone(zone));
            Map<String, Object> site = (Map<String, Object>) planJson.get("site");
            for (Map<String, Object> nc : (List<Map<String, Object>>) planJson.get("items")) {
                if (!Boolean.TRUE.equals(nc.get("open"))) continue;
                Item item = new Item();
                item.kind = NONCONFORMITY;
                item.id = ((Number) nc.get("id")).longValue();
                item.planId = planObject.getId();
                item.number = text(nc.get("number"));
                item.title = text(nc.get("title"));
                item.due = IsoJson.localDate((String) nc.get("plannedDate"), zone);
                item.overdue = Boolean.TRUE.equals(nc.get("overdue"));
                item.status = "OPEN";
                item.responsible = text(nc.get("responsible"));
                item.site = site;
                item.route = "nonconformities";
                item.query.put("plan", String.valueOf(item.planId));
                item.query.put("id", String.valueOf(item.id));
                items.add(item);
            }
        }
        return items;
    }

    static List<Item> maintenance(WebEdit.Store store, Query query, DateTime now) throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        List<Item> items = new ArrayList<>();
        for (JsonObject object : lookup.readableOfClass(MaintenanceEntry.CLASS_NAME)) {
            if (ResourceWebIso.isDeleted(object) || !inScope(lookup, object, query.scope)) continue;
            Map<String, Object> json = ResourceWebModules.maintenanceJson(object,
                    latestValue(store, object.getId(), IsoJson.ATTRIBUTE_DATA), null, lookup);
            String status = text(json.get("status"));
            if (!Boolean.TRUE.equals(json.get("active"))) continue;
            Item item = new Item();
            item.kind = MAINTENANCE;
            item.id = object.getId();
            item.title = text(json.get("title"));
            item.due = day(text(json.get("start")));
            LocalDate today = today(store, object.getId(), now);
            item.overdue = MaintenanceEntry.Status.PLANNED.name().equals(status) && item.due != null && item.due.isBefore(today);
            item.status = status;
            item.site = lookup.site(object);
            item.route = "maintenance";
            item.query.put("id", String.valueOf(item.id));
            items.add(item);
        }
        return items;
    }

    static List<Item> appointments(WebEdit.Store store, Query query, DateTime now) throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        List<Item> items = new ArrayList<>();
        for (JsonObject object : lookup.readableOfClass(Appointment.CLASS_NAME)) {
            if (ResourceWebIso.isDeleted(object) || !inScope(lookup, object, query.scope)) continue;
            LocalDate today = today(store, object.getId(), now);
            Map<String, Object> json = ResourceWebModules.appointmentJson(object,
                    latestValue(store, object.getId(), IsoJson.ATTRIBUTE_DATA), null, lookup, today);
            String status = text(json.get("status"));
            if (!Appointment.Status.OPEN.name().equals(status)) continue;
            Item item = new Item();
            item.kind = APPOINTMENT;
            item.id = object.getId();
            item.title = text(json.get("title"));
            item.due = day(text(json.get("due")));
            item.overdue = Boolean.TRUE.equals(json.get("overdue"));
            item.status = status;
            item.site = lookup.site(object);
            item.route = "appointments";
            item.query.put("id", String.valueOf(item.id));
            items.add(item);
        }
        return items;
    }

    @SuppressWarnings("unchecked")
    static List<Item> readings(WebEdit.Store store, Query query, DateTime now) throws Exception {
        ResourceWebReadingRounds.Session session = new ResourceWebReadingRounds.Session(store, now);
        List<Item> items = new ArrayList<>();
        for (JsonObject object : ResourceWebRegisters.readableOfClasses(session.lookup,
                Collections.singleton(ResourceWebReadingRounds.CLASS_ROUND))) {
            if (ResourceWebIso.isDeleted(object) || !inScope(session.lookup, object, query.scope)) continue;
            Map<String, Object> json = ResourceWebReadingRounds.roundJson(session, object);
            String state = text(json.get("state"));
            if (!Boolean.TRUE.equals(json.get("enabled")) || state == null
                    || !(state.equals("OPEN") || state.equals("LATE") || state.equals("ESCALATED"))) {
                continue;
            }
            Item item = new Item();
            item.kind = READING;
            item.id = object.getId();
            item.title = text(json.get("name"));
            item.detail = json.get("done") + "/" + json.get("total");
            item.due = day(text(json.get("due")));
            item.overdue = state.equals("LATE") || state.equals("ESCALATED");
            item.status = state;
            item.site = (Map<String, Object>) json.get("site");
            item.route = "readings";
            item.query.put("round", String.valueOf(item.id));
            items.add(item);
        }
        return items;
    }

    /**
     * @return the date of {@code yyyy-MM-dd…} (EntryFormat, ISO dates), null if none
     */
    static LocalDate day(String value) {
        if (value == null || value.length() < 10) return null;
        try {
            return LocalDate.parse(value.substring(0, 10));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
