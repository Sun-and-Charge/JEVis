/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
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
package org.jevis.jeconfig.plugin.dashboard.widget;

import com.fasterxml.jackson.databind.JsonNode;
import org.joda.time.LocalDate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The answer of {@code GET /web/tasks} (tender point 05): open entries of the action plan, nonconformities,
 * maintenance, appointments and reading rounds, as the tasks widget shows them.
 */
public final class TaskList {

    /** One open entry. */
    public static final class Item {
        public final String kind;
        public final long id;
        public final Long planId;
        public final String number;
        public final String title;
        public final String detail;
        public final LocalDate due;
        public final boolean overdue;
        public final String status;
        public final String responsible;
        public final String site;

        Item(String kind, long id, Long planId, String number, String title, String detail, LocalDate due, boolean overdue,
             String status, String responsible, String site) {
            this.kind = kind;
            this.id = id;
            this.planId = planId;
            this.number = number;
            this.title = title;
            this.detail = detail;
            this.due = due;
            this.overdue = overdue;
            this.status = status;
            this.responsible = responsible;
            this.site = site;
        }

        /** @return number and title ("MW 012 Druckluft prüfen"), the title alone without number */
        public String heading() {
            String t = title != null ? title : "";
            return number != null && !number.isEmpty() ? (number + " " + t).trim() : t;
        }
    }

    public final List<Item> items;
    /** all matching entries (items holds at most the limit) */
    public final int total;

    private TaskList(List<Item> items, int total) {
        this.items = items;
        this.total = total;
    }

    /** @return the entries left out by the limit */
    public int more() {
        return Math.max(0, total - items.size());
    }

    public static TaskList empty() {
        return new TaskList(Collections.emptyList(), 0);
    }

    public static TaskList parse(JsonNode answer) {
        if (answer == null || !answer.isObject()) return empty();
        JsonNode body = answer.has("tasks") && answer.get("tasks").isObject() ? answer.get("tasks") : answer;
        List<Item> items = new ArrayList<>();
        for (JsonNode node : body.path("items")) {
            if (!node.isObject() || !node.path("id").canConvertToLong()) continue;
            JsonNode site = node.path("site");
            items.add(new Item(
                    text(node, "kind"),
                    node.path("id").asLong(),
                    node.path("planId").canConvertToLong() && !node.path("planId").isNull() && node.path("planId").isNumber()
                            ? node.path("planId").asLong() : null,
                    text(node, "number"),
                    text(node, "title"),
                    text(node, "detail"),
                    date(text(node, "due")),
                    node.path("overdue").asBoolean(false),
                    text(node, "status"),
                    text(node, "responsible"),
                    site.isObject() ? text(site, "name") : null));
        }
        int total = body.path("total").canConvertToInt() && body.path("total").isNumber() ? body.path("total").asInt() : items.size();
        return new TaskList(items, Math.max(total, items.size()));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static LocalDate date(String text) {
        if (text == null || text.length() < 10) return null;
        try {
            return LocalDate.parse(text.substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }
}
