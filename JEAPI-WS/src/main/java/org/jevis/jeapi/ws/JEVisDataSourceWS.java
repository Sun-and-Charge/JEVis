/**
 * Copyright (C) 2016 Envidatec GmbH <info@envidatec.com>
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEAPI-WS.
 * <p>
 * JEAPI-WS is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEAPI-WS is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEAPI-WS. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEAPI-WS is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeapi.ws;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.module.afterburner.AfterburnerModule;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.config.CommonOptions;
import org.jevis.commons.utils.Benchmark;
import org.jevis.commons.utils.Optimization;
import org.jevis.commons.utils.PrettyError;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.Session;
import org.joda.time.DateTime;
import org.joda.time.Duration;

import javax.net.ssl.SSLHandshakeException;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.ProtocolException;
import java.net.URL;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * HTTP/REST implementation of {@link JEVisDataSource} that communicates with a JEWebService
 * backend over {@link HTTPConnection}.
 *
 * <h2>Caching model</h2>
 * <p>This class maintains several in-memory caches that are populated lazily on first access
 * and invalidated explicitly via {@link #clearCache()} or {@link #reloadObjects()}:
 * <ul>
 *   <li>{@link #objectCache} — all {@link JEVisObject} instances, keyed by ID</li>
 *   <li>{@link #objectRelMapCache} — per-object {@link JEVisRelationship} lists</li>
 *   <li>{@link #attributeCache} — per-object {@link JEVisAttribute} lists</li>
 *   <li>{@link #classCache} — all {@link JEVisClass} definitions, keyed by name</li>
 * </ul>
 * <p>The volatile boolean flags ({@code objectLoaded}, {@code orLoaded}, etc.) guard each
 * cache section to prevent redundant server round-trips in a multi-threaded JavaFX
 * environment.
 *
 * <h2>Preloading</h2>
 * <p>{@link #preload()} bulk-fetches classes, objects, relationships, and attributes in a
 * single call sequence so that subsequent accesses are served entirely from cache.
 *
 * @author fs
 */
public class JEVisDataSourceWS implements JEVisDataSource {
    private static final Logger logger = LogManager.getLogger(JEVisDataSourceWS.class);
    private final int port = 8080;
    final private JEVisInfo info = new JEVisInfo() {

        @Override
        public String getVersion() {
            return "3.0.1";
        }

        @Override
        public String getName() {
            return "JEAPI-WS";
        }
    };
    private final ObjectMapper objectMapper = new ObjectMapper();
    //    private List<JEVisRelationship> objectRelCache = Collections.synchronizedList(new ArrayList<JEVisRelationship>());
    private final ConcurrentHashMap<String, JEVisClass> classCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, JEVisObject> objectCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, List<JEVisRelationship>> objectRelMapCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Object> objectNullCache = new ConcurrentHashMap<>();


    /**
     * Amount of Samples in one request
     **/
    private final int SAMPLE_REQUEST_SIZE = 10000;
    private final ConcurrentHashMap<Long, List<JEVisAttribute>> attributeCache = new ConcurrentHashMap<>();
    private String host = "http://localhost";
    /**
     * Path of the token login endpoints below {@link REQUEST#API_PATH_V1}.
     */
    private static final String AUTH_PATH = "auth/";
    private HTTPConnection con;
    private volatile JsonLoginResult lastLoginResult;
    private volatile boolean keepRefreshTokenOnDisconnect = false;
    /*
     * Connection to check if the connection is alive
     */
    private HttpURLConnection isAliveConnection = null;
    //    private Gson gson = new Gson();
    private JEVisUser user;
    private List<JEVisOption> config = new ArrayList<>();
    private volatile boolean allAttributesPreloaded = false;
    private volatile boolean classLoaded = false;
    private volatile boolean objectLoaded = false;
    private volatile boolean deletedObjectLoaded = false;
    private volatile boolean orLoaded = false;
    private HTTPConnection.Trust sslTrustMode = HTTPConnection.Trust.SYSTEM;
    /**
     * fallback because some old client will call preload but we now a days do per default
     **/
    private volatile boolean hasPreloaded = false;

    /**
     * Creates a data source pre-configured to connect to the given host URL.
     *
     * @param host the base URL of the JEWebService (e.g. {@code "http://myserver:8080"})
     */
    public JEVisDataSourceWS(String host) {
        this.host = host;
        configureObjectMapper();
    }

    /**
     * Creates a data source without a pre-configured host.
     * The host must be supplied via {@link #setConfiguration(List)} before connecting.
     */
    public JEVisDataSourceWS() {
        configureObjectMapper();
    }

    /**
     * @return the base URL of the JEWebService this data source connects to
     */
    public String getHost() {
        return host;
    }

    private void configureObjectMapper() {
        objectMapper.registerModule(new AfterburnerModule());
        objectMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        objectMapper.configure(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT, true);
        objectMapper.enable(SerializationFeature.INDENT_OUTPUT);
    }

    @Override
    public void init(List<JEVisOption> config) throws IllegalArgumentException {
        logger.info("Start JEVisDataSourceWS Version: " + this.info.getVersion());

    }

    @Override
    public List<JEVisOption> getConfiguration() {
        return this.config;
    }

    @Override
    public void setConfiguration(List<JEVisOption> config) {
        this.config = config;
        for (JEVisOption opt : config) {
            if (opt.getKey().equals(CommonOptions.DataSource.DataSource.getKey())) {
                try {
                    this.host = opt.getOption(CommonOptions.DataSource.HOST.getKey()).getValue();
                } catch (Exception ex) {
                    logger.error("Error while parsing option: {}", ex.getMessage(), ex);
                }
            }
            if (opt.getKey().equals(CommonOptions.DataSource.SSLTRUST.getKey())) {
                String sslModeOpt = opt.getValue();
                if (sslModeOpt != null && !sslModeOpt.isEmpty()) {
                    this.sslTrustMode = HTTPConnection.Trust.valueOf(sslModeOpt.toUpperCase());
                } else {
                    logger.error("No SSL-Trust-Mode set, using default: {}", sslTrustMode.toString());
                }
            }

        }

        /** create dummy connection for request which need not user name password **/
        this.con = new HTTPConnection(this.host, "", "", sslTrustMode);
    }

    @Override
    public JEVisClass buildClass(String name) {
        JsonJEVisClass json = new JsonJEVisClass();
        json.setName(name);

        return new JEVisClassWS(this, json, true);
    }

    @Override
    public JEVisObject buildLink(String name, JEVisObject parent, JEVisObject linkedObject) {
        throw new UnsupportedOperationException("Not supported yet."); //To change body of generated methods, choose Tools | Templates.
    }

    /**
     * Creates a class relationship and saves it with the start class (OpenJEVis #2079). Use
     * {@link JEVisClass#buildRelationship(JEVisClass, int, int)} to change a class in memory only.
     *
     * @param fromClass start class
     * @param toClass   end class
     * @param type      relationship type, see {@link JEVisConstants.ClassRelationship}
     * @return the relationship
     * @throws JEVisException if a class does not exist or the class could not be saved
     */
    @Override
    public JEVisClassRelationship buildClassRelationship(String fromClass, String toClass, int type) throws JEVisException {
        JEVisClass start = getJEVisClass(fromClass);
        JEVisClass end = getJEVisClass(toClass);
        if (start == null || end == null) {
            throw new JEVisException("Unknown class '" + (start == null ? fromClass : toClass) + "'", 404);
        }
        JEVisClassRelationship rel = start.buildRelationship(end, type, JEVisConstants.Direction.FORWARD);
        start.commit();
        return rel;
    }

    @Override
    public JEVisRelationship buildRelationship(Long fromObject, Long toObject, int type) {
        try {
            JsonRelationship newJsonRel = new JsonRelationship();
            newJsonRel.setFrom(fromObject);
            newJsonRel.setTo(toObject);
            newJsonRel.setType(type);

            String resource = REQUEST.API_PATH_V1
                    + REQUEST.RELATIONSHIPS.PATH;

//            logger.debug("payload: {}", this.gson.toJson(newJsonRel));
//            StringBuffer response = getHTTPConnection().postRequest(resource, this.gson.toJson(newJsonRel));

            JsonRelationship newJson = this.objectMapper.readValue(this.getHTTPConnection().postRequest(resource, this.objectMapper.writeValueAsString(newJsonRel)).toString(), JsonRelationship.class);

//            JsonRelationship newJson = this.gson.fromJson(response.toString(), JsonRelationship.class);
            JEVisRelationship newRel = new JEVisRelationshipWS(this, newJson);

            this.objectRelMapCache.get(newRel.getStartID()).add(newRel);
            this.objectRelMapCache.get(newRel.getEndID()).add(newRel);

            if ((newRel.getType() >= JEVisConstants.ObjectRelationship.MEMBER_READ
                    && newRel.getType() <= JEVisConstants.ObjectRelationship.MEMBER_DELETE) || newRel.getType() == JEVisConstants.ObjectRelationship.OWNER) {
                getCurrentUser().reload();
            }

            return newRel;

        } catch (Exception ex) {
            logger.catching(ex);
            return null;//TODO throw error
        }

    }

    /**
     * Returns the root objects visible to the current user.
     *
     * <p>Root objects are determined by following MEMBER_READ → ROOT relationships from the
     * current user's groups. Objects whose parent is also a root are excluded so that the
     * returned list is the minimal set of top-level accessible objects.
     *
     * @return list of root {@link JEVisObject}s; never {@code null}
     */
    @Override
    public List<JEVisObject> getRootObjects() {
        /**
         * We now load the list from the cache to improve performance
         */
        List<JEVisObject> objs = new ArrayList<>();


        List<Long> groupIds = new ArrayList<>();
        List<JEVisRelationship> jeVisRelationships = this.relationshipMapToList();
        for (JEVisRelationship rel : jeVisRelationships) {
            try {
                if (rel.isType(JEVisConstants.ObjectRelationship.MEMBER_READ)
                        && getCurrentUser().getUserID() == rel.getStartID()) {

                    groupIds.add(rel.getEndID());
                }
            } catch (Exception ex) {

            }
        }

        for (JEVisRelationship rel : jeVisRelationships) {
            try {
                //group to root
                if (rel.isType(JEVisConstants.ObjectRelationship.ROOT) && groupIds.contains(rel.getStartID())
                        && objs.stream().noneMatch(o -> o.getID().equals(rel.getEndID()))) {
                    objs.add(rel.getEndObject());
                }
            } catch (Exception ex) {

            }
        }


        /* each root once: a user in several groups with a root relationship to the same object would get it more than once */
        return objs.stream().filter(jeVisObject -> !parentIsInList(objs, jeVisObject)).collect(Collectors.toList());

        //return objs;

    }

    @Override
    public List<JEVisObject> getObjects(JEVisClass jevisClass, boolean addheirs) throws JEVisException {

        if (jevisClass == null) {
            logger.error("Class does not exist {}", jevisClass);
            return new ArrayList<>();
        }

        /**
         * We now load the list from the cache to improve performance
         */
        List<JEVisClass> filterClass = new ArrayList<>();
        filterClass.add(jevisClass);
        if (addheirs) {
            if (jevisClass.getHeirs() != null) {
                filterClass.addAll(jevisClass.getHeirs());
            }

        }

        List<JEVisObject> objs = new ArrayList<>();

        for (JEVisObject obj : this.objectCache.values()) {
            if (filterClass.contains(obj.getJEVisClass()) && obj.getDeleteTS() == null) {
                objs.add(obj);
            }
        }


        return objs;
    }

    /**
     * Returns the {@link JEVisObject} with the given ID, using the in-memory cache first and
     * falling back to the server if not found.
     *
     * <p>IDs that were previously resolved to {@code null} (i.e. the object does not exist or is
     * not accessible) are stored in a negative cache to avoid repeated server round-trips.
     *
     * @param id the object ID, or {@code null}
     * @return the object, or {@code null} if not accessible
     */
    @Override
    public JEVisObject getObject(Long id) {
        if (id != null) {
            if (objectNullCache.containsKey(id)) return null;

            JEVisObject obj = this.objectCache.getOrDefault(id, null);
            if (obj != null) {
                return obj;
            } else {
                logger.debug("Object without cache: " + id);
                JEVisObject wsobj = getObjectWS(id);
                if (wsobj == null) {
                    objectNullCache.put(id, id);
                }
                return wsobj;
            }
        } else return null;

    }

    /**
     * Returns all JEVisObjects visible to the current user.
     *
     * <p>Objects are loaded from the server on the first call and then served from the in-memory
     * {@link #objectCache}. Call {@link #reloadObjects()} to force a full refresh.
     *
     * @return list of all accessible objects; never {@code null}
     */
    @Override
    public List<JEVisObject> getObjects() {
        logger.debug("getObjects");
        if (!this.objectLoaded) {
            getObjectsWS(false);
            this.objectLoaded = true;
        }

        // the cache also holds objects of the recycle bin, see getDeletedObjects()
        return this.objectCache.values().stream().filter(jeVisObject -> jeVisObject.getDeleteTS() == null).collect(Collectors.toList());
    }

    /**
     * Returns the objects in the recycle bin. They are loaded from the server on the first call (and after
     * {@link #reloadDeletedObjects()}) and kept in the same cache as all other objects.
     */
    @Override
    public List<JEVisObject> getDeletedObjects() throws JEVisException {
        logger.debug("getDeletedObjects");
        if (!this.deletedObjectLoaded) {
            getDeletedObjectsWS();
            this.deletedObjectLoaded = true;
        }

        return this.objectCache.values().stream().filter(jeVisObject -> jeVisObject.getDeleteTS() != null).collect(Collectors.toList());
    }

    @Override
    public void reloadDeletedObjects() {
        this.deletedObjectLoaded = false;
    }

    @Override
    public JEVisClass getJEVisClass(String name) {
        //for now we assume classes are allways cached
        if (this.classCache.isEmpty()) {
            getJEVisClasses();
        }

        return this.classCache.get(name);

    }

    @Override
    public List<JEVisClass> getJEVisClasses() {
        if (!this.classLoaded) {

            getJEVisClassesWS().parallelStream().forEach(jclass -> {
                try {
                    this.classCache.put(jclass.getName(), jclass);
                    jclass.getRelationships();
                } catch (Exception ex) {
                    logger.error("Error in class relationship {}", jclass, ex);
                }
            });
            this.classLoaded = true;
        }

        return new ArrayList<>(this.classCache.values());
    }

    @Override
    public JEVisUser getCurrentUser() {
        return this.user;
    }

    @Override
    public List<JEVisRelationship> getRelationships(int type) throws JEVisException {
        List<JEVisRelationship> list = new ArrayList<>();
        for (JEVisRelationship rel : getRelationships()) {
            if (rel.getType() == type) {
                list.add(rel);
            }
        }
        return list;
    }

    @Override
    public List<JEVisRelationship> getRelationships(long objectID) {
        if (!this.orLoaded) {
            getRelationships();
        }

        return this.objectRelMapCache.getOrDefault(objectID, new ArrayList<>());

    }

    /**
     * Returns all relationships visible to the current user.
     *
     * <p>On the first call, all relationships are fetched from the server and stored in a
     * per-object map ({@link #objectRelMapCache}). Subsequent calls return a freshly flattened
     * view of the map. The deduplication step uses object identity (see
     * {@link #relationshipMapToList()}) so the same server-provided instance is not included
     * twice (it is stored once per object at each end of the relationship).
     *
     * @return flat, deduplicated list of all relationships; never {@code null}
     */
    @Override
    public List<JEVisRelationship> getRelationships() {
        logger.debug("getAllRelationships");
        if (!this.orLoaded) {

            this.objectRelMapCache.clear();


            this.getRelationshipsWS().forEach(re -> {
                try {
                    long startID = re.getStartID();
                    long endID = re.getEndID();

                    if (!this.objectRelMapCache.containsKey(startID)) {
                        this.objectRelMapCache.put(startID, new CopyOnWriteArrayList<>());
                    }

                    if (!this.objectRelMapCache.containsKey(endID)) {
                        this.objectRelMapCache.put(endID, new CopyOnWriteArrayList<>());
                    }

                    this.objectRelMapCache.get(startID).add(re);
                    this.objectRelMapCache.get(endID).add(re);
                } catch (Exception ex) {
                    logger.error("incorrect relationship: {}\n{}", re, ex);
                }
            });

            logger.debug("Relationship amount: {}", this.objectRelMapCache.size());

            this.orLoaded = true;
        }

        return relationshipMapToList();
    }

    @Override
    public List<JEVisClassRelationship> getClassRelationships() {
        throw new UnsupportedOperationException("Not supported yet."); //To change body of generated methods, choose Tools | Templates.
    }

    @Override
    public List<JEVisClassRelationship> getClassRelationships(String jclass) {
        throw new UnsupportedOperationException("Not supported yet."); //To change body of generated methods, choose Tools | Templates.
    }

    /**
     * Bulk-loads all attributes for all objects from the server and populates
     * {@link #attributeCache}.
     *
     * <p>This is a one-shot operation: once {@link #allAttributesPreloaded} is {@code true} the
     * method returns immediately. After loading, objects without server-side attributes have
     * empty lists synthesised from their class type definitions (see
     * {@link #fixMissingAttributes(JEVisObject, List)}).
     *
     * @throws JEVisException if the server request fails
     */
    @Override
    public void getAttributes() throws JEVisException {
        logger.debug("Get all attributes Objects");

        try {

            List<JEVisAttribute> attributeList = Collections.synchronizedList(new ArrayList<>());

            /**
             * 1. case, attributes are loaded and need no update. Return list from cache.
             */
            if (!this.allAttributesPreloaded) {

                String resource = HTTPConnection.API_PATH_V1
                        + REQUEST.ATTRIBUTES.PATH;
//                StringBuffer response = con.getRequest(resource);
//                ObjectMapper objectMapper = new ObjectMapper();
                InputStream inputStream = this.con.getInputStreamRequest(resource);
                List<JsonAttribute> jsons = Arrays.asList(this.objectMapper.readValue(inputStream, JsonAttribute[].class));
                inputStream.close();
                logger.debug("JsonAttribute.count: {}", jsons.size());


                for (JsonAttribute jsonAttribute : jsons) {
                    try {
                        if (jsonAttribute != null) {
                            attributeList.add(updateAttributeCache(jsonAttribute));
                        }
                    } catch (Exception ex) {
                        logger.error("Error while parsing attribute: {}", ex.getMessage());
                    }
                }
                logger.debug("Done parsing attributes");


                /**
                 * TODO:
                 * 1. use fixMissingAttributes(attributes); fi fix missing attributes
                 * 2. is the function below oK?
                 */

                /**
                 * Give objects which have no attributes an empty list
                 */
                this.objectCache.keySet().forEach(aLong -> {
                    List<JEVisAttribute> atts = this.attributeCache.computeIfAbsent(aLong, k -> new CopyOnWriteArrayList<>());
                    fixMissingAttributes(getObject(aLong), atts);

                });
                logger.debug("done fixing attributes");

                this.allAttributesPreloaded = true;

//                return attributeList;
            }

            /**
             * Load from cache
             */
//            List<JEVisAttribute> result = new ArrayList<>();
//            this.attributeCache.values().forEach(result::addAll);
//                System.out.println("end get attributes");
//            return result;

        } catch (ProtocolException ex) {
            logger.error(ex.getMessage(), ex);
            //TODO: throw excption?! so the other function can handel it?
//            return new ArrayList<>();
        } catch (Exception ex) {
            logger.error(ex.getMessage(), ex);
//            return new ArrayList<>();
        }
    }

    private static boolean isTokenLoginUnsupported(HTTPConnection.HttpResult response) {
        /* 404/405: old webservice without /auth, 503: auth tables not migrated yet */
        return response.getCode() == HttpURLConnection.HTTP_NOT_FOUND
                || response.getCode() == HttpURLConnection.HTTP_BAD_METHOD
                || response.getCode() == HttpURLConnection.HTTP_UNAVAILABLE;
    }

    /**
     * Logs in with user name and password and initialises the current-user context.
     *
     * <p>Returns {@code false} if the login failed or needs a second factor, see {@link #getLastLoginResult()} and
     * {@link #login(String, String)}.
     *
     * @param username the account name
     * @param password the plaintext password
     * @return {@code true} if authentication succeeded
     * @throws JEVisException if the server is unreachable or returns an error
     */
    @Override
    public boolean connect(String username, String password) throws JEVisException {
        return login(username, password).getStatus() == JsonLoginResult.Status.SUCCESS;
    }

    /**
     * First login step with user name and password. The password is not kept after the login, all further
     * requests use an access token which is renewed automatically with the refresh token.
     *
     * <p>Falls back to HTTP Basic authentication for webservices without token login.
     *
     * @return the login result, check the status for {@code MFA_REQUIRED} or {@code MFA_ENROLLMENT_REQUIRED}
     * @throws JEVisException if the server is unreachable
     */
    public JsonLoginResult login(String username, String password) throws JEVisException {
        logger.debug("Login with user {} to: {}", username, this.host);
        HTTPConnection connection = new HTTPConnection(this.host, null, null, sslTrustMode);
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("username", username);
            body.put("password", password);
            /* the refresh token is kept in memory to renew the access token; clients decide if they store it */
            body.put("remember", true);
            HTTPConnection.HttpResult response = connection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "login", this.objectMapper.writeValueAsString(body), false);
            if (isTokenLoginUnsupported(response)) {
                logger.warn("Webservice does not support token login (HTTP {}), using Basic authentication", response.getCode());
                return legacyBasicLogin(username, password);
            }
            return applyLoginResult(connection, response);
        } catch (IOException ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Second login step with the code of the authenticator app or a recovery code.
     *
     * @param mfaToken the token of the {@code MFA_REQUIRED} result
     */
    public JsonLoginResult completeMfa(String mfaToken, String code) throws JEVisException {
        HTTPConnection connection = new HTTPConnection(this.host, null, null, sslTrustMode);
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("mfaToken", mfaToken);
            body.put("code", code);
            body.put("remember", true);
            return applyLoginResult(connection, connection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "login/mfa", this.objectMapper.writeValueAsString(body), false));
        } catch (IOException ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Logs in with a stored refresh token ("remember me").
     *
     * @return {@code true} if the token is still valid
     */
    public boolean connectWithRefreshToken(String refreshToken) throws JEVisException {
        HTTPConnection connection = new HTTPConnection(this.host, null, null, sslTrustMode);
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("refreshToken", refreshToken);
            HTTPConnection.HttpResult response = connection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "refresh", this.objectMapper.writeValueAsString(body), false);
            if (isTokenLoginUnsupported(response)) return false;
            return applyLoginResult(connection, response).getStatus() == JsonLoginResult.Status.SUCCESS;
        } catch (IOException ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Logs in with a single-use code created by another client of the same user, e.g. the JEVis Launcher.
     */
    public boolean connectWithHandoff(String code) throws JEVisException {
        HTTPConnection connection = new HTTPConnection(this.host, null, null, sslTrustMode);
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("code", code);
            return applyLoginResult(connection, connection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "handoff/redeem", this.objectMapper.writeValueAsString(body), false))
                    .getStatus() == JsonLoginResult.Status.SUCCESS;
        } catch (IOException ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Connects with the API key of a service account. API keys do not expire with the session, they are revoked
     * by an administrator.
     */
    @Override
    public boolean connectWithApiKey(String apiKey) throws JEVisException {
        logger.debug("Connect with API key to: {}", this.host);
        if (apiKey == null || apiKey.trim().isEmpty()) return false;
        HTTPConnection connection = new HTTPConnection(this.host, null, null, sslTrustMode);
        connection.setBearerToken(apiKey.trim());
        this.con = connection;
        try {
            return loadCurrentUser();
        } catch (Exception ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * @return the result of the last login call, e.g. to show why {@link #connect(String, String)} returned false
     */
    public JsonLoginResult getLastLoginResult() {
        return lastLoginResult;
    }

    /**
     * @return the current refresh token, store it (protected) to log in again without password, or {@code null}
     */
    public String getRefreshToken() {
        return this.con != null ? this.con.getRefreshToken() : null;
    }

    /**
     * @return the current access token, or {@code null} for Basic auth and SSO sessions
     */
    public String getAccessToken() {
        return this.con != null ? this.con.getBearerToken() : null;
    }

    /**
     * @return the access token, refreshed first if it is valid for less than {@code minSeconds}, or {@code null} for
     * Basic auth and SSO sessions; for embedded web views that call the web service themselves
     */
    public String getFreshAccessToken(long minSeconds) {
        return this.con != null ? this.con.freshBearerToken(minSeconds) : null;
    }

    /**
     * @return the Authorization header value of the current login, e.g. to log in an embedded web view
     */
    public String getAuthorizationHeader() {
        return this.con != null ? this.con.getAuthorizationHeader() : null;
    }

    /**
     * @return {@code true} if the connection uses token login (not legacy Basic auth)
     */
    public boolean isTokenLogin() {
        return getAccessToken() != null;
    }

    private JsonLoginResult parseLoginResult(HTTPConnection.HttpResult response) {
        JsonLoginResult result = null;
        try {
            result = this.objectMapper.readValue(response.getBody(), JsonLoginResult.class);
        } catch (Exception ex) {
            logger.debug("Could not parse login result", ex);
        }
        if (result == null || result.getStatus() == null) {
            result = JsonLoginResult.failure("HTTP " + response.getCode() + ": " + response.getBody());
        }
        return result;
    }

    private JsonLoginResult applyLoginResult(HTTPConnection connection, HTTPConnection.HttpResult response) throws JEVisException {
        JsonLoginResult result = parseLoginResult(response);
        this.lastLoginResult = result;
        if (result.getStatus() == JsonLoginResult.Status.SUCCESS) {
            connection.setBearerToken(result.getAccessToken());
            if (result.getRefreshToken() != null) {
                connection.setRefreshToken(result.getRefreshToken());
            }
            if (this.con != connection) {
                /* services log in again every cycle, sign out the previous session of this data source */
                disconnect();
            }
            this.con = connection;
            try {
                if (!loadCurrentUser()) {
                    result = JsonLoginResult.failure("Could not load the current user");
                    this.lastLoginResult = result;
                }
            } catch (Exception ex) {
                logger.catching(ex);
                throw new JEVisException(ex.getMessage(), 402, ex);
            }
        } else if (result.getStatus() == JsonLoginResult.Status.FAILURE) {
            logger.warn("Login failed: {}", result.getMessage());
        }
        return result;
    }

    private boolean loadCurrentUser() throws Exception {
        InputStream inputStream = this.con.getInputStreamRequest(REQUEST.API_PATH_V1 + REQUEST.JEVISUSER.PATH);
        if (inputStream == null) return false;
        try {
            JsonObject json = this.objectMapper.readValue(inputStream, JsonObject.class);
            this.user = new JEVisUserWS(this, new JEVisObjectWS(this, json));
            return true;
        } finally {
            inputStream.close();
        }
    }

    private JsonLoginResult legacyBasicLogin(String username, String password) throws JEVisException {
        this.con = new HTTPConnection(this.host, username, password, sslTrustMode);
        try {
            JsonLoginResult result = new JsonLoginResult();
            if (loadCurrentUser()) {
                result.setStatus(JsonLoginResult.Status.SUCCESS);
                result.setUserName(username);
            } else {
                result = JsonLoginResult.failure("Username/Password is not correct.");
            }
            this.lastLoginResult = result;
            return result;
        } catch (Exception ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Changes the password of the current user. The server signs out all sessions, this connection continues with
     * the new tokens of the result.
     *
     * @return the result, {@code FAILURE} if the old password is wrong
     * @throws JEVisException if the server does not support it (old webservice) or is not reachable
     */
    public JsonLoginResult changePassword(String oldPassword, String newPassword) throws JEVisException {
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("oldPassword", oldPassword);
            body.put("newPassword", newPassword);
            body.put("remember", true);
            HTTPConnection.HttpResult response = this.con.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "password", this.objectMapper.writeValueAsString(body), true);
            if (response.getCode() == HttpURLConnection.HTTP_NOT_FOUND || response.getCode() == HttpURLConnection.HTTP_UNAVAILABLE) {
                throw new JEVisException("Password change is not supported by this webservice", response.getCode());
            }
            if (response.getCode() == HttpURLConnection.HTTP_BAD_REQUEST) {
                return JsonLoginResult.failure(response.getBody());
            }
            JsonLoginResult result = parseLoginResult(response);
            if (result.getStatus() == JsonLoginResult.Status.SUCCESS) {
                this.con.setBearerToken(result.getAccessToken());
                if (result.getRefreshToken() != null) this.con.setRefreshToken(result.getRefreshToken());
            }
            return result;
        } catch (IOException ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * @return the two-factor state of the current user
     */
    public JsonMfaStatus getMfaStatus() throws JEVisException {
        try (InputStream inputStream = this.con.getInputStreamRequest(REQUEST.API_PATH_V1 + AUTH_PATH + "mfa")) {
            if (inputStream == null)
                throw new JEVisException("Two-factor authentication is not supported by this webservice", 404);
            return this.objectMapper.readValue(inputStream, JsonMfaStatus.class);
        } catch (IOException | InterruptedException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Starts the TOTP setup for the logged-in user.
     *
     * @param password the current password
     * @return secret and otpauth URI for the QR code
     */
    public JsonMfaStatus setupTotp(String password) throws JEVisException {
        ObjectNode body = this.objectMapper.createObjectNode();
        body.put("password", password);
        return postMfaSetup(body, true);
    }

    /**
     * Starts the TOTP setup during login, when the policy requires 2FA ({@code MFA_ENROLLMENT_REQUIRED}).
     */
    public JsonMfaStatus setupTotpForEnrollment(String mfaToken) throws JEVisException {
        ObjectNode body = this.objectMapper.createObjectNode();
        body.put("mfaToken", mfaToken);
        HTTPConnection connection = this.con != null ? this.con : new HTTPConnection(this.host, null, null, sslTrustMode);
        try {
            return readMfaSetup(connection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "mfa/totp/setup", this.objectMapper.writeValueAsString(body), false));
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    private JsonMfaStatus postMfaSetup(ObjectNode body, boolean withAuth) throws JEVisException {
        try {
            return readMfaSetup(this.con.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "mfa/totp/setup", this.objectMapper.writeValueAsString(body), withAuth));
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    private JsonMfaStatus readMfaSetup(HTTPConnection.HttpResult response) throws JEVisException, IOException {
        if (response.getCode() != HttpURLConnection.HTTP_OK) {
            throw new JEVisException(parseLoginResult(response).getMessage(), response.getCode());
        }
        return this.objectMapper.readValue(response.getBody(), JsonMfaStatus.class);
    }

    /**
     * Activates the TOTP setup with a first code. All sessions are signed out; this connection continues with the
     * new tokens. The result contains the recovery codes, which must be shown to the user once.
     *
     * @param mfaToken the login token for an enrollment during login, or {@code null} for a logged-in user
     */
    public JsonLoginResult confirmTotp(String code, String mfaToken) throws JEVisException {
        ObjectNode body = this.objectMapper.createObjectNode();
        body.put("code", code);
        body.put("remember", true);
        boolean withAuth = mfaToken == null;
        if (mfaToken != null) body.put("mfaToken", mfaToken);
        HTTPConnection connection = withAuth ? this.con : new HTTPConnection(this.host, null, null, sslTrustMode);
        try {
            HTTPConnection.HttpResult response = connection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "mfa/totp/confirm", this.objectMapper.writeValueAsString(body), withAuth);
            return applyLoginResult(connection, response);
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Removes two-factor authentication of the current user.
     *
     * @return {@code true} if password and code were correct
     */
    public boolean disableMfa(String password, String code) throws JEVisException {
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("password", password);
            body.put("code", code);
            HTTPConnection.HttpResult response = this.con.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "mfa/disable", this.objectMapper.writeValueAsString(body), true);
            if (response.getCode() == HttpURLConnection.HTTP_FORBIDDEN) {
                throw new JEVisException(response.getBody(), response.getCode());
            }
            return response.getCode() == HttpURLConnection.HTTP_NO_CONTENT;
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * First step of the self-service password reset: the webservice mails a code if the user name or e-mail address
     * belongs to an account with an e-mail address. Works without login.
     *
     * @return the (always identical) answer of the webservice
     * @throws JEVisException if the webservice does not support it, rejects the request (e.g. too many requests) or
     *                        is not reachable
     */
    public String requestPasswordReset(String login) throws JEVisException {
        HTTPConnection connection = new HTTPConnection(this.host, null, null, sslTrustMode);
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("login", login);
            HTTPConnection.HttpResult response = connection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "password/forgot", this.objectMapper.writeValueAsString(body), false);
            if (response.getCode() != HttpURLConnection.HTTP_OK) {
                throw new JEVisException(response.getBody() != null && !response.getBody().isEmpty() ? response.getBody() : "HTTP " + response.getCode(), response.getCode());
            }
            return messageOf(response.getBody());
        } catch (IOException ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Second step of the self-service password reset: sets a new password with the mailed code.
     *
     * @return {@code null} on success, otherwise the error message of the webservice
     * @throws JEVisException if the webservice is not reachable or does not support it
     */
    public String resetPassword(String login, String code, String newPassword) throws JEVisException {
        HTTPConnection connection = new HTTPConnection(this.host, null, null, sslTrustMode);
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("login", login);
            body.put("code", code);
            body.put("newPassword", newPassword);
            HTTPConnection.HttpResult response = connection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "password/reset", this.objectMapper.writeValueAsString(body), false);
            if (response.getCode() == HttpURLConnection.HTTP_OK) return null;
            if (response.getCode() == HttpURLConnection.HTTP_NOT_FOUND || response.getCode() == HttpURLConnection.HTTP_UNAVAILABLE) {
                throw new JEVisException("Password reset is not supported by this webservice", response.getCode());
            }
            return response.getBody() != null && !response.getBody().isEmpty() ? response.getBody() : "HTTP " + response.getCode();
        } catch (IOException ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    private String messageOf(String json) {
        try {
            com.fasterxml.jackson.databind.JsonNode node = this.objectMapper.readTree(json);
            return node != null && node.hasNonNull("message") ? node.get("message").asText() : json;
        } catch (IOException ex) {
            return json;
        }
    }

    /**
     * Sends a mail with attachments through the webservice, with the system mail settings (OpenJEVis #2234).
     *
     * @return the number of recipients
     * @throws JEVisException with the message of the webservice if the mail was rejected (invalid recipients, too
     *                        large, no mail server, ...)
     */
    public int sendMail(JsonMailRequest mail) throws JEVisException {
        try {
            HTTPConnection.HttpResult response = this.con.postJson(REQUEST.API_PATH_V1 + "mail/send", this.objectMapper.writeValueAsString(mail), true);
            if (response.getCode() == HttpURLConnection.HTTP_OK) {
                com.fasterxml.jackson.databind.JsonNode node = this.objectMapper.readTree(response.getBody());
                return node != null && node.has("recipients") ? node.get("recipients").asInt() : 0;
            }
            if (response.getCode() == HttpURLConnection.HTTP_NOT_FOUND) {
                throw new JEVisException("Sending mails is not supported by this webservice", response.getCode());
            }
            throw new JEVisException(response.getBody() != null && !response.getBody().isEmpty() ? response.getBody() : "HTTP " + response.getCode(), response.getCode());
        } catch (IOException ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Reads a resource of the web service as JSON with the connection and credentials of this data source, e.g.
     * {@code getJson("web/reading-rounds?lang=de")}.
     *
     * @param resource the path below {@code JEWebService/v1/} including the query
     * @return the answer
     * @throws JEVisException with the HTTP status as code and the server's {@code message} (or body) if the answer
     *                        is not {@code 200}, code 402 if the request failed
     */
    public com.fasterxml.jackson.databind.JsonNode getJson(String resource) throws JEVisException {
        HTTPConnection.HttpBytes result = getResource(resource, "application/json");
        try {
            return this.objectMapper.readTree(result.getBody());
        } catch (IOException ex) {
            throw new JEVisException("Invalid answer of " + resource + ": " + ex.getMessage(), result.getCode(), ex);
        }
    }

    /**
     * Reads a resource of the web service as bytes (e.g. a PDF) with the connection and credentials of this data
     * source.
     *
     * @param resource the path below {@code JEWebService/v1/} including the query
     * @return the body of the answer
     * @throws JEVisException with the HTTP status as code if the answer is not {@code 200}, code 402 if the request
     *                        failed
     */
    public byte[] getBytes(String resource) throws JEVisException {
        return getResource(resource, null).getBody();
    }

    /**
     * Sends JSON to a resource of the web service with the connection and credentials of this data source, e.g.
     * {@code postJson("web/push/send", body)}.
     *
     * @param resource the path below {@code JEWebService/v1/} including the query
     * @param body     the body, written with Jackson
     * @return the answer as JSON, an empty object for an empty answer
     * @throws JEVisException with the HTTP status as code and the server's {@code message} (or body) if the answer
     *                        is not {@code 2xx}, code 402 if the request failed
     */
    public com.fasterxml.jackson.databind.JsonNode postJson(String resource, Object body) throws JEVisException {
        HTTPConnection.HttpResult result;
        try {
            result = this.con.postJson(REQUEST.API_PATH_V1 + resource, this.objectMapper.writeValueAsString(body), true);
        } catch (IOException ex) {
            logger.error("Request failed: {}", resource, ex);
            throw new JEVisException(ex.getMessage() != null ? ex.getMessage() : ex.toString(), 402, ex);
        }
        String answer = result.getBody() != null ? result.getBody().trim() : "";
        if (result.getCode() < 200 || result.getCode() > 299) {
            String message = answer.isEmpty() ? "HTTP " + result.getCode() : HTTPConnection.errorText(answer);
            logger.warn("Request {} answered HTTP {}: {}", resource, result.getCode(), message);
            throw new JEVisException("[" + result.getCode() + "] " + message, result.getCode());
        }
        try {
            return answer.isEmpty() ? this.objectMapper.createObjectNode() : this.objectMapper.readTree(answer);
        } catch (IOException ex) {
            throw new JEVisException("Invalid answer of " + resource + ": " + ex.getMessage(), result.getCode(), ex);
        }
    }

    /**
     * Answer of {@link #postJsonAnswer}: HTTP status and body as JSON (empty object for an empty or non-JSON body).
     */
    public static final class JsonAnswer {
        public final int code;
        public final com.fasterxml.jackson.databind.JsonNode body;

        JsonAnswer(int code, com.fasterxml.jackson.databind.JsonNode body) {
            this.code = code;
            this.body = body;
        }
    }

    /**
     * Like {@link #postJson(String, Object)}, but returns every HTTP answer instead of throwing for non-2xx, for
     * resources whose 4xx answers carry content (e.g. {@code 409} with warnings to confirm).
     *
     * @throws JEVisException with code 402 if the request failed
     */
    public JsonAnswer postJsonAnswer(String resource, Object body) throws JEVisException {
        HTTPConnection.HttpResult result;
        try {
            result = this.con.postJson(REQUEST.API_PATH_V1 + resource, this.objectMapper.writeValueAsString(body), true);
        } catch (IOException ex) {
            logger.error("Request failed: {}", resource, ex);
            throw new JEVisException(ex.getMessage() != null ? ex.getMessage() : ex.toString(), 402, ex);
        }
        String answer = result.getBody() != null ? result.getBody().trim() : "";
        com.fasterxml.jackson.databind.JsonNode node;
        try {
            node = answer.isEmpty() ? this.objectMapper.createObjectNode() : this.objectMapper.readTree(answer);
        } catch (IOException ex) {
            node = this.objectMapper.createObjectNode().put("message", answer);
        }
        return new JsonAnswer(result.getCode(), node);
    }

    /**
     * Like {@link #postJsonAnswer(String, Object)} with PUT.
     *
     * @throws JEVisException with code 402 if the request failed
     */
    public JsonAnswer putJsonAnswer(String resource, Object body) throws JEVisException {
        return sendJsonAnswer("PUT", resource, body);
    }

    /**
     * Sends a DELETE (no body) and returns every HTTP answer.
     *
     * @throws JEVisException with code 402 if the request failed
     */
    public JsonAnswer deleteJsonAnswer(String resource) throws JEVisException {
        return sendJsonAnswer("DELETE", resource, null);
    }

    private JsonAnswer sendJsonAnswer(String method, String resource, Object body) throws JEVisException {
        HTTPConnection.HttpResult result;
        try {
            result = this.con.sendJson(method, REQUEST.API_PATH_V1 + resource, body != null ? this.objectMapper.writeValueAsString(body) : null, true);
        } catch (IOException ex) {
            logger.error("Request failed: {}", resource, ex);
            throw new JEVisException(ex.getMessage() != null ? ex.getMessage() : ex.toString(), 402, ex);
        }
        String answer = result.getBody() != null ? result.getBody().trim() : "";
        com.fasterxml.jackson.databind.JsonNode node;
        try {
            node = answer.isEmpty() ? this.objectMapper.createObjectNode() : this.objectMapper.readTree(answer);
        } catch (IOException ex) {
            node = this.objectMapper.createObjectNode().put("message", answer);
        }
        return new JsonAnswer(result.getCode(), node);
    }

    /**
     * Loads objects that the web service created or changed (e.g. a stored calculation with its rows) into the cache:
     * changed objects get name and attributes again, new objects are announced to their parent with
     * {@link JEVisEvent.TYPE#OBJECT_NEW_CHILD}. New parents (directories the server created) and new children of the
     * given objects are loaded too, so the tree shows the whole new branch.
     *
     * @param ids the objects, parents before children is not required
     */
    public void refreshObjects(Collection<Long> ids) {
        Set<Long> seen = new HashSet<>();
        for (Long id : ids) {
            if (id != null && id > 0) refreshObject(id, seen, true);
        }
    }

    private void refreshObject(long id, Set<Long> seen, boolean withChildren) {
        if (!seen.add(id)) return;
        boolean wasCached = this.objectCache.containsKey(id);
        this.objectNullCache.remove(id);
        JEVisObject obj = getObjectWS(id);
        if (obj == null) return;
        reloadRelationships(id);
        reloadAttribute(obj);
        Long parentId = null;
        List<Long> children = new ArrayList<>();
        try {
            List<JEVisRelationship> rels = this.objectRelMapCache.get(id);
            if (rels != null) {
                for (JEVisRelationship rel : rels) {
                    if (rel.getType() != JEVisConstants.ObjectRelationship.PARENT) continue;
                    if (rel.getStartID() == id) parentId = rel.getEndID();
                    else if (rel.getEndID() == id) children.add(rel.getStartID());
                }
            }
        } catch (JEVisException ex) {
            logger.error("Could not read the relationships of {}", id, ex);
        }
        if (!wasCached) {
            if (parentId != null && !this.objectCache.containsKey(parentId)) refreshObject(parentId, seen, false);
            try {
                List<JEVisObject> parents = obj.getParents();
                if (parents != null && !parents.isEmpty()) {
                    parents.get(0).notifyListeners(new JEVisEvent(parents.get(0), JEVisEvent.TYPE.OBJECT_NEW_CHILD, obj));
                }
            } catch (Exception ex) {
                logger.error("Could not announce new object {}", id, ex);
            }
        }
        if (withChildren) {
            for (Long child : children) {
                if (!this.objectCache.containsKey(child)) refreshObject(child, seen, true);
            }
        }
    }

    /**
     * Updates the cache after the web service moved objects to the recycle bin (e.g. an allocation and its
     * calculations): the cached objects get the delete time, their parents {@link JEVisEvent.TYPE#OBJECT_CHILD_DELETED}.
     *
     * @param ids the objects moved by the server (children are moved with them)
     */
    public void deletedOnServer(Collection<Long> ids) {
        DateTime now = new DateTime();
        String userName = currentUserName();
        for (Long id : ids) {
            JEVisObject object = id != null ? this.objectCache.get(id) : null;
            if (object == null || object.getDeleteTS() != null) continue;
            try {
                List<JEVisObject> parents = object.getParents();
                List<JEVisObject> subtree = new ArrayList<>(getChildrenRecursive(object));
                subtree.add(object);
                for (JEVisObject deleted : subtree) {
                    deleted.setDeleteTS(now);
                    if (deleted instanceof JEVisObjectWS) ((JEVisObjectWS) deleted).setDeletedBy(userName);
                }
                for (JEVisObject parent : parents) {
                    removeRelationshipFromCache(id, parent.getID(), JEVisConstants.ObjectRelationship.PARENT);
                    addRelationshipToCache(id, parent.getID(), JEVisConstants.ObjectRelationship.DELETED_PARENT);
                    parent.notifyListeners(new JEVisEvent(parent, JEVisEvent.TYPE.OBJECT_CHILD_DELETED, object));
                }
                object.notifyListeners(new JEVisEvent(object, JEVisEvent.TYPE.OBJECT_DELETE_BIN, object));
            } catch (Exception ex) {
                logger.error("Could not mark {} as deleted", id, ex);
            }
        }
    }

    private HTTPConnection.HttpBytes getResource(String resource, String accept) throws JEVisException {
        HTTPConnection.HttpBytes result;
        try {
            result = this.con.getBytes(REQUEST.API_PATH_V1 + resource, accept);
        } catch (IOException ex) {
            logger.error("Request failed: {}", resource, ex);
            throw new JEVisException(ex.getMessage() != null ? ex.getMessage() : ex.toString(), 402, ex);
        }
        if (result.getCode() != HttpURLConnection.HTTP_OK) {
            String body = result.getBodyAsString().trim();
            String message = body.isEmpty() ? "HTTP " + result.getCode() : HTTPConnection.errorText(body);
            logger.warn("Request {} answered HTTP {}: {}", resource, result.getCode(), message);
            throw new JEVisException("[" + result.getCode() + "] " + message, result.getCode());
        }
        return result;
    }

    /**
     * Maximum size of an invoice file accepted by the web service.
     */
    public static final long MAX_INVOICE_FILE_BYTES = 20L * 1024 * 1024;

    /**
     * Parses a ZUGFeRD / Factur-X (PDF or XML) or XRechnung file on the server without storing anything.
     *
     * @param file        the invoice file
     * @param directoryId the target Energy Invoices Directory for the duplicate check, or {@code null}
     * @return the answer of {@code POST /invoices/parse} (see docs/ENERGY-INVOICES.md)
     * @throws InvoiceRequestException with status and error code of the server (400, 401, 413, ...)
     */
    public com.fasterxml.jackson.databind.JsonNode parseInvoice(File file, Long directoryId) throws InvoiceRequestException {
        String resource = REQUEST.API_PATH_V1 + "invoices/parse" + (directoryId != null ? "?directory=" + directoryId : "");
        return postInvoice(resource, file, HttpURLConnection.HTTP_OK);
    }

    /**
     * Imports an invoice file into the given Energy Invoices Directory (medium folder, invoice object and time
     * series are created by the server) and loads the new or changed objects into the cache, so that they appear in
     * the tree.
     *
     * @param file        the invoice file
     * @param directoryId the Energy Invoices Directory
     * @param medium      {@code ELECTRICITY}, {@code GAS}, {@code DISTRICT_HEATING} or {@code OTHER}
     * @return the answer of {@code POST /invoices/import}: {@code invoiceId}, {@code folderId}, {@code series}
     * @throws InvoiceRequestException with status and error code of the server (409 duplicate, 403, 400, 413, ...)
     */
    public com.fasterxml.jackson.databind.JsonNode importInvoice(File file, long directoryId, String medium) throws InvoiceRequestException {
        String resource;
        try {
            resource = REQUEST.API_PATH_V1 + "invoices/import?directory=" + directoryId
                    + "&medium=" + java.net.URLEncoder.encode(medium == null ? "" : medium, "UTF-8");
        } catch (java.io.UnsupportedEncodingException ex) {
            throw new InvoiceRequestException(ex.getMessage(), ex);
        }
        com.fasterxml.jackson.databind.JsonNode answer = postInvoice(resource, file, HttpURLConnection.HTTP_CREATED);
        try {
            refreshAfterInvoiceImport(answer);
        } catch (Exception ex) {
            logger.error("Could not load the imported invoice objects", ex);
        }
        return answer;
    }

    private com.fasterxml.jackson.databind.JsonNode postInvoice(String resource, File file, int expected) throws InvoiceRequestException {
        if (file.length() > MAX_INVOICE_FILE_BYTES) {
            throw new InvoiceRequestException(HttpURLConnection.HTTP_ENTITY_TOO_LARGE, null, "File is larger than 20 MB", null);
        }
        HTTPConnection.HttpResult result;
        try {
            byte[] content = java.nio.file.Files.readAllBytes(file.toPath());
            result = this.con.postMultipart(resource, "file", file.getName(), invoiceContentType(file.getName()), content);
        } catch (IOException ex) {
            logger.error("Invoice request failed: {}", resource, ex);
            throw new InvoiceRequestException(ex.getMessage() != null ? ex.getMessage() : ex.toString(), ex);
        }
        if (result.getCode() == expected || result.getCode() == HttpURLConnection.HTTP_OK || result.getCode() == HttpURLConnection.HTTP_CREATED) {
            try {
                return this.objectMapper.readTree(result.getBody());
            } catch (IOException ex) {
                throw new InvoiceRequestException(result.getCode(), null, "Invalid answer: " + ex.getMessage(), null);
            }
        }
        throw invoiceError(this.objectMapper, result.getCode(), result.getBody());
    }

    static String invoiceContentType(String fileName) {
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".xml")) return "application/xml";
        return "application/octet-stream";
    }

    /**
     * Maps an error answer of the invoice endpoints ({@code {"error": ..., "message": ..., "existing": id}} or plain
     * text) to an {@link InvoiceRequestException}.
     */
    static InvoiceRequestException invoiceError(ObjectMapper mapper, int code, String body) {
        String errorCode = null;
        String message = null;
        Long existing = null;
        if (body != null && !body.trim().isEmpty()) {
            try {
                com.fasterxml.jackson.databind.JsonNode node = mapper.readTree(body);
                if (node != null && node.isObject()) {
                    if (node.hasNonNull("error")) errorCode = node.get("error").asText();
                    if (node.hasNonNull("message")) message = node.get("message").asText();
                    if (node.hasNonNull("existing") && node.get("existing").canConvertToLong()) {
                        existing = node.get("existing").asLong();
                    }
                } else if (node != null && node.isTextual()) {
                    message = node.asText();
                }
            } catch (IOException ex) {
                message = body.trim();
            }
        }
        if (message == null || message.isEmpty()) {
            message = errorCode != null ? errorCode : "HTTP " + code;
        }
        return new InvoiceRequestException(code, errorCode, message, existing);
    }

    /**
     * Loads the medium folder, the series and the invoice of an import answer into the cache. New objects are
     * announced to their parent with {@link JEVisEvent.TYPE#OBJECT_NEW_CHILD}; existing ones get their attributes
     * reloaded (new samples).
     */
    private void refreshAfterInvoiceImport(com.fasterxml.jackson.databind.JsonNode answer) {
        if (answer == null) return;
        List<Long> ids = new ArrayList<>();
        if (answer.hasNonNull("folderId")) ids.add(answer.get("folderId").asLong());
        com.fasterxml.jackson.databind.JsonNode series = answer.get("series");
        if (series != null && series.isObject()) {
            for (String key : Arrays.asList("CONSUMPTION", "NET", "GROSS")) {
                if (series.hasNonNull(key)) ids.add(series.get(key).asLong());
            }
        }
        if (answer.hasNonNull("invoiceId")) ids.add(answer.get("invoiceId").asLong());

        for (Long id : ids) {
            if (id == null || id <= 0) continue;
            JEVisObject cached = this.objectCache.get(id);
            if (cached != null) {
                reloadAttribute(cached);
                continue;
            }
            this.objectNullCache.remove(id);
            JEVisObject obj = getObjectWS(id);
            if (obj == null) continue;
            reloadRelationships(id);
            reloadAttribute(obj);
            try {
                List<JEVisObject> parents = obj.getParents();
                if (parents != null && !parents.isEmpty()) {
                    parents.get(0).notifyListeners(new JEVisEvent(parents.get(0), JEVisEvent.TYPE.OBJECT_NEW_CHILD, obj));
                }
            } catch (Exception ex) {
                logger.error("Could not announce new object {}", id, ex);
            }
        }
    }

    /**
     * Sys Admin only: removes the two-factor authentication of a user who lost the device and the recovery codes.
     */
    public boolean resetMfa(long userId) throws JEVisException {
        return deleteAuthResource("mfa/" + userId);
    }

    /**
     * Creates a single-use code (valid 60 s) to start another client for the same user without password.
     */
    public String createHandoff() throws JEVisException {
        try {
            HTTPConnection.HttpResult response = this.con.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "handoff", "{}", true);
            if (response.getCode() != HttpURLConnection.HTTP_OK) {
                throw new JEVisException("Could not create login code: HTTP " + response.getCode(), response.getCode());
            }
            return this.objectMapper.readTree(response.getBody()).path("code").asText(null);
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Sys Admin only: lists the API keys (without secrets).
     */
    public List<JsonApiKey> listApiKeys() throws JEVisException {
        try (InputStream inputStream = this.con.getInputStreamRequest(REQUEST.API_PATH_V1 + AUTH_PATH + "apikeys")) {
            if (inputStream == null) throw new JEVisException("API keys are not available", 403);
            return Arrays.asList(this.objectMapper.readValue(inputStream, JsonApiKey[].class));
        } catch (IOException | InterruptedException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Sys Admin only: creates an API key for a (service) user. The returned key is shown only once.
     *
     * @param expires expiry in milliseconds since epoch, or {@code null} for no expiry
     */
    public JsonApiKey createApiKey(long userId, String name, Long expires) throws JEVisException {
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("userId", userId);
            body.put("name", name);
            if (expires != null) body.put("expires", expires);
            HTTPConnection.HttpResult response = this.con.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "apikeys", this.objectMapper.writeValueAsString(body), true);
            if (response.getCode() != HttpURLConnection.HTTP_OK) {
                throw new JEVisException("Could not create API key: HTTP " + response.getCode() + " " + response.getBody(), response.getCode());
            }
            return this.objectMapper.readValue(response.getBody(), JsonApiKey.class);
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Sys Admin only: revokes an API key, services using it lose access immediately.
     */
    public boolean revokeApiKey(String keyId) throws JEVisException {
        return deleteAuthResource("apikeys/" + keyId);
    }

    private boolean deleteAuthResource(String path) throws JEVisException {
        try {
            HttpURLConnection conn = this.con.getDeleteConnection(REQUEST.API_PATH_V1 + AUTH_PATH + path);
            int code = conn.getResponseCode();
            conn.disconnect();
            return code == HttpURLConnection.HTTP_NO_CONTENT || code == HttpURLConnection.HTTP_OK;
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Reads one page of the user activity log, newest first (OpenJEVis #2341). Sys Admins can read every user,
     * other users only their own log.
     *
     * @param userId user, or {@code null} for all users (Sys Admin) or the own log
     * @param from   inclusive start in ms, or {@code null}
     * @param until  inclusive end in ms, or {@code null}
     * @return the entries, or {@code null} if the webservice has no user log endpoint (older version)
     */
    public List<JsonUserLogEntry> getUserLog(Long userId, Long from, Long until, int offset, int limit) throws JEVisException {
        StringBuilder resource = new StringBuilder(REQUEST.API_PATH_V1 + "userlog?offset=" + offset + "&limit=" + limit);
        if (userId != null) resource.append("&user=").append(userId);
        if (from != null) resource.append("&from=").append(from);
        if (until != null) resource.append("&until=").append(until);
        HttpURLConnection conn = null;
        try {
            conn = this.con.getGetConnection(resource.toString());
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND || code == HttpURLConnection.HTTP_BAD_METHOD) {
                return null;
            }
            if (code != HttpURLConnection.HTTP_OK) {
                throw new JEVisException("Could not read the user log: HTTP " + code, code);
            }
            InputStream in = conn.getInputStream();
            if ("gzip".equals(conn.getContentEncoding())) {
                in = new java.util.zip.GZIPInputStream(in);
            }
            try (InputStream stream = in) {
                return new ArrayList<>(Arrays.asList(this.objectMapper.readValue(stream, JsonUserLogEntry[].class)));
            }
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Writes a client event (login/logout) of the current user into the user activity log.
     *
     * @return {@code false} if the webservice has no user log endpoint (older version)
     */
    public boolean writeUserLog(String action, String details) throws JEVisException {
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("action", action);
            body.put("details", details);
            HTTPConnection.HttpResult response = this.con.postJson(REQUEST.API_PATH_V1 + "userlog", this.objectMapper.writeValueAsString(body), true);
            if (response.getCode() == HttpURLConnection.HTTP_NOT_FOUND || response.getCode() == HttpURLConnection.HTTP_BAD_METHOD) {
                return false;
            }
            if (response.getCode() >= 300) {
                throw new JEVisException("Could not write the user log: HTTP " + response.getCode(), response.getCode());
            }
            return true;
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * Reads the effective rights of the users on an object (OpenJEVis #1211, "Wer darf was?").
     * Sys Admins and users with write right get all users with at least one right, other users only their own row.
     *
     * @return the rights, or {@code null} if the webservice has no permissions endpoint (older version)
     * @throws JEVisException with code 403 if the current user cannot read the object, 404 if it does not exist
     */
    public JsonObjectPermissions getObjectPermissions(long objectId) throws JEVisException {
        return getPermissions(REQUEST.API_PATH_V1 + "permissions/object/" + objectId, JsonObjectPermissions.class);
    }

    /**
     * Reads the group memberships and roles of a user and, if {@code objectId} is given, his effective rights on that
     * object (OpenJEVis #1211). Sys Admins can read every user, other users only themselves.
     *
     * @return the rights, or {@code null} if the webservice has no permissions endpoint (older version)
     * @throws JEVisException with code 403 if not allowed, 404 if the user or object does not exist
     */
    public JsonUserPermissions getUserPermissions(long userId, Long objectId) throws JEVisException {
        String resource = REQUEST.API_PATH_V1 + "permissions/user/" + userId + (objectId != null ? "?object=" + objectId : "");
        return getPermissions(resource, JsonUserPermissions.class);
    }

    private <T> T getPermissions(String resource, Class<T> type) throws JEVisException {
        HttpURLConnection conn = null;
        try {
            conn = this.con.getGetConnection(resource);
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_BAD_METHOD) {
                return null;
            }
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                /* the endpoint answers "Object not found" or "User not found", an older webservice has no endpoint */
                String message = readErrorMessage(conn);
                if (message != null && message.endsWith(" not found") && message.length() < 40) {
                    throw new JEVisException(message, code);
                }
                return null;
            }
            if (code != HttpURLConnection.HTTP_OK) {
                String message = readErrorMessage(conn);
                throw new JEVisException("Could not read the rights: HTTP " + code + (message != null && !message.isEmpty() ? " " + message : ""), code);
            }
            InputStream in = conn.getInputStream();
            if ("gzip".equals(conn.getContentEncoding())) {
                in = new java.util.zip.GZIPInputStream(in);
            }
            try (InputStream stream = in) {
                return this.objectMapper.readValue(stream, type);
            }
        } catch (IOException ex) {
            throw new JEVisException(ex.getMessage(), 402, ex);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readErrorMessage(HttpURLConnection conn) {
        try (InputStream err = conn.getErrorStream()) {
            if (err == null) return null;
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int read;
            while ((read = err.read(buffer)) != -1 && out.size() < 4096) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (IOException ex) {
            return null;
        }
    }

    /**
     * Authenticates using an SSO token (e.g. Microsoft/OAuth bearer token) and initialises a
     * session-based connection. The session key is stored in {@link HTTPConnection} for
     * subsequent requests.
     *
     * @param token the SSO bearer token
     * @return {@code true} if authentication succeeded
     * @throws JEVisException if the server is unreachable or the token is invalid
     */
    @Override
    public boolean connect(String token) throws JEVisException {
        // get Session
        logger.debug("Connect with SSO token to: {}", this.host);

        this.con = new HTTPConnection(this.host, null, null, sslTrustMode);
        this.con.setTokenLogin(token);

        try {
            String resource
                    = REQUEST.API_PATH_V1
                    + REQUEST.SESSION.PATH
                    + REQUEST.SESSION.LOGIN.PATH;

            InputStream inputStream = this.con.getInputStreamRequest(resource);
            if (inputStream != null) {
                Session session = this.objectMapper.readValue(inputStream, Session.class);
                inputStream.close();
                this.con.setSession(session);
                this.user = new JEVisUserWSSession(this, new JEVisObjectWS(this, session.getUser()), session.getDisplayName());

                return true;
            } else {
                return false;
            }
        } catch (Exception ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    /**
     * @param keep {@code true} if the client stored the refresh token ("remember me"), then {@link #disconnect()}
     *             only revokes the access token
     */
    public void setKeepRefreshTokenOnDisconnect(boolean keep) {
        this.keepRefreshTokenOnDisconnect = keep;
    }

    /**
     * Signs out: revokes the access token and, unless it is kept for "remember me", the refresh token.
     */
    @Override
    public boolean disconnect() {
        HTTPConnection connection = this.con;
        if (connection == null || connection.getBearerToken() == null || !connection.getBearerToken().startsWith("jvs_")) {
            return true;
        }
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            if (!keepRefreshTokenOnDisconnect) {
                body.put("refreshToken", connection.getRefreshToken());
            }
            connection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "logout", this.objectMapper.writeValueAsString(body), true);
        } catch (Exception ex) {
            logger.warn("Logout failed: {}", ex.getMessage());
        }
        connection.setBearerToken(null);
        connection.setRefreshToken(null);
        return true;
    }

    @Override
    public boolean reconnect() {
        throw new UnsupportedOperationException("Not supported yet."); //To change body of generated methods, choose Tools | Templates.
    }

    @Override
    public JEVisInfo getInfo() {
        return this.info;
    }

    @Override
    public boolean isConnectionAlive() {
//        return true;

        try {
            if (isAliveConnection == null) {
                String resource = "api/rest/version";
                URL url = new URL(this.host + "/" + resource);
                isAliveConnection = (HttpURLConnection) url.openConnection();
                isAliveConnection.setConnectTimeout(25000);
                isAliveConnection.setReadTimeout(5000);
                isAliveConnection.setRequestMethod("GET");
            }


            logger.debug("HTTP request {}", isAliveConnection.getURL());

            isAliveConnection.connect();
            int responseCode = isAliveConnection.getResponseCode();
            //isAliveConnection.disconnect();

            return responseCode == HttpURLConnection.HTTP_OK;
        } catch (ProtocolException e) {
            logger.error(PrettyError.getJEVisLineFilter(e));
//            e.printStackTrace();
        } catch (MalformedURLException e) {
            logger.error(PrettyError.getJEVisLineFilter(e));
//            e.printStackTrace();
        } catch (IOException e) {
            logger.error(PrettyError.getJEVisLineFilter(e));
//            e.printStackTrace();
        }
        return false;
    }

    @Override
    public List<JEVisUnit> getUnits() {
        //TODo: implement
        return new ArrayList<>();
    }

    @Override
    public List<JEVisAttribute> getAttributes(long objectID) {
//        logger.debug("Get  getAttributes: {}", objectID);

        if (this.attributeCache.containsKey(objectID)) {
//            logger.warn("Attribute is not in cache: {}", objectID);
//            logger.error("Cache size: " + attributeCache);
            return this.attributeCache.get(objectID);
        } else {
            return getAttributesFromWS(objectID);
        }

    }

    @Override
    public List<JEVisType> getTypes(String className) throws JEVisException {
        return getJEVisClass(className).getTypes();
    }

    /** the answer of the last failed {@link #deleteObject} ("[403] AREA_DIRECTORY: …"), null after a success */
    private volatile String lastDeleteError;

    /**
     * @return the status and server text of the last failed {@link #deleteObject(long, boolean)} (e.g.
     * "[403] AREA_DIRECTORY: …"), null if the last delete worked or failed without an answer
     */
    public String getLastDeleteError() {
        return lastDeleteError;
    }

    @Override
    public boolean deleteObject(long objectID, boolean deleteForever) {
        try {
            logger.info("Delete: {}, {}", objectID, deleteForever);

            String resource = REQUEST.API_PATH_V1
                    + REQUEST.OBJECTS.PATH
                    + objectID;

            if (deleteForever) {
                resource += "?" + REQUEST.OBJECTS.OPTIONS.DELETE_FOREVER + "true";
            }

            JEVisObject object = getObject(objectID);
            if (object == null) {
                return false;
            }
            List<JEVisObject> parents = object.getParents();

            lastDeleteError = null;
            HttpURLConnection response = getHTTPConnection().getDeleteConnection(resource);
            if (response.getResponseCode() != HttpURLConnection.HTTP_OK) {
                String server = HTTPConnection.errorText(HTTPConnection.readErrorBody(response));
                lastDeleteError = "[" + response.getResponseCode() + "] " + server;
                logger.error("Delete of {} failed: {} {}", objectID, response.getResponseCode(), server);
                response.disconnect();
                return false;
            }
            Set<Long> affected = readIds(response);
            response.disconnect();
            if (affected.isEmpty()) {
                // older server without the list of deleted objects
                affected.add(objectID);
                for (JEVisObject child : getChildrenRecursive(object)) {
                    affected.add(child.getID());
                }
            }

            for (JEVisObject parent : parents) {
                removeRelationshipFromCache(objectID, parent.getID(), JEVisConstants.ObjectRelationship.PARENT);
            }

            if (deleteForever) {
                for (long id : affected) {
                    JEVisObject removed = this.objectCache.remove(id);
                    List<JEVisRelationship> rels = this.objectRelMapCache.remove(id);
                    if (rels != null) {
                        for (JEVisRelationship rel : rels) {
                            long other = rel.getStartID() == id ? rel.getEndID() : rel.getStartID();
                            List<JEVisRelationship> otherRels = this.objectRelMapCache.get(other);
                            if (otherRels != null) {
                                otherRels.remove(rel);
                            }
                        }
                    }
                    if (removed != null) {
                        this.attributeCache.remove(id);
                    }
                }
            } else {
                // same state as the server: the subtree is in the bin, the object remembers where it was
                DateTime now = new DateTime();
                String userName = currentUserName();
                for (long id : affected) {
                    JEVisObject deleted = this.objectCache.get(id);
                    if (deleted != null) {
                        deleted.setDeleteTS(now);
                        if (deleted instanceof JEVisObjectWS) {
                            ((JEVisObjectWS) deleted).setDeletedBy(userName);
                        }
                    }
                }
                for (JEVisObject parent : parents) {
                    addRelationshipToCache(objectID, parent.getID(), JEVisConstants.ObjectRelationship.DELETED_PARENT);
                }
            }

            for (JEVisObject parent : parents) {
                parent.notifyListeners(new JEVisEvent(parent, JEVisEvent.TYPE.OBJECT_CHILD_DELETED, object));
            }
            if (deleteForever) {
                object.notifyListeners(new JEVisEvent(object, JEVisEvent.TYPE.OBJECT_DELETE, object));
            } else {
                object.notifyListeners(new JEVisEvent(object, JEVisEvent.TYPE.OBJECT_DELETE_BIN, object));
            }
            return true;

        } catch (Exception ex) {
            logger.catching(ex);
            return false;
        }
    }

    /**
     * Restores an object from the recycle bin on the server and updates the caches. Listeners of the object get
     * {@link JEVisEvent.TYPE#OBJECT_RESTORED}, the new parent gets {@link JEVisEvent.TYPE#OBJECT_NEW_CHILD}.
     */
    @Override
    public JEVisObject restoreObject(JEVisObject object, JEVisObject targetParent) throws JEVisException {
        String resource = REQUEST.API_PATH_V1 + REQUEST.OBJECTS.PATH + object.getID() + "/restore";
        if (targetParent != null) {
            resource += "?parent=" + targetParent.getID();
        }
        HTTPConnection.HttpResult result;
        JsonObject json;
        try {
            result = this.con.postJson(resource, "", true);
            if (result.getCode() != HttpURLConnection.HTTP_OK) {
                throw new JEVisException(result.getBody() != null && !result.getBody().isEmpty()
                        ? result.getBody() : "Restore failed [" + result.getCode() + "]", result.getCode());
            }
            json = this.objectMapper.readValue(result.getBody(), JsonObject.class);
        } catch (IOException ex) {
            throw new JEVisException("Restore failed: " + ex.getMessage(), 500, ex);
        }

        List<JEVisObject> restored = new ArrayList<>();
        restored.add(object);
        for (JEVisObject child : getChildrenRecursive(object)) {
            if (child.getDeleteTS() != null) {
                restored.add(child);
            }
        }
        for (JEVisObject obj : restored) {
            obj.setDeleteTS(null);
        }
        if (object instanceof JEVisObjectWS) {
            ((JEVisObjectWS) object).update(json);
        }

        List<JEVisRelationship> rels = this.objectRelMapCache.getOrDefault(object.getID(), Collections.emptyList());
        for (JEVisRelationship rel : new ArrayList<>(rels)) {
            if (rel.getStartID() != object.getID()) {
                continue;
            }
            boolean oldPlace = rel.getType() == JEVisConstants.ObjectRelationship.DELETED_PARENT;
            if (targetParent != null && rel.getType() == JEVisConstants.ObjectRelationship.PARENT) {
                // taken out of a deleted folder
                JEVisObject parent = this.objectCache.get(rel.getEndID());
                oldPlace = parent != null && parent.getDeleteTS() != null;
            }
            if (oldPlace) {
                removeRelationshipFromCache(rel.getStartID(), rel.getEndID(), rel.getType());
            }
        }
        JEVisObject newParent = targetParent;
        if (newParent == null && json.getParent() > 0) {
            newParent = getObject(json.getParent());
        }
        if (newParent != null) {
            addRelationshipToCache(object.getID(), newParent.getID(), JEVisConstants.ObjectRelationship.PARENT);
        }

        object.notifyListeners(new JEVisEvent(object, JEVisEvent.TYPE.OBJECT_RESTORED, object));
        if (newParent != null) {
            newParent.notifyListeners(new JEVisEvent(newParent, JEVisEvent.TYPE.OBJECT_NEW_CHILD, object));
        }
        return object;
    }

    /**
     * Moves an object with {@code POST /objects?copy=<id>} (the server checks delete right on the object and create
     * right below the new parent, E10.0) and updates the caches. The old parent gets
     * {@link JEVisEvent.TYPE#OBJECT_CHILD_DELETED}, the new parent {@link JEVisEvent.TYPE#OBJECT_NEW_CHILD}.
     */
    @Override
    public JEVisObject moveObject(JEVisObject object, JEVisObject newParent) throws JEVisException {
        String resource = REQUEST.API_PATH_V1 + REQUEST.OBJECTS.PATH + "?copy=" + object.getID();
        JsonObject body = new JsonObject();
        body.setName(object.getName());
        body.setJevisClass(object.getJEVisClassName());
        body.setParent(newParent.getID());
        JsonObject json;
        try {
            HTTPConnection.HttpResult result = this.con.postJson(resource, this.objectMapper.writeValueAsString(body), true);
            if (result.getCode() != HttpURLConnection.HTTP_OK) {
                boolean rights = result.getCode() == HttpURLConnection.HTTP_UNAUTHORIZED || result.getCode() == HttpURLConnection.HTTP_FORBIDDEN;
                String server = HTTPConnection.errorText(result.getBody());
                throw new JEVisException((rights ? "Missing rights to move " + object.getName()
                        : "Move failed [" + result.getCode() + "]") + (server.isEmpty() ? "" : ": " + server), result.getCode());
            }
            json = this.objectMapper.readValue(result.getBody(), JsonObject.class);
        } catch (IOException ex) {
            throw new JEVisException("Move failed: " + ex.getMessage(), 500, ex);
        }

        List<JEVisObject> oldParents = new ArrayList<>();
        List<JEVisRelationship> rels = this.objectRelMapCache.getOrDefault(object.getID(), Collections.emptyList());
        for (JEVisRelationship rel : new ArrayList<>(rels)) {
            boolean parentRel = rel.getType() == JEVisConstants.ObjectRelationship.PARENT
                    || rel.getType() == JEVisConstants.ObjectRelationship.DELETED_PARENT;
            if (rel.getStartID() != object.getID() || !parentRel) {
                continue;
            }
            JEVisObject old = this.objectCache.get(rel.getEndID());
            if (old != null && rel.getType() == JEVisConstants.ObjectRelationship.PARENT) {
                oldParents.add(old);
            }
            removeRelationshipFromCache(rel.getStartID(), rel.getEndID(), rel.getType());
        }
        addRelationshipToCache(object.getID(), newParent.getID(), JEVisConstants.ObjectRelationship.PARENT);
        if (object instanceof JEVisObjectWS) {
            ((JEVisObjectWS) object).update(json);
        }
        for (JEVisObject old : oldParents) {
            old.notifyListeners(new JEVisEvent(old, JEVisEvent.TYPE.OBJECT_CHILD_DELETED, object));
        }
        newParent.notifyListeners(new JEVisEvent(newParent, JEVisEvent.TYPE.OBJECT_NEW_CHILD, object));
        object.notifyListeners(new JEVisEvent(object, JEVisEvent.TYPE.OBJECT_UPDATED, object));
        return object;
    }

    @Override
    public int emptyRecycleBin() throws JEVisException {
        String resource = REQUEST.API_PATH_V1 + REQUEST.OBJECTS.PATH + "deleted";
        try {
            HttpURLConnection response = getHTTPConnection().getDeleteConnection(resource);
            int code = response.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                response.disconnect();
                throw new JEVisException("Emptying the recycle bin failed [" + code + "]", code);
            }
            int count;
            try (InputStream in = response.getInputStream()) {
                count = this.objectMapper.readValue(in, Integer.class);
            }
            response.disconnect();

            for (JEVisObject deleted : getDeletedObjects()) {
                this.objectCache.remove(deleted.getID());
                List<JEVisRelationship> rels = this.objectRelMapCache.remove(deleted.getID());
                if (rels != null) {
                    for (JEVisRelationship rel : rels) {
                        long other = rel.getStartID() == deleted.getID() ? rel.getEndID() : rel.getStartID();
                        List<JEVisRelationship> otherRels = this.objectRelMapCache.get(other);
                        if (otherRels != null) {
                            otherRels.remove(rel);
                        }
                    }
                }
            }
            return count;
        } catch (IOException ex) {
            throw new JEVisException("Emptying the recycle bin failed: " + ex.getMessage(), 500, ex);
        }
    }

    /**
     * Name of the current user object, as the server shows it for "deleted by".
     */
    private String currentUserName() {
        if (this.user == null) {
            return null;
        }
        JEVisObject userObject = getObject(this.user.getUserID());
        return userObject != null ? userObject.getName() : this.user.getAccountName();
    }

    private Set<Long> readIds(HttpURLConnection response) {
        Set<Long> ids = new LinkedHashSet<>();
        try (InputStream in = response.getInputStream()) {
            Long[] values = this.objectMapper.readValue(in, Long[].class);
            ids.addAll(Arrays.asList(values));
        } catch (Exception ex) {
            logger.debug("No list of deleted objects in the response: {}", ex.getMessage());
        }
        return ids;
    }

    private List<JEVisObject> getChildrenRecursive(JEVisObject object) throws JEVisException {
        List<JEVisObject> result = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        Deque<JEVisObject> queue = new ArrayDeque<>();
        queue.add(object);
        visited.add(object.getID());
        while (!queue.isEmpty()) {
            for (JEVisObject child : queue.poll().getChildren()) {
                if (visited.add(child.getID())) {
                    result.add(child);
                    queue.add(child);
                }
            }
        }
        return result;
    }

    private void addRelationshipToCache(long startID, long endID, int type) {
        getRelationships();
        JsonRelationship json = new JsonRelationship();
        json.setFrom(startID);
        json.setTo(endID);
        json.setType(type);
        JEVisRelationship rel = new JEVisRelationshipWS(this, json);
        this.objectRelMapCache.computeIfAbsent(startID, k -> new CopyOnWriteArrayList<>()).add(rel);
        this.objectRelMapCache.computeIfAbsent(endID, k -> new CopyOnWriteArrayList<>()).add(rel);
    }

    @Override
    public boolean deleteClass(String jclass) {
        try {
            deleteClassOrThrow(jclass);
            return true;
        } catch (Exception ex) {
            logger.error("Could not delete class '{}': {}", jclass, ex.getMessage());
            return false;
        }
    }

    /**
     * Deletes a class on the server (Sys Admins only). The web service refuses this while other
     * classes inherit from it or objects of the class exist.
     *
     * @throws JEVisException with the message of the web service if the class could not be deleted
     */
    public void deleteClassOrThrow(String jclass) throws JEVisException {
        logger.debug("Delete: {}", jclass);

        String resource = REQUEST.API_PATH_V1
                + REQUEST.CLASSES.PATH
                + jclass;

        HttpURLConnection conn = null;
        try {
            conn = getHTTPConnection().getDeleteConnection(resource);
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                String message = "";
                InputStream error = conn.getErrorStream();
                if (error != null) {
                    try (InputStream in = error) {
                        message = org.apache.commons.io.IOUtils.toString(in, java.nio.charset.StandardCharsets.UTF_8).trim();
                    }
                }
                throw new JEVisException(message.isEmpty() ? "HTTP " + code : message, code);
            }
        } catch (IOException ex) {
            throw new JEVisException("Could not delete the class '" + jclass + "': " + ex.getMessage(), 500, ex);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        this.classCache.remove(jclass);
        reloadClasses();
    }

    @Override
    public boolean deleteRelationship(Long fromObject, Long toObject, int type) {
        try {
            logger.debug("Delete: '{}' -> '{}' type:{}", fromObject, toObject, type);


            String resource = REQUEST.API_PATH_V1
                    + REQUEST.RELATIONSHIPS.PATH
                    + "?"
                    + REQUEST.RELATIONSHIPS.OPTIONS.FROM + fromObject
                    + "&"
                    + REQUEST.RELATIONSHIPS.OPTIONS.TO + toObject
                    + "&"
                    + REQUEST.RELATIONSHIPS.OPTIONS.TYPE + type;

            HttpURLConnection conn = getHTTPConnection().getDeleteConnection(resource);

            if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                removeRelationshipFromCache(fromObject, toObject, type);
            } else {
                logger.error("Error while deleting Relationship {}", conn.getResponseCode());
            }

            boolean response = conn.getResponseCode() == HttpURLConnection.HTTP_OK;
            conn.disconnect();
            return response;

        } catch (Exception ex) {
            logger.catching(ex);
            return false;
        }
    }

    /**
     * Deletes a class relationship and saves the start class (the web service also removes it
     * from the file of the end class).
     *
     * @return {@code false} if the start class does not exist or could not be saved
     */
    @Override
    public boolean deleteClassRelationship(String fromClass, String toClass, int type) {
        try {
            JEVisClass start = getJEVisClass(fromClass);
            if (start == null) {
                return false;
            }
            start.deleteRelationship(buildClassRelationshipLocal(fromClass, toClass, type));
            start.commit();
            return true;
        } catch (Exception ex) {
            logger.error("Could not delete class relationship {} -> {} ({})", fromClass, toClass, type, ex);
            return false;
        }
    }

    private JEVisClassRelationship buildClassRelationshipLocal(String fromClass, String toClass, int type) {
        JsonClassRelationship json = new JsonClassRelationship();
        json.setStart(fromClass);
        json.setEnd(toClass);
        json.setType(type);
        return new JEVisClassRelationshipWS(this, json);
    }

    @Override
    public void preload() {
        if (this.hasPreloaded) return;

        try {
            logger.info("Start preload");
            Benchmark benchmark = new Benchmark();
            getJEVisClasses();
            benchmark.printBenchmarkDetail("Preload - Classes");
            Optimization.getInstance().printStatistics();
            /**
             * removed until integration of class icon cache
             */
            //getClassIcon();
            //benchmark.printBenchmarkDetail("Preload - Icons");
            //Optimization.getInstance().printStatistics();


            this.getRelationships();

            if (!this.objectCache.isEmpty()) {
                this.objectNullCache.clear();
                this.objectCache.clear();
            }
            getObjects();
            benchmark.printBenchmarkDetail("Preload - Objects");
            Optimization.getInstance().printStatistics();

            if (!this.attributeCache.isEmpty()) this.attributeCache.clear();
            getAttributes();
            benchmark.printBenchmarkDetail("Preload - Attributes");
            Optimization.getInstance().printStatistics();
            logger.info("preload Done");
            this.hasPreloaded = true;
        } catch (Exception ex) {
            logger.error("Error while preloading data source", ex);
        }
    }

    /**
     * Performs a full cache reload: clears all in-memory caches, then re-fetches relationships,
     * objects, and attributes from the server in sequence.
     *
     * <p>This is the heaviest refresh operation. Prefer targeted reloads
     * ({@link #reloadAttribute(JEVisAttribute)}, {@link #reloadObject(JEVisObject)}) when only a
     * subset of data has changed.
     */
    @Override
    public void reloadObjects() {

        try {
            logger.info("Start reload");
            Benchmark benchmark = new Benchmark();

            this.objectNullCache.clear();
            this.objectRelMapCache.clear();
            this.deletedObjectLoaded = false;
            this.objectCache.clear();
            this.attributeCache.clear();

            this.allAttributesPreloaded = false;
            this.objectLoaded = false;
            this.orLoaded = false;
            this.hasPreloaded = false;

            System.gc();
            Optimization.getInstance().clearCache();

            benchmark.printBenchmarkDetail("Reload - Cleared Cache");

            this.getRelationships();

            benchmark.printBenchmarkDetail("Reload - Relationships");

            if (!this.objectCache.isEmpty()) {
                this.objectNullCache.clear();
                this.objectCache.clear();
            }
            getObjects();
            benchmark.printBenchmarkDetail("Reload - Objects");
            Optimization.getInstance().printStatistics();

            if (!this.attributeCache.isEmpty()) this.attributeCache.clear();
            getAttributes();
            benchmark.printBenchmarkDetail("Reload - Attributes");
            System.gc();
            Optimization.getInstance().printStatistics();
            logger.info("Reload Done");
            this.hasPreloaded = true;
        } catch (Exception ex) {
            logger.error("Error while preloading data source", ex);
        }
    }

    @Override
    public void reloadAttributes() throws JEVisException {
        logger.debug("Complete attribute reload");
//        attributeCache.clear();
        this.allAttributesPreloaded = false;
    }

    @Override
    public void reloadAttribute(JEVisAttribute attribute) {
        try {
            if (attribute == null) {
                return;
            }
            logger.debug("Reload Attribute: {}", attribute);
            getAttributesFromWS(attribute.getObjectID());
        } catch (Exception ex) {
            logger.error("Error, can not reload attribute", ex);
        }
    }

    @Override
    public void reloadAttribute(JEVisObject object) {
        try {
            if (object != null) {
                logger.debug("Reload Attribute: {}", object);
                getAttributesFromWS(object.getID());
            } else {
                logger.error("Error trying to reload null object");
            }

        } catch (Exception ex) {
            logger.error("Error, can not reload attribute: {}", ex, ex);
        }
    }

    @Override
    public void reloadObject(JEVisObject object) {
        JEVisObject newObj = getObjectWS(object.getID());
    }

    /**
     * Clears all in-memory caches and resets all loaded flags without fetching new data.
     *
     * <p>After this call, the next access to any data (objects, relationships, attributes,
     * classes) will trigger a fresh server request. Note that the class cache is intentionally
     * not cleared (commented out) because class definitions rarely change at runtime.
     */
    @Override
    public void clearCache() {
//        classCache.clear();

        this.objectNullCache.clear();
        this.objectRelMapCache.clear();
//        this.objectRelCache.clear();
        this.objectCache.clear();
        this.deletedObjectLoaded = false;
        this.attributeCache.clear();

        this.allAttributesPreloaded = false;
        this.classLoaded = false;
        this.objectLoaded = false;
        this.orLoaded = false;
        this.hasPreloaded = false;

        System.gc();
        Optimization.getInstance().clearCache();
    }

    @Override
    public void updateAccessControl() {
        logger.debug("updateAccessControl");
        String resource = HTTPConnection.API_PATH_V1 + HTTPConnection.RESOURCE_ACCESSCONTROL + "/update";
        try {
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            if (inputStream != null) {
                inputStream.close();
            }
        } catch (IOException ex) {
            logger.error("IO exception while updating access control: {}", ex.getMessage());
        } catch (Exception ex) {
            logger.error("Unexpected exception while updating access control: {}", ex.getMessage());
        }
    }

    private boolean parentIsInList(List<JEVisObject> list, JEVisObject obj) {

        try {
            for (JEVisObject jeVisObject : obj.getParents()) {
                if (list.contains(obj.getParent())) {
                    return true;
                }
                return parentIsInList(list, jeVisObject);
            }
        } catch (JEVisException jex) {

        }
        return false;
    }

    public List<JEVisType> getTypes(JEVisClassWS jclass) {

        try {
            String resource = HTTPConnection.API_PATH_V1
                    + HTTPConnection.RESOURCE_CLASSES + "/" + jclass.getName()
                    + "/" + HTTPConnection.RESOURCE_TYPES;

            InputStream inputStream = this.con.getInputStreamRequest(resource);
            JsonType[] jsons = this.objectMapper.readValue(inputStream, JsonType[].class);
            inputStream.close();

            List<JEVisType> types = new ArrayList<>();
            for (JsonType type : jsons) {
//                logger.trace("Type: {}", type);
                types.add(new JEVisTypeWS(this, type, jclass.getName()));
            }

            return types;

        } catch (ProtocolException ex) {
            logger.error(ex);
            //TODO: throw excption?! so the other function can handel it?
        } catch (IOException ex) {
            logger.error(ex);
        } catch (InterruptedException e) {
            logger.error(e);
        }
        return new ArrayList<>();
    }

    /**
     * Returns the installed version of the JEVisControlCenter on the server.
     *
     * @return Version of jecc. 0 if no version is set or unreachable.
     */
    public String getJEVisCCVersion() {
        String resource = "jecc/version";
        String version = "0";
        try {
            StringBuffer stringBuffer = this.con.getRequest(resource);
            version = stringBuffer.toString();
            logger.info("Version: {}", version);
        } catch (SSLHandshakeException sslex) {
            logger.error("SSl Exception: ", sslex);
        } catch (Exception ex) {
            logger.error(ex);
            ex.printStackTrace();
        }

        return version;
    }

    private void updateObject(JsonObject jsonObj) {
        JEVisObjectWS newObject = new JEVisObjectWS(this, jsonObj);
        this.objectCache.put(newObject.getID(), newObject);

    }

    /**
     * Updates a cached object in place (tree items keep their listeners) or adds it to the cache.
     */
    private void mergeObject(JsonObject jsonObj) {
        JEVisObject cached = this.objectCache.get(jsonObj.getId());
        if (cached instanceof JEVisObjectWS) {
            ((JEVisObjectWS) cached).update(jsonObj);
        } else {
            this.objectCache.put(jsonObj.getId(), new JEVisObjectWS(this, jsonObj));
        }
        this.objectNullCache.remove(jsonObj.getId());
    }

    public void getObjectsWS(boolean includeDeleted) {
        logger.trace("Get ALL ObjectsWS");
        //TODO: throw exception?! so the other function can handle it?
        Benchmark benchmark = new Benchmark();
        String resource = HTTPConnection.API_PATH_V1
                + REQUEST.OBJECTS.PATH
                + "?" + REQUEST.OBJECTS.OPTIONS.INCLUDE_RELATIONSHIPS + "false"
                + "&" + REQUEST.OBJECTS.OPTIONS.DELETED + includeDeleted
                + "&" + REQUEST.OBJECTS.OPTIONS.ONLY_ROOT + "false";
        List<JsonObject> jsonObjects = new ArrayList<>();
        try {
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            jsonObjects = Arrays.asList(this.objectMapper.readValue(inputStream, JsonObject[].class));
            inputStream.close();
        } catch (JsonParseException ex) {
            logger.error("Json parse exception. Error getting all objects. ", ex);
        } catch (JsonMappingException ex) {
            logger.error("Json mapping exception. Error getting all objects. ", ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error getting all objects. ", ex);
        } catch (InterruptedException e) {
            logger.error("Interrupted exception. Error getting all objects. ", e);
        }

        benchmark.printBechmark("reading object input stream done");
        logger.debug("JsonObject.count: {}", jsonObjects.size());
        jsonObjects.forEach(jsonObject -> {
            try {
                updateObject(jsonObject);
            } catch (Exception ex) {
                logger.error("Error while parsing object: {}", ex.getMessage());
            }
        });
        benchmark.printBechmark("updating object cache done for " + jsonObjects.size() + " objects");
    }

    public void getDeletedObjectsWS() {
        logger.trace("Get ALL DeletedObjectsWS");
        //TODO: throw exception?! so the other function can handle it?
        Benchmark benchmark = new Benchmark();
        String resource = HTTPConnection.API_PATH_V1
                + REQUEST.OBJECTS.PATH
                + "?" + REQUEST.OBJECTS.OPTIONS.INCLUDE_RELATIONSHIPS + "false"
                + "&" + REQUEST.OBJECTS.OPTIONS.ONLY_DELETED + "true";
        List<JsonObject> jsonObjects = new ArrayList<>();
        try {
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            jsonObjects = Arrays.asList(this.objectMapper.readValue(inputStream, JsonObject[].class));
            inputStream.close();
        } catch (JsonParseException ex) {
            logger.error("Json parse exception. Error getting all objects. ", ex);
        } catch (JsonMappingException ex) {
            logger.error("Json mapping exception. Error getting all objects. ", ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error getting all objects. ", ex);
        } catch (InterruptedException e) {
            logger.error("Interrupted exception. Error getting all objects. ", e);
        }

        benchmark.printBechmark("reading deleted object input stream done");
        logger.debug("JsonObject.count: {}", jsonObjects.size());
        jsonObjects.forEach(jsonObject -> {
            try {
                // older servers ignore onlyDeleted and send all objects
                if (jsonObject.getDeleteTS() != null) {
                    mergeObject(jsonObject);
                }
            } catch (Exception ex) {
                logger.error("Error while parsing object: {}", ex.getMessage());
            }
        });
        benchmark.printBechmark("updating deleted object cache done for " + jsonObjects.size() + " objects");
    }

    /**
     * Flattens the per-object relationship map into a deduplicated list.
     *
     * <p>Each relationship is stored in two per-object lists (once for the start object,
     * once for the end object). An {@link java.util.IdentityHashMap} is used for O(1)
     * deduplication by object identity, avoiding the overhead of {@code .distinct()} on a
     * stream.
     *
     * @return a flat, deduplicated list of all cached relationships
     */
    private List<JEVisRelationship> relationshipMapToList() {
        IdentityHashMap<JEVisRelationship, Object> seen = new IdentityHashMap<>();
        for (List<JEVisRelationship> rels : this.objectRelMapCache.values()) {
            for (JEVisRelationship rel : rels) {
                seen.put(rel, Boolean.TRUE);
            }
        }
        return new ArrayList<>(seen.keySet());
    }

    public void reloadRelationships(long id) {
        logger.debug("getAllRelationships");
        String resource = HTTPConnection.API_PATH_V1
                + REQUEST.RELATIONSHIPS.PATH
                + id;
        try {
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            List<JsonRelationship> jsons = new ArrayList<>(Arrays.asList(this.objectMapper.readValue(inputStream, JsonRelationship[].class)));
            inputStream.close();
            List<JEVisRelationship> rels = new ArrayList<>();


            for (JsonRelationship re : jsons) {
                rels.add(new JEVisRelationshipWS(JEVisDataSourceWS.this, re));
            }

            for (JEVisRelationship re : rels) {
                long startID = re.getStartID();
                long endID = re.getEndID();

                if (!this.objectRelMapCache.containsKey(startID)) {
                    this.objectRelMapCache.put(startID, new CopyOnWriteArrayList<>());
                }

                if (!this.objectRelMapCache.containsKey(endID)) {
                    this.objectRelMapCache.put(endID, new CopyOnWriteArrayList<>());
                }

                /* skip relationships that are already cached, e.g. when the other end was loaded before */
                if (containsRelationship(this.objectRelMapCache.get(startID), re)) {
                    continue;
                }
                this.objectRelMapCache.get(startID).add(re);
                this.objectRelMapCache.get(endID).add(re);
            }

        } catch (JsonParseException e) {
            logger.error("Json parse exception. Error reloading relationship for {}", id, e);
        } catch (JsonMappingException e) {
            logger.error("Json mapping exception. Error reloading relationship for {}", id, e);
        } catch (IOException e) {
            logger.error("IO exception. Error reloading relationship for {}", id, e);
        } catch (InterruptedException e) {
            logger.error("Interrupted exception. Error reloading relationship for {}", id, e);
        } catch (JEVisException e) {
            logger.error("Error reloading relationship for {}", id, e);
        }
    }

    private static boolean containsRelationship(List<JEVisRelationship> list, JEVisRelationship rel) throws JEVisException {
        for (JEVisRelationship r : list) {
            if (r.getStartID() == rel.getStartID() && r.getEndID() == rel.getEndID() && r.getType() == rel.getType()) {
                return true;
            }
        }
        return false;
    }

    private void removeRelationshipFromCache(long startID, long endID, int type) {
        getRelationships();
        List<JEVisRelationship> startRels = this.objectRelMapCache.get(startID);
        List<JEVisRelationship> endRels = this.objectRelMapCache.get(endID);

        try {
            for (JEVisRelationship rel : startRels) {
                if (rel.getStartID() == startID && rel.getEndID() == endID && rel.getType() == type) {
                    startRels.remove(rel);
                    break;
                }
            }

            for (JEVisRelationship rel : endRels) {
                if (rel.getStartID() == startID && rel.getEndID() == endID && rel.getType() == type) {
                    endRels.remove(rel);
                    break;
                }
            }

//            /**
//             * Workaround, i guess we dont want the relationship list but only the map but its there and in use
//             */
//            List<JEVisRelationship> all = getRelationships();
//            for (JEVisRelationship rel : getRelationships()) {
//                if (rel.getStartID() == startID && rel.getEndID() == endID && rel.getType() == type) {
//                    all.remove(rel);
//                    break;
//                }
//            }

        } catch (Exception ex) {
            logger.error(ex);
        }
    }

    public List<JEVisRelationship> getRelationshipsWS() {
        logger.debug("Get ALL RelationshipsWS");
        //TODO: throw excption?! so the other function can handle it?
        List<JEVisRelationship> relationships = Collections.synchronizedList(new ArrayList<>());
        List<JsonRelationship> jsons = new ArrayList<>();
        try {

            String resource = HTTPConnection.API_PATH_V1
                    + REQUEST.RELATIONSHIPS.PATH;
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            jsons = new ArrayList<>(Arrays.asList(this.objectMapper.readValue(inputStream, JsonRelationship[].class)));
            inputStream.close();
        } catch (JsonParseException ex) {
            logger.error("Json parse exception. Error getting relationships. ", ex);
        } catch (JsonMappingException ex) {
            logger.error("Json mapping exception. Error getting relationships. ", ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error getting relationships. ", ex);
        } catch (InterruptedException e) {
            logger.error("Interrupted exception. Error getting relationships. ", e);
        }

        for (JsonRelationship jsonRelationship : jsons) {
            try {
                relationships.add(new JEVisRelationshipWS(JEVisDataSourceWS.this, jsonRelationship));

            } catch (Exception ex) {
                logger.error("Error in Relationship: {}", ex.getMessage());
            }
        }

        return relationships;
    }

    private List<JEVisAttribute> getAttributesFromWS(long objectID) {
        logger.debug("Get attribute from Webservice: {}", objectID);
        List<JEVisAttribute> attributes = new ArrayList<>();

//        StringBuffer response = new StringBuffer();
        try {
            String resource = REQUEST.API_PATH_V1
                    + REQUEST.OBJECTS.PATH
                    + objectID + "/"
                    + REQUEST.OBJECTS.ATTRIBUTES.PATH;
//                    + "?" + REQUEST.OBJECTS.OPTIONS.INCLUDE_RELATIONSHIPS;
//            response = this.con.getRequest(resource);
//

            InputStream inputStream = this.con.getInputStreamRequest(resource);
            if (inputStream != null) {
                JsonAttribute[] jsons = this.objectMapper.readValue(inputStream, JsonAttribute[].class);
                inputStream.close();
                for (JsonAttribute att : jsons) {
                    try {
                        attributes.add(updateAttributeCache(att));
                    } catch (Exception ex) {
                        logger.error(ex);
                    }
                }
                fixMissingAttributes(getObject(objectID), attributes);
            } else {
                logger.warn("Could not get attributes for object with id {}", objectID);
            }
        } catch (Exception ex) {
            logger.error(ex);
        }

        return attributes;

    }

    private void fixMissingAttributes(JEVisObject object, List<JEVisAttribute> attributes) {
        try {
            if (object != null) {
                JEVisClass oClass = object.getJEVisClass();

                if (oClass != null && oClass.getTypes() != null) {
                    oClass.getTypes().forEach(jeVisType -> {
                        boolean exists = false;
                        try {
                            for (JEVisAttribute att : attributes) {
                                if (att.getName().equals(jeVisType.getName())) exists = true;
                            }
                            if (!exists) {
                                JsonAttribute json = new JsonAttribute();
                                json.setObjectID(object.getID());
                                json.setType(jeVisType.getName());
                                json.setPrimitiveType(jeVisType.getPrimitiveType());
                                json.setSampleCount(0);

                                JEVisAttribute newAttribute = new JEVisAttributeWS(this, json);
                                attributes.add(newAttribute);
                            }
                        } catch (Exception ex) {
                            logger.error(ex);
                        }

                    });
                }
            }
        } catch (Exception ex) {
            logger.error(ex);
        }
    }

    private JEVisAttribute updateAttributeCache(JsonAttribute jSonAttribute) {
        List<JEVisAttribute> list = this.attributeCache.computeIfAbsent(jSonAttribute.getObjectID(), k -> new CopyOnWriteArrayList<>());
        for (JEVisAttribute att : list) {
            if (att.getName().equals(jSonAttribute.getType())) {
                ((JEVisAttributeWS) att).update(jSonAttribute);
                logger.debug("Update existing att: {}.{}", jSonAttribute.getObjectID(), jSonAttribute.getType());
                return att;
            }
        }

        JEVisAttributeWS newAttribute = new JEVisAttributeWS(this, jSonAttribute);
        list.add(newAttribute);

        return newAttribute;
    }

    private void removeObjectFromRelationshipsCache(long objectID) {
        for (Map.Entry<Long, List<JEVisRelationship>> entry : objectRelMapCache.entrySet()) {
            List<JEVisRelationship> jeVisRelationships = entry.getValue();
            List<JEVisRelationship> toDelete = new ArrayList<>();
            for (JEVisRelationship jeVisRelationship : jeVisRelationships) {
                if (jeVisRelationship.getStartID() == objectID || jeVisRelationship.getEndID() == objectID) {
                    toDelete.add(jeVisRelationship);
                }
            }


            if (!toDelete.isEmpty()) jeVisRelationships.removeAll(toDelete);
        }
        if (objectRelMapCache.contains(objectID)) objectRelMapCache.remove(objectID);

    }

    private void removeObjectFromCache(long objectID) {
        try {

            JEVisObject object = this.objectCache.get(objectID);
            if (object != null) {
                List<Long> ids = new ArrayList<>();
                for (JEVisObject c : object.getChildren()) {
                    ids.add(c.getID());
                }
                for (Long id : ids) {
                    removeObjectFromCache(id);
                }

                this.objectCache.remove(objectID);
                removeObjectFromRelationshipsCache(objectID);
            }

            //reloadRelationships();//save but takes  a lot of time

        } catch (JEVisException | NullPointerException ne) {
            logger.error(ne);
        }

    }

    public synchronized void reloadRelationships() {
        logger.debug("reloadRelationships()");
        this.orLoaded = false;
        if (this.user != null) {
            this.user.reload();
        }
    }

    public JEVisObject buildObject(long parentID, String jclass, String name) throws JEVisException {
        logger.error("ds.buildObject: {} {} {}", parentID, jclass, name);
        Benchmark bm = new Benchmark();
        JEVisObject parent = getObject(parentID);
        JEVisClass newObjClass = getJEVisClass(jclass);
        JEVisObject newObj = parent.buildObject(name, newObjClass);
//        newObj.commit();
//
//        parent.notifyListeners(new JEVisEvent(parent, JEVisEvent.TYPE.OBJECT_NEW_CHILD, newObj));

        bm.printBechmark("done building object");
        return newObj;
    }

    public synchronized HTTPConnection getHTTPConnection() {
        return this.con;
    }

    public List<JEVisSample> getSamples(JEVisAttribute att, DateTime from, DateTime until, boolean customWorkDay, String aggregationPeriod, String manipulationMode, String timeZone) {
        logger.debug("Get  getSamples: {} {}-{} with aggregation {}, manipulation {} and in Timezone {}", att.getName(), from, until, aggregationPeriod, manipulationMode, timeZone);

        List<JEVisSample> samples = new ArrayList<>();
        String resource = REQUEST.API_PATH_V1
                + REQUEST.OBJECTS.PATH
                + att.getObjectID() + "/"
                + REQUEST.OBJECTS.ATTRIBUTES.PATH
                + att.getName() + "/"
                + REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.PATH;

        boolean isfirst = true;
        if (from != null) {

            resource += "?" + REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.FROM + HTTPConnection.FMT.print(from);
            isfirst = false;
        }
        if (until != null) {
            if (!isfirst) {
                resource += "&";
            } else {
                resource += "?";
            }
            resource += REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.UNTIL + HTTPConnection.FMT.print(until);
        }

        if (from != null && aggregationPeriod != null && manipulationMode != null && timeZone != null) {
            resource += "&";
            resource += REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.customWorkDay + customWorkDay;
            resource += "&";
            resource += REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.aggregationPeriod + aggregationPeriod;
            resource += "&";
            resource += REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.manipulationMode + manipulationMode;
            resource += "&";
            resource += REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.timeZone + timeZone;
        }

        List<JsonSample> jsons = new ArrayList<>();
        try {
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            if (inputStream != null) {
                jsons = new ArrayList<>(Arrays.asList(this.objectMapper.readValue(inputStream, JsonSample[].class)));
                inputStream.close();
            } else {
                throw new IOException("Sample response stream is null");
            }
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Illegal argument while loading samples for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
        } catch (JsonParseException ex) {
            throw new IllegalStateException("Invalid sample JSON for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
        } catch (JsonMappingException ex) {
            throw new IllegalStateException("Could not map samples for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
        } catch (IOException ex) {
            throw new IllegalStateException("I/O error while loading samples for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while loading samples for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", e);
        }

        for (JsonSample sample : jsons) {
            try {
                samples.add(new JEVisSampleWS(this, sample, att));
            } catch (Exception ex) {
                throw new IllegalStateException("Could not parse sample " + sample + " for object "
                        + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
            }
        }

        return samples;
    }

    /**
     * Path of the correction history of an attribute (R11): {@code objects/{id}/attributes/{att}/history?from=&until=};
     * an open bound is left out.
     */
    public static String sampleHistoryResource(long objectID, String attribute, DateTime from, DateTime until) {
        StringBuilder sb = new StringBuilder(REQUEST.API_PATH_V1)
                .append(REQUEST.OBJECTS.PATH).append(objectID).append('/')
                .append(REQUEST.OBJECTS.ATTRIBUTES.PATH).append(CorrectionContext.encode(attribute)).append('/')
                .append("history");
        if (from != null) {
            sb.append('?').append(REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.FROM).append(HTTPConnection.FMT.print(from));
        }
        if (until != null) {
            sb.append(from != null ? '&' : '?').append(REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.UNTIL).append(HTTPConnection.FMT.print(until));
        }
        return sb.toString();
    }

    /**
     * The correction history of an attribute (R11, docs/CORRECTIONS.md): overwritten and deleted values with user,
     * time and reason, for sample time stamps between {@code from} and {@code until} (null = open). An empty list when
     * the server has no history (older server) or the user may not read the row.
     */
    public List<SampleHistoryEntry> getSampleHistory(long objectID, String attribute, DateTime from, DateTime until) {
        String resource = sampleHistoryResource(objectID, attribute, from, until);
        try {
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            if (inputStream == null) return new ArrayList<>();
            try (InputStream in = inputStream) {
                return new ArrayList<>(Arrays.asList(this.objectMapper.readValue(in, SampleHistoryEntry[].class)));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new ArrayList<>();
        } catch (Exception ex) {
            logger.warn("Could not load the correction history of {}:{}: {}", objectID, attribute, ex.getMessage());
            return new ArrayList<>();
        }
    }

    public List<JEVisSample> getSamples(JEVisAttribute att, DateTime from, DateTime until) {
        logger.debug("Get  getSamples: {} {}-{}", att.getName(), from, until);

        List<JEVisSample> samples = new ArrayList<>();
        String resource = REQUEST.API_PATH_V1
                + REQUEST.OBJECTS.PATH
                + att.getObjectID() + "/"
                + REQUEST.OBJECTS.ATTRIBUTES.PATH
                + att.getName() + "/"
                + REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.PATH;

        boolean isfirst = true;
        if (from != null) {

            resource += "?" + REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.FROM + HTTPConnection.FMT.print(from);
            isfirst = false;
        }
        if (until != null) {
            if (!isfirst) {
                resource += "&";
            } else {
                resource += "?";
            }
            resource += REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.UNTIL + HTTPConnection.FMT.print(until);
        }
        String prefix = "&";
        if (!resource.contains("?")) {
            prefix = "?";
        }
        resource += prefix + REQUEST.OBJECTS.ATTRIBUTES.SAMPLES.OPTIONS.LIMIT + "=" + SAMPLE_REQUEST_SIZE;

        List<JsonSample> jsons = new ArrayList<>();
        try {
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            if (inputStream != null) {
                jsons = new ArrayList<>(Arrays.asList(this.objectMapper.readValue(inputStream, JsonSample[].class)));
                inputStream.close();
            } else {
                throw new IOException("Sample response stream is null");
            }
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Illegal argument while loading samples for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
        } catch (JsonParseException ex) {
            throw new IllegalStateException("Invalid sample JSON for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
        } catch (JsonMappingException ex) {
            throw new IllegalStateException("Could not map samples for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
        } catch (IOException ex) {
            throw new IllegalStateException("I/O error while loading samples for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while loading samples for object "
                    + att.getObjectID() + " attribute '" + att.getName() + "'", e);
        }

        for (JsonSample sample : jsons) {
            try {
                samples.add(new JEVisSampleWS(this, sample, att));
            } catch (Exception ex) {
                throw new IllegalStateException("Could not parse sample " + sample + " for object "
                        + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
            }
        }

        if (!samples.isEmpty() && samples.size() == SAMPLE_REQUEST_SIZE) {
            JEVisSample lastInList = samples.get(samples.size() - 1);
            try {
                List<JEVisSample> nextList = getSamples(att, lastInList.getTimestamp().plus(Duration.standardSeconds(1)), until);
                logger.debug("Add additional samples: {}", nextList.size());
                samples.addAll(nextList);
            } catch (Exception ex) {
                throw new IllegalStateException("Could not load the next sample page for object "
                        + att.getObjectID() + " attribute '" + att.getName() + "'", ex);
            }
        }

        //logger.error("GetSamples: {} total: {} from/until {}....{}",att,samples.size(),from,until);
        return samples;
    }

    /**
     * Loads all classes from the server again; classes which no longer exist are removed from
     * the cache.
     */
    public void reloadClasses() {
        List<JEVisClass> classes = getJEVisClassesWS();
        if (classes.isEmpty()) {
            /* request failed, keep the cache */
            return;
        }
        Set<String> names = new HashSet<>();
        for (JEVisClass jclass : classes) {
            try {
                names.add(jclass.getName());
                this.classCache.put(jclass.getName(), jclass);
            } catch (Exception ex) {
                logger.error("Error in class {}", jclass, ex);
            }
        }
        this.classCache.keySet().retainAll(names);
        this.classLoaded = true;
    }

    public List<JEVisObject> getRootObjectsWS() {

        try {
            String resource = HTTPConnection.API_PATH_V1 + HTTPConnection.RESOURCE_OBJECTS + "?root=true";
            List<JEVisObject> objs = new ArrayList<>();
//            StringBuffer response = this.con.getRequest(resource);
//
//            //TODO: make an exception handling
//            if (response == null) {
//                return objs;
//            }
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            JsonObject[] jsons = this.objectMapper.readValue(inputStream, JsonObject[].class);
            inputStream.close();
//            Type listType = new TypeToken<List<JsonObject>>() {
//            }.getType();
//            List<JsonObject> jsons = this.gson.fromJson(response.toString(), listType);

            for (JsonObject jobj : jsons) {
                try {
                    objs.add(new JEVisObjectWS(this, jobj));
                } catch (Exception ex) {

                }

            }

            return objs;

        } catch (ProtocolException ex) {
            logger.fatal(ex);
        } catch (IOException ex) {
            logger.fatal(ex);
        } catch (InterruptedException e) {
            logger.fatal(e);
        }
        return new ArrayList<>();
    }

    public List<JEVisObject> getObjectsWS(JEVisClass jevisClass, boolean addheirs) throws JEVisException {

        try {
            String resource = HTTPConnection.API_PATH_V1 + HTTPConnection.RESOURCE_OBJECTS + "?root=false&class=" + jevisClass.getName();
            if (addheirs) {
                resource += "&inherit=true";
            }

            List<JEVisObject> objs = new ArrayList<>();
//            StringBuffer response = this.con.getRequest(resource);
//
//            //TODO: make an exception handling
//            if (response == null) {
//                return objs;
//            }

            InputStream inputStream = this.con.getInputStreamRequest(resource);
            JsonObject[] jsons = this.objectMapper.readValue(inputStream, JsonObject[].class);
            inputStream.close();

            for (JsonObject jobj : jsons) {
                try {
                    objs.add(new JEVisObjectWS(this, jobj));
                } catch (Exception ex) {
                    logger.error(ex);
                }

            }

            return objs;

        } catch (ProtocolException ex) {
            logger.fatal(ex);
        } catch (IOException ex) {
            logger.fatal(ex);
        } catch (InterruptedException e) {
            logger.fatal(e);
        }
        return new ArrayList<>();
    }

    /**
     * @param jclass
     * @return
     */
    public BufferedImage getClassIcon(String jclass) {
        String resource = REQUEST.API_PATH_V1 + REQUEST.CLASS_ICONS.PATH;
        try {

            String tmpdir = System.getProperty("java.io.tmpdir");
            File zipDir = new File(tmpdir + "/JEVisCC/");

            ClassIconHandler cih = new ClassIconHandler(zipDir);
            if (!cih.fileExists()) {
                InputStream inputStream = this.con.getInputStreamRequest(resource);
                cih.readStream(inputStream);
                inputStream.close();
            }
            if (cih.getClassIcon(jclass) == null) {
//                SwingFXUtils.fromFXImage(JEVisClassWS.getImage("1472562626_unknown.png", 60, 60).getImage(), null);
                return getClassIconFromWS(jclass);//fallback
            } else {
                return cih.getClassIcon(jclass);
            }

        } catch (ProtocolException ex) {
            logger.error("Protocol exception. Error while fetching class icon for {}", jclass, ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error while fetching class icon for {}", jclass, ex);
        } catch (Exception ex) {
            logger.error("Exception. Error while fetching class icon for {}", jclass, ex);
        }
        return null;
    }

    private static volatile boolean classIconsFetched = false;

    public Map<String, BufferedImage> getClassIcon() {
        logger.debug("TMP dir: {}", System.getProperty("java.io.tmpdir"));
        Map<String, BufferedImage> icons = new HashMap<>();
        String resource = REQUEST.API_PATH_V1 + REQUEST.CLASS_ICONS.PATH;
        try {

            String tmpdir = System.getProperty("java.io.tmpdir");
            File zipDir = new File(tmpdir + "/JEVisCC/ClassIcons/");

            if (!zipDir.exists()) {
                zipDir.mkdirs();
            }
            ClassIconHandler cih = new ClassIconHandler(zipDir);
            /* the icons were only fetched while the cache folder was empty, so changed icons on the server never
               reached a client; they are fetched again once per session (J25.5 new class icons) */
            if (!classIconsFetched) {
                for (File old : Objects.requireNonNull(zipDir.listFiles())) {
                    if (old.getName().endsWith(".png")) old.delete();
                }
            }
            if (Objects.requireNonNull(zipDir.listFiles()).length == 0) {
                classIconsFetched = true;
                InputStream inputStream = this.con.getInputStreamRequest(resource);
                cih.readStream(inputStream);
                inputStream.close();
            }

            return cih.getClassIcon();

        } catch (ProtocolException ex) {
            logger.error("Protocol exception. Error while fetching class icons", ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error while fetching class icons", ex);
        } catch (Exception ex) {
            logger.error("Exception. Error while fetching class icons", ex);
        }
        return null;
    }

    public BufferedImage getClassIconFromWS(String jclass) {
        logger.debug("getClassIcon: {}", jclass);
        String resource = REQUEST.API_PATH_V1 + REQUEST.CLASSES.PATH + jclass + "/" + REQUEST.CLASSES.ICON.PATH;
        try {

            return this.con.getIconRequest(resource);

        } catch (ProtocolException ex) {
            logger.error("Protocol exception. Error while fetching class icon for {}", jclass, ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error while fetching class icon for {}", jclass, ex);
        } catch (Exception ex) {
            logger.error("Exception. Error while fetching class icon for {}", jclass, ex);
        }
        return null;
    }

    public JEVisObject getObjectWS(long id) {
        logger.debug("GetObject: {}", id);
        String resource = HTTPConnection.API_PATH_V1 + HTTPConnection.RESOURCE_OBJECTS + "/" + id
                + "?"
                + REQUEST.OBJECTS.OPTIONS.INCLUDE_CHILDREN + "true";
        try {

            InputStream inputStream = this.con.getInputStreamRequest(resource);
            JsonObject json = null;
            if (inputStream != null) {
                json = this.objectMapper.readValue(inputStream, JsonObject.class);
                inputStream.close();
            }

            if (json != null && this.objectCache.containsKey(json.getId())) {
                ((JEVisObjectWS) this.objectCache.get(json.getId())).update(json);
                return this.objectCache.get(json.getId());
            } else if (json != null) {
                JEVisObject obj = new JEVisObjectWS(this, json);
                this.objectCache.put(obj.getID(), obj);
                return obj;
            } else throw new Exception("InputStream is null, object of id " + id + " does not seem to exist");

        } catch (JsonParseException ex) {
            logger.error("Json parse exception. Error while fetching Object: {}", id, ex);
        } catch (JsonMappingException ex) {
            logger.error("Object is not accessible: {}", id, ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error while fetching Object: {}", id, ex);
        } catch (Exception ex) {
            logger.error("Unexpected exception while fetching Object: {}, reason: {}", id, ex.getMessage());
        }
        return null;
    }

    public JEVisClass getJEVisClassWS(String name) {
        logger.trace("GetClass: {}", name);
        try {

            String resource = HTTPConnection.API_PATH_V1 + HTTPConnection.RESOURCE_CLASSES + "/" + name;
//            StringBuffer response = this.con.getRequest(resource);

            InputStream inputStream = this.con.getInputStreamRequest(resource);
            JsonJEVisClass json = this.objectMapper.readValue(inputStream, JsonJEVisClass.class);
            inputStream.close();

            return new JEVisClassWS(this, json);

        } catch (JsonParseException ex) {
            logger.error("Json parse exception. Error getting jevis {} class from ws.", name, ex);
        } catch (JsonMappingException ex) {
            logger.error("Json mapping exception. Error getting jevis {} class from ws.", name, ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error getting jevis {} class from ws.", name, ex);
        } catch (InterruptedException e) {
            logger.error("Interrupted exception. Error getting jevis {} class from ws.", name, e);
        }
        return null;
    }

    public List<JEVisClass> getJEVisClassesWS() {

        String resource = HTTPConnection.API_PATH_V1 + HTTPConnection.RESOURCE_CLASSES;
        List<JEVisClass> classes = new ArrayList<>();
        List<JsonJEVisClass> jsons = new ArrayList<>();

        try {
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            jsons = new ArrayList<>(Arrays.asList(this.objectMapper.readValue(inputStream, JsonJEVisClass[].class)));
            inputStream.close();
        } catch (JsonParseException ex) {
            logger.error("Json parse exception. Error getting classes from ws.", ex);
        } catch (JsonMappingException ex) {
            logger.error("Json mapping exception. Error getting classes from ws.", ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error getting classes from ws.", ex);
        } catch (InterruptedException e) {
            logger.error("Interrupted exception. Error getting classes from ws.", e);
        }

        for (JsonJEVisClass jc : jsons) {
            try {
                classes.add(new JEVisClassWS(this, jc));
            } catch (Exception e) {
                logger.error("Exception. Error parsing jevisclass {}", jc.toString(), e);
            }
        }

        return classes;
    }

    public boolean confirmPassword(String username, String password) throws JEVisException {
        HTTPConnection httpConnection = new HTTPConnection(this.host, null, null, sslTrustMode);
        try {
            ObjectNode body = this.objectMapper.createObjectNode();
            body.put("username", username);
            body.put("password", password);
            body.put("remember", false);
            HTTPConnection.HttpResult response = httpConnection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "login", this.objectMapper.writeValueAsString(body), false);
            if (!isTokenLoginUnsupported(response)) {
                JsonLoginResult result = parseLoginResult(response);
                if (result.getAccessToken() != null) {
                    /* only a check, sign out the new session right away */
                    httpConnection.setBearerToken(result.getAccessToken());
                    httpConnection.postJson(REQUEST.API_PATH_V1 + AUTH_PATH + "logout", "{}", true);
                }
                return result.getStatus() != JsonLoginResult.Status.FAILURE;
            }
        } catch (IOException ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }

        /* legacy webservice without token login */
        httpConnection = new HTTPConnection(this.host, username, password, sslTrustMode);
        try {
            String resource
                    = REQUEST.API_PATH_V1
                    + REQUEST.JEVISUSER.PATH;

            HttpURLConnection conn = httpConnection.getGetConnection(resource);

            return conn.getResponseCode() == HttpURLConnection.HTTP_OK;

        } catch (Exception ex) {
            logger.catching(ex);
            throw new JEVisException(ex.getMessage(), 402, ex);
        }
    }

    public void preloadClasses() {
        if (this.hasPreloaded) return;
        try {
            getJEVisClasses();
        } catch (Exception ex) {
            logger.error("Error while preloading data source", ex);
        }
    }

    public void preloadRelationships() {
        if (this.hasPreloaded) return;
        try {
            this.getRelationships();
        } catch (Exception ex) {
            logger.error("Error while preloading data source", ex);
        }
    }

    public void preloadObjects() {
        if (this.hasPreloaded) return;
        try {
            if (!this.objectCache.isEmpty()) this.objectCache.clear();
            getObjects();
        } catch (Exception ex) {
            logger.error("Error while preloading data source", ex);
        }
    }

    public void preloadAttributes() {
        if (this.hasPreloaded) return;
        try {
            if (!this.attributeCache.isEmpty()) this.attributeCache.clear();
            getAttributes();
            this.hasPreloaded = true;
        } catch (Exception ex) {
            logger.error("Error while preloading data source", ex);
        }
    }

    public List<JsonI18nClass> getTranslation() {
        logger.trace("Get I18n");
        try {
            String resource = HTTPConnection.API_PATH_V1 + HTTPConnection.RESOURCE_I18N;//+"?jclass="+Organisation;
//            StringBuffer response = this.con.getRequest(resource);
//
//            logger.trace("raw response: '{}'", response.toString());

            return new ArrayList<>(Arrays.asList(this.objectMapper.readValue(this.con.getInputStreamRequest(resource), JsonI18nClass[].class)));
//            Type listType = new TypeToken<List<JsonI18nClass>>() {
//            }.getType();
//            return this.gson.fromJson(response.toString(), listType);

        } catch (Exception ex) {
            logger.fatal(ex);
            return new ArrayList<>();
        }

    }

    public void addToObjectCache(JEVisObject obj) {
        this.objectCache.put(obj.getID(), obj);
    }

    /* removed from WS because its not working wiht the dataprocessor workflow
    public List<JEVisObject> getDataProcessorTask() {
        logger.debug("updateAccessControl");
        String resource = HTTPConnection.API_PATH_V1 + "/task/dataprocessor";
        try {


            List<JsonObject> jsonObjects = new ArrayList<>();
            InputStream inputStream = this.con.getInputStreamRequest(resource);
            jsonObjects = Arrays.asList(this.objectMapper.readValue(inputStream, JsonObject[].class));
            inputStream.close();

            List<JEVisObject> objects = new ArrayList<>();
            jsonObjects.forEach(jsonObject -> {
                JEVisObjectWS newObject = new JEVisObjectWS(this, jsonObject);
                objects.add(newObject);
            });

            return objects;


        } catch (JsonParseException ex) {
            logger.error("Json parse exception. Error while fetching Object: {}", ex);
        } catch (JsonMappingException ex) {
            logger.error("Object is not accessible: {}", ex);
        } catch (IOException ex) {
            logger.error("IO exception. Error while fetching Object: {}", ex);
        } catch (Exception ex) {
            logger.error("Unexpected exception while fetching Object: {}, reason: {}", ex.getMessage());
        }
        return new ArrayList<>();
    }
    */

    public ObjectMapper getObjectMapper() {
        return this.objectMapper;
    }
}
