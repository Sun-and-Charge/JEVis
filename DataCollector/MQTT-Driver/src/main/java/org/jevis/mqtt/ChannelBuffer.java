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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * The messages of one channel waiting for the next run, at most {@code capacity}; when full the oldest is dropped and
 * counted. Thread safe.
 */
public final class ChannelBuffer {

    public static final int DEFAULT_CAPACITY = 100_000;

    private final int capacity;
    private final ArrayDeque<MqttMessage> messages = new ArrayDeque<>();
    private long dropped;

    public ChannelBuffer(int capacity) {
        this.capacity = Math.max(1, capacity);
    }

    /** adds the message; true if an old one had to be dropped for it */
    public synchronized boolean add(MqttMessage message) {
        boolean drop = messages.size() >= capacity;
        if (drop) {
            messages.pollFirst();
            dropped++;
        }
        messages.addLast(message);
        return drop;
    }

    /** takes all messages, oldest first */
    public synchronized List<MqttMessage> drain() {
        List<MqttMessage> list = new ArrayList<>(messages);
        messages.clear();
        return list;
    }

    /** puts messages back in front (an import failed), as far as the capacity allows (the oldest are dropped) */
    public synchronized void requeue(List<MqttMessage> list) {
        for (int i = list.size() - 1; i >= 0; i--) {
            if (messages.size() >= capacity) {
                dropped += i + 1;
                break;
            }
            messages.addFirst(list.get(i));
        }
    }

    /** the number of dropped messages since the last call, reset to 0 */
    public synchronized long takeDropped() {
        long d = dropped;
        dropped = 0;
        return d;
    }

    public synchronized int size() {
        return messages.size();
    }
}
