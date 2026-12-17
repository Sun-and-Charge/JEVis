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
package org.jevis.rest;

import org.jevis.api.JEVisConstants.ObjectRelationship;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** E10.0: no rights can be granted that the granting user does not hold. */
public class RelationshipGrantTest {

    private static final long USER = 10, GROUP = 20, OTHER_GROUP = 21, ROLE = 30, OBJECT = 40;

    private static Map<Long, Set<Integer>> held(long group, Integer... types) {
        Map<Long, Set<Integer>> map = new HashMap<>();
        map.put(group, new HashSet<>(Arrays.asList(types)));
        return map;
    }

    @Test
    public void membershipNeedsTheSameMembership() {
        Map<Long, Set<Integer>> reader = held(GROUP, ObjectRelationship.MEMBER_READ, ObjectRelationship.MEMBER_WRITE);
        assertTrue(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_READ, USER, GROUP, reader, Collections.emptyMap()));
        assertTrue(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_WRITE, USER, GROUP, reader, Collections.emptyMap()));
        /* write on the group object alone was enough before */
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_DELETE, USER, GROUP, reader, Collections.emptyMap()));
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_READ, USER, OTHER_GROUP, reader, Collections.emptyMap()));
    }

    @Test
    public void siteManagersHoldAllRightsOfTheirGroups() {
        Map<Long, Set<Integer>> manager = held(GROUP, ObjectRelationship.MEMBER_READ, ObjectRelationship.MEMBER_WRITE,
                ObjectRelationship.MEMBER_EXECUTE, ObjectRelationship.MEMBER_CREATE, ObjectRelationship.MEMBER_DELETE);
        for (int type = ObjectRelationship.MEMBER_READ; type <= ObjectRelationship.MEMBER_DELETE; type++) {
            assertTrue(RelationshipGrant.mayGrant(false, type, USER, GROUP, manager, Collections.emptyMap()));
        }
    }

    @Test
    public void roleRightsAndRoleMembers() {
        Map<Long, Set<Integer>> reader = held(GROUP, ObjectRelationship.MEMBER_READ);
        assertEquals(ObjectRelationship.MEMBER_DELETE, RelationshipGrant.membershipFor(ObjectRelationship.ROLE_DELETE));
        assertTrue(RelationshipGrant.mayGrant(false, ObjectRelationship.ROLE_READ, ROLE, GROUP, reader, Collections.emptyMap()));
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.ROLE_WRITE, ROLE, GROUP, reader, Collections.emptyMap()));

        Map<Long, Set<Integer>> roleReads = held(GROUP, ObjectRelationship.ROLE_READ);
        assertTrue(RelationshipGrant.mayGrant(false, ObjectRelationship.ROLE_MEMBER, ROLE, USER, reader, roleReads));
        Map<Long, Set<Integer>> roleWrites = held(GROUP, ObjectRelationship.ROLE_READ, ObjectRelationship.ROLE_WRITE);
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.ROLE_MEMBER, ROLE, USER, reader, roleWrites));
    }

    // ---------------------------------------------------------------- finer site roles: managers grant area levels

    private static final long MANAGER = 11, MANAGE_GROUP = 50, DATA_GROUP = 51, ACCESS_GROUP = 52, EDIT_GROUP = 53,
            OTHER_SITE_MANAGE = 54, FREE_DATA_GROUP = 55;

    /** site A: "– Verwalten" owns "– Daten" and "– Zugang"; "– Daten" of another site is owned by "– Bearbeiten" */
    private static final RelationshipGrant.Groups GROUPS = new RelationshipGrant.Groups() {
        private final Map<Long, String> names = new HashMap<>();
        private final Map<Long, List<Long>> owners = new HashMap<>();

        {
            names.put(MANAGE_GROUP, "Site A – Verwalten");
            names.put(DATA_GROUP, "Site A – Daten");
            names.put(ACCESS_GROUP, "Site A – Zugang");
            names.put(EDIT_GROUP, "Site B – Bearbeiten");
            names.put(OTHER_SITE_MANAGE, "Site B – Verwalten");
            names.put(FREE_DATA_GROUP, "Site B – Daten");
            names.put(GROUP, "Plain group");
            owners.put(DATA_GROUP, Arrays.asList(MANAGE_GROUP));
            owners.put(ACCESS_GROUP, Arrays.asList(MANAGE_GROUP));
            owners.put(FREE_DATA_GROUP, Arrays.asList(EDIT_GROUP));
            owners.put(GROUP, Arrays.asList(MANAGE_GROUP));
        }

        @Override
        public String name(long id) {
            return names.get(id);
        }

        @Override
        public Collection<Long> owners(long id) {
            return owners.getOrDefault(id, Collections.emptyList());
        }
    };

    private static Map<Long, Set<Integer>> manager() {
        return held(MANAGE_GROUP, ObjectRelationship.MEMBER_READ, ObjectRelationship.MEMBER_WRITE,
                ObjectRelationship.MEMBER_EXECUTE, ObjectRelationship.MEMBER_CREATE, ObjectRelationship.MEMBER_DELETE);
    }

    @Test
    public void managersGrantAreaLevelsToOthers() {
        Map<Long, Set<Integer>> none = Collections.emptyMap();
        for (int type = ObjectRelationship.MEMBER_READ; type <= ObjectRelationship.MEMBER_DELETE; type++) {
            /* Daten "Bearbeiten" and more for another user, without holding anything in the area group */
            assertTrue(RelationshipGrant.mayGrant(false, type, USER, DATA_GROUP, manager(), none, MANAGER, GROUPS));
        }
        assertTrue(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_READ, USER, ACCESS_GROUP, manager(), none, MANAGER, GROUPS));
    }

    @Test
    public void managersDoNotGrantThemselves() {
        Map<Long, Set<Integer>> none = Collections.emptyMap();
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_WRITE, MANAGER, DATA_GROUP, manager(), none, MANAGER, GROUPS));
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_READ, MANAGER, ACCESS_GROUP, manager(), none, MANAGER, GROUPS));
    }

    @Test
    public void areaMembersOnlyGrantWhatTheyHold() {
        Map<Long, Set<Integer>> none = Collections.emptyMap();
        /* a member of the area group without the manage group: the E10.0 rule */
        Map<Long, Set<Integer>> member = held(DATA_GROUP, ObjectRelationship.MEMBER_READ, ObjectRelationship.MEMBER_WRITE);
        assertTrue(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_WRITE, USER, DATA_GROUP, member, none, MANAGER, GROUPS));
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_DELETE, USER, DATA_GROUP, member, none, MANAGER, GROUPS));
        /* a partial membership in "Verwalten" (without the delete right) does not make a manager */
        Map<Long, Set<Integer>> partial = held(MANAGE_GROUP, ObjectRelationship.MEMBER_READ, ObjectRelationship.MEMBER_WRITE);
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_READ, USER, DATA_GROUP, partial, none, MANAGER, GROUPS));
        /* the manager of another site */
        Map<Long, Set<Integer>> other = held(OTHER_SITE_MANAGE, ObjectRelationship.MEMBER_DELETE);
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_READ, USER, DATA_GROUP, other, none, MANAGER, GROUPS));
    }

    @Test
    public void groupsNotOwnedByAManageGroupKeepTheOldRule() {
        Map<Long, Set<Integer>> none = Collections.emptyMap();
        /* an area group owned by "– Bearbeiten" */
        Map<Long, Set<Integer>> editor = held(EDIT_GROUP, ObjectRelationship.MEMBER_READ, ObjectRelationship.MEMBER_WRITE,
                ObjectRelationship.MEMBER_EXECUTE, ObjectRelationship.MEMBER_CREATE, ObjectRelationship.MEMBER_DELETE);
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_READ, USER, FREE_DATA_GROUP, editor, none, MANAGER, GROUPS));
        /* a group without area name owned by "– Verwalten" */
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.MEMBER_READ, USER, GROUP, manager(), none, MANAGER, GROUPS));
        /* role rights and other relationships are not widened */
        assertFalse(RelationshipGrant.mayGrant(false, ObjectRelationship.ROLE_READ, ROLE, DATA_GROUP, manager(), none, MANAGER, GROUPS));
        assertFalse(RelationshipGrant.mayGrantAsManager(ObjectRelationship.OWNER, OBJECT, DATA_GROUP, manager(), MANAGER, GROUPS));
    }

    @Test
    public void sysAdminsAndOtherRelationships() {
        Map<Long, Set<Integer>> none = Collections.emptyMap();
        assertTrue(RelationshipGrant.mayGrant(true, ObjectRelationship.MEMBER_DELETE, USER, GROUP, none, none));
        /* sharing an object with a group (owner) stays a matter of the write right */
        assertTrue(RelationshipGrant.mayGrant(false, ObjectRelationship.OWNER, OBJECT, GROUP, none, none));
    }
}
