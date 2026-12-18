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
package org.jevis.jeconfig.export;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Messages of an import grouped by kind: one line per kind with its count and a few examples instead of thousands of
 * single lines (e.g. one per sample of a target history).
 */
public final class ImportGroups {

    static final int EXAMPLES = 3;

    public static final class Group {
        public final String level;
        public final String text;
        public long count;
        public final List<String> examples = new ArrayList<>();

        Group(String level, String text) {
            this.level = level;
            this.text = text;
        }
    }

    private final Map<String, Group> groups = new LinkedHashMap<>();

    /** counts one message of the kind {@code text}; the first examples are kept */
    public void add(String level, String text, String example) {
        Group group = groups.computeIfAbsent(level + "|" + text, k -> new Group(level, text));
        group.count++;
        if (example != null && group.examples.size() < EXAMPLES && !group.examples.contains(example)) {
            group.examples.add(example);
        }
    }

    /**
     * Text of the grouped message for a relationship that was skipped because an endpoint cannot be resolved; one
     * line per relationship kind and missing object, so thousands of owner links to a group of the source system
     * become one line.
     *
     * @param type      relationship type ({@code JEVisConstants.ObjectRelationship})
     * @param missing old ids of the endpoints that are neither in the archive nor on this server (one or two)
     */
    public static String unresolvedRelationship(int type, List<Long> missing) {
        String kind;
        switch (type) {
            case 100:
                kind = "Eigentümer-Beziehung (Zugriffsrecht)";
                break;
            case 101:
            case 102:
            case 103:
            case 104:
            case 105:
                kind = "Gruppenmitgliedschaft (Lesen/Schreiben/Ausführen/Anlegen/Löschen)";
                break;
            case 200:
            case 201:
                kind = "Rollen-Beziehung (Typ " + type + ")";
                break;
            default:
                kind = "Beziehung (Typ " + type + ")";
        }
        StringBuilder ids = new StringBuilder();
        for (Long id : missing) {
            if (ids.length() > 0) ids.append(" und ");
            ids.append(id);
        }
        String hint = type >= 100 && type <= 105 ? "; Zugriff bitte neu einrichten" : "";
        return kind + " zu Objekt " + ids + " übersprungen (weder im Archiv noch auf diesem Server)" + hint;
    }

    public boolean isEmpty() {
        return groups.isEmpty();
    }

    /** one line per kind, errors first, then warnings, then notes */
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (String level : new String[]{"FEHLER", "WARNUNG", "INFO"}) {
            for (Group group : groups.values()) {
                if (!group.level.equals(level)) continue;
                StringBuilder line = new StringBuilder(level).append(": ").append(group.text)
                        .append(" – ").append(group.count).append('×');
                if (!group.examples.isEmpty()) {
                    line.append(" (z. B. ").append(String.join("; ", group.examples)).append(')');
                }
                lines.add(line.toString());
            }
        }
        return lines;
    }
}
