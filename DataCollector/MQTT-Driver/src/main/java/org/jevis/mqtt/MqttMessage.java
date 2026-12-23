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

import java.util.Collections;
import java.util.Map;

/**
 * A received message as it is buffered: topic, raw payload, receive time, retain flag and, for Sparkplug topics, the
 * aliases of the last birth of the same edge node / device at receive time.
 */
public final class MqttMessage {

    public final String topic;
    public final byte[] payload;
    public final long receivedMillis;
    public final boolean retained;
    public final Map<Long, String> aliases;
    /** received right after a reconnect with a kept session: probably kept by the broker while the collector was away */
    public final boolean queued;

    public MqttMessage(String topic, byte[] payload, long receivedMillis, boolean retained, Map<Long, String> aliases) {
        this(topic, payload, receivedMillis, retained, aliases, false);
    }

    public MqttMessage(String topic, byte[] payload, long receivedMillis, boolean retained, Map<Long, String> aliases, boolean queued) {
        this.queued = queued;
        this.topic = topic;
        this.payload = payload != null ? payload : new byte[0];
        this.receivedMillis = receivedMillis;
        this.retained = retained;
        this.aliases = aliases != null ? aliases : Collections.emptyMap();
    }

    public MqttMessage(String topic, byte[] payload, long receivedMillis) {
        this(topic, payload, receivedMillis, false, null);
    }
}
