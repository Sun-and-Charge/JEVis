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

import com.fasterxml.jackson.databind.JsonNode;

import java.util.*;

/**
 * Dot paths into JSON documents: {@code ENERGY.Total}, array elements by index ({@code values.0} or {@code values[0]}).
 */
public final class JsonPath {

    private JsonPath() {
    }

    /** the path split into its keys ({@code a.b[0].c} gives a, b, 0, c); empty path gives an empty list */
    static List<String> keys(String path) {
        List<String> keys = new ArrayList<>();
        if (path == null) return keys;
        String normalized = path.trim().replace("[", ".").replace("]", "");
        for (String key : normalized.split("\\.")) {
            if (!key.isEmpty()) keys.add(key);
        }
        return keys;
    }

    /** the node at the path, null if there is none; an empty path gives the root */
    public static JsonNode resolve(JsonNode root, String path) {
        JsonNode node = root;
        for (String key : keys(path)) {
            if (node == null) return null;
            if (node.isArray()) {
                int index;
                try {
                    index = Integer.parseInt(key);
                } catch (NumberFormatException e) {
                    return null;
                }
                if (index < 0) index = node.size() + index;
                node = node.get(index);
            } else if (node.isObject()) {
                node = node.get(key);
            } else {
                return null;
            }
        }
        return node;
    }

    /** a numeric leaf: its path and value */
    public static final class Leaf {
        public final String path;
        public final double value;

        Leaf(String path, double value) {
            this.path = path;
            this.value = value;
        }
    }

    /** the numeric leaves in document order, at most {@code max} */
    public static List<Leaf> numericLeaves(JsonNode root, int max) {
        List<Leaf> leaves = new ArrayList<>();
        collect(root, "", leaves, max);
        return leaves;
    }

    private static void collect(JsonNode node, String path, List<Leaf> leaves, int max) {
        if (node == null || leaves.size() >= max) return;
        if (node.isNumber()) {
            leaves.add(new Leaf(path, node.asDouble()));
        } else if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext() && leaves.size() < max) {
                Map.Entry<String, JsonNode> e = it.next();
                collect(e.getValue(), path.isEmpty() ? e.getKey() : path + "." + e.getKey(), leaves, max);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size() && leaves.size() < max; i++) {
                collect(node.get(i), path.isEmpty() ? String.valueOf(i) : path + "." + i, leaves, max);
            }
        }
    }
}
