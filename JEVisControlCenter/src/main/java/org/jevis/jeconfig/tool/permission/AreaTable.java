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
package org.jevis.jeconfig.tool.permission;

import org.jevis.commons.permission.SiteAreas;
import org.jevis.commons.permission.SiteAreas.Area;
import org.jevis.commons.permission.SiteAreas.Level;
import org.jevis.commons.permission.SiteSharing;

import java.util.*;

/**
 * Logic of the area table of the sharing dialog (finer site roles, same rules as the web "Freigaben"): the state of a
 * user (seven area levels and "Verwalten"; "Bedienung" with the extra level "Bedienen" and never set by presets or
 * the row shortcuts), the view of "Daten" that "Auswertungen" and "Finanzen" imply, the changed
 * cells and the assignments sent to {@link SiteAreas#plan}. No JavaFX, so that it is tested on its own.
 */
public final class AreaTable {

    private AreaTable() {
    }

    /**
     * Levels of the seven areas (all present) and "Verwalten"; immutable, every change makes a new state.
     */
    public static final class State {
        private final Map<Area, Level> levels;
        private final boolean manage;

        public State(Map<Area, Level> levels, boolean manage) {
            EnumMap<Area, Level> copy = new EnumMap<>(Area.class);
            for (Area area : Area.values()) {
                Level level = levels == null ? null : levels.get(area);
                copy.put(area, level == null ? Level.NONE : level);
            }
            this.levels = Collections.unmodifiableMap(copy);
            this.manage = manage;
        }

        public static State none() {
            return new State(null, false);
        }

        /**
         * all areas the presets cover at one level ("Bedienung" stays {@link Level#NONE}: operating devices is granted
         * on purpose only, docs/WRITE-BACK.md section 12), "Verwalten" as given
         */
        public static State all(Level level, boolean manage) {
            Map<Area, Level> levels = new EnumMap<>(Area.class);
            for (Area area : Area.values()) if (area.coveredByPresets()) levels.put(area, level);
            return new State(levels, manage);
        }

        /** the explicit levels and "Verwalten" read back from the site ({@link SiteAreas#current()}) */
        public static State of(SiteAreas.UserAreas user) {
            return user == null ? none() : new State(user.levels, Boolean.TRUE.equals(user.manage));
        }

        /**
         * what an old preset stands for (the conversion): VIEW/EDIT → all preset areas, MANAGE → manage + all EDIT;
         * "Bedienung" stays {@link Level#NONE}
         */
        public static State ofPreset(SiteSharing.Preset preset) {
            if (preset == SiteSharing.Preset.MANAGE) return all(Level.EDIT, true);
            if (preset == SiteSharing.Preset.EDIT) return all(Level.EDIT, false);
            if (preset == SiteSharing.Preset.VIEW) return all(Level.VIEW, false);
            return none();
        }

        public Level level(Area area) {
            return levels.get(area);
        }

        public Map<Area, Level> levels() {
            return levels;
        }

        public boolean manage() {
            return manage;
        }

        public boolean anyLevel() {
            for (Level level : levels.values()) if (level != Level.NONE) return true;
            return false;
        }

        /** this state with one area changed; a level the area does not offer is ignored */
        public State with(Area area, Level level) {
            Level wanted = level == null ? Level.NONE : level;
            if (!wanted.validFor(area)) return this;
            Map<Area, Level> copy = new EnumMap<>(levels);
            copy.put(area, wanted);
            return new State(copy, manage);
        }

        /**
         * row shortcuts "Alle ansehen" / "Alle bearbeiten" / "Keine" for the areas the presets cover; "Bedienung" and
         * "Verwalten" stay as they are
         */
        public State withAll(Level level) {
            Map<Area, Level> copy = new EnumMap<>(levels);
            for (Area area : Area.values()) if (area.coveredByPresets()) copy.put(area, level == null ? Level.NONE : level);
            return new State(copy, manage);
        }

        public State withManage(boolean manage) {
            return new State(levels, manage);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof State)) return false;
            State other = (State) o;
            return manage == other.manage && levels.equals(other.levels);
        }

        @Override
        public int hashCode() {
            return Objects.hash(levels, manage);
        }

        @Override
        public String toString() {
            return levels + (manage ? " +manage" : "");
        }
    }

    /**
     * The wanted state of a row when the area table is opened: the current state, or for a site without areas
     * ({@code fromPresets}) and a user without area levels the state of his preset, as the conversion would set it
     * (never "Bedienung").
     */
    public static State initialWanted(State current, SiteSharing.Preset preset, boolean fromPresets) {
        if (fromPresets && !current.anyLevel()) {
            State converted = State.ofPreset(preset);
            return new State(converted.levels(), current.manage() || converted.manage());
        }
        return current;
    }

    /** the areas whose view another area implies at these levels */
    public static Set<Area> implied(State state) {
        Set<Area> result = EnumSet.noneOf(Area.class);
        for (Area area : Area.values()) {
            for (Area by : Area.implying(area)) {
                if (state.level(by) != Level.NONE) result.add(area);
            }
        }
        return result;
    }

    /** the higher of the explicit and the implied level */
    public static Level effective(State state, Area area) {
        Level explicit = state.level(area);
        return explicit == Level.NONE && implied(state).contains(area) ? Level.VIEW : explicit;
    }

    /** the cell shows "inbegriffen": no explicit level, but another area implies the view */
    public static boolean impliedOnly(State state, Area area) {
        return state.level(area) == Level.NONE && implied(state).contains(area);
    }

    /** the areas that imply the view of this one and are set (for the tooltip of "inbegriffen") */
    public static List<Area> impliedBy(State state, Area area) {
        List<Area> result = new ArrayList<>();
        for (Area by : Area.implying(area)) if (state.level(by) != Level.NONE) result.add(by);
        return result;
    }

    /** the levels the cell of this area offers ("Bedienen" only in "Bedienung") */
    public static List<Level> choices(Area area) {
        return area.levels();
    }

    public static boolean cellChanged(State current, State wanted, Area area) {
        return current.level(area) != wanted.level(area);
    }

    public static boolean rowChanged(State current, State wanted) {
        return !current.equals(wanted);
    }

    /**
     * The assignment of one row for {@link SiteAreas#plan}: only the changed areas, "Verwalten" only when it changed
     * (missing = unchanged); null if nothing changed.
     */
    public static SiteAreas.UserAreas assignment(State current, State wanted) {
        SiteAreas.UserAreas result = new SiteAreas.UserAreas();
        for (Area area : Area.values()) {
            if (cellChanged(current, wanted, area)) result.level(area, wanted.level(area));
        }
        if (current.manage() != wanted.manage()) result.manage(wanted.manage());
        return result.levels.isEmpty() && result.manage == null ? null : result;
    }

    /**
     * The assignments of all changed rows (user id → current, wanted), in the order of the rows.
     */
    public static Map<Long, SiteAreas.UserAreas> assignments(Map<Long, State[]> rows) {
        Map<Long, SiteAreas.UserAreas> result = new LinkedHashMap<>();
        for (Map.Entry<Long, State[]> row : rows.entrySet()) {
            SiteAreas.UserAreas assignment = assignment(row.getValue()[0], row.getValue()[1]);
            if (assignment != null) result.put(row.getKey(), assignment);
        }
        return result;
    }
}
