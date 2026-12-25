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
 * Free object groups (tender point R19 part 2): list, read, preview, create, change, sync, delete and the comparison
 * of groups. The logic is in {@link WebGroups}.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebGroups {

    @GET
    @Path("groups")
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@Context HttpHeaders headers, @QueryParam("lang") String lang, @QueryParam("scope") Long scope) {
        return ResourceWebObjects.run(headers, lang, "list groups", (ctx, ds) -> WebEdit.Reply.ok(WebGroups.list(ctx, scope)));
    }

    @GET
    @Path("groups/{id: \\d+}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response read(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id) {
        return ResourceWebObjects.run(headers, lang, "read the group " + id, (ctx, ds) -> WebEdit.Reply.ok(WebGroups.read(ctx, id)));
    }

    @POST
    @Path("groups/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response preview(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "preview a group", (ctx, ds) -> WebEdit.Reply.ok(WebGroups.preview(ctx, body)));
    }

    @POST
    @Path("groups/compare")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response compare(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "compare groups", (ctx, ds) -> WebEdit.Reply.ok(WebGroups.compare(ctx, body)));
    }

    @POST
    @Path("groups")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response create(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "create a group", (ctx, ds) -> WebGroups.create(ctx, body, DateTime.now()));
    }

    @PUT
    @Path("groups/{id: \\d+}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response update(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id, String body) {
        return ResourceWebObjects.run(headers, lang, "change the group " + id, (ctx, ds) -> WebGroups.update(ctx, id, body, DateTime.now()));
    }

    @POST
    @Path("groups/{id: \\d+}/sync")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response sync(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id, String body) {
        return ResourceWebObjects.run(headers, lang, "sync the group " + id, (ctx, ds) -> WebGroups.sync(ctx, id, body, DateTime.now()));
    }

    @DELETE
    @Path("groups/{id: \\d+}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response delete(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id,
                           @QueryParam("version") String version, @QueryParam("deleteRows") boolean deleteRows) {
        return ResourceWebObjects.run(headers, lang, "delete the group " + id, (ctx, ds) -> WebGroups.delete(ctx, id, version, deleteRows));
    }
}
