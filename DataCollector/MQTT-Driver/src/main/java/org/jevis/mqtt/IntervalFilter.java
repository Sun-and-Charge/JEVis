/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MQTT-Driver.
 * <p>
 * MQTT-Driver is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * MQTT-Driver is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MQTT-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MQTT-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mqtt;

import org.joda.time.DateTimeZone;

import java.util.*;

/**
 * "Minimum Interval": at most one value per interval, the last one (by time stamp) of the interval. Intervals are
 * aligned to local midnight of the zone (for lengths that divide a day) by counting from the epoch in local time. The
 * interval that is still running is kept back until it has ended; values for an interval already passed on are
 * dropped. Keeps state between runs, so one filter belongs to one channel of a standing connection.
 */
public final class IntervalFilter {

    private final long intervalMillis;
    private final DateTimeZone zone;
    /** the value kept back for the running interval */
    private ParsedValue pending;
    private Long pendingInterval;
    /** the newest interval whose value was passed on */
    private Long lastInterval;

    public IntervalFilter(long intervalSeconds, DateTimeZone zone) {
        if (intervalSeconds <= 0) throw new IllegalArgumentException("interval must be positive");
        this.intervalMillis = intervalSeconds * 1000L;
        this.zone = zone != null ? zone : DateTimeZone.UTC;
    }

    public long intervalSeconds() {
        return intervalMillis / 1000L;
    }

    public DateTimeZone zone() {
        return zone;
    }

    /** the number of the interval the instant falls in */
    long interval(long millis) {
        long local = millis + zone.getOffset(millis);
        return Math.floorDiv(local, intervalMillis);
    }

    /** the end (exclusive, epoch ms) of the interval that contains the instant */
    long intervalEnd(long millis) {
        long local = (interval(millis) + 1) * intervalMillis;
        return local - zone.getOffset(millis);
    }

    /** the state of the filter, to go back to it when the import of the values of {@link #apply} failed */
    public static final class State {
        private final Long lastInterval;
        private final ParsedValue pending;
        private final Long pendingInterval;

        private State(Long lastInterval, ParsedValue pending, Long pendingInterval) {
            this.lastInterval = lastInterval;
            this.pending = pending;
            this.pendingInterval = pendingInterval;
        }
    }

    public synchronized State snapshot() {
        return new State(lastInterval, pending, pendingInterval);
    }

    public synchronized void restore(State state) {
        lastInterval = state.lastInterval;
        pending = state.pending;
        pendingInterval = state.pendingInterval;
    }

    /**
     * The values to import from the new values (any order) at time {@code now}: the last value of each ended interval,
     * oldest first. The last value of the running interval is kept for a later call.
     */
    public synchronized List<ParsedValue> apply(List<ParsedValue> values, long now) {
        List<ParsedValue> all = new ArrayList<>(values.size() + 1);
        if (pending != null) all.add(pending);
        all.addAll(values);
        /* stable sort: equal time stamps keep their arrival order, so the later message wins */
        all.sort(Comparator.comparingLong(v -> v.timestamp.getMillis()));
        TreeMap<Long, ParsedValue> lastPerInterval = new TreeMap<>();
        for (ParsedValue v : all) {
            long i = interval(v.timestamp.getMillis());
            if (lastInterval != null && i <= lastInterval) continue;
            lastPerInterval.put(i, v);
        }
        pending = null;
        pendingInterval = null;
        List<ParsedValue> out = new ArrayList<>();
        for (Map.Entry<Long, ParsedValue> e : lastPerInterval.entrySet()) {
            if (intervalEnd(e.getValue().timestamp.getMillis()) > now) {
                /* still running: only the newest interval can be (all later ones are in the future) */
                if (pendingInterval == null || e.getKey() > pendingInterval) {
                    pending = e.getValue();
                    pendingInterval = e.getKey();
                }
                continue;
            }
            out.add(e.getValue());
            lastInterval = e.getKey();
        }
        return out;
    }

    /** the value kept back, null if none (for tests and logging) */
    public synchronized ParsedValue pending() {
        return pending;
    }
}
