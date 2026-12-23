/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.dashboard.widget;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.*;

/**
 * Fault states of data rows (tender point 06) from {@code GET /web/rows/faults}: open alarm, overdue data, value outside
 * the limits. The dashboard widgets show the worst one as a badge and list all in the history popup.
 */
public final class Faults {

    public static final String ALARM = "ALARM";
    public static final String OVERDUE = "OVERDUE";
    public static final String LIMITS = "LIMITS";
    /** most ids per request ({@code WebFaults.MAX_ROW_IDS}) */
    public static final int MAX_IDS = 500;
    private static final List<String> ORDER = Arrays.asList(ALARM, OVERDUE, LIMITS);

    private Faults() {
    }

    /** One fault of a row. */
    public static final class Fault {
        public final String kind;
        public final String since;
        public final String text;

        public Fault(String kind, String since, String text) {
            this.kind = kind;
            this.since = since;
            this.text = text;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Fault)) return false;
            Fault f = (Fault) o;
            return Objects.equals(kind, f.kind) && Objects.equals(text, f.text);
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, text);
        }
    }

    /** @return the faults by row object id; unknown kinds are left out */
    public static Map<Long, List<Fault>> parse(JsonNode answer) {
        Map<Long, List<Fault>> byId = new HashMap<>();
        JsonNode faults = answer != null ? answer.get("faults") : null;
        if (faults == null || !faults.isObject()) return byId;
        Iterator<Map.Entry<String, JsonNode>> fields = faults.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            long id;
            try {
                id = Long.parseLong(entry.getKey());
            } catch (NumberFormatException e) {
                continue;
            }
            List<Fault> list = new ArrayList<>();
            if (entry.getValue().isArray()) {
                for (JsonNode f : entry.getValue()) {
                    String kind = f.path("kind").asText("");
                    if (!ORDER.contains(kind)) continue;
                    list.add(new Fault(kind, f.hasNonNull("since") ? f.get("since").asText() : null, f.path("text").asText("")));
                }
            }
            byId.put(id, ordered(list));
        }
        return byId;
    }

    /** @return the faults of the given rows, without duplicates, worst first */
    public static List<Fault> of(Collection<Long> rowIds, Map<Long, List<Fault>> byId) {
        LinkedHashSet<Fault> set = new LinkedHashSet<>();
        if (rowIds != null && byId != null) {
            for (Long id : rowIds) {
                List<Fault> list = id != null ? byId.get(id) : null;
                if (list != null) set.addAll(list);
            }
        }
        return ordered(new ArrayList<>(set));
    }

    public static List<Fault> ordered(List<Fault> faults) {
        faults.sort(Comparator.comparingInt(f -> ORDER.indexOf(f.kind)));
        return faults;
    }

    /** @return the colour (web notation) of a fault kind: alarm red, overdue orange, limits yellow */
    public static String color(String kind) {
        if (ALARM.equals(kind)) return "#c62828";
        if (OVERDUE.equals(kind)) return "#ef6c00";
        if (LIMITS.equals(kind)) return "#f9a825";
        return "#5f6b7a";
    }

    /** @return the ids as request parts of at most {@value #MAX_IDS} ids each ("1,2,3") */
    public static List<String> chunks(Collection<Long> ids) {
        List<String> parts = new ArrayList<>();
        StringJoiner joiner = new StringJoiner(",");
        int n = 0;
        for (Long id : new TreeSet<>(ids)) {
            if (id == null || id <= 0) continue;
            joiner.add(String.valueOf(id));
            if (++n == MAX_IDS) {
                parts.add(joiner.toString());
                joiner = new StringJoiner(",");
                n = 0;
            }
        }
        if (n > 0) parts.add(joiner.toString());
        return parts;
    }
}
