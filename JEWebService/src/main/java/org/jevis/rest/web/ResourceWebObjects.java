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
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.rest.ClassFileStore;

import javax.security.sasl.AuthenticationException;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

/**
 * Stage E10.2 web administration of the object tree and the generic attribute form (docs/WEB-API.md "E10.2 object
 * tree and generic attribute form"). The logic is in {@link WebObjects}.
 */
@Path("/JEWebService/v1/web/admin")
public class ResourceWebObjects {

    private static final Logger logger = LogManager.getLogger(ResourceWebObjects.class);

    interface CtxAction {
        WebEdit.Reply apply(WebObjects.Ctx ctx, SQLDataSource ds) throws Exception;
    }

    static Response run(HttpHeaders headers, String lang, String what, CtxAction action) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(headers::getRequestHeader);
            WebObjects.Ctx ctx = new WebObjects.Ctx(new WebObjectsSql(ds, false), WebEdit.language(lang, headers));
            try {
                return action.apply(ctx, ds).toResponse();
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

    // ---------------------------------------------------------------- tree

    @GET
    @Path("tree")
    @Produces(MediaType.APPLICATION_JSON)
    public Response tree(@Context HttpHeaders headers, @QueryParam("parent") Long parent, @QueryParam("lang") String lang) {
        return run(headers, lang, "read the object tree", (ctx, ds) -> WebEdit.Reply.ok(WebObjects.tree(ctx, parent)));
    }

    @GET
    @Path("tree/path")
    @Produces(MediaType.APPLICATION_JSON)
    public Response path(@Context HttpHeaders headers, @QueryParam("id") long id, @QueryParam("lang") String lang) {
        return run(headers, lang, "read the path of " + id, (ctx, ds) -> WebEdit.Reply.ok(WebObjects.path(ctx, id)));
    }

    @GET
    @Path("tree/search")
    @Produces(MediaType.APPLICATION_JSON)
    public Response search(@Context HttpHeaders headers, @QueryParam("q") String q, @QueryParam("class") String jevisClass,
                           @QueryParam("limit") Integer limit, @QueryParam("lang") String lang) {
        return run(headers, lang, "search objects", (ctx, ds) -> WebEdit.Reply.ok(WebObjects.search(ctx, q, jevisClass, limit)));
    }

    // ---------------------------------------------------------------- units and class icons

    @GET
    @Path("units")
    @Produces(MediaType.APPLICATION_JSON)
    public Response units(@Context HttpHeaders headers, @QueryParam("lang") String lang) {
        return run(headers, lang, "list the units", (ctx, ds) -> WebEdit.Reply.ok(WebObjects.unitList()));
    }

    /** the icon of a class (the file next to its class definition), 404 if it has none; any logged in user */
    @GET
    @Path("classes/{name}/icon")
    public Response classIcon(@Context HttpHeaders headers, @PathParam("name") String name) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(headers::getRequestHeader);
            List<File> icons;
            synchronized (ClassFileStore.LOCK) {
                icons = new ClassFileStore(Config.getClassDir()).iconFiles(name);
            }
            if (icons.isEmpty()) return Response.status(Response.Status.NOT_FOUND).build();
            File icon = icons.get(0);
            String lower = icon.getName().toLowerCase(Locale.ROOT);
            String type = lower.endsWith(".gif") ? "image/gif" : lower.endsWith(".jpg") ? "image/jpeg" : "image/png";
            return Response.ok(Files.readAllBytes(icon.toPath()), type)
                    .header("Cache-Control", "private, max-age=86400").build();
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not read the icon of class {}", name, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    // ---------------------------------------------------------------- object

    @GET
    @Path("objects/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response object(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang) {
        return run(headers, lang, "read object " + id, (ctx, ds) -> WebEdit.Reply.ok(WebObjects.object(ctx, id)));
    }

    @PUT
    @Path("objects/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response rename(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "rename object " + id, (ctx, ds) -> WebObjects.rename(ctx, id, body));
    }

    @DELETE
    @Path("objects/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response delete(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("version") String version,
                           @QueryParam("lang") String lang) {
        return run(headers, lang, "delete object " + id, (ctx, ds) -> WebObjects.delete(ctx, id, version));
    }

    @PUT
    @Path("objects/{id}/attributes/{name}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response setValue(@Context HttpHeaders headers, @PathParam("id") long id, @PathParam("name") String name,
                             @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "set " + name + " of " + id, (ctx, ds) -> WebObjects.setValue(ctx, id, name, body));
    }

    @PUT
    @Path("objects/{id}/attributes/{name}/settings")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response setSettings(@Context HttpHeaders headers, @PathParam("id") long id, @PathParam("name") String name,
                                @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "set the settings of " + name + " of " + id, (ctx, ds) -> WebObjects.setSettings(ctx, id, name, body));
    }

    @GET
    @Path("objects/{id}/attributes/{name}/samples")
    @Produces(MediaType.APPLICATION_JSON)
    public Response samples(@Context HttpHeaders headers, @PathParam("id") long id, @PathParam("name") String name,
                            @QueryParam("from") String from, @QueryParam("until") String until, @QueryParam("limit") Integer limit,
                            @QueryParam("lang") String lang) {
        return run(headers, lang, "read the history of " + name + " of " + id,
                (ctx, ds) -> WebEdit.Reply.ok(WebObjects.samples(ctx, id, name, from, until, limit)));
    }

    @DELETE
    @Path("objects/{id}/attributes/{name}/samples")
    @Produces(MediaType.APPLICATION_JSON)
    public Response deleteSamples(@Context HttpHeaders headers, @PathParam("id") long id, @PathParam("name") String name,
                                  @QueryParam("ts") String ts, @QueryParam("from") String from, @QueryParam("until") String until,
                                  @QueryParam("dependents") String dependents, @QueryParam("reason") String reason,
                                  @QueryParam("lang") String lang) {
        return run(headers, lang, "delete samples of " + name + " of " + id,
                (ctx, ds) -> WebObjects.deleteSamples(ctx, id, name, ts, from, until, "true".equalsIgnoreCase(dependents), reason));
    }

    // ---------------------------------------------------------------- E10.3 calculation output, recalculation, bulk changes

    @PUT
    @Path("objects/{id}/calculation/output")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response setOutput(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "set the output of " + id, (ctx, ds) -> WebDataSettings.setOutput(ctx, id, body));
    }

    @POST
    @Path("objects/{id}/recalculate/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response recalculatePreview(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "preview the recalculation of " + id,
                (ctx, ds) -> WebEdit.Reply.ok(WebDataSettings.recalculatePreview(ctx, id, body)));
    }

    @POST
    @Path("objects/{id}/recalculate")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response recalculate(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "recalculate " + id, (ctx, ds) -> WebDataSettings.recalculate(ctx, id, body));
    }

    @POST
    @Path("objects/{id}/bulk/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response bulkPreview(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "preview a bulk change below " + id,
                (ctx, ds) -> WebEdit.Reply.ok(WebDataSettings.bulkPreview(ctx, id, body)));
    }

    @POST
    @Path("objects/{id}/bulk")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response bulk(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "apply a bulk change below " + id, (ctx, ds) -> WebDataSettings.bulkApply(ctx, id, body));
    }

    @GET
    @Path("objects/{id}/attributes/{name}/file")
    public Response file(@Context HttpHeaders headers, @PathParam("id") long id, @PathParam("name") String name,
                         @QueryParam("ts") String ts) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(headers::getRequestHeader);
            WebObjects.Ctx ctx = new WebObjects.Ctx(new WebObjectsSql(ds, false), "en");
            WebObjects.FileContent file;
            try {
                file = WebObjects.file(ctx, id, name, ts);
            } catch (WebEdit.Stop stop) {
                return stop.reply.toResponse();
            }
            String encoded = URLEncoder.encode(file.name, StandardCharsets.UTF_8).replace("+", "%20");
            return Response.ok(file.content, MediaType.APPLICATION_OCTET_STREAM)
                    .header("Content-Disposition", "attachment; filename*=UTF-8''" + encoded)
                    .header("Cache-Control", "no-store").build();
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not read the file {} of {}", name, id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    @POST
    @Path("objects/{id}/attributes/{name}/file")
    @Consumes(MediaType.WILDCARD)
    @Produces(MediaType.APPLICATION_JSON)
    public Response uploadFile(@Context HttpHeaders headers, @PathParam("id") long id, @PathParam("name") String name,
                               @QueryParam("from") String from, @QueryParam("filename") String fileName,
                               @QueryParam("lang") String lang, InputStream body) {
        byte[] content;
        try {
            content = read(body, WebObjects.MAX_FILE_BYTES);
        } catch (IOException e) {
            return Response.status(413).entity("The file is larger than 20 MB").build();
        }
        return run(headers, lang, "upload a file to " + name + " of " + id,
                (ctx, ds) -> WebObjects.uploadFile(ctx, id, name, from, fileName, content));
    }

    private static byte[] read(InputStream in, int max) throws IOException {
        if (in == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[64 * 1024];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
            if (out.size() > max) throw new IOException("too large");
        }
        return out.toByteArray();
    }

    // ---------------------------------------------------------------- create, move, link, copy

    @GET
    @Path("objects/{id}/classes")
    @Produces(MediaType.APPLICATION_JSON)
    public Response classes(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang) {
        return run(headers, lang, "list the classes below " + id, (ctx, ds) -> WebEdit.Reply.ok(WebObjects.classes(ctx, id)));
    }

    @POST
    @Path("objects")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response create(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "create objects", (ctx, ds) -> WebObjects.create(ctx, body));
    }

    @POST
    @Path("objects/{id}/move")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response move(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "move object " + id, (ctx, ds) -> WebObjects.move(ctx, id, body));
    }

    @POST
    @Path("objects/{id}/link")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response link(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return run(headers, lang, "link object " + id, (ctx, ds) -> WebObjects.link(ctx, id, body));
    }

    @POST
    @Path("objects/{id}/copy")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response copy(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        /* the job gets its own data source with the caller's login, opened now (while the request headers exist) */
        return run(headers, lang, "copy object " + id, (ctx, ds) -> WebObjects.startCopy(ctx, WebObjects.JOBS,
                () -> new WebObjectsSql(new SQLDataSource(headers::getRequestHeader), true), id, body));
    }

    @GET
    @Path("jobs/{job}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response job(@Context HttpHeaders headers, @PathParam("job") String job) {
        return run(headers, null, "read job " + job, (ctx, ds) -> WebEdit.Reply.ok(WebObjects.job(WebObjects.JOBS, ctx.env, job)));
    }

    @DELETE
    @Path("jobs/{job}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response cancelJob(@Context HttpHeaders headers, @PathParam("job") String job) {
        return run(headers, null, "cancel job " + job, (ctx, ds) -> WebEdit.Reply.ok(WebObjects.cancel(WebObjects.JOBS, ctx.env, job)));
    }
}
