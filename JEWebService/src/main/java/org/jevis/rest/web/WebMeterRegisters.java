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
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.classes.JC;
import org.jevis.commons.object.MeterRegisters;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.json.JsonType;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.util.*;

/**
 * Meters with several registers (R05, see docs/METER-REGISTERS.md): the "Meter Register" objects below a meter in
 * the order of all answers, the main register (the row of the meter's "Online ID"), the registers of the meter list
 * ({@code meterRegisters}, {@code exchangeRegisters}, {@code canEditRegisters}), creating, changing and deleting
 * registers and the proposals from the channels of a data source. The rules themselves (kinds, read registers,
 * counting, channel keys) are {@link MeterRegisters} of JECommons.
 */
final class WebMeterRegisters {

    static final String CLASS_METER_REGISTER = JC.MeterRegister.name;
    static final String ATTRIBUTE_CODE = JC.MeterRegister.a_Code;
    static final String ATTRIBUTE_TARGET = JC.MeterRegister.a_Target;
    static final String ATTRIBUTE_KIND = JC.MeterRegister.a_Kind;
    static final String ATTRIBUTE_COUNTS = JC.MeterRegister.a_CountsToConsumption;
    static final String ATTRIBUTE_DECIMALS = JC.MeterRegister.a_DecimalPlaces;
    static final String ATTRIBUTE_REMARKS = JC.MeterRegister.a_Remarks;
    static final List<String> ATTRIBUTES = Collections.unmodifiableList(Arrays.asList(ATTRIBUTE_CODE, ATTRIBUTE_TARGET,
            ATTRIBUTE_KIND, ATTRIBUTE_COUNTS, ATTRIBUTE_DECIMALS, ATTRIBUTE_REMARKS));
    static final int MAX_NAME_LENGTH = 128;
    static final int MAX_CODE_LENGTH = 200;
    static final int MAX_DECIMALS = 10;
    static final String ACTION_CREATE = "meter-register-create";
    static final String ACTION_SAVE = "meter-register-save";
    static final String ACTION_DELETE = "meter-register-delete";
    static final String VERSION_NONE = ResourceWebEditRegisters.VERSION_NONE;

    private WebMeterRegisters() {
    }

    // ---------------------------------------------------------------- the registers of a meter

    /**
     * One register of a meter: a "Meter Register" object, or the main register of a meter whose main row has no
     * "Meter Register" object ({@link #object} null).
     */
    static final class Register {
        final JsonObject object;
        final String name;
        final String code;
        final MeterRegisters.Kind kind;
        final boolean main;
        final Integer decimals;
        final String remarks;
        /**
         * id of the target row, null without (valid) target
         */
        final Long rowId;
        /**
         * newest sample time of the register's attributes (ISO), {@value #VERSION_NONE} without samples, null for a
         * main register without object
         */
        final String version;
        /**
         * another register of the meter with a lower id has the same row: ignored everywhere but in the editor
         */
        final boolean duplicate;
        /**
         * the target row if it exists outside the recycle bin (readable or not: check with the lookup), else null
         */
        JsonObject row;
        boolean read;
        boolean countsToConsumption;
        /**
         * the stored "Counts to Consumption", null if none
         */
        Boolean storedCounts;

        Register(JsonObject object, String name, String code, MeterRegisters.Kind kind, boolean main, Integer decimals,
                 String remarks, Long rowId, String version, boolean duplicate) {
            this.object = object;
            this.name = name;
            this.code = code;
            this.kind = kind;
            this.main = main;
            this.decimals = decimals;
            this.remarks = remarks;
            this.rowId = rowId;
            this.version = version;
            this.duplicate = duplicate;
        }

        Long id() {
            return object != null ? object.getId() : null;
        }

        /**
         * @return {@code {id, name, code, kind}}
         */
        Map<String, Object> header() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id());
            json.put("name", name);
            json.put("code", code);
            json.put("kind", kind.name());
            return json;
        }
    }

    /**
     * @return the id of the row of an "Online ID" or "Target" value, null if there is none
     */
    static Long rowId(String target) {
        Long[] id = new Long[1];
        return ResourceWebRegisters.parseTarget(target, id, new String[1]) ? id[0] : null;
    }

    /**
     * @return the "Meter Register" objects below the meter outside the recycle bin, by id
     * @param internal all objects (server-internal, e.g. the done state of a round), else the readable ones
     */
    static List<JsonObject> registerObjects(ResourceWebModules.Lookup lookup, JsonObject meter, boolean internal) {
        List<JsonObject> objects = new ArrayList<>();
        for (JsonObject child : internal ? lookup.children(meter.getId()) : lookup.readableChildren(meter.getId())) {
            if (CLASS_METER_REGISTER.equals(child.getJevisClass()) && !ResourceWebIso.isDeleted(child)) objects.add(child);
        }
        objects.sort(Comparator.comparingLong(JsonObject::getId));
        return objects;
    }

    /**
     * The registers of a meter in the order of all answers (main register first, then by kind, then name),
     * duplicates included (flagged). Empty for a meter without "Meter Register" objects (it behaves as before R05).
     *
     * @param mainRowId the row of the meter's "Online ID", null if none
     * @param internal  all register objects (server-internal), else only the readable ones
     */
    static List<Register> registers(WebEdit.Store store, JsonObject meter, Long mainRowId, boolean internal)
            throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        List<JsonObject> objects = registerObjects(lookup, meter, internal);
        if (objects.isEmpty()) return new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (JsonObject object : objects) ids.add(object.getId());
        Map<Long, Map<String, JsonSample>> latest = store.latest(ids, ATTRIBUTES);

        List<Register> registers = new ArrayList<>();
        Set<Long> rows = new HashSet<>();
        boolean hasMain = false;
        for (JsonObject object : objects) {
            Map<String, JsonSample> samples = latest.getOrDefault(object.getId(), Collections.emptyMap());
            Long rowId = rowId(value(samples, ATTRIBUTE_TARGET));
            boolean duplicate = rowId != null && !rows.add(rowId);
            boolean main = !duplicate && rowId != null && rowId.equals(mainRowId);
            hasMain |= main;
            Register register = new Register(object, object.getName(), blankToNull(value(samples, ATTRIBUTE_CODE)),
                    MeterRegisters.Kind.parse(value(samples, ATTRIBUTE_KIND)), main,
                    decimals(value(samples, ATTRIBUTE_DECIMALS)), blankToNull(value(samples, ATTRIBUTE_REMARKS)), rowId,
                    version(samples), duplicate);
            String counts = blankToNull(value(samples, ATTRIBUTE_COUNTS));
            register.storedCounts = counts != null ? ("true".equalsIgnoreCase(counts) || "1".equals(counts)) : null;
            registers.add(register);
        }
        if (!hasMain && mainRowId != null) {
            JsonObject row = internal ? lookup.object(mainRowId) : lookup.readable(mainRowId);
            registers.add(new Register(null, row != null ? row.getName() : meter.getName(), null,
                    MeterRegisters.Kind.OTHER, true, null, null, mainRowId, null, false));
        }

        List<MeterRegisters.Kind> kinds = new ArrayList<>();
        for (Register register : registers) {
            if (!register.duplicate) kinds.add(register.kind);
        }
        for (Register register : registers) {
            JsonObject row = register.rowId != null ? lookup.object(register.rowId) : null;
            register.row = row != null && !ResourceWebIso.isDeleted(row) ? row : null;
            if (register.main) {
                register.read = true;
            } else {
                boolean counter = register.kind == MeterRegisters.Kind.OTHER && register.row != null
                        && counter(store, register.row, internal);
                register.read = MeterRegisters.isRead(register.kind, counter);
            }
            if (register.storedCounts != null) {
                register.countsToConsumption = register.storedCounts;
            } else if (register.object == null) {
                /* the main register without object counts like a total register: unless HT/NT registers exist */
                register.countsToConsumption = MeterRegisters.defaultCounts(MeterRegisters.Kind.TOTAL, kinds);
            } else {
                register.countsToConsumption = MeterRegisters.defaultCounts(register.kind, kinds);
            }
        }
        registers.sort(ORDER);
        return registers;
    }

    static final Comparator<Register> ORDER = Comparator.comparing((Register r) -> !r.main)
            .thenComparing(r -> r.kind.ordinal())
            .thenComparing(r -> r.name, NaturalOrder.NAMES)
            .thenComparing(r -> r.id() != null ? r.id() : Long.MIN_VALUE);

    /**
     * @return the registers without duplicates
     */
    static List<Register> active(List<Register> registers) {
        List<Register> result = new ArrayList<>();
        for (Register register : registers) {
            if (!register.duplicate) result.add(register);
        }
        return result;
    }

    /**
     * @return the (non-duplicate) register with the row, null if none
     */
    static Register byRow(List<Register> registers, long rowId) {
        for (Register register : registers) {
            if (!register.duplicate && register.rowId != null && register.rowId == rowId) return register;
        }
        return null;
    }

    /**
     * @return whether the row is a counter: "Conversion to Differential" of its first "Clean Data" child (of a "Base
     * Data" row: of the row itself), as {@link ResourceWebEditValues#info}
     */
    static boolean counter(WebEdit.Store store, JsonObject row, boolean internal) throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        Set<String> cleanClasses = store.classes().withHeirs(ResourceWebNotes.CLASS_CLEAN_DATA);
        JsonObject clean = null;
        for (JsonObject child : internal ? lookup.children(row.getId()) : lookup.readableChildren(row.getId())) {
            if (!cleanClasses.contains(child.getJevisClass()) || ResourceWebIso.isDeleted(child)) continue;
            if (clean == null || child.getId() < clean.getId()) clean = child;
        }
        JsonObject differential = clean != null ? clean
                : ResourceWebEditValues.CLASS_BASE_DATA.equals(row.getJevisClass()) ? row : null;
        return differential != null
                && ResourceWebAlarms.isTrue(store.latest(differential.getId(), ResourceWebEditValues.ATTRIBUTE_DIFFERENTIAL));
    }

    /**
     * @return the most urgent due state: OVERDUE, DUE, OK, NONE
     */
    static String urgent(Collection<String> dues) {
        List<String> order = Arrays.asList(ReadingExpectation.Due.OVERDUE.name(), ReadingExpectation.Due.DUE.name(),
                ReadingExpectation.Due.OK.name());
        for (String due : order) {
            if (dues.contains(due)) return due;
        }
        return ReadingExpectation.Due.NONE.name();
    }

    private static String value(Map<String, JsonSample> samples, String name) {
        JsonSample sample = sample(samples, name);
        return sample != null ? sample.getValue() : null;
    }

    /**
     * attribute names compare case-insensitively in the database
     */
    private static JsonSample sample(Map<String, JsonSample> samples, String name) {
        JsonSample sample = samples.get(name);
        if (sample != null) return sample;
        for (Map.Entry<String, JsonSample> entry : samples.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey())) return entry.getValue();
        }
        return null;
    }

    private static String version(Map<String, JsonSample> samples) {
        long max = Long.MIN_VALUE;
        for (String name : ATTRIBUTES) {
            JsonSample sample = sample(samples, name);
            Long millis = sample != null ? ResourceWebNotes.millis(sample.getTs()) : null;
            if (millis != null) max = Math.max(max, millis);
        }
        return max != Long.MIN_VALUE ? WebEdit.iso(max, DateTimeZone.getDefault()) : VERSION_NONE;
    }

    private static Integer decimals(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        try {
            long decimals = Math.round(Double.parseDouble(value.trim().replace(',', '.')));
            return decimals >= 0 ? (int) Math.min(decimals, MAX_DECIMALS) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    // ---------------------------------------------------------------- meter list (GET /registers/meters)

    /**
     * @return whether the user may add, change and delete the registers of the meter: create right for "Meter
     * Register" below the meter (and the class may be created there) and write right on the meter
     */
    static boolean canEdit(WebEdit.Store store, JsonObject meter) {
        if (meter == null) return false;
        ResourceWebRegisters.Classes classes = store.classes();
        WebEdit.Rights rights = store.rights();
        return classes.exists(CLASS_METER_REGISTER) && classes.isAllowedUnder(CLASS_METER_REGISTER, meter.getJevisClass())
                && rights.canCreate(meter, CLASS_METER_REGISTER) && rights.canWrite(meter);
    }

    /**
     * A register in the format of {@code meterRegisters} of the meter list.
     */
    static Map<String, Object> registerJson(WebEdit.Store store, ResourceWebRegisters.Data data, JsonObject meter,
                                            Register register) throws Exception {
        Map<String, Object> json = register.header();
        json.put("main", register.main);
        json.put("read", register.read);
        json.put("countsToConsumption", register.countsToConsumption);
        json.put("decimals", register.decimals);
        json.put("remarks", register.remarks);
        json.put("version", register.version);
        JsonObject row = register.rowId != null ? WebEdit.readable(store, register.rowId) : null;
        Map<String, Object> rowJson = null;
        Map<String, Object> last = null;
        if (row != null) {
            rowJson = new LinkedHashMap<>();
            rowJson.put("id", row.getId());
            rowJson.put("name", row.getName());
            rowJson.put("unit", store.unit(row.getId(), ResourceWebReadings.ATTRIBUTE_VALUE));
            last = lastJson(store, data, meter, row.getId());
        }
        json.put("row", rowJson);
        json.put("last", last);
        json.put("duplicate", register.duplicate);
        return json;
    }

    private static Map<String, Object> lastJson(WebEdit.Store store, ResourceWebRegisters.Data data, JsonObject meter,
                                                long rowId) throws Exception {
        JsonSample sample = store.latest(rowId, ResourceWebReadings.ATTRIBUTE_VALUE);
        if (sample == null) return null;
        Map<String, Object> last = new LinkedHashMap<>();
        last.put("value", ResourceWebRegisters.number(sample.getValue()));
        last.put("timestamp", ResourceWebRegisters.isoTimestamp(sample.getTs(), data.zone(meter)));
        return last;
    }

    /**
     * @return the additional read registers (not the main one) with a readable "Data"/"Base Data" row: what a meter
     * exchange needs readings for
     */
    static List<Register> exchangeRegisters(WebEdit.Store store, List<Register> registers) throws Exception {
        List<Register> result = new ArrayList<>();
        for (Register register : active(registers)) {
            if (register.main || !register.read || register.row == null) continue;
            if (!WebEdit.MANUAL_ROW_CLASSES.contains(register.row.getJevisClass())) continue;
            if (WebEdit.readable(store, register.row.getId()) == null) continue;
            result.add(register);
        }
        return result;
    }

    /**
     * Adds to each meter row of {@code GET /registers/meters} {@code canEditRegisters}, {@code loadProfile} (R15: an
     * electricity meter with a readable main row of at most one hour, see {@link ResourceWebLoadFigures}) and, for a meter with
     * registers, {@code meterRegisters} and {@code exchangeRegisters}.
     */
    @SuppressWarnings("unchecked")
    static void addMeterInfo(WebEdit.Store store, ResourceWebRegisters.Data data, List<Map<String, Object>> groups)
            throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        for (Map<String, Object> group : groups) {
            for (Map<String, Object> row : (List<Map<String, Object>>) group.get("rows")) {
                Object id = row.get("id");
                JsonObject meter = id instanceof Long ? lookup.readable((Long) id) : null;
                row.put("canEditRegisters", canEdit(store, meter));
                row.put("loadProfile", ResourceWebLoadFigures.isLoadProfile(store, meter));
                if (meter == null || registerObjects(lookup, meter, false).isEmpty()) continue;
                Map<String, JsonAttribute> attributes = data.attributes(meter.getId());
                Long mainRowId = rowId(ResourceWebRegisters.text(attributes, ResourceWebRegisters.ATTRIBUTE_ONLINE_ID));
                List<Register> registers = registers(store, meter, mainRowId, false);
                List<Map<String, Object>> list = new ArrayList<>();
                for (Register register : registers) list.add(registerJson(store, data, meter, register));
                row.put("meterRegisters", list);
                List<Map<String, Object>> exchange = new ArrayList<>();
                for (Register register : exchangeRegisters(store, registers)) {
                    Map<String, Object> json = new LinkedHashMap<>();
                    json.put("row", register.row.getId());
                    json.put("id", register.id());
                    json.put("name", register.name);
                    json.put("code", register.code);
                    json.put("kind", register.kind.name());
                    json.put("unit", store.unit(register.row.getId(), ResourceWebReadings.ATTRIBUTE_VALUE));
                    json.put("last", lastJson(store, data, meter, register.row.getId()));
                    exchange.add(json);
                }
                row.put("exchangeRegisters", exchange);
            }
        }
    }

    // ---------------------------------------------------------------- create, change, delete

    /**
     * The fields of a register in a request.
     */
    static final class Input {
        String name;
        String code;
        MeterRegisters.Kind kind = MeterRegisters.Kind.OTHER;
        Long rowId;
        Boolean counts;
        Integer decimals;
        String remarks;
    }

    static Input input(WebEdit.Store store, JsonNode json, List<String> messages) throws Exception {
        Input input = new Input();
        input.name = text(json, "name", MAX_NAME_LENGTH, true, messages);
        input.code = text(json, "code", MAX_CODE_LENGTH, false, messages);
        JsonNode kind = json.get("kind");
        if (kind != null && !kind.isNull()) {
            String text = kind.isTextual() ? kind.asText().trim().toUpperCase(Locale.ROOT) : null;
            boolean known = false;
            for (MeterRegisters.Kind k : MeterRegisters.Kind.values()) known |= k.name().equals(text);
            if (text == null || (!text.isEmpty() && !known)) {
                messages.add("kind must be one of " + Arrays.toString(MeterRegisters.Kind.values()));
            } else if (!text.isEmpty()) {
                input.kind = MeterRegisters.Kind.valueOf(text);
            }
        }
        JsonNode row = json.get("rowId");
        if (row != null && !row.isNull()) {
            JsonObject object = row.isIntegralNumber() && row.canConvertToLong() ? WebEdit.readable(store, row.asLong()) : null;
            if (object == null || !ResourceWebEditAnalysis.ROW_CLASSES.contains(object.getJevisClass())) {
                messages.add("rowId: the row must be a readable data row");
            } else {
                input.rowId = object.getId();
            }
        }
        JsonNode counts = json.get("countsToConsumption");
        if (counts != null && !counts.isNull()) {
            if (!counts.isBoolean()) {
                messages.add("Invalid countsToConsumption");
            } else {
                input.counts = counts.asBoolean();
            }
        }
        JsonNode decimals = json.get("decimals");
        if (decimals != null && !decimals.isNull()) {
            if (!decimals.isIntegralNumber() || decimals.asLong() < 0 || decimals.asLong() > MAX_DECIMALS) {
                messages.add("decimals must be a number from 0 to " + MAX_DECIMALS);
            } else {
                input.decimals = decimals.asInt();
            }
        }
        JsonNode remarks = json.get("remarks");
        if (remarks != null && !remarks.isNull()) {
            if (!remarks.isTextual()) {
                messages.add("Invalid remarks");
            } else if (remarks.asText().length() > ResourceWebEditRegisters.MAX_TEXT_LENGTH) {
                messages.add("remarks longer than " + ResourceWebEditRegisters.MAX_TEXT_LENGTH + " characters");
            } else {
                input.remarks = blankToNull(remarks.asText());
            }
        }
        return input;
    }

    private static String text(JsonNode json, String field, int max, boolean required, List<String> messages) {
        JsonNode node = json.get(field);
        if (node == null || node.isNull()) {
            if (required) messages.add("Missing " + field);
            return null;
        }
        if (!node.isTextual()) {
            messages.add("Invalid " + field);
            return null;
        }
        String text = node.asText().trim();
        if (text.isEmpty()) {
            if (required) messages.add("Missing " + field);
            return null;
        }
        if (text.length() > max) {
            messages.add(field + " longer than " + max + " characters");
            return null;
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.isISOControl(text.charAt(i))) {
                messages.add("Invalid characters in " + field);
                return null;
            }
        }
        return text;
    }

    /**
     * @return the values to store by attribute (empty text = cleared, as the Control Center writes for an emptied
     * field)
     */
    private static Map<String, String> stored(Input input, boolean counts) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(ATTRIBUTE_CODE, input.code != null ? input.code : "");
        values.put(ATTRIBUTE_TARGET, input.rowId != null ? input.rowId + ":" + ResourceWebReadings.ATTRIBUTE_VALUE : "");
        values.put(ATTRIBUTE_KIND, input.kind.name());
        values.put(ATTRIBUTE_COUNTS, String.valueOf(counts));
        values.put(ATTRIBUTE_DECIMALS, input.decimals != null ? String.valueOf(input.decimals) : "");
        values.put(ATTRIBUTE_REMARKS, input.remarks != null ? input.remarks : "");
        return values;
    }

    private static int primitiveType(WebEdit.Store store, String attribute) {
        JsonType type = store.classes().type(CLASS_METER_REGISTER, attribute);
        if (type != null) return type.getPrimitiveType();
        if (ATTRIBUTE_COUNTS.equals(attribute)) return JEVisConstants.PrimitiveType.BOOLEAN;
        if (ATTRIBUTE_DECIMALS.equals(attribute)) return JEVisConstants.PrimitiveType.LONG;
        return JEVisConstants.PrimitiveType.STRING;
    }

    /**
     * @return the main row of the meter (its "Online ID"), null if none
     */
    static Long mainRowId(WebEdit.Store store, JsonObject meter) throws Exception {
        JsonSample online = store.latest(meter.getId(), ResourceWebRegisters.ATTRIBUTE_ONLINE_ID);
        return rowId(online != null ? online.getValue() : null);
    }

    /**
     * Adds a message if the row already is the row of another register of the meter (the main register without own
     * object may get one).
     */
    private static void checkRow(List<Register> registers, Input input, Long self, List<String> messages) {
        if (input.rowId == null) return;
        Register other = byRow(registers, input.rowId);
        if (other != null && other.object != null && !Objects.equals(other.id(), self)) {
            messages.add("rowId: the row already is the row of the register " + other.name);
        }
    }

    private static Map<String, Object> current(WebEdit.Store store, JsonObject meter, long registerId) throws Exception {
        for (Register register : registers(store, meter, mainRowId(store, meter), false)) {
            if (Objects.equals(register.id(), registerId)) {
                return registerJson(store, store.registerData(), meter, register);
            }
        }
        throw new IllegalStateException("Register " + registerId + " not found below " + meter.getId());
    }

    /**
     * {@code POST /registers/meters/{id}/meter-registers}
     */
    static WebEdit.Reply create(WebEdit.Store store, long meterId, String body, DateTime now) throws Exception {
        JsonNode json = WebEdit.body(body);
        JsonObject meter = ResourceWebReadings.meter(store, meterId);
        if (meter == null) return WebEdit.Reply.notFound("Meter not found");
        List<String> messages = new ArrayList<>();
        Input input = input(store, json, messages);
        List<Register> registers = active(registers(store, meter, mainRowId(store, meter), false));
        checkRow(registers, input, null, messages);
        if (!messages.isEmpty()) throw ResourceWebEditIso.invalid(messages);
        if (!store.rights().canCreate(meter, CLASS_METER_REGISTER)) {
            return WebEdit.Reply.forbidden("Not allowed to create registers below this meter");
        }
        ResourceWebRegisters.Classes classes = store.classes();
        if (!classes.exists(CLASS_METER_REGISTER) || !classes.isAllowedUnder(CLASS_METER_REGISTER, meter.getJevisClass())) {
            throw ResourceWebEditIso.invalid(Collections.singletonList(CLASS_METER_REGISTER + " cannot be created below "
                    + meter.getJevisClass()));
        }
        boolean counts;
        if (input.counts != null) {
            counts = input.counts;
        } else {
            List<MeterRegisters.Kind> kinds = new ArrayList<>();
            for (Register register : registers) kinds.add(register.kind);
            kinds.add(input.kind);
            counts = MeterRegisters.defaultCounts(input.kind, kinds);
        }

        JsonObject object = null;
        try {
            object = store.createObject(input.name, CLASS_METER_REGISTER, meter.getId());
            store.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), ACTION_CREATE));
            store.lookup().addReadable(object, meter.getId());
            DateTime time = now.withMillisOfSecond(0);
            for (Map.Entry<String, String> value : stored(input, counts).entrySet()) {
                if (value.getValue().isEmpty()) continue;
                WebEdit.writeSample(store, object.getId(), value.getKey(), primitiveType(store, value.getKey()),
                        WebEdit.sample(time, value.getValue(), null), ACTION_CREATE);
            }
        } catch (Exception e) {
            if (object != null) {
                try {
                    store.deleteObject(object);
                    store.log(SQLDataSource.LOG_EVENT.DELETE_OBJECT,
                            WebEdit.objectLog(object.getId(), object.getName(), ACTION_CREATE + "-rollback"));
                } catch (Exception rollback) {
                    e.addSuppressed(rollback);
                }
            }
            throw e;
        }
        return WebEdit.Reply.created(current(store, meter, object.getId()));
    }

    /**
     * @return the readable "Meter Register" directly below the meter outside the recycle bin, else null
     */
    private static JsonObject registerObject(WebEdit.Store store, JsonObject meter, long registerId) throws Exception {
        JsonObject object = WebEdit.readable(store, registerId);
        if (object == null || !CLASS_METER_REGISTER.equals(object.getJevisClass())) return null;
        Long parent = store.lookup().parent(registerId);
        return parent != null && parent == meter.getId() ? object : null;
    }

    /**
     * @return whether the version sent is the current one ({@value #VERSION_NONE} only matches a register without
     * samples)
     */
    static boolean sameVersion(String given, String current) throws WebEdit.Stop {
        if (VERSION_NONE.equals(given.trim()) || VERSION_NONE.equals(current)) return given.trim().equals(current);
        JsonSample latest = new JsonSample();
        latest.setTs(WebEdit.sampleTs(new DateTime(current)));
        return WebEdit.sameVersion(given, latest);
    }

    /**
     * {@code PUT /registers/meters/{id}/meter-registers/{registerId}} with the fields of the create and
     * {@code version}; a missing {@code countsToConsumption} keeps the stored value
     */
    static WebEdit.Reply update(WebEdit.Store store, long meterId, long registerId, String body, DateTime now)
            throws Exception {
        JsonNode json = WebEdit.body(body);
        JsonObject meter = ResourceWebReadings.meter(store, meterId);
        if (meter == null) return WebEdit.Reply.notFound("Meter not found");
        JsonObject object = registerObject(store, meter, registerId);
        if (object == null) return WebEdit.Reply.notFound("Register not found");
        String version = WebEdit.text(json, "version");
        if (version == null || version.trim().isEmpty()) return WebEdit.Reply.badRequest("version missing");
        List<String> messages = new ArrayList<>();
        Input input = input(store, json, messages);
        List<Register> registers = active(registers(store, meter, mainRowId(store, meter), false));
        checkRow(registers, input, registerId, messages);
        if (!messages.isEmpty()) throw ResourceWebEditIso.invalid(messages);
        if (!store.rights().canWrite(object)) return WebEdit.Reply.forbidden("Not allowed to change this register");

        Register register = null;
        for (Register r : registers(store, meter, mainRowId(store, meter), false)) {
            if (Objects.equals(r.id(), registerId)) register = r;
        }
        if (register == null || !sameVersion(version, register.version)) {
            return WebEdit.Reply.conflict(current(store, meter, registerId));
        }
        boolean counts = input.counts != null ? input.counts : register.countsToConsumption;
        Map<String, String> values = stored(input, counts);
        if (input.counts == null && register.storedCounts == null) values.remove(ATTRIBUTE_COUNTS);
        Map<String, String> changed = new LinkedHashMap<>();
        for (Map.Entry<String, String> value : values.entrySet()) {
            JsonSample latest = store.latest(registerId, value.getKey());
            String stored = latest != null && latest.getValue() != null ? latest.getValue() : "";
            if (!stored.equals(value.getValue())) changed.put(value.getKey(), value.getValue());
        }
        if (!changed.isEmpty()) {
            DateTime time = ResourceWebEditRegisters.saveTime(store, registerId, changed.keySet(), now);
            for (Map.Entry<String, String> value : changed.entrySet()) {
                WebEdit.writeSample(store, registerId, value.getKey(), primitiveType(store, value.getKey()),
                        WebEdit.sample(time, value.getValue(), null), ACTION_SAVE);
            }
        }
        if (!input.name.equals(object.getName())) {
            store.rename(object, input.name);
            store.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, WebEdit.objectLog(registerId, input.name, ACTION_SAVE));
            object.setName(input.name);
        }
        return WebEdit.Reply.ok(current(store, meter, registerId));
    }

    /**
     * {@code DELETE /registers/meters/{id}/meter-registers/{registerId}?version=…}: the register to the recycle bin;
     * its data row is not touched
     */
    static WebEdit.Reply delete(WebEdit.Store store, long meterId, long registerId, String version) throws Exception {
        JsonObject meter = ResourceWebReadings.meter(store, meterId);
        if (meter == null) return WebEdit.Reply.notFound("Meter not found");
        JsonObject object = registerObject(store, meter, registerId);
        if (object == null) return WebEdit.Reply.notFound("Register not found");
        if (!store.rights().canDelete(object)) return WebEdit.Reply.forbidden("Not allowed to delete this register");
        Map<String, Object> current = current(store, meter, registerId);
        String currentVersion = (String) current.get("version");
        boolean empty = version == null || version.trim().isEmpty();
        if (empty && !VERSION_NONE.equals(currentVersion)) return WebEdit.Reply.badRequest("version missing");
        if (!empty && !sameVersion(version, currentVersion)) return WebEdit.Reply.conflict(current);
        store.recycle(object);
        store.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(registerId, object.getName(), ACTION_DELETE));
        return WebEdit.Reply.noContent();
    }

    // ---------------------------------------------------------------- candidates from the data source

    /**
     * A channel or data point with its target row.
     */
    private static final class Channel {
        final JsonObject object;
        final long rowId;
        MeterRegisters.ChannelKey key;

        Channel(JsonObject object, long rowId) {
            this.object = object;
            this.rowId = rowId;
        }
    }

    static boolean isChannel(JsonObject object) {
        String cls = object.getJevisClass();
        return cls != null && (cls.endsWith("Channel") || cls.endsWith("Data Point") || cls.equals("SQL Request"));
    }

    private static MeterRegisters.ChannelKey key(ResourceWebRegisters.Data data, Channel channel) {
        if (channel.key == null) {
            Map<String, String> values = new HashMap<>();
            for (Map.Entry<String, JsonAttribute> entry : data.attributes(channel.object.getId()).entrySet()) {
                JsonSample latest = entry.getValue() != null ? entry.getValue().getLatestValue() : null;
                if (latest != null) values.put(entry.getKey(), latest.getValue());
            }
            channel.key = MeterRegisters.channelKey(values);
        }
        return channel.key;
    }

    /**
     * {@code GET /registers/meters/{id}/meter-registers/candidates}: registers proposed from the channels next to the
     * channels that write the rows of the meter.
     */
    static WebEdit.Reply candidates(WebEdit.Store store, long meterId) throws Exception {
        JsonObject meter = ResourceWebReadings.meter(store, meterId);
        if (meter == null) return WebEdit.Reply.notFound("Meter not found");
        ResourceWebModules.Lookup lookup = store.lookup();
        ResourceWebRegisters.Data data = store.registerData();
        Long mainRowId = mainRowId(store, meter);
        List<Register> registers = active(registers(store, meter, mainRowId, false));
        Set<Long> meterRows = new HashSet<>();
        if (mainRowId != null) meterRows.add(mainRowId);
        boolean mainHasObject = false;
        for (Register register : registers) {
            if (register.rowId != null) meterRows.add(register.rowId);
            mainHasObject |= register.main && register.object != null;
        }

        /* the readable channels with their first target row */
        List<JsonObject> channelObjects = new ArrayList<>();
        for (JsonObject object : lookup.readable()) {
            if (isChannel(object) && !ResourceWebIso.isDeleted(object)) channelObjects.add(object);
        }
        List<Long> ids = new ArrayList<>();
        for (JsonObject object : channelObjects) ids.add(object.getId());
        Map<Long, Map<String, JsonSample>> latest = ids.isEmpty() ? Collections.emptyMap()
                : store.latest(ids, ResourceWebReadings.CHANNEL_TARGET_ATTRIBUTES);
        Map<Long, Channel> channels = new LinkedHashMap<>();
        for (JsonObject object : channelObjects) {
            Map<String, JsonSample> samples = latest.getOrDefault(object.getId(), Collections.emptyMap());
            for (String name : ResourceWebReadings.CHANNEL_TARGET_ATTRIBUTES) {
                Long rowId = rowId(value(samples, name));
                if (rowId != null) {
                    channels.put(object.getId(), new Channel(object, rowId));
                    break;
                }
            }
        }
        List<Channel> meterChannels = new ArrayList<>();
        for (Channel channel : channels.values()) {
            if (meterRows.contains(channel.rowId)) meterChannels.add(channel);
        }
        meterChannels.sort(Comparator.comparingLong(c -> c.object.getId()));

        List<Map<String, Object>> candidates = new ArrayList<>();
        Set<Long> proposed = new HashSet<>();
        for (Channel meterChannel : meterChannels) {
            if (!mainHasObject && mainRowId != null && meterChannel.rowId == mainRowId && proposed.add(mainRowId)) {
                JsonObject row = WebEdit.readable(store, mainRowId);
                if (row != null) {
                    candidates.add(candidate(store, meterChannel, row, key(data, meterChannel), MeterRegisters.Match.DEVICE, true));
                }
            }
            Long parent = lookup.parent(meterChannel.object.getId());
            if (parent == null) continue;
            List<JsonObject> siblings = new ArrayList<>(lookup.readableChildren(parent));
            siblings.sort(Comparator.comparingLong(JsonObject::getId));
            for (JsonObject sibling : siblings) {
                Channel channel = channels.get(sibling.getId());
                if (channel == null || !Objects.equals(sibling.getJevisClass(), meterChannel.object.getJevisClass())) continue;
                if (meterRows.contains(channel.rowId) || proposed.contains(channel.rowId)) continue;
                JsonObject row = WebEdit.readable(store, channel.rowId);
                if (row == null) continue;
                proposed.add(channel.rowId);
                MeterRegisters.ChannelKey key = key(data, channel);
                MeterRegisters.Match match = MeterRegisters.Match.SOURCE;
                for (Channel own : meterChannels) {
                    if (MeterRegisters.match(key(data, own), key) == MeterRegisters.Match.DEVICE) {
                        match = MeterRegisters.Match.DEVICE;
                        break;
                    }
                }
                candidates.add(candidate(store, channel, row, key, match, false));
            }
        }

        /* counting over the existing registers and all candidates of the same device */
        List<MeterRegisters.Kind> kinds = new ArrayList<>();
        for (Register register : registers) {
            if (register.object != null) kinds.add(register.kind);
        }
        for (Map<String, Object> candidate : candidates) {
            if (MeterRegisters.Match.DEVICE.name().equals(candidate.get("match"))) {
                kinds.add(MeterRegisters.Kind.valueOf((String) candidate.get("kind")));
            }
        }
        for (Map<String, Object> candidate : candidates) {
            candidate.put("countsToConsumption",
                    MeterRegisters.defaultCounts(MeterRegisters.Kind.valueOf((String) candidate.get("kind")), kinds));
            candidate.put("match", candidate.remove("match"));
            candidate.put("main", candidate.remove("main"));
        }
        candidates.sort(Comparator.comparing((Map<String, Object> c) -> !(Boolean) c.get("main"))
                .thenComparing(c -> !MeterRegisters.Match.DEVICE.name().equals(c.get("match")))
                .thenComparing(c -> String.valueOf(c.get("code") != null ? c.get("code") : c.get("name")).toLowerCase(Locale.ROOT)));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("candidates", candidates);
        result.put("canCreate", canEdit(store, meter));
        return WebEdit.Reply.ok(result);
    }

    private static Map<String, Object> candidate(WebEdit.Store store, Channel channel, JsonObject row,
                                                 MeterRegisters.ChannelKey key, MeterRegisters.Match match, boolean main) {
        Map<String, Object> channelJson = new LinkedHashMap<>();
        channelJson.put("id", channel.object.getId());
        channelJson.put("name", channel.object.getName());
        channelJson.put("className", channel.object.getJevisClass());
        String unit = store.unit(row.getId(), ResourceWebReadings.ATTRIBUTE_VALUE);
        Map<String, Object> rowJson = new LinkedHashMap<>();
        rowJson.put("id", row.getId());
        rowJson.put("name", row.getName());
        rowJson.put("unit", unit);
        MeterRegisters.Kind kind = MeterRegisters.guessKind(key.code, unit);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("channel", channelJson);
        json.put("row", rowJson);
        json.put("code", key.code);
        json.put("kind", kind.name());
        json.put("name", kind == MeterRegisters.Kind.HT || kind == MeterRegisters.Kind.NT ? kind.name() : row.getName());
        json.put("match", match.name());
        json.put("main", main);
        return json;
    }
}
