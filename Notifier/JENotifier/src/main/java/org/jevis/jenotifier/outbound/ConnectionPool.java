/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of Notifier.
 * <p>
 * Notifier is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * Notifier is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * Notifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * Notifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier.outbound;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Open connections of a driver per connection object. A connection is opened again when the settings fingerprint of
 * the object changes, and closed when it was not used for the idle time. Used by one command per connection object at
 * a time (the command loop guarantees it); a connection in use is never closed as idle.
 *
 * @param <C> the connection type of the driver
 */
public final class ConnectionPool<C> {
    private static final Logger logger = LogManager.getLogger(ConnectionPool.class);

    public interface Opener<C> {
        C open() throws Exception;
    }

    public interface Closer<C> {
        void close(C connection) throws Exception;
    }

    private static final class Entry<C> {
        final C connection;
        final String fingerprint;
        long lastUsed;
        boolean inUse;

        Entry(C connection, String fingerprint, long now) {
            this.connection = connection;
            this.fingerprint = fingerprint;
            this.lastUsed = now;
        }
    }

    private final String driverName;
    private final Closer<C> closer;
    private final LongSupplier clock;
    private final Map<Long, Entry<C>> entries = new HashMap<>();

    public ConnectionPool(String driverName, Closer<C> closer) {
        this(driverName, closer, System::currentTimeMillis);
    }

    public ConnectionPool(String driverName, Closer<C> closer, LongSupplier clock) {
        this.driverName = driverName;
        this.closer = closer;
        this.clock = clock;
    }

    /**
     * The open connection of the object, a new one if there is none or the settings changed. Call {@link #release}
     * (or {@link #invalidate}) when done.
     */
    public C acquire(long id, String fingerprint, Opener<C> opener) throws Exception {
        Entry<C> stale = null;
        synchronized (this) {
            Entry<C> e = entries.get(id);
            if (e != null && e.fingerprint.equals(fingerprint)) {
                e.inUse = true;
                e.lastUsed = clock.getAsLong();
                return e.connection;
            }
            if (e != null) {
                entries.remove(id);
                stale = e;
            }
        }
        if (stale != null) {
            logger.info("{}: settings of connection {} changed, connecting again", driverName, id);
            closeQuietly(id, stale.connection);
        }
        C connection = opener.open();
        synchronized (this) {
            Entry<C> e = new Entry<>(connection, fingerprint, clock.getAsLong());
            e.inUse = true;
            entries.put(id, e);
        }
        return connection;
    }

    public synchronized void release(long id) {
        Entry<C> e = entries.get(id);
        if (e != null) {
            e.inUse = false;
            e.lastUsed = clock.getAsLong();
        }
    }

    /** closes and forgets the connection (after an I/O error) */
    public void invalidate(long id) {
        Entry<C> e;
        synchronized (this) {
            e = entries.remove(id);
        }
        if (e != null) closeQuietly(id, e.connection);
    }

    public void closeIdle(long idleMillis) {
        List<Map.Entry<Long, Entry<C>>> idle = new ArrayList<>();
        synchronized (this) {
            long now = clock.getAsLong();
            Iterator<Map.Entry<Long, Entry<C>>> it = entries.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Long, Entry<C>> e = it.next();
                if (!e.getValue().inUse && now - e.getValue().lastUsed >= idleMillis) {
                    idle.add(Map.entry(e.getKey(), e.getValue()));
                    it.remove();
                }
            }
        }
        for (Map.Entry<Long, Entry<C>> e : idle) {
            logger.info("{}: closing idle connection {}", driverName, e.getKey());
            closeQuietly(e.getKey(), e.getValue().connection);
        }
    }

    public void closeAll() {
        List<Map.Entry<Long, Entry<C>>> all;
        synchronized (this) {
            all = new ArrayList<>(entries.entrySet());
            entries.clear();
        }
        for (Map.Entry<Long, Entry<C>> e : all) closeQuietly(e.getKey(), e.getValue().connection);
    }

    /** true if a connection of the object is open */
    public synchronized boolean isOpen(long id) {
        return entries.containsKey(id);
    }

    public synchronized int size() {
        return entries.size();
    }

    private void closeQuietly(long id, C connection) {
        try {
            closer.close(connection);
        } catch (Exception ex) {
            logger.debug("{}: closing connection {} failed: {}", driverName, id, ex.toString());
        }
    }
}
