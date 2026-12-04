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
package org.jevis.jeconfig.plugin.alarms;

import org.jevis.commons.alarm.AlarmAcknowledgements;
import org.jevis.commons.alarm.AlarmKey;
import org.jevis.commons.json.JsonAlarm;

import java.util.*;

/**
 * One line per alarm (docs/ALARMS-OUTAGE.md "Acknowledgement per alarm and one line per alarm"): the log entries of
 * all configurations with the same {@link AlarmKey} are one line, acknowledged when every configuration that reported
 * it acknowledged it. Same rules as {@code ResourceWebAlarms.lines} of the web service; no JavaFX, no JEVis API.
 */
final class AlarmLines {

    /** filter index of the plugin's state box: open lines, acknowledged lines, all lines */
    static final int OPEN = 0, CHECKED = 1, ALL = 2;

    private AlarmLines() {
    }

    /** one entry of a "Log File" sample of a configuration */
    static final class Entry {
        final long configuration;
        /** time of the log file sample (epoch ms) */
        final long logged;
        final JsonAlarm json;

        Entry(long configuration, long logged, JsonAlarm json) {
            this.configuration = configuration;
            this.logged = logged;
            this.json = json;
        }
    }

    /** state of a line in one configuration; changed in place when the user acknowledges in this session */
    static final class ConfigState {
        boolean checked;
        /** account that acknowledged, null if open or unknown */
        String by;
        /** time of the acknowledgement (epoch ms), null if open */
        Long at;

        ConfigState(boolean checked, String by, Long at) {
            this.checked = checked;
            this.by = by;
            this.at = at;
        }

        static ConfigState of(AlarmAcknowledgements.State state) {
            return state == null ? new ConfigState(false, null, null) : new ConfigState(state.checked, state.by, state.at);
        }

        void set(boolean checked, String by, long at) {
            this.checked = checked;
            this.by = checked ? by : null;
            this.at = checked ? at : null;
        }
    }

    /** one alarm line */
    static final class Line {
        final String key;
        final long millis;
        /** earliest log file sample holding the alarm */
        long logged;
        /** the entry of the first configuration */
        final JsonAlarm json;
        /** per configuration id its state, in the order of the configurations */
        final Map<Long, ConfigState> states = new LinkedHashMap<>();

        Line(String key, long millis, long logged, JsonAlarm json) {
            this.key = key;
            this.millis = millis;
            this.logged = logged;
            this.json = json;
        }

        boolean checked() {
            for (ConfigState state : states.values()) if (!state.checked) return false;
            return true;
        }
    }

    /** @return the key of an entry (object 0 without object, as the web service), null without valid time stamp */
    static String key(JsonAlarm json) {
        if (json == null) return null;
        Long millis = AlarmKey.millis(json.getTimeStamp());
        if (millis == null) return null;
        return AlarmKey.of(json.getObject() != null ? json.getObject() : 0L, json.getAttribute(), millis, json.getAlarmType());
    }

    /**
     * @param entries          the entries in the order of the configurations
     * @param acknowledgements per configuration id its acknowledgements; missing = no samples
     * @return the lines, newest first
     */
    static List<Line> lines(List<Entry> entries, Map<Long, AlarmAcknowledgements> acknowledgements) {
        AlarmAcknowledgements none = AlarmAcknowledgements.of(null, null);
        Map<String, Line> lines = new LinkedHashMap<>();
        for (Entry entry : entries) {
            String key = key(entry.json);
            if (key == null) continue;
            Line line = lines.get(key);
            if (line == null) {
                line = new Line(key, AlarmKey.millis(entry.json.getTimeStamp()), entry.logged, entry.json);
                lines.put(key, line);
            } else if (entry.logged < line.logged) {
                line.logged = entry.logged;
            }
            AlarmAcknowledgements acks = acknowledgements.getOrDefault(entry.configuration, none);
            AlarmAcknowledgements.State state = acks.state(key, entry.logged);
            ConfigState previous = line.states.get(entry.configuration);
            /* logged several times by one configuration: open if any of them is open */
            if (previous == null || (previous.checked && !state.checked)) {
                line.states.put(entry.configuration, ConfigState.of(state));
            }
        }
        List<Line> result = new ArrayList<>(lines.values());
        result.sort(Comparator.comparingLong((Line l) -> l.millis).reversed()
                .thenComparing(Comparator.comparingLong((Line l) -> l.logged).reversed())
                .thenComparing(l -> l.key));
        return result;
    }

    /** @param filter {@link #OPEN}, {@link #CHECKED} or {@link #ALL} */
    static boolean matches(Line line, int filter) {
        if (filter == OPEN) return !line.checked();
        if (filter == CHECKED) return line.checked();
        return true;
    }

    /**
     * @param lines        the lines shown
     * @param configurations the configurations the user may confirm
     * @return per configuration the keys of its open alarms among the open lines ("confirm all")
     */
    static Map<Long, List<String>> openKeys(Collection<Line> lines, Set<Long> configurations) {
        Map<Long, List<String>> result = new LinkedHashMap<>();
        for (Line line : lines) {
            if (line.checked()) continue;
            for (Map.Entry<Long, ConfigState> e : line.states.entrySet()) {
                if (!e.getValue().checked && configurations.contains(e.getKey())) {
                    result.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(line.key);
                }
            }
        }
        return result;
    }
}
