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
package org.jevis.commons.dataprocessing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Marks of a clean or aggregated value read from its note (R12, docs/DATA-PROCESSING.md "Readings split
 * day-exactly"): the share of the value that is estimated (distributed from readings, gap filling, replacement) and
 * the kinds of marks, with a readable text in German or English. The single place that understands note tokens for
 * the web service, the Control Center and JEReport.
 */
public final class ValueMarks {

    public static final String KIND_SPLIT = "split";
    public static final String KIND_GAP = "gap";
    public static final String KIND_LIMIT = "limit";
    public static final String KIND_DELTA = "delta";
    public static final String KIND_USER = "user";
    public static final String KIND_EXCHANGE = "exchange";
    public static final String KIND_FORECAST = "forecast";

    /** token of a meter exchange inside the period */
    public static final String TOKEN_EXCHANGE = "mx";
    /** weighting of a split: by the reference row, or linear because the reference had no values */
    public static final char WEIGHTED = 'w';
    public static final char LINEAR_FALLBACK = 'l';

    public static final ValueMarks NONE = new ValueMarks(0, Collections.emptySet(), Collections.emptyList(), null, null, Collections.emptyMap());
    /** token of the sources of a merged value (R07): {@code src(A)} or {@code src(A:72,B:28)}; aggregated {@code srcs(…)} */
    public static final String TOKEN_SOURCE = "src";
    public static final String TOKEN_SOURCES = "srcs";

    private final double estimatedShare;
    private final Set<String> kinds;
    /** readable parts (kind + detail) in the order found */
    private final List<String[]> parts;
    /** split weighting: 'w', 'l' or null */
    private final Character weighting;
    /** aggregated share from an est(...) token, or null */
    private final Double aggregated;
    /** source key → share 0..1 of a merged value (R07), in the order found; empty when not merged */
    private final Map<String, Double> sources;

    private ValueMarks(double estimatedShare, Set<String> kinds, List<String[]> parts, Character weighting, Double aggregated,
                       Map<String, Double> sources) {
        this.estimatedShare = estimatedShare;
        this.kinds = kinds;
        this.parts = parts;
        this.weighting = weighting;
        this.aggregated = aggregated;
        this.sources = sources;
    }

    /** @return source key → share 0..1 of a merged value (R07, docs/CANONICAL-SERIES.md); empty when not merged */
    public Map<String, Double> getSources() {
        return Collections.unmodifiableMap(sources);
    }

    /** @return 0..1, the share of the value that is estimated */
    public double getEstimatedShare() {
        return estimatedShare;
    }

    /** @return the kinds of marks in the order found ({@link #KIND_SPLIT}, ...) */
    public Set<String> getKinds() {
        return Collections.unmodifiableSet(kinds);
    }

    public boolean isEmpty() {
        return kinds.isEmpty() && sources.isEmpty();
    }

    public boolean isEstimated() {
        return estimatedShare > 0;
    }

    /**
     * @return the estimated share comes only from values distributed from meter readings (kind split, maybe with a
     * meter exchange), no value was filled or replaced: shown as "verteilt" / "distributed" instead of "geschätzt"
     */
    public boolean isDistributedOnly() {
        return isDistributedOnly(kinds);
    }

    /** @see #isDistributedOnly() */
    public static boolean isDistributedOnly(Collection<String> kinds) {
        if (kinds == null || !kinds.contains(KIND_SPLIT)) return false;
        for (String kind : kinds) {
            if (!KIND_SPLIT.equals(kind) && !KIND_EXCHANGE.equals(kind)) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------ tokens

    /** the token of a split value: {@code split(38)}, {@code split(38,w)}, {@code split(38,l)} */
    public static String splitToken(double share, Character weighting) {
        long percent = percent(share);
        return "split(" + percent + (weighting != null ? "," + weighting : "") + ")";
    }

    /** the token of an aggregated value: {@code est(38,split,gap)}; null when nothing is marked */
    public static String estToken(double share, Collection<String> kinds) {
        if (kinds == null || kinds.isEmpty()) return null;
        StringBuilder s = new StringBuilder("est(").append(percent(share));
        for (String kind : kinds) s.append(',').append(kind);
        return s.append(')').toString();
    }

    /** appends a token to a note (comma separated like the other clean notes) */
    public static String append(String note, String token) {
        if (token == null || token.isEmpty()) return note;
        return note == null || note.isEmpty() ? token : note + "," + token;
    }

    private static long percent(double share) {
        double clamped = Math.max(0, Math.min(1, share));
        long percent = Math.round(clamped * 100);
        /* a tiny share is still a share: 0.3 % shows as 1 %, not as "nothing" */
        if (percent == 0 && clamped > 0) percent = 1;
        return percent;
    }

    /** splits a note into tokens at commas outside parentheses */
    static List<String> tokens(String note) {
        List<String> result = new ArrayList<>();
        if (note == null || note.isEmpty()) return result;
        int depth = 0;
        StringBuilder current = new StringBuilder();
        for (char c : note.toCharArray()) {
            if (c == '(') depth++;
            if (c == ')' && depth > 0) depth--;
            if (c == ',' && depth == 0) {
                if (current.length() > 0) result.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) result.add(current.toString().trim());
        return result;
    }

    private static String inner(String token) {
        int open = token.indexOf('('), close = token.lastIndexOf(')');
        return open >= 0 && close > open ? token.substring(open + 1, close) : "";
    }

    // ------------------------------------------------------------------------------------------------ parse

    /** the marks of a note; {@link #NONE} when it has none */
    public static ValueMarks of(String note) {
        if (note == null || note.isEmpty()) return NONE;
        double share = 0;
        Set<String> kinds = new LinkedHashSet<>();
        List<String[]> parts = new ArrayList<>();
        Character weighting = null;
        Double aggregated = null;
        Map<String, Double> sources = new LinkedHashMap<>();
        for (String token : tokens(note)) {
            String lower = token.toLowerCase(Locale.ROOT);
            if (lower.startsWith(TOKEN_SOURCE + "(") || lower.startsWith(TOKEN_SOURCES + "(")) {
                parseSources(inner(token), sources);
            } else if (lower.startsWith("est(")) {
                String[] args = inner(token).split(",");
                try {
                    aggregated = Double.parseDouble(args[0].trim()) / 100d;
                } catch (NumberFormatException e) {
                    continue;
                }
                for (int i = 1; i < args.length; i++) {
                    String kind = args[i].trim();
                    if (!kind.isEmpty() && kinds.add(kind)) parts.add(new String[]{kind, null});
                }
            } else if (lower.startsWith("split(")) {
                String[] args = inner(token).split(",");
                double p;
                try {
                    p = Double.parseDouble(args[0].trim()) / 100d;
                } catch (NumberFormatException e) {
                    continue;
                }
                if (args.length > 1 && !args[1].trim().isEmpty()) weighting = args[1].trim().charAt(0);
                if (p > 0) {
                    share = Math.max(share, p);
                    if (kinds.add(KIND_SPLIT)) parts.add(new String[]{KIND_SPLIT, args[0].trim()});
                }
            } else if (lower.equals(TOKEN_EXCHANGE)) {
                if (kinds.add(KIND_EXCHANGE)) parts.add(new String[]{KIND_EXCHANGE, null});
            } else if (lower.startsWith("gap(")) {
                share = 1;
                if (kinds.add(KIND_GAP)) parts.add(new String[]{KIND_GAP, inner(token)});
            } else if (lower.startsWith("limit(")) {
                String how = inner(token);
                if (!"Step1".equalsIgnoreCase(how)) share = 1;
                if (kinds.add(KIND_LIMIT)) parts.add(new String[]{KIND_LIMIT, how});
            } else if (lower.startsWith("delta(")) {
                String how = inner(token);
                if (!"Step1".equalsIgnoreCase(how)) share = 1;
                if (kinds.add(KIND_DELTA)) parts.add(new String[]{KIND_DELTA, how});
            } else if (lower.equals("uservalue")) {
                if (kinds.add(KIND_USER)) parts.add(new String[]{KIND_USER, null});
            } else if (lower.startsWith("forecast")) {
                share = 1;
                if (kinds.add(KIND_FORECAST)) parts.add(new String[]{KIND_FORECAST, null});
            }
        }
        if (aggregated != null) share = Math.max(0, Math.min(1, aggregated));
        if (kinds.isEmpty() && sources.isEmpty()) return NONE;
        return new ValueMarks(share, kinds, parts, weighting, aggregated, sources);
    }

    /** {@code A} or {@code A:72,B:28} into key → share 0..1 (a single key without share = 1) */
    private static void parseSources(String inner, Map<String, Double> sources) {
        String[] entries = inner.split(",");
        for (String entry : entries) {
            String e = entry.trim();
            if (e.isEmpty()) continue;
            int colon = e.lastIndexOf(':');
            String key = colon > 0 ? e.substring(0, colon).trim() : e;
            double share = 1;
            if (colon > 0) {
                try {
                    share = Double.parseDouble(e.substring(colon + 1).trim()) / 100d;
                } catch (NumberFormatException ex) {
                    continue;
                }
            } else if (entries.length > 1) {
                share = 1d / entries.length;
            }
            sources.merge(key, share, Double::sum);
        }
    }

    /** {@code srcs(A:72,B:28)} of these marks (aggregated notes); null when not merged */
    public String toSourceToken() {
        if (sources.isEmpty()) return null;
        StringBuilder sb = new StringBuilder(TOKEN_SOURCES).append('(');
        int i = 0;
        for (Map.Entry<String, Double> e : sources.entrySet()) {
            if (i++ > 0) sb.append(',');
            sb.append(e.getKey()).append(':').append(Math.round(Math.max(0, Math.min(1, e.getValue())) * 100));
        }
        return sb.append(')').toString();
    }

    /**
     * The marks of an aggregated value: the estimated share weighted by the absolute values (the plain mean of the
     * shares when all values are 0), the kinds of all parts.
     *
     * @param values the values of the parts (null entries count as 0)
     * @param marks  the marks of the parts, same order
     */
    public static ValueMarks combine(List<Double> values, List<ValueMarks> marks) {
        Set<String> kinds = new LinkedHashSet<>();
        Map<String, Double> sourceWeight = new LinkedHashMap<>();
        double weighted = 0, total = 0, plain = 0;
        int count = 0;
        for (int i = 0; i < marks.size(); i++) {
            ValueMarks m = marks.get(i) != null ? marks.get(i) : NONE;
            double v = values != null && i < values.size() && values.get(i) != null ? Math.abs(values.get(i)) : 0;
            kinds.addAll(m.kinds);
            for (Map.Entry<String, Double> e : m.sources.entrySet()) sourceWeight.merge(e.getKey(), (v > 0 ? v : 1e-12) * e.getValue(), Double::sum);
            weighted += v * m.estimatedShare;
            total += v;
            plain += m.estimatedShare;
            count++;
        }
        if (kinds.isEmpty() && sourceWeight.isEmpty()) return NONE;
        double share = total > 0 ? weighted / total : count > 0 ? plain / count : 0;
        List<String[]> parts = new ArrayList<>();
        for (String kind : kinds) parts.add(new String[]{kind, null});
        Map<String, Double> sources = new LinkedHashMap<>();
        double sw = 0;
        for (double x : sourceWeight.values()) sw += x;
        for (Map.Entry<String, Double> e : sourceWeight.entrySet()) sources.put(e.getKey(), sw > 0 ? e.getValue() / sw : 0);
        return new ValueMarks(share, kinds, parts, null, kinds.isEmpty() ? null : share, sources);
    }

    /** the est(...) token of these marks (for aggregated notes); null when unmarked */
    public String toEstToken() {
        return estToken(estimatedShare, kinds);
    }

    // ------------------------------------------------------------------------------------------------ text

    /** a readable text, parts joined with "; " ("de" German, else English); empty when unmarked */
    public String text(String language) {
        return text(language, null);
    }

    /**
     * @param labels source key → readable name (from the merge definition); null or missing keys show the key
     */
    public String text(String language, Map<String, String> labels) {
        boolean de = language != null && language.toLowerCase(Locale.ROOT).startsWith("de");
        List<String> texts = new ArrayList<>();
        String sourceText = sourceText(de, labels);
        if (sourceText != null) texts.add(sourceText);
        if (aggregated != null) {
            boolean distributed = isDistributedOnly();
            List<String> names = new ArrayList<>();
            for (String kind : kinds) {
                /* only distributed: the head says it already, only the other kinds (meter exchange) are named */
                if (!(distributed && KIND_SPLIT.equals(kind))) names.add(kindName(kind, de));
            }
            String head = de ? percent(estimatedShare) + " % geschätzt" : percent(estimatedShare) + " % estimated";
            if (distributed) head = !sources.isEmpty()
                    ? (de ? percent(estimatedShare) + " % aus längerem Zeitraum verteilt" : percent(estimatedShare) + " % spread from a longer period")
                    : (de ? percent(estimatedShare) + " % aus Ablesungen verteilt" : percent(estimatedShare) + " % distributed from meter readings");
            if (estimatedShare <= 0) head = de ? "markiert" : "marked";
            texts.add(head + (names.isEmpty() ? "" : " (" + String.join(", ", names) + ")"));
            return String.join("; ", texts);
        }
        for (String[] part : parts) {
            texts.add(partText(part[0], part[1], de));
        }
        return String.join("; ", texts);
    }

    private String sourceText(boolean de, Map<String, String> labels) {
        if (sources.isEmpty()) return null;
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, Double> e : sources.entrySet()) {
            String name = labels != null && labels.get(e.getKey()) != null ? labels.get(e.getKey()) : e.getKey();
            names.add(sources.size() == 1 ? name : name + " " + Math.round(e.getValue() * 100) + " %");
        }
        return (de ? "Quelle: " : "Source: ") + String.join(", ", names);
    }

    private String partText(String kind, String detail, boolean de) {
        switch (kind) {
            case KIND_SPLIT: {
                /* R07: in a merged series the value comes from a longer period (reading, monthly value, invoice) */
                String base = !sources.isEmpty()
                        ? (de ? detail + " % aus längerem Zeitraum verteilt" : detail + " % spread from a longer period")
                        : (de ? detail + " % aus Ablesungen verteilt" : detail + " % distributed from meter readings");
                if (weighting != null && weighting == WEIGHTED) base += de ? " (gewichtet)" : " (weighted)";
                if (weighting != null && weighting == LINEAR_FALLBACK) base += de ? " (linear, Referenz ohne Werte)" : " (linear, reference without values)";
                return base;
            }
            case KIND_GAP:
                return (de ? "Lücke gefüllt" : "Gap filled") + method(detail, de);
            case KIND_LIMIT:
                return "Step1".equalsIgnoreCase(detail)
                        ? (de ? "Grenzwert überschritten" : "Limit exceeded")
                        : (de ? "Grenzwert überschritten, ersetzt" : "Limit exceeded, replaced") + method(detail, de);
            case KIND_DELTA:
                return "Step1".equalsIgnoreCase(detail)
                        ? (de ? "Sprung erkannt" : "Jump detected")
                        : (de ? "Sprung ersetzt" : "Jump replaced") + method(detail, de);
            case KIND_USER:
                return de ? "Manuell geänderter Wert" : "Value changed by hand";
            case KIND_EXCHANGE:
                return de ? "Zählerwechsel im Zeitraum" : "Meter exchange in the period";
            case KIND_FORECAST:
                return de ? "Prognosewert" : "Forecast value";
            default:
                return kind;
        }
    }

    private static String method(String detail, boolean de) {
        if (detail == null || detail.isEmpty()) return "";
        String name;
        switch (detail.toLowerCase(Locale.ROOT)) {
            case "interpolation":
                name = de ? "Interpolation" : "interpolation";
                break;
            case "default":
                name = de ? "Vorgabewert" : "default value";
                break;
            case "static":
                name = de ? "statischer Wert" : "static value";
                break;
            case "average":
                name = de ? "Mittelwert" : "average";
                break;
            case "median":
                name = "Median";
                break;
            case "minimum":
                name = "Minimum";
                break;
            case "maximum":
                name = "Maximum";
                break;
            default:
                name = detail;
        }
        return " (" + name + ")";
    }

    private static String kindName(String kind, boolean de) {
        switch (kind) {
            case KIND_SPLIT:
                return de ? "aus Ablesungen verteilt" : "distributed from meter readings";
            case KIND_GAP:
                return de ? "Lücke gefüllt" : "gap filled";
            case KIND_LIMIT:
                return de ? "Grenzwert" : "limit";
            case KIND_DELTA:
                return de ? "Sprung" : "jump";
            case KIND_USER:
                return de ? "manuell" : "by hand";
            case KIND_EXCHANGE:
                return de ? "Zählerwechsel" : "meter exchange";
            case KIND_FORECAST:
                return de ? "Prognose" : "forecast";
            default:
                return kind;
        }
    }

    /** {est, kinds, text} for JSON answers; null when unmarked */
    public Map<String, Object> toJson(String language) {
        return toJson(language, null);
    }

    /** as {@link #toJson(String)} with readable source names; adds {@code sources: [{key, share}]} when merged */
    public Map<String, Object> toJson(String language, Map<String, String> labels) {
        if (isEmpty()) return null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("est", Math.round(estimatedShare * 1000) / 1000d);
        json.put("kinds", new ArrayList<>(kinds));
        json.put("text", text(language, labels));
        if (!sources.isEmpty()) {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Map.Entry<String, Double> e : sources.entrySet()) {
                Map<String, Object> src = new LinkedHashMap<>();
                src.put("key", e.getKey());
                if (labels != null && labels.get(e.getKey()) != null) src.put("label", labels.get(e.getKey()));
                src.put("share", Math.round(e.getValue() * 1000) / 1000d);
                list.add(src);
            }
            json.put("sources", list);
        }
        return json;
    }
}
