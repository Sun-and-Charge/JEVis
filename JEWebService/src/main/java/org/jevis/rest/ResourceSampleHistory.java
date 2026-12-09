/**
 * Copyright (C) JEVis contributors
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
package org.jevis.rest;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.SampleHistory;
import org.joda.time.DateTime;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;
import org.joda.time.format.ISODateTimeFormat;

import javax.security.sasl.AuthenticationException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * R11 traceable corrections (docs/CORRECTIONS.md): the recorded corrections of an attribute for the Control Center,
 * {@code GET /objects/{id}/attributes/{attribute}/history?from=&until=} (read right). {@code from} and {@code until}
 * filter the time stamps of the samples (format {@code yyyyMMdd'T'HHmmss} in UTC as the samples endpoint, or ISO).
 * Answer: a JSON array of {@code {id, object, attribute, timestamp, kind, oldValue, oldNote, newValue, newNote,
 * changedAt, userId, user, reason, source}}, newest change first; empty without migration V18.
 */
@Path("/JEWebService/v1/objects/{id}/attributes/{attribute}/history")
public class ResourceSampleHistory {

    private static final Logger logger = LogManager.getLogger(ResourceSampleHistory.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter COMPACT = DateTimeFormat.forPattern("yyyyMMdd'T'HHmmss").withZoneUTC();

    @GET
    @Logged
    @Produces(MediaType.APPLICATION_JSON)
    public Response history(@Context HttpHeaders httpHeaders, @PathParam("id") long id,
                            @PathParam("attribute") String attribute, @QueryParam("from") String from,
                            @QueryParam("until") String until) {
        SQLDataSource ds = null;
        try {
            DateTime start = parse(from);
            DateTime end = parse(until);
            ds = new SQLDataSource(httpHeaders::getRequestHeader);
            JsonObject object = ds.getObject(id);
            if (object == null) return Response.status(Response.Status.NOT_FOUND).entity("Object not found").build();
            boolean readable;
            try {
                readable = ds.getUserManager().canRead(object);
            } catch (Exception e) {
                readable = false;
            }
            if (!readable) return Response.status(Response.Status.FORBIDDEN).entity("Object is not accessible").build();
            List<Map<String, Object>> result = new ArrayList<>();
            for (SampleHistory.Entry entry : ds.getSampleHistory(id, attribute, start, end)) result.add(entry.toJson());
            return Response.ok(MAPPER.writeValueAsString(result)).type(MediaType.APPLICATION_JSON).build();
        } catch (IllegalArgumentException ex) {
            return Response.status(Response.Status.BAD_REQUEST).entity("Invalid from or until").build();
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not read the corrections of {}:{}", id, attribute, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    /** @return the time of {@code yyyyMMdd'T'HHmmss} (UTC) or ISO, null if empty */
    static DateTime parse(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String t = text.trim();
        try {
            return COMPACT.parseDateTime(t);
        } catch (IllegalArgumentException e) {
            return ISODateTimeFormat.dateTimeParser().withOffsetParsed().parseDateTime(t);
        }
    }
}
