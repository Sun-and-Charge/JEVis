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

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.joda.time.DateTime;

/**
 * {@code GET /web/tasks}: the open entries of the modules as the dashboard widget "Tasks" lists them (tender point
 * 05), for the Control Center.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebTasks {

    @GET
    @Path("tasks")
    @Produces(MediaType.APPLICATION_JSON)
    public Response tasks(@Context HttpHeaders httpHeaders, @QueryParam("sources") String sources,
                          @QueryParam("scope") Long scope, @QueryParam("status") String status,
                          @QueryParam("days") Integer days, @QueryParam("limit") Integer limit) {
        return WebEdit.run(httpHeaders, "list the tasks", store -> WebEdit.Reply.ok(
                WebTasks.list(store, WebTasks.Query.parse(sources, scope, status, days, limit), DateTime.now())));
    }
}
