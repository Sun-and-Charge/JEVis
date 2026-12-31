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
package org.jevis.jenotifier.command;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A device command ("write value X to control point Y") as the web service hands it to a JENotifier instance
 * ({@code GET web/notifier/{serviceId}/commands}, see "JENotifier command JSON" in docs/WRITE-BACK.md). Immutable.
 */
public final class Command {

    public enum ValueType {
        NUMBER, BOOLEAN;

        /** {@code BOOLEAN} (any case), everything else = {@code NUMBER} */
        public static ValueType parse(String text) {
            return text != null && text.trim().equalsIgnoreCase("BOOLEAN") ? BOOLEAN : NUMBER;
        }
    }

    public static final int DEFAULT_TIMEOUT_SECONDS = 30;
    public static final int DEFAULT_QOS = 1;
    public static final String DEFAULT_PAYLOAD = "{value}";

    public final long id;
    /** requested value as text: number with '.', or {@code true}/{@code false} */
    public final String value;

    public final long controlPointId;
    public final String controlPointName;
    public final ValueType valueType;
    /** OPC UA: {@code auto} or a type name; Modbus: int16 … float32 with optional word order; MQTT: ignored */
    public final String dataType;
    public final String address;
    public final String payload;
    public final boolean booleanAsNumber;
    public final boolean retain;
    public final int qos;
    public final String readBackTopic;
    public final int timeoutSeconds;

    /** connection object (data source) id, null if the control point has none */
    public final Long connectionId;
    public final String connectionClass;

    private Command(Builder b) {
        this.id = b.id;
        this.value = b.value;
        this.controlPointId = b.controlPointId;
        this.controlPointName = b.controlPointName;
        this.valueType = b.valueType != null ? b.valueType : ValueType.NUMBER;
        this.dataType = blank(b.dataType) ? null : b.dataType.trim();
        this.address = b.address == null ? null : b.address.trim();
        this.payload = blank(b.payload) ? DEFAULT_PAYLOAD : b.payload;
        this.booleanAsNumber = b.booleanAsNumber;
        this.retain = b.retain;
        this.qos = b.qos == null || b.qos < 0 || b.qos > 2 ? DEFAULT_QOS : b.qos;
        this.readBackTopic = blank(b.readBackTopic) ? null : b.readBackTopic.trim();
        this.timeoutSeconds = b.timeoutSeconds == null || b.timeoutSeconds <= 0 ? DEFAULT_TIMEOUT_SECONDS : b.timeoutSeconds;
        this.connectionId = b.connectionId;
        this.connectionClass = blank(b.connectionClass) ? null : b.connectionClass.trim();
    }

    static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /** the requested value as {@link Double} (NUMBER) or {@link Boolean} (BOOLEAN) */
    public Object parsedValue() {
        return ControlValues.parse(valueType, value);
    }

    /** the time a driver may spend on this command, a little less than the command timeout of the server */
    public long budgetMillis() {
        return Math.max(1000L, timeoutSeconds * 1000L - 2000L);
    }

    /**
     * Reads a command from the JSON of the web service.
     *
     * @throws IllegalArgumentException if the id is missing
     */
    public static Command fromJson(JsonNode node) {
        if (node == null || !node.hasNonNull("id")) throw new IllegalArgumentException("Command without id: " + node);
        Builder b = builder().id(node.get("id").asLong()).value(text(node, "value"));
        JsonNode cp = node.path("controlPoint");
        if (cp.isObject()) {
            b.controlPointId(cp.path("id").asLong(0))
                    .controlPointName(text(cp, "name"))
                    .valueType(ValueType.parse(text(cp, "valueType")))
                    .dataType(text(cp, "dataType"))
                    .address(text(cp, "address"))
                    .payload(text(cp, "payload"))
                    .booleanAsNumber(cp.path("booleanAsNumber").asBoolean(false))
                    .retain(cp.path("retain").asBoolean(false))
                    .qos(cp.hasNonNull("qos") ? cp.get("qos").asInt(DEFAULT_QOS) : null)
                    .readBackTopic(text(cp, "readBackTopic"))
                    .timeoutSeconds(cp.hasNonNull("timeout") ? cp.get("timeout").asInt(DEFAULT_TIMEOUT_SECONDS) : null);
        }
        JsonNode con = node.path("connection");
        if (con.isObject() && con.hasNonNull("id")) {
            b.connectionId(con.get("id").asLong()).connectionClass(text(con, "className"));
        }
        return b.build();
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    @Override
    public String toString() {
        return "Command{" + id + ", point=" + controlPointId + " '" + controlPointName + "', value=" + value + ", "
                + valueType + ", address=" + address + ", connection=" + connectionId + " (" + connectionClass + ")}";
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private long id;
        private String value;
        private long controlPointId;
        private String controlPointName;
        private ValueType valueType;
        private String dataType, address, payload, readBackTopic, connectionClass;
        private boolean booleanAsNumber, retain;
        private Integer qos, timeoutSeconds;
        private Long connectionId;

        public Builder id(long v) {
            id = v;
            return this;
        }

        public Builder value(String v) {
            value = v;
            return this;
        }

        public Builder controlPointId(long v) {
            controlPointId = v;
            return this;
        }

        public Builder controlPointName(String v) {
            controlPointName = v;
            return this;
        }

        public Builder valueType(ValueType v) {
            valueType = v;
            return this;
        }

        public Builder dataType(String v) {
            dataType = v;
            return this;
        }

        public Builder address(String v) {
            address = v;
            return this;
        }

        public Builder payload(String v) {
            payload = v;
            return this;
        }

        public Builder booleanAsNumber(boolean v) {
            booleanAsNumber = v;
            return this;
        }

        public Builder retain(boolean v) {
            retain = v;
            return this;
        }

        public Builder qos(Integer v) {
            qos = v;
            return this;
        }

        public Builder readBackTopic(String v) {
            readBackTopic = v;
            return this;
        }

        public Builder timeoutSeconds(Integer v) {
            timeoutSeconds = v;
            return this;
        }

        public Builder connection(Long id, String className) {
            connectionId = id;
            connectionClass = className;
            return this;
        }

        public Builder connectionId(Long v) {
            connectionId = v;
            return this;
        }

        public Builder connectionClass(String v) {
            connectionClass = v;
            return this;
        }

        public Command build() {
            return new Command(this);
        }
    }
}
