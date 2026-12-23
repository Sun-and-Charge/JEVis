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
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import javax.security.sasl.AuthenticationException;
import java.io.File;
import java.io.RandomAccessFile;

/**
 * Tender point 06: the map of the sites and buildings ({@code GET /web/map}) and the self-hosted OpenStreetMap
 * extract it is drawn on ({@code GET /web/tiles/basemap.pmtiles}, single byte ranges), see docs/WEB-API.md.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebMap {

    static final String TILES_TYPE = "application/vnd.pmtiles";
    private static final Logger logger = LogManager.getLogger(ResourceWebMap.class);

    @GET
    @Path("map")
    @Produces(MediaType.APPLICATION_JSON)
    public Response map(@Context HttpHeaders httpHeaders, @QueryParam("scope") String scope) {
        Long scopeId;
        try {
            scopeId = scope(scope);
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST).entity(e.getMessage()).type(MediaType.TEXT_PLAIN).build();
        }
        return WebEdit.runSql(httpHeaders, "list the map places",
                (sql, store) -> WebEdit.Reply.ok(WebMap.places(store, scopeId, Config.getTilesFile(),
                        new WebFaults.States(store, DateTime.now()))));
    }

    /**
     * {@code GET /web/rows/faults?ids=1,2,3&lang=de&timeZone=Europe/Berlin}: the faults of rows for the Control Center
     */
    @GET
    @Path("rows/faults")
    @Produces(MediaType.APPLICATION_JSON)
    public Response rowFaults(@Context HttpHeaders httpHeaders, @QueryParam("ids") String ids,
                              @QueryParam("lang") String lang, @QueryParam("timeZone") String timeZone) {
        DateTimeZone zone;
        try {
            zone = timeZone == null || timeZone.trim().isEmpty() ? DateTimeZone.forID("Europe/Berlin") : DateTimeZone.forID(timeZone.trim());
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST).entity("Unknown time zone").type(MediaType.TEXT_PLAIN).build();
        }
        return WebEdit.runSql(httpHeaders, "read the faults of rows",
                (sql, store) -> WebEdit.Reply.ok(WebFaults.rowFaults(store, ids, lang, zone, DateTime.now())));
    }

    /**
     * @return the scope object id, null for all places
     * @throws IllegalArgumentException if it is not a positive number
     */
    static Long scope(String scope) {
        if (scope == null || scope.trim().isEmpty() || "-1".equals(scope.trim())) return null;
        try {
            long id = Long.parseLong(scope.trim());
            if (id > 0) return id;
        } catch (NumberFormatException e) {
            /* below */
        }
        throw new IllegalArgumentException("Invalid scope");
    }

    @GET
    @Path("tiles/basemap.pmtiles")
    public Response tiles(@Context HttpHeaders httpHeaders, @HeaderParam("Range") String rangeHeader,
                          @HeaderParam("If-None-Match") String ifNoneMatch) {
        SQLDataSource sql = null;
        try {
            /* logged-in users only (the bandwidth of the server) */
            sql = new SQLDataSource(httpHeaders::getRequestHeader);
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not check the login for the map tiles", ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(sql);
        }
        try {
            return tilesFile(Config.getTilesFile(), rangeHeader, ifNoneMatch);
        } catch (Exception ex) {
            logger.error("Could not send the map tiles", ex);
            return Response.serverError().build();
        }
    }

    /**
     * @return the file (200, or 206 for a single range, 416 if it cannot be satisfied, 304 if the ETag matches), 404
     * if it is missing
     */
    static Response tilesFile(File file, String rangeHeader, String ifNoneMatch) {
        if (file == null || !file.isFile()) {
            return Response.status(Response.Status.NOT_FOUND).entity("No map tiles on this server").type(MediaType.TEXT_PLAIN).build();
        }
        long length = file.length();
        String etag = etag(file);
        if (ifNoneMatch != null && ifNoneMatch.contains(etag)) {
            return Response.notModified().header("ETag", etag).header("Cache-Control", "private, max-age=86400").build();
        }
        long[] range = ResourceWebDashboard.range(rangeHeader, length);
        if (range == ResourceWebDashboard.UNSATISFIABLE) {
            return Response.status(416).header("Content-Range", "bytes */" + length).header("Accept-Ranges", "bytes").build();
        }
        long start = range != null ? range[0] : 0L;
        long end = range != null ? range[1] : length - 1;
        long count = Math.max(0L, end - start + 1);
        StreamingOutput body = output -> {
            try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
                raf.seek(start);
                byte[] buffer = new byte[64 * 1024];
                long left = count;
                while (left > 0) {
                    int n = raf.read(buffer, 0, (int) Math.min(buffer.length, left));
                    if (n < 0) break;
                    output.write(buffer, 0, n);
                    left -= n;
                }
            }
        };
        Response.ResponseBuilder builder = Response.status(range != null ? 206 : 200).entity(body).type(TILES_TYPE)
                .header("Accept-Ranges", "bytes")
                .header("Content-Length", count)
                /* the tiles are compressed already; "identity" keeps Jersey's EncodingFilter from gzipping the body
                   while Content-Length gives the uncompressed size */
                .header("Content-Encoding", "identity")
                .header("Cache-Control", "private, max-age=86400")
                .header("ETag", etag)
                .header("X-Content-Type-Options", "nosniff");
        if (range != null) builder.header("Content-Range", "bytes " + start + "-" + end + "/" + length);
        return builder.build();
    }

    /** a new ETag when the file is replaced (size and modification time) */
    static String etag(File file) {
        return "\"" + Long.toHexString(file.length()) + "-" + Long.toHexString(file.lastModified()) + "\"";
    }
}
