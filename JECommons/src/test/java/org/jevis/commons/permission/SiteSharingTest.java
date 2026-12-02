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

import org.junit.Before;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.jevis.api.JEVisConstants.ObjectRelationship.*;
import static org.jevis.commons.permission.PermissionConsistencyCheckTest.add;
import static org.junit.Assert.*;

public class SiteSharingTest {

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
        add(model, 30, "Other Group", "Group", 12L);
        model.addRelationship(40, 30, MEMBER_READ);
        model.addRelationship(40, 30, MEMBER_WRITE);
    }

    private Map<Long, SiteSharing.Preset> assign(Object... pairs) {
        Map<Long, SiteSharing.Preset> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put(((Number) pairs[i]).longValue(), (SiteSharing.Preset) pairs[i + 1]);
        return map;
    }

    private RightsModel.Node group(SiteSharing.Preset preset) {
        return new SiteSharing(model, 20, null).getGroup(preset);
    }

    @Test
    public void createsDirectoriesGroupsOwnerEntryPointAndMemberships() {
        SiteSharing sharing = new SiteSharing(model, 20, null);
        RightsPlan plan = sharing.plan(assign(40, SiteSharing.Preset.VIEW, 41, SiteSharing.Preset.MANAGE), true);
        PlanSimulator.apply(model, plan);

        RightsModel.Node admin = model.getChildren(20, "Administration Directory").get(0);
        RightsModel.Node groupDir = model.getChildren(admin.id, "Group Directory").get(0);
        RightsModel.Node view = group(SiteSharing.Preset.VIEW);
        RightsModel.Node manage = group(SiteSharing.Preset.MANAGE);
        assertNotNull(view);
        assertNotNull(manage);
        assertNull("no group for an unused preset", group(SiteSharing.Preset.EDIT));
        assertEquals("Site A – Ansehen", view.name);
        assertEquals(groupDir.id, (long) view.getParentId());
        for (RightsModel.Node group : new RightsModel.Node[]{view, manage}) {
            assertTrue(model.has(20, group.id, OWNER));
            assertTrue(model.has(group.id, 20, ROOT));
        }
        assertTrue(model.has(21, view.id, OWNER));
        assertTrue(model.has(22, view.id, OWNER));
        /* managers read the contents through "Ansehen" and get no delete right on them (2026-12-02) */
        assertFalse(model.has(21, manage.id, OWNER));
        assertFalse(model.has(22, manage.id, OWNER));
        assertFalse("administration stays private for viewers", model.has(admin.id, view.id, OWNER));
        assertTrue("site managers read the way to their groups and users", model.has(admin.id, manage.id, OWNER));
        assertEquals(Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 40).get(view.id));
        assertNull(Rights.membershipsOf(model, 40).get(manage.id));
        assertEquals(Integer.valueOf(Rights.ALL), Rights.membershipsOf(model, 41).get(manage.id));
        assertEquals("other memberships untouched", Integer.valueOf(Rights.READ | Rights.WRITE), Rights.membershipsOf(model, 40).get(30L));
        assertTrue(Rights.membershipsOf(model, 42).isEmpty());
    }

    @Test
    public void secondRunPlansNothing() {
        Map<Long, SiteSharing.Preset> choice = assign(40, SiteSharing.Preset.VIEW, 41, SiteSharing.Preset.EDIT);
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(choice, true));
        RightsPlan second = new SiteSharing(model, 20, null).plan(choice, true);
        assertTrue(second.getActions().toString(), second.isEmpty());
    }

    @Test
    public void currentPresetsAreReadBack() {
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(40, SiteSharing.Preset.VIEW, 41, SiteSharing.Preset.EDIT), false));
        Map<Long, SiteSharing.Preset> current = new SiteSharing(model, 20, null).currentPresets();
        assertEquals(2, current.size());
        assertEquals(SiteSharing.Preset.VIEW, current.get(40L));
        assertEquals(SiteSharing.Preset.EDIT, current.get(41L));
    }

    @Test
    public void changingPresetMovesUserBetweenGroups() {
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(40, SiteSharing.Preset.VIEW), false));
        RightsPlan change = new SiteSharing(model, 20, null).plan(assign(40, SiteSharing.Preset.EDIT), false);
        PlanSimulator.apply(model, change);
        RightsModel.Node view = group(SiteSharing.Preset.VIEW);
        RightsModel.Node edit = group(SiteSharing.Preset.EDIT);
        assertNull(Rights.membershipsOf(model, 40).get(view.id));
        assertEquals(Integer.valueOf(SiteSharing.Preset.EDIT.mask), Rights.membershipsOf(model, 40).get(edit.id));
        assertEquals(1, change.count(RightsPlan.ActionType.REMOVE_RELATIONSHIP, RightsPlan.Category.MEMBERSHIP));

        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(40, SiteSharing.Preset.NONE), false));
        assertNull(Rights.membershipsOf(model, 40).get(edit.id));
        assertEquals(Integer.valueOf(Rights.READ | Rights.WRITE), Rights.membershipsOf(model, 40).get(30L));
        assertTrue(new SiteSharing(model, 20, null).currentPresets().isEmpty());
    }

    @Test
    public void reusesExistingGroupsAndDirectories() {
        add(model, 50, "Administration", "Administration Directory", 20L);
        add(model, 51, "Groups", "Group Directory", 50L);
        add(model, 52, "Site A - View", "Group", 51L);
        add(model, 53, "Renamed – Bearbeiten", "Group", 51L);
        model.addRelationship(20, 53, OWNER);
        RightsPlan plan = new SiteSharing(model, 20, null).plan(assign(40, SiteSharing.Preset.VIEW, 41, SiteSharing.Preset.EDIT), false);
        assertEquals(0, plan.count(RightsPlan.ActionType.CREATE_OBJECT, null));
        PlanSimulator.apply(model, plan);
        assertEquals(Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 40).get(52L));
        assertEquals(Integer.valueOf(SiteSharing.Preset.EDIT.mask), Rights.membershipsOf(model, 41).get(53L));
        assertTrue(model.has(52, 20, ROOT));
    }

    @Test
    public void manageGroupOwnsTheAdministrationOfTheSite() {
        /* E10.1: site managers manage the users and groups of their site */
        add(model, 50, "Administration", "Administration Directory", 20L);
        add(model, 51, "Groups", "Group Directory", 50L);
        add(model, 54, "Users", "User Directory", 50L);
        add(model, 55, "Dora", "User", 54L);
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.MANAGE, 40, SiteSharing.Preset.VIEW), false));
        RightsModel.Node manage = group(SiteSharing.Preset.MANAGE);
        RightsModel.Node view = group(SiteSharing.Preset.VIEW);
        assertTrue(model.has(50, manage.id, OWNER));
        assertTrue(model.has(51, manage.id, OWNER));
        assertTrue(model.has(54, manage.id, OWNER));
        assertTrue(model.has(55, manage.id, OWNER));
        assertTrue(model.has(view.id, manage.id, OWNER));
        assertTrue(model.has(manage.id, manage.id, OWNER));
        /* only "Verwalten" administers */
        assertFalse(model.has(50, view.id, OWNER));
        assertFalse(model.has(51, view.id, OWNER));
        assertEquals(0, new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.MANAGE, 40, SiteSharing.Preset.VIEW), false).getActions().size());
    }

    @Test
    public void keepsRightsGrantedByRole() {
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(40, SiteSharing.Preset.MANAGE), false));
        RightsModel.Node manage = group(SiteSharing.Preset.MANAGE);
        add(model, 60, "Admins", "User Role", 12L);
        model.addRelationship(60, manage.id, ROLE_READ);
        model.addRelationship(60, manage.id, ROLE_DELETE);
        model.addRelationship(60, 40, ROLE_MEMBER);
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(40, SiteSharing.Preset.VIEW), false));
        assertEquals(Integer.valueOf(Rights.READ | Rights.DELETE), Rights.membershipsOf(model, 40).get(manage.id));
    }

    // ---------------------------------------------------------------- site managers read the contents (2026-12-02)

    private static int count(RightsPlan plan, RightsPlan.ActionType type, RightsPlan.Category category) {
        return plan.count(type, category);
    }

    @Test
    public void managerReadsTheSiteThroughTheViewGroup() {
        /* no VIEW group yet: it is created for the manager, like any preset group */
        RightsPlan plan = new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.MANAGE), false);
        assertEquals(1, count(plan, RightsPlan.ActionType.ADD_RELATIONSHIP, RightsPlan.Category.MANAGER_READ));
        PlanSimulator.apply(model, plan);
        RightsModel.Node view = group(SiteSharing.Preset.VIEW);
        RightsModel.Node manage = group(SiteSharing.Preset.MANAGE);
        assertNotNull("VIEW group created for the manager", view);
        assertTrue(model.has(20, view.id, OWNER));
        assertTrue(model.has(view.id, 20, ROOT));
        assertTrue("the manager administers the VIEW group", model.has(view.id, manage.id, OWNER));
        assertFalse("contents stay unshared without subtree", model.has(21, view.id, OWNER));
        assertEquals(Integer.valueOf(Rights.ALL), Rights.membershipsOf(model, 41).get(manage.id));
        assertEquals("only READ in VIEW", Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 41).get(view.id));
        /* still a manager, not a viewer */
        assertEquals(SiteSharing.Preset.MANAGE, new SiteSharing(model, 20, null).currentPresets().get(41L));
        /* unchanged request and completeness check plan nothing */
        RightsPlan again = new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.MANAGE), false);
        assertTrue(again.getActions().toString(), again.isEmpty());
        RightsPlan check = new SiteSharing(model, 20, null).plan(assign(), false);
        assertTrue(check.getActions().toString(), check.isEmpty());
    }

    @Test
    public void managerReadsContentsOwnedByTheViewGroup() {
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.MANAGE), true));
        RightsModel.Node view = group(SiteSharing.Preset.VIEW);
        assertTrue(model.has(22, view.id, OWNER));
        assertEquals(Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 41).get(view.id));
    }

    @Test
    public void completenessAddsTheMissingReadForCurrentManagers() {
        /* a manager set up before 2026-12-02 has no READ in VIEW */
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(40, SiteSharing.Preset.VIEW), false));
        RightsModel.Node view = group(SiteSharing.Preset.VIEW);
        add(model, 70, "Site A – Verwalten", "Group", view.getParentId());
        model.addRelationship(20, 70, OWNER);
        for (int type = MEMBER_READ; type <= MEMBER_DELETE; type++) model.addRelationship(41, 70, type);
        RightsPlan check = new SiteSharing(model, 20, null).plan(assign(), false);
        assertEquals(1, count(check, RightsPlan.ActionType.ADD_RELATIONSHIP, RightsPlan.Category.MANAGER_READ));
        assertEquals(0, count(check, RightsPlan.ActionType.ADD_RELATIONSHIP, RightsPlan.Category.MEMBERSHIP));
        assertEquals(0, check.count(RightsPlan.ActionType.REMOVE_RELATIONSHIP, null));
        PlanSimulator.apply(model, check);
        assertEquals(Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 41).get(view.id));
        assertEquals("the manager mask is not touched", Integer.valueOf(Rights.ALL), Rights.membershipsOf(model, 41).get(70L));
        assertTrue(new SiteSharing(model, 20, null).plan(assign(), false).isEmpty());
        /* the viewer is unaffected */
        assertEquals(Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 40).get(view.id));
        assertEquals(SiteSharing.Preset.VIEW, new SiteSharing(model, 20, null).currentPresets().get(40L));
    }

    @Test
    public void leavingManagerLosesTheImpliedRead() {
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.MANAGE, 40, SiteSharing.Preset.VIEW), false));
        RightsModel.Node view = group(SiteSharing.Preset.VIEW);
        RightsPlan toEdit = new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.EDIT), false);
        assertEquals(1, count(toEdit, RightsPlan.ActionType.REMOVE_RELATIONSHIP, RightsPlan.Category.MANAGER_READ));
        assertEquals(0, count(toEdit, RightsPlan.ActionType.ADD_RELATIONSHIP, RightsPlan.Category.MANAGER_READ));
        PlanSimulator.apply(model, toEdit);
        RightsModel.Node edit = group(SiteSharing.Preset.EDIT);
        assertNull(Rights.membershipsOf(model, 41).get(view.id));
        assertNull(Rights.membershipsOf(model, 41).get(group(SiteSharing.Preset.MANAGE).id));
        assertEquals(Integer.valueOf(SiteSharing.Preset.EDIT.mask), Rights.membershipsOf(model, 41).get(edit.id));
        assertEquals(SiteSharing.Preset.EDIT, new SiteSharing(model, 20, null).currentPresets().get(41L));
        assertEquals("viewer unaffected", Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 40).get(view.id));
        assertTrue(new SiteSharing(model, 20, null).plan(assign(), false).isEmpty());

        /* back to MANAGE adds it again; MANAGE -> VIEW keeps the READ; NONE removes it */
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.MANAGE), false));
        assertEquals(Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 41).get(view.id));
        RightsPlan toView = new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.VIEW), false);
        assertEquals(0, count(toView, RightsPlan.ActionType.REMOVE_RELATIONSHIP, RightsPlan.Category.MANAGER_READ));
        PlanSimulator.apply(model, toView);
        assertEquals(Integer.valueOf(Rights.READ), Rights.membershipsOf(model, 41).get(view.id));
        assertEquals(SiteSharing.Preset.VIEW, new SiteSharing(model, 20, null).currentPresets().get(41L));
        PlanSimulator.apply(model, new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.MANAGE), false));
        RightsPlan toNone = new SiteSharing(model, 20, null).plan(assign(41, SiteSharing.Preset.NONE), false);
        assertEquals(1, count(toNone, RightsPlan.ActionType.REMOVE_RELATIONSHIP, RightsPlan.Category.MANAGER_READ));
        PlanSimulator.apply(model, toNone);
        assertNull(Rights.membershipsOf(model, 41).get(view.id));
        assertNull(new SiteSharing(model, 20, null).currentPresets().get(41L));
    }

    @Test
    public void presetOfMask() {
        assertEquals(SiteSharing.Preset.VIEW, SiteSharing.Preset.ofMask(Rights.READ));
        assertEquals(SiteSharing.Preset.EDIT, SiteSharing.Preset.ofMask(Rights.READ | Rights.WRITE | Rights.EXECUTE | Rights.CREATE));
        assertEquals(SiteSharing.Preset.MANAGE, SiteSharing.Preset.ofMask(Rights.ALL));
        assertEquals(SiteSharing.Preset.NONE, SiteSharing.Preset.ofMask(0));
        assertNull(SiteSharing.Preset.ofMask(Rights.READ | Rights.DELETE));
    }
}
