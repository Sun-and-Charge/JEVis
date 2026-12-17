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
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class AreaTableTest {

    @Test
    public void analysesAndFinanceImplyViewingData() {
        AreaTable.State state = AreaTable.State.none().with(Area.ANALYSIS, Level.VIEW);
        assertEquals(EnumSet.of(Area.DATA), AreaTable.implied(state));
        assertTrue(AreaTable.impliedOnly(state, Area.DATA));
        assertEquals(Level.VIEW, AreaTable.effective(state, Area.DATA));
        assertEquals(Collections.singletonList(Area.ANALYSIS), AreaTable.impliedBy(state, Area.DATA));

        AreaTable.State finance = AreaTable.State.none().with(Area.FINANCE, Level.EDIT).with(Area.ANALYSIS, Level.DELETE);
        assertEquals(Arrays.asList(Area.ANALYSIS, Area.FINANCE), AreaTable.impliedBy(finance, Area.DATA));
    }

    @Test
    public void explicitDataIsNotShownAsIncluded() {
        AreaTable.State state = AreaTable.State.none().with(Area.ANALYSIS, Level.VIEW).with(Area.DATA, Level.EDIT);
        assertFalse(AreaTable.impliedOnly(state, Area.DATA));
        assertEquals(Level.EDIT, AreaTable.effective(state, Area.DATA));
        /* nothing implies other areas */
        assertFalse(AreaTable.impliedOnly(state, Area.CONFIG));
        assertEquals(Level.NONE, AreaTable.effective(AreaTable.State.none(), Area.DATA));
    }

    @Test
    public void removingTheImplyingLevelRemovesTheIncludedView() {
        AreaTable.State state = AreaTable.State.none().with(Area.FINANCE, Level.VIEW);
        assertTrue(AreaTable.impliedOnly(state, Area.DATA));
        assertFalse(AreaTable.impliedOnly(state.with(Area.FINANCE, Level.NONE), Area.DATA));
    }

    @Test
    public void assignmentHasOnlyTheChangedAreas() {
        AreaTable.State current = AreaTable.State.all(Level.VIEW, false);
        AreaTable.State wanted = current.with(Area.CONFIG, Level.EDIT).with(Area.ISO, Level.NONE);
        assertTrue(AreaTable.cellChanged(current, wanted, Area.CONFIG));
        assertFalse(AreaTable.cellChanged(current, wanted, Area.DATA));
        SiteAreas.UserAreas assignment = AreaTable.assignment(current, wanted);
        assertNotNull(assignment);
        Map<Area, Level> expected = new EnumMap<>(Area.class);
        expected.put(Area.ISO, Level.NONE);
        expected.put(Area.CONFIG, Level.EDIT);
        assertEquals(expected, assignment.levels);
        assertNull("manage unchanged", assignment.manage);
    }

    @Test
    public void manageAloneIsAnAssignment() {
        AreaTable.State current = AreaTable.State.none();
        SiteAreas.UserAreas assignment = AreaTable.assignment(current, current.withManage(true));
        assertNotNull(assignment);
        assertTrue(assignment.levels.isEmpty());
        assertEquals(Boolean.TRUE, assignment.manage);
        assertNull(AreaTable.assignment(current, AreaTable.State.none()));
        assertFalse(AreaTable.rowChanged(current, AreaTable.State.none()));
    }

    @Test
    public void shortcutsKeepManage() {
        AreaTable.State state = AreaTable.State.none().withManage(true).withAll(Level.EDIT);
        assertTrue(state.manage());
        for (Area area : Area.values()) assertEquals(Level.EDIT, state.level(area));
        assertFalse(state.withAll(Level.NONE).anyLevel());
    }

    @Test
    public void assignmentsSkipUnchangedRows() {
        Map<Long, AreaTable.State[]> rows = new LinkedHashMap<>();
        AreaTable.State view = AreaTable.State.all(Level.VIEW, false);
        rows.put(1L, new AreaTable.State[]{view, view});
        rows.put(2L, new AreaTable.State[]{AreaTable.State.none(), view});
        Map<Long, SiteAreas.UserAreas> result = AreaTable.assignments(rows);
        assertEquals(Collections.singleton(2L), result.keySet());
        assertEquals(Area.values().length, result.get(2L).levels.size());
    }

    @Test
    public void sitesWithoutAreasStartWithTheLevelsOfThePresets() {
        AreaTable.State none = AreaTable.State.none();
        assertEquals(AreaTable.State.all(Level.VIEW, false), AreaTable.initialWanted(none, SiteSharing.Preset.VIEW, true));
        assertEquals(AreaTable.State.all(Level.EDIT, false), AreaTable.initialWanted(none, SiteSharing.Preset.EDIT, true));
        assertEquals(AreaTable.State.all(Level.EDIT, true), AreaTable.initialWanted(none, SiteSharing.Preset.MANAGE, true));
        /* a manager without preset group keeps "Verwalten" */
        assertEquals(AreaTable.State.all(Level.VIEW, true), AreaTable.initialWanted(none.withManage(true), SiteSharing.Preset.VIEW, true));
        /* users with areas and sites with areas keep the current state */
        AreaTable.State custom = none.with(Area.DATA, Level.EDIT);
        assertEquals(custom, AreaTable.initialWanted(custom, SiteSharing.Preset.VIEW, true));
        assertEquals(none, AreaTable.initialWanted(none, SiteSharing.Preset.VIEW, false));
        /* the same as the shorthand of the server */
        SiteAreas.UserAreas server = SiteAreas.presetLevels(SiteSharing.Preset.MANAGE);
        assertEquals(new AreaTable.State(server.levels, server.manage), AreaTable.State.ofPreset(SiteSharing.Preset.MANAGE));
    }

    @Test
    public void readBackFromTheSite() {
        SiteAreas.UserAreas user = new SiteAreas.UserAreas().level(Area.ANALYSIS, Level.VIEW).manage(true);
        AreaTable.State state = AreaTable.State.of(user);
        assertEquals(Level.VIEW, state.level(Area.ANALYSIS));
        assertEquals(Level.NONE, state.level(Area.DATA));
        assertTrue(state.manage());
        assertEquals(AreaTable.State.none(), AreaTable.State.of(null));
    }
}
