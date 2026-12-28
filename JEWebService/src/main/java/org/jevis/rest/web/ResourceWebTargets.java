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
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jevis.commons.co2.Compare;
import org.jevis.commons.co2.Targets;
import org.jevis.commons.object.DataMedium;
import org.jevis.commons.ws.json.JsonObject;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.util.*;

/**
 * Yearly targets of data rows and the comparison of actual, previous year and target per month (tender point R17,
 * docs/CO2-TARGETS.md 1.3 and 2.2).
 * <p>
 * Targets: reading needs the read right on the row, writing the write right on the row's Data object. The comparison
 * uses only rows the user may read. Errors are {@code {"messages": [...]}} (E2).
 */
@Path("/JEWebService/v1/web")
public class ResourceWebTargets {

    static final String LOG_TARGETS = "targets";
    static final String KIND_CONSUMPTION = "CONSUMPTION";
    static final String KIND_CO2 = "CO2";

    // ---------------------------------------------------------------- endpoints

    @GET
    @Path("targets/rows/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response targets(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "read the targets of " + id, (ctx, ds) -> WebEdit.Reply.ok(targets(ctx, id)));
    }

    @PUT
    @Path("targets/rows/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response putTargets(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "write the targets of " + id, (ctx, ds) -> putTargets(ctx, id, body));
    }

    @POST
    @Path("targets/compare")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response compare(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "compare with the targets", (ctx, ds) -> WebEdit.Reply.ok(compare(ctx, body)));
    }

    // ---------------------------------------------------------------- targets

    /** the stored targets of a row: of the row itself, else of its Data object */
    static String stored(WebObjects.Ctx ctx, JsonObject row) throws Exception {
        String own = WebObjects.latestValue(ctx.env, row.getId(), WebCo2.ATTRIBUTE_TARGETS);
        if (own != null && !own.trim().isEmpty()) return own;
        JsonObject data = ResourceWebCo2.dataObject(ctx, row);
        return data != row ? WebObjects.latestValue(ctx.env, data.getId(), WebCo2.ATTRIBUTE_TARGETS) : null;
    }

    /** {@code GET targets/rows/{id}} → {@code {id, dataId, targets, unit, canWrite}} */
    static Map<String, Object> targets(WebObjects.Ctx ctx, long id) throws Exception {
        JsonObject row = ResourceWebCo2.requireRow(ctx, id);
        JsonObject data = ResourceWebCo2.dataObject(ctx, row);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", row.getId());
        result.put("dataId", data.getId());
        result.put("targets", Targets.list(stored(ctx, row)));
        String unit = WebCo2.unit(ctx.env, row.getId());
        if (unit == null && data != row) unit = WebCo2.unit(ctx.env, data.getId());
        result.put("unit", unit);
        result.put("canWrite", ctx.env.canWrite(data));
        return result;
    }

    /** {@code PUT targets/rows/{id}} {@code {targets: [...]}}: validated, written as a new sample (unknown keys kept) */
    static WebEdit.Reply putTargets(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonNode json;
        try {
            json = WebEdit.body(body);
        } catch (WebEdit.Stop stop) {
            throw WebCo2.stop(400, String.valueOf(stop.reply.body));
        }
        JsonObject row = ResourceWebCo2.requireRow(ctx, id);
        List<String> messages = Targets.validate(json.get("targets"));
        if (!messages.isEmpty()) throw new WebEdit.Stop(WebCo2.reply(400, messages));
        List<JsonObject> writeTo = ResourceWebCo2.resolvedTargets(ctx, row, WebCo2.ATTRIBUTE_TARGETS);
        DateTime now = DateTime.now(ctx.zone);
        for (JsonObject target : writeTo) {
            String current = WebObjects.latestValue(ctx.env, target.getId(), WebCo2.ATTRIBUTE_TARGETS);
            WebCo2.write(ctx, target, WebCo2.ATTRIBUTE_TARGETS, now, Targets.write(current, json.get("targets")), LOG_TARGETS);
        }
        return WebEdit.Reply.ok(targets(ctx, id));
    }

    // ---------------------------------------------------------------- comparison

    /** the values of one compared row */
    static final class Part {
        final WebCo2.Row row;
        /** the row actual and previous year come from */
        final long valueRowId;

        Part(WebCo2.Row row, long valueRowId) {
            this.row = row;
            this.valueRowId = valueRowId;
        }
    }

    /**
     * {@code POST targets/compare} {@code {objectId, kind, year, medium?, normalisedRowId?}} → {@code {unit, rows,
     * months, year, notes}}.
     */
    static Map<String, Object> compare(WebObjects.Ctx ctx, String body) throws Exception {
        JsonNode json;
        try {
            json = WebEdit.body(body);
        } catch (WebEdit.Stop stop) {
            throw WebCo2.stop(400, String.valueOf(stop.reply.body));
        }
        List<String> messages = new ArrayList<>();
        Long objectId = WebObjects.id(json.get("objectId"));
        if (objectId == null) messages.add("objectId missing");
        String kind = WebObjects.text(json.get("kind"));
        if (!KIND_CONSUMPTION.equals(kind) && !KIND_CO2.equals(kind)) messages.add("kind must be CONSUMPTION or CO2");
        JsonNode yearNode = json.get("year");
        int year = yearNode != null && yearNode.isIntegralNumber() ? yearNode.asInt() : -1;
        if (year < Targets.MIN_YEAR || year > Targets.MAX_YEAR) messages.add("year must be " + Targets.MIN_YEAR + " to " + Targets.MAX_YEAR);
        String mediumText = WebObjects.text(json.get("medium"));
        DataMedium medium = DataMedium.parse(mediumText);
        if (mediumText != null && !mediumText.trim().isEmpty() && medium == null) messages.add("unknown medium " + mediumText);
        Long normalisedId = WebObjects.id(json.get("normalisedRowId"));
        if (!messages.isEmpty()) throw new WebEdit.Stop(WebCo2.reply(400, messages));

        JsonObject object = WebCo2.require(ctx.env, objectId);
        boolean single = WebDataSettings.isDataRow(ctx, object.getJevisClass());
        boolean co2 = KIND_CO2.equals(kind);
        boolean de = WebDataSettings.german(ctx.lang);
        WebCo2.Model model = new WebCo2.Model(ctx);
        List<String> notes = new ArrayList<>();
        List<Part> parts = new ArrayList<>();
        String unit;
        if (single) {
            WebCo2.Row row = model.row(object);
            if (co2 && !model.isCo2Row(row.clean.getId()) && !model.isCo2Row(object.getId())) {
                if (row.co2RowId == null) throw WebCo2.stop(400, de ? "Die Datenreihe hat keine CO₂-Zeile" : "The row has no CO₂ row");
                row = model.row(WebCo2.require(ctx.env, row.co2RowId));
            }
            long valueRow = row.clean.getId();
            if (normalisedId != null) {
                JsonObject normalised = ResourceWebCo2.requireRow(ctx, normalisedId);
                valueRow = model.row(normalised).clean.getId();
            }
            parts.add(new Part(row, valueRow));
            unit = row.unit != null ? row.unit : co2 ? WebCo2.CO2_UNIT : null;
        } else {
            if (normalisedId != null) throw WebCo2.stop(400, "normalisedRowId only for a single row");
            if (!co2 && medium == null) throw WebCo2.stop(400, de ? "Für eine Summe ist das Medium nötig" : "medium is required for a total");
            for (WebCo2.Row row : model.rows(object.getId())) {
                if (!row.counts && !row.linked) continue;
                if (!co2) {
                    if (row.medium == medium) parts.add(new Part(row, row.clean.getId()));
                } else if (row.co2RowId != null) {
                    WebCo2.Row co2Row = model.row(WebCo2.require(ctx.env, row.co2RowId));
                    parts.add(new Part(co2Row, co2Row.clean.getId()));
                } else {
                    notes.add((de ? "Ohne CO₂-Zeile, nicht in der Summe: " : "No CO₂ row, not in the total: ") + row.name);
                }
            }
            Set<String> units = new TreeSet<>();
            for (Part part : parts) units.add(part.row.unit != null ? part.row.unit : "");
            if (units.size() > 1) {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("messages", Collections.singletonList((de ? "Die Datenreihen haben verschiedene Einheiten: " : "The rows have different units: ")
                        + String.join(", ", units)));
                error.put("units", new ArrayList<>(units));
                throw new WebEdit.Stop(new WebEdit.Reply(400, error));
            }
            unit = units.isEmpty() ? (co2 ? WebCo2.CO2_UNIT : null) : units.iterator().next();
            if (unit != null && unit.isEmpty()) unit = null;
            if (parts.isEmpty()) notes.add(de ? "Keine Datenreihe mit „Zählt zur Summe“" : "No row with \"Counts to Total\"");
        }

        /* months in the site's time zone (WorkDays), else the server zone */
        DateTimeZone siteZone = ctx.env.siteZone(object);
        DateTimeZone zone = siteZone != null ? siteZone : ctx.zone;
        List<WebCo2.Monthly> actual = new ArrayList<>();
        List<Double[]> previous = new ArrayList<>();
        List<Double[]> targets = new ArrayList<>();
        List<String> withoutTarget = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Part part : parts) {
            actual.add(WebCo2.monthly(ctx.env, part.valueRowId, year, zone));
            previous.add(WebCo2.monthly(ctx.env, part.valueRowId, year - 1, zone).sums);
            Double[] target = target(ctx, part.row, year, notes, de, zone);
            if (target == null) withoutTarget.add(part.row.name);
            targets.add(target);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", part.row.clean.getId());
            r.put("name", part.row.name);
            rows.add(r);
        }
        if (!withoutTarget.isEmpty()) {
            notes.add((de ? "Kein Ziel für " + year + ": " : "No target for " + year + ": ") + String.join(", ", withoutTarget));
        }
        List<Double[]> actualSums = new ArrayList<>();
        for (WebCo2.Monthly m : actual) actualSums.add(m.sums);
        /* the month that is not over yet, and for a total the rows with a value per month (like for like) */
        DateTime now = DateTime.now(zone);
        int running = year == now.getYear() ? now.getMonthOfYear() - 1 : -1;
        int[] present = null;
        if (!single) {
            present = new int[12];
            for (Double[] sums : actualSums) {
                for (int m = 0; m < 12; m++) if (sums != null && sums[m] != null) present[m]++;
            }
        }
        Compare.Result result = Compare.compute(Compare.sum(actualSums), Compare.sum(previous),
                parts.isEmpty() ? null : Compare.sumAll(targets), WebCo2.estimated(actual), running, present, parts.size());
        DateTimeFormatter monthFormat = DateTimeFormat.forPattern("MMMM yyyy").withLocale(de ? Locale.GERMAN : Locale.ENGLISH);
        for (int m = 0; m < 12; m++) {
            Compare.Line line = result.months.get(m);
            String month = monthFormat.print(new DateTime(year, m + 1, 1, 0, 0, zone));
            if (Compare.RUNNING.equals(line.status)) {
                notes.add(de ? month + " läuft noch: ohne Abweichungen, nicht im Jahr" : month + " is still running: no deviations, not in the year");
            } else if (Compare.INCOMPLETE.equals(line.status)) {
                List<String> missing = new ArrayList<>();
                for (int i = 0; i < parts.size(); i++) {
                    Double[] sums = actualSums.get(i);
                    if (sums == null || sums[m] == null) missing.add(parts.get(i).row.name);
                }
                notes.add((de ? month + " unvollständig (" + line.rowsWithValue + " von " + line.rowCount + " Zeilen, ohne Abweichungen, nicht im Jahr), es fehlt: "
                        : month + " incomplete (" + line.rowsWithValue + " of " + line.rowCount + " rows, no deviations, not in the year), missing: ") + String.join(", ", missing));
            }
        }
        if (result.lastMonth >= 0) {
            notes.add((de ? "Jahr: bis einschließlich " : "Year: up to and including ") + monthFormat.print(new DateTime(year, result.lastMonth + 1, 1, 0, 0, zone)));
        }

        List<Map<String, Object>> months = new ArrayList<>();
        for (int m = 0; m < 12; m++) {
            months.add(line(String.format("%04d-%02d", year, m + 1), result.months.get(m)));
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("unit", unit);
        answer.put("kind", kind);
        Map<String, Object> yearLine = line(null, result.year);
        yearLine.put("lastMonth", result.lastMonth >= 0 ? String.format("%04d-%02d", year, result.lastMonth + 1) : null);
        answer.put("year", yearLine);
        answer.put("rows", rows);
        answer.put("months", months);
        answer.put("notes", notes);
        return answer;
    }

    /** the monthly targets of a row for the year, null if it has none (or a reduction without base year values) */
    static Double[] target(WebObjects.Ctx ctx, WebCo2.Row row, int year, List<String> notes, boolean de, DateTimeZone zone) throws Exception {
        String stored = stored(ctx, row.clean);
        if ((stored == null || stored.trim().isEmpty()) && row.data != null) {
            stored = WebObjects.latestValue(ctx.env, row.data.getId(), WebCo2.ATTRIBUTE_TARGETS);
        }
        Targets.Target target = Targets.forYear(Targets.parse(stored), year);
        if (target == null) return null;
        Double[] base = null;
        Double baseTotal = null;
        if (target.getBaseYear() != null) {
            WebCo2.Monthly baseYear = WebCo2.monthly(ctx.env, row.clean.getId(), target.getBaseYear(), zone);
            base = baseYear.sums;
            if (baseYear.months > 0) {
                baseTotal = 0d;
                for (Double v : base) if (v != null) baseTotal += v;
            }
            if (baseYear.months < 12 && baseYear.months > 0 && Targets.MODE_REDUCTION.equals(target.getMode()) && target.getPercent() != null) {
                notes.add(de ? row.name + ": Basisjahr " + target.getBaseYear() + " unvollständig (" + baseYear.months + " Monate), Ziel nur für diese Monate"
                        : row.name + ": base year " + target.getBaseYear() + " incomplete (" + baseYear.months + " months), target only for these months");
                return Targets.monthlyReduction(base, target.getPercent());
            }
            if (baseYear.months < 12 && baseYear.months > 0) {
                notes.add(de ? row.name + ": Basisjahr " + target.getBaseYear() + " unvollständig (" + baseYear.months + " Monate), Ziel nach Tagen verteilt"
                        : row.name + ": base year " + target.getBaseYear() + " incomplete (" + baseYear.months + " months), target spread by days");
            }
        }
        Double yearTarget = target.yearTarget(baseTotal);
        if (yearTarget == null) {
            notes.add(de ? row.name + ": keine Werte im Basisjahr " + target.getBaseYear() : row.name + ": no values in the base year " + target.getBaseYear());
            return null;
        }
        double[] months = Targets.monthly(yearTarget, year, base);
        Double[] result = new Double[12];
        for (int m = 0; m < 12; m++) result[m] = months[m];
        return result;
    }

    private static Map<String, Object> line(String month, Compare.Line line) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("month", month);
        json.put("actual", line.actual);
        json.put("previousYear", line.previousYear);
        json.put("target", line.target);
        json.put("deltaPrevious", line.deltaPrevious);
        json.put("deltaPreviousPct", line.deltaPreviousPct);
        json.put("deltaTarget", line.deltaTarget);
        json.put("deltaTargetPct", line.deltaTargetPct);
        json.put("est", line.est);
        json.put("status", line.status);
        json.put("rowsWithValue", line.rowsWithValue);
        json.put("rowCount", line.rowCount);
        return json;
    }
}
