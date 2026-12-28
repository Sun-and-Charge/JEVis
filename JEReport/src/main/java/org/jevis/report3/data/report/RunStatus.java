/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.data.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.joda.time.DateTime;

import java.util.Objects;

/**
 * Tender point 07: the result of the runs of a report as JSON samples of "Run Status"
 * ({@code {status, message, periodStart, periodEnd, at, kind}}):
 * <ul>
 *     <li>{@code OK}: written and, if a notification is enabled, mailed;</li>
 *     <li>{@code WAITING}: the period has not ended yet, or rows have no new data ({@code message} names them);</li>
 *     <li>{@code SKIPPED}: the condition / precondition is not met;</li>
 *     <li>{@code FAILED}: an error ({@code message} = short text);</li>
 *     <li>{@code RUNNING}: a run now ({@code kind NOW}) has started.</li>
 * </ul>
 * A scheduled run adds a sample only when status or period differ from the latest sample (the 15-min cycles do not add
 * samples while waiting); a run now always does.
 */
public final class RunStatus {

    public static final String ATTRIBUTE = "Run Status";
    public static final String OK = "OK";
    public static final String WAITING = "WAITING";
    public static final String SKIPPED = "SKIPPED";
    public static final String FAILED = "FAILED";
    public static final String RUNNING = "RUNNING";
    public static final String SCHEDULED = "SCHEDULED";
    public static final String NOW = "NOW";
    static final int MAX_MESSAGE = 500;

    private static final Logger logger = LogManager.getLogger(RunStatus.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RunStatus() {
    }

    /** the JSON of one status */
    static String json(String status, String message, DateTime periodStart, DateTime periodEnd, DateTime at, String kind) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("status", status);
        if (message != null && !message.trim().isEmpty()) {
            node.put("message", message.length() > MAX_MESSAGE ? message.substring(0, MAX_MESSAGE) : message);
        } else {
            node.putNull("message");
        }
        node.put("periodStart", periodStart != null ? periodStart.toString() : null);
        node.put("periodEnd", periodEnd != null ? periodEnd.toString() : null);
        node.put("at", at.toString());
        node.put("kind", kind);
        return node.toString();
    }

    /**
     * @param latest the JSON of the latest sample or null
     * @return whether a new sample is written: always for a run now, else when there is none yet or status or period
     * differ from the latest
     */
    static boolean isNew(String latest, String status, DateTime periodStart, DateTime periodEnd, String kind) {
        if (NOW.equals(kind) || latest == null) return true;
        try {
            JsonNode node = MAPPER.readTree(latest);
            if (node == null || !node.isObject()) return true;
            return !status.equals(node.path("status").asText(null))
                    || !sameTime(node.path("periodStart").asText(null), periodStart)
                    || !sameTime(node.path("periodEnd").asText(null), periodEnd);
        } catch (Exception e) {
            return true;
        }
    }

    private static boolean sameTime(String stored, DateTime time) {
        if (stored == null || time == null) return stored == null && time == null;
        try {
            return new DateTime(stored).getMillis() == time.getMillis();
        } catch (IllegalArgumentException e) {
            return Objects.equals(stored, time.toString());
        }
    }

    /**
     * Writes the status if it is new ({@link #isNew}); a report whose class has no "Run Status" yet is left alone.
     */
    public static void write(JEVisObject report, String status, String message, DateTime periodStart, DateTime periodEnd, String kind) {
        try {
            JEVisAttribute attribute = report.getAttribute(ATTRIBUTE);
            if (attribute == null) return;
            JEVisSample latest = attribute.getLatestSample();
            String latestJson = latest != null ? latest.getValueAsString() : null;
            if (!isNew(latestJson, status, periodStart, periodEnd, kind)) return;
            DateTime now = new DateTime();
            attribute.buildSample(now, json(status, message, periodStart, periodEnd, now, kind)).commit();
        } catch (Exception e) {
            logger.error("Could not write the run status of report {}", report.getID(), e);
        }
    }
}
