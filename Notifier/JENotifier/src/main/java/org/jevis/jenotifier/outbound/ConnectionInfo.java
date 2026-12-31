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
package org.jevis.jenotifier.outbound;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The settings of a connection object (an existing data source: OPC UA Server, MQTT Broker, Modbus Master): the latest
 * value of every attribute, as text, and of file attributes as bytes. The attribute names are those of the data
 * collector drivers, so the passwords are not copied anywhere. Immutable.
 */
public final class ConnectionInfo {

    public final long id;
    public final String name;
    /** the JEVis class and its parents, nearest first */
    public final List<String> classNames;
    private final Map<String, String> values;
    private final Map<String, byte[]> files;

    public ConnectionInfo(long id, String name, List<String> classNames, Map<String, String> values, Map<String, byte[]> files) {
        this.id = id;
        this.name = name;
        this.classNames = classNames == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(classNames));
        this.values = values == null ? Collections.emptyMap() : Collections.unmodifiableMap(new HashMap<>(values));
        this.files = files == null ? Collections.emptyMap() : Collections.unmodifiableMap(new HashMap<>(files));
    }

    public String className() {
        return classNames.isEmpty() ? null : classNames.get(0);
    }

    /** the latest value of the attribute as text, null if missing */
    public String value(String attribute) {
        return values.get(attribute);
    }

    /** the latest value, or the default if missing or blank */
    public String value(String attribute, String defaultValue) {
        String v = values.get(attribute);
        return v == null || v.trim().isEmpty() ? defaultValue : v.trim();
    }

    /** the latest value as integer (also from "10.0"), or the default */
    public int intValue(String attribute, int defaultValue) {
        String v = values.get(attribute);
        if (v == null || v.trim().isEmpty()) return defaultValue;
        try {
            return (int) Math.round(Double.parseDouble(v.trim().replace(',', '.')));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public Map<String, String> values() {
        return values;
    }

    public Map<String, byte[]> files() {
        return files;
    }

    @Override
    public String toString() {
        return name + " (" + id + ", " + className() + ")";
    }
}
