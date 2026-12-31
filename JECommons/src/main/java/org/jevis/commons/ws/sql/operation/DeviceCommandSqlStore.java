/**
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
package org.jevis.commons.ws.sql.operation;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.sql.*;
import java.util.*;

/**
 * {@link DeviceCommandStore} on the table {@code device_command} of migration {@code V19__Device_Command.sql}
 * (portable MySQL 8.4 / MariaDB). Times are written and read as UTC.
 */
public class DeviceCommandSqlStore implements DeviceCommandStore {

    private static final Logger logger = LogManager.getLogger(DeviceCommandSqlStore.class);
    public static final String TABLE = "device_command";
    static final String COLUMNS = "id, write_point, site, value, requested_by, requested_name, requested_at, source, reason, "
            + "status, notifier, claimed_at, finished_at, old_value, readback_value, message, target, timeout_s";
    static final String TIMEOUT_MESSAGE = "No result from JENotifier within the timeout";
    private static final long SCHEMA_RECHECK_MS = 60_000;
    private static final int CHUNK = 1000;
    private static volatile boolean schemaAvailable = false;
    private static volatile long schemaCheckedAt = 0;

    private final Connection connection;

    public DeviceCommandSqlStore(Connection connection) {
        this.connection = connection;
    }

    private static Calendar utc() {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    }

    private static void setTime(PreparedStatement ps, int index, Long millis) throws SQLException {
        if (millis == null) ps.setNull(index, Types.TIMESTAMP);
        else ps.setTimestamp(index, new Timestamp(millis), utc());
    }

    private static Long time(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column, utc());
        return ts == null ? null : ts.getTime();
    }

    private static Long longOrNull(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static void setLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) ps.setNull(index, Types.BIGINT);
        else ps.setLong(index, value);
    }

    static DeviceCommand read(ResultSet rs) throws SQLException {
        DeviceCommand c = new DeviceCommand();
        c.id = rs.getLong("id");
        c.writePoint = rs.getLong("write_point");
        c.site = longOrNull(rs, "site");
        c.value = rs.getString("value");
        c.requestedBy = rs.getLong("requested_by");
        c.requestedName = rs.getString("requested_name");
        Long requested = time(rs, "requested_at");
        c.requestedAt = requested != null ? requested : 0;
        c.source = rs.getString("source");
        c.reason = rs.getString("reason");
        c.status = rs.getString("status");
        c.notifier = longOrNull(rs, "notifier");
        c.claimedAt = time(rs, "claimed_at");
        c.finishedAt = time(rs, "finished_at");
        c.oldValue = rs.getString("old_value");
        c.readbackValue = rs.getString("readback_value");
        c.message = rs.getString("message");
        c.target = rs.getString("target");
        int timeout = rs.getInt("timeout_s");
        c.timeoutSeconds = rs.wasNull() ? DeviceCommand.DEFAULT_TIMEOUT_SECONDS : timeout;
        return c;
    }

    @Override
    public boolean isAvailable() {
        if (schemaAvailable) return true;
        long now = System.currentTimeMillis();
        if (now - schemaCheckedAt < SCHEMA_RECHECK_MS) return false;
        schemaCheckedAt = now;
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = '" + TABLE + "'");
             ResultSet rs = ps.executeQuery()) {
            schemaAvailable = rs.next() && rs.getInt(1) == 1;
        } catch (SQLException ex) {
            logger.error("Could not check the {} table", TABLE, ex);
            schemaAvailable = false;
        }
        if (!schemaAvailable) {
            logger.warn("Table {} is missing. Apply the database migration V19__Device_Command.sql (mysqldb: mvn flyway:migrate); "
                    + "control points cannot be operated until then.", TABLE);
        }
        return schemaAvailable;
    }

    @Override
    public DeviceCommand insert(DeviceCommand c) throws SQLException {
        String sql = "INSERT INTO " + TABLE + " (write_point, site, value, requested_by, requested_name, requested_at, source, "
                + "reason, status, notifier, claimed_at, finished_at, old_value, readback_value, message, target, timeout_s) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            int p = 0;
            ps.setLong(++p, c.writePoint);
            setLong(ps, ++p, c.site);
            ps.setString(++p, DeviceCommand.truncate(c.value, DeviceCommand.MAX_VALUE_LENGTH));
            ps.setLong(++p, c.requestedBy);
            ps.setString(++p, DeviceCommand.truncate(c.requestedName, DeviceCommand.MAX_NAME_LENGTH));
            setTime(ps, ++p, c.requestedAt);
            ps.setString(++p, c.source);
            ps.setString(++p, DeviceCommand.truncate(c.reason, DeviceCommand.MAX_REASON_LENGTH));
            ps.setString(++p, c.status);
            setLong(ps, ++p, c.notifier);
            setTime(ps, ++p, c.claimedAt);
            setTime(ps, ++p, c.finishedAt);
            ps.setString(++p, DeviceCommand.truncate(c.oldValue, DeviceCommand.MAX_VALUE_LENGTH));
            ps.setString(++p, DeviceCommand.truncate(c.readbackValue, DeviceCommand.MAX_VALUE_LENGTH));
            ps.setString(++p, DeviceCommand.truncate(c.message, DeviceCommand.MAX_MESSAGE_LENGTH));
            ps.setString(++p, DeviceCommand.truncate(c.target, DeviceCommand.MAX_TARGET_LENGTH));
            ps.setInt(++p, c.timeoutSeconds);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) c.id = keys.getLong(1);
            }
        }
        return c;
    }

    @Override
    public DeviceCommand get(long id) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT " + COLUMNS + " FROM " + TABLE + " WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        }
    }

    @Override
    public DeviceCommand open(long point) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT " + COLUMNS + " FROM " + TABLE
                + " WHERE write_point = ? AND status IN ('PENDING','CLAIMED') ORDER BY id DESC LIMIT 1")) {
            ps.setLong(1, point);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        }
    }

    @Override
    public Map<Long, DeviceCommand> latest(Collection<Long> points) throws SQLException {
        Map<Long, DeviceCommand> result = new HashMap<>();
        List<Long> list = new ArrayList<>(new LinkedHashSet<>(points));
        for (int i = 0; i < list.size(); i += CHUNK) {
            List<Long> chunk = list.subList(i, Math.min(list.size(), i + CHUNK));
            String sql = "SELECT " + prefixed("d") + " FROM " + TABLE + " d JOIN (SELECT write_point, MAX(id) AS max_id FROM " + TABLE
                    + " WHERE write_point IN " + in(chunk.size()) + " GROUP BY write_point) x ON d.id = x.max_id";
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                for (int j = 0; j < chunk.size(); j++) ps.setLong(j + 1, chunk.get(j));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        DeviceCommand c = read(rs);
                        result.put(c.writePoint, c);
                    }
                }
            }
        }
        return result;
    }

    private static String prefixed(String alias) {
        StringJoiner joiner = new StringJoiner(", ");
        for (String column : COLUMNS.split(",\\s*")) joiner.add(alias + "." + column);
        return joiner.toString();
    }

    static String in(int count) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < count; i++) sb.append(i > 0 ? ",?" : "?");
        return sb.append(")").toString();
    }

    @Override
    public List<DeviceCommand> pending(int limit) throws SQLException {
        List<DeviceCommand> result = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT " + COLUMNS + " FROM " + TABLE
                + " WHERE status = 'PENDING' ORDER BY id LIMIT ?")) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(read(rs));
            }
        }
        return result;
    }

    @Override
    public boolean claim(long id, long notifier, long now) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("UPDATE " + TABLE
                + " SET status = 'CLAIMED', notifier = ?, claimed_at = ? WHERE id = ? AND status = 'PENDING'")) {
            ps.setLong(1, notifier);
            setTime(ps, 2, now);
            ps.setLong(3, id);
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public Finish finish(long id, long notifier, String status, String oldValue, String readbackValue, String message, long now) throws SQLException {
        if (!DeviceCommand.WRITTEN.equals(status) && !DeviceCommand.FAILED.equals(status)) {
            throw new IllegalArgumentException("Invalid result status " + status);
        }
        try (PreparedStatement ps = connection.prepareStatement("UPDATE " + TABLE + " SET status = ?, finished_at = ?, "
                + "old_value = ?, readback_value = ?, message = ? WHERE id = ? AND status = 'CLAIMED' AND notifier = ?")) {
            ps.setString(1, status);
            setTime(ps, 2, now);
            ps.setString(3, DeviceCommand.truncate(oldValue, DeviceCommand.MAX_VALUE_LENGTH));
            ps.setString(4, DeviceCommand.truncate(readbackValue, DeviceCommand.MAX_VALUE_LENGTH));
            ps.setString(5, DeviceCommand.truncate(message, DeviceCommand.MAX_MESSAGE_LENGTH));
            ps.setLong(6, id);
            ps.setLong(7, notifier);
            if (ps.executeUpdate() == 1) return Finish.DONE;
        }
        try (PreparedStatement ps = connection.prepareStatement("UPDATE " + TABLE + " SET old_value = ?, readback_value = ?, "
                + "message = ? WHERE id = ? AND status = 'TIMEOUT' AND notifier = ?")) {
            ps.setString(1, DeviceCommand.truncate(oldValue, DeviceCommand.MAX_VALUE_LENGTH));
            ps.setString(2, DeviceCommand.truncate(readbackValue, DeviceCommand.MAX_VALUE_LENGTH));
            ps.setString(3, DeviceCommand.truncate(lateMessage(status, message), DeviceCommand.MAX_MESSAGE_LENGTH));
            ps.setLong(4, id);
            ps.setLong(5, notifier);
            return ps.executeUpdate() == 1 ? Finish.LATE : Finish.REFUSED;
        }
    }

    /** the message kept for a result that arrived after the timeout */
    static String lateMessage(String status, String message) {
        return "Late result " + status + (message != null && !message.trim().isEmpty() ? ": " + message.trim() : "");
    }

    @Override
    public boolean cancel(long id, long now) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("UPDATE " + TABLE
                + " SET status = 'CANCELLED', finished_at = ? WHERE id = ? AND status = 'PENDING'")) {
            setTime(ps, 1, now);
            ps.setLong(2, id);
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public int cancelForPoints(Collection<Long> points, long now) throws SQLException {
        int total = 0;
        List<Long> list = new ArrayList<>(new LinkedHashSet<>(points));
        for (int i = 0; i < list.size(); i += CHUNK) {
            List<Long> chunk = list.subList(i, Math.min(list.size(), i + CHUNK));
            try (PreparedStatement ps = connection.prepareStatement("UPDATE " + TABLE + " SET status = 'CANCELLED', message = ?, "
                    + "finished_at = ? WHERE status = 'PENDING' AND write_point IN " + in(chunk.size()))) {
                ps.setString(1, DeviceCommand.POINT_DELETED_MESSAGE);
                setTime(ps, 2, now);
                int p = 2;
                for (Long id : chunk) ps.setLong(++p, id);
                total += ps.executeUpdate();
            }
        }
        return total;
    }

    @Override
    public int sweep(long now) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("UPDATE " + TABLE + " SET status = 'TIMEOUT', finished_at = ?, "
                + "message = COALESCE(message, ?) WHERE status IN ('PENDING','CLAIMED') "
                + "AND TIMESTAMPADD(SECOND, COALESCE(timeout_s, " + DeviceCommand.DEFAULT_TIMEOUT_SECONDS + ") + "
                + DeviceCommand.SLACK_SECONDS + ", requested_at) < ?")) {
            setTime(ps, 1, now);
            ps.setString(2, TIMEOUT_MESSAGE);
            setTime(ps, 3, now);
            return ps.executeUpdate();
        }
    }

    @Override
    public List<DeviceCommand> query(DeviceCommand.Filter f) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM " + TABLE + " WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (f.points != null) {
            if (f.points.isEmpty()) return new ArrayList<>();
            sql.append(" AND write_point IN ").append(in(f.points.size()));
            params.addAll(f.points);
        }
        if (f.sites != null) {
            if (f.sites.isEmpty()) return new ArrayList<>();
            sql.append(" AND site IN ").append(in(f.sites.size()));
            params.addAll(f.sites);
        }
        if (f.from != null) {
            sql.append(" AND requested_at >= ?");
            params.add(new Timestamp(f.from));
        }
        if (f.until != null) {
            sql.append(" AND requested_at <= ?");
            params.add(new Timestamp(f.until));
        }
        if (f.statuses != null && !f.statuses.isEmpty()) {
            sql.append(" AND status IN ").append(in(f.statuses.size()));
            params.addAll(f.statuses);
        }
        if (f.beforeId != null) {
            sql.append(" AND id < ?");
            params.add(f.beforeId);
        }
        sql.append(" ORDER BY id DESC LIMIT ?");
        params.add(Math.max(0, f.limit));
        List<DeviceCommand> result = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object value = params.get(i);
                if (value instanceof Timestamp) ps.setTimestamp(i + 1, (Timestamp) value, utc());
                else if (value instanceof Long) ps.setLong(i + 1, (Long) value);
                else if (value instanceof Integer) ps.setInt(i + 1, (Integer) value);
                else ps.setString(i + 1, String.valueOf(value));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(read(rs));
            }
        }
        return result;
    }

    @Override
    public long countForObjects(Collection<Long> objects) throws SQLException {
        /* a row counts once even if its site and its point are in different chunks */
        Set<Long> ids = new HashSet<>();
        List<Long> list = new ArrayList<>(new LinkedHashSet<>(objects));
        for (int i = 0; i < list.size(); i += CHUNK) {
            List<Long> chunk = list.subList(i, Math.min(list.size(), i + CHUNK));
            try (PreparedStatement ps = connection.prepareStatement("SELECT id FROM " + TABLE + " WHERE site IN "
                    + in(chunk.size()) + " OR write_point IN " + in(chunk.size()))) {
                bindTwice(ps, chunk);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) ids.add(rs.getLong(1));
                }
            }
        }
        return ids.size();
    }

    @Override
    public long deleteForObjects(Collection<Long> objects) throws SQLException {
        long total = 0;
        List<Long> list = new ArrayList<>(new LinkedHashSet<>(objects));
        for (int i = 0; i < list.size(); i += CHUNK) {
            List<Long> chunk = list.subList(i, Math.min(list.size(), i + CHUNK));
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM " + TABLE + " WHERE site IN "
                    + in(chunk.size()) + " OR write_point IN " + in(chunk.size()))) {
                bindTwice(ps, chunk);
                total += ps.executeUpdate();
            }
        }
        return total;
    }

    private static void bindTwice(PreparedStatement ps, List<Long> chunk) throws SQLException {
        int p = 0;
        for (Long id : chunk) ps.setLong(++p, id);
        for (Long id : chunk) ps.setLong(++p, id);
    }
}
