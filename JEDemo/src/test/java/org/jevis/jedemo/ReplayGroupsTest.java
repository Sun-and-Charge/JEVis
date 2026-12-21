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
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class ReplayGroupsTest {

    @Test
    public void rowsOfOneCalculationFormAGroup() {
        List<Set<Long>> groups = ReplayGroups.groups(Arrays.asList(
                Arrays.asList(1L, 2L, 3L),
                Collections.singletonList(9L)));
        assertEquals(Collections.singletonList(new TreeSet<>(Arrays.asList(1L, 2L, 3L))), groups);
    }

    @Test
    public void calculationsSharingARowAreJoined() {
        List<Set<Long>> groups = ReplayGroups.groups(Arrays.asList(
                Arrays.asList(1L, 2L),
                Arrays.asList(2L, 5L),
                Arrays.asList(7L, 8L)));
        assertEquals(2, groups.size());
        assertEquals(new TreeSet<>(Arrays.asList(1L, 2L, 5L)), groups.get(0));
        assertEquals(new TreeSet<>(Arrays.asList(7L, 8L)), groups.get(1));
    }

    @Test
    public void theSmallestOffsetIsShared() {
        /* grid purchase P50W and own generation P46W (shorter history): both use P46W */
        assertEquals(Offset.weeks(46), ReplayGroups.common(Arrays.asList(Offset.weeks(50), Offset.weeks(46), null)));
        assertEquals(Offset.weeks(52), ReplayGroups.common(Arrays.asList(Offset.weeks(52), Offset.weeks(52))));
    }

    @Test
    public void weeklyAndCalendarRowsAreNotMixed() {
        assertNull(ReplayGroups.common(Arrays.asList(Offset.weeks(50), Offset.months(11))));
        assertNull(ReplayGroups.common(Collections.singletonList(null)));
    }

    @Test
    public void realignOptionIsParsed() {
        java.util.Map<Long, java.time.LocalDate> rows = Launcher.parseRealign("23682@2026-11-06; 23674@2026-11-10");
        assertEquals(java.time.LocalDate.of(2026, 11, 6), rows.get(23682L));
        assertEquals(java.time.LocalDate.of(2026, 11, 10), rows.get(23674L));
        assertNull(Launcher.parseRealign("23682"));
        assertNull(Launcher.parseRealign("x@2026-11-06"));
        assertNull(Launcher.parseRealign(" ; "));
    }
}
