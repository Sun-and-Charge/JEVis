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
 * Measured saving of an action against its baseline (tender point R19 part 3). Writing the baseline is part of
 * {@code PUT /actions/items/{id}} ({@link ResourceWebEditIso}); the logic is in {@link WebSavings}.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebSavings {

    @GET
    @Path("actions/items/{id: \\d+}/savings")
    @Produces(MediaType.APPLICATION_JSON)
    public Response savings(@Context HttpHeaders headers, @PathParam("id") long id, @QueryParam("until") String until) {
        return WebEdit.run(headers, "read the savings of " + id, store -> WebSavings.savings(store, id, until, DateTime.now()));
    }
}
