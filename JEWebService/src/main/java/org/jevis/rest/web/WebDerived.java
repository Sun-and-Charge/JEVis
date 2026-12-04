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
package org.jevis.rest.web;

import org.jevis.commons.ws.json.JsonObject;

import java.util.*;

/**
 * Stage E10.3 "derived rows" (docs/WEB-API.md): which rows depend on a row and may be deleted so that the services
 * produce them again, and in which order.
 * <p>
 * A row is derived if it is of class Clean Data, Math Data or Forecast Data, or the output target of a calculation
 * ({@code Output} child of a Calculation). Dependents follow {@code CommonMethods.getAllDependentObjects}: the subtree
 * of the row and, transitively, the output targets of calculations that use any of them as input.
 */
final class WebDerived {

    static final List<String> DERIVED_CLASSES = Collections.unmodifiableList(Arrays.asList("Clean Data", "Math Data", "Forecast Data"));
    static final String CLASS_CALCULATION = "Calculation";
    static final String CLASS_INPUT = "Input";
    static final String CLASS_OUTPUT = "Output";
    static final String ATTRIBUTE_OUTPUT = "Output";
    static final String ATTRIBUTE_INPUT_DATA = "Input Data";

    private WebDerived() {
    }

    /** the objects, parents and the targets of inputs and outputs */
    interface Graph {
        /** all objects (the recycle bin is skipped here) */
        Collection<JsonObject> objects();

        Long parent(long id);

        /** the latest value of the attribute per object (missing = none) */
        Map<Long, String> latest(Collection<Long> ids, String attribute) throws Exception;
    }

    /** the calculations and the tree of one request */
    static final class Model {
        final Map<Long, JsonObject> objects = new LinkedHashMap<>();
        final Map<Long, List<Long>> children = new HashMap<>();
        /** calculation id -> target ids of its outputs (Output children by id) */
        final Map<Long, List<Long>> outputs = new LinkedHashMap<>();
        /** calculation id -> target ids of its inputs */
        final Map<Long, List<Long>> inputs = new LinkedHashMap<>();
        /** all output targets */
        final Set<Long> outputTargets = new HashSet<>();
        /** Input object id -> target id of its "Input Data" */
        final Map<Long, Long> inputTargets = new LinkedHashMap<>();

        boolean derived(long id) {
            JsonObject object = objects.get(id);
            return object != null && (DERIVED_CLASSES.contains(object.getJevisClass()) || outputTargets.contains(id));
        }

        /** the calculations whose outputs point to the row */
        List<Long> calculationsOf(long target) {
            List<Long> result = new ArrayList<>();
            for (Map.Entry<Long, List<Long>> e : outputs.entrySet()) {
                if (e.getValue().contains(target)) result.add(e.getKey());
            }
            return result;
        }

        private void subtree(long id, Set<Long> reached, List<Long> order) {
            Deque<Long> todo = new ArrayDeque<>(Collections.singletonList(id));
            while (!todo.isEmpty()) {
                long current = todo.pop();
                List<Long> found = new ArrayList<>();
                for (Long child : children.getOrDefault(current, Collections.emptyList())) {
                    if (reached.add(child)) {
                        order.add(child);
                        found.add(child);
                    }
                }
                for (int i = found.size() - 1; i >= 0; i--) todo.push(found.get(i));
            }
        }

        /**
         * All dependents of the start rows in discovery order, without the start rows: their subtrees and the output
         * targets (with subtrees) of calculations using any reached object, transitively.
         */
        List<Long> dependents(Collection<Long> starts) {
            Set<Long> reached = new LinkedHashSet<>(starts);
            List<Long> order = new ArrayList<>();
            for (Long start : starts) subtree(start, reached, order);
            boolean changed = true;
            while (changed) {
                changed = false;
                for (Map.Entry<Long, List<Long>> calc : inputs.entrySet()) {
                    boolean used = false;
                    for (Long input : calc.getValue()) used |= reached.contains(input);
                    if (!used) continue;
                    for (Long target : outputs.getOrDefault(calc.getKey(), Collections.emptyList())) {
                        if (!objects.containsKey(target) || !reached.add(target)) continue;
                        order.add(target);
                        subtree(target, reached, order);
                        changed = true;
                    }
                }
            }
            order.removeAll(starts);
            return order;
        }

        /** the derived rows of {@link #dependents(Collection)} */
        List<Long> derivedDependents(Collection<Long> starts) {
            List<Long> result = new ArrayList<>();
            for (Long id : dependents(starts)) {
                if (derived(id)) result.add(id);
            }
            return result;
        }

        /**
         * The rows sorted from the end of the chain to the start: a row after the rows below it and after the
         * outputs of calculations using it (longest path from the start rows), ties in reverse discovery order.
         */
        List<Long> deleteOrder(List<Long> rows) {
            Map<Long, Integer> level = new HashMap<>();
            Set<Long> set = new HashSet<>(rows);
            for (Long id : rows) level.put(id, 0);
            for (int round = 0; round <= rows.size(); round++) {
                boolean changed = false;
                for (Long id : rows) {
                    int own = level.get(id);
                    /* below a row of the set */
                    Long parent = parentOf(id);
                    Set<Long> seen = new HashSet<>();
                    while (parent != null && seen.add(parent)) {
                        if (set.contains(parent) && level.get(parent) + 1 > own) own = level.get(parent) + 1;
                        parent = parentOf(parent);
                    }
                    /* output of a calculation using a row of the set */
                    for (Long calc : calculationsOf(id)) {
                        for (Long input : inputs.getOrDefault(calc, Collections.emptyList())) {
                            Long source = input;
                            /* an input below a row of the set counts as that row */
                            Set<Long> walked = new HashSet<>();
                            while (source != null && walked.add(source) && !set.contains(source)) source = parentOf(source);
                            if (source != null && set.contains(source) && !source.equals(id) && level.get(source) + 1 > own) {
                                own = level.get(source) + 1;
                            }
                        }
                    }
                    if (own != level.get(id)) {
                        level.put(id, Math.min(own, rows.size()));
                        changed = true;
                    }
                }
                if (!changed) break;
            }
            List<Long> result = new ArrayList<>(rows);
            Collections.reverse(result);
            result.sort(Comparator.comparing((Long id) -> -level.get(id)));
            return result;
        }

        final Map<Long, Long> parents = new HashMap<>();

        private Long parentOf(long id) {
            return parents.get(id);
        }
    }

    /** reads the tree (without the recycle bin) and the targets of all inputs and outputs of calculations */
    static Model model(Graph graph) throws Exception {
        Model model = new Model();
        for (JsonObject object : graph.objects()) {
            if (object == null || WebAdmin.deleted(object)) continue;
            model.objects.put(object.getId(), object);
        }
        List<Long> ids = new ArrayList<>(model.objects.keySet());
        Collections.sort(ids);
        for (Long id : ids) {
            Long parent = graph.parent(id);
            if (parent == null || !model.objects.containsKey(parent)) continue;
            model.parents.put(id, parent);
            model.children.computeIfAbsent(parent, k -> new ArrayList<>()).add(id);
        }
        List<Long> outputIds = new ArrayList<>();
        List<Long> inputIds = new ArrayList<>();
        for (Long id : ids) {
            JsonObject object = model.objects.get(id);
            Long parent = model.parents.get(id);
            JsonObject calc = parent != null ? model.objects.get(parent) : null;
            if (calc == null || !CLASS_CALCULATION.equals(calc.getJevisClass())) continue;
            if (CLASS_OUTPUT.equals(object.getJevisClass())) outputIds.add(id);
            else if (CLASS_INPUT.equals(object.getJevisClass())) inputIds.add(id);
        }
        Map<Long, String> outputValues = outputIds.isEmpty() ? Collections.emptyMap() : graph.latest(outputIds, ATTRIBUTE_OUTPUT);
        Map<Long, String> inputValues = inputIds.isEmpty() ? Collections.emptyMap() : graph.latest(inputIds, ATTRIBUTE_INPUT_DATA);
        for (Long id : outputIds) {
            Long target = firstTarget(outputValues.get(id));
            if (target == null) continue;
            model.outputs.computeIfAbsent(model.parents.get(id), k -> new ArrayList<>()).add(target);
            model.outputTargets.add(target);
        }
        for (Long id : inputIds) {
            Long target = firstTarget(inputValues.get(id));
            if (target == null) continue;
            model.inputs.computeIfAbsent(model.parents.get(id), k -> new ArrayList<>()).add(target);
            model.inputTargets.put(id, target);
        }
        return model;
    }

    /** the object id of the first target of a target string ({@code TargetHelper}), null if none */
    static Long firstTarget(String value) {
        List<WebObjects.Target> targets = WebObjects.parseTargets(value);
        return targets != null && !targets.isEmpty() ? targets.get(0).id : null;
    }

    /** {@link Graph} of the objects administration */
    static Graph graph(WebObjects.Env env) {
        return new Graph() {
            @Override
            public Collection<JsonObject> objects() {
                return env.objects();
            }

            @Override
            public Long parent(long id) {
                return env.parent(id);
            }

            @Override
            public Map<Long, String> latest(Collection<Long> ids, String attribute) throws Exception {
                return env.latestValues(ids, attribute);
            }
        };
    }

    /** {@link Graph} of the write endpoints of E1 (all objects of the lookup, latest values in batches) */
    static Graph graph(WebEdit.Store store) throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        return new Graph() {
            @Override
            public Collection<JsonObject> objects() {
                return lookup.all();
            }

            @Override
            public Long parent(long id) {
                return lookup.parent(id);
            }

            @Override
            public Map<Long, String> latest(Collection<Long> ids, String attribute) throws Exception {
                Map<Long, String> result = new HashMap<>();
                for (Map.Entry<Long, Map<String, org.jevis.commons.ws.json.JsonSample>> e
                        : store.latest(ids, Collections.singletonList(attribute)).entrySet()) {
                    org.jevis.commons.ws.json.JsonSample sample = e.getValue().get(attribute);
                    if (sample != null && sample.getValue() != null) result.put(e.getKey(), sample.getValue());
                }
                return result;
            }
        };
    }
}
