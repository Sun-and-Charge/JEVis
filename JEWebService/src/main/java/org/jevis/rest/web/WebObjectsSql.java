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
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.CachedAccessControl;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.SampleHistory;
import org.jevis.commons.ws.sql.UserRightManagerForWS;
import org.jevis.commons.ws.sql.tables.SampleTable;
import org.jevis.rest.ResourceI18n;
import org.joda.time.DateTime;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

/**
 * {@link WebObjects.Env} on the {@link SQLDataSource} of a request or a copy job. Objects and relationships are read
 * once; writes of the request are applied to these maps and to the relationship cache of the data source, so rights on
 * objects created in the same request or job (owners copied from the parent) are known.
 */
final class WebObjectsSql implements WebObjects.Env {

    private static final Logger logger = LogManager.getLogger(WebObjectsSql.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SQLDataSource ds;
    private final UserRightManagerForWS um;
    private final boolean owned;
    private Map<Long, JsonObject> objects;
    private Set<Long> readable;
    private Map<Long, Long> parents;
    private Map<Long, List<Long>> children;
    private Map<Long, Long> links;
    private Map<Long, List<Long>> deletedParents;

    /**
     * @param owned whether {@link #close()} closes the data source (copy jobs)
     */
    WebObjectsSql(SQLDataSource ds, boolean owned) {
        this.ds = ds;
        this.um = ds.getUserManager();
        this.owned = owned;
    }

    private AreaRules areaRules;

    @Override
    public AreaRules areaRules() {
        if (areaRules == null) areaRules = AreaRules.of(ds);
        return areaRules;
    }

    /** finer site roles, rule "settings" ({@code 403 AREA_CONFIG}) */
    private void checkSettings(long id, String attribute) throws WebEdit.Stop {
        String refusal = areaRules().settingsRefusal(object(id), attribute);
        if (refusal != null) throw AreaRules.stop(AreaRules.CODE_CONFIG, refusal);
    }

    /** finer site roles: area directories are deleted and moved by Sys Admins only ({@code 403 AREA_DIRECTORY}) */
    private void checkDirectory(JsonObject object) throws WebEdit.Stop {
        org.jevis.commons.permission.SiteAreas.Area area = areaRules().protectedDirectory(object);
        if (area != null) throw AreaRules.stop(AreaRules.CODE_DIRECTORY, AreaRules.directoryRefusal(area));
    }

    @Override
    public org.joda.time.DateTimeZone siteZone(JsonObject object) {
        if (object == null) return null;
        try {
            /* WorkDays looks for the site among the parents only: for the site itself read its own time zone */
            if ("Building".equals(object.getJevisClass())) {
                org.jevis.commons.ws.json.JsonAttribute zone = ds.getAttribute(object.getId(), "Timezone");
                String id = zone != null && zone.getLatestValue() != null ? zone.getLatestValue().getValue() : null;
                return id != null && !id.trim().isEmpty() ? org.joda.time.DateTimeZone.forID(id.trim()) : null;
            }
            return new org.jevis.commons.datetime.WorkDays(ds, object).getDateTimeZone();
        } catch (Exception e) {
            return null;
        }
    }

    private void load() {
        if (objects != null) return;
        try {
            List<JsonObject> all = ds.getObjects();
            objects = new LinkedHashMap<>();
            for (JsonObject object : all) objects.put(object.getId(), object);
            readable = new HashSet<>();
            for (JsonObject object : um.filterList(all)) readable.add(object.getId());
            parents = new HashMap<>();
            children = new HashMap<>();
            links = new HashMap<>();
            deletedParents = new HashMap<>();
            for (JsonRelationship rel : ds.getRelationships()) {
                if (rel.getType() == JEVisConstants.ObjectRelationship.PARENT) {
                    parents.put(rel.getFrom(), rel.getTo());
                    children.computeIfAbsent(rel.getTo(), k -> new ArrayList<>()).add(rel.getFrom());
                } else if (rel.getType() == JEVisConstants.ObjectRelationship.LINK) {
                    links.put(rel.getFrom(), rel.getTo());
                } else if (rel.getType() == JEVisConstants.ObjectRelationship.DELETED_PARENT) {
                    deletedParents.computeIfAbsent(rel.getFrom(), k -> new ArrayList<>()).add(rel.getTo());
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Could not read the objects", e);
        }
    }

    @Override
    public long userId() {
        return ds.getCurrentUser().getUserID();
    }

    @Override
    public boolean sysAdmin() {
        return ds.getCurrentUser().isSysAdmin();
    }

    @Override
    public boolean interactive() {
        return ds.getAuthMethod() != SQLDataSource.AuthMethod.API_KEY;
    }

    @Override
    public Collection<JsonObject> objects() {
        load();
        return objects.values();
    }

    @Override
    public JsonObject object(long id) {
        load();
        return objects.get(id);
    }

    @Override
    public Long parent(long id) {
        load();
        return parents.get(id);
    }

    @Override
    public List<Long> children(long id) {
        load();
        return new ArrayList<>(children.getOrDefault(id, Collections.emptyList()));
    }

    @Override
    public boolean canRead(JsonObject object) {
        load();
        return object != null && (um.isSysAdmin() || readable.contains(object.getId()));
    }

    @Override
    public boolean canWrite(JsonObject object) {
        return object != null && um.canWriteWOE(object);
    }

    @Override
    public boolean canCreate(JsonObject parent, String jevisClass) {
        return parent != null && um.canCreateWOE(parent, jevisClass);
    }

    @Override
    public boolean canDelete(JsonObject object) {
        try {
            return object != null && um.canDelete(object);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public Long linkTarget(long linkId) {
        load();
        return links.get(linkId);
    }

    @Override
    public Map<String, JsonJEVisClass> classes() {
        return Config.getClassCache();
    }

    @Override
    public List<JsonI18nClass> i18n() {
        return ResourceI18n.cached();
    }

    @Override
    public List<JsonAttribute> attributes(long id) {
        return ds.getAttributes(id);
    }

    @Override
    public List<JsonSample> samples(long id, String attribute, DateTime from, DateTime until, long limit) throws Exception {
        return ds.getSamples(id, attribute, from, until, limit);
    }

    @Override
    public List<JsonSample> latestSamples(long id, String attribute, int limit) throws Exception {
        return ds.getLatestSamples(id, attribute, limit);
    }

    @Override
    public int writeSamples(long id, String attribute, int primitiveType, List<JsonSample> samples) throws Exception {
        checkSettings(id, attribute);
        int count = ds.setSamples(id, attribute, primitiveType, samples);
        JsonObject object = object(id);
        if (object != null) {
            try {
                CachedAccessControl.getInstance(ds, true).checkForChanges(object, attribute, CachedAccessControl.Change.ADD);
            } catch (Exception e) {
                logger.error("Could not update the access control", e);
            }
        }
        return count;
    }

    @Override
    public void deleteSamples(long id, String attribute, DateTime from, DateTime until) throws Exception {
        checkSettings(id, attribute);
        ds.deleteSamplesBetween(id, attribute, from, until);
    }

    @Override
    public void correction(String reason, String source) {
        ds.setCorrection(reason, source);
    }

    @Override
    public boolean correctionsRecorded(JsonObject object, String attribute) {
        return object != null && ds.historyApplies(object.getId(), attribute);
    }

    @Override
    public Map<Long, Integer> correctionCounts(long id, String attribute, Long from, Long until) throws Exception {
        if (!SampleHistory.isAvailable(ds.getConnection())) return new HashMap<>();
        return SampleHistory.counts(ds.getConnection(), id, attribute, from, until);
    }

    @Override
    public SampleTable.Stats stats(long id, String attribute, DateTime from, DateTime until) throws Exception {
        return ds.getSampleTable().getStats(id, attribute, from, until);
    }

    @Override
    public Set<Long> timestamps(long id, String attribute, DateTime from, DateTime until) throws Exception {
        return new HashSet<>(ds.getSampleTable().getTimestamps(id, attribute, from, until));
    }

    @Override
    public Map<Long, long[]> timeRanges(Collection<Long> ids, String attribute) throws Exception {
        return ids.isEmpty() ? new HashMap<>() : ds.getSampleTable().getTimeRanges(ids, attribute);
    }

    @Override
    public Map<Long, String> latestValues(Collection<Long> ids, String attribute) throws Exception {
        Map<Long, String> result = new HashMap<>();
        if (ids.isEmpty()) return result;
        for (Map.Entry<Long, Map<String, JsonSample>> e : ds.getLastSamples(ids, Collections.singletonList(attribute)).entrySet()) {
            JsonSample sample = e.getValue().get(attribute);
            if (sample != null && sample.getValue() != null) result.put(e.getKey(), sample.getValue());
        }
        return result;
    }

    private static File stored(long id, String attribute, JsonSample sample) throws IOException {
        if (sample == null || sample.getValue() == null || sample.getTs() == null) return null;
        return WebEdit.storedFile(id, attribute, JsonFactory.sampleDTF.parseDateTime(sample.getTs()), sample.getValue());
    }

    @Override
    public byte[] file(long id, String attribute, JsonSample sample) throws Exception {
        File file = stored(id, attribute, sample);
        return file != null && file.isFile() ? Files.readAllBytes(file.toPath()) : null;
    }

    @Override
    public Long fileSize(long id, String attribute, JsonSample sample) {
        try {
            File file = stored(id, attribute, sample);
            return file != null && file.isFile() ? file.length() : null;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public void writeFile(long id, String attribute, DateTime timestamp, String fileName, byte[] content) throws Exception {
        checkSettings(id, attribute);
        File file = WebEdit.storedFile(id, attribute, timestamp, fileName);
        if (!file.getParentFile().exists() && !file.getParentFile().mkdirs()) {
            throw new IOException("Could not create directory " + file.getParentFile());
        }
        /* the sample only after the file, otherwise it would point to a missing file */
        Files.write(file.toPath(), content);
        ds.setSamples(id, attribute, JEVisConstants.PrimitiveType.FILE,
                new ArrayList<>(Collections.singletonList(WebEdit.sample(timestamp, fileName, null))));
    }

    @Override
    public void setSettings(long id, JsonAttribute attribute) throws Exception {
        /* unit and sample rate: any attribute of the row */
        checkSettings(id, null);
        ds.setAttribute(id, attribute);
    }

    private static String i18n(Map<String, String> localNames) throws Exception {
        if (localNames == null || localNames.isEmpty()) return null;
        List<JsonI18n> list = new ArrayList<>();
        for (Map.Entry<String, String> entry : localNames.entrySet()) {
            JsonI18n jsonI18n = new JsonI18n();
            jsonI18n.setKey(entry.getKey());
            jsonI18n.setValue(entry.getValue());
            list.add(jsonI18n);
        }
        return MAPPER.writeValueAsString(list);
    }

    @Override
    public JsonObject create(long parent, String jevisClass, String name, Map<String, String> localNames) throws Exception {
        JsonObject request = new JsonObject();
        request.setName(name);
        request.setJevisClass(jevisClass);
        request.setisPublic(false);
        JsonObject created = ds.buildObject(request, parent, i18n(localNames));
        /* the new owner and parent relationships, so later checks in this request or job know them */
        List<JsonRelationship> newRels = ds.getRelationshipTable().getAllForObject(created.getId());
        try {
            List<JsonRelationship> cache = ds.getRelationships();
            cache.addAll(newRels);
        } catch (Exception e) {
            logger.debug("Could not extend the relationship cache", e);
        }
        try {
            CachedAccessControl.getInstance(ds, true).checkForChanges(created, CachedAccessControl.Change.ADD);
        } catch (Exception e) {
            logger.error("Could not update the access control", e);
        }
        load();
        created.setParent(parent);
        objects.put(created.getId(), created);
        readable.add(created.getId());
        parents.put(created.getId(), parent);
        children.computeIfAbsent(parent, k -> new ArrayList<>()).add(created.getId());
        return created;
    }

    @Override
    public void update(JsonObject object, String name, boolean isPublic, Map<String, String> localNames) throws Exception {
        JsonObject updated = ds.updateObject(object.getId(), name, isPublic, i18n(localNames));
        try {
            CachedAccessControl.getInstance(ds, true).checkForChanges(updated != null ? updated : object, CachedAccessControl.Change.CHANGE);
        } catch (Exception e) {
            logger.error("Could not update the access control", e);
        }
        load();
        if (updated != null) objects.put(object.getId(), updated);
    }

    @Override
    public void move(JsonObject object, long newParent) throws Exception {
        checkDirectory(object);
        ds.moveObject(object.getId(), newParent);
        invalidate();
        load();
        Long old = parents.put(object.getId(), newParent);
        if (old != null) children.getOrDefault(old, new ArrayList<>()).remove(object.getId());
        children.computeIfAbsent(newParent, k -> new ArrayList<>()).add(object.getId());
    }

    @Override
    public void restore(JsonObject object, long parent) throws Exception {
        ds.restoreObject(object, parent, true);
        invalidate();
        load();
        object.setDeleteTS(null);
        parents.put(object.getId(), parent);
        children.computeIfAbsent(parent, k -> new ArrayList<>()).add(object.getId());
    }

    @Override
    public void recycle(JsonObject object) throws Exception {
        checkDirectory(object);
        ds.markAsDeletedObject(object);
        invalidate();
        load();
        /* the subtree went with it; the object leaves the tree of this request */
        object.setDeleteTS(WebEdit.sampleTs(DateTime.now()));
        Long parent = parents.remove(object.getId());
        if (parent != null) children.getOrDefault(parent, new ArrayList<>()).remove(object.getId());
    }

    @Override
    public List<Long> deletedParents(long id) {
        load();
        return new ArrayList<>(deletedParents.getOrDefault(id, Collections.emptyList()));
    }

    @Override
    public void deleteForever(JsonObject object) throws Exception {
        ds.deleteObject(object);
        invalidate();
        load();
        Long parent = parents.remove(object.getId());
        if (parent != null) children.getOrDefault(parent, new ArrayList<>()).remove(object.getId());
        objects.remove(object.getId());
    }

    private void invalidate() {
        try {
            CachedAccessControl.getInstance(ds, true).invalidate();
        } catch (Exception e) {
            logger.error("Could not invalidate the access control", e);
        }
    }

    @Override
    public void addRelationship(long from, long to, int type) throws Exception {
        JsonRelationship rel = new JsonRelationship();
        rel.setFrom(from);
        rel.setTo(to);
        rel.setType(type);
        JsonRelationship stored = ds.setRelationships(rel);
        try {
            CachedAccessControl.getInstance(ds, true).checkForChanges(stored != null ? stored : rel);
        } catch (Exception e) {
            logger.error("Could not update the access control", e);
        }
        load();
        if (type == JEVisConstants.ObjectRelationship.LINK) links.put(from, to);
    }

    @Override
    public void log(SQLDataSource.LOG_EVENT event, String details) {
        ds.logUserAction(event, details);
    }

    @Override
    public void close() {
        if (owned) Config.CloseDS(ds);
    }
}
