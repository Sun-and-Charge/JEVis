/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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
package org.jevis.commons.dataprocessing.merge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.joda.time.LocalDate;
import org.joda.time.Period;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The JSON "Definition" of a Series Merge (R07, docs/CANONICAL-SERIES.md section 2): target period and unit, first day,
 * sources in priority order.
 */
public final class SeriesMergeDefinition {

    public static final String CLASS_NAME = "Series Merge";
    public static final String ATTRIBUTE_DEFINITION = "Definition";
    public static final String ATTRIBUTE_ENABLED = "Enabled";
    public static final String ATTRIBUTE_STATUS = "Status";
    public static final String ATTRIBUTE_WAIT_TIME = "Wait Time";
    public static final int DEFAULT_WAIT_HOURS = 48;
    /** status written when the definition changed: the next run computes the whole series */
    public static final String STATUS_PENDING = "PENDING";
    public static final String TYPE_ROW = "ROW";
    public static final String TYPE_INVOICE = "INVOICE";
    /** allowed target periods */
    public static final List<String> PERIODS = Collections.unmodifiableList(java.util.Arrays.asList("PT15M", "PT1H", "P1D", "P1M"));
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{1,12}");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public String period = "PT15M";
    public String unit;
    public LocalDate start;
    public final List<SourceDef> sources = new ArrayList<>();

    /** a source of the definition */
    public static final class SourceDef {
        public String key;
        public String label;
        public String type = TYPE_ROW;
        public Long row;
        public Long directory;
        public String meterPoint;
        public LocalDate from;
        public LocalDate until;
        public Double factor;

        public boolean isInvoice() {
            return TYPE_INVOICE.equals(type);
        }

        public String label() {
            return label != null && !label.trim().isEmpty() ? label : key;
        }
    }

    /** a definition that cannot be used; {@link #code} is stable for clients */
    public static final class Invalid extends Exception {
        public final String code;

        public Invalid(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    public Period targetPeriod() {
        return Period.parse(period);
    }

    /** key → label of all sources (for the readable source marks) */
    public Map<String, String> labels() {
        Map<String, String> labels = new LinkedHashMap<>();
        for (SourceDef s : sources) labels.put(s.key, s.label());
        return labels;
    }

    public static SeriesMergeDefinition parse(String json) throws Invalid {
        if (json == null || json.trim().isEmpty()) throw new Invalid("definition", "No definition");
        try {
            return of(MAPPER.readTree(json));
        } catch (Invalid e) {
            throw e;
        } catch (Exception e) {
            throw new Invalid("definition", "Definition is not valid JSON: " + e.getMessage());
        }
    }

    public static SeriesMergeDefinition of(JsonNode node) throws Invalid {
        if (node == null || !node.isObject()) throw new Invalid("definition", "Definition must be an object");
        SeriesMergeDefinition d = new SeriesMergeDefinition();
        if (node.hasNonNull("period")) d.period = node.get("period").asText().trim();
        if (!PERIODS.contains(d.period)) throw new Invalid("period", "Period must be one of " + PERIODS);
        if (node.hasNonNull("unit")) d.unit = node.get("unit").asText().trim();
        d.start = date(node, "start");
        JsonNode sources = node.get("sources");
        if (sources == null || !sources.isArray() || sources.size() == 0) throw new Invalid("sources", "At least one source is needed");
        Set<String> keys = new HashSet<>();
        for (JsonNode s : sources) {
            SourceDef def = new SourceDef();
            def.key = text(s, "key");
            if (def.key == null || !KEY.matcher(def.key).matches()) throw new Invalid("key", "Source key must be 1-12 characters A-Z, a-z, 0-9, _ or -: " + def.key);
            if (!keys.add(def.key.toUpperCase(java.util.Locale.ROOT))) throw new Invalid("key", "Duplicate source key " + def.key);
            def.label = text(s, "label");
            String type = text(s, "type");
            def.type = type == null ? TYPE_ROW : type.toUpperCase(java.util.Locale.ROOT);
            if (!TYPE_ROW.equals(def.type) && !TYPE_INVOICE.equals(def.type)) throw new Invalid("type", "Unknown source type " + type);
            if (def.isInvoice()) {
                def.directory = s.hasNonNull("directory") ? s.get("directory").asLong() : null;
                def.meterPoint = text(s, "meterPoint");
                if (def.directory == null || def.meterPoint == null) throw new Invalid("invoice", "Invoice source " + def.key + " needs directory and meterPoint");
            } else {
                def.row = s.hasNonNull("row") ? s.get("row").asLong() : null;
                if (def.row == null) throw new Invalid("row", "Row source " + def.key + " needs a row");
            }
            def.from = date(s, "from");
            def.until = date(s, "until");
            if (def.from != null && def.until != null && !def.until.isAfter(def.from)) throw new Invalid("validity", "Source " + def.key + ": until must be after from");
            if (s.hasNonNull("factor")) {
                def.factor = s.get("factor").asDouble();
                if (def.factor == 0 || Double.isNaN(def.factor)) throw new Invalid("factor", "Source " + def.key + ": factor must not be 0");
            }
            d.sources.add(def);
        }
        return d;
    }

    public String toJson() {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("version", 1);
        node.put("period", period);
        if (unit != null) node.put("unit", unit);
        if (start != null) node.put("start", start.toString());
        ArrayNode list = node.putArray("sources");
        for (SourceDef s : sources) {
            ObjectNode o = list.addObject();
            o.put("key", s.key);
            if (s.label != null) o.put("label", s.label);
            o.put("type", s.type);
            if (s.row != null) o.put("row", s.row);
            if (s.directory != null) o.put("directory", s.directory);
            if (s.meterPoint != null) o.put("meterPoint", s.meterPoint);
            if (s.from != null) o.put("from", s.from.toString());
            if (s.until != null) o.put("until", s.until.toString());
            if (s.factor != null) o.put("factor", s.factor);
        }
        return node.toString();
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) return null;
        String t = v.asText().trim();
        return t.isEmpty() ? null : t;
    }

    private static LocalDate date(JsonNode node, String field) throws Invalid {
        String t = text(node, field);
        if (t == null) return null;
        try {
            return LocalDate.parse(t.length() > 10 ? t.substring(0, 10) : t);
        } catch (IllegalArgumentException e) {
            throw new Invalid("date", "Invalid date in " + field + ": " + t);
        }
    }
}
