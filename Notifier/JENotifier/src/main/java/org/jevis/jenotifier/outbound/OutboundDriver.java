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

import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandResult;

import java.util.List;

/**
 * Writes control point values to a device (docs/WRITE-BACK.md §5). A driver keeps its connections open between
 * commands; the registry calls {@link #closeIdle(long)} regularly and {@link #close()} at the end. The command loop
 * runs at most one command per connection object at a time, so a driver needs no locking per connection.
 */
public interface OutboundDriver extends AutoCloseable {

    /** short name for logs, e.g. "MQTT" */
    String name();

    /** the JEVis classes of the connection objects this driver handles, e.g. "MQTT Broker" */
    List<String> connectionClasses();

    default boolean supports(String connectionClassName) {
        return connectionClassName != null && connectionClasses().contains(connectionClassName);
    }

    /**
     * Reads the old value (if possible), writes the value of the command, reads it back (if possible).
     *
     * @param command    a validated command (its value parses for its value type)
     * @param connection the current settings of the connection object
     * @return WRITTEN or FAILED with old value, read-back value and message
     * @throws Exception for unexpected errors (reported as FAILED with the exception text)
     */
    CommandResult write(Command command, ConnectionInfo connection) throws Exception;

    /** closes connections not used for longer than this */
    void closeIdle(long idleMillis);

    /** closes all connections */
    @Override
    void close();
}
