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

import java.util.List;

/**
 * The web service side of the command loop (docs/WRITE-BACK.md §4, "JENotifier instances"). The production
 * implementation is {@link WsCommandClient}; tests use a fake.
 */
public interface CommandClient {

    /**
     * Long poll: the commands for this instance, claimed by the server; waits up to {@code waitSeconds} if there are
     * none.
     *
     * @return the commands, empty if none
     */
    List<Command> poll(int waitSeconds) throws CommandClientException;

    /** reports that this instance is alive */
    void heartbeat(Heartbeat heartbeat) throws CommandClientException;

    /** reports the result of a command */
    void postResult(long commandId, CommandResult result) throws CommandClientException;

    /** a failed request, with the HTTP status (0 if the request did not reach the server) */
    class CommandClientException extends Exception {
        private final int status;

        public CommandClientException(int status, String message, Throwable cause) {
            super(message, cause);
            this.status = status;
        }

        public CommandClientException(int status, String message) {
            this(status, message, null);
        }

        public int getStatus() {
            return status;
        }

        /** the endpoint does not exist (an older web service) */
        public boolean isNotFound() {
            return status == 404;
        }
    }
}
