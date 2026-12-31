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

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Commands to devices and their audit (tender point 14, docs/WRITE-BACK.md section 3): the table {@code device_command}
 * ({@link DeviceCommandSqlStore}) or a list in memory ({@link DeviceCommandMemoryStore}, tests). All state changes
 * are atomic: a command is claimed, finished or cancelled only from the expected status.
 */
public interface DeviceCommandStore {

    /** @return whether the table exists (migration V19 applied) */
    boolean isAvailable();

    /** stores a new command (status as given, normally PENDING) and sets its id */
    DeviceCommand insert(DeviceCommand command) throws Exception;

    /** @return the command, null if unknown */
    DeviceCommand get(long id) throws Exception;

    /** @return the open (PENDING or CLAIMED) command of the point, null if none */
    DeviceCommand open(long point) throws Exception;

    /** @return the newest command per point (points without commands are missing) */
    Map<Long, DeviceCommand> latest(Collection<Long> points) throws Exception;

    /** @return the PENDING commands, oldest first */
    List<DeviceCommand> pending(int limit) throws Exception;

    /**
     * {@code UPDATE … SET status='CLAIMED', notifier=?, claimed_at=? WHERE id=? AND status='PENDING'}
     *
     * @return whether this call claimed it
     */
    boolean claim(long id, long notifier, long now) throws Exception;

    /** what {@link #finish} did */
    enum Finish {
        /** CLAIMED by the notifier → WRITTEN/FAILED */
        DONE,
        /** the command had timed out: the result is kept in old/read-back value and message, the status stays */
        LATE,
        /** unknown, not claimed by this notifier, or already finished otherwise */
        REFUSED
    }

    /**
     * The result of the notifier that claimed the command.
     *
     * @param status WRITTEN or FAILED
     */
    Finish finish(long id, long notifier, String status, String oldValue, String readbackValue, String message, long now) throws Exception;

    /**
     * {@code … SET status='CANCELLED' WHERE id=? AND status='PENDING'}
     *
     * @return whether it was cancelled
     */
    boolean cancel(long id, long now) throws Exception;

    /**
     * Cancels the PENDING commands of deleted control points ({@code status='CANCELLED'}, message
     * {@link DeviceCommand#POINT_DELETED_MESSAGE}); claimed commands are left to their result or timeout.
     *
     * @return the number of cancelled commands
     */
    int cancelForPoints(Collection<Long> points, long now) throws Exception;

    /**
     * Sets every open command whose {@link DeviceCommand#deadline()} has passed to TIMEOUT.
     *
     * @return the number of commands set to TIMEOUT
     */
    int sweep(long now) throws Exception;

    /** @return the matching commands, newest first, at most {@code filter.limit} */
    List<DeviceCommand> query(DeviceCommand.Filter filter) throws Exception;

    /** @return the number of commands whose site or write point is one of the objects (organisation purge) */
    long countForObjects(Collection<Long> objects) throws Exception;

    /** deletes the commands whose site or write point is one of the objects (organisation purge) */
    long deleteForObjects(Collection<Long> objects) throws Exception;
}
