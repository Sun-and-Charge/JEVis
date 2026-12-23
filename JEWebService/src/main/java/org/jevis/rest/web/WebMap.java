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
import org.jevis.commons.alarm.OutageState;
import org.jevis.commons.dashboard.DashboardDefinition;
import org.jevis.commons.dashboard.DashboardResult;
import org.jevis.commons.dashboard.WidgetDefinition;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;

import java.io.File;
import java.util.*;

/**
 * Tender point 06: the places (organisations and buildings with "Latitude"/"Longitude") of the map page
 * ({@code GET /web/map}) and of Map widgets, see docs/WEB-API.md "Tender point 06".
 */
final class WebMap {

    static final String CLASS_ORGANIZATION = ResourceWebNavigation.CLASS_ORGANIZATION;
    static final String CLASS_BUILDING = ResourceWebNavigation.CLASS_BUILDING;
    static final String ATTRIBUTE_LATITUDE = WebObjects.ATTRIBUTE_LATITUDE;
    static final String ATTRIBUTE_LONGITUDE = WebObjects.ATTRIBUTE_LONGITUDE;
    static final String ATTRIBUTION = "© OpenStreetMap-Mitwirkende";

    private static final Logger logger = LogManager.getLogger(WebMap.class);

    private WebMap() {
    }

    /**
     * @param scope readable object whose places (itself and below) are listed, null for all readable places
     * @param tiles the PMTiles file of the server (only whether it exists is answered), null if not configured
     * @return {@code tiles, attribution, places, missing}
     * @throws WebEdit.Stop 404 if the scope is not readable
     */
    static Map<String, Object> places(WebEdit.Store store, Long scope, File tiles, WebFaults.States states) throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        if (scope != null && (lookup.readable(scope) == null || ResourceWebIso.isDeleted(lookup.readable(scope)))) {
            throw WebEdit.Stop.notFound("Object not found");
        }
        List<JsonObject> candidates = new ArrayList<>();
        for (JsonObject object : lookup.readable()) {
            if (!isPlace(object) || ResourceWebIso.isDeleted(object)) continue;
            if (scope != null && !atOrBelow(lookup, object.getId(), scope)) continue;
            candidates.add(object);
        }
        candidates.sort(Comparator.comparing(JsonObject::getName, NaturalOrder.NAMES).thenComparingLong(JsonObject::getId));

        Map<Long, Map<String, Object>> statusById = new HashMap<>();
        List<Map<String, Object>> places = new ArrayList<>();
        List<Map<String, Object>> missing = new ArrayList<>();
        Map<Long, JsonObject> dashboards = dashboards(lookup);
        for (JsonObject object : candidates) {
            Double lat = coordinate(store, object.getId(), ATTRIBUTE_LATITUDE, 90d);
            Double lon = coordinate(store, object.getId(), ATTRIBUTE_LONGITUDE, 180d);
            if (lat == null || lon == null) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", object.getId());
                m.put("name", object.getName());
                m.put("className", object.getJevisClass());
                missing.add(m);
                continue;
            }
            Map<String, Object> place = new LinkedHashMap<>();
            place.put("id", object.getId());
            place.put("name", object.getName());
            place.put("className", object.getJevisClass());
            place.put("lat", lat);
            place.put("lon", lon);
            Long siteId = lookup.siteId(object);
            JsonObject site = siteId != null ? lookup.readable(siteId) : null;
            place.put("site", site != null ? idName(site) : null);
            Map<String, Object> status = new LinkedHashMap<>();
            status.put("alarms", 0);
            status.put("overdue", 0);
            status.put("limits", 0);
            statusById.put(object.getId(), status);
            place.put("status", status);
            JsonObject dashboard = dashboards.get(object.getId());
            place.put("dashboard", dashboard != null ? idName(dashboard) : null);
            places.add(place);
        }
        count(lookup, states, statusById);

        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("tiles", tiles != null && tiles.isFile() && tiles.length() > 0);
        answer.put("attribution", ATTRIBUTION);
        answer.put("places", places);
        answer.put("missing", missing);
        return answer;
    }

    static boolean isPlace(JsonObject object) {
        return CLASS_ORGANIZATION.equals(object.getJevisClass()) || CLASS_BUILDING.equals(object.getJevisClass());
    }

    static boolean atOrBelow(ResourceWebModules.Lookup lookup, long id, long ancestor) {
        Long current = id;
        Set<Long> seen = new HashSet<>();
        while (current != null && seen.add(current)) {
            if (current == ancestor) return true;
            current = lookup.parent(current);
        }
        return false;
    }

    /**
     * @return the value of the coordinate attribute if it is a number in [-max, max], else null
     */
    static Double coordinate(WebEdit.Store store, long id, String attribute, double max) {
        try {
            JsonSample sample = store.latest(id, attribute);
            Double value = WebFaults.number(sample);
            return value != null && Math.abs(value) <= max ? value : null;
        } catch (Exception e) {
            logger.debug("Could not read {} of {}", attribute, id, e);
            return null;
        }
    }

    /**
     * @return by place id: the readable dashboard of the place (nearest site), the first by name
     */
    private static Map<Long, JsonObject> dashboards(ResourceWebModules.Lookup lookup) {
        List<JsonObject> all = new ArrayList<>(lookup.readableOfClass(ResourceWebEditDashboard.CLASS_DASHBOARD));
        all.sort(Comparator.comparing(JsonObject::getName, NaturalOrder.NAMES).thenComparingLong(JsonObject::getId));
        Map<Long, JsonObject> result = new HashMap<>();
        for (JsonObject dashboard : all) {
            if (ResourceWebIso.isDeleted(dashboard)) continue;
            Long site = lookup.siteId(dashboard);
            if (site != null) result.putIfAbsent(site, dashboard);
        }
        return result;
    }

    /**
     * Counts the open alarms and outages of the objects at or below each place (a place also counts those of its
     * buildings).
     */
    private static void count(ResourceWebModules.Lookup lookup, WebFaults.States states, Map<Long, Map<String, Object>> statusById) {
        if (statusById.isEmpty() || states == null) return;
        for (WebFaults.OpenAlarm alarm : states.alarmLines()) {
            if (alarm.entry.getObject() != null) add(lookup, alarm.entry.getObject(), "alarms", statusById);
        }
        for (OutageState.Open outage : states.outages().values()) {
            add(lookup, outage.object, "overdue", statusById);
        }
    }

    private static void add(ResourceWebModules.Lookup lookup, long object, String field, Map<Long, Map<String, Object>> statusById) {
        Long current = object;
        Set<Long> seen = new HashSet<>();
        while (current != null && seen.add(current)) {
            Map<String, Object> status = statusById.get(current);
            if (status != null) status.put(field, ((Integer) status.get(field)) + 1);
            current = lookup.parent(current);
        }
    }

    private static Map<String, Object> idName(JsonObject object) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", object.getId());
        m.put("name", object.getName());
        return m;
    }

    /**
     * Adds {@code map} (the answer of {@code GET /web/map} for the scope of the widget) to every Map widget.
     */
    @SuppressWarnings("unchecked")
    static void addMap(WebEdit.Store store, DashboardDefinition definition, DashboardResult result,
                       Map<String, Object> data, WebFaults.States states, File tiles) {
        Map<String, Object> widgets = (Map<String, Object>) data.get("widgets");
        if (widgets == null || definition.getWidgets() == null) return;
        for (WidgetDefinition widget : definition.getWidgets()) {
            if (!WidgetDefinition.TYPE_MAP.equals(widget.getType())) continue;
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("from", ResourceWebDashboard.string(result.getFrom()));
            w.put("to", ResourceWebDashboard.string(result.getTo()));
            Object scope = widget.getConfig() != null ? widget.getConfig().get("objectId") : null;
            try {
                w.put("map", places(store, scope instanceof Number ? ((Number) scope).longValue() : null, tiles, states));
            } catch (WebEdit.Stop e) {
                w.put("map", null);
                w.put("status", "NO_PERMISSION");
            } catch (Exception e) {
                logger.error("Could not list the places of map widget {}", widget.getUuid(), e);
                w.put("map", null);
                w.put("status", "ERROR");
            }
            widgets.put(String.valueOf(widget.getUuid()), w);
        }
    }
}
