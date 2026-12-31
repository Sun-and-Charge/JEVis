/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.operation;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A device command as the web service answers it ({@code POST /web/operation/{id}/commands},
 * {@code GET /web/operation/commands/{id}}, docs/WRITE-BACK.md sections 3 and 4). No JavaFX.
 */
public final class OperationCommand {

    public static final String PENDING = "PENDING";
    public static final String CLAIMED = "CLAIMED";
    public static final String WRITTEN = "WRITTEN";
    public static final String FAILED = "FAILED";
    public static final String TIMEOUT = "TIMEOUT";
    public static final String CANCELLED = "CANCELLED";

    public final long id;
    public final long point;
    public final String value;
    public final String status;
    public final String oldValue;
    public final String readbackValue;
    public final String message;
    /** seconds until the server sets TIMEOUT (+5 s slack); 30 if not given */
    public final int timeout;

    private OperationCommand(JsonNode json) {
        this.id = json.path("id").asLong(-1);
        this.point = json.path("point").asLong(-1);
        this.value = text(json, "value");
        String s = text(json, "status");
        this.status = s != null ? s.toUpperCase(java.util.Locale.ROOT) : PENDING;
        this.oldValue = text(json, "oldValue");
        this.readbackValue = text(json, "readbackValue");
        this.message = text(json, "message");
        int t = json.path("timeout").asInt(30);
        this.timeout = t > 0 ? t : 30;
    }

    public static OperationCommand of(JsonNode json) {
        return json == null || json.isNull() || !json.hasNonNull("id") ? null : new OperationCommand(json);
    }

    /** WRITTEN, FAILED, TIMEOUT or CANCELLED: the UI stops polling */
    public boolean isFinal() {
        return !PENDING.equals(status) && !CLAIMED.equals(status);
    }

    public boolean isWritten() {
        return WRITTEN.equals(status);
    }

    /** how long the UI polls at most: the timeout, the server's slack of 5 s and 5 s more for the answer */
    public long pollLimitMillis() {
        return (timeout + 10L) * 1000L;
    }

    private static String text(JsonNode json, String field) {
        JsonNode node = json.get(field);
        if (node == null || node.isNull()) return null;
        String t = node.asText();
        return t == null || t.isEmpty() ? null : t;
    }

    @Override
    public String toString() {
        return "OperationCommand{" + id + " point=" + point + " value=" + value + " " + status + "}";
    }
}
