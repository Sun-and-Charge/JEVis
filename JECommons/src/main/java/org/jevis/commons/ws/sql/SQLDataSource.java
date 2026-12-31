/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.ws.sql;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisConstants;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisFile;
import org.jevis.api.JEVisRelationship;
import org.jevis.commons.JEVisFileImp;
import org.jevis.commons.unit.JEVisUnitImp;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.auth.AuthService;
import org.jevis.commons.ws.sql.tables.*;
import org.jevis.commons.ws.sql.userlog.UserLogService;
import org.joda.time.DateTime;
import org.joda.time.Period;
import org.joda.time.format.DateTimeFormat;
import tech.units.indriya.AbstractUnit;

import javax.security.sasl.AuthenticationException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Per-request data source that provides a unified facade over all SQL table
 * operations. A new instance is created for each HTTP request; the three
 * in-memory lists ({@code allRelationships}, {@code allObjects},
 * {@code allDeletedObjects}) act as a request-scoped cache that avoids
 * repeated database round-trips within a single request.
 *
 * <p>Thread safety: instances are NOT shared across threads. The instance-level
 * lists are plain {@link ArrayList} and must not be accessed concurrently.
 *
 * @author fs
 */
public class SQLDataSource {

    private static final Logger logger = LogManager.getLogger(SQLDataSource.class);

    /**
     * Shared, thread-safe Jackson mapper. {@link ObjectMapper} is thread-safe
     * after configuration; creating one per request is wasteful.
     */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    /**
     * Relationship lookups on an unchanged relationship cache before {@link #relationshipIndex()} builds the index.
     */
    static final int SCANS_BEFORE_INDEX = 8;

    private final Connection dbConn;
    private JEVisUserSQL user;
    private AuthMethod authMethod;
    private LoginTable lTable;
    private ObjectTable oTable;
    private AttributeTable aTable;
    private SampleTable sTable;
    private RelationshipTable rTable;
    /**
     * Request-scoped cache of all relationships (loaded lazily or via preload).
     */
    private TrackedList<JsonRelationship> allRelationships = new TrackedList<>();
    /**
     * Relationships of {@link #allRelationships} by object ID (both ends), rebuilt when the list changes.
     */
    private Map<Long, List<JsonRelationship>> relationshipsByObject;
    private ListVersion relationshipsByObjectVersion;
    /**
     * Lookups on the current version of {@link #allRelationships} without index, see {@link #relationshipIndex()}.
     */
    private int relationshipScans;
    private ListVersion relationshipScanVersion;
    /**
     * Request-scoped cache of all non-deleted objects.
     */
    private TrackedList<JsonObject> allObjects = new TrackedList<>();
    /**
     * Objects of {@link #allObjects} by ID (first occurrence), rebuilt when the list changes.
     */
    private Map<Long, JsonObject> objectsByID;
    private ListVersion objectsByIDVersion;
    /**
     * whether {@link #allObjects} holds all objects; {@link #getObject(Long)} also adds single objects to it, so a
     * non-empty list alone does not mean "all loaded" (before, a getObject before getObjects made getObjects return
     * only that one object)
     */
    private boolean allObjectsLoaded = false;
    /**
     * Request-scoped cache of deleted objects.
     */
    private List<JsonObject> allDeletedObjects = new ArrayList<>();
    private UserRightManagerForWS um;
    /** R11: reason and source of the corrections of this request */
    private String correctionReason;
    private String correctionSource = SampleHistory.SOURCE_API;
    private boolean historySuppressed;
    /** R11: output rows of calculations, read once per request when needed */
    private Set<Long> calculationOutputs;

    /**
     * Creates a new data source and authenticates the caller using the
     * {@code Authorization} or {@code session} HTTP header.
     *
     * @param headers incoming request headers (used for auth), e.g. {@code httpHeaders::getRequestHeader}
     * @throws AuthenticationException if authentication fails
     * @throws JEVisException          if the database connection cannot be established
     */
    public SQLDataSource(RequestHeaders headers) throws AuthenticationException, JEVisException {
        this(headers, true);
    }

    /**
     * Creates a new data source, optionally skipping authentication.
     *
     * @param headers   incoming request headers
     * @param needLogin {@code true} to enforce authentication; {@code false}
     *                  to skip it (e.g., for public endpoints)
     * @throws AuthenticationException if {@code needLogin} is true and auth fails
     * @throws JEVisException          if the database connection cannot be established
     */
    public SQLDataSource(RequestHeaders headers, boolean needLogin) throws AuthenticationException, JEVisException {

        boolean success = false;
        Connection conn = null;
        try {
            ConnectionFactory.getInstance().registerMySQLDriver(Config.getDBHost(), Config.getDBPort(), Config.getSchema(), Config.getDBUser(), Config.getDBPW(), Config.getConnectionOptions());

            conn = ConnectionFactory.getInstance().getConnection();
            this.dbConn = conn;

            if (this.dbConn.isValid(2000)) {

                this.lTable = new LoginTable(this);
                this.rTable = new RelationshipTable(this);
                if (needLogin) jevisLogin(headers);
                this.oTable = new ObjectTable(this);
                this.aTable = new AttributeTable(this);
                this.sTable = new SampleTable(this);
                this.um = new UserRightManagerForWS(this, true);


            }
            success = true;
        } catch (SQLException se) {
            logger.error(se);
            throw new JEVisException("Database connection error", 5438, se);
        } finally {
            if (!success && conn != null) {
                try {
                    conn.close();
                } catch (SQLException closeEx) {
                    logger.error("Error closing DB connection after failed SQLDataSource construction", closeEx);
                }
            }
        }
    }

    /**
     * Creates a data source wrapping an already-open connection, without
     * performing any authentication. Intended for internal/test use.
     *
     * @param dbConn an open JDBC connection
     * @throws AuthenticationException never thrown, declared for signature compatibility
     * @throws JEVisException          never thrown, declared for signature compatibility
     */
    public SQLDataSource(Connection dbConn) throws AuthenticationException, JEVisException {
        this.dbConn = dbConn;
        this.lTable = new LoginTable(this);
        this.oTable = new ObjectTable(this);
        this.aTable = new AttributeTable(this);
        this.sTable = new SampleTable(this);
        this.rTable = new RelationshipTable(this);
    }

    /**
     * Returns the underlying JDBC connection held by this data source.
     *
     * @return the active JDBC connection
     * @throws SQLException if the connection is not available
     */
    public Connection getConnection() throws SQLException {
        return this.dbConn;
    }

    /**
     * Logs a user action for audit purposes. Sys-admin actions are suppressed
     * to avoid excessive log volume. The entry is written asynchronously into the
     * table {@code user_log}, or into the samples of the attribute {@code Activities}
     * if migration V14 is not applied (OpenJEVis #2341).
     *
     * @param event the type of action performed
     * @param msg   a human-readable description of the action
     */
    public void logUserAction(LOG_EVENT event, String msg) {
        logUserAction(event, null, msg);
    }

    /**
     * Like {@link #logUserAction(LOG_EVENT, String)} with the object of the entry (null = read from the message).
     */
    public void logUserAction(LOG_EVENT event, Long objectId, String msg) {
        if (!logsActionsOf(getCurrentUser().isSysAdmin(), authMethod, event)) {
            /* services (API key, Basic) write a huge number of events; people are always logged */
            return;
        }
        logger.debug("Event '{}'| {}: {} ", getCurrentUser().getAccountName(), event, msg);
        UserLogService.log(this, getCurrentUser(), event.name(), objectId, msg);
    }

    /**
     * E10.0: Sys Admins are logged when they work interactively (login with access token or SSO session), so that
     * administration in the web app leaves an audit trail; their service logins (API key, Basic) stay unlogged.
     */
    static boolean logsActionsOf(boolean sysAdmin, AuthMethod authMethod) {
        if (!sysAdmin) return true;
        return authMethod == AuthMethod.ACCESS_TOKEN || authMethod == AuthMethod.SESSION;
    }

    /**
     * Like {@link #logsActionsOf(boolean, AuthMethod)}, and value writes and deletes of service logins (API key, Basic)
     * are never logged, whoever the account is: the jobs write and rewrite values all the time (on a live server about
     * 230,000 entries a day for one site), which is no audit trail; value changes by people are logged and kept in the
     * correction history.
     */
    static boolean logsActionsOf(boolean sysAdmin, AuthMethod authMethod, LOG_EVENT event) {
        /* tender point 14: commands to devices are always logged, whoever sends them */
        if (event == LOG_EVENT.DEVICE_WRITE) return true;
        boolean service = authMethod == AuthMethod.API_KEY || authMethod == AuthMethod.BASIC;
        if (service && (event == LOG_EVENT.CREATE_SAMPLE || event == LOG_EVENT.DELETE_SAMPLE)) return false;
        return logsActionsOf(sysAdmin, authMethod);
    }

    /**
     * Deletes user activity log entries older than the configured retention
     * ({@code webservice.userlog.retentiondays}, default one year), in compliance with
     * General Data Protection Regulations (GDPR).
     *
     * @throws SQLException            if a database error occurs
     * @throws AuthenticationException if the caller is not authorised
     * @throws JEVisException          if a JEVis-level error occurs
     */
    public void gdprCleanUp() throws SQLException, AuthenticationException, JEVisException {
        logger.info("Starting user log cleanup for Data Protection");
        try {
            UserLogService.cleanup(getConnection(), Config.getUserLogRetentionDays(), System.currentTimeMillis());
        } catch (SQLException | JEVisException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new JEVisException("User log cleanup failed", 5439, ex);
        }
    }

    /**
     * Returns all class relationships from the class definition cache.
     *
     * @return a list of all {@link JsonClassRelationship} objects
     */
    public List<JsonClassRelationship> getClassRelationships() {
        List<JsonJEVisClass> list = new ArrayList<>(Config.getClassCache().values());
        List<JsonClassRelationship> tempjcr = new ArrayList<>();
        for (JsonJEVisClass jjc : list) {
            if (jjc.getRelationships() != null) tempjcr.addAll(jjc.getRelationships());
        }
        return tempjcr;
    }

    /**
     * Returns the class relationships defined for the given class name.
     *
     * @param className the name of the JEVis class
     * @return a list of {@link JsonClassRelationship} for that class; empty if none
     */
    public List<JsonClassRelationship> getClassRelationships(String className) {
        List<JsonJEVisClass> list = new ArrayList<>(Config.getClassCache().values());
        List<JsonClassRelationship> tempjcr = new ArrayList<>();
        for (JsonJEVisClass jjc : list) {
            if ((jjc.getRelationships() != null) && (jjc.getName().equals(className)))
                tempjcr.addAll(jjc.getRelationships());
        }
        return tempjcr;
    }

    /**
     * Returns the attribute type definitions for the given class.
     *
     * @param jevisClass the class whose types are requested
     * @return a list of {@link JsonType} or {@code null} if the class is not found
     */
    public List<JsonType> getTypes(JsonJEVisClass jevisClass) {
        List<JsonJEVisClass> list = new ArrayList<>(Config.getClassCache().values());
        if (list.contains(jevisClass)) {
            return list.get(list.indexOf(jevisClass)).getTypes();
        } else return null;
    }

    /**
     * Retrieves the latest file sample for the given object and attribute.
     *
     * @param ds        this data source
     * @param id        the object ID
     * @param attribute the attribute name
     * @return the {@link JEVisFile} or {@code null} if no file sample exists
     * @throws JEVisException if the database query fails
     * @throws IOException    if the file cannot be read from disk
     */
    public JEVisFile getFile(SQLDataSource ds, long id, String attribute) throws JEVisException, IOException {
        DateTime ts = null;
        JEVisFile jFile = new JEVisFileImp();
        List<JsonSample> samples = ds.getSamples(id, attribute, ts, ts, 1);
        if (!samples.isEmpty()) {
            JsonSample sample = samples.get(0);

            DateTime dbTS = JsonFactory.sampleDTF.parseDateTime(samples.get(0).getTs());

            //Pattern  /path/to/filedir/yyyyMMdd/ID_HHmmss_filename
            String fileName = createFilePattern(id, attribute, sample.getValue(), dbTS);
            File file = new File(fileName);
            if (file.exists() && file.canRead()) {
                jFile.setFilename(file.getName());
                InputStream is = new FileInputStream(file.getName());
                jFile.setBytes(IOUtils.toByteArray(is));

                return jFile;
            }
        }
        return null;
    }

    private String createFilePattern(long id, String attribute, String fileName, DateTime dateTime) {
        return Config.getFileDir().getAbsolutePath()
                + File.separator + id
                + File.separator + attribute
                + File.separator + DateTimeFormat.forPattern("yyyyMMddHHmmss").withZoneUTC().print(dateTime)
                + "_" + fileName;
    }

    /**
     * Returns all JEVis class definitions from the class definition cache.
     *
     * @return a new list containing all cached {@link JsonJEVisClass} instances
     */
    public List<JsonJEVisClass> getJEVisClasses() {
        return new ArrayList<>(Config.getClassCache().values());
    }

    /**
     * Returns the user rights manager for the currently authenticated user.
     *
     * @return the {@link UserRightManagerForWS} for this request
     */
    public UserRightManagerForWS getUserManager() {
        return this.um;
    }

    /**
     * Pre-loads a specific category of data into the request-scoped cache.
     * Subsequent calls to the corresponding getter will be served from the
     * cache instead of issuing new database queries.
     *
     * @param preload the category to load ({@code ALL_REL}, {@code ALL_OBJECT},
     *                or {@code ALL_CLASSES})
     */
    public void preload(PRELOAD preload) {
        logger.debug("prelaod {}", preload.toString());
        try {
            switch (preload) {
                case ALL_REL:
                    this.allRelationships = new TrackedList<>(getRelationshipTable().getAll());
                    break;
                case ALL_CLASSES:
                    Config.getClassCache();
//                    allTypes = getTypeTable().//todo
                    break;
                case ALL_OBJECT:
                    this.allObjects = new TrackedList<>(getObjectTable().getAllObjects());
                    this.allObjectsLoaded = true;
                    break;
            }
        } catch (Exception sx) {
            logger.error("Error while reloading", sx);
        }
    }

    /**
     * Returns the relationship table accessor.
     *
     * @return the {@link RelationshipTable}
     */
    public RelationshipTable getRelationshipTable() {
        return this.rTable;
    }

    /**
     * Returns the object table accessor, creating it lazily if needed.
     *
     * @return the {@link ObjectTable}
     */
    public ObjectTable getObjectTable() {
        if (oTable == null) {
            this.oTable = new ObjectTable(this);
        }
        return this.oTable;
    }

    /**
     * Returns the login table accessor.
     *
     * @return the {@link LoginTable}
     */
    public LoginTable getLoginTable() {
        return this.lTable;
    }

    /**
     * Returns the sample table accessor.
     *
     * @return the {@link SampleTable}
     */
    public SampleTable getSampleTable() {
        return this.sTable;
    }

    /**
     * Returns the attribute table accessor.
     *
     * @return the {@link AttributeTable}
     */
    public AttributeTable getAttributeTable() {
        return this.aTable;
    }

    /**
     * Filters a list of objects by JEVis class, optionally including subclasses.
     *
     * @param objects the full object list to filter
     * @param jClass  the class name to filter by
     * @param inherit if {@code true}, objects of subclasses are also included
     * @return a new list containing only the matching objects
     */
    public List<JsonObject> filterObjectByClass(List<JsonObject> objects, String jClass, boolean inherit) {
        List<JsonObject> filtered = new ArrayList<>();
        List<String> classList = new ArrayList<>();
        classList.add(jClass);

        if (inherit) {
            JEVisClassHelper.findHeir(jClass, classList);
        }

        for (JsonObject obj : objects) {
            if (classList.contains(obj.getJevisClass())) {
                filtered.add(obj);
            }
        }

        return filtered;
    }

    /**
     * Sets the currently authenticated user for this data source.
     *
     * @param user the authenticated user
     */
    public void setUser(JEVisUserSQL user) {
        this.user = user;
    }

    /**
     * Background jobs of the web service (scheduled exports, tender point 16): a data source with the rights of the
     * given user, without a login. The caller has checked that the job may run as this user.
     *
     * @return the data source, the caller closes it
     * @throws AuthenticationException if the user does not exist or is disabled
     */
    public static SQLDataSource runAs(long userId) throws AuthenticationException, JEVisException {
        SQLDataSource ds = new SQLDataSource(name -> null, false);
        try {
            JEVisUserSQL found = CachedAccessControl.getInstance(ds, true).getUserById(userId);
            if (found == null || !found.isEnabled()) throw new AuthenticationException("User " + userId + " is unknown or disabled");
            ds.user = found;
            ds.authMethod = AuthMethod.BACKGROUND;
            ds.um = new UserRightManagerForWS(ds, true);
            return ds;
        } catch (AuthenticationException e) {
            ds.disconnect();
            throw e;
        } catch (Exception e) {
            ds.disconnect();
            throw new JEVisException("Could not run as user " + userId, 5440, e);
        }
    }

    private void jevisLogin(RequestHeaders headers) throws AuthenticationException {

        String session = headers.first("session");
        String auth = headers.first("authorization");

        if (session != null) {
            logger.debug("Login with Session: {}  ", session);
            try {
                CachedAccessControl cac = CachedAccessControl.getInstance(this, true);
                Session cachSession = cac.getSessions().getIfPresent(session);

                if (cachSession != null) {
                    logger.debug("Session found for user: {}", cachSession.getDisplayName());
                    this.user = cachSession.getJevisUser();
                    this.authMethod = AuthMethod.SESSION;
                    return;
                } else {
                    throw new AuthenticationException("Invalid Session.");
                }
            } catch (Exception ex) {
                logger.error(ex, ex);
                throw new AuthenticationException("Session is not correct.");
            }
        }


        if (auth == null || auth.trim().isEmpty()) {
            throw new AuthenticationException("Authorization header is missing");
        }
        auth = auth.trim();

        if (auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = auth.substring(7).trim();
            this.user = AuthService.authenticateBearer(this, token);
            this.authMethod = token.startsWith(AuthService.PREFIX_API_KEY) ? AuthMethod.API_KEY : AuthMethod.ACCESS_TOKEN;
            return;
        }

        /* legacy Basic auth, old clients also sent the base64 value without the "Basic " prefix */
        if (auth.regionMatches(true, 0, "Basic ", 0, 6)) {
            auth = auth.substring(6).trim();
        }
        String decodeS;
        try {
            decodeS = new String(Base64.getDecoder().decode(auth), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw new AuthenticationException("The authorization header has not the correct format");
        }
        /* limit 2: the password itself may contain ':' */
        String[] dauth = decodeS.split(":", 2);
        if (dauth.length != 2) {
            throw new AuthenticationException("The authorization header has not the correct format");
        }
        logger.debug("Basic login for user: {}", dauth[0]);
        this.user = AuthService.authenticateBasic(this, dauth[0], dauth[1]);
        this.authMethod = AuthMethod.BASIC;
    }

    /**
     * @return how the current request was authenticated, or {@code null} for requests without login
     */
    public AuthMethod getAuthMethod() {
        return authMethod;
    }

    /**
     * The credential type used to authenticate a request.
     */
    public enum AuthMethod {
        /**
         * Entra SSO session header
         */
        SESSION,
        /**
         * access token from /auth/login
         */
        ACCESS_TOKEN,
        /**
         * API key of a service account
         */
        API_KEY,
        /**
         * deprecated HTTP Basic auth
         */
        BASIC,
        /**
         * background job of the web service with the rights of a user ({@link #runAs(long)})
         */
        BACKGROUND
    }

    /**
     * Builds a new in-memory {@link JEVisRelationship}. This operation is not
     * yet supported and always throws {@link UnsupportedOperationException}.
     *
     * @param fromObject the source object ID
     * @param toObject   the target object ID
     * @param type       the relationship type constant
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    public JEVisRelationship buildRelationship(Long fromObject, Long toObject, int type) {
        throw new UnsupportedOperationException("Not supported yet."); //To change body of generated methods, choose Tools | Templates.
    }

    /**
     * Returns all root objects accessible to the current user.
     *
     * @return a list of root {@link JsonObject} instances
     */
    public List<JsonObject> getRootObjects() {
        return getUserManager().getRoots();
    }

    /**
     * Returns all objects whose JEVis class matches the given name, optionally
     * including objects of subclasses.
     *
     * <p>Uses a {@link HashSet} for O(1) class-name lookup, avoiding the O(n²)
     * cost of calling {@code List.contains()} inside a stream.
     *
     * @param jevisClass the class name to filter by
     * @param addheirs   if {@code true}, subclasses are included
     * @return a filtered list of matching objects
     * @throws JEVisException if the object list cannot be loaded
     */
    public List<JsonObject> getObjects(String jevisClass, boolean addheirs) throws JEVisException {
        List<String> allHeir = new ArrayList<>();
        allHeir.add(jevisClass);
        if (addheirs) {
            JEVisClassHelper.findHeir(jevisClass, allHeir);
        }
        Set<String> allHeirSet = new HashSet<>(allHeir);
        return getObjects().stream()
                .filter(ob -> allHeirSet.contains(ob.getJevisClass()))
                .collect(Collectors.toList());
    }

    /**
     * Returns a single object by ID, optionally populating its direct children.
     * The result is added to the request-scoped object cache.
     *
     * @param id       the object ID to look up
     * @param children if {@code true}, the object's child list is populated
     * @return the matching {@link JsonObject}, or {@code null} if not found
     * @throws JEVisException if a database error occurs
     */
    public JsonObject getObject(Long id, boolean children) throws JEVisException {
        logger.debug("getObject: {}", id);
        if (!this.allObjects.isEmpty()) {
            JsonObject cached = objectsByID().get(id);
            if (cached != null) {
                logger.debug("getObject- cache");
                return cached;
            }
        }
        logger.debug("getObject- NON cache");
        JsonObject ob = this.oTable.getObject(id);
        if (ob != null) {
            cacheObject(ob);

            if (children) {
                ob.setObjects(new ArrayList<>());
                getRelationshipTable().getAllForObject(ob.getId(), JEVisConstants.ObjectRelationship.PARENT).forEach(rel -> {
                    if (rel.getTo() == ob.getId() && rel.getType() == JEVisConstants.ObjectRelationship.PARENT) {
                        try {
                            JsonObject child = getObject(rel.getFrom(), false);
                            if (getUserManager().canRead(child)) {
                                ob.getObjects().add(child);
                            }

                        } catch (Exception ex) {
                            logger.error("Could not add {} to object {}", rel.getFrom(), ob.toString());
                        }
                    }
                });

            }
        }


        return ob;

    }

    /**
     * Returns a single object by ID without populating its children.
     * The result is added to the request-scoped object cache.
     *
     * @param id the object ID to look up
     * @return the matching {@link JsonObject}, or {@code null} if not found
     * @throws JEVisException if a database error occurs
     */
    public JsonObject getObject(Long id) throws JEVisException {
        logger.debug("getObject: {}", id);
        if (!this.allObjects.isEmpty()) {
            JsonObject cached = objectsByID().get(id);
            if (cached != null) {
                logger.debug("getObject- cache");
                return cached;
            }
        }
        logger.debug("getObject- NON cache");
        JsonObject ob = this.getObjectTable().getObject(id);
        if (ob != null) {
            cacheObject(ob);
        }
        return ob;

    }

    /**
     * Attaches relationships to their corresponding objects, setting parent
     * IDs for PARENT-type relationships.
     *
     * @param objs the objects to annotate
     * @param rels the full relationship list to consult
     */
    public void addRelationshipsToObjects(List<JsonObject> objs, List<JsonRelationship> rels) {
        for (JsonObject ob : objs) {
            for (JsonRelationship rel : rels) {
                try {
                    if (rel.getFrom() == ob.getId() || rel.getTo() == ob.getId()) {
                        if (ob.getRelationships() == null) {
                            ob.setRelationships(new ArrayList<JsonRelationship>());
                        }
                        ob.getRelationships().add(rel);
                        if (rel.getType() == JEVisConstants.ObjectRelationship.PARENT && rel.getFrom() == ob.getId()) {
                            //child -> parent
                            ob.setParent(rel.getTo());
                        }

                    }
                } catch (Exception ex) {
                    logger.error("Error with relationship: {}", rel);
                }
            }
        }
    }

    /**
     * Updates an object's name, public flag, and i18n metadata in the database.
     *
     * @param id       the object ID to update
     * @param newname  the new display name
     * @param ispublic whether the object should be publicly visible
     * @param i18n     i18n JSON string, may be {@code null}
     * @return the updated {@link JsonObject}
     * @throws JEVisException if the update fails
     */
    public JsonObject updateObject(long id, String newname, boolean ispublic, String i18n) throws JEVisException {
        logger.debug("updateObject");
        return getObjectTable().updateObject(id, newname, ispublic, i18n);
    }

    /**
     * Returns all non-deleted objects, using the request-scoped cache.
     * On the first call the full object list is loaded from the database.
     *
     * @return the (possibly cached) list of all objects
     * @throws JEVisException if the database query fails
     */
    public List<JsonObject> getObjects() throws JEVisException {
        logger.debug("getObjects");
        if (this.allObjectsLoaded) {
            logger.debug("Cache");
            return this.allObjects;
        }

        this.allObjects = new TrackedList<>(this.oTable.getAllObjects());
        this.allObjectsLoaded = true;
        logger.debug("NONE-Cache");
        return this.allObjects;
    }

    /**
     * Returns all deleted objects, using the request-scoped cache.
     *
     * @return the (possibly cached) list of deleted objects
     * @throws JEVisException if the database query fails
     */
    public List<JsonObject> getDeletedObjects() throws JEVisException {
        logger.debug("getDeletedObjects");
        if (!this.allDeletedObjects.isEmpty()) {
            logger.debug("Cache");
            return this.allDeletedObjects;
        }

        this.allDeletedObjects = this.oTable.getAllDeletedObjects();
        logger.debug("NONE-Cache");
        return this.allDeletedObjects;
    }

    /**
     * Persists a list of relationships to the database, skipping any that fail.
     *
     * @param rels the relationships to create
     * @return the successfully created relationships
     */
    public List<JsonRelationship> setRelationships(List<JsonRelationship> rels) {
        List<JsonRelationship> newRels = new ArrayList<>();
        for (JsonRelationship rel : rels) {
            try {
                newRels.add(setRelationships(rel));
            } catch (Exception ex) {
                logger.error("could not add relationship {} to nothing", rel.toString());
            }
        }
        return newRels;
    }

    /**
     * Persists a single relationship to the database.
     *
     * @param rel the relationship to create
     * @return the persisted {@link JsonRelationship}
     * @throws JEVisException if the insert fails
     */
    public JsonRelationship setRelationships(JsonRelationship rel) throws JEVisException {
        if (rel.getType() == JEVisConstants.ObjectRelationship.PARENT || rel.getType() == JEVisConstants.ObjectRelationship.DELETED_PARENT) {
            checkNewParent(rel.getFrom(), rel.getTo());
        }
        return getRelationshipTable().insert(rel.getFrom(), rel.getTo(), rel.getType());
    }

    /**
     * Refuses a parent that would make the tree a loop: the object itself or an object below it. A loop cuts the
     * subtree off the tree and makes the Control Center overflow its stack when it walks up from those objects.
     *
     * @param child  the object that gets the new parent
     * @param parent the new parent
     * @throws JEVisException with code 409 if the parent is the object itself or lies below it
     */
    public void checkNewParent(long child, long parent) throws JEVisException {
        if (child == parent) {
            throw new JEVisException("An object can not be its own parent", 409);
        }
        if (isAtOrBelow(parent, child)) {
            throw new JEVisException("An object can not be moved into its own subtree", 409);
        }
    }

    /**
     * Whether the object is the given ancestor or lies below it, following the parent relationships in the table (not
     * the request cache). Stops at an existing loop instead of running forever.
     *
     * @param id       the object to start from
     * @param ancestor the possible ancestor
     * @return true if {@code id} is {@code ancestor} or one of its descendants
     */
    public boolean isAtOrBelow(long id, long ancestor) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            if (current == ancestor) return true;
            Long next = null;
            for (JsonRelationship rel : getRelationshipTable().getAllForObject(current, JEVisConstants.ObjectRelationship.PARENT)) {
                if (rel.getFrom() == current) next = rel.getTo();
            }
            current = next;
        }
        return false;
    }

    /**
     * Adds a relationship the caller has just stored to the request cache, if the cache is loaded, so that later
     * rights checks of the same request see it (a cache that is not loaded reads the database anyway).
     *
     * @param rel the stored relationship; null is ignored
     */
    public void cacheRelationship(JsonRelationship rel) {
        if (rel == null || this.allRelationships == null || this.allRelationships.isEmpty()) return;
        for (JsonRelationship cached : this.allRelationships) {
            if (cached.getFrom() == rel.getFrom() && cached.getTo() == rel.getTo() && cached.getType() == rel.getType()) return;
        }
        this.allRelationships.add(rel);
    }

    /**
     * Returns the class definition for the given name from the class cache.
     *
     * @param name the class name
     * @return the {@link JsonJEVisClass}, or {@code null} if not found
     */
    public JsonJEVisClass getJEVisClass(String name) {
        return Config.getClassCache().get(name);
    }

    /**
     * Returns the currently authenticated user. If no user is set, returns
     * a synthetic "Unknown" user with ID {@code -1}.
     *
     * @return the current {@link JEVisUserSQL}; never {@code null}
     */
    public JEVisUserSQL getCurrentUser() {
        if (this.user == null) {
            return new JEVisUserSQL(this, "Unkown", -1L, false, false);
        }
        return this.user;
    }

    /**
     * Retrieves samples for the given object/attribute combination within an
     * optional time range.
     *
     * @param obj       the object ID
     * @param attribute the attribute name
     * @param from      the inclusive start timestamp, or {@code null} for no lower bound
     * @param until     the inclusive end timestamp, or {@code null} for no upper bound
     * @param limit     the maximum number of samples to return
     * @return a list of matching {@link JsonSample} instances
     * @throws JEVisException if the query fails
     */
    public List<JsonSample> getSamples(long obj, String attribute, DateTime from, DateTime until, long limit) throws JEVisException {
        return getSampleTable().getSamples(obj, attribute, from, until, limit);
    }

    /**
     * Inserts or updates samples for the given object/attribute.
     *
     * @param obj           the object ID
     * @param attribute     the attribute name
     * @param primitiveType the JEVis primitive type constant
     * @param samples       the samples to persist
     * @return the number of rows affected
     * @throws JEVisException if the insert fails
     */
    public int setSamples(long obj, String attribute, int primitiveType, List<JsonSample> samples) throws JEVisException {
        List<JsonSample> before = null;
        if (samples != null && !samples.isEmpty() && recordsHistory(obj, attribute)) {
            try {
                long first = Long.MAX_VALUE, last = Long.MIN_VALUE;
                for (JsonSample sample : samples) {
                    Long millis = SampleHistory.millis(sample.getTs());
                    if (millis == null) continue;
                    first = Math.min(first, millis);
                    last = Math.max(last, millis);
                }
                if (first <= last) {
                    before = getSampleTable().getSamples(obj, attribute, new DateTime(first), new DateTime(last), Long.MAX_VALUE);
                }
            } catch (Exception ex) {
                logger.error("Could not read the samples before writing {}:{}, the correction is not recorded", obj, attribute, ex);
                before = null;
            }
        }
        int count = getSampleTable().insertSamples(obj, attribute, primitiveType, samples);
        if (before != null && !before.isEmpty()) {
            writeHistory(SampleHistory.updates(before, samples, historyChange(obj, attribute)));
        }
        return count;
    }

    // ---------------------------------------------------------------- R11 traceable corrections

    /**
     * R11: reason and source of the corrections of this request (docs/CORRECTIONS.md), recorded with every overwritten
     * or deleted sample of a raw data row.
     *
     * @param reason the reason given by the user, null if none
     * @param source one of {@link SampleHistory#SOURCES}; other values count as {@code api}
     */
    public void setCorrection(String reason, String source) {
        this.correctionReason = SampleHistory.reason(reason);
        this.correctionSource = SampleHistory.source(source, SampleHistory.SOURCE_API);
    }

    /**
     * R11: whether the following writes and deletes are left out of the history (undo of a failed request).
     */
    public void setHistorySuppressed(boolean suppressed) {
        this.historySuppressed = suppressed;
    }

    /**
     * R11: whether overwriting or deleting samples of the attribute of the object is recorded, apart from who writes:
     * "Value" of a raw data row that is not the output of a calculation, and the table exists.
     */
    public boolean historyApplies(long object, String attribute) {
        if (!SampleHistory.ATTRIBUTE_VALUE.equals(attribute)) return false;
        try {
            JsonObject obj = getObjectTable().getObject(object);
            if (obj == null || !SampleHistory.isRawClass(obj.getJevisClass(), Config.getClassCache())) return false;
            if (!SampleHistory.isAvailable(getConnection())) return false;
            if (this.calculationOutputs == null) this.calculationOutputs = SampleHistory.calculationOutputs(getConnection());
            return !this.calculationOutputs.contains(object);
        } catch (Exception ex) {
            logger.error("Could not check whether corrections of {} are recorded", object, ex);
            return false;
        }
    }

    /**
     * R11: whether writes of this request to the attribute of the object are recorded ({@link #historyApplies} and a
     * person is logged in, not a service with an API key).
     */
    public boolean recordsHistory(long object, String attribute) {
        return !historySuppressed && SampleHistory.recordsAuth(authMethod) && historyApplies(object, attribute);
    }

    private SampleHistory.Change historyChange(long object, String attribute) {
        JEVisUserSQL current = getCurrentUser();
        return new SampleHistory.Change(object, attribute, System.currentTimeMillis(), current.getUserID(),
                current.getAccountName(), correctionReason, correctionSource);
    }

    private void writeHistory(List<SampleHistory.Entry> entries) {
        if (entries == null || entries.isEmpty()) return;
        try {
            SampleHistory.insert(getConnection(), entries);
        } catch (Exception ex) {
            logger.error("Could not record {} corrections of {}", entries.size(), entries.get(0).object, ex);
        }
    }

    /** the samples a delete of the frame removes (as {@link SampleTable#deleteSamples}: without from all), or null */
    private List<JsonSample> samplesToDelete(long object, String attribute, DateTime from, DateTime until) {
        if (!recordsHistory(object, attribute)) return null;
        try {
            return getSampleTable().getSamples(object, attribute, from, from != null ? until : null, Long.MAX_VALUE);
        } catch (Exception ex) {
            logger.error("Could not read the samples before deleting {}:{}, the correction is not recorded", object, attribute, ex);
            return null;
        }
    }

    /**
     * R11: the recorded corrections of the attribute of the object (sample time stamps in the frame, null = open),
     * newest change first; empty without the table.
     */
    public List<SampleHistory.Entry> getSampleHistory(long object, String attribute, DateTime from, DateTime until) throws JEVisException {
        try {
            if (!SampleHistory.isAvailable(getConnection())) return new ArrayList<>();
            SampleHistory.Filter filter = new SampleHistory.Filter();
            filter.objects = Collections.singletonList(object);
            filter.attribute = attribute;
            filter.from = from != null ? from.getMillis() : null;
            filter.until = until != null ? until.getMillis() : null;
            return SampleHistory.read(getConnection(), filter);
        } catch (SQLException ex) {
            throw new JEVisException("Could not read the corrections", 5440, ex);
        }
    }

    /**
     * Returns the most recent sample for the given object and attribute.
     *
     * @param obj       the object ID
     * @param attribute the attribute name
     * @return the latest {@link JsonSample}, or {@code null} if none exists
     * @throws JEVisException if the query fails
     */
    public JsonSample getLastSample(long obj, String attribute) throws JEVisException {
        return getSampleTable().getLatest(obj, attribute);
    }

    /**
     * Returns the most recent samples for the given object and attribute, newest first.
     *
     * @param obj       the object ID
     * @param attribute the attribute name
     * @param limit     the maximum number of samples to return
     * @return the samples ordered by timestamp descending
     * @throws JEVisException if the query fails
     */
    public List<JsonSample> getLatestSamples(long obj, String attribute, int limit) throws JEVisException {
        return getSampleTable().getLatestSamples(obj, attribute, limit);
    }

    /**
     * Returns the most recent sample of each given attribute of each given object in a few queries.
     *
     * @param objects    the object IDs
     * @param attributes the attribute names
     * @return object ID -> attribute name (as stored) -> latest sample; pairs without samples are missing
     * @throws JEVisException if a query fails
     */
    public Map<Long, Map<String, JsonSample>> getLastSamples(Collection<Long> objects, Collection<String> attributes) throws JEVisException {
        return getSampleTable().getLatest(objects, attributes);
    }

    /**
     * Returns all relationships that involve the given object (either as source
     * or target), using the request-scoped cache when available.
     *
     * <p>Uses a stream {@code filter} to avoid the O(n²) cost of calling
     * {@code List.contains()} inside the former parallel loop.
     *
     * @param object the object ID
     * @return a list of relationships involving that object
     */
    public List<JsonRelationship> getParentRelationships(long object) {

        if (!this.allRelationships.isEmpty()) {
            return cachedRelationships(object);
        }

        return getRelationshipTable().getParentObject(object);

    }

    /**
     * Returns all ownership relationships that involve the given object,
     * using the request-scoped cache when available.
     *
     * @param object the object ID
     * @return a list of ownership-related relationships
     */
    public List<JsonRelationship> getGroupOwnerRelationships(long object) {

        if (!this.allRelationships.isEmpty()) {
            return cachedRelationships(object);
        }

        return getRelationshipTable().getGroupOwnerObject(object);

    }

    /**
     * Returns all relationships of a specific type that involve the given object,
     * using the request-scoped cache when available.
     *
     * @param object the object ID
     * @param type   the relationship type constant (see {@link JEVisConstants.ObjectRelationship})
     * @return a filtered list of relationships
     */
    public List<JsonRelationship> getRelationships(long object, int type) {
        if (!this.allRelationships.isEmpty()) {
            Map<Long, List<JsonRelationship>> index = relationshipIndex();
            Collection<JsonRelationship> candidates = index != null
                    ? index.getOrDefault(object, Collections.emptyList()) : this.allRelationships;
            List<JsonRelationship> list = new ArrayList<>();
            for (JsonRelationship rel : candidates) {
                if ((rel.getTo() == object || rel.getFrom() == object) && rel.getType() == type) list.add(rel);
            }
            return list;
        }
        return getRelationshipTable().getAllForObject(object, type);
    }

    /**
     * Returns all relationships that involve the given object (either source or
     * target), using the request-scoped cache when available.
     *
     * @param object the object ID
     * @return a list of all relationships for that object
     */
    public List<JsonRelationship> getRelationships(long object) {
        if (!this.allRelationships.isEmpty()) {
            return cachedRelationships(object);
        }
        return getRelationshipTable().getAllForObject(object);
    }

    /**
     * Returns all relationships of a specific type, filtering from the full
     * cached relationship list.
     *
     * @param type the relationship type constant
     * @return a list of relationships matching the type
     */
    public List<JsonRelationship> getRelationships(int type) {
        return getRelationships().stream()
                .filter(rel -> rel.getType() == type)
                .collect(Collectors.toList());
    }

    /**
     * @return the cached relationships of one object (either end) in the order of {@link #allRelationships}, as a new list
     */
    private List<JsonRelationship> cachedRelationships(long object) {
        Map<Long, List<JsonRelationship>> index = relationshipIndex();
        if (index != null) {
            return new ArrayList<>(index.getOrDefault(object, Collections.emptyList()));
        }
        List<JsonRelationship> list = new ArrayList<>();
        for (JsonRelationship rel : this.allRelationships) {
            if (rel.getTo() == object || rel.getFrom() == object) list.add(rel);
        }
        return list;
    }

    /**
     * The relationships of {@link #allRelationships} by object ID, or {@code null} if the caller should scan the list.
     * Building the index costs about as much as ten scans, so it is built once the current version of the list was
     * looked up {@value #SCANS_BEFORE_INDEX} times: requests that check many objects use the index, requests that
     * change the relationships between single checks (copy jobs) do not rebuild it after each change. Synchronized
     * because {@link #getAttributes()} checks the rights in a parallel stream.
     */
    private synchronized Map<Long, List<JsonRelationship>> relationshipIndex() {
        ListVersion version = relationshipVersion();
        if (this.relationshipsByObject != null && version.equals(this.relationshipsByObjectVersion)) {
            return this.relationshipsByObject;
        }
        if (!version.equals(this.relationshipScanVersion)) {
            this.relationshipScanVersion = version;
            this.relationshipScans = 0;
        }
        if (++this.relationshipScans <= SCANS_BEFORE_INDEX) {
            return null;
        }
        Map<Long, List<JsonRelationship>> index = new HashMap<>();
        for (JsonRelationship rel : this.allRelationships) {
            index.computeIfAbsent(rel.getFrom(), k -> new ArrayList<>()).add(rel);
            if (rel.getTo() != rel.getFrom()) {
                index.computeIfAbsent(rel.getTo(), k -> new ArrayList<>()).add(rel);
            }
        }
        this.relationshipsByObject = index;
        this.relationshipsByObjectVersion = version;
        return index;
    }

    /**
     * Adds a single object to {@link #allObjects} and keeps an up-to-date ID index current.
     */
    private synchronized void cacheObject(JsonObject ob) {
        boolean indexCurrent = this.objectsByID != null && new ListVersion(this.allObjects).equals(this.objectsByIDVersion);
        this.allObjects.add(ob);
        if (indexCurrent) {
            this.objectsByID.putIfAbsent(ob.getId(), ob);
            this.objectsByIDVersion = new ListVersion(this.allObjects);
        }
    }

    private synchronized Map<Long, JsonObject> objectsByID() {
        ListVersion version = new ListVersion(this.allObjects);
        if (this.objectsByID == null || !version.equals(this.objectsByIDVersion)) {
            Map<Long, JsonObject> index = new HashMap<>();
            for (JsonObject ob : this.allObjects) {
                index.putIfAbsent(ob.getId(), ob);
            }
            this.objectsByID = index;
            this.objectsByIDVersion = version;
        }
        return this.objectsByID;
    }

    /**
     * Identifies the current content of the request-scoped relationship list: it changes when the list is replaced
     * or structurally modified (add, remove), so derived indexes know when to rebuild.
     *
     * @return the version of {@link #getRelationships()}
     */
    ListVersion relationshipVersion() {
        return new ListVersion(this.allRelationships);
    }

    /**
     * Returns all relationships, using the request-scoped cache.
     * On the first call the full relationship list is loaded from the database.
     *
     * @return the (possibly cached) list of all relationships
     */
    public List<JsonRelationship> getRelationships() {
        logger.debug("getRelationships");
        if (!this.allRelationships.isEmpty()) {
            logger.debug("getRelationships - cache");
            return this.allRelationships;
        }

        this.allRelationships = new TrackedList<>(this.rTable.getAll());
        logger.debug("getRelationships - None cache");
        return this.allRelationships;

    }

    /**
     * Closes the underlying JDBC connection.
     *
     * @return {@code true} if the connection was closed successfully
     * @throws JEVisException if a SQL error occurs while closing
     */
    public boolean disconnect() throws JEVisException {
        if (this.dbConn != null) {
            try {
                this.dbConn.close();
                return true;
            } catch (SQLException se) {
                throw new JEVisException("Error while closing DB connection", 6492, se);
            }
        }
        return false;
    }

    /**
     * Deletes all samples for the given object and attribute.
     *
     * @param object    the object ID
     * @param attribute the attribute name
     * @return {@code true} if the deletion succeeded
     */
    public boolean deleteAllSample(long object, String attribute) {
        List<JsonSample> before = samplesToDelete(object, attribute, null, null);
        boolean deleted = getSampleTable().deleteAllSamples(object, attribute);
        if (deleted && before != null) writeHistory(SampleHistory.deletes(before, historyChange(object, attribute)));
        return deleted;
    }

    /**
     * Deletes samples for the given object/attribute within the specified time range.
     *
     * @param object     the object ID
     * @param attribute  the attribute name
     * @param startDate  inclusive start of the deletion window
     * @param endDate    inclusive end of the deletion window
     * @return {@code true} if the deletion succeeded
     */
    public boolean deleteSamplesBetween(long object, String attribute, DateTime startDate, DateTime endDate) {
        List<JsonSample> before = samplesToDelete(object, attribute, startDate, endDate);
        boolean deleted = getSampleTable().deleteSamples(object, attribute, startDate, endDate);
        if (deleted && before != null) writeHistory(SampleHistory.deletes(before, historyChange(object, attribute)));
        return deleted;
    }

    /**
     * Returns all attributes that the current user may read, across all objects.
     * Permission is evaluated using the {@link UserRightManagerForWS}.
     *
     * @return a list of readable {@link JsonAttribute} instances
     */
    public List<JsonAttribute> getAttributes() {
        //TODO userright check
        try {
            List<JsonAttribute> result = Collections.synchronizedList(new ArrayList<>());

            List<JsonObject> allObjects = getObjects();
            List<JsonAttribute> attributes = getAttributeTable().getAllAttributes();
            Set<Long> objectMap = Collections.newSetFromMap(new ConcurrentHashMap<>());

            allObjects.parallelStream().forEach(jsonObject -> {
                try {
                    if (this.um.canRead(jsonObject)) {
                        objectMap.add(jsonObject.getId());
                    }
                } catch (Exception ex) {
                }
            });

            attributes.parallelStream().forEach(attribute -> {
                try {
                    if (objectMap.contains(attribute.getObjectID())) {
                        result.add(attribute);
                    }
                } catch (Exception ex) {
                }
            });

            return result;
        } catch (Exception ex) {
            logger.error("Error while loading AllAttributes", ex);
        }
        return new ArrayList<>();
    }

    /**
     * Returns a single attribute by object ID and attribute name.
     * If no database row exists for the attribute, a virtual default attribute
     * is constructed from the class type definition.
     *
     * @param objectID the object ID
     * @param name     the attribute name
     * @return the {@link JsonAttribute}, or {@code null} if not found
     */
    public JsonAttribute getAttribute(long objectID, String name) {
        try {
            JsonObject ob = getObject(objectID);
            JsonJEVisClass jc = Config.getClassCache().get(ob.getJevisClass());
            JsonAttribute attribute = getAttributeTable().getAttribute(objectID, name);

            if (attribute != null) {
                return attribute;
            } else {
                if (jc != null && jc.getTypes() != null) {
                    for (JsonType type : jc.getTypes()) {
                        boolean exists = false;

                        if (type.getName().equals(name)) {
                            JsonAttribute newAtt = new JsonAttribute();
                            newAtt.setObjectID(objectID);
                            newAtt.setType(type.getName());
                            newAtt.setBegins("");
                            newAtt.setEnds("");
                            newAtt.setDisplaySampleRate(Period.ZERO.toString());
                            newAtt.setInputSampleRate("");
                            newAtt.setSampleCount(0);
                            newAtt.setPrimitiveType(type.getPrimitiveType());

                            JsonUnit unit = JsonFactory.buildUnit(new JEVisUnitImp(AbstractUnit.ONE));

                            newAtt.setDisplayUnit(unit);
                            newAtt.setInputUnit(unit);
                            return newAtt;
                        }

                    }
                }
            }

            // because jevis will not create default attributes or manage the update of types
            // we check that all and only all types are there

            logger.warn("Empty Type list for class: {}", (jc != null ? jc.getName() : "null (class not in cache)"));
            return null;
        } catch (Exception ex) {
            logger.error("Error in getAttribute objectID={} name={}", objectID, name, ex);
            return null;
        }
    }

    /**
     * Returns all attributes for the given object. Attributes that exist in the
     * class definition but not yet in the database are returned as virtual
     * defaults with zero sample count.
     *
     * @param objectID the object ID
     * @return a list of {@link JsonAttribute} instances; empty if none found
     */
    public List<JsonAttribute> getAttributes(long objectID) {
        try {
            JsonObject ob = getObject(objectID);
            JsonJEVisClass jc = Config.getClassCache().get(ob.getJevisClass());
            List<JsonAttribute> atts = getAttributeTable().getAttributes(objectID);
            List<JsonAttribute> result = new ArrayList<>();

            // because jevis will not create default attributes or manage the update of types
            // we check that all and only all types are there
            if (jc != null && jc.getTypes() != null) {
                for (JsonType type : jc.getTypes()) {
                    boolean exists = false;
                    for (JsonAttribute att : atts) {
                        if (type.getName().equals(att.getType())) {
                            exists = true;
                            result.add(att);
                        }
                    }
                    if (!exists) {
                        //new Default Attribute
                        JsonAttribute newAtt = new JsonAttribute();
                        newAtt.setObjectID(objectID);
                        newAtt.setType(type.getName());
                        newAtt.setBegins("");
                        newAtt.setEnds("");
                        newAtt.setDisplaySampleRate(Period.ZERO.toString());
                        newAtt.setInputSampleRate("");
                        newAtt.setSampleCount(0);
                        newAtt.setPrimitiveType(type.getPrimitiveType());

                        try {
                            JsonUnit unit = JsonFactory.buildUnit(new JEVisUnitImp(AbstractUnit.ONE));
                            newAtt.setDisplayUnit(unit);
                            newAtt.setInputUnit(unit);
                        } catch (Exception ex) {
                            ex.printStackTrace();
                        }


                        result.add(newAtt);
                    }
                }

                return result;

            }
            logger.warn("Empty Type list for class: {}", (jc != null ? jc.getName() : "null (class not in cache)"));
            return new ArrayList<>();
        } catch (Exception ex) {
            logger.info("================= Error in attribute: " + objectID);
            ex.printStackTrace();
            return new ArrayList<>();
        }
    }

    /**
     * Persists updated attribute metadata (units, sample rates) to the database.
     *
     * @param objectID the owning object ID
     * @param att      the attribute to update
     * @return {@code true} always (the method delegates to the table layer)
     * @throws JEVisException if the update fails
     */
    public boolean setAttribute(long objectID, JsonAttribute att) throws JEVisException {
        getAttributeTable().updateAttribute(objectID, att);
        return true;
    }

    /**
     * Creates a new object in the database under the specified parent, copying
     * ownership relationships from the parent.
     *
     * @param newObjecrequest the template object (name, class, public flag)
     * @param parent          the ID of the parent object
     * @param i18n            i18n JSON string, may be {@code null}
     * @return the newly created {@link JsonObject}
     * @throws JEVisException if the insert or relationship copy fails
     */
    public JsonObject buildObject(JsonObject newObjecrequest, long parent, String i18n) throws JEVisException {
        return getObjectTable().insertObject(newObjecrequest.getName(), newObjecrequest.getJevisClass(), parent, newObjecrequest.getisPublic(), i18n);
    }

    /**
     * Copies all OWNER-type relationships from one object to another.
     * Used when moving objects to preserve user rights.
     *
     * @param sourceObj the source object whose rights are copied
     * @param targetObj the target object that receives the rights
     * @throws JEVisException if a relationship insert fails
     */
    public void copyOwnerPermissions(long sourceObj, long targetObj) throws JEVisException {
        List<JsonRelationship> relationships = getRelationships(sourceObj);
        for (JsonRelationship rel : relationships) {
            if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER) {
                JsonRelationship newRelationship = new JsonRelationship();
                newRelationship.setType(rel.getType());
                newRelationship.setFrom(targetObj);
                newRelationship.setTo(rel.getTo());
                logger.debug("Add ower rel: " + newRelationship);
                setRelationships(newRelationship);
            }
        }
    }

    /**
     * Moves an object (with its subtree) to a new parent: the parent relationship of the object is replaced and the
     * object and its subtree take over the owners of the new parent, as a newly created object would (user decision
     * 2026-12-02). Memberships and links stay as they are. The caller checks the rights; a new parent inside the moved
     * subtree is refused with 409.
     *
     * @param original    the ID of the object to move
     * @param newParentID the ID of the new parent object
     * @throws JEVisException if the move operation fails
     */
    public void moveObject(long original, long newParentID) throws JEVisException {
        checkNewParent(original, newParentID);
        if (getObject(newParentID) == null) {
            throw new JEVisException("New parent not found", 404);
        }
        /* read from the table, not from the request cache, and update the cache afterwards */
        for (JsonRelationship rel : getRelationshipTable().getAllForObject(original, JEVisConstants.ObjectRelationship.PARENT)) {
            if (rel.getFrom() == original) {
                getRelationshipTable().delete(rel);
                this.allRelationships.removeIf(cached -> cached.getFrom() == rel.getFrom() && cached.getTo() == rel.getTo()
                        && cached.getType() == rel.getType());
            }
        }
        JsonRelationship parent = getRelationshipTable().insert(original, newParentID, JEVisConstants.ObjectRelationship.PARENT);
        if (!this.allRelationships.isEmpty() && parent != null) {
            this.allRelationships.add(parent);
        }
        for (JsonObject cached : this.allObjects) {
            if (cached.getId() == original) cached.setParent(newParentID);
        }
        takeOverOwners(original, newParentID);
    }

    /**
     * Replaces the owner relationships of an object and of all objects below it (also those in the recycle bin) by the
     * owners of the given parent.
     */
    private void takeOverOwners(long top, long newParentID) throws JEVisException {
        List<Long> owners = new ArrayList<>();
        for (JsonRelationship rel : getRelationshipTable().getAllForObject(newParentID, JEVisConstants.ObjectRelationship.OWNER)) {
            if (rel.getFrom() == newParentID) owners.add(rel.getTo());
        }
        Deque<Long> todo = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        todo.push(top);
        while (!todo.isEmpty()) {
            long id = todo.pop();
            if (!seen.add(id)) continue;
            for (JsonRelationship rel : getRelationshipTable().getAllForObject(id)) {
                boolean child = rel.getTo() == id && rel.getFrom() != id
                        && (rel.getType() == JEVisConstants.ObjectRelationship.PARENT
                        || rel.getType() == JEVisConstants.ObjectRelationship.DELETED_PARENT);
                if (child) {
                    todo.push(rel.getFrom());
                } else if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER && rel.getFrom() == id
                        && !owners.contains(rel.getTo())) {
                    getRelationshipTable().delete(rel);
                    this.allRelationships.removeIf(cached -> cached.getFrom() == rel.getFrom() && cached.getTo() == rel.getTo()
                            && cached.getType() == rel.getType());
                }
            }
            for (Long owner : owners) {
                boolean has = false;
                for (JsonRelationship rel : getRelationshipTable().getAllForObject(id, JEVisConstants.ObjectRelationship.OWNER)) {
                    if (rel.getFrom() == id && rel.getTo() == owner) has = true;
                }
                if (!has) {
                    JsonRelationship added = getRelationshipTable().insert(id, owner, JEVisConstants.ObjectRelationship.OWNER);
                    if (!this.allRelationships.isEmpty() && added != null) this.allRelationships.add(added);
                }
            }
        }
    }

    /**
     * Moves the given object and its subtree to the recycle bin, recording the current user as the one who deleted it.
     *
     * @param object the object to delete
     * @return the IDs of the objects moved to the bin
     * @throws JEVisException if the database update fails
     */
    public Set<Long> markAsDeletedObject(JsonObject object) throws JEVisException {
        Long deletedBy = this.user != null ? this.user.getUserID() : null;
        Set<Long> ids = getObjectTable().markObjectAsDeleted(object, deletedBy);
        cancelCommandsOfDeleted(ids);
        return ids;
    }

    /**
     * Tender point 14: PENDING write commands of deleted control points (recycle bin or for good) are cancelled, so
     * no JENotifier writes for a point that no longer exists. Failures only get logged, the deletion stays.
     */
    private void cancelCommandsOfDeleted(Set<Long> ids) {
        if (ids == null || ids.isEmpty() || this.dbConn == null) return;
        try {
            org.jevis.commons.ws.sql.operation.DeviceCommandSqlStore store = new org.jevis.commons.ws.sql.operation.DeviceCommandSqlStore(this.dbConn);
            if (!store.isAvailable()) return;
            int cancelled = store.cancelForPoints(ids, System.currentTimeMillis());
            if (cancelled > 0) logger.info("Cancelled {} pending device commands of deleted control points", cancelled);
        } catch (Exception e) {
            logger.warn("Could not cancel the pending device commands of deleted objects: {}", e.getMessage());
        }
    }

    /**
     * Restores an object from the recycle bin, see {@link ObjectTable#restoreObject(JsonObject, Long, boolean)}.
     *
     * @param object        the deleted object
     * @param targetParent  new parent, or {@code null} for the original place
     * @param requireParent fail if the object would end up without a live parent
     * @return the IDs of the restored objects
     * @throws JEVisException if the object can not be restored
     */
    public Set<Long> restoreObject(JsonObject object, Long targetParent, boolean requireParent) throws JEVisException {
        return getObjectTable().restoreObject(object, targetParent, requireParent);
    }

    /**
     * Permanently removes the given object and its subtree from the database.
     *
     * @param object the object to delete
     * @return the IDs of the deleted objects
     * @throws JEVisException if the deletion fails
     */
    public Set<Long> deleteObject(JsonObject object) throws JEVisException {
        Set<Long> ids = getObjectTable().deleteObjectFromDB(object);
        cancelCommandsOfDeleted(ids);
        return ids;
    }

    /**
     * Deletes a single relationship identified by its from/to/type triple.
     *
     * @param fromObject the source object ID
     * @param toObject   the target object ID
     * @param type       the relationship type constant
     * @return {@code true} if the deletion succeeded
     */
    public boolean deleteRelationship(Long fromObject, Long toObject, int type) {
        return getRelationshipTable().delete(fromObject, toObject, type);
    }


    /**
     * Releases all resources held by this data source to assist the garbage
     * collector. The instance must not be used after calling this method.
     */
    public void clear() {
        this.um.clear();
        this.um = null;

        this.lTable = null;
        this.oTable = null;
        this.aTable = null;
        this.sTable = null;
        this.rTable = null;

        this.allRelationships.clear();
        this.allRelationships = null;
        this.allObjects.clear();
        this.allObjects = null;
    }

    /**
     * Returns the shared, thread-safe Jackson {@link ObjectMapper}.
     *
     * @return the shared mapper instance
     */
    public ObjectMapper getObjectMapper() {
        return OBJECT_MAPPER;
    }

    /**
     * {@link ArrayList} that exposes its structural modification count, so indexes over the request-scoped lists see
     * changes made through the list returned by {@link #getRelationships()} or {@link #getObjects()}.
     */
    static final class TrackedList<E> extends ArrayList<E> {
        TrackedList() {
            super();
        }

        TrackedList(Collection<? extends E> c) {
            super(c);
        }

        int version() {
            return modCount;
        }
    }

    /**
     * A list instance together with its modification count.
     */
    static final class ListVersion {
        private final Object list;
        private final int version;

        ListVersion(TrackedList<?> list) {
            this.list = list;
            this.version = list.version();
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof ListVersion)) return false;
            ListVersion other = (ListVersion) o;
            return other.list == this.list && other.version == this.version;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(list) * 31 + version;
        }
    }

    /**
     * Event types recorded in the user activity log.
     */
    public enum LOG_EVENT {
        USER_LOGIN, USER_LOGOUT,
        DELETE_OBJECT, MARK_AS_DELETE_OBJECT, DELETE_SAMPLE, DELETE_RELATIONSHIP,
        CREATE_OBJECT, CREATE_SAMPLE, CREATE_RELATIONSHIP,
        UPDATE_OBJECT, UPDATE_ATTRIBUTE,
        /**
         * Tender point 14: a command to write a value to a device (request, cancel, result); always logged, also for
         * Sys Admins and service logins (docs/WRITE-BACK.md section 3)
         */
        DEVICE_WRITE

    }

    /**
     * Categories of data that can be bulk-loaded into the request-scoped cache
     * via {@link #preload(PRELOAD)}.
     */
    public enum PRELOAD {
        /**
         * Pre-load all relationships.
         */
        ALL_REL,
        /**
         * Pre-load all class definitions.
         */
        ALL_CLASSES,
        /** Pre-load all objects. */
        ALL_OBJECT
    }
}
