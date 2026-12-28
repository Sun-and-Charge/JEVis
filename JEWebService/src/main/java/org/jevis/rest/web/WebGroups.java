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
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.calculation.CalcInputType;
import org.jevis.commons.co2.Compare;
import org.jevis.commons.co2.EmissionFactors;
import org.jevis.commons.co2.Targets;
import org.jevis.commons.group.GroupResolver;
import org.jevis.commons.object.DataMedium;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.util.*;

/**
 * Free object groups (tender point R19 part 2, docs/R19-ALLOCATION-GROUPS-SAVINGS.md 2): a named group of rows and
 * objects stored as a sum row ("Gruppe – name") and the comparison of groups per month.
 * <p>
 * The group object ("Object Group" in the scope's "Gruppen") holds the definition; the sum calculation lies in
 * {@code <scope>/Berechnungen/Gruppen}, its output row in {@code <scope>/Daten/Gruppen}.
 */
final class WebGroups {

    private static final Logger logger = LogManager.getLogger(WebGroups.class);

    static final String CLASS_GROUP = "Object Group";
    static final String CLASS_GROUP_DIRECTORY = "Object Group Directory";
    static final String LOG_CREATE = "group-create", LOG_UPDATE = "group-update", LOG_SYNC = "group-sync", LOG_DELETE = "group-delete";
    static final String OK = "OK", CHANGED = "CHANGED", BROKEN = "BROKEN";
    static final String[] DIR_GROUPS = {"Gruppen", "Groups"};
    static final int MAX_NAME = 100;
    static final int MIN_COMPARE = 2, MAX_COMPARE = 8;

    private WebGroups() {
    }

    // ---------------------------------------------------------------- definition

    @JsonIgnoreProperties(ignoreUnknown = true)
    static final class Definition {
        public int version = 1;
        public String name;
        public String medium;
        public String unit;
        public String aggregation;
        public List<MemberDef> members = new ArrayList<>();
        public Long area;
        public List<Long> resolved = new ArrayList<>();
        public Long output;
        public Long calc;
        public Long scope;
        public String resolvedAt;
        public String updatedAt;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static final class MemberDef {
        public long id;
        public String kind;

        public MemberDef() {
        }

        MemberDef(long id, String kind) {
            this.id = id;
            this.kind = kind;
        }
    }

    static final class Request {
        String name;
        String medium;
        String unit;
        String aggregation;
        Long area;
        Long scope;
        String version;
        final List<MemberDef> members = new ArrayList<>();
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
            else if (r.name.length() > MAX_NAME) problems.add("Name longer than " + MAX_NAME + " characters");
            else if (r.name.chars().anyMatch(Character::isISOControl)) problems.add("Name with control characters");
        }
        String medium = root.hasNonNull("medium") ? root.get("medium").asText("").trim() : "";
        if (!medium.isEmpty()) {
            DataMedium m = DataMedium.parse(medium);
            if (m == null) problems.add("unknown medium " + medium);
            else r.medium = m.name();
        }
        r.unit = root.hasNonNull("unit") && !root.get("unit").asText("").trim().isEmpty() ? root.get("unit").asText().trim() : null;
        r.aggregation = root.hasNonNull("aggregation") && !root.get("aggregation").asText("").isEmpty() ? root.get("aggregation").asText() : null;
        if (r.aggregation != null && !GroupResolver.AGGREGATIONS.contains(r.aggregation)) problems.add("aggregation must be one of " + GroupResolver.AGGREGATIONS);
        r.area = WebObjects.id(root.get("area"));
        r.scope = WebObjects.id(root.get("scope"));
        if (withVersion) {
            r.version = root.path("version").asText(null);
            if (r.version == null || r.version.trim().isEmpty()) problems.add("version missing");
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode m : root.path("members")) {
            Long id = WebObjects.id(m.get("id"));
            String kind = m.path("kind").asText("");
            if (id == null || !(GroupResolver.ROW.equals(kind) || GroupResolver.OBJECT.equals(kind))) {
                problems.add("members need id and kind ROW or OBJECT");
                continue;
            }
            if (seen.add(kind + id)) r.members.add(new MemberDef(id, kind));
        }
        if (r.members.size() > GroupResolver.MAX_MEMBERS) problems.add("At most " + GroupResolver.MAX_MEMBERS + " members");
        if (!problems.isEmpty()) throw new WebEdit.Stop(WebStoredCalcs.error(400, null, problems));
        return r;
    }

    // ---------------------------------------------------------------- resolving

    static GroupResolver.Candidate candidate(WebCo2.Row r) {
        return new GroupResolver.Candidate(r.clean.getId(), r.name, r.medium != null ? r.medium.name() : null, r.unit, r.counts || r.linked, r.nested);
    }

    static GroupResolver.Tree tree(WebObjects.Ctx ctx, WebCo2.Model model) {
        return new GroupResolver.Tree() {
            @Override
            public GroupResolver.Candidate row(long id) {
                JsonObject o = WebObjects.readable(ctx.env, id);
                if (o == null || !WebDataSettings.isDataRow(ctx, o.getJevisClass())) return null;
                try {
                    return candidate(model.row(o));
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            public List<GroupResolver.Candidate> below(long id) {
                if (WebObjects.readable(ctx.env, id) == null) return null;
                List<GroupResolver.Candidate> list = new ArrayList<>();
                try {
                    for (WebCo2.Row r : model.rows(id)) list.add(candidate(r));
                } catch (Exception e) {
                    return null;
                }
                return list;
            }
        };
    }

    static List<GroupResolver.Member> members(List<MemberDef> defs) {
        List<GroupResolver.Member> list = new ArrayList<>();
        for (MemberDef m : defs) list.add(new GroupResolver.Member(m.id, m.kind));
        return list;
    }

    /** members that exist but the user cannot read */
    static int hidden(WebObjects.Env env, List<MemberDef> members) {
        int n = 0;
        for (MemberDef m : members) {
            JsonObject o = WebStoredCalcs.live(env, m.id);
            if (o != null && !env.canRead(o)) n++;
        }
        return n;
    }

    static String message(String code, boolean de) {
        switch (code) {
            case GroupResolver.UNITS:
                return de ? "Die Datenreihen lassen sich nicht in eine Einheit umrechnen" : "The rows do not convert to one unit";
            case GroupResolver.NO_MEDIUM:
                return de ? "Für Objekte als Mitglieder ist das Medium nötig" : "A medium is required for objects as members";
            case GroupResolver.EMPTY:
                return de ? "Die Gruppe enthält keine Datenreihe" : "The group contains no row";
            case GroupResolver.DUPLICATE:
                return de ? "Die Datenreihe kommt mehrfach vor und zählt einmal" : "The row is reached more than once and counts once";
            case GroupResolver.NESTED:
                return de ? "Gezählte Datenreihe über oder unter einer anderen gezählten Reihe" : "Counted row above or below another counted row";
            case GroupResolver.NOT_FOUND:
                return de ? "Mitglied nicht gefunden" : "Member not found";
            default:
                return code;
        }
    }

    static List<Map<String, Object>> notesJson(List<GroupResolver.Note> notes, Set<Long> hiddenIds, boolean de) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (GroupResolver.Note n : notes) {
            if (GroupResolver.NOT_FOUND.equals(n.code) && n.memberId != null && hiddenIds.contains(n.memberId)) continue;
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("code", n.code);
            j.put("rowId", n.rowId);
            j.put("memberId", n.memberId);
            j.put("message", message(n.code, de));
            list.add(j);
        }
        return list;
    }

    static Set<Long> hiddenIds(WebObjects.Env env, List<MemberDef> members) {
        Set<Long> ids = new HashSet<>();
        for (MemberDef m : members) {
            JsonObject o = WebStoredCalcs.live(env, m.id);
            if (o != null && !env.canRead(o)) ids.add(m.id);
        }
        return ids;
    }

    /** the aggregation of a request: given, else the coarsest period of the rows */
    static String aggregation(WebObjects.Env env, String given, GroupResolver.Result result) throws Exception {
        if (given != null) return given;
        List<String> periods = new ArrayList<>();
        for (GroupResolver.Resolved r : result.rows) periods.add(WebCo2.period(env, r.row.id));
        return GroupResolver.defaultAggregation(periods);
    }

    static Map<String, Object> resolvedJson(GroupResolver.Result result) {
        Map<String, Object> json = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (GroupResolver.Resolved r : result.rows) {
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("id", r.row.id);
            j.put("name", r.row.name);
            j.put("medium", r.row.medium);
            j.put("unit", r.row.unit);
            j.put("factor", r.factor);
            j.put("members", r.members);
            rows.add(j);
        }
        json.put("rows", rows);
        json.put("unit", result.unit);
        json.put("units", new ArrayList<>(result.units));
        return json;
    }

    static WebEdit.Reply problemReply(GroupResolver.Result result, boolean de) {
        List<String> messages = new ArrayList<>();
        for (GroupResolver.Note n : result.problems) messages.add(message(n.code, de));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messages", messages);
        body.put("code", result.problems.get(0).code);
        if (result.problems.stream().anyMatch(n -> GroupResolver.UNITS.equals(n.code))) body.put("units", new ArrayList<>(result.units));
        return new WebEdit.Reply(400, body);
    }

    /** {@code POST groups/preview} */
    static Map<String, Object> preview(WebObjects.Ctx ctx, String body) throws Exception {
        Request r = parse(body, false, false);
        boolean de = WebDataSettings.german(ctx.lang);
        GroupResolver.Result result = GroupResolver.resolve(members(r.members), r.medium, r.unit, tree(ctx, new WebCo2.Model(ctx)));
        Map<String, Object> json = resolvedJson(result);
        json.put("aggregation", result.rows.isEmpty() ? r.aggregation : aggregation(ctx.env, r.aggregation, result));
        List<Map<String, Object>> problems = new ArrayList<>();
        for (GroupResolver.Note n : result.problems) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("code", n.code);
            p.put("message", message(n.code, de));
            if (GroupResolver.UNITS.equals(n.code)) p.put("units", new ArrayList<>(result.units));
            problems.add(p);
        }
        json.put("problems", problems);
        json.put("notes", notesJson(result.notes, hiddenIds(ctx.env, r.members), de));
        json.put("hiddenMembers", hidden(ctx.env, r.members));
        return json;
    }

    // ---------------------------------------------------------------- directories

    static List<ResourceWebCo2.Dir> groupDirs() {
        return Collections.singletonList(new ResourceWebCo2.Dir(CLASS_GROUP_DIRECTORY, DIR_GROUPS, true));
    }

    static List<ResourceWebCo2.Dir> calcDirs() {
        return Arrays.asList(ResourceWebCo2.calcDirs().get(0), new ResourceWebCo2.Dir(WebCo2.CLASS_CALCULATION_DIRECTORY, DIR_GROUPS, false));
    }

    static List<ResourceWebCo2.Dir> dataDirs() {
        return Arrays.asList(ResourceWebCo2.dataDirs().get(0), new ResourceWebCo2.Dir(WebCo2.CLASS_DATA_DIRECTORY, DIR_GROUPS, false));
    }

    static String rowName(String lang, String name) {
        return (WebDataSettings.german(lang) ? "Gruppe – " : "Group – ") + name;
    }

    /** the scope of a new group: given (organisation or building), else the site of the first member */
    static JsonObject scope(WebObjects.Ctx ctx, Request r) throws WebEdit.Stop {
        if (r.scope != null) {
            JsonObject s = WebObjects.readable(ctx.env, r.scope);
            if (s == null || !EmissionFactors.SITE_CLASSES.contains(s.getJevisClass())) throw WebEdit.Stop.notFound("scope must be a readable organisation or building");
            return s;
        }
        for (MemberDef m : r.members) {
            JsonObject site = WebStoredCalcs.live(ctx.env, m.id) != null ? WebRegressionModels.site(ctx.env, m.id) : null;
            if (site != null && ctx.env.canRead(site)) {
                /* the organisation above the site, so groups across buildings fit */
                JsonObject org = site;
                JsonObject current = site;
                while (current != null) {
                    if ("Organization".equals(current.getJevisClass())) org = current;
                    Long parent = ctx.env.parent(current.getId());
                    current = parent != null ? WebObjects.readable(ctx.env, parent) : null;
                }
                return org;
            }
        }
        throw WebEdit.Stop.badRequest("scope missing");
    }

    // ---------------------------------------------------------------- create

    static List<WebStoredCalcs.InputSpec> inputs(GroupResolver.Result result, String aggregation) {
        List<WebStoredCalcs.InputSpec> inputs = new ArrayList<>();
        for (int i = 0; i < result.rows.size(); i++) {
            inputs.add(new WebStoredCalcs.InputSpec(GroupResolver.identifier(i), result.rows.get(i).row.id, CalcInputType.PERIODIC, aggregation));
        }
        return inputs;
    }

    static String expression(GroupResolver.Result result) {
        List<Double> factors = new ArrayList<>();
        for (GroupResolver.Resolved r : result.rows) factors.add(r.factor);
        return GroupResolver.sumExpression(factors);
    }

    static WebEdit.Reply create(WebObjects.Ctx ctx, String body, DateTime now) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        WebObjects.Env env = ctx.env;
        Request r = parse(body, true, false);
        boolean de = WebDataSettings.german(ctx.lang);
        if (hidden(env, r.members) > 0) throw WebEdit.Stop.notFound("A member is not readable");
        GroupResolver.Result result = GroupResolver.resolve(members(r.members), r.medium, r.unit, tree(ctx, new WebCo2.Model(ctx)));
        if (!result.ok()) return problemReply(result, de);
        if (r.area != null) WebAllocations.requireArea(env, r.area);
        JsonObject scope = scope(ctx, r);
        if (!ResourceWebCo2.canEnsure(ctx, scope, groupDirs(), CLASS_GROUP)
                || !ResourceWebCo2.canEnsure(ctx, scope, calcDirs(), WebObjects.CLASS_CALCULATION)
                || !ResourceWebCo2.canEnsure(ctx, scope, dataDirs(), WebObjects.CLASS_DATA)) {
            return WebEdit.Reply.forbidden("No right to create the group, its calculation and row in the scope");
        }
        JsonObject groupDir = WebAllocations.findDirs(env, scope, groupDirs());
        if (groupDir != null) {
            for (JsonObject g : WebObjects.readableChildren(env, groupDir.getId())) {
                if (CLASS_GROUP.equals(g.getJevisClass()) && r.name.equalsIgnoreCase(String.valueOf(g.getName()).trim())) {
                    return WebStoredCalcs.error(400, "NAME_EXISTS", Collections.singletonList(de ? "Eine Gruppe „" + r.name + "“ gibt es schon"
                            : "A group named \"" + r.name + "\" exists already"));
                }
            }
        }
        String aggregation = aggregation(env, r.aggregation, result);
        DateTimeZone zone = WebCo2.zone(ctx, scope);
        List<JsonObject> created = new ArrayList<>();
        try {
            if (groupDir == null) groupDir = ResourceWebCo2.ensureDirs(ctx, scope, groupDirs(), LOG_CREATE);
            JsonObject calcDir = ResourceWebCo2.ensureDirs(ctx, scope, calcDirs(), LOG_CREATE);
            JsonObject dataDir = ResourceWebCo2.ensureDirs(ctx, scope, dataDirs(), LOG_CREATE);
            JsonObject group = WebAllocations.createObject(ctx, groupDir, CLASS_GROUP, r.name, created, LOG_CREATE);
            WebStoredCalcs.RowSpec spec = new WebStoredCalcs.RowSpec();
            spec.name = rowName(ctx.lang, r.name);
            spec.period = GroupResolver.period(aggregation);
            spec.unit = result.unit;
            spec.medium = r.medium;
            JsonObject row = WebStoredCalcs.dataRow(ctx, dataDir, spec, created, LOG_CREATE);
            JsonObject calc = WebStoredCalcs.calculation(ctx, calcDir, rowName(ctx.lang, r.name), expression(result), inputs(result, aggregation),
                    row, now, created, LOG_CREATE);
            WebCo2.write(ctx, calc, WebCo2.ATTRIBUTE_ENABLED, now, "true", LOG_CREATE);
            Definition d = new Definition();
            d.name = r.name;
            d.medium = r.medium;
            d.unit = result.unit;
            d.aggregation = aggregation;
            d.members.addAll(r.members);
            d.area = r.area;
            d.resolved = result.ids();
            d.output = row.getId();
            d.calc = calc.getId();
            d.scope = scope.getId();
            d.resolvedAt = d.updatedAt = WebStoredCalcs.nextVersion(now, zone, null);
            WebCo2.write(ctx, group, WebStoredCalcs.ATTRIBUTE_DEFINITION, now, WebStoredCalcs.MAPPER.writeValueAsString(d), LOG_CREATE);
            WebCo2.write(ctx, group, WebCo2.ATTRIBUTE_ENABLED, now, "true", LOG_CREATE);
            return WebEdit.Reply.created(read(ctx, group.getId()));
        } catch (Exception e) {
            WebStoredCalcs.rollback(env, created, LOG_CREATE, e);
            throw e;
        }
    }

    // ---------------------------------------------------------------- read and list

    static Object[] require(WebObjects.Env env, long id) throws Exception {
        JsonObject group = WebObjects.readable(env, id);
        if (group == null || !CLASS_GROUP.equals(group.getJevisClass())) throw WebEdit.Stop.notFound("No readable group " + id);
        String text = WebStoredCalcs.definition(env, id);
        Definition d = null;
        try {
            if (text != null) d = WebStoredCalcs.MAPPER.readValue(text, Definition.class);
        } catch (Exception e) {
            d = null;
        }
        if (d == null) throw WebEdit.Stop.notFound("Group " + id + " has no definition");
        return new Object[]{group, d};
    }

    /** the state of a stored group against a fresh resolution */
    static final class State {
        GroupResolver.Result result;
        String status;
        final List<Long> added = new ArrayList<>();
        final List<Long> removed = new ArrayList<>();
    }

    static State state(WebObjects.Ctx ctx, WebCo2.Model model, Definition d) throws Exception {
        State s = new State();
        s.result = GroupResolver.resolve(members(d.members), d.medium, d.unit, tree(ctx, model));
        for (Long id : s.result.ids()) if (!d.resolved.contains(id)) s.added.add(id);
        for (Long id : d.resolved) if (!s.result.ids().contains(id)) s.removed.add(id);
        JsonObject calc = WebStoredCalcs.live(ctx.env, d.calc);
        if (calc == null || WebStoredCalcs.live(ctx.env, d.output) == null) s.status = BROKEN;
        else if (!s.added.isEmpty() || !s.removed.isEmpty() || !s.result.ok()) s.status = CHANGED;
        else if (!expression(s.result).equals(WebObjects.latestValue(ctx.env, calc.getId(), WebObjects.ATTRIBUTE_EXPRESSION))
                || !WebStoredCalcs.inputsOf(inputs(s.result, d.aggregation)).equals(WebStoredCalcs.inputsOf(ctx.env, calc.getId()))) s.status = CHANGED;
        else s.status = OK;
        return s;
    }

    static Map<String, Object> memberJson(WebObjects.Ctx ctx, MemberDef m) {
        JsonObject o = WebObjects.readable(ctx.env, m.id);
        Map<String, Object> j = new LinkedHashMap<>();
        j.put("id", m.id);
        j.put("kind", m.kind);
        j.put("name", o != null ? WebAllocations.rowName(ctx, o) : null);
        j.put("path", o != null ? String.join(" / ", WebDataSettings.pathNames(ctx, o.getId())) : null);
        j.put("jevisClass", o != null ? o.getJevisClass() : null);
        j.put("missing", WebStoredCalcs.live(ctx.env, m.id) == null);
        return j;
    }

    static Map<String, Object> read(WebObjects.Ctx ctx, long id) throws Exception {
        Object[] found = require(ctx.env, id);
        JsonObject group = (JsonObject) found[0];
        Definition d = (Definition) found[1];
        boolean de = WebDataSettings.german(ctx.lang);
        State s = state(ctx, new WebCo2.Model(ctx), d);
        Set<Long> hiddenIds = hiddenIds(ctx.env, d.members);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", group.getId());
        json.put("name", d.name);
        json.put("medium", d.medium);
        json.put("unit", d.unit);
        json.put("aggregation", d.aggregation);
        List<Map<String, Object>> members = new ArrayList<>();
        for (MemberDef m : d.members) if (!hiddenIds.contains(m.id)) members.add(memberJson(ctx, m));
        json.put("members", members);
        json.put("hiddenMembers", hiddenIds.size());
        json.put("area", WebAllocations.rowRef(ctx, d.area));
        json.put("resolved", resolvedJson(s.result).get("rows"));
        json.put("output", d.output);
        JsonObject clean = d.output != null && WebObjects.readable(ctx.env, d.output) != null ? WebStoredCalcs.cleanOf(ctx.env, d.output) : null;
        json.put("outputClean", clean != null ? clean.getId() : null);
        json.put("calc", d.calc);
        json.put("scope", d.scope);
        json.put("status", s.status);
        json.put("added", s.added);
        json.put("removed", s.removed);
        json.put("notes", notesJson(s.result.notes, hiddenIds, de));
        List<Map<String, Object>> problems = new ArrayList<>();
        for (GroupResolver.Note n : s.result.problems) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("code", n.code);
            p.put("message", message(n.code, de));
            problems.add(p);
        }
        json.put("problems", problems);
        json.put("resolvedAt", d.resolvedAt);
        json.put("enabled", !"false".equalsIgnoreCase(String.valueOf(WebObjects.latestValue(ctx.env, group.getId(), WebCo2.ATTRIBUTE_ENABLED))));
        json.put("canWrite", ctx.env.canWrite(group) && hiddenIds.isEmpty());
        json.put("canDelete", ctx.env.canDelete(group));
        json.put("version", d.updatedAt);
        return json;
    }

    static Map<String, Object> list(WebObjects.Ctx ctx, Long scopeId) throws Exception {
        if (scopeId == null) throw WebEdit.Stop.badRequest("scope required");
        if (WebObjects.readable(ctx.env, scopeId) == null) throw WebEdit.Stop.notFound("No readable scope " + scopeId);
        WebCo2.Model model = new WebCo2.Model(ctx);
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject group : WebStoredCalcs.below(ctx.env, scopeId, CLASS_GROUP)) {
            Definition d;
            try {
                d = (Definition) require(ctx.env, group.getId())[1];
            } catch (WebEdit.Stop stop) {
                continue;
            }
            State s = state(ctx, model, d);
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("id", group.getId());
            g.put("name", d.name);
            g.put("medium", d.medium);
            g.put("unit", d.unit);
            g.put("members", d.members.size());
            g.put("rows", s.result.rows.size());
            g.put("area", d.area);
            g.put("output", d.output);
            g.put("status", s.status);
            list.add(g);
        }
        list.sort(Comparator.comparing(g -> String.valueOf(g.get("name")), NaturalOrder.NAMES));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("groups", list);
        return json;
    }

    // ---------------------------------------------------------------- change, sync, delete

    /** rewrites calculation and row of the group to the resolution and stores the definition */
    static void apply(WebObjects.Ctx ctx, JsonObject group, Definition d, GroupResolver.Result result, DateTime now, String action) throws Exception {
        JsonObject calc = ctx.env.object(d.calc);
        JsonObject row = ctx.env.object(d.output);
        WebStoredCalcs.rewrite(ctx, calc, expression(result), inputs(result, d.aggregation), now, action);
        WebStoredCalcs.rename(ctx, group, d.name, action);
        WebStoredCalcs.rename(ctx, calc, rowName(ctx.lang, d.name), action);
        WebStoredCalcs.rename(ctx, row, rowName(ctx.lang, d.name), action);
        String period = GroupResolver.period(d.aggregation);
        JsonObject clean = WebStoredCalcs.cleanOf(ctx.env, row.getId());
        if (!Objects.equals(d.unit, WebCo2.unit(ctx.env, row.getId())) || !period.equals(WebCo2.period(ctx.env, clean != null ? clean.getId() : row.getId()))) {
            WebObjects.rates(ctx, row, period, d.unit != null ? WebCo2.unitOf(d.unit) : null);
            if (clean != null) {
                WebObjects.rates(ctx, clean, period, d.unit != null ? WebCo2.unitOf(d.unit) : null);
                WebCo2.write(ctx, clean, WebObjects.ATTRIBUTE_PERIOD, new DateTime(1990, 1, 1, 0, 0, ctx.zone), period, action);
            }
            WebCo2.write(ctx, row, WebObjects.ATTRIBUTE_PERIOD, new DateTime(1990, 1, 1, 0, 0, ctx.zone), period, action);
            WebStoredCalcs.resetOutputs(ctx, calc, action);
        }
        if (d.medium != null && !d.medium.equals(WebObjects.latestValue(ctx.env, row.getId(), WebCo2.ATTRIBUTE_MEDIUM))) {
            WebCo2.write(ctx, row, WebCo2.ATTRIBUTE_MEDIUM, now, d.medium, action);
        }
        d.resolved = result.ids();
        DateTimeZone zone = WebCo2.zone(ctx, WebStoredCalcs.live(ctx.env, d.scope));
        d.resolvedAt = WebStoredCalcs.nextVersion(now, zone, null);
        d.updatedAt = WebStoredCalcs.nextVersion(now, zone, d.updatedAt);
        WebCo2.write(ctx, group, WebStoredCalcs.ATTRIBUTE_DEFINITION, now, WebStoredCalcs.MAPPER.writeValueAsString(d), action);
    }

    static WebEdit.Reply update(WebObjects.Ctx ctx, long id, String body, DateTime now) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        WebObjects.Env env = ctx.env;
        Object[] found = require(env, id);
        JsonObject group = (JsonObject) found[0];
        Definition d = (Definition) found[1];
        boolean de = WebDataSettings.german(ctx.lang);
        Request r = parse(body, true, true);
        if (!writable(env, group, d) || hidden(env, d.members) > 0 || hidden(env, r.members) > 0) {
            return WebEdit.Reply.forbidden("No write right on the group, its calculation and row (or a member is not readable)");
        }
        if (!r.version.equals(d.updatedAt)) return WebEdit.Reply.conflict(read(ctx, id));
        if (WebStoredCalcs.live(env, d.calc) == null || WebStoredCalcs.live(env, d.output) == null) {
            return WebStoredCalcs.error(400, BROKEN, Collections.singletonList(de ? "Berechnung oder Summenreihe der Gruppe fehlt" : "The group's calculation or sum row is missing"));
        }
        GroupResolver.Result result = GroupResolver.resolve(members(r.members), r.medium, r.unit, tree(ctx, new WebCo2.Model(ctx)));
        if (!result.ok()) return problemReply(result, de);
        if (r.area != null) WebAllocations.requireArea(env, r.area);
        JsonObject groupDir = env.object(env.parent(group.getId()));
        if (groupDir != null && !r.name.equalsIgnoreCase(d.name)) {
            for (JsonObject g : WebObjects.readableChildren(env, groupDir.getId())) {
                if (g.getId() != group.getId() && CLASS_GROUP.equals(g.getJevisClass()) && r.name.equalsIgnoreCase(String.valueOf(g.getName()).trim())) {
                    return WebStoredCalcs.error(400, "NAME_EXISTS", Collections.singletonList(de ? "Eine Gruppe „" + r.name + "“ gibt es schon"
                            : "A group named \"" + r.name + "\" exists already"));
                }
            }
        }
        d.name = r.name;
        d.medium = r.medium;
        d.unit = result.unit;
        d.aggregation = aggregation(env, r.aggregation != null ? r.aggregation : d.aggregation, result);
        d.members = new ArrayList<>(r.members);
        d.area = r.area;
        apply(ctx, group, d, result, now, LOG_UPDATE);
        return WebEdit.Reply.ok(read(ctx, id));
    }

    static boolean writable(WebObjects.Env env, JsonObject group, Definition d) {
        if (!env.canWrite(group)) return false;
        JsonObject calc = WebStoredCalcs.live(env, d.calc), row = WebStoredCalcs.live(env, d.output);
        return (calc == null || env.canWrite(calc)) && (row == null || env.canWrite(row));
    }

    static WebEdit.Reply sync(WebObjects.Ctx ctx, long id, String body, DateTime now) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        WebObjects.Env env = ctx.env;
        Object[] found = require(env, id);
        JsonObject group = (JsonObject) found[0];
        Definition d = (Definition) found[1];
        boolean de = WebDataSettings.german(ctx.lang);
        String version;
        try {
            version = WebEdit.body(body).path("version").asText(null);
        } catch (WebEdit.Stop stop) {
            throw WebStoredCalcs.stop(400, null, "Invalid JSON");
        }
        if (version == null) throw WebStoredCalcs.stop(400, null, "version missing");
        if (!writable(env, group, d) || hidden(env, d.members) > 0) return WebEdit.Reply.forbidden("No write right on the group (or a member is not readable)");
        if (!version.equals(d.updatedAt)) return WebEdit.Reply.conflict(read(ctx, id));
        if (WebStoredCalcs.live(env, d.calc) == null || WebStoredCalcs.live(env, d.output) == null) {
            return WebStoredCalcs.error(400, BROKEN, Collections.singletonList(de ? "Berechnung oder Summenreihe der Gruppe fehlt" : "The group's calculation or sum row is missing"));
        }
        GroupResolver.Result result = GroupResolver.resolve(members(d.members), d.medium, d.unit, tree(ctx, new WebCo2.Model(ctx)));
        if (!result.ok()) return problemReply(result, de);
        apply(ctx, group, d, result, now, LOG_SYNC);
        return WebEdit.Reply.ok(read(ctx, id));
    }

    /**
     * Automatic sync after a change that can move rows in or out of OBJECT members (Counts to Total, Medium, moving or
     * deleting rows through the web app): every group the user may change whose resolution differs is rewritten.
     * Failures are logged, never passed to the caller.
     *
     * @return the number of groups rewritten
     */
    static int syncAffected(WebObjects.Ctx ctx, String cause) {
        int synced = 0;
        try {
            List<JsonObject> groups = new ArrayList<>();
            for (JsonObject o : ctx.env.objects()) {
                if (CLASS_GROUP.equals(o.getJevisClass()) && !WebObjects.deleted(o) && ctx.env.canRead(o)) groups.add(o);
            }
            if (groups.isEmpty()) return 0;
            WebCo2.Model model = new WebCo2.Model(ctx);
            DateTime now = DateTime.now(ctx.zone);
            for (JsonObject group : groups) {
                try {
                    Definition d = (Definition) require(ctx.env, group.getId())[1];
                    if (d.members.stream().noneMatch(m -> GroupResolver.OBJECT.equals(m.kind))) continue;
                    if (!writable(ctx.env, group, d) || hidden(ctx.env, d.members) > 0) continue;
                    if (WebStoredCalcs.live(ctx.env, d.calc) == null || WebStoredCalcs.live(ctx.env, d.output) == null) continue;
                    GroupResolver.Result result = GroupResolver.resolve(members(d.members), d.medium, d.unit, tree(ctx, model));
                    if (!result.ok() || result.ids().equals(d.resolved)) continue;
                    apply(ctx, group, d, result, now, LOG_SYNC);
                    synced++;
                } catch (Exception e) {
                    logger.warn("Could not sync the group {} after {}: {}", group.getId(), cause, e.getMessage());
                }
            }
        } catch (Exception e) {
            logger.warn("Could not sync the groups after {}: {}", cause, e.getMessage());
        }
        return synced;
    }

    static WebEdit.Reply delete(WebObjects.Ctx ctx, long id, String version, boolean deleteRows) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        WebObjects.Env env = ctx.env;
        Object[] found = require(env, id);
        JsonObject group = (JsonObject) found[0];
        Definition d = (Definition) found[1];
        if (!env.canDelete(group)) return WebEdit.Reply.forbidden("No delete right on the group");
        if (version == null || version.trim().isEmpty()) return WebEdit.Reply.badRequest("version missing");
        if (!version.equals(d.updatedAt)) return WebEdit.Reply.conflict(read(ctx, id));
        JsonObject calc = WebStoredCalcs.live(env, d.calc);
        JsonObject row = deleteRows ? WebStoredCalcs.live(env, d.output) : null;
        if (calc != null && !env.canDelete(calc) || row != null && !env.canDelete(row)) {
            return WebEdit.Reply.forbidden("No delete right on the group's calculation or row");
        }
        for (JsonObject o : Arrays.asList(group, calc, row)) {
            if (o == null) continue;
            env.recycle(o);
            env.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(o.getId(), o.getName(), LOG_DELETE));
        }
        return WebEdit.Reply.noContent();
    }

    // ---------------------------------------------------------------- comparison

    /**
     * {@code POST groups/compare} {@code {groupIds, year, kind, perArea}}: per group and month actual, previous year and
     * the deviation from the members' clean data (like a scope of {@code POST targets/compare}), optionally per m².
     */
    static Map<String, Object> compare(WebObjects.Ctx ctx, String body) throws Exception {
        JsonNode json;
        try {
            json = WebEdit.body(body);
        } catch (WebEdit.Stop stop) {
            throw WebStoredCalcs.stop(400, null, String.valueOf(stop.reply.body));
        }
        List<String> messages = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (JsonNode n : json.path("groupIds")) {
            Long id = WebObjects.id(n);
            if (id != null && !ids.contains(id)) ids.add(id);
        }
        if (ids.size() < MIN_COMPARE || ids.size() > MAX_COMPARE) messages.add("groupIds: " + MIN_COMPARE + " to " + MAX_COMPARE + " groups");
        String kind = WebObjects.text(json.get("kind"));
        if (!ResourceWebTargets.KIND_CONSUMPTION.equals(kind) && !ResourceWebTargets.KIND_CO2.equals(kind)) messages.add("kind must be CONSUMPTION or CO2");
        JsonNode yearNode = json.get("year");
        int year = yearNode != null && yearNode.isIntegralNumber() ? yearNode.asInt() : -1;
        if (year < Targets.MIN_YEAR || year > Targets.MAX_YEAR) messages.add("year must be " + Targets.MIN_YEAR + " to " + Targets.MAX_YEAR);
        boolean perArea = json.path("perArea").asBoolean(false);
        if (!messages.isEmpty()) throw new WebEdit.Stop(WebStoredCalcs.error(400, null, messages));
        boolean co2 = ResourceWebTargets.KIND_CO2.equals(kind);
        boolean de = WebDataSettings.german(ctx.lang);
        WebCo2.Model model = new WebCo2.Model(ctx);
        List<String> notes = new ArrayList<>();
        List<Map<String, Object>> groups = new ArrayList<>();
        Set<String> units = new LinkedHashSet<>();
        DateTimeFormatter monthFormat = DateTimeFormat.forPattern("MMMM yyyy").withLocale(de ? Locale.GERMAN : Locale.ENGLISH);
        for (long id : ids) {
            Object[] found = require(ctx.env, id);
            Definition d = (Definition) found[1];
            JsonObject scope = WebStoredCalcs.live(ctx.env, d.scope);
            DateTimeZone zone = WebCo2.zone(ctx, scope != null ? scope : (JsonObject) found[0]);
            GroupResolver.Result result = GroupResolver.resolve(members(d.members), d.medium, d.unit, tree(ctx, model));
            List<long[]> parts = new ArrayList<>();
            List<Double> factors = new ArrayList<>();
            List<String> names = new ArrayList<>();
            String unit = co2 ? WebCo2.CO2_UNIT : result.unit;
            for (GroupResolver.Resolved r : result.rows) {
                if (!co2) {
                    parts.add(new long[]{r.row.id});
                    factors.add(r.factor != null ? r.factor : 1d);
                    names.add(r.row.name);
                    continue;
                }
                WebCo2.Row row = model.row(ctx.env.object(r.row.id));
                if (row.co2RowId == null) {
                    notes.add(d.name + ": " + (de ? "ohne CO₂-Zeile, nicht in der Summe: " : "no CO₂ row, not in the total: ") + r.row.name);
                    continue;
                }
                Double factor = GroupResolver.unitFactor(WebCo2.unit(ctx.env, row.co2RowId), WebCo2.CO2_UNIT);
                parts.add(new long[]{row.co2RowId});
                factors.add(factor != null ? factor : 1d);
                names.add(r.row.name);
            }
            units.add(String.valueOf(unit));
            List<WebCo2.Monthly> actual = new ArrayList<>();
            List<Double[]> actualSums = new ArrayList<>(), previous = new ArrayList<>();
            for (int i = 0; i < parts.size(); i++) {
                WebCo2.Monthly m = WebCo2.monthly(ctx.env, parts.get(i)[0], year, zone);
                actual.add(m);
                actualSums.add(scale(m.sums, factors.get(i)));
                previous.add(scale(WebCo2.monthly(ctx.env, parts.get(i)[0], year - 1, zone).sums, factors.get(i)));
            }
            DateTime nowInZone = DateTime.now(zone);
            int running = year == nowInZone.getYear() ? nowInZone.getMonthOfYear() - 1 : -1;
            int[] present = new int[12];
            for (Double[] sums : actualSums) for (int m = 0; m < 12; m++) if (sums[m] != null) present[m]++;
            Compare.Result cmp = Compare.compute(Compare.sum(actualSums), Compare.sum(previous), null, WebCo2.estimated(actual), running, present, parts.size());
            SortedMap<Long, Double> areas = d.area != null && WebObjects.readable(ctx.env, d.area) != null ? WebStoredCalcs.values(ctx.env, d.area, null, null) : new TreeMap<>();
            if (perArea && areas.isEmpty()) notes.add(d.name + ": " + (de ? "keine Fläche, ohne Werte pro m²" : "no area, no values per m²"));
            List<Map<String, Object>> months = new ArrayList<>();
            double yearPerArea = 0;
            boolean anyPerArea = false, allPerArea = true;
            for (int m = 0; m < 12; m++) {
                Compare.Line line = cmp.months.get(m);
                Double area = areaAt(areas, new DateTime(year, m + 1, 1, 0, 0, zone).getMillis());
                Double pa = line.actual != null && area != null && area > 0 ? line.actual / area : null;
                Map<String, Object> mj = line(String.format("%04d-%02d", year, m + 1), line);
                mj.put("perArea", pa);
                months.add(mj);
                if (line.actual != null && line.status == null) {
                    if (pa != null) {
                        yearPerArea += pa;
                        anyPerArea = true;
                    } else allPerArea = false;
                }
                if (Compare.INCOMPLETE.equals(line.status)) {
                    List<String> missing = new ArrayList<>();
                    for (int i = 0; i < parts.size(); i++) if (actualSums.get(i)[m] == null) missing.add(names.get(i));
                    notes.add(d.name + ": " + monthFormat.print(new DateTime(year, m + 1, 1, 0, 0, zone)) + (de ? " unvollständig, es fehlt: " : " incomplete, missing: ")
                            + String.join(", ", missing));
                }
            }
            Map<String, Object> yearLine = line(null, cmp.year);
            yearLine.put("perArea", anyPerArea && allPerArea ? yearPerArea : null);
            yearLine.put("lastMonth", cmp.lastMonth >= 0 ? String.format("%04d-%02d", year, cmp.lastMonth + 1) : null);
            List<Map<String, Object>> areaJson = new ArrayList<>();
            for (Map.Entry<Long, Double> e : areas.entrySet()) {
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("validFrom", WebCo2.date(e.getKey(), zone));
                a.put("value", e.getValue());
                areaJson.add(a);
            }
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("id", id);
            g.put("name", d.name);
            g.put("unit", unit);
            g.put("area", areaJson);
            g.put("rowCount", parts.size());
            g.put("months", months);
            g.put("year", yearLine);
            groups.add(g);
            if (running >= 0) {
                String month = monthFormat.print(new DateTime(year, running + 1, 1, 0, 0, zone));
                String note = de ? month + " läuft noch: ohne Abweichungen, nicht im Jahr" : month + " is still running: no deviations, not in the year";
                if (!notes.contains(note)) notes.add(note);
            }
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("unit", units.size() == 1 ? units.iterator().next() : null);
        if (units.size() > 1) notes.add((de ? "Die Gruppen haben verschiedene Einheiten: " : "The groups have different units: ") + String.join(", ", units));
        answer.put("kind", kind);
        answer.put("year", year);
        answer.put("perArea", perArea);
        answer.put("groups", groups);
        answer.put("notes", notes);
        return answer;
    }

    private static Double[] scale(Double[] sums, double factor) {
        Double[] result = new Double[12];
        for (int m = 0; m < 12; m++) result[m] = sums[m] != null ? sums[m] * factor : null;
        return result;
    }

    private static Double areaAt(SortedMap<Long, Double> areas, long millis) {
        SortedMap<Long, Double> head = areas.headMap(millis + 1);
        return head.isEmpty() ? null : head.get(head.lastKey());
    }

    private static Map<String, Object> line(String month, Compare.Line line) {
        Map<String, Object> json = new LinkedHashMap<>();
        if (month != null) json.put("month", month);
        json.put("actual", line.actual);
        json.put("previousYear", line.previousYear);
        json.put("deltaPrevious", line.deltaPrevious);
        json.put("deltaPreviousPct", line.deltaPreviousPct);
        json.put("est", line.est);
        json.put("status", line.status);
        json.put("rowsWithValue", line.rowsWithValue);
        json.put("rowCount", line.rowCount);
        return json;
    }
}
