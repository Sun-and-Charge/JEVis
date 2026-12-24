/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.commons.object.MeterRegisters;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;

import java.util.*;

/**
 * R08 stage 2: UTILMD master data of a data source as suggestions for the meters of its site. The "UTILMD Parser"
 * stores one JSON record per transaction ("Master Data", note "open"); here each open record is matched with a meter
 * (by Messlokation = "Meter Point", else by device number, else chosen by the user) and its differences are listed.
 * Accepting writes each chosen change: meter fields with the record's valid-from date, missing OBIS registers as
 * "Meter Register" objects, and the MSCONS data point "MeLo|OBIS" for a register with a row. Nothing is written
 * without the user's choice.
 */
final class WebMasterData {

    static final String CLASS_PARSER = "UTILMD Parser";
    static final String ATTRIBUTE = "Master Data";
    static final String OPEN = "open";
    static final String ACCEPTED = "accepted";
    static final String DISMISSED = "dismissed";
    static final String CLASS_METER = "Measurement Instrument";
    static final String CLASS_MSCONS_PARSER = "MSCONS Parser";
    static final String CLASS_MSCONS_DIRECTORY = "MSCONS Data Point Directory";
    static final String CLASS_MSCONS_POINT = "MSCONS Data Point";
    static final String METER_POINT = "Meter Point";
    static final String MARKET_LOCATION = "Market Location";
    static final String DEVICE_NUMBER = "Device Number";
    static final String BALANCING = "Balancing Method";
    static final String CONVERSION_FACTOR = "Conversion Factor";
    static final List<String> FIELDS = Arrays.asList(METER_POINT, MARKET_LOCATION, DEVICE_NUMBER, BALANCING, CONVERSION_FACTOR);
    static final String ACTION = "utilmd-master-data";
    static final int LIMIT = 100;
    private static final ObjectMapper JSON = new ObjectMapper();

    private WebMasterData() {
    }

    // ---------------------------------------------------------------- comparison (pure)

    /** a meter as far as the comparison needs it */
    static final class Meter {
        final long id;
        final String name;
        final Map<String, String> fields = new HashMap<>();
        /** OBIS code -> {register id, target row id or null} */
        final Map<String, long[]> registers = new LinkedHashMap<>();
        final Map<String, String> registerTargets = new HashMap<>();

        Meter(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    /** one difference between a record and a meter */
    static final class Change {
        final String id;
        final String kind;
        final String field;
        final String current;
        final String proposed;
        final String obis;
        final String name;

        Change(String id, String kind, String field, String current, String proposed, String obis, String name) {
            this.id = id;
            this.kind = kind;
            this.field = field;
            this.current = current;
            this.proposed = proposed;
            this.obis = obis;
            this.name = name;
        }

        Map<String, Object> json() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("kind", kind);
            json.put("field", field);
            json.put("current", current);
            json.put("proposed", proposed);
            json.put("obis", obis);
            json.put("name", name);
            return json;
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() || v.asText().trim().isEmpty() ? null : v.asText().trim();
    }

    static String normalized(String value) {
        return value == null ? "" : value.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
    }

    /** the Messlokation of the record for this meter: the meter's own one, else the only one of the record */
    static String meteringLocation(JsonNode record, Meter meter) {
        String own = meter != null ? meter.fields.get(METER_POINT) : null;
        List<String> all = new ArrayList<>();
        for (JsonNode n : record.path("meteringLocations")) all.add(n.asText());
        for (String m : all) if (normalized(m).equals(normalized(own))) return m;
        for (JsonNode m : record.path("meters")) {
            String melo = text(m, "meteringLocation");
            if (melo != null) return melo;
        }
        return all.size() == 1 ? all.get(0) : null;
    }

    /** the meter of the record: same Messlokation, else same device number; null if none or several */
    static Meter match(JsonNode record, List<Meter> meters) {
        Set<String> locations = new HashSet<>();
        for (JsonNode n : record.path("meteringLocations")) locations.add(normalized(n.asText()));
        Set<String> numbers = new HashSet<>();
        for (JsonNode m : record.path("meters")) if (text(m, "number") != null) numbers.add(normalized(text(m, "number")));
        List<Meter> byLocation = new ArrayList<>(), byNumber = new ArrayList<>();
        for (Meter meter : meters) {
            String point = normalized(meter.fields.get(METER_POINT));
            if (!point.isEmpty() && locations.contains(point)) byLocation.add(meter);
            String number = normalized(meter.fields.get(DEVICE_NUMBER));
            if (!number.isEmpty() && numbers.contains(number)) byNumber.add(meter);
        }
        if (byLocation.size() == 1) return byLocation.get(0);
        if (byLocation.isEmpty() && byNumber.size() == 1) return byNumber.get(0);
        return null;
    }

    /** register kind from the OBIS code and the register name of the record */
    static MeterRegisters.Kind kind(String obis, String name) {
        if ("HT".equalsIgnoreCase(name)) return MeterRegisters.Kind.HT;
        if ("NT".equalsIgnoreCase(name)) return MeterRegisters.Kind.NT;
        String value = obis == null ? "" : obis.replaceAll("^.*:", "");
        if (value.matches("\\d+\\.8\\.0")) return MeterRegisters.Kind.TOTAL;
        if (value.matches("\\d+\\.8\\.1")) return MeterRegisters.Kind.HT;
        if (value.matches("\\d+\\.8\\.2")) return MeterRegisters.Kind.NT;
        if (value.matches("\\d+\\.29\\.\\d+")) return MeterRegisters.Kind.ENERGY;
        return MeterRegisters.Kind.OTHER;
    }

    /**
     * the differences of a record to a meter, in the order fields, registers, MSCONS mappings
     *
     * @param mapped     "MeLo|OBIS" keys (normalized) of the MSCONS data points of the source
     * @param canMap     the source has an MSCONS parser (mappings are only proposed then)
     */
    static List<Change> changes(JsonNode record, Meter meter, Set<String> mapped, boolean canMap) {
        List<Change> result = new ArrayList<>();
        String melo = meteringLocation(record, meter);
        String number = null;
        for (JsonNode m : record.path("meters")) {
            String loc = text(m, "meteringLocation");
            if (text(m, "number") != null && (loc == null || melo == null || normalized(loc).equals(normalized(melo)))) {
                number = text(m, "number");
                break;
            }
        }
        String factor = null;
        for (JsonNode t : record.path("transformers")) {
            if ("MIW".equals(text(t, "kind")) && text(t, "factor") != null) factor = text(t, "factor");
        }
        Map<String, String> proposed = new LinkedHashMap<>();
        proposed.put(METER_POINT, melo);
        proposed.put(MARKET_LOCATION, text(record, "marketLocation"));
        proposed.put(DEVICE_NUMBER, number);
        proposed.put(BALANCING, text(record, "balancing"));
        proposed.put(CONVERSION_FACTOR, factor);
        for (Map.Entry<String, String> e : proposed.entrySet()) {
            if (e.getValue() == null) continue;
            String current = meter.fields.get(e.getKey());
            boolean same = CONVERSION_FACTOR.equals(e.getKey()) ? sameNumber(current, e.getValue()) : normalized(current).equals(normalized(e.getValue()));
            if (!same) result.add(new Change("field:" + e.getKey(), "FIELD", e.getKey(), current, e.getValue(), null, null));
        }
        Set<String> seen = new HashSet<>();
        List<Change> mappings = new ArrayList<>();
        for (JsonNode r : record.path("registers")) {
            String obis = text(r, "obis");
            if (obis == null || !seen.add(obis)) continue;
            String regMeter = text(r, "meter");
            if (regMeter != null && number != null && !normalized(regMeter).equals(normalized(number))) continue;
            if (!hasRegister(meter, obis)) {
                result.add(new Change("register:" + obis, "REGISTER", null, null, obis, obis, text(r, "name")));
            } else if (canMap && melo != null && registerTarget(meter, obis) != null
                    && !mapped.contains(normalized(melo + "|" + obis))) {
                mappings.add(new Change("mapping:" + obis, "MAPPING", null, null, melo + "|" + obis, obis, registerTarget(meter, obis)));
            }
        }
        result.addAll(mappings);
        return result;
    }

    static boolean sameNumber(String a, String b) {
        try {
            return a != null && Double.parseDouble(a.replace(',', '.')) == Double.parseDouble(b.replace(',', '.'));
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static boolean hasRegister(Meter meter, String obis) {
        for (String code : meter.registers.keySet()) if (normalized(code).equals(normalized(obis))) return true;
        return false;
    }

    static String registerTarget(Meter meter, String obis) {
        for (Map.Entry<String, String> e : meter.registerTargets.entrySet()) {
            if (normalized(e.getKey()).equals(normalized(obis))) return e.getValue();
        }
        return null;
    }

    // ---------------------------------------------------------------- reading from the environment

    private static List<JsonObject> below(WebObjects.Ctx ctx, long id, String jevisClass) {
        List<JsonObject> result = new ArrayList<>();
        Deque<Long> todo = new ArrayDeque<>(Collections.singletonList(id));
        Set<Long> seen = new HashSet<>();
        while (!todo.isEmpty()) {
            long current = todo.pop();
            if (!seen.add(current)) continue;
            for (JsonObject child : WebObjects.readableChildren(ctx.env, current)) {
                if (jevisClass.equals(child.getJevisClass())) result.add(child);
                todo.push(child.getId());
            }
        }
        result.sort(Comparator.comparing(JsonObject::getId));
        return result;
    }

    /** whether the object lies below (or is) the ancestor */
    static boolean below(WebObjects.Env env, long id, long ancestor) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            if (current == ancestor) return true;
            current = env.parent(current);
        }
        return false;
    }

    /** readable meters below the site of the source, with their fields and registers */
    static List<Meter> meters(WebObjects.Ctx ctx, JsonObject source) throws Exception {
        Long site = AreaReadouts.siteOf(ctx.env, source.getId());
        List<JsonObject> objects = new ArrayList<>();
        for (JsonObject object : ctx.env.objects()) {
            if (WebObjects.deleted(object) || object.getJevisClass() == null || !ctx.isA(object.getJevisClass(), CLASS_METER)) continue;
            if (site != null && !below(ctx.env, object.getId(), site)) continue;
            if (WebObjects.readable(ctx.env, object.getId()) == null) continue;
            objects.add(object);
        }
        List<Long> ids = new ArrayList<>();
        for (JsonObject o : objects) ids.add(o.getId());
        Map<String, Map<Long, String>> values = new HashMap<>();
        for (String f : FIELDS) values.put(f, ids.isEmpty() ? new HashMap<>() : ctx.env.latestValues(ids, f));
        List<Meter> meters = new ArrayList<>();
        for (JsonObject o : objects) {
            Meter m = new Meter(o.getId(), WebObjects.localName(o, ctx.lang));
            for (String f : FIELDS) {
                String v = values.get(f).get(o.getId());
                if (v != null && !v.trim().isEmpty()) m.fields.put(f, v.trim());
            }
            for (JsonObject child : WebObjects.readableChildren(ctx.env, o.getId())) {
                if (!WebMeterRegisters.CLASS_METER_REGISTER.equals(child.getJevisClass())) continue;
                Map<Long, String> code = ctx.env.latestValues(Collections.singletonList(child.getId()), WebMeterRegisters.ATTRIBUTE_CODE);
                Map<Long, String> target = ctx.env.latestValues(Collections.singletonList(child.getId()), WebMeterRegisters.ATTRIBUTE_TARGET);
                String c = code.get(child.getId());
                if (c == null || c.trim().isEmpty()) continue;
                m.registers.put(c.trim(), new long[]{child.getId()});
                Long row = WebMeterRegisters.rowId(target.get(child.getId()));
                if (row != null) m.registerTargets.put(c.trim(), String.valueOf(row));
            }
            meters.add(m);
        }
        meters.sort(Comparator.comparing((Meter m) -> m.name, String.CASE_INSENSITIVE_ORDER).thenComparing(m -> m.id));
        return meters;
    }

    /** "MeLo|OBIS" of the MSCONS data points below the source (normalized) */
    static Set<String> mapped(WebObjects.Ctx ctx, JsonObject source) throws Exception {
        Set<String> result = new HashSet<>();
        List<JsonObject> points = below(ctx, source.getId(), CLASS_MSCONS_POINT);
        List<Long> ids = new ArrayList<>();
        for (JsonObject p : points) ids.add(p.getId());
        if (ids.isEmpty()) return result;
        for (String v : ctx.env.latestValues(ids, "Messlukation").values()) if (v != null) result.add(normalized(v));
        return result;
    }

    static String status(String note) {
        if (note == null || note.trim().isEmpty() || note.startsWith(OPEN)) return OPEN;
        if (note.startsWith(ACCEPTED)) return ACCEPTED;
        if (note.startsWith(DISMISSED)) return DISMISSED;
        return OPEN;
    }

    // ---------------------------------------------------------------- GET datasources/{id}/masterdata

    static Map<String, Object> list(WebObjects.Ctx ctx, long sourceId) throws Exception {
        JsonObject source = WebDataSources.requireSource(ctx, sourceId);
        List<JsonObject> parsers = below(ctx, source.getId(), CLASS_PARSER);
        List<Meter> meters = parsers.isEmpty() ? new ArrayList<>() : meters(ctx, source);
        Set<String> mapped = parsers.isEmpty() ? new HashSet<>() : mapped(ctx, source);
        boolean canMap = !below(ctx, source.getId(), CLASS_MSCONS_PARSER).isEmpty();
        List<Map<String, Object>> records = new ArrayList<>();
        for (JsonObject parser : parsers) {
            List<JsonSample> samples = ctx.env.latestSamples(parser.getId(), ATTRIBUTE, LIMIT);
            if (samples == null) continue;
            for (JsonSample sample : samples) {
                JsonNode record;
                try {
                    record = JSON.readTree(sample.getValue());
                } catch (Exception e) {
                    continue;
                }
                Map<String, Object> json = new LinkedHashMap<>();
                json.put("parser", parser.getId());
                json.put("ts", sample.getTs());
                String status = status(sample.getNote());
                json.put("status", status);
                json.put("note", sample.getNote());
                for (String f : new String[]{"created", "validFrom", "document", "checkId", "transaction", "reason",
                        "marketLocation", "balancing", "deliveryDirection", "sender"}) {
                    json.put(f, text(record, f));
                }
                List<String> locations = new ArrayList<>();
                for (JsonNode n : record.path("meteringLocations")) locations.add(n.asText());
                json.put("meteringLocations", locations);
                List<Map<String, Object>> recordMeters = new ArrayList<>();
                for (JsonNode m : record.path("meters")) {
                    Map<String, Object> mj = new LinkedHashMap<>();
                    mj.put("number", text(m, "number"));
                    mj.put("type", text(m, "type"));
                    recordMeters.add(mj);
                }
                json.put("meters", recordMeters);
                List<String> obis = new ArrayList<>();
                for (JsonNode r : record.path("registers")) if (text(r, "obis") != null) obis.add(text(r, "obis"));
                json.put("registers", obis);
                List<String> skipped = new ArrayList<>();
                for (JsonNode n : record.path("skipped")) skipped.add(n.asText());
                json.put("skipped", skipped);
                Meter meter = match(record, meters);
                json.put("meter", meter == null ? null : meterRef(meter));
                if (meter != null && OPEN.equals(status)) {
                    List<Map<String, Object>> changes = new ArrayList<>();
                    for (Change c : changes(record, meter, mapped, canMap)) changes.add(c.json());
                    json.put("changes", changes);
                } else {
                    json.put("changes", new ArrayList<>());
                }
                if (meter == null && OPEN.equals(status)) {
                    List<Map<String, Object>> candidates = new ArrayList<>();
                    for (Meter m : meters) candidates.add(meterRef(m));
                    json.put("candidates", candidates);
                }
                records.add(json);
            }
        }
        records.sort(Comparator.comparing((Map<String, Object> r) -> !OPEN.equals(r.get("status")))
                .thenComparing(r -> String.valueOf(r.get("ts")), Comparator.reverseOrder()));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("parsers", parsers.size());
        result.put("canMap", canMap);
        result.put("records", records);
        return result;
    }

    private static Map<String, Object> meterRef(Meter m) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", m.id);
        json.put("name", m.name);
        return json;
    }

    // ---------------------------------------------------------------- POST accept / dismiss

    private static JsonSample recordSample(WebObjects.Ctx ctx, JsonObject source, long parserId, String ts) throws Exception {
        boolean found = false;
        for (JsonObject p : below(ctx, source.getId(), CLASS_PARSER)) found |= p.getId() == parserId;
        if (!found) throw WebObjects.invalid("The UTILMD parser does not belong to this data source");
        DateTime time = new DateTime(ts);
        List<JsonSample> samples = ctx.env.samples(parserId, ATTRIBUTE, time, time, 1);
        if (samples == null || samples.isEmpty()) throw WebAdmin.stop(404, "NOT_FOUND", "The master data record does not exist");
        return samples.get(0);
    }

    private static void mark(WebObjects.Ctx ctx, long parserId, JsonSample sample, String note) throws Exception {
        ctx.env.writeSamples(parserId, ATTRIBUTE, org.jevis.api.JEVisConstants.PrimitiveType.STRING,
                new ArrayList<>(Collections.singletonList(WebEdit.sample(new DateTime(sample.getTs()), sample.getValue(), note))));
        ctx.env.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(parserId, ATTRIBUTE, 1, ACTION + " " + note));
    }

    static WebEdit.Reply dismiss(WebObjects.Ctx ctx, long sourceId, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonObject source = WebDataSources.requireSource(ctx, sourceId);
        JsonNode json = JSON.readTree(body == null ? "{}" : body);
        long parserId = json.path("parser").asLong();
        JsonObject parser = WebObjects.readable(ctx.env, parserId);
        if (parser == null || !ctx.env.canWrite(parser)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No write right on the UTILMD parser");
        JsonSample sample = recordSample(ctx, source, parserId, json.path("ts").asText());
        mark(ctx, parserId, sample, DISMISSED + " " + DateTime.now(ctx.zone).toString("yyyy-MM-dd HH:mm"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", DISMISSED);
        return WebEdit.Reply.ok(result);
    }

    /**
     * {@code {parser, ts, meter?, changes: [ids]}}: applies the chosen changes of the record to the meter (all or
     * nothing for the rights check; writes in the order fields, registers, mappings) and marks the record accepted
     * when no difference is left.
     */
    static WebEdit.Reply accept(WebObjects.Ctx ctx, long sourceId, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonObject source = WebDataSources.requireSource(ctx, sourceId);
        JsonNode json = JSON.readTree(body == null ? "{}" : body);
        long parserId = json.path("parser").asLong();
        JsonObject parser = WebObjects.readable(ctx.env, parserId);
        if (parser == null || !ctx.env.canWrite(parser)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No write right on the UTILMD parser");
        JsonSample sample = recordSample(ctx, source, parserId, json.path("ts").asText());
        JsonNode record = JSON.readTree(sample.getValue());
        List<Meter> meters = meters(ctx, source);
        Meter meter = null;
        if (json.hasNonNull("meter")) {
            for (Meter m : meters) if (m.id == json.path("meter").asLong()) meter = m;
            if (meter == null) throw WebObjects.invalid("The meter is not a readable meter of this site");
        } else {
            meter = match(record, meters);
            if (meter == null) throw WebObjects.invalid("No meter matches this record; choose one");
        }
        JsonObject meterObject = WebObjects.readable(ctx.env, meter.id);
        Set<String> chosen = new HashSet<>();
        for (JsonNode n : json.path("changes")) chosen.add(n.asText());
        boolean canMap = !below(ctx, source.getId(), CLASS_MSCONS_PARSER).isEmpty();
        List<Change> all = changes(record, meter, mapped(ctx, source), canMap);
        List<Change> apply = new ArrayList<>();
        for (Change c : all) if (chosen.contains(c.id)) apply.add(c);
        if (apply.isEmpty()) throw WebObjects.invalid("None of the chosen changes is open");

        /* rights first, nothing written when one is missing */
        JsonObject msconsDirectory = null, msconsParser = null;
        for (Change c : apply) {
            if ("FIELD".equals(c.kind) && !ctx.env.canWrite(meterObject)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No write right on the meter");
            if ("REGISTER".equals(c.kind) && !ctx.env.canCreate(meterObject, WebMeterRegisters.CLASS_METER_REGISTER)) {
                throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No right to create registers below the meter");
            }
            if ("REGISTER".equals(c.kind) && !WebObjects.classAllowedUnder(ctx, WebMeterRegisters.CLASS_METER_REGISTER, meterObject.getJevisClass())) {
                throw WebAdmin.stop(400, WebObjects.CODE_CLASS_NOT_ALLOWED, "Registers are not allowed below this meter");
            }
            if ("MAPPING".equals(c.kind) && msconsParser == null) {
                msconsParser = below(ctx, source.getId(), CLASS_MSCONS_PARSER).get(0);
                for (JsonObject child : WebObjects.readableChildren(ctx.env, msconsParser.getId())) {
                    if (CLASS_MSCONS_DIRECTORY.equals(child.getJevisClass())) msconsDirectory = child;
                }
                JsonObject parent = msconsDirectory != null ? msconsDirectory : msconsParser;
                String cls = msconsDirectory != null ? CLASS_MSCONS_POINT : CLASS_MSCONS_DIRECTORY;
                if (!ctx.env.canCreate(parent, cls)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No right to create MSCONS data points");
            }
        }
        DateTime validFrom = text(record, "validFrom") != null ? new DateTime(text(record, "validFrom")).withZone(ctx.zone) : DateTime.now(ctx.zone);
        List<Map<String, Object>> applied = new ArrayList<>();
        for (Change c : apply) {
            if ("FIELD".equals(c.kind)) {
                WebDataSettings.write(ctx, meterObject, c.field, validFrom, c.proposed, ACTION);
            } else if ("REGISTER".equals(c.kind)) {
                String name = c.name != null ? c.name + " (" + c.obis + ")" : c.obis;
                JsonObject register = ctx.env.create(meter.id, WebMeterRegisters.CLASS_METER_REGISTER, name, new HashMap<>());
                WebDataSettings.write(ctx, register, WebMeterRegisters.ATTRIBUTE_CODE, validFrom, c.obis, ACTION);
                WebDataSettings.write(ctx, register, WebMeterRegisters.ATTRIBUTE_KIND, validFrom, kind(c.obis, c.name).name(), ACTION);
            } else if ("MAPPING".equals(c.kind)) {
                if (msconsDirectory == null) {
                    msconsDirectory = ctx.env.create(msconsParser.getId(), CLASS_MSCONS_DIRECTORY, "Datenpunkte", new HashMap<>());
                }
                JsonObject point = ctx.env.create(msconsDirectory.getId(), CLASS_MSCONS_POINT, meter.name + " " + c.obis, new HashMap<>());
                WebDataSettings.write(ctx, point, "Messlukation", validFrom, c.proposed, ACTION);
                WebDataSettings.write(ctx, point, "Target", validFrom, c.name + ":Value", ACTION);
                WebDataSettings.write(ctx, point, "Date Time", validFrom, "START", ACTION);
            }
            applied.add(c.json());
        }
        /* accepted when nothing is left (a register created now may still need its row and mapping later) */
        List<Meter> after = meters(ctx, source);
        Meter again = null;
        for (Meter m : after) if (m.id == meter.id) again = m;
        boolean left = again != null && !changes(record, again, mapped(ctx, source), canMap).isEmpty();
        if (!left) mark(ctx, parserId, sample, ACCEPTED + " " + DateTime.now(ctx.zone).toString("yyyy-MM-dd HH:mm") + " · meter " + meter.id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("applied", applied);
        result.put("status", left ? OPEN : ACCEPTED);
        return WebEdit.Reply.ok(result);
    }
}
