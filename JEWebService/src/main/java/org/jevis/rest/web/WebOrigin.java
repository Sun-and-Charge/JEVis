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

import org.jevis.commons.ws.json.JsonObject;

import java.util.*;

/**
 * Where the values of a row come from and where they go (docs/WEB-API.md "Origin of rows"), read once per request:
 * <ul>
 *   <li>{@code origin} of a tree item: {@code "calculation"} for the output target of a readable calculation (the
 *   Control Center shows a calculator icon for these), {@code "channel"} for the target of a readable data source
 *   object (channel, data point), else null;</li>
 *   <li>{@code calculatedBy} of a row: the readable calculations writing into it, or into the row it belongs to
 *   (clean data and math data below a calculated row, {@code via});</li>
 *   <li>{@code usedIn} of a row: the readable calculations with an input on the row or on a row below it
 *   ({@code via}), with the variable name.</li>
 * </ul>
 */
final class WebOrigin {

    static final String CALCULATION = "calculation";
    static final String CHANNEL = "channel";
    static final String ATTRIBUTE_IDENTIFIER = "Identifier";
    /** classes whose parent row counts as their own row for "calculatedBy" */
    static final List<String> BELOW_ROW_CLASSES = WebDerived.DERIVED_CLASSES;

    private final WebObjects.Ctx ctx;
    private WebDerived.Model model;
    private Map<Long, List<Map<String, Object>>> channels;

    private WebOrigin(WebObjects.Ctx ctx) {
        this.ctx = ctx;
    }

    /** the origin data of the request (built on first use) */
    static WebOrigin of(WebObjects.Ctx ctx) {
        if (ctx.origin == null) ctx.origin = new WebOrigin(ctx);
        return ctx.origin;
    }

    WebDerived.Model model() throws Exception {
        if (model == null) model = WebDerived.model(WebDerived.graph(ctx.env));
        return model;
    }

    /** row id -> the readable data source objects writing into it ({@link WebDataSources#sources}) */
    Map<Long, List<Map<String, Object>>> channels() throws Exception {
        if (channels == null) channels = WebDataSources.sourceIndex(ctx);
        return channels;
    }

    /** {@code "calculation"}, {@code "channel"} or null; errors leave the origin out */
    String origin(JsonObject object) {
        if (ctx.type(object.getJevisClass(), WebObjects.ATTRIBUTE_VALUE) == null) return null;
        try {
            if (!readableCalculations(object.getId()).isEmpty()) return CALCULATION;
            if (WebDataSources.ROW_CLASSES.contains(object.getJevisClass()) && channels().containsKey(object.getId())) return CHANNEL;
        } catch (Exception ignored) {
            /* the icon falls back to the class icon */
        }
        return null;
    }

    private List<JsonObject> readableCalculations(long target) throws Exception {
        WebDerived.Model m = model();
        if (!m.outputTargets.contains(target)) return Collections.emptyList();
        List<JsonObject> result = new ArrayList<>();
        for (Long calc : m.calculationsOf(target)) {
            JsonObject object = WebObjects.readable(ctx.env, calc);
            if (object != null) result.add(object);
        }
        return result;
    }

    private Map<String, Object> ref(JsonObject object) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", object.getId());
        json.put("name", WebObjects.localName(object, ctx.lang));
        return json;
    }

    private Map<String, Object> calcRef(JsonObject calc) {
        Map<String, Object> json = ref(calc);
        json.put("path", WebDataSettings.pathNames(ctx, calc.getId()));
        return json;
    }

    /**
     * {@code [{id, name, path, via: {id, name}|null}]}: calculations writing into the row, else into the nearest row
     * above it when the object is clean, math or forecast data.
     */
    List<Map<String, Object>> calculatedBy(JsonObject object) throws Exception {
        List<Map<String, Object>> result = new ArrayList<>();
        JsonObject row = object;
        Set<Long> seen = new HashSet<>();
        while (row != null && seen.add(row.getId())) {
            List<JsonObject> calcs = readableCalculations(row.getId());
            if (!calcs.isEmpty()) {
                for (JsonObject calc : calcs) {
                    Map<String, Object> json = calcRef(calc);
                    json.put("via", row.getId() == object.getId() ? null : ref(row));
                    result.add(json);
                }
                break;
            }
            if (!BELOW_ROW_CLASSES.contains(row.getJevisClass())) break;
            Long parent = ctx.env.parent(row.getId());
            row = parent != null ? WebObjects.readable(ctx.env, parent) : null;
        }
        return result;
    }

    /**
     * {@code [{id, name, path, variable, via: {id, name}|null}]}: calculations with an input on the object or on an
     * object below it, sorted by calculation name; one entry per input.
     */
    List<Map<String, Object>> usedIn(JsonObject object) throws Exception {
        WebDerived.Model m = model();
        Map<Long, JsonObject> rows = new LinkedHashMap<>();
        rows.put(object.getId(), object);
        Deque<Long> todo = new ArrayDeque<>(Collections.singletonList(object.getId()));
        while (!todo.isEmpty()) {
            for (Long child : m.children.getOrDefault(todo.pop(), Collections.emptyList())) {
                JsonObject c = WebObjects.readable(ctx.env, child);
                if (c != null && !rows.containsKey(child)) {
                    rows.put(child, c);
                    todo.push(child);
                }
            }
        }
        List<Long> inputs = new ArrayList<>();
        for (Map.Entry<Long, Long> e : m.inputTargets.entrySet()) {
            if (rows.containsKey(e.getValue())) inputs.add(e.getKey());
        }
        if (inputs.isEmpty()) return new ArrayList<>();
        Map<Long, String> identifiers = ctx.env.latestValues(inputs, ATTRIBUTE_IDENTIFIER);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Long input : inputs) {
            Long calcId = m.parents.get(input);
            JsonObject calc = calcId != null ? WebObjects.readable(ctx.env, calcId) : null;
            if (calc == null) continue;
            JsonObject inputObject = m.objects.get(input);
            String variable = identifiers.get(input);
            if ((variable == null || variable.trim().isEmpty()) && inputObject != null) variable = inputObject.getName();
            long target = m.inputTargets.get(input);
            Map<String, Object> json = calcRef(calc);
            json.put("variable", variable);
            json.put("via", target == object.getId() ? null : ref(rows.get(target)));
            result.add(json);
        }
        result.sort(Comparator.comparing((Map<String, Object> j) -> String.valueOf(j.get("name")).toLowerCase(Locale.ROOT))
                .thenComparing(j -> ((Number) j.get("id")).longValue())
                .thenComparing(j -> String.valueOf(j.get("variable"))));
        return result;
    }

    /** adds {@code calculatedBy} and {@code usedIn} to {@code GET objects/{id}} of data rows and base data */
    static void addBlocks(WebObjects.Ctx ctx, JsonObject object, Map<String, Object> result) throws Exception {
        if (WebObjects.CLASS_LINK.equals(object.getJevisClass()) || ctx.isDirectory(object.getJevisClass())) return;
        if (ctx.type(object.getJevisClass(), WebObjects.ATTRIBUTE_VALUE) == null) return;
        WebOrigin origin = of(ctx);
        result.put("calculatedBy", origin.calculatedBy(object));
        result.put("usedIn", origin.usedIn(object));
    }
}
