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
package org.jevis.commons.group;

import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class GroupResolverTest {

    /** rows 1 (kWh, counted), 2 (MWh, counted, nested), 3 (kWh, not counted), 4 (gas), 5 (m³, counted electricity) */
    final Map<Long, GroupResolver.Candidate> rows = new HashMap<>();
    final Map<Long, List<GroupResolver.Candidate>> below = new HashMap<>();
    final GroupResolver.Tree tree = new GroupResolver.Tree() {
        @Override
        public GroupResolver.Candidate row(long id) {
            return rows.get(id);
        }

        @Override
        public List<GroupResolver.Candidate> below(long id) {
            return below.get(id);
        }
    };

    void row(long id, String medium, String unit, boolean counts, boolean nested) {
        rows.put(id, new GroupResolver.Candidate(id, "r" + id, medium, unit, counts, nested));
    }

    static GroupResolver.Member m(long id, String kind) {
        return new GroupResolver.Member(id, kind);
    }

    @org.junit.Before
    public void setUp() {
        row(1, "ELECTRICITY", "kWh", true, false);
        row(2, "ELECTRICITY", "MWh", true, true);
        row(3, "ELECTRICITY", "kWh", false, false);
        row(4, "GAS", "kWh", true, false);
        row(5, "ELECTRICITY", "m³", true, false);
        below.put(100L, Arrays.asList(rows.get(1L), rows.get(2L), rows.get(3L), rows.get(4L)));
        below.put(200L, Collections.singletonList(rows.get(5L)));
    }

    @Test
    public void objectContributesItsCountedRowsOfTheMedium() {
        GroupResolver.Result r = GroupResolver.resolve(Collections.singletonList(m(100, "OBJECT")), "ELECTRICITY", "kWh", tree);
        assertTrue(r.ok());
        assertEquals(Arrays.asList(1L, 2L), r.ids());
        assertEquals(1d, r.rows.get(0).factor, 0);
        assertEquals(1000d, r.rows.get(1).factor, 0);
        assertTrue(r.notes.stream().anyMatch(n -> GroupResolver.NESTED.equals(n.code) && n.rowId == 2L));
        assertEquals("#{x1} + #{x2} * 1000", GroupResolver.sumExpression(Arrays.asList(1d, 1000d)));
    }

    @Test
    public void aRowReachedTwiceCountsOnce() {
        GroupResolver.Result r = GroupResolver.resolve(Arrays.asList(m(100, "OBJECT"), m(1, "ROW"), m(3, "ROW")), "ELECTRICITY", null, tree);
        assertEquals(Arrays.asList(1L, 2L, 3L), r.ids());
        assertEquals("kWh", r.unit);
        assertEquals(Arrays.asList(100L, 1L), r.rows.get(0).members);
        assertTrue(r.notes.stream().anyMatch(n -> GroupResolver.DUPLICATE.equals(n.code) && n.rowId == 1L));
    }

    @Test
    public void problems() {
        assertEquals(GroupResolver.EMPTY, GroupResolver.resolve(Collections.emptyList(), null, null, tree).problems.get(0).code);
        GroupResolver.Result noMedium = GroupResolver.resolve(Collections.singletonList(m(100, "OBJECT")), null, null, tree);
        assertEquals(1, noMedium.problems.size());
        assertEquals(GroupResolver.NO_MEDIUM, noMedium.problems.get(0).code);
        GroupResolver.Result units = GroupResolver.resolve(Arrays.asList(m(1, "ROW"), m(200, "OBJECT")), "ELECTRICITY", "kWh", tree);
        assertEquals(GroupResolver.UNITS, units.problems.get(0).code);
        assertEquals(new TreeSet<>(Arrays.asList("kWh", "m³")), units.units);
        GroupResolver.Result missing = GroupResolver.resolve(Collections.singletonList(m(999, "ROW")), null, null, tree);
        assertEquals(GroupResolver.NOT_FOUND, missing.notes.get(0).code);
        assertEquals(GroupResolver.EMPTY, missing.problems.get(0).code);
    }

    @Test
    public void units() {
        assertEquals(0.001, GroupResolver.unitFactor("Wh", "kWh"), 1e-12);
        assertEquals(1000, GroupResolver.unitFactor("m3", "l"), 1e-9);
        assertEquals(1000, GroupResolver.unitFactor("t", "kg"), 1e-9);
        assertNull(GroupResolver.unitFactor("kWh", "m³"));
        assertEquals(1, GroupResolver.unitFactor("Stk", "stk"), 0);
        assertNull(GroupResolver.unitFactor(null, "kWh"));
        assertEquals("DAILY", GroupResolver.defaultAggregation(Arrays.asList("PT15M", "P1D")));
        assertEquals("QUARTER_HOURLY", GroupResolver.defaultAggregation(Collections.singletonList("PT5M")));
        assertEquals("MONTHLY", GroupResolver.defaultAggregation(Collections.singletonList("P1M")));
        assertEquals("P1D", GroupResolver.period("DAILY"));
    }
}
