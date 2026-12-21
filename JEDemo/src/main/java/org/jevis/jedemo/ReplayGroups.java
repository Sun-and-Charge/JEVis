/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import org.jevis.jedemo.ReplayPlanner.Offset;

import java.util.*;

/**
 * Rows that feed the same calculation are replayed with one offset, so values that belong together in the source
 * (e.g. grid purchase + own generation = total) stay together in the copy. Without this, a row whose history was
 * shorter when the job first saw it gets a smaller offset than its neighbours, and a change in the source (the own
 * generation starts, the purchase drops) reaches the two rows weeks apart. Pure rules, no JEVis access.
 */
public final class ReplayGroups {

    private ReplayGroups() {
    }

    /**
     * @param inputsPerCalculation the replayed rows each calculation reads
     * @return the connected groups of at least two rows (rows sharing a calculation, also through a third row)
     */
    public static List<Set<Long>> groups(Collection<? extends Collection<Long>> inputsPerCalculation) {
        Map<Long, Long> parent = new HashMap<>();
        for (Collection<Long> inputs : inputsPerCalculation) {
            Long first = null;
            for (Long row : inputs) {
                if (row == null) continue;
                parent.putIfAbsent(row, row);
                if (first == null) first = row;
                else union(parent, first, row);
            }
        }
        Map<Long, Set<Long>> byRoot = new TreeMap<>();
        for (Long row : parent.keySet()) byRoot.computeIfAbsent(find(parent, row), k -> new TreeSet<>()).add(row);
        List<Set<Long>> result = new ArrayList<>();
        for (Set<Long> group : byRoot.values()) if (group.size() > 1) result.add(group);
        return result;
    }

    /**
     * @return the smallest offset of the group (every row has source values that far back), null if the offsets are
     * of different units (weekly and calendar rows are not mixed) or none is known
     */
    public static Offset common(Collection<Offset> offsets) {
        Offset min = null;
        for (Offset o : offsets) {
            if (o == null) continue;
            if (min != null && min.getUnit() != o.getUnit()) return null;
            if (min == null || o.getAmount() < min.getAmount()) min = o;
        }
        return min;
    }

    private static Long find(Map<Long, Long> parent, Long row) {
        Long root = row;
        while (!parent.get(root).equals(root)) root = parent.get(root);
        while (!parent.get(row).equals(root)) {
            Long next = parent.get(row);
            parent.put(row, root);
            row = next;
        }
        return root;
    }

    private static void union(Map<Long, Long> parent, Long a, Long b) {
        Long ra = find(parent, a), rb = find(parent, b);
        if (!ra.equals(rb)) parent.put(Math.max(ra, rb), Math.min(ra, rb));
    }
}
