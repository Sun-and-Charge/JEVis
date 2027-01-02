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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import javax.security.sasl.AuthenticationException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code GET /web/start?scope=&lang=&timeZone=}: the start page of the web app and the Control Center (design system
 * 12, phase 7), see {@link WebStart}. Each area is computed on its own; an area that fails is left out and logged.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebStart {

    private static final Logger logger = LogManager.getLogger(ResourceWebStart.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @GET
    @Path("start")
    @Produces(MediaType.APPLICATION_JSON)
    public Response start(@Context HttpHeaders headers, @QueryParam("scope") Long scope,
                          @QueryParam("lang") String lang, @QueryParam("timeZone") String timeZone) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(headers::getRequestHeader);
            String language = WebEdit.language(lang, headers);
            DateTimeZone zone = ResourceWebNotes.zone(timeZone);
            Map<String, Object> result = build(ds, scope != null && scope > 0 ? scope : null, language, zone, DateTime.now(zone));
            if (result == null) return Response.status(Response.Status.NOT_FOUND).build();
            return Response.ok(MAPPER.writeValueAsString(result)).type(MediaType.APPLICATION_JSON)
                    .header("Cache-Control", "no-store").build();
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not build the start page", ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    /** @return the answer, null if the scope is not readable */
    @SuppressWarnings("unchecked")
    static Map<String, Object> build(SQLDataSource ds, Long scope, String language, DateTimeZone zone, DateTime now) throws Exception {
        ResourceWebModules.Lookup lookup = ResourceWebModules.lookup(ds);
        JsonObject scopeObject = scope != null ? lookup.object(scope) : null;
        if (scope != null && scopeObject == null) return null;
        Map<String, Object> counts = ResourceWebModules.moduleCounts(lookup.readable());
        ResourceWebRegisters.Classes classes = ResourceWebRegisters.Classes.fromCache();
        Map<String, Map<String, Object>> areas = new LinkedHashMap<>();

        /* open alarms of the last days */
        try {
            ResourceWebAlarms.Store alarmStore = ResourceWebAlarms.sqlStore(ds);
            if (!ResourceWebAlarms.configurations(lookup, alarmStore).isEmpty()) {
                Map<String, Object> alarms = ResourceWebAlarms.alarmsJson(lookup, classes, alarmStore,
                        now.minusDays(ResourceWebAlarms.DEFAULT_DAYS), now, ResourceWebAlarms.STATE_OPEN, zone, language);
                areas.put(WebStart.ALARMS, WebStart.alarmsArea((List<Map<String, Object>>) alarms.get("alarms"),
                        row -> inScope(lookup, row, scope)));
            }
        } catch (Exception e) {
            logger.warn("Start page: could not read the alarms", e);
        }

        /* due entries of the modules (as the "Aufgaben" widget) */
        WebEdit.Store editStore = WebEdit.sqlStore(ds, lookup);
        Object[][] tasks = {
                {WebStart.READINGS, WebTasks.READING, "readings", count(counts, "meters")},
                {WebStart.ACTIONS, WebTasks.ACTION, "actionPlans", count(counts, "actionPlans")},
                {WebStart.NONCONFORMITIES, WebTasks.NONCONFORMITY, "nonconformities", count(counts, "nonconformities")},
                {WebStart.APPOINTMENTS, WebTasks.APPOINTMENT, "appointments", count(counts, "appointments")},
                {WebStart.MAINTENANCE, WebTasks.MAINTENANCE, "maintenance", count(counts, "maintenance")},
        };
        for (Object[] task : tasks) {
            if ((Integer) task[3] <= 0) continue;
            try {
                WebTasks.Query query = new WebTasks.Query();
                query.sources.add((String) task[1]);
                query.scope = scope;
                query.status = "DUE";
                query.days = WebStart.DAYS;
                query.limit = WebStart.TOP;
                areas.put((String) task[0], WebStart.tasksArea((String) task[0], WebTasks.list(editStore, query, now), (String) task[2]));
            } catch (Exception e) {
                logger.warn("Start page: could not read {}", task[0], e);
            }
        }

        /* overdue readouts for the users who see the data sources (finer site roles) */
        try {
            WebObjects.Ctx ctx = new WebObjects.Ctx(new WebObjectsSql(ds, false), language);
            if (ctx.env.sysAdmin() || !AreaReadouts.viewSites(ctx.env).isEmpty()) {
                List<Map<String, Object>> sources;
                try {
                    sources = (List<Map<String, Object>>) WebDataSources.list(AreaReadouts.forCaller(ctx), scope).get("sources");
                } catch (WebEdit.Stop stop) {
                    sources = new ArrayList<>();
                }
                areas.put(WebStart.DATA_SOURCES, WebStart.dataSourcesArea(sources));
            }
        } catch (Exception e) {
            logger.warn("Start page: could not read the data sources", e);
        }

        /* invoice deviations of the last days */
        if (count(counts, "invoices") > 0) {
            try {
                areas.put(WebStart.INVOICES, WebStart.invoicesArea(deviations(lookup, classes, editStore, scope, now)));
            } catch (Exception e) {
                logger.warn("Start page: could not read the invoices", e);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scope", WebStart.scopeJson(scopeObject));
        result.put("areas", WebStart.ordered(areas));
        return result;
    }

    static List<WebStart.Deviation> deviations(ResourceWebModules.Lookup lookup, ResourceWebRegisters.Classes classes,
                                               WebEdit.Store store, Long scope, DateTime now) throws Exception {
        List<JsonObject> invoices = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (JsonObject object : ResourceWebRegisters.readableOfClasses(lookup, classes.withHeirs(ResourceWebInvoices.CLASS_INVOICE))) {
            if (!WebTasks.inScope(lookup, object, scope)) continue;
            invoices.add(object);
            ids.add(object.getId());
        }
        Map<Long, Map<String, JsonSample>> latest = store.latest(ids, Arrays.asList(InvoiceCheck.ATTRIBUTE_RESULT,
                ResourceWebInvoices.ATTRIBUTE_NUMBER, ResourceWebInvoices.ATTRIBUTE_SELLER, ResourceWebInvoices.ATTRIBUTE_MEDIUM));
        Set<String> buildingClasses = classes.withHeirs(ResourceWebNavigation.CLASS_BUILDING);
        DateTime since = now.minusDays(WebStart.INVOICE_DAYS);
        List<WebStart.Deviation> result = new ArrayList<>();
        for (JsonObject object : invoices) {
            Map<String, JsonSample> samples = latest.get(object.getId());
            String stored = WebStart.text(samples, InvoiceCheck.ATTRIBUTE_RESULT);
            if (stored == null) continue;
            JsonNode check;
            try {
                check = MAPPER.readTree(stored);
            } catch (Exception e) {
                continue;
            }
            DateTime checkedAt = WebStart.deviationSince(check, since);
            if (checkedAt == null) continue;
            WebStart.Deviation d = new WebStart.Deviation();
            d.id = object.getId();
            d.number = WebStart.text(samples, ResourceWebInvoices.ATTRIBUTE_NUMBER);
            d.seller = WebStart.text(samples, ResourceWebInvoices.ATTRIBUTE_SELLER);
            d.medium = WebStart.text(samples, ResourceWebInvoices.ATTRIBUTE_MEDIUM);
            d.checkedAt = checkedAt;
            d.site = ResourceWebNotes.siteJson(object, lookup, buildingClasses);
            result.add(d);
        }
        return result;
    }

    private static boolean inScope(ResourceWebModules.Lookup lookup, long id, Long scope) {
        if (scope == null) return true;
        JsonObject object = lookup.object(id);
        return object != null && WebTasks.inScope(lookup, object, scope);
    }

    private static int count(Map<String, Object> counts, String key) {
        Object value = counts.get(key);
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }
}
