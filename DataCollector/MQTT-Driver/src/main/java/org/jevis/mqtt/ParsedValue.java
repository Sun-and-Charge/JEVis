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

import org.joda.time.DateTime;

/**
 * A value read from a message: its time stamp and a Double (numeric targets) or String (text targets).
 */
public final class ParsedValue {

    public final DateTime timestamp;
    public final Object value;
    /** the message had no time stamp of its own: the time stamp is the receive time */
    public final boolean atReceiveTime;

    public ParsedValue(DateTime timestamp, Object value) {
        this(timestamp, value, false);
    }

    public ParsedValue(DateTime timestamp, Object value, boolean atReceiveTime) {
        this.timestamp = timestamp;
        this.value = value;
        this.atReceiveTime = atReceiveTime;
    }

    @Override
    public String toString() {
        return timestamp + "=" + value;
    }
}
