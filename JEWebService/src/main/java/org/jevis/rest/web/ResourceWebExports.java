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
import jakarta.ws.rs.core.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.export.ExportPart;
import org.jevis.commons.export.ExportRequest;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;

import javax.security.sasl.AuthenticationException;
import java.nio.file.Files;
import java.util.*;

/**
 * Exports and handover package (tender point 16, docs/EXPORT-HANDOVER.md section 4): parts, scopes, jobs with
 * download, and the scheduled exports ("Data Export Job").
 */
@Path("/JEWebService/v1/web/exports")
public class ResourceWebExports {

    private static final Logger logger = LogManager.getLogger(ResourceWebExports.class);

    /** starts the export jobs and, if enabled, the scheduled exports (called by Main) */
    public static void startServices() {
        try {
            ExportJobs.get();
            ExportSchedules.startRunner();
        } catch (Exception e) {
            logger.error("Could not start the export service", e);
        }
    }

    /** stops the scheduled exports and the export jobs (shutdown hook) */
    public static void stopServices() {
        ExportSchedules.shutdown();
        ExportJobs.shutdown();
    }

    interface Action {
        WebEdit.Reply apply(SQLDataSource ds, WebObjectsSql env) throws Exception;
    }

    static Response run(HttpHeaders headers, String what, Action action) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(headers::getRequestHeader);
            WebObjectsSql env = new WebObjectsSql(ds, false);
            try {
                return action.apply(ds, env).toResponse();
            } catch (WebEdit.Stop stop) {
                return stop.reply.toResponse();
            } catch (ExportRequest.Invalid invalid) {
                return WebExports.invalid(invalid).toResponse();
            } catch (ExportJobs.Refused refused) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("code", refused.code);
                body.put("message", refused.getMessage());
                if (refused.job != null) body.put("job", refused.job.json());
                return new WebEdit.Reply(refused.status, body).toResponse();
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

    @GET
    @Path("parts")
    @Produces(MediaType.APPLICATION_JSON)
    public Response parts(@Context HttpHeaders headers, @QueryParam("lang") String lang) {
        String language = WebEdit.language(lang, headers);
        return run(headers, "list the export parts", (ds, env) -> WebEdit.Reply.ok(WebExports.parts(language)));
    }

    @GET
    @Path("scopes")
    @Produces(MediaType.APPLICATION_JSON)
    public Response scopes(@Context HttpHeaders headers) {
        return run(headers, "list the export scopes", (ds, env) -> WebEdit.Reply.ok(WebExports.scopes(env)));
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response create(@Context HttpHeaders headers, String body) {
        return run(headers, "create an export", (ds, env) -> create(ds, env, WebEdit.body(body)));
    }

    static WebEdit.Reply create(SQLDataSource ds, WebObjectsSql env, com.fasterxml.jackson.databind.JsonNode body) throws Exception {
        ExportRequest request = WebExports.request(body);
        JsonObject scope = env.object(request.scope);
        if (scope == null || WebObjects.deleted(scope) || !env.canRead(scope)) return WebEdit.Reply.notFound("Scope not found");
        List<ExportPart> managerParts = ExportPart.managerParts(request.parts);
        if (!managerParts.isEmpty() && !WebExports.manages(env, request.scope)) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", "PART_RIGHTS");
            error.put("message", "These parts are only for site managers and Sys Admins");
            List<String> ids = new ArrayList<>();
            for (ExportPart part : managerParts) ids.add(part.id());
            error.put("parts", ids);
            return new WebEdit.Reply(403, error);
        }
        long userId = env.userId();
        String account = ds.getCurrentUser().getAccountName();
        ExportJobs jobs = ExportJobs.get();
        ExportJobs.Job job = WebExports.job(request, env, userId, account, null);
        job = jobs.submit(job, WebExports.task(request, userId, account, jobs, null));
        WebExports.log(ds, "EXPORT", request.scope, "web:export-create " + job.id + " " + String.join(",", job.parts));
        return new WebEdit.Reply(202, job.json());
    }

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@Context HttpHeaders headers, @QueryParam("all") boolean all) {
        return run(headers, "list the exports", (ds, env) -> {
            List<Map<String, Object>> list = new ArrayList<>();
            for (ExportJobs.Job job : ExportJobs.get().list(all && env.sysAdmin() ? null : env.userId())) list.add(job.json());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("jobs", list);
            return WebEdit.Reply.ok(result);
        });
    }

    /** @return the job if the caller created it or is Sys Admin */
    static ExportJobs.Job visible(WebObjects.Env env, String id) throws WebEdit.Stop {
        ExportJobs.Job job = ExportJobs.get().job(id);
        if (job == null || (!env.sysAdmin() && job.userId() != env.userId())) throw WebEdit.Stop.notFound("Export not found");
        return job;
    }

    @GET
    @Path("{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response job(@Context HttpHeaders headers, @PathParam("id") String id) {
        return run(headers, "read export " + id, (ds, env) -> WebEdit.Reply.ok(visible(env, id).json()));
    }

    @DELETE
    @Path("{id}")
    public Response delete(@Context HttpHeaders headers, @PathParam("id") String id) {
        return run(headers, "delete export " + id, (ds, env) -> {
            ExportJobs.Job job = visible(env, id);
            ExportJobs.get().delete(job);
            WebExports.log(ds, "EXPORT", job.scopeId(), "web:export-delete " + job.id);
            return WebEdit.Reply.noContent();
        });
    }

    @GET
    @Path("{id}/download")
    public Response download(@Context HttpHeaders headers, @PathParam("id") String id) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(headers::getRequestHeader);
            return zip(ds, id, null);
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not download export {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    /**
     * A signed download link valid {@link ExportLinks#VALID_SECONDS} for this job and the caller (same rights as
     * {@code download}); the browser then fetches the ZIP itself, without Authorization header.
     */
    @POST
    @Path("{id}/link")
    @Produces(MediaType.APPLICATION_JSON)
    public Response link(@Context HttpHeaders headers, @PathParam("id") String id) {
        return run(headers, "create a download link for export " + id, (ds, env) -> {
            ExportJobs.Job job = visible(env, id);
            if (ExportJobs.EXPIRED.equals(job.state)) return WebAdmin.error(410, "EXPIRED", "The export has expired");
            if (ExportJobs.get().zip(job) == null) return WebAdmin.error(409, "NOT_READY", "The export is " + job.state);
            long expires = System.currentTimeMillis() / 1000 + ExportLinks.VALID_SECONDS;
            String token = ExportLinks.get().token(job.id, env.userId(), expires);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("url", "/JEWebService/v1/web/exports/" + job.id + "/file?t=" + token);
            result.put("expiresAt", java.time.Instant.ofEpochSecond(expires).toString());
            return WebEdit.Reply.ok(result);
        });
    }

    /**
     * The ZIP through a signed link of {@code link}: the only export endpoint without Authorization header. The token
     * names the user; the request runs with that user's rights (he must still exist, be enabled and see the job).
     */
    @GET
    @Path("{id}/file")
    public Response file(@PathParam("id") String id, @QueryParam("t") String token, @HeaderParam("Range") String range) {
        Long userId = ExportLinks.get().verify(id, token, System.currentTimeMillis() / 1000);
        SQLDataSource ds = null;
        try {
            if (userId == null) return badLink();
            try {
                ds = SQLDataSource.runAs(userId);
            } catch (AuthenticationException ex) {
                return badLink();
            }
            return zip(ds, id, range);
        } catch (Exception ex) {
            /* never log the token */
            logger.error("Could not download export {} by link", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    private static Response badLink() throws Exception {
        return WebAdmin.error(403, "LINK", "The download link is invalid or has expired").toResponse();
    }

    /** the ZIP of a visible job, whole or one byte range ({@code bytes=a-b}, {@code bytes=a-}, {@code bytes=-n}) */
    private static Response zip(SQLDataSource ds, String id, String range) throws Exception {
        WebObjectsSql env = new WebObjectsSql(ds, false);
        ExportJobs.Job job;
        try {
            job = visible(env, id);
        } catch (WebEdit.Stop stop) {
            return stop.reply.toResponse();
        }
        if (ExportJobs.EXPIRED.equals(job.state)) return WebAdmin.error(410, "EXPIRED", "The export has expired").toResponse();
        java.nio.file.Path zip = ExportJobs.get().zip(job);
        if (zip == null) return WebAdmin.error(409, "NOT_READY", "The export is " + job.state).toResponse();
        long size = Files.size(zip);
        long[] span = range(range, size);
        if (span != null && span.length == 0) {
            return Response.status(416).header("Content-Range", "bytes */" + size).build();
        }
        if (span == null || span[0] == 0) WebExports.log(ds, "EXPORT", job.scopeId(), "web:export-download " + job.id);
        Response.ResponseBuilder builder;
        if (span == null) {
            StreamingOutput stream = out -> Files.copy(zip, out);
            builder = Response.ok(stream, "application/zip").header("Content-Length", size);
        } else {
            long from = span[0], length = span[1] - span[0] + 1;
            StreamingOutput stream = out -> {
                try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(zip)) {
                    java.nio.channels.WritableByteChannel target = java.nio.channels.Channels.newChannel(out);
                    long done = 0;
                    while (done < length) {
                        long n = channel.transferTo(from + done, length - done, target);
                        if (n <= 0) break;
                        done += n;
                    }
                }
            };
            builder = Response.status(206).entity(stream).type("application/zip")
                    .header("Content-Length", length)
                    .header("Content-Range", "bytes " + span[0] + "-" + span[1] + "/" + size);
        }
        return zipHeaders(builder, job.fileName, job.sha256).build();
    }

    /**
     * The headers of every ZIP answer. The ZIP is compressed already; "identity" keeps Jersey's EncodingFilter from
     * gzipping the body while Content-Length gives the file size (behind nginx the download broke off).
     */
    static Response.ResponseBuilder zipHeaders(Response.ResponseBuilder builder, String fileName, String sha256) {
        return builder
                .header("Content-Encoding", "identity")
                .header("Content-Disposition", ResourceWebIso.contentDisposition(fileName))
                .header("Accept-Ranges", "bytes")
                .header("X-Checksum-SHA256", sha256)
                .header("Cache-Control", "no-store");
    }

    /**
     * @return null for the whole file (no or unsupported Range header), {@code {first, last}} for one satisfiable
     * range, an empty array if the range can not be satisfied
     */
    static long[] range(String header, long size) {
        if (header == null) return null;
        String h = header.trim();
        if (!h.startsWith("bytes=") || h.indexOf(',') >= 0) return null;
        String spec = h.substring(6).trim();
        int dash = spec.indexOf('-');
        if (dash < 0) return null;
        try {
            String a = spec.substring(0, dash).trim(), b = spec.substring(dash + 1).trim();
            long first, last;
            if (a.isEmpty()) {
                if (b.isEmpty()) return null;
                long suffix = Long.parseLong(b);
                if (suffix <= 0) return new long[0];
                first = Math.max(0, size - suffix);
                last = size - 1;
            } else {
                first = Long.parseLong(a);
                last = b.isEmpty() ? size - 1 : Math.min(Long.parseLong(b), size - 1);
            }
            if (first < 0 || first >= size || last < first) return new long[0];
            return new long[]{first, last};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- schedules

    @GET
    @Path("schedules")
    @Produces(MediaType.APPLICATION_JSON)
    public Response schedules(@Context HttpHeaders headers, @QueryParam("site") Long site) {
        return run(headers, "list the scheduled exports", (ds, env) -> WebEdit.Reply.ok(ExportSchedules.list(env, site)));
    }

    @POST
    @Path("schedules")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response createSchedule(@Context HttpHeaders headers, String body) {
        return run(headers, "create a scheduled export", (ds, env) -> ExportSchedules.save(ds, env, null, WebEdit.body(body)));
    }

    @PUT
    @Path("schedules/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateSchedule(@Context HttpHeaders headers, @PathParam("id") long id, String body) {
        return run(headers, "change scheduled export " + id, (ds, env) -> ExportSchedules.save(ds, env, id, WebEdit.body(body)));
    }

    @DELETE
    @Path("schedules/{id}")
    public Response deleteSchedule(@Context HttpHeaders headers, @PathParam("id") long id) {
        return run(headers, "delete scheduled export " + id, (ds, env) -> ExportSchedules.delete(ds, env, id));
    }

    @POST
    @Path("schedules/{id}/run")
    @Produces(MediaType.APPLICATION_JSON)
    public Response runSchedule(@Context HttpHeaders headers, @PathParam("id") long id) {
        return run(headers, "run scheduled export " + id, (ds, env) -> ExportSchedules.runNow(ds, env, id));
    }
}
