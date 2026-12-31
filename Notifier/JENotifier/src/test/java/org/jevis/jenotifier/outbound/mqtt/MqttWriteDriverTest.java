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
package org.jevis.jenotifier.outbound.mqtt;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.MqttGlobalPublishFilter;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt3.Mqtt3AsyncClient;
import io.moquette.broker.Server;
import io.moquette.broker.config.IConfig;
import io.moquette.broker.config.MemoryConfig;
import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandResult;
import org.jevis.jenotifier.outbound.ConnectionInfo;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * The MQTT write driver against an embedded Moquette broker (MQTT 3.1.1) with a small simulated device that answers
 * on a state topic, like the demo device of docs/WRITE-BACK.md §9.
 */
public class MqttWriteDriverTest {

    private static final String SET = "demo/musterwerk/bedienung/heizung/set";
    private static final String STATE = "demo/musterwerk/bedienung/heizung/state";

    private Server broker;
    private int port;
    private MqttWriteDriver driver;
    private ConnectionInfo connection;
    private Mqtt3AsyncClient device;
    private final BlockingQueue<String> received = new LinkedBlockingQueue<>();

    @Before
    public void startBroker() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        Properties p = new Properties();
        p.setProperty(IConfig.HOST_PROPERTY_NAME, "127.0.0.1");
        p.setProperty(IConfig.PORT_PROPERTY_NAME, String.valueOf(port));
        p.setProperty(IConfig.ALLOW_ANONYMOUS_PROPERTY_NAME, "true");
        p.setProperty(IConfig.PERSISTENCE_ENABLED_PROPERTY_NAME, "false");
        p.setProperty(IConfig.ENABLE_TELEMETRY_NAME, "false");
        p.setProperty(IConfig.WEB_SOCKET_PORT_PROPERTY_NAME, "disabled");
        broker = new Server();
        broker.startServer(new MemoryConfig(p));
        driver = new MqttWriteDriver();
        connection = new ConnectionInfo(8800, "Demo-Broker", List.of("MQTT Broker"),
                Map.of("Host", "127.0.0.1", "Port", String.valueOf(port), "MQTT Version", "3.1.1", "Connection Status", "connected"), null);
    }

    /** a device that takes values on SET and confirms them retained on STATE (only values 16 to 24) */
    private void startDevice(boolean answer) throws Exception {
        device = MqttClient.builder().identifier("musterwerk-device").serverHost("127.0.0.1").serverPort(port)
                .useMqttVersion3().buildAsync();
        device.connect().get(10, TimeUnit.SECONDS);
        device.publishes(MqttGlobalPublishFilter.ALL, publish -> {
            String text = new String(publish.getPayloadAsBytes(), StandardCharsets.UTF_8);
            received.add(publish.getTopic() + "=" + text + (publish.isRetain() ? " (retain)" : ""));
            if (!answer || !publish.getTopic().toString().equals(SET)) return;
            try {
                double v = Double.parseDouble(text);
                if (v < 16 || v > 24) return;
            } catch (NumberFormatException e) {
                return;
            }
            device.publishWith().topic(STATE).payload(text.getBytes(StandardCharsets.UTF_8)).qos(MqttQos.AT_LEAST_ONCE).retain(true).send();
        });
        device.subscribeWith().topicFilter(SET).qos(MqttQos.AT_LEAST_ONCE).send().get(10, TimeUnit.SECONDS);
    }

    @After
    public void stop() throws Exception {
        if (driver != null) driver.close();
        if (device != null) device.disconnect().get(5, TimeUnit.SECONDS);
        if (broker != null) broker.stopServer();
    }

    private static Command command(String value, String readBack, int timeout) {
        return Command.builder().id(1).value(value).valueType(Command.ValueType.NUMBER).address(SET)
                .readBackTopic(readBack).timeoutSeconds(timeout).connection(8800L, "MQTT Broker").build();
    }

    @Test
    public void publishesAndReadsBack() throws Exception {
        startDevice(true);
        CommandResult r = driver.write(command("21.5", STATE, 10), connection);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertNull("no retained state yet", r.oldValue);
        assertEquals("21.5", r.readbackValue);
        assertEquals(SET + "=21.5", received.poll(5, TimeUnit.SECONDS));

        /* second command on the kept connection: the retained state is the old value */
        r = driver.write(command("22", STATE, 10), connection);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("21.5", r.oldValue);
        assertEquals("22", r.readbackValue);
        assertEquals(SET + "=22", received.poll(5, TimeUnit.SECONDS));
    }

    @Test
    public void noReadBackMessageIsWrittenWithNote() throws Exception {
        startDevice(true);
        /* the device ignores 30 (outside its limits) */
        CommandResult r = driver.write(command("30", STATE, 3), connection);
        assertEquals(CommandResult.Status.WRITTEN, r.status);
        assertNull(r.readbackValue);
        assertTrue(r.message, r.message.startsWith("No message on " + STATE));
    }

    @Test
    public void payloadTemplateRetainAndBooleans() throws Exception {
        startDevice(false);
        Command c = Command.builder().id(2).value("true").valueType(Command.ValueType.BOOLEAN).address(SET)
                .payload("{\"on\": {value}}").booleanAsNumber(true).retain(true).qos(2)
                .connection(8800L, "MQTT Broker").build();
        CommandResult r = driver.write(c, connection);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertNull(r.readbackValue);
        assertNull(r.message);
        assertEquals(SET + "={\"on\": 1}", received.poll(5, TimeUnit.SECONDS));
    }

    @Test
    public void invalidTopicsAndUnreachableBroker() throws Exception {
        CommandResult r = driver.write(Command.builder().id(3).value("1").address("demo/+/set").build(), connection);
        assertEquals(CommandResult.Status.FAILED, r.status);
        r = driver.write(command("20", "demo/#", 5), connection);
        assertEquals(CommandResult.Status.FAILED, r.status);

        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        ConnectionInfo down = new ConnectionInfo(8801, "Aus", List.of("MQTT Broker"),
                Map.of("Host", "127.0.0.1", "Port", String.valueOf(closedPort), "Connection Timeout", "2"), null);
        try {
            driver.write(command("20", null, 5), down);
            fail("connect should fail");
        } catch (IllegalStateException expected) {
            /* the registry turns this into a FAILED result */
            assertTrue(expected.getMessage(), expected.getMessage().contains("MQTT mqtt://127.0.0.1:" + closedPort));
        }
    }
}
