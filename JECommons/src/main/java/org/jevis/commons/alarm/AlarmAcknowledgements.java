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
package org.jevis.commons.alarm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.*;

/**
 * Acknowledgement per alarm (docs/ALARMS-OUTAGE.md "Acknowledgement per alarm"): the samples of the attribute
 * {@value #ATTRIBUTE} of one "Alarm Configuration" ({@code {"action":"ack"|"undo","alarms":[keys]}}, note
 * {@code Checked by <account>}) plus, for compatibility, the {@code true} samples of "Alarm Checked", which acknowledge
 * every alarm logged before them. The latest event concerning an alarm wins.
 */
public final class AlarmAcknowledgements {

    public static final String ATTRIBUTE = "Alarm Acknowledgements";
    public static final String ACK = "ack";
    public static final String UNDO = "undo";
    public static final String CHECKED_BY = "Checked by ";
    public static final String UNCHECKED_BY = "Unchecked by ";

    private static final Logger logger = LogManager.getLogger(AlarmAcknowledgements.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** one sample: time in epoch ms, value, note */
    public static final class Sample {
        final long millis;
        final String value;
        final String note;

        public Sample(long millis, String value, String note) {
            this.millis = millis;
            this.value = value;
            this.note = note;
        }
    }

    /** state of one alarm in one configuration */
    public static final class State {
        public static final State OPEN = new State(false, null, null);
        public final boolean checked;
        /** account of the note "Checked by …" (other notes unchanged), null if open or without note */
        public final String by;
        /** time of the acknowledging sample, null if open */
        public final Long at;

        State(boolean checked, String by, Long at) {
            this.checked = checked;
            this.by = by;
            this.at = at;
        }
    }

    private static final class Event {
        final long millis;
        final boolean ack;
        final String note;

        Event(long millis, boolean ack, String note) {
            this.millis = millis;
            this.ack = ack;
            this.note = note;
        }
    }

    /** per key the latest explicit event */
    private final Map<String, Event> explicit = new HashMap<>();
    /** times of the legacy "Alarm Checked" = true samples with their note, ascending */
    private final TreeMap<Long, String> legacy = new TreeMap<>();

    private AlarmAcknowledgements() {
    }

    /**
     * @param acknowledgements samples of {@value #ATTRIBUTE}
     * @param checked          samples of "Alarm Checked"
     */
    public static AlarmAcknowledgements of(Collection<Sample> acknowledgements, Collection<Sample> checked) {
        AlarmAcknowledgements result = new AlarmAcknowledgements();
        if (acknowledgements != null) {
            for (Sample sample : acknowledgements) result.addAction(sample);
        }
        if (checked != null) {
            for (Sample sample : checked) {
                if (sample != null && isTrue(sample.value)) result.legacy.put(sample.millis, sample.note);
            }
        }
        return result;
    }

    private void addAction(Sample sample) {
        if (sample == null || sample.value == null || sample.value.trim().isEmpty()) return;
        try {
            JsonNode node = MAPPER.readTree(sample.value);
            String action = node.path("action").asText("");
            if (!ACK.equals(action) && !UNDO.equals(action)) return;
            Event event = new Event(sample.millis, ACK.equals(action), sample.note);
            for (JsonNode key : node.path("alarms")) {
                if (!key.isTextual()) continue;
                Event previous = explicit.get(key.asText());
                if (previous == null || previous.millis <= event.millis) explicit.put(key.asText(), event);
            }
        } catch (Exception e) {
            logger.warn("Could not read an alarm acknowledgement: {}", e.getMessage());
        }
    }

    /**
     * @param key    alarm key ({@link AlarmKey})
     * @param logged time of the log file sample holding the alarm (epoch ms)
     */
    public State state(String key, long logged) {
        Event event = explicit.get(key);
        Map.Entry<Long, String> old = legacy.ceilingEntry(logged);
        if (old != null && (event == null || old.getKey() > event.millis)) {
            return new State(true, account(old.getValue()), old.getKey());
        }
        if (event == null || !event.ack) return State.OPEN;
        return new State(true, account(event.note), event.millis);
    }

    /** @return the keys acknowledged explicitly (not by legacy samples) and not undone */
    public Set<String> acknowledgedKeys() {
        Set<String> keys = new TreeSet<>();
        for (Map.Entry<String, Event> e : explicit.entrySet()) if (e.getValue().ack) keys.add(e.getKey());
        return keys;
    }

    /** @return the time of the latest legacy "Alarm Checked" = true sample, null if none */
    public Long lastLegacyCheck() {
        return legacy.isEmpty() ? null : legacy.lastKey();
    }

    /** @return the value of a new {@value #ATTRIBUTE} sample */
    public static String actionJson(boolean ack, Collection<String> keys) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("action", ack ? ACK : UNDO);
        ArrayNode alarms = node.putArray("alarms");
        for (String key : new LinkedHashSet<>(keys)) alarms.add(key);
        return node.toString();
    }

    /** @return the note of a new sample */
    public static String note(boolean ack, String account) {
        return (ack ? CHECKED_BY : UNCHECKED_BY) + account;
    }

    /** @return the account of a note "Checked by <account>", other notes trimmed, null if empty */
    static String account(String note) {
        if (note == null) return null;
        String text = note.trim();
        if (text.startsWith(CHECKED_BY)) text = text.substring(CHECKED_BY.length()).trim();
        return text.isEmpty() ? null : text;
    }

    static boolean isTrue(String value) {
        if (value == null) return false;
        String v = value.trim();
        return "1".equals(v) || "true".equalsIgnoreCase(v);
    }
}
