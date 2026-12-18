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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.utils.NameFormatter;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.json.JsonType;
import org.jevis.commons.ws.json.JsonUnit;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.tables.SampleTable;
import org.joda.time.DateTime;
import org.joda.time.Period;

import java.math.BigDecimal;
import java.util.*;

/**
 * Stage E10.3 (docs/WEB-API.md "E10.3 clean data and calculation settings, recalculation, bulk changes"): the
 * calculation output, the progress of data rows, the recalculation of derived rows ({@link WebDerived}) and bulk
 * changes for a subtree, on the {@link WebObjects.Env} of the object administration.
 * <p>
 * Every write uses the caller's rights: recalculation and bulk changes need the write right on each changed row.
 */
final class WebDataSettings {

    static final String CLASS_MATH_DATA = "Math Data";
    static final String CLASS_FORECAST_DATA = "Forecast Data";
    static final String CLASS_BASE_DATA = "Base Data";
    static final String CLASS_STRING_DATA = "String Data";
    static final String CLASS_OUTPUT = WebDerived.CLASS_OUTPUT;
    static final String CLASS_DATA_DIRECTORY = "Data Directory";
    static final String ATTRIBUTE_OUTPUT = WebDerived.ATTRIBUTE_OUTPUT;
    static final String ATTRIBUTE_LAST_RUN = "Last Run";
    static final String ATTRIBUTE_PERIOD_OFFSET = "Period Offset";
    static final String ATTRIBUTE_ENABLED = "Enabled";
    static final String ATTRIBUTE_LIMITS_ENABLED = "Limits Enabled";
    static final String ATTRIBUTE_LIMITS = "Limits Configuration";
    static final String ATTRIBUTE_GAP_ENABLED = "GapFilling Enabled";
    static final String ATTRIBUTE_GAP = "Gap Filling Config";
    static final String ATTRIBUTE_MULTIPLIER = "Value Multiplier";
    static final String ATTRIBUTE_DIFFERENTIAL = "Conversion to Differential";

    static final String CODE_TOO_MANY = "TOO_MANY";
    static final String CODE_NOT_RECALCULABLE = "NOT_RECALCULABLE";
    static final String REASON_NO_RIGHT = "NO_RIGHT";
    static final String REASON_NO_VALUES = "NO_VALUES";
    static final int MAX_BULK = 5_000;
    static final String LOG_RECALCULATE = "admin-recalculate";
    static final String LOG_RESET = WebObjects.WEB_LOG + "-samples-reset";
    static final String LOG_OUTPUT = WebObjects.WEB_LOG + "-calc-output";
    static final String LOG_BULK = "admin-bulk-";

    /** rows with a "Value" that a calculation may write or that show progress */
    static final List<String> PROGRESS_CLASSES = Collections.unmodifiableList(Arrays.asList(
            WebObjects.CLASS_DATA, WebObjects.CLASS_CLEAN_DATA, CLASS_MATH_DATA, CLASS_FORECAST_DATA, WebObjects.CLASS_CALCULATION));
    /** data rows (output targets, unit and period) as {@code CommonMethods.DATA_TYPES} */
    static final List<String> DATA_CLASSES = Collections.unmodifiableList(Arrays.asList(
            WebObjects.CLASS_DATA, WebObjects.CLASS_CLEAN_DATA, CLASS_BASE_DATA, CLASS_MATH_DATA, CLASS_STRING_DATA));
    /** start objects of a recalculation that are not derived themselves */
    static final List<String> RAW_CLASSES = Collections.unmodifiableList(Arrays.asList(
            WebObjects.CLASS_DATA, CLASS_BASE_DATA, CLASS_STRING_DATA));

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ObjectMapper PRETTY = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private WebDataSettings() {
    }

    // ---------------------------------------------------------------- GET objects/{id} blocks

    /** adds {@code calculation} (class Calculation) and {@code progress} (data rows, calculations) */
    static void addBlocks(WebObjects.Ctx ctx, JsonObject object, Map<String, Object> result) throws Exception {
        String cls = object.getJevisClass();
        if (WebObjects.CLASS_CALCULATION.equals(cls)) result.put("calculation", calculation(ctx, object));
        if (PROGRESS_CLASSES.contains(cls)) result.put("progress", progress(ctx, object));
    }

    /** the readable Output children of a calculation by id */
    static List<JsonObject> outputs(WebObjects.Env env, long calculation) {
        List<JsonObject> outputs = new ArrayList<>();
        for (JsonObject child : WebObjects.readableChildren(env, calculation)) {
            if (CLASS_OUTPUT.equals(child.getJevisClass())) outputs.add(child);
        }
        outputs.sort(Comparator.comparing(JsonObject::getId));
        return outputs;
    }

    /** the first target of the first Output child, null if none */
    static WebObjects.Target outputTarget(WebObjects.Env env, long calculation) throws Exception {
        List<JsonObject> outputs = outputs(env, calculation);
        if (outputs.isEmpty()) return null;
        List<WebObjects.Target> targets = WebObjects.parseTargets(WebObjects.latestValue(env, outputs.get(0).getId(), ATTRIBUTE_OUTPUT));
        return targets != null && !targets.isEmpty() ? targets.get(0) : null;
    }

    static List<String> pathNames(WebObjects.Ctx ctx, long id) {
        List<String> path = new ArrayList<>();
        for (JsonObject a : WebObjects.ancestors(ctx.env, id)) path.add(WebObjects.localName(a, ctx.lang));
        return path;
    }

    /** {@code calculation: {output: {id, attribute, name, path, className}|null, outputs, canWrite}} */
    static Map<String, Object> calculation(WebObjects.Ctx ctx, JsonObject calc) throws Exception {
        WebObjects.Env env = ctx.env;
        Map<String, Object> json = new LinkedHashMap<>();
        WebObjects.Target target = outputTarget(env, calc.getId());
        Map<String, Object> output = null;
        if (target != null) {
            JsonObject object = WebObjects.readable(env, target.id);
            output = new LinkedHashMap<>();
            output.put("id", target.id);
            output.put("attribute", target.attribute != null ? target.attribute : WebObjects.ATTRIBUTE_VALUE);
            output.put("name", object != null ? WebObjects.localName(object, ctx.lang) : null);
            output.put("path", object != null ? pathNames(ctx, object.getId()) : new ArrayList<>());
            output.put("className", object != null ? object.getJevisClass() : null);
        }
        json.put("output", output);
        json.put("outputs", outputs(env, calc.getId()).size());
        json.put("canWrite", env.canWrite(calc));
        return json;
    }

    private static String latestTs(WebObjects.Ctx ctx, long id, String attribute) throws Exception {
        List<JsonSample> latest = ctx.env.latestSamples(id, attribute, 1);
        return latest != null && !latest.isEmpty() ? WebObjects.isoTs(latest.get(0).getTs(), ctx.zone) : null;
    }

    /** {@code progress: {last, raw}}: latest "Value" (of the output target for a calculation), raw data of Clean Data */
    static Map<String, Object> progress(WebObjects.Ctx ctx, JsonObject object) throws Exception {
        WebObjects.Env env = ctx.env;
        Map<String, Object> json = new LinkedHashMap<>();
        String last = null;
        if (WebObjects.CLASS_CALCULATION.equals(object.getJevisClass())) {
            WebObjects.Target target = outputTarget(env, object.getId());
            JsonObject row = target != null ? WebObjects.readable(env, target.id) : null;
            if (row != null) last = latestTs(ctx, row.getId(), target.attribute != null ? target.attribute : WebObjects.ATTRIBUTE_VALUE);
        } else {
            last = latestTs(ctx, object.getId(), WebObjects.ATTRIBUTE_VALUE);
        }
        json.put("last", last);
        String raw = null;
        if (WebObjects.CLASS_CLEAN_DATA.equals(object.getJevisClass())) {
            Long parent = env.parent(object.getId());
            JsonObject data = parent != null ? WebObjects.readable(env, parent) : null;
            if (data != null) raw = latestTs(ctx, data.getId(), WebObjects.ATTRIBUTE_VALUE);
        }
        json.put("raw", raw);
        return json;
    }

    // ---------------------------------------------------------------- calculation output

    static boolean isDataRow(WebObjects.Ctx ctx, String cls) {
        return DATA_CLASSES.contains(cls) || CLASS_FORECAST_DATA.equals(cls) || ctx.isA(cls, WebObjects.CLASS_DATA);
    }

    /** {@code NameFormatter.createVariableName}: the local name, for Clean Data the one of its data row */
    static String variableName(WebObjects.Ctx ctx, JsonObject target) {
        JsonObject named = target;
        if (WebObjects.CLASS_CLEAN_DATA.equals(target.getJevisClass())) {
            Long parent = ctx.env.parent(target.getId());
            JsonObject data = parent != null ? ctx.env.object(parent) : null;
            if (data != null && !WebObjects.deleted(data)) named = data;
        }
        String name = NameFormatter.formatVariableText(String.valueOf(WebObjects.localName(named, ctx.lang)));
        return name.isEmpty() ? CLASS_OUTPUT : name;
    }

    /** the period of the first input whose target has a valid "Period", null if none */
    static String inputPeriod(WebObjects.Ctx ctx, JsonObject calc) throws Exception {
        for (JsonObject input : WebObjects.inputs(ctx.env, calc.getId())) {
            Long target = WebDerived.firstTarget(WebObjects.latestValue(ctx.env, input.getId(), WebObjects.INPUT_DATA));
            JsonObject row = target != null ? WebObjects.readable(ctx.env, target) : null;
            if (row == null) continue;
            String period = WebObjects.latestValue(ctx.env, row.getId(), WebObjects.ATTRIBUTE_PERIOD);
            try {
                if (period != null && !Period.parse(period.trim()).equals(Period.ZERO)) return Period.parse(period.trim()).toString();
            } catch (Exception e) {
                /* next input */
            }
        }
        return null;
    }

    /**
     * {@code PUT objects/{id}/calculation/output} {@code {target: "<id>[:<attribute>]", version?}} or
     * {@code {createIn: <directory id>, version?}}: sets the target of the first Output child (created if missing).
     */
    static WebEdit.Reply setOutput(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.Env env = ctx.env;
        WebObjects.requireInteractive(env);
        JsonNode json = WebEdit.body(body);
        JsonObject calc = WebObjects.require(env, id);
        if (!WebObjects.CLASS_CALCULATION.equals(calc.getJevisClass())) throw WebObjects.invalid("Not a calculation");
        if (!env.canWrite(calc)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No write right on this calculation");
        String version = WebEdit.text(json, "version");
        if (version != null && !version.trim().isEmpty()) WebObjects.checkVersion(env, calc, version, ctx);
        String targetText = WebObjects.text(json.get("target"));
        Long createIn = WebObjects.id(json.get("createIn"));
        if ((targetText == null || targetText.trim().isEmpty()) && createIn == null) throw WebEdit.Stop.badRequest("target or createIn missing");

        List<JsonObject> outputs = outputs(env, calc.getId());
        JsonObject output = outputs.isEmpty() ? null : outputs.get(0);
        if (output == null && !env.canCreate(calc, CLASS_OUTPUT)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No right to create the output");
        if (output != null && !env.canWrite(output)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No write right on the output");

        JsonObject target;
        String attribute;
        if (createIn != null) {
            JsonObject dir = WebObjects.require(env, createIn);
            if (!ctx.isA(dir.getJevisClass(), CLASS_DATA_DIRECTORY)) {
                throw WebAdmin.stop(400, WebObjects.CODE_CLASS_NOT_ALLOWED, "A data row can only be created in a data directory");
            }
            if (!env.canCreate(dir, WebObjects.CLASS_DATA)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No right to create objects here");
            String period = inputPeriod(ctx, calc);
            Map<String, String> names = WebObjects.localNames(calc);
            if (names.isEmpty()) names.put(ctx.lang, calc.getName());
            target = env.create(dir.getId(), WebObjects.CLASS_DATA, calc.getName(), names);
            env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(target.getId(), target.getName(), LOG_OUTPUT));
            WebObjects.applyDefaults(ctx, target, true, period != null ? period : WebObjects.DEFAULT_PERIOD);
            attribute = WebObjects.ATTRIBUTE_VALUE;
        } else {
            List<WebObjects.Target> targets = WebObjects.parseTargets(targetText);
            if (targets == null || targets.size() != 1) throw WebObjects.invalid("target must be one \"<id>[:<attribute>]\"");
            target = WebObjects.readable(env, targets.get(0).id);
            if (target == null) throw WebObjects.invalid("Target not found or not readable");
            if (!isDataRow(ctx, target.getJevisClass())) throw WebObjects.invalid("The target must be a data row");
            if (!env.canWrite(target)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No write right on the target");
            attribute = targets.get(0).attribute != null ? targets.get(0).attribute : WebObjects.ATTRIBUTE_VALUE;
            if (ctx.type(target.getJevisClass(), attribute) == null) throw WebObjects.invalid("The target has no attribute " + attribute);
        }

        String name = variableName(ctx, target);
        if (output == null) {
            output = env.create(calc.getId(), CLASS_OUTPUT, name, WebObjects.localNames(target));
            env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(output.getId(), name, LOG_OUTPUT));
        } else if (!name.equals(output.getName())) {
            env.update(output, name, output.getisPublic(), WebObjects.localNames(output));
            env.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, WebEdit.objectLog(output.getId(), name, LOG_OUTPUT));
        }
        write(ctx, output, ATTRIBUTE_OUTPUT, DateTime.now(ctx.zone), target.getId() + ":" + attribute, LOG_OUTPUT);
        return WebEdit.Reply.ok(WebObjects.object(ctx, calc.getId()));
    }

    /** writes one sample (replacing one at the same time) and logs it with the web action */
    static void write(WebObjects.Ctx ctx, JsonObject object, String attribute, DateTime ts, String value, String action) throws Exception {
        JsonType type = ctx.type(object.getJevisClass(), attribute);
        int primitive = type != null ? type.getPrimitiveType() : JEVisConstants.PrimitiveType.STRING;
        int count = ctx.env.writeSamples(object.getId(), attribute, primitive,
                new ArrayList<>(Collections.singletonList(WebEdit.sample(ts, value, null))));
        ctx.env.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(object.getId(), attribute, count, action));
    }

    // ---------------------------------------------------------------- recalculation

    /** one row of a recalculation */
    static final class Row {
        final JsonObject object;
        final String role;
        final boolean allowed;

        Row(JsonObject object, String role, boolean allowed) {
            this.object = object;
            this.role = role;
            this.allowed = allowed;
        }
    }

    /** the rows of a recalculation in delete order (end of the chain first) and the model */
    static final class Plan {
        final List<Row> rows = new ArrayList<>();
        final WebDerived.Model model;

        Plan(WebDerived.Model model) {
            this.model = model;
        }
    }

    static String role(String cls) {
        if (WebObjects.CLASS_CLEAN_DATA.equals(cls)) return "CLEAN";
        if (CLASS_MATH_DATA.equals(cls)) return "MATH";
        if (CLASS_FORECAST_DATA.equals(cls)) return "FORECAST";
        return "CALC_OUTPUT";
    }

    /** the derived rows a recalculation of the object deletes, readable and not in the recycle bin */
    static Plan plan(WebObjects.Ctx ctx, JsonObject object) throws Exception {
        WebObjects.Env env = ctx.env;
        WebDerived.Model model = WebDerived.model(WebDerived.graph(env));
        String cls = object.getJevisClass();
        List<Long> rows = new ArrayList<>();
        if (WebObjects.CLASS_CALCULATION.equals(cls)) {
            List<Long> targets = new ArrayList<>();
            for (Long target : model.outputs.getOrDefault(object.getId(), Collections.emptyList())) {
                if (model.objects.containsKey(target) && !targets.contains(target)) targets.add(target);
            }
            rows.addAll(targets);
            rows.addAll(model.derivedDependents(targets));
        } else if (model.derived(object.getId())) {
            rows.add(object.getId());
            rows.addAll(model.derivedDependents(Collections.singletonList(object.getId())));
        } else if (RAW_CLASSES.contains(cls) || (ctx.isA(cls, WebObjects.CLASS_DATA) && !ctx.isDirectory(cls))) {
            rows.addAll(model.derivedDependents(Collections.singletonList(object.getId())));
        } else if (ctx.isDirectory(cls) || WebObjects.CLASS_DIRECTORY.equals(cls)) {
            throw WebAdmin.stop(400, CODE_NOT_RECALCULABLE, "Directories are not recalculated, use bulk changes");
        } else {
            throw WebAdmin.stop(400, CODE_NOT_RECALCULABLE, "Only data rows and calculations are recalculated");
        }
        Plan plan = new Plan(model);
        for (Long id : model.deleteOrder(new ArrayList<>(new LinkedHashSet<>(rows)))) {
            JsonObject row = WebObjects.readable(env, id);
            if (row == null) continue;
            plan.rows.add(new Row(row, role(row.getJevisClass()), WebObjects.canReset(env, row)));
        }
        return plan;
    }

    /** {@code from} of the body: an ISO date-time, null or missing = all values */
    static DateTime from(WebObjects.Ctx ctx, JsonNode json) throws WebEdit.Stop {
        String text = WebObjects.text(json.get("from"));
        return text == null || text.trim().isEmpty() ? null : WebEdit.timestamp(text, ctx.zone, "from");
    }

    private static String iso(DateTime time, WebObjects.Ctx ctx) {
        return time != null ? WebEdit.iso(time.getMillis(), ctx.zone) : null;
    }

    /**
     * {@code POST objects/{id}/recalculate/preview} {@code {from}} → {@code {from, rows: [{id, name, path, className,
     * role, samples, first, last, allowed, reason}], calculations: [{id, name, enabled}]}}; rows from the start of the
     * chain to its end.
     */
    static Map<String, Object> recalculatePreview(WebObjects.Ctx ctx, long id, String body) throws Exception {
        JsonNode json = body == null || body.trim().isEmpty() ? MAPPER.createObjectNode() : WebEdit.body(body);
        JsonObject object = WebObjects.formObject(ctx.env, id);
        DateTime from = from(ctx, json);
        Plan plan = plan(ctx, object);
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Map<String, Object>> calculations = new ArrayList<>();
        Set<Long> seenCalculations = new HashSet<>();
        List<Row> ordered = new ArrayList<>(plan.rows);
        Collections.reverse(ordered);
        for (Row row : ordered) {
            SampleTable.Stats stats = ctx.env.stats(row.object.getId(), WebObjects.ATTRIBUTE_VALUE, from, null);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", row.object.getId());
            r.put("name", WebObjects.localName(row.object, ctx.lang));
            r.put("path", pathNames(ctx, row.object.getId()));
            r.put("className", row.object.getJevisClass());
            r.put("role", row.role);
            r.put("samples", stats.count);
            r.put("first", iso(stats.first, ctx));
            r.put("last", iso(stats.last, ctx));
            r.put("allowed", row.allowed);
            r.put("reason", row.allowed ? null : REASON_NO_RIGHT);
            rows.add(r);
            for (Long calcId : plan.model.calculationsOf(row.object.getId())) {
                JsonObject calc = WebObjects.readable(ctx.env, calcId);
                if (calc == null || !seenCalculations.add(calcId)) continue;
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("id", calc.getId());
                c.put("name", WebObjects.localName(calc, ctx.lang));
                c.put("enabled", WebAdmin.bool(WebObjects.latestValue(ctx.env, calc.getId(), ATTRIBUTE_ENABLED)));
                calculations.add(c);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("from", iso(from, ctx));
        result.put("rows", rows);
        result.put("calculations", calculations);
        return result;
    }

    /**
     * {@code POST objects/{id}/recalculate} {@code {from}} → {@code {rows, samples, failed: [{id, name, error}]}}:
     * deletes the "Value" samples of the allowed rows from {@code from} (all when null), end of the chain first.
     */
    static WebEdit.Reply recalculate(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonNode json = body == null || body.trim().isEmpty() ? MAPPER.createObjectNode() : WebEdit.body(body);
        JsonObject object = WebObjects.formObject(ctx.env, id);
        DateTime from = from(ctx, json);
        Plan plan = plan(ctx, object);
        long rows = 0, samples = 0;
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Row row : plan.rows) {
            if (!row.allowed) continue;
            try {
                samples += resetRow(ctx, row.object, from, LOG_RECALCULATE);
                rows++;
            } catch (Exception e) {
                failed.add(failure(ctx, row.object, e.getMessage() != null ? e.getMessage() : e.toString()));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows);
        result.put("samples", samples);
        result.put("failed", failed);
        return WebEdit.Reply.ok(result);
    }

    private static Map<String, Object> failure(WebObjects.Ctx ctx, JsonObject object, String error) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("id", object.getId());
        f.put("name", WebObjects.localName(object, ctx.lang));
        f.put("error", error);
        return f;
    }

    /**
     * Deletes the "Value" samples of a derived row from {@code from} on (all when null) and, for Math/Forecast Data,
     * trims "Last Run" as {@code CommonMethods.deleteAllSamples}; logs the row with from and count.
     *
     * @return the number of deleted samples
     */
    static long resetRow(WebObjects.Ctx ctx, JsonObject row, DateTime from, String action) throws Exception {
        WebObjects.Env env = ctx.env;
        SampleTable.Stats stats = env.stats(row.getId(), WebObjects.ATTRIBUTE_VALUE, from, null);
        if (stats.count > 0) {
            env.deleteSamples(row.getId(), WebObjects.ATTRIBUTE_VALUE, from != null ? from : stats.first, stats.last);
        }
        trimLastRun(ctx, row, from);
        env.log(SQLDataSource.LOG_EVENT.DELETE_SAMPLE, String.format("%s:%s|%s -> %s|%s|%s%s", row.getId(), WebObjects.ATTRIBUTE_VALUE,
                from != null ? from : "all", stats.last, stats.count, WebEdit.ACTION_PREFIX, action));
        return stats.count;
    }

    /** {@code CommonMethods.fromToMathData} / {@code allSamplesMathData}: the first "Last Run" stays */
    static void trimLastRun(WebObjects.Ctx ctx, JsonObject row, DateTime from) throws Exception {
        String cls = row.getJevisClass();
        if (!CLASS_MATH_DATA.equals(cls) && !CLASS_FORECAST_DATA.equals(cls)) return;
        if (ctx.type(cls, ATTRIBUTE_LAST_RUN) == null) return;
        WebObjects.Env env = ctx.env;
        List<JsonSample> runs = env.samples(row.getId(), ATTRIBUTE_LAST_RUN, null, null, 100_000);
        if (runs == null || runs.size() < 2) return;
        DateTime lastTs = JsonFactory.sampleDTF.parseDateTime(runs.get(runs.size() - 1).getTs());
        DateTime start = null;
        if (from == null) {
            start = JsonFactory.sampleDTF.parseDateTime(runs.get(1).getTs());
        } else {
            DateTime f = from;
            try {
                String offset = WebObjects.latestValue(env, row.getId(), ATTRIBUTE_PERIOD_OFFSET);
                String period = WebObjects.latestValue(env, row.getId(), WebObjects.ATTRIBUTE_PERIOD);
                long o = offset != null ? Long.parseLong(offset.trim()) : 0;
                if (period != null && o != 0) f = o > 0 ? f.minus(Period.parse(period.trim())) : f.plus(Period.parse(period.trim()));
            } catch (Exception e) {
                /* no offset */
            }
            for (int i = 1; i < runs.size(); i++) {
                try {
                    if (new DateTime(runs.get(i).getValue().trim()).isAfter(f)) {
                        start = JsonFactory.sampleDTF.parseDateTime(runs.get(i).getTs());
                        break;
                    }
                } catch (Exception e) {
                    /* not a date */
                }
            }
        }
        if (start == null) return;
        env.deleteSamples(row.getId(), ATTRIBUTE_LAST_RUN, start, lastTs);
        env.log(SQLDataSource.LOG_EVENT.DELETE_SAMPLE, WebEdit.deleteLog(row.getId(), ATTRIBUTE_LAST_RUN, start, lastTs, LOG_RECALCULATE));
    }

    /**
     * {@code DELETE …/samples?dependents=true}: resets the derived dependents of the object from {@code from} on
     * (write right on each, end of the chain first) → {@code {rows, samples}}.
     */
    static Map<String, Object> resetDependents(WebObjects.Ctx ctx, JsonObject object, DateTime from) throws Exception {
        WebDerived.Model model = WebDerived.model(WebDerived.graph(ctx.env));
        long rows = 0, samples = 0, skipped = 0;
        for (Long id : model.deleteOrder(model.derivedDependents(Collections.singletonList(object.getId())))) {
            JsonObject row = WebObjects.readable(ctx.env, id);
            if (row == null || !WebObjects.canReset(ctx.env, row)) {
                if (ctx.env.stats(id, WebObjects.ATTRIBUTE_VALUE, from, null).count > 0) skipped++;
                continue;
            }
            samples += resetRow(ctx, row, from, LOG_RESET);
            rows++;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows);
        result.put("samples", samples);
        result.put("skipped", skipped);
        return result;
    }

    // ---------------------------------------------------------------- bulk changes

    /** one bulk action with its options */
    abstract static class Bulk {
        final String name;

        Bulk(String name) {
            this.name = name;
        }

        abstract boolean applies(WebObjects.Ctx ctx, JsonObject object);

        abstract String before(WebObjects.Ctx ctx, JsonObject object) throws Exception;

        /** the new state, null if the object can not be changed ({@link #reason}) */
        abstract String after(WebObjects.Ctx ctx, JsonObject object) throws Exception;

        String reason(WebObjects.Ctx ctx, JsonObject object) {
            return null;
        }

        abstract void apply(WebObjects.Ctx ctx, JsonObject object) throws Exception;

        String action() {
            return LOG_BULK + name;
        }
    }

    static boolean hasType(WebObjects.Ctx ctx, JsonObject object, String attribute) {
        return ctx.type(object.getJevisClass(), attribute) != null;
    }

    static String latest(WebObjects.Ctx ctx, JsonObject object, String attribute) throws Exception {
        return WebObjects.latestValue(ctx.env, object.getId(), attribute);
    }

    static String plain(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static Double requireNumber(JsonNode options, String field, Double fallback) throws WebEdit.Stop {
        JsonNode node = options.get(field);
        if (node == null || node.isNull()) return fallback;
        Double number = WebObjects.number(node);
        if (number == null || number.isNaN() || number.isInfinite()) throw WebObjects.invalid(field + " is not a number");
        return number;
    }

    private static DateTime requireTime(WebObjects.Ctx ctx, JsonNode options, String field) throws WebEdit.Stop {
        String text = WebObjects.text(options.get(field));
        if (text == null || text.trim().isEmpty()) throw WebEdit.Stop.badRequest(field + " missing");
        return WebEdit.timestamp(text, ctx.zone, field);
    }

    static boolean german(String lang) {
        return lang != null && lang.toLowerCase(Locale.ROOT).startsWith("de");
    }

    /** a number as plain text, with a decimal comma in German; other text unchanged */
    static String number(String raw, String lang) {
        if (raw == null || raw.trim().isEmpty()) return "–";
        try {
            String text = plain(Double.parseDouble(raw.trim()));
            return german(lang) ? text.replace('.', ',') : text;
        } catch (NumberFormatException e) {
            return raw.trim();
        }
    }

    static String yesNo(String raw, String lang) {
        if (raw == null || raw.trim().isEmpty()) return "–";
        boolean value = WebAdmin.bool(raw);
        return german(lang) ? (value ? "ja" : "nein") : (value ? "yes" : "no");
    }

    private static String off(String lang) {
        return german(lang) ? "aus · " : "off · ";
    }

    /** summary of a limits configuration: {@code Stufe 1: min … max · Stufe 2: min … max} */
    static String limitsSummary(String enabled, String config, String lang) {
        StringBuilder text = new StringBuilder();
        if (!WebAdmin.bool(enabled)) text.append(off(lang));
        try {
            JsonNode node = config == null || config.trim().isEmpty() ? null : MAPPER.readTree(config);
            if (node == null) return text.append("–").toString();
            List<JsonNode> entries = new ArrayList<>();
            if (node.isArray()) node.forEach(entries::add);
            else entries.add(node);
            if (entries.isEmpty()) return text.append("–").toString();
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) text.append(" · ");
                text.append(german(lang) ? "Stufe " : "Step ").append(i + 1).append(": ")
                        .append(number(value(entries.get(i), "min"), lang)).append(" … ").append(number(value(entries.get(i), "max"), lang));
            }
        } catch (Exception e) {
            text.append(config);
        }
        return text.toString();
    }

    private static String value(JsonNode entry, String field) {
        JsonNode node = entry.get(field);
        return node == null || node.isNull() || node.asText().trim().isEmpty() ? null : node.asText().trim();
    }

    private static final Map<String, String[]> GAP_TYPES = new HashMap<>();

    static {
        GAP_TYPES.put("NONE", new String[]{"keine", "none"});
        GAP_TYPES.put("STATIC", new String[]{"letzter Wert", "last value"});
        GAP_TYPES.put("INTERPOLATION", new String[]{"Interpolation", "interpolation"});
        GAP_TYPES.put("DEFAULT_VALUE", new String[]{"Standardwert", "default value"});
        GAP_TYPES.put("MINIMUM", new String[]{"Minimum", "minimum"});
        GAP_TYPES.put("MAXIMUM", new String[]{"Maximum", "maximum"});
        GAP_TYPES.put("MEDIAN", new String[]{"Median", "median"});
        GAP_TYPES.put("AVERAGE", new String[]{"Mittelwert", "average"});
        GAP_TYPES.put("DELETE", new String[]{"löschen", "delete"});
    }

    /** a duration in milliseconds as days, hours, minutes or seconds */
    static String duration(long millis, String lang) {
        boolean de = german(lang);
        long seconds = millis / 1000;
        if (seconds > 0 && seconds % 86400 == 0) return (seconds / 86400) + (de ? " Tg." : " d");
        if (seconds > 0 && seconds % 3600 == 0) return (seconds / 3600) + " h";
        if (seconds > 0 && seconds % 60 == 0) return (seconds / 60) + " min";
        return seconds + " s";
    }

    /** summary of a gap filling configuration: {@code Mittelwert bis 30 Tg. · …} */
    static String gapSummary(String enabled, String config, String lang) {
        boolean de = german(lang);
        StringBuilder text = new StringBuilder();
        if (!WebAdmin.bool(enabled)) text.append(off(lang));
        try {
            JsonNode node = config == null || config.trim().isEmpty() ? null : MAPPER.readTree(config);
            if (node == null || !node.isArray()) return text.append(node == null ? "–" : config).toString();
            if (node.size() == 0) return text.append("–").toString();
            for (int i = 0; i < node.size(); i++) {
                if (i > 0) text.append(" · ");
                JsonNode entry = node.get(i);
                String type = value(entry, "type");
                String[] names = type != null ? GAP_TYPES.get(type) : null;
                text.append(names != null ? names[de ? 0 : 1] : type != null ? type : "–");
                String boundary = value(entry, "boundary");
                if (boundary != null) {
                    text.append(de ? " bis " : " up to ");
                    try {
                        text.append(duration(Long.parseLong(boundary), lang));
                    } catch (NumberFormatException e) {
                        text.append(boundary);
                    }
                }
            }
        } catch (Exception e) {
            text.append(config);
        }
        return text.toString();
    }

    /** {@code limits}: manual steps or automatic from MIN/MAX of "Value" ({@code DataMethods.setAutoLimits}) */
    static final class LimitsBulk extends Bulk {
        final boolean auto;
        final JsonNode options;
        DateTime from, until;
        boolean minZero = true;
        double toleranceMin = 0, toleranceMax = 15;

        LimitsBulk(WebObjects.Ctx ctx, JsonNode options) throws WebEdit.Stop {
            super("limits");
            this.options = options;
            String mode = WebObjects.text(options.get("mode"));
            if ("auto".equals(mode)) {
                auto = true;
                from = requireTime(ctx, options, "from");
                until = requireTime(ctx, options, "until");
                if (until.isBefore(from)) throw WebEdit.Stop.badRequest("until before from");
                if (options.hasNonNull("minZero")) minZero = options.get("minZero").asBoolean(true);
                toleranceMin = requireNumber(options, "toleranceMin", 0d);
                toleranceMax = requireNumber(options, "toleranceMax", 15d);
            } else if (mode == null || "manual".equals(mode)) {
                auto = false;
                for (String field : Arrays.asList("step1Min", "step1Max", "step2Min", "step2Max")) {
                    JsonNode node = options.get(field);
                    if (node != null && !node.isNull() && !(node.isTextual() && node.asText().trim().isEmpty())) requireNumber(options, field, null);
                }
            } else {
                throw WebEdit.Stop.badRequest("mode must be manual or auto");
            }
        }

        @Override
        boolean applies(WebObjects.Ctx ctx, JsonObject object) {
            return WebObjects.CLASS_CLEAN_DATA.equals(object.getJevisClass()) && hasType(ctx, object, ATTRIBUTE_LIMITS);
        }

        @Override
        String before(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            return limitsSummary(latest(ctx, object, ATTRIBUTE_LIMITS_ENABLED), latest(ctx, object, ATTRIBUTE_LIMITS), ctx.lang);
        }

        /** the steps {min1, max1, min2, max2}, a missing manual value keeps the current one (null = empty) */
        private String config(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            String[] values = new String[4];
            boolean[] keep = new boolean[4];
            if (auto) {
                SampleTable.Stats stats = ctx.env.stats(object.getId(), WebObjects.ATTRIBUTE_VALUE, from, until);
                if (stats.count == 0 || stats.min == null || stats.max == null) return null;
                BigDecimal min = BigDecimal.valueOf(stats.min), max = BigDecimal.valueOf(stats.max);
                BigDecimal tolMin = BigDecimal.valueOf(toleranceMin).divide(BigDecimal.valueOf(100));
                BigDecimal tolMax = BigDecimal.valueOf(toleranceMax).divide(BigDecimal.valueOf(100));
                BigDecimal two = BigDecimal.valueOf(2);
                BigDecimal l1Min = min.subtract(min.multiply(tolMin));
                BigDecimal l1Max = max.add(max.multiply(tolMax));
                BigDecimal l2Min = min.subtract(min.multiply(two));
                l2Min = l2Min.subtract(l2Min.multiply(tolMin));
                BigDecimal l2Max = max.multiply(two);
                l2Max = l2Max.add(l2Max.multiply(tolMax));
                values[0] = minZero ? "0" : plain(l1Min.doubleValue());
                values[1] = plain(l1Max.doubleValue());
                values[2] = minZero ? "0" : plain(l2Min.doubleValue());
                values[3] = plain(l2Max.doubleValue());
            } else {
                String[] fields = {"step1Min", "step1Max", "step2Min", "step2Max"};
                for (int i = 0; i < 4; i++) {
                    JsonNode node = options.get(fields[i]);
                    if (node == null) {
                        keep[i] = true;
                    } else if (!node.isNull() && !(node.isTextual() && node.asText().trim().isEmpty())) {
                        values[i] = plain(WebObjects.number(node));
                    }
                }
            }
            ArrayNode list;
            String current = latest(ctx, object, ATTRIBUTE_LIMITS);
            try {
                JsonNode node = current == null || current.trim().isEmpty() ? null : MAPPER.readTree(current);
                if (node != null && node.isArray()) list = (ArrayNode) node.deepCopy();
                else {
                    list = MAPPER.createArrayNode();
                    if (node != null && node.isObject()) list.add(node.deepCopy());
                }
            } catch (Exception e) {
                list = MAPPER.createArrayNode();
            }
            for (int step = 0; step < 2; step++) {
                if (list.size() <= step) {
                    ObjectNode entry = MAPPER.createObjectNode();
                    entry.put("name", WebObjects.stepName(step + 1, ctx.lang));
                    list.add(entry);
                }
                ObjectNode entry = (ObjectNode) list.get(step);
                if (!keep[step * 2]) entry.put("min", values[step * 2]);
                if (!keep[step * 2 + 1]) entry.put("max", values[step * 2 + 1]);
            }
            return PRETTY.writeValueAsString(list);
        }

        @Override
        String after(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            String config = config(ctx, object);
            return config == null ? null : limitsSummary("true", config, ctx.lang);
        }

        @Override
        String reason(WebObjects.Ctx ctx, JsonObject object) {
            return REASON_NO_VALUES;
        }

        @Override
        void apply(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            String config = config(ctx, object);
            if (config == null) throw new IllegalStateException(REASON_NO_VALUES);
            DateTime now = DateTime.now(ctx.zone);
            if (hasType(ctx, object, ATTRIBUTE_LIMITS_ENABLED)) write(ctx, object, ATTRIBUTE_LIMITS_ENABLED, now, "true", action());
            write(ctx, object, ATTRIBUTE_LIMITS, now, config, action());
        }
    }

    /** {@code gapFilling}: the configuration for all Clean Data ({@code DataMethods.setSubstitutionSettings}) */
    static final class GapBulk extends Bulk {
        final String config;

        GapBulk(JsonNode options) throws WebEdit.Stop {
            super("gapFilling");
            JsonNode node = options.get("config");
            if (node == null || node.isNull()) throw WebEdit.Stop.badRequest("config missing");
            if (!node.isArray() && !node.isTextual()) throw WebObjects.invalid("config must be a list");
            config = WebObjects.validateJson("gapFilling", node);
            if (config.isEmpty()) throw WebObjects.invalid("config is empty");
        }

        @Override
        boolean applies(WebObjects.Ctx ctx, JsonObject object) {
            return WebObjects.CLASS_CLEAN_DATA.equals(object.getJevisClass()) && hasType(ctx, object, ATTRIBUTE_GAP);
        }

        @Override
        String before(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            return gapSummary(latest(ctx, object, ATTRIBUTE_GAP_ENABLED), latest(ctx, object, ATTRIBUTE_GAP), ctx.lang);
        }

        @Override
        String after(WebObjects.Ctx ctx, JsonObject object) {
            return gapSummary("true", config, ctx.lang);
        }

        @Override
        void apply(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            DateTime now = DateTime.now(ctx.zone);
            if (hasType(ctx, object, ATTRIBUTE_GAP_ENABLED)) write(ctx, object, ATTRIBUTE_GAP_ENABLED, now, "true", action());
            write(ctx, object, ATTRIBUTE_GAP, now, config, action());
        }
    }

    /** {@code multiplier}: Value Multiplier and/or Conversion to Differential at {@code validFrom} */
    static final class MultiplierBulk extends Bulk {
        final String multiplier;
        final String differential;
        final DateTime validFrom;

        MultiplierBulk(WebObjects.Ctx ctx, JsonNode options) throws WebEdit.Stop {
            super("multiplier");
            Double m = requireNumber(options, "multiplier", null);
            multiplier = m != null ? String.valueOf(m) : null;
            JsonNode d = options.get("differential");
            if (d != null && !d.isNull() && !d.isBoolean()) throw WebObjects.invalid("differential must be true or false");
            differential = d != null && !d.isNull() ? String.valueOf(d.asBoolean()) : null;
            if (multiplier == null && differential == null) throw WebEdit.Stop.badRequest("multiplier or differential missing");
            validFrom = requireTime(ctx, options, "validFrom");
        }

        @Override
        boolean applies(WebObjects.Ctx ctx, JsonObject object) {
            return WebObjects.CLASS_CLEAN_DATA.equals(object.getJevisClass())
                    && (multiplier == null || hasType(ctx, object, ATTRIBUTE_MULTIPLIER))
                    && (differential == null || hasType(ctx, object, ATTRIBUTE_DIFFERENTIAL));
        }

        private String summary(String m, String d, String lang) {
            boolean de = german(lang);
            List<String> parts = new ArrayList<>();
            if (multiplier != null) parts.add((de ? "Faktor " : "multiplier ") + number(m, lang));
            if (differential != null) parts.add((de ? "Differenzbildung " : "differential ") + yesNo(d, lang));
            return String.join(" · ", parts);
        }

        @Override
        String before(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            return summary(latest(ctx, object, ATTRIBUTE_MULTIPLIER), latest(ctx, object, ATTRIBUTE_DIFFERENTIAL), ctx.lang);
        }

        @Override
        String after(WebObjects.Ctx ctx, JsonObject object) {
            return summary(multiplier, differential, ctx.lang);
        }

        @Override
        void apply(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            if (multiplier != null) write(ctx, object, ATTRIBUTE_MULTIPLIER, validFrom, multiplier, action());
            if (differential != null) write(ctx, object, ATTRIBUTE_DIFFERENTIAL, validFrom, differential, action());
        }
    }

    /** {@code unitPeriod}: units of "Value" and the "Period" at {@code validFrom} ({@code DataMethods.setUnitAndPeriod}) */
    static final class UnitPeriodBulk extends Bulk {
        final JsonUnit unit;
        final String period;
        final DateTime validFrom;

        UnitPeriodBulk(WebObjects.Ctx ctx, JsonNode options) throws WebEdit.Stop {
            super("unitPeriod");
            JsonNode unitNode = options.get("unit");
            unit = unitNode != null && !unitNode.isNull() ? WebObjects.unit(unitNode) : null;
            String p = WebObjects.text(options.get("period"));
            if (p != null && !p.trim().isEmpty()) {
                try {
                    period = Period.parse(p.trim()).toString();
                } catch (Exception e) {
                    throw WebObjects.invalid("Not an ISO period (e.g. PT15M)");
                }
            } else {
                period = null;
            }
            if (unit == null && period == null) throw WebEdit.Stop.badRequest("unit or period missing");
            validFrom = period != null ? requireTime(ctx, options, "validFrom") : null;
        }

        @Override
        boolean applies(WebObjects.Ctx ctx, JsonObject object) {
            return DATA_CLASSES.contains(object.getJevisClass()) && hasType(ctx, object, WebObjects.ATTRIBUTE_VALUE);
        }

        private String summary(String u, String p, String lang) {
            boolean de = german(lang);
            List<String> parts = new ArrayList<>();
            if (unit != null) parts.add((de ? "Einheit " : "unit ") + (u != null && !u.isEmpty() ? u : "–"));
            if (period != null) parts.add((de ? "Periode " : "period ") + (p != null && !p.isEmpty() ? p : "–"));
            return String.join(" · ", parts);
        }

        @Override
        String before(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            JsonAttribute value = WebObjects.attribute(ctx.env, object.getId(), WebObjects.ATTRIBUTE_VALUE);
            JsonUnit current = value != null ? (value.getDisplayUnit() != null ? value.getDisplayUnit() : value.getInputUnit()) : null;
            return summary(current != null ? current.getLabel() : null, latest(ctx, object, WebObjects.ATTRIBUTE_PERIOD), ctx.lang);
        }

        @Override
        String after(WebObjects.Ctx ctx, JsonObject object) {
            return summary(unit != null ? unit.getLabel() : null, period, ctx.lang);
        }

        @Override
        void apply(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            JsonType type = ctx.type(object.getJevisClass(), WebObjects.ATTRIBUTE_VALUE);
            JsonAttribute current = WebObjects.attribute(ctx.env, object.getId(), WebObjects.ATTRIBUTE_VALUE);
            JsonAttribute settings = new JsonAttribute();
            settings.setType(WebObjects.ATTRIBUTE_VALUE);
            settings.setObjectID(object.getId());
            settings.setPrimitiveType(type.getPrimitiveType());
            settings.setInputUnit(unit != null ? unit : current != null ? current.getInputUnit() : null);
            settings.setDisplayUnit(unit != null ? unit : current != null ? current.getDisplayUnit() : null);
            settings.setInputSampleRate(period != null ? period : current != null ? current.getInputSampleRate() : null);
            settings.setDisplaySampleRate(period != null ? period : current != null ? current.getDisplaySampleRate() : null);
            ctx.env.setSettings(object.getId(), settings);
            ctx.env.log(SQLDataSource.LOG_EVENT.UPDATE_ATTRIBUTE, String.format("%s:%s|%s%s", object.getId(), WebObjects.ATTRIBUTE_VALUE,
                    WebEdit.ACTION_PREFIX, action()));
            if (period != null && hasType(ctx, object, WebObjects.ATTRIBUTE_PERIOD)) {
                write(ctx, object, WebObjects.ATTRIBUTE_PERIOD, validFrom, period, action());
            }
        }
    }

    /** {@code enabled}: "Enabled" of all objects having it, optionally of one class ({@code CommonMethods.setEnabled}) */
    static final class EnabledBulk extends Bulk {
        final boolean enabled;
        final String className;

        EnabledBulk(JsonNode options) throws WebEdit.Stop {
            super("enabled");
            JsonNode node = options.get("enabled");
            if (node == null || !node.isBoolean()) throw WebEdit.Stop.badRequest("enabled missing");
            enabled = node.asBoolean();
            String cls = WebObjects.text(options.get("className"));
            className = cls != null && !cls.trim().isEmpty() && !"All".equals(cls.trim()) ? cls.trim() : null;
        }

        @Override
        boolean applies(WebObjects.Ctx ctx, JsonObject object) {
            return (className == null || className.equals(object.getJevisClass())) && hasType(ctx, object, ATTRIBUTE_ENABLED);
        }

        @Override
        String before(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            return active(latest(ctx, object, ATTRIBUTE_ENABLED), ctx.lang);
        }

        @Override
        String after(WebObjects.Ctx ctx, JsonObject object) {
            return active(String.valueOf(enabled), ctx.lang);
        }

        private static String active(String raw, String lang) {
            if (raw == null || raw.trim().isEmpty()) return "–";
            boolean value = WebAdmin.bool(raw);
            return german(lang) ? (value ? "aktiv" : "inaktiv") : (value ? "enabled" : "disabled");
        }

        @Override
        void apply(WebObjects.Ctx ctx, JsonObject object) throws Exception {
            write(ctx, object, ATTRIBUTE_ENABLED, DateTime.now(ctx.zone), String.valueOf(enabled), action());
        }
    }

    static Bulk bulk(WebObjects.Ctx ctx, JsonNode json) throws WebEdit.Stop {
        String action = WebEdit.text(json, "action");
        JsonNode options = json.get("options");
        if (options == null || options.isNull()) options = MAPPER.createObjectNode();
        if (!options.isObject()) throw WebEdit.Stop.badRequest("options must be an object");
        if (action == null) throw WebEdit.Stop.badRequest("action missing");
        switch (action) {
            case "limits":
                return new LimitsBulk(ctx, options);
            case "gapFilling":
                return new GapBulk(options);
            case "multiplier":
                return new MultiplierBulk(ctx, options);
            case "unitPeriod":
                return new UnitPeriodBulk(ctx, options);
            case "enabled":
                return new EnabledBulk(options);
            default:
                throw WebEdit.Stop.badRequest("Unknown action");
        }
    }

    /** the object and its readable descendants outside the recycle bin the action applies to, at most {@link #MAX_BULK} */
    static List<JsonObject> affected(WebObjects.Ctx ctx, JsonObject start, Bulk bulk) throws WebEdit.Stop {
        List<JsonObject> result = new ArrayList<>();
        Deque<JsonObject> todo = new ArrayDeque<>(Collections.singletonList(start));
        Set<Long> seen = new HashSet<>();
        while (!todo.isEmpty()) {
            JsonObject object = todo.pop();
            if (!seen.add(object.getId())) continue;
            if (bulk.applies(ctx, object)) {
                result.add(object);
                if (result.size() > MAX_BULK) {
                    throw WebAdmin.stop(400, CODE_TOO_MANY, "More than " + MAX_BULK + " objects, choose a smaller part of the tree");
                }
            }
            List<JsonObject> children = WebObjects.readableChildren(ctx.env, object.getId());
            children.sort(Comparator.comparing(JsonObject::getId));
            for (int i = children.size() - 1; i >= 0; i--) todo.push(children.get(i));
        }
        return result;
    }

    /**
     * {@code POST objects/{id}/bulk/preview} {@code {action, options}} → {@code {action, objects: [{id, name, path,
     * className, before, after, allowed, reason}], count, allowedCount}}.
     */
    static Map<String, Object> bulkPreview(WebObjects.Ctx ctx, long id, String body) throws Exception {
        JsonNode json = WebEdit.body(body);
        JsonObject start = WebObjects.require(ctx.env, id);
        Bulk bulk = bulk(ctx, json);
        List<Map<String, Object>> objects = new ArrayList<>();
        int allowedCount = 0;
        for (JsonObject object : affected(ctx, start, bulk)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", object.getId());
            o.put("name", WebObjects.localName(object, ctx.lang));
            o.put("path", pathNames(ctx, object.getId()));
            o.put("className", object.getJevisClass());
            o.put("classLabel", ctx.classLabel(object.getJevisClass()));
            o.put("before", bulk.before(ctx, object));
            String after = bulk.after(ctx, object);
            o.put("after", after);
            /* bulk changes are settings: "Konfiguration" (edit) is enough on rows of a site with areas */
            boolean writable = WebObjects.canWriteSettings(ctx.env, object, null);
            boolean allowed = writable && after != null;
            o.put("allowed", allowed);
            o.put("reason", allowed ? null : !writable ? REASON_NO_RIGHT : bulk.reason(ctx, object));
            if (allowed) allowedCount++;
            objects.add(o);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("action", bulk.name);
        result.put("objects", objects);
        result.put("count", objects.size());
        result.put("allowedCount", allowedCount);
        return result;
    }

    /** {@code POST objects/{id}/bulk} {@code {action, options}} → {@code {changed, failed: [{id, name, error}]}} */
    static WebEdit.Reply bulkApply(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonNode json = WebEdit.body(body);
        JsonObject start = WebObjects.require(ctx.env, id);
        Bulk bulk = bulk(ctx, json);
        int changed = 0;
        List<Map<String, Object>> failed = new ArrayList<>();
        for (JsonObject object : affected(ctx, start, bulk)) {
            if (!WebObjects.canWriteSettings(ctx.env, object, null)) {
                failed.add(failure(ctx, object, REASON_NO_RIGHT));
                continue;
            }
            try {
                bulk.apply(ctx, object);
                changed++;
            } catch (Exception e) {
                failed.add(failure(ctx, object, e.getMessage() != null ? e.getMessage() : e.toString()));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("changed", changed);
        result.put("failed", failed);
        return WebEdit.Reply.ok(result);
    }
}
