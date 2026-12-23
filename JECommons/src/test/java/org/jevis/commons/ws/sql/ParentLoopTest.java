/*
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 *
 * This file is part of JECommons.
 *
 * JECommons is free software: you can redistribute it and/or modify it under the terms of the GNU General Public
 * License as published by the Free Software Foundation in version 3.
 *
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 *
 * You should have received a copy of the GNU General Public License along with JECommons. If not, see
 * <http://www.gnu.org/licenses/>.
 */
package org.jevis.commons.ws.sql;

import org.jevis.api.JEVisConstants;
import org.jevis.api.JEVisException;
import org.jevis.commons.ws.json.JsonRelationship;
import org.jevis.commons.ws.sql.tables.RelationshipTable;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * A parent relationship must never make the object tree a loop (an object its own parent or below itself): the
 * Control Center overflows its stack on such a tree. Tree: 1 → 2 → 3 (3 below 2 below 1), 4 elsewhere.
 */
public class ParentLoopTest {

    private static final int PARENT = JEVisConstants.ObjectRelationship.PARENT;
    private final List<JsonRelationship> table = new ArrayList<>();
    private SQLDataSource ds;
    private RelationshipTable relationships;

    private static JsonRelationship rel(long from, long to, int type) {
        JsonRelationship r = new JsonRelationship();
        r.setFrom(from);
        r.setTo(to);
        r.setType(type);
        return r;
    }

    @Before
    public void setUp() throws Exception {
        table.add(rel(2, 1, PARENT));
        table.add(rel(3, 2, PARENT));
        relationships = mock(RelationshipTable.class);
        when(relationships.getAllForObject(anyLong(), anyInt())).thenAnswer(inv -> {
            long object = inv.getArgument(0);
            int type = inv.getArgument(1);
            List<JsonRelationship> out = new ArrayList<>();
            for (JsonRelationship r : table) {
                if (r.getType() == type && (r.getFrom() == object || r.getTo() == object)) out.add(r);
            }
            return out;
        });
        when(relationships.insert(anyLong(), anyLong(), anyInt())).thenAnswer(inv -> {
            JsonRelationship r = rel(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            table.add(r);
            return r;
        });
        ds = mock(SQLDataSource.class, CALLS_REAL_METHODS);
        doReturn(relationships).when(ds).getRelationshipTable();
    }

    private void assertRefused(long child, long parent, int type) {
        try {
            ds.setRelationships(rel(child, parent, type));
            fail("parent " + parent + " for " + child + " was accepted");
        } catch (JEVisException e) {
            assertEquals(409, e.getCode());
        }
    }

    @Test
    public void anObjectIsNotItsOwnParent() {
        assertRefused(3, 3, PARENT);
        assertRefused(1, 1, JEVisConstants.ObjectRelationship.DELETED_PARENT);
    }

    @Test
    public void anObjectIsNotMovedBelowItself() {
        assertRefused(1, 3, PARENT);
        assertRefused(1, 2, PARENT);
        assertRefused(2, 3, PARENT);
    }

    @Test
    public void otherParentsAndOtherRelationshipsAreStored() throws Exception {
        assertNotNull(ds.setRelationships(rel(4, 3, PARENT)));
        assertNotNull(ds.setRelationships(rel(3, 1, PARENT)));
        /* owner and membership links may point anywhere, also at the object itself */
        assertNotNull(ds.setRelationships(rel(3, 3, JEVisConstants.ObjectRelationship.OWNER)));
        assertNotNull(ds.setRelationships(rel(1, 3, JEVisConstants.ObjectRelationship.LINK)));
    }

    @Test
    public void anExistingLoopDoesNotHangTheCheck() {
        table.add(rel(5, 5, PARENT));
        table.add(rel(6, 5, PARENT));
        assertFalse(ds.isAtOrBelow(6, 1));
        assertTrue(ds.isAtOrBelow(6, 5));
    }
}
