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
package org.jevis.commons.ws.sql.userlog;

import org.jevis.commons.ws.json.JsonUserLogEntry;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

import static org.junit.Assert.*;

/**
 * The export reads the whole user log of a server: in blocks along the primary keys, never with a sort (a sort of a
 * large log filled the database's temporary folder on a live server).
 */
public class UserLogStreamTest {

    /** a store over lists: old samples per user and table rows, both in key order */
    static class ListStore extends UserLogStore {
        final Map<Long, List<JsonUserLogEntry>> legacy = new LinkedHashMap<>();
        final List<JsonUserLogEntry> table = new ArrayList<>();
        final List<String> calls = new ArrayList<>();
        int maxBlock;

        ListStore() {
            super(null);
        }

        @Override
        public boolean isSchemaAvailable() {
            return true;
        }

        @Override
        public Map<Long, String> users() {
            Map<Long, String> m = new LinkedHashMap<>();
            for (Long id : legacy.keySet()) m.put(id, "u" + id);
            return m;
        }

        @Override
        public List<JsonUserLogEntry> queryLegacyAfter(long userId, String userName, long afterMs, Long until, int limit) {
            calls.add("legacy " + userId + " >" + afterMs);
            List<JsonUserLogEntry> r = new ArrayList<>();
            for (JsonUserLogEntry e : legacy.get(userId)) {
                if (e.getTimestamp() > afterMs && (until == null || e.getTimestamp() <= until) && r.size() < limit) r.add(e);
            }
            maxBlock = Math.max(maxBlock, r.size());
            return r;
        }

        @Override
        public List<JsonUserLogEntry> queryAfterId(long afterId, Long from, Long until, int limit) {
            calls.add("table >" + afterId);
            List<JsonUserLogEntry> r = new ArrayList<>();
            for (JsonUserLogEntry e : table) {
                boolean in = (from == null || e.getTimestamp() >= from) && (until == null || e.getTimestamp() <= until);
                if (e.getId() > afterId && in && r.size() < limit) r.add(e);
            }
            maxBlock = Math.max(maxBlock, r.size());
            return r;
        }
    }

    private static JsonUserLogEntry entry(long id, long user, long ts) {
        JsonUserLogEntry e = new JsonUserLogEntry();
        e.setId(id);
        e.setUserId(user);
        e.setTimestamp(ts);
        return e;
    }

    @Test
    public void everyEntryOnceInBlocksOldSamplesFirst() throws Exception {
        ListStore store = new ListStore();
        store.legacy.put(7L, new ArrayList<>());
        for (int i = 1; i <= 5; i++) store.legacy.get(7L).add(entry(0, 7, i * 1000L));
        store.legacy.put(8L, new ArrayList<>());
        for (long id = 1; id <= 23; id++) store.table.add(entry(id, 8, 100_000 + id));

        List<JsonUserLogEntry> got = new ArrayList<>();
        UserLogService.stream(store, null, null, 4, got::add);

        assertEquals(28, got.size());
        assertEquals(1000L, (long) got.get(0).getTimestamp());
        assertEquals(5000L, (long) got.get(4).getTimestamp());
        for (int i = 0; i < 23; i++) assertEquals(i + 1L, (long) got.get(5 + i).getId());
        assertTrue("blocks are bounded", store.maxBlock <= 4);
        assertTrue(store.calls.contains("legacy 7 >4000"));
        assertTrue(store.calls.contains("table >20"));
    }

    @Test
    public void boundsAreApplied() throws Exception {
        ListStore store = new ListStore();
        store.legacy.put(7L, new ArrayList<>(Arrays.asList(entry(0, 7, 1000), entry(0, 7, 2000), entry(0, 7, 3000))));
        for (long id = 1; id <= 6; id++) store.table.add(entry(id, 7, id * 1000));

        List<Long> times = new ArrayList<>();
        UserLogService.stream(store, 2000L, 4000L, 2, e -> times.add(e.getTimestamp()));

        assertEquals(Arrays.asList(2000L, 3000L, 2000L, 3000L, 4000L), times);
        assertTrue("old samples start just before the period", store.calls.contains("legacy 7 >1999"));
    }

    /** the statements of the real store read along the primary keys and sort only by them */
    @Test
    public void statementsSortOnlyByPrimaryKeys() throws SQLException {
        List<String> sql = new ArrayList<>();
        UserLogStore store = new UserLogStore(recordingConnection(sql));
        store.queryAfterId(0, 1L, 2L, 10);
        store.queryAfterId(0, null, null, 10);
        store.queryLegacyAfter(5, "u", 0, 2L, 10);
        store.queryLegacyAfter(5, "u", 0, null, 10);
        store.users();

        assertEquals(5, sql.size());
        for (String s : sql.subList(0, 2)) {
            assertTrue(s, s.contains("FROM user_log WHERE id > ?"));
            assertTrue(s, s.endsWith("ORDER BY id LIMIT ?"));
        }
        for (String s : sql.subList(2, 4)) {
            assertTrue(s, s.contains("FROM sample WHERE object = ? AND attribute = '" + UserLogUtil.LEGACY_ATTRIBUTE + "' AND timestamp > ?"));
            assertTrue(s, s.endsWith("ORDER BY timestamp LIMIT ?"));
            assertFalse("no join that would need a sort", s.contains("JOIN"));
        }
    }

    private static Connection recordingConnection(List<String> sql) {
        ResultSet empty = (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[]{ResultSet.class},
                (p, m, a) -> m.getName().equals("next") ? false : null);
        PreparedStatement ps = (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class}, (p, m, a) -> m.getName().equals("executeQuery") ? empty : null);
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (p, m, a) -> {
                    if (m.getName().equals("prepareStatement")) {
                        sql.add((String) a[0]);
                        return ps;
                    }
                    return null;
                });
    }
}
