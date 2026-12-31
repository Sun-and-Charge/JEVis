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
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.json.JsonType;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.FileSystems;
import java.util.*;

/**
 * Stage E10.5 (docs/WEB-API.md "E10.5 service status"): the access check of the "Dienste" page, the list of the
 * services with the state from their {@code Status} samples ({@code AbstractCliApp.setServiceStatus}), enabling them
 * and changing the cycle time, and the disk space of the web service host. The health of the data pipeline is in
 * {@link WebHealth}.
 * <p>
 * Site managers see the services read-only and only the service objects they may read (a service at a customer site
 * belongs to that customer), without versions and without the disk space.
 */
final class WebServices {

    private static final Logger logger = LogManager.getLogger(WebServices.class);

    static final String CLASS_SERVICE = "Service";
    static final String ATTRIBUTE_ENABLE = "Enable";
    static final String ATTRIBUTE_CYCLE_TIME = "Cycle Time";
    static final String ATTRIBUTE_THREADS = "Max Number Threads";
    static final String ATTRIBUTE_STATUS = "Status";

    /** services whose launcher writes {@code 2} at the start of every run */
    static final Set<String> PER_RUN_CLASSES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "JEDataCollector", "JEDataProcessor", "JECalc", "JEAlarm", "JEReport", "JENotifier", "JEDemo")));

    static final String STATE_RUNNING = "RUNNING";
    static final String STATE_IDLE = "IDLE";
    static final String STATE_STOPPED = "STOPPED";
    static final String STATE_SILENT = "SILENT";
    static final String STATE_UNUSED = "UNUSED";
    /** a silent service is unused after this long without a report while another object of its class reports */
    static final long UNUSED_AFTER_MS = 7L * 24 * 3600 * 1000;

    static final long MIN_CYCLE_MS = 10_000L;
    static final long MAX_CYCLE_MS = 7L * 24 * 3600 * 1000;
    /** a per-run service is silent after max(3 x cycle, this) without a status sample */
    static final long SILENT_MIN_MS = 2L * 3600 * 1000;
    static final int STATUS_DAYS = 30;
    static final int STATUS_SAMPLES = 500;

    static final String CODE_BAD_CYCLE = "BAD_CYCLE";
    static final String CODE_NOT_A_SERVICE = "NOT_A_SERVICE";
    static final String LOG_UPDATE = "service.update";

    /** file systems that are no disks */
    static final Set<String> PSEUDO_FILE_SYSTEMS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "tmpfs", "proc", "sysfs", "devtmpfs", "overlay", "devpts", "cgroup", "cgroup2", "securityfs", "pstore",
            "debugfs", "tracefs", "configfs", "fusectl", "mqueue", "hugetlbfs", "bpf", "autofs", "squashfs", "nsfs",
            "ramfs", "rpc_pipefs", "binfmt_misc", "efivarfs", "selinuxfs")));

    private WebServices() {
    }

    // ---------------------------------------------------------------- access

    /** who may use the page and which sites a site manager manages */
    static final class Access {
        final boolean sysAdmin;
        /** the managed sites (organisations and buildings) of a site manager; empty for a Sys Admin */
        final Set<Long> sites;
        /** finer site roles: the sites whose overdue readouts the caller sees through his areas (read-only) */
        final Set<Long> readoutSites;

        Access(boolean sysAdmin, Set<Long> sites) {
            this(sysAdmin, sites, Collections.emptySet());
        }

        Access(boolean sysAdmin, Set<Long> sites, Set<Long> readoutSites) {
            this.sysAdmin = sysAdmin;
            this.sites = sites;
            this.readoutSites = readoutSites;
        }

        /** {@link #inScope} or at or below a readout site */
        boolean inReadoutScope(WebObjects.Env env, long id) {
            if (inScope(env, id)) return true;
            Set<Long> seen = new HashSet<>();
            Long current = id;
            while (current != null && seen.add(current)) {
                if (readoutSites.contains(current)) return true;
                current = env.parent(current);
            }
            return false;
        }

        /** a Sys Admin sees everything, a site manager the objects at or below a managed site */
        boolean inScope(WebObjects.Env env, long id) {
            if (sysAdmin) return true;
            Set<Long> seen = new HashSet<>();
            Long current = id;
            while (current != null && seen.add(current)) {
                if (sites.contains(current)) return true;
                current = env.parent(current);
            }
            return false;
        }
    }

    /**
     * The sites the caller manages ({@link WebObjects#managesObjects}: write right on a group directory whose nearest
     * organisation or building is readable).
     */
    static Set<Long> managedSites(WebObjects.Env env) {
        Set<Long> sites = new LinkedHashSet<>();
        for (JsonObject dir : env.objects()) {
            if (!WebAdmin.CLASS_GROUP_DIRECTORY.equals(dir.getJevisClass()) || WebObjects.deleted(dir)
                    || !env.canRead(dir) || !env.canWrite(dir)) continue;
            Set<Long> seen = new HashSet<>();
            Long current = dir.getId();
            while (current != null && seen.add(current)) {
                JsonObject object = env.object(current);
                if (object == null) break;
                if (WebAdmin.SITE_CLASSES.contains(object.getJevisClass())) {
                    if (!WebObjects.deleted(object) && env.canRead(object)) sites.add(object.getId());
                    break;
                }
                current = env.parent(current);
            }
        }
        return sites;
    }

    /**
     * Finer site roles: Sys Admin, site manager or a user with readout sites ({@link AreaReadouts#sites}), else 403
     * {@code RIGHTS}.
     */
    static Access requireReadoutAccess(WebObjects.Env env) throws WebEdit.Stop {
        if (env.sysAdmin()) return new Access(true, Collections.emptySet());
        Set<Long> sites = managedSites(env);
        Set<Long> readouts = AreaReadouts.sites(env);
        if (sites.isEmpty() && readouts.isEmpty()) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "Only for Sys Admins and site managers");
        return new Access(false, sites, readouts);
    }

    /** Sys Admin or site manager, else 403 {@code RIGHTS} */
    static Access requireAccess(WebObjects.Env env) throws WebEdit.Stop {
        if (env.sysAdmin()) return new Access(true, Collections.emptySet());
        Set<Long> sites = managedSites(env);
        if (sites.isEmpty()) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "Only for Sys Admins and site managers");
        return new Access(false, sites);
    }

    // ---------------------------------------------------------------- state

    static Long longValue(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            try {
                double d = Double.parseDouble(raw.trim());
                return Double.isNaN(d) || Double.isInfinite(d) ? null : (long) d;
            } catch (NumberFormatException e2) {
                return null;
            }
        }
    }

    /** {@code 2} -> RUNNING, {@code 1} -> IDLE, {@code 0} -> STOPPED, else null */
    static String stateOf(Long status) {
        if (status == null) return null;
        if (status == 2L) return STATE_RUNNING;
        if (status == 1L) return STATE_IDLE;
        if (status == 0L) return STATE_STOPPED;
        return null;
    }

    /** the latest status value, its time and the start of the current run of equal values */
    static final class StatusRun {
        final Long value;
        final Long lastReport;
        final Long since;

        StatusRun(Long value, Long lastReport, Long since) {
            this.value = value;
            this.lastReport = lastReport;
            this.since = since;
        }
    }

    /**
     * @param newestFirst the latest status samples, newest first
     * @param notBefore   samples before this time (ms) are not used for {@code since}
     * @return value and time of the newest sample and the time of the oldest sample of the run of equal values that
     * ends with it (not looking before {@code notBefore}); all null without samples
     */
    static StatusRun statusRun(List<JsonSample> newestFirst, long notBefore) {
        if (newestFirst == null || newestFirst.isEmpty()) return new StatusRun(null, null, null);
        JsonSample newest = newestFirst.get(0);
        Long value = longValue(newest.getValue());
        Long last = ResourceWebNotes.millis(newest.getTs());
        Long since = last;
        for (int i = 1; i < newestFirst.size(); i++) {
            JsonSample sample = newestFirst.get(i);
            Long ts = ResourceWebNotes.millis(sample.getTs());
            if (ts == null || ts < notBefore || !Objects.equals(longValue(sample.getValue()), value)) break;
            since = ts;
        }
        return new StatusRun(value, last, since);
    }

    /** max(3 x cycle, 2 h); 2 h without a cycle */
    static long silentAfter(Long cycleMs) {
        return cycleMs == null || cycleMs <= 0 ? SILENT_MIN_MS : Math.max(3 * cycleMs, SILENT_MIN_MS);
    }

    /**
     * A per-run service that is enabled, running or waiting by its last status, and has not reported for
     * {@link #silentAfter} is silent: the process is gone or hangs. A stopped service stays stopped (the shutdown hook
     * wrote it), a service without status stays without state.
     */
    static boolean silent(boolean perRun, boolean enabled, String state, Long lastReport, Long cycleMs, long now) {
        if (!perRun || !enabled || lastReport == null) return false;
        if (!STATE_RUNNING.equals(state) && !STATE_IDLE.equals(state)) return false;
        return now - lastReport > silentAfter(cycleMs);
    }

    /**
     * A silent service whose last report is older than {@link #UNUSED_AFTER_MS} (or that never reported) while another
     * object of the same class is running or waiting is not used by any process (e.g. a second service object left
     * over after a move): {@code UNUSED} instead of {@code SILENT}, no problem. A short outage stays {@code SILENT}.
     */
    static boolean unused(String state, Long lastReport, boolean siblingAlive, long now) {
        if (!STATE_SILENT.equals(state) || !siblingAlive) return false;
        return lastReport == null || now - lastReport > UNUSED_AFTER_MS;
    }

    /** marks the silent services of the list as unused where {@link #unused} applies */
    static void markUnused(List<Map<String, Object>> services, Map<Long, Long> lastReports, long now) {
        Set<String> alive = new HashSet<>();
        for (Map<String, Object> s : services) {
            Object state = s.get("state");
            if (STATE_RUNNING.equals(state) || STATE_IDLE.equals(state)) alive.add(String.valueOf(s.get("className")));
        }
        for (Map<String, Object> s : services) {
            Long id = (Long) s.get("id");
            if (unused((String) s.get("state"), lastReports.get(id), alive.contains(String.valueOf(s.get("className"))), now)) {
                s.put("state", STATE_UNUSED);
            }
        }
    }

    /** a cycle in ms from 10 s to 7 days, else 400 {@code BAD_CYCLE} */
    static long validCycle(JsonNode node) throws WebEdit.Stop {
        if (node == null || node.isNull() || !(node.isNumber() || node.isTextual())) {
            throw WebAdmin.stop(400, CODE_BAD_CYCLE, "The cycle must be a number of milliseconds");
        }
        double value;
        try {
            value = node.isNumber() ? node.asDouble() : Double.parseDouble(node.asText().trim());
        } catch (NumberFormatException e) {
            throw WebAdmin.stop(400, CODE_BAD_CYCLE, "The cycle must be a number of milliseconds");
        }
        if (Double.isNaN(value) || value != Math.rint(value) || value < MIN_CYCLE_MS || value > MAX_CYCLE_MS) {
            throw WebAdmin.stop(400, CODE_BAD_CYCLE, "The cycle must be between 10 seconds and 7 days");
        }
        return (long) value;
    }

    // ---------------------------------------------------------------- list

    static boolean isService(WebObjects.Ctx ctx, String cls) {
        return cls != null && !CLASS_SERVICE.equals(cls) && ctx.isA(cls, CLASS_SERVICE);
    }

    /** the service objects outside the recycle bin: all for a Sys Admin, else the readable ones */
    static List<JsonObject> serviceObjects(WebObjects.Ctx ctx, boolean sysAdmin) {
        List<JsonObject> result = new ArrayList<>();
        Map<String, Boolean> classes = new HashMap<>();
        for (JsonObject object : ctx.env.objects()) {
            if (WebObjects.deleted(object) || object.getJevisClass() == null) continue;
            if (!sysAdmin && !ctx.env.canRead(object)) continue;
            if (classes.computeIfAbsent(object.getJevisClass(), c -> isService(ctx, c))) result.add(object);
        }
        return result;
    }

    /** the latest values and versions of the services (one query per attribute) */
    private static final class Values {
        Map<Long, String> enable;
        Map<Long, String> cycle;
        Map<Long, String> threads;
        Map<Long, long[]> enableRange;
        Map<Long, long[]> cycleRange;
    }

    private static Values values(WebObjects.Env env, Collection<Long> ids) throws Exception {
        Values v = new Values();
        v.enable = env.latestValues(ids, ATTRIBUTE_ENABLE);
        v.cycle = env.latestValues(ids, ATTRIBUTE_CYCLE_TIME);
        v.threads = env.latestValues(ids, ATTRIBUTE_THREADS);
        v.enableRange = env.timeRanges(ids, ATTRIBUTE_ENABLE);
        v.cycleRange = env.timeRanges(ids, ATTRIBUTE_CYCLE_TIME);
        return v;
    }

    private static String version(long[] range) {
        return range != null ? WebEdit.iso(range[1], DateTimeZone.getDefault()) : null;
    }

    private static Map<String, Object> service(WebObjects.Ctx ctx, JsonObject service, Values v, boolean admin, long now,
                                               Map<Long, Long> lastReports) throws Exception {
        long id = service.getId();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", id);
        json.put("name", WebObjects.localName(service, ctx.lang));
        json.put("className", service.getJevisClass());
        json.put("classLabel", ctx.classLabel(service.getJevisClass()));
        boolean enabled = WebAdmin.bool(v.enable.get(id));
        Long cycleMs = longValue(v.cycle.get(id));
        json.put("enabled", enabled);
        json.put("cycleMs", cycleMs);
        json.put("maxThreads", longValue(v.threads.get(id)));
        StatusRun run = statusRun(ctx.env.latestSamples(id, ATTRIBUTE_STATUS, STATUS_SAMPLES),
                now - STATUS_DAYS * 24L * 3600 * 1000);
        boolean perRun = PER_RUN_CLASSES.contains(service.getJevisClass());
        lastReports.put(id, run.lastReport);
        String state = stateOf(run.value);
        if (silent(perRun, enabled, state, run.lastReport, cycleMs, now)) state = STATE_SILENT;
        json.put("state", state);
        json.put("stateSince", run.since != null ? WebEdit.iso(run.since, ctx.zone) : null);
        json.put("lastReport", run.lastReport != null ? WebEdit.iso(run.lastReport, ctx.zone) : null);
        json.put("perRun", perRun);
        /* tender point 14: last heartbeat of a JENotifier instance (command loop) */
        if (ctx.isA(service.getJevisClass(), WebOperation.CLASS_NOTIFIER)) {
            json.put("notifier", NotifierRegistry.get().json(id, now, admin, ctx.zone));
        }
        if (admin) {
            Map<String, Object> versions = new LinkedHashMap<>();
            versions.put(ATTRIBUTE_ENABLE, version(v.enableRange.get(id)));
            versions.put(ATTRIBUTE_CYCLE_TIME, version(v.cycleRange.get(id)));
            json.put("versions", versions);
        }
        return json;
    }

    /** {@code GET services}: {@code {services, canWrite, disk?}} */
    static Map<String, Object> list(WebObjects.Ctx ctx) throws Exception {
        Access access = requireAccess(ctx.env);
        List<JsonObject> services = serviceObjects(ctx, access.sysAdmin);
        List<Long> ids = new ArrayList<>();
        for (JsonObject s : services) ids.add(s.getId());
        Values v = values(ctx.env, ids);
        long now = DateTime.now().getMillis();
        List<Map<String, Object>> list = new ArrayList<>();
        Map<Long, Long> lastReports = new HashMap<>();
        for (JsonObject s : services) list.add(service(ctx, s, v, access.sysAdmin, now, lastReports));
        markUnused(list, lastReports, now);
        list.sort(Comparator.comparing((Map<String, Object> s) -> String.valueOf(s.get("name")).toLowerCase(Locale.ROOT))
                .thenComparing(s -> (Long) s.get("id")));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("services", list);
        result.put("canWrite", access.sysAdmin);
        if (access.sysAdmin) result.put("disk", disk());
        return result;
    }

    // ---------------------------------------------------------------- update

    /** {@code PUT services/{id}} {@code {enabled?, cycleMs?, versions: {Enable?, Cycle Time?}}} (Sys Admin) */
    static WebEdit.Reply update(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.Env env = ctx.env;
        WebObjects.requireInteractive(env);
        if (!env.sysAdmin()) throw WebAdmin.stop(403, WebObjects.CODE_SYS_ADMIN, "Only Sys Admins may change services");
        JsonObject service = env.object(id);
        if (service == null || WebObjects.deleted(service)) throw WebEdit.Stop.notFound("Object not found");
        if (!isService(ctx, service.getJevisClass())) throw WebAdmin.stop(400, CODE_NOT_A_SERVICE, "Not a service");
        JsonNode json = WebEdit.body(body);
        JsonNode enabledNode = json.get("enabled");
        JsonNode cycleNode = json.get("cycleMs");
        boolean setEnabled = enabledNode != null && !enabledNode.isNull();
        boolean setCycle = cycleNode != null && !cycleNode.isNull();
        if (!setEnabled && !setCycle) throw WebEdit.Stop.badRequest("Nothing to change");
        if (setEnabled && !enabledNode.isBoolean()) throw WebObjects.invalid("enabled must be true or false");
        Long cycle = setCycle ? validCycle(cycleNode) : null;
        if (setEnabled && ctx.type(service.getJevisClass(), ATTRIBUTE_ENABLE) == null) {
            throw WebObjects.invalid("This service has no " + ATTRIBUTE_ENABLE);
        }
        if (setCycle && ctx.type(service.getJevisClass(), ATTRIBUTE_CYCLE_TIME) == null) {
            throw WebObjects.invalid("This service has no " + ATTRIBUTE_CYCLE_TIME);
        }

        List<Long> ids = Collections.singletonList(id);
        Values v = values(env, ids);
        JsonNode versions = json.get("versions");
        boolean same = true;
        if (setEnabled) same = sameVersion(versions, ATTRIBUTE_ENABLE, v.enableRange.get(id));
        if (setCycle) same &= sameVersion(versions, ATTRIBUTE_CYCLE_TIME, v.cycleRange.get(id));
        long now = DateTime.now().getMillis();
        if (!same) return WebEdit.Reply.conflict(withSiblings(ctx, service, now));

        DateTime ts = new DateTime(now, ctx.zone);
        if (setEnabled) {
            write(ctx, service, ATTRIBUTE_ENABLE, ts, v.enable.get(id), String.valueOf(enabledNode.asBoolean()));
        }
        if (setCycle) write(ctx, service, ATTRIBUTE_CYCLE_TIME, ts, v.cycle.get(id), String.valueOf(cycle));
        return WebEdit.Reply.ok(withSiblings(ctx, service, DateTime.now().getMillis()));
    }

    /** the service as in the list of a Sys Admin, its state compared with the other objects of its class */
    private static Map<String, Object> withSiblings(WebObjects.Ctx ctx, JsonObject service, long now) throws Exception {
        List<JsonObject> same = new ArrayList<>();
        for (JsonObject s : serviceObjects(ctx, true)) {
            if (Objects.equals(s.getJevisClass(), service.getJevisClass()) && s.getId() != service.getId()) same.add(s);
        }
        same.add(service);
        List<Long> ids = new ArrayList<>();
        for (JsonObject s : same) ids.add(s.getId());
        Values v = values(ctx.env, ids);
        Map<Long, Long> lastReports = new HashMap<>();
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject s : same) list.add(service(ctx, s, v, true, now, lastReports));
        markUnused(list, lastReports, now);
        return list.get(list.size() - 1);
    }

    /**
     * Whether the version sent for the attribute is the time of its latest sample (E5). A missing entry is 400;
     * {@code null} matches an attribute without samples.
     */
    static boolean sameVersion(JsonNode versions, String attribute, long[] range) throws WebEdit.Stop {
        if (versions == null || !versions.isObject() || !versions.has(attribute)) {
            throw WebEdit.Stop.badRequest("version of " + attribute + " missing");
        }
        JsonNode given = versions.get(attribute);
        if (given == null || given.isNull()) return range == null;
        if (range == null) return false;
        try {
            return new DateTime(given.asText().trim()).getMillis() == range[1];
        } catch (IllegalArgumentException e) {
            throw WebEdit.Stop.badRequest("Invalid version");
        }
    }

    /** {@code <id>:<attribute>|<old> -> <new>|web:service.update} */
    static String updateLog(long id, String attribute, String oldValue, String newValue) {
        return String.format("%s:%s|%s -> %s|%s%s", id, attribute, oldValue, newValue, WebEdit.ACTION_PREFIX, LOG_UPDATE);
    }

    private static void write(WebObjects.Ctx ctx, JsonObject service, String attribute, DateTime ts, String oldValue, String value) throws Exception {
        JsonType type = ctx.type(service.getJevisClass(), attribute);
        int primitive = type != null ? type.getPrimitiveType() : JEVisConstants.PrimitiveType.STRING;
        ctx.env.writeSamples(service.getId(), attribute, primitive,
                new ArrayList<>(Collections.singletonList(WebEdit.sample(ts, value, null))));
        ctx.env.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, updateLog(service.getId(), attribute, oldValue, value));
    }

    // ---------------------------------------------------------------- disk

    /**
     * One file store as {@code {name, mount, totalBytes, freeBytes}}, null for stores of size 0 and pseudo file
     * systems.
     *
     * @param description {@code FileStore.toString()}: "{@code <mount> (<name>)}" (Unix) or "{@code <label> (C:)}" (Windows)
     */
    static Map<String, Object> diskEntry(String description, String name, String type, long total, long free) {
        if (total <= 0) return null;
        if (type != null && PSEUDO_FILE_SYSTEMS.contains(type.trim().toLowerCase(Locale.ROOT))) return null;
        String mount = description;
        if (description != null) {
            int open = description.lastIndexOf(" (");
            if (open >= 0 && description.endsWith(")")) {
                String inner = description.substring(open + 2, description.length() - 1);
                /* Windows: "<label> (C:)" */
                mount = inner.matches("[A-Za-z]:") ? inner + "\\" : description.substring(0, open);
            }
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("name", name);
        json.put("mount", mount);
        json.put("totalBytes", total);
        json.put("freeBytes", free);
        return json;
    }

    /** the file stores of the web service host, sorted by mount */
    static List<Map<String, Object>> disk() {
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> mounts = new HashSet<>();
        for (FileStore store : FileSystems.getDefault().getFileStores()) {
            try {
                Map<String, Object> entry = diskEntry(store.toString(), store.name(), store.type(), store.getTotalSpace(),
                        store.getUsableSpace());
                if (entry != null && mounts.add(String.valueOf(entry.get("mount")))) result.add(entry);
            } catch (IOException | RuntimeException e) {
                logger.debug("Could not read file store {}", store, e);
            }
        }
        result.sort(Comparator.comparing(e -> String.valueOf(e.get("mount"))));
        return result;
    }
}
