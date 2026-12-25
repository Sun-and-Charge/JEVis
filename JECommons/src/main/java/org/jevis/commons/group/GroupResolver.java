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
package org.jevis.commons.group;

import java.util.*;

/**
 * Resolves the members of an object group (tender point R19, part 2) to the rows its sum row adds up: a ROW member is
 * the row itself (its clean data), an OBJECT member contributes its counted rows ("Counts to Total") of the group's
 * medium, as the scope sums of the target comparison (R17). A row reached twice counts once; every row must convert to
 * the group's unit (energy Wh…GWh, volume l/m³, mass g/kg/t).
 */
public final class GroupResolver {

    public static final String ROW = "ROW";
    public static final String OBJECT = "OBJECT";
    /** problems: the group cannot be saved */
    public static final String UNITS = "UNITS", NO_MEDIUM = "NO_MEDIUM", EMPTY = "EMPTY";
    /** notes: shown, saving allowed */
    public static final String DUPLICATE = "DUPLICATE", NESTED = "NESTED", NOT_FOUND = "NOT_FOUND";
    public static final int MAX_MEMBERS = 200;

    private GroupResolver() {
    }

    /** one member of the definition */
    public static final class Member {
        public final long id;
        public final String kind;

        public Member(long id, String kind) {
            this.id = id;
            this.kind = kind;
        }
    }

    /** a row a member can contribute */
    public static final class Candidate {
        /** the clean data row (the row the sum reads) */
        public final long id;
        public final String name;
        /** medium name (DataMedium), null if none */
        public final String medium;
        public final String unit;
        public final boolean counts;
        /** a counted row above or below another counted row of the same medium */
        public final boolean nested;

        public Candidate(long id, String name, String medium, String unit, boolean counts, boolean nested) {
            this.id = id;
            this.name = name;
            this.medium = medium;
            this.unit = unit;
            this.counts = counts;
            this.nested = nested;
        }
    }

    /** the objects the resolver reads */
    public interface Tree {
        /** the row of a ROW member (data row → its clean data), null if missing or not readable */
        Candidate row(long id);

        /** the consumption rows at or below an object, null if the object is missing or not readable */
        List<Candidate> below(long id);
    }

    /** a resolved row with its unit factor and the members it came from */
    public static final class Resolved {
        public final Candidate row;
        /** multiply the row's values by this to get the group's unit */
        public final Double factor;
        public final List<Long> members = new ArrayList<>();

        Resolved(Candidate row, Double factor) {
            this.row = row;
            this.factor = factor;
        }
    }

    /** a note or problem with the row or member it is about */
    public static final class Note {
        public final String code;
        public final Long rowId;
        public final Long memberId;

        Note(String code, Long rowId, Long memberId) {
            this.code = code;
            this.rowId = rowId;
            this.memberId = memberId;
        }
    }

    public static final class Result {
        public final List<Resolved> rows = new ArrayList<>();
        public final List<Note> problems = new ArrayList<>();
        public final List<Note> notes = new ArrayList<>();
        /** the units of the rows, sorted */
        public final SortedSet<String> units = new TreeSet<>();
        /** the group's unit (given, else the unit of the first row) */
        public String unit;

        public boolean ok() {
            return problems.isEmpty();
        }

        public List<Long> ids() {
            List<Long> ids = new ArrayList<>();
            for (Resolved r : rows) ids.add(r.row.id);
            return ids;
        }

        boolean hasProblem(String code) {
            for (Note n : problems) if (n.code.equals(code)) return true;
            return false;
        }
    }

    /**
     * @param medium the group's medium (required with an OBJECT member)
     * @param unit   the group's unit, null = the unit of the first row
     */
    public static Result resolve(List<Member> members, String medium, String unit, Tree tree) {
        Result result = new Result();
        if (members == null || members.isEmpty()) {
            result.problems.add(new Note(EMPTY, null, null));
            return result;
        }
        boolean anyObject = false;
        for (Member m : members) anyObject |= OBJECT.equals(m.kind);
        if (anyObject && (medium == null || medium.trim().isEmpty())) result.problems.add(new Note(NO_MEDIUM, null, null));
        Map<Long, Resolved> byId = new LinkedHashMap<>();
        for (Member m : members) {
            List<Candidate> found = new ArrayList<>();
            if (ROW.equals(m.kind)) {
                Candidate row = tree.row(m.id);
                if (row == null) {
                    result.notes.add(new Note(NOT_FOUND, null, m.id));
                    continue;
                }
                found.add(row);
            } else {
                List<Candidate> below = tree.below(m.id);
                if (below == null) {
                    result.notes.add(new Note(NOT_FOUND, null, m.id));
                    continue;
                }
                if (medium == null) continue;
                for (Candidate c : below) {
                    if (c.counts && medium.equalsIgnoreCase(String.valueOf(c.medium))) found.add(c);
                }
            }
            for (Candidate c : found) {
                Resolved existing = byId.get(c.id);
                if (existing != null) {
                    if (!existing.members.contains(m.id)) existing.members.add(m.id);
                    if (result.notes.stream().noneMatch(n -> DUPLICATE.equals(n.code) && Objects.equals(n.rowId, c.id))) {
                        result.notes.add(new Note(DUPLICATE, c.id, m.id));
                    }
                    continue;
                }
                Resolved r = new Resolved(c, null);
                r.members.add(m.id);
                byId.put(c.id, r);
                if (c.nested && OBJECT.equals(m.kind)) result.notes.add(new Note(NESTED, c.id, m.id));
            }
        }
        String groupUnit = unit != null && !unit.trim().isEmpty() ? unit.trim() : null;
        for (Resolved r : byId.values()) {
            if (r.row.unit != null) result.units.add(r.row.unit);
            if (groupUnit == null && r.row.unit != null) groupUnit = r.row.unit;
        }
        result.unit = groupUnit;
        boolean unitProblem = false;
        for (Resolved r : byId.values()) {
            Double factor = unitFactor(r.row.unit, groupUnit);
            if (factor == null) unitProblem = true;
            Resolved withFactor = new Resolved(r.row, factor);
            withFactor.members.addAll(r.members);
            result.rows.add(withFactor);
        }
        if (unitProblem) result.problems.add(new Note(UNITS, null, null));
        if (result.rows.isEmpty() && !result.hasProblem(NO_MEDIUM)) result.problems.add(new Note(EMPTY, null, null));
        return result;
    }

    // ---------------------------------------------------------------- units

    private static final Map<String, Object[]> UNITS_BY_LABEL = new HashMap<>();

    static {
        unit("energy", 1e-3, "Wh");
        unit("energy", 1d, "kWh");
        unit("energy", 1e3, "MWh");
        unit("energy", 1e6, "GWh");
        unit("volume", 1e-3, "l", "L", "ltr");
        unit("volume", 1d, "m³", "m3", "m^3");
        unit("mass", 1e-3, "g");
        unit("mass", 1d, "kg");
        unit("mass", 1e3, "t");
    }

    private static void unit(String family, double factor, String... labels) {
        for (String label : labels) UNITS_BY_LABEL.put(label.toLowerCase(Locale.ROOT), new Object[]{family, factor});
    }

    private static Object[] unitOf(String label) {
        if (label == null) return null;
        String u = label.replaceAll("\\s+", "").replaceAll("(?i)co(2|₂)(-?eq|e)?", "");
        return UNITS_BY_LABEL.get(u.toLowerCase(Locale.ROOT));
    }

    /** @return the unit family (energy, volume, mass), null if unknown */
    public static String family(String unit) {
        Object[] u = unitOf(unit);
        return u != null ? (String) u[0] : null;
    }

    /**
     * @return the factor that converts values in {@code from} to {@code to}: 1 for the same label (also unknown
     * units), null if they do not convert
     */
    public static Double unitFactor(String from, String to) {
        if (from == null && to == null) return 1d;
        if (from != null && to != null && from.trim().equalsIgnoreCase(to.trim())) return 1d;
        Object[] a = unitOf(from), b = unitOf(to);
        if (a == null || b == null || !a[0].equals(b[0])) return null;
        return (Double) a[1] / (Double) b[1];
    }

    /** the sum expression {@code #{x1}*k1 + … + #{xn}*kn} (factor 1 left out) */
    public static String sumExpression(List<Double> factors) {
        StringBuilder e = new StringBuilder();
        for (int i = 0; i < factors.size(); i++) {
            if (i > 0) e.append(" + ");
            e.append("#{").append(identifier(i)).append('}');
            Double k = factors.get(i);
            if (k != null && k != 1d) e.append(" * ").append(new java.math.BigDecimal(String.valueOf(k)).stripTrailingZeros().toPlainString());
        }
        return e.toString();
    }

    /** identifier of the input of resolved row i (0-based): x1, x2, … */
    public static String identifier(int index) {
        return "x" + (index + 1);
    }

    /** the aggregation periods of the sum row (names of JECalc's AggregationPeriod), finest first */
    public static final List<String> AGGREGATIONS = Collections.unmodifiableList(Arrays.asList("QUARTER_HOURLY", "HOURLY", "DAILY", "MONTHLY"));
    /** the period of the sum row per aggregation */
    public static final List<String> PERIODS = Collections.unmodifiableList(Arrays.asList("PT15M", "PT1H", "P1D", "P1M"));

    /** the period of the sum row of an aggregation, PT15M if unknown */
    public static String period(String aggregation) {
        int i = AGGREGATIONS.indexOf(aggregation);
        return PERIODS.get(Math.max(i, 0));
    }

    /** the coarsest of the periods (ISO periods of the rows) as aggregation, at least QUARTER_HOURLY */
    public static String defaultAggregation(Collection<String> periods) {
        int best = 0;
        for (String p : periods) {
            if (p == null) continue;
            String q = p.trim().toUpperCase(Locale.ROOT);
            int rank;
            if (q.equals("P1M") || q.equals("P3M") || q.equals("P1Y") || q.startsWith("P1M")) rank = 3;
            else if (q.equals("P1D") || q.equals("P1W") || q.endsWith("D") && !q.contains("T")) rank = 2;
            else if (q.equals("PT1H") || q.equals("PT60M")) rank = 1;
            else rank = 0;
            best = Math.max(best, rank);
        }
        return AGGREGATIONS.get(best);
    }
}
