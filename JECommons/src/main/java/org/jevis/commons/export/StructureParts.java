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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.SampleHistory;
import org.joda.time.format.DateTimeFormat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Writers of metadata, configuration and report files (docs/EXPORT-HANDOVER.md).
 */
final class StructureParts {

    static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    static final List<String> OBJECT_COLUMNS = Arrays.asList("id", "parent_id", "path", "name", "class", "local_names");
    static final List<String> ATTRIBUTE_COLUMNS = Arrays.asList("object_id", "path", "attribute", "primitive_type",
            "gui_type", "unit", "display_unit", "sample_rate", "sample_count", "first", "last", "latest_value");
    static final List<String> METER_COLUMNS = Arrays.asList("meter_id", "meter_path", "meter_class", "device_number",
            "serial_number", "meter_point", "register_id", "register_code", "register_kind", "counts_to_consumption",
            "row_id", "row_path");
    static final List<String> REPORT_COLUMNS = Arrays.asList("report_id", "report_path", "attribute", "timestamp",
            "file_name", "file", "bytes");

    static final List<String> DATA_SOURCE_CLASSES = Arrays.asList("Data Server", "Data Source", "Channel Directory",
            "Channel", "Data Point Directory", "Data Point", "VPN Connection");
    static final List<String> ALARM_LOG_ATTRIBUTES = Arrays.asList("Log", "Log File", "Alarm Checked",
            DataParts.ATTRIBUTE_ACKS, "Outage Log", "Outage State");
    static final String CLASS_REPORT = "Report";
    static final String CLASS_CALCULATION = "Calculation";
    static final String CLASS_INPUT = "Input";
    static final String CLASS_GROUP = "Group";

    private StructureParts() {
    }

    // ---------------------------------------------------------------- helpers

    private static Map<String, String> localNames(JsonObject object) {
        Map<String, String> names = new TreeMap<>();
        if (object.getI18n() != null) {
            for (JsonI18n i18n : object.getI18n()) {
                if (i18n.getKey() != null && i18n.getValue() != null) names.put(i18n.getKey(), i18n.getValue());
            }
        }
        return names;
    }

    /** @return whether the attribute is a secret; records it */
    static boolean secret(ExportContext ctx, JsonObject object, JsonAttribute attribute) {
        if (ctx.classes.isSecret(object.getJevisClass(), attribute.getType(), attribute.getPrimitiveType())) {
            ctx.secret(object.getId(), attribute.getType());
            return true;
        }
        return false;
    }

    /**
     * @return the latest values of the attributes by name: files by file name, secrets left out, excluded names
     * left out
     */
    static Map<String, Object> settings(ExportContext ctx, JsonObject object, Collection<String> exclude) {
        Map<String, Object> result = new TreeMap<>();
        for (JsonAttribute attribute : ctx.source.attributes(object.getId())) {
            String name = attribute.getType();
            if (exclude.contains(name) || secret(ctx, object, attribute)) continue;
            JsonSample latest = attribute.getLatestValue();
            if (latest == null) continue;
            if (attribute.getPrimitiveType() == JEVisConstants.PrimitiveType.FILE) {
                Map<String, Object> file = new LinkedHashMap<>();
                file.put("file", latest.getValue());
                file.put("timestamp", ctx.time(latest));
                result.put(name, file);
            } else {
                result.put(name, latest.getValue());
            }
        }
        return result;
    }

    static Map<String, Object> ref(ExportContext ctx, long id) {
        Map<String, Object> ref = new LinkedHashMap<>();
        JsonObject object = ctx.source.object(id);
        boolean readable = object != null && ctx.source.canRead(object);
        ref.put("id", id);
        ref.put("path", readable ? ctx.paths.path(id) : ExportPaths.HIDDEN);
        ref.put("class", readable ? object.getJevisClass() : null);
        ref.put("inScope", ctx.ids.contains(id));
        return ref;
    }

    /** @return the reference of an "Attribute Target" ({@code 123:Value}) or "Object Target" value */
    static Map<String, Object> target(ExportContext ctx, String value) {
        Long id = SampleHistory.firstTargetId(value);
        if (id == null) return null;
        Map<String, Object> ref = ref(ctx, id);
        int colon = value.indexOf(':');
        if (colon > 0) ref.put("attribute", value.substring(colon + 1).trim());
        return ref;
    }

    private static Map<String, Object> entry(ExportContext ctx, JsonObject object) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", object.getId());
        json.put("name", object.getName());
        json.put("class", object.getJevisClass());
        json.put("path", ctx.paths.path(object.getId()));
        Map<String, String> names = localNames(object);
        if (!names.isEmpty()) json.put("localNames", names);
        return json;
    }

    private static void writeJson(ExportContext ctx, String path, ExportPart part, Object value) throws Exception {
        Path file = ctx.file(path, part);
        JSON.writeValue(file.toFile(), value);
        ctx.added(file);
    }

    // ---------------------------------------------------------------- metadata

    static void metadata(ExportContext ctx) throws Exception {
        String lang = ctx.request.language;
        try (ExportTable objects = ctx.table("metadata/objects.csv", ExportPart.METADATA, OBJECT_COLUMNS, "id", "parent_id")) {
            for (JsonObject object : ctx.objects) {
                Long parent = ctx.source.parent(object.getId());
                Map<String, String> names = localNames(object);
                objects.row(object.getId(), parent, ctx.paths.path(object.getId()), object.getName(), object.getJevisClass(),
                        names.isEmpty() ? "" : JSON.writer().without(SerializationFeature.INDENT_OUTPUT).writeValueAsString(names));
            }
            ctx.count("objects", objects.rows());
            ctx.finish(objects, "metadata/objects.csv", "de".equals(lang) ? "Objekte" : "Objects");
        }
        try (ExportTable attributes = ctx.table("metadata/attributes.csv", ExportPart.METADATA, ATTRIBUTE_COLUMNS,
                "object_id", "primitive_type", "sample_count")) {
            for (JsonObject object : ctx.objects) {
                ctx.checkCancelled();
                String path = ctx.paths.path(object.getId());
                for (JsonAttribute attribute : ctx.source.attributes(object.getId())) {
                    boolean secret = secret(ctx, object, attribute);
                    boolean file = attribute.getPrimitiveType() == JEVisConstants.PrimitiveType.FILE;
                    JsonSample latest = attribute.getLatestValue();
                    String value = secret || file || latest == null ? null : latest.getValue();
                    attributes.row(object.getId(), path, attribute.getType(), attribute.getPrimitiveType(),
                            ctx.classes.guiType(object.getJevisClass(), attribute.getType()),
                            unitLabel(attribute.getInputUnit()), unitLabel(attribute.getDisplayUnit()),
                            attribute.getInputSampleRate(), attribute.getSampleCount(),
                            iso(ctx, attribute.getBegins()), iso(ctx, attribute.getEnds()), value);
                }
            }
            ctx.finish(attributes, "metadata/attributes.csv", "Attributes");
        }
        try (ExportTable meters = ctx.table("metadata/meters.csv", ExportPart.METADATA, METER_COLUMNS,
                "meter_id", "register_id", "row_id")) {
            Set<Long> withRegisters = new HashSet<>();
            for (DataParts.Register r : DataParts.registers(ctx)) {
                withRegisters.add(r.meter.getId());
                meterRow(ctx, meters, r.meter, r.register, r.row);
            }
            for (JsonObject meter : ctx.ofClass(DataParts.CLASS_METER)) {
                if (!withRegisters.contains(meter.getId())) meterRow(ctx, meters, meter, null, null);
            }
            ctx.finish(meters, "metadata/meters.csv", "Meters");
        }
        writeJson(ctx, "metadata/tree.json", ExportPart.METADATA, tree(ctx));
    }

    private static void meterRow(ExportContext ctx, ExportTable table, JsonObject meter, JsonObject register, JsonObject row)
            throws Exception {
        long m = meter.getId();
        table.row(m, ctx.paths.path(m), meter.getJevisClass(), DataParts.latest(ctx, m, "Device Number"),
                DataParts.latest(ctx, m, "Serial Number"), DataParts.latest(ctx, m, "Meter Point"),
                register != null ? register.getId() : null,
                register != null ? DataParts.latest(ctx, register.getId(), "Code") : null,
                register != null ? DataParts.latest(ctx, register.getId(), "Kind") : null,
                register != null ? DataParts.latest(ctx, register.getId(), "Counts to Consumption") : null,
                row != null ? row.getId() : null, row != null ? ctx.paths.path(row.getId()) : null);
    }

    private static String unitLabel(JsonUnit unit) {
        return unit != null && unit.getLabel() != null ? unit.getLabel() : "";
    }

    private static String iso(ExportContext ctx, String ts) {
        if (ts == null || ts.isEmpty()) return null;
        try {
            return ctx.time(JsonFactory.sampleDTF.parseDateTime(ts).getMillis());
        } catch (IllegalArgumentException e) {
            return ts;
        }
    }

    /** @return the readable objects as nested tree; objects below unreadable ones hang at their nearest readable ancestor */
    static List<Map<String, Object>> tree(ExportContext ctx) {
        Map<Long, Map<String, Object>> nodes = new LinkedHashMap<>();
        for (JsonObject object : ctx.objects) {
            Map<String, Object> node = entry(ctx, object);
            node.put("children", new ArrayList<Map<String, Object>>());
            nodes.put(object.getId(), node);
        }
        List<Map<String, Object>> roots = new ArrayList<>();
        for (JsonObject object : ctx.objects) {
            Long parent = object.getId() == ctx.request.scope ? null : ctx.source.parent(object.getId());
            Set<Long> seen = new HashSet<>();
            while (parent != null && !nodes.containsKey(parent) && seen.add(parent) && parent != ctx.request.scope) {
                parent = ctx.source.parent(parent);
            }
            Map<String, Object> holder = parent != null ? nodes.get(parent) : null;
            if (holder != null && parent != object.getId()) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> children = (List<Map<String, Object>>) holder.get("children");
                children.add(nodes.get(object.getId()));
            } else {
                roots.add(nodes.get(object.getId()));
            }
        }
        return roots;
    }

    // ---------------------------------------------------------------- configuration

    static void configuration(ExportContext ctx) throws Exception {
        List<Map<String, Object>> calculations = new ArrayList<>();
        for (JsonObject calc : ctx.ofClass(CLASS_CALCULATION)) {
            Map<String, Object> json = entry(ctx, calc);
            json.put("enabled", DataParts.latest(ctx, calc.getId(), "Enabled"));
            json.put("expression", DataParts.latest(ctx, calc.getId(), "Expression"));
            json.put("settings", settings(ctx, calc, Arrays.asList("Enabled", "Expression")));
            List<Map<String, Object>> inputs = new ArrayList<>();
            List<Map<String, Object>> outputs = new ArrayList<>();
            for (Long childId : ctx.source.children(calc.getId())) {
                JsonObject child = ctx.inScope(childId);
                if (child == null) continue;
                if (ctx.classes.isA(child.getJevisClass(), CLASS_INPUT)) {
                    Map<String, Object> input = new LinkedHashMap<>();
                    input.put("id", child.getId());
                    input.put("identifier", DataParts.latest(ctx, child.getId(), "Identifier"));
                    input.put("inputDataType", DataParts.latest(ctx, child.getId(), "Input Data Type"));
                    input.put("aggregationPeriod", DataParts.latest(ctx, child.getId(), "Aggregation Period"));
                    input.put("target", target(ctx, DataParts.latest(ctx, child.getId(), "Input Data")));
                    inputs.add(input);
                } else if (ctx.classes.isA(child.getJevisClass(), DataParts.CLASS_OUTPUT)) {
                    Map<String, Object> output = new LinkedHashMap<>();
                    output.put("id", child.getId());
                    output.put("target", target(ctx, DataParts.latest(ctx, child.getId(), "Output")));
                    outputs.add(output);
                }
            }
            json.put("inputs", inputs);
            json.put("outputs", outputs);
            calculations.add(json);
        }
        writeJson(ctx, "configuration/calculations.json", ExportPart.CONFIGURATION, calculations);

        writeJson(ctx, "configuration/clean-data.json", ExportPart.CONFIGURATION,
                dump(ctx, ctx.ofClass(DataParts.CLEAN_CLASSES.toArray(new String[0])), Collections.singletonList(DataParts.VALUE)));
        writeJson(ctx, "configuration/data-sources.json", ExportPart.CONFIGURATION,
                dump(ctx, ctx.ofClass(DATA_SOURCE_CLASSES.toArray(new String[0])), Collections.emptyList()));
        writeJson(ctx, "configuration/alarms.json", ExportPart.CONFIGURATION,
                dump(ctx, ctx.ofClass(DataParts.CLASS_ALARM_CONFIGURATION), ALARM_LOG_ATTRIBUTES));

        /* report objects with everything below them (links, attributes, periods), without the generated files */
        List<JsonObject> reportObjects = new ArrayList<>();
        Set<Long> reportIds = new HashSet<>();
        for (JsonObject report : ctx.ofClass(CLASS_REPORT)) reportIds.add(report.getId());
        for (JsonObject object : ctx.objects) {
            Long current = object.getId();
            Set<Long> seen = new HashSet<>();
            while (current != null && seen.add(current)) {
                if (reportIds.contains(current)) {
                    reportObjects.add(object);
                    break;
                }
                current = ctx.source.parent(current);
            }
        }
        writeJson(ctx, "configuration/reports.json", ExportPart.CONFIGURATION,
                dump(ctx, reportObjects, ReportFiles.OUTPUT_ATTRIBUTES));

        if (ctx.manager) writeJson(ctx, "configuration/users-rights.json", ExportPart.CONFIGURATION, usersAndRights(ctx));
    }

    private static List<Map<String, Object>> dump(ExportContext ctx, List<JsonObject> objects, Collection<String> exclude) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (JsonObject object : objects) {
            Map<String, Object> json = entry(ctx, object);
            Long parent = ctx.source.parent(object.getId());
            json.put("parentId", parent);
            json.put("attributes", settings(ctx, object, exclude));
            result.add(json);
        }
        return result;
    }

    static final Map<Integer, String> MEMBERSHIPS;

    static {
        Map<Integer, String> m = new LinkedHashMap<>();
        m.put(JEVisConstants.ObjectRelationship.MEMBER_READ, "READ");
        m.put(JEVisConstants.ObjectRelationship.MEMBER_WRITE, "WRITE");
        m.put(JEVisConstants.ObjectRelationship.MEMBER_EXECUTE, "EXECUTE");
        m.put(JEVisConstants.ObjectRelationship.MEMBER_CREATE, "CREATE");
        m.put(JEVisConstants.ObjectRelationship.MEMBER_DELETE, "DELETE");
        MEMBERSHIPS = Collections.unmodifiableMap(m);
    }

    /** users (without password, API keys) and groups of the scope with memberships and owned objects */
    static Map<String, Object> usersAndRights(ExportContext ctx) {
        List<Map<String, Object>> users = new ArrayList<>();
        for (JsonObject user : ctx.ofClass(DataParts.CLASS_USER)) {
            Map<String, Object> json = entry(ctx, user);
            json.put("account", user.getName());
            for (String a : Arrays.asList("First Name", "Last Name", "E-Mail", "Enabled", "Sys Admin", "Title", "Position", "Phone")) {
                json.put(a, DataParts.latest(ctx, user.getId(), a));
            }
            Map<Long, List<String>> memberships = new TreeMap<>();
            for (JsonRelationship rel : ctx.source.relationships(user.getId())) {
                String right = MEMBERSHIPS.get(rel.getType());
                if (right != null && rel.getFrom() == user.getId()) memberships.computeIfAbsent(rel.getTo(), k -> new ArrayList<>()).add(right);
            }
            List<Map<String, Object>> groups = new ArrayList<>();
            for (Map.Entry<Long, List<String>> e : memberships.entrySet()) {
                Map<String, Object> g = ref(ctx, e.getKey());
                g.put("rights", e.getValue());
                groups.add(g);
            }
            json.put("groups", groups);
            users.add(json);
        }
        List<Map<String, Object>> groups = new ArrayList<>();
        for (JsonObject group : ctx.ofClass(CLASS_GROUP)) {
            Map<String, Object> json = entry(ctx, group);
            Map<Long, List<String>> members = new TreeMap<>();
            Set<Long> owned = new HashSet<>();
            for (JsonRelationship rel : ctx.source.relationships(group.getId())) {
                if (rel.getTo() != group.getId()) continue;
                String right = MEMBERSHIPS.get(rel.getType());
                if (right != null) members.computeIfAbsent(rel.getFrom(), k -> new ArrayList<>()).add(right);
                if (rel.getType() == JEVisConstants.ObjectRelationship.OWNER) owned.add(rel.getFrom());
            }
            List<Map<String, Object>> memberList = new ArrayList<>();
            for (Map.Entry<Long, List<String>> e : members.entrySet()) {
                Map<String, Object> u = ref(ctx, e.getKey());
                u.put("rights", e.getValue());
                memberList.add(u);
            }
            json.put("members", memberList);
            /* owned objects: only the topmost of each owned subtree, plus the count */
            List<Map<String, Object>> top = new ArrayList<>();
            for (Long id : new TreeSet<>(owned)) {
                Long parent = ctx.source.parent(id);
                if (parent == null || !owned.contains(parent)) top.add(ref(ctx, id));
            }
            json.put("owns", top);
            json.put("ownedObjects", owned.size());
            groups.add(json);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("note", "Without password hashes, API keys and sessions. Rights: membership rights of users in groups; "
                + "a group's rights apply to the objects it owns (owns = topmost owned objects).");
        result.put("users", users);
        result.put("groups", groups);
        return result;
    }

    // ---------------------------------------------------------------- reports

    static final class ReportFiles {
        /** generated outputs of a report (templates are configuration) */
        static final List<String> OUTPUT_ATTRIBUTES = Arrays.asList("Last Report", "Last Report PDF", "Last Report DOCX",
                "On Demand Report", "On Demand Report PDF", "On Demand Report DOCX");

        private ReportFiles() {
        }
    }

    static void reports(ExportContext ctx) throws Exception {
        String path = "reports/index.csv";
        long bytes = 0;
        try (ExportTable index = ctx.table(path, ExportPart.REPORTS, REPORT_COLUMNS, "report_id", "bytes")) {
            List<JsonObject> reports = ctx.ofClass(CLASS_REPORT);
            int done = 0;
            for (JsonObject report : reports) {
                ctx.checkCancelled();
                ctx.progress.update(ExportPart.REPORTS, done++, reports.size());
                String reportPath = ctx.paths.path(report.getId());
                for (String attribute : ReportFiles.OUTPUT_ATTRIBUTES) {
                    for (JsonSample sample : ctx.source.samples(report.getId(), attribute, ctx.from(), ctx.until())) {
                        byte[] content = ctx.source.file(report.getId(), attribute, sample);
                        Long millis = ExportContext.millis(sample);
                        if (content == null || millis == null) {
                            ctx.warnings.add("Missing report file " + report.getId() + "/" + attribute + " at " + sample.getTs());
                            continue;
                        }
                        String name = zipName(sample.getValue());
                        String file = "reports/files/" + report.getId() + "/" + zipName(attribute) + "/"
                                + DateTimeFormat.forPattern("yyyyMMdd-HHmmss").withZone(ctx.request.zone).print(millis) + "_" + name;
                        Path target = ctx.file(file, ExportPart.REPORTS);
                        Files.write(target, content);
                        ctx.added(target);
                        index.row(report.getId(), reportPath, attribute, ctx.time(millis), sample.getValue(), file, content.length);
                        bytes += content.length;
                    }
                }
            }
            ctx.count("reports.files", index.rows());
            ctx.count("reports.bytes", bytes);
            ctx.finish(index, path, ExportPart.REPORTS.name(ctx.request.language));
        }
    }

    /** @return a file name without path parts and characters that are invalid on Windows */
    /**
     * @return a safe file name with ASCII characters only, for paths inside the ZIP: unzip tools without UTF-8 support
     * (older Windows tools, Info-ZIP builds) would otherwise garble umlauts; ä → ae, ß → ss, accents dropped
     */
    static String zipName(String name) {
        String n = safeName(name).replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("Ä", "Ae")
                .replace("Ö", "Oe").replace("Ü", "Ue").replace("ß", "ss");
        n = java.text.Normalizer.normalize(n, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        n = n.replaceAll("[^\\x20-\\x7E]", "_");
        return n.trim().isEmpty() ? "file" : n;
    }

    static String safeName(String name) {
        if (name == null) return "file";
        String n = name.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replace("..", "_").replaceAll("[\\p{Cntrl}<>:\"|?*]", "_").trim();
        return n.isEmpty() ? "file" : n;
    }
}
