/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.MqttGlobalPublishFilter;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt3.Mqtt3BlockingClient;
import io.moquette.broker.Server;
import io.moquette.broker.config.IConfig;
import io.moquette.broker.config.MemoryConfig;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

import static org.junit.Assert.*;

/** The demo control device on an embedded broker: initial retained states, accepted and refused set values. */
public class ControlDeviceRunnerTest {

    private Server broker;
    private int port;
    private ControlDeviceRunner runner;

    @Before
    public void start() throws Exception {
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
    }

    @After
    public void stop() {
        if (runner != null) runner.stop();
        if (broker != null) broker.stopServer();
    }

    private MqttPlan.Config config() {
        MqttPlan.Config c = new MqttPlan.Config();
        c.host = "127.0.0.1";
        c.port = port;
        c.version = "3.1.1";
        c.controlDevice = true;
        return c;
    }

    private static void waitFor(java.util.function.BooleanSupplier condition, long millis) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) Thread.sleep(50);
    }

    @Test
    public void deviceAnswersOnTheStateTopic() throws Exception {
        Mqtt3BlockingClient test = MqttClient.builder().useMqttVersion3().identifier("test-client")
                .serverHost("127.0.0.1").serverPort(port).buildBlocking();
        test.connect();
        /* a retained state of the ventilation exists already: only the heating gets its initial state */
        test.publishWith().topic(ControlDevice.VENTILATION.stateTopic()).qos(MqttQos.AT_LEAST_ONCE).retain(true)
                .payload("false".getBytes(StandardCharsets.UTF_8)).send();

        List<String> received = Collections.synchronizedList(new ArrayList<>());
        test.toAsync().publishes(MqttGlobalPublishFilter.SUBSCRIBED, m -> received.add(m.getTopic() + "="
                + new String(m.getPayloadAsBytes(), StandardCharsets.UTF_8)));
        test.subscribeWith().topicFilter(ControlDevice.STATE_FILTER).qos(MqttQos.AT_LEAST_ONCE).send();
        waitFor(() -> received.size() >= 1, 3000);
        received.clear();

        runner = new ControlDeviceRunner();
        MqttPlan.Config c = config();
        runner.start(c, null, ControlDeviceRunner.fingerprint(c, null));
        waitFor(() -> received.stream().anyMatch(r -> r.startsWith(ControlDevice.HEATING.stateTopic())), 8000);
        assertTrue(received.toString(), received.contains(ControlDevice.HEATING.stateTopic() + "=21.0"));
        assertFalse(received.toString(), received.stream().anyMatch(r -> r.startsWith(ControlDevice.VENTILATION.stateTopic())));

        received.clear();
        test.publishWith().topic(ControlDevice.HEATING.setTopic()).qos(MqttQos.AT_LEAST_ONCE).payload("30".getBytes(StandardCharsets.UTF_8)).send();
        test.publishWith().topic(ControlDevice.HEATING.setTopic()).qos(MqttQos.AT_LEAST_ONCE).payload("22.5".getBytes(StandardCharsets.UTF_8)).send();
        test.publishWith().topic(ControlDevice.VENTILATION.setTopic()).qos(MqttQos.AT_LEAST_ONCE).payload("1".getBytes(StandardCharsets.UTF_8)).send();
        long sent = System.currentTimeMillis();
        waitFor(() -> received.size() >= 2, 8000);
        assertTrue("about one second delay", System.currentTimeMillis() - sent >= 900);
        assertTrue(received.toString(), received.contains(ControlDevice.HEATING.stateTopic() + "=22.5"));
        assertTrue(received.toString(), received.contains(ControlDevice.VENTILATION.stateTopic() + "=true"));
        Thread.sleep(500);
        assertEquals("the refused 30 is not reported: " + received, 2, received.size());

        /* the new state is retained: a new subscriber gets it */
        List<String> late = Collections.synchronizedList(new ArrayList<>());
        Mqtt3BlockingClient other = MqttClient.builder().useMqttVersion3().identifier("late-client")
                .serverHost("127.0.0.1").serverPort(port).buildBlocking();
        other.connect();
        other.toAsync().publishes(MqttGlobalPublishFilter.SUBSCRIBED, m -> late.add(new String(m.getPayloadAsBytes(), StandardCharsets.UTF_8)));
        other.subscribeWith().topicFilter(ControlDevice.HEATING.stateTopic()).qos(MqttQos.AT_LEAST_ONCE).send();
        waitFor(() -> !late.isEmpty(), 3000);
        assertEquals(Collections.singletonList("22.5"), late);
        other.disconnect();
        test.disconnect();
    }
}
