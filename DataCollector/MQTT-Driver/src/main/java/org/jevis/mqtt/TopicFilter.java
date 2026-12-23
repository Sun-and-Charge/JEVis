/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MQTT-Driver.
 * <p>
 * MQTT-Driver is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * MQTT-Driver is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MQTT-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MQTT-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mqtt;

import java.util.*;

/**
 * MQTT topic filters: validation, matching of topics (wildcards {@code +} and {@code #}, MQTT 3.1.1 / 5 rules) and
 * the reduction of a set of filters to the ones not covered by another.
 */
public final class TopicFilter {

    private TopicFilter() {
    }

    /** the reason the filter is not valid, null if it is valid */
    public static String problem(String filter) {
        if (filter == null || filter.isEmpty()) return "The topic is empty";
        if (filter.length() > 65535) return "The topic is too long";
        if (filter.indexOf('\u0000') >= 0) return "The topic contains a null character";
        String[] levels = split(filter);
        for (int i = 0; i < levels.length; i++) {
            String level = levels[i];
            if (level.contains("#") && (!level.equals("#") || i != levels.length - 1)) {
                return "'#' is only allowed as the last level";
            }
            if (level.contains("+") && !level.equals("+")) return "'+' must take a whole level";
        }
        return null;
    }

    public static boolean isValid(String filter) {
        return problem(filter) == null;
    }

    /** whether the (concrete) topic matches the filter */
    public static boolean matches(String filter, String topic) {
        if (filter == null || topic == null) return false;
        String[] f = split(filter);
        String[] t = split(topic);
        /* wildcards at the first level do not match topics that start with '$' */
        if (topic.startsWith("$") && (f[0].equals("+") || f[0].equals("#"))) return false;
        for (int i = 0; i < f.length; i++) {
            if (f[i].equals("#")) return true;
            if (i >= t.length) return false;
            if (!f[i].equals("+") && !f[i].equals(t[i])) return false;
        }
        return f.length == t.length;
    }

    /** whether every topic that matches {@code specific} also matches {@code general} */
    public static boolean covers(String general, String specific) {
        String[] g = split(general);
        String[] s = split(specific);
        /* a leading wildcard does not cover $-topics */
        if ((g[0].equals("+") || g[0].equals("#")) && s[0].startsWith("$")) return false;
        for (int i = 0; i < g.length; i++) {
            if (g[i].equals("#")) return true;
            if (i >= s.length) return false;
            if (s[i].equals("#")) return false;
            if (g[i].equals("+")) continue;
            if (s[i].equals("+") || !g[i].equals(s[i])) return false;
        }
        return g.length == s.length;
    }

    /**
     * The filters that are not covered by another one of the set (equal filters once), sorted. Subscribing these
     * delivers each message once for the common cases of overlapping filters.
     */
    public static List<String> reduce(Collection<String> filters) {
        List<String> unique = new ArrayList<>(new TreeSet<>(filters));
        List<String> result = new ArrayList<>();
        for (String f : unique) {
            boolean covered = false;
            for (String other : unique) {
                if (!other.equals(f) && covers(other, f)) {
                    covered = true;
                    break;
                }
            }
            if (!covered) result.add(f);
        }
        return result;
    }

    static String[] split(String topic) {
        return topic.split("/", -1);
    }
}
