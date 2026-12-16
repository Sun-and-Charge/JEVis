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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;

import java.util.*;

/**
 * Sites of the site picker in the top bar (user 2026-12-15: one site choice for all modules, as in the web app): the
 * readable "Organization" and "Building" objects; a site contains the sites below it. Plugins filter their lists with
 * {@link #contains(JEVisObject)} and implement {@link SiteAware} to reload when the choice changes.
 */
public final class Sites {
    public static final String CLASS_ORGANIZATION = "Organization";
    public static final String CLASS_BUILDING = "Building";
    private static final Logger logger = LogManager.getLogger(Sites.class);

    private Sites() {
    }

    /** a site in tree order with its depth (sub-sites indented in the picker) */
    public static final class Site {
        public final JEVisObject object;
        public final int depth;

        Site(JEVisObject object, int depth) {
            this.object = object;
            this.depth = depth;
        }
    }

    public static boolean isSite(JEVisObject object) {
        if (object == null) return false;
        try {
            String className = object.getJEVisClassName();
            return CLASS_ORGANIZATION.equals(className) || CLASS_BUILDING.equals(className);
        } catch (Exception e) {
            return false;
        }
    }

    /** the readable sites, children below their parent site, siblings by name */
    public static List<Site> all(JEVisDataSource ds) {
        List<JEVisObject> sites = new ArrayList<>();
        for (String className : new String[]{CLASS_ORGANIZATION, CLASS_BUILDING}) {
            try {
                sites.addAll(ds.getObjects(ds.getJEVisClass(className), false));
            } catch (Exception e) {
                logger.warn("Could not load the sites of class {}", className, e);
            }
        }
        Set<Long> ids = new HashSet<>();
        for (JEVisObject site : sites) ids.add(site.getID());
        Map<Long, List<JEVisObject>> children = new HashMap<>();
        List<JEVisObject> roots = new ArrayList<>();
        for (JEVisObject site : sites) {
            JEVisObject parent = parentSite(site);
            if (parent != null && ids.contains(parent.getID())) {
                children.computeIfAbsent(parent.getID(), k -> new ArrayList<>()).add(site);
            } else {
                roots.add(site);
            }
        }
        List<Site> result = new ArrayList<>();
        add(result, roots, children, 0, new HashSet<>());
        return result;
    }

    private static void add(List<Site> result, List<JEVisObject> level, Map<Long, List<JEVisObject>> children, int depth,
                            Set<Long> seen) {
        level.sort(Comparator.comparing(JEVisObject::getName, String.CASE_INSENSITIVE_ORDER));
        for (JEVisObject site : level) {
            if (!seen.add(site.getID())) continue;
            result.add(new Site(site, depth));
            add(result, children.getOrDefault(site.getID(), new ArrayList<>()), children, depth + 1, seen);
        }
    }

    /** the nearest site above the object (not the object itself), null without */
    public static JEVisObject parentSite(JEVisObject object) {
        Set<Long> seen = new HashSet<>();
        JEVisObject current = firstParent(object);
        while (current != null && seen.add(current.getID())) {
            if (isSite(current)) return current;
            current = firstParent(current);
        }
        return null;
    }

    /** the site of an entry: the object itself if it is a site, else the nearest site above it; null without */
    public static JEVisObject siteOf(JEVisObject object) {
        return isSite(object) ? object : parentSite(object);
    }

    private static JEVisObject firstParent(JEVisObject object) {
        try {
            List<JEVisObject> parents = object.getParents();
            return parents == null || parents.isEmpty() ? null : parents.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    /** id of the chosen site, 0 for all sites */
    public static long chosen() {
        return NavigationStore.siteProperty().get();
    }

    /**
     * @return true if no site is chosen, or the object lies in the chosen site (itself, or below it including its
     * sub-sites); objects without site only with all sites
     */
    public static boolean contains(JEVisObject object) {
        return contains(object, chosen());
    }

    static boolean contains(JEVisObject object, long siteId) {
        if (siteId == 0) return true;
        Set<Long> seen = new HashSet<>();
        JEVisObject current = object;
        while (current != null && seen.add(current.getID())) {
            if (current.getID() == siteId) return true;
            current = firstParent(current);
        }
        return false;
    }

    /** the objects of the list in the chosen site */
    public static <T extends JEVisObject> List<T> filter(Collection<T> objects) {
        List<T> result = new ArrayList<>();
        long siteId = chosen();
        for (T object : objects) if (contains(object, siteId)) result.add(object);
        return result;
    }

    /** a plugin that filters by the chosen site */
    public interface SiteAware {
        /** the chosen site changed: show the entries of the new site (called on the FX thread) */
        void siteChanged();
    }
}
