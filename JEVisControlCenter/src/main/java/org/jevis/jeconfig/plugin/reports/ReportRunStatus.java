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
package org.jevis.jeconfig.plugin.reports;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.util.function.Function;

/**
 * Tender point 07: the "Run Status" of a report as JEReport writes it (JSON {@code {status, message, periodStart,
 * periodEnd, at, kind}}) and the short text the report plugin shows next to the date list.
 */
public final class ReportRunStatus {

    public static final String ATTRIBUTE = "Run Status";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DATE = DateTimeFormat.forPattern("dd.MM.yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormat.forPattern("dd.MM.yyyy HH:mm");

    public final String status;
    public final String message;
    public final DateTime periodStart;
    public final DateTime periodEnd;
    public final DateTime at;
    public final String kind;

    private ReportRunStatus(String status, String message, DateTime periodStart, DateTime periodEnd, DateTime at, String kind) {
        this.status = status;
        this.message = message;
        this.periodStart = periodStart;
        this.periodEnd = periodEnd;
        this.at = at;
        this.kind = kind;
    }

    /** @return the status, or null if the text is no run status */
    public static ReportRunStatus parse(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null || !node.isObject()) return null;
            String status = text(node, "status");
            if (status == null) return null;
            return new ReportRunStatus(status, text(node, "message"), time(text(node, "periodStart")),
                    time(text(node, "periodEnd")), time(text(node, "at")), text(node, "kind"));
        } catch (Exception e) {
            return null;
        }
    }

    /** @return the i18n key of the status text */
    public String statusKey() {
        switch (status) {
            case "OK":
                return "plugin.reports.runstatus.ok";
            case "WAITING":
                return "plugin.reports.runstatus.waiting";
            case "SKIPPED":
                return "plugin.reports.runstatus.skipped";
            case "FAILED":
                return "plugin.reports.runstatus.failed";
            case "RUNNING":
                return "plugin.reports.runstatus.running";
            default:
                return null;
        }
    }

    /**
     * @param translate i18n lookup
     * @param zone      zone of the run time (the period keeps the report's offset)
     * @return e.g. "Letzter Lauf: OK · 01.11.2026–30.11.2026 · 01.12.2026 06:15"
     */
    public String text(Function<String, String> translate, DateTimeZone zone) {
        String key = statusKey();
        StringBuilder text = new StringBuilder(key != null ? translate.apply(key) : status);
        if (periodStart != null) {
            text.append(" \u00b7 ").append(DATE.print(periodStart)).append('\u2013')
                    .append(periodEnd != null ? DATE.print(periodEnd) : "\u2026");
        }
        if (at != null) text.append(" \u00b7 ").append(TIME.print(at.withZone(zone)));
        return text.toString();
    }

    /** @return the message for the tooltip, or null */
    public String tooltip() {
        return message != null && !message.trim().isEmpty() ? message.trim() : null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && !value.isNull() && !value.asText().trim().isEmpty() ? value.asText().trim() : null;
    }

    private static DateTime time(String iso) {
        if (iso == null) return null;
        try {
            return DateTime.parse(iso);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
