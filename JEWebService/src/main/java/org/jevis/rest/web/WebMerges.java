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
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.dataprocessing.merge.SeriesMerge;
import org.jevis.commons.dataprocessing.merge.SeriesMergeDefinition;
import org.jevis.commons.dataprocessing.merge.SeriesMergeDefinition.SourceDef;
import org.jevis.commons.dataprocessing.merge.SeriesMergeRun;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.joda.time.Period;
import org.joda.time.format.DateTimeFormat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Merged series of a meter (R07, docs/CANONICAL-SERIES.md section 6): list, read, preview, create, change and delete
 * "Series Merge" objects with their output row, and the share of each source per month or year. The merge itself is
 * {@link SeriesMergeRun} (also used by JEDataProcessor); here the sources are read with the user's rights.
 */
final class WebMerges {

    private static final Logger logger = LogManager.getLogger(WebMerges.class);
    static final String CLASS_MERGE = SeriesMergeDefinition.CLASS_NAME;
    static final String CLASS_INVOICE = "Energy Invoice";
    static final String LOG_CREATE = "merge-create";
    static final String LOG_UPDATE = "merge-update";
    static final String LOG_DELETE = "merge-delete";
    static final String CODE_DEFINITION = "DEFINITION";
    static final String CODE_NAME_EXISTS = "NAME_EXISTS";
    static final String CODE_RANGE = "RANGE";
    /** longest preview per target period */
    static final Map<String, Period> PREVIEW_MAX = new LinkedHashMap<>();
    static final Map<String, Period> PREVIEW_DEFAULT = new LinkedHashMap<>();

    static {
        PREVIEW_MAX.put("PT15M", Period.days(31));
        PREVIEW_MAX.put("PT1H", Period.days(92));
        PREVIEW_MAX.put("P1D", Period.years(3));
        PREVIEW_MAX.put("P1M", Period.years(10));
        PREVIEW_DEFAULT.put("PT15M", Period.days(7));
        PREVIEW_DEFAULT.put("PT1H", Period.days(31));
        PREVIEW_DEFAULT.put("P1D", Period.days(92));
        PREVIEW_DEFAULT.put("P1M", Period.months(24));
    }

    private WebMerges() {
    }

    // ---------------------------------------------------------------- sources with the user's rights

    /** sources read through the web environment: rows and invoice folders must be readable */
    static final class Sources implements SeriesMergeRun.Env {
        final WebObjects.Env env;

        Sources(WebObjects.Env env) {
            this.env = env;
        }

        @Override
        public SeriesMergeRun.RowData row(long id, DateTime from, DateTime to) throws Exception {
            JsonObject row = WebObjects.readable(env, id);
            if (row == null || WebObjects.deleted(row)) return null;
            Period period = Period.parse(WebCo2.period(env, id));
            List<SeriesMergeRun.Sample> samples = new ArrayList<>();
            for (JsonSample s : env.samples(id, WebObjects.ATTRIBUTE_VALUE, from, to, Long.MAX_VALUE)) {
                Double v = WebCo2.number(s.getValue());
                if (v != null) samples.add(new SeriesMergeRun.Sample(JsonFactory.sampleDTF.parseDateTime(s.getTs()), v));
            }
            return new SeriesMergeRun.RowData(period, WebCo2.unit(env, id), samples);
        }

        @Override
        public List<SeriesMergeRun.Invoice> invoices(long directory, String meterPoint) throws Exception {
            List<SeriesMergeRun.Invoice> result = new ArrayList<>();
            if (WebObjects.readable(env, directory) == null) return result;
            List<JsonObject> found = new ArrayList<>();
            collect(directory, found, 0);
            String wanted = normalise(meterPoint);
            for (JsonObject inv : found) {
                try {
                    if (!wanted.equals(normalise(WebObjects.latestValue(env, inv.getId(), "Meter Point")))) continue;
                    String start = WebObjects.latestValue(env, inv.getId(), "Period Start");
                    String end = WebObjects.latestValue(env, inv.getId(), "Period End");
                    Double consumption = WebCo2.number(WebObjects.latestValue(env, inv.getId(), "Consumption"));
                    if (start == null || end == null || consumption == null) continue;
                    JsonAttribute a = WebObjects.attribute(env, inv.getId(), "Consumption");
                    String unit = null;
                    if (a != null && a.getDisplayUnit() != null) unit = a.getDisplayUnit().getLabel();
                    if ((unit == null || unit.isEmpty()) && a != null && a.getInputUnit() != null) unit = a.getInputUnit().getLabel();
                    result.add(new SeriesMergeRun.Invoice(LocalDate.parse(start.trim().substring(0, 10)),
                            LocalDate.parse(end.trim().substring(0, 10)), consumption, unit));
                } catch (Exception e) {
                    logger.debug("Skipping invoice {}", inv.getId(), e);
                }
            }
            return result;
        }

        private void collect(long parent, List<JsonObject> found, int depth) {
            if (depth > 6) return;
            for (JsonObject child : WebObjects.readableChildren(env, parent)) {
                if (WebObjects.deleted(child)) continue;
                if (CLASS_INVOICE.equals(child.getJevisClass())) found.add(child);
                else collect(child.getId(), found, depth + 1);
            }
        }
    }

    /** a stored boolean ("1"/"true") */
    static boolean bool(String value) {
        return value != null && ("1".equals(value.trim()) || "true".equalsIgnoreCase(value.trim()));
    }

    static String normalise(String meterPoint) {
        return meterPoint == null ? "" : meterPoint.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    // ---------------------------------------------------------------- definition checks

    static SeriesMergeDefinition definition(JsonNode node, boolean de) throws WebEdit.Stop {
        try {
            return SeriesMergeDefinition.of(node);
        } catch (SeriesMergeDefinition.Invalid e) {
            throw WebStoredCalcs.stop(400, CODE_DEFINITION, (de ? "Definition ungültig: " : "Invalid definition: ") + e.getMessage());
        }
    }

    /** every source row and invoice folder must be readable (else 404, nothing about it is told) */
    static void requireSources(WebObjects.Env env, SeriesMergeDefinition d) throws WebEdit.Stop {
        for (SourceDef s : d.sources) {
            Long id = s.isInvoice() ? s.directory : s.row;
            JsonObject o = id != null ? WebObjects.readable(env, id) : null;
            if (o == null || WebObjects.deleted(o)) throw WebEdit.Stop.notFound("Source " + s.key + " is not readable");
        }
    }

    // ---------------------------------------------------------------- preview

    /** the default preview end: now, or the end of the day of the newest source row value when all rows end earlier */
    static DateTime defaultEnd(WebObjects.Env env, SeriesMergeDefinition d, DateTime now) {
        DateTime newest = null;
        for (SourceDef s : d.sources) {
            if (s.isInvoice() || s.row == null) continue;
            try {
                List<JsonSample> latest = env.latestSamples(s.row, WebObjects.ATTRIBUTE_VALUE, 1);
                if (latest.isEmpty()) continue;
                DateTime ts = JsonFactory.sampleDTF.parseDateTime(latest.get(0).getTs());
                if (newest == null || ts.isAfter(newest)) newest = ts;
            } catch (Exception e) {
                /* unreadable: ignore */
            }
        }
        if (newest == null || !newest.isBefore(now)) return now;
        DateTime end = newest.withZone(now.getZone()).plusDays(1).withTimeAtStartOfDay();
        return end.isAfter(now) ? now : end;
    }

    /**
     * {@code POST merges/preview} {@code {definition, from?, to?, waitHours?, parent?}} → {@code {period, unit, from,
     * to, values: [{ts, value, note, provisional, mark}], gaps, provisional, total, shares: [{key, label, amount,
     * share}], warnings: [{code, key, text}]}}.
     */
    static Map<String, Object> preview(WebObjects.Ctx ctx, String body, DateTime now) throws Exception {
        boolean de = WebDataSettings.german(ctx.lang);
        JsonNode json = WebEdit.body(body);
        SeriesMergeDefinition d = definition(json.get("definition"), de);
        requireSources(ctx.env, d);
        DateTimeZone zone = zone(ctx, json, d);
        Period max = PREVIEW_MAX.get(d.period);
        DateTime to = json.hasNonNull("to") ? WebEdit.timestamp(json.get("to").asText(), zone, "to") : defaultEnd(ctx.env, d, now).withZone(zone);
        DateTime from = json.hasNonNull("from") ? WebEdit.timestamp(json.get("from").asText(), zone, "from")
                : to.minus(PREVIEW_DEFAULT.get(d.period)).withTimeAtStartOfDay();
        if (!from.isBefore(to)) throw WebStoredCalcs.stop(400, CODE_RANGE, de ? "„Von“ muss vor „Bis“ liegen" : "from must be before to");
        if (from.plus(max).isBefore(to)) {
            throw WebStoredCalcs.stop(400, CODE_RANGE, (de ? "Zeitraum zu lang für diese Zielperiode, höchstens " : "Range too long for this period, at most ") + max);
        }
        int wait = json.hasNonNull("waitHours") ? Math.max(0, json.get("waitHours").asInt()) : SeriesMergeDefinition.DEFAULT_WAIT_HOURS;
        SeriesMergeRun.Computation c = SeriesMergeRun.compute(d, new Sources(ctx.env), zone, from, to, now.getMillis(), wait * 3_600_000L);
        Map<String, String> labels = d.labels();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("period", d.period);
        result.put("unit", d.unit);
        result.put("from", WebEdit.iso(from.getMillis(), zone));
        result.put("to", WebEdit.iso(to.getMillis(), zone));
        List<Map<String, Object>> values = new ArrayList<>();
        Map<String, Double> amounts = new LinkedHashMap<>();
        for (String key : labels.keySet()) amounts.put(key, 0d);
        int gaps = 0, provisional = 0;
        double total = 0;
        for (int i = 0; i < c.periods.size(); i++) {
            SeriesMerge.Result r = c.periods.get(i);
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("ts", WebEdit.iso(c.periodStamps.get(i).getMillis(), zone));
            v.put("value", r.value);
            if (r.value == null) {
                gaps++;
            } else {
                String note = r.note();
                v.put("note", note);
                v.put("provisional", r.provisional);
                Map<String, Object> mark = ValueMarks.of(note).toJson(ctx.lang, labels);
                if (mark != null) v.put("mark", mark);
                total += r.value;
                for (Map.Entry<String, Double> a : r.amounts.entrySet()) amounts.merge(a.getKey(), a.getValue(), Double::sum);
                if (r.provisional) provisional++;
            }
            values.add(v);
        }
        result.put("values", values);
        result.put("gaps", gaps);
        result.put("provisional", provisional);
        result.put("total", total);
        result.put("shares", shares(amounts, labels));
        result.put("warnings", warnings(c.warnings, labels, de));
        return result;
    }

    static DateTimeZone zone(WebObjects.Ctx ctx, JsonNode json, SeriesMergeDefinition d) {
        Long anchor = json.hasNonNull("parent") ? json.get("parent").asLong() : null;
        if (anchor == null) {
            for (SourceDef s : d.sources) {
                anchor = s.isInvoice() ? s.directory : s.row;
                if (anchor != null) break;
            }
        }
        JsonObject o = anchor != null ? WebObjects.readable(ctx.env, anchor) : null;
        return WebCo2.zone(ctx, o);
    }

    static List<Map<String, Object>> shares(Map<String, Double> amounts, Map<String, String> labels) {
        double sum = 0;
        for (double a : amounts.values()) sum += a;
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, Double> a : amounts.entrySet()) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("key", a.getKey());
            s.put("label", labels.getOrDefault(a.getKey(), a.getKey()));
            s.put("amount", a.getValue());
            s.put("share", sum != 0 ? a.getValue() / sum : null);
            list.add(s);
        }
        return list;
    }

    /** readable warnings of a run ({@code code:key:...}) */
    static List<Map<String, Object>> warnings(List<String> raw, Map<String, String> labels, boolean de) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (String w : raw) {
            String[] p = w.split(":", -1);
            String code = p[0];
            String key = p.length > 1 ? p[1] : null;
            String label = key != null ? labels.getOrDefault(key, key) : "";
            String text;
            switch (code) {
                case "negativeRemainder":
                    text = de ? label + ": feinere Werte übersteigen den groben Wert, Rest auf 0 gesetzt" : label + ": finer values exceed the coarse value, remainder set to 0";
                    break;
                case "unit":
                    text = de ? label + ": Einheit „" + (p.length > 2 ? p[2] : "") + "“ lässt sich nicht in „" + (p.length > 3 ? p[3] : "") + "“ umrechnen, bitte Faktor angeben"
                            : label + ": unit \"" + (p.length > 2 ? p[2] : "") + "\" does not convert to \"" + (p.length > 3 ? p[3] : "") + "\", give a factor";
                    break;
                case "rowMissing":
                    text = de ? label + ": Datenreihe fehlt" : label + ": row missing";
                    break;
                case "rowWithoutPeriod":
                    text = de ? label + ": Datenreihe ohne Periode" : label + ": row without period";
                    break;
                default:
                    text = w;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", code);
            m.put("key", key);
            m.put("text", text);
            list.add(m);
        }
        return list;
    }

    // ---------------------------------------------------------------- read and list

    static JsonObject require(WebObjects.Env env, long id) throws WebEdit.Stop {
        JsonObject merge = WebObjects.readable(env, id);
        if (merge == null || WebObjects.deleted(merge) || !CLASS_MERGE.equals(merge.getJevisClass())) throw WebEdit.Stop.notFound("No readable merged series " + id);
        return merge;
    }

    static SeriesMergeDefinition stored(WebObjects.Env env, long id) {
        try {
            return SeriesMergeDefinition.parse(WebStoredCalcs.definition(env, id));
        } catch (Exception e) {
            return null;
        }
    }

    /** version = time stamp of the latest Definition sample */
    static String version(WebObjects.Env env, long id) throws Exception {
        List<JsonSample> latest = env.latestSamples(id, SeriesMergeDefinition.ATTRIBUTE_DEFINITION, 1);
        return latest.isEmpty() ? "" : latest.get(0).getTs();
    }

    static JsonObject output(WebObjects.Env env, long mergeId) {
        for (JsonObject child : WebObjects.readableChildren(env, mergeId)) {
            if (WebObjects.CLASS_DATA.equals(child.getJevisClass()) && !WebObjects.deleted(child)) return child;
        }
        return null;
    }

    static Map<String, Object> sourceJson(WebObjects.Ctx ctx, SourceDef s) {
        Map<String, Object> j = new LinkedHashMap<>();
        j.put("key", s.key);
        j.put("label", s.label);
        j.put("type", s.type);
        Long id = s.isInvoice() ? s.directory : s.row;
        if (s.isInvoice()) {
            j.put("directory", s.directory);
            j.put("meterPoint", s.meterPoint);
        } else {
            j.put("row", s.row);
        }
        JsonObject o = id != null ? WebObjects.readable(ctx.env, id) : null;
        j.put("name", o != null ? WebAllocations.rowName(ctx, o) : null);
        j.put("path", o != null ? String.join(" / ", WebDataSettings.pathNames(ctx, o.getId())) : null);
        j.put("missing", o == null || WebObjects.deleted(o));
        j.put("from", s.from != null ? s.from.toString() : null);
        j.put("until", s.until != null ? s.until.toString() : null);
        j.put("factor", s.factor);
        return j;
    }

    static Map<String, Object> read(WebObjects.Ctx ctx, long id) throws Exception {
        WebObjects.Env env = ctx.env;
        JsonObject merge = require(env, id);
        SeriesMergeDefinition d = stored(env, id);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", merge.getId());
        json.put("name", WebObjects.localName(merge, ctx.lang));
        Long parent = env.parent(merge.getId());
        json.put("parent", parent);
        JsonObject p = parent != null ? WebObjects.readable(env, parent) : null;
        json.put("parentName", p != null ? WebObjects.localName(p, ctx.lang) : null);
        json.put("parentClass", p != null ? p.getJevisClass() : null);
        json.put("valid", d != null);
        if (d != null) {
            json.put("period", d.period);
            json.put("unit", d.unit);
            json.put("start", d.start != null ? d.start.toString() : null);
            List<Map<String, Object>> sources = new ArrayList<>();
            for (SourceDef s : d.sources) sources.add(sourceJson(ctx, s));
            json.put("sources", sources);
        }
        String wait = WebObjects.latestValue(env, id, SeriesMergeDefinition.ATTRIBUTE_WAIT_TIME);
        json.put("waitHours", wait != null ? (int) Double.parseDouble(wait.trim()) : SeriesMergeDefinition.DEFAULT_WAIT_HOURS);
        json.put("enabled", bool(WebObjects.latestValue(env, id, SeriesMergeDefinition.ATTRIBUTE_ENABLED)));
        List<JsonSample> status = env.latestSamples(id, SeriesMergeDefinition.ATTRIBUTE_STATUS, 1);
        json.put("status", status.isEmpty() ? null : status.get(0).getValue());
        json.put("statusAt", status.isEmpty() ? null : status.get(0).getTs());
        JsonObject out = output(env, id);
        json.put("output", out != null ? out.getId() : null);
        JsonObject clean = out != null ? WebStoredCalcs.cleanOf(env, out.getId()) : null;
        json.put("outputClean", clean != null ? clean.getId() : null);
        json.put("canWrite", env.canWrite(merge));
        json.put("canDelete", env.canDelete(merge));
        json.put("version", version(env, id));
        return json;
    }

    /** {@code GET merges?scope=} (organisation, building, meter or folder; all readable when missing) */
    static Map<String, Object> list(WebObjects.Ctx ctx, Long scope) throws Exception {
        WebObjects.Env env = ctx.env;
        List<JsonObject> merges = new ArrayList<>();
        if (scope != null) {
            if (WebObjects.readable(env, scope) == null) throw WebEdit.Stop.notFound("No readable scope " + scope);
            merges.addAll(WebStoredCalcs.below(env, scope, CLASS_MERGE));
        } else {
            for (JsonObject o : env.objects()) {
                if (CLASS_MERGE.equals(o.getJevisClass()) && !WebObjects.deleted(o) && env.canRead(o)) merges.add(o);
            }
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject merge : merges) {
            SeriesMergeDefinition d = stored(env, merge.getId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", merge.getId());
            m.put("name", WebObjects.localName(merge, ctx.lang));
            Long parent = env.parent(merge.getId());
            JsonObject p = parent != null ? WebObjects.readable(env, parent) : null;
            m.put("parent", parent);
            m.put("parentName", p != null ? WebObjects.localName(p, ctx.lang) : null);
            m.put("period", d != null ? d.period : null);
            m.put("unit", d != null ? d.unit : null);
            m.put("sources", d != null ? d.sources.size() : 0);
            m.put("enabled", bool(WebObjects.latestValue(env, merge.getId(), SeriesMergeDefinition.ATTRIBUTE_ENABLED)));
            List<JsonSample> status = env.latestSamples(merge.getId(), SeriesMergeDefinition.ATTRIBUTE_STATUS, 1);
            m.put("status", status.isEmpty() ? null : status.get(0).getValue());
            JsonObject out = output(env, merge.getId());
            m.put("output", out != null ? out.getId() : null);
            list.add(m);
        }
        list.sort(Comparator.comparing(m -> String.valueOf(m.get("name")), NaturalOrder.NAMES));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("merges", list);
        return json;
    }

    // ---------------------------------------------------------------- create, change, delete

    /** the request of create and change */
    static final class Request {
        String name;
        SeriesMergeDefinition definition;
        int waitHours = SeriesMergeDefinition.DEFAULT_WAIT_HOURS;
        boolean enabled = true;
        boolean takeOverTotal;
        String version;
        Long parent;
    }

    static Request request(String body, boolean create, boolean de) throws WebEdit.Stop {
        JsonNode json = WebEdit.body(body);
        Request r = new Request();
        r.name = WebObjects.text(json.get("name"));
        if (r.name != null) r.name = r.name.trim();
        if (r.name == null || r.name.isEmpty()) throw WebStoredCalcs.stop(400, null, de ? "Name fehlt" : "name missing");
        r.definition = definition(json.get("definition"), de);
        if (r.definition.unit == null || r.definition.unit.isEmpty()) throw WebStoredCalcs.stop(400, CODE_DEFINITION, de ? "Einheit fehlt" : "unit missing");
        if (json.hasNonNull("waitHours")) r.waitHours = Math.max(0, Math.min(24 * 31, json.get("waitHours").asInt()));
        if (json.hasNonNull("enabled")) r.enabled = json.get("enabled").asBoolean();
        r.takeOverTotal = json.path("takeOverTotal").asBoolean(false);
        r.version = WebObjects.text(json.get("version"));
        if (json.hasNonNull("parent")) r.parent = json.get("parent").asLong();
        if (create && r.parent == null) throw WebStoredCalcs.stop(400, null, de ? "Ablageort fehlt" : "parent missing");
        if (!create && r.version == null) throw WebStoredCalcs.stop(400, null, "version missing");
        return r;
    }

    static String rowName(String lang, String name) {
        return name;
    }

    /** the Data rows above the ROW sources (where "Counts to Total" sits) */
    static List<JsonObject> sourceRows(WebObjects.Env env, SeriesMergeDefinition d) {
        List<JsonObject> rows = new ArrayList<>();
        for (SourceDef s : d.sources) {
            if (s.isInvoice() || s.row == null) continue;
            JsonObject o = WebObjects.readable(env, s.row);
            if (o == null) continue;
            if (WebObjects.CLASS_CLEAN_DATA.equals(o.getJevisClass())) {
                Long parent = env.parent(o.getId());
                JsonObject p = parent != null ? WebObjects.readable(env, parent) : null;
                if (p != null) o = p;
            }
            if (!rows.contains(o)) rows.add(o);
        }
        return rows;
    }

    static WebEdit.Reply create(WebObjects.Ctx ctx, String body, DateTime now) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        WebObjects.Env env = ctx.env;
        boolean de = WebDataSettings.german(ctx.lang);
        Request r = request(body, true, de);
        requireSources(env, r.definition);
        JsonObject parent = WebObjects.readable(env, r.parent);
        if (parent == null || WebObjects.deleted(parent)) throw WebEdit.Stop.notFound("No readable parent " + r.parent);
        if (!env.canCreate(parent, CLASS_MERGE)) return WebEdit.Reply.forbidden("No right to create a merged series here");
        List<JsonObject> takeOver = r.takeOverTotal ? sourceRows(env, r.definition) : Collections.emptyList();
        for (JsonObject row : takeOver) {
            if (!env.canWrite(row)) return WebEdit.Reply.forbidden("No write right on the source row " + row.getId());
        }
        for (JsonObject sibling : WebObjects.readableChildren(env, parent.getId())) {
            if (CLASS_MERGE.equals(sibling.getJevisClass()) && !WebObjects.deleted(sibling) && r.name.equalsIgnoreCase(String.valueOf(sibling.getName()).trim())) {
                return WebStoredCalcs.error(400, CODE_NAME_EXISTS, Collections.singletonList(de ? "Eine Reihe „" + r.name + "“ gibt es hier schon"
                        : "A series named \"" + r.name + "\" exists here already"));
            }
        }
        List<JsonObject> created = new ArrayList<>();
        try {
            JsonObject merge = WebAllocations.createObject(ctx, parent, CLASS_MERGE, r.name, created, LOG_CREATE);
            WebStoredCalcs.RowSpec spec = new WebStoredCalcs.RowSpec();
            spec.name = rowName(ctx.lang, r.name);
            spec.period = r.definition.period;
            spec.unit = r.definition.unit;
            spec.medium = medium(env, r.definition);
            JsonObject row = WebStoredCalcs.dataRow(ctx, merge, spec, created, LOG_CREATE);
            if (r.takeOverTotal) {
                DateTime settingsStart = new DateTime(1990, 1, 1, 0, 0, ctx.zone);
                WebCo2.write(ctx, row, WebCo2.ATTRIBUTE_COUNTS, settingsStart, "true", LOG_CREATE);
                for (JsonObject source : takeOver) {
                    if (bool(WebObjects.latestValue(env, source.getId(), WebCo2.ATTRIBUTE_COUNTS))) {
                        WebCo2.write(ctx, source, WebCo2.ATTRIBUTE_COUNTS, now, "false", LOG_CREATE);
                    }
                }
            }
            WebCo2.write(ctx, merge, SeriesMergeDefinition.ATTRIBUTE_DEFINITION, now, r.definition.toJson(), LOG_CREATE);
            WebCo2.write(ctx, merge, SeriesMergeDefinition.ATTRIBUTE_WAIT_TIME, now, String.valueOf(r.waitHours), LOG_CREATE);
            WebCo2.write(ctx, merge, SeriesMergeDefinition.ATTRIBUTE_STATUS, now, SeriesMergeDefinition.STATUS_PENDING, LOG_CREATE);
            WebCo2.write(ctx, merge, SeriesMergeDefinition.ATTRIBUTE_ENABLED, now, String.valueOf(r.enabled), LOG_CREATE);
            if (r.takeOverTotal) WebGroups.syncAffected(ctx, LOG_CREATE);
            return WebEdit.Reply.created(read(ctx, merge.getId()));
        } catch (Exception e) {
            WebStoredCalcs.rollback(env, created, LOG_CREATE, e);
            throw e;
        }
    }

    /** the Medium of the first ROW source's data row */
    static String medium(WebObjects.Env env, SeriesMergeDefinition d) throws Exception {
        for (JsonObject row : sourceRows(env, d)) {
            String medium = WebObjects.latestValue(env, row.getId(), WebCo2.ATTRIBUTE_MEDIUM);
            if (medium != null && !medium.trim().isEmpty()) return medium.trim();
        }
        return null;
    }

    static WebEdit.Reply update(WebObjects.Ctx ctx, long id, String body, DateTime now) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        WebObjects.Env env = ctx.env;
        boolean de = WebDataSettings.german(ctx.lang);
        JsonObject merge = require(env, id);
        Request r = request(body, false, de);
        JsonObject row = output(env, id);
        if (!env.canWrite(merge) || row != null && !env.canWrite(row)) return WebEdit.Reply.forbidden("No write right on the merged series or its row");
        if (!r.version.equals(version(env, id))) return WebEdit.Reply.conflict(read(ctx, id));
        requireSources(env, r.definition);
        if (row == null) {
            return WebStoredCalcs.error(400, "BROKEN", Collections.singletonList(de ? "Die Ergebnisreihe fehlt" : "The output row is missing"));
        }
        Long parent = env.parent(id);
        if (parent != null && !r.name.equalsIgnoreCase(String.valueOf(merge.getName()).trim())) {
            for (JsonObject sibling : WebObjects.readableChildren(env, parent)) {
                if (sibling.getId() != id && CLASS_MERGE.equals(sibling.getJevisClass()) && !WebObjects.deleted(sibling)
                        && r.name.equalsIgnoreCase(String.valueOf(sibling.getName()).trim())) {
                    return WebStoredCalcs.error(400, CODE_NAME_EXISTS, Collections.singletonList(de ? "Eine Reihe „" + r.name + "“ gibt es hier schon"
                            : "A series named \"" + r.name + "\" exists here already"));
                }
            }
        }
        SeriesMergeDefinition old = stored(env, id);
        WebStoredCalcs.rename(ctx, merge, r.name, LOG_UPDATE);
        WebStoredCalcs.rename(ctx, row, rowName(ctx.lang, r.name), LOG_UPDATE);
        JsonObject clean = WebStoredCalcs.cleanOf(env, row.getId());
        if (old == null || !old.period.equals(r.definition.period) || !Objects.equals(old.unit, r.definition.unit)) {
            String period = r.definition.period;
            DateTime settingsStart = new DateTime(1990, 1, 1, 0, 0, ctx.zone);
            WebObjects.rates(ctx, row, period, WebCo2.unitOf(r.definition.unit));
            WebCo2.write(ctx, row, WebObjects.ATTRIBUTE_PERIOD, settingsStart, period, LOG_UPDATE);
            if (clean != null) {
                WebObjects.rates(ctx, clean, period, WebCo2.unitOf(r.definition.unit));
                WebCo2.write(ctx, clean, WebObjects.ATTRIBUTE_PERIOD, settingsStart, period, LOG_UPDATE);
            }
        }
        boolean changed = old == null || !old.toJson().equals(r.definition.toJson());
        String wait = WebObjects.latestValue(env, id, SeriesMergeDefinition.ATTRIBUTE_WAIT_TIME);
        if (changed) WebCo2.write(ctx, merge, SeriesMergeDefinition.ATTRIBUTE_DEFINITION, now, r.definition.toJson(), LOG_UPDATE);
        if (wait == null || (int) Double.parseDouble(wait.trim()) != r.waitHours) {
            WebCo2.write(ctx, merge, SeriesMergeDefinition.ATTRIBUTE_WAIT_TIME, now, String.valueOf(r.waitHours), LOG_UPDATE);
            changed = true;
        }
        /* the next run of JEDataProcessor computes the whole series again and resets what depends on it */
        if (changed) WebCo2.write(ctx, merge, SeriesMergeDefinition.ATTRIBUTE_STATUS, now, SeriesMergeDefinition.STATUS_PENDING, LOG_UPDATE);
        String enabled = WebObjects.latestValue(env, id, SeriesMergeDefinition.ATTRIBUTE_ENABLED);
        if (r.enabled != bool(enabled)) {
            WebCo2.write(ctx, merge, SeriesMergeDefinition.ATTRIBUTE_ENABLED, now, String.valueOf(r.enabled), LOG_UPDATE);
        }
        return WebEdit.Reply.ok(read(ctx, id));
    }

    /** to the recycle bin with its output row (a child) */
    static WebEdit.Reply delete(WebObjects.Ctx ctx, long id, String version) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        WebObjects.Env env = ctx.env;
        JsonObject merge = require(env, id);
        if (!env.canDelete(merge)) return WebEdit.Reply.forbidden("No delete right on the merged series");
        if (version == null || version.trim().isEmpty()) return WebEdit.Reply.badRequest("version missing");
        if (!version.equals(version(env, id))) return WebEdit.Reply.conflict(read(ctx, id));
        env.recycle(merge);
        env.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(merge.getId(), merge.getName(), LOG_DELETE));
        return WebEdit.Reply.noContent();
    }

    // ---------------------------------------------------------------- shares per source

    /** one line of the share table */
    static final class ShareLine {
        final String period;
        double total;
        final Map<String, Double> amounts = new LinkedHashMap<>();
        int values;

        ShareLine(String period) {
            this.period = period;
        }
    }

    /**
     * {@code GET merges/{id}/shares?from&to&by=MONTH|YEAR} → {@code {unit, by, sources: [{key, label}], lines:
     * [{period, total, values, amounts: {key: amount}, shares: {key: share}}], total: {...}}} from the stored output
     * values and their source marks.
     */
    static Map<String, Object> shares(WebObjects.Ctx ctx, long id, String fromText, String toText, String by) throws Exception {
        WebObjects.Env env = ctx.env;
        JsonObject merge = require(env, id);
        SeriesMergeDefinition d = stored(env, id);
        JsonObject out = output(env, id);
        if (out == null) throw WebEdit.Stop.notFound("The merged series has no output row");
        DateTimeZone zone = WebCo2.zone(ctx, merge);
        boolean yearly = "YEAR".equalsIgnoreCase(by);
        DateTime now = DateTime.now(zone);
        DateTime from = fromText != null && !fromText.trim().isEmpty() ? WebEdit.timestamp(fromText, zone, "from") : now.minusYears(1).withDayOfMonth(1).withTimeAtStartOfDay();
        DateTime to = toText != null && !toText.trim().isEmpty() ? WebEdit.timestamp(toText, zone, "to") : now;
        Map<String, String> labels = d != null ? d.labels() : new LinkedHashMap<>();
        TreeMap<String, ShareLine> lines = new TreeMap<>();
        ShareLine total = new ShareLine(null);
        boolean subDaily = d != null && (d.period.startsWith("PT"));
        for (JsonSample s : env.samples(out.getId(), WebObjects.ATTRIBUTE_VALUE, from, to, Long.MAX_VALUE)) {
            Double v = WebCo2.number(s.getValue());
            if (v == null) continue;
            DateTime ts = JsonFactory.sampleDTF.parseDateTime(s.getTs()).withZone(zone);
            /* end-stamped below a day: the value belongs to the period before its stamp */
            DateTime at = subDaily ? ts.minusMillis(1) : ts;
            /* the value stamped at the start of the range belongs to the period before it */
            if (at.isBefore(from)) continue;
            String key = yearly ? DateTimeFormat.forPattern("yyyy").print(at) : DateTimeFormat.forPattern("yyyy-MM").print(at);
            ShareLine line = lines.computeIfAbsent(key, ShareLine::new);
            Map<String, Double> sources = ValueMarks.of(s.getNote()).getSources();
            for (ShareLine l : new ShareLine[]{line, total}) {
                l.total += v;
                l.values++;
                for (Map.Entry<String, Double> e : sources.entrySet()) {
                    l.amounts.merge(e.getKey(), v * e.getValue(), Double::sum);
                    labels.putIfAbsent(e.getKey(), e.getKey());
                }
            }
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", id);
        json.put("unit", d != null ? d.unit : WebCo2.unit(env, out.getId()));
        json.put("by", yearly ? "YEAR" : "MONTH");
        List<Map<String, Object>> sources = new ArrayList<>();
        for (Map.Entry<String, String> l : labels.entrySet()) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("key", l.getKey());
            s.put("label", l.getValue());
            sources.add(s);
        }
        json.put("sources", sources);
        List<Map<String, Object>> list = new ArrayList<>();
        for (ShareLine l : lines.values()) list.add(lineJson(l, labels));
        json.put("lines", list);
        json.put("total", lineJson(total, labels));
        return json;
    }

    static Map<String, Object> lineJson(ShareLine l, Map<String, String> labels) {
        Map<String, Object> j = new LinkedHashMap<>();
        j.put("period", l.period);
        j.put("total", l.total);
        j.put("values", l.values);
        Map<String, Object> amounts = new LinkedHashMap<>();
        Map<String, Object> shares = new LinkedHashMap<>();
        for (String key : labels.keySet()) {
            double a = l.amounts.getOrDefault(key, 0d);
            amounts.put(key, a);
            shares.put(key, l.total != 0 ? a / l.total : null);
        }
        j.put("amounts", amounts);
        j.put("shares", shares);
        return j;
    }

    /** the share table as rows of cells (header first; numbers as Double, shares in %) */
    @SuppressWarnings("unchecked")
    static List<List<Object>> sharesCells(Map<String, Object> table, boolean de) {
        List<List<Object>> rows = new ArrayList<>();
        List<Map<String, Object>> sources = (List<Map<String, Object>>) table.get("sources");
        String unit = table.get("unit") != null ? " (" + table.get("unit") + ")" : "";
        List<Object> header = new ArrayList<>();
        header.add(de ? "Zeitraum" : "Period");
        header.add((de ? "Summe" : "Total") + unit);
        for (Map<String, Object> s : sources) {
            header.add(s.get("label") + unit);
            header.add(s.get("label") + " %");
        }
        rows.add(header);
        List<Map<String, Object>> lines = new ArrayList<>((List<Map<String, Object>>) table.get("lines"));
        lines.add((Map<String, Object>) table.get("total"));
        for (Map<String, Object> l : lines) {
            List<Object> row = new ArrayList<>();
            row.add(l.get("period") != null ? l.get("period") : (de ? "Gesamt" : "Total"));
            row.add(l.get("total"));
            Map<String, Object> amounts = (Map<String, Object>) l.get("amounts");
            Map<String, Object> shares = (Map<String, Object>) l.get("shares");
            for (Map<String, Object> s : sources) {
                Object key = s.get("key");
                row.add(amounts.get(key));
                Object share = shares.get(key);
                row.add(share instanceof Number ? ((Number) share).doubleValue() * 100 : null);
            }
            rows.add(row);
        }
        return rows;
    }

    /** CSV of the share table (semicolon, German or English decimals, BOM) */
    static String sharesCsv(Map<String, Object> table, boolean de) {
        StringBuilder sb = new StringBuilder("\uFEFF");
        for (List<Object> row : sharesCells(table, de)) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) sb.append(';');
                Object v = row.get(i);
                if (v instanceof Number) {
                    String n = String.format(Locale.ROOT, "%.3f", ((Number) v).doubleValue());
                    sb.append(de ? n.replace('.', ',') : n);
                } else if (v != null) {
                    sb.append(ResourceWebCorrections.csvField(String.valueOf(v)));
                }
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** XLSX of the share table */
    static byte[] sharesXlsx(Map<String, Object> table, boolean de) throws Exception {
        try (org.apache.poi.xssf.streaming.SXSSFWorkbook workbook = new org.apache.poi.xssf.streaming.SXSSFWorkbook(200);
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = workbook.createSheet(de ? "Quellenanteile" : "Source shares");
            org.apache.poi.ss.usermodel.Font bold = workbook.createFont();
            bold.setBold(true);
            org.apache.poi.ss.usermodel.CellStyle header = workbook.createCellStyle();
            header.setFont(bold);
            org.apache.poi.ss.usermodel.CellStyle number = workbook.createCellStyle();
            number.setDataFormat(workbook.createDataFormat().getFormat("#,##0.000"));
            int r = 0;
            for (List<Object> cells : sharesCells(table, de)) {
                org.apache.poi.ss.usermodel.Row row = sheet.createRow(r);
                for (int i = 0; i < cells.size(); i++) {
                    Object v = cells.get(i);
                    if (v == null) continue;
                    org.apache.poi.ss.usermodel.Cell cell = row.createCell(i);
                    if (v instanceof Number) {
                        cell.setCellValue(((Number) v).doubleValue());
                        cell.setCellStyle(number);
                    } else {
                        cell.setCellValue(String.valueOf(v));
                        if (r == 0) cell.setCellStyle(header);
                    }
                }
                r++;
            }
            workbook.write(out);
            workbook.dispose();
            return out.toByteArray();
        }
    }

    /** the source labels of a row when it is the output of a merged series (or its clean row), else empty */
    static Map<String, String> labelsOfRow(WebObjects.Env env, long rowId) {
        try {
            JsonObject row = env.object(rowId);
            if (row == null) return Collections.emptyMap();
            Long parent = env.parent(rowId);
            if (WebObjects.CLASS_CLEAN_DATA.equals(row.getJevisClass()) && parent != null) parent = env.parent(parent);
            JsonObject p = parent != null ? env.object(parent) : null;
            if (p == null || !CLASS_MERGE.equals(p.getJevisClass())) return Collections.emptyMap();
            SeriesMergeDefinition d = stored(env, p.getId());
            return d != null ? d.labels() : Collections.emptyMap();
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }
}
