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

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;

import static org.junit.Assert.*;

/**
 * Tender point 14: the command store (atomic claim, result, late result, cancel, timeout sweep, keyset paging, purge)
 * in memory, and the SQL of the table store on a recording connection.
 */
public class DeviceCommandStoreTest {

    private static final long T0 = 1_800_000_000_000L;

    private static DeviceCommand command(long point, Long site, long at) {
        DeviceCommand c = new DeviceCommand();
        c.writePoint = point;
        c.site = site;
        c.value = "21.5";
        c.requestedBy = 7;
        c.requestedName = "operator";
        c.requestedAt = at;
        c.source = DeviceCommand.SOURCE_WEB;
        c.timeoutSeconds = 30;
        return c;
    }

    @Test
    public void claimIsAtomicAndOnlyFromPending() throws Exception {
        DeviceCommandMemoryStore store = new DeviceCommandMemoryStore();
        DeviceCommand c = store.insert(command(10, 1L, T0));
        assertEquals(1, c.id);
        assertEquals(c.id, store.open(10).id);
        assertEquals(1, store.pending(10).size());
        assertTrue(store.claim(c.id, 50, T0 + 1000));
        assertFalse("a second instance cannot claim it", store.claim(c.id, 51, T0 + 1000));
        assertTrue(store.pending(10).isEmpty());
        assertEquals(DeviceCommand.CLAIMED, store.get(c.id).status);
        assertEquals(Long.valueOf(50), store.get(c.id).notifier);
        assertFalse("claimed commands cannot be cancelled", store.cancel(c.id, T0 + 2000));
        assertEquals(c.id, store.open(10).id);
    }

    @Test
    public void resultOnlyFromTheClaimingInstance() throws Exception {
        DeviceCommandMemoryStore store = new DeviceCommandMemoryStore();
        DeviceCommand c = store.insert(command(10, 1L, T0));
        assertEquals(DeviceCommandStore.Finish.REFUSED, store.finish(c.id, 50, DeviceCommand.WRITTEN, null, null, null, T0));
        store.claim(c.id, 50, T0 + 1000);
        assertEquals(DeviceCommandStore.Finish.REFUSED, store.finish(c.id, 51, DeviceCommand.WRITTEN, "20", "21.5", null, T0 + 2000));
        assertEquals(DeviceCommandStore.Finish.DONE, store.finish(c.id, 50, DeviceCommand.WRITTEN, "20", "21.5", null, T0 + 2000));
        DeviceCommand done = store.get(c.id);
        assertEquals(DeviceCommand.WRITTEN, done.status);
        assertEquals("20", done.oldValue);
        assertEquals("21.5", done.readbackValue);
        assertEquals(Long.valueOf(T0 + 2000), done.finishedAt);
        assertNull(store.open(10));
        assertEquals(DeviceCommandStore.Finish.REFUSED, store.finish(c.id, 50, DeviceCommand.FAILED, null, null, "again", T0 + 3000));
        try {
            store.finish(c.id, 50, DeviceCommand.TIMEOUT, null, null, null, T0);
            fail("only WRITTEN or FAILED");
        } catch (IllegalArgumentException expected) {
            /* ok */
        }
    }

    @Test
    public void sweepSetsTimeoutAndALateResultIsKeptInTheMessage() throws Exception {
        DeviceCommandMemoryStore store = new DeviceCommandMemoryStore();
        DeviceCommand claimed = store.insert(command(10, 1L, T0));
        DeviceCommand pending = store.insert(command(11, 1L, T0));
        DeviceCommand fresh = store.insert(command(12, 1L, T0 + 30_000));
        store.claim(claimed.id, 50, T0 + 1000);
        assertEquals("within timeout + 5 s nothing happens", 0, store.sweep(T0 + 35_000));
        assertEquals(2, store.sweep(T0 + 35_001));
        assertEquals(DeviceCommand.TIMEOUT, store.get(claimed.id).status);
        assertEquals(DeviceCommand.TIMEOUT, store.get(pending.id).status);
        assertEquals(DeviceCommand.PENDING, store.get(fresh.id).status);
        assertEquals(DeviceCommandSqlStore.TIMEOUT_MESSAGE, store.get(pending.id).message);
        assertEquals(DeviceCommandStore.Finish.LATE, store.finish(claimed.id, 50, DeviceCommand.WRITTEN, "20", "21.5", "slow", T0 + 40_000));
        DeviceCommand late = store.get(claimed.id);
        assertEquals("the status stays", DeviceCommand.TIMEOUT, late.status);
        assertEquals("Late result WRITTEN: slow", late.message);
        assertEquals("21.5", late.readbackValue);
        assertEquals(DeviceCommandStore.Finish.REFUSED, store.finish(pending.id, 50, DeviceCommand.WRITTEN, null, null, null, T0 + 40_000));
    }

    @Test
    public void cancelOnlyPending() throws Exception {
        DeviceCommandMemoryStore store = new DeviceCommandMemoryStore();
        DeviceCommand c = store.insert(command(10, 1L, T0));
        assertTrue(store.cancel(c.id, T0 + 1));
        assertEquals(DeviceCommand.CANCELLED, store.get(c.id).status);
        assertFalse(store.cancel(c.id, T0 + 2));
        assertFalse(store.claim(c.id, 50, T0 + 3));
    }

    @Test
    public void queryNewestFirstWithKeysetPagingAndLatestPerPoint() throws Exception {
        DeviceCommandMemoryStore store = new DeviceCommandMemoryStore();
        for (int i = 0; i < 7; i++) {
            DeviceCommand c = store.insert(command(i % 2 == 0 ? 10 : 11, 1L, T0 + i * 1000L));
            if (i < 6) store.cancel(c.id, T0 + i * 1000L + 1);
        }
        DeviceCommand.Filter f = new DeviceCommand.Filter();
        f.points = Arrays.asList(10L, 11L);
        f.limit = 3;
        List<DeviceCommand> page1 = store.query(f);
        assertEquals(Arrays.asList(7L, 6L, 5L), ids(page1));
        f.beforeId = page1.get(2).id;
        assertEquals(Arrays.asList(4L, 3L, 2L), ids(store.query(f)));
        f.beforeId = 2L;
        assertEquals(Collections.singletonList(1L), ids(store.query(f)));

        DeviceCommand.Filter only10 = new DeviceCommand.Filter();
        only10.points = Collections.singletonList(10L);
        only10.statuses = Collections.singletonList(DeviceCommand.PENDING);
        assertEquals(Collections.singletonList(7L), ids(store.query(only10)));
        DeviceCommand.Filter period = new DeviceCommand.Filter();
        period.from = T0 + 2000;
        period.until = T0 + 3000;
        assertEquals(Arrays.asList(4L, 3L), ids(store.query(period)));

        Map<Long, DeviceCommand> latest = store.latest(Arrays.asList(10L, 11L, 12L));
        assertEquals(7L, latest.get(10L).id);
        assertEquals(6L, latest.get(11L).id);
        assertFalse(latest.containsKey(12L));
    }

    @Test
    public void purgeCountsAndDeletesBySiteOrPoint() throws Exception {
        DeviceCommandMemoryStore store = new DeviceCommandMemoryStore();
        store.insert(command(10, 1L, T0));
        store.insert(command(10, 2L, T0));
        store.insert(command(99, 1L, T0));
        store.insert(command(20, 3L, T0));
        Set<Long> subtree = new HashSet<>(Arrays.asList(1L, 10L));
        assertEquals(3, store.countForObjects(subtree));
        assertEquals(3, store.deleteForObjects(subtree));
        assertEquals(1, store.all().size());
        assertEquals(20, store.all().get(0).writePoint);
    }

    private static List<Long> ids(List<DeviceCommand> list) {
        List<Long> ids = new ArrayList<>();
        for (DeviceCommand c : list) ids.add(c.id);
        return ids;
    }

    // ---------------------------------------------------------------- SQL

    /** a connection that records the statements and parameters and answers updates with {@code updates} */
    static final class Recorder {
        final List<String> sql = new ArrayList<>();
        final List<List<Object>> params = new ArrayList<>();
        int updates = 1;

        Connection connection() {
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{Connection.class}, (proxy, method, args) -> {
                if (method.getName().equals("prepareStatement")) {
                    sql.add((String) args[0]);
                    List<Object> p = new ArrayList<>();
                    params.add(p);
                    return statement(p);
                }
                if (method.getName().equals("close")) return null;
                throw new UnsupportedOperationException(method.getName());
            });
        }

        private PreparedStatement statement(List<Object> p) {
            return (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{PreparedStatement.class}, (proxy, method, args) -> {
                String name = method.getName();
                if (name.startsWith("set")) {
                    while (p.size() < (int) args[0]) p.add(null);
                    p.set((int) args[0] - 1, name.equals("setNull") ? null : args[1]);
                    return null;
                }
                if (name.equals("executeUpdate")) return updates;
                if (name.equals("executeQuery") || name.equals("getGeneratedKeys")) return emptyResult();
                if (name.equals("close")) return null;
                throw new UnsupportedOperationException(name);
            });
        }

        private ResultSet emptyResult() {
            return (ResultSet) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{ResultSet.class}, (proxy, method, args) -> {
                if (method.getName().equals("next")) return false;
                if (method.getName().equals("close")) return null;
                throw new UnsupportedOperationException(method.getName());
            });
        }
    }

    @Test
    public void sqlClaimFinishCancelAndSweepAreGuardedByStatus() throws Exception {
        Recorder rec = new Recorder();
        DeviceCommandSqlStore store = new DeviceCommandSqlStore(rec.connection());
        assertTrue(store.claim(5, 50, T0));
        assertTrue(rec.sql.get(0).contains("SET status = 'CLAIMED', notifier = ?, claimed_at = ? WHERE id = ? AND status = 'PENDING'"));
        assertEquals(Arrays.asList(50L, rec.params.get(0).get(1), 5L), rec.params.get(0));

        assertEquals(DeviceCommandStore.Finish.DONE, store.finish(5, 50, DeviceCommand.WRITTEN, "20", "21.5", null, T0));
        assertTrue(rec.sql.get(1).contains("WHERE id = ? AND status = 'CLAIMED' AND notifier = ?"));

        rec.updates = 0;
        assertEquals(DeviceCommandStore.Finish.REFUSED, store.finish(5, 50, DeviceCommand.FAILED, null, null, "x", T0));
        assertTrue("then the late result of a timed out command", rec.sql.get(3).contains("WHERE id = ? AND status = 'TIMEOUT' AND notifier = ?"));
        assertEquals("Late result FAILED: x", rec.params.get(3).get(2));

        assertFalse(store.cancel(5, T0));
        assertTrue(rec.sql.get(4).contains("SET status = 'CANCELLED', finished_at = ? WHERE id = ? AND status = 'PENDING'"));

        rec.updates = 2;
        assertEquals(2, store.sweep(T0));
        String sweep = rec.sql.get(5);
        assertTrue(sweep.contains("SET status = 'TIMEOUT'"));
        assertTrue(sweep.contains("WHERE status IN ('PENDING','CLAIMED')"));
        assertTrue(sweep.contains("TIMESTAMPADD(SECOND, COALESCE(timeout_s, 30) + 5, requested_at) < ?"));
    }

    @Test
    public void sqlQueryUsesKeysetPagingAndPurgeMatchesSiteOrPoint() throws Exception {
        Recorder rec = new Recorder();
        DeviceCommandSqlStore store = new DeviceCommandSqlStore(rec.connection());
        DeviceCommand.Filter f = new DeviceCommand.Filter();
        f.points = Arrays.asList(10L, 11L);
        f.statuses = Collections.singletonList(DeviceCommand.WRITTEN);
        f.beforeId = 100L;
        f.limit = 500;
        assertTrue(store.query(f).isEmpty());
        String query = rec.sql.get(0);
        assertTrue(query.contains("write_point IN (?,?)"));
        assertTrue(query.contains("status IN (?)"));
        assertTrue(query.contains("id < ?"));
        assertTrue(query.endsWith("ORDER BY id DESC LIMIT ?"));
        assertEquals(Arrays.asList(10L, 11L, DeviceCommand.WRITTEN, 100L, 500), rec.params.get(0));

        DeviceCommand.Filter none = new DeviceCommand.Filter();
        none.points = Collections.emptyList();
        assertTrue(store.query(none).isEmpty());
        assertEquals("no statement for an empty point list", 1, rec.sql.size());

        rec.updates = 4;
        assertEquals(4, store.deleteForObjects(Arrays.asList(1L, 10L)));
        assertEquals("DELETE FROM device_command WHERE site IN (?,?) OR write_point IN (?,?)", rec.sql.get(1));
        assertEquals(Arrays.asList(1L, 10L, 1L, 10L), rec.params.get(1));
        assertEquals(0, store.countForObjects(Arrays.asList(1L, 10L)));
        assertEquals("SELECT id FROM device_command WHERE site IN (?,?) OR write_point IN (?,?)", rec.sql.get(2));
    }

    @Test
    public void deletedPointsCancelOnlyPendingCommands() throws Exception {
        DeviceCommandMemoryStore store = new DeviceCommandMemoryStore();
        DeviceCommand pending = store.insert(command(10, 1L, T0));
        DeviceCommand claimed = store.insert(command(11, 1L, T0));
        DeviceCommand other = store.insert(command(12, 1L, T0));
        store.claim(claimed.id, 50, T0);
        assertEquals(1, store.cancelForPoints(Arrays.asList(10L, 11L, 1L), T0 + 5));
        assertEquals(DeviceCommand.CANCELLED, store.get(pending.id).status);
        assertEquals(DeviceCommand.POINT_DELETED_MESSAGE, store.get(pending.id).message);
        assertEquals("claimed: result or timeout", DeviceCommand.CLAIMED, store.get(claimed.id).status);
        assertEquals(DeviceCommand.PENDING, store.get(other.id).status);

        Recorder rec = new Recorder();
        rec.updates = 1;
        assertEquals(1, new DeviceCommandSqlStore(rec.connection()).cancelForPoints(Arrays.asList(10L, 11L), T0));
        assertEquals("UPDATE device_command SET status = 'CANCELLED', message = ?, finished_at = ? WHERE status = 'PENDING' "
                + "AND write_point IN (?,?)", rec.sql.get(0));
        assertEquals(DeviceCommand.POINT_DELETED_MESSAGE, rec.params.get(0).get(0));
        assertEquals(Arrays.asList(10L, 11L), rec.params.get(0).subList(2, 4));
    }
}
