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
package org.jevis.commons.allocation;

import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class AllocationSharesTest {

    static SortedMap<Long, Double> samples(Object... tsAndValue) {
        SortedMap<Long, Double> map = new TreeMap<>();
        for (int i = 0; i + 1 < tsAndValue.length; i += 2) map.put(((Number) tsAndValue[i]).longValue(), ((Number) tsAndValue[i + 1]).doubleValue());
        return map;
    }

    @Test
    public void areaWithTotalGivesSharesAndRestAtEveryValidFrom() {
        List<SortedMap<Long, Double>> areas = Arrays.asList(samples(100, 200), samples(100, 300), samples(100, 100));
        /* the total changes at 500 */
        SortedMap<Long, Double> total = samples(100, 1000, 500, 800);
        List<AllocationShares.Step> history = AllocationShares.areaHistory(areas, total);
        assertEquals(2, history.size());
        AllocationShares.Step first = history.get(0);
        assertEquals(100L, (long) first.validFrom);
        assertEquals(20, first.percents.get(0), 1e-9);
        assertEquals(30, first.percents.get(1), 1e-9);
        assertEquals(10, first.percents.get(2), 1e-9);
        assertEquals(40, first.rest, 1e-9);
        AllocationShares.Step second = history.get(1);
        assertEquals(25, second.percents.get(0), 1e-9);
        assertEquals(25, second.rest, 1e-9);
        assertNull(AllocationShares.over100(history));
        assertSame(first, AllocationShares.at(history, 499));
        assertSame(second, AllocationShares.at(history, 500));
        assertNull(AllocationShares.at(history, 99));
    }

    @Test
    public void sharesOver100AreFound() {
        List<SortedMap<Long, Double>> areas = Arrays.asList(samples(0, 600), samples(0, 300, 50, 500));
        List<AllocationShares.Step> history = AllocationShares.areaHistory(areas, samples(0, 1000));
        AllocationShares.Step over = AllocationShares.over100(history);
        assertNotNull(over);
        assertEquals(50L, (long) over.validFrom);
        assertEquals(-10, over.rest, 1e-9);
    }

    @Test
    public void withoutTotalTheAreasShareTheWholeAndThereIsNoRest() {
        List<SortedMap<Long, Double>> areas = Arrays.asList(samples(0, 300), samples(0, 100));
        List<AllocationShares.Step> history = AllocationShares.areaHistory(areas, null);
        assertEquals(75, history.get(0).percents.get(0), 1e-9);
        assertEquals(25, history.get(0).percents.get(1), 1e-9);
        assertNull(history.get(0).rest);
        assertFalse(AllocationShares.hasRest(AllocationShares.AREA, false, Collections.emptyList()));
    }

    @Test
    public void missingAreasAreUnknownUntilTheirFirstValue() {
        List<SortedMap<Long, Double>> areas = Arrays.asList(samples(0, 100), samples(10, 0, 20, 50));
        List<AllocationShares.Step> history = AllocationShares.areaHistory(areas, samples(0, 1000));
        assertEquals(Collections.singletonList(1), AllocationShares.missingAt(history, 5, 2));
        assertEquals(Collections.singletonList(1), AllocationShares.missingAt(history, 15, 2));
        assertEquals(Collections.emptyList(), AllocationShares.missingAt(history, 25, 2));
        assertEquals(Arrays.asList(0, 1), AllocationShares.missingAt(history, -1, 2));
        /* the unknown target is not in the rest */
        assertEquals(90, AllocationShares.at(history, 5).rest, 1e-9);
    }

    @Test
    public void percentBasis() {
        List<AllocationShares.Step> history = AllocationShares.percentHistory(Arrays.asList(30d, 45.5));
        assertEquals(24.5, history.get(0).rest, 1e-9);
        assertNull(history.get(0).validFrom);
        assertNull(AllocationShares.percentHistory(Arrays.asList(60d, 40d)).get(0).rest);
        assertTrue(AllocationShares.checkPercents(Arrays.asList(60d, 50d)).contains("SHARES_OVER_100"));
        assertFalse(AllocationShares.checkPercents(Arrays.asList(0d)).isEmpty());
        assertTrue(AllocationShares.checkPercents(Arrays.asList(60d, 40d)).isEmpty());
    }

    @Test
    public void expressions() {
        assertEquals("#{q} * #{a2} / #{total}", AllocationShares.targetExpression("AREA", 1, 3, true, null));
        assertEquals("#{q} * #{a1} / (#{a1} + #{a2})", AllocationShares.targetExpression("AREA", 0, 2, false, null));
        assertEquals("#{q} * (1 - (#{a1} + #{a2} + #{a3}) / #{total})", AllocationShares.restExpression("AREA", 3, null));
        assertEquals("#{q} * 12.5 / 100", AllocationShares.targetExpression("PERCENT", 0, 2, false, 12.5));
        assertEquals("#{q} * 57.5 / 100", AllocationShares.restExpression("PERCENT", 2, Arrays.asList(12.5, 30d)));
        assertEquals(Arrays.asList("q", "a1", "a2", "total"), AllocationShares.inputs("AREA", 2, true));
        assertEquals(Collections.singletonList("q"), AllocationShares.inputs("PERCENT", 2, false));
        assertEquals("30", AllocationShares.number(30d));
    }

    @Test
    public void names() {
        assertTrue(AllocationShares.checkNames(Arrays.asList("Büro EG", "Büro OG")).isEmpty());
        assertFalse(AllocationShares.checkNames(Arrays.asList("A", "a")).isEmpty());
        assertFalse(AllocationShares.checkNames(Collections.singletonList(" ")).isEmpty());
        assertFalse(AllocationShares.checkNames(Collections.emptyList()).isEmpty());
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 31; i++) many.add("T" + i);
        assertFalse(AllocationShares.checkNames(many).isEmpty());
    }
}
