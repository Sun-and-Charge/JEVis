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
package org.jevis.commons.allocation;

import java.math.BigDecimal;
import java.util.*;

/**
 * Maths of an allocation by area or percentage (tender point R19, part 1): the share history of the targets from the
 * valid-from samples of the area rows, the 100 % check and the expressions of the stored calculations.
 * <p>
 * Shares are in percent. AREA with a total: share_i = area_i / total, rest = 100 − Σ share_i. AREA without a total:
 * share_i = area_i / Σ areas, no rest. PERCENT: share_i = p_i, rest = 100 − Σ p_i (none when Σ = 100).
 * <p>
 * An area value is valid from its time stamp until the next one (NON_PERIODIC input of JECalc); before its first
 * sample, or with a value ≤ 0, the share of that target is unknown (null).
 */
public final class AllocationShares {

    public static final String AREA = "AREA";
    public static final String PERCENT = "PERCENT";
    /** identifier of the source row in the calculations */
    public static final String SOURCE = "q";
    /** identifier of the total area row in the calculations */
    public static final String TOTAL = "total";
    public static final int MAX_TARGETS = 30;
    public static final int MAX_NAME = 100;
    /** tolerance of the 100 % check (percent) */
    public static final double TOLERANCE = 1e-6;

    private AllocationShares() {
    }

    /** one valid-from step of the share history */
    public static final class Step {
        /** valid from (ms), null for PERCENT (always valid) */
        public final Long validFrom;
        /** share per target in percent, null if unknown at this step */
        public final List<Double> percents;
        /** the rest in percent, null without a rest row or if unknown */
        public final Double rest;

        public Step(Long validFrom, List<Double> percents, Double rest) {
            this.validFrom = validFrom;
            this.percents = Collections.unmodifiableList(new ArrayList<>(percents));
            this.rest = rest;
        }

        /** Σ of the known shares */
        public double sum() {
            double sum = 0;
            for (Double p : percents) if (p != null) sum += p;
            return sum;
        }

        /** whether every target has a share */
        public boolean complete() {
            for (Double p : percents) if (p == null) return false;
            return true;
        }
    }

    /** @return the identifier of the area input of target i (0-based): a1, a2, … */
    public static String areaIdentifier(int index) {
        return "a" + (index + 1);
    }

    /**
     * The share history of an AREA allocation: one step at every time stamp of an area row or the total.
     *
     * @param areas per target the area samples (ms → m²), null or empty if none
     * @param total the total area samples, null without a total
     */
    public static List<Step> areaHistory(List<? extends SortedMap<Long, Double>> areas, SortedMap<Long, Double> total) {
        TreeSet<Long> dates = new TreeSet<>();
        for (SortedMap<Long, Double> area : areas) if (area != null) dates.addAll(area.keySet());
        if (total != null) dates.addAll(total.keySet());
        List<Step> steps = new ArrayList<>();
        for (long date : dates) {
            List<Double> values = new ArrayList<>();
            for (SortedMap<Long, Double> area : areas) values.add(valueAt(area, date));
            List<Double> percents = new ArrayList<>();
            Double rest = null;
            if (total != null) {
                Double t = valueAt(total, date);
                boolean totalKnown = t != null && t > 0;
                for (Double v : values) percents.add(totalKnown && v != null && v > 0 ? v / t * 100d : null);
                if (totalKnown) {
                    double sum = 0;
                    for (Double p : percents) if (p != null) sum += p;
                    rest = 100d - sum;
                }
            } else {
                double sum = 0;
                for (Double v : values) if (v != null && v > 0) sum += v;
                for (Double v : values) percents.add(sum > 0 && v != null && v > 0 ? v / sum * 100d : null);
            }
            Step step = new Step(date, percents, rest);
            /* a step equal to the one before adds nothing */
            if (!steps.isEmpty() && same(steps.get(steps.size() - 1), step)) continue;
            steps.add(step);
        }
        return steps;
    }

    /** the single step of a PERCENT allocation; rest null when the shares add up to 100 % */
    public static List<Step> percentHistory(List<Double> percents) {
        double sum = 0;
        for (Double p : percents) if (p != null) sum += p;
        Double rest = hasRest(PERCENT, false, percents) ? 100d - sum : null;
        return Collections.singletonList(new Step(null, percents, rest));
    }

    /** whether the allocation has a rest row */
    public static boolean hasRest(String basis, boolean withTotal, List<Double> percents) {
        if (AREA.equals(basis)) return withTotal;
        double sum = 0;
        for (Double p : percents) if (p != null) sum += p;
        return sum < 100d - TOLERANCE;
    }

    /** @return the first step whose shares add up to more than 100 %, null if none */
    public static Step over100(List<Step> history) {
        for (Step step : history) if (step.sum() > 100d + TOLERANCE) return step;
        return null;
    }

    /** @return the step valid at the time (the last one at or before it; PERCENT: the only one), null if none */
    public static Step at(List<Step> history, long millis) {
        Step found = null;
        for (Step step : history) {
            if (step.validFrom == null || step.validFrom <= millis) found = step;
            else break;
        }
        return found;
    }

    /** @return the indexes of the targets without a share at the time (AREA_MISSING), all if no step is valid yet */
    public static List<Integer> missingAt(List<Step> history, long millis, int count) {
        Step step = at(history, millis);
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (step == null || i >= step.percents.size() || step.percents.get(i) == null) missing.add(i);
        }
        return missing;
    }

    // ---------------------------------------------------------------- expressions

    /** the identifiers of the inputs every calculation of the allocation has: q, (a1…an, total) */
    public static List<String> inputs(String basis, int count, boolean withTotal) {
        List<String> ids = new ArrayList<>(Collections.singletonList(SOURCE));
        if (AREA.equals(basis)) {
            for (int i = 0; i < count; i++) ids.add(areaIdentifier(i));
            if (withTotal) ids.add(TOTAL);
        }
        return ids;
    }

    /** the expression of target i (0-based) */
    public static String targetExpression(String basis, int index, int count, boolean withTotal, Double percent) {
        if (PERCENT.equals(basis)) return "#{" + SOURCE + "} * " + number(percent != null ? percent : 0) + " / 100";
        String area = "#{" + areaIdentifier(index) + "}";
        if (withTotal) return "#{" + SOURCE + "} * " + area + " / #{" + TOTAL + "}";
        return "#{" + SOURCE + "} * " + area + " / (" + areaSum(count) + ")";
    }

    /** the expression of the rest row */
    public static String restExpression(String basis, int count, List<Double> percents) {
        if (PERCENT.equals(basis)) {
            double sum = 0;
            for (Double p : percents) if (p != null) sum += p;
            return "#{" + SOURCE + "} * " + number(100d - sum) + " / 100";
        }
        return "#{" + SOURCE + "} * (1 - (" + areaSum(count) + ") / #{" + TOTAL + "})";
    }

    private static String areaSum(int count) {
        StringBuilder sum = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) sum.append(" + ");
            sum.append("#{").append(areaIdentifier(i)).append('}');
        }
        return sum.toString();
    }

    /** a number without exponent and trailing zeros (12.5, 30, 0.25) */
    public static String number(double value) {
        BigDecimal d = BigDecimal.valueOf(value).stripTrailingZeros();
        String text = d.toPlainString();
        return "-0".equals(text) ? "0" : text;
    }

    // ---------------------------------------------------------------- checks

    /**
     * Name checks of the targets: 1–{@link #MAX_NAME} characters, no control characters, unique (case ignored), at
     * most {@link #MAX_TARGETS} targets, at least one.
     */
    public static List<String> checkNames(List<String> names) {
        List<String> problems = new ArrayList<>();
        if (names.isEmpty()) problems.add("At least one target");
        if (names.size() > MAX_TARGETS) problems.add("At most " + MAX_TARGETS + " targets");
        Set<String> seen = new HashSet<>();
        for (String name : names) {
            String n = name == null ? "" : name.trim();
            if (n.isEmpty()) problems.add("Target name missing");
            else if (n.length() > MAX_NAME) problems.add("Target name longer than " + MAX_NAME + " characters: " + n.substring(0, 20) + "…");
            else if (n.chars().anyMatch(Character::isISOControl)) problems.add("Target name with control characters");
            else if (!seen.add(n.toLowerCase(Locale.ROOT))) problems.add("Target name twice: " + n);
        }
        return problems;
    }

    /** checks of PERCENT shares: each 0 < p ≤ 100, Σ ≤ 100 */
    public static List<String> checkPercents(List<Double> percents) {
        List<String> problems = new ArrayList<>();
        double sum = 0;
        for (Double p : percents) {
            if (p == null || !Double.isFinite(p) || p <= 0 || p > 100) problems.add("Percent must be more than 0 and at most 100");
            else sum += p;
        }
        if (sum > 100d + TOLERANCE) problems.add("SHARES_OVER_100");
        return problems;
    }

    // ---------------------------------------------------------------- helpers

    private static Double valueAt(SortedMap<Long, Double> samples, long millis) {
        if (samples == null || samples.isEmpty()) return null;
        SortedMap<Long, Double> head = samples.headMap(millis + 1);
        if (head.isEmpty()) return null;
        Double value = head.get(head.lastKey());
        return value != null && Double.isFinite(value) ? value : null;
    }

    private static boolean same(Step a, Step b) {
        return Objects.equals(a.percents, b.percents) && Objects.equals(a.rest, b.rest);
    }
}
