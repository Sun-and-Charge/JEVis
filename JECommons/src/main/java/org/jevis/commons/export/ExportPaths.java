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

import org.jevis.commons.ws.json.JsonI18n;
import org.jevis.commons.ws.json.JsonObject;

import java.util.*;

/**
 * Readable paths of the export ("Musterwerk / Daten / Strom / Strom - Gesamt"): names from the nearest organisation
 * or building at or above the scope down to the object, local names in the language of the request. Objects the
 * caller may not read appear as "…" (their name is not exported).
 */
public final class ExportPaths {

    public static final String SEPARATOR = " / ";
    public static final String HIDDEN = "…";
    public static final List<String> SITE_CLASSES = Collections.unmodifiableList(Arrays.asList("Organization", "Building"));

    private final ExportSource source;
    private final String language;
    private final long start;
    private final Map<Long, String> cache = new HashMap<>();

    /**
     * @param scope the scope root; the path starts at the nearest site at or above it
     */
    public ExportPaths(ExportSource source, long scope, String language) {
        this.source = source;
        this.language = language;
        this.start = startOf(source, scope);
    }

    /** @return the nearest organisation or building at or above the scope, else the scope itself */
    static long startOf(ExportSource source, long scope) {
        Set<Long> seen = new HashSet<>();
        Long current = scope;
        while (current != null && seen.add(current)) {
            JsonObject object = source.object(current);
            if (object == null) break;
            if (SITE_CLASSES.contains(object.getJevisClass())) return current;
            current = source.parent(current);
        }
        return scope;
    }

    /** @return the id where the paths start */
    public long start() {
        return start;
    }

    /** @return the display name in the language (local name if set) */
    public String name(JsonObject object) {
        if (object == null) return "";
        if (object.getI18n() != null && language != null) {
            for (JsonI18n i18n : object.getI18n()) {
                if (language.equals(i18n.getKey()) && i18n.getValue() != null && !i18n.getValue().trim().isEmpty()) {
                    return i18n.getValue();
                }
            }
        }
        return object.getName() != null ? object.getName() : "";
    }

    /** @return the readable path of the object, "" for unknown ids */
    public String path(long id) {
        String cached = cache.get(id);
        if (cached != null) return cached;
        JsonObject object = source.object(id);
        if (object == null) return "";
        String own = source.canRead(object) ? name(object) : HIDDEN;
        String result;
        Long parent = source.parent(id);
        if (id == start || parent == null || parent == id) {
            result = own;
        } else {
            /* guard against cycles: walk up iteratively first */
            List<String> names = new ArrayList<>();
            names.add(own);
            Set<Long> seen = new HashSet<>();
            seen.add(id);
            Long current = parent;
            String prefix = null;
            while (current != null && seen.add(current)) {
                String known = cache.get(current);
                if (known != null) {
                    prefix = known;
                    break;
                }
                JsonObject p = source.object(current);
                if (p == null) break;
                names.add(source.canRead(p) ? name(p) : HIDDEN);
                if (current == start) break;
                current = source.parent(current);
            }
            Collections.reverse(names);
            StringBuilder sb = new StringBuilder();
            if (prefix != null) sb.append(prefix);
            for (String n : names) {
                if (sb.length() > 0) sb.append(SEPARATOR);
                sb.append(n);
            }
            result = sb.toString();
        }
        cache.put(id, result);
        return result;
    }
}
