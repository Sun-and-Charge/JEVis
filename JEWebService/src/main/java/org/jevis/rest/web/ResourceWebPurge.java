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

import javax.security.sasl.AuthenticationException;
import java.nio.file.Files;

/**
 * "Delete organisation" for Sys Admins (tender point 16, docs/EXPORT-HANDOVER.md section 5).
 */
@Path("/JEWebService/v1/web/admin")
public class ResourceWebPurge {

    private static final Logger logger = LogManager.getLogger(ResourceWebPurge.class);
    /** one purge at a time on the server */
    private static final Object LOCK = new Object();

    private static WebEdit.Reply sysAdminOnly(SQLDataSource ds) throws Exception {
        return ds.getCurrentUser().isSysAdmin() ? null : WebAdmin.error(403, "SYS_ADMIN", "Only Sys Admins may delete organisations");
    }

    @GET
    @Path("organisations/{id}/purge-preview")
    @Produces(MediaType.APPLICATION_JSON)
    public Response preview(@Context HttpHeaders headers, @PathParam("id") long id) {
        return ResourceWebExports.run(headers, "preview the deletion of " + id, (ds, env) -> {
            WebEdit.Reply denied = sysAdminOnly(ds);
            if (denied != null) return denied;
            OrganisationPurge.Preview preview = OrganisationPurge.preview(ds, id);
            if (!preview.objects.containsKey(id)) return WebEdit.Reply.notFound("Organisation not found");
            return WebEdit.Reply.ok(OrganisationPurge.json(preview, ds));
        });
    }

    @POST
    @Path("organisations/{id}/purge")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response purge(@Context HttpHeaders headers, @PathParam("id") long id, String body) {
        return ResourceWebExports.run(headers, "delete organisation " + id, (ds, env) -> {
            WebEdit.Reply denied = sysAdminOnly(ds);
            if (denied != null) return denied;
            synchronized (LOCK) {
                return OrganisationPurge.purge(ds, id, WebEdit.body(body));
            }
        });
    }

    @GET
    @Path("purges")
    @Produces(MediaType.APPLICATION_JSON)
    public Response records(@Context HttpHeaders headers) {
        return ResourceWebExports.run(headers, "list the deletion records", (ds, env) -> {
            WebEdit.Reply denied = sysAdminOnly(ds);
            if (denied != null) return denied;
            return WebEdit.Reply.ok(OrganisationPurge.records());
        });
    }

    @GET
    @Path("purges/{id}/pdf")
    public Response pdf(@Context HttpHeaders headers, @PathParam("id") String id) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(headers::getRequestHeader);
            if (!ds.getCurrentUser().isSysAdmin()) return WebAdmin.error(403, "SYS_ADMIN", "Only Sys Admins").toResponse();
            java.nio.file.Path file = OrganisationPurge.recordPdf(id);
            if (file == null) return WebEdit.Reply.notFound("Record not found").toResponse();
            return Response.ok(Files.readAllBytes(file), "application/pdf")
                    .header("Content-Disposition", ResourceWebIso.contentDisposition("Loeschprotokoll_" + id + ".pdf"))
                    .header("Cache-Control", "no-store").build();
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not read deletion record {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }
}
