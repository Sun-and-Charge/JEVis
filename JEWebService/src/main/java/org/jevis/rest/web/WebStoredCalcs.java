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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.commons.calculation.CalcInputType;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.util.*;

/**
 * Building blocks of the stored calculations of R19 (allocations and object groups), built like the CO₂ and regression
 * model rows: output data rows with clean data, calculations with inputs and output, definitions as JSON with a
 * version, rollback of created objects, the derived reset of the outputs.
 */
final class WebStoredCalcs {

    static final String ATTRIBUTE_DEFINITION = "Definition";
    static final String ATTRIBUTE_INPUT_AGGREGATION = "Aggregation Period";
    static final String CLASS_BASE_DATA = "Base Data";
    static final ObjectMapper MAPPER = new ObjectMapper();

    private WebStoredCalcs() {
    }

    /** a {@code {messages, code?}} answer (E2 errors with a machine readable code) */
    static WebEdit.Reply error(int status, String code, List<String> messages) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messages", messages);
        if (code != null) body.put("code", code);
        return new WebEdit.Reply(status, body);
    }

    static WebEdit.Stop stop(int status, String code, String... messages) {
        return new WebEdit.Stop(error(status, code, Arrays.asList(messages)));
    }

    /** the settings of an output row */
    static final class RowSpec {
        String name;
        String period;
        String unit;
        boolean quantity = true;
        String medium;
    }

    /**
     * A Data row with a Clean Data child: period, unit, quantity, enabled, no differential, Medium, Counts to Total =
     * false (the shares or sums would count twice).
     */
    static JsonObject dataRow(WebObjects.Ctx ctx, JsonObject dir, RowSpec spec, List<JsonObject> created, String action) throws Exception {
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, spec.name);
        JsonObject data = ctx.env.create(dir.getId(), WebObjects.CLASS_DATA, spec.name, names);
        created.add(data);
        WebCo2.logCreate(ctx.env, data, action);
        String period = spec.period != null ? spec.period : WebObjects.DEFAULT_PERIOD;
        WebObjects.applyDefaults(ctx, data, true, period);
        JsonObject clean = cleanOf(ctx.env, data.getId());
        if (clean == null) throw new IllegalStateException("No right to create the clean data row");
        if (spec.unit != null) {
            WebObjects.rates(ctx, data, period, WebCo2.unitOf(spec.unit));
            WebObjects.rates(ctx, clean, period, WebCo2.unitOf(spec.unit));
        }
        DateTime settingsStart = new DateTime(1990, 1, 1, 0, 0, ctx.zone);
        WebCo2.write(ctx, clean, WebCo2.ATTRIBUTE_QUANTITY, settingsStart, String.valueOf(spec.quantity), action);
        WebCo2.write(ctx, clean, WebCo2.ATTRIBUTE_ENABLED, settingsStart, "true", action);
        WebCo2.write(ctx, clean, WebCo2.ATTRIBUTE_DIFFERENTIAL, settingsStart, "false", action);
        WebCo2.write(ctx, clean, "Period Alignment", settingsStart, "true", action);
        WebCo2.write(ctx, data, WebCo2.ATTRIBUTE_COUNTS, settingsStart, "false", action);
        if (spec.medium != null) WebCo2.write(ctx, data, WebCo2.ATTRIBUTE_MEDIUM, settingsStart, spec.medium, action);
        return data;
    }

    /** the first readable Clean Data child, null if none */
    static JsonObject cleanOf(WebObjects.Env env, long dataId) {
        for (JsonObject child : WebObjects.readableChildren(env, dataId)) {
            if (WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) return child;
        }
        return null;
    }

    /** one input of a calculation */
    static final class InputSpec {
        final String identifier;
        final long target;
        final CalcInputType type;
        final String aggregation;

        InputSpec(String identifier, long target, CalcInputType type, String aggregation) {
            this.identifier = identifier;
            this.target = target;
            this.type = type;
            this.aggregation = aggregation;
        }
    }

    /** a calculation below the parent with its inputs and the output to the row's Value */
    static JsonObject calculation(WebObjects.Ctx ctx, JsonObject parent, String name, String expression, List<InputSpec> inputs,
                                  JsonObject outputRow, DateTime now, List<JsonObject> created, String action) throws Exception {
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, name);
        JsonObject calc = ctx.env.create(parent.getId(), WebObjects.CLASS_CALCULATION, name, names);
        created.add(calc);
        WebCo2.logCreate(ctx.env, calc, action);
        WebObjects.applyDefaults(ctx, calc, false);
        WebCo2.write(ctx, calc, WebObjects.ATTRIBUTE_EXPRESSION, now, expression, action);
        for (InputSpec input : inputs) input(ctx, calc, input, now, action);
        JsonObject output = ctx.env.create(calc.getId(), WebCo2.CLASS_OUTPUT, WebDataSettings.variableName(ctx, outputRow), WebObjects.localNames(outputRow));
        WebCo2.logCreate(ctx.env, output, action);
        WebCo2.write(ctx, output, WebCo2.ATTRIBUTE_OUTPUT, now, outputRow.getId() + ":" + WebObjects.ATTRIBUTE_VALUE, action);
        return calc;
    }

    static void input(WebObjects.Ctx ctx, JsonObject calc, InputSpec spec, DateTime now, String action) throws Exception {
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, spec.identifier);
        JsonObject input = ctx.env.create(calc.getId(), WebObjects.CLASS_INPUT, spec.identifier, names);
        WebCo2.logCreate(ctx.env, input, action);
        WebCo2.write(ctx, input, WebObjects.INPUT_IDENTIFIER, now, spec.identifier, action);
        WebCo2.write(ctx, input, WebObjects.INPUT_DATA, now, spec.target + ":" + WebObjects.ATTRIBUTE_VALUE, action);
        WebCo2.write(ctx, input, WebObjects.INPUT_TYPE, now, spec.type.name(), action);
        if (spec.aggregation != null) WebCo2.write(ctx, input, ATTRIBUTE_INPUT_AGGREGATION, now, spec.aggregation, action);
    }

    /** the inputs of a calculation as identifier → "target id|type|aggregation" (for the change check) */
    static Map<String, String> inputsOf(WebObjects.Env env, long calcId) throws Exception {
        Map<String, String> result = new TreeMap<>();
        for (JsonObject input : WebObjects.inputs(env, calcId)) {
            String identifier = WebObjects.latestValue(env, input.getId(), WebObjects.INPUT_IDENTIFIER);
            Long target = org.jevis.commons.co2.EmissionFactors.targetId(WebObjects.latestValue(env, input.getId(), WebObjects.INPUT_DATA));
            String type = WebObjects.latestValue(env, input.getId(), WebObjects.INPUT_TYPE);
            String aggregation = WebObjects.latestValue(env, input.getId(), ATTRIBUTE_INPUT_AGGREGATION);
            result.put(String.valueOf(identifier), target + "|" + type + "|" + (aggregation != null ? aggregation : ""));
        }
        return result;
    }

    static Map<String, String> inputsOf(List<InputSpec> specs) {
        Map<String, String> result = new TreeMap<>();
        for (InputSpec s : specs) result.put(s.identifier, s.target + "|" + s.type.name() + "|" + (s.aggregation != null ? s.aggregation : ""));
        return result;
    }

    /**
     * Rewrites expression and inputs of a calculation when they differ and resets its outputs (E10.3).
     *
     * @return whether the calculation was changed
     */
    static boolean rewrite(WebObjects.Ctx ctx, JsonObject calc, String expression, List<InputSpec> inputs, DateTime now, String action) throws Exception {
        String current = WebObjects.latestValue(ctx.env, calc.getId(), WebObjects.ATTRIBUTE_EXPRESSION);
        boolean sameInputs = inputsOf(ctx.env, calc.getId()).equals(inputsOf(inputs));
        if (expression.equals(current) && sameInputs) return false;
        if (!sameInputs) {
            for (JsonObject input : WebObjects.inputs(ctx.env, calc.getId())) {
                ctx.env.deleteForever(input);
                ctx.env.log(SQLDataSource.LOG_EVENT.DELETE_OBJECT, WebEdit.objectLog(input.getId(), input.getName(), action));
            }
            for (InputSpec input : inputs) input(ctx, calc, input, now, action);
        }
        if (!expression.equals(current)) WebCo2.write(ctx, calc, WebObjects.ATTRIBUTE_EXPRESSION, now, expression, action);
        resetOutputs(ctx, calc, action);
        return true;
    }

    /** the derived reset of the outputs of the calculation (all values, recalculated by JECalc) */
    static void resetOutputs(WebObjects.Ctx ctx, JsonObject calc, String action) throws Exception {
        for (WebDataSettings.Row derived : WebDataSettings.plan(ctx, calc).rows) {
            if (derived.allowed) WebDataSettings.resetRow(ctx, derived.object, null, action);
        }
    }

    /** deletes the created objects for good, newest first (all-or-nothing) */
    static void rollback(WebObjects.Env env, List<JsonObject> created, String action, Exception cause) {
        for (int i = created.size() - 1; i >= 0; i--) {
            JsonObject object = created.get(i);
            try {
                env.deleteForever(object);
                env.log(SQLDataSource.LOG_EVENT.DELETE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), action + "-rollback"));
            } catch (Exception rollback) {
                cause.addSuppressed(rollback);
            }
        }
    }

    /** renames the object (all languages get the new name in the request's language) */
    static void rename(WebObjects.Ctx ctx, JsonObject object, String name, String action) throws Exception {
        if (name.equals(object.getName()) && name.equals(WebObjects.localName(object, ctx.lang))) return;
        Map<String, String> names = WebObjects.localNames(object);
        names.put(ctx.lang, name);
        ctx.env.update(object, name, object.getisPublic(), names);
        ctx.env.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, WebEdit.objectLog(object.getId(), name, action));
    }

    /** readable objects of the class at or below the object, outside the recycle bin, by id */
    static List<JsonObject> below(WebObjects.Env env, long ancestor, String cls) {
        List<JsonObject> result = new ArrayList<>();
        for (JsonObject object : env.objects()) {
            if (!cls.equals(object.getJevisClass()) || WebObjects.deleted(object) || !env.canRead(object)) continue;
            if (WebObjects.atOrBelow(env, object.getId(), ancestor)) result.add(object);
        }
        result.sort(Comparator.comparingLong(JsonObject::getId));
        return result;
    }

    /** an object outside the recycle bin (readable or not), null if missing or deleted */
    static JsonObject live(WebObjects.Env env, Long id) {
        if (id == null) return null;
        JsonObject object = env.object(id);
        return object == null || WebObjects.deleted(object) ? null : object;
    }

    /** the latest "Definition" text, null if none */
    static String definition(WebObjects.Env env, long id) throws Exception {
        List<JsonSample> latest = env.latestSamples(id, ATTRIBUTE_DEFINITION, 1);
        return latest.isEmpty() ? null : latest.get(0).getValue();
    }

    /** a version stamp after the previous one (seconds; one second later if it would be equal) */
    static String nextVersion(DateTime now, DateTimeZone zone, String previous) {
        String version = now.withZone(zone).withMillisOfSecond(0).toString();
        if (version.equals(previous)) version = now.withZone(zone).plusSeconds(1).withMillisOfSecond(0).toString();
        return version;
    }

    /** the Value samples of a row as ms → value (numbers only) */
    static SortedMap<Long, Double> values(WebObjects.Env env, long rowId, DateTime from, DateTime until) throws Exception {
        SortedMap<Long, Double> result = new TreeMap<>();
        for (JsonSample sample : env.samples(rowId, WebObjects.ATTRIBUTE_VALUE, from, until, Long.MAX_VALUE)) {
            Double value = WebCo2.number(sample.getValue());
            if (value != null) result.put(org.jevis.commons.ws.json.JsonFactory.sampleDTF.parseDateTime(sample.getTs()).getMillis(), value);
        }
        return result;
    }
}
