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
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.permission.Rights;
import org.jevis.commons.permission.RightsModel;
import org.jevis.commons.permission.SiteAreas;
import org.jevis.commons.permission.SiteAreas.Area;
import org.jevis.commons.permission.SiteAreas.Level;
import org.jevis.commons.ws.json.JsonI18n;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonRelationship;
import org.jevis.commons.ws.sql.CachedAccessControl;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.UserRightManagerForWS;

import java.util.*;

/**
 * Server rules of the finer site roles (docs/WEB-API.md "Finer site roles: areas per site") for one request, shared by
 * REST v1 and {@code /web}:
 * <ul>
 *     <li>"settings": on rows ({@link SiteAreas#isSettingsAttribute}) owned by the {@link Area#DATA} group of their site,
 *     writing an attribute other than "Value" (and changing unit or period) needs {@link Area#CONFIG} ≥
 *     {@link Level#EDIT} of that site or Sys Admin ({@value #CODE_CONFIG}); that level and read on the row are also
 *     enough without the write right on the row ({@link #settingsGrant});</li>
 *     <li>"notes": in a site with areas, a "Data Notes" object below a row needs read on the row and
 *     {@link Area#OPERATIONS} ≥ {@link Level#EDIT} (no create right on the row); the note also gets the
 *     {@link Area#OPERATIONS} group as owner ({@value #CODE_NOTES});</li>
 *     <li>area directories (topmost directory of an area class in a site with areas) are deleted, recycled or moved by
 *     Sys Admins only ({@value #CODE_DIRECTORY});</li>
 *     <li>overdue readouts: the sites in which the caller has {@link Area#DATA} or {@link Area#CONFIG} ≥
 *     {@link Level#EDIT}.</li>
 * </ul>
 * Sites without areas are not affected.
 * <p>
 * No rights snapshot is built ({@code WebAdmin.model} reads every object): a site uses areas when its "– Zugang" group
 * owns it ({@link SiteAreas} plans that ownership together with the first area group); the area groups are the groups
 * next to the access group (same group directory) whose names end with the area word; the level of the caller is his
 * membership in that group (the memberships of the rights check, so roles count). That are a few targeted lookups
 * (parents up to the site, owners of the site, children of one group directory), memorised for the request.
 */
public final class AreaRules {

    public static final String CODE_CONFIG = "AREA_CONFIG";
    public static final String CODE_NOTES = "AREA_NOTES";
    public static final String CODE_DIRECTORY = "AREA_DIRECTORY";

    static final String CLASS_GROUP = "Group";
    static final String CLASS_ADMINISTRATION_DIRECTORY = RightsModel.CLASS_ADMINISTRATION_DIRECTORY;
    static final List<String> SITE_CLASSES = WebAdmin.SITE_CLASSES;

    private static final Logger logger = LogManager.getLogger(AreaRules.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Targeted data access of one request (production: {@link #sql(SQLDataSource)}).
     */
    public interface Lookup {
        boolean sysAdmin();

        /**
         * @return true for callers logged in with an API key: services (JEAlarm outage state, JEDemo, ...) keep writing
         * the state attributes of rows; the settings rule is for people
         */
        default boolean apiKey() {
            return false;
        }

        /** the object (also unreadable ones), null if missing */
        JsonObject object(long id);

        Long parent(long id);

        /** ids of the children */
        List<Long> children(long id);

        /** ids of the groups owning the object (OWNER relationships from the object) */
        List<Long> owners(long id);

        /** the caller's memberships: group id → membership rights ({@link Rights} bits) */
        Map<Long, Integer> memberships();

        boolean canRead(JsonObject object);
    }

    /**
     * The area groups of a site that uses areas.
     */
    static final class SiteGroups {
        final long site;
        final long access;
        final Map<Area, Long> groups = new EnumMap<>(Area.class);

        SiteGroups(long site, long access) {
            this.site = site;
            this.access = access;
        }
    }

    /**
     * Result of the notes rule.
     */
    public enum NoteDecision {
        /** the site has no areas (or no row): the old rules apply */
        NOT_APPLICABLE,
        /** allowed by the rule; the note gets {@link #operationsGroup(JsonObject)} as owner */
        ALLOWED,
        REFUSED
    }

    private final Lookup lookup;
    private final Map<Long, Optional<SiteGroups>> sites = new HashMap<>();

    public AreaRules(Lookup lookup) {
        this.lookup = lookup;
    }

    // ---------------------------------------------------------------- structure

    /** the nearest organisation or building at or above the object, null if none */
    Long site(long id) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            JsonObject object = lookup.object(current);
            if (object == null) return null;
            if (SITE_CLASSES.contains(object.getJevisClass())) return current;
            current = lookup.parent(current);
        }
        return null;
    }

    private static List<String> names(JsonObject object) {
        List<String> names = new ArrayList<>();
        names.add(object.getName());
        if (object.getI18n() != null) {
            for (JsonI18n i18n : object.getI18n()) if (i18n.getValue() != null) names.add(i18n.getValue());
        }
        return names;
    }

    private static Area areaOf(JsonObject group) {
        for (String name : names(group)) {
            Area area = SiteAreas.areaOfGroupName(name);
            if (area != null) return area;
        }
        return null;
    }

    private static boolean isAccess(JsonObject group) {
        for (String name : names(group)) if (SiteAreas.isAccessGroupName(name)) return true;
        return false;
    }

    private static boolean isGroup(JsonObject object) {
        return object != null && CLASS_GROUP.equals(object.getJevisClass()) && object.getDeleteTS() == null;
    }

    /** the area groups of the site, null if the site does not use areas */
    SiteGroups groups(Long siteId) {
        if (siteId == null) return null;
        return sites.computeIfAbsent(siteId, id -> Optional.ofNullable(resolve(id))).orElse(null);
    }

    private SiteGroups resolve(long siteId) {
        JsonObject site = lookup.object(siteId);
        if (site == null) return null;
        Long access = null;
        for (Long owner : lookup.owners(siteId)) {
            JsonObject group = lookup.object(owner);
            if (isGroup(group) && isAccess(group) && Objects.equals(site(owner), siteId)) {
                access = owner;
                break;
            }
        }
        if (access == null) return null;
        SiteGroups result = new SiteGroups(siteId, access);
        Long directory = lookup.parent(access);
        if (directory == null) return result;
        String prefix = site.getName() == null ? "" : site.getName().trim().toLowerCase(Locale.ROOT);
        for (Long child : lookup.children(directory)) {
            JsonObject group = lookup.object(child);
            if (!isGroup(group)) continue;
            Area area = areaOf(group);
            if (area == null) continue;
            Long known = result.groups.get(area);
            /* two groups with the same area word: the one named after the site wins */
            if (known == null || (!startsWith(lookup.object(known), prefix) && startsWith(group, prefix))) {
                result.groups.put(area, child);
            }
        }
        return result;
    }

    private static boolean startsWith(JsonObject group, String prefix) {
        return group != null && group.getName() != null && !prefix.isEmpty()
                && group.getName().trim().toLowerCase(Locale.ROOT).startsWith(prefix);
    }

    /** whether the site of the object uses areas */
    boolean usesAreas(long objectId) {
        return groups(site(objectId)) != null;
    }

    /** the level of the caller in the area of the site (membership in the area group), NONE without areas */
    Level level(Long siteId, Area area) {
        SiteGroups groups = groups(siteId);
        if (groups == null) return Level.NONE;
        Long group = groups.groups.get(area);
        if (group == null) return Level.NONE;
        return Level.ofMask(lookup.memberships().getOrDefault(group, 0));
    }

    private static boolean atLeast(Level level, Level min) {
        return level.ordinal() >= min.ordinal();
    }

    // ---------------------------------------------------------------- settings

    /**
     * Server rule "settings".
     *
     * @param attribute the attribute written; null for a change of unit or period (any attribute, also "Value")
     * @return why the caller may not write, null if he may
     */
    public String settingsRefusal(JsonObject object, String attribute) {
        if (object == null || lookup.sysAdmin() || lookup.apiKey()) return null;
        if (!SiteAreas.isSettingsAttribute(object.getJevisClass(), attribute)) return null;
        Long siteId = site(object.getId());
        SiteGroups groups = groups(siteId);
        if (groups == null) return null;
        Long data = groups.groups.get(Area.DATA);
        if (data == null || !lookup.owners(object.getId()).contains(data)) return null;
        if (atLeast(level(siteId, Area.CONFIG), Level.EDIT)) return null;
        return "Changing the settings of this row needs the area \"" + Area.CONFIG.german + "\" (edit) of the site";
    }

    /**
     * Server rule "settings", the other way (user decision 2026-12-17 "Konfiguration is enough"): in a site with areas,
     * {@link Area#CONFIG} ≥ {@link Level#EDIT} and read on the row are enough to write its settings (an attribute other
     * than "Value", or unit and period), without the write right on the row; values stay with the write right.
     *
     * @param attribute the attribute written; null for a change of unit or period
     * @return whether the caller may write the settings although he may not write the row
     */
    public boolean settingsGrant(JsonObject object, String attribute) {
        return settingsGrant(object, attribute, Level.EDIT);
    }

    /**
     * Like {@link #settingsGrant(JsonObject, String)} for deleting samples of a settings attribute: {@link Area#CONFIG}
     * ≥ {@link Level#DELETE} replaces the delete right on the row.
     */
    public boolean settingsDeleteGrant(JsonObject object, String attribute) {
        return settingsGrant(object, attribute, Level.DELETE);
    }

    private boolean settingsGrant(JsonObject object, String attribute, Level min) {
        if (object == null) return false;
        if (!SiteAreas.isSettingsAttribute(object.getJevisClass(), attribute)) return false;
        if (lookup.sysAdmin()) return true;
        Long siteId = site(object.getId());
        SiteGroups groups = groups(siteId);
        if (groups == null) return false;
        Long data = groups.groups.get(Area.DATA);
        if (data == null || !lookup.owners(object.getId()).contains(data)) return false;
        return atLeast(level(siteId, Area.CONFIG), min) && lookup.canRead(object);
    }

    // ---------------------------------------------------------------- notes

    /**
     * Server rule "notes" for a new "Data Notes" object below the row.
     */
    public NoteDecision notes(JsonObject row) {
        if (row == null) return NoteDecision.NOT_APPLICABLE;
        Long siteId = site(row.getId());
        SiteGroups groups = groups(siteId);
        if (groups == null) return NoteDecision.NOT_APPLICABLE;
        if (lookup.sysAdmin()) return NoteDecision.ALLOWED;
        if (!lookup.canRead(row)) return NoteDecision.REFUSED;
        return atLeast(level(siteId, Area.OPERATIONS), Level.EDIT) ? NoteDecision.ALLOWED : NoteDecision.REFUSED;
    }

    /** the {@link Area#OPERATIONS} group of the site of the row, null if none */
    public Long operationsGroup(JsonObject row) {
        if (row == null) return null;
        SiteGroups groups = groups(site(row.getId()));
        return groups != null ? groups.groups.get(Area.OPERATIONS) : null;
    }

    public static String notesRefusal() {
        return "Adding notes to this row needs read on the row and the area \"" + Area.OPERATIONS.german + "\" (edit) of the site";
    }

    // ---------------------------------------------------------------- area directories

    /**
     * @return the area if the object is an area directory of a site with areas (topmost directory of an area class
     * below the site, not below the administration) and the caller is no Sys Admin; null otherwise
     */
    public Area protectedDirectory(JsonObject object) {
        if (object == null || lookup.sysAdmin()) return null;
        Area area = Area.ofDirectoryClass(object.getJevisClass());
        if (area == null) return null;
        Set<Long> seen = new HashSet<>();
        seen.add(object.getId());
        Long current = lookup.parent(object.getId());
        while (current != null && seen.add(current)) {
            JsonObject parent = lookup.object(current);
            if (parent == null) return null;
            String cls = parent.getJevisClass();
            if (SITE_CLASSES.contains(cls)) return groups(current) != null ? area : null;
            if (CLASS_ADMINISTRATION_DIRECTORY.equals(cls) || Area.ofDirectoryClass(cls) != null) return null;
            current = lookup.parent(current);
        }
        return null;
    }

    public static String directoryRefusal(Area area) {
        return "Only Sys Admins can delete or move the directories of the area \"" + area.german + "\"";
    }

    // ---------------------------------------------------------------- readouts

    /**
     * @return the sites (with areas) in which the caller has {@link Area#DATA} or {@link Area#CONFIG} ≥ {@link Level#EDIT}
     */
    public Set<Long> readoutSites() {
        return editSites(EnumSet.of(Area.DATA, Area.CONFIG));
    }

    /**
     * The sites in which the caller has {@code CONFIG} ≥ {@code EDIT} (user decision 2026-12-17: these users get
     * "Objekte", "Datenquellen" and "CSV-Import" in the web app; every action there still follows their rights).
     */
    public Set<Long> configSites() {
        return editSites(EnumSet.of(Area.CONFIG));
    }

    /** the sites in which the caller is a member of the group of one of the areas with at least {@code EDIT} */
    private Set<Long> editSites(Set<Area> areas) {
        Set<Long> result = new LinkedHashSet<>();
        for (Map.Entry<Long, Integer> membership : lookup.memberships().entrySet()) {
            if (!atLeast(Level.ofMask(membership.getValue()), Level.EDIT)) continue;
            JsonObject group = lookup.object(membership.getKey());
            if (!isGroup(group)) continue;
            Area area = areaOf(group);
            if (!areas.contains(area)) continue;
            Long siteId = site(group.getId());
            SiteGroups groups = groups(siteId);
            if (groups != null && membership.getKey().equals(groups.groups.get(area))) result.add(siteId);
        }
        return result;
    }

    // ---------------------------------------------------------------- answers

    static Map<String, Object> body(String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        return body;
    }

    static WebEdit.Stop stop(String code, String message) {
        return WebAdmin.stop(403, code, message);
    }

    /** {@code 403 {code, message}} for REST v1 */
    public static Response forbidden(String code, String message) {
        try {
            return Response.status(Response.Status.FORBIDDEN).type(MediaType.APPLICATION_JSON)
                    .entity(MAPPER.writeValueAsString(body(code, message))).build();
        } catch (Exception e) {
            return Response.status(Response.Status.FORBIDDEN).entity(message).build();
        }
    }

    // ---------------------------------------------------------------- production

    /** the rules on the data source of the request */
    public static AreaRules of(SQLDataSource ds) {
        return new AreaRules(sql(ds));
    }

    /**
     * Lookups with the queries of the rights check ({@link SQLDataSource#getRelationships(long, int)} uses the request
     * cache when loaded, else one query per call) and the cached memberships ({@link CachedAccessControl}).
     */
    public static Lookup sql(SQLDataSource ds) {
        return new Lookup() {
            private Map<Long, Integer> memberships;

            @Override
            public boolean sysAdmin() {
                return ds.getUserManager().isSysAdmin();
            }

            @Override
            public boolean apiKey() {
                return ds.getAuthMethod() == SQLDataSource.AuthMethod.API_KEY;
            }

            @Override
            public JsonObject object(long id) {
                try {
                    return ds.getObject(id);
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            public Long parent(long id) {
                for (JsonRelationship rel : ds.getRelationships(id, JEVisConstants.ObjectRelationship.PARENT)) {
                    if (rel.getFrom() == id) return rel.getTo();
                }
                return null;
            }

            @Override
            public List<Long> children(long id) {
                List<Long> result = new ArrayList<>();
                for (JsonRelationship rel : ds.getRelationships(id, JEVisConstants.ObjectRelationship.PARENT)) {
                    if (rel.getTo() == id && rel.getFrom() != id) result.add(rel.getFrom());
                }
                return result;
            }

            @Override
            public List<Long> owners(long id) {
                List<Long> result = new ArrayList<>();
                for (JsonRelationship rel : ds.getRelationships(id, JEVisConstants.ObjectRelationship.OWNER)) {
                    if (rel.getFrom() == id) result.add(rel.getTo());
                }
                return result;
            }

            @Override
            public Map<Long, Integer> memberships() {
                if (memberships == null) {
                    memberships = new HashMap<>();
                    try {
                        UserRightManagerForWS um = ds.getUserManager();
                        for (JsonRelationship rel : um.getMemberships(ds.getCurrentUser().getUserID())) {
                            if (Rights.isMemberType(rel.getType())) {
                                memberships.merge(rel.getTo(), Rights.bitOfMemberType(rel.getType()), (a, b) -> a | b);
                            }
                        }
                    } catch (Exception e) {
                        logger.warn("Could not read the memberships", e);
                    }
                }
                return memberships;
            }

            @Override
            public boolean canRead(JsonObject object) {
                try {
                    return object != null && ds.getUserManager().canRead(object);
                } catch (Exception e) {
                    return false;
                }
            }
        };
    }

    /**
     * Adds the {@link Area#OPERATIONS} group as owner of a new note (rule "notes") and tells the rights cache.
     */
    public static void addNoteOwner(SQLDataSource ds, long noteId, Long group) {
        if (group == null) return;
        try {
            for (JsonRelationship rel : ds.getRelationships(noteId, JEVisConstants.ObjectRelationship.OWNER)) {
                if (rel.getFrom() == noteId && rel.getTo() == group) return;
            }
            JsonRelationship rel = new JsonRelationship();
            rel.setFrom(noteId);
            rel.setTo(group);
            rel.setType(JEVisConstants.ObjectRelationship.OWNER);
            JsonRelationship stored = ds.setRelationships(rel);
            /* the answer of the request (canEdit, canDelete of the new note) checks the rights with the cache */
            ds.cacheRelationship(stored != null ? stored : rel);
            ds.logUserAction(SQLDataSource.LOG_EVENT.CREATE_RELATIONSHIP,
                    String.format("%s-%s-%s|%sarea-notes", noteId, group, JEVisConstants.ObjectRelationship.OWNER, WebEdit.ACTION_PREFIX));
            try {
                CachedAccessControl.getInstance(ds, true).checkForChanges(rel);
            } catch (Exception e) {
                logger.error("Could not update the access control", e);
            }
        } catch (Exception e) {
            logger.error("Could not add the operations group as owner of note {}", noteId, e);
        }
    }
}
