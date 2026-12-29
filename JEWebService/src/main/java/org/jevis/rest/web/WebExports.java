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

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.export.*;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.nio.file.Path;
import java.util.*;

/**
 * Logic of the export endpoints (tender point 16, docs/EXPORT-HANDOVER.md): parts, scopes, request parsing, the
 * manager rule and the task that runs an export with the rights of a user.
 */
final class WebExports {

    private static final Logger logger = LogManager.getLogger(WebExports.class);
    static final List<String> SITE_CLASSES = ExportPaths.SITE_CLASSES;

    private WebExports() {
    }

    // ---------------------------------------------------------------- rights

    /**
     * @return whether the user is Sys Admin or site manager of the scope: he may write a group directory of a site at
     * or above the scope (as {@code canManage} of {@code /web/admin/scope})
     */
    static boolean manages(WebObjects.Env env, long scope) {
        if (env.sysAdmin()) return true;
        Set<Long> managed = WebServices.managedSites(env);
        if (managed.isEmpty()) return false;
        Set<Long> seen = new HashSet<>();
        Long current = scope;
        while (current != null && seen.add(current)) {
            if (managed.contains(current)) return true;
            current = env.parent(current);
        }
        return false;
    }

    // ---------------------------------------------------------------- parts and scopes

    static Map<String, Object> parts(String language) {
        String lang = "en".equals(language) ? "en" : "de";
        List<Map<String, Object>> parts = new ArrayList<>();
        for (ExportPart part : ExportPart.values()) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", part.id());
            json.put("name", part.name(lang));
            json.put("description", part.description(lang));
            json.put("needsManager", part.needsManager());
            json.put("period", part.usesPeriod());
            json.put("aggregation", part.usesAggregation());
            json.put("files", part.files());
            parts.add(json);
        }
        List<Map<String, Object>> presets = new ArrayList<>();
        for (ExportPart.Preset preset : ExportPart.Preset.values()) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", preset.id());
            json.put("name", preset.name(lang));
            json.put("description", preset.description(lang));
            List<String> ids = new ArrayList<>();
            for (ExportPart part : preset.parts()) ids.add(part.id());
            json.put("parts", ids);
            json.put("needsManager", preset.needsManager());
            presets.add(json);
        }
        List<String> aggregations = new ArrayList<>();
        for (ExportRequest.Aggregation a : ExportRequest.Aggregation.values()) aggregations.add(a.name());
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("keepDays", Config.getExportKeepDays());
        limits.put("maxBytes", Config.getExportMaxBytes());
        limits.put("xlsxMaxRows", ExportTable.XLSX_MAX_ROWS);
        limits.put("maxYears", ExportRequest.MAX_YEARS);
        /* the web page offers the folder target only if the server has a target root; scheduled exports may be off */
        limits.put("folderTarget", !Config.getExportTargetRoot().isEmpty());
        limits.put("schedules", Config.isExportSchedulesEnabled());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("parts", parts);
        result.put("presets", presets);
        result.put("aggregations", aggregations);
        result.put("limits", limits);
        return result;
    }

    static Map<String, Object> scopes(WebObjects.Env env) {
        Set<Long> managed = env.sysAdmin() ? Collections.emptySet() : WebServices.managedSites(env);
        List<JsonObject> sites = new ArrayList<>();
        for (JsonObject object : env.objects()) {
            if (SITE_CLASSES.contains(object.getJevisClass()) && !WebObjects.deleted(object) && env.canRead(object)) sites.add(object);
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject site : sites) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", site.getId());
            json.put("name", site.getName());
            json.put("className", site.getJevisClass());
            json.put("path", path(env, site.getId()));
            boolean canManage = env.sysAdmin();
            Long current = site.getId();
            Set<Long> seen = new HashSet<>();
            while (!canManage && current != null && seen.add(current)) {
                canManage = managed.contains(current);
                current = env.parent(current);
            }
            json.put("canManage", canManage);
            list.add(json);
        }
        list.sort(Comparator.comparing(m -> String.valueOf(m.get("path"))));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sysAdmin", env.sysAdmin());
        result.put("scopes", list);
        return result;
    }

    /** @return names of the readable objects from the topmost readable site down to the object */
    static String path(WebObjects.Env env, long id) {
        LinkedList<String> names = new LinkedList<>();
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            JsonObject object = env.object(current);
            if (object == null || !env.canRead(object)) break;
            names.addFirst(object.getName());
            current = env.parent(current);
        }
        return String.join(ExportPaths.SEPARATOR, names);
    }

    // ---------------------------------------------------------------- request

    /**
     * Parses the body of {@code POST /web/exports}.
     *
     * @throws ExportRequest.Invalid with the code of the contract
     */
    static ExportRequest request(JsonNode body) {
        ExportRequest r = new ExportRequest();
        if (!body.path("scope").canConvertToLong()) throw new ExportRequest.Invalid("SCOPE", "scope is required");
        r.scope = body.path("scope").asLong();
        List<String> ids = new ArrayList<>();
        if (body.hasNonNull("preset")) ids.add(body.path("preset").asText());
        for (JsonNode part : body.path("parts")) ids.add(part.asText());
        try {
            r.parts = ExportPart.parse(ids);
        } catch (IllegalArgumentException e) {
            throw new ExportRequest.Invalid("PARTS", e.getMessage());
        }
        String zone = body.path("timeZone").asText("");
        try {
            r.zone = zone.isEmpty() ? DateTimeZone.getDefault() : DateTimeZone.forID(zone);
        } catch (IllegalArgumentException e) {
            r.zone = DateTimeZone.getDefault();
        }
        r.from = ExportRequest.bound(body.path("from").asText(null), r.zone, false);
        r.until = ExportRequest.bound(body.path("until").asText(null), r.zone, true);
        r.allTime = body.path("allTime").asBoolean(false);
        r.aggregation = ExportRequest.Aggregation.of(body.path("aggregation").asText(null));
        r.xlsx = !body.has("xlsx") || body.path("xlsx").asBoolean(true);
        r.language = body.path("language").asText("de");
        String name = body.path("name").asText("").trim();
        r.name = name.isEmpty() ? null : (name.length() > 120 ? name.substring(0, 120) : name);
        r.validate();
        return r;
    }

    /** @return the job of the contract for the request (not yet queued) */
    static ExportJobs.Job job(ExportRequest r, WebObjects.Env env, long userId, String account, Long schedule) {
        ExportJobs.Job job = new ExportJobs.Job();
        JsonObject scope = env.object(r.scope);
        job.name = r.name != null ? r.name : scope.getName();
        job.scope.put("id", r.scope);
        job.scope.put("name", scope.getName());
        job.scope.put("path", path(env, r.scope));
        for (ExportPart part : r.parts) job.parts.add(part.id());
        job.from = r.from != null ? r.from.withZone(r.zone).toString() : null;
        job.until = r.until != null ? r.until.withZone(r.zone).toString() : null;
        job.allTime = r.allTime && r.needsPeriod();
        job.timeZone = r.zone.getID();
        job.aggregation = r.aggregation.name();
        job.xlsx = r.xlsx;
        job.language = r.language;
        job.createdBy.put("id", userId);
        job.createdBy.put("account", account);
        job.fileName = ExportRunner.fileName(job.name, DateTime.now(r.zone));
        job.schedule = schedule;
        return job;
    }

    /** receives the finished ZIP (scheduled exports deliver it to their target) */
    interface Delivery {
        void deliver(ExportJobs.Job job, Path zip, ExportJobs.ExportResult result) throws Exception;
    }

    /**
     * @return the task that runs the export with the rights of the user (a data source of its own, the request's
     * is closed by then)
     */
    static ExportJobs.Task task(ExportRequest request, long userId, String account, ExportJobs jobs, Delivery delivery) {
        return (job, staging, zip) -> {
            SQLDataSource ds = null;
            try {
                ds = SQLDataSource.runAs(userId);
                WebObjectsSql env = new WebObjectsSql(ds, false);
                ExportSqlSource source = new ExportSqlSource(ds, env, () -> jobs.isCancelled(job.id));
                ExportContext ctx = new ExportContext(source, request, staging, manages(env, request.scope));
                ctx.maxBytes = Config.getExportMaxBytes();
                ctx.progress = (part, done, total) -> jobs.progress(job, part.id(), done, total);
                ExportRunner.Result run = ExportRunner.run(ctx, new ExportRunner.Creator(userId, account), job.id, zip);
                ExportJobs.ExportResult result = new ExportJobs.ExportResult();
                result.bytes = run.bytes;
                result.sha256 = run.sha256;
                if (delivery != null) delivery.deliver(job, zip, result);
                return result;
            } finally {
                Config.CloseDS(ds);
            }
        };
    }

    /** @return the error answer of an invalid request */
    static WebEdit.Reply invalid(ExportRequest.Invalid e) {
        int status = "PART_RIGHTS".equals(e.code) ? 403 : "SCOPE".equals(e.code) && e.getMessage().contains("not found") ? 404 : 400;
        return WebAdmin.error(status, e.code, e.getMessage());
    }

    static void log(SQLDataSource ds, String action, Long object, String details) {
        try {
            org.jevis.commons.ws.sql.userlog.UserLogService.log(ds, ds.getCurrentUser(), action, object, details);
        } catch (Exception e) {
            logger.warn("Could not write the user log", e);
        }
    }
}
