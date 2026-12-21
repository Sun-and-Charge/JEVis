/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.invoice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Calorific value (Brennwert, kWh/m³) and state number (Zustandszahl) of a gas invoice: read from the header notes and
 * the line texts, valid from the start of the line's billing period (else the invoice's), stored as JSON in the
 * invoice attribute "Gas Factors" (docs/ENERGY-INVOICES.md "Gas factors").
 */
public final class GasFactors {

    public static final String ATTRIBUTE = "Gas Factors";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public enum Kind {
        /** kWh/m³ */
        CALORIFIC_VALUE(8, 13, "(?iu)(abrechnungs)?brennwert\\b|calorific value\\b|\\bH\\s?s(,\\s?eff)?\\b"),
        STATE_NUMBER(0.80, 1.00, "(?iu)zustandszahl\\b|state number\\b|\\bz-?zahl\\b");

        /** plausible range, both inclusive */
        public final double min;
        public final double max;
        final Pattern label;

        Kind(double min, double max, String label) {
            this.min = min;
            this.max = max;
            this.label = Pattern.compile(label);
        }

        public boolean plausible(BigDecimal value) {
            return value != null && value.doubleValue() >= min && value.doubleValue() <= max;
        }
    }

    /** one factor of the invoice */
    public static final class Factor {
        public final Kind kind;
        public final BigDecimal value;
        /** first day it applies (start of the billing period of the line or the invoice), null if unknown */
        public final LocalDate from;
        public final LocalDate to;

        public Factor(Kind kind, BigDecimal value, LocalDate from, LocalDate to) {
            this.kind = kind;
            this.value = value;
            this.from = from;
            this.to = to;
        }
    }

    /**
     * the label, then at most 40 other characters (no digits, no line break), then the number; not part of a longer
     * number or a date ("ab 01.11.2026" gives nothing)
     */
    private static final String NUMBER = "[^0-9\\n]{0,40}?(?<![0-9.,])(\\d{1,2}(?:[.,]\\d{1,6})?)(?![0-9]|[.,][0-9])";

    private GasFactors() {
    }

    /**
     * @param periodStart billing period of the invoice (lines without an own period)
     * @return the factors, one per kind and start; a kind with different values for the same start is left out and
     * named in {@code warnings}
     */
    public static List<Factor> read(EInvoice invoice, LocalDate periodStart, LocalDate periodEnd, List<String> warnings) {
        Map<String, Factor> found = new LinkedHashMap<>();
        Map<String, Boolean> conflict = new LinkedHashMap<>();
        for (String text : invoice.notes) add(found, conflict, text, periodStart, periodEnd);
        for (EInvoice.Line line : invoice.lines) {
            LocalDate from = line.periodStart != null ? line.periodStart : periodStart;
            LocalDate to = line.periodStart != null ? line.periodEnd : periodEnd;
            add(found, conflict, line.name, from, to);
            add(found, conflict, line.description, from, to);
            for (String text : line.texts) add(found, conflict, text, from, to);
        }
        List<Factor> result = new ArrayList<>();
        for (Map.Entry<String, Factor> entry : found.entrySet()) {
            if (Boolean.TRUE.equals(conflict.get(entry.getKey()))) {
                if (warnings != null) {
                    warnings.add("The invoice names different values for the " + entry.getValue().kind.name().toLowerCase(Locale.ROOT)
                            .replace('_', ' ') + " from " + entry.getValue().from + "; it is not taken over.");
                }
                continue;
            }
            result.add(entry.getValue());
        }
        return result;
    }

    private static void add(Map<String, Factor> found, Map<String, Boolean> conflict, String text, LocalDate from, LocalDate to) {
        if (text == null || text.isEmpty()) return;
        for (Kind kind : Kind.values()) {
            Matcher matcher = Pattern.compile("(?:" + kind.label.pattern() + ")" + NUMBER).matcher(text);
            while (matcher.find()) {
                BigDecimal value = number(matcher.group(matcher.groupCount()));
                if (value == null) continue;
                String key = kind + "@" + from;
                Factor existing = found.get(key);
                if (existing == null) {
                    found.put(key, new Factor(kind, value, from, to));
                } else if (existing.value.compareTo(value) != 0) {
                    conflict.put(key, true);
                }
            }
        }
    }

    /** "11,234" and "11.234" (a decimal separator, the values are small) */
    static BigDecimal number(String text) {
        try {
            return new BigDecimal(text.replace(',', '.')).stripTrailingZeros();
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String toJson(List<Factor> factors) {
        ArrayNode array = MAPPER.createArrayNode();
        for (Factor factor : factors) {
            ObjectNode node = array.addObject();
            node.put("kind", factor.kind.name());
            node.put("value", factor.value.toPlainString());
            if (factor.from != null) node.put("from", factor.from.toString());
            if (factor.to != null) node.put("to", factor.to.toString());
        }
        return array.toString();
    }

    /** @return the factors of the attribute value, empty if there are none or it cannot be read */
    public static List<Factor> fromJson(String json) {
        List<Factor> result = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return result;
        try {
            for (JsonNode node : MAPPER.readTree(json)) {
                Kind kind = Kind.valueOf(node.path("kind").asText());
                BigDecimal value = number(node.path("value").asText());
                if (value == null) continue;
                result.add(new Factor(kind, value, date(node.path("from").asText(null)), date(node.path("to").asText(null))));
            }
        } catch (Exception e) {
            return new ArrayList<>();
        }
        return result;
    }

    private static LocalDate date(String text) {
        return text == null || text.isEmpty() ? null : LocalDate.parse(text);
    }
}
