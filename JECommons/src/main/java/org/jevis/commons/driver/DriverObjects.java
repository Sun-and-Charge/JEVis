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
package org.jevis.commons.driver;

import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Small helpers the DataCollector drivers share.
 */
public final class DriverObjects {

    private DriverObjects() {
    }

    /**
     * The channels of the class in all channel directories of the class below the data source (a data source may
     * have several channel directories; the drivers used to read only the first one), each once, in tree order.
     */
    public static List<JEVisObject> channelsInDirectories(JEVisObject dataSource, JEVisClass directoryClass, JEVisClass channelClass) throws JEVisException {
        List<JEVisObject> channels = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (JEVisObject directory : dataSource.getChildren(directoryClass, false)) {
            for (JEVisObject channel : directory.getChildren(channelClass, false)) {
                if (seen.add(channel.getID())) channels.add(channel);
            }
        }
        return channels;
    }

    /** the parser reported errors (a parser without report has none) */
    public static boolean hasErrors(Parser parser) {
        ParserReport report = parser != null ? parser.getReport() : null;
        return report != null && !report.errors().isEmpty();
    }
}
