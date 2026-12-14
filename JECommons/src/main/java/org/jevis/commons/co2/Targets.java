/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.co2;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.joda.time.LocalDate;

import java.util.*;

/**
 * Yearly targets of a data row (tender point R17, docs/CO2-TARGETS.md 1.3), stored as JSON in the Data attribute
 * "Targets":
 * <pre>{"targets": [{"year": 2026, "mode": "REDUCTION", "baseYear": 2024, "percent": 10},
 *              {"year": 2027, "mode": "ABSOLUTE", "value": 120000}]}</pre>
 * <ul>
 *     <li>{@code REDUCTION}: year target = base year total × (1 − percent/100), percent −100…100;</li>
 *     <li>{@code ABSOLUTE}: year target = {@code value} in the unit of the row;</li>
 *     <li>monthly target = year target × share of the month in the base year, or by days when the base year is
 *     missing, incomplete or 0.</li>
 * </ul>
 * Unknown keys (of the document and of an entry of the same year) are kept on write.
 */
public final class Targets {

    public static final String MODE_REDUCTION = "REDUCTION";
    public static final String MODE_ABSOLUTE = "ABSOLUTE";
    public static final int MIN_YEAR = 2000;
    public static final int MAX_YEAR = 2100;
    static final String KEY_TARGETS = "targets";
    static final List<String> KNOWN_KEYS = Collections.unmodifiableList(Arrays.asList("year", "mode", "baseYear", "percent", "value"));

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Targets() {
    }

    /** one target of a year */
    public static final class Target {
        private final int year;
        private final String mode;
        private final Integer baseYear;
        private final Double percent;
        private final Double value;

        public Target(int year, String mode, Integer baseYear, Double percent, Double value) {
            this.year = year;
            this.mode = mode;
            this.baseYear = baseYear;
            this.percent = percent;
            this.value = value;
        }

        public int getYear() {
            return year;
        }

        public String getMode() {
            return mode;
        }

        public Integer getBaseYear() {
            return baseYear;
        }

        public Double getPercent() {
            return percent;
        }

        public Double getValue() {
            return value;
        }

        public boolean isReduction() {
            return MODE_REDUCTION.equals(mode);
        }

        /**
         * @param baseYearTotal total of the base year, null if unknown
         * @return the target of the year, null if it cannot be computed (reduction without base year total)
         */
        public Double yearTarget(Double baseYearTotal) {
            if (MODE_ABSOLUTE.equals(mode)) return value;
            if (MODE_REDUCTION.equals(mode) && percent != null && baseYearTotal != null) {
                return baseYearTotal * (1 - percent / 100d);
            }
            return null;
        }
    }

    // ---------------------------------------------------------------- read

    /** @return the targets of the stored JSON by year; empty for an empty or unreadable value */
    public static List<Target> parse(String json) {
        List<Target> result = new ArrayList<>();
        JsonNode list = array(read(json));
        if (list == null) return result;
        for (JsonNode entry : list) {
            Target target = target(entry);
            if (target != null) result.add(target);
        }
        result.sort(Comparator.comparingInt(Target::getYear));
        return result;
    }

    /** @return the target of the year, null if none */
    public static Target forYear(List<Target> targets, int year) {
        for (Target target : targets) {
            if (target.getYear() == year) return target;
        }
        return null;
    }

    private static Target target(JsonNode entry) {
        if (entry == null || !entry.isObject()) return null;
        JsonNode year = entry.get("year");
        if (year == null || !year.canConvertToInt()) return null;
        JsonNode mode = entry.get("mode");
        JsonNode baseYear = entry.get("baseYear");
        return new Target(year.asInt(), mode != null && mode.isTextual() ? mode.asText().trim().toUpperCase(Locale.ROOT) : null,
                baseYear != null && baseYear.canConvertToInt() ? baseYear.asInt() : null,
                number(entry.get("percent")), number(entry.get("value")));
    }

    private static Double number(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isNumber()) return node.asDouble();
        if (node.isTextual()) {
            try {
                return Double.parseDouble(node.asText().trim().replace(',', '.'));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static JsonNode read(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonNode array(JsonNode root) {
        if (root == null) return null;
        if (root.isArray()) return root;
        JsonNode list = root.get(KEY_TARGETS);
        return list != null && list.isArray() ? list : null;
    }

    // ---------------------------------------------------------------- validate and write

    /**
     * Checks the list sent by a client: year 2000–2100, one entry per year, mode REDUCTION or ABSOLUTE, percent
     * −100…100 (REDUCTION), value ≥ 0 (ABSOLUTE), baseYear before the year (required for REDUCTION).
     *
     * @return the problems, empty if valid
     */
    public static List<String> validate(JsonNode targets) {
        List<String> messages = new ArrayList<>();
        if (targets == null || !targets.isArray()) {
            messages.add("targets must be a list");
            return messages;
        }
        Set<Integer> years = new HashSet<>();
        int index = 0;
        for (JsonNode entry : targets) {
            index++;
            String where = "Target " + index;
            if (entry == null || !entry.isObject()) {
                messages.add(where + ": not an object");
                continue;
            }
            JsonNode yearNode = entry.get("year");
            Integer year = yearNode != null && yearNode.isIntegralNumber() ? yearNode.asInt() : null;
            if (year == null || year < MIN_YEAR || year > MAX_YEAR) {
                messages.add(where + ": year must be " + MIN_YEAR + " to " + MAX_YEAR);
            } else {
                where = "Target " + year;
                if (!years.add(year)) messages.add(where + ": only one target per year");
            }
            JsonNode modeNode = entry.get("mode");
            String mode = modeNode != null && modeNode.isTextual() ? modeNode.asText().trim().toUpperCase(Locale.ROOT) : null;
            JsonNode baseNode = entry.get("baseYear");
            boolean hasBase = baseNode != null && !baseNode.isNull();
            Integer baseYear = hasBase && baseNode.isIntegralNumber() ? baseNode.asInt() : null;
            if (hasBase && baseYear == null) messages.add(where + ": baseYear must be a year");
            if (baseYear != null && year != null && baseYear >= year) messages.add(where + ": baseYear must be before the year");
            if (baseYear != null && baseYear < MIN_YEAR) messages.add(where + ": baseYear must be " + MIN_YEAR + " or later");
            if (MODE_REDUCTION.equals(mode)) {
                if (!hasBase) messages.add(where + ": baseYear missing");
                JsonNode percent = entry.get("percent");
                if (percent == null || !percent.isNumber()) {
                    messages.add(where + ": percent missing");
                } else if (percent.asDouble() < -100 || percent.asDouble() > 100 || !Double.isFinite(percent.asDouble())) {
                    messages.add(where + ": percent must be -100 to 100");
                }
            } else if (MODE_ABSOLUTE.equals(mode)) {
                JsonNode value = entry.get("value");
                if (value == null || !value.isNumber()) {
                    messages.add(where + ": value missing");
                } else if (value.asDouble() < 0 || !Double.isFinite(value.asDouble())) {
                    messages.add(where + ": value must be 0 or more");
                }
            } else {
                messages.add(where + ": mode must be " + MODE_REDUCTION + " or " + MODE_ABSOLUTE);
            }
        }
        return messages;
    }

    /**
     * The JSON to store: the new list (sorted by year) with the unknown keys of the stored document and of the stored
     * entry of the same year kept (an unknown key sent by the client wins).
     *
     * @param stored  the stored JSON, may be null or unreadable
     * @param targets the validated list ({@link #validate(JsonNode)})
     */
    public static String write(String stored, JsonNode targets) {
        JsonNode old = read(stored);
        ObjectNode root = old != null && old.isObject() ? ((ObjectNode) old).deepCopy() : MAPPER.createObjectNode();
        Map<Integer, ObjectNode> oldEntries = new HashMap<>();
        JsonNode oldList = array(old);
        if (oldList != null) {
            for (JsonNode entry : oldList) {
                if (entry != null && entry.isObject() && entry.has("year") && entry.get("year").canConvertToInt()) {
                    oldEntries.put(entry.get("year").asInt(), (ObjectNode) entry);
                }
            }
        }
        List<ObjectNode> entries = new ArrayList<>();
        for (JsonNode entry : targets) {
            int year = entry.get("year").asInt();
            ObjectNode merged = MAPPER.createObjectNode();
            ObjectNode before = oldEntries.get(year);
            if (before != null) {
                Iterator<Map.Entry<String, JsonNode>> it = before.fields();
                while (it.hasNext()) {
                    Map.Entry<String, JsonNode> field = it.next();
                    if (!KNOWN_KEYS.contains(field.getKey())) merged.set(field.getKey(), field.getValue());
                }
            }
            Iterator<Map.Entry<String, JsonNode>> it = entry.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> field = it.next();
                if (field.getValue() == null || field.getValue().isNull()) continue;
                if ("mode".equals(field.getKey())) {
                    merged.put("mode", field.getValue().asText().trim().toUpperCase(Locale.ROOT));
                } else {
                    merged.set(field.getKey(), field.getValue());
                }
            }
            /* keys of the other mode are not stored */
            if (MODE_ABSOLUTE.equals(merged.path("mode").asText())) merged.remove("percent");
            if (MODE_REDUCTION.equals(merged.path("mode").asText())) merged.remove("value");
            entries.add(merged);
        }
        entries.sort(Comparator.comparingInt(e -> e.get("year").asInt()));
        ArrayNode list = MAPPER.createArrayNode();
        entries.forEach(list::add);
        root.set(KEY_TARGETS, list);
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** @return the stored list as JSON for an answer (entries with all keys), an empty array if none */
    public static JsonNode list(String stored) {
        JsonNode list = array(read(stored));
        return list != null ? list.deepCopy() : MAPPER.createArrayNode();
    }

    // ---------------------------------------------------------------- monthly spread

    /**
     * Spreads a year target over the months.
     *
     * @param yearTarget the target of the year
     * @param year       the target year (days of the months)
     * @param baseMonths the 12 monthly totals of the base year, an entry null if the month is not complete; null if
     *                   there is no base year
     * @return 12 monthly targets: by the profile of the base year if it has 12 complete months and a total other than
     * 0, else by days of the month
     */
    public static double[] monthly(double yearTarget, int year, Double[] baseMonths) {
        double[] result = new double[12];
        double total = 0;
        boolean complete = baseMonths != null && baseMonths.length == 12;
        if (complete) {
            for (Double month : baseMonths) {
                if (month == null || !Double.isFinite(month)) {
                    complete = false;
                    break;
                }
                total += month;
            }
        }
        if (complete && total != 0) {
            for (int m = 0; m < 12; m++) result[m] = yearTarget * baseMonths[m] / total;
            return result;
        }
        int days = new LocalDate(year, 12, 31).getDayOfYear();
        for (int m = 0; m < 12; m++) {
            int monthDays = new LocalDate(year, m + 1, 1).dayOfMonth().getMaximumValue();
            result[m] = yearTarget * monthDays / days;
        }
        return result;
    }

    /**
     * Reduction target per month against an incomplete base year: only the months with a base value get a target
     * (base month × (1 − percent / 100)); a yearly target from a few months would not mean anything.
     *
     * @return 12 months, null where the base year has no value
     */
    public static Double[] monthlyReduction(Double[] baseMonths, double percent) {
        Double[] result = new Double[12];
        for (int m = 0; m < 12; m++) {
            Double base = baseMonths != null && m < baseMonths.length ? baseMonths[m] : null;
            result[m] = base != null && Double.isFinite(base) ? base * (1 - percent / 100d) : null;
        }
        return result;
    }

    /** @return the sum of 12 monthly totals, null if one is missing */
    public static Double completeTotal(Double[] months) {
        if (months == null || months.length != 12) return null;
        double total = 0;
        for (Double month : months) {
            if (month == null) return null;
            total += month;
        }
        return total;
    }
}
