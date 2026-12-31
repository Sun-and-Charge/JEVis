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

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tender point 14 (docs/WRITE-BACK.md section 4): the heartbeats of the JENotifier instances, in memory. An instance
 * that has not been seen for {@link #UNREACHABLE_AFTER_MS} is unreachable; new commands for its control points answer
 * 503. After a restart of the web service the instances are unknown until their next heartbeat (at most ~25 s).
 */
final class NotifierRegistry {

    static final long UNREACHABLE_AFTER_MS = 120_000L;
    private static final NotifierRegistry INSTANCE = new NotifierRegistry(System.currentTimeMillis());

    /** one instance as seen in its last heartbeat */
    static final class Instance {
        final long serviceId;
        final long lastSeen;
        final String version;
        final String host;
        final List<String> drivers;
        /** the instance serves control points without a JENotifier (attribute "Default" of the service object) */
        final boolean isDefault;

        Instance(long serviceId, long lastSeen, String version, String host, List<String> drivers, boolean isDefault) {
            this.serviceId = serviceId;
            this.lastSeen = lastSeen;
            this.version = version;
            this.host = host;
            this.drivers = drivers == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(drivers));
            this.isDefault = isDefault;
        }

        boolean seenWithin(long now) {
            return now - lastSeen <= UNREACHABLE_AFTER_MS;
        }
    }

    private final Map<Long, Instance> instances = new ConcurrentHashMap<>();
    /** start of the web service: heartbeats are kept in memory only */
    private final long startedAt;

    NotifierRegistry(long startedAt) {
        this.startedAt = startedAt;
    }

    /**
     * Within {@link #UNREACHABLE_AFTER_MS} after the start an instance that has not been seen yet counts as reachable
     * (its heartbeat may simply not have arrived again); commands stay PENDING until claimed or timed out.
     */
    boolean inStartGrace(long now) {
        return now - startedAt <= UNREACHABLE_AFTER_MS;
    }

    static NotifierRegistry get() {
        return INSTANCE;
    }

    void record(long serviceId, String version, String host, List<String> drivers, boolean isDefault, long now) {
        instances.put(serviceId, new Instance(serviceId, now, version, host, drivers, isDefault));
    }

    Instance instance(long serviceId) {
        return instances.get(serviceId);
    }

    /**
     * @param notifier the JENotifier of the control point, null = a default instance
     * @return whether the instance (or, without one, any default instance) was seen within the last two minutes
     */
    boolean reachable(Long notifier, long now) {
        if (notifier != null) {
            Instance instance = instances.get(notifier);
            return instance != null ? instance.seenWithin(now) : inStartGrace(now);
        }
        boolean anyDefault = false;
        for (Instance instance : instances.values()) {
            if (!instance.isDefault) continue;
            if (instance.seenWithin(now)) return true;
            anyDefault = true;
        }
        return !anyDefault && inStartGrace(now);
    }

    /** the state for the "Dienste" page, null if the instance never sent a heartbeat since the start */
    Map<String, Object> json(long serviceId, long now, boolean withVersion, org.joda.time.DateTimeZone zone) {
        Instance instance = instances.get(serviceId);
        if (instance == null) return null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("lastSeen", WebEdit.iso(instance.lastSeen, zone));
        json.put("reachable", instance.seenWithin(now));
        json.put("default", instance.isDefault);
        json.put("host", instance.host);
        if (withVersion) json.put("version", instance.version);
        json.put("drivers", instance.drivers);
        return json;
    }

    /** tests */
    void clear() {
        instances.clear();
    }
}
