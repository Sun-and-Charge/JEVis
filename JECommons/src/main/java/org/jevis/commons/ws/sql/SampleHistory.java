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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonClassRelationship;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonJEVisClass;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTimeZone;

import java.sql.*;
import java.util.*;

/**
 * Traceable corrections (R11, docs/CORRECTIONS.md): the table {@code sample_history} with one row per overwritten or
 * deleted sample of a raw data row, the decision which writes are recorded and the queries to read the history.
 * <p>
 * Recorded are only the attribute "Value" of objects of the classes Data, String Data, Base Data and their heirs
 * (not Clean Data, Math Data, Forecast Data and their heirs), rows that are not the output of a calculation, and
 * writes of people (auth method access token, session or Basic; not API key). An UPDATE is recorded when a sample
 * existed at the time stamp and its value or note changes; a DELETE for every deleted sample.
 */
public final class SampleHistory {

    public static final String TABLE = "sample_history";
    public static final String ATTRIBUTE_VALUE = "Value";
    public static final String KIND_UPDATE = "UPDATE";
    public static final String KIND_DELETE = "DELETE";

    public static final String SOURCE_ENTRY = "web:entry";
    public static final String SOURCE_REVIEW = "web:review";
    public static final String SOURCE_IMPORT = "web:import";
    public static final String SOURCE_ADMIN = "web:admin";
    public static final String SOURCE_DELETE = "web:delete";
    /** values taken over from an imported invoice (calorific value, state number) */
    public static final String SOURCE_INVOICE = "web:invoice";
    public static final String SOURCE_CC = "cc";
    public static final String SOURCE_APP = "app";
    public static final String SOURCE_API = "api";
    /** all source values */
    public static final List<String> SOURCES = Collections.unmodifiableList(Arrays.asList(SOURCE_ENTRY, SOURCE_REVIEW,
            SOURCE_IMPORT, SOURCE_ADMIN, SOURCE_DELETE, SOURCE_INVOICE, SOURCE_CC, SOURCE_APP, SOURCE_API));
    /** the sources a REST v1 client may name */
    public static final List<String> V1_SOURCES = Collections.unmodifiableList(Arrays.asList(SOURCE_CC, SOURCE_APP, SOURCE_API));

    public static final int MAX_REASON = 1000;
    static final int MAX_VALUE = 2048;
    static final int MAX_NOTE = 1024;
    static final int MAX_USER_NAME = 255;
    static final int INSERT_CHUNK = 500;

    public static final List<String> RAW_CLASSES = Collections.unmodifiableList(Arrays.asList("Data", "String Data", "Base Data"));
    public static final List<String> DERIVED_CLASSES = Collections.unmodifiableList(Arrays.asList("Clean Data", "Math Data", "Forecast Data"));

    private static final Logger logger = LogManager.getLogger(SampleHistory.class);
    private static final long SCHEMA_RECHECK_MS = 60_000;
    private static volatile boolean schemaAvailable = false;
    private static volatile long schemaCheckedAt = 0;

    private SampleHistory() {
    }

    // ---------------------------------------------------------------- entry

    /** one row of {@code sample_history}; times in ms since the epoch */
    public static final class Entry {
        public long id;
        public long object;
        public String attribute;
        public long timestamp;
        public String kind;
        public String oldValue;
        public String oldNote;
        public String newValue;
        public String newNote;
        public long changedAt;
        public long userId;
        public String userName;
        public String reason;
        public String source;

        /** the entry as REST v1 answers it (time stamps ISO in UTC) */
        public Map<String, Object> toJson() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("object", object);
            json.put("attribute", attribute);
            json.put("timestamp", JsonFactory.sampleDTF.print(new org.joda.time.DateTime(timestamp, DateTimeZone.UTC)));
            json.put("kind", kind);
            json.put("oldValue", oldValue);
            json.put("oldNote", oldNote);
            json.put("newValue", newValue);
            json.put("newNote", newNote);
            json.put("changedAt", JsonFactory.sampleDTF.print(new org.joda.time.DateTime(changedAt, DateTimeZone.UTC)));
            json.put("userId", userId);
            json.put("user", userName);
            json.put("reason", reason);
            json.put("source", source);
            return json;
        }
    }

    /** who changes what, for {@link #updates} and {@link #deletes} */
    public static final class Change {
        final long object;
        final String attribute;
        final long changedAt;
        final long userId;
        final String userName;
        final String reason;
        final String source;

        public Change(long object, String attribute, long changedAt, long userId, String userName, String reason, String source) {
            this.object = object;
            this.attribute = attribute;
            this.changedAt = changedAt;
            this.userId = userId;
            this.userName = userName;
            this.reason = reason(reason);
            this.source = source(source, SOURCE_API);
        }

        Entry entry(String kind, long timestamp) {
            Entry e = new Entry();
            e.object = object;
            e.attribute = attribute;
            e.timestamp = timestamp;
            e.kind = kind;
            e.changedAt = changedAt;
            e.userId = userId;
            e.userName = cut(userName, MAX_USER_NAME);
            e.reason = reason;
            e.source = source;
            return e;
        }
    }

    // ---------------------------------------------------------------- decisions

    /** people are recorded: access token, session, Basic; not services with an API key and not internal requests */
    public static boolean recordsAuth(SQLDataSource.AuthMethod method) {
        return method == SQLDataSource.AuthMethod.ACCESS_TOKEN || method == SQLDataSource.AuthMethod.SESSION
                || method == SQLDataSource.AuthMethod.BASIC;
    }

    /**
     * @return whether the class is Data, String Data, Base Data or an heir, and not Clean Data, Math Data, Forecast
     * Data or an heir of those (the nearest of these classes up the inheritance decides)
     */
    public static boolean isRawClass(String jevisClass, Map<String, JsonJEVisClass> classes) {
        Set<String> seen = new HashSet<>();
        String current = jevisClass;
        while (current != null && seen.add(current)) {
            if (DERIVED_CLASSES.contains(current)) return false;
            if (RAW_CLASSES.contains(current)) return true;
            current = parentClass(current, classes);
        }
        return false;
    }

    /** @return the class the given class inherits from, null if none */
    static String parentClass(String jevisClass, Map<String, JsonJEVisClass> classes) {
        if (classes == null) return null;
        JsonJEVisClass c = classes.get(jevisClass);
        if (c == null || c.getRelationships() == null) return null;
        for (JsonClassRelationship rel : c.getRelationships()) {
            if (rel.getType() == JEVisConstants.ClassRelationship.INHERIT && jevisClass.equals(rel.getStart())) {
                return rel.getEnd();
            }
        }
        return null;
    }

    /**
     * @return whether writes of the attribute of an object of the class are recorded (without auth and calculation
     * check)
     */
    public static boolean appliesTo(String jevisClass, String attribute, Map<String, JsonJEVisClass> classes) {
        return ATTRIBUTE_VALUE.equals(attribute) && jevisClass != null && isRawClass(jevisClass, classes);
    }

    /** @return the trimmed reason cut to {@value #MAX_REASON} characters, null if blank */
    public static String reason(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : cut(trimmed, MAX_REASON);
    }

    /** @return the source if it is one of {@link #SOURCES}, else the fallback */
    public static String source(String requested, String fallback) {
        if (requested != null && SOURCES.contains(requested.trim())) return requested.trim();
        return fallback;
    }

    /** @return the source of a REST v1 client: cc, app or api (default and unknown values) */
    public static String v1Source(String requested) {
        if (requested != null && V1_SOURCES.contains(requested.trim().toLowerCase(Locale.ROOT))) {
            return requested.trim().toLowerCase(Locale.ROOT);
        }
        return SOURCE_API;
    }

    /** equal texts, or both numbers with the same value ("12.50" = "12.5") */
    public static boolean sameValue(String a, String b) {
        if (Objects.equals(a, b)) return true;
        if (a == null || b == null) return false;
        if (a.trim().equals(b.trim())) return true;
        try {
            return Double.compare(Double.parseDouble(a.trim()), Double.parseDouble(b.trim())) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** equal notes; null and empty are the same */
    public static boolean sameNote(String a, String b) {
        String x = a == null ? "" : a;
        String y = b == null ? "" : b;
        return x.equals(y);
    }

    /**
     * @param existing the stored samples in the time frame of the written ones
     * @param written  the samples that are written (a later sample at the same time stamp wins, as in the insert)
     * @return an UPDATE per written sample that replaces a stored one with another value or note
     */
    public static List<Entry> updates(List<JsonSample> existing, List<JsonSample> written, Change change) {
        List<Entry> result = new ArrayList<>();
        if (existing == null || existing.isEmpty() || written == null || written.isEmpty()) return result;
        Map<Long, JsonSample> stored = byMillis(existing);
        Map<Long, JsonSample> sent = byMillis(written);
        for (Map.Entry<Long, JsonSample> e : sent.entrySet()) {
            JsonSample old = stored.get(e.getKey());
            if (old == null) continue;
            JsonSample now = e.getValue();
            if (sameValue(old.getValue(), now.getValue()) && sameNote(old.getNote(), now.getNote())) continue;
            Entry entry = change.entry(KIND_UPDATE, e.getKey());
            entry.oldValue = cut(old.getValue(), MAX_VALUE);
            entry.oldNote = cut(old.getNote(), MAX_NOTE);
            entry.newValue = cut(now.getValue(), MAX_VALUE);
            entry.newNote = cut(now.getNote(), MAX_NOTE);
            result.add(entry);
        }
        return result;
    }

    /** @return a DELETE per deleted sample */
    public static List<Entry> deletes(List<JsonSample> deleted, Change change) {
        List<Entry> result = new ArrayList<>();
        if (deleted == null) return result;
        for (Map.Entry<Long, JsonSample> e : byMillis(deleted).entrySet()) {
            Entry entry = change.entry(KIND_DELETE, e.getKey());
            entry.oldValue = cut(e.getValue().getValue(), MAX_VALUE);
            entry.oldNote = cut(e.getValue().getNote(), MAX_NOTE);
            result.add(entry);
        }
        return result;
    }

    /** @return the samples by time stamp (ms), ascending; unreadable time stamps are skipped */
    static TreeMap<Long, JsonSample> byMillis(List<JsonSample> samples) {
        TreeMap<Long, JsonSample> result = new TreeMap<>();
        for (JsonSample sample : samples) {
            Long millis = millis(sample.getTs());
            if (millis != null) result.put(millis, sample);
        }
        return result;
    }

    /** @return the ms of a sample time stamp, null if invalid */
    public static Long millis(String ts) {
        if (ts == null) return null;
        try {
            return JsonFactory.sampleDTF.parseDateTime(ts).getMillis();
        } catch (Exception e) {
            return null;
        }
    }

    /** @return the object id of the first target of a target text ({@code "<id>:<attribute>"}, several with ';') */
    public static Long firstTargetId(String value) {
        if (value == null) return null;
        String first = value.split(";", -1)[0].trim();
        int colon = first.indexOf(':');
        if (colon >= 0) first = first.substring(0, colon).trim();
        if (first.isEmpty()) return null;
        try {
            return Long.parseLong(first);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }

    // ---------------------------------------------------------------- SQL

    /**
     * @return whether the table exists (migration V18 applied); a missing table is checked again after a minute
     */
    public static boolean isAvailable(Connection connection) {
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
            logger.warn("Table {} is missing. Apply the database migration V18__Sample_History.sql "
                    + "(mysqldb: mvn flyway:migrate). Corrections are not recorded until then.", TABLE);
        }
        return schemaAvailable;
    }

    /** @return the ids of the rows that are the target of an "Output" object of a calculation (not in the bin) */
    public static Set<Long> calculationOutputs(Connection connection) throws SQLException {
        Map<Long, String> latest = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT s.object, s.value FROM sample s "
                + "JOIN object o ON o.id = s.object WHERE o.type = 'Output' AND o.deletets IS NULL "
                + "AND s.attribute = 'Output' ORDER BY s.object, s.timestamp");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) latest.put(rs.getLong(1), rs.getString(2));
        }
        Set<Long> result = new HashSet<>();
        for (String value : latest.values()) {
            Long target = firstTargetId(value);
            if (target != null) result.add(target);
        }
        return result;
    }

    /** inserts the entries in multi-row statements */
    public static void insert(Connection connection, List<Entry> entries) throws SQLException {
        for (int from = 0; from < entries.size(); from += INSERT_CHUNK) {
            List<Entry> chunk = entries.subList(from, Math.min(entries.size(), from + INSERT_CHUNK));
            StringBuilder sql = new StringBuilder("INSERT INTO " + TABLE + " (object, attribute, timestamp, kind, "
                    + "old_value, old_note, new_value, new_note, changed_at, user_id, user_name, reason, source) VALUES ");
            for (int i = 0; i < chunk.size(); i++) sql.append(i > 0 ? ", " : "").append("(?,?,?,?,?,?,?,?,?,?,?,?,?)");
            try (PreparedStatement ps = connection.prepareStatement(sql.toString())) {
                int p = 0;
                for (Entry e : chunk) {
                    ps.setLong(++p, e.object);
                    ps.setString(++p, e.attribute);
                    ps.setTimestamp(++p, new Timestamp(e.timestamp));
                    ps.setString(++p, e.kind);
                    ps.setString(++p, e.oldValue);
                    ps.setString(++p, e.oldNote);
                    ps.setString(++p, e.newValue);
                    ps.setString(++p, e.newNote);
                    ps.setTimestamp(++p, new Timestamp(e.changedAt));
                    ps.setLong(++p, e.userId);
                    ps.setString(++p, e.userName);
                    ps.setString(++p, e.reason);
                    ps.setString(++p, e.source);
                }
                ps.executeUpdate();
            }
        }
    }

    /** filters of {@link #read}; null = no filter */
    public static final class Filter {
        public Collection<Long> objects;
        public String attribute;
        /** time stamp of the sample, both inclusive */
        public Long from, until;
        /** time of the change, both inclusive */
        public Long changedFrom, changedUntil;
        public Long userId;
        public String userName;
        public String kind;
        public String source;
        public int limit = 100_000;
    }

    /** @return the entries, newest change first */
    public static List<Entry> read(Connection connection, Filter filter) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT id, object, attribute, timestamp, kind, old_value, old_note, "
                + "new_value, new_note, changed_at, user_id, user_name, reason, source FROM " + TABLE + " WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (filter.objects != null) {
            if (filter.objects.isEmpty()) return new ArrayList<>();
            sql.append(" AND object IN (");
            int i = 0;
            for (Long id : filter.objects) {
                sql.append(i++ > 0 ? "," : "").append("?");
                params.add(id);
            }
            sql.append(")");
        }
        if (filter.attribute != null) {
            sql.append(" AND attribute = ?");
            params.add(filter.attribute);
        }
        if (filter.from != null) {
            sql.append(" AND timestamp >= ?");
            params.add(new Timestamp(filter.from));
        }
        if (filter.until != null) {
            sql.append(" AND timestamp <= ?");
            params.add(new Timestamp(filter.until));
        }
        if (filter.changedFrom != null) {
            sql.append(" AND changed_at >= ?");
            params.add(new Timestamp(filter.changedFrom));
        }
        if (filter.changedUntil != null) {
            sql.append(" AND changed_at <= ?");
            params.add(new Timestamp(filter.changedUntil));
        }
        if (filter.userId != null) {
            sql.append(" AND user_id = ?");
            params.add(filter.userId);
        }
        if (filter.userName != null) {
            sql.append(" AND user_name = ?");
            params.add(filter.userName);
        }
        if (filter.kind != null) {
            sql.append(" AND kind = ?");
            params.add(filter.kind);
        }
        if (filter.source != null) {
            sql.append(" AND source = ?");
            params.add(filter.source);
        }
        sql.append(" ORDER BY changed_at DESC, id DESC LIMIT ").append(Math.max(1, filter.limit));
        List<Entry> result = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object param = params.get(i);
                if (param instanceof Long) ps.setLong(i + 1, (Long) param);
                else if (param instanceof Timestamp) ps.setTimestamp(i + 1, (Timestamp) param);
                else ps.setString(i + 1, (String) param);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Entry e = new Entry();
                    e.id = rs.getLong("id");
                    e.object = rs.getLong("object");
                    e.attribute = rs.getString("attribute");
                    e.timestamp = rs.getTimestamp("timestamp").getTime();
                    e.kind = rs.getString("kind");
                    e.oldValue = rs.getString("old_value");
                    e.oldNote = rs.getString("old_note");
                    e.newValue = rs.getString("new_value");
                    e.newNote = rs.getString("new_note");
                    e.changedAt = rs.getTimestamp("changed_at").getTime();
                    e.userId = rs.getLong("user_id");
                    e.userName = rs.getString("user_name");
                    e.reason = rs.getString("reason");
                    e.source = rs.getString("source");
                    result.add(e);
                }
            }
        }
        return result;
    }

    /** @return the number of entries per sample time stamp (ms) of the row in the frame (both inclusive, null = open) */
    public static Map<Long, Integer> counts(Connection connection, long object, String attribute, Long from, Long until)
            throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT timestamp, COUNT(*) FROM " + TABLE + " WHERE object = ? AND attribute = ?");
        if (from != null) sql.append(" AND timestamp >= ?");
        if (until != null) sql.append(" AND timestamp <= ?");
        sql.append(" GROUP BY timestamp");
        Map<Long, Integer> result = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(sql.toString())) {
            int p = 0;
            ps.setLong(++p, object);
            ps.setString(++p, attribute);
            if (from != null) ps.setTimestamp(++p, new Timestamp(from));
            if (until != null) ps.setTimestamp(++p, new Timestamp(until));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.put(rs.getTimestamp(1).getTime(), rs.getInt(2));
            }
        }
        return result;
    }
}
