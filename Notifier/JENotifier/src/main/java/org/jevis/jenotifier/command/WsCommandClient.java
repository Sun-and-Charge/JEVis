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

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisException;
import org.jevis.jeapi.ws.JEVisDataSourceWS;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link CommandClient} over the web service connection of the service ({@link JEVisDataSourceWS}, API key of the
 * service account).
 */
public class WsCommandClient implements CommandClient {
    private static final Logger logger = LogManager.getLogger(WsCommandClient.class);

    private final JEVisDataSourceWS ds;
    private final long serviceId;

    public WsCommandClient(JEVisDataSourceWS ds, long serviceId) {
        this.ds = ds;
        this.serviceId = serviceId;
    }

    private String base() {
        return "web/notifier/" + serviceId;
    }

    @Override
    public List<Command> poll(int waitSeconds) throws CommandClientException {
        JsonNode answer;
        try {
            answer = ds.getJson(base() + "/commands?wait=" + waitSeconds);
        } catch (JEVisException e) {
            throw new CommandClientException(e.getCode(), e.getMessage(), e);
        }
        return parseCommands(answer);
    }

    /** a JSON array of commands, or an object with the array in {@code commands} */
    static List<Command> parseCommands(JsonNode answer) {
        List<Command> commands = new ArrayList<>();
        JsonNode list = answer != null && answer.isObject() ? answer.path("commands") : answer;
        if (list == null || !list.isArray()) return commands;
        for (JsonNode node : list) {
            try {
                commands.add(Command.fromJson(node));
            } catch (Exception e) {
                logger.error("Ignoring an unreadable command: {}", node, e);
            }
        }
        return commands;
    }

    @Override
    public void heartbeat(Heartbeat heartbeat) throws CommandClientException {
        post(base() + "/heartbeat", heartbeat.toJson());
    }

    @Override
    public void postResult(long commandId, CommandResult result) throws CommandClientException {
        post(base() + "/commands/" + commandId + "/result", result.toJson());
    }

    private void post(String resource, Object body) throws CommandClientException {
        JEVisDataSourceWS.JsonAnswer answer;
        try {
            answer = ds.postJsonAnswer(resource, body);
        } catch (JEVisException e) {
            throw new CommandClientException(e.getCode() == 402 ? 0 : e.getCode(), e.getMessage(), e);
        }
        if (answer.code < 200 || answer.code > 299) {
            String message = answer.body != null && answer.body.hasNonNull("message") ? answer.body.get("message").asText() : "HTTP " + answer.code;
            throw new CommandClientException(answer.code, resource + ": " + message);
        }
    }
}
