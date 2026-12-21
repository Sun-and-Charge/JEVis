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
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;

import java.io.File;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;

/**
 * Push messages to the Sun and Charge app (R10, docs/PUSH.md): device registration for every user, sending and the
 * daily reading summary for the services (Sys Admin or the users of the JENotifier/JEAlarm service objects).
 */
@Path("/JEWebService/v1/web/push")
public class ResourceWebPush {

    private static final Logger logger = LogManager.getLogger(ResourceWebPush.class);

    @PUT
    @Path("token")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response register(@Context HttpHeaders httpHeaders, String body) {
        return WebEdit.runSql(httpHeaders, "register a push token", (ds, store) -> {
            WebPush push = push(ds);
            JsonNode json = WebEdit.body(body);
            String token = WebEdit.text(json, "token");
            String platform = WebEdit.text(json, "platform");
            String error = WebPush.validate(token, platform);
            if (error != null) throw WebEdit.Stop.badRequest(error);
            push.register(ds.getCurrentUser().getUserID(), token, platform, WebEdit.text(json, "locale"),
                    WebEdit.text(json, "appVersion"));
            return WebEdit.Reply.ok(Collections.singletonMap("configured", push.configured()));
        });
    }

    @DELETE
    @Path("token")
    public Response unregister(@Context HttpHeaders httpHeaders, @QueryParam("token") String token) {
        return WebEdit.runSql(httpHeaders, "unregister a push token", (ds, store) -> {
            tokens(ds).unregister(ds.getCurrentUser().getUserID(), token != null ? token.trim() : "");
            return new WebEdit.Reply(204, null);
        });
    }

    @GET
    @Path("status")
    @Produces(MediaType.APPLICATION_JSON)
    public Response status(@Context HttpHeaders httpHeaders) {
        return WebEdit.runSql(httpHeaders, "load the push status", (ds, store) -> {
            WebPush.Tokens tokens = tokens(ds);
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("configured", transport() != null);
            json.put("devices", tokens.count(ds.getCurrentUser().getUserID()));
            return WebEdit.Reply.ok(json);
        });
    }

    @POST
    @Path("send")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response send(@Context HttpHeaders httpHeaders, String body) {
        return WebEdit.runSql(httpHeaders, "send a push message", (ds, store) -> {
            requireSender(ds);
            WebPush push = push(ds);
            JsonNode json = WebEdit.body(body);
            WebPush.Kind kind;
            try {
                kind = WebPush.Kind.valueOf(String.valueOf(WebEdit.text(json, "kind")));
            } catch (IllegalArgumentException e) {
                throw WebEdit.Stop.badRequest("Invalid kind");
            }
            List<Long> to = new ArrayList<>();
            for (JsonNode id : json.path("to")) {
                if (id.canConvertToLong()) to.add(id.asLong());
            }
            Long id = json.path("id").canConvertToLong() ? json.path("id").asLong() : null;
            Map<String, String> params = new HashMap<>();
            json.path("params").fields().forEachRemaining(e -> {
                if (e.getValue().isValueNode()) params.put(e.getKey(), e.getValue().asText());
            });
            return WebEdit.Reply.ok(push.send(to, kind, id, params).toJson(false));
        });
    }

    @POST
    @Path("reading-summary")
    @Produces(MediaType.APPLICATION_JSON)
    public Response readingSummary(@Context HttpHeaders httpHeaders) {
        return WebEdit.runSql(httpHeaders, "send the daily reading summary", (ds, store) -> {
            requireSender(ds);
            WebPush push = push(ds);
            DateTime now = DateTime.now();
            if (!push.configured()) return WebEdit.Reply.ok(new WebPush.Result().toJson(true));
            WebEdit.Reply list = ResourceWebReadingRounds.list(store, null, now);
            List<Map<String, Object>> rounds = rounds(list.body);
            return WebEdit.Reply.ok(push.readingSummary(rounds, LocalDate.of(now.getYear(), now.getMonthOfYear(),
                    now.getDayOfMonth())).toJson(true));
        });
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rounds(Object body) {
        if (body instanceof Map && ((Map<?, ?>) body).get("rounds") instanceof List) {
            return (List<Map<String, Object>>) ((Map<?, ?>) body).get("rounds");
        }
        return Collections.emptyList();
    }

    /** service classes whose users may send push messages: a service writes its status to its own object */
    static final List<String> SENDER_CLASSES = Collections.unmodifiableList(Arrays.asList("JENotifier", "JEAlarm"));

    /**
     * Sending is for the services: Sys Admins and users with the write right on a JENotifier or JEAlarm service object
     * (the API key users of the services, which write their status there).
     */
    private static void requireSender(SQLDataSource ds) throws Exception {
        if (!maySend(ds.getCurrentUser().isSysAdmin(), ds.getObjects(), ds.getUserManager()::canWriteWOE)) {
            throw new WebEdit.Stop(new WebEdit.Reply(403, Collections.singletonMap("messages",
                    Collections.singletonList("Only for services (Sys Admin or write right on a JENotifier/JEAlarm service object)"))));
        }
    }

    /**
     * @return true for a Sys Admin or if one of the objects is a JENotifier/JEAlarm service object outside the recycle
     * bin that the user may write
     */
    static boolean maySend(boolean sysAdmin, Collection<JsonObject> objects, java.util.function.Predicate<JsonObject> canWrite) {
        if (sysAdmin) return true;
        for (JsonObject object : objects) {
            if (SENDER_CLASSES.contains(object.getJevisClass()) && !WebAdmin.deleted(object) && canWrite.test(object)) {
                return true;
            }
        }
        return false;
    }

    private static WebPush push(SQLDataSource ds) throws Exception {
        return new WebPush(tokens(ds), transport());
    }

    /**
     * @throws WebEdit.Stop {@code 503} if the table is missing
     */
    private static WebPush.Tokens tokens(SQLDataSource ds) throws Exception {
        SqlTokens tokens = new SqlTokens(ds.getConnection());
        if (!tokens.available()) {
            throw new WebEdit.Stop(new WebEdit.Reply(503, Collections.singletonMap("messages",
                    Collections.singletonList("Push is not available: apply the database migration V17__Push_Tokens.sql"))));
        }
        return tokens;
    }

    // ---------------------------------------------------------------- FCM transport

    private static final Object TRANSPORT_LOCK = new Object();
    private static FcmSender cachedSender;
    private static String cachedPath;
    private static long cachedModified;

    /**
     * @return the FCM sender of {@code webservice.push.fcm.credentials} (reloaded when the file changes), null if
     * push is off or the file cannot be read
     */
    static WebPush.Transport transport() {
        String path = Config.getPushCredentials();
        if (path == null || path.isEmpty()) return null;
        File file = new File(path);
        synchronized (TRANSPORT_LOCK) {
            if (!file.isFile()) {
                if (cachedPath == null || !cachedPath.equals(path)) {
                    logger.error("Push credentials {} not found, push is off", path);
                    cachedPath = path;
                    cachedSender = null;
                }
                return null;
            }
            if (cachedSender != null && path.equals(cachedPath) && file.lastModified() == cachedModified) {
                return cachedSender;
            }
            cachedPath = path;
            cachedModified = file.lastModified();
            try {
                cachedSender = FcmSender.fromFile(file.toPath());
                logger.info("Push messages through FCM enabled");
            } catch (Exception e) {
                logger.error("Could not read the push credentials {}: {}", path, e.getMessage());
                cachedSender = null;
            }
            return cachedSender;
        }
    }

    // ---------------------------------------------------------------- table push_token

    static class SqlTokens implements WebPush.Tokens {
        private static volatile boolean schemaAvailable = false;
        private static volatile long schemaCheckedAt = 0;
        private final Connection connection;

        SqlTokens(Connection connection) {
            this.connection = connection;
        }

        @Override
        public boolean available() {
            if (schemaAvailable) return true;
            long now = System.currentTimeMillis();
            if (now - schemaCheckedAt < 60_000) return false;
            schemaCheckedAt = now;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'push_token'");
                 ResultSet rs = ps.executeQuery()) {
                schemaAvailable = rs.next() && rs.getInt(1) == 1;
            } catch (SQLException e) {
                logger.error("Could not check the push_token table", e);
            }
            if (!schemaAvailable) {
                logger.error("Table push_token is missing. Apply the database migration V17__Push_Tokens.sql "
                        + "(mysqldb: mvn flyway:migrate). Push is off until then.");
            }
            return schemaAvailable;
        }

        @Override
        public void register(long userId, String token, String platform, String locale, String appVersion, int maxPerUser) throws Exception {
            Timestamp now = new Timestamp(System.currentTimeMillis());
            if (update(userId, token, platform, locale, appVersion, now) == 0) {
                try (PreparedStatement ps = connection.prepareStatement("INSERT INTO push_token "
                        + "(token, user_id, platform, locale, app_version, created, last_seen) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setString(1, token);
                    ps.setLong(2, userId);
                    ps.setString(3, platform);
                    ps.setString(4, locale);
                    ps.setString(5, appVersion);
                    ps.setTimestamp(6, now);
                    ps.setTimestamp(7, now);
                    ps.executeUpdate();
                } catch (SQLIntegrityConstraintViolationException e) {
                    /* registered at the same moment by another request */
                    update(userId, token, platform, locale, appVersion, now);
                }
            }
            List<String> own = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT token FROM push_token WHERE user_id = ? ORDER BY last_seen DESC, created DESC")) {
                ps.setLong(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) own.add(rs.getString(1));
                }
            }
            for (int i = maxPerUser; i < own.size(); i++) delete(own.get(i));
        }

        private int update(long userId, String token, String platform, String locale, String appVersion, Timestamp now) throws SQLException {
            try (PreparedStatement ps = connection.prepareStatement("UPDATE push_token SET user_id = ?, platform = ?, "
                    + "locale = ?, app_version = ?, last_seen = ? WHERE token = ?")) {
                ps.setLong(1, userId);
                ps.setString(2, platform);
                ps.setString(3, locale);
                ps.setString(4, appVersion);
                ps.setTimestamp(5, now);
                ps.setString(6, token);
                return ps.executeUpdate();
            }
        }

        @Override
        public void unregister(long userId, String token) throws Exception {
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM push_token WHERE token = ? AND user_id = ?")) {
                ps.setString(1, token);
                ps.setLong(2, userId);
                ps.executeUpdate();
            }
        }

        @Override
        public void delete(String token) throws Exception {
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM push_token WHERE token = ?")) {
                ps.setString(1, token);
                ps.executeUpdate();
            }
        }

        @Override
        public int count(long userId) throws Exception {
            try (PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) FROM push_token WHERE user_id = ?")) {
                ps.setLong(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        }

        @Override
        public List<WebPush.Device> devices(Collection<Long> userIds) throws Exception {
            List<WebPush.Device> devices = new ArrayList<>();
            if (userIds.isEmpty()) return devices;
            try (PreparedStatement ps = connection.prepareStatement("SELECT token, user_id, locale FROM push_token WHERE user_id IN ("
                    + placeholders(userIds.size()) + ") ORDER BY user_id, last_seen DESC")) {
                bind(ps, 1, userIds);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) devices.add(new WebPush.Device(rs.getString(1), rs.getLong(2), rs.getString(3)));
                }
            }
            return devices;
        }

        @Override
        public Set<Long> usersWithDevices() throws Exception {
            Set<Long> users = new HashSet<>();
            try (PreparedStatement ps = connection.prepareStatement("SELECT DISTINCT user_id FROM push_token");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) users.add(rs.getLong(1));
            }
            return users;
        }

        @Override
        public Set<Long> users(Collection<Long> usersOrGroups) throws Exception {
            Set<Long> users = new LinkedHashSet<>();
            if (usersOrGroups.isEmpty()) return users;
            List<Long> groups = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement("SELECT id, type FROM object WHERE id IN ("
                    + placeholders(usersOrGroups.size()) + ") AND deletets IS NULL")) {
                bind(ps, 1, usersOrGroups);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if ("User".equals(rs.getString(2))) users.add(rs.getLong(1));
                        else if ("Group".equals(rs.getString(2))) groups.add(rs.getLong(1));
                    }
                }
            }
            if (!groups.isEmpty()) {
                try (PreparedStatement ps = connection.prepareStatement("SELECT DISTINCT r.startobject FROM relationship r "
                        + "JOIN object o ON o.id = r.startobject AND o.type = 'User' AND o.deletets IS NULL "
                        + "WHERE r.endobject IN (" + placeholders(groups.size()) + ") AND r.relationtype BETWEEN ? AND ?")) {
                    int next = bind(ps, 1, groups);
                    ps.setInt(next, JEVisConstants.ObjectRelationship.MEMBER_READ);
                    ps.setInt(next + 1, JEVisConstants.ObjectRelationship.MEMBER_DELETE);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) users.add(rs.getLong(1));
                    }
                }
            }
            return users;
        }

        @Override
        public Set<Long> summarySent(LocalDate day) throws Exception {
            Set<Long> users = new HashSet<>();
            try (PreparedStatement ps = connection.prepareStatement("SELECT DISTINCT user_id FROM push_token WHERE summary_day = ?")) {
                ps.setDate(1, java.sql.Date.valueOf(day));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) users.add(rs.getLong(1));
                }
            }
            return users;
        }

        @Override
        public void markSummary(long userId, LocalDate day) throws Exception {
            try (PreparedStatement ps = connection.prepareStatement("UPDATE push_token SET summary_day = ? WHERE user_id = ?")) {
                ps.setDate(1, java.sql.Date.valueOf(day));
                ps.setLong(2, userId);
                ps.executeUpdate();
            }
        }

        private static String placeholders(int n) {
            return String.join(", ", Collections.nCopies(n, "?"));
        }

        private static int bind(PreparedStatement ps, int start, Collection<Long> ids) throws SQLException {
            int index = start;
            for (Long id : ids) ps.setLong(index++, id);
            return index;
        }
    }
}
