/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MQTT-Driver.
 * <p>
 * MQTT-Driver is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * MQTT-Driver is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MQTT-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MQTT-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mqtt;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.*;

/**
 * The standing MQTT connections of the JEDataCollector JVM, one per MQTT Broker data source (keyed by its id). The
 * driver objects live for one run only; the connections live here between the runs.
 */
public final class MqttConnections {

    private static final Logger logger = LogManager.getLogger(MqttConnections.class);

    private static final Map<Long, MqttConnection> CONNECTIONS = new HashMap<>();
    private static volatile int bufferCapacity = ChannelBuffer.DEFAULT_CAPACITY;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(MqttConnections::shutdown, "mqtt-shutdown"));
    }

    private MqttConnections() {
    }

    /** the connection of a source with its new state of the channels and whether it was opened now */
    public static final class Obtained {
        public final MqttConnection connection;
        public final boolean created;

        Obtained(MqttConnection connection, boolean created) {
            this.connection = connection;
            this.created = created;
        }
    }

    /**
     * The connection of the source with these settings and channels: the existing one if the connection settings are
     * unchanged (routes and subscriptions are updated), else a new one (the old one is closed first).
     */
    public static Obtained obtain(long sourceId, MqttSettings settings, Collection<ChannelSettings> channels) {
        MqttConnection old = null;
        MqttConnection connection;
        synchronized (CONNECTIONS) {
            MqttConnection existing = CONNECTIONS.get(sourceId);
            if (existing != null && existing.state() != MqttConnection.State.CLOSED && existing.fingerprint().equals(settings.fingerprint())) {
                existing.updateChannels(channels);
                return new Obtained(existing, false);
            }
            old = existing;
            connection = new MqttConnection(sourceId, settings, bufferCapacity);
            CONNECTIONS.put(sourceId, connection);
        }
        /* first connection of the source in this process: messages the last process received but did not import */
        if (old == null) connection.restore(MqttSpool.take(sourceId));
        if (old != null) {
            logger.info("MQTT source {}: connection settings changed, reconnecting", sourceId);
            old.close();
            connection.adopt(old);
        }
        connection.start(channels);
        return new Obtained(connection, true);
    }

    /** the connection of the source, null if there is none */
    public static MqttConnection get(long sourceId) {
        synchronized (CONNECTIONS) {
            return CONNECTIONS.get(sourceId);
        }
    }

    /** closes the connection of the source (disabled, without channels, deleted) */
    public static void close(long sourceId) {
        MqttConnection c;
        synchronized (CONNECTIONS) {
            c = CONNECTIONS.remove(sourceId);
        }
        if (c != null) c.close();
    }

    /** closes the connections of all sources not in the set (the enabled sources of the collector) */
    public static void retainOnly(Set<Long> sourceIds) {
        List<MqttConnection> gone = new ArrayList<>();
        synchronized (CONNECTIONS) {
            Iterator<Map.Entry<Long, MqttConnection>> it = CONNECTIONS.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Long, MqttConnection> e = it.next();
                if (!sourceIds.contains(e.getKey())) {
                    gone.add(e.getValue());
                    it.remove();
                }
            }
        }
        for (MqttConnection c : gone) {
            logger.info("MQTT source {} is no longer enabled, disconnecting", c.sourceId());
            c.close();
        }
    }

    public static void closeAll() {
        retainOnly(Collections.emptySet());
    }

    /**
     * End of the process: closes every connection and keeps the messages that were received but not imported in the
     * spool file of the source (the broker acknowledged them and will not send them again).
     */
    static void shutdown() {
        List<MqttConnection> all;
        synchronized (CONNECTIONS) {
            all = new ArrayList<>(CONNECTIONS.values());
            CONNECTIONS.clear();
        }
        for (MqttConnection c : all) {
            c.close();
            try {
                MqttSpool.write(c.sourceId(), c.drainAll());
            } catch (Exception e) {
                logger.error("MQTT source {}: messages not imported yet could not be kept", c.sourceId(), e);
            }
        }
    }

    /** the source ids with a connection */
    public static Set<Long> sources() {
        synchronized (CONNECTIONS) {
            return new TreeSet<>(CONNECTIONS.keySet());
        }
    }

    /** for tests: the buffer size of new connections */
    static void setBufferCapacity(int capacity) {
        bufferCapacity = capacity;
    }
}
