/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.export;

import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonClassRelationship;
import org.jevis.commons.ws.json.JsonJEVisClass;
import org.jevis.commons.ws.json.JsonType;

import java.util.*;

/**
 * Class model helpers of the export: inheritance and secret attributes.
 */
public final class ExportClasses {

    /** GUI type of attributes holding secrets (driver passwords, tokens) */
    public static final String GUI_PASSWORD = "Password";
    /** relationship type "inherits" of the class model */
    static final int INHERIT = 0;

    private final Map<String, JsonJEVisClass> classes;
    private final Map<String, Boolean> isA = new HashMap<>();

    public ExportClasses(Map<String, JsonJEVisClass> classes) {
        this.classes = classes != null ? classes : Collections.emptyMap();
    }

    /** @return the class this class inherits from, null if none */
    public String parentClass(String className) {
        JsonJEVisClass c = classes.get(className);
        if (c == null || c.getRelationships() == null) return null;
        for (JsonClassRelationship rel : c.getRelationships()) {
            if (rel.getType() == INHERIT && className.equals(rel.getStart()) && rel.getEnd() != null) return rel.getEnd();
        }
        return null;
    }

    /** @return whether the class is the base class or inherits from it */
    public boolean isA(String className, String base) {
        if (className == null || base == null) return false;
        String key = className + "\u0000" + base;
        Boolean cached = isA.get(key);
        if (cached != null) return cached;
        boolean result = false;
        Set<String> seen = new HashSet<>();
        String current = className;
        while (current != null && seen.add(current)) {
            if (current.equals(base)) {
                result = true;
                break;
            }
            current = parentClass(current);
        }
        isA.put(key, result);
        return result;
    }

    /** @return whether the class is one of the bases or inherits from one */
    public boolean isAny(String className, Collection<String> bases) {
        for (String base : bases) if (isA(className, base)) return true;
        return false;
    }

    /** @return the type of the attribute in the class or its parents, null if unknown */
    public JsonType type(String className, String attribute) {
        Set<String> seen = new HashSet<>();
        String current = className;
        while (current != null && seen.add(current)) {
            JsonJEVisClass c = classes.get(current);
            if (c != null && c.getTypes() != null) {
                for (JsonType type : c.getTypes()) if (attribute.equals(type.getName())) return type;
            }
            current = parentClass(current);
        }
        return null;
    }

    /** @return whether the attribute holds a secret: primitive type PASSWORD_PBKDF2 or GUI type "Password" */
    public boolean isSecret(String className, String attribute, int primitiveType) {
        if (primitiveType == JEVisConstants.PrimitiveType.PASSWORD_PBKDF2) return true;
        JsonType type = type(className, attribute);
        if (type == null) return false;
        return type.getPrimitiveType() == JEVisConstants.PrimitiveType.PASSWORD_PBKDF2
                || GUI_PASSWORD.equalsIgnoreCase(type.getGuiType() != null ? type.getGuiType().trim() : null);
    }

    /** @return the GUI type of the attribute, null if unknown */
    public String guiType(String className, String attribute) {
        JsonType type = type(className, attribute);
        return type != null ? type.getGuiType() : null;
    }
}
