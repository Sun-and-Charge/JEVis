/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.format.ISODateTimeFormat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Start page of the web app and the Control Center (design system 12, phase 7): one area per module the user sees,
 * each with the number of open entries and the {@value #TOP} most urgent ones. Areas: open alarms (last
 * {@value ResourceWebAlarms#DEFAULT_DAYS} days), due readings, overdue data sources (readouts), actions,
 * nonconformities, appointments and maintenance due within {@value #DAYS} days, invoice deviations checked in the last
 * {@value #INVOICE_DAYS} days. Only entries at or below the scope (organisation or building) if one is given.
 * <p>
 * Answer: {@code {scope, areas: [{key, count, entries, items: [{kind, id, title, detail, time, overdue, count, site, link}],
 * link}]}}; {@code link} = {@code {name, params, query}} of the web route.
 */
final class WebStart {

    static final int TOP = 5;
    static final int DAYS = 14;
    static final int INVOICE_DAYS = 30;

    static final String ALARMS = "alarms";
    static final String READINGS = "readings";
    static final String DATA_SOURCES = "datasources";
    static final String ACTIONS = "actions";
    static final String NONCONFORMITIES = "nonconformities";
    static final String APPOINTMENTS = "appointments";
    static final String MAINTENANCE = "maintenance";
    static final String INVOICES = "invoices";

    /** order of the tiles */
    static final List<String> ORDER = Collections.unmodifiableList(Arrays.asList(
            ALARMS, READINGS, DATA_SOURCES, ACTIONS, NONCONFORMITIES, APPOINTMENTS, MAINTENANCE, INVOICES));

    private WebStart() {
    }

    static Map<String, Object> link(String route, Map<String, Object> params, Map<String, String> query) {
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("name", route);
        link.put("params", params != null ? params : Collections.emptyMap());
        link.put("query", query != null ? query : Collections.emptyMap());
        return link;
    }

    static Map<String, Object> area(String key, int count, List<Map<String, Object>> items, Map<String, Object> link) {
        return area(key, count, count, items, link);
    }

    /** @param entries number of entries the area could list (differs from count for data sources: sources vs points) */
    static Map<String, Object> area(String key, int count, int entries, List<Map<String, Object>> items, Map<String, Object> link) {
        Map<String, Object> area = new LinkedHashMap<>();
        area.put("key", key);
        area.put("count", count);
        area.put("entries", entries);
        area.put("items", items.size() > TOP ? new ArrayList<>(items.subList(0, TOP)) : items);
        area.put("link", link);
        return area;
    }

    static Map<String, Object> item(String kind, long id, String title, String detail, String time, boolean overdue,
                                    Object site, Map<String, Object> link) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("kind", kind);
        item.put("id", id);
        item.put("title", title);
        item.put("detail", detail);
        item.put("time", time);
        item.put("overdue", overdue);
        item.put("site", site);
        item.put("link", link);
        return item;
    }

    // ---------------------------------------------------------------- alarms

    /**
     * @param alarms  the {@code alarms} of {@link ResourceWebAlarms#alarmsJson} (open, newest first)
     * @param inScope row id → at or below the scope
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> alarmsArea(List<Map<String, Object>> alarms, Predicate<Long> inScope) {
        List<Map<String, Object>> items = new ArrayList<>();
        int count = 0;
        for (Map<String, Object> alarm : alarms) {
            Map<String, Object> row = (Map<String, Object>) alarm.get("row");
            Long rowId = row != null && row.get("id") instanceof Number ? ((Number) row.get("id")).longValue() : null;
            if (rowId == null || !inScope.test(rowId)) continue;
            count++;
            if (items.size() >= TOP) continue;
            items.add(item("ALARM", rowId, row.get("name") != null ? String.valueOf(row.get("name")) : null,
                    alarm.get("typeName") != null ? String.valueOf(alarm.get("typeName")) : null,
                    (String) alarm.get("timestamp"), true, alarm.get("site"), link("alarms", null, null)));
        }
        return area(ALARMS, count, items, link("alarms", null, null));
    }

    // ---------------------------------------------------------------- tasks

    /**
     * @param result the answer of {@link WebTasks#list} (items with kind, id, number, title, due, overdue, site, link)
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> tasksArea(String key, Map<String, Object> result, String route) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> task : (List<Map<String, Object>>) result.get("items")) {
            Object number = task.get("number");
            Object title = task.get("title");
            String text = number != null && !String.valueOf(number).isEmpty()
                    ? number + (title != null ? " " + title : "") : (title != null ? String.valueOf(title) : null);
            Map<String, Object> taskLink = (Map<String, Object>) task.get("link");
            Map<String, String> query = taskLink != null && taskLink.get("query") instanceof Map
                    ? (Map<String, String>) taskLink.get("query") : null;
            String name = taskLink != null && taskLink.get("name") != null ? String.valueOf(taskLink.get("name")) : route;
            Object detail = task.get("responsible") != null ? task.get("responsible") : task.get("detail");
            items.add(item(String.valueOf(task.get("kind")), ((Number) task.get("id")).longValue(), text,
                    detail != null ? String.valueOf(detail) : null, (String) task.get("due"),
                    Boolean.TRUE.equals(task.get("overdue")), task.get("site"), link(name, null, query)));
        }
        Object total = result.get("total");
        return area(key, total instanceof Number ? ((Number) total).intValue() : items.size(), items, link(route, null, null));
    }

    // ---------------------------------------------------------------- data sources

    /**
     * @param sources the {@code sources} of {@link WebDataSources#list} (already limited to the scope)
     * @return count = overdue target objects (as the navigation badge), items = sources with overdue targets, most
     * first
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> dataSourcesArea(List<Map<String, Object>> sources) {
        List<Map<String, Object>> late = new ArrayList<>();
        int count = 0;
        for (Map<String, Object> source : sources) {
            int overdue = overdue(source);
            if (overdue <= 0) continue;
            count += overdue;
            late.add(source);
        }
        late.sort(Comparator.comparingInt((Map<String, Object> s) -> -overdue(s))
                .thenComparing(s -> String.valueOf(s.get("name"))));
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> source : late) {
            if (items.size() >= TOP) break;
            long id = ((Number) source.get("id")).longValue();
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("id", id);
            Map<String, Object> item = item("DATA_SOURCE", id, (String) source.get("name"), null,
                    (String) source.get("lastRun"), true, null, link("adminDataSources", params, null));
            item.put("count", overdue(source));
            items.add(item);
        }
        return area(DATA_SOURCES, count, late.size(), items, link("adminDataSources", null, null));
    }

    @SuppressWarnings("unchecked")
    private static int overdue(Map<String, Object> source) {
        Object channels = source.get("channels");
        if (!(channels instanceof Map)) return 0;
        Object overdue = ((Map<String, Object>) channels).get("overdue");
        return overdue instanceof Number ? ((Number) overdue).intValue() : 0;
    }

    // ---------------------------------------------------------------- invoices

    /** One invoice with a deviation (from the latest samples of its attributes). */
    static final class Deviation {
        long id;
        String number;
        String seller;
        String medium;
        DateTime checkedAt;
        Object site;
    }

    /**
     * @param result the stored check result (JSON), null if not checked
     * @return the check time if the result is a deviation checked since {@code since}, else null
     */
    static DateTime deviationSince(JsonNode result, DateTime since) {
        if (result == null || !result.isObject()) return null;
        if (!InvoiceCheck.DEVIATION.equals(result.path("status").asText(null))) return null;
        String at = result.path("checkedAt").asText(null);
        if (at == null) return null;
        try {
            DateTime time = ISODateTimeFormat.dateTimeParser().withOffsetParsed().parseDateTime(at);
            return time.isBefore(since) ? null : time;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static Map<String, Object> invoicesArea(List<Deviation> deviations) {
        List<Deviation> sorted = new ArrayList<>(deviations);
        sorted.sort(Comparator.comparing((Deviation d) -> d.checkedAt).reversed().thenComparingLong(d -> -d.id));
        List<Map<String, Object>> items = new ArrayList<>();
        for (Deviation d : sorted) {
            if (items.size() >= TOP) break;
            Map<String, String> query = new LinkedHashMap<>();
            query.put("check", InvoiceCheck.DEVIATION);
            query.put("id", String.valueOf(d.id));
            String title = d.seller != null ? d.seller + (d.number != null ? " · " + d.number : "") : d.number;
            items.add(item("INVOICE", d.id, title, d.medium, ISODateTimeFormat.dateTime().print(d.checkedAt), false,
                    d.site, link("invoices", null, query)));
        }
        Map<String, String> query = new LinkedHashMap<>();
        query.put("check", InvoiceCheck.DEVIATION);
        return area(INVOICES, deviations.size(), items, link("invoices", null, query));
    }

    /** the text of the latest sample or null */
    static String text(Map<String, JsonSample> samples, String attribute) {
        JsonSample sample = samples != null ? samples.get(attribute) : null;
        return sample != null && sample.getValue() != null && !sample.getValue().trim().isEmpty() ? sample.getValue().trim() : null;
    }

    /** the areas in tile order */
    static List<Map<String, Object>> ordered(Map<String, Map<String, Object>> areas) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (String key : ORDER) {
            if (areas.containsKey(key)) list.add(areas.get(key));
        }
        return list;
    }

    /** scope answer: id and name of the readable scope object, null without scope */
    static Map<String, Object> scopeJson(JsonObject scope) {
        if (scope == null) return null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", scope.getId());
        json.put("name", scope.getName());
        return json;
    }
}
