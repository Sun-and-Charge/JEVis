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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;

/**
 * The connection settings of an MQTT Broker data source, independent of where they are read from (the driver reads
 * them from the JEVis object, the web service from its own store). Immutable.
 */
public final class MqttSettings {

    public static final int DEFAULT_PORT = 1883;
    public static final int DEFAULT_TLS_PORT = 8883;
    public static final int DEFAULT_KEEP_ALIVE = 60;
    public static final int DEFAULT_CONNECT_TIMEOUT = 10;

    public enum Version {
        V3_1_1, V5;

        /** {@code 3.1.1}, {@code 3}, {@code 3.1} = 3.1.1; everything else (also empty) = 5 */
        public static Version parse(String text) {
            if (text == null) return V5;
            String t = text.trim();
            return t.startsWith("3") ? V3_1_1 : V5;
        }
    }

    public final String host;
    public final int port;
    public final boolean tls;
    /** PEM text or null */
    public final byte[] caCertificate;
    public final byte[] clientCertificate;
    public final byte[] clientKey;
    public final String user;
    public final String password;
    public final String clientId;
    public final int keepAlive;
    public final Version version;
    public final int connectTimeoutSeconds;

    private MqttSettings(Builder b) {
        this.host = b.host == null ? null : b.host.trim();
        this.tls = b.tls;
        this.port = b.port != null && b.port > 0 ? b.port : (b.tls ? DEFAULT_TLS_PORT : DEFAULT_PORT);
        this.caCertificate = empty(b.caCertificate) ? null : b.caCertificate;
        this.clientCertificate = empty(b.clientCertificate) ? null : b.clientCertificate;
        this.clientKey = empty(b.clientKey) ? null : b.clientKey;
        this.user = b.user == null || b.user.isEmpty() ? null : b.user;
        this.password = b.password == null || b.password.isEmpty() ? null : b.password;
        this.clientId = b.clientId == null || b.clientId.trim().isEmpty() ? null : b.clientId.trim();
        this.keepAlive = b.keepAlive != null && b.keepAlive >= 0 ? Math.min(b.keepAlive, 65535) : DEFAULT_KEEP_ALIVE;
        this.version = b.version != null ? b.version : Version.V5;
        this.connectTimeoutSeconds = b.connectTimeout != null && b.connectTimeout > 0 ? b.connectTimeout : DEFAULT_CONNECT_TIMEOUT;
    }

    private static boolean empty(byte[] b) {
        return b == null || b.length == 0;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** the client id of the persistent session: the configured one, else {@code jevis-<source id>} */
    public String clientIdFor(long sourceId) {
        return clientId != null ? clientId : "jevis-" + sourceId;
    }

    /**
     * SHA-256 over everything that needs a new connection when it changes (the connect timeout does not). The password
     * and the key go in as hash only, so the fingerprint can be logged.
     */
    public String fingerprint() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            add(md, host);
            add(md, String.valueOf(port));
            add(md, String.valueOf(tls));
            add(md, caCertificate);
            add(md, clientCertificate);
            add(md, clientKey);
            add(md, user);
            add(md, password);
            add(md, clientId);
            add(md, String.valueOf(keepAlive));
            add(md, version.name());
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void add(MessageDigest md, String s) {
        add(md, s == null ? null : s.getBytes(StandardCharsets.UTF_8));
    }

    private static void add(MessageDigest md, byte[] b) {
        if (b == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        md.update(Integer.toString(b.length).getBytes(StandardCharsets.US_ASCII));
        md.update((byte) ':');
        md.update(b);
    }

    /** {@code host:port} with "TLS" marker, for messages (no secrets) */
    public String address() {
        return (tls ? "mqtts://" : "mqtt://") + host + ":" + port;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof MqttSettings && ((MqttSettings) o).fingerprint().equals(fingerprint())
                && ((MqttSettings) o).connectTimeoutSeconds == connectTimeoutSeconds;
    }

    @Override
    public int hashCode() {
        return fingerprint().hashCode();
    }

    @Override
    public String toString() {
        return "MqttSettings{" + address() + ", version=" + version + ", user=" + (user != null ? "set" : "none")
                + ", clientId=" + clientId + ", ca=" + (caCertificate != null) + ", clientCert=" + (clientCertificate != null) + "}";
    }

    public static final class Builder {
        private String host;
        private Integer port;
        private boolean tls;
        private byte[] caCertificate, clientCertificate, clientKey;
        private String user, password, clientId;
        private Integer keepAlive;
        private Version version;
        private Integer connectTimeout;

        public Builder host(String v) {
            host = v;
            return this;
        }

        public Builder port(Integer v) {
            port = v;
            return this;
        }

        /** the port as text (attribute "Port" is a text attribute); empty or invalid = default */
        public Builder port(String v) {
            port = parseInt(v);
            return this;
        }

        public Builder tls(boolean v) {
            tls = v;
            return this;
        }

        public Builder caCertificate(byte[] v) {
            caCertificate = v;
            return this;
        }

        public Builder clientCertificate(byte[] v) {
            clientCertificate = v;
            return this;
        }

        public Builder clientKey(byte[] v) {
            clientKey = v;
            return this;
        }

        public Builder user(String v) {
            user = v;
            return this;
        }

        public Builder password(String v) {
            password = v;
            return this;
        }

        public Builder clientId(String v) {
            clientId = v;
            return this;
        }

        public Builder keepAlive(Integer v) {
            keepAlive = v;
            return this;
        }

        public Builder version(Version v) {
            version = v;
            return this;
        }

        public Builder connectTimeout(Integer v) {
            connectTimeout = v;
            return this;
        }

        public MqttSettings build() {
            return new MqttSettings(this);
        }

        /**
         * Fills the builder from the latest attribute values ({@link MqttTypes} names; files as bytes, the rest as text).
         */
        public Builder from(Map<String, String> values, Map<String, byte[]> files) {
            host(values.get(MqttTypes.HOST));
            tls(bool(values.get(MqttTypes.TLS)));
            port(values.get(MqttTypes.PORT));
            user(values.get(MqttTypes.USER));
            password(values.get(MqttTypes.PASSWORD));
            clientId(values.get(MqttTypes.CLIENT_ID));
            keepAlive(parseInt(values.get(MqttTypes.KEEP_ALIVE)));
            version(Version.parse(values.get(MqttTypes.MQTT_VERSION)));
            connectTimeout(parseInt(values.get(MqttTypes.CONNECTION_TIMEOUT)));
            if (files != null) {
                caCertificate(files.get(MqttTypes.CA_CERTIFICATE));
                clientCertificate(files.get(MqttTypes.CLIENT_CERTIFICATE));
                clientKey(files.get(MqttTypes.CLIENT_KEY));
            }
            return this;
        }
    }

    static boolean bool(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.equalsIgnoreCase("true") || t.equals("1");
    }

    static Integer parseInt(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            return (int) Math.round(Double.parseDouble(text.trim().replace(',', '.')));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
