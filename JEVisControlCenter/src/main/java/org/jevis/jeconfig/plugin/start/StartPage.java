/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.start;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The answer of {@code GET /web/start} (design system 12, phase 7), read into plain objects for the start module; the
 * same areas and entries as the start page of the web app.
 */
public final class StartPage {

    /** area key → plugin class name of the module a tile opens ("datasources" = the readouts list of the sidebar) */
    public static final Map<String, String> MODULES;

    static {
        Map<String, String> modules = new LinkedHashMap<>();
        modules.put("alarms", "Alarm Plugin");
        modules.put("readings", "Meter Plugin");
        modules.put("datasources", "datasources");
        modules.put("actions", "Action Plugin");
        modules.put("nonconformities", "Nonconformities Plugin");
        modules.put("appointments", "Appointment Plugin");
        modules.put("maintenance", "Maintenance Plugin");
        modules.put("invoices", "Accounting Plugin");
        MODULES = Collections.unmodifiableMap(modules);
    }

    /** One entry of an area. */
    public static final class Item {
        public final String kind;
        public final long id;
        public final String title;
        public final String detail;
        public final String time;
        public final boolean overdue;
        public final int count;
        public final String site;

        Item(JsonNode node) {
            kind = text(node, "kind");
            id = node.path("id").asLong();
            title = text(node, "title");
            detail = text(node, "detail");
            time = text(node, "time");
            overdue = node.path("overdue").asBoolean(false);
            count = node.path("count").asInt(0);
            site = node.path("site").isObject() ? text(node.path("site"), "name") : null;
        }
    }

    /** One tile with its most urgent entries. */
    public static final class Area {
        public final String key;
        public final int count;
        /** entries the area could list (data sources: sources, while count = overdue data points) */
        public final int entries;
        public final List<Item> items;

        Area(JsonNode node) {
            key = text(node, "key");
            count = node.path("count").asInt(0);
            entries = node.path("entries").asInt(count);
            List<Item> list = new ArrayList<>();
            for (JsonNode item : node.path("items")) list.add(new Item(item));
            items = Collections.unmodifiableList(list);
        }

        /** more entries than listed: "Alle anzeigen" */
        public boolean hasMore() {
            return entries > items.size();
        }

        /** the module the tile opens, null if unknown */
        public String module() {
            return MODULES.get(key);
        }

        /** error for alarms and data sources, warn for the others, ok without entries */
        public String variant() {
            if (count <= 0) return "ok";
            return "alarms".equals(key) || "datasources".equals(key) ? "error" : "warn";
        }
    }

    public final String scopeName;
    public final List<Area> areas;

    private StartPage(String scopeName, List<Area> areas) {
        this.scopeName = scopeName;
        this.areas = areas;
    }

    public static StartPage of(JsonNode json) {
        List<Area> areas = new ArrayList<>();
        if (json != null) {
            for (JsonNode area : json.path("areas")) {
                Area a = new Area(area);
                if (a.key != null) areas.add(a);
            }
        }
        String scope = json != null && json.path("scope").isObject() ? text(json.path("scope"), "name") : null;
        return new StartPage(scope, Collections.unmodifiableList(areas));
    }

    /** every area without entries (and at least one area) */
    public boolean allDone() {
        if (areas.isEmpty()) return false;
        for (Area area : areas) if (area.count > 0) return false;
        return true;
    }

    /** the areas with entries to list */
    public List<Area> urgent() {
        List<Area> list = new ArrayList<>();
        for (Area area : areas) if (!area.items.isEmpty()) list.add(area);
        return list;
    }

    /** date (yyyy-MM-dd) as dd.MM.yyyy, time stamp as dd.MM.yyyy HH:mm in the zone; other text unchanged */
    public static String formatTime(String time, ZoneId zone, Locale locale) {
        if (time == null || time.isEmpty()) return "";
        DateTimeFormatter date = DateTimeFormatter.ofPattern(Locale.GERMAN.getLanguage().equals(locale.getLanguage()) ? "dd.MM.yyyy" : "yyyy-MM-dd");
        try {
            if (time.length() == 10) return LocalDate.parse(time).format(date);
            OffsetDateTime at = OffsetDateTime.parse(time);
            return at.atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern(
                    Locale.GERMAN.getLanguage().equals(locale.getLanguage()) ? "dd.MM.yyyy HH:mm" : "yyyy-MM-dd HH:mm"));
        } catch (DateTimeParseException e) {
            return time;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }
}
