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
package org.jevis.jeconfig.plugin.operation;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Prefilled attributes of a control point created from an OPC UA node ("Als Steuerung anlegen" of the OPC browser):
 * value type and data type from the node's data type (docs/WRITE-BACK.md section 1). No JavaFX.
 */
public final class ControlPointDefaults {

    /** the OPC UA data types a control point names explicitly; others stay {@code auto} (empty) */
    public static final List<String> OPC_DATA_TYPES = Collections.unmodifiableList(Arrays.asList(
            "Boolean", "Int16", "Int32", "UInt16", "UInt32", "Float", "Double"));

    private ControlPointDefaults() {
    }

    /** {@link ControlPoint#BOOLEAN} for a Boolean node, else {@link ControlPoint#NUMBER} */
    public static String valueType(String opcDataType) {
        return opcDataType != null && opcDataType.trim().equalsIgnoreCase("Boolean") ? ControlPoint.BOOLEAN : ControlPoint.NUMBER;
    }

    /** the data type attribute for the node's type in the spelling of the list, null ({@code auto}) for others */
    public static String opcDataType(String opcDataType) {
        if (opcDataType == null) return null;
        String t = opcDataType.trim().toLowerCase(Locale.ROOT);
        for (String type : OPC_DATA_TYPES) if (type.toLowerCase(Locale.ROOT).equals(t)) return type;
        return null;
    }

    /** whether a node of this type can be a control point (numbers and booleans; not strings, dates, …) */
    public static boolean writable(String opcDataType) {
        if (opcDataType == null) return false;
        String t = opcDataType.trim().toLowerCase(Locale.ROOT);
        return opcDataType(opcDataType) != null || t.equals("byte") || t.equals("sbyte") || t.equals("int64")
                || t.equals("uint64");
    }

    /** a name for the new point: the node's display name, else the node id */
    public static String name(String displayName, String nodeId) {
        if (displayName != null && !displayName.trim().isEmpty()) return displayName.trim();
        return nodeId != null ? nodeId.trim() : "";
    }
}
