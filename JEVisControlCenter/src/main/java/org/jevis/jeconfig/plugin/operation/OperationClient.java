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
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.dialog.WebApi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The people endpoints of the device write-back ({@code /web/operation}, docs/WRITE-BACK.md section 4) through the
 * web service data source. All calls block: never on the FX thread.
 */
public final class OperationClient {

    /** source of the commands of the dashboard input widgets */
    public static final String SOURCE_WIDGET = "cc-widget";

    private final JEVisDataSourceWS ws;

    private OperationClient(JEVisDataSourceWS ws) {
        this.ws = ws;
    }

    /** null if the data source is not the web service (then there is no write-back) */
    public static OperationClient of(JEVisDataSource ds) {
        JEVisDataSourceWS ws = WebApi.ws(ds);
        return ws == null ? null : new OperationClient(ws);
    }

    /** the control points the user can read, sorted by path */
    public List<ControlPoint> points() throws JEVisException {
        List<ControlPoint> result = new ArrayList<>();
        for (JsonNode node : ws.getJson("web/operation?lang=" + WebApi.lang()).path("points")) {
            ControlPoint point = ControlPoint.of(node);
            if (point != null) result.add(point);
        }
        return result;
    }

    /** the point, null if the user cannot read it (or it is gone) */
    public ControlPoint point(long id) throws JEVisException {
        return ControlPoint.find(ws.getJson("web/operation?lang=" + WebApi.lang()), id);
    }

    /** answer of {@link #request}: the command (202) or the refusal */
    public static final class Request {
        public final OperationCommand command;
        public final int status;
        public final String code;
        public final String message;

        Request(OperationCommand command, int status, String code, String message) {
            this.command = command;
            this.status = status;
            this.code = code;
            this.message = message;
        }

        public boolean accepted() {
            return command != null && status == 202;
        }
    }

    /** {@code POST /web/operation/{id}/commands {value, source}} */
    public Request request(long pointId, String value, String source) throws JEVisException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("value", value);
        body.put("source", source);
        JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer("web/operation/" + pointId + "/commands?lang=" + WebApi.lang(), body);
        if (answer.code == 202 || answer.code == 200) {
            return new Request(OperationCommand.of(answer.body), 202, null, null);
        }
        String code = answer.body.hasNonNull("code") ? answer.body.get("code").asText() : null;
        return new Request(OperationCommand.of(answer.body.get("command")), answer.code, code, WebApi.errorText(answer));
    }

    /** {@code GET /web/operation/commands/{id}} */
    public OperationCommand command(long commandId) throws JEVisException {
        return OperationCommand.of(ws.getJson("web/operation/commands/" + commandId));
    }

    /**
     * {@code POST /web/operation/direct-log}: the OPC browser "Wert setzen" (Sys Admins) logs a direct write.
     *
     * @return the HTTP status (204 logged, 403 not a Sys Admin, 404 server without write-back)
     */
    public int directLog(Long connection, String address, String value, String status, String message) throws JEVisException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("connection", connection);
        body.put("address", address);
        body.put("value", value);
        body.put("status", status);
        body.put("message", message);
        return ws.postJsonAnswer("web/operation/direct-log", body).code;
    }
}
