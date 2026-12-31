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
package org.jevis.jenotifier.command;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Outcome of a command as reported to the web service ({@code POST web/notifier/{serviceId}/commands/{id}/result}).
 * Values are cut to {@value ControlValues#MAX_VALUE_LENGTH} characters, the message to {@value #MAX_MESSAGE_LENGTH}.
 */
public final class CommandResult {

    public enum Status {WRITTEN, FAILED}

    public static final int MAX_MESSAGE_LENGTH = 500;

    public final Status status;
    public final String oldValue;
    public final String readbackValue;
    public final String message;

    public CommandResult(Status status, String oldValue, String readbackValue, String message) {
        this.status = status;
        this.oldValue = ControlValues.truncate(oldValue, ControlValues.MAX_VALUE_LENGTH);
        this.readbackValue = ControlValues.truncate(readbackValue, ControlValues.MAX_VALUE_LENGTH);
        this.message = ControlValues.truncate(message, MAX_MESSAGE_LENGTH);
    }

    public static CommandResult written(String oldValue, String readbackValue, String message) {
        return new CommandResult(Status.WRITTEN, oldValue, readbackValue, message);
    }

    public static CommandResult failed(String oldValue, String message) {
        return new CommandResult(Status.FAILED, oldValue, null, message);
    }

    public static CommandResult failed(String message) {
        return failed(null, message);
    }

    /** the JSON body of the result request */
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status.name());
        m.put("oldValue", oldValue);
        m.put("readbackValue", readbackValue);
        m.put("message", message);
        return m;
    }

    /** the text of an exception for the message: its message, or the class name if it has none */
    public static String describe(Throwable t) {
        if (t == null) return null;
        String m = t.getMessage();
        return m != null && !m.trim().isEmpty() ? m : t.getClass().getSimpleName();
    }

    @Override
    public String toString() {
        return status + " old=" + oldValue + " readback=" + readbackValue + (message != null ? " message=" + message : "");
    }
}
