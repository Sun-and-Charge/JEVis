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
 * One command to write a value to a device and its audit record ("Steuerungsprotokoll", tender point 14,
 * docs/WRITE-BACK.md section 3): a row of the table {@code device_command}. Times are milliseconds (UTC).
 */
public class DeviceCommand {

    public static final String PENDING = "PENDING";
    public static final String CLAIMED = "CLAIMED";
    public static final String WRITTEN = "WRITTEN";
    public static final String FAILED = "FAILED";
    public static final String TIMEOUT = "TIMEOUT";
    public static final String CANCELLED = "CANCELLED";
    public static final List<String> STATUSES = Collections.unmodifiableList(Arrays.asList(
            PENDING, CLAIMED, WRITTEN, FAILED, TIMEOUT, CANCELLED));

    public static final String SOURCE_WEB = "web";
    public static final String SOURCE_WEB_WIDGET = "web-widget";
    public static final String SOURCE_CC = "cc";
    public static final String SOURCE_CC_WIDGET = "cc-widget";
    public static final String SOURCE_API = "api";
    /** reserved for time programs (later) */
    public static final String SOURCE_SCHEDULE = "schedule";
    /** sources a client may name in a request */
    public static final List<String> REQUEST_SOURCES = Collections.unmodifiableList(Arrays.asList(
            SOURCE_WEB, SOURCE_WEB_WIDGET, SOURCE_CC, SOURCE_CC_WIDGET, SOURCE_API));

    public static final int MAX_VALUE_LENGTH = 64;
    public static final int MAX_NAME_LENGTH = 255;
    public static final int MAX_REASON_LENGTH = 500;
    public static final int MAX_MESSAGE_LENGTH = 500;
    public static final int MAX_TARGET_LENGTH = 255;
    public static final int DEFAULT_TIMEOUT_SECONDS = 30;
    /** message of PENDING commands cancelled because their control point was deleted */
    public static final String POINT_DELETED_MESSAGE = "Steuerung gelöscht";
    /** the server waits this long beyond the timeout of the point before it sets TIMEOUT */
    public static final int SLACK_SECONDS = 5;

    public long id;
    public long writePoint;
    public Long site;
    public String value;
    public long requestedBy;
    public String requestedName;
    public long requestedAt;
    public String source;
    public String reason;
    public String status = PENDING;
    public Long notifier;
    public Long claimedAt;
    public Long finishedAt;
    public String oldValue;
    public String readbackValue;
    public String message;
    public String target;
    /** timeout of the point at the time of the request, seconds */
    public int timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;

    /** @return PENDING or CLAIMED */
    public boolean isOpen() {
        return isOpen(status);
    }

    public static boolean isOpen(String status) {
        return PENDING.equals(status) || CLAIMED.equals(status);
    }

    /** @return the time after which the server sets TIMEOUT (ms) */
    public long deadline() {
        return requestedAt + (long) (Math.max(1, timeoutSeconds) + SLACK_SECONDS) * 1000L;
    }

    public static String truncate(String text, int max) {
        if (text == null) return null;
        return text.length() <= max ? text : text.substring(0, max);
    }

    public DeviceCommand copy() {
        DeviceCommand c = new DeviceCommand();
        c.id = id;
        c.writePoint = writePoint;
        c.site = site;
        c.value = value;
        c.requestedBy = requestedBy;
        c.requestedName = requestedName;
        c.requestedAt = requestedAt;
        c.source = source;
        c.reason = reason;
        c.status = status;
        c.notifier = notifier;
        c.claimedAt = claimedAt;
        c.finishedAt = finishedAt;
        c.oldValue = oldValue;
        c.readbackValue = readbackValue;
        c.message = message;
        c.target = target;
        c.timeoutSeconds = timeoutSeconds;
        return c;
    }

    @Override
    public String toString() {
        return "DeviceCommand " + id + " point=" + writePoint + " value=" + value + " status=" + status;
    }

    /**
     * Filter of {@link DeviceCommandStore#query}: all set conditions must hold; sorted newest first (id descending).
     */
    public static class Filter {
        /** write points, null = any */
        public Collection<Long> points;
        /** sites (column {@code site}), null = any */
        public Collection<Long> sites;
        /** requested_at ≥ from (ms), null = open */
        public Long from;
        /** requested_at ≤ until (ms), null = open */
        public Long until;
        /** statuses, null or empty = any */
        public Collection<String> statuses;
        /** keyset paging: only ids below this one, null = from the newest */
        public Long beforeId;
        public int limit = 500;
    }
}
