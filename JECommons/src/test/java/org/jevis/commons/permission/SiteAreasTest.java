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
package org.jevis.commons.permission;

import org.jevis.commons.permission.SiteAreas.Area;
import org.jevis.commons.permission.SiteAreas.Level;
import org.jevis.commons.permission.SiteAreas.UserAreas;
import org.junit.Before;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.jevis.api.JEVisConstants.ObjectRelationship.*;
import static org.jevis.commons.permission.PermissionConsistencyCheckTest.add;
import static org.junit.Assert.*;

public class SiteAreasTest {

    private RightsModel model;

    @Before
    public void setUp() {
        model = new RightsModel();
        add(model, 1, "System", "System", null);
        add(model, 10, "Example Org", "Organization", 1L);
        add(model, 11, "Administration", "Administration Directory", 10L);
        add(model, 12, "Users", "User Directory", 11L);
        add(model, 40, "Alice", "User", 12L);
        add(model, 41, "Bob", "User", 12L);
        add(model, 42, "Carol", "User", 12L);
        add(model, 20, "Site A", "Building", 10L);
        add(model, 21, "Data", "Data Directory", 20L);
        add(model, 22, "Meter 1", "Data", 21L);
        add(model, 23, "Clean", "Clean Data", 22L);
        add(model, 24, "Analyses", "Analyses Directory", 20L);
        add(model, 25, "Analysis 1", "Analysis", 24L);
        add(model, 26, "ISO", "Directory", 20L);
        add(model, 27, "Action Plans", "Action Plan Directory v2", 26L);
        add(model, 28, "Inner data", "Data Directory", 21L);
        add(model, 29, "Contracts", "Energy Contracting Directory", 20L);
        add(model, 30, "Other Group", "Group", 12L);
        add(model, 31, "Site B", "Building", 20L);
        add(model, 32, "Data B", "Data Directory", 31L);
        add(model, 33, "Data sources", "Data Source Directory", 20L);
        model.addRelationship(40, 30, MEMBER_READ);
    }

    private SiteAreas areas() {
        return new SiteAreas(model, 20, null);
    }

    private static Map<Long, UserAreas> assign(Object... pairs) {
        Map<Long, UserAreas> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put(((Number) pairs[i]).longValue(), (UserAreas) pairs[i + 1]);
        return map;
    }

    private Integer membership(long user, RightsModel.Node group) {
        return Rights.membershipsOf(model, user).get(group.id);
    }

    @Test
    public void findsTopmostDirectoriesAndTheWay() {
        SiteAreas areas = areas();
        assertEquals(1, areas.getDirectories(Area.DATA).size());
        assertEquals("topmost only", 21L, areas.getDirectories(Area.DATA).get(0).id);
        assertEquals(27L, areas.getDirectories(Area.ISO).get(0).id);
        assertEquals(29L, areas.getDirectories(Area.FINANCE).get(0).id);
        assertEquals(33L, areas.getDirectories(Area.CONFIG).get(0).id);
        assertTrue(areas.getDirectories(Area.OPERATIONS).isEmpty());
        assertEquals("the plain directory on the way to the action plans", 1, areas.getPathNodes().size());
        assertEquals(26L, areas.getPathNodes().get(0).id);
        assertEquals(Area.DATA, areas.areaOfDirectory(21));
        assertNull("not below another building", areas.areaOfDirectory(32));
        assertNull(areas.areaOfDirectory(28));
        assertFalse(areas.usesAreas());
    }

    @Test
    public void createsGroupsOwnersAndMemberships() {
        RightsPlan plan = areas().plan(assign(
                40, new UserAreas().level(Area.DATA, Level.DELETE).level(Area.ISO, Level.EDIT),
                41, new UserAreas().level(Area.ANALYSIS, Level.VIEW)), true);
        PlanSimulator.apply(model, plan);
        SiteAreas areas = areas();
        assertTrue(areas.usesAreas());
        RightsModel.Node data = areas.getGroup(Area.DATA);
        RightsModel.Node iso = areas.getGroup(Area.ISO);
        RightsModel.Node analysis = areas.getGroup(Area.ANALYSIS);
        RightsModel.Node access = areas.getAccessGroup();
        assertEquals("Site A – Daten", data.name);
        assertEquals("Site A – Zugang", access.name);
        assertNull("no level in finance: no group", areas.getGroup(Area.FINANCE));
        /* ownership */
        assertTrue(model.has(21, data.id, OWNER));
        assertTrue("contents with includeSubtree", model.has(22, data.id, OWNER));
        assertTrue(model.has(23, data.id, OWNER));
        assertTrue(model.has(27, iso.id, OWNER));
        assertTrue(model.has(24, analysis.id, OWNER));
        assertFalse("other areas stay apart", model.has(24, data.id, OWNER));
        assertFalse("not the other building", model.has(32, data.id, OWNER));
        assertTrue(model.has(20, access.id, OWNER));
        assertTrue(model.has(access.id, 20, ROOT));
        assertTrue("the way to the action plans", model.has(26, access.id, OWNER));
        assertFalse("area groups never own the site", model.has(20, data.id, OWNER));
        assertFalse("access does not own area directories", model.has(21, access.id, OWNER));
        /* memberships */
        assertEquals(Integer.valueOf(Rights.ALL), membership(40, data));
        assertEquals(Integer.valueOf(Level.EDIT.mask), membership(40, iso));
        assertEquals(Integer.valueOf(Rights.READ), membership(40, access));
        assertEquals(Integer.valueOf(Rights.READ), membership(41, analysis));
        assertEquals("analyses imply reading the data", Integer.valueOf(Rights.READ), membership(41, data));
        assertEquals(Integer.valueOf(Rights.READ), membership(41, access));
        assertNull(membership(42, access));
        assertEquals("other memberships untouched", Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 40).get(30L));
        assertTrue(plan.count(RightsPlan.ActionType.ADD_RELATIONSHIP, RightsPlan.Category.AREA_IMPLIED) == 1);

        /* read back: implied view is not explicit */
        Map<Long, UserAreas> current = areas.current();
        assertEquals(Level.DELETE, current.get(40L).levels.get(Area.DATA));
        assertEquals(Level.EDIT, current.get(40L).levels.get(Area.ISO));
        assertNull(current.get(41L).levels.get(Area.DATA));
        assertTrue(current.get(41L).implied.contains(Area.DATA));
        assertEquals(Level.VIEW, current.get(41L).effective(Area.DATA));
        assertFalse(current.get(40L).manage);

        /* second run plans nothing */
        RightsPlan again = areas.plan(assign(
                40, new UserAreas().level(Area.DATA, Level.DELETE).level(Area.ISO, Level.EDIT),
                41, new UserAreas().level(Area.ANALYSIS, Level.VIEW)), true);
        assertTrue(again.getActions().toString(), again.isEmpty());
    }

    @Test
    public void costCentresBelongToFinanceAndViewsToAnalyses() {
        /* tender point 15 (user 2026-12-28): an existing site with areas gets "Kostenstellen" and "Sichten" later */
        PlanSimulator.apply(model, areas().plan(assign(
                40, new UserAreas().level(Area.FINANCE, Level.EDIT).level(Area.ANALYSIS, Level.VIEW)), true));
        add(model, 50, "Kostenstellen", "Cost Center Directory", 20L);
        add(model, 51, "KST 100", "Cost Center", 50L);
        add(model, 52, "Meter 1", "Link", 51L);
        add(model, 53, "Sichten", "View Directory", 20L);
        add(model, 54, "Strom", "View Directory", 53L);
        SiteAreas areas = areas();
        assertEquals(Area.FINANCE, areas.areaOfDirectory(50));
        assertEquals(Area.ANALYSIS, areas.areaOfDirectory(53));
        assertNull("a view inside a view is no area directory of its own", areas.areaOfDirectory(54));
        assertTrue(areas.getDirectories(Area.FINANCE).stream().anyMatch(n -> n.id == 50));
        assertEquals(2, areas.getDirectories(Area.ANALYSIS).size());

        /* the preview without changes (completeness check) adds the missing owners, with the contents */
        RightsPlan check = areas.plan(new LinkedHashMap<>(), true);
        RightsModel.Node finance = areas.getGroup(Area.FINANCE);
        RightsModel.Node analysis = areas.getGroup(Area.ANALYSIS);
        assertTrue(check.count(RightsPlan.ActionType.ADD_RELATIONSHIP, RightsPlan.Category.AREA_OWNER) >= 5);
        PlanSimulator.apply(model, check);
        assertTrue(model.has(50, finance.id, OWNER));
        assertTrue(model.has(52, finance.id, OWNER));
        assertTrue(model.has(53, analysis.id, OWNER));
        assertTrue(model.has(54, analysis.id, OWNER));
        assertFalse(model.has(50, analysis.id, OWNER));
        assertTrue(areas().plan(new LinkedHashMap<>(), true).isEmpty());
    }

    @Test
    public void missingAreasStayAndImpliedViewGoesWithItsSource() {
        PlanSimulator.apply(model, areas().plan(assign(41, new UserAreas().level(Area.ANALYSIS, Level.EDIT).level(Area.ISO, Level.VIEW)), false));
        /* only ISO changes: analyses and the implied data view stay */
        PlanSimulator.apply(model, areas().plan(assign(41, new UserAreas().level(Area.ISO, Level.EDIT)), false));
        SiteAreas areas = areas();
        assertEquals(Integer.valueOf(Level.EDIT.mask), membership(41, areas.getGroup(Area.ANALYSIS)));
        assertEquals(Integer.valueOf(Rights.READ), membership(41, areas.getGroup(Area.DATA)));
        assertEquals(Integer.valueOf(Level.EDIT.mask), membership(41, areas.getGroup(Area.ISO)));
        /* removing analyses removes the implied data view */
        RightsPlan remove = areas.plan(assign(41, new UserAreas().level(Area.ANALYSIS, Level.NONE)), false);
        assertEquals(1, remove.count(RightsPlan.ActionType.REMOVE_RELATIONSHIP, RightsPlan.Category.AREA_IMPLIED));
        PlanSimulator.apply(model, remove);
        areas = areas();
        assertNull(membership(41, areas.getGroup(Area.DATA)));
        assertNull(membership(41, areas.getGroup(Area.ANALYSIS)));
        assertEquals("still in ISO, still has access", Integer.valueOf(Rights.READ), membership(41, areas.getAccessGroup()));
        /* an explicit data view survives the removal of finance */
        PlanSimulator.apply(model, areas.plan(assign(41, new UserAreas().level(Area.FINANCE, Level.VIEW).level(Area.DATA, Level.VIEW)), false));
        PlanSimulator.apply(model, areas().plan(assign(41, new UserAreas().level(Area.FINANCE, Level.NONE).level(Area.DATA, Level.VIEW)), false));
        assertEquals(Integer.valueOf(Rights.READ), membership(41, areas().getGroup(Area.DATA)));
        /* no area left: access goes too */
        PlanSimulator.apply(model, areas().plan(assign(41, new UserAreas().level(Area.DATA, Level.NONE).level(Area.ISO, Level.NONE)), false));
        assertNull(membership(41, areas().getAccessGroup()));
        assertFalse(areas().current().containsKey(41L));
    }

    @Test
    public void manageAdministersTheGroupsWithoutContentRights() {
        add(model, 50, "Administration", "Administration Directory", 20L);
        add(model, 51, "Groups", "Group Directory", 50L);
        add(model, 54, "Users", "User Directory", 50L);
        add(model, 55, "Dora", "User", 54L);
        PlanSimulator.apply(model, areas().plan(assign(
                41, new UserAreas().manage(true),
                40, new UserAreas().level(Area.OPERATIONS, Level.EDIT)), false));
        SiteAreas areas = areas();
        RightsModel.Node manage = areas.getManageGroup();
        assertNotNull(manage);
        assertEquals(Integer.valueOf(Rights.ALL), membership(41, manage));
        assertTrue(model.has(50, manage.id, OWNER));
        assertTrue(model.has(51, manage.id, OWNER));
        assertTrue(model.has(55, manage.id, OWNER));
        assertTrue("managers set the levels", model.has(areas.getAccessGroup().id, manage.id, OWNER));
        assertNull("no group for an area nobody has", areas.getGroup(Area.DATA));
        assertNull("managers get no content rights", membership(41, areas.getAccessGroup()));
        assertTrue(areas.current().get(41L).manage);
        /* a later area group is owned by the managers too */
        PlanSimulator.apply(model, areas.plan(assign(42, new UserAreas().level(Area.DATA, Level.VIEW)), false));
        assertTrue(model.has(areas().getGroup(Area.DATA).id, manage.id, OWNER));
        assertTrue(areas().plan(assign(41, new UserAreas().manage(true)), false).isEmpty());
    }

    @Test
    public void convertsTheOldPresets() {
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(sharing(40, SiteSharing.Preset.VIEW,
                41, SiteSharing.Preset.EDIT, 42, SiteSharing.Preset.MANAGE), true));
        RightsModel.Node oldView = new SiteSharing(model, 20, null).getGroup(SiteSharing.Preset.VIEW);
        RightsModel.Node oldEdit = new SiteSharing(model, 20, null).getGroup(SiteSharing.Preset.EDIT);
        RightsModel.Node oldManage = new SiteSharing(model, 20, null).getGroup(SiteSharing.Preset.MANAGE);

        RightsPlan conversion = areas().convert(true);
        assertTrue(conversion.count(RightsPlan.ActionType.REMOVE_RELATIONSHIP, RightsPlan.Category.LEGACY) > 0);
        assertTrue("per user the new memberships come first", conversionRemovesOnlyAfterAddsPerUser(conversion));
        PlanSimulator.apply(model, conversion);

        SiteAreas areas = areas();
        for (Area area : new Area[]{Area.DATA, Area.ISO, Area.ANALYSIS, Area.CONFIG, Area.FINANCE}) {
            assertEquals(area.name(), Integer.valueOf(Rights.READ), membership(40, areas.getGroup(area)));
            assertEquals(area.name(), Integer.valueOf(Level.EDIT.mask), membership(41, areas.getGroup(area)));
            assertEquals(area.name(), Integer.valueOf(Level.EDIT.mask), membership(42, areas.getGroup(area)));
        }
        assertNull(membership(40, oldView));
        assertNull(membership(41, oldEdit));
        assertNull("the manager no longer edits through Bearbeiten", membership(42, oldEdit));
        assertEquals("Verwalten stays", Integer.valueOf(Rights.ALL), membership(42, oldManage));
        assertEquals(oldManage.id, areas.getManageGroup().id);
        assertTrue(areas.current().get(42L).manage);
        assertTrue("old groups stay (empty)", model.get(oldView.id) != null);
        assertTrue(areas.convert(true).getActions().toString(), areas.convert(true).count(RightsPlan.ActionType.REMOVE_RELATIONSHIP, null) == 0);
    }

    private static boolean conversionRemovesOnlyAfterAddsPerUser(RightsPlan plan) {
        /* the plan keeps the planning order; per user all adds come before the LEGACY removals */
        Map<String, Boolean> removed = new LinkedHashMap<>();
        for (RightsPlan.Action action : plan.getActions()) {
            if (action.getType() == RightsPlan.ActionType.CREATE_OBJECT) continue;
            String user = action.getFrom().toString();
            if (action.getCategory() == RightsPlan.Category.LEGACY) removed.put(user, true);
            else if (action.getType() == RightsPlan.ActionType.ADD_RELATIONSHIP && removed.containsKey(user)) return false;
        }
        return true;
    }

    private static Map<Long, SiteSharing.Preset> sharing(Object... pairs) {
        Map<Long, SiteSharing.Preset> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put(((Number) pairs[i]).longValue(), (SiteSharing.Preset) pairs[i + 1]);
        return map;
    }

    @Test
    public void existingNotesBelongToOperationsToo() {
        add(model, 34, "Notes", "Data Notes", 22L);
        PlanSimulator.apply(model, areas().plan(assign(40, new UserAreas().level(Area.DATA, Level.VIEW).level(Area.OPERATIONS, Level.EDIT)), true));
        SiteAreas areas = areas();
        assertTrue(model.has(34, areas.getGroup(Area.DATA).id, OWNER));
        assertTrue(model.has(34, areas.getGroup(Area.OPERATIONS).id, OWNER));
        assertFalse("rows stay with the data group", model.has(22, areas.getGroup(Area.OPERATIONS).id, OWNER));
    }

    @Test
    public void keepsRightsGrantedByRole() {
        PlanSimulator.apply(model, areas().plan(assign(40, new UserAreas().level(Area.DATA, Level.EDIT)), false));
        RightsModel.Node data = areas().getGroup(Area.DATA);
        add(model, 60, "Admins", "User Role", 12L);
        model.addRelationship(60, data.id, ROLE_READ);
        model.addRelationship(60, data.id, ROLE_DELETE);
        model.addRelationship(60, 40, ROLE_MEMBER);
        PlanSimulator.apply(model, areas().plan(assign(40, new UserAreas().level(Area.DATA, Level.NONE)), false));
        assertEquals(Integer.valueOf(Rights.READ | Rights.DELETE), membership(40, data));
    }

    @Test
    public void levelsAndRules() {
        assertEquals(Level.NONE, Level.ofMask(0));
        assertEquals(Level.VIEW, Level.ofMask(Rights.READ | Rights.WRITE));
        assertEquals(Level.EDIT, Level.ofMask(Level.EDIT.mask));
        assertEquals(Level.DELETE, Level.ofMask(Rights.ALL));
        assertEquals(Area.FINANCE, Area.ofDirectoryClass("Energy Contracting Directory"));
        assertEquals(Area.OPERATIONS, Area.ofDirectoryClass("Alarm Directory"));
        assertNull(Area.ofDirectoryClass("Directory"));
        assertTrue(SiteAreas.isSettingsAttribute("Clean Data", "Limits Configuration"));
        assertTrue(SiteAreas.isSettingsAttribute("Data", "Alarm Config"));
        assertFalse(SiteAreas.isSettingsAttribute("Data", "Value"));
        assertFalse(SiteAreas.isSettingsAttribute("Analysis", "Analysis File"));
        UserAreas manager = SiteAreas.presetLevels(SiteSharing.Preset.MANAGE);
        assertTrue(manager.manage);
        assertEquals(Level.EDIT, manager.levels.get(Area.OPERATIONS));
    }

    @Test
    public void operationIsTheSeventhAreaWithItsOwnLevel() {
        assertEquals(7, Area.values().length);
        assertEquals(Area.OPERATION, Area.ofDirectoryClass(SiteAreas.CLASS_CONTROL_POINT_DIRECTORY));
        assertTrue(Level.OPERATE.validFor(Area.OPERATION));
        assertFalse(Level.OPERATE.validFor(Area.DATA));
        assertEquals(Integer.valueOf(Rights.READ | Rights.EXECUTE), Integer.valueOf(Level.OPERATE.mask));
        assertEquals(Level.OPERATE, Level.ofMask(Area.OPERATION, Rights.READ | Rights.EXECUTE));
        assertEquals("other areas know no OPERATE", Level.VIEW, Level.ofMask(Area.DATA, Rights.READ | Rights.EXECUTE));
        assertEquals(Level.VIEW, Level.ofMask(Rights.READ | Rights.EXECUTE));
        assertEquals(Level.EDIT, Level.ofMask(Area.OPERATION, Level.EDIT.mask));
        assertEquals(Level.DELETE, Level.ofMask(Area.OPERATION, Rights.ALL));
        assertEquals(Area.OPERATION, SiteAreas.areaOfGroupName("Site A – Bedienung"));
        assertEquals(Area.OPERATION, SiteAreas.areaOfGroupName("Site A - Operation"));
        assertEquals(Area.OPERATIONS, SiteAreas.areaOfGroupName("Site A – Betrieb"));
        assertEquals(Area.OPERATIONS, SiteAreas.areaOfGroupName("Site A - Operations"));
        assertTrue(Area.implying(Area.OPERATION).isEmpty());
        for (SiteSharing.Preset preset : SiteSharing.Preset.values()) {
            assertFalse("presets never grant operating devices", SiteAreas.presetLevels(preset).levels.containsKey(Area.OPERATION));
        }
    }

    @Test
    public void operateCreatesGroupAndDirectoryOnce() {
        RightsPlan plan = areas().plan(assign(40, new UserAreas().level(Area.OPERATION, Level.OPERATE)), true);
        assertEquals(1, plan.getActions().stream().filter(a -> a.getType() == RightsPlan.ActionType.CREATE_OBJECT
                && SiteAreas.CLASS_CONTROL_POINT_DIRECTORY.equals(a.getObject().getClassName())).count());
        PlanSimulator.apply(model, plan);
        SiteAreas areas = areas();
        RightsModel.Node group = areas.getGroup(Area.OPERATION);
        assertEquals("Site A – Bedienung", group.name);
        assertEquals(1, areas.getDirectories(Area.OPERATION).size());
        RightsModel.Node directory = areas.getDirectories(Area.OPERATION).get(0);
        assertEquals("Steuerungen", directory.name);
        assertEquals(SiteAreas.CLASS_CONTROL_POINT_DIRECTORY, directory.className);
        assertEquals("Control Points", directory.localNames.get("en"));
        assertTrue(model.has(directory.id, group.id, OWNER));
        assertEquals(Integer.valueOf(Rights.READ | Rights.EXECUTE), membership(40, group));
        assertEquals(Level.OPERATE, areas.current().get(40L).levels.get(Area.OPERATION));
        assertEquals(Integer.valueOf(Rights.READ), membership(40, areas.getAccessGroup()));
        assertTrue("nothing planned the second time", areas.plan(assign(40, new UserAreas().level(Area.OPERATION, Level.OPERATE)), true).getActions().isEmpty());

        PlanSimulator.apply(model, areas.plan(assign(41, new UserAreas().level(Area.OPERATION, Level.EDIT)), true));
        assertEquals("no second directory", 1, areas().getDirectories(Area.OPERATION).size());
        assertEquals(Level.EDIT, areas().current().get(41L).levels.get(Area.OPERATION));
    }

    @Test
    public void presetsAndConversionLeaveOperationAlone() {
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(sharing(41, SiteSharing.Preset.EDIT), true));
        PlanSimulator.apply(model, areas().convert(true));
        SiteAreas areas = areas();
        assertNotNull(areas.getGroup(Area.DATA));
        assertNull("conversion creates no Bedienung group", areas.getGroup(Area.OPERATION));
        assertTrue(areas.getDirectories(Area.OPERATION).isEmpty());
        /* a preset shorthand keeps an explicit Bedienung level */
        PlanSimulator.apply(model, areas.plan(assign(41, new UserAreas().level(Area.OPERATION, Level.OPERATE)), false));
        PlanSimulator.apply(model, areas().plan(assign(41, SiteAreas.presetLevels(SiteSharing.Preset.VIEW)), false));
        assertEquals(Level.OPERATE, areas().current().get(41L).levels.get(Area.OPERATION));
        assertEquals(Level.VIEW, areas().current().get(41L).effective(Area.DATA));
    }

    @Test
    public void operateOutsideOperationIsNotPlanned() {
        RightsPlan plan = areas().plan(assign(40, new UserAreas().level(Area.DATA, Level.OPERATE)), false);
        assertFalse(plan.getWarnings().isEmpty());
        assertNull(plan.getActions().stream().filter(a -> a.getCategory() == RightsPlan.Category.AREA_MEMBERSHIP).findAny().orElse(null));
    }

    @Test
    public void groupNames() {
        assertEquals(Area.DATA, SiteAreas.areaOfGroupName("Site A – Daten"));
        assertEquals(Area.DATA, SiteAreas.areaOfGroupName("Site A - data"));
        assertEquals(Area.CONFIG, SiteAreas.areaOfGroupName(SiteAreas.groupName("Site A", Area.CONFIG)));
        assertEquals(Area.ISO, SiteAreas.areaOfGroupName("Site A — ISO 50001"));
        assertNull(SiteAreas.areaOfGroupName("Site A – Ansehen"));
        assertNull(SiteAreas.areaOfGroupName("Daten"));
        assertNull(SiteAreas.areaOfGroupName(null));
        assertTrue(SiteAreas.isAccessGroupName("Site A – Zugang"));
        assertTrue(SiteAreas.isAccessGroupName("Site A - Access"));
        assertFalse(SiteAreas.isAccessGroupName("Zugang"));
        assertTrue(SiteAreas.isManageGroupName("Site A – Verwalten"));
        assertTrue(SiteAreas.isManageGroupName("Site A - Manage"));
        assertFalse(SiteAreas.isManageGroupName("Site A – Bearbeiten"));
        assertFalse(SiteAreas.isManageGroupName("Verwalten"));
    }
}
