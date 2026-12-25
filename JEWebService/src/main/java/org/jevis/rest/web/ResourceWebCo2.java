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
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.calculation.CalcInputType;
import org.jevis.commons.co2.EmissionFactors;
import org.jevis.commons.iso.ActionItem;
import org.jevis.commons.iso.Medium;
import org.jevis.commons.object.DataMedium;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.util.*;
import java.util.regex.Pattern;

/**
 * CO₂ factor table, CO₂ wizard and "Zählt zur Summe" for the web app (tender point R17, docs/CO2-TARGETS.md 2.2).
 * <p>
 * Reading needs the read right on the site; writing the create right below the site's directories for new objects and
 * the write right on existing objects (Sys Admin everything). Errors are {@code {"messages": [...]}} (E2), every
 * write goes to {@code user_log} with a {@code web:co2-…} action.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebCo2 {

    static final String LOG_FACTORS = "co2-factors";
    static final String LOG_SETUP = "co2-setup";
    static final String LOG_COUNTS = "co2-counts-to-total";
    static final String LOG_MEDIUM = "co2-medium";
    static final String CREATE = "CREATE", UPDATE = "UPDATE", SKIP = "SKIP";
    static final String REASON_NO_RIGHT = "NO_RIGHT", REASON_NOT_FOUND = "NOT_FOUND";

    /** directory names: German object name and the local names */
    static final String[] DIR_DATA = {"Daten", "Data"};
    static final String[] DIR_CALCULATIONS = {"Berechnungen", "Calculations"};
    static final String[] DIR_BASE_DATA = {"Stammdaten", "Base data"};
    static final String[] DIR_CO2 = {"CO₂", "CO₂", "CO2"};
    static final String[] DIR_FACTORS = {"CO₂-Faktoren", "CO₂ factors", "CO2-Faktoren", "Emission Factors"};

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern DATE_ONLY = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    // ---------------------------------------------------------------- endpoints

    @GET
    @Path("co2/sites")
    @Produces(MediaType.APPLICATION_JSON)
    public Response sites(@Context HttpHeaders headers, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "list the CO2 sites", (ctx, ds) -> WebEdit.Reply.ok(sites(ctx)));
    }

    @GET
    @Path("co2/sites/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response site(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "read the CO2 site " + id, (ctx, ds) -> WebEdit.Reply.ok(site(ctx, id)));
    }

    @PUT
    @Path("co2/sites/{id}/factors")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response factors(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "write the CO2 factors of " + id, (ctx, ds) -> putFactors(ctx, id, body));
    }

    @POST
    @Path("co2/sites/{id}/setup/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response setupPreview(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "preview the CO2 rows of " + id, (ctx, ds) -> WebEdit.Reply.ok(preview(ctx, id, body)));
    }

    @POST
    @Path("co2/sites/{id}/setup")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response setup(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "create the CO2 rows of " + id, (ctx, ds) -> setup(ctx, id, body));
    }

    @PUT
    @Path("rows/{id}/counts-to-total")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response countsToTotal(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "set counts to total of " + id, (ctx, ds) -> countsToTotal(ctx, id, body));
    }

    @PUT
    @Path("co2/sites/{id}/counts-to-total")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response countsToTotalBulk(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "set counts to total below " + id, (ctx, ds) -> countsToTotalBulk(ctx, id, body));
    }

    @PUT
    @Path("rows/{id}/medium")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response medium(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "set the medium of " + id, (ctx, ds) -> medium(ctx, id, body));
    }

    @PUT
    @Path("co2/sites/{id}/medium")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response mediumBulk(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "set the medium of rows below " + id, (ctx, ds) -> mediumBulk(ctx, id, body));
    }

    // ---------------------------------------------------------------- reading

    private static List<String> pathAndName(WebObjects.Ctx ctx, JsonObject object) {
        List<String> names = new ArrayList<>(WebDataSettings.pathNames(ctx, object.getId()));
        names.add(WebObjects.localName(object, ctx.lang));
        return names;
    }

    /** {@code GET co2/sites}: readable sites with the number of own factors and CO₂ rows */
    static List<Map<String, Object>> sites(WebObjects.Ctx ctx) throws Exception {
        WebCo2.Model model = new WebCo2.Model(ctx);
        List<JsonObject> sites = new ArrayList<>();
        for (JsonObject object : model.readable()) {
            if (EmissionFactors.SITE_CLASSES.contains(object.getJevisClass())) sites.add(object);
        }
        sites.sort(Comparator.comparing((JsonObject o) -> pathAndName(ctx, o), NaturalOrder::comparePaths).thenComparingLong(JsonObject::getId));
        Map<Long, WebCo2.Calc> calcs = model.calcs();
        List<Map<String, Object>> result = new ArrayList<>();
        for (JsonObject site : sites) {
            int co2Rows = 0;
            for (WebCo2.Calc calc : calcs.values()) {
                if (WebObjects.atOrBelow(ctx.env, calc.rowId, site.getId())) co2Rows++;
            }
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", site.getId());
            json.put("name", WebObjects.localName(site, ctx.lang));
            json.put("className", site.getJevisClass());
            json.put("path", WebDataSettings.pathNames(ctx, site.getId()));
            json.put("factors", model.siteFactors(site.getId()).size());
            json.put("co2Rows", co2Rows);
            result.add(json);
        }
        return result;
    }

    /** {@code GET co2/sites/{id}}: factor table, consumption rows and plan suggestions */
    static Map<String, Object> site(WebObjects.Ctx ctx, long id) throws Exception {
        WebObjects.Env env = ctx.env;
        JsonObject site = WebCo2.requireSite(env, id);
        WebCo2.Model model = new WebCo2.Model(ctx);
        EmissionFactors.SiteTable table = model.tables().get(site.getId());
        List<Map<String, Object>> factors = new ArrayList<>();
        for (EmissionFactors.Factor factor : model.siteFactors(site.getId())) {
            factors.add(factorJson(ctx, WebCo2.zone(ctx, site), factor, table != null && table.isConflict(factor)));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (WebCo2.Row row : model.rows(site.getId())) rows.add(rowJson(ctx, row));
        Map<String, Object> siteJson = new LinkedHashMap<>();
        siteJson.put("id", site.getId());
        siteJson.put("name", WebObjects.localName(site, ctx.lang));
        siteJson.put("className", site.getJevisClass());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("site", siteJson);
        result.put("factors", factors);
        result.put("rows", rows);
        result.put("planSuggestions", planSuggestions(ctx, model, site));
        result.put("canEditFactors", canEnsure(ctx, site, factorDirs(), WebCo2.CLASS_FACTOR));
        return result;
    }

    static Map<String, Object> factorJson(WebObjects.Ctx ctx, DateTimeZone zone, EmissionFactors.Factor factor, boolean conflict) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", factor.getId());
        json.put("name", factor.getName());
        json.put("medium", factor.getMedium() != null ? factor.getMedium().name() : null);
        json.put("source", factor.getSource());
        json.put("unit", factor.getUnit() != null && !factor.getUnit().isEmpty() ? factor.getUnit() : EmissionFactors.UNIT);
        List<Map<String, Object>> values = new ArrayList<>();
        for (Map.Entry<Long, Double> e : factor.getValues().entrySet()) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("validFrom", WebCo2.date(e.getKey(), zone));
            v.put("value", EmissionFactors.valueAt(factor, e.getKey()));
            values.add(v);
        }
        json.put("values", values);
        json.put("conflict", conflict);
        JsonObject object = ctx.env.object(factor.getId());
        json.put("canWrite", object != null && ctx.env.canWrite(object));
        return json;
    }

    static Map<String, Object> rowJson(WebObjects.Ctx ctx, WebCo2.Row row) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", row.clean.getId());
        json.put("dataId", row.data != null ? row.data.getId() : null);
        json.put("name", row.name);
        /* the folders above the row: its Data object's ancestors, so the row's own name is not repeated */
        List<String> path = WebDataSettings.pathNames(ctx, row.data != null ? row.data.getId() : row.clean.getId());
        json.put("path", path);
        json.put("medium", row.medium != null ? row.medium.name() : null);
        if (row.medium == null) {
            DataMedium suggested = suggestedMedium(row.name, path);
            json.put("suggestedMedium", suggested != null ? suggested.name() : null);
        }
        json.put("unit", row.unit);
        json.put("kwhFactor", row.kwhFactor);
        json.put("countsToTotal", row.counts);
        json.put("factorId", row.resolution.getFactor() != null ? row.resolution.getFactor().getId() : null);
        json.put("factorReason", row.resolution.getReason().name());
        json.put("co2RowId", row.co2RowId);
        json.put("co2CalcId", row.calc != null ? row.calc.calc.getId() : null);
        json.put("status", row.status);
        json.put("nested", row.nested);
        json.put("canWrite", ctx.env.canWrite(row.data != null ? row.data : row.clean));
        return json;
    }

    /** the medium by the row name, else by the nearest folder of its path that names one */
    static DataMedium suggestedMedium(String name, List<String> path) {
        DataMedium medium = EmissionFactors.rowMedium(name);
        for (int i = path.size() - 1; medium == null && i >= 0; i--) medium = EmissionFactors.rowMedium(path.get(i));
        return medium;
    }

    /** media of the site's action plans with their own factor whose data medium has no factor in the site table */
    static List<Map<String, Object>> planSuggestions(WebObjects.Ctx ctx, WebCo2.Model model, JsonObject site) throws Exception {
        EmissionFactors.SiteTable table = model.tables().get(site.getId());
        List<Map<String, Object>> result = new ArrayList<>();
        Set<DataMedium> seen = new HashSet<>();
        List<JsonObject> plans = model.readableOfClass(ActionItem.PLAN_CLASS_NAME);
        plans.sort(Comparator.comparing(JsonObject::getName, NaturalOrder.NAMES).thenComparingLong(JsonObject::getId));
        int year = DateTime.now(WebCo2.zone(ctx, site)).getYear();
        for (JsonObject plan : plans) {
            if (!Long.valueOf(site.getId()).equals(EmissionFactors.nearestSite(model.tree, plan.getId()))) continue;
            for (Medium medium : Medium.parseList(WebObjects.latestValue(ctx.env, plan.getId(), ActionItem.PLAN_ATTRIBUTE_MEDIUM))) {
                DataMedium dataMedium = EmissionFactors.planMedium(medium.getDataMedium(), medium.getName());
                Double co2 = medium.getCo2();
                if (dataMedium == null || co2 == null || (table != null && table.chosen(dataMedium) != null) || !seen.add(dataMedium)) continue;
                Map<String, Object> json = new LinkedHashMap<>();
                json.put("planId", plan.getId());
                json.put("planName", WebObjects.localName(plan, ctx.lang));
                json.put("mediumId", medium.getId());
                json.put("mediumName", medium.getName());
                json.put("dataMedium", dataMedium.name());
                json.put("co2", co2);
                json.put("value", co2 * 1000d);
                json.put("validFrom", year + "-01-01");
                result.add(json);
            }
        }
        return result;
    }

    // ---------------------------------------------------------------- directories

    /** one directory level: class and names (German object name first) */
    static final class Dir {
        final String cls;
        final String[] names;
        /** take any directory of the class when none has one of the names */
        final boolean anyName;

        Dir(String cls, String[] names, boolean anyName) {
            this.cls = cls;
            this.names = names;
            this.anyName = anyName;
        }
    }

    static List<Dir> factorDirs() {
        return Arrays.asList(new Dir(WebCo2.CLASS_BASE_DATA_DIRECTORY, DIR_BASE_DATA, true), new Dir(WebCo2.CLASS_BASE_DATA_DIRECTORY, DIR_FACTORS, false));
    }

    static List<Dir> dataDirs() {
        return Arrays.asList(new Dir(WebCo2.CLASS_DATA_DIRECTORY, DIR_DATA, true), new Dir(WebCo2.CLASS_DATA_DIRECTORY, DIR_CO2, false));
    }

    static List<Dir> calcDirs() {
        return Arrays.asList(new Dir(WebCo2.CLASS_CALCULATION_DIRECTORY, DIR_CALCULATIONS, true), new Dir(WebCo2.CLASS_CALCULATION_DIRECTORY, DIR_CO2, false));
    }

    /** the readable child directory of the level, null if none */
    static JsonObject findDir(WebObjects.Env env, long parent, Dir dir) {
        JsonObject any = null;
        for (JsonObject child : WebObjects.readableChildren(env, parent)) {
            if (!dir.cls.equals(child.getJevisClass())) continue;
            for (String name : dir.names) {
                if (name.equalsIgnoreCase(String.valueOf(child.getName()).trim())) return child;
            }
            if (any == null || child.getId() < any.getId()) any = child;
        }
        return dir.anyName ? any : null;
    }

    /** whether the user may create (missing directories and) an object of the class at the end of the levels */
    static boolean canEnsure(WebObjects.Ctx ctx, JsonObject site, List<Dir> dirs, String cls) {
        JsonObject current = site;
        for (Dir dir : dirs) {
            JsonObject existing = findDir(ctx.env, current.getId(), dir);
            /* a created directory gets the owners of its parent */
            if (existing == null) return ctx.env.canCreate(current, dir.cls);
            current = existing;
        }
        return ctx.env.canCreate(current, cls);
    }

    /** the directory at the end of the levels, created where missing */
    static JsonObject ensureDirs(WebObjects.Ctx ctx, JsonObject site, List<Dir> dirs, String action) throws Exception {
        JsonObject current = site;
        for (Dir dir : dirs) {
            JsonObject existing = findDir(ctx.env, current.getId(), dir);
            if (existing == null) {
                Map<String, String> names = new TreeMap<>();
                names.put("de", dir.names[0]);
                names.put("en", dir.names[1]);
                existing = ctx.env.create(current.getId(), dir.cls, dir.names[0], names);
                WebCo2.logCreate(ctx.env, existing, action);
            }
            current = existing;
        }
        return current;
    }

    // ---------------------------------------------------------------- factors

    private static JsonNode array(String body) throws WebEdit.Stop {
        if (body == null || body.trim().isEmpty()) throw WebCo2.stop(400, "Missing body");
        JsonNode node;
        try {
            node = MAPPER.readTree(body);
        } catch (Exception e) {
            throw WebCo2.stop(400, "Invalid JSON");
        }
        if (node == null || !node.isArray()) throw WebCo2.stop(400, "Body is not a JSON list");
        return node;
    }

    /** a value of a factor entry, checked */
    static final class ValueChange {
        final DateTime from;
        final DateTime until;
        final Double value;
        final boolean delete;

        ValueChange(DateTime from, DateTime until, Double value, boolean delete) {
            this.from = from;
            this.until = until;
            this.value = value;
            this.delete = delete;
        }
    }

    /** one factor entry of the body, checked */
    static final class FactorChange {
        JsonObject object;
        EmissionFactors.Factor factor;
        DataMedium medium;
        String name;
        String source;
        final List<ValueChange> values = new ArrayList<>();
    }

    /**
     * {@code PUT co2/sites/{id}/factors} {@code [{id?, medium, name?, source?, values: [{validFrom, value, delete?}]}]}:
     * creates or changes Emission Factor objects in {@code <site>/Stammdaten/CO₂-Faktoren}; values in g/kWh at the
     * start of the day of {@code validFrom}; values not sent stay. Answers {@code GET co2/sites/{id}}.
     */
    static WebEdit.Reply putFactors(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.Env env = ctx.env;
        WebObjects.requireInteractive(env);
        JsonObject site = WebCo2.requireSite(env, id);
        JsonNode list = array(body);
        WebCo2.Model model = new WebCo2.Model(ctx);
        /* "valid from" is a day of the site: its midnight in the site's time zone, not in the server's */
        DateTimeZone zone = WebCo2.zone(ctx, site);
        List<String> messages = new ArrayList<>();
        List<FactorChange> changes = new ArrayList<>();
        boolean creates = false;
        int index = 0;
        for (JsonNode entry : list) {
            index++;
            String where = "Factor " + index + ": ";
            if (entry == null || !entry.isObject()) {
                messages.add(where + "not an object");
                continue;
            }
            FactorChange change = new FactorChange();
            Long factorId = WebObjects.id(entry.get("id"));
            if (factorId != null) {
                JsonObject object = WebObjects.readable(env, factorId);
                if (object == null || !WebCo2.CLASS_FACTOR.equals(object.getJevisClass()) || !WebObjects.atOrBelow(env, factorId, site.getId())) {
                    messages.add(where + "unknown factor " + factorId);
                    continue;
                }
                change.object = object;
                change.factor = model.factor(factorId);
            } else {
                creates = true;
            }
            String mediumText = WebObjects.text(entry.get("medium"));
            change.medium = DataMedium.parse(mediumText);
            if (change.medium == null) messages.add(where + "medium missing or unknown");
            String name = WebObjects.text(entry.get("name"));
            change.name = name != null && !name.trim().isEmpty() ? name.trim() : null;
            if (change.name != null && change.name.length() > 255) messages.add(where + "name too long");
            JsonNode sourceNode = entry.get("source");
            change.source = sourceNode == null ? null : sourceNode.isNull() ? "" : WebObjects.text(sourceNode).trim();
            String unit = change.factor != null ? change.factor.getUnit() : EmissionFactors.UNIT;
            Double toGrams = EmissionFactors.gramsPerKwh(unit);
            JsonNode values = entry.get("values");
            if (values != null && !values.isNull() && !values.isArray()) messages.add(where + "values must be a list");
            if (values != null && values.isArray()) {
                for (JsonNode v : values) {
                    String validFrom = v != null ? WebObjects.text(v.get("validFrom")) : null;
                    if (validFrom == null || validFrom.trim().isEmpty()) {
                        messages.add(where + "validFrom missing");
                        continue;
                    }
                    DateTime from;
                    try {
                        from = new DateTime(validFrom.trim(), zone).withZone(zone);
                    } catch (IllegalArgumentException e) {
                        messages.add(where + "invalid validFrom " + validFrom);
                        continue;
                    }
                    boolean dateOnly = DATE_ONLY.matcher(validFrom.trim()).matches();
                    DateTime until = dateOnly ? from.plusDays(1).minusMillis(1) : from;
                    JsonNode deleteNode = v.get("delete");
                    boolean delete = deleteNode != null && deleteNode.asBoolean(false);
                    if (delete) {
                        change.values.add(new ValueChange(from, until, null, true));
                        continue;
                    }
                    JsonNode valueNode = v.get("value");
                    if (valueNode == null || !valueNode.isNumber() || !Double.isFinite(valueNode.asDouble())) {
                        messages.add(where + "value missing at " + validFrom);
                        continue;
                    }
                    if (valueNode.asDouble() < 0) messages.add(where + "value must be 0 or more at " + validFrom);
                    if (toGrams == null) {
                        messages.add(where + "the unit " + unit + " of the factor is not a mass per energy unit");
                        continue;
                    }
                    change.values.add(new ValueChange(from, until, valueNode.asDouble() / toGrams, false));
                }
            }
            changes.add(change);
        }
        if (!messages.isEmpty()) throw new WebEdit.Stop(WebCo2.reply(400, messages));
        for (FactorChange change : changes) {
            if (change.object != null && !env.canWrite(change.object)) throw WebCo2.stop(403, "No write right on " + change.object.getName());
        }
        if (creates && !canEnsure(ctx, site, factorDirs(), WebCo2.CLASS_FACTOR)) throw WebCo2.stop(403, "No right to create factors below this site");

        DateTime now = DateTime.now(ctx.zone);
        DateTime start = new DateTime(1990, 1, 1, 0, 0, ctx.zone);
        JsonObject dir = null;
        for (FactorChange change : changes) {
            JsonObject object = change.object;
            if (object == null) {
                if (dir == null) dir = ensureDirs(ctx, site, factorDirs(), LOG_FACTORS);
                String name = change.name != null ? change.name : "CO₂-Faktor " + WebCo2.mediumName(change.medium, ctx.lang);
                Map<String, String> names = new TreeMap<>();
                names.put(ctx.lang, name);
                object = env.create(dir.getId(), WebCo2.CLASS_FACTOR, name, names);
                WebCo2.logCreate(env, object, LOG_FACTORS);
                settings(ctx, object, WebCo2.unitOf(EmissionFactors.UNIT));
                WebCo2.write(ctx, object, WebCo2.ATTRIBUTE_QUANTITY, start, "false", LOG_FACTORS);
                WebCo2.write(ctx, object, WebCo2.ATTRIBUTE_DIFFERENTIAL, start, "false", LOG_FACTORS);
                WebCo2.write(ctx, object, WebCo2.ATTRIBUTE_MEDIUM, now, change.medium.name(), LOG_FACTORS);
                if (change.source != null && !change.source.isEmpty()) WebCo2.write(ctx, object, WebCo2.ATTRIBUTE_SOURCE, now, change.source, LOG_FACTORS);
            } else {
                if (change.name != null && !change.name.equals(object.getName())) {
                    Map<String, String> names = WebObjects.localNames(object);
                    names.put(ctx.lang, change.name);
                    env.update(object, change.name, object.getisPublic(), names);
                    env.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, WebEdit.objectLog(object.getId(), change.name, LOG_FACTORS));
                }
                if (change.factor == null || change.factor.getMedium() != change.medium) {
                    WebCo2.write(ctx, object, WebCo2.ATTRIBUTE_MEDIUM, now, change.medium.name(), LOG_FACTORS);
                }
                String oldSource = change.factor != null ? change.factor.getSource() : null;
                if (change.source != null && !change.source.equals(oldSource == null ? "" : oldSource)) {
                    WebCo2.write(ctx, object, WebCo2.ATTRIBUTE_SOURCE, now, change.source, LOG_FACTORS);
                }
            }
            for (ValueChange v : change.values) {
                if (v.delete) {
                    env.deleteSamples(object.getId(), WebObjects.ATTRIBUTE_VALUE, v.from, v.until);
                    env.log(SQLDataSource.LOG_EVENT.DELETE_SAMPLE, WebEdit.deleteLog(object.getId(), WebObjects.ATTRIBUTE_VALUE, v.from, v.until, LOG_FACTORS));
                } else {
                    WebCo2.write(ctx, object, WebObjects.ATTRIBUTE_VALUE, v.from, WebDataSettings.plain(v.value), LOG_FACTORS);
                }
            }
        }
        return WebEdit.Reply.ok(site(ctx, site.getId()));
    }

    /** unit and sample rates of "Value" of a new factor (sample rates as created) */
    private static void settings(WebObjects.Ctx ctx, JsonObject object, org.jevis.commons.ws.json.JsonUnit unit) throws Exception {
        if (unit == null) return;
        JsonAttribute current = WebObjects.attribute(ctx.env, object.getId(), WebObjects.ATTRIBUTE_VALUE);
        JsonAttribute settings = new JsonAttribute();
        settings.setType(WebObjects.ATTRIBUTE_VALUE);
        settings.setObjectID(object.getId());
        settings.setPrimitiveType(JEVisConstants.PrimitiveType.DOUBLE);
        settings.setInputSampleRate(current != null && current.getInputSampleRate() != null ? current.getInputSampleRate() : "");
        settings.setDisplaySampleRate(current != null && current.getDisplaySampleRate() != null ? current.getDisplaySampleRate() : "PT0S");
        settings.setInputUnit(unit);
        settings.setDisplayUnit(unit);
        ctx.env.setSettings(object.getId(), settings);
    }

    // ---------------------------------------------------------------- CO₂ wizard

    /** what the wizard does with one row */
    static final class Step {
        final long rowId;
        final WebCo2.Row row;
        final String action;
        final String reason;

        Step(long rowId, WebCo2.Row row, String action, String reason) {
            this.rowId = rowId;
            this.row = row;
            this.action = action;
            this.reason = reason;
        }
    }

    /** the rows of the body ({@code rowIds}, empty = all MISSING and CHANGED) with their action */
    static List<Step> plan(WebObjects.Ctx ctx, JsonObject site, WebCo2.Model model, String body) throws Exception {
        List<Long> ids = new ArrayList<>();
        if (body != null && !body.trim().isEmpty()) {
            JsonNode json;
            try {
                json = MAPPER.readTree(body);
            } catch (Exception e) {
                throw WebCo2.stop(400, "Invalid JSON");
            }
            JsonNode list = json != null && json.isObject() ? json.get("rowIds") : null;
            if (json == null || !json.isObject() || (list != null && !list.isNull() && !list.isArray())) {
                throw WebCo2.stop(400, "Body must be {\"rowIds\": [...]}");
            }
            if (list != null && list.isArray()) {
                for (JsonNode node : list) {
                    if (!node.canConvertToLong()) throw WebCo2.stop(400, "rowIds must be object ids");
                    ids.add(node.asLong());
                }
            }
        }
        List<WebCo2.Row> rows = model.rows(site.getId());
        boolean canCreate = canEnsure(ctx, site, dataDirs(), WebObjects.CLASS_DATA) && canEnsure(ctx, site, calcDirs(), WebObjects.CLASS_CALCULATION);
        List<Step> steps = new ArrayList<>();
        if (ids.isEmpty()) {
            for (WebCo2.Row row : rows) {
                if (WebCo2.MISSING.equals(row.status) || WebCo2.CHANGED.equals(row.status)) steps.add(step(ctx, row.clean.getId(), row, canCreate));
            }
        } else {
            for (Long id : new LinkedHashSet<>(ids)) {
                /* the row itself first; a Data id selects its first Clean Data row */
                WebCo2.Row found = null;
                for (WebCo2.Row row : rows) {
                    if (row.clean.getId() == id) {
                        found = row;
                        break;
                    }
                }
                for (int i = 0; found == null && i < rows.size(); i++) {
                    WebCo2.Row row = rows.get(i);
                    if (row.data != null && row.data.getId() == id) found = row;
                }
                steps.add(found == null ? new Step(id, null, SKIP, REASON_NOT_FOUND) : step(ctx, id, found, canCreate));
            }
        }
        return steps;
    }

    private static Step step(WebObjects.Ctx ctx, long id, WebCo2.Row row, boolean canCreate) {
        if (WebCo2.MISSING.equals(row.status)) return new Step(id, row, canCreate ? CREATE : SKIP, canCreate ? null : REASON_NO_RIGHT);
        if (WebCo2.CHANGED.equals(row.status)) {
            boolean allowed = ctx.env.canWrite(row.calc.calc) && ctx.env.canWrite(row.calc.factorInput);
            return new Step(id, row, allowed ? UPDATE : SKIP, allowed ? null : REASON_NO_RIGHT);
        }
        return new Step(id, row, SKIP, row.status);
    }

    static String co2Name(WebCo2.Row row) {
        return WebCo2.PREFIX + row.name;
    }

    /** {@code POST co2/sites/{id}/setup/preview}: {@code [{rowId, action, reason, calcName, outputName, expression}]} */
    static List<Map<String, Object>> preview(WebObjects.Ctx ctx, long id, String body) throws Exception {
        JsonObject site = WebCo2.requireSite(ctx.env, id);
        WebCo2.Model model = new WebCo2.Model(ctx);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Step step : plan(ctx, site, model, body)) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("rowId", step.rowId);
            json.put("name", step.row != null ? step.row.name : null);
            json.put("action", step.action);
            json.put("reason", step.reason);
            boolean named = step.row != null && step.row.kwhFactor != null;
            json.put("calcName", named ? co2Name(step.row) : null);
            json.put("outputName", named ? co2Name(step.row) : null);
            json.put("expression", named ? WebCo2.expression(step.row.kwhFactor) : null);
            json.put("factorId", step.row != null && step.row.resolution.getFactor() != null ? step.row.resolution.getFactor().getId() : null);
            result.add(json);
        }
        return result;
    }

    /**
     * {@code POST co2/sites/{id}/setup}: creates the CO₂ rows and calculations (docs/CO2-TARGETS.md 1.4) or updates
     * them → {@code {created, updated, skipped, failed: [{rowId, message}]}}.
     */
    static WebEdit.Reply setup(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonObject site = WebCo2.requireSite(ctx.env, id);
        WebCo2.Model model = new WebCo2.Model(ctx);
        List<Step> steps = plan(ctx, site, model, body);
        int created = 0, updated = 0, skipped = 0;
        List<Map<String, Object>> failed = new ArrayList<>();
        JsonObject dataDir = null, calcDir = null;
        for (Step step : steps) {
            try {
                if (CREATE.equals(step.action)) {
                    if (dataDir == null) dataDir = ensureDirs(ctx, site, dataDirs(), LOG_SETUP);
                    if (calcDir == null) calcDir = ensureDirs(ctx, site, calcDirs(), LOG_SETUP);
                    create(ctx, step.row, dataDir, calcDir);
                    created++;
                } else if (UPDATE.equals(step.action)) {
                    update(ctx, step.row);
                    updated++;
                } else {
                    skipped++;
                }
            } catch (Exception e) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("rowId", step.rowId);
                f.put("message", e.getMessage() != null ? e.getMessage() : e.toString());
                failed.add(f);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("created", created);
        result.put("updated", updated);
        result.put("skipped", skipped);
        result.put("failed", failed);
        return WebEdit.Reply.ok(result);
    }

    /** the Data row (with Clean Data) and the calculation of one consumption row; all or nothing */
    static void create(WebObjects.Ctx ctx, WebCo2.Row row, JsonObject dataDir, JsonObject calcDir) throws Exception {
        WebObjects.Env env = ctx.env;
        EmissionFactors.Factor factor = row.resolution.getFactor();
        String name = co2Name(row);
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, name);
        DateTime now = DateTime.now(ctx.zone);
        List<JsonObject> created = new ArrayList<>();
        try {
            /* the CO₂ data row: period of the consumption row, unit kg, a quantity, medium and "Counts to Total" of the row */
            JsonObject data = env.create(dataDir.getId(), WebObjects.CLASS_DATA, name, names);
            created.add(data);
            WebCo2.logCreate(env, data, LOG_SETUP);
            String period = WebCo2.period(env, row.clean.getId());
            WebObjects.applyDefaults(ctx, data, true, period);
            JsonObject clean = null;
            for (JsonObject child : WebObjects.readableChildren(env, data.getId())) {
                if (WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) clean = child;
            }
            if (clean == null) throw new IllegalStateException("No right to create the clean data row");
            org.jevis.commons.ws.json.JsonUnit kg = WebCo2.unitOf(WebCo2.CO2_UNIT);
            WebObjects.rates(ctx, data, period, kg);
            WebObjects.rates(ctx, clean, period, kg);
            DateTime settingsStart = new DateTime(1990, 1, 1, 0, 0, ctx.zone);
            WebCo2.write(ctx, clean, WebCo2.ATTRIBUTE_QUANTITY, settingsStart, "true", LOG_SETUP);
            /* processed by JEDataProcessor only when enabled; the CO₂ values are already consumption per period */
            WebCo2.write(ctx, clean, WebCo2.ATTRIBUTE_ENABLED, settingsStart, "true", LOG_SETUP);
            WebCo2.write(ctx, clean, "Conversion to Differential", settingsStart, "false", LOG_SETUP);
            WebCo2.write(ctx, clean, "Period Alignment", settingsStart, "true", LOG_SETUP);
            if (row.medium != null) WebCo2.write(ctx, data, WebCo2.ATTRIBUTE_MEDIUM, now, row.medium.name(), LOG_SETUP);
            WebCo2.write(ctx, data, WebCo2.ATTRIBUTE_COUNTS, now, String.valueOf(row.counts), LOG_SETUP);

            /* the calculation (as the Control Center's energy balance wizard) */
            JsonObject calc = env.create(calcDir.getId(), WebObjects.CLASS_CALCULATION, name, names);
            created.add(calc);
            WebCo2.logCreate(env, calc, LOG_SETUP);
            WebObjects.applyDefaults(ctx, calc, false);
            WebCo2.write(ctx, calc, WebObjects.ATTRIBUTE_EXPRESSION, now, WebCo2.expression(row.kwhFactor), LOG_SETUP);
            input(ctx, calc, WebCo2.INPUT_CONSUMPTION, row.clean.getId(), CalcInputType.PERIODIC, now);
            input(ctx, calc, WebCo2.INPUT_FACTOR, factor.getId(), CalcInputType.NON_PERIODIC, now);
            JsonObject output = env.create(calc.getId(), WebCo2.CLASS_OUTPUT, WebDataSettings.variableName(ctx, data), WebObjects.localNames(data));
            WebCo2.logCreate(env, output, LOG_SETUP);
            WebCo2.write(ctx, output, WebCo2.ATTRIBUTE_OUTPUT, now, data.getId() + ":" + WebObjects.ATTRIBUTE_VALUE, LOG_SETUP);
            WebCo2.write(ctx, calc, WebCo2.ATTRIBUTE_ENABLED, now, "true", LOG_SETUP);
        } catch (Exception e) {
            for (int i = created.size() - 1; i >= 0; i--) {
                JsonObject object = created.get(i);
                try {
                    env.deleteForever(object);
                    env.log(SQLDataSource.LOG_EVENT.DELETE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), LOG_SETUP + "-rollback"));
                } catch (Exception rollback) {
                    e.addSuppressed(rollback);
                }
            }
            throw e;
        }
    }

    private static void input(WebObjects.Ctx ctx, JsonObject calc, String identifier, long target, CalcInputType type, DateTime now) throws Exception {
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, identifier);
        JsonObject input = ctx.env.create(calc.getId(), WebObjects.CLASS_INPUT, identifier, names);
        WebCo2.logCreate(ctx.env, input, LOG_SETUP);
        WebCo2.write(ctx, input, WebObjects.INPUT_IDENTIFIER, now, identifier, LOG_SETUP);
        WebCo2.write(ctx, input, WebObjects.INPUT_DATA, now, target + ":" + WebObjects.ATTRIBUTE_VALUE, LOG_SETUP);
        WebCo2.write(ctx, input, WebObjects.INPUT_TYPE, now, type.name(), LOG_SETUP);
    }

    /** a changed factor or unit: new factor input and expression, names, then the output is reset ("Neu berechnen") */
    static void update(WebObjects.Ctx ctx, WebCo2.Row row) throws Exception {
        WebObjects.Env env = ctx.env;
        DateTime now = DateTime.now(ctx.zone);
        WebCo2.Calc calc = row.calc;
        long factorId = row.resolution.getFactor().getId();
        boolean reset = false;
        if (!Objects.equals(calc.factorId, factorId)) {
            WebCo2.write(ctx, calc.factorInput, WebObjects.INPUT_DATA, now, factorId + ":" + WebObjects.ATTRIBUTE_VALUE, LOG_SETUP);
            reset = true;
        }
        String expression = WebCo2.expression(row.kwhFactor);
        if (!expression.equals(calc.expression != null ? calc.expression.trim() : null)) {
            WebCo2.write(ctx, calc.calc, WebObjects.ATTRIBUTE_EXPRESSION, now, expression, LOG_SETUP);
            reset = true;
        }
        String name = co2Name(row);
        rename(ctx, calc.calc, name);
        JsonObject output = calc.outputRowId != null ? WebObjects.readable(env, calc.outputRowId) : null;
        if (output != null && env.canWrite(output)) rename(ctx, output, name);
        if (reset) {
            for (WebDataSettings.Row derived : WebDataSettings.plan(ctx, calc.calc).rows) {
                if (derived.allowed) WebDataSettings.resetRow(ctx, derived.object, null, LOG_SETUP);
            }
        }
    }

    private static void rename(WebObjects.Ctx ctx, JsonObject object, String name) throws Exception {
        if (name.equals(object.getName())) return;
        Map<String, String> names = WebObjects.localNames(object);
        names.put(ctx.lang, name);
        ctx.env.update(object, name, object.getisPublic(), names);
        ctx.env.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, WebEdit.objectLog(object.getId(), name, LOG_SETUP));
    }

    // ---------------------------------------------------------------- counts to total

    /** the Data object of a row (a Clean Data row: its parent data row) */
    static JsonObject dataObject(WebObjects.Ctx ctx, JsonObject row) {
        if (WebObjects.CLASS_CLEAN_DATA.equals(row.getJevisClass())) {
            Long parent = ctx.env.parent(row.getId());
            JsonObject data = parent != null ? WebObjects.readable(ctx.env, parent) : null;
            if (data != null && WebDataSettings.isDataRow(ctx, data.getJevisClass())) return data;
        }
        return row;
    }

    /** a readable data row (Data, Clean Data, …), else 404 */
    static JsonObject requireRow(WebObjects.Ctx ctx, long id) throws WebEdit.Stop {
        JsonObject row = WebCo2.require(ctx.env, id);
        if (!WebDataSettings.isDataRow(ctx, row.getJevisClass())) throw WebCo2.stop(404, "Not a data row");
        return row;
    }

    /**
     * Writes a value resolved like the medium: on the Data object of the row and, if the Clean Data row has an own
     * value that would hide it, on the Clean Data row too.
     *
     * @return the objects to write, after the rights check
     */
    static List<JsonObject> resolvedTargets(WebObjects.Ctx ctx, JsonObject row, String attribute) throws Exception {
        JsonObject data = dataObject(ctx, row);
        List<JsonObject> targets = new ArrayList<>();
        targets.add(data);
        if (data != row) {
            String own = WebObjects.latestValue(ctx.env, row.getId(), attribute);
            if (own != null && !own.trim().isEmpty()) targets.add(row);
        }
        for (JsonObject target : targets) {
            if (!ctx.env.canWrite(target)) throw WebCo2.stop(403, "No write right on " + target.getName());
        }
        return targets;
    }

    /** {@code PUT rows/{id}/counts-to-total} {@code {value}} → {@code {id, dataId, countsToTotal}} */
    static WebEdit.Reply countsToTotal(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonNode json;
        try {
            json = WebEdit.body(body);
        } catch (WebEdit.Stop stop) {
            throw WebCo2.stop(400, String.valueOf(stop.reply.body));
        }
        JsonNode value = json.get("value");
        if (value == null || !value.isBoolean()) throw WebCo2.stop(400, "value must be true or false");
        JsonObject row = requireRow(ctx, id);
        List<JsonObject> targets = resolvedTargets(ctx, row, WebCo2.ATTRIBUTE_COUNTS);
        DateTime now = DateTime.now(ctx.zone);
        for (JsonObject target : targets) WebCo2.write(ctx, target, WebCo2.ATTRIBUTE_COUNTS, now, String.valueOf(value.asBoolean()), LOG_COUNTS);
        /* R19: object groups follow the rows of their OBJECT members */
        WebGroups.syncAffected(ctx, LOG_COUNTS);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", row.getId());
        result.put("dataId", targets.get(0).getId());
        result.put("countsToTotal", value.asBoolean());
        return WebEdit.Reply.ok(result);
    }

    /** {@code PUT co2/sites/{id}/counts-to-total} {@code [{rowId, value}]} → {@code {changed}}; all checked first */
    static WebEdit.Reply countsToTotalBulk(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonObject site = WebCo2.requireSite(ctx.env, id);
        JsonNode list = array(body);
        List<String> messages = new ArrayList<>();
        List<Object[]> changes = new ArrayList<>();
        int index = 0;
        for (JsonNode entry : list) {
            index++;
            Long rowId = entry != null && entry.isObject() ? WebObjects.id(entry.get("rowId")) : null;
            JsonNode value = entry != null && entry.isObject() ? entry.get("value") : null;
            if (rowId == null || value == null || !value.isBoolean()) {
                messages.add("Entry " + index + ": rowId and value (true or false) required");
                continue;
            }
            JsonObject row = WebObjects.readable(ctx.env, rowId);
            if (row == null || !WebDataSettings.isDataRow(ctx, row.getJevisClass()) || !WebObjects.atOrBelow(ctx.env, rowId, site.getId())) {
                messages.add("Entry " + index + ": row " + rowId + " not found below the site");
                continue;
            }
            changes.add(new Object[]{row, value.asBoolean()});
        }
        if (!messages.isEmpty()) throw new WebEdit.Stop(WebCo2.reply(400, messages));
        List<List<JsonObject>> targets = new ArrayList<>();
        for (Object[] change : changes) targets.add(resolvedTargets(ctx, (JsonObject) change[0], WebCo2.ATTRIBUTE_COUNTS));
        DateTime now = DateTime.now(ctx.zone);
        int changed = 0;
        for (int i = 0; i < changes.size(); i++) {
            for (JsonObject target : targets.get(i)) {
                WebCo2.write(ctx, target, WebCo2.ATTRIBUTE_COUNTS, now, String.valueOf(changes.get(i)[1]), LOG_COUNTS);
            }
            changed++;
        }
        /* R19: object groups follow the rows of their OBJECT members */
        WebGroups.syncAffected(ctx, LOG_COUNTS);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("changed", changed);
        return WebEdit.Reply.ok(result);
    }

    /** @return the {@link DataMedium} of exactly its name, else null */
    private static DataMedium exactMedium(JsonNode value) {
        DataMedium medium = value != null && value.isTextual() ? DataMedium.parse(value.asText()) : null;
        return medium != null && value.asText().equals(medium.name()) ? medium : null;
    }

    /** {@code PUT rows/{id}/medium} {@code {medium}} → {@code {id, dataId, medium}} */
    static WebEdit.Reply medium(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonNode json;
        try {
            json = WebEdit.body(body);
        } catch (WebEdit.Stop stop) {
            throw WebCo2.stop(400, String.valueOf(stop.reply.body));
        }
        DataMedium medium = exactMedium(json.get("medium"));
        if (medium == null) throw WebCo2.stop(400, "medium must be one of " + Arrays.toString(DataMedium.values()));
        JsonObject row = requireRow(ctx, id);
        List<JsonObject> targets = resolvedTargets(ctx, row, WebCo2.ATTRIBUTE_MEDIUM);
        DateTime now = DateTime.now(ctx.zone);
        for (JsonObject target : targets) WebCo2.write(ctx, target, WebCo2.ATTRIBUTE_MEDIUM, now, medium.name(), LOG_MEDIUM);
        /* R19: object groups follow the rows of their OBJECT members */
        WebGroups.syncAffected(ctx, LOG_MEDIUM);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", row.getId());
        result.put("dataId", targets.get(0).getId());
        result.put("medium", medium.name());
        return WebEdit.Reply.ok(result);
    }

    /** {@code PUT co2/sites/{id}/medium} {@code [{rowId, medium}]} → {@code {changed}}; all checked first */
    static WebEdit.Reply mediumBulk(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonObject site = WebCo2.requireSite(ctx.env, id);
        JsonNode list = array(body);
        List<String> messages = new ArrayList<>();
        List<JsonObject> rows = new ArrayList<>();
        List<DataMedium> media = new ArrayList<>();
        int index = 0;
        for (JsonNode entry : list) {
            index++;
            Long rowId = entry != null && entry.isObject() ? WebObjects.id(entry.get("rowId")) : null;
            DataMedium medium = entry != null && entry.isObject() ? exactMedium(entry.get("medium")) : null;
            if (rowId == null || medium == null) {
                messages.add("Entry " + index + ": rowId and medium (one of " + Arrays.toString(DataMedium.values()) + ") required");
                continue;
            }
            JsonObject row = WebObjects.readable(ctx.env, rowId);
            if (row == null || !WebDataSettings.isDataRow(ctx, row.getJevisClass()) || !WebObjects.atOrBelow(ctx.env, rowId, site.getId())) {
                messages.add("Entry " + index + ": row " + rowId + " not found below the site");
                continue;
            }
            rows.add(row);
            media.add(medium);
        }
        if (!messages.isEmpty()) throw new WebEdit.Stop(WebCo2.reply(400, messages));
        List<List<JsonObject>> targets = new ArrayList<>();
        for (JsonObject row : rows) targets.add(resolvedTargets(ctx, row, WebCo2.ATTRIBUTE_MEDIUM));
        DateTime now = DateTime.now(ctx.zone);
        for (int i = 0; i < rows.size(); i++) {
            for (JsonObject target : targets.get(i)) WebCo2.write(ctx, target, WebCo2.ATTRIBUTE_MEDIUM, now, media.get(i).name(), LOG_MEDIUM);
        }
        /* R19: object groups follow the rows of their OBJECT members */
        WebGroups.syncAffected(ctx, LOG_MEDIUM);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("changed", rows.size());
        return WebEdit.Reply.ok(result);
    }
}
