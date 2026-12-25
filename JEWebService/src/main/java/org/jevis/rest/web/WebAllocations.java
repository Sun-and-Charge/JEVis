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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.jevis.commons.allocation.AllocationShares;
import org.jevis.commons.calculation.CalcInputType;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;

import java.util.*;

/**
 * Allocation of a consumption row by area or percentage (tender point R19 part 1, docs/R19-ALLOCATION-GROUPS-SAVINGS.md
 * 1): one stored calculation and output row per target and one for the rest, recognised by the "Allocation" object
 * that holds the definition and by the "Allocation" attribute of its calculations.
 */
final class WebAllocations {

    static final String CLASS_ALLOCATION = "Allocation";
    static final String ATTRIBUTE_ALLOCATION = "Allocation";
    static final String LOG_CREATE = "allocation-create";
    static final String LOG_UPDATE = "allocation-update";
    static final String LOG_DELETE = "allocation-delete";
    static final String SHARES_OVER_100 = "SHARES_OVER_100";
    static final String AREA_MISSING = "AREA_MISSING";
    static final String OK = "OK", CHANGED = "CHANGED", BROKEN = "BROKEN";
    static final String KEY_REST = "rest";
    static final String[] DIR_ALLOCATIONS = {"Umlagen", "Allocations"};
    static final String[] DIR_AREAS = {"Flächen", "Areas"};

    private WebAllocations() {
    }

    // ---------------------------------------------------------------- stored definition

    @JsonIgnoreProperties(ignoreUnknown = true)
    static final class Definition {
        public int version = 1;
        public String name;
        public long source;
        public String basis;
        public Long total;
        public List<Target> targets = new ArrayList<>();
        public Rest rest;
        /** the Data Directory of the output rows */
        public Long dataDir;
        public String updatedAt;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static final class Target {
        public String key;
        public String name;
        public Long area;
        public Double percent;
        public Long output;
        public Long calc;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static final class Rest {
        public String name;
        public Long output;
        public Long calc;
    }

    // ---------------------------------------------------------------- request

    static final class NewArea {
        String name;
        double value;
        LocalDate validFrom;
    }

    static final class RequestTarget {
        String key;
        String name;
        Long area;
        Double percent;
        NewArea newArea;
    }

    static final class Request {
        String name;
        Long source;
        String basis;
        Long total;
        /** a new total area row created on save (AREA only, instead of total) */
        NewArea totalNew;
        String version;
        final List<RequestTarget> targets = new ArrayList<>();
    }

    static Request parse(String body, boolean withName, boolean withVersion) throws WebEdit.Stop {
        JsonNode root;
        try {
            root = WebStoredCalcs.MAPPER.readTree(body == null || body.trim().isEmpty() ? "{}" : body);
        } catch (Exception e) {
            throw WebStoredCalcs.stop(400, null, "Invalid JSON");
        }
        List<String> problems = new ArrayList<>();
        Request r = new Request();
        r.name = root.path("name").asText("").trim();
        if (withName) {
            if (r.name.isEmpty()) problems.add("Missing name");
            else if (r.name.length() > AllocationShares.MAX_NAME) problems.add("Name longer than " + AllocationShares.MAX_NAME + " characters");
            else if (r.name.chars().anyMatch(Character::isISOControl)) problems.add("Name with control characters");
        }
        r.source = WebObjects.id(root.get("source"));
        if (r.source == null) problems.add("Missing source");
        r.basis = root.path("basis").asText("");
        if (!AllocationShares.AREA.equals(r.basis) && !AllocationShares.PERCENT.equals(r.basis)) problems.add("basis must be AREA or PERCENT");
        r.total = AllocationShares.AREA.equals(r.basis) ? WebObjects.id(root.get("total")) : null;
        JsonNode totalNew = root.get("totalNew");
        if (AllocationShares.AREA.equals(r.basis) && totalNew != null && totalNew.isObject()) {
            if (r.total != null) problems.add("total and totalNew cannot both be given");
            else r.totalNew = newArea(totalNew, "Gesamtfläche", "totalNew", problems);
        }
        if (withVersion) {
            r.version = root.path("version").asText(null);
            if (r.version == null || r.version.trim().isEmpty()) problems.add("version missing");
        }
        List<String> names = new ArrayList<>();
        for (JsonNode t : root.path("targets")) {
            RequestTarget target = new RequestTarget();
            target.key = t.hasNonNull("key") ? t.get("key").asText() : null;
            target.name = t.path("name").asText("").trim();
            names.add(target.name);
            if (AllocationShares.AREA.equals(r.basis)) {
                target.area = WebObjects.id(t.get("area"));
                JsonNode n = t.get("newArea");
                if (target.area == null && n != null && n.isObject()) {
                    target.newArea = newArea(n, target.name, "newArea", problems);
                }
                if (target.area == null && target.newArea == null) problems.add("Area row missing: " + target.name);
            } else if (AllocationShares.PERCENT.equals(r.basis)) {
                JsonNode p = t.get("percent");
                target.percent = p != null && p.isNumber() ? p.asDouble() : null;
            }
            r.targets.add(target);
        }
        problems.addAll(AllocationShares.checkNames(names));
        if (AllocationShares.PERCENT.equals(r.basis)) {
            List<Double> percents = new ArrayList<>();
            for (RequestTarget t : r.targets) percents.add(t.percent);
            for (String p : AllocationShares.checkPercents(percents)) {
                if (!SHARES_OVER_100.equals(p)) problems.add(p);
            }
        }
        if (!problems.isEmpty()) throw new WebEdit.Stop(WebStoredCalcs.error(400, null, problems));
        return r;
    }

    /** a new area row of the request: name (default {@code fallback}), value &gt; 0, validFrom yyyy-MM-dd */
    static NewArea newArea(JsonNode n, String fallback, String field, List<String> problems) {
        NewArea area = new NewArea();
        area.name = n.path("name").asText(fallback).trim();
        if (area.name.isEmpty()) area.name = fallback;
        if (!n.path("value").isNumber() || !(n.path("value").asDouble() > 0)) problems.add(field + ".value must be more than 0: " + area.name);
        area.value = n.path("value").asDouble();
        try {
            area.validFrom = LocalDate.parse(n.path("validFrom").asText(""));
        } catch (Exception e) {
            problems.add(field + ".validFrom must be yyyy-MM-dd: " + area.name);
        }
        return area;
    }

    // ---------------------------------------------------------------- plan (preview and save)

    /** the resolved request: rows, site, settings of the outputs and the share history */
    static final class Plan {
        Request request;
        JsonObject sourceClean;
        JsonObject sourceData;
        String sourceName;
        JsonObject site;
        DateTimeZone zone;
        String unit;
        String period;
        String medium;
        List<AllocationShares.Step> history;
        boolean withRest;
        final List<Map<String, Object>> warnings = new ArrayList<>();
        final List<Map<String, Object>> problems = new ArrayList<>();
    }

    static Map<String, Object> note(String code, String message) {
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("code", code);
        n.put("message", message);
        return n;
    }

    static Plan plan(WebObjects.Ctx ctx, Request r) throws Exception {
        WebObjects.Env env = ctx.env;
        boolean de = WebDataSettings.german(ctx.lang);
        Plan plan = new Plan();
        plan.request = r;
        long clean = WebRegressionModels.cleanRow(env, r.source);
        plan.sourceClean = env.object(clean);
        WebCo2.Model model = new WebCo2.Model(ctx);
        WebCo2.Row row = model.row(plan.sourceClean);
        plan.sourceData = row.data;
        plan.sourceName = row.name;
        if (!WebRegressionModels.quantity(env, clean)) {
            throw WebStoredCalcs.stop(400, "NO_QUANTITY", de ? "Nur Verbrauchsreihen („Wert ist eine Menge“) können umgelegt werden"
                    : "Only quantity rows (\"Value is a Quantity\") can be allocated");
        }
        plan.site = WebRegressionModels.site(env, clean);
        if (plan.site == null) throw WebEdit.Stop.notFound("The source row lies in no site");
        plan.zone = WebRegressionModels.zone(ctx, clean);
        plan.unit = row.unit;
        plan.period = WebCo2.period(env, clean);
        plan.medium = row.medium != null ? row.medium.name() : null;

        if (AllocationShares.AREA.equals(r.basis)) {
            List<SortedMap<Long, Double>> areas = new ArrayList<>();
            for (RequestTarget t : r.targets) {
                if (t.area != null) {
                    areas.add(WebStoredCalcs.values(env, requireArea(env, t.area).getId(), null, null));
                } else {
                    SortedMap<Long, Double> synthetic = new TreeMap<>();
                    synthetic.put(t.newArea.validFrom.toDateTimeAtStartOfDay(plan.zone).getMillis(), t.newArea.value);
                    areas.add(synthetic);
                }
            }
            SortedMap<Long, Double> total = null;
            if (r.total != null) {
                total = WebStoredCalcs.values(env, requireArea(env, r.total).getId(), null, null);
            } else if (r.totalNew != null) {
                total = new TreeMap<>();
                total.put(r.totalNew.validFrom.toDateTimeAtStartOfDay(plan.zone).getMillis(), r.totalNew.value);
            }
            plan.history = AllocationShares.areaHistory(areas, total);
            plan.withRest = total != null;
            AllocationShares.Step over = AllocationShares.over100(plan.history);
            if (over != null) {
                String date = WebCo2.date(over.validFrom, plan.zone);
                plan.problems.add(note(SHARES_OVER_100, de ? "Die Anteile ergeben ab " + date + " mehr als 100 %" : "The shares exceed 100 % from " + date));
            }
            org.jevis.commons.ws.sql.tables.SampleTable.Stats stats = null;
            try {
                stats = env.stats(clean, WebObjects.ATTRIBUTE_VALUE, null, null);
            } catch (Exception e) {
                stats = null;
            }
            long first = stats != null && stats.first != null ? stats.first.getMillis() : Long.MAX_VALUE;
            for (int i : AllocationShares.missingAt(plan.history, first == Long.MAX_VALUE ? Long.MAX_VALUE : first, r.targets.size())) {
                String name = r.targets.get(i).name;
                plan.warnings.add(note(AREA_MISSING, de ? "Für „" + name + "“ fehlt beim ersten Wert der Quelle eine Fläche > 0; die Reihe bleibt bis dahin leer"
                        : "\"" + name + "\" has no area > 0 at the first source value; its row stays empty until then"));
            }
        } else {
            List<Double> percents = new ArrayList<>();
            for (RequestTarget t : r.targets) percents.add(t.percent);
            plan.history = AllocationShares.percentHistory(percents);
            plan.withRest = AllocationShares.hasRest(AllocationShares.PERCENT, false, percents);
            if (AllocationShares.checkPercents(percents).contains(SHARES_OVER_100)) {
                plan.problems.add(note(SHARES_OVER_100, de ? "Die Anteile ergeben mehr als 100 %" : "The shares exceed 100 %"));
            }
        }
        return plan;
    }

    /** a readable area row (Base Data or another data row), else 404 */
    static JsonObject requireArea(WebObjects.Env env, long id) throws WebEdit.Stop {
        JsonObject o = WebObjects.readable(env, id);
        if (o == null || !(WebStoredCalcs.CLASS_BASE_DATA.equals(o.getJevisClass()) || WebObjects.CLASS_DATA.equals(o.getJevisClass())
                || WebObjects.CLASS_CLEAN_DATA.equals(o.getJevisClass()))) {
            throw WebEdit.Stop.notFound("Area row " + id + " is no readable data row");
        }
        return o;
    }

    static String restName(String lang) {
        return WebDataSettings.german(lang) ? "Rest / Allgemeinfläche" : "Rest / common areas";
    }

    static List<Map<String, Object>> shareJson(List<AllocationShares.Step> history, int index, DateTimeZone zone) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (AllocationShares.Step step : history) {
            Double p = index < 0 ? step.rest : index < step.percents.size() ? step.percents.get(index) : null;
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("validFrom", step.validFrom != null ? WebCo2.date(step.validFrom, zone) : null);
            s.put("percent", p);
            list.add(s);
        }
        return list;
    }

    /** {@code POST allocations/preview} */
    static Map<String, Object> preview(WebObjects.Ctx ctx, String body) throws Exception {
        Request r = parse(body, false, false);
        Plan plan = plan(ctx, r);
        Map<String, Object> json = new LinkedHashMap<>();
        List<Map<String, Object>> shares = new ArrayList<>();
        for (int i = 0; i < r.targets.size(); i++) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("key", r.targets.get(i).key != null ? r.targets.get(i).key : "t" + (i + 1));
            s.put("name", r.targets.get(i).name);
            s.put("history", shareJson(plan.history, i, plan.zone));
            shares.add(s);
        }
        json.put("shares", shares);
        Map<String, Object> rest = null;
        if (plan.withRest) {
            rest = new LinkedHashMap<>();
            rest.put("name", restName(ctx.lang));
            rest.put("history", shareJson(plan.history, -1, plan.zone));
        }
        json.put("rest", rest);
        json.put("unit", plan.unit);
        json.put("warnings", plan.warnings);
        json.put("problems", plan.problems);
        json.put("objects", objects(ctx, plan));
        return json;
    }

    /** the objects a save creates */
    static List<Map<String, Object>> objects(WebObjects.Ctx ctx, Plan plan) {
        boolean de = WebDataSettings.german(ctx.lang);
        String site = WebObjects.localName(plan.site, ctx.lang);
        String calcPath = site + " / " + (de ? "Berechnungen / Umlagen / " : "Calculations / Allocations / ") + plan.request.name;
        String dataPath = site + " / " + (de ? "Daten / Umlagen / " : "Data / Allocations / ") + plan.request.name;
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(object("CREATE", CLASS_ALLOCATION, plan.request.name, calcPath));
        if (plan.request.totalNew != null) list.add(object("CREATE", WebStoredCalcs.CLASS_BASE_DATA, areaName(ctx.lang, plan.request.totalNew.name),
                site + " / " + (de ? "Stammdaten / Flächen" : "Base data / Areas")));
        for (RequestTarget t : plan.request.targets) {
            if (t.newArea != null) list.add(object("CREATE", WebStoredCalcs.CLASS_BASE_DATA, areaName(ctx.lang, t.newArea.name),
                    site + " / " + (de ? "Stammdaten / Flächen" : "Base data / Areas")));
            list.add(object("CREATE", WebObjects.CLASS_CALCULATION, plan.request.name + " – " + t.name, calcPath));
            list.add(object("CREATE", WebObjects.CLASS_DATA, plan.sourceName + " – " + t.name, dataPath));
        }
        if (plan.withRest) {
            list.add(object("CREATE", WebObjects.CLASS_CALCULATION, plan.request.name + " – " + restName(ctx.lang), calcPath));
            list.add(object("CREATE", WebObjects.CLASS_DATA, plan.sourceName + " – " + restName(ctx.lang), dataPath));
        }
        return list;
    }

    private static Map<String, Object> object(String action, String kind, String name, String path) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("action", action);
        o.put("kind", kind);
        o.put("name", name);
        o.put("path", path);
        return o;
    }

    static String areaName(String lang, String name) {
        return (WebDataSettings.german(lang) ? "Fläche – " : "Area – ") + name;
    }

    // ---------------------------------------------------------------- directories

    static List<ResourceWebCo2.Dir> calcDirs() {
        return Arrays.asList(ResourceWebCo2.calcDirs().get(0), new ResourceWebCo2.Dir(WebCo2.CLASS_CALCULATION_DIRECTORY, DIR_ALLOCATIONS, false));
    }

    static List<ResourceWebCo2.Dir> dataDirs() {
        return Arrays.asList(ResourceWebCo2.dataDirs().get(0), new ResourceWebCo2.Dir(WebCo2.CLASS_DATA_DIRECTORY, DIR_ALLOCATIONS, false));
    }

    static List<ResourceWebCo2.Dir> areaDirs() {
        return Arrays.asList(ResourceWebCo2.factorDirs().get(0), new ResourceWebCo2.Dir(WebCo2.CLASS_BASE_DATA_DIRECTORY, DIR_AREAS, false));
    }

    // ---------------------------------------------------------------- create

    static WebEdit.Reply create(WebObjects.Ctx ctx, String body, DateTime now) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        Request r = parse(body, true, false);
        Plan plan = plan(ctx, r);
        WebObjects.Env env = ctx.env;
        boolean de = WebDataSettings.german(ctx.lang);
        if (!plan.problems.isEmpty()) {
            List<String> messages = new ArrayList<>();
            for (Map<String, Object> p : plan.problems) messages.add(String.valueOf(p.get("message")));
            return WebStoredCalcs.error(400, String.valueOf(plan.problems.get(0).get("code")), messages);
        }
        boolean newAreas = r.totalNew != null || r.targets.stream().anyMatch(t -> t.newArea != null);
        if (!ResourceWebCo2.canEnsure(ctx, plan.site, calcDirs(), CLASS_ALLOCATION)
                || !ResourceWebCo2.canEnsure(ctx, plan.site, dataDirs(), WebCo2.CLASS_DATA_DIRECTORY)
                || newAreas && !ResourceWebCo2.canEnsure(ctx, plan.site, areaDirs(), WebStoredCalcs.CLASS_BASE_DATA)) {
            return WebEdit.Reply.forbidden("No right to create calculations, rows or areas in the site");
        }
        JsonObject calcRoot = findDirs(env, plan.site, calcDirs());
        if (calcRoot != null) {
            for (JsonObject c : WebObjects.readableChildren(env, calcRoot.getId())) {
                if (CLASS_ALLOCATION.equals(c.getJevisClass()) && r.name.equalsIgnoreCase(String.valueOf(c.getName()).trim())) {
                    return WebStoredCalcs.error(400, "NAME_EXISTS", Collections.singletonList(de ? "Eine Umlage „" + r.name + "“ gibt es schon"
                            : "An allocation named \"" + r.name + "\" exists already"));
                }
            }
        }
        List<JsonObject> created = new ArrayList<>();
        try {
            if (calcRoot == null) calcRoot = ResourceWebCo2.ensureDirs(ctx, plan.site, calcDirs(), LOG_CREATE);
            JsonObject dataRoot = ResourceWebCo2.ensureDirs(ctx, plan.site, dataDirs(), LOG_CREATE);
            Definition d = new Definition();
            d.name = r.name;
            d.source = plan.sourceClean.getId();
            d.basis = r.basis;
            JsonObject allocation = createObject(ctx, calcRoot, CLASS_ALLOCATION, r.name, created, LOG_CREATE);
            JsonObject dataDir = createObject(ctx, dataRoot, WebCo2.CLASS_DATA_DIRECTORY, r.name, created, LOG_CREATE);
            d.dataDir = dataDir.getId();
            createAreas(ctx, plan, r, now, created, LOG_CREATE);
            d.total = r.total;
            for (int i = 0; i < r.targets.size(); i++) {
                Target t = new Target();
                t.key = "t" + (i + 1);
                t.name = r.targets.get(i).name;
                t.area = r.targets.get(i).area;
                t.percent = r.targets.get(i).percent;
                d.targets.add(t);
            }
            for (int i = 0; i < d.targets.size(); i++) buildTarget(ctx, plan, d, allocation, dataDir, i, now, created, LOG_CREATE);
            if (plan.withRest) {
                d.rest = new Rest();
                d.rest.name = restName(ctx.lang);
                buildRest(ctx, plan, d, allocation, dataDir, now, created, LOG_CREATE);
            }
            d.updatedAt = WebStoredCalcs.nextVersion(now, plan.zone, null);
            WebCo2.write(ctx, allocation, WebStoredCalcs.ATTRIBUTE_DEFINITION, now, WebStoredCalcs.MAPPER.writeValueAsString(d), LOG_CREATE);
            WebCo2.write(ctx, allocation, WebCo2.ATTRIBUTE_ENABLED, now, "true", LOG_CREATE);
            return WebEdit.Reply.created(read(ctx, allocation.getId()));
        } catch (Exception e) {
            WebStoredCalcs.rollback(env, created, LOG_CREATE, e);
            throw e;
        }
    }

    /** the directory at the end of the levels, null if one is missing */
    static JsonObject findDirs(WebObjects.Env env, JsonObject site, List<ResourceWebCo2.Dir> dirs) {
        JsonObject current = site;
        for (ResourceWebCo2.Dir dir : dirs) {
            current = ResourceWebCo2.findDir(env, current.getId(), dir);
            if (current == null) return null;
        }
        return current;
    }

    static JsonObject createObject(WebObjects.Ctx ctx, JsonObject parent, String cls, String name, List<JsonObject> created, String action) throws Exception {
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, name);
        JsonObject object = ctx.env.create(parent.getId(), cls, name, names);
        created.add(object);
        WebCo2.logCreate(ctx.env, object, action);
        return object;
    }

    /** the new area rows of the request ("Fläche – name", m², value at its date); sets the target's area id */
    static void createAreas(WebObjects.Ctx ctx, Plan plan, Request r, DateTime now, List<JsonObject> created, String action) throws Exception {
        JsonObject areaDir = null;
        if (r.totalNew != null) {
            areaDir = ResourceWebCo2.ensureDirs(ctx, plan.site, areaDirs(), action);
            r.total = createArea(ctx, plan, areaDir, r.totalNew, created, action).getId();
            r.totalNew = null;
        }
        for (RequestTarget t : r.targets) {
            if (t.newArea == null) continue;
            if (areaDir == null) areaDir = ResourceWebCo2.ensureDirs(ctx, plan.site, areaDirs(), action);
            t.area = createArea(ctx, plan, areaDir, t.newArea, created, action).getId();
            t.newArea = null;
        }
    }

    private static JsonObject createArea(WebObjects.Ctx ctx, Plan plan, JsonObject areaDir, NewArea n, List<JsonObject> created, String action) throws Exception {
        JsonObject area = createObject(ctx, areaDir, WebStoredCalcs.CLASS_BASE_DATA, areaName(ctx.lang, n.name), created, action);
        WebObjects.rates(ctx, area, "", WebCo2.unitOf("m²"));
        DateTime settingsStart = new DateTime(1990, 1, 1, 0, 0, ctx.zone);
        WebCo2.write(ctx, area, WebCo2.ATTRIBUTE_QUANTITY, settingsStart, "false", action);
        WebCo2.write(ctx, area, WebCo2.ATTRIBUTE_DIFFERENTIAL, settingsStart, "false", action);
        WebCo2.write(ctx, area, WebObjects.ATTRIBUTE_VALUE, n.validFrom.toDateTimeAtStartOfDay(plan.zone), AllocationShares.number(n.value), action);
        return area;
    }

    /** the inputs every calculation of the allocation has */
    static List<WebStoredCalcs.InputSpec> inputs(Definition d) {
        List<WebStoredCalcs.InputSpec> inputs = new ArrayList<>();
        inputs.add(new WebStoredCalcs.InputSpec(AllocationShares.SOURCE, d.source, CalcInputType.PERIODIC, null));
        if (AllocationShares.AREA.equals(d.basis)) {
            for (int i = 0; i < d.targets.size(); i++) {
                inputs.add(new WebStoredCalcs.InputSpec(AllocationShares.areaIdentifier(i), d.targets.get(i).area, CalcInputType.NON_PERIODIC, null));
            }
            if (d.total != null) inputs.add(new WebStoredCalcs.InputSpec(AllocationShares.TOTAL, d.total, CalcInputType.NON_PERIODIC, null));
        }
        return inputs;
    }

    static String expression(Definition d, int index) {
        if (index < 0) {
            List<Double> percents = new ArrayList<>();
            for (Target t : d.targets) percents.add(t.percent);
            return AllocationShares.restExpression(d.basis, d.targets.size(), percents);
        }
        return AllocationShares.targetExpression(d.basis, index, d.targets.size(), d.total != null, d.targets.get(index).percent);
    }

    static WebStoredCalcs.RowSpec rowSpec(Plan plan, String targetName) {
        WebStoredCalcs.RowSpec spec = new WebStoredCalcs.RowSpec();
        spec.name = plan.sourceName + " – " + targetName;
        spec.period = plan.period;
        spec.unit = plan.unit;
        spec.medium = plan.medium;
        return spec;
    }

    static void buildTarget(WebObjects.Ctx ctx, Plan plan, Definition d, JsonObject allocation, JsonObject dataDir, int i, DateTime now,
                            List<JsonObject> created, String action) throws Exception {
        Target t = d.targets.get(i);
        JsonObject row = WebStoredCalcs.dataRow(ctx, dataDir, rowSpec(plan, t.name), created, action);
        JsonObject calc = WebStoredCalcs.calculation(ctx, allocation, d.name + " – " + t.name, expression(d, i), inputs(d), row, now, created, action);
        marker(ctx, calc, allocation.getId(), t.key, now, action);
        WebCo2.write(ctx, calc, WebCo2.ATTRIBUTE_ENABLED, now, "true", action);
        t.output = row.getId();
        t.calc = calc.getId();
    }

    static void buildRest(WebObjects.Ctx ctx, Plan plan, Definition d, JsonObject allocation, JsonObject dataDir, DateTime now,
                          List<JsonObject> created, String action) throws Exception {
        JsonObject row = WebStoredCalcs.dataRow(ctx, dataDir, rowSpec(plan, d.rest.name), created, action);
        JsonObject calc = WebStoredCalcs.calculation(ctx, allocation, d.name + " – " + d.rest.name, expression(d, -1), inputs(d), row, now, created, action);
        marker(ctx, calc, allocation.getId(), KEY_REST, now, action);
        WebCo2.write(ctx, calc, WebCo2.ATTRIBUTE_ENABLED, now, "true", action);
        d.rest.output = row.getId();
        d.rest.calc = calc.getId();
    }

    static void marker(WebObjects.Ctx ctx, JsonObject calc, long allocation, String key, DateTime now, String action) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allocation", allocation);
        m.put("key", key);
        WebCo2.write(ctx, calc, ATTRIBUTE_ALLOCATION, now, WebStoredCalcs.MAPPER.writeValueAsString(m), action);
    }

    // ---------------------------------------------------------------- read and list

    static Object[] require(WebObjects.Env env, long id) throws Exception {
        JsonObject allocation = WebObjects.readable(env, id);
        if (allocation == null || !CLASS_ALLOCATION.equals(allocation.getJevisClass())) throw WebEdit.Stop.notFound("No readable allocation " + id);
        String text = WebStoredCalcs.definition(env, id);
        Definition d = null;
        try {
            if (text != null) d = WebStoredCalcs.MAPPER.readValue(text, Definition.class);
        } catch (Exception e) {
            d = null;
        }
        if (d == null) throw WebEdit.Stop.notFound("Allocation " + id + " has no definition");
        return new Object[]{allocation, d};
    }

    /** OK, CHANGED (a calculation differs from the definition) or BROKEN (a referenced row or calculation is missing) */
    static String status(WebObjects.Env env, Definition d) throws Exception {
        List<Long> needed = new ArrayList<>(Collections.singletonList(d.source));
        if (d.total != null) needed.add(d.total);
        for (Target t : d.targets) {
            if (AllocationShares.AREA.equals(d.basis)) needed.add(t.area);
            needed.add(t.output);
            needed.add(t.calc);
        }
        if (d.rest != null) {
            needed.add(d.rest.output);
            needed.add(d.rest.calc);
        }
        for (Long id : needed) if (WebStoredCalcs.live(env, id) == null) return BROKEN;
        Map<String, String> inputs = WebStoredCalcs.inputsOf(inputs(d));
        for (int i = -1; i < d.targets.size(); i++) {
            Long calc = i < 0 ? (d.rest != null ? d.rest.calc : null) : d.targets.get(i).calc;
            if (calc == null) continue;
            if (!expression(d, i).equals(WebObjects.latestValue(env, calc, WebObjects.ATTRIBUTE_EXPRESSION))) return CHANGED;
            if (!inputs.equals(WebStoredCalcs.inputsOf(env, calc))) return CHANGED;
        }
        return OK;
    }

    /** the share history from the stored rows */
    static List<AllocationShares.Step> history(WebObjects.Env env, Definition d) throws Exception {
        if (AllocationShares.PERCENT.equals(d.basis)) {
            List<Double> percents = new ArrayList<>();
            for (Target t : d.targets) percents.add(t.percent);
            return AllocationShares.percentHistory(percents);
        }
        List<SortedMap<Long, Double>> areas = new ArrayList<>();
        for (Target t : d.targets) areas.add(WebStoredCalcs.live(env, t.area) != null ? WebStoredCalcs.values(env, t.area, null, null) : new TreeMap<>());
        SortedMap<Long, Double> total = d.total != null && WebStoredCalcs.live(env, d.total) != null ? WebStoredCalcs.values(env, d.total, null, null) : null;
        return AllocationShares.areaHistory(areas, d.total != null ? (total != null ? total : new TreeMap<>()) : null);
    }

    static Map<String, Object> rowRef(WebObjects.Ctx ctx, Long id) {
        if (id == null) return null;
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("id", id);
        JsonObject o = WebObjects.readable(ctx.env, id);
        ref.put("name", o != null ? rowName(ctx, o) : null);
        ref.put("unit", o != null ? WebCo2.unit(ctx.env, id) : null);
        return ref;
    }

    /** the name of a row: for Clean Data the one of its data row */
    static String rowName(WebObjects.Ctx ctx, JsonObject o) {
        if (WebObjects.CLASS_CLEAN_DATA.equals(o.getJevisClass())) {
            Long parent = ctx.env.parent(o.getId());
            JsonObject p = parent != null ? WebObjects.readable(ctx.env, parent) : null;
            if (p != null && WebDataSettings.isDataRow(ctx, p.getJevisClass())) return WebObjects.localName(p, ctx.lang);
        }
        return WebObjects.localName(o, ctx.lang);
    }

    static Map<String, Object> read(WebObjects.Ctx ctx, long id) throws Exception {
        Object[] found = require(ctx.env, id);
        JsonObject allocation = (JsonObject) found[0];
        Definition d = (Definition) found[1];
        DateTimeZone zone = WebRegressionModels.zone(ctx, allocation.getId());
        List<AllocationShares.Step> history = history(ctx.env, d);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", allocation.getId());
        json.put("name", d.name);
        json.put("source", rowRef(ctx, d.source));
        json.put("basis", d.basis);
        json.put("total", rowRef(ctx, d.total));
        List<Map<String, Object>> targets = new ArrayList<>();
        for (int i = 0; i < d.targets.size(); i++) {
            Target t = d.targets.get(i);
            Map<String, Object> tj = new LinkedHashMap<>();
            tj.put("key", t.key);
            tj.put("name", t.name);
            tj.put("area", rowRef(ctx, t.area));
            tj.put("percent", t.percent);
            tj.put("output", t.output);
            JsonObject clean = t.output != null && WebObjects.readable(ctx.env, t.output) != null ? WebStoredCalcs.cleanOf(ctx.env, t.output) : null;
            tj.put("outputClean", clean != null ? clean.getId() : null);
            tj.put("calc", t.calc);
            tj.put("share", shareJson(history, i, zone));
            targets.add(tj);
        }
        json.put("targets", targets);
        Map<String, Object> rest = null;
        if (d.rest != null) {
            rest = new LinkedHashMap<>();
            rest.put("name", d.rest.name);
            rest.put("output", d.rest.output);
            JsonObject clean = d.rest.output != null && WebObjects.readable(ctx.env, d.rest.output) != null ? WebStoredCalcs.cleanOf(ctx.env, d.rest.output) : null;
            rest.put("outputClean", clean != null ? clean.getId() : null);
            rest.put("calc", d.rest.calc);
            rest.put("share", shareJson(history, -1, zone));
        }
        json.put("rest", rest);
        json.put("dataDir", d.dataDir);
        json.put("enabled", !"false".equalsIgnoreCase(String.valueOf(WebObjects.latestValue(ctx.env, allocation.getId(), WebCo2.ATTRIBUTE_ENABLED))));
        json.put("status", status(ctx.env, d));
        json.put("canWrite", ctx.env.canWrite(allocation));
        json.put("canDelete", ctx.env.canDelete(allocation));
        json.put("version", d.updatedAt);
        return json;
    }

    static Map<String, Object> list(WebObjects.Ctx ctx, Long siteId) throws Exception {
        if (siteId == null) throw WebEdit.Stop.badRequest("site required");
        if (WebObjects.readable(ctx.env, siteId) == null) throw WebEdit.Stop.notFound("No readable site " + siteId);
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject allocation : WebStoredCalcs.below(ctx.env, siteId, CLASS_ALLOCATION)) {
            Definition d;
            try {
                d = (Definition) require(ctx.env, allocation.getId())[1];
            } catch (WebEdit.Stop stop) {
                continue;
            }
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", allocation.getId());
            a.put("name", d.name);
            a.put("source", rowRef(ctx, d.source));
            a.put("basis", d.basis);
            a.put("targets", d.targets.size());
            a.put("rest", d.rest != null);
            a.put("enabled", !"false".equalsIgnoreCase(String.valueOf(WebObjects.latestValue(ctx.env, allocation.getId(), WebCo2.ATTRIBUTE_ENABLED))));
            a.put("status", status(ctx.env, d));
            list.add(a);
        }
        list.sort(Comparator.comparing(a -> String.valueOf(a.get("name")), NaturalOrder.NAMES));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("allocations", list);
        return json;
    }

    /** {@code GET allocations/areas?site=}: area rows below the site and the buildings' "Building Area" */
    static Map<String, Object> areas(WebObjects.Ctx ctx, Long siteId) throws Exception {
        if (siteId == null) throw WebEdit.Stop.badRequest("site required");
        JsonObject site = WebObjects.readable(ctx.env, siteId);
        if (site == null) throw WebEdit.Stop.notFound("No readable site " + siteId);
        DateTimeZone zone = WebCo2.zone(ctx, site);
        List<Map<String, Object>> areas = new ArrayList<>();
        for (JsonObject row : WebStoredCalcs.below(ctx.env, siteId, WebStoredCalcs.CLASS_BASE_DATA)) {
            String unit = WebCo2.unit(ctx.env, row.getId());
            String name = WebObjects.localName(row, ctx.lang);
            String lower = String.valueOf(name).toLowerCase(Locale.ROOT);
            boolean squareMetres = unit != null && (unit.replace(" ", "").equalsIgnoreCase("m²") || unit.replace(" ", "").equalsIgnoreCase("m2"));
            if (!squareMetres && !lower.contains("fläche") && !lower.contains("area")) continue;
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", row.getId());
            a.put("name", name);
            a.put("path", String.join(" / ", WebDataSettings.pathNames(ctx, row.getId())));
            a.put("unit", unit);
            List<org.jevis.commons.ws.json.JsonSample> latest = ctx.env.latestSamples(row.getId(), WebObjects.ATTRIBUTE_VALUE, 1);
            a.put("value", latest.isEmpty() ? null : WebCo2.number(latest.get(0).getValue()));
            a.put("validFrom", latest.isEmpty() ? null : WebCo2.date(org.jevis.commons.ws.json.JsonFactory.sampleDTF.parseDateTime(latest.get(0).getTs()).getMillis(), zone));
            areas.add(a);
        }
        List<Map<String, Object>> suggestions = new ArrayList<>();
        for (JsonObject building : WebStoredCalcs.below(ctx.env, siteId, "Building")) {
            Double value = WebCo2.number(WebObjects.latestValue(ctx.env, building.getId(), "Building Area"));
            if (value == null || value <= 0) continue;
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("buildingId", building.getId());
            s.put("name", WebObjects.localName(building, ctx.lang));
            s.put("value", value);
            suggestions.add(s);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("areas", areas);
        json.put("suggestions", suggestions);
        return json;
    }

    // ---------------------------------------------------------------- update and delete

    static WebEdit.Reply update(WebObjects.Ctx ctx, long id, String body, DateTime now) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        WebObjects.Env env = ctx.env;
        Object[] found = require(env, id);
        JsonObject allocation = (JsonObject) found[0];
        Definition old = (Definition) found[1];
        if (!env.canWrite(allocation)) return WebEdit.Reply.forbidden("No write right on the allocation");
        Request r = parse(body, true, true);
        if (!r.version.equals(old.updatedAt)) return WebEdit.Reply.conflict(read(ctx, id));
        boolean de = WebDataSettings.german(ctx.lang);
        if (WebRegressionModels.cleanRow(env, r.source) != old.source) {
            return WebStoredCalcs.error(400, "SOURCE_FIXED", Collections.singletonList(de ? "Die Quelle einer Umlage kann nicht geändert werden"
                    : "The source of an allocation cannot be changed"));
        }
        Plan plan = plan(ctx, r);
        if (!plan.problems.isEmpty()) {
            List<String> messages = new ArrayList<>();
            for (Map<String, Object> p : plan.problems) messages.add(String.valueOf(p.get("message")));
            return WebStoredCalcs.error(400, String.valueOf(plan.problems.get(0).get("code")), messages);
        }
        for (JsonObject calc : WebObjects.readableChildren(env, allocation.getId())) {
            if (WebObjects.CLASS_CALCULATION.equals(calc.getJevisClass()) && !env.canWrite(calc)) {
                return WebEdit.Reply.forbidden("No write right on the calculations of the allocation");
            }
        }
        JsonObject dataDir = WebStoredCalcs.live(env, old.dataDir);
        if (dataDir == null) dataDir = ResourceWebCo2.ensureDirs(ctx, plan.site, dataDirs(), LOG_UPDATE);
        if ((r.totalNew != null || r.targets.stream().anyMatch(t -> t.newArea != null)) && !ResourceWebCo2.canEnsure(ctx, plan.site, areaDirs(), WebStoredCalcs.CLASS_BASE_DATA)) {
            return WebEdit.Reply.forbidden("No right to create area rows in the site");
        }

        Map<String, Target> byKey = new LinkedHashMap<>();
        int maxKey = 0;
        for (Target t : old.targets) {
            byKey.put(t.key, t);
            try {
                maxKey = Math.max(maxKey, Integer.parseInt(t.key.substring(1)));
            } catch (Exception e) {
                /* other key */
            }
        }
        List<JsonObject> created = new ArrayList<>();
        try {
            createAreas(ctx, plan, r, now, created, LOG_UPDATE);
            Definition d = new Definition();
            d.name = r.name;
            d.source = old.source;
            d.basis = r.basis;
            d.total = r.total;
            d.dataDir = dataDir.getId();
            Set<String> kept = new HashSet<>();
            List<Integer> fresh = new ArrayList<>();
            for (RequestTarget rt : r.targets) {
                Target t = new Target();
                Target before = rt.key != null ? byKey.get(rt.key) : null;
                if (before != null && kept.add(before.key) && WebStoredCalcs.live(env, before.calc) != null && WebStoredCalcs.live(env, before.output) != null) {
                    t.key = before.key;
                    t.output = before.output;
                    t.calc = before.calc;
                } else {
                    t.key = "t" + (++maxKey);
                    fresh.add(d.targets.size());
                }
                t.name = rt.name;
                t.area = rt.area;
                t.percent = rt.percent;
                d.targets.add(t);
            }
            /* removed targets: calculation to the recycle bin, the output row stays, renamed */
            for (Target t : old.targets) {
                if (!kept.contains(t.key)) retire(ctx, t.calc, t.output, de);
            }
            for (int i = 0; i < d.targets.size(); i++) {
                Target t = d.targets.get(i);
                if (fresh.contains(i)) {
                    buildTarget(ctx, plan, d, allocation, dataDir, i, now, created, LOG_UPDATE);
                    continue;
                }
                JsonObject calc = env.object(t.calc);
                WebStoredCalcs.rename(ctx, calc, d.name + " – " + t.name, LOG_UPDATE);
                WebStoredCalcs.rename(ctx, env.object(t.output), plan.sourceName + " – " + t.name, LOG_UPDATE);
                WebStoredCalcs.rewrite(ctx, calc, expression(d, i), inputs(d), now, LOG_UPDATE);
            }
            boolean restUsable = old.rest != null && WebStoredCalcs.live(env, old.rest.calc) != null && WebStoredCalcs.live(env, old.rest.output) != null;
            if (plan.withRest) {
                d.rest = new Rest();
                d.rest.name = restName(ctx.lang);
                if (restUsable) {
                    d.rest.calc = old.rest.calc;
                    d.rest.output = old.rest.output;
                    WebStoredCalcs.rename(ctx, env.object(d.rest.calc), d.name + " – " + d.rest.name, LOG_UPDATE);
                    WebStoredCalcs.rewrite(ctx, env.object(d.rest.calc), expression(d, -1), inputs(d), now, LOG_UPDATE);
                } else {
                    buildRest(ctx, plan, d, allocation, dataDir, now, created, LOG_UPDATE);
                }
            } else if (old.rest != null) {
                retire(ctx, old.rest.calc, old.rest.output, de);
            }
            WebStoredCalcs.rename(ctx, allocation, d.name, LOG_UPDATE);
            if (!dataDir.getName().equals(d.name)) WebStoredCalcs.rename(ctx, dataDir, d.name, LOG_UPDATE);
            d.updatedAt = WebStoredCalcs.nextVersion(now, plan.zone, old.updatedAt);
            WebCo2.write(ctx, allocation, WebStoredCalcs.ATTRIBUTE_DEFINITION, now, WebStoredCalcs.MAPPER.writeValueAsString(d), LOG_UPDATE);
            return WebEdit.Reply.ok(read(ctx, id));
        } catch (Exception e) {
            WebStoredCalcs.rollback(env, created, LOG_UPDATE, e);
            throw e;
        }
    }

    /** a removed target: its calculation to the recycle bin, its output row stays with its values, renamed "… (entfernt)" */
    static void retire(WebObjects.Ctx ctx, Long calcId, Long outputId, boolean de) throws Exception {
        JsonObject calc = WebStoredCalcs.live(ctx.env, calcId);
        if (calc != null) {
            ctx.env.recycle(calc);
            ctx.env.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(calc.getId(), calc.getName(), LOG_UPDATE));
        }
        JsonObject output = WebStoredCalcs.live(ctx.env, outputId);
        if (output != null) {
            String suffix = de ? " (entfernt)" : " (removed)";
            String name = WebObjects.localName(output, ctx.lang);
            if (!name.endsWith(suffix)) WebStoredCalcs.rename(ctx, output, name + suffix, LOG_UPDATE);
        }
    }

    static WebEdit.Reply delete(WebObjects.Ctx ctx, long id, String version, boolean deleteRows) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        WebObjects.Env env = ctx.env;
        Object[] found = require(env, id);
        JsonObject allocation = (JsonObject) found[0];
        Definition d = (Definition) found[1];
        if (!env.canDelete(allocation)) return WebEdit.Reply.forbidden("No delete right on the allocation");
        if (version == null || version.trim().isEmpty()) return WebEdit.Reply.badRequest("version missing");
        if (!version.equals(d.updatedAt)) return WebEdit.Reply.conflict(read(ctx, id));
        List<JsonObject> rows = new ArrayList<>();
        if (deleteRows) {
            for (Target t : d.targets) if (WebStoredCalcs.live(env, t.output) != null) rows.add(env.object(t.output));
            if (d.rest != null && WebStoredCalcs.live(env, d.rest.output) != null) rows.add(env.object(d.rest.output));
            for (JsonObject row : rows) if (!env.canDelete(row)) return WebEdit.Reply.forbidden("No delete right on the output rows");
        }
        env.recycle(allocation);
        env.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(allocation.getId(), allocation.getName(), LOG_DELETE));
        for (JsonObject row : rows) {
            env.recycle(row);
            env.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(row.getId(), row.getName(), LOG_DELETE));
        }
        if (deleteRows) {
            JsonObject dir = WebStoredCalcs.live(env, d.dataDir);
            if (dir != null && env.canDelete(dir)) {
                boolean empty = true;
                for (Long child : env.children(dir.getId())) if (WebStoredCalcs.live(env, child) != null) empty = false;
                if (empty) {
                    env.recycle(dir);
                    env.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(dir.getId(), dir.getName(), LOG_DELETE));
                }
            }
        }
        return WebEdit.Reply.noContent();
    }
}
