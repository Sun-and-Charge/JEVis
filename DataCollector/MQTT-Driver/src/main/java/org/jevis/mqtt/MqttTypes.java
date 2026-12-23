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

/**
 * Names of the MQTT classes and attributes ({@code var/classes/DataCollector/Mqtt}).
 */
public final class MqttTypes {

    private MqttTypes() {
    }

    public static final String BROKER_CLASS = "MQTT Broker";
    public static final String CHANNEL_DIRECTORY_CLASS = "MQTT Channel Directory";
    public static final String CHANNEL_CLASS = "MQTT Channel";

    /* broker (Host, Port, Timezone, Connection Timeout are inherited) */
    public static final String HOST = "Host";
    public static final String PORT = "Port";
    public static final String TIMEZONE = "Timezone";
    public static final String CONNECTION_TIMEOUT = "Connection Timeout";
    public static final String TLS = "TLS";
    public static final String CA_CERTIFICATE = "CA Certificate";
    public static final String CLIENT_CERTIFICATE = "Client Certificate";
    public static final String CLIENT_KEY = "Client Key";
    public static final String USER = "User";
    public static final String PASSWORD = "Password";
    public static final String CLIENT_ID = "Client ID";
    public static final String KEEP_ALIVE = "Keep Alive";
    public static final String MQTT_VERSION = "MQTT Version";
    public static final String CONNECTION_STATUS = "Connection Status";

    /* channel (Last Readout is inherited) */
    public static final String TARGET_ID = "Target ID";
    public static final String TOPIC = "Topic";
    public static final String FORMAT = "Format";
    public static final String VALUE_PATH = "Value Path";
    public static final String TIMESTAMP_PATH = "Timestamp Path";
    public static final String TEXT_MAPPING = "Text Mapping";
    public static final String MINIMUM_INTERVAL = "Minimum Interval";
    public static final String SPARKPLUG_METRIC = "Sparkplug Metric";
    public static final String LAST_READOUT = "Last Readout";

    /** the file attributes of the broker that hold certificates and keys */
    public static final String[] FILE_ATTRIBUTES = {CA_CERTIFICATE, CLIENT_CERTIFICATE, CLIENT_KEY};
}
