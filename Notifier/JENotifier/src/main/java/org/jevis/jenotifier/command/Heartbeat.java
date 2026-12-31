/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of Notifier.
 * <p>
 * Notifier is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * Notifier is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * Notifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * Notifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier.command;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Body of {@code POST web/notifier/{serviceId}/heartbeat}: version, host name and the connection classes this instance
 * can write to.
 */
public final class Heartbeat {

    public final String version;
    public final String host;
    public final List<String> drivers;

    public Heartbeat(String version, String host, List<String> drivers) {
        this.version = version;
        this.host = host;
        this.drivers = drivers == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(drivers));
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", version);
        m.put("host", host);
        m.put("drivers", drivers);
        return m;
    }

    /** the host name, "unknown" if it cannot be determined */
    public static String localHost() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            String env = System.getenv("HOSTNAME");
            if (env == null) env = System.getenv("COMPUTERNAME");
            return env != null ? env : "unknown";
        }
    }

    /** the implementation version of the jar, "dev" when started from classes */
    public static String version(Class<?> type) {
        Package p = type.getPackage();
        String v = p != null ? p.getImplementationVersion() : null;
        return v != null && !v.isEmpty() ? v : "dev";
    }
}
