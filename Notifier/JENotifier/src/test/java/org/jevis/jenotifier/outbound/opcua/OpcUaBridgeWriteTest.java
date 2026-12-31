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

import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandResult;
import org.jevis.jenotifier.outbound.ConnectionInfo;
import org.jevis.jeopc.OPCClient;
import org.jevis.jeopc.OpcBridge;
import org.jevis.jeopc.OpcValue;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * The OPC UA write driver against the real bridge and the bridge's test server ({@code tools/opcua-bridge/testserver},
 * {@code opc.tcp://127.0.0.1:48400}). Skipped unless the bridge program is configured
 * ({@code JEVIS_OPCUA_BRIDGE} or {@code -Djevis.opcua.bridge}) and the test server is running.
 */
public class OpcUaBridgeWriteTest {

    private OpcUaWriteDriver driver;
    private String ns;

    @Before
    public void requireBridgeAndServer() throws Exception {
        String program = System.getProperty(OpcBridge.PROPERTY_PROGRAM, System.getenv(OpcBridge.ENV_PROGRAM));
        Assume.assumeTrue("no bridge program configured", program != null && new File(program).isFile());
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", 48400), 1000);
        } catch (Exception e) {
            Assume.assumeNoException("no OPC UA test server on 127.0.0.1:48400", e);
        }
        /* the namespace index of the test server depends on the asyncua version */
        try (OPCClient probe = new OPCClient("opc.tcp://127.0.0.1:48400")) {
            probe.connect();
            for (String candidate : new String[]{"ns=1", "ns=2"}) {
                OpcValue v = probe.readValue(candidate + ";s=Device1.Setpoint");
                if (v != null) ns = candidate;
            }
        }
        assertNotNull("Device1.Setpoint not found", ns);
        driver = new OpcUaWriteDriver();
    }

    @After
    public void close() {
        if (driver != null) driver.close();
    }

    private ConnectionInfo connection(String user, String password) {
        Map<String, String> values = user == null
                ? Map.of("Host", "127.0.0.1", "Port", "48400")
                : Map.of("Host", "127.0.0.1", "Port", "48400", "User", user, "Password", password);
        return new ConnectionInfo(1, "OPC UA Testserver", List.of("OPC UA Server"), values, null);
    }

    private Command command(String node, Command.ValueType type, String dataType, String value) {
        return Command.builder().id(1).value(value).valueType(type).dataType(dataType).address(ns + ";s=Device1." + node)
                .timeoutSeconds(20).connection(1L, "OPC UA Server").build();
    }

    @Test
    public void writesSetpointCountAndEnabled() throws Exception {
        ConnectionInfo c = connection(null, null);
        CommandResult r = driver.write(command("Setpoint", Command.ValueType.NUMBER, null, "21.5"), c);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("21.5", r.readbackValue);
        r = driver.write(command("Setpoint", Command.ValueType.NUMBER, "Double", "22"), c);
        assertEquals("21.5", r.oldValue);
        assertEquals("22", r.readbackValue);

        r = driver.write(command("Count", Command.ValueType.NUMBER, "auto", "7"), c);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("7", r.readbackValue);
        r = driver.write(command("Count", Command.ValueType.NUMBER, "auto", "7.5"), c);
        assertEquals(r.toString(), CommandResult.Status.FAILED, r.status);

        r = driver.write(command("Enabled", Command.ValueType.BOOLEAN, null, "true"), c);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("true", r.readbackValue);
    }

    @Test
    public void userLoginAndUnknownNode() throws Exception {
        ConnectionInfo c = connection("demo", "demo");
        CommandResult r = driver.write(command("Setpoint", Command.ValueType.NUMBER, null, "19"), c);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("19", r.readbackValue);
        r = driver.write(command("DoesNotExist", Command.ValueType.NUMBER, null, "1"), c);
        assertEquals(CommandResult.Status.FAILED, r.status);
        assertTrue(r.message, r.message.contains("Bad"));
    }
}
