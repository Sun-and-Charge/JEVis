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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.jeconfig.Plugin;

import java.util.*;
import java.util.function.Predicate;

/**
 * Finer site roles (docs/WEB-API.md "Finer site roles"): a module is shown only when the user can read at least one
 * directory it works on, as in the web app (modules of an area without "Ansehen" disappear). Modules not listed here
 * (configuration, notes, load profile, ...) stay as they are. Sys Admins see every module.
 */
public final class PluginVisibility {

    private static final Logger logger = LogManager.getLogger(PluginVisibility.class);

    /** plugin class name (Plugin.getClassName()) → classes of which one readable object makes the module visible */
    static final Map<String, List<String>> DIRECTORIES;

    static {
        Map<String, List<String>> map = new LinkedHashMap<>();
        map.put("Graph Plugin", Collections.singletonList("Analyses Directory"));
        map.put("Dashboard Plugin", Collections.singletonList("Dashboard Directory"));
        map.put("Report Plugin", Collections.singletonList("Report Directory"));
        map.put("Action Plan Plugin", Collections.singletonList("Action Plan Directory v2"));
        map.put("Action Plugin", Collections.singletonList("Action Plan Directory v2"));
        map.put("Nonconformities Plugin", Collections.singletonList("NonconformityPlan Directory"));
        map.put("Index of Legal Provisions Plugin", Collections.singletonList("Index of Legal Provisions Directory"));
        map.put("Energy Certificate Plugin", Collections.singletonList("Energy Certificate Directory"));
        map.put("Appointment Plugin", Collections.singletonList("Appointment Directory"));
        map.put("Maintenance Plugin", Collections.singletonList("Maintenance Directory"));
        map.put("Alarm Plugin", Arrays.asList("Alarm Directory", "Alarm Configuration"));
        map.put("Meter Plugin", Collections.singletonList("Measurement Directory"));
        map.put("Base Data Plugin", Collections.singletonList("Base Data Directory"));
        map.put("Equipment Plugin", Collections.singletonList("Equipment Register"));
        map.put("Accounting Plugin", Collections.singletonList("Energy Contracting Directory"));
        map.put("Template Result Calculation Plugin", Arrays.asList("Template Calculation Directory", "Energy Contracting Directory"));
        DIRECTORIES = Collections.unmodifiableMap(map);
    }

    private PluginVisibility() {
    }

    /** whether a module is shown, given a test "the user can read an object of this class" */
    static boolean visible(String pluginClassName, Predicate<String> readable) {
        List<String> classes = DIRECTORIES.get(pluginClassName);
        if (classes == null) return true;
        for (String className : classes) {
            if (readable.test(className)) return true;
        }
        return false;
    }

    /** removes the modules without a readable directory (not for Sys Admins); falls back to the full list on errors */
    public static void filter(JEVisDataSource ds, boolean sysAdmin, List<Plugin> plugins) {
        if (sysAdmin) return;
        Map<String, Boolean> cache = new HashMap<>();
        Predicate<String> readable = className -> cache.computeIfAbsent(className, name -> {
            try {
                JEVisClass jClass = ds.getJEVisClass(name);
                /* an unknown class (older server): keep the module */
                if (jClass == null) return true;
                return !ds.getObjects(jClass, false).isEmpty();
            } catch (Exception e) {
                logger.warn("Could not check the readable objects of class {}", name, e);
                return true;
            }
        });
        plugins.removeIf(plugin -> {
            String name;
            try {
                name = plugin.getClassName();
            } catch (Exception e) {
                return false;
            }
            boolean show = visible(name, readable);
            if (!show) logger.info("Module {} hidden: no readable directory", name);
            return !show;
        });
    }
}
