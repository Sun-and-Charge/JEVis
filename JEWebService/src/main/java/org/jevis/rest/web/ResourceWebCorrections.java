/**
 * Copyright (C) JEVis contributors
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
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.jevis.commons.chart.ChartSample;
import org.jevis.commons.chart.RowResult;
import org.jevis.commons.object.ValueFormat;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.SampleHistory;
import org.jevis.commons.ws.sql.local.LocalDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.DateTimeFormat;

import javax.security.sasl.AuthenticationException;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.*;

/**
 * R11 traceable corrections (docs/CORRECTIONS.md): the corrections of a row, the overview of all readable rows with
 * CSV/XLSX export, and the "corrected" markers of analyses and dashboards.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebCorrections {

    static final int DEFAULT_DAYS = 90;
    static final int DEFAULT_LIMIT = 100;
    static final int MAX_LIMIT = 1000;
    static final int MAX_EXPORT = 100_000;
    /** rows read from the table before the rights filter */
    static final int MAX_READ = 200_000;

    private static final Logger logger = LogManager.getLogger(ResourceWebCorrections.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ---------------------------------------------------------------- endpoints

    @GET
    @Path("rows/{id}/corrections")
    @Produces(MediaType.APPLICATION_JSON)
    public Response row(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("from") String from,
                        @QueryParam("until") String until, @QueryParam("lang") String lang) {
        String language = WebEdit.language(lang, httpHeaders);
        return WebEdit.runSql(httpHeaders, "read the corrections of " + id, (ds, store) -> row(ds, id, from, until, language));
    }

    @GET
    @Path("corrections")
    @Produces(MediaType.APPLICATION_JSON)
    public Response overview(@Context HttpHeaders httpHeaders, @QueryParam("site") Long site,
                             @QueryParam("from") String from, @QueryParam("until") String until,
                             @QueryParam("user") String user, @QueryParam("kind") String kind,
                             @QueryParam("source") String source, @QueryParam("q") String q,
                             @QueryParam("offset") Integer offset, @QueryParam("limit") Integer limit,
                             @QueryParam("lang") String lang) {
        String language = WebEdit.language(lang, httpHeaders);
        return WebEdit.runSql(httpHeaders, "read the corrections", (ds, store) -> {
            Query query = Query.of(site, from, until, user, kind, source, q, DateTime.now());
            List<Item> items = items(ds, query, language);
            int start = offset == null || offset < 0 ? 0 : offset;
            int max = limit == null || limit < 1 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("total", query.matching(items).size());
            result.put("offset", start);
            result.put("limit", max);
            result.put("from", WebEdit.iso(query.changedFrom, DateTimeZone.getDefault()));
            result.put("until", WebEdit.iso(query.changedUntil, DateTimeZone.getDefault()));
            List<Map<String, Object>> list = new ArrayList<>();
            List<Item> matching = query.matching(items);
            for (int i = start; i < matching.size() && i < start + max; i++) list.add(matching.get(i).json());
            result.put("corrections", list);
            result.put("users", users(items));
            return WebEdit.Reply.ok(result);
        });
    }

    @GET
    @Path("corrections/export")
    public Response export(@Context HttpHeaders httpHeaders, @QueryParam("site") Long site,
                           @QueryParam("from") String from, @QueryParam("until") String until,
                           @QueryParam("user") String user, @QueryParam("kind") String kind,
                           @QueryParam("source") String source, @QueryParam("q") String q,
                           @QueryParam("format") @DefaultValue("csv") String format, @QueryParam("lang") String lang) {
        String language = WebEdit.language(lang, httpHeaders);
        boolean xlsx = "xlsx".equalsIgnoreCase(format);
        if (!xlsx && !"csv".equalsIgnoreCase(format)) {
            return Response.status(400).entity("format must be csv or xlsx").type(MediaType.TEXT_PLAIN).build();
        }
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(httpHeaders::getRequestHeader);
            Query query = Query.of(site, from, until, user, kind, source, q, DateTime.now());
            List<Item> matching = query.matching(items(ds, query, language));
            if (matching.size() > MAX_EXPORT) matching = matching.subList(0, MAX_EXPORT);
            String name = ("de".equals(language) ? "Korrekturen" : "Corrections") + "_"
                    + DateTime.now().toString("yyyy-MM-dd") + (xlsx ? ".xlsx" : ".csv");
            byte[] bytes = xlsx ? xlsx(matching, language) : csv(matching, language).getBytes(StandardCharsets.UTF_8);
            return Response.ok(bytes)
                    .type(xlsx ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "text/csv; charset=UTF-8")
                    .header("Content-Disposition", ResourceWebIso.contentDisposition(name))
                    .header("Cache-Control", "no-store").build();
        } catch (WebEdit.Stop stop) {
            try {
                return stop.reply.toResponse();
            } catch (Exception e) {
                return Response.serverError().build();
            }
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not export the corrections", ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    // ---------------------------------------------------------------- row

    /**
     * {@code GET rows/{id}/corrections?from=&until=}: {@code from}/{@code until} filter the time stamps of the values;
     * for a clean (math, forecast) data row the corrections of the raw row above it ({@code rowId} is that row)
     */
    static WebEdit.Reply row(SQLDataSource ds, long id, String fromText, String untilText, String language) throws Exception {
        ResourceWebModules.Lookup lookup = ResourceWebModules.lookup(ds);
        JsonObject row = rawRow(lookup, lookup.readable(id), Config.getClassCache());
        if (row == null) return WebEdit.Reply.notFound("Row not found");
        id = row.getId();
        DateTimeZone zone = ResourceWebRegisters.SqlData.zone(ds, row);
        DateTime from = fromText != null && !fromText.trim().isEmpty() ? WebEdit.timestamp(fromText, zone, "from") : null;
        DateTime until = untilText != null && !untilText.trim().isEmpty() ? WebEdit.timestamp(untilText, zone, "until") : null;
        RowInfo info = new RowInfo(ds, lookup, row);
        List<Map<String, Object>> list = new ArrayList<>();
        for (SampleHistory.Entry entry : ds.getSampleHistory(id, SampleHistory.ATTRIBUTE_VALUE, from, until)) {
            list.add(new Item(entry, info, language).json());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rowId", id);
        result.put("name", row.getName());
        result.put("unit", info.unit);
        result.put("corrections", list);
        return WebEdit.Reply.ok(result);
    }

    /**
     * @return the row if it is a raw data row, for a clean (math, forecast) data row the nearest readable raw data
     * row above it, null if none
     */
    static JsonObject rawRow(ResourceWebModules.Lookup lookup, JsonObject row,
                             Map<String, org.jevis.commons.ws.json.JsonJEVisClass> classes) {
        Set<Long> seen = new HashSet<>();
        JsonObject current = row;
        while (current != null && seen.add(current.getId())) {
            if (SampleHistory.isRawClass(current.getJevisClass(), classes)) return current;
            Long parent = lookup.parent(current.getId());
            current = parent != null ? lookup.readable(parent) : null;
        }
        return null;
    }

    // ---------------------------------------------------------------- overview

    /** the filters of the overview and export */
    static final class Query {
        Long site;
        long changedFrom;
        long changedUntil;
        String user;
        String kind;
        String source;
        String q;

        static Query of(Long site, String from, String until, String user, String kind, String source, String q,
                        DateTime now) throws WebEdit.Stop {
            Query query = new Query();
            DateTimeZone zone = DateTimeZone.getDefault();
            query.site = site;
            DateTime end = until != null && !until.trim().isEmpty() ? WebEdit.timestamp(until, zone, "until") : now;
            /* a date without time means the whole day */
            if (until != null && until.trim().length() == 10) end = end.plusDays(1).minusMillis(1);
            DateTime start = from != null && !from.trim().isEmpty() ? WebEdit.timestamp(from, zone, "from")
                    : end.minusDays(DEFAULT_DAYS);
            if (end.isBefore(start)) throw WebEdit.Stop.badRequest("until before from");
            query.changedFrom = start.getMillis();
            query.changedUntil = end.getMillis();
            query.user = blank(user) ? null : user.trim();
            if (!blank(kind)) {
                String k = kind.trim().toUpperCase(Locale.ROOT);
                if (!SampleHistory.KIND_UPDATE.equals(k) && !SampleHistory.KIND_DELETE.equals(k)) {
                    throw WebEdit.Stop.badRequest("kind must be UPDATE or DELETE");
                }
                query.kind = k;
            }
            query.source = blank(source) ? null : source.trim();
            query.q = blank(q) ? null : q.trim().toLowerCase(Locale.ROOT);
            return query;
        }

        /** the items of the user, kind, source and search filters */
        List<Item> matching(List<Item> items) {
            List<Item> result = new ArrayList<>();
            for (Item item : items) {
                if (user != null && !user.equals(item.entry.userName) && !user.equals(String.valueOf(item.entry.userId))) continue;
                if (kind != null && !kind.equals(item.entry.kind)) continue;
                if (source != null && !source.equals(item.entry.source)) continue;
                if (q != null && !item.matches(q)) continue;
                result.add(item);
            }
            return result;
        }
    }

    private static boolean blank(String text) {
        return text == null || text.trim().isEmpty();
    }

    /** the entries of the period of the readable rows (below the site), newest change first */
    static List<Item> items(SQLDataSource ds, Query query, String language) throws Exception {
        List<Item> result = new ArrayList<>();
        if (!SampleHistory.isAvailable(ds.getConnection())) return result;
        SampleHistory.Filter filter = new SampleHistory.Filter();
        filter.changedFrom = query.changedFrom;
        filter.changedUntil = query.changedUntil;
        filter.limit = MAX_READ;
        List<SampleHistory.Entry> entries = SampleHistory.read(ds.getConnection(), filter);
        if (entries.isEmpty()) return result;
        ResourceWebModules.Lookup lookup = ResourceWebModules.lookup(ds);
        Map<Long, RowInfo> rows = new HashMap<>();
        Set<Long> skipped = new HashSet<>();
        for (SampleHistory.Entry entry : entries) {
            if (skipped.contains(entry.object)) continue;
            RowInfo info = rows.get(entry.object);
            if (info == null) {
                JsonObject row = lookup.readable(entry.object);
                if (row == null || (query.site != null && !below(lookup, entry.object, query.site))) {
                    skipped.add(entry.object);
                    continue;
                }
                info = new RowInfo(ds, lookup, row);
                rows.put(entry.object, info);
            }
            result.add(new Item(entry, info, language));
        }
        return result;
    }

    /** @return whether the site is the object or above it */
    static boolean below(ResourceWebModules.Lookup lookup, long id, long site) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            if (current == site) return true;
            current = lookup.parent(current);
        }
        return false;
    }

    private static List<String> users(List<Item> items) {
        Set<String> users = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Item item : items) if (item.entry.userName != null) users.add(item.entry.userName);
        return new ArrayList<>(users);
    }

    /** what an entry needs of its row */
    static final class RowInfo {
        final long id;
        final String name;
        final String path;
        final String unit;
        final Map<String, Object> site;
        final int decimals;
        final DateTimeZone zone;

        RowInfo(long id, String name, String path, String unit, Map<String, Object> site, int decimals, DateTimeZone zone) {
            this.id = id;
            this.name = name;
            this.path = path;
            this.unit = unit;
            this.site = site;
            this.decimals = decimals;
            this.zone = zone;
        }

        RowInfo(SQLDataSource ds, ResourceWebModules.Lookup lookup, JsonObject row) {
            this(row.getId(), row.getName(), ResourceWebRegisters.path(row, lookup),
                    ResourceWebRegisters.unitLabel(ds.getAttribute(row.getId(), SampleHistory.ATTRIBUTE_VALUE)),
                    lookup.site(row), decimals(ds, row.getId()), ResourceWebRegisters.SqlData.zone(ds, row));
        }

        private static int decimals(SQLDataSource ds, long id) {
            try {
                return ValueFormat.decimals(new LocalDataSource(ds).getObject(id));
            } catch (Exception e) {
                return ValueFormat.DEFAULT_DECIMALS;
            }
        }

        String siteName() {
            Object name = site != null ? site.get("name") : null;
            return name != null ? name.toString() : null;
        }
    }

    /** one entry with its row */
    static final class Item {
        final SampleHistory.Entry entry;
        final RowInfo row;
        final String language;

        Item(SampleHistory.Entry entry, RowInfo row, String language) {
            this.entry = entry;
            this.row = row;
            this.language = language;
        }

        Map<String, Object> json() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", entry.id);
            json.put("rowId", row.id);
            json.put("name", row.name);
            json.put("path", row.path);
            json.put("unit", row.unit);
            json.put("site", row.site);
            json.put("timestamp", WebEdit.iso(entry.timestamp, row.zone));
            json.put("kind", entry.kind);
            int digits = shownDecimals(entry.oldValue, entry.newValue, row.decimals);
            json.put("oldValue", formatValue(entry.oldValue, row.decimals, digits, language));
            json.put("oldNote", entry.oldNote);
            json.put("newValue", formatValue(entry.newValue, row.decimals, digits, language));
            json.put("newNote", entry.newNote);
            json.put("oldRaw", entry.oldValue);
            json.put("newRaw", entry.newValue);
            json.put("changedAt", WebEdit.iso(entry.changedAt, row.zone));
            json.put("user", entry.userName);
            json.put("userId", entry.userId);
            json.put("reason", entry.reason);
            json.put("source", entry.source);
            return json;
        }

        boolean matches(String q) {
            for (String text : Arrays.asList(row.name, row.path, row.siteName(), entry.reason, entry.userName,
                    entry.oldValue, entry.newValue, entry.oldNote, entry.newNote)) {
                if (text != null && text.toLowerCase(Locale.ROOT).contains(q)) return true;
            }
            return false;
        }
    }

    // ---------------------------------------------------------------- formats

    /**
     * @return the number with the decimals of the row in the language (German decimal comma for "de", grouping), the
     * text unchanged if it is no number, null for null
     */
    static String formatValue(String raw, int decimals, String language) {
        return formatValue(raw, decimals, decimals, language);
    }

    /** a number with at least minDecimals and at most maxDecimals fraction digits, grouped for display */
    static String formatValue(String raw, int minDecimals, int maxDecimals, String language) {
        Double number = ResourceWebEditValues.parseDouble(raw);
        if (number == null) return raw;
        Locale locale = "de".equals(language) ? Locale.GERMANY : Locale.ENGLISH;
        DecimalFormat format = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(locale));
        format.setMinimumFractionDigits(Math.max(0, minDecimals));
        format.setMaximumFractionDigits(Math.max(Math.max(0, minDecimals), maxDecimals));
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(number);
    }

    /**
     * The fraction digits that show a change: the row's decimals, or more when old and new value would look the same
     * with them (e.g. 3024.2999999999997 corrected to 3024.3 with one decimal), up to the digits the values have.
     */
    static int shownDecimals(String oldRaw, String newRaw, int decimals) {
        Double a = ResourceWebEditValues.parseDouble(oldRaw), b = ResourceWebEditValues.parseDouble(newRaw);
        int base = Math.max(0, decimals);
        if (a == null || b == null || a.equals(b)) return base;
        BigDecimal x = BigDecimal.valueOf(a), y = BigDecimal.valueOf(b);
        int most = Math.min(17, Math.max(base, Math.max(x.stripTrailingZeros().scale(), y.stripTrailingZeros().scale())));
        for (int digits = base; digits < most; digits++) {
            if (x.setScale(digits, RoundingMode.HALF_UP).compareTo(y.setScale(digits, RoundingMode.HALF_UP)) != 0) return digits;
        }
        return most;
    }

    /** a number for the export: without grouping, German decimal comma for "de" */
    static String plainValue(String raw, int decimals, String language) {
        Double number = ResourceWebEditValues.parseDouble(raw);
        if (number == null) return raw;
        String text = BigDecimal.valueOf(number).setScale(Math.max(0, decimals), RoundingMode.HALF_UP).toPlainString();
        return "de".equals(language) ? text.replace('.', ',') : text;
    }

    static List<String> headers(String language) {
        return "de".equals(language)
                ? Arrays.asList("Standort", "Datenreihe", "Pfad", "Einheit", "Zeitpunkt des Werts", "Art", "Alter Wert",
                "Neuer Wert", "Alte Notiz", "Neue Notiz", "Geändert am", "Benutzer", "Grund", "Quelle")
                : Arrays.asList("Site", "Data row", "Path", "Unit", "Time of the value", "Kind", "Old value",
                "New value", "Old note", "New note", "Changed at", "User", "Reason", "Source");
    }

    static String kindText(String kind, String language) {
        boolean de = "de".equals(language);
        if (SampleHistory.KIND_DELETE.equals(kind)) return de ? "Gelöscht" : "Deleted";
        if (SampleHistory.KIND_UPDATE.equals(kind)) return de ? "Geändert" : "Changed";
        return kind;
    }

    static String sourceText(String source, String language) {
        boolean de = "de".equals(language);
        if (source == null) return null;
        switch (source) {
            case SampleHistory.SOURCE_ENTRY:
                return de ? "Web: Werteingabe" : "Web: value entry";
            case SampleHistory.SOURCE_REVIEW:
                return de ? "Web: Prüfung" : "Web: review";
            case SampleHistory.SOURCE_IMPORT:
                return de ? "Web: Import" : "Web: import";
            case SampleHistory.SOURCE_ADMIN:
                return de ? "Web: Objektbaum" : "Web: object tree";
            case SampleHistory.SOURCE_DELETE:
                return de ? "Web: Wert gelöscht" : "Web: value deleted";
            case SampleHistory.SOURCE_INVOICE:
                return de ? "Web: Rechnungsimport" : "Web: invoice import";
            case SampleHistory.SOURCE_CC:
                return "Control Center";
            case SampleHistory.SOURCE_APP:
                return "App";
            case SampleHistory.SOURCE_API:
                return "API";
            default:
                return source;
        }
    }

    static String time(long millis, DateTimeZone zone, String language) {
        return DateTimeFormat.forPattern("de".equals(language) ? "dd.MM.yyyy HH:mm:ss" : "yyyy-MM-dd HH:mm:ss")
                .withZone(zone).print(millis);
    }

    /** the cells of one export line (all text) */
    static List<String> cells(Item item, String language) {
        SampleHistory.Entry e = item.entry;
        return Arrays.asList(item.row.siteName(), item.row.name, item.row.path, item.row.unit,
                time(e.timestamp, item.row.zone, language), kindText(e.kind, language),
                plainValue(e.oldValue, shownDecimals(e.oldValue, e.newValue, item.row.decimals), language),
                plainValue(e.newValue, shownDecimals(e.oldValue, e.newValue, item.row.decimals), language),
                e.oldNote, e.newNote, time(e.changedAt, item.row.zone, language), e.userName, e.reason,
                sourceText(e.source, language));
    }

    /** CSV with ';', a UTF-8 BOM for Excel and quoted fields where needed */
    static String csv(List<Item> items, String language) {
        StringBuilder out = new StringBuilder("﻿");
        line(out, headers(language));
        for (Item item : items) line(out, cells(item, language));
        return out.toString();
    }

    private static void line(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) out.append(';');
            out.append(csvField(cells.get(i)));
        }
        out.append("\r\n");
    }

    static String csvField(String text) {
        if (text == null) return "";
        if (text.indexOf(';') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    /** XLSX with one sheet; values as numbers where possible, times as dates */
    static byte[] xlsx(List<Item> items, String language) throws Exception {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("de".equals(language) ? "Korrekturen" : "Corrections");
            Font bold = workbook.createFont();
            bold.setBold(true);
            CellStyle header = workbook.createCellStyle();
            header.setFont(bold);
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat("de".equals(language) ? "dd.mm.yyyy hh:mm:ss" : "yyyy-mm-dd hh:mm:ss"));
            Map<Integer, CellStyle> numberStyles = new HashMap<>();
            Row first = sheet.createRow(0);
            List<String> headers = headers(language);
            for (int i = 0; i < headers.size(); i++) {
                Cell cell = first.createCell(i);
                cell.setCellValue(headers.get(i));
                cell.setCellStyle(header);
            }
            int r = 1;
            for (Item item : items) {
                Row row = sheet.createRow(r++);
                List<String> cells = cells(item, language);
                for (int i = 0; i < cells.size(); i++) {
                    Cell cell = row.createCell(i);
                    SampleHistory.Entry e = item.entry;
                    if (i == 4 || i == 10) {
                        long millis = i == 4 ? e.timestamp : e.changedAt;
                        cell.setCellValue(new DateTime(millis, item.row.zone).toLocalDateTime().toDate());
                        cell.setCellStyle(date);
                        continue;
                    }
                    if (i == 6 || i == 7) {
                        Double number = ResourceWebEditValues.parseDouble(i == 6 ? e.oldValue : e.newValue);
                        if (number != null) {
                            cell.setCellValue(number);
                            int decimals = Math.max(0, item.row.decimals);
                            cell.setCellStyle(numberStyles.computeIfAbsent(decimals, d -> {
                                CellStyle style = workbook.createCellStyle();
                                style.setDataFormat(workbook.createDataFormat().getFormat(d == 0 ? "0" : "0." + "0".repeat(d)));
                                return style;
                            }));
                            continue;
                        }
                    }
                    if (cells.get(i) != null) cell.setCellValue(cells.get(i));
                }
            }
            workbook.write(out);
            workbook.dispose();
            return out.toByteArray();
        }
    }

    // ---------------------------------------------------------------- markers of analyses and dashboards

    /**
     * The corrected time stamps of rows in analyses and dashboards: for a raw row the time stamps of its corrections
     * in the period, for a clean (math, forecast) data row the corrections of the raw row above it mapped to the
     * time stamps shown (the start of the period that contains the corrected raw value).
     */
    static final class Markers {
        private final SQLDataSource ds;
        private final Map<Long, Long> rawRows = new HashMap<>();
        private Boolean available;

        Markers(SQLDataSource ds) {
            this.ds = ds;
        }

        /** @return the corrected time stamps (ms) to show, empty if none */
        List<Long> corrected(long objectId, List<Long> shown, long from, long to) {
            try {
                if (available == null) available = SampleHistory.isAvailable(ds.getConnection());
                if (!available) return Collections.emptyList();
                Long raw = rawRows.computeIfAbsent(objectId, this::rawRow);
                if (raw == null || raw < 0) return Collections.emptyList();
                Map<Long, Integer> counts = SampleHistory.counts(ds.getConnection(), raw, SampleHistory.ATTRIBUTE_VALUE, from, to);
                if (counts.isEmpty()) return Collections.emptyList();
                if (raw == objectId) {
                    List<Long> result = new ArrayList<>(counts.keySet());
                    Collections.sort(result);
                    return result;
                }
                return toPeriods(counts.keySet(), shown);
            } catch (Exception e) {
                logger.warn("Could not read the corrections of row {}", objectId, e);
                return Collections.emptyList();
            }
        }

        /** the row itself if raw, the nearest raw row above a derived row, else -1 */
        private Long rawRow(long id) {
            try {
                Map<String, org.jevis.commons.ws.json.JsonJEVisClass> classes = Config.getClassCache();
                JsonObject object = ds.getObjectTable().getObject(id);
                if (object == null) return -1L;
                if (SampleHistory.isRawClass(object.getJevisClass(), classes)) return id;
                Set<Long> seen = new HashSet<>();
                Long current = id;
                while (current != null && seen.add(current)) {
                    Long parent = parentOf(current);
                    if (parent == null) break;
                    JsonObject p = ds.getObjectTable().getObject(parent);
                    if (p == null) break;
                    if (SampleHistory.isRawClass(p.getJevisClass(), classes)) return parent;
                    current = parent;
                }
            } catch (Exception e) {
                logger.debug("Could not find the raw row of {}", id, e);
            }
            return -1L;
        }

        private Long parentOf(long id) {
            for (org.jevis.commons.ws.json.JsonRelationship rel : ds.getRelationships(id)) {
                if (rel.getType() == org.jevis.api.JEVisConstants.ObjectRelationship.PARENT && rel.getFrom() == id) {
                    return rel.getTo();
                }
            }
            return null;
        }
    }

    /**
     * @param corrected the corrected time stamps
     * @param shown     the time stamps of the samples shown
     * @return the shown time stamps whose period (up to the next shown one) contains a corrected one, ascending
     */
    static List<Long> toPeriods(Collection<Long> corrected, List<Long> shown) {
        TreeSet<Long> starts = new TreeSet<>(shown);
        TreeSet<Long> result = new TreeSet<>();
        for (Long ts : corrected) {
            Long start = starts.floor(ts);
            if (start != null) result.add(start);
        }
        return new ArrayList<>(result);
    }

    /** @return the time stamps of the samples of the row result */
    static List<Long> millis(RowResult row) {
        List<Long> result = new ArrayList<>();
        if (row != null && row.getSamples() != null) {
            for (ChartSample sample : row.getSamples()) result.add(sample.getMillis());
        }
        return result;
    }
}
