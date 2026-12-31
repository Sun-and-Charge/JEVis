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
package org.jevis.commons.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.unit.ChartUnits.QuantityUnits;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.SampleHistory;
import org.joda.time.DateTime;
import org.joda.time.format.ISODateTimeFormat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Writers of the table parts: values, meter readings, notes, alarms, corrections, user log and operation log
 * (docs/EXPORT-HANDOVER.md "Columns").
 */
final class DataParts {

    private static final Logger logger = LogManager.getLogger(DataParts.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    static final List<String> RAW_CLASSES = SampleHistory.RAW_CLASSES;
    static final List<String> CLEAN_CLASSES = Arrays.asList("Clean Data", "Forecast Data");
    static final List<String> MATH_CLASSES = Collections.singletonList("Math Data");
    static final List<String> DERIVED_CLASSES = SampleHistory.DERIVED_CLASSES;
    static final String VALUE = "Value";
    static final String CLASS_OUTPUT = "Output";
    static final String CLASS_METER = "Measurement Instrument";
    static final String CLASS_REGISTER = "Meter Register";
    static final String CLASS_NOTES = "Data Notes";
    static final String CLASS_ALARM_CONFIGURATION = "Alarm Configuration";
    static final String CLASS_USER = "User";

    static final List<String> VALUE_COLUMNS = Arrays.asList("row_id", "path", "class", "unit", "timestamp", "value", "note", "aggregation");

    private DataParts() {
    }

    // ---------------------------------------------------------------- helpers

    /** @return the attribute of the object, null if missing */
    static JsonAttribute attribute(ExportContext ctx, long id, String name) {
        for (JsonAttribute attribute : ctx.source.attributes(id)) if (name.equals(attribute.getType())) return attribute;
        return null;
    }

    /** @return the latest value of the attribute, null if none */
    static String latest(ExportContext ctx, long id, String name) {
        JsonAttribute attribute = attribute(ctx, id, name);
        if (attribute == null || attribute.getLatestValue() == null) return null;
        return attribute.getLatestValue().getValue();
    }

    static String unit(JsonAttribute attribute) {
        if (attribute == null) return "";
        JsonUnit unit = attribute.getDisplayUnit() != null && label(attribute.getDisplayUnit()) != null
                ? attribute.getDisplayUnit() : attribute.getInputUnit();
        String label = label(unit);
        return label != null ? label : "";
    }

    private static String label(JsonUnit unit) {
        if (unit == null || unit.getLabel() == null || unit.getLabel().trim().isEmpty()) return null;
        return unit.getLabel().trim();
    }

    /** @return the period split into windows of at most one year (bounded memory per read) */
    static List<DateTime[]> windows(DateTime from, DateTime until) {
        List<DateTime[]> result = new ArrayList<>();
        if (from == null || until == null) {
            result.add(new DateTime[]{from, until});
            return result;
        }
        DateTime start = from;
        while (!start.isAfter(until)) {
            DateTime end = start.plusYears(1).minusMillis(1);
            if (end.isAfter(until)) end = until;
            result.add(new DateTime[]{start, end});
            start = end.plusMillis(1);
        }
        return result;
    }

    /**
     * @return the yearly windows of a row: the period of the request, or with "whole period" the first to the last
     * time stamp of the row (so long histories are still read one year at a time)
     */
    static List<DateTime[]> rowWindows(ExportContext ctx, JsonAttribute attribute) {
        DateTime from = ctx.from(), until = ctx.until();
        if (from == null && attribute != null) from = attributeTime(attribute.getBegins(), ctx);
        if (until == null && attribute != null) until = attributeTime(attribute.getEnds(), ctx);
        return windows(from, until);
    }

    private static DateTime attributeTime(String text, ExportContext ctx) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            return ISODateTimeFormat.dateTimeParser().withOffsetParsed().parseDateTime(text.trim()).withZone(ctx.request.zone);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** @return the ids of the rows that are the output of a calculation */
    static Set<Long> calculationOutputs(ExportContext ctx) {
        Set<Long> global = ctx.source.calculationOutputs();
        if (global != null) return global;
        Set<Long> result = new HashSet<>();
        for (JsonObject output : ctx.ofClass(CLASS_OUTPUT)) {
            Long target = SampleHistory.firstTargetId(latest(ctx, output.getId(), "Output"));
            if (target != null) result.add(target);
        }
        return result;
    }

    // ---------------------------------------------------------------- values

    /** @return the rows of the value part */
    static List<JsonObject> valueRows(ExportContext ctx, ExportPart part) {
        Set<Long> outputs = calculationOutputs(ctx);
        List<JsonObject> rows = new ArrayList<>();
        for (JsonObject object : ctx.objects) {
            String c = object.getJevisClass();
            boolean derived = ctx.classes.isAny(c, DERIVED_CLASSES);
            boolean raw = !derived && ctx.classes.isAny(c, RAW_CLASSES);
            boolean output = outputs.contains(object.getId());
            switch (part) {
                case VALUES_RAW:
                    if (raw && !output) rows.add(object);
                    break;
                case VALUES_CLEAN:
                    if (ctx.classes.isAny(c, CLEAN_CLASSES)) rows.add(object);
                    break;
                case VALUES_CALCULATED:
                    if (ctx.classes.isAny(c, MATH_CLASSES) || (output && (raw || !ctx.classes.isAny(c, CLEAN_CLASSES)))) {
                        rows.add(object);
                    }
                    break;
                default:
                    break;
            }
        }
        return rows;
    }

    private static QuantityUnits quantityUnits;

    private static synchronized boolean quantityUnit(String unit) {
        try {
            if (quantityUnits == null) quantityUnits = new QuantityUnits();
            return unit != null && !unit.isEmpty() && quantityUnits.isQuantityUnit(unit);
        } catch (Throwable t) {
            logger.warn("Could not load the quantity units", t);
            return false;
        }
    }

    /** @return whether the values of the row are summed when aggregated */
    static boolean isQuantity(ExportContext ctx, JsonObject row, String unit) {
        if (ctx.classes.isAny(row.getJevisClass(), CLEAN_CLASSES)) {
            String flag = latest(ctx, row.getId(), "Value is a Quantity");
            if (flag != null) return "true".equalsIgnoreCase(flag.trim()) || "1".equals(flag.trim());
        }
        return quantityUnit(unit);
    }

    static void values(ExportContext ctx, ExportPart part) throws Exception {
        String path = part == ExportPart.VALUES_RAW ? "values/raw.csv"
                : part == ExportPart.VALUES_CLEAN ? "values/clean.csv" : "values/calculated.csv";
        List<JsonObject> rows = valueRows(ctx, part);
        ExportRequest.Aggregation aggregation = part.usesAggregation() ? ctx.request.aggregation : ExportRequest.Aggregation.NONE;
        long values = 0;
        try (ExportTable table = ctx.table(path, part, VALUE_COLUMNS, "row_id", "value")) {
            int done = 0;
            for (JsonObject row : rows) {
                ctx.checkCancelled();
                ctx.progress.update(part, done++, rows.size());
                JsonAttribute attribute = attribute(ctx, row.getId(), VALUE);
                if (attribute == null || attribute.getSampleCount() == 0 && attribute.getLatestValue() == null) continue;
                String unit = unit(attribute);
                String rowPath = ctx.paths.path(row.getId());
                boolean sum = aggregation != ExportRequest.Aggregation.NONE && isQuantity(ctx, row, unit);
                Bucket bucket = null;
                for (DateTime[] window : rowWindows(ctx, attribute)) {
                    for (JsonSample sample : ctx.source.samples(row.getId(), VALUE, window[0], window[1])) {
                        Long millis = ExportContext.millis(sample);
                        if (aggregation == ExportRequest.Aggregation.NONE || millis == null) {
                            table.row(row.getId(), rowPath, row.getJevisClass(), unit, ctx.time(sample), sample.getValue(),
                                    sample.getNote(), "none");
                            values++;
                            continue;
                        }
                        double v;
                        try {
                            v = Double.parseDouble(sample.getValue().trim());
                        } catch (Exception e) {
                            continue;
                        }
                        long start = aggregation.bucket(millis, ctx.request.zone);
                        if (bucket != null && bucket.start != start) {
                            bucket.write(table, row, rowPath, unit, sum, ctx);
                            values++;
                            bucket = null;
                        }
                        if (bucket == null) bucket = new Bucket(start);
                        bucket.sum += v;
                        bucket.count++;
                    }
                }
                if (bucket != null) {
                    bucket.write(table, row, rowPath, unit, sum, ctx);
                    values++;
                }
            }
            ctx.count(part.id() + ".rows", rows.size());
            ctx.count(part.id() + ".values", values);
            ctx.finish(table, path, part.name(ctx.request.language));
        }
    }

    private static final class Bucket {
        final long start;
        double sum;
        int count;

        Bucket(long start) {
            this.start = start;
        }

        void write(ExportTable table, JsonObject row, String path, String unit, boolean quantity, ExportContext ctx) throws IOException {
            double value = quantity ? sum : sum / count;
            table.row(row.getId(), path, row.getJevisClass(), unit, ctx.time(start), value, "", quantity ? "sum" : "avg");
        }
    }

    // ---------------------------------------------------------------- readings

    static final List<String> READING_COLUMNS = Arrays.asList("meter_id", "meter_path", "meter_class", "device_number",
            "register_id", "register_code", "register_kind", "row_id", "row_path", "unit", "timestamp", "value", "note");

    /** one register of a meter (or the meter's "Online ID" row if it has no registers) */
    static final class Register {
        final JsonObject meter;
        final JsonObject register;
        final JsonObject row;

        Register(JsonObject meter, JsonObject register, JsonObject row) {
            this.meter = meter;
            this.register = register;
            this.row = row;
        }
    }

    /** @return the registers of the readable meters of the scope with their readable target rows */
    static List<Register> registers(ExportContext ctx) {
        List<Register> result = new ArrayList<>();
        for (JsonObject meter : ctx.ofClass(CLASS_METER)) {
            boolean any = false;
            for (Long childId : ctx.source.children(meter.getId())) {
                JsonObject register = ctx.inScope(childId);
                if (register == null || !ctx.classes.isA(register.getJevisClass(), CLASS_REGISTER)) continue;
                any = true;
                result.add(new Register(meter, register, readableRow(ctx, latest(ctx, register.getId(), "Target"))));
            }
            if (!any) {
                JsonObject row = readableRow(ctx, latest(ctx, meter.getId(), "Online ID"));
                if (row != null) result.add(new Register(meter, null, row));
            }
        }
        return result;
    }

    private static JsonObject readableRow(ExportContext ctx, String target) {
        Long id = SampleHistory.firstTargetId(target);
        if (id == null) return null;
        JsonObject row = ctx.source.object(id);
        return row != null && ctx.source.canRead(row) && !ExportContext.deleted(row) ? row : null;
    }

    static void readings(ExportContext ctx) throws Exception {
        String path = "readings/readings.csv";
        List<Register> registers = registers(ctx);
        long values = 0;
        try (ExportTable table = ctx.table(path, ExportPart.READINGS, READING_COLUMNS, "meter_id", "register_id", "row_id", "value")) {
            int done = 0;
            for (Register r : registers) {
                ctx.checkCancelled();
                ctx.progress.update(ExportPart.READINGS, done++, registers.size());
                if (r.row == null) continue;
                String device = latest(ctx, r.meter.getId(), "Device Number");
                String code = r.register != null ? latest(ctx, r.register.getId(), "Code") : null;
                String kind = r.register != null ? latest(ctx, r.register.getId(), "Kind") : null;
                JsonAttribute rowAttribute = attribute(ctx, r.row.getId(), VALUE);
                String unit = unit(rowAttribute);
                String meterPath = ctx.paths.path(r.meter.getId());
                String rowPath = ctx.paths.path(r.row.getId());
                for (DateTime[] window : rowWindows(ctx, rowAttribute)) {
                    for (JsonSample sample : ctx.source.samples(r.row.getId(), VALUE, window[0], window[1])) {
                        table.row(r.meter.getId(), meterPath, r.meter.getJevisClass(), device,
                                r.register != null ? r.register.getId() : null, code, kind,
                                r.row.getId(), rowPath, unit, ctx.time(sample), sample.getValue(), sample.getNote());
                        values++;
                    }
                }
            }
            ctx.count("readings.registers", registers.size());
            ctx.count("readings.values", values);
            ctx.finish(table, path, ExportPart.READINGS.name(ctx.request.language));
        }
    }

    // ---------------------------------------------------------------- notes

    static final List<String> NOTE_COLUMNS = Arrays.asList("note_id", "row_id", "row_path", "timestamp", "text", "tag", "user");

    static void notes(ExportContext ctx) throws Exception {
        String path = "notes/notes.csv";
        long count = 0;
        try (ExportTable table = ctx.table(path, ExportPart.NOTES, NOTE_COLUMNS, "note_id", "row_id")) {
            for (JsonObject notes : ctx.ofClass(CLASS_NOTES)) {
                ctx.checkCancelled();
                Long rowId = ctx.source.parent(notes.getId());
                JsonObject row = rowId != null ? ctx.source.object(rowId) : null;
                boolean rowReadable = row != null && ctx.source.canRead(row);
                Map<String, String> tags = byTime(ctx.source.samples(notes.getId(), "Tag", ctx.from(), ctx.until()));
                Map<String, String> users = byTime(ctx.source.samples(notes.getId(), "User", ctx.from(), ctx.until()));
                for (JsonSample sample : ctx.source.samples(notes.getId(), VALUE, ctx.from(), ctx.until())) {
                    table.row(notes.getId(), rowReadable ? rowId : null, rowReadable ? ctx.paths.path(rowId) : ExportPaths.HIDDEN,
                            ctx.time(sample), sample.getValue(), tags.get(sample.getTs()), users.get(sample.getTs()));
                    count++;
                }
            }
            ctx.count("notes", count);
            ctx.finish(table, path, ExportPart.NOTES.name(ctx.request.language));
        }
    }

    private static Map<String, String> byTime(List<JsonSample> samples) {
        Map<String, String> result = new HashMap<>();
        for (JsonSample sample : samples) result.put(sample.getTs(), sample.getValue());
        return result;
    }

    // ---------------------------------------------------------------- alarms

    static final List<String> ALARM_COLUMNS = Arrays.asList("key", "timestamp", "logged", "configuration_id",
            "configuration_path", "row_id", "row_path", "attribute", "is_value", "operator", "should_be_value", "tolerance",
            "type", "log_value", "checked", "checked_by", "checked_at");
    static final List<String> ACK_COLUMNS = Arrays.asList("configuration_id", "configuration_path", "timestamp", "action", "alarms", "note");
    static final String ATTRIBUTE_ACKS = "Alarm Acknowledgements";
    static final String ATTRIBUTE_CHECKED = "Alarm Checked";

    /** acknowledgement state of one alarm key */
    static final class Ack {
        boolean checked;
        String by;
        String at;
    }

    /** @return the state per alarm key after all acknowledgement samples (oldest first) */
    static Map<String, Ack> acknowledgements(ExportContext ctx, List<JsonSample> samples) {
        Map<String, Ack> result = new HashMap<>();
        for (JsonSample sample : samples) {
            try {
                JsonNode node = MAPPER.readTree(sample.getValue());
                boolean ack = "ack".equals(node.path("action").asText());
                for (JsonNode key : node.path("alarms")) {
                    Ack state = result.computeIfAbsent(key.asText(), k -> new Ack());
                    state.checked = ack;
                    state.by = account(sample.getNote());
                    state.at = ctx.time(sample);
                }
            } catch (Exception e) {
                /* not an acknowledgement in the current format */
            }
        }
        return result;
    }

    /** @return the account of a note "Checked by max" / "Unchecked by max", the note itself otherwise */
    static String account(String note) {
        if (note == null) return null;
        int i = note.indexOf(" by ");
        return i >= 0 ? note.substring(i + 4).trim() : note;
    }

    static void alarms(ExportContext ctx) throws Exception {
        String path = "alarms/alarms.csv";
        String ackPath = "alarms/acknowledgements.csv";
        long count = 0, acks = 0;
        try (ExportTable table = ctx.table(path, ExportPart.ALARMS, ALARM_COLUMNS, "configuration_id", "row_id", "is_value",
                "should_be_value", "tolerance", "log_value");
             ExportTable ackTable = ctx.table(ackPath, ExportPart.ALARMS, ACK_COLUMNS, "configuration_id")) {
            for (JsonObject configuration : ctx.ofClass(CLASS_ALARM_CONFIGURATION)) {
                ctx.checkCancelled();
                long cid = configuration.getId();
                String cPath = ctx.paths.path(cid);
                List<JsonSample> ackSamples = ctx.source.samples(cid, ATTRIBUTE_ACKS, null, null);
                Map<String, Ack> state = acknowledgements(ctx, ackSamples);
                for (JsonSample sample : ackSamples) {
                    String action = null, keys = null;
                    try {
                        JsonNode node = MAPPER.readTree(sample.getValue());
                        action = node.path("action").asText(null);
                        List<String> list = new ArrayList<>();
                        for (JsonNode key : node.path("alarms")) list.add(key.asText());
                        keys = String.join(",", list);
                    } catch (Exception e) {
                        keys = sample.getValue();
                    }
                    ackTable.row(cid, cPath, ctx.time(sample), action, keys, sample.getNote());
                    acks++;
                }
                for (JsonSample sample : ctx.source.samples(cid, ATTRIBUTE_CHECKED, null, null)) {
                    boolean checked = "true".equalsIgnoreCase(sample.getValue()) || "1".equals(sample.getValue());
                    ackTable.row(cid, cPath, ctx.time(sample), checked ? "checked" : "unchecked", "", sample.getNote());
                    acks++;
                }
                /* JEAlarm logs an alarm after it happened (often days later when it catches up): the period applies to the
                 * alarm time, so every log written from the period start on is read and the alarms are filtered by time */
                Set<String> seen = new HashSet<>();
                for (JsonSample logFile : ctx.source.samples(cid, "Log File", ctx.from(), null)) {
                    byte[] content = ctx.source.file(cid, "Log File", logFile);
                    if (content == null) continue;
                    JsonNode alarms;
                    try {
                        alarms = MAPPER.readTree(new String(content, StandardCharsets.UTF_8));
                    } catch (Exception e) {
                        ctx.warnings.add("Unreadable alarm log of " + cid + " at " + logFile.getTs());
                        continue;
                    }
                    if (alarms == null || !alarms.isArray()) continue;
                    for (JsonNode alarm : alarms) {
                        long object = alarm.path("object").asLong(-1);
                        String attribute = alarm.path("attribute").asText("");
                        String type = alarm.path("alarmType").asText("");
                        Long time = millisOf(alarm.path("timeStamp").asText(null));
                        if (time != null && !ctx.inPeriod(time)) continue;
                        String key = object + "|" + attribute + "|" + (time != null ? time : "") + "|" + type;
                        if (!seen.add(key)) continue;
                        JsonObject row = object > 0 ? ctx.source.object(object) : null;
                        boolean readable = row != null && ctx.source.canRead(row);
                        Ack ack = state.get(key);
                        table.row(key, time != null ? ctx.time(time) : alarm.path("timeStamp").asText(""), ctx.time(logFile),
                                cid, cPath, object > 0 ? object : null, readable ? ctx.paths.path(object) : ExportPaths.HIDDEN,
                                attribute, number(alarm.path("isValue")), alarm.path("operator").asText(""),
                                number(alarm.path("shouldBeValue")), number(alarm.path("tolerance")), type,
                                alarm.hasNonNull("logValue") ? alarm.path("logValue").asInt() : null,
                                ack != null && ack.checked, ack != null ? ack.by : null, ack != null ? ack.at : null);
                        count++;
                    }
                }
            }
            ctx.count("alarms", count);
            ctx.count("alarms.acknowledgements", acks);
            ctx.finish(table, path, ExportPart.ALARMS.name(ctx.request.language));
            ctx.finish(ackTable, ackPath, "Quittierungen");
        }
    }

    private static Object number(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode() ? null : node.isNumber() ? (Object) node.asDouble() : node.asText();
    }

    private static Long millisOf(String text) {
        if (text == null || text.isEmpty()) return null;
        try {
            return DateTime.parse(text).getMillis();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- corrections

    static final List<String> CORRECTION_COLUMNS = Arrays.asList("id", "row_id", "row_path", "attribute", "timestamp",
            "kind", "old_value", "old_note", "new_value", "new_note", "changed_at", "user_id", "user_name", "reason", "source");

    static void corrections(ExportContext ctx) throws Exception {
        String path = "corrections/corrections.csv";
        List<Long> rows = new ArrayList<>();
        for (JsonObject object : ctx.objects) {
            if (ctx.classes.isAny(object.getJevisClass(), RAW_CLASSES) && !ctx.classes.isAny(object.getJevisClass(), DERIVED_CLASSES)) {
                rows.add(object.getId());
            }
        }
        long from = ctx.from() != null ? ctx.from().getMillis() : Long.MIN_VALUE;
        long until = ctx.until() != null ? ctx.until().getMillis() : Long.MAX_VALUE;
        List<SampleHistory.Entry> entries = rows.isEmpty() ? Collections.emptyList() : ctx.source.corrections(rows, from, until);
        List<SampleHistory.Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparingLong((SampleHistory.Entry e) -> e.changedAt).thenComparingLong(e -> e.id));
        try (ExportTable table = ctx.table(path, ExportPart.CORRECTIONS, CORRECTION_COLUMNS, "id", "row_id", "user_id")) {
            for (SampleHistory.Entry e : sorted) {
                if (!ctx.ids.contains(e.object)) continue;
                table.row(e.id, e.object, ctx.paths.path(e.object), e.attribute, ctx.time(e.timestamp), e.kind,
                        e.oldValue, e.oldNote, e.newValue, e.newNote, ctx.time(e.changedAt), e.userId, e.userName, e.reason, e.source);
            }
            ctx.count("corrections", table.rows());
            ctx.finish(table, path, ExportPart.CORRECTIONS.name(ctx.request.language));
        }
    }

    // ---------------------------------------------------------------- user log

    static final List<String> USER_LOG_COLUMNS = Arrays.asList("id", "timestamp", "user_id", "user_name", "action",
            "object_id", "object_path", "details");

    static final int USER_LOG_CHECK = 10_000;

    static void userLog(ExportContext ctx) throws Exception {
        String path = "user-log/user-log.csv";
        Set<Long> users = new HashSet<>();
        for (JsonObject user : ctx.ofClass(CLASS_USER)) users.add(user.getId());
        long from = ctx.from() != null ? ctx.from().getMillis() : 0;
        long until = ctx.until() != null ? ctx.until().getMillis() : Long.MAX_VALUE;
        try (ExportTable table = ctx.table(path, ExportPart.USER_LOG, USER_LOG_COLUMNS, "id", "user_id", "object_id")) {
            /* the whole log of the server is streamed (it can hold millions of entries) and filtered here */
            long[] seen = {0};
            ctx.source.userLog(from, until, e -> {
                if (++seen[0] % USER_LOG_CHECK == 0) ctx.checkCancelled();
                boolean object = e.getObjectId() != null && ctx.ids.contains(e.getObjectId());
                boolean user = e.getUserId() != null && users.contains(e.getUserId());
                if (!object && !user) return;
                table.row(e.getId(), e.getTimestamp() != null ? ctx.time(e.getTimestamp()) : null, e.getUserId(),
                        e.getUserName(), e.getAction(), e.getObjectId(), object ? ctx.paths.path(e.getObjectId()) : null,
                        e.getDetails());
            });
            ctx.count("userLog", table.rows());
            ctx.finish(table, path, ExportPart.USER_LOG.name(ctx.request.language));
        }
    }

    // ---------------------------------------------------------------- operation log (tender point 14)

    static final String CLASS_CONTROL_POINT = "Control Point";
    static final List<String> SITE_CLASSES = Arrays.asList("Building", "Organization");
    static final List<String> OPERATION_COLUMNS = Arrays.asList("id", "requested_at", "point_id", "point_path", "value",
            "old_value", "readback_value", "status", "message", "user_id", "user_name", "source", "reason", "notifier_id",
            "claimed_at", "finished_at", "target");

    /**
     * The commands of the control points of the scope and of the sites in it (also of points that were moved away
     * or deleted since), oldest first.
     */
    static void operations(ExportContext ctx) throws Exception {
        String path = "operations/commands.csv";
        Set<Long> objects = new LinkedHashSet<>();
        for (JsonObject point : ctx.ofClass(CLASS_CONTROL_POINT)) objects.add(point.getId());
        for (JsonObject site : ctx.ofClass(SITE_CLASSES.toArray(new String[0]))) objects.add(site.getId());
        objects.add(ctx.scope.getId());
        long from = ctx.from() != null ? ctx.from().getMillis() : Long.MIN_VALUE;
        long until = ctx.until() != null ? ctx.until().getMillis() : Long.MAX_VALUE;
        List<org.jevis.commons.ws.sql.operation.DeviceCommand> commands = new ArrayList<>(ctx.source.deviceCommands(objects, from, until));
        commands.sort(Comparator.comparingLong((org.jevis.commons.ws.sql.operation.DeviceCommand c) -> c.requestedAt).thenComparingLong(c -> c.id));
        try (ExportTable table = ctx.table(path, ExportPart.OPERATIONS, OPERATION_COLUMNS, "id", "point_id", "user_id", "notifier_id")) {
            for (org.jevis.commons.ws.sql.operation.DeviceCommand c : commands) {
                table.row(c.id, ctx.time(c.requestedAt), c.writePoint, ctx.ids.contains(c.writePoint) ? ctx.paths.path(c.writePoint) : null,
                        c.value, c.oldValue, c.readbackValue, c.status, c.message, c.requestedBy, c.requestedName, c.source, c.reason,
                        c.notifier, c.claimedAt != null ? ctx.time(c.claimedAt) : null, c.finishedAt != null ? ctx.time(c.finishedAt) : null,
                        c.target);
            }
            ctx.count("operations", table.rows());
            ctx.finish(table, path, ExportPart.OPERATIONS.name(ctx.request.language));
        }
    }
}
