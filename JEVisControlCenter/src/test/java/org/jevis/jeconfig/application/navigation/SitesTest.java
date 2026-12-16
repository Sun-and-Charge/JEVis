/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.navigation;

import org.jevis.api.JEVisObject;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class SitesTest {

    /** a JEVisObject with id, name, class and one parent; other methods are not used by Sites */
    private static JEVisObject object(long id, String className, JEVisObject parent) {
        List<JEVisObject> parents = new ArrayList<>();
        if (parent != null) parents.add(parent);
        return (JEVisObject) Proxy.newProxyInstance(SitesTest.class.getClassLoader(), new Class[]{JEVisObject.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getID":
                            return id;
                        case "getName":
                            return className + " " + id;
                        case "getJEVisClassName":
                            return className;
                        case "getParents":
                            return parents;
                        case "hashCode":
                            return Long.hashCode(id);
                        case "equals":
                            return proxy == args[0];
                        case "toString":
                            return className + " " + id;
                        default:
                            return null;
                    }
                });
    }

    @Test
    public void siteContainsItsSubSitesAndEntries() {
        JEVisObject organisation = object(1, Sites.CLASS_ORGANIZATION, null);
        JEVisObject building = object(2, Sites.CLASS_BUILDING, organisation);
        JEVisObject directory = object(3, "Measurement Directory", building);
        JEVisObject other = object(4, Sites.CLASS_BUILDING, null);

        assertTrue(Sites.contains(directory, 2));
        assertTrue(Sites.contains(directory, 1));
        assertFalse(Sites.contains(directory, 4));
        assertTrue(Sites.contains(directory, 0));
        assertEquals(building, Sites.parentSite(directory));
        assertEquals(organisation, Sites.parentSite(building));
        assertEquals(building, Sites.siteOf(building));
    }

    @Test
    public void entryWithoutSiteOnlyWithAllSites() {
        JEVisObject loose = object(5, "Analysis", object(6, "Analyses Directory", null));
        assertNull(Sites.parentSite(loose));
        assertTrue(Sites.contains(loose, 0));
        assertFalse(Sites.contains(loose, 1));
    }

    @Test
    public void parentCycleEnds() {
        List<JEVisObject> parentsOfA = new ArrayList<>();
        JEVisObject a = (JEVisObject) Proxy.newProxyInstance(SitesTest.class.getClassLoader(), new Class[]{JEVisObject.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getID":
                            return 10L;
                        case "getJEVisClassName":
                            return "Folder";
                        case "getParents":
                            return parentsOfA;
                        default:
                            return null;
                    }
                });
        JEVisObject b = object(11, "Folder", a);
        parentsOfA.add(b);
        assertFalse(Sites.contains(a, 99));
        assertNull(Sites.parentSite(a));
        assertEquals(Collections.emptyList(), Sites.filter(Collections.emptyList()));
    }
}
