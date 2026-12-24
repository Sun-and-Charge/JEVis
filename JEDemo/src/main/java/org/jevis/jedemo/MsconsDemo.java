/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * R08 demo: daily MSCONS files (load profile, 15 min) built from a replayed demo row, so a "Local Folder Server" with an
 * MSCONS parser imports them like files of a grid operator. Pure parts (configuration, which files are delivered for a
 * day, the EDIFACT text); writing is in {@link MsconsDemoWriter}.
 * <p>
 * Deliveries by calendar day, the same every month so the demo can be explained: the 13th is never delivered (a gap the
 * data source page lists), the 20th comes with substitute values 08:00-10:00 and is corrected with the file of the
 * 21st, the 27th is delivered twice with the same content (ignored as a repeat). DST days need nothing special: the
 * values keep the row's timestamps and the times carry their UTC offset.
 */
final class MsconsDemo {

    static final ZoneId ZONE = ReplayPlanner.ZONE;
    static final int MISSING_DAY = 13;
    static final int SUBSTITUTE_DAY = 20;
    static final int REPEAT_DAY = 27;
    static final LocalTime SUBSTITUTE_FROM = LocalTime.of(8, 0);
    static final LocalTime SUBSTITUTE_UNTIL = LocalTime.of(10, 0);
    static final double SUBSTITUTE_FACTOR = 0.8;
    /** a file is "sent" the morning after its day */
    static final LocalTime SENT_AT = LocalTime.of(6, 0);
    /** at most this many days are caught up per run */
    static final int MAX_DAYS_PER_RUN = 40;

    private static final ObjectMapper JSON = new ObjectMapper();

    private MsconsDemo() {
    }

    /** one entry of the service attribute "MSCONS Exports" */
    static final class Export {
        long row;
        String folder;
        String meteringLocation;
        String obis = "1-1:1.29.0";
        String sender = "9900000000001";
        String recipient = "9900000000002";
        /** first day to write when there is no state yet (default: yesterday) */
        LocalDate firstDay;
        int minutes = 15;
    }

    static List<Export> parse(String json, List<String> problems) {
        List<Export> result = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return result;
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (Exception e) {
            problems.add("not JSON: " + e.getMessage());
            return result;
        }
        if (!root.isArray()) {
            problems.add("a JSON list is expected");
            return result;
        }
        int i = 0;
        for (JsonNode n : root) {
            i++;
            Export e = new Export();
            e.row = n.path("row").asLong(0);
            e.folder = text(n, "folder");
            e.meteringLocation = text(n, "meteringLocation");
            if (text(n, "obis") != null) e.obis = text(n, "obis");
            if (text(n, "sender") != null) e.sender = text(n, "sender");
            if (text(n, "recipient") != null) e.recipient = text(n, "recipient");
            if (n.has("minutes")) e.minutes = n.path("minutes").asInt(15);
            try {
                if (text(n, "firstDay") != null) e.firstDay = LocalDate.parse(text(n, "firstDay"));
            } catch (Exception ex) {
                problems.add("entry " + i + ": firstDay is not yyyy-MM-dd");
                continue;
            }
            if (e.row <= 0 || e.folder == null || e.meteringLocation == null) {
                problems.add("entry " + i + ": row, folder and meteringLocation are required");
                continue;
            }
            if (e.minutes <= 0 || 1440 % e.minutes != 0) {
                problems.add("entry " + i + ": minutes must divide a day");
                continue;
            }
            result.add(e);
        }
        return result;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() || v.asText().trim().isEmpty() ? null : v.asText().trim();
    }

    /** state: row -> last day handled */
    static Map<Long, LocalDate> parseState(String json) {
        Map<Long, LocalDate> state = new TreeMap<>();
        if (json == null || json.trim().isEmpty()) return state;
        try {
            JsonNode root = JSON.readTree(json);
            root.fields().forEachRemaining(e -> {
                try {
                    state.put(Long.parseLong(e.getKey()), LocalDate.parse(e.getValue().asText()));
                } catch (Exception ignored) {
                    /* a broken entry starts again from firstDay / yesterday */
                }
            });
        } catch (Exception ignored) {
            /* unreadable state = no state */
        }
        return state;
    }

    static String formatState(Map<Long, LocalDate> state) {
        Map<String, String> out = new TreeMap<>();
        state.forEach((k, v) -> out.put(String.valueOf(k), v.toString()));
        try {
            return JSON.writeValueAsString(out);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** the days to handle this run: after the last handled day (or from firstDay / yesterday) until yesterday */
    static List<LocalDate> days(LocalDate lastHandled, LocalDate firstDay, LocalDate today) {
        LocalDate yesterday = today.minusDays(1);
        LocalDate from = lastHandled != null ? lastHandled.plusDays(1) : (firstDay != null ? firstDay : yesterday);
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(yesterday) && days.size() < MAX_DAYS_PER_RUN; d = d.plusDays(1)) days.add(d);
        return days;
    }

    enum Kind {ORIGINAL, SUBSTITUTE, CORRECTION, REPEAT}

    /** one file: the values of {@code day}, sent at {@code created} */
    static final class Delivery {
        final LocalDate day;
        final Kind kind;
        final ZonedDateTime created;

        Delivery(LocalDate day, Kind kind, ZonedDateTime created) {
            this.day = day;
            this.kind = kind;
            this.created = created;
        }

        @Override
        public String toString() {
            return kind + " " + day + " created " + created;
        }
    }

    /** the files sent when {@code day} is complete */
    static List<Delivery> deliveries(LocalDate day) {
        ZonedDateTime sent = day.plusDays(1).atTime(SENT_AT).atZone(ZONE);
        List<Delivery> list = new ArrayList<>();
        switch (day.getDayOfMonth()) {
            case MISSING_DAY:
                break;
            case SUBSTITUTE_DAY:
                list.add(new Delivery(day, Kind.SUBSTITUTE, sent));
                break;
            case REPEAT_DAY:
                list.add(new Delivery(day, Kind.ORIGINAL, sent));
                list.add(new Delivery(day, Kind.REPEAT, sent));
                break;
            default:
                list.add(new Delivery(day, Kind.ORIGINAL, sent));
        }
        /* the correction of the day before goes out with this day's file, a quarter of an hour later */
        if (day.getDayOfMonth() == SUBSTITUTE_DAY + 1) {
            list.add(new Delivery(day.minusDays(1), Kind.CORRECTION, sent.plusMinutes(15)));
        }
        return list;
    }

    /** a measured interval */
    static final class Interval {
        final Instant start;
        final Instant end;
        final double quantity;

        Interval(Instant start, Instant end, double quantity) {
            this.start = start;
            this.end = end;
            this.quantity = quantity;
        }
    }

    /** a raw value of the row */
    static final class Value {
        final Instant ts;
        final double value;

        Value(Instant ts, double value) {
            this.ts = ts;
            this.value = value;
        }
    }

    /**
     * The intervals of one day from the row's values (oldest first, may reach into the next day): consumption values
     * stand for the interval starting at their timestamp; counter readings give the difference to the next reading
     * (a falling counter counts 0). Only values on the period grid are used.
     */
    static List<Interval> intervals(List<Value> values, LocalDate day, int minutes, boolean counter) {
        Instant from = day.atStartOfDay(ZONE).toInstant();
        Instant until = day.plusDays(1).atStartOfDay(ZONE).toInstant();
        Duration step = Duration.ofMinutes(minutes);
        List<Value> grid = new ArrayList<>();
        for (Value v : values) {
            if (v.ts.toEpochMilli() % step.toMillis() == 0) grid.add(v);
        }
        List<Interval> list = new ArrayList<>();
        for (int i = 0; i < grid.size(); i++) {
            Value v = grid.get(i);
            if (v.ts.isBefore(from) || !v.ts.isBefore(until)) continue;
            Instant end = v.ts.plus(step);
            if (!counter) {
                list.add(new Interval(v.ts, end, v.value));
            } else if (i + 1 < grid.size() && grid.get(i + 1).ts.equals(end)) {
                list.add(new Interval(v.ts, end, Math.max(0, grid.get(i + 1).value - v.value)));
            }
        }
        return list;
    }

    static boolean substituted(Interval interval) {
        LocalTime t = interval.start.atZone(ZONE).toLocalTime();
        return !t.isBefore(SUBSTITUTE_FROM) && t.isBefore(SUBSTITUTE_UNTIL);
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private static final DateTimeFormatter UNB_DATE = DateTimeFormatter.ofPattern("yyMMdd");
    private static final DateTimeFormatter UNB_TIME = DateTimeFormatter.ofPattern("HHmm");

    /** EDIFACT date/time format 303 with the UTC offset in hours of the demo zone, e.g. 202612200800?+01 */
    static String time303(Instant t) {
        ZonedDateTime z = t.atZone(ZONE);
        int hours = z.getOffset().getTotalSeconds() / 3600;
        return STAMP.format(z) + "?" + (hours < 0 ? "-" : "+") + String.format("%02d", Math.abs(hours));
    }

    static String fileName(Export export, Delivery d) {
        String loc = export.meteringLocation.replaceAll("[^A-Za-z0-9]", "");
        String tail = loc.length() > 6 ? loc.substring(loc.length() - 6) : loc;
        return "MSCONS_" + tail + "_" + d.day.toString().replace("-", "") + "_" + STAMP.format(d.created)
                + (d.kind == Kind.REPEAT ? "_2" : "") + ".txt";
    }

    /** the MSCONS interchange (D:04B, 2.4c) of one delivery; substitute values as QTY 67 with STS Z31 Z18 */
    static String message(Export export, Delivery d, List<Interval> intervals) {
        String ref = "D" + STAMP.format(d.created).substring(2);
        List<String> body = new ArrayList<>();
        body.add("UNH+1+MSCONS:D:04B:UN:2.4c");
        body.add("BGM+7+" + ref + "+9");
        body.add("DTM+137:" + time303(d.created.toInstant()) + ":303");
        body.add("NAD+MS+" + export.sender + "::293");
        body.add("NAD+MR+" + export.recipient + "::293");
        body.add("UNS+D");
        body.add("NAD+DP");
        body.add("LOC+172+" + export.meteringLocation);
        body.add("LIN+1");
        body.add("PIA+5+" + export.obis.replace(":", "?:") + ":SRW");
        for (Interval i : intervals) {
            boolean substitute = d.kind == Kind.SUBSTITUTE && substituted(i);
            double q = substitute ? Math.round(i.quantity * SUBSTITUTE_FACTOR * 1000.0) / 1000.0 : i.quantity;
            body.add("QTY+" + (substitute ? "67" : "220") + ":" + String.format(Locale.ROOT, "%.3f", q));
            body.add("DTM+163:" + time303(i.start) + ":303");
            body.add("DTM+164:" + time303(i.end) + ":303");
            if (substitute) body.add("STS+Z31++Z18");
        }
        body.add("UNT+" + (body.size() + 1) + "+1");
        StringBuilder sb = new StringBuilder("UNA:+.? '");
        sb.append("UNB+UNOC:3+").append(export.sender).append(":500+").append(export.recipient).append(":500+")
                .append(UNB_DATE.format(d.created)).append(':').append(UNB_TIME.format(d.created)).append('+').append(ref)
                .append("++TL'");
        for (String s : body) sb.append(s).append('\'');
        sb.append("UNZ+1+").append(ref).append('\'');
        return sb.toString();
    }
}
