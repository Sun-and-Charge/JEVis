/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.dashboard.config2;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.*;

/**
 * Widget JSON shared with the web app editor: the control point of the input widgets ({@value #CONTROL_POINT},
 * docs/WRITE-BACK.md section 7) and keys the Control Center does not know, which it keeps when it saves a dashboard (the
 * web app does the same). No JavaFX.
 */
public final class WidgetJson {

    /** id of the control point an input widget writes to ("Auf Anlage schreiben"); absent = the widget stores a sample */
    public static final String CONTROL_POINT = "controlPoint";

    /**
     * Keys the Control Center writes itself (or leaves out on purpose, e.g. {@code showEstimated} when off): never
     * copied from the loaded JSON.
     */
    private static final Set<String> MANAGED = managedKeys();

    private WidgetJson() {
    }

    /** the control point id of a widget node; null if absent, not a positive number */
    public static Long controlPoint(JsonNode widget) {
        JsonNode node = widget == null ? null : widget.get(CONTROL_POINT);
        if (node == null || node.isNull()) return null;
        long id;
        if (node.isNumber()) {
            id = node.asLong();
        } else if (node.isTextual() && node.asText().trim().matches("\\d+")) {
            id = Long.parseLong(node.asText().trim());
        } else {
            return null;
        }
        return id > 0 ? id : null;
    }

    /** writes the control point (number) or removes it */
    public static void putControlPoint(ObjectNode widget, Long id) {
        if (id != null && id > 0) {
            widget.put(CONTROL_POINT, id);
        } else {
            widget.remove(CONTROL_POINT);
        }
    }

    /**
     * Copies the fields of the loaded widget JSON that the written node does not have and the Control Center does not
     * manage (keys of the web app, of later versions), so that saving in the Control Center does not drop them.
     *
     * @return the written node
     */
    public static ObjectNode keepUnknown(ObjectNode written, JsonNode loaded) {
        if (written == null || loaded == null || !loaded.isObject()) return written;
        Iterator<Map.Entry<String, JsonNode>> fields = loaded.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (MANAGED.contains(field.getKey()) || written.has(field.getKey())) continue;
            written.set(field.getKey(), field.getValue().deepCopy());
        }
        return written;
    }

    /** whether {@link #keepUnknown} leaves this key to the Control Center */
    public static boolean isManaged(String key) {
        return MANAGED.contains(key);
    }

    private static Set<String> managedKeys() {
        Set<String> keys = new HashSet<>();
        for (Field field : JsonNames.Widget.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                try {
                    keys.add((String) field.get(null));
                } catch (IllegalAccessException ignored) {
                    /* public constants */
                }
            }
        }
        /* the old and the fixed names of JsonNames.NameFix: a stale copy must not win over the written value */
        keys.addAll(JsonNames.NameFix.lookup.keySet());
        keys.addAll(JsonNames.NameFix.lookup.values());
        keys.add(CONTROL_POINT);
        return Collections.unmodifiableSet(keys);
    }
}
