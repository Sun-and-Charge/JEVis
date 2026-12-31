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

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonI18n;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.CachedAccessControl;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.operation.DeviceCommand;
import org.jevis.commons.ws.sql.operation.DeviceCommandSqlStore;
import org.jevis.commons.ws.sql.operation.DeviceCommandStore;
import org.joda.time.DateTime;

import javax.security.sasl.AuthenticationException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Tender point 14 "Steuerung" for people (docs/WRITE-BACK.md section 4): control points, commands, Steuerungsprotokoll,
 * connections, and the log entry of the CC's direct OPC UA writes. The rules are in {@link WebOperation}.
 */
@Path("/JEWebService/v1/web/operation")
public class ResourceWebOperation {

    private static final Logger logger = LogManager.getLogger(ResourceWebOperation.class);
    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER = new com.fasterxml.jackson.databind.ObjectMapper();

    /** the timeout sweeper and the long polls of the JENotifier instances (called by Main) */
    public static void startServices() {
        try {
            NotifierPolls.get().start();
        } catch (Exception e) {
            logger.error("Could not start the device command service", e);
        }
    }

    /** returns a {@link WebEdit.Reply} or a finished {@link Response} (files) */
    interface Action {
        Object apply(SQLDataSource ds, WebObjects.Ctx ctx, WebOperation.Ops ops) throws Exception;
    }

    static Response run(HttpHeaders headers, String lang, String what, Action action) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(headers::getRequestHeader);
            WebObjectsSql env = new WebObjectsSql(ds, false);
            WebObjects.Ctx ctx = new WebObjects.Ctx(env, WebEdit.language(lang, headers));
            try {
                Object answer = action.apply(ds, ctx, new SqlOps(ds));
                return answer instanceof Response ? (Response) answer : ((WebEdit.Reply) answer).toResponse();
            } catch (WebEdit.Stop stop) {
                return stop.reply.toResponse();
            }
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not {}", what, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    /** {@link WebOperation.Ops} on the data source of the request */
    static final class SqlOps implements WebOperation.Ops {
        private final SQLDataSource ds;
        private DeviceCommandStore store;
        private OperationRelease.Ctx release;

        SqlOps(SQLDataSource ds) {
            this.ds = ds;
        }

        @Override
        public DeviceCommandStore commands() {
            if (store == null) {
                try {
                    store = new DeviceCommandSqlStore(ds.getConnection());
                } catch (Exception e) {
                    throw new IllegalStateException("No database connection", e);
                }
            }
            return store;
        }

        @Override
        public boolean canExecute(JsonObject object) {
            return object != null && ds.getUserManager().canExecuteWOE(object);
        }

        @Override
        public boolean canRelease(JsonObject point) {
            return point != null && OperationRelease.mayChange(release(), point);
        }

        OperationRelease.Ctx release() {
            if (release == null) release = new OperationRelease.Ctx(new WebAdminSql(ds), this::canExecute);
            return release;
        }

        @Override
        public void log(long objectId, String details) {
            ds.logUserAction(SQLDataSource.LOG_EVENT.DEVICE_WRITE, objectId > 0 ? objectId : null, details);
        }

        @Override
        public JsonObject createRow(long parent, String name, Map<String, String> localNames) throws Exception {
            JsonObject request = new JsonObject();
            request.setName(name);
            request.setJevisClass(WebOperation.CLASS_DATA);
            request.setisPublic(false);
            List<JsonI18n> list = new ArrayList<>();
            for (Map.Entry<String, String> e : localNames.entrySet()) {
                JsonI18n i18n = new JsonI18n();
                i18n.setKey(e.getKey());
                i18n.setValue(e.getValue());
                list.add(i18n);
            }
            JsonObject created = ds.buildObject(request, parent, MAPPER.writeValueAsString(list));
            try {
                CachedAccessControl.getInstance(ds, true).checkForChanges(created, CachedAccessControl.Change.ADD);
            } catch (Exception e) {
                logger.error("Could not update the access control", e);
            }
            return created;
        }

        @Override
        public void writeValue(long rowId, JsonSample sample) throws Exception {
            ds.setHistorySuppressed(true);
            try {
                ds.setSamples(rowId, WebOperation.VALUE, JEVisConstants.PrimitiveType.DOUBLE, new ArrayList<>(Collections.singletonList(sample)));
            } finally {
                ds.setHistorySuppressed(false);
            }
        }

        @Override
        public String account() {
            return ds.getCurrentUser().getAccountName();
        }

        @Override
        public long now() {
            return System.currentTimeMillis();
        }

        @Override
        public NotifierRegistry notifiers() {
            return NotifierRegistry.get();
        }

        @Override
        public void signal() {
            NotifierPolls.get().signal();
        }
    }

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@Context HttpHeaders headers, @QueryParam("site") Long site, @QueryParam("lang") String lang) {
        return run(headers, lang, "list the control points", (ds, ctx, ops) -> WebEdit.Reply.ok(WebOperation.list(ctx, ops, site)));
    }

    @POST
    @Path("{id}/commands")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response request(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "send a command to control point " + id,
                (ds, ctx, ops) -> WebOperation.request(ctx, ops, id, WebEdit.body(body)));
    }

    @GET
    @Path("commands/{commandId}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response command(@Context HttpHeaders headers, @PathParam("commandId") long commandId) {
        return run(headers, null, "read command " + commandId, (ds, ctx, ops) -> WebEdit.Reply.ok(WebOperation.command(ctx, ops, commandId)));
    }

    @DELETE
    @Path("commands/{commandId}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response cancel(@Context HttpHeaders headers, @PathParam("commandId") long commandId) {
        return run(headers, null, "cancel command " + commandId, (ds, ctx, ops) -> WebOperation.cancel(ctx, ops, commandId));
    }

    /** {@code GET /web/operation/{id}/release}: direct release and the users who operate via the area (tender point 14) */
    @GET
    @Path("{id}/release")
    @Produces(MediaType.APPLICATION_JSON)
    public Response release(@Context HttpHeaders headers, @PathParam("id") long id) {
        return run(headers, null, "read the release of control point " + id,
                (ds, ctx, ops) -> WebEdit.Reply.ok(OperationRelease.get(((SqlOps) ops).release(), id)));
    }

    /** {@code PUT /web/operation/{id}/release {users: [ids]}}: replaces the direct release list */
    @PUT
    @Path("{id}/release")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response setRelease(@Context HttpHeaders headers, @PathParam("id") long id, String body) {
        return run(headers, null, "change the release of control point " + id,
                (ds, ctx, ops) -> OperationRelease.put(((SqlOps) ops).release(), id, WebEdit.body(body)));
    }

    @GET
    @Path("connections")
    @Produces(MediaType.APPLICATION_JSON)
    public Response connections(@Context HttpHeaders headers, @QueryParam("site") Long site, @QueryParam("lang") String lang) {
        return run(headers, lang, "list the connections", (ds, ctx, ops) -> WebEdit.Reply.ok(WebOperation.connections(ctx, site)));
    }

    @POST
    @Path("direct-log")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response directLog(@Context HttpHeaders headers, String body) {
        return run(headers, null, "log a direct device write", (ds, ctx, ops) -> WebOperation.directLog(ctx, ops, WebEdit.body(body)));
    }

    /** {@code GET /web/operation/log?site=&point=&from=&until=&status=&before=&format=json|csv|xlsx} */
    @GET
    @Path("log")
    public Response log(@Context HttpHeaders headers, @QueryParam("site") Long site, @QueryParam("point") Long point,
                        @QueryParam("from") String from, @QueryParam("until") String until, @QueryParam("status") String status,
                        @QueryParam("before") Long before, @QueryParam("format") @DefaultValue("json") String format,
                        @QueryParam("lang") String lang) {
        String f = format == null ? "json" : format.trim().toLowerCase(Locale.ROOT);
        if (!f.equals("json") && !f.equals("csv") && !f.equals("xlsx")) {
            return Response.status(400).entity("format must be json, csv or xlsx").type(MediaType.TEXT_PLAIN).build();
        }
        return run(headers, lang, "read the Steuerungsprotokoll", (ds, ctx, ops) -> {
            WebOperation.LogQuery query = WebOperation.logQuery(site, point, from, until, status, f.equals("json") ? before : null);
            if (f.equals("json")) return WebEdit.Reply.ok(WebOperation.log(ctx, ops, query));
            List<DeviceCommand> entries = WebOperation.exportEntries(ctx, ops, query);
            return file(ctx, entries, f.equals("xlsx"));
        });
    }

    /** CSV or XLSX of the Steuerungsprotokoll */
    static Response file(WebObjects.Ctx ctx, List<DeviceCommand> entries, boolean xlsx) throws Exception {
        byte[] bytes = xlsx ? xlsx(ctx, entries) : csv(ctx, entries).getBytes(StandardCharsets.UTF_8);
        String name = ("de".equals(ctx.lang) ? "Steuerungsprotokoll" : "Operation_log") + "_" + DateTime.now().toString("yyyy-MM-dd")
                + (xlsx ? ".xlsx" : ".csv");
        return Response.ok(bytes)
                .type(xlsx ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "text/csv; charset=UTF-8")
                .header("Content-Disposition", ResourceWebIso.contentDisposition(name))
                .header("Cache-Control", "no-store").build();
    }

    private static String cellText(Object value) {
        if (value == null) return null;
        if (value instanceof DateTime) return ((DateTime) value).toString("yyyy-MM-dd'T'HH:mm:ss.SSSZZ");
        return String.valueOf(value);
    }

    static String csv(WebObjects.Ctx ctx, List<DeviceCommand> entries) {
        StringBuilder out = new StringBuilder("\uFEFF");
        line(out, new ArrayList<>(WebOperation.logHeaders(ctx.lang)));
        for (DeviceCommand c : entries) {
            List<String> cells = new ArrayList<>();
            for (Object value : WebOperation.logCells(ctx, c)) cells.add(cellText(value));
            line(out, cells);
        }
        return out.toString();
    }

    private static void line(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) out.append(';');
            out.append(ResourceWebCorrections.csvField(cells.get(i)));
        }
        out.append("\r\n");
    }

    static byte[] xlsx(WebObjects.Ctx ctx, List<DeviceCommand> entries) throws Exception {
        boolean de = "de".equals(ctx.lang);
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(de ? "Steuerungsprotokoll" : "Operation log");
            Font bold = workbook.createFont();
            bold.setBold(true);
            CellStyle header = workbook.createCellStyle();
            header.setFont(bold);
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat(de ? "dd.mm.yyyy hh:mm:ss" : "yyyy-mm-dd hh:mm:ss"));
            Row first = sheet.createRow(0);
            List<String> headers = WebOperation.logHeaders(ctx.lang);
            for (int i = 0; i < headers.size(); i++) {
                Cell cell = first.createCell(i);
                cell.setCellValue(headers.get(i));
                cell.setCellStyle(header);
            }
            int r = 1;
            for (DeviceCommand c : entries) {
                Row row = sheet.createRow(r++);
                List<Object> cells = WebOperation.logCells(ctx, c);
                for (int i = 0; i < cells.size(); i++) {
                    Object value = cells.get(i);
                    if (value == null) continue;
                    Cell cell = row.createCell(i);
                    if (value instanceof DateTime) {
                        cell.setCellValue(((DateTime) value).toLocalDateTime().toDate());
                        cell.setCellStyle(date);
                    } else if (value instanceof Number) {
                        cell.setCellValue(((Number) value).doubleValue());
                    } else {
                        cell.setCellValue(String.valueOf(value));
                    }
                }
            }
            workbook.write(out);
            workbook.dispose();
            return out.toByteArray();
        }
    }
}
