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
package org.jevis.jenotifier.outbound.mqtt;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandResult;
import org.jevis.jenotifier.command.ControlValues;
import org.jevis.jenotifier.outbound.ConnectionInfo;
import org.jevis.jenotifier.outbound.ConnectionPool;
import org.jevis.jenotifier.outbound.OutboundDriver;
import org.jevis.mqtt.MqttClients;
import org.jevis.mqtt.MqttSettings;
import org.jevis.mqtt.MqttTypes;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * MQTT write driver (HiveMQ client of the MQTT driver): one standing connection per "MQTT Broker" object (settings,
 * TLS and credentials of the broker object), publishes the payload template of the control point with its QoS and
 * retain flag. With a read-back topic it subscribes before publishing: a retained message there is the old value, the
 * first new message after publishing (within the command timeout) the read-back value.
 * <p>
 * The client id is the broker's "Client ID" (or {@code jevis-<broker id>}) plus {@code -notifier-<random>}, so the
 * session of the JEDataCollector on the same broker object is not taken over.
 */
public class MqttWriteDriver implements OutboundDriver {
    private static final Logger logger = LogManager.getLogger(MqttWriteDriver.class);

    public static final String CONNECTION_CLASS = MqttTypes.BROKER_CLASS;
    /** how long to wait for the retained message after subscribing to the read-back topic */
    static final long RETAINED_WAIT_MS = 500;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ConnectionPool<Session> pool = new ConnectionPool<>("MQTT", Session::close);

    /** a message on the read-back topic */
    private static final class Message {
        final byte[] payload;
        final boolean retained;

        Message(byte[] payload, boolean retained) {
            this.payload = payload;
            this.retained = retained;
        }
    }

    /** a connected client and the read-back topic it currently waits on */
    static final class Session {
        volatile MqttClients.Transport transport;
        volatile boolean connected;
        private volatile String watchTopic;
        private volatile BlockingQueue<Message> watchQueue;

        void onMessage(String topic, byte[] payload, boolean retained) {
            BlockingQueue<Message> q = watchQueue;
            if (q != null && topic.equals(watchTopic)) q.offer(new Message(payload, retained));
        }

        void watch(String topic, BlockingQueue<Message> queue) {
            watchQueue = null;
            watchTopic = topic;
            watchQueue = queue;
        }

        void unwatch() {
            watchQueue = null;
            watchTopic = null;
        }

        void close() {
            connected = false;
            try {
                if (transport != null) transport.disconnect().get(2, TimeUnit.SECONDS);
            } catch (Exception e) {
                logger.debug("MQTT disconnect: {}", e.toString());
            }
        }
    }

    @Override
    public String name() {
        return "MQTT";
    }

    @Override
    public List<String> connectionClasses() {
        return Collections.singletonList(CONNECTION_CLASS);
    }

    @Override
    public CommandResult write(Command command, ConnectionInfo connection) throws Exception {
        String topic = command.address;
        if (!validTopic(topic)) return CommandResult.failed("Invalid MQTT topic (no wildcards allowed): " + topic);
        String readBackTopic = command.readBackTopic;
        if (readBackTopic != null && !validTopic(readBackTopic)) {
            return CommandResult.failed("Invalid read back topic (no wildcards allowed): " + readBackTopic);
        }
        byte[] payload = ControlValues.mqttPayload(command.payload, command.parsedValue(), command.booleanAsNumber);
        MqttSettings settings = MqttSettings.builder().from(connection.values(), connection.files()).build();
        if (settings.host == null || settings.host.isEmpty()) return CommandResult.failed("No host in connection " + connection);

        long deadline = System.currentTimeMillis() + command.budgetMillis();
        Session session = pool.acquire(connection.id, settings.fingerprint(), () -> open(settings, connection.id));
        if (!session.connected) {
            logger.info("MQTT {}: connection lost, connecting again", connection);
            pool.invalidate(connection.id);
            session = pool.acquire(connection.id, settings.fingerprint(), () -> open(settings, connection.id));
        }
        boolean published = false;
        String oldValue = null;
        try {
            BlockingQueue<Message> queue = null;
            if (readBackTopic != null) {
                queue = new LinkedBlockingQueue<>();
                session.watch(readBackTopic, queue);
                session.transport.subscribe(Collections.singletonList(readBackTopic), 1).get(remaining(deadline), TimeUnit.MILLISECONDS);
                Message m = queue.poll(Math.min(RETAINED_WAIT_MS, remaining(deadline)), TimeUnit.MILLISECONDS);
                if (m != null) oldValue = ControlValues.payloadText(m.payload);
            }
            session.transport.publish(topic, payload, command.qos, command.retain).get(remaining(deadline), TimeUnit.MILLISECONDS);
            published = true;
            logger.info("MQTT {}: published {} bytes on {} (QoS {}, retain {})", connection, payload.length, topic, command.qos, command.retain);
            if (queue == null) return CommandResult.written(oldValue, null, null);
            while (true) {
                Message m = queue.poll(remaining(deadline), TimeUnit.MILLISECONDS);
                if (m == null) {
                    return CommandResult.written(oldValue, null, "No message on " + readBackTopic + " within "
                            + (command.budgetMillis() / 1000) + " s");
                }
                if (!m.retained) return CommandResult.written(oldValue, ControlValues.payloadText(m.payload), null);
            }
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (!session.connected) pool.invalidate(connection.id);
            String text = "MQTT " + settings.address() + ": " + CommandResult.describe(cause);
            return published ? CommandResult.written(oldValue, null, text) : CommandResult.failed(oldValue, text);
        } catch (TimeoutException e) {
            pool.invalidate(connection.id);
            return CommandResult.failed(oldValue, "MQTT " + settings.address() + ": no answer from the broker in time");
        } finally {
            session.unwatch();
            if (readBackTopic != null && session.connected) {
                try {
                    session.transport.unsubscribe(Collections.singletonList(readBackTopic)).get(2, TimeUnit.SECONDS);
                } catch (Exception e) {
                    logger.debug("MQTT unsubscribe {}: {}", readBackTopic, e.toString());
                }
            }
            pool.release(connection.id);
        }
    }

    private static long remaining(long deadline) {
        return Math.max(1, deadline - System.currentTimeMillis());
    }

    static boolean validTopic(String topic) {
        return topic != null && !topic.isEmpty() && topic.indexOf('+') < 0 && topic.indexOf('#') < 0;
    }

    static String clientId(MqttSettings settings, long brokerId) {
        byte[] b = new byte[3];
        RANDOM.nextBytes(b);
        return settings.clientIdFor(brokerId) + "-notifier-" + HexFormat.of().formatHex(b);
    }

    private static Session open(MqttSettings settings, long brokerId) throws Exception {
        Session session = new Session();
        String clientId = clientId(settings, brokerId);
        session.transport = MqttClients.create(settings, clientId, false, session::onMessage, new MqttClients.Listener() {
            @Override
            public void connected(boolean sessionPresent) {
                session.connected = true;
            }

            @Override
            public void disconnected(Throwable cause) {
                session.connected = false;
            }
        });
        try {
            session.transport.connect(true, 0).get(settings.connectTimeoutSeconds + 5L, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            session.close();
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new IllegalStateException("MQTT " + settings.address() + ": " + CommandResult.describe(cause), cause);
        } catch (TimeoutException e) {
            session.close();
            throw new IllegalStateException("MQTT " + settings.address() + ": connect timed out");
        }
        session.connected = true;
        logger.info("MQTT: connected to {} as {}", settings.address(), clientId);
        return session;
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
