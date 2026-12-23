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

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Text values to numbers (or other texts): {@code ON=1;OFF=0;true=1;false=0}. Keys are compared without case and
 * surrounding blanks; entries are separated by ';' (or line breaks).
 */
public final class TextMapping {

    private final Map<String, String> entries = new LinkedHashMap<>();

    private TextMapping() {
    }

    public static TextMapping parse(String text) {
        TextMapping mapping = new TextMapping();
        if (text == null) return mapping;
        for (String entry : text.split("[;\\r\\n]+")) {
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String key = entry.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String value = entry.substring(eq + 1).trim();
            if (!key.isEmpty()) mapping.entries.put(key, value);
        }
        return mapping;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** the mapped text, null if the text has no entry */
    public String map(String text) {
        if (text == null) return null;
        return entries.get(text.trim().toLowerCase(Locale.ROOT));
    }
}
