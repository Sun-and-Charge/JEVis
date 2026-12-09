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
package org.jevis.jeconfig.application.correction;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.jeapi.ws.CorrectionContext;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeapi.ws.SampleHistoryEntry;
import org.jevis.jeconfig.application.ui.ReasonDialog;
import org.joda.time.DateTime;

import java.util.*;

/**
 * Traceable corrections in the Control Center (R11, docs/CORRECTIONS.md): which values need a reason, asking for it,
 * sending it with the v1 writes ({@link CorrectionContext}, source {@code cc}) and reading the history.
 * <p>
 * Only the attribute „Value“ of raw rows (classes Data, String Data, Base Data and their heirs) needs a reason; clean
 * data, math data and forecast rows are derived and are rewritten by the services.
 */
public final class Corrections {

    public static final String VALUE_ATTRIBUTE = "Value";
    /** raw row classes; their heirs count as raw unless they are derived (below) */
    public static final Set<String> RAW_CLASSES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("Data", "String Data", "Base Data")));
    /** derived rows, also when they inherit from Data */
    public static final Set<String> DERIVED_CLASSES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("Clean Data", "Math Data", "Forecast Data")));

    private static final Logger logger = LogManager.getLogger(Corrections.class);

    private Corrections() {
    }

    /** an action that may throw, run with a reason */
    @FunctionalInterface
    public interface Action {
        void run() throws Exception;
    }

    /**
     * Whether a write of the attribute needs a reason, from the class and its ancestors (nearest first).
     *
     * @param attributeName  the attribute, only „Value“ is recorded
     * @param classHierarchy the class of the object, then its parent class, … (may be empty)
     */
    public static boolean needsReason(String attributeName, List<String> classHierarchy) {
        if (!VALUE_ATTRIBUTE.equals(attributeName) || classHierarchy == null) return false;
        for (String name : classHierarchy) {
            if (name == null) continue;
            if (DERIVED_CLASSES.contains(name)) return false;
            if (RAW_CLASSES.contains(name)) return true;
        }
        return false;
    }

    /** {@link #needsReason(String, List)} for an attribute of the data source; false when it cannot be decided */
    public static boolean needsReason(JEVisAttribute attribute) {
        if (attribute == null) return false;
        try {
            return needsReason(attribute.getName(), attribute.getObject());
        } catch (Exception ex) {
            logger.warn("Could not check whether {} needs a reason: {}", attribute, ex.getMessage());
            return false;
        }
    }

    /** whether a write of the attribute of this object needs a reason */
    public static boolean needsReason(String attributeName, JEVisObject object) {
        if (object == null || !VALUE_ATTRIBUTE.equals(attributeName)) return false;
        try {
            return needsReason(attributeName, classHierarchy(object.getJEVisClass()));
        } catch (Exception ex) {
            logger.warn("Could not check whether {} needs a reason: {}", object, ex.getMessage());
            return false;
        }
    }

    /** whether one of the objects is a raw row (its „Value“ needs a reason) */
    public static boolean anyNeedsReason(Collection<JEVisObject> objects) {
        if (objects == null) return false;
        for (JEVisObject object : objects) {
            if (needsReason(VALUE_ATTRIBUTE, object)) return true;
        }
        return false;
    }

    static List<String> classHierarchy(JEVisClass jeVisClass) throws Exception {
        List<String> names = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        JEVisClass current = jeVisClass;
        while (current != null && seen.add(current.getName())) {
            names.add(current.getName());
            current = current.getInheritance();
        }
        return names;
    }

    /**
     * Asks for the reason when {@code needed}; any thread.
     *
     * @return the reason, "" when none is needed, or empty when the user cancelled (then the action is not done)
     */
    public static Optional<String> askIfNeeded(boolean needed, String what) {
        if (!needed) return Optional.of("");
        return ReasonDialog.ask(what);
    }

    /** runs the writes and deletes of the action with the reason and source {@code cc}; a blank reason sends none */
    public static void run(String reason, Action action) throws Exception {
        CorrectionContext.run(reason, CorrectionContext.SOURCE_CC, action::run);
    }

    /** like {@link #run(String, Action)}, errors are logged */
    public static void runLogged(String reason, Action action) {
        try {
            run(reason, action);
        } catch (Exception ex) {
            logger.error("Could not write the corrected values", ex);
        }
    }

    /**
     * The correction history of the attribute between from and until (null = open); empty when the data source is
     * not the web service one or the server has no history.
     */
    public static List<SampleHistoryEntry> loadHistory(JEVisAttribute attribute, DateTime from, DateTime until) {
        try {
            if (attribute == null || attribute.getObject() == null) return new ArrayList<>();
            JEVisDataSource ds = attribute.getObject().getDataSource();
            if (!(ds instanceof JEVisDataSourceWS)) return new ArrayList<>();
            return ((JEVisDataSourceWS) ds).getSampleHistory(attribute.getObjectID(), attribute.getName(), from, until);
        } catch (Exception ex) {
            logger.warn("Could not load the correction history of {}: {}", attribute, ex.getMessage());
            return new ArrayList<>();
        }
    }

    /**
     * Groups the history by the time stamp of the corrected sample (epoch millis), newest change first in each list.
     */
    public static Map<Long, List<SampleHistoryEntry>> byTimestamp(List<SampleHistoryEntry> entries) {
        Map<Long, List<SampleHistoryEntry>> map = new HashMap<>();
        if (entries == null) return map;
        for (SampleHistoryEntry entry : entries) {
            DateTime ts = entry.getTimestampAsDateTime();
            if (ts == null) continue;
            map.computeIfAbsent(ts.getMillis(), k -> new ArrayList<>()).add(entry);
        }
        Comparator<SampleHistoryEntry> newestFirst = Comparator.comparing(
                (SampleHistoryEntry e) -> {
                    DateTime changed = e.getChangedAtAsDateTime();
                    return changed == null ? Long.MIN_VALUE : changed.getMillis();
                }).reversed();
        map.values().forEach(list -> list.sort(newestFirst));
        return map;
    }

    /** „alt → neu“ of one entry; a delete shows „gelöscht“ as the new value */
    public static String change(SampleHistoryEntry entry, String deletedText) {
        String oldValue = entry.getOldValue() == null ? "" : entry.getOldValue();
        String newValue = entry.isDelete() ? deletedText : (entry.getNewValue() == null ? "" : entry.getNewValue());
        return oldValue + " → " + newValue;
    }
}
