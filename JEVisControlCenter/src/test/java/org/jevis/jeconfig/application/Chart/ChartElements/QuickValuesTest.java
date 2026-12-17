/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.Chart.ChartElements;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

import static org.junit.Assert.*;

public class QuickValuesTest {

    @Test
    public void valuesOfTheSelection() {
        QuickValues q = QuickValues.of(Arrays.asList(4d, null, 10d, 1d, Double.NaN, 5d));
        assertEquals(4, q.getCount());
        assertEquals(20d, q.getSum(), 1e-9);
        assertEquals(5d, q.getAvg(), 1e-9);
        assertEquals(1d, q.getMin(), 1e-9);
        assertEquals(10d, q.getMax(), 1e-9);
        assertEquals(4d, q.getFirst(), 1e-9);
        assertEquals(5d, q.getLast(), 1e-9);
        assertEquals(1d, q.getDiff(), 1e-9);
    }

    @Test
    public void noNumbers() {
        QuickValues q = QuickValues.of(Collections.singletonList(null));
        assertEquals(0, q.getCount());
        assertNull(q.getSum());
        assertNull(q.getDiff());
    }

    @Test
    public void copyTextIsTabSeparated() {
        SortedMap<Integer, SortedMap<Integer, String>> cells = new TreeMap<>();
        cells.computeIfAbsent(3, k -> new TreeMap<>()).put(1, "1,5");
        cells.computeIfAbsent(3, k -> new TreeMap<>()).put(2, "2");
        cells.computeIfAbsent(4, k -> new TreeMap<>()).put(2, "3,25");
        assertEquals("1,5\t2\n\t3,25\n", QuickValues.copyText(cells));
        assertEquals("", QuickValues.copyText(new TreeMap<>()));
    }
}
