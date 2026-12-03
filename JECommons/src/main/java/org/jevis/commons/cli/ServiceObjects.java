/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 *
 * This file is part of JECommons.
 *
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 *
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 *
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.cli;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds the service object (JEDataCollector, JECalc, …) a service process belongs to. Settings (Enable, Cycle Time,
 * Max Number Threads, …) are read from it and the Status is written to it.
 * <p>
 * Several processes of one service class can share a JEVis server, e.g. a JEDataCollector on the server and one on a
 * device at a customer site, each with its own service object. A process uses:
 * <ol>
 *     <li>the object configured as {@code <jevis><serviceid>…</serviceid></jevis>} in its configuration file (or
 *     {@code -o serviceid=…}) if it is a readable object of the class; the option may list several IDs separated by
 *     blanks, because the services of one host usually share one configuration file (e.g. {@code 18352 18360} for
 *     the JEDataCollector and the JEDataProcessor object; no commas in the XML file, the configuration reader would
 *     keep only the first ID),</li>
 *     <li>otherwise the readable object of the class with the lowest ID (with a warning if there are several).</li>
 * </ol>
 * Before, the first object of an unordered list was used, so a process could read the settings of and report its
 * status into another process' object.
 */
public final class ServiceObjects {
    private static final Logger logger = LogManager.getLogger(ServiceObjects.class);
    /** configuration option below {@code <jevis>} */
    public static final String OPTION = "serviceid";

    private static volatile List<Long> configuredIds = Collections.emptyList();
    private static final Set<String> warned = ConcurrentHashMap.newKeySet();

    private ServiceObjects() {
    }

    /** the IDs from the configuration, empty if none */
    public static void setConfiguredIds(List<Long> ids) {
        configuredIds = ids == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(ids));
    }

    public static List<Long> getConfiguredIds() {
        return configuredIds;
    }

    /** parses the configured value (IDs separated by commas, semicolons or blanks); parts that are no number are skipped with a warning */
    static List<Long> parseIds(String value) {
        List<Long> ids = new ArrayList<>();
        if (value == null) return ids;
        for (String part : value.trim().split("[,;\\s]+")) {
            if (part.isEmpty()) continue;
            try {
                ids.add(Long.parseLong(part));
            } catch (NumberFormatException e) {
                logger.warn("Option {}: not an object ID: {}", OPTION, part);
            }
        }
        return ids;
    }

    /** the ID to use among the readable objects of the class: the first configured one present, else the lowest */
    static Long chooseId(Collection<Long> ids, List<Long> configured) {
        if (ids == null || ids.isEmpty()) return null;
        if (configured != null) for (Long c : configured) if (c != null && ids.contains(c)) return c;
        Long lowest = null;
        for (Long id : ids) if (id != null && (lowest == null || id < lowest)) lowest = id;
        return lowest;
    }

    /**
     * @return the service object of this process for the class
     * @throws JEVisException if the class or every object of it is missing
     */
    public static JEVisObject resolve(JEVisDataSource ds, String className) throws JEVisException {
        JEVisClass serviceClass = ds.getJEVisClass(className);
        if (serviceClass == null) throw new JEVisException("Class " + className + " missing", 404);
        List<JEVisObject> services = ds.getObjects(serviceClass, false);
        if (services == null || services.isEmpty()) {
            throw new JEVisException("No " + className + " service object", 404);
        }
        List<Long> ids = new ArrayList<>();
        for (JEVisObject o : services) ids.add(o.getID());
        List<Long> configured = configuredIds;
        Long id = chooseId(ids, configured);
        boolean fromConfiguration = configured.contains(id);
        if (!fromConfiguration && services.size() > 1 && warned.add(className)) {
            logger.warn("{} {} service objects {} found and none is configured, using {}. Set <jevis><{}>ID</{}></jevis> "
                    + "in the configuration to choose the object of this process.", services.size(), className, ids, id,
                    OPTION, OPTION);
        }
        for (JEVisObject o : services) if (o.getID().equals(id)) return o;
        return services.get(0);
    }
}
