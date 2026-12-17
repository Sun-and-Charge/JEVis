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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.tables.SampleTable;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Overdue readouts for the finer site roles (docs/WEB-API.md "Finer site roles", user 2026-12-16): users with
 * {@code DATA} or {@code CONFIG} ≥ {@code EDIT} on a site, and site managers on the sites they manage (2026-12-17),
 * see the data sources of that site read-only
 * ({@code GET /web/admin/datasources?site=}, {@code datasources/{id}} and the "sources" part of {@code health}), also
 * when the data source directory belongs to another area. Write actions keep their rules: the {@link View} only widens
 * {@link WebObjects.Env#canRead}, never the other rights.
 * <p>
 * The navigation gets {@code readouts} (checked target objects) and {@code readoutsOpen} (overdue target objects) of the
 * sites the caller may see this way, for Sys Admins all sites; the numbers per site are cached for
 * {@value #CACHE_MS} ms (one evaluation of the data sources of a site with the queries of the data source list).
 */
final class AreaReadouts {

    static final long CACHE_MS = 5L * 60 * 1000;
    static final String KEY_TOTAL = "readouts";
    static final String KEY_OPEN = "readoutsOpen";
    /** cache key of the Sys Admin count over all data sources */
    static final long ALL = Long.MIN_VALUE;

    private static final Logger logger = LogManager.getLogger(AreaReadouts.class);

    /** scope site (or {@link #ALL}) → counts by nearest site */
    private static final Map<Long, Cached> CACHE = new ConcurrentHashMap<>();

    private AreaReadouts() {
    }

    private static final class Cached {
        final long at;
        final Map<Long, int[]> bySite;

        Cached(long at, Map<Long, int[]> bySite) {
            this.at = at;
            this.bySite = bySite;
        }
    }

    static void clearCache() {
        CACHE.clear();
    }

    /** the sites in which the caller sees the readouts through his areas (empty for Sys Admins and without areas) */
    static Set<Long> sites(WebObjects.Env env) {
        if (env.sysAdmin()) return Collections.emptySet();
        AreaRules rules = env.areaRules();
        return rules == null ? Collections.emptySet() : rules.readoutSites();
    }

    /**
     * The sites whose data sources the caller sees read-only: his readout sites and (user 2026-12-17, as the counts of
     * the navigation) the sites he manages with the sites below them, also without content rights; empty for Sys
     * Admins.
     */
    static Set<Long> viewSites(WebObjects.Env env) {
        if (env.sysAdmin()) return Collections.emptySet();
        return viewSites(env, WebServices.managedSites(env), sites(env));
    }

    /** {@link #viewSites(WebObjects.Env)} with the managed and readout sites already known */
    static Set<Long> viewSites(WebObjects.Env env, Set<Long> managed, Set<Long> readouts) {
        Set<Long> result = new LinkedHashSet<>(readouts);
        for (Long site : managed) result.addAll(collectSites(env, site));
        return result;
    }

    /** the context of the request, with read on the data sources of the readout and managed sites of the caller */
    static WebObjects.Ctx forCaller(WebObjects.Ctx ctx) {
        Set<Long> sites = viewSites(ctx.env);
        return sites.isEmpty() ? ctx : view(ctx, sites);
    }

    static WebObjects.Ctx view(WebObjects.Ctx ctx, Set<Long> sites) {
        return new WebObjects.Ctx(new View(ctx.env, sites, ctx), ctx.lang);
    }

    /** the nearest organisation or building at or above the object */
    static Long siteOf(WebObjects.Env env, long id) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            JsonObject object = env.object(current);
            if (object == null) return null;
            if (WebAdmin.SITE_CLASSES.contains(object.getJevisClass())) return current;
            current = env.parent(current);
        }
        return null;
    }

    // ---------------------------------------------------------------- navigation

    /**
     * Adds {@code readouts}/{@code readoutsOpen} to the module counts (all sites and per site) for Sys Admins, site
     * managers and users with readout sites; nothing for others.
     *
     * @param managed the sites the caller manages
     */
    static void addCounts(WebObjects.Ctx ctx, Set<Long> managed, Map<String, Object> modules,
                          Map<String, Map<String, Object>> bySite) {
        WebObjects.Env env = ctx.env;
        Map<Long, int[]> counts = new HashMap<>();
        if (env.sysAdmin()) {
            counts.putAll(counts(ctx, ALL, Collections.emptySet()));
        } else {
            Set<Long> scope = new LinkedHashSet<>(managed);
            scope.addAll(sites(env));
            if (scope.isEmpty()) return;
            for (Long site : topmost(env, scope)) counts.putAll(counts(ctx, site, scope));
        }
        int total = 0, open = 0;
        for (Map.Entry<Long, int[]> e : counts.entrySet()) {
            total += e.getValue()[0];
            open += e.getValue()[1];
            String key = ResourceWebModules.siteKey(e.getKey());
            if (e.getValue()[0] > 0) bySite.computeIfAbsent(key, k -> new LinkedHashMap<>()).put(KEY_TOTAL, e.getValue()[0]);
            if (e.getValue()[1] > 0) bySite.computeIfAbsent(key, k -> new LinkedHashMap<>()).put(KEY_OPEN, e.getValue()[1]);
        }
        modules.put(KEY_TOTAL, total);
        modules.put(KEY_OPEN, open);
    }

    /** the sites of the scope that do not lie below another site of the scope */
    static List<Long> topmost(WebObjects.Env env, Set<Long> scope) {
        List<Long> result = new ArrayList<>();
        for (Long site : scope) {
            boolean below = false;
            Set<Long> seen = new HashSet<>(Collections.singleton(site));
            Long current = env.parent(site);
            while (current != null && seen.add(current)) {
                if (scope.contains(current)) {
                    below = true;
                    break;
                }
                current = env.parent(current);
            }
            if (!below) result.add(site);
        }
        return result;
    }

    /** target objects and overdue ones by nearest site of the data source, cached */
    @SuppressWarnings("unchecked")
    static Map<Long, int[]> counts(WebObjects.Ctx ctx, long scope, Set<Long> viewSites) {
        long now = System.currentTimeMillis();
        Cached cached = CACHE.get(scope);
        if (cached != null && now - cached.at < CACHE_MS) return cached.bySite;
        Map<Long, int[]> bySite = new HashMap<>();
        try {
            WebObjects.Ctx view = scope == ALL ? ctx : view(ctx, collectSites(ctx.env, scope));
            Map<String, Object> list = WebDataSources.list(view, scope == ALL ? null : scope);
            for (Map<String, Object> source : (List<Map<String, Object>>) list.get("sources")) {
                if (!Boolean.TRUE.equals(source.get("enabled"))) continue;
                Map<String, Object> channels = (Map<String, Object>) source.get("channels");
                Long site = siteOf(ctx.env, ((Number) source.get("id")).longValue());
                int[] count = bySite.computeIfAbsent(site, k -> new int[2]);
                count[0] += ((Number) channels.get("total")).intValue();
                count[1] += ((Number) channels.get("overdue")).intValue();
            }
        } catch (Exception e) {
            logger.warn("Could not count the overdue readouts of {}", scope, e);
            return bySite;
        }
        CACHE.put(scope, new Cached(now, bySite));
        return bySite;
    }

    /** the scope site and the sites below it (the view reads the data sources of all of them) */
    static Set<Long> collectSites(WebObjects.Env env, long scope) {
        Set<Long> result = new HashSet<>();
        Deque<Long> todo = new ArrayDeque<>(Collections.singleton(scope));
        while (!todo.isEmpty()) {
            Long id = todo.pop();
            if (!result.add(id)) continue;
            for (Long child : env.children(id)) {
                JsonObject object = env.object(child);
                if (object != null && !WebObjects.deleted(object)) todo.push(child);
            }
        }
        Set<Long> sites = new HashSet<>();
        for (Long id : result) {
            JsonObject object = env.object(id);
            if (object != null && WebAdmin.SITE_CLASSES.contains(object.getJevisClass())) sites.add(id);
        }
        return sites;
    }

    /**
     * {@code readouts}/{@code readoutsOpen} for the navigation of the request; failures are logged.
     *
     * @param managesObjects whether the caller manages a site (else the managed sites are not looked up)
     * @return whether the caller sees readouts (Sys Admin, site manager or readout sites)
     */
    static boolean addToNavigation(SQLDataSource ds, boolean managesObjects, Map<String, Object> modules,
                                   Map<String, Map<String, Object>> bySite) {
        try {
            WebObjects.Env env = new WebObjectsSql(ds, false);
            Set<Long> managed = managesObjects && !env.sysAdmin() ? WebServices.managedSites(env) : Collections.emptySet();
            if (!env.sysAdmin() && managed.isEmpty() && sites(env).isEmpty()) return false;
            addCounts(new WebObjects.Ctx(env, null), managed, modules, bySite);
            return true;
        } catch (Exception e) {
            logger.warn("Could not count the overdue readouts", e);
            return false;
        }
    }

    /**
     * Whether the caller has "Konfiguration" ≥ "Bearbeiten" in a site (then the web app shows "Objekte",
     * "Datenquellen" and "CSV-Import"); false on errors.
     */
    static boolean configures(SQLDataSource ds) {
        try {
            WebObjects.Env env = new WebObjectsSql(ds, false);
            if (env.sysAdmin()) return true;
            AreaRules rules = env.areaRules();
            return rules != null && !rules.configSites().isEmpty();
        } catch (Exception e) {
            logger.warn("Could not check the configuration areas", e);
            return false;
        }
    }

    // ---------------------------------------------------------------- view

    /**
     * The environment of the request with read on the data sources (with everything below them), the directories and
     * the sites of the given sites; all other rights unchanged.
     */
    static final class View implements WebObjects.Env {
        private final WebObjects.Env env;
        private final Set<Long> sites;
        private final WebObjects.Ctx ctx;
        private final Map<Long, Boolean> visible = new HashMap<>();

        View(WebObjects.Env env, Set<Long> sites, WebObjects.Ctx ctx) {
            this.env = env;
            this.sites = sites;
            this.ctx = ctx;
        }

        @Override
        public boolean canRead(JsonObject object) {
            if (object == null) return false;
            if (env.canRead(object)) return true;
            return visible.computeIfAbsent(object.getId(), id -> widened(object));
        }

        private boolean widened(JsonObject object) {
            if (WebObjects.deleted(object)) return false;
            Long site = siteOf(env, object.getId());
            if (site == null || !sites.contains(site)) return false;
            String cls = object.getJevisClass();
            if (WebAdmin.SITE_CLASSES.contains(cls) || ctx.isDirectory(cls)) return true;
            Set<Long> seen = new HashSet<>();
            Long current = object.getId();
            while (current != null && seen.add(current) && !current.equals(site)) {
                JsonObject o = env.object(current);
                if (o == null) return false;
                if (WebDataSources.isDataSource(ctx, o.getJevisClass())) return true;
                current = env.parent(current);
            }
            return false;
        }

        @Override
        public DateTimeZone siteZone(JsonObject object) {
            return env.siteZone(object);
        }

        @Override
        public long userId() {
            return env.userId();
        }

        @Override
        public boolean sysAdmin() {
            return env.sysAdmin();
        }

        @Override
        public boolean interactive() {
            return env.interactive();
        }

        @Override
        public Collection<JsonObject> objects() {
            return env.objects();
        }

        @Override
        public JsonObject object(long id) {
            return env.object(id);
        }

        @Override
        public Long parent(long id) {
            return env.parent(id);
        }

        @Override
        public List<Long> children(long id) {
            return env.children(id);
        }

        @Override
        public boolean canWrite(JsonObject object) {
            return env.canWrite(object);
        }

        @Override
        public boolean canCreate(JsonObject parent, String jevisClass) {
            return env.canCreate(parent, jevisClass);
        }

        @Override
        public boolean canDelete(JsonObject object) {
            return env.canDelete(object);
        }

        @Override
        public Long linkTarget(long linkId) {
            return env.linkTarget(linkId);
        }

        @Override
        public Map<String, JsonJEVisClass> classes() {
            return env.classes();
        }

        @Override
        public List<JsonI18nClass> i18n() {
            return env.i18n();
        }

        @Override
        public List<JsonAttribute> attributes(long id) {
            return env.attributes(id);
        }

        @Override
        public List<JsonSample> samples(long id, String attribute, DateTime from, DateTime until, long limit) throws Exception {
            return env.samples(id, attribute, from, until, limit);
        }

        @Override
        public List<JsonSample> latestSamples(long id, String attribute, int limit) throws Exception {
            return env.latestSamples(id, attribute, limit);
        }

        @Override
        public int writeSamples(long id, String attribute, int primitiveType, List<JsonSample> samples) throws Exception {
            return env.writeSamples(id, attribute, primitiveType, samples);
        }

        @Override
        public void deleteSamples(long id, String attribute, DateTime from, DateTime until) throws Exception {
            env.deleteSamples(id, attribute, from, until);
        }

        @Override
        public void correction(String reason, String source) {
            env.correction(reason, source);
        }

        @Override
        public boolean correctionsRecorded(JsonObject object, String attribute) {
            return env.correctionsRecorded(object, attribute);
        }

        @Override
        public Map<Long, Integer> correctionCounts(long id, String attribute, Long from, Long until) throws Exception {
            return env.correctionCounts(id, attribute, from, until);
        }

        @Override
        public byte[] file(long id, String attribute, JsonSample sample) throws Exception {
            return env.file(id, attribute, sample);
        }

        @Override
        public Long fileSize(long id, String attribute, JsonSample sample) {
            return env.fileSize(id, attribute, sample);
        }

        @Override
        public void writeFile(long id, String attribute, DateTime timestamp, String fileName, byte[] content) throws Exception {
            env.writeFile(id, attribute, timestamp, fileName, content);
        }

        @Override
        public void setSettings(long id, JsonAttribute attribute) throws Exception {
            env.setSettings(id, attribute);
        }

        @Override
        public JsonObject create(long parent, String jevisClass, String name, Map<String, String> localNames) throws Exception {
            return env.create(parent, jevisClass, name, localNames);
        }

        @Override
        public void update(JsonObject object, String name, boolean isPublic, Map<String, String> localNames) throws Exception {
            env.update(object, name, isPublic, localNames);
        }

        @Override
        public void move(JsonObject object, long newParent) throws Exception {
            env.move(object, newParent);
        }

        @Override
        public void restore(JsonObject object, long parent) throws Exception {
            env.restore(object, parent);
        }

        @Override
        public void recycle(JsonObject object) throws Exception {
            env.recycle(object);
        }

        @Override
        public List<Long> deletedParents(long id) {
            return env.deletedParents(id);
        }

        @Override
        public void deleteForever(JsonObject object) throws Exception {
            env.deleteForever(object);
        }

        @Override
        public void addRelationship(long from, long to, int type) throws Exception {
            env.addRelationship(from, to, type);
        }

        @Override
        public void log(SQLDataSource.LOG_EVENT event, String details) {
            env.log(event, details);
        }

        @Override
        public SampleTable.Stats stats(long id, String attribute, DateTime from, DateTime until) throws Exception {
            return env.stats(id, attribute, from, until);
        }

        @Override
        public Map<Long, String> latestValues(Collection<Long> ids, String attribute) throws Exception {
            return env.latestValues(ids, attribute);
        }

        @Override
        public Set<Long> timestamps(long id, String attribute, DateTime from, DateTime until) throws Exception {
            return env.timestamps(id, attribute, from, until);
        }

        @Override
        public Map<Long, long[]> timeRanges(Collection<Long> ids, String attribute) throws Exception {
            return env.timeRanges(ids, attribute);
        }

        @Override
        public void close() {
            env.close();
        }

        @Override
        public AreaRules areaRules() {
            return env.areaRules();
        }
    }
}
