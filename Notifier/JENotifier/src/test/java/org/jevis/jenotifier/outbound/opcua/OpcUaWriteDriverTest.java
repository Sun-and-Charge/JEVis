/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JENotifier.
 * <p>
 * JENotifier is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JENotifier is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JENotifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JENotifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier.outbound.opcua;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandResult;
import org.jevis.jenotifier.outbound.ConnectionInfo;
import org.jevis.jeopc.OPCClient;
import org.jevis.jeopc.OpcBridge;
import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.Assert.*;

/**
 * The command mapping of the OPC UA write driver against an in-memory bridge (the protocol of tools/opcua-bridge):
 * endpoint selection, connect with user, read old value, write with data type, read back, server status errors.
 * The run against the real bridge and test server is {@link OpcUaBridgeWriteIT}.
 */
public class OpcUaWriteDriverTest {

    static final ObjectMapper MAPPER = new ObjectMapper();

    /** in-memory OPC UA server behind the bridge protocol */
    static final class FakeServer implements OpcBridge.TransportFactory {
        final Map<String, Object> values = new HashMap<>();
        final List<JsonNode> requests = Collections.synchronizedList(new ArrayList<>());
        int opened;

        @Override
        public OpcBridge.Transport open() {
            opened++;
            return new OpcBridge.Transport() {
                final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
                boolean alive = true;

                @Override
                public void send(String line) throws java.io.IOException {
                    JsonNode request = MAPPER.readTree(line);
                    requests.add(request);
                    lines.add(handle(request));
                }

                @Override
                public String receive(long timeoutMs) throws InterruptedException, TimeoutException {
                    String l = lines.poll(timeoutMs, TimeUnit.MILLISECONDS);
                    if (l == null) throw new TimeoutException();
                    return l;
                }

                @Override
                public boolean isAlive() {
                    return alive;
                }

                @Override
                public void close() {
                    alive = false;
                }
            };
        }

        synchronized String handle(JsonNode request) {
            ObjectNode response = MAPPER.createObjectNode();
            response.put("id", request.path("id").asLong());
            String cmd = request.path("cmd").asText();
            switch (cmd) {
                case "endpoints": {
                    ArrayNode result = response.putArray("result");
                    ObjectNode e = result.addObject();
                    e.put("url", "opc.tcp://plc.example:4840");
                    e.put("securityPolicy", "None");
                    e.put("securityMode", "None");
                    e.putArray("userTokens").add("Anonymous").add("UserName");
                    response.put("ok", true);
                    return response.toString();
                }
                case "connect":
                    response.put("ok", true);
                    response.putObject("result").put("sessionTimeoutMs", 1200000);
                    return response.toString();
                case "read": {
                    ArrayNode result = response.putArray("result");
                    for (JsonNode id : request.path("nodeIds")) {
                        ObjectNode node = result.addObject();
                        node.put("nodeId", id.asText());
                        boolean known = values.containsKey(id.asText());
                        node.putPOJO("value", values.get(id.asText()));
                        node.put("sourceTimestamp", "2026-12-31T08:00:00.000Z");
                        node.put("status", known ? "Good" : "BadNodeIdUnknown");
                        node.put("statusCode", known ? 0L : 0x80340000L);
                    }
                    response.put("ok", true);
                    return response.toString();
                }
                case "write": {
                    String nodeId = request.path("nodeId").asText();
                    if (nodeId.contains("ReadOnly")) return error(response, "opcua", "BadNotWritable", "the node is not writable");
                    if (!values.containsKey(nodeId)) return error(response, "opcua", "BadNodeIdUnknown", "unknown node");
                    JsonNode v = request.path("value");
                    values.put(nodeId, v.isBoolean() ? (Object) v.asBoolean() : v.isIntegralNumber() ? (Object) v.asLong() : v.asDouble());
                    response.put("ok", true);
                    response.putObject("result").put("status", "Good");
                    return response.toString();
                }
                default:
                    return error(response, "bad_request", null, "unknown " + cmd);
            }
        }

        static String error(ObjectNode response, String code, String status, String message) {
            response.put("ok", false);
            ObjectNode e = response.putObject("error");
            e.put("code", code);
            e.put("status", status);
            e.put("message", message);
            return response.toString();
        }

        JsonNode last(String cmd) {
            synchronized (requests) {
                for (int i = requests.size() - 1; i >= 0; i--) {
                    if (cmd.equals(requests.get(i).path("cmd").asText())) return requests.get(i);
                }
            }
            return null;
        }

        long count(String cmd) {
            synchronized (requests) {
                return requests.stream().filter(r -> cmd.equals(r.path("cmd").asText())).count();
            }
        }
    }

    private final FakeServer server = new FakeServer();
    private final List<String> urls = new ArrayList<>();
    private final OpcUaWriteDriver driver = new OpcUaWriteDriver(url -> {
        urls.add(url);
        return new OPCClient(url, new OpcBridge(server));
    });
    private final ConnectionInfo connection = new ConnectionInfo(77, "SPS Musterwerk", List.of("OPC UA Server", "Data Server"),
            Map.of("Host", "plc.example", "Port", "4840", "User", "bedienung", "Password", "geheim"), null);

    @After
    public void close() {
        driver.close();
    }

    private static Command command(String nodeId, Command.ValueType type, String dataType, String value) {
        return Command.builder().id(1).value(value).valueType(type).dataType(dataType).address(nodeId)
                .timeoutSeconds(10).connection(77L, "OPC UA Server").build();
    }

    @Test
    public void readsWritesAndReadsBack() throws Exception {
        server.values.put("ns=2;s=Device1.Setpoint", 20.0);
        CommandResult r = driver.write(command("ns=2;s=Device1.Setpoint", Command.ValueType.NUMBER, null, "21.5"), connection);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("20", r.oldValue);
        assertEquals("21.5", r.readbackValue);
        assertEquals(List.of("opc.tcp://plc.example:4840"), urls);

        JsonNode connect = server.last("connect");
        assertEquals("bedienung", connect.path("user").asText());
        assertEquals("geheim", connect.path("password").asText());
        assertEquals("None", connect.path("securityPolicy").asText());
        assertEquals("JEVis JENotifier", connect.path("applicationName").asText());
        JsonNode write = server.last("write");
        assertEquals("auto", write.path("dataType").asText());
        assertEquals(21.5, write.path("value").asDouble(), 0);

        /* integral values go as integers, with the configured data type; the session is kept */
        server.values.put("ns=2;s=Device1.Count", 3L);
        r = driver.write(command("ns=2;s=Device1.Count", Command.ValueType.NUMBER, "Int32", "7"), connection);
        assertEquals("3", r.oldValue);
        assertEquals("7", r.readbackValue);
        assertTrue(server.last("write").path("value").isIntegralNumber());
        assertEquals("Int32", server.last("write").path("dataType").asText());
        assertEquals(1, server.count("connect"));
        assertEquals(1, urls.size());
    }

    @Test
    public void booleans() throws Exception {
        server.values.put("ns=2;s=Device1.Enabled", false);
        CommandResult r = driver.write(command("ns=2;s=Device1.Enabled", Command.ValueType.BOOLEAN, "Boolean", "1"), connection);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("false", r.oldValue);
        assertEquals("true", r.readbackValue);
        assertTrue(server.last("write").path("value").isBoolean());
    }

    @Test
    public void serverStatusIsFailedAndKeepsTheSession() throws Exception {
        server.values.put("ns=2;s=Device1.ReadOnly", 1.0);
        CommandResult r = driver.write(command("ns=2;s=Device1.ReadOnly", Command.ValueType.NUMBER, null, "2"), connection);
        assertEquals(CommandResult.Status.FAILED, r.status);
        assertEquals("1", r.oldValue);
        assertTrue(r.message, r.message.contains("BadNotWritable"));

        r = driver.write(command("ns=2;s=Unknown", Command.ValueType.NUMBER, null, "2"), connection);
        assertEquals(CommandResult.Status.FAILED, r.status);
        assertNull(r.oldValue);
        assertTrue(r.message, r.message.contains("BadNodeIdUnknown"));
        assertEquals(1, server.count("connect"));
    }

    @Test
    public void newSessionWhenTheSettingsChange() throws Exception {
        server.values.put("ns=2;s=Device1.Setpoint", 20.0);
        driver.write(command("ns=2;s=Device1.Setpoint", Command.ValueType.NUMBER, null, "21"), connection);
        ConnectionInfo changed = new ConnectionInfo(77, "SPS Musterwerk", List.of("OPC UA Server"),
                Map.of("Host", "plc.example", "Port", "4841"), null);
        driver.write(command("ns=2;s=Device1.Setpoint", Command.ValueType.NUMBER, null, "22"), changed);
        assertEquals(List.of("opc.tcp://plc.example:4840", "opc.tcp://plc.example:4841"), urls);
        assertTrue(server.last("connect").path("user").isNull());
    }

    @Test
    public void mapping() {
        assertEquals(21L, OpcUaWriteDriver.bridgeValue(21.0));
        assertEquals(21.5, OpcUaWriteDriver.bridgeValue(21.5));
        assertEquals(true, OpcUaWriteDriver.bridgeValue(true));
        assertNull(OpcUaWriteDriver.url(new ConnectionInfo(1, "x", List.of(), Map.of(), null)));
        assertEquals("opc.tcp://h:4840", OpcUaWriteDriver.url(new ConnectionInfo(1, "x", List.of(), Map.of("Host", "h"), null)));
    }
}
