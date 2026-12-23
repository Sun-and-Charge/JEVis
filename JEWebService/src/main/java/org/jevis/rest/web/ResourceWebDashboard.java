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
import org.jevis.api.*;
import org.jevis.commons.chart.AnalysisChartType;
import org.jevis.commons.chart.AnalysisDefinition;
import org.jevis.commons.chart.ChartDefinition;
import org.jevis.commons.chart.EvaluationSettings;
import org.jevis.commons.chart.RowDefinition;
import org.jevis.commons.chart.RowResult;
import org.jevis.commons.chart.RowStatus;
import org.jevis.commons.dashboard.*;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.local.LocalDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import javax.security.sasl.AuthenticationException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Dashboards for the web app (see docs/WEB-API.md): the configuration of a dashboard, the values of its widgets for a
 * time frame, its background image and the images of Image widgets. Editing (stage E4) is in
 * {@link ResourceWebEditDashboard}.
 * <p>
 * The dashboard is read and evaluated by the headless core {@code org.jevis.commons.dashboard} on a read-only
 * {@link LocalDataSource} with the rights of the logged-in user. Dashboards and objects the user may not read answer
 * 404 (like those that do not exist).
 */
@Path("/JEWebService/v1/web")
public class ResourceWebDashboard {

    static final String FILE_ATTRIBUTE = "File";
    private static final Logger logger = LogManager.getLogger(ResourceWebDashboard.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @GET
    @Path("dashboards/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response config(@Context HttpHeaders httpHeaders, @PathParam("id") long id) {
        /* with what the editor needs (stage E4): version, rights, directory, canEnter per widget */
        return WebEdit.runSql(httpHeaders, "read dashboard " + id,
                (sql, store) -> ResourceWebEditDashboard.config(store, ResourceWebEditDashboard.sqlEngine(sql), id));
    }

    @POST
    @Path("dashboards/{id}/data")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response data(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("lang") String lang,
                         String body) {
        String language = ResourceWebAnalysis.dataLanguage(lang, body, httpHeaders);
        DashboardRequest request;
        try {
            request = parseRequest(body);
        } catch (IllegalArgumentException ex) {
            return Response.status(Response.Status.BAD_REQUEST).entity(ex.getMessage()).type(MediaType.TEXT_PLAIN).build();
        }

        SQLDataSource sql = null;
        try {
            sql = new SQLDataSource(httpHeaders::getRequestHeader);
            LocalDataSource ds = new LocalDataSource(sql);
            JEVisObject dashboard = findDashboard(ds, id);
            if (dashboard == null) return notFound("Dashboard not found");
            DashboardDefinition definition = new DashboardReader().read(dashboard);
            DashboardResult result = new DashboardEvaluator(ds).evaluate(dashboard, definition, request);
            Map<String, Object> data = dataJson(result, language);
            addCorrected(sql, definition, result, data);
            addWidgetExtras(WebEdit.sqlStore(sql), definition, result, data, DateTime.now(), language);
            return json(data);
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (IllegalArgumentException ex) {
            return Response.status(Response.Status.BAD_REQUEST).entity(ex.getMessage()).type(MediaType.TEXT_PLAIN).build();
        } catch (Exception ex) {
            logger.error("Could not evaluate dashboard {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(sql);
        }
    }

    /**
     * {@code POST /web/dashboards/{id}/history?uuid=&key=} with a W2 data request (tender point 06, history popup):
     * the analysis data answer of one row of a widget over the requested period, read from the <b>stored</b> dashboard,
     * so a calculation row keeps its calculation (the client cannot send a calculation id). Same rights as the
     * dashboard data: the dashboard must be readable, rows the user may not read come back as "noPermission".
     */
    @POST
    @Path("dashboards/{id}/history")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response history(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("uuid") Integer uuid,
                            @QueryParam("key") String key, @QueryParam("lang") String lang, String body) {
        if (uuid == null || key == null || key.isEmpty()) {
            return Response.status(Response.Status.BAD_REQUEST).entity("uuid and key are required").type(MediaType.TEXT_PLAIN).build();
        }
        String language = ResourceWebAnalysis.dataLanguage(lang, body, httpHeaders);
        EvaluationSettings settings;
        try {
            settings = ResourceWebAnalysis.parseSettings(body);
        } catch (IllegalArgumentException ex) {
            return Response.status(Response.Status.BAD_REQUEST).entity(ex.getMessage()).type(MediaType.TEXT_PLAIN).build();
        }
        SQLDataSource sql = null;
        try {
            sql = new SQLDataSource(httpHeaders::getRequestHeader);
            LocalDataSource ds = new LocalDataSource(sql);
            JEVisObject dashboard = findDashboard(ds, id);
            if (dashboard == null) return notFound("Dashboard not found");
            AnalysisDefinition definition = historyDefinition(new DashboardReader().read(dashboard), uuid, key);
            if (definition == null) return notFound("Row not found");
            return json(ResourceWebEditAnalysis.sqlEngine(sql).data(definition, null, settings, language));
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (IllegalArgumentException ex) {
            return Response.status(Response.Status.BAD_REQUEST).entity(ex.getMessage()).type(MediaType.TEXT_PLAIN).build();
        } catch (Exception ex) {
            logger.error("Could not load the history of dashboard {} widget {}", id, uuid, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(sql);
        }
    }

    /**
     * @return a one-chart line analysis with the stored row {@code key} of widget {@code uuid} (its calculation, unit
     * and time offset kept; the widget's own aggregation, manipulation, fixed interval and forced period dropped,
     * the request decides), null if there is no such row
     */
    static AnalysisDefinition historyDefinition(DashboardDefinition dashboard, int uuid, String key) {
        WidgetDefinition widget = dashboard != null ? dashboard.findWidget(uuid) : null;
        if (widget == null) return null;
        RowDefinition row = null;
        for (RowDefinition r : widget.getRows()) {
            if (key.equals(r.getKey())) {
                row = r;
                break;
            }
        }
        if (row == null) return null;
        row.setAggregation(null);
        row.setManipulation(null);
        row.setIntervalEnabled(false);
        row.setChartType(AnalysisChartType.LINE);
        /* the key of the popup's own one-chart config (web history.ts historyKey) */
        row.setKey("0-" + row.getObjectId() + "-" + row.getAttribute());
        ChartDefinition chart = new ChartDefinition();
        chart.setId(0);
        chart.setName(row.getName() != null ? row.getName() : "");
        chart.setType(AnalysisChartType.LINE);
        chart.setRows(new ArrayList<>(Collections.singletonList(row)));
        AnalysisDefinition definition = new AnalysisDefinition();
        definition.setCharts(new ArrayList<>(Collections.singletonList(chart)));
        return definition;
    }

    @GET
    @Path("dashboards/{id}/background")
    public Response background(@Context HttpHeaders httpHeaders, @PathParam("id") long id) {
        SQLDataSource sql = null;
        try {
            sql = new SQLDataSource(httpHeaders::getRequestHeader);
            JEVisObject dashboard = findDashboard(new LocalDataSource(sql), id);
            if (dashboard == null) return notFound("Dashboard not found");
            return image(latestFile(dashboard.getAttribute(DashboardReader.BACKGROUND_ATTRIBUTE)));
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not read the background of dashboard {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(sql);
        }
    }

    /**
     * The image of an object for Image widgets: the latest sample of its attribute "File" (as in the Control Center),
     * otherwise of the first file attribute that holds an image.
     */
    @GET
    @Path("objects/{id}/image")
    public Response objectImage(@Context HttpHeaders httpHeaders, @PathParam("id") long id) {
        SQLDataSource sql = null;
        try {
            sql = new SQLDataSource(httpHeaders::getRequestHeader);
            JEVisObject object = new LocalDataSource(sql).getObject(id);
            if (object == null) return notFound("Image not found");
            byte[] bytes = latestFile(object.getAttribute(FILE_ATTRIBUTE));
            if (contentType(bytes) == null) {
                bytes = null;
                for (JEVisAttribute attribute : object.getAttributes()) {
                    if (FILE_ATTRIBUTE.equals(attribute.getName())) continue;
                    try {
                        if (attribute.getPrimitiveType() != JEVisConstants.PrimitiveType.FILE) continue;
                    } catch (Exception e) {
                        continue;
                    }
                    byte[] candidate = latestFile(attribute);
                    if (contentType(candidate) != null) {
                        bytes = candidate;
                        break;
                    }
                }
            }
            return image(bytes);
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not read the image of object {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(sql);
        }
    }

    /**
     * The video of a Video widget (tender point 05): the latest sample of the attribute "File" of a readable object,
     * MP4 or WebM by content, streamed from the file directory with single byte ranges.
     */
    @GET
    @Path("objects/{id}/video")
    public Response objectVideo(@Context HttpHeaders httpHeaders, @PathParam("id") long id,
                                @HeaderParam("Range") String rangeHeader) {
        SQLDataSource sql = null;
        java.io.File file;
        try {
            sql = new SQLDataSource(httpHeaders::getRequestHeader);
            WebEdit.Store store = WebEdit.sqlStore(sql);
            if (WebEdit.readable(store, id) == null) return notFound("Video not found");
            org.jevis.commons.ws.json.JsonSample sample = store.latest(id, FILE_ATTRIBUTE);
            file = sample != null ? ResourceWebAlarms.sampleFilePath(org.jevis.commons.ws.sql.Config.getFileDir(), id,
                    FILE_ATTRIBUTE, sample) : null;
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not read the video of object {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(sql);
        }
        try {
            return video(file, rangeHeader);
        } catch (Exception ex) {
            logger.error("Could not send the video of object {}", id, ex);
            return Response.serverError().build();
        }
    }

    /**
     * @return the video file (200 or 206 for a single range, 416 if the range cannot be satisfied), 404 if it is
     * missing or no MP4/WebM
     */
    static Response video(java.io.File file, String rangeHeader) throws Exception {
        if (file == null) return notFound("Video not found");
        byte[] head = new byte[64];
        int read;
        try (java.io.InputStream in = new java.io.FileInputStream(file)) {
            read = in.readNBytes(head, 0, head.length);
        }
        String type = videoType(java.util.Arrays.copyOf(head, read));
        if (type == null) return notFound("Video not found");
        long length = file.length();
        long[] range = range(rangeHeader, length);
        if (range == UNSATISFIABLE) {
            return Response.status(416).header("Content-Range", "bytes */" + length)
                    .header("Accept-Ranges", "bytes").build();
        }
        long start = range != null ? range[0] : 0L;
        long end = range != null ? range[1] : length - 1;
        long count = Math.max(0L, end - start + 1);
        jakarta.ws.rs.core.StreamingOutput body = output -> {
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "r")) {
                raf.seek(start);
                byte[] buffer = new byte[64 * 1024];
                long left = count;
                while (left > 0) {
                    int n = raf.read(buffer, 0, (int) Math.min(buffer.length, left));
                    if (n < 0) break;
                    output.write(buffer, 0, n);
                    left -= n;
                }
            }
        };
        Response.ResponseBuilder builder = Response.status(range != null ? 206 : 200).entity(body).type(type)
                .header("Accept-Ranges", "bytes")
                .header("Content-Length", count)
                /* video is compressed already; "identity" keeps Jersey's EncodingFilter from gzipping the body while
                   Content-Length gives the uncompressed size (the client would wait for missing bytes) */
                .header("Content-Encoding", "identity")
                .header("Cache-Control", "private, max-age=300")
                .header("X-Content-Type-Options", "nosniff");
        if (range != null) builder.header("Content-Range", "bytes " + start + "-" + end + "/" + length);
        return builder.build();
    }

    static final long[] UNSATISFIABLE = new long[]{-1L, -1L};

    /**
     * A single byte range of a {@code Range} header ({@code bytes=a-b}, {@code a-}, {@code -n}).
     *
     * @return {@code {start, end}} (inclusive), null to send the whole file (no, invalid or several ranges),
     * {@link #UNSATISFIABLE} if the range starts after the end of the file
     */
    static long[] range(String header, long length) {
        if (header == null) return null;
        String value = header.trim();
        if (!value.toLowerCase(Locale.ROOT).startsWith("bytes=")) return null;
        value = value.substring(6).trim();
        if (value.isEmpty() || value.contains(",")) return null;
        int dash = value.indexOf('-');
        if (dash < 0) return null;
        String first = value.substring(0, dash).trim();
        String last = value.substring(dash + 1).trim();
        try {
            if (first.isEmpty()) {
                if (last.isEmpty()) return null;
                long suffix = Long.parseLong(last);
                if (suffix <= 0 || length == 0) return UNSATISFIABLE;
                return new long[]{Math.max(0L, length - suffix), length - 1};
            }
            long start = Long.parseLong(first);
            long end = last.isEmpty() ? Long.MAX_VALUE : Long.parseLong(last);
            if (start < 0 || end < start) return null;
            if (start >= length) return UNSATISFIABLE;
            return new long[]{start, Math.min(end, length - 1)};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * @return {@code video/mp4} (ISO BMFF with an MP4 brand) or {@code video/webm} (EBML with DocType webm) by the
     * first bytes, null otherwise
     */
    static String videoType(byte[] b) {
        if (b == null || b.length < 12) return null;
        if (b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            String brand = new String(b, 8, 4, StandardCharsets.ISO_8859_1);
            if (brand.startsWith("mp4") || brand.startsWith("iso") || brand.equals("avc1") || brand.startsWith("M4V")
                    || brand.equals("dash") || brand.equals("mmp4")) {
                return "video/mp4";
            }
            return null;
        }
        if ((b[0] & 0xff) == 0x1a && (b[1] & 0xff) == 0x45 && (b[2] & 0xff) == 0xdf && (b[3] & 0xff) == 0xa3) {
            String head = new String(b, 0, Math.min(b.length, 64), StandardCharsets.ISO_8859_1);
            return head.contains("webm") ? "video/webm" : null;
        }
        return null;
    }

    private static JEVisObject findDashboard(LocalDataSource ds, long id) throws Exception {
        JEVisObject object = ds.getObject(id);
        if (object == null || !DashboardReader.DASHBOARD_CLASS.equals(object.getJEVisClassName())) return null;
        return object;
    }

    private static byte[] latestFile(JEVisAttribute attribute) {
        try {
            if (attribute == null || !attribute.hasSample()) return null;
            JEVisSample sample = attribute.getLatestSample();
            JEVisFile file = sample != null ? sample.getValueAsFile() : null;
            return file != null ? file.getBytes() : null;
        } catch (Exception e) {
            logger.debug("Could not read file of attribute {}", attribute, e);
            return null;
        }
    }

    /**
     * Images only (by their content, not their file name); SVG gets a restrictive content security policy.
     */
    static Response image(byte[] bytes) {
        String type = contentType(bytes);
        if (type == null) return notFound("Image not found");
        Response.ResponseBuilder builder = Response.ok(bytes).type(type)
                .header("Cache-Control", "private, max-age=300")
                .header("X-Content-Type-Options", "nosniff");
        if ("image/svg+xml".equals(type)) {
            builder.header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox");
        }
        return builder.build();
    }

    /**
     * @return the image type of the bytes or {@code null} if they are no image (PNG, JPEG, GIF, BMP, WebP, SVG)
     */
    static String contentType(byte[] b) {
        if (b == null || b.length < 4) return null;
        if ((b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "image/png";
        if ((b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) return "image/jpeg";
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') return "image/gif";
        if (b[0] == 'B' && b[1] == 'M') return "image/bmp";
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "image/webp";
        String head = new String(b, 0, Math.min(b.length, 1024), StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
        if (head.startsWith("﻿")) head = head.substring(1);
        if ((head.startsWith("<?xml") || head.startsWith("<svg") || head.startsWith("<!--")) && head.contains("<svg")) {
            return "image/svg+xml";
        }
        return null;
    }

    private static Response notFound(String message) {
        return Response.status(Response.Status.NOT_FOUND).entity(message).type(MediaType.TEXT_PLAIN).build();
    }

    private static Response json(Object value) throws Exception {
        return Response.ok(MAPPER.writeValueAsString(value)).type(MediaType.APPLICATION_JSON)
                .header("Cache-Control", "no-store").build();
    }

    // ---------------------------------------------------------------- request

    /**
     * Parses the request of {@code POST /data}. An unknown time zone falls back to the time zone of the server, an
     * unknown time frame to the one of the dashboard.
     *
     * @throws IllegalArgumentException if the body is no JSON object, {@code date} is invalid or {@code CUSTOM} has no
     *                                  valid from/to
     */
    static DashboardRequest parseRequest(String body) {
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
        DashboardRequest request = new DashboardRequest().setZone(zone).setTimeFrame(text(root, "timeFrame"));
        String date = text(root, "date");
        if (date != null) {
            DateTime parsed = parseDate(date, zone);
            if (parsed == null) throw new IllegalArgumentException("Invalid date");
            request.setDate(parsed);
        }
        if (DashboardTimeFrames.CUSTOM.equals(request.getTimeFrame())) {
            DateTime from = parseDate(text(root, "from"), zone);
            DateTime to = parseDate(text(root, "to"), zone);
            if (from == null || to == null || to.isBefore(from)) {
                throw new IllegalArgumentException("CUSTOM needs valid from and to");
            }
            request.setFrom(from).setTo(to);
        }
        return request;
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node == null || node.isNull() ? null : node.asText();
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

    static Map<String, Object> configJson(long id, String name, Map<String, String> localNames, DashboardDefinition definition,
                                          List<DashboardTimeFrames.Option> options) {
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
        result.put("width", finite(definition.getWidth()));
        result.put("height", finite(definition.getHeight()));
        Object zoom = definition.getZoomValue();
        result.put("zoom", zoom instanceof Double ? finite((Double) zoom) : zoom);
        Map<String, Object> background = new LinkedHashMap<>();
        background.put("color", definition.getBackgroundColor());
        background.put("image", definition.isBackgroundImage());
        background.put("mode", definition.getBackgroundMode());
        result.put("background", background);
        result.put("updateRate", definition.getUpdateRate());
        result.put("timeFrame", definition.getTimeFrame());
        List<Map<String, Object>> timeFrames = new ArrayList<>();
        for (DashboardTimeFrames.Option option : options) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("id", option.getId());
            if (option.isCustom()) t.put("name", option.getName());
            t.put("custom", option.isCustom());
            timeFrames.add(t);
        }
        result.put("timeFrames", timeFrames);

        List<Map<String, Object>> widgets = new ArrayList<>();
        for (WidgetDefinition widget : definition.getWidgets()) {
            widgets.add(widgetJson(widget));
        }
        result.put("widgets", widgets);
        return result;
    }

    private static Map<String, Object> widgetJson(WidgetDefinition widget) {
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("uuid", String.valueOf(widget.getUuid()));
        w.put("type", widget.getType());
        w.put("x", finite(widget.getX()));
        w.put("y", finite(widget.getY()));
        w.put("width", finite(widget.getWidth()));
        w.put("height", finite(widget.getHeight()));
        w.put("layer", widget.getLayer());
        w.put("title", widget.getTitle());
        w.put("tooltip", widget.getTooltip());
        Map<String, Object> style = new LinkedHashMap<>();
        style.put("background", widget.getBackground());
        style.put("fontColor", widget.getFontColor());
        style.put("fontSize", finite(widget.getFontSize()));
        style.put("fontWeight", widget.getFontWeight());
        style.put("italic", widget.isItalic());
        style.put("underline", widget.isUnderline());
        style.put("titlePosition", widget.getTitlePosition());
        style.put("borderSize", finite(widget.getBorderSize()));
        style.put("borderColor", widget.getBorderColor());
        style.put("cornerRadius", finite(widget.getCornerRadius()));
        style.put("shadow", widget.isShadow());
        w.put("style", style);
        w.put("decimals", widget.getDecimals());
        w.put("decimalsAuto", widget.isDecimalsAuto());
        w.put("showValue", widget.isShowValue());
        w.put("showEstimated", widget.isShowEstimated());
        w.put("timeFrame", widget.getTimeFrame());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RowDefinition row : widget.getRows()) rows.add(ResourceWebAnalysis.rowConfigJson(row));
        w.put("rows", rows);
        ChartDefinition chart = WidgetDefinition.TYPE_CHART.equals(widget.getType()) ? widget.getChart() : null;
        w.put("chart", chart != null ? ResourceWebAnalysis.chartConfigJson(chart) : null);
        w.put("config", sanitize(widget.getConfig()));
        return w;
    }

    /**
     * @return a copy with non-finite numbers replaced by {@code null} (not valid in JSON)
     */
    @SuppressWarnings("unchecked")
    static Object sanitize(Object value) {
        if (value instanceof Double) return finite((Double) value);
        if (value instanceof Float) return finite(((Float) value).doubleValue());
        if (value instanceof Map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            ((Map<String, Object>) value).forEach((k, v) -> copy.put(k, sanitize(v)));
            return copy;
        }
        if (value instanceof List) {
            List<Object> copy = new ArrayList<>();
            for (Object item : (List<Object>) value) copy.add(sanitize(item));
            return copy;
        }
        return value;
    }

    static Map<String, Object> dataJson(DashboardResult dashboardResult) {
        return dataJson(dashboardResult, null);
    }

    /**
     * @param language language of the mark texts (R12), null for English
     */
    static Map<String, Object> dataJson(DashboardResult dashboardResult, String language) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("timeFrame", dashboardResult.getTimeFrame());
        result.put("from", string(dashboardResult.getFrom()));
        result.put("to", string(dashboardResult.getTo()));
        result.put("previous", string(dashboardResult.getPrevious()));
        result.put("next", string(dashboardResult.getNext()));
        Map<String, Object> widgets = new LinkedHashMap<>();
        dashboardResult.getWidgets().forEach((uuid, widget) -> widgets.put(uuid, widgetDataJson(widget, language)));
        result.put("widgets", widgets);
        return result;
    }

    /**
     * R11: {@code corrected: [ms]} of the series rows of chart widgets (raw rows and the raw rows of clean data)
     */
    @SuppressWarnings("unchecked")
    static void addCorrected(SQLDataSource sql, DashboardDefinition definition, DashboardResult result,
                             Map<String, Object> data) {
        try {
            ResourceWebCorrections.Markers markers = new ResourceWebCorrections.Markers(sql);
            Map<String, Object> widgets = (Map<String, Object>) data.get("widgets");
            if (widgets == null || definition.getWidgets() == null) return;
            for (org.jevis.commons.dashboard.WidgetDefinition widget : definition.getWidgets()) {
                DashboardResult.WidgetResult widgetResult = result.getWidgets().get(String.valueOf(widget.getUuid()));
                Object json = widgets.get(String.valueOf(widget.getUuid()));
                if (widgetResult == null || widgetResult.getKind() != DashboardResult.WidgetResult.Kind.SERIES
                        || !(json instanceof Map) || widget.getRows() == null) continue;
                if (widgetResult.getFrom() == null || widgetResult.getTo() == null) continue;
                Map<String, Long> objects = new HashMap<>();
                for (org.jevis.commons.chart.RowDefinition row : widget.getRows()) {
                    if (row.getKey() != null) objects.put(row.getKey(), row.getObjectId());
                }
                Map<String, RowResult> rowResults = new HashMap<>();
                for (RowResult row : widgetResult.getRows()) rowResults.put(row.getKey(), row);
                Object rows = ((Map<String, Object>) json).get("rows");
                if (!(rows instanceof List)) continue;
                for (Object r : (List<Object>) rows) {
                    if (!(r instanceof Map)) continue;
                    Map<String, Object> rowJson = (Map<String, Object>) r;
                    Long objectId = objects.get(String.valueOf(rowJson.get("key")));
                    if (objectId == null) continue;
                    List<Long> corrected = markers.corrected(objectId,
                            ResourceWebCorrections.millis(rowResults.get(String.valueOf(rowJson.get("key")))),
                            widgetResult.getFrom().getMillis(), widgetResult.getTo().getMillis());
                    if (!corrected.isEmpty()) rowJson.put("corrected", corrected);
                }
            }
        } catch (Exception e) {
            logger.warn("Could not mark the corrected values of the dashboard", e);
        }
    }

    /**
     * What the dashboard evaluator does not answer: the task lists of Tasks widgets (tender point 05), the
     * {@code faults} of the value rows and the places of Map widgets (tender point 06). Used by the data request and
     * the editor preview.
     */
    static void addWidgetExtras(WebEdit.Store store, DashboardDefinition definition, DashboardResult result,
                                Map<String, Object> data, DateTime now, String language) {
        addTasks(store, definition, result, data, now);
        WebFaults.States states = new WebFaults.States(store, now);
        WebFaults.addFaults(store, definition, result, data, states, language);
        WebMap.addMap(store, definition, result, data, states, org.jevis.commons.ws.sql.Config.getTilesFile());
    }

    /**
     * Tender point 05: {@code tasks: {items, total}} of the Tasks widgets (independent of the time frame)
     */
    @SuppressWarnings("unchecked")
    static void addTasks(WebEdit.Store store, DashboardDefinition definition, DashboardResult result,
                         Map<String, Object> data, DateTime now) {
        Map<String, Object> widgets = (Map<String, Object>) data.get("widgets");
        if (widgets == null || definition.getWidgets() == null) return;
        for (WidgetDefinition widget : definition.getWidgets()) {
            if (!WidgetDefinition.TYPE_TASKS.equals(widget.getType())) continue;
            try {
                Map<String, Object> w = new LinkedHashMap<>();
                w.put("from", string(result.getFrom()));
                w.put("to", string(result.getTo()));
                w.put("tasks", WebTasks.list(store, WebTasks.Query.of(widget.getConfig()), now));
                widgets.put(String.valueOf(widget.getUuid()), w);
            } catch (Exception e) {
                logger.error("Could not list the tasks of widget {}", widget.getUuid(), e);
            }
        }
    }

    private static Map<String, Object> widgetDataJson(DashboardResult.WidgetResult widget, String language) {
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("from", string(widget.getFrom()));
        w.put("to", string(widget.getTo()));
        if (widget.getKind() == DashboardResult.WidgetResult.Kind.ALARMS) {
            w.put("alarmCount", widget.getAlarmCount());
            return w;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RowResult row : widget.getRows()) {
            Map<String, Object> r;
            if (widget.getKind() == DashboardResult.WidgetResult.Kind.SERIES) {
                r = ResourceWebAnalysis.rowDataJson(row, language);
            } else {
                r = new LinkedHashMap<>();
                r.put("key", row.getKey());
                r.put("status", row.getStatus() != null ? row.getStatus().name() : RowStatus.ERROR.name());
                r.put("message", row.getMessage());
                r.put("unit", row.getUnit());
                if (widget.getKind() == DashboardResult.WidgetResult.Kind.TEXT) {
                    r.put("text", row.getText());
                } else {
                    Object value = row.getValue();
                    if (value instanceof Number) {
                        r.put("value", finite(((Number) value).doubleValue()));
                        /* R12: the total or manipulation of a value widget keeps the marks of its values */
                        if (widget.getKind() == DashboardResult.WidgetResult.Kind.VALUE && row.getSamples() != null
                                && !row.getSamples().isEmpty()) {
                            Map<String, Object> mark = ValueMarks.of(row.getSamples().get(0).getNote()).toJson(language);
                            if (mark != null) r.put("mark", mark);
                        }
                    } else if (value != null) {
                        r.put("value", null);
                        r.put("text", value.toString());
                    } else {
                        r.put("value", null);
                        if (row.getText() != null) r.put("text", row.getText());
                    }
                }
            }
            r.put("lastTimestamp", string(row.getLastTimestamp()));
            if (widget.getKind() != DashboardResult.WidgetResult.Kind.LATEST) r.put("count", row.getCount() != null ? row.getCount() : 0);
            rows.add(r);
        }
        w.put("rows", rows);
        if (!widget.getDivisors().isEmpty()) {
            Map<String, Object> divisors = new LinkedHashMap<>();
            widget.getDivisors().forEach((key, divisor) -> {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("value", finite(divisor.getValue()));
                d.put("status", divisor.getStatus().name());
                d.put("timestamp", string(divisor.getTimestamp()));
                divisors.put(key, d);
            });
            w.put("divisors", divisors);
        }
        return w;
    }

    static String string(DateTime dateTime) {
        return dateTime != null ? dateTime.toString() : null;
    }

    private static Double finite(Double value) {
        return ResourceWebAnalysis.finite(value);
    }
}
