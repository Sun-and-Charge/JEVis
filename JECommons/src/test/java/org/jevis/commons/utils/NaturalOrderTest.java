/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.utils;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NaturalOrderTest {

    private static List<String> sorted(String... names) {
        List<String> list = new ArrayList<>(Arrays.asList(names));
        Collections.shuffle(list, new java.util.Random(7));
        list.sort(NaturalOrder.NAMES);
        return list;
    }

    @Test
    public void numbersInsideNamesByValue() {
        assertEquals(Arrays.asList("Halle 1", "Halle 2", "Halle 10", "Halle 10a", "Halle 11"),
                sorted("Halle 10", "Halle 2", "Halle 11", "Halle 1", "Halle 10a"));
        assertEquals(Arrays.asList("MW 001", "MW 2", "MW 010"), sorted("MW 010", "MW 2", "MW 001"));
    }

    @Test
    public void caseIsIgnoredAndUmlautsSitWithTheirLetter() {
        assertEquals(Arrays.asList("anlage", "Ärger", "Bad", "Zähler", "zentrale"),
                sorted("Zähler", "anlage", "zentrale", "Bad", "Ärger"));
        assertEquals(Arrays.asList("Muller", "Müller", "Mullerstraße"), sorted("Mullerstraße", "Müller", "Muller"));
    }

    @Test
    public void emptyNamesLastAndEqualLookingNamesStable() {
        assertEquals(Arrays.asList("a", "b"), sorted(null, "b", "", "a").subList(0, 2));
        assertEquals(0, NaturalOrder.compare(null, ""));
        assertTrue(NaturalOrder.compare("Halle", "halle") != 0);
        assertEquals(0, NaturalOrder.compare("Halle", "Halle"));
    }

    @Test
    public void pathsLevelByLevelThenName() {
        List<String[]> rows = new ArrayList<>(Arrays.asList(
                new String[]{"Org B", "Werk 1", "Zähler 1"},
                new String[]{"Org A", "Werk 10", "Zähler 1"},
                new String[]{"Org A", "Werk 2", "Zähler 10"},
                new String[]{"Org A", "Werk 2", "Zähler 9"},
                new String[]{"Org A", "Anlage"}));
        rows.sort(NaturalOrder.byPathAndName(r -> Arrays.asList(r).subList(0, r.length - 1), r -> r[r.length - 1]));
        List<String> names = new ArrayList<>();
        for (String[] r : rows) names.add(String.join("/", r));
        assertEquals(Arrays.asList("Org A/Anlage", "Org A/Werk 2/Zähler 9", "Org A/Werk 2/Zähler 10",
                "Org A/Werk 10/Zähler 1", "Org B/Werk 1/Zähler 1"), names);
    }
}
