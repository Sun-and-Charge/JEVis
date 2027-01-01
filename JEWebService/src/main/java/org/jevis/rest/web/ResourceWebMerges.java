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

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.joda.time.DateTime;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Merged series of a meter (R07): list, read, preview, create, change, delete and the share of each source. The logic
 * is in {@link WebMerges}.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebMerges {

    @GET
    @Path("merges")
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@Context HttpHeaders headers, @QueryParam("lang") String lang, @QueryParam("scope") Long scope) {
        return ResourceWebObjects.run(headers, lang, "list merged series", (ctx, ds) -> WebEdit.Reply.ok(WebMerges.list(ctx, scope)));
    }

    @GET
    @Path("merges/{id: \\d+}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response read(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id) {
        return ResourceWebObjects.run(headers, lang, "read the merged series " + id, (ctx, ds) -> WebEdit.Reply.ok(WebMerges.read(ctx, id)));
    }

    @POST
    @Path("merges/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response preview(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "preview a merged series", (ctx, ds) -> WebEdit.Reply.ok(WebMerges.preview(ctx, body, DateTime.now())));
    }

    @POST
    @Path("merges")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response create(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "create a merged series", (ctx, ds) -> WebMerges.create(ctx, body, DateTime.now()));
    }

    @PUT
    @Path("merges/{id: \\d+}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response update(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id, String body) {
        return ResourceWebObjects.run(headers, lang, "change the merged series " + id, (ctx, ds) -> WebMerges.update(ctx, id, body, DateTime.now()));
    }

    @DELETE
    @Path("merges/{id: \\d+}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response delete(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id,
                           @QueryParam("version") String version) {
        return ResourceWebObjects.run(headers, lang, "delete the merged series " + id, (ctx, ds) -> WebMerges.delete(ctx, id, version));
    }

    /** share of each source per month or year: JSON, or {@code format=csv|xlsx} */
    @GET
    @Path("merges/{id: \\d+}/shares")
    @Produces({MediaType.APPLICATION_JSON, "text/csv", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"})
    public Response shares(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id,
                           @QueryParam("from") String from, @QueryParam("to") String to, @QueryParam("by") String by,
                           @QueryParam("format") String format) {
        boolean csv = "csv".equalsIgnoreCase(format), xlsx = "xlsx".equalsIgnoreCase(format);
        if (!csv && !xlsx) {
            return ResourceWebObjects.run(headers, lang, "read the source shares of " + id, (ctx, ds) -> WebEdit.Reply.ok(WebMerges.shares(ctx, id, from, to, by)));
        }
        Response[] file = new Response[1];
        Response r = ResourceWebObjects.run(headers, lang, "export the source shares of " + id, (ctx, ds) -> {
            boolean de = WebDataSettings.german(ctx.lang);
            Map<String, Object> table = WebMerges.shares(ctx, id, from, to, by);
            byte[] bytes = xlsx ? WebMerges.sharesXlsx(table, de) : WebMerges.sharesCsv(table, de).getBytes(StandardCharsets.UTF_8);
            String name = (de ? "Quellenanteile_" : "Source_shares_") + id + "_" + DateTime.now().toString("yyyy-MM-dd") + (xlsx ? ".xlsx" : ".csv");
            file[0] = Response.ok(bytes)
                    .type(xlsx ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "text/csv; charset=UTF-8")
                    .header("Content-Disposition", ResourceWebIso.contentDisposition(name))
                    .header("Cache-Control", "no-store").build();
            return WebEdit.Reply.noContent();
        });
        return file[0] != null ? file[0] : r;
    }
}
