/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.export;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ImportResumeTest {

    @Test
    public void matchesByNameAndClassAndTakesEachObjectOnce() {
        List<ImportResume.Existing> children = Arrays.asList(
                new ImportResume.Existing(10, "Strom", "Data Directory"),
                new ImportResume.Existing(11, "Strom", "Data"),
                new ImportResume.Existing(12, "Strom", "Data"));
        Set<Long> taken = new HashSet<>();
        Long first = ImportResume.match(children, "Strom", "Data", taken);
        assertEquals(Long.valueOf(11), first);
        taken.add(first);
        assertEquals(Long.valueOf(12), ImportResume.match(children, "Strom", "Data", taken));
        taken.add(12L);
        assertNull(ImportResume.match(children, "Strom", "Data", taken));
        assertNull(ImportResume.match(children, "Gas", "Data", Collections.emptySet()));
    }

    @Test
    public void plansOnlyMissingSamplesAndCountsDifferences() {
        Map<Long, String> existing = new HashMap<>();
        existing.put(1000L, "1.0");
        existing.put(2000L, "abc");
        existing.put(3000L, "5");
        ImportResume.SamplePlan plan = ImportResume.plan(
                Arrays.asList(1000L, 2000L, 3000L, 4000L, 5000L),
                Arrays.asList("1", "abc", "6", "7", "8"),
                existing);
        assertEquals(Arrays.asList(3, 4), plan.missing);
        assertEquals(2, plan.same);
        assertEquals(1, plan.different);
        assertEquals(Long.valueOf(3000L), plan.firstDifferent);
    }

    @Test
    public void remapsFilesOnlyWhenNotDoneYet() {
        assertTrue(ImportResume.needsRemap(null, 100L));
        assertTrue(ImportResume.needsRemap(100L, 100L));
        assertFalse(ImportResume.needsRemap(200L, 100L));
    }
}
