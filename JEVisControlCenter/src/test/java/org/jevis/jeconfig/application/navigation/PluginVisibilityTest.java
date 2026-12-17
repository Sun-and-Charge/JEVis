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
package org.jevis.jeconfig.application.navigation;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PluginVisibilityTest {

    @Test
    public void moduleNeedsAReadableDirectory() {
        Set<String> readable = new HashSet<>(Arrays.asList("Analyses Directory", "Alarm Configuration"));
        assertTrue(PluginVisibility.visible("Graph Plugin", readable::contains));
        assertFalse(PluginVisibility.visible("Action Plan Plugin", readable::contains));
        assertFalse(PluginVisibility.visible("Meter Plugin", readable::contains));
        /* any of several classes is enough */
        assertTrue(PluginVisibility.visible("Alarm Plugin", readable::contains));
    }

    @Test
    public void unlistedModulesStay() {
        assertTrue(PluginVisibility.visible("Configuration Plugin", c -> false));
        assertTrue(PluginVisibility.visible("Notes Plugin", c -> false));
        assertTrue(PluginVisibility.visible("Load Profile Plugin", c -> false));
    }
}
