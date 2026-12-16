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
import org.jevis.commons.calculation.CalcInputType;
import org.jevis.commons.regression.MultipleRegression;
import org.jevis.commons.regression.RegressionModel;
import org.jevis.commons.regression.RegressionModels;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;

import java.util.*;

/**
 * Regression model rows (item 04 A, docs/WEB-API.md "Regression model rows"): a fit saved as two calculations
 * ("Erwartungswert" and "Abweichung") with frozen coefficients, built like the CO₂ rows ({@link ResourceWebCo2#create}).
 */
final class WebRegressionModels {

    static final String LOG_CREATE = "regression-create";
    static final String LOG_REFIT = "regression-refit";
    static final String ATTRIBUTE_INPUT_AGGREGATION = "Aggregation Period";
    static final int MAX_NAME = 100;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private WebRegressionModels() {
    }

    /** aggregated values of a row: timestamp (ms) → value, as the analysis shows them */
    interface Series {
        SortedMap<Long, Double> load(long rowId, String aggregation, DateTime from, DateTime to) throws Exception;

        /** where the data of the row ends: newest raw timestamp plus the row's period; null if unknown */
        default DateTime dataEnd(long rowId) throws Exception {
            return null;
        }
    }

    /** the body of preview and create */
    static final class Request {
        String name;
        long target;
        List<Long> drivers = new ArrayList<>();
        String aggregation;
        RegressionModel.ModelPeriod period;
    }

    /** a fit over the resolved period */
    static final class Fit {
        RegressionModel model;
        MultipleRegression regression;
        LocalDate[] period;
        String problem;
    }

    // ---------------------------------------------------------------- input

    static Request parse(String body, boolean withName) throws WebEdit.Stop {
        JsonNode root;
        try {
            root = MAPPER.readTree(body == null || body.trim().isEmpty() ? "{}" : body);
        } catch (Exception e) {
            throw WebEdit.Stop.badRequest("Invalid JSON");
        }
        List<String> problems = new ArrayList<>();
        Request r = new Request();
        if (withName) {
            r.name = root.path("name").asText("").trim();
            if (r.name.isEmpty()) problems.add("Missing name");
            else if (r.name.length() > MAX_NAME) problems.add("Name longer than " + MAX_NAME + " characters");
            else if (r.name.chars().anyMatch(Character::isISOControl)) problems.add("Name with control characters");
        }
        if (!root.path("target").canConvertToLong()) problems.add("Missing target");
        else r.target = root.path("target").asLong();
        for (JsonNode d : root.path("drivers")) {
            if (d.canConvertToLong()) r.drivers.add(d.asLong());
        }
        if (r.drivers.isEmpty()) problems.add("At least one driver");
        if (r.drivers.size() > RegressionModels.MAX_DRIVERS) problems.add("At most " + RegressionModels.MAX_DRIVERS + " drivers");
        if (new HashSet<>(r.drivers).size() != r.drivers.size() || r.drivers.contains(r.target)) problems.add("Each row only once");
        r.aggregation = root.path("aggregation").asText("");
        if (!RegressionModels.AGGREGATIONS.contains(r.aggregation)) problems.add("aggregation must be one of " + RegressionModels.AGGREGATIONS);
        try {
            r.period = MAPPER.treeToValue(root.path("period"), RegressionModel.ModelPeriod.class);
        } catch (Exception e) {
            r.period = null;
        }
        if (r.period == null) problems.add("Missing period");
        else if (RegressionModel.MODE_RELATIVE.equals(r.period.mode)) {
            int months = r.period.months != null ? r.period.months : 0, weeks = r.period.weeks != null ? r.period.weeks : 0, days = r.period.days != null ? r.period.days : 0;
            if (months < 0 || weeks < 0 || days < 0 || months + weeks + days == 0 || months > 120 || weeks > 520 || days > 3660) problems.add("Invalid relative period");
            r.period.from = null;
            r.period.to = null;
        } else if (RegressionModel.MODE_FIXED.equals(r.period.mode)) {
            try {
                if (!LocalDate.parse(r.period.from).isBefore(LocalDate.parse(r.period.to))) problems.add("period: from must be before to");
            } catch (Exception e) {
                problems.add("Invalid period dates (yyyy-MM-dd)");
            }
            r.period.months = r.period.weeks = r.period.days = null;
        } else problems.add("period.mode must be FIXED or RELATIVE");
        if (!problems.isEmpty()) throw new WebEdit.Stop(WebCo2.reply(400, problems));
        return r;
    }

    // ---------------------------------------------------------------- fitting

    static Fit fit(Series series, RegressionModel model, DateTimeZone zone, DateTime now) throws Exception {
        Fit result = new Fit();
        result.model = model;
        RegressionModel.ModelPeriod p = model.period;
        DateTime from, to;
        if (RegressionModel.MODE_RELATIVE.equals(p.mode)) {
            from = now.withZone(zone).minusMonths(p.months != null ? p.months : 0).minusWeeks(p.weeks != null ? p.weeks : 0)
                    .minusDays(p.days != null ? p.days : 0).minusMonths(2).withTimeAtStartOfDay();
            /* load from the start of an aggregation step: the loader builds its weeks and months from the start it is
               given, so a start in the middle of a month gave months from the 16th to the 15th (2026-12-16) */
            from = RegressionModels.stepStart(from.toLocalDate(), model.aggregation).toDateTimeAtStartOfDay(zone);
            to = now;
        } else {
            from = LocalDate.parse(p.from).toDateTimeAtStartOfDay(zone);
            to = LocalDate.parse(p.to).toDateTimeAtStartOfDay(zone);
        }
        SortedMap<Long, Double> target = series.load(model.target, model.aggregation, from, to);
        List<SortedMap<Long, Double>> drivers = new ArrayList<>();
        for (RegressionModel.Driver d : model.drivers) drivers.add(series.load(d.id, model.aggregation, from, to));
        DateTime dataEnd = series.dataEnd(model.target);
        for (RegressionModel.Driver d : model.drivers) {
            DateTime end = series.dataEnd(d.id);
            if (end != null && (dataEnd == null || end.isBefore(dataEnd))) dataEnd = end;
        }
        LocalDate latest = RegressionModels.latestComplete(target, drivers, model.aggregation, zone, now, dataEnd);
        LocalDate[] period = RegressionModels.resolve(p, model.aggregation, latest);
        if (period == null) {
            result.problem = "TOO_FEW_POINTS";
            return result;
        }
        result.period = period;
        result.regression = RegressionModels.fit(model, target, drivers, period[0], period[1], zone);
        if (target.isEmpty()) result.problem = "NO_TARGET";
        else if (result.regression.getProblem() != null) result.problem = result.regression.getProblem().name();
        return result;
    }

    static Map<String, Object> fitJson(Fit fit) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("ok", fit.problem == null);
        if (fit.problem != null) json.put("problem", fit.problem);
        if (fit.period != null) json.put("period", period(fit.period));
        if (fit.problem == null) {
            RegressionModel m = fit.model;
            MultipleRegression r = fit.regression;
            json.put("coefficients", m.coefficients);
            json.put("standardErrors", m.standardErrors);
            json.put("t", r.getT());
            json.put("p", m.p);
            json.put("n", m.n);
            json.put("rSquared", m.rSquared);
            json.put("adjustedRSquared", m.adjustedRSquared);
            json.put("rmse", m.rmse);
            json.put("cvRmse", m.cvRmse);
            json.put("expression", RegressionModels.expectedExpression(m.coefficients, RegressionModels.identifiers(m)));
        }
        return json;
    }

    private static Map<String, String> period(LocalDate[] period) {
        Map<String, String> json = new LinkedHashMap<>();
        json.put("from", period[0].toString());
        json.put("to", period[1].toString());
        return json;
    }

    /** the model of a request (no outputs yet) */
    static RegressionModel model(Request r, DateTimeZone zone) {
        RegressionModel model = new RegressionModel();
        model.name = r.name;
        model.target = r.target;
        for (int i = 0; i < r.drivers.size(); i++) model.drivers.add(new RegressionModel.Driver(r.drivers.get(i), RegressionModels.driverIdentifier(i)));
        model.aggregation = r.aggregation;
        model.zone = zone.getID();
        model.period = r.period;
        return model;
    }

    // ---------------------------------------------------------------- rows

    /** the readable rows of the request (target and drivers), else 404; a data row is replaced by its clean data */
    static void requireRows(WebObjects.Env env, Request r) throws WebEdit.Stop {
        r.target = cleanRow(env, r.target);
        for (int i = 0; i < r.drivers.size(); i++) r.drivers.set(i, cleanRow(env, r.drivers.get(i)));
        if (new HashSet<>(r.drivers).size() != r.drivers.size() || r.drivers.contains(r.target))
            throw new WebEdit.Stop(WebCo2.reply(400, Collections.singletonList("Each row only once")));
    }

    /** the clean data of a readable data row (or the row itself), else 404 */
    static long cleanRow(WebObjects.Env env, long id) throws WebEdit.Stop {
        JsonObject o = WebObjects.readable(env, id);
        if (o == null || !(WebObjects.CLASS_DATA.equals(o.getJevisClass()) || WebObjects.CLASS_CLEAN_DATA.equals(o.getJevisClass())))
            throw WebEdit.Stop.notFound("Row " + id + " is no readable data row");
        if (WebObjects.CLASS_DATA.equals(o.getJevisClass())) {
            for (JsonObject child : WebObjects.readableChildren(env, id)) {
                if (WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) return child.getId();
            }
        }
        return id;
    }

    static Map<String, Object> preview(WebObjects.Ctx ctx, Series series, String body, DateTime now) throws Exception {
        Request r = parse(body, false);
        requireRows(ctx.env, r);
        return fitJson(fit(series, model(r, zone(ctx, r.target)), zone(ctx, r.target), now));
    }

    /** the nearest organisation or building at or above the object, null if none */
    static JsonObject site(WebObjects.Env env, long id) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            JsonObject object = env.object(current);
            if (object == null) return null;
            if (org.jevis.commons.co2.EmissionFactors.SITE_CLASSES.contains(object.getJevisClass())) return object;
            current = env.parent(current);
        }
        return null;
    }

    static DateTimeZone zone(WebObjects.Ctx ctx, long rowId) {
        JsonObject site = site(ctx.env, rowId);
        return site != null ? WebCo2.zone(ctx, site) : ctx.zone;
    }

    static String[] suffixes(String lang) {
        return "de".equals(lang) ? new String[]{" – Erwartungswert", " – Abweichung"} : new String[]{" – Expected", " – Deviation"};
    }

    static String period(String aggregation) {
        switch (aggregation) {
            case "WEEKLY":
                return "P1W";
            case "MONTHLY":
                return "P1M";
            default:
                return "P1D";
        }
    }

    /** the "Value is a Quantity" setting of the row's clean data (true if not found) */
    static boolean quantity(WebObjects.Env env, long rowId) throws Exception {
        JsonObject row = env.object(rowId);
        Long clean = null;
        if (row != null && WebObjects.CLASS_CLEAN_DATA.equals(row.getJevisClass())) clean = rowId;
        else for (JsonObject child : WebObjects.readableChildren(env, rowId)) {
            if (WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) clean = child.getId();
        }
        if (clean == null) return true;
        List<JsonSample> latest = env.latestSamples(clean, WebCo2.ATTRIBUTE_QUANTITY, 1);
        return latest.isEmpty() || !"false".equalsIgnoreCase(String.valueOf(latest.get(0).getValue()).trim()) && !"0".equals(String.valueOf(latest.get(0).getValue()).trim());
    }

    static WebEdit.Reply create(WebObjects.Ctx ctx, Series series, String body, DateTime now) throws Exception {
        Request r = parse(body, true);
        WebObjects.Env env = ctx.env;
        requireRows(env, r);
        JsonObject site = site(env, r.target);
        if (site == null) throw WebEdit.Stop.notFound("The target row lies in no site");
        if (!ResourceWebCo2.canEnsure(ctx, site, ResourceWebCo2.dataDirs().subList(0, 1), WebObjects.CLASS_DATA)
                || !ResourceWebCo2.canEnsure(ctx, site, ResourceWebCo2.calcDirs().subList(0, 1), WebObjects.CLASS_CALCULATION)) {
            return WebEdit.Reply.forbidden("No right to create rows and calculations in the site");
        }
        DateTimeZone zone = zone(ctx, r.target);
        RegressionModel model = model(r, zone);
        Fit fit = fit(series, model, zone, now);
        if (fit.problem != null) return WebCo2.reply(400, Collections.singletonList("The model cannot be fitted: " + fit.problem));

        JsonObject calcDir = ResourceWebCo2.findDir(env, site.getId(), ResourceWebCo2.calcDirs().get(0));
        String[] suffix = suffixes(ctx.lang);
        if (calcDir != null) {
            for (JsonObject c : WebObjects.readableChildren(env, calcDir.getId())) {
                if (WebObjects.CLASS_CALCULATION.equals(c.getJevisClass()) && (r.name + suffix[0]).equalsIgnoreCase(String.valueOf(c.getName()).trim()))
                    return WebCo2.reply(400, Collections.singletonList("A model named \"" + r.name + "\" exists already"));
            }
        }
        JsonObject dataDir = ResourceWebCo2.ensureDirs(ctx, site, ResourceWebCo2.dataDirs().subList(0, 1), LOG_CREATE);
        if (calcDir == null) calcDir = ResourceWebCo2.ensureDirs(ctx, site, ResourceWebCo2.calcDirs().subList(0, 1), LOG_CREATE);

        String unit = WebCo2.unit(env, r.target);
        boolean quantity = quantity(env, r.target);
        List<JsonObject> created = new ArrayList<>();
        try {
            JsonObject expectedRow = dataRow(ctx, dataDir, r.name + suffix[0], model.aggregation, unit, quantity, now, created);
            JsonObject deviationRow = dataRow(ctx, dataDir, r.name + suffix[1], model.aggregation, unit, quantity, now, created);
            List<String> ids = RegressionModels.identifiers(model);
            JsonObject expectedCalc = calculation(ctx, calcDir, r.name + suffix[0], RegressionModels.expectedExpression(model.coefficients, ids),
                    model, false, expectedRow, now, created);
            JsonObject deviationCalc = calculation(ctx, calcDir, r.name + suffix[1], RegressionModels.deviationExpression(model.coefficients, ids),
                    model, true, deviationRow, now, created);
            model.deviation = deviationCalc.getId();
            model.outputs.put("expected", expectedRow.getId());
            model.outputs.put("deviation", deviationRow.getId());
            model.fittedAt = now.withZone(zone).withMillisOfSecond(0).toString();
            model.fittedBy = userName(env);
            WebCo2.write(ctx, expectedCalc, RegressionModel.ATTRIBUTE, now, MAPPER.writeValueAsString(model), LOG_CREATE);
            Map<String, Object> pointer = new LinkedHashMap<>();
            pointer.put("role", RegressionModel.ROLE_DEVIATION);
            pointer.put("model", expectedCalc.getId());
            WebCo2.write(ctx, deviationCalc, RegressionModel.ATTRIBUTE, now, MAPPER.writeValueAsString(pointer), LOG_CREATE);
            WebCo2.write(ctx, expectedCalc, WebCo2.ATTRIBUTE_ENABLED, now, "true", LOG_CREATE);
            WebCo2.write(ctx, deviationCalc, WebCo2.ATTRIBUTE_ENABLED, now, "true", LOG_CREATE);
            return WebEdit.Reply.created(modelJson(ctx, series, expectedCalc, model, now, false));
        } catch (Exception e) {
            for (int i = created.size() - 1; i >= 0; i--) {
                JsonObject object = created.get(i);
                try {
                    env.deleteForever(object);
                    env.log(SQLDataSource.LOG_EVENT.DELETE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), LOG_CREATE + "-rollback"));
                } catch (Exception rollback) {
                    e.addSuppressed(rollback);
                }
            }
            throw e;
        }
    }

    private static JsonObject dataRow(WebObjects.Ctx ctx, JsonObject dir, String name, String aggregation, String unit, boolean quantity,
                                      DateTime now, List<JsonObject> created) throws Exception {
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, name);
        JsonObject data = ctx.env.create(dir.getId(), WebObjects.CLASS_DATA, name, names);
        created.add(data);
        WebCo2.logCreate(ctx.env, data, LOG_CREATE);
        String period = period(aggregation);
        WebObjects.applyDefaults(ctx, data, true, period);
        JsonObject clean = null;
        for (JsonObject child : WebObjects.readableChildren(ctx.env, data.getId())) {
            if (WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) clean = child;
        }
        if (clean == null) throw new IllegalStateException("No right to create the clean data row");
        if (unit != null) {
            WebObjects.rates(ctx, data, period, WebCo2.unitOf(unit));
            WebObjects.rates(ctx, clean, period, WebCo2.unitOf(unit));
        }
        DateTime settingsStart = new DateTime(1990, 1, 1, 0, 0, ctx.zone);
        WebCo2.write(ctx, clean, WebCo2.ATTRIBUTE_QUANTITY, settingsStart, String.valueOf(quantity), LOG_CREATE);
        WebCo2.write(ctx, clean, WebCo2.ATTRIBUTE_ENABLED, settingsStart, "true", LOG_CREATE);
        WebCo2.write(ctx, clean, "Conversion to Differential", settingsStart, "false", LOG_CREATE);
        WebCo2.write(ctx, clean, "Period Alignment", settingsStart, "true", LOG_CREATE);
        return data;
    }

    private static JsonObject calculation(WebObjects.Ctx ctx, JsonObject dir, String name, String expression, RegressionModel model,
                                          boolean withTarget, JsonObject outputRow, DateTime now, List<JsonObject> created) throws Exception {
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, name);
        JsonObject calc = ctx.env.create(dir.getId(), WebObjects.CLASS_CALCULATION, name, names);
        created.add(calc);
        WebCo2.logCreate(ctx.env, calc, LOG_CREATE);
        WebObjects.applyDefaults(ctx, calc, false);
        WebCo2.write(ctx, calc, WebObjects.ATTRIBUTE_EXPRESSION, now, expression, LOG_CREATE);
        if (withTarget) input(ctx, calc, RegressionModels.TARGET_IDENTIFIER, model.target, model.aggregation, now);
        for (RegressionModel.Driver d : model.drivers) input(ctx, calc, d.identifier, d.id, model.aggregation, now);
        JsonObject output = ctx.env.create(calc.getId(), WebCo2.CLASS_OUTPUT, WebDataSettings.variableName(ctx, outputRow), WebObjects.localNames(outputRow));
        WebCo2.logCreate(ctx.env, output, LOG_CREATE);
        WebCo2.write(ctx, output, WebCo2.ATTRIBUTE_OUTPUT, now, outputRow.getId() + ":" + WebObjects.ATTRIBUTE_VALUE, LOG_CREATE);
        return calc;
    }

    private static void input(WebObjects.Ctx ctx, JsonObject calc, String identifier, long target, String aggregation, DateTime now) throws Exception {
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, identifier);
        JsonObject input = ctx.env.create(calc.getId(), WebObjects.CLASS_INPUT, identifier, names);
        WebCo2.logCreate(ctx.env, input, LOG_CREATE);
        WebCo2.write(ctx, input, WebObjects.INPUT_IDENTIFIER, now, identifier, LOG_CREATE);
        WebCo2.write(ctx, input, WebObjects.INPUT_DATA, now, target + ":" + WebObjects.ATTRIBUTE_VALUE, LOG_CREATE);
        WebCo2.write(ctx, input, WebObjects.INPUT_TYPE, now, CalcInputType.PERIODIC.name(), LOG_CREATE);
        WebCo2.write(ctx, input, ATTRIBUTE_INPUT_AGGREGATION, now, aggregation, LOG_CREATE);
    }

    /** the login name of the current user (the user object's name) */
    static String userName(WebObjects.Env env) {
        JsonObject user = env.object(env.userId());
        return user != null ? user.getName() : String.valueOf(env.userId());
    }

    // ---------------------------------------------------------------- read, list, refit

    /** the stored model of a calculation, null if none */
    static RegressionModel stored(WebObjects.Env env, long calcId) throws Exception {
        List<JsonSample> latest = env.latestSamples(calcId, RegressionModel.ATTRIBUTE, 1);
        if (latest.isEmpty() || latest.get(0).getValue() == null) return null;
        try {
            return MAPPER.readValue(String.valueOf(latest.get(0).getValue()), RegressionModel.class);
        } catch (Exception e) {
            return null;
        }
    }

    /** the Erwartungswert calculation and its model; a DEVIATION pointer leads to its model */
    static Object[] require(WebObjects.Env env, long calcId) throws Exception {
        JsonObject calc = WebObjects.readable(env, calcId);
        if (calc == null || !WebObjects.CLASS_CALCULATION.equals(calc.getJevisClass())) throw WebEdit.Stop.notFound("No readable calculation " + calcId);
        RegressionModel model = stored(env, calcId);
        if (model != null && RegressionModel.ROLE_DEVIATION.equals(model.role) && model.model != null) return require(env, model.model);
        if (model == null || model.coefficients == null) throw WebEdit.Stop.notFound("Calculation " + calcId + " holds no regression model");
        return new Object[]{calc, model};
    }

    static Map<String, Object> modelJson(WebObjects.Ctx ctx, Series series, JsonObject calc, RegressionModel model, DateTime now, boolean check) throws Exception {
        Map<String, Object> json = MAPPER.convertValue(model, LinkedHashMap.class);
        json.put("calc", calc.getId());
        JsonObject deviation = model.deviation != null ? WebObjects.readable(ctx.env, model.deviation) : null;
        json.put("canWrite", ctx.env.canWrite(calc) && (deviation == null || ctx.env.canWrite(deviation)));
        json.put("version", model.fittedAt);
        Map<String, String> rows = new LinkedHashMap<>();
        for (Map.Entry<String, Long> out : model.outputs.entrySet()) {
            String role = "deviation".equals(out.getKey()) ? RegressionModel.ROLE_DEVIATION : RegressionModel.ROLE_EXPECTED;
            if (WebObjects.readable(ctx.env, out.getValue()) == null) continue;
            rows.put(String.valueOf(out.getValue()), role);
            for (JsonObject child : WebObjects.readableChildren(ctx.env, out.getValue())) {
                if (WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) rows.put(String.valueOf(child.getId()), role);
            }
        }
        json.put("outputRows", rows);
        List<Long> targetRows = new ArrayList<>(Collections.singletonList(model.target));
        Long parent = ctx.env.parent(model.target);
        JsonObject parentObject = parent != null ? WebObjects.readable(ctx.env, parent) : null;
        if (parentObject != null && WebObjects.CLASS_DATA.equals(parentObject.getJevisClass())) targetRows.add(parent);
        json.put("targetRows", targetRows);
        if (check) {
            RegressionModel probe = MAPPER.readValue(MAPPER.writeValueAsString(model), RegressionModel.class);
            /* the stored period for the change check, the moving one for "Neu berechnen" */
            RegressionModel fixed = MAPPER.readValue(MAPPER.writeValueAsString(model), RegressionModel.class);
            fixed.period.mode = RegressionModel.MODE_FIXED;
            Fit same = fit(series, fixed, DateTimeZone.forID(model.zone), now);
            json.put("changed", !Objects.equals(same.model.fingerprint, model.fingerprint));
            Fit next = fit(series, probe, DateTimeZone.forID(model.zone), now);
            if (next.period != null) json.put("current", period(next.period));
        }
        return json;
    }

    static Map<String, Object> read(WebObjects.Ctx ctx, Series series, long calcId, DateTime now) throws Exception {
        Object[] found = require(ctx.env, calcId);
        return modelJson(ctx, series, (JsonObject) found[0], (RegressionModel) found[1], now, true);
    }

    /**
     * The models of a site, or (rows given) of the sites of the rows, keeping only models whose target, drivers or
     * output rows are among the rows.
     */
    static Map<String, Object> list(WebObjects.Ctx ctx, Long siteId, List<Long> rowIds) throws Exception {
        Set<Long> sites = new LinkedHashSet<>();
        if (siteId != null) {
            if (WebObjects.readable(ctx.env, siteId) == null) throw WebEdit.Stop.notFound("No readable site " + siteId);
            sites.add(siteId);
        }
        Set<String> wanted = new HashSet<>();
        for (Long row : rowIds) {
            if (row == null || WebObjects.readable(ctx.env, row) == null) continue;
            wanted.add(String.valueOf(row));
            JsonObject site = site(ctx.env, row);
            if (site != null && ctx.env.canRead(site)) sites.add(site.getId());
        }
        if (siteId == null && rowIds.isEmpty()) throw WebEdit.Stop.badRequest("site or row required");
        List<Map<String, Object>> models = new ArrayList<>();
        Set<Long> calcs = new HashSet<>();
        for (long s : sites) collect(ctx, s, models, calcs);
        if (!rowIds.isEmpty()) models.removeIf(m -> !involves(m, wanted));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("models", models);
        return json;
    }

    @SuppressWarnings("unchecked")
    private static boolean involves(Map<String, Object> model, Set<String> rows) {
        if (rows.contains(String.valueOf(model.get("target")))) return true;
        Object outputs = model.get("outputRows");
        if (outputs instanceof Map) for (Object key : ((Map<String, Object>) outputs).keySet()) if (rows.contains(String.valueOf(key))) return true;
        Object drivers = model.get("drivers");
        if (drivers instanceof List) for (Object d : (List<Object>) drivers) {
            if (d instanceof Map && rows.contains(String.valueOf(((Map<String, Object>) d).get("id")))) return true;
        }
        return false;
    }

    private static void collect(WebObjects.Ctx ctx, long siteId, List<Map<String, Object>> models, Set<Long> calcs) throws Exception {
        Deque<Long> queue = new ArrayDeque<>(Collections.singletonList(siteId));
        Set<Long> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            long id = queue.poll();
            if (!seen.add(id)) continue;
            for (JsonObject child : WebObjects.readableChildren(ctx.env, id)) {
                if (WebObjects.CLASS_CALCULATION.equals(child.getJevisClass())) {
                    RegressionModel model = stored(ctx.env, child.getId());
                    if (model != null && RegressionModel.ROLE_EXPECTED.equals(model.role) && model.coefficients != null && calcs.add(child.getId()))
                        models.add(modelJson(ctx, null, child, model, null, false));
                } else if (!WebObjects.CLASS_DATA.equals(child.getJevisClass()) && !WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) {
                    queue.add(child.getId());
                }
            }
        }
    }

    static WebEdit.Reply refit(WebObjects.Ctx ctx, Series series, long calcId, String body, DateTime now) throws Exception {
        Object[] found = require(ctx.env, calcId);
        JsonObject calc = (JsonObject) found[0];
        RegressionModel model = (RegressionModel) found[1];
        String version;
        try {
            version = MAPPER.readTree(body == null || body.trim().isEmpty() ? "{}" : body).path("version").asText(null);
        } catch (Exception e) {
            throw WebEdit.Stop.badRequest("Invalid JSON");
        }
        JsonObject deviation = model.deviation != null ? WebObjects.readable(ctx.env, model.deviation) : null;
        if (!ctx.env.canWrite(calc) || (deviation != null && !ctx.env.canWrite(deviation)))
            return WebEdit.Reply.forbidden("No write right on the model calculations");
        if (version == null || !version.equals(model.fittedAt)) return WebEdit.Reply.conflict(modelJson(ctx, series, calc, model, now, true));
        DateTimeZone zone = DateTimeZone.forID(model.zone);
        Fit fit = fit(series, model, zone, now);
        if (fit.problem != null) return WebCo2.reply(400, Collections.singletonList("The model cannot be fitted: " + fit.problem));
        List<String> ids = RegressionModels.identifiers(model);
        model.fittedAt = now.withZone(zone).withMillisOfSecond(0).toString();
        if (model.fittedAt.equals(version)) model.fittedAt = now.withZone(zone).plusSeconds(1).withMillisOfSecond(0).toString();
        model.fittedBy = userName(ctx.env);
        WebCo2.write(ctx, calc, WebObjects.ATTRIBUTE_EXPRESSION, now, RegressionModels.expectedExpression(model.coefficients, ids), LOG_REFIT);
        WebCo2.write(ctx, calc, RegressionModel.ATTRIBUTE, now, MAPPER.writeValueAsString(model), LOG_REFIT);
        if (deviation != null) WebCo2.write(ctx, deviation, WebObjects.ATTRIBUTE_EXPRESSION, now, RegressionModels.deviationExpression(model.coefficients, ids), LOG_REFIT);
        for (JsonObject c : deviation != null ? Arrays.asList(calc, deviation) : Collections.singletonList(calc)) {
            for (WebDataSettings.Row derived : WebDataSettings.plan(ctx, c).rows) {
                if (derived.allowed) WebDataSettings.resetRow(ctx, derived.object, null, LOG_REFIT);
            }
        }
        return WebEdit.Reply.ok(modelJson(ctx, series, calc, model, now, false));
    }
}
