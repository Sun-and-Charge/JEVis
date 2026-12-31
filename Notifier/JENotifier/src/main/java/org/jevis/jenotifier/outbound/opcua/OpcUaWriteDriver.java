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
package org.jevis.jenotifier.outbound.opcua;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.driver.DataCollectorTypes;
import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandResult;
import org.jevis.jenotifier.command.ControlValues;
import org.jevis.jenotifier.outbound.ConnectionInfo;
import org.jevis.jenotifier.outbound.ConnectionPool;
import org.jevis.jenotifier.outbound.OutboundDriver;
import org.jevis.jeopc.OPCClient;
import org.jevis.jeopc.OpcEndpoint;
import org.jevis.jeopc.OpcException;
import org.jevis.jeopc.OpcValue;

import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * OPC UA write driver over the Go bridge ({@link OPCClient}, docs/OPCUA-BRIDGE.md): reads the old value of the node,
 * writes with the data type of the control point ({@code auto} = the node's type), reads the value back. Host, Port
 * (default 4840), Protocol (default {@code opc.tcp}), User, Password and the timeouts come from the "OPC UA Server"
 * object, as for the OPC UA data source. One session per server object, kept open between commands.
 */
public class OpcUaWriteDriver implements OutboundDriver {
    private static final Logger logger = LogManager.getLogger(OpcUaWriteDriver.class);

    public static final String CONNECTION_CLASS = "OPC UA Server";
    static final int DEFAULT_PORT = 4840;
    static final int DEFAULT_CONNECT_TIMEOUT_SECONDS = 30;
    static final int DEFAULT_READ_TIMEOUT_SECONDS = 60;

    private final Function<String, OPCClient> clients;
    private final ConnectionPool<OPCClient> pool = new ConnectionPool<>("OPC UA", OPCClient::close);

    public OpcUaWriteDriver() {
        this(OPCClient::new);
    }

    /** @param clients creates the client for an endpoint URL (tests: with a fake bridge) */
    public OpcUaWriteDriver(Function<String, OPCClient> clients) {
        this.clients = clients;
    }

    @Override
    public String name() {
        return "OPC UA";
    }

    @Override
    public List<String> connectionClasses() {
        return Collections.singletonList(CONNECTION_CLASS);
    }

    /** the endpoint URL as the OPC UA data source builds it */
    static String url(ConnectionInfo connection) {
        String host = connection.value(DataCollectorTypes.DataSource.DataServer.HOST, null);
        if (host == null) return null;
        String protocol = connection.value(DataCollectorTypes.DataSource.DataServer.OPCUA.PROTOCOL, "opc.tcp");
        int port = connection.intValue(DataCollectorTypes.DataSource.DataServer.PORT, DEFAULT_PORT);
        return protocol + "://" + host + ":" + port;
    }

    /** the value for the bridge: Boolean, Long for integral numbers, else Double */
    static Object bridgeValue(Object value) {
        if (value instanceof Double && ControlValues.isIntegral((Double) value) && Math.abs((Double) value) < 9.0e15) {
            return ((Double) value).longValue();
        }
        return value;
    }

    @Override
    public CommandResult write(Command command, ConnectionInfo connection) throws Exception {
        String url = url(connection);
        if (url == null) return CommandResult.failed("No host in connection " + connection);
        String user = connection.value(DataCollectorTypes.DataSource.DataServer.OPCUA.USER, null);
        String password = connection.value(DataCollectorTypes.DataSource.DataServer.OPCUA.PASSWORD);
        int connectTimeout = positive(connection.intValue(DataCollectorTypes.DataSource.DataServer.CONNECTION_TIMEOUT,
                DEFAULT_CONNECT_TIMEOUT_SECONDS), DEFAULT_CONNECT_TIMEOUT_SECONDS);
        long requestTimeout = Math.min(positive(connection.intValue(DataCollectorTypes.DataSource.DataServer.READ_TIMEOUT,
                DEFAULT_READ_TIMEOUT_SECONDS), DEFAULT_READ_TIMEOUT_SECONDS) * 1000L, command.budgetMillis());
        String fingerprint = url + "|" + user + "|" + (password != null ? Integer.toHexString(password.hashCode()) : "-")
                + "|" + connectTimeout + "|" + requestTimeout;
        String nodeId = command.address;
        String dataType = command.dataType != null ? command.dataType : "auto";
        Object value = bridgeValue(command.parsedValue());

        for (int attempt = 1; ; attempt++) {
            boolean reused = pool.isOpen(connection.id);
            boolean written = false;
            String oldValue = null;
            String message = null;
            try {
                OPCClient client = pool.acquire(connection.id, fingerprint,
                        () -> open(url, user, password, connectTimeout, requestTimeout));
                try {
                    oldValue = text(client.readValue(nodeId), command);
                } catch (OpcException e) {
                    if (!e.isServerStatus()) throw e;
                    message = "Old value not readable: " + describe(e);
                }
                client.writeValue(value, nodeId, dataType);
                written = true;
                String readback = null;
                try {
                    readback = text(client.readValue(nodeId), command);
                } catch (OpcException e) {
                    if (!e.isServerStatus()) pool.invalidate(connection.id);
                    message = (message != null ? message + "; " : "") + "Read back failed: " + describe(e);
                }
                return CommandResult.written(oldValue, readback, message);
            } catch (OpcException e) {
                if (e.isServerStatus()) {
                    /* e.g. BadNotWritable, BadTypeMismatch, BadNodeIdUnknown: the session is fine */
                    return CommandResult.failed(oldValue, describe(e));
                }
                pool.invalidate(connection.id);
                if (!written && reused && attempt == 1) {
                    logger.info("OPC UA {}: session lost ({}), connecting again", connection, e.toString());
                    continue;
                }
                return CommandResult.failed(oldValue, "OPC UA " + url + ": " + describe(e));
            } finally {
                pool.release(connection.id);
            }
        }
    }

    private static int positive(int value, int defaultValue) {
        return value > 0 ? value : defaultValue;
    }

    private OPCClient open(String url, String user, String password, int connectTimeoutSeconds, long requestTimeoutMs) throws OpcException {
        OPCClient client = clients.apply(url);
        try {
            client.setApplicationName("JEVis JENotifier");
            client.setApplicationUri("urn:jevis:jenotifier");
            client.setConnectTimeoutMs(connectTimeoutSeconds * 1000L);
            client.setRequestTimeoutMs(requestTimeoutMs);
            OpcEndpoint endpoint = client.autoSelectEndpoint();
            client.setEndpoints(endpoint);
            if (user != null && !user.isEmpty()) client.setIdentification(user, password);
            client.connect();
            logger.info("OPC UA: connected to {}", url);
            return client;
        } catch (OpcException | RuntimeException e) {
            client.close();
            throw e;
        }
    }

    /** the node value as text (booleans for BOOLEAN points also from numbers), null if not good */
    static String text(OpcValue value, Command command) {
        if (value == null || value.getValue() == null) return null;
        Object v = value.getValue();
        if (command.valueType == Command.ValueType.BOOLEAN && v instanceof Number) {
            return String.valueOf(((Number) v).doubleValue() != 0);
        }
        return ControlValues.format(v);
    }

    static String describe(OpcException e) {
        String m = e.getMessage();
        if (e.getStatus() != null && (m == null || !m.contains(e.getStatus()))) {
            return e.getStatus() + (m != null && !m.isEmpty() ? ": " + m : "");
        }
        return m != null && !m.isEmpty() ? m : e.getCode();
    }

    @Override
    public void closeIdle(long idleMillis) {
        pool.closeIdle(idleMillis);
    }

    @Override
    public void close() {
        pool.closeAll();
    }
}
