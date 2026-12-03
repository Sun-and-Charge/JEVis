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

/**
 * Stage E10.5 "Dienste" page (docs/WEB-API.md "E10.5 service status"): the services, their enable flag and cycle,
 * and the health of the data pipeline. The logic is in {@link WebServices} and {@link WebHealth}.
 */
@Path("/JEWebService/v1/web/admin")
public class ResourceWebServices {

    @GET
    @Path("services")
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@Context HttpHeaders headers, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "list the services", (ctx, ds) -> WebEdit.Reply.ok(WebServices.list(ctx)));
    }

    @PUT
    @Path("services/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response update(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "change service " + id, (ctx, ds) -> WebServices.update(ctx, id, body));
    }

    @GET
    @Path("health")
    @Produces(MediaType.APPLICATION_JSON)
    public Response health(@Context HttpHeaders headers, @QueryParam("site") Long site, @QueryParam("lang") String lang) {
        return ResourceWebObjects.run(headers, lang, "check the health of the data pipeline",
                (ctx, ds) -> WebEdit.Reply.ok(WebHealth.health(ctx, site)));
    }
}
