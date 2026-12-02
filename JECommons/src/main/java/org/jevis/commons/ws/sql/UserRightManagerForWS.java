/*
  Copyright (C) 2016 Envidatec GmbH <info@envidatec.com>
  Copyright (C) 2026 Sun and Charge Germany GmbH

  This file is part of JECommons.

  JECommons is free software: you can redistribute it and/or modify it under
  the terms of the GNU General Public License as published by the Free Software
  Foundation in version 3.

  JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
  WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
  A PARTICULAR PURPOSE. See the GNU General Public License for more details.

  You should have received a copy of the GNU General Public License along with
  JECommons. If not, see <http://www.gnu.org/licenses/>.

  JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.ws.sql;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisConstants;
import org.jevis.api.JEVisException;
import org.jevis.commons.ws.json.JsonEffectiveRights;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonRelationship;

import java.util.*;

/**
 * Per-request user rights manager that evaluates object-level permissions
 * for the currently authenticated user.
 *
 * <p>Permissions are derived from OWNER relationships between objects and the
 * user's group memberships (loaded from {@link CachedAccessControl}).
 * Five permission levels are supported: READ, WRITE, DELETE, EXECUTE, and
 * CREATE.
 *
 * <p>Sys-admin users bypass all permission checks and are allowed to perform
 * any operation.
 *
 * @author fs
 */
public class UserRightManagerForWS {

    private final JEVisUserSQL user;
    private final SQLDataSource ds;
    private final boolean isSSO;
    private final List<Long> readGIDS = new ArrayList<>();
    private final List<Long> createGIDS = new ArrayList<>();
    private final List<Long> deleteGIDS = new ArrayList<>();
    private final List<Long> exeGIDS = new ArrayList<>();
    private final List<Long> writeGIDS = new ArrayList<>();
    /**
     * Request-scoped result of {@link #readOwnedIDs(Set)} and what it was computed from (relationship list version and
     * read groups).
     */
    private Set<Long> readOwnedCache;
    private Object readOwnedCacheKey;
    private static final Logger logger = LogManager.getLogger(UserRightManagerForWS.class);

    /**
     * Creates a new rights manager for the current user and populates the
     * per-permission group ID lists from the membership cache.
     *
     * @param ds  the per-request data source (used to resolve memberships)
     * @param SSO {@code true} if SSO-based sessions are supported
     */
    public UserRightManagerForWS(SQLDataSource ds, boolean SSO) {
        this.user = ds.getCurrentUser();
        this.ds = ds;
        this.isSSO = SSO;
        init();
    }

    /**
     * Populates the read/write/delete/execute/create group ID lists by querying
     * the {@link CachedAccessControl} membership cache for the current user.
     * Called once from the constructor.
     */
    public void init() {
        try {
            List<JsonRelationship> userRel = CachedAccessControl.getInstance(ds, this.isSSO).getUserMemberships(this.ds.getCurrentUser().getUserID());

            for (JsonRelationship rel : userRel) {
                switch (rel.getType()) {
                    case JEVisConstants.ObjectRelationship.MEMBER_READ:
                        this.readGIDS.add(rel.getTo());
                        break;
                    case JEVisConstants.ObjectRelationship.MEMBER_WRITE:
                        this.writeGIDS.add(rel.getTo());
                        break;
                    case JEVisConstants.ObjectRelationship.MEMBER_DELETE:
                        this.deleteGIDS.add(rel.getTo());
                        break;
                    case JEVisConstants.ObjectRelationship.MEMBER_EXECUTE:
                        this.exeGIDS.add(rel.getTo());
                        break;
                    case JEVisConstants.ObjectRelationship.MEMBER_CREATE:
                        this.createGIDS.add(rel.getTo());
                        break;
                }
            }
        } catch (Exception ex) {
            logger.error(ex);
        }
    }

    /**
     * Filters the full relationship list to those the current user is allowed
     * to see. Sys-admins receive the unfiltered list.
     * <p>
     * A relationship is visible if both its source and target objects are
     * accessible to the user (owned by one of the user's read groups, or public).
     *
     * @param allRelationShips the complete list of relationships
     * @return a filtered list containing only the visible relationships
     */
    public List<JsonRelationship> filterRelationships(List<JsonRelationship> allRelationShips) {
        //Sys Admin can read it all
        if (isSysAdmin()) {
            return allRelationShips;
        }

        /* the user, the read groups, all objects owned by a read group and all public objects */
        Set<Long> readGroups = readGroups();
        Set<Long> visible = new HashSet<>();
        visible.add(this.user.getUserID());
        visible.addAll(readGroups);
        for (JsonRelationship rel : allRelationShips) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && readGroups.contains(rel.getTo())) {
                visible.add(rel.getFrom());
            }
        }
        addPublicObjects(visible);

        /* JsonRelationship has no equals, the former contains() check only skipped the same instance twice */
        Set<JsonRelationship> added = Collections.newSetFromMap(new IdentityHashMap<>());
        List<JsonRelationship> list = new ArrayList<>();
        for (JsonRelationship rel : allRelationShips) {
            if (visible.contains(rel.getFrom()) && visible.contains(rel.getTo()) && added.add(rel)) {
                list.add(rel);
            }
        }
        logger.debug("relationships after filter: {}", list.size());
        return list;
    }

    public List<JsonRelationship> filterReadRelationships(List<JsonRelationship> rels) {
        //Sys Admin can read it all
        if (isSysAdmin()) {
            return rels;
        }

        Set<Long> readGroups = readGroups();
        Set<Long> objectIDOFGroupOwenedObj = new HashSet<>();
        for (JsonRelationship rel : rels) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && readGroups.contains(rel.getTo())) {
                objectIDOFGroupOwenedObj.add(rel.getFrom());
            }
        }
        addPublicObjects(objectIDOFGroupOwenedObj);

        List<JsonRelationship> list = new ArrayList<>();
        for (JsonRelationship rel : rels) {
            if (objectIDOFGroupOwenedObj.contains(rel.getFrom()) || objectIDOFGroupOwenedObj.contains(rel.getTo())) {
                list.add(rel);
            }
        }
        return list;
    }

    /**
     * @return {@link #readGIDS} as a set for O(1) lookups
     */
    private Set<Long> readGroups() {
        return new HashSet<>(this.readGIDS);
    }

    private void addPublicObjects(Set<Long> ids) {
        try {
            for (JsonObject publicObj : this.ds.getObjectTable().getAllPublicObjects()) {
                ids.add(publicObj.getId());
            }
        } catch (Exception ex) {
            logger.error("Could not read the public objects", ex);
        }
    }

    /**
     * Returns {@code true} if the current user may read the given object.
     * <p>
     * Read access is granted if any of the following is true:
     * <ol>
     *   <li>The user is a sys-admin.</li>
     *   <li>The object is public.</li>
     *   <li>The object is the user's own object.</li>
     *   <li>The object has an OWNER relationship pointing to a group that the
     *       user belongs to (with READ membership).</li>
     * </ol>
     *
     * @param object the object to check
     * @return {@code true} if readable
     * @throws JEVisException with code 3021 if access is denied
     */
    public boolean canRead(JsonObject object) throws JEVisException {
        if (object == null) {
            return false;
        }

        //Sys Admin can read it all
        if (isSysAdmin()) {
            return true;
        }

        //Public object can be read by all
        if (object.getisPublic()) {
            return true;
        }

        //User has access to his own object
        if (this.user.getUserID() == object.getId()) {
            return true;
        }

        //check for group permissions
        for (JsonRelationship rel : this.ds.getGroupOwnerRelationships(object.getId())) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && this.readGIDS.contains(rel.getTo())) {
                return true;
            }
        }

        //no permission
        throw new JEVisException("permission denied", 3021);
    }

    /**
     * Returns all root objects accessible to the current user by scanning
     * ROOT-type relationships for the user's read groups.
     *
     * @return a list of root objects; may be empty
     */
    public List<JsonObject> getRoots() {
        List<JsonObject> roots = new ArrayList<>();
        this.readGIDS.parallelStream().forEach(id -> {
            try {
                for (JsonRelationship rel : this.ds.getRelationships(id)) {
                    if (rel.getFrom() == id && rel.getType() == JEVisConstants.ObjectRelationship.ROOT) {
                        roots.add(this.ds.getObject(rel.getTo()));
                    }
                }

            } catch (Exception ex) {

            }
        });

        return roots;
    }

    /**
     * Filters the given object list to those the current user may read.
     * Sys-admin users receive the unmodified list.
     *
     * @param objects the full object list to filter
     * @return a new list containing only readable objects
     */
    public List<JsonObject> filterList(List<JsonObject> objects) {
        if (isSysAdmin()) {
            return objects;
        }

        Set<Long> readGroups = readGroups();
        Set<Long> owned = readOwnedIDs(readGroups);
        List<JsonObject> list = new ArrayList<>();
        for (JsonObject obj : objects) {
            if (obj.getisPublic() || isReadOK(readGroups, owned, obj)) {
                list.add(obj);
            }
        }

        return list;
    }

    /**
     * Returns the object if the current user may read it, or {@code null} otherwise.
     *
     * @param object the object to check
     * @return {@code object} if readable, {@code null} if access is denied
     */
    public JsonObject filterObject(JsonObject object) {
        //Sys Admin can read it all
        if (isSysAdmin()) {
            return object;
        }

        Set<Long> readGroups = readGroups();
        if (object.getisPublic() || isReadOK(readGroups, readOwnedIDs(readGroups), object)) {
            return object;
        } else return null;
    }

    /**
     * IDs of all objects with an OWNER relationship to one of the user's read groups, from all relationships of the
     * request ({@link SQLDataSource#getRelationships()}). One pass over the relationships instead of one per object;
     * computed again when the relationship list of the request changes.
     */
    private Set<Long> readOwnedIDs(Set<Long> readGroups) {
        List<JsonRelationship> allRel = this.ds.getRelationships();
        SQLDataSource.ListVersion version = this.ds.relationshipVersion();
        List<Object> key = version != null ? Arrays.asList(version, readGroups) : null;
        if (key != null && this.readOwnedCache != null && key.equals(this.readOwnedCacheKey)) {
            return this.readOwnedCache;
        }
        Set<Long> owned = new HashSet<>();
        for (JsonRelationship rel : allRel) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && readGroups.contains(rel.getTo())) {
                owned.add(rel.getFrom());
            }
        }
        this.readOwnedCache = owned;
        this.readOwnedCacheKey = key;
        return owned;
    }

    private boolean isReadOK(Set<Long> readGroups, Set<Long> readOwned, JsonObject obj) {
        /** user can read his user object and his groups**/
        if (readGroups.contains(obj.getId()) || this.user.getUserID() == obj.getId()) {
            return true;
        }
        return readOwned.contains(obj.getId());
    }

    /**
     * Returns {@code true} if the current user has sys-admin privileges.
     *
     * @return {@code true} for sys-admins
     */
    public boolean isSysAdmin() {
        return this.user.isSysAdmin();
    }


    /**
     * Returns {@code true} if the current user may write to the given object.
     * Unlike {@link #canWrite}, this method swallows exceptions and returns
     * {@code false} instead.
     *
     * @param object the object to check
     * @return {@code true} if writable; {@code false} on any error or denial
     */
    public boolean canWriteWOE(JsonObject object) {
        try {
            return canWrite(object);
        } catch (Exception ex) {
            return false;
        }
    }

    public final List<String> exceptionClass = PermissionExplainer.CREATE_EXCEPTION_CLASSES;

    /**
     * Returns {@code true} if the current user may create a child of type
     * {@code jevisclass} under {@code object}. Unlike {@link #canCreate(JsonObject, String)},
     * this method swallows exceptions and returns {@code false} instead.
     *
     * @param object     the parent object
     * @param jevisclass the JEVis class name of the object to create
     * @return {@code true} if creation is permitted; {@code false} on any error or denial
     */
    public boolean canCreateWOE(JsonObject object, String jevisclass) {
        try {
            return canCreate(object, jevisclass);
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * Returns {@code true} if the current user may write to the given object.
     *
     * @param object the object to check
     * @return {@code true} if writable
     * @throws JEVisException with code 3021 if access is denied
     */
    public boolean canWrite(JsonObject object) throws JEVisException {
        //Sys Admin can read it all
        if (isSysAdmin()) {
            return true;
        }

        //check for group permissions
        for (JsonRelationship rel : this.ds.getRelationships(object.getId(), JEVisConstants.ObjectRelationship.OWNER)) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && this.writeGIDS.contains(rel.getTo())) {
                return true;
            }
        }

        /**
         if (object.getJevisClass().equals("Data Notes") && canRead(object)) {
         logger.error("Can write because special rule");
         return true;
         }
         **/

        //no permission
        throw new JEVisException("permission denied", 3021);

    }

    /**
     * Returns {@code true} if the current user may create a child of type
     * {@code jevisClass} under {@code object}.
     * <p>
     * A special exception allows any user with execute permission to create
     * objects of the classes listed in {@link #exceptionClass}.
     *
     * @param object     the parent object
     * @param jevisClass the JEVis class name of the object to create
     * @return {@code true} if creation is permitted
     * @throws JEVisException with code 3021 if access is denied
     */
    public boolean canCreate(JsonObject object, String jevisClass) throws JEVisException {
        logger.debug("canCreate: {} ,'{}'", object, jevisClass);
        //Sys Admin can read it all
        if (isSysAdmin()) {
            return true;
        }

        //check for group permissions
        /*
        for (JsonRelationship rel : this.ds.getRelationships(object.getId())) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && this.createGIDS.contains(rel.getTo())) {
                return true;
            }
        }
        */
        for (JsonRelationship rel : this.ds.getRelationships(object.getId(), JEVisConstants.ObjectRelationship.OWNER)) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && this.createGIDS.contains(rel.getTo())) {
                return true;
            }
        }


        /** Rule exception , to allow all users to create notes if they can see the Data Object **/
        if (exceptionClass.contains(jevisClass) && canExecuteWOE(object)) {
            logger.debug("Can create because special rule");
            return true;
        }

        //no permission
        throw new JEVisException("permission denied", 3021);
    }

    /**
     * Returns {@code true} if the current user may create a child object under
     * {@code object}, without regard to the target class.
     *
     * @param object the parent object
     * @return {@code true} if creation is permitted
     * @throws JEVisException with code 3021 if access is denied
     */
    public boolean canCreate(JsonObject object) throws JEVisException {
        //Sys Admin can read it all
        if (isSysAdmin()) {
            return true;
        }

        //check for group permissions
        for (JsonRelationship rel : this.ds.getRelationships(object.getId(), JEVisConstants.ObjectRelationship.OWNER)) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && this.createGIDS.contains(rel.getTo())) {
                return true;
            }
        }

        //no permission
        throw new JEVisException("permission denied", 3021);
    }

    /**
     * Returns {@code true} if the current user may execute the given object.
     * Unlike {@link #canExecute}, this method swallows exceptions and returns
     * {@code false} instead.
     *
     * @param object the object to check
     * @return {@code true} if executable; {@code false} on any error or denial
     */
    public boolean canExecuteWOE(JsonObject object) {
        try {
            return canExecute(object);
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * Returns {@code true} if the current user may execute the given object.
     *
     * @param object the object to check
     * @return {@code true} if execution is permitted
     * @throws JEVisException with code 3021 if access is denied
     */
    public boolean canExecute(JsonObject object) throws JEVisException {
        //Sys Admin can read it all
        if (isSysAdmin()) {
            return true;
        }

        //check for group permissions
        for (JsonRelationship rel : this.ds.getRelationships(object.getId(), JEVisConstants.ObjectRelationship.OWNER)) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && this.exeGIDS.contains(rel.getTo())) {
                return true;
            }
        }

        //no permission
        throw new JEVisException("permission denied", 3021);
    }

    /**
     * Returns {@code true} if the current user may delete the given object.
     *
     * @param object the object to check
     * @return {@code true} if deletable
     * @throws JEVisException with code 3021 if access is denied
     */
    public boolean canDelete(JsonObject object) throws JEVisException {
        //Sys Admin can read it all
        if (isSysAdmin()) {
            return true;
        }

        //check for group permissions
        for (JsonRelationship rel : this.ds.getRelationships(object.getId(), JEVisConstants.ObjectRelationship.OWNER)) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && this.deleteGIDS.contains(rel.getTo())) {
                return true;
            }
        }

        //no permission
        throw new JEVisException("permission denied", 3021);
    }

    /**
     * Returns {@code true} if the current user may delete the JEVis class definition
     * with the given name. Only sys-admin users may delete class definitions.
     *
     * @param jclass the class name
     * @return {@code true} for sys-admins; {@code false} otherwise
     */
    public boolean canDeleteClass(String jclass) {
        return this.user.isSysAdmin();
    }

    /**
     * Clears all cached permission lists. Call this when the rights manager is
     * no longer needed to assist garbage collection.
     */
    public void clear() {
        this.readGIDS.clear();
        this.readOwnedCache = null;
        this.readOwnedCacheKey = null;
        this.deleteGIDS.clear();
        this.exeGIDS.clear();
        this.writeGIDS.clear();
        this.createGIDS.clear();
    }

    /**
     * Collects the owner groups of an object with the same queries {@link #canRead(JsonObject)} and
     * {@link #canWrite(JsonObject)} (create, delete, execute) use (OpenJEVis #1211).
     * Call it before anything loads the request-scoped relationship cache, like the checks of a normal request.
     *
     * @param object the object
     * @return the owner groups
     */
    public PermissionExplainer.ObjectOwners getOwners(JsonObject object) {
        return PermissionExplainer.ObjectOwners.of(object.getId(), object.getisPublic(),
                this.ds.getGroupOwnerRelationships(object.getId()),
                this.ds.getRelationships(object.getId(), JEVisConstants.ObjectRelationship.OWNER));
    }

    /**
     * Returns the memberships of any user from the membership cache the permission checks use (OpenJEVis #1211).
     *
     * @param userID the user's object ID
     * @return the membership relationships; empty if none
     * @throws Exception if the cache cannot be loaded
     */
    public List<JsonRelationship> getMemberships(long userID) throws Exception {
        return CachedAccessControl.getInstance(this.ds, this.isSSO).getUserMemberships(userID);
    }

    /**
     * Returns all users known to the membership cache (OpenJEVis #1211).
     *
     * @return the users
     * @throws Exception if the cache cannot be loaded
     */
    public Collection<JEVisUserSQL> getAllUsers() throws Exception {
        Map<String, JEVisUserSQL> users = CachedAccessControl.getInstance(this.ds, this.isSSO).getUsers();
        return users != null ? new ArrayList<>(users.values()) : new ArrayList<>();
    }

    /**
     * Explains the effective rights of any user on an object with the rules of this class (OpenJEVis #1211).
     * The result for the current user matches {@link #canRead(JsonObject)}, {@link #canWrite(JsonObject)},
     * {@link #canCreate(JsonObject)}, {@link #canDelete(JsonObject)} and {@link #canExecute(JsonObject)}.
     *
     * @param user   the user to explain
     * @param owners the owner groups of the object, see {@link #getOwners(JsonObject)}
     * @param roles  the role index, or {@code null}
     * @param names  resolves group and role names
     * @return the effective rights with their sources
     * @throws Exception if the membership cache cannot be loaded
     */
    public JsonEffectiveRights explain(JEVisUserSQL user, PermissionExplainer.ObjectOwners owners,
                                       PermissionExplainer.RoleIndex roles, java.util.function.Function<Long, String> names) throws Exception {
        return PermissionExplainer.explain(user, owners, getMemberships(user.getUserID()), roles, names);
    }

    /**
     * Returns the group IDs that grant READ access for the current user.
     *
     * @return a mutable list of readable group IDs
     */
    public List<Long> getReadGIDS() {
        return readGIDS;
    }
}
