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

import java.util.*;

/**
 * {@link DeviceCommandStore} in memory with the same rules as the table (tests of the web service and of the
 * JENotifier flow). Thread safe; returns copies.
 */
public class DeviceCommandMemoryStore implements DeviceCommandStore {

    private final TreeMap<Long, DeviceCommand> rows = new TreeMap<>();
    private long nextId = 1;

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public synchronized DeviceCommand insert(DeviceCommand command) {
        command.id = nextId++;
        command.value = DeviceCommand.truncate(command.value, DeviceCommand.MAX_VALUE_LENGTH);
        command.reason = DeviceCommand.truncate(command.reason, DeviceCommand.MAX_REASON_LENGTH);
        command.target = DeviceCommand.truncate(command.target, DeviceCommand.MAX_TARGET_LENGTH);
        rows.put(command.id, command.copy());
        return command;
    }

    @Override
    public synchronized DeviceCommand get(long id) {
        DeviceCommand c = rows.get(id);
        return c != null ? c.copy() : null;
    }

    @Override
    public synchronized DeviceCommand open(long point) {
        for (DeviceCommand c : rows.descendingMap().values()) {
            if (c.writePoint == point && c.isOpen()) return c.copy();
        }
        return null;
    }

    @Override
    public synchronized Map<Long, DeviceCommand> latest(Collection<Long> points) {
        Map<Long, DeviceCommand> result = new HashMap<>();
        for (DeviceCommand c : rows.values()) {
            if (points.contains(c.writePoint)) result.put(c.writePoint, c.copy());
        }
        return result;
    }

    @Override
    public synchronized List<DeviceCommand> pending(int limit) {
        List<DeviceCommand> result = new ArrayList<>();
        for (DeviceCommand c : rows.values()) {
            if (DeviceCommand.PENDING.equals(c.status) && result.size() < limit) result.add(c.copy());
        }
        return result;
    }

    @Override
    public synchronized boolean claim(long id, long notifier, long now) {
        DeviceCommand c = rows.get(id);
        if (c == null || !DeviceCommand.PENDING.equals(c.status)) return false;
        c.status = DeviceCommand.CLAIMED;
        c.notifier = notifier;
        c.claimedAt = now;
        return true;
    }

    @Override
    public synchronized Finish finish(long id, long notifier, String status, String oldValue, String readbackValue, String message, long now) {
        if (!DeviceCommand.WRITTEN.equals(status) && !DeviceCommand.FAILED.equals(status)) {
            throw new IllegalArgumentException("Invalid result status " + status);
        }
        DeviceCommand c = rows.get(id);
        if (c == null || c.notifier == null || c.notifier != notifier) return Finish.REFUSED;
        if (DeviceCommand.CLAIMED.equals(c.status)) {
            c.status = status;
            c.finishedAt = now;
            c.oldValue = DeviceCommand.truncate(oldValue, DeviceCommand.MAX_VALUE_LENGTH);
            c.readbackValue = DeviceCommand.truncate(readbackValue, DeviceCommand.MAX_VALUE_LENGTH);
            c.message = DeviceCommand.truncate(message, DeviceCommand.MAX_MESSAGE_LENGTH);
            return Finish.DONE;
        }
        if (DeviceCommand.TIMEOUT.equals(c.status)) {
            c.oldValue = DeviceCommand.truncate(oldValue, DeviceCommand.MAX_VALUE_LENGTH);
            c.readbackValue = DeviceCommand.truncate(readbackValue, DeviceCommand.MAX_VALUE_LENGTH);
            c.message = DeviceCommand.truncate(DeviceCommandSqlStore.lateMessage(status, message), DeviceCommand.MAX_MESSAGE_LENGTH);
            return Finish.LATE;
        }
        return Finish.REFUSED;
    }

    @Override
    public synchronized boolean cancel(long id, long now) {
        DeviceCommand c = rows.get(id);
        if (c == null || !DeviceCommand.PENDING.equals(c.status)) return false;
        c.status = DeviceCommand.CANCELLED;
        c.finishedAt = now;
        return true;
    }

    @Override
    public synchronized int cancelForPoints(Collection<Long> points, long now) {
        int count = 0;
        for (DeviceCommand c : rows.values()) {
            if (!points.contains(c.writePoint) || !DeviceCommand.PENDING.equals(c.status)) continue;
            c.status = DeviceCommand.CANCELLED;
            c.message = DeviceCommand.POINT_DELETED_MESSAGE;
            c.finishedAt = now;
            count++;
        }
        return count;
    }

    @Override
    public synchronized int sweep(long now) {
        int count = 0;
        for (DeviceCommand c : rows.values()) {
            if (c.isOpen() && c.deadline() < now) {
                c.status = DeviceCommand.TIMEOUT;
                c.finishedAt = now;
                if (c.message == null) c.message = DeviceCommandSqlStore.TIMEOUT_MESSAGE;
                count++;
            }
        }
        return count;
    }

    @Override
    public synchronized List<DeviceCommand> query(DeviceCommand.Filter f) {
        List<DeviceCommand> result = new ArrayList<>();
        for (DeviceCommand c : rows.descendingMap().values()) {
            if (result.size() >= f.limit) break;
            if (f.points != null && !f.points.contains(c.writePoint)) continue;
            if (f.sites != null && (c.site == null || !f.sites.contains(c.site))) continue;
            if (f.from != null && c.requestedAt < f.from) continue;
            if (f.until != null && c.requestedAt > f.until) continue;
            if (f.statuses != null && !f.statuses.isEmpty() && !f.statuses.contains(c.status)) continue;
            if (f.beforeId != null && c.id >= f.beforeId) continue;
            result.add(c.copy());
        }
        return result;
    }

    @Override
    public synchronized long countForObjects(Collection<Long> objects) {
        long count = 0;
        for (DeviceCommand c : rows.values()) if (matches(c, objects)) count++;
        return count;
    }

    @Override
    public synchronized long deleteForObjects(Collection<Long> objects) {
        long count = 0;
        Iterator<DeviceCommand> it = rows.values().iterator();
        while (it.hasNext()) {
            if (matches(it.next(), objects)) {
                it.remove();
                count++;
            }
        }
        return count;
    }

    private static boolean matches(DeviceCommand c, Collection<Long> objects) {
        return objects.contains(c.writePoint) || (c.site != null && objects.contains(c.site));
    }

    /** all rows (tests) */
    public synchronized List<DeviceCommand> all() {
        List<DeviceCommand> result = new ArrayList<>();
        for (DeviceCommand c : rows.values()) result.add(c.copy());
        return result;
    }

    /** changes a row directly (tests: e.g. an old request time) */
    public synchronized void update(DeviceCommand command) {
        rows.put(command.id, command.copy());
    }
}
