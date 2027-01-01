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
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisObject;
import org.jevis.commons.chart.*;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.local.LocalDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import javax.security.sasl.AuthenticationException;
import java.util.*;

/**
 * Analyses for the web app (see docs/WEB-API.md): the configuration of an analysis and its data for a time frame.
 * <p>
 * The analysis is read and evaluated by the headless core {@code org.jevis.commons.chart} on a read-only
 * {@link LocalDataSource} with the rights of the logged-in user. Analyses the user may not read answer 404 (like
 * analyses that do not exist).
 */
@Path("/JEWebService/v1/web/analyses")
public class ResourceWebAnalysis {

    private static final Logger logger = LogManager.getLogger(ResourceWebAnalysis.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @GET
    @Path("{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response config(@Context HttpHeaders httpHeaders, @PathParam("id") long id) {
        /* the W2 configuration with what the editor needs (stage E3) */
        return WebEdit.runSql(httpHeaders, "read analysis " + id,
                (sql, store) -> ResourceWebEditAnalysis.config(store, ResourceWebEditAnalysis.sqlEngine(sql), id));
    }

    // ---------------------------------------------------------------- editing (stage E3, ResourceWebEditAnalysis)

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response create(@Context HttpHeaders httpHeaders, @QueryParam("lang") String lang, String body) {
        String language = WebEdit.language(lang, httpHeaders);
        return WebEdit.runSql(httpHeaders, "create an analysis", (sql, store) -> ResourceWebEditAnalysis.create(store,
                ResourceWebEditAnalysis.sqlEngine(sql), body, language, DateTime.now()));
    }

    @PUT
    @Path("{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response update(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("lang") String lang,
                           String body) {
        String language = WebEdit.language(lang, httpHeaders);
        return WebEdit.runSql(httpHeaders, "change analysis " + id, (sql, store) -> ResourceWebEditAnalysis.update(store,
                ResourceWebEditAnalysis.sqlEngine(sql), id, body, language, DateTime.now()));
    }

    @POST
    @Path("{id}/copy")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response copy(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("lang") String lang,
                         String body) {
        String language = WebEdit.language(lang, httpHeaders);
        return WebEdit.runSql(httpHeaders, "copy analysis " + id, (sql, store) -> ResourceWebEditAnalysis.copy(store,
                ResourceWebEditAnalysis.sqlEngine(sql), id, body, language, DateTime.now()));
    }

    @DELETE
    @Path("{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response delete(@Context HttpHeaders httpHeaders, @PathParam("id") long id,
                           @QueryParam("version") String version) {
        return WebEdit.runSql(httpHeaders, "delete analysis " + id, (sql, store) -> ResourceWebEditAnalysis.delete(store,
                ResourceWebEditAnalysis.sqlEngine(sql), id, version));
    }

    @GET
    @Path("directories")
    @Produces(MediaType.APPLICATION_JSON)
    public Response directories(@Context HttpHeaders httpHeaders, @QueryParam("lang") String lang) {
        String language = WebEdit.language(lang, httpHeaders);
        return WebEdit.run(httpHeaders, "read the analysis directories",
                store -> ResourceWebEditAnalysis.directories(store, language));
    }

    @POST
    @Path("preview/data")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response preview(@Context HttpHeaders httpHeaders, @QueryParam("lang") String lang, String body) {
        String language = dataLanguage(lang, body, httpHeaders);
        return WebEdit.runSql(httpHeaders, "preview an analysis", (sql, store) -> ResourceWebEditAnalysis.preview(store,
                ResourceWebEditAnalysis.sqlEngine(sql), body, DateTime.now(), language));
    }

    @POST
    @Path("{id}/data")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response data(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("lang") String lang,
                         String body) {
        String language = dataLanguage(lang, body, httpHeaders);
        EvaluationSettings settings;
        try {
            settings = parseSettings(body);
        } catch (IllegalArgumentException ex) {
            return Response.status(Response.Status.BAD_REQUEST).entity(ex.getMessage()).type(MediaType.TEXT_PLAIN).build();
        }

        SQLDataSource sql = null;
        try {
            sql = new SQLDataSource(httpHeaders::getRequestHeader);
            LocalDataSource ds = new LocalDataSource(sql);
            JEVisObject analysis = findAnalysis(ds, id);
            if (analysis == null) return notFound();
            AnalysisDefinition definition = new AnalysisReader().read(analysis);
            AnalysisResult result = new AnalysisEvaluator(ds).evaluate(analysis, definition, settings);
            Map<String, Map<String, Object>> editInfo = new HashMap<>();
            Map<String, List<Map<String, Object>>> notes = notes(sql, definition, result, editInfo);
            return json(dataJson(result, notes, editInfo, language));
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not evaluate analysis {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(sql);
        }
    }

    /**
     * Expected band ("Erwartungsbereich") of one row: body as {@code /data} plus {@code row} (the row key);
     * docs/WEB-API.md "Anomaly detection".
     */
    @POST
    @Path("{id}/expected")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response expected(@Context HttpHeaders httpHeaders, @PathParam("id") long id, String body) {
        EvaluationSettings settings;
        String key;
        try {
            settings = parseSettings(body);
            JsonNode root = body == null || body.trim().isEmpty() ? null : MAPPER.readTree(body);
            key = root != null ? text(root, "row") : null;
            if (key == null || key.trim().isEmpty()) throw new IllegalArgumentException("row expected");
        } catch (IllegalArgumentException ex) {
            return Response.status(Response.Status.BAD_REQUEST).entity(ex.getMessage()).type(MediaType.TEXT_PLAIN).build();
        } catch (Exception ex) {
            return Response.status(Response.Status.BAD_REQUEST).entity("Invalid JSON").type(MediaType.TEXT_PLAIN).build();
        }

        SQLDataSource sql = null;
        try {
            sql = new SQLDataSource(httpHeaders::getRequestHeader);
            LocalDataSource ds = new LocalDataSource(sql);
            JEVisObject analysis = findAnalysis(ds, id);
            if (analysis == null) return notFound();
            AnalysisDefinition definition = new AnalysisReader().read(analysis);
            AnalysisEvaluator evaluator = new AnalysisEvaluator(ds);
            org.jevis.commons.chart.ExpectedBand.Result band = evaluator.expectedBand(definition, key,
                    evaluator.resolveTimeFrame(analysis, settings), settings);
            if (band == null) {
                return Response.status(Response.Status.NOT_FOUND).entity("Row not found").type(MediaType.TEXT_PLAIN).build();
            }
            return json(expectedJson(key, band));
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not compute the expected band of analysis {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(sql);
        }
    }

    static Map<String, Object> expectedJson(String key, org.jevis.commons.chart.ExpectedBand.Result band) {
        Map<String, Object> json = new java.util.LinkedHashMap<>();
        json.put("row", key);
        json.put("status", band.status.name());
        json.put("learning", band.learning);
        json.put("fromRule", band.fromRule);
        if (band.settings != null) {
            Map<String, Object> settings = new java.util.LinkedHashMap<>();
            settings.put("weeks", band.settings.weeks);
            settings.put("sensitivity", band.settings.sensitivity.name());
            settings.put("learning", band.settings.learning.name());
            if (band.settings.temperatureRow != null) settings.put("temperatureRow", band.settings.temperatureRow);
            json.put("settings", settings);
        }
        List<Object[]> points = new ArrayList<>();
        /* temperature adjustment per local day (docs/ALARMS-OUTAGE.md "Seasons and outside temperature") */
        Map<String, Map<String, Object>> days = new java.util.LinkedHashMap<>();
        for (org.jevis.commons.alarm.PatternCheck.BandPoint p : band.points) {
            points.add(new Object[]{p.ts.getMillis(), p.expected, p.lower, p.upper, p.value});
            if (p.temperature != null || p.factor != 1) {
                String day = p.ts.toLocalDate().toString();
                if (!days.containsKey(day)) {
                    Map<String, Object> d = new java.util.LinkedHashMap<>();
                    d.put("date", day);
                    d.put("factor", p.factor);
                    d.put("temperature", p.temperature);
                    days.put(day, d);
                }
            }
        }
        json.put("points", points);
        if (band.model.getMode() != org.jevis.commons.alarm.TemperatureModel.Mode.NONE) {
            Map<String, Object> model = new java.util.LinkedHashMap<>();
            model.put("mode", band.model.getMode().name());
            model.put("r2", band.model.getR2());
            json.put("temperature", model);
        }
        if (!days.isEmpty()) json.put("days", new ArrayList<>(days.values()));
        return json;
    }

    private static JEVisObject findAnalysis(LocalDataSource ds, long id) throws Exception {
        JEVisObject object = ds.getObject(id);
        if (object == null || !ResourceWebNavigation.CLASS_ANALYSIS.equals(object.getJEVisClassName())) return null;
        return object;
    }

    private static Response notFound() {
        return Response.status(Response.Status.NOT_FOUND).entity("Analysis not found").type(MediaType.TEXT_PLAIN).build();
    }

    private static Response json(Object value) throws Exception {
        return Response.ok(MAPPER.writeValueAsString(value)).type(MediaType.APPLICATION_JSON)
                .header("Cache-Control", "no-store").build();
    }

    // ---------------------------------------------------------------- request

    /**
     * Parses the request of {@code POST /data}. Unknown time frames fall back to the default (TODAY), unknown
     * aggregations and manipulations to NONE, an unknown time zone to the time zone of the server.
     *
     * @throws IllegalArgumentException if the body is no JSON object or {@code CUSTOM} has no valid from/to
     */
    /**
     * R12: language of the mark texts of a data request: {@code ?lang=}, else {@code "lang"} of the JSON body, else
     * Accept-Language
     */
    static String dataLanguage(String lang, String body, HttpHeaders headers) {
        if (lang == null || lang.trim().isEmpty()) {
            try {
                JsonNode root = body != null && !body.trim().isEmpty() ? MAPPER.readTree(body) : null;
                JsonNode node = root != null && root.isObject() ? root.get("lang") : null;
                if (node != null && node.isTextual() && !node.asText().trim().isEmpty()) lang = node.asText();
            } catch (Exception e) {
                /* the data request reports invalid JSON itself */
            }
        }
        return WebEdit.language(lang, headers);
    }

    static EvaluationSettings parseSettings(String body) {
        JsonNode root;
        try {
            root = body == null || body.trim().isEmpty() ? MAPPER.createObjectNode() : MAPPER.readTree(body);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid JSON");
        }
        if (root == null || !root.isObject()) throw new IllegalArgumentException("Invalid JSON");

        DateTimeZone zone = DateTimeZone.getDefault();
        String zoneId = text(root, "timeZone");
        if (zoneId != null) {
            try {
                zone = DateTimeZone.forID(zoneId);
            } catch (IllegalArgumentException ex) {
                logger.debug("Unknown time zone {}", zoneId);
            }
        }

        TimeFrame timeFrame = TimeFrame.parse(text(root, "timeFrame"));
        if (timeFrame == null) timeFrame = AnalysisDefinition.DEFAULT_TIME_FRAME;
        String aggregation = text(root, "aggregation");
        EvaluationSettings settings = new EvaluationSettings().setZone(zone).setTimeFrame(timeFrame)
                /* a fixed step or a free interval such as PT17M (item 04 B); an invalid interval is a 400 */
                .setAggregationInterval(AggregationInterval.isIsoText(aggregation)
                        ? AggregationInterval.parse(aggregation)
                        : AggregationInterval.of(enumValue(AggregationPeriod.class, aggregation, AnalysisDefinition.DEFAULT_AGGREGATION)))
                .setManipulation(enumValue(ManipulationMode.class, text(root, "manipulation"), AnalysisDefinition.DEFAULT_MANIPULATION));

        if (timeFrame == TimeFrame.CUSTOM) {
            DateTime from = parseDate(text(root, "from"), zone);
            DateTime to = parseDate(text(root, "to"), zone);
            if (from == null || to == null || to.isBefore(from)) {
                throw new IllegalArgumentException("CUSTOM needs valid from and to");
            }
            settings.setFrom(from).setTo(to);
        }
        return settings;
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String name, E fallback) {
        if (name == null) return fallback;
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static DateTime parseDate(String value, DateTimeZone zone) {
        if (value == null) return null;
        try {
            return new DateTime(value, zone).withZone(zone);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    // ---------------------------------------------------------------- answers

    static Map<String, Object> configJson(long id, String name, Map<String, String> localNames, AnalysisDefinition definition) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", name);
        Map<String, String> names = new TreeMap<>();
        if (localNames != null) {
            localNames.forEach((key, value) -> {
                if (key != null && value != null && !value.trim().isEmpty()) names.put(key, value);
            });
        }
        result.put("names", names);
        result.put("chartsPerScreen", definition.getChartsPerScreen());
        result.put("horizontalPies", definition.getHorizontalPies());
        result.put("horizontalTables", definition.getHorizontalTables());
        result.put("autoSize", definition.isAutoSize());

        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("timeFrame", AnalysisDefinition.DEFAULT_TIME_FRAME.name());
        defaults.put("aggregation", AnalysisDefinition.DEFAULT_AGGREGATION.name());
        defaults.put("manipulation", AnalysisDefinition.DEFAULT_MANIPULATION.name());
        result.put("defaults", defaults);

        List<Map<String, Object>> charts = new ArrayList<>();
        for (ChartDefinition chart : definition.getCharts()) {
            charts.add(chartConfigJson(chart));
        }
        result.put("charts", charts);
        return result;
    }

    /**
     * @return the configuration of one chart (also used for the Chart widgets of dashboards)
     */
    static Map<String, Object> chartConfigJson(ChartDefinition chart) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("id", chart.getId());
        c.put("name", chart.getName());
        c.put("type", chart.getType() != null ? chart.getType().name() : null);
        c.put("minFractionDigits", chart.getMinFractionDigits());
        c.put("maxFractionDigits", chart.getMaxFractionDigits());
        c.put("height", finite(chart.getHeight()));
        c.put("orientation", chart.getOrientation());
        c.put("fixYAxisToZero", chart.isFixYAxisToZero());
        c.put("xAxisTitle", chart.getXAxisTitle());
        c.put("yAxisTitle", chart.getYAxisTitle());
        c.put("groupingInterval", finite(chart.getGroupingInterval()));
        c.put("colorMapping", chart.getColorMapping());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RowDefinition row : chart.getRows()) {
            rows.add(rowConfigJson(row));
        }
        c.put("rows", rows);
        return c;
    }

    static Map<String, Object> rowConfigJson(RowDefinition row) {
        boolean readable = Boolean.TRUE.equals(row.getReadable());
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("key", row.getKey());
        r.put("objectId", row.getObjectId());
        r.put("attribute", row.getAttribute());
        r.put("name", readable ? row.getDisplayName() : null);
        r.put("color", row.getColor());
        r.put("axis", row.getAxis());
        r.put("chartType", row.getChartType() != null ? row.getChartType().name() : AnalysisChartType.DEFAULT.name());
        r.put("unit", readable ? row.getUnitDisplay() : null);
        r.put("decimalDigits", row.getDecimalDigits());
        r.put("calculation", row.isCalculation());
        r.put("bubbleType", row.getBubbleType());
        r.put("readable", readable);
        /* tender point 03: relative time reference (legend hint in the web app) */
        if (!row.getTimeOffset().isZero()) r.put("timeOffset", timeOffsetJson(row.getTimeOffset()));
        /* marks of values with estimated shares (tag, grey italic) only when switched on for the row */
        if (row.isShowEstimated()) r.put("showEstimated", true);
        return r;
    }

    /** {@code {"amount", "unit"}} of a row's time offset, null when the row has none. */
    static Map<String, Object> timeOffsetJson(TimeOffset offset) {
        if (offset == null || offset.isZero()) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("amount", offset.getAmount());
        m.put("unit", offset.getUnit().name());
        return m;
    }

    /**
     * The notes of the rows (W4.4): for every row that is not part of a pie chart the notes of its "Data Notes"
     * objects in the resolved time frame (empty for rows the user may not read). Errors only leave the notes empty.
     *
     * @param editInfo filled with {@code rowClass, canAddNote, canEnter} by row key, for every row (stage E1)
     * @return notes by row key
     */
    static Map<String, List<Map<String, Object>>> notes(SQLDataSource sql, AnalysisDefinition definition,
                                                                AnalysisResult result,
                                                                Map<String, Map<String, Object>> editInfo) {
        Map<String, List<Map<String, Object>>> notes = new HashMap<>();
        Map<String, RowStatus> status = new HashMap<>();
        Map<String, RowResult> rowResults = new HashMap<>();
        for (ChartResult chart : result.getCharts()) {
            for (RowResult row : chart.getRows()) {
                status.put(row.getKey(), row.getStatus());
                rowResults.put(row.getKey(), row);
            }
        }
        ResourceWebCorrections.Markers markers = new ResourceWebCorrections.Markers(sql);
        ResourceWebModules.Lookup lookup = null;
        Set<String> cleanDataClasses = null;
        ResourceWebRegisters.Classes classes = null;
        WebEdit.Rights rights = WebEdit.sqlRights(sql.getUserManager());
        ResourceWebNotes.Samples samples = ResourceWebNotes.sqlSamples(sql);
        AreaRules areas = null;
        WebObjects.Env mergeEnv = null;
        for (ChartDefinition chart : definition.getCharts()) {
            for (RowDefinition row : chart.getRows()) {
                if (row.getKey() == null) continue;
                Map<String, Object> info = new LinkedHashMap<>();
                info.put("rowClass", null);
                info.put("canAddNote", false);
                info.put("canEnter", false);
                editInfo.put(row.getKey(), info);
                boolean pie = isPie(chart, row);
                List<Map<String, Object>> rowNotes = new ArrayList<>();
                if (!pie) notes.put(row.getKey(), rowNotes);
                if (!Boolean.TRUE.equals(row.getReadable()) || status.get(row.getKey()) == RowStatus.NO_PERMISSION) {
                    continue;
                }
                try {
                    if (lookup == null) {
                        lookup = ResourceWebModules.lookup(sql);
                        classes = ResourceWebRegisters.Classes.fromCache();
                        cleanDataClasses = classes.withHeirs(ResourceWebNotes.CLASS_CLEAN_DATA);
                    }
                    JsonObject object = lookup.readable(row.getObjectId());
                    if (object == null) continue;
                    info.put("rowClass", object.getJevisClass());
                    /* R07: readable names of the source keys of a merged series' marks */
                    if (mergeEnv == null) mergeEnv = new WebObjectsSql(sql, false);
                    Map<String, String> sourceLabels = WebMerges.labelsOfRow(mergeEnv, object.getId());
                    if (!sourceLabels.isEmpty()) info.put("sourceLabels", sourceLabels);
                    if (areas == null) areas = AreaRules.of(sql);
                    info.put("canAddNote", ResourceWebNotes.canAddNote(
                            ResourceWebNotes.notesTarget(row.getObjectId(), lookup, classes), rights, areas));
                    info.put("canEnter", WebEdit.canEnter(object, rights));
                    if (pie || result.getFrom() == null || result.getTo() == null) continue;
                    rowNotes.addAll(ResourceWebNotes.rowNotes(row.getObjectId(), result.getFrom(), result.getTo(),
                            lookup, cleanDataClasses, samples, rights));
                    /* R11: corrected values of the row (or of the raw row of clean data) in the period */
                    List<Long> corrected = markers.corrected(row.getObjectId(),
                            ResourceWebCorrections.millis(rowResults.get(row.getKey())),
                            result.getFrom().getMillis(), result.getTo().getMillis());
                    if (!corrected.isEmpty()) info.put("corrected", corrected);
                } catch (Exception ex) {
                    logger.warn("Could not load the notes of row {}", row.getKey(), ex);
                }
            }
        }
        return notes;
    }

    /**
     * @return true for rows shown as pie (the chart is a pie chart or the row is drawn as pie)
     */
    static boolean isPie(ChartDefinition chart, RowDefinition row) {
        return chart.getType() == AnalysisChartType.PIE || row.getChartType() == AnalysisChartType.PIE;
    }

    static Map<String, Object> dataJson(AnalysisResult analysisResult) {
        return dataJson(analysisResult, Collections.emptyMap());
    }

    /**
     * @param notes notes by row key; rows without entry (pie rows) get no {@code notes}
     */
    static Map<String, Object> dataJson(AnalysisResult analysisResult, Map<String, List<Map<String, Object>>> notes) {
        return dataJson(analysisResult, notes, Collections.emptyMap());
    }

    /**
     * @param notes      notes by row key; rows without entry (pie rows) get no {@code notes}
     * @param editInfo {@code rowClass, canAddNote, canEnter} by row key (stage E1), added to the rows
     */
    static Map<String, Object> dataJson(AnalysisResult analysisResult, Map<String, List<Map<String, Object>>> notes,
                                        Map<String, Map<String, Object>> editInfo) {
        return dataJson(analysisResult, notes, editInfo, null);
    }

    /**
     * @param language language of the mark texts (R12), null for English
     */
    static Map<String, Object> dataJson(AnalysisResult analysisResult, Map<String, List<Map<String, Object>>> notes,
                                        Map<String, Map<String, Object>> editInfo, String language) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("from", analysisResult.getFrom() != null ? analysisResult.getFrom().toString() : null);
        result.put("to", analysisResult.getTo() != null ? analysisResult.getTo().toString() : null);
        List<Map<String, Object>> charts = new ArrayList<>();
        for (ChartResult chart : analysisResult.getCharts()) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("id", chart.getId());
            List<Map<String, Object>> rows = new ArrayList<>();
            for (RowResult row : chart.getRows()) {
                Map<String, Object> r = rowDataJson(row, language);
                List<Map<String, Object>> rowNotes = notes.get(row.getKey());
                if (rowNotes != null) r.put("notes", rowNotes);
                Map<String, Object> info = editInfo.get(row.getKey());
                if (info != null) r.putAll(info);
                rows.add(r);
            }
            c.put("rows", rows);
            /* item 04 C: formula columns, same shape as a row plus id, name, color, formula */
            List<Map<String, Object>> formulas = new ArrayList<>();
            for (FormulaColumnResult formula : chart.getFormulas()) {
                formulas.add(formulaDataJson(formula, language));
            }
            c.put("formulas", formulas);
            charts.add(c);
        }
        result.put("charts", charts);
        return result;
    }

    static Map<String, Object> rowDataJson(RowResult row) {
        return rowDataJson(row, null);
    }

    /**
     * Item 04 C: one formula column of the data answer ({@code key} = {@code <chartId>-<id>})
     */
    static Map<String, Object> formulaDataJson(FormulaColumnResult formula, String language) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("key", formula.getKey());
        f.put("id", formula.getId());
        f.put("name", formula.getName());
        f.put("formula", true);
        f.put("color", formula.getColor() != null ? WebColor.toHex(formula.getColor(), null) : null);
        f.putAll(rowDataJson(formula, language));
        return f;
    }

    /**
     * @param language language of the mark texts (R12), null for English
     */
    static Map<String, Object> rowDataJson(RowResult row, String language) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("key", row.getKey());
        r.put("status", row.getStatus() != null ? row.getStatus().name() : RowStatus.ERROR.name());
        r.put("message", row.getMessage());
        r.put("unit", row.getUnit());
        /* pie rows are loaded without aggregation (like the Control Center): only their value is sent, not the raw
           samples (which can be several MB for a year) */
        Double pieValue = finite(row.getPieValue());
        if (pieValue != null) r.put("pieValue", pieValue);
        List<Object[]> samples = new ArrayList<>();
        /* R12: values and marks of the shown values for the estimated share of the statistics */
        List<Double> shownValues = new ArrayList<>();
        List<ValueMarks> shownMarks = new ArrayList<>();
        if (row.getSamples() != null && row.getPieValue() == null) {
            for (ChartSample sample : row.getSamples()) {
                Object value = sample.getValue();
                if (value instanceof Number) {
                    value = finite(((Number) value).doubleValue());
                } else if (value != null && !(value instanceof String)) {
                    value = value.toString();
                }
                ValueMarks marks = ValueMarks.of(sample.getNote());
                Map<String, Object> mark = marks.toJson(language);
                samples.add(mark != null ? new Object[]{sample.getMillis(), value, sample.getNote(), mark}
                        : new Object[]{sample.getMillis(), value, sample.getNote()});
                if (value instanceof Double) {
                    shownValues.add((Double) value);
                    shownMarks.add(marks);
                }
            }
        }
        r.put("samples", samples);
        RowStatistics stats = row.getStats();
        if (stats != null) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("min", finite(stats.getMin()));
            s.put("max", finite(stats.getMax()));
            s.put("avg", finite(stats.getAvg()));
            s.put("sum", finite(stats.getSum()));
            s.put("count", stats.getCount());
            /* item 04 C: value at the first/last timestamp with a value */
            s.put("first", finite(stats.getFirst()));
            s.put("firstTs", stats.getFirstTs());
            s.put("last", finite(stats.getLast()));
            s.put("lastTs", stats.getLastTs());
            double est = estimatedShare(shownValues, shownMarks);
            if (est > 0) s.put("est", est);
            r.put("stats", s);
        } else {
            r.put("stats", null);
        }
        return r;
    }

    /**
     * R12: the value-weighted estimated share (0-1, three decimals) of the shown values
     */
    static double estimatedShare(List<Double> values, List<ValueMarks> marks) {
        if (marks.isEmpty()) return 0;
        ValueMarks combined = ValueMarks.combine(values, marks);
        return Math.round(combined.getEstimatedShare() * 1000) / 1000d;
    }

    /**
     * @return the value or {@code null} for NaN and infinity (not valid in JSON)
     */
    static Double finite(Double value) {
        return value == null || value.isNaN() || value.isInfinite() ? null : value;
    }
}
