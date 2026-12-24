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
import org.glassfish.jersey.media.multipart.FormDataBodyPart;
import org.glassfish.jersey.media.multipart.FormDataParam;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stage E10.4 web administration of data sources, channels and the CSV/XLSX import (docs/WEB-API.md "E10.4 data
 * sources, channels and CSV import"). The logic is in {@link WebDataSources} and {@link WebImport}.
 */
@Path("/JEWebService/v1/web/admin")
public class ResourceWebDataSources {

    // ---------------------------------------------------------------- data sources

    @GET
    @Path("datasources")
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@Context HttpHeaders headers, @QueryParam("site") Long site, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "list the data sources", (ctx, ds) -> WebEdit.Reply.ok(WebDataSources.list(AreaReadouts.forCaller(ctx), site)));
    }

    @GET
    @Path("datasources/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response detail(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "read data source " + id, (ctx, ds) -> WebEdit.Reply.ok(WebDataSources.detail(AreaReadouts.forCaller(ctx), id)));
    }

    @POST
    @Path("datasources/{id}/trigger")
    @Produces(MediaType.APPLICATION_JSON)
    public Response trigger(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "trigger data source " + id, (ctx, ds) -> WebDataSources.trigger(ctx, id));
    }

    /** R08 UTILMD master data as suggestions for the meters, logic in {@link WebMasterData} */
    @GET
    @Path("datasources/{id}/masterdata")
    @Produces(MediaType.APPLICATION_JSON)
    public Response masterData(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "read the master data of data source " + id, (ctx, ds) -> WebEdit.Reply.ok(WebMasterData.list(ctx, id)));
    }

    @POST
    @Path("datasources/{id}/masterdata/accept")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response acceptMasterData(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "accept master data of data source " + id, (ctx, ds) -> WebMasterData.accept(ctx, id, body));
    }

    @POST
    @Path("datasources/{id}/masterdata/dismiss")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response dismissMasterData(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "dismiss master data of data source " + id, (ctx, ds) -> WebMasterData.dismiss(ctx, id, body));
    }

    /** MQTT topic browser, logic in {@link WebMqtt} */
    @POST
    @Path("datasources/{id}/mqtt/browse")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response browseMqtt(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "browse the MQTT topics of data source " + id, (ctx, ds) -> WebMqtt.browse(ctx, id, body));
    }

    @GET
    @Path("objects/{id}/target-classes")
    @Produces(MediaType.APPLICATION_JSON)
    public Response targetClasses(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "list the target classes below " + id,
                (ctx, ds) -> WebEdit.Reply.ok(WebDataSources.targetClasses(ctx, id)));
    }

    @POST
    @Path("objects/{id}/target-object")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response createTargetObject(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "create a target object below " + id,
                (ctx, ds) -> WebDataSources.createTargetObject(ctx, id, body));
    }

    // ---------------------------------------------------------------- import

    @POST
    @Path("import/files")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    public Response upload(@Context HttpHeaders headers, @QueryParam("lang") String lang, @FormDataParam("file") FormDataBodyPart file) {
        String name = file != null && file.getContentDisposition() != null
                ? ResourceWebEditIso.headerFileName(file.getContentDisposition().getFileName()) : null;
        byte[] content;
        try (InputStream in = file != null ? file.getValueAs(InputStream.class) : null) {
            content = read(in, WebImport.MAX_FILE_BYTES);
        } catch (IOException e) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", WebImport.CODE_TOO_LARGE);
            body.put("message", "The file is larger than 20 MB");
            return Response.status(413).entity(body).type(MediaType.APPLICATION_JSON).build();
        }
        return ResourceWebObjects.run(headers, lang, "upload an import file", (ctx, ds) -> WebImport.upload(ctx, WebImport.STORE, name, content));
    }

    @POST
    @Path("import/parse")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response parse(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "read an import file", (ctx, ds) -> WebEdit.Reply.ok(WebImport.reparse(ctx, WebImport.STORE, body)));
    }

    @POST
    @Path("import/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response preview(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "preview an import", (ctx, ds) -> WebEdit.Reply.ok(WebImport.preview(ctx, WebImport.STORE, body)));
    }

    @POST
    @Path("import")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response importValues(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "import values", (ctx, ds) -> WebImport.apply(ctx, WebImport.STORE, body));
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
}
