/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.export;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Resuming an interrupted tree import ("Fortsetzen"): what already exists on the server is compared with the archive
 * and only the missing parts are written. Existing values are never overwritten; values that differ from the archive
 * are counted and reported.
 */
public final class ImportResume {

    private ImportResume() {
    }

    /** An object already on the server: id, name and class. */
    public static final class Existing {
        final long id;
        final String name;
        final String jevisClass;

        public Existing(long id, String name, String jevisClass) {
            this.id = id;
            this.name = name;
            this.jevisClass = jevisClass;
        }
    }

    /**
     * The existing child that an archive object continues: same name and class and not taken by another archive
     * object of this import (archives may hold several objects with the same name below one parent; they are matched
     * in order). Null: create the object.
     */
    public static Long match(Collection<Existing> children, String name, String jevisClass, Set<Long> taken) {
        for (Existing child : children) {
            if (taken.contains(child.id)) continue;
            if (Objects.equals(child.name, name) && Objects.equals(child.jevisClass, jevisClass)) return child.id;
        }
        return null;
    }

    /** Result of comparing the samples of one attribute with the server. */
    public static final class SamplePlan {
        /** indexes of the archive samples to write (timestamp missing on the server) */
        public final List<Integer> missing = new ArrayList<>();
        /** timestamps on the server with the archive's value */
        public int same;
        /** timestamps on the server with another value (kept) */
        public int different;
        /** first differing timestamp (millis), for the report */
        public Long firstDifferent;
    }

    /**
     * Compares archive samples ({@code timestamps[i]}, {@code values[i]}) with the server's values by timestamp
     * (millis). Numbers are compared as numbers ("1.0" equals "1"), everything else as text.
     */
    public static SamplePlan plan(List<Long> timestamps, List<String> values, Map<Long, String> existing) {
        SamplePlan plan = new SamplePlan();
        for (int i = 0; i < timestamps.size(); i++) {
            Long ts = timestamps.get(i);
            if (!existing.containsKey(ts)) {
                plan.missing.add(i);
            } else if (sameValue(existing.get(ts), values.get(i))) {
                plan.same++;
            } else {
                plan.different++;
                if (plan.firstDifferent == null) plan.firstDifferent = ts;
            }
        }
        return plan;
    }

    static boolean sameValue(String a, String b) {
        if (Objects.equals(a, b)) return true;
        if (a == null || b == null) return false;
        try {
            return Double.compare(Double.parseDouble(a.trim()), Double.parseDouble(b.trim())) == 0;
        } catch (NumberFormatException e) {
            return a.trim().equals(b.trim());
        }
    }

    /**
     * Whether the object ids inside a file attribute (analysis, dashboard, template) still have to be remapped: not
     * when the server holds a sample newer than the newest one of the archive, because remapping writes a new sample
     * at the time of the import (remapping twice would map new ids again).
     */
    public static boolean needsRemap(Long serverLatest, Long archiveLatest) {
        return serverLatest == null || archiveLatest == null || serverLatest <= archiveLatest;
    }
}
