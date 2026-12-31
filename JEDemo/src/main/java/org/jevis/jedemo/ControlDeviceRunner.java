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
import com.hivemq.client.mqtt.mqtt3.Mqtt3AsyncClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * Keeps the demo control device ({@link ControlDevice}) connected to the broker of "MQTT Publications" while the
 * service runs (only {@code -sm service}). Switched on with {@code "controlDevice": true} in "MQTT Publications"; the
 * broker settings (host, port, user, version, "MQTT Password") are those of the demo publisher, the client id is the
 * publisher's plus {@value #CLIENT_SUFFIX}, so the publisher's short connections are not disturbed. Standing
 * connection with automatic reconnect (1 s … 2 min); after each connect the state and set topics are subscribed
 * (QoS 1) and, 2 s later, missing states are published. A changed configuration reconnects, a removed switch
 * disconnects. With dry run nothing is connected.
 */
final class ControlDeviceRunner {

    static final String CLIENT_SUFFIX = "-steuerung";
    /** time for the retained states to arrive after subscribing */
    static final long INITIAL_WAIT_MS = 2000;

    private static final Logger logger = LogManager.getLogger(ControlDeviceRunner.class);

    /** a connection to the broker */
    interface Transport {
        CompletableFuture<?> connect();

        void subscribe(String filter);

        void publish(String topic, String payload, boolean retain);

        void disconnect();
    }

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "jedemo-control-device");
        t.setDaemon(true);
        return t;
    });
    private String running;
    private volatile Transport transport;
    private volatile ControlDevice device;
    private boolean dryRunLogged;

    /** compares the switch and the broker settings with the running device and starts, restarts or stops it */
    synchronized void sync(JEVisObject service, boolean dryRun) {
        MqttPlan.Config config;
        String password;
        try {
            List<String> problems = new ArrayList<>();
            config = MqttPlan.parse(latest(service, MqttDemoPublisher.A_PUBLICATIONS), problems);
            password = latest(service, MqttDemoPublisher.A_PASSWORD);
        } catch (Exception e) {
            logger.error("Control demo device: settings not readable: {}", e.getMessage());
            return;
        }
        if (!enabled(config)) {
            stop();
            return;
        }
        if (dryRun) {
            if (!dryRunLogged) logger.info("[dry run] control demo device: would subscribe {} on {}:{}", ControlDevice.SET_FILTER, config.host, config.port);
            dryRunLogged = true;
            return;
        }
        String key = fingerprint(config, password);
        if (key.equals(running)) return;
        stop();
        start(config, password, key);
    }

    static boolean enabled(MqttPlan.Config config) {
        return config != null && config.controlDevice && config.host != null && !config.host.trim().isEmpty();
    }

    static String clientId(MqttPlan.Config config) {
        String id = config.clientId != null && !config.clientId.trim().isEmpty() ? config.clientId.trim() : "jedemo";
        return id + CLIENT_SUFFIX;
    }

    static String fingerprint(MqttPlan.Config config, String password) {
        return config.host.trim() + "|" + config.port + "|" + config.user + "|" + config.version + "|" + clientId(config)
                + "|" + Objects.hashCode(password);
    }

    /** connects the device (package-private for the test with an embedded broker) */
    synchronized void start(MqttPlan.Config config, String password, String key) {
        ControlDevice[] device = new ControlDevice[1];
        Transport t = hiveMq(config, password, (topic, payload) -> device[0].onMessage(topic, payload), this::connected);
        device[0] = new ControlDevice(t::publish, (ms, task) -> scheduler.schedule(task, ms, TimeUnit.MILLISECONDS), ControlDevice.DELAY_MS);
        this.device = device[0];
        transport = t;
        running = key;
        logger.info("Control demo device: connecting to {}:{} as {}", config.host, config.port, clientId(config));
        t.connect().whenComplete((ok, e) -> {
            if (e != null) logger.warn("Control demo device: connect failed ({}), retrying automatically", e.getMessage());
        });
    }

    /** after every (re)connect: subscribe, then publish the missing states */
    private void connected() {
        Transport t = transport;
        ControlDevice d = device;
        if (t == null || d == null) return;
        logger.info("Control demo device: connected, subscribing {} and {}", ControlDevice.STATE_FILTER, ControlDevice.SET_FILTER);
        t.subscribe(ControlDevice.STATE_FILTER);
        t.subscribe(ControlDevice.SET_FILTER);
        scheduler.schedule(() -> {
            if (transport == t) d.publishInitialStates();
        }, INITIAL_WAIT_MS, TimeUnit.MILLISECONDS);
    }

    synchronized void stop() {
        if (transport == null) return;
        logger.info("Control demo device: stopped");
        try {
            transport.disconnect();
        } catch (Exception e) {
            logger.debug("Control demo device: disconnect", e);
        }
        transport = null;
        device = null;
        running = null;
    }

    private static String latest(JEVisObject o, String attribute) throws Exception {
        JEVisAttribute a = o.getAttribute(attribute);
        if (a == null) return null;
        JEVisSample s = a.getLatestSample();
        return s != null ? s.getValueAsString() : null;
    }

    /** HiveMQ client (MQTT 5 or 3.1.1 as the publisher), clean session, automatic reconnect */
    static Transport hiveMq(MqttPlan.Config config, String password, BiConsumer<String, String> onMessage, Runnable onConnected) {
        String id = clientId(config);
        boolean v3 = config.version != null && config.version.trim().startsWith("3");
        byte[] pw = password != null && !password.isEmpty() ? password.getBytes(StandardCharsets.UTF_8) : null;
        String user = config.user != null && !config.user.trim().isEmpty() ? config.user.trim() : null;
        if (v3) {
            Mqtt3AsyncClient c = MqttClient.builder().useMqttVersion3().identifier(id)
                    .serverHost(config.host.trim()).serverPort(config.port)
                    .automaticReconnect().initialDelay(1, TimeUnit.SECONDS).maxDelay(2, TimeUnit.MINUTES).applyAutomaticReconnect()
                    .addConnectedListener(ctx -> onConnected.run())
                    .buildAsync();
            c.publishes(MqttGlobalPublishFilter.SUBSCRIBED, p -> onMessage.accept(p.getTopic().toString(),
                    new String(p.getPayloadAsBytes(), StandardCharsets.UTF_8)));
            return new Transport() {
                @Override
                public CompletableFuture<?> connect() {
                    if (user != null) return c.connectWith().cleanSession(true).simpleAuth().username(user)
                            .password(pw != null ? pw : new byte[0]).applySimpleAuth().send();
                    return c.connectWith().cleanSession(true).send();
                }

                @Override
                public void subscribe(String filter) {
                    c.subscribeWith().topicFilter(filter).qos(MqttQos.AT_LEAST_ONCE).send()
                            .whenComplete((a, e) -> {
                                if (e != null) logger.warn("Control demo device: subscribe {} failed: {}", filter, e.getMessage());
                            });
                }

                @Override
                public void publish(String topic, String payload, boolean retain) {
                    c.publishWith().topic(topic).qos(MqttQos.AT_LEAST_ONCE).retain(retain)
                            .payload(payload.getBytes(StandardCharsets.UTF_8)).send()
                            .whenComplete((a, e) -> {
                                if (e != null) logger.warn("Control demo device: publish {} failed: {}", topic, e.getMessage());
                            });
                }

                @Override
                public void disconnect() {
                    c.disconnect();
                }
            };
        }
        Mqtt5AsyncClient c = MqttClient.builder().useMqttVersion5().identifier(id)
                .serverHost(config.host.trim()).serverPort(config.port)
                .automaticReconnect().initialDelay(1, TimeUnit.SECONDS).maxDelay(2, TimeUnit.MINUTES).applyAutomaticReconnect()
                .addConnectedListener(ctx -> onConnected.run())
                .buildAsync();
        c.publishes(MqttGlobalPublishFilter.SUBSCRIBED, p -> onMessage.accept(p.getTopic().toString(),
                new String(p.getPayloadAsBytes(), StandardCharsets.UTF_8)));
        return new Transport() {
            @Override
            public CompletableFuture<?> connect() {
                if (user != null) {
                    if (pw != null) return c.connectWith().cleanStart(true).simpleAuth().username(user).password(pw).applySimpleAuth().send();
                    return c.connectWith().cleanStart(true).simpleAuth().username(user).applySimpleAuth().send();
                }
                return c.connectWith().cleanStart(true).send();
            }

            @Override
            public void subscribe(String filter) {
                c.subscribeWith().topicFilter(filter).qos(MqttQos.AT_LEAST_ONCE).send()
                        .whenComplete((a, e) -> {
                            if (e != null) logger.warn("Control demo device: subscribe {} failed: {}", filter, e.getMessage());
                        });
            }

            @Override
            public void publish(String topic, String payload, boolean retain) {
                c.publishWith().topic(topic).qos(MqttQos.AT_LEAST_ONCE).retain(retain)
                        .payload(payload.getBytes(StandardCharsets.UTF_8)).send()
                        .whenComplete((a, e) -> {
                            if (e != null) logger.warn("Control demo device: publish {} failed: {}", topic, e.getMessage());
                        });
            }

            @Override
            public void disconnect() {
                c.disconnect();
            }
        };
    }
}
