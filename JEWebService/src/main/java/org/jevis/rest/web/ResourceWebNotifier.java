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

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.*;
import jakarta.ws.rs.container.AsyncResponse;
import jakarta.ws.rs.container.Suspended;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.operation.DeviceCommand;

import javax.security.sasl.AuthenticationException;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Tender point 14: the endpoints of the JENotifier instances (service user, API key; docs/WRITE-BACK.md section 4
 * "JENotifier command JSON"): long poll with atomic claim, result, heartbeat. The caller needs read on the JENotifier
 * service object; a command is claimed only by the point's JENotifier, or for points without one by a default
 * instance (attribute "Default" missing, empty or true).
 */
@Path("/JEWebService/v1/web/notifier")
public class ResourceWebNotifier {

    private static final Logger logger = LogManager.getLogger(ResourceWebNotifier.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @GET
    @Path("{serviceId}/commands")
    @Produces(MediaType.APPLICATION_JSON)
    public void poll(@Context HttpHeaders headers, @PathParam("serviceId") long serviceId, @QueryParam("wait") Integer wait,
                     @Suspended AsyncResponse async) {
        int seconds = wait == null ? 0 : Math.max(0, Math.min(WebOperation.MAX_WAIT_SECONDS, wait));
        SQLDataSource ds = null;
        List<Map<String, Object>> claimed;
        long userId;
        Set<Long> examined = new HashSet<>();
        try {
            ds = new SQLDataSource(headers::getRequestHeader);
            WebObjects.Ctx ctx = new WebObjects.Ctx(new WebObjectsSql(ds, false), "de");
            ResourceWebOperation.SqlOps ops = new ResourceWebOperation.SqlOps(ds);
            claimed = WebOperation.claim(ctx, ops, serviceId);
            userId = ds.getCurrentUser().getUserID();
            if (claimed.isEmpty() && seconds > 0 && ops.commands().isAvailable()) {
                for (DeviceCommand c : ops.commands().pending(WebOperation.CLAIM_SCAN)) examined.add(c.id);
            }
        } catch (WebEdit.Stop stop) {
            resume(async, stop.reply);
            return;
        } catch (AuthenticationException ex) {
            async.resume(Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build());
            return;
        } catch (Exception ex) {
            logger.error("Could not claim the commands of JENotifier {}", serviceId, ex);
            async.resume(Response.serverError().build());
            return;
        } finally {
            Config.CloseDS(ds);
        }
        if (!claimed.isEmpty() || seconds == 0) {
            resume(async, WebEdit.Reply.ok(claimed));
            return;
        }
        NotifierPolls polls = NotifierPolls.get();
        NotifierPolls.Waiter waiter = new NotifierPolls.Waiter(serviceId, userId, System.currentTimeMillis() + seconds * 1000L,
                examined, commands -> resume(async, WebEdit.Reply.ok(commands)));
        async.setTimeout(seconds + 10L, TimeUnit.SECONDS);
        async.setTimeoutHandler(r -> polls.finish(waiter, new ArrayList<>()));
        polls.await(waiter);
    }

    private static void resume(AsyncResponse async, WebEdit.Reply reply) {
        try {
            async.resume(reply.toResponse());
        } catch (Exception e) {
            logger.error("Could not answer a JENotifier poll", e);
            async.resume(Response.serverError().build());
        }
    }

    @POST
    @Path("{serviceId}/commands/{commandId}/result")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response result(@Context HttpHeaders headers, @PathParam("serviceId") long serviceId, @PathParam("commandId") long commandId,
                           String body) {
        return ResourceWebOperation.run(headers, "de", "store the result of command " + commandId,
                (ds, ctx, ops) -> WebOperation.result(ctx, ops, serviceId, commandId, WebEdit.body(body)));
    }

    @POST
    @Path("{serviceId}/heartbeat")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response heartbeat(@Context HttpHeaders headers, @PathParam("serviceId") long serviceId, String body) {
        return ResourceWebOperation.run(headers, "de", "store the heartbeat of JENotifier " + serviceId,
                (ds, ctx, ops) -> WebEdit.Reply.ok(WebOperation.heartbeat(ctx, ops, serviceId,
                        body == null || body.trim().isEmpty() ? MAPPER.createObjectNode() : WebEdit.body(body))));
    }
}
