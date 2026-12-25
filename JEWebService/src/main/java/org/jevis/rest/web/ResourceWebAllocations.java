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
import org.joda.time.DateTime;

/**
 * Allocation by area or percentage (tender point R19 part 1): list, read, area rows, preview, create, change and
 * delete. The logic is in {@link WebAllocations}.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebAllocations {

    @GET
    @Path("allocations")
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@Context HttpHeaders headers, @QueryParam("lang") String lang, @QueryParam("site") Long site) {
        return ResourceWebObjects.run(headers, lang, "list allocations", (ctx, ds) -> WebEdit.Reply.ok(WebAllocations.list(ctx, site)));
    }

    @GET
    @Path("allocations/areas")
    @Produces(MediaType.APPLICATION_JSON)
    public Response areas(@Context HttpHeaders headers, @QueryParam("lang") String lang, @QueryParam("site") Long site) {
        return ResourceWebObjects.run(headers, lang, "list area rows", (ctx, ds) -> WebEdit.Reply.ok(WebAllocations.areas(ctx, site)));
    }

    @GET
    @Path("allocations/{id: \\d+}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response read(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id) {
        return ResourceWebObjects.run(headers, lang, "read the allocation " + id, (ctx, ds) -> WebEdit.Reply.ok(WebAllocations.read(ctx, id)));
    }

    @POST
    @Path("allocations/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response preview(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "preview an allocation", (ctx, ds) -> WebEdit.Reply.ok(WebAllocations.preview(ctx, body)));
    }

    @POST
    @Path("allocations")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response create(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "create an allocation", (ctx, ds) -> WebAllocations.create(ctx, body, DateTime.now()));
    }

    @PUT
    @Path("allocations/{id: \\d+}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response update(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id, String body) {
        return ResourceWebObjects.run(headers, lang, "change the allocation " + id, (ctx, ds) -> WebAllocations.update(ctx, id, body, DateTime.now()));
    }

    @DELETE
    @Path("allocations/{id: \\d+}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response delete(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id,
                           @QueryParam("version") String version, @QueryParam("deleteRows") boolean deleteRows) {
        return ResourceWebObjects.run(headers, lang, "delete the allocation " + id, (ctx, ds) -> WebAllocations.delete(ctx, id, version, deleteRows));
    }
}
