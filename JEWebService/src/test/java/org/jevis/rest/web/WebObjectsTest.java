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

import org.jevis.api.JEVisConstants.ClassRelationship;
import org.jevis.api.JEVisConstants.ObjectRelationship;
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.Assert.*;

/** E10.2 object tree, attribute form, create, move, delete, link and copy with a fake environment; neutral test data. */
public class WebObjectsTest {

    static final long ROOT = 1, ORG = 10, DATA_DIR = 11, CALC_DIR = 12, GROUP_DIR = 13, OTHER = 14;
    static final long METER = 20, CLEAN = 21, ALARM = 22, CALC = 30, INPUT = 31, LINK = 40;
    static final long ENUM = 50, CONSTANTS = 51, THING = 60, USER = 70;
    static final long ME = 100;

    // ---------------------------------------------------------------- fake

    static final class Fake implements WebObjects.Env {
        boolean sysAdmin;
        /** finer site roles of the caller, null = no areas */
        AreaRules areaRules;

        @Override
        public AreaRules areaRules() {
            return areaRules;
        }
        boolean interactive = true;
        final Map<Long, JsonObject> objects = new LinkedHashMap<>();
        final Map<Long, Long> parents = new HashMap<>();
        final Map<Long, Long> links = new HashMap<>();
        final Set<Long> unreadable = new HashSet<>();
        final Set<Long> writable = new HashSet<>();
        final Set<Long> creatable = new HashSet<>();
        final Set<Long> deletable = new HashSet<>();
        final Map<String, JsonJEVisClass> classes = new LinkedHashMap<>();
        final List<JsonI18nClass> i18n = new ArrayList<>();
        final Map<String, TreeMap<Long, JsonSample>> samples = new HashMap<>();
        final Map<String, JsonAttribute> settings = new HashMap<>();
        final Map<String, byte[]> files = new HashMap<>();
        final List<String> log = new ArrayList<>();
        /** time zone of every site, null = unknown (server zone) */
        org.joda.time.DateTimeZone siteZone;

        @Override
        public org.joda.time.DateTimeZone siteZone(JsonObject object) {
            return siteZone;
        }
        final List<String> moves = new ArrayList<>();
        final Map<Long, List<Long>> deletedParents = new HashMap<>();
        final List<Long> deletedForever = new ArrayList<>();
        /** classes whose creation fails (E10.4 all-or-nothing tests) */
        final Set<String> failCreate = new HashSet<>();
        long nextId = 1000;

        JsonObject add(long id, String name, String jevisClass, Long parent) {
            JsonObject object = new JsonObject();
            object.setId(id);
            object.setName(name);
            object.setJevisClass(jevisClass);
            objects.put(id, object);
            if (parent != null) parents.put(id, parent);
            return object;
        }

        void sample(long id, String attribute, DateTime ts, String value) {
            JsonSample sample = WebEdit.sample(ts, value, null);
            samples.computeIfAbsent(id + ":" + attribute, k -> new TreeMap<>()).put(ts.getMillis(), sample);
        }

        String latest(long id, String attribute) {
            TreeMap<Long, JsonSample> map = samples.get(id + ":" + attribute);
            return map == null || map.isEmpty() ? null : map.lastEntry().getValue().getValue();
        }

        int count(long id, String attribute) {
            TreeMap<Long, JsonSample> map = samples.get(id + ":" + attribute);
            return map == null ? 0 : map.size();
        }

        JsonObject child(long parent, String name) {
            for (Map.Entry<Long, Long> e : parents.entrySet()) {
                JsonObject o = objects.get(e.getKey());
                if (e.getValue() == parent && o != null && o.getName().equals(name)) return o;
            }
            return null;
        }

        void rights(long id, boolean read, boolean write, boolean create, boolean delete) {
            if (!read) unreadable.add(id);
            if (write) writable.add(id);
            if (create) creatable.add(id);
            if (delete) deletable.add(id);
        }

        @Override
        public long userId() {
            return ME;
        }

        @Override
        public boolean sysAdmin() {
            return sysAdmin;
        }

        @Override
        public boolean interactive() {
            return interactive;
        }

        @Override
        public Collection<JsonObject> objects() {
            return objects.values();
        }

        @Override
        public JsonObject object(long id) {
            return objects.get(id);
        }

        @Override
        public Long parent(long id) {
            return parents.get(id);
        }

        @Override
        public List<Long> children(long id) {
            List<Long> result = new ArrayList<>();
            for (Map.Entry<Long, Long> e : parents.entrySet()) {
                if (e.getValue() == id) result.add(e.getKey());
            }
            Collections.sort(result);
            return result;
        }

        @Override
        public boolean canRead(JsonObject object) {
            return sysAdmin || !unreadable.contains(object.getId());
        }

        @Override
        public boolean canWrite(JsonObject object) {
            return sysAdmin || writable.contains(object.getId());
        }

        @Override
        public boolean canCreate(JsonObject parent, String jevisClass) {
            return sysAdmin || creatable.contains(parent.getId());
        }

        @Override
        public boolean canDelete(JsonObject object) {
            return sysAdmin || deletable.contains(object.getId());
        }

        @Override
        public Long linkTarget(long linkId) {
            return links.get(linkId);
        }

        @Override
        public Map<String, JsonJEVisClass> classes() {
            return classes;
        }

        @Override
        public List<JsonI18nClass> i18n() {
            return i18n;
        }

        @Override
        public List<JsonAttribute> attributes(long id) {
            JsonObject object = objects.get(id);
            List<JsonAttribute> result = new ArrayList<>();
            JsonJEVisClass c = classes.get(object.getJevisClass());
            if (c == null) return result;
            for (JsonType type : c.getTypes()) {
                JsonAttribute a = new JsonAttribute();
                a.setObjectID(id);
                a.setType(type.getName());
                a.setPrimitiveType(type.getPrimitiveType());
                TreeMap<Long, JsonSample> map = samples.get(id + ":" + type.getName());
                a.setSampleCount(map == null ? 0 : map.size());
                JsonSample last = map == null || map.isEmpty() ? null : map.lastEntry().getValue();
                if (last != null && type.getPrimitiveType() == PrimitiveType.BOOLEAN) {
                    /* as SQLtoJsonFactory: the attribute list gives booleans as "true"/"false", the sample table as stored */
                    JsonSample b = new JsonSample();
                    b.setTs(last.getTs());
                    b.setNote(last.getNote());
                    b.setValue(String.valueOf("1".equals(last.getValue()) || "true".equalsIgnoreCase(last.getValue())));
                    last = b;
                }
                a.setLatestValue(last);
                JsonAttribute s = settings.get(id + ":" + type.getName());
                if (s != null) {
                    a.setInputSampleRate(s.getInputSampleRate());
                    a.setDisplaySampleRate(s.getDisplaySampleRate());
                    a.setInputUnit(s.getInputUnit());
                    a.setDisplayUnit(s.getDisplayUnit());
                } else {
                    a.setInputSampleRate("");
                    a.setDisplaySampleRate("PT0S");
                }
                result.add(a);
            }
            return result;
        }

        @Override
        public List<JsonSample> samples(long id, String attribute, DateTime from, DateTime until, long limit) {
            List<JsonSample> result = new ArrayList<>();
            TreeMap<Long, JsonSample> map = samples.get(id + ":" + attribute);
            if (map == null) return result;
            for (Map.Entry<Long, JsonSample> e : map.entrySet()) {
                if (from != null && e.getKey() < from.getMillis()) continue;
                if (until != null && e.getKey() > until.getMillis()) continue;
                if (result.size() >= limit) break;
                result.add(e.getValue());
            }
            return result;
        }

        @Override
        public List<JsonSample> latestSamples(long id, String attribute, int limit) {
            List<JsonSample> result = new ArrayList<>();
            TreeMap<Long, JsonSample> map = samples.get(id + ":" + attribute);
            if (map == null) return result;
            for (JsonSample s : map.descendingMap().values()) {
                if (result.size() >= limit) break;
                result.add(s);
            }
            return result;
        }

        @Override
        public int writeSamples(long id, String attribute, int primitiveType, List<JsonSample> list) {
            for (JsonSample s : list) {
                long ms = JsonFactory.sampleDTF.parseDateTime(s.getTs()).getMillis();
                samples.computeIfAbsent(id + ":" + attribute, k -> new TreeMap<>()).put(ms, s);
            }
            return list.size();
        }

        @Override
        public void deleteSamples(long id, String attribute, DateTime from, DateTime until) {
            TreeMap<Long, JsonSample> map = samples.get(id + ":" + attribute);
            if (map != null) map.subMap(from.getMillis(), true, until.getMillis(), true).clear();
        }

        @Override
        public byte[] file(long id, String attribute, JsonSample sample) {
            return files.get(id + ":" + attribute + ":" + JsonFactory.sampleDTF.parseDateTime(sample.getTs()).getMillis());
        }

        @Override
        public Long fileSize(long id, String attribute, JsonSample sample) {
            byte[] content = file(id, attribute, sample);
            return content == null ? null : (long) content.length;
        }

        @Override
        public void writeFile(long id, String attribute, DateTime timestamp, String fileName, byte[] content) {
            files.put(id + ":" + attribute + ":" + timestamp.getMillis(), content);
            writeSamples(id, attribute, PrimitiveType.FILE, Collections.singletonList(WebEdit.sample(timestamp, fileName, null)));
        }

        @Override
        public void setSettings(long id, JsonAttribute attribute) {
            settings.put(id + ":" + attribute.getType(), attribute);
        }

        @Override
        public JsonObject create(long parent, String jevisClass, String name, Map<String, String> localNames) {
            if (failCreate.contains(jevisClass)) throw new IllegalStateException("Could not create " + jevisClass);
            long id = nextId++;
            JsonObject created = add(id, name, jevisClass, parent);
            List<JsonI18n> list = new ArrayList<>();
            for (Map.Entry<String, String> e : localNames.entrySet()) {
                JsonI18n i = new JsonI18n();
                i.setKey(e.getKey());
                i.setValue(e.getValue());
                list.add(i);
            }
            created.setI18n(list);
            /* owners of the parent are copied */
            if (writable.contains(parent)) writable.add(id);
            if (creatable.contains(parent)) creatable.add(id);
            if (deletable.contains(parent)) deletable.add(id);
            return created;
        }

        @Override
        public void update(JsonObject object, String name, boolean isPublic, Map<String, String> localNames) {
            object.setName(name);
            object.setisPublic(isPublic);
            List<JsonI18n> list = new ArrayList<>();
            for (Map.Entry<String, String> e : localNames.entrySet()) {
                JsonI18n i = new JsonI18n();
                i.setKey(e.getKey());
                i.setValue(e.getValue());
                list.add(i);
            }
            object.setI18n(list);
        }

        @Override
        public void move(JsonObject object, long newParent) {
            moves.add(object.getId() + "->" + newParent);
            parents.put(object.getId(), newParent);
        }

        @Override
        public void restore(JsonObject object, long parent) {
            object.setDeleteTS(null);
            parents.put(object.getId(), parent);
        }

        @Override
        public void recycle(JsonObject object) {
            object.setDeleteTS("2026-11-30 10:00:00");
            parents.remove(object.getId());
        }

        @Override
        public List<Long> deletedParents(long id) {
            return deletedParents.getOrDefault(id, Collections.emptyList());
        }

        @Override
        public void deleteForever(JsonObject object) {
            deletedForever.add(object.getId());
            objects.remove(object.getId());
            parents.remove(object.getId());
        }

        @Override
        public void addRelationship(long from, long to, int type) {
            if (type == ObjectRelationship.LINK) links.put(from, to);
        }

        @Override
        public void log(SQLDataSource.LOG_EVENT event, String details) {
            log.add(event + " " + details);
        }
    }

    // ---------------------------------------------------------------- class model

    static JsonType type(String jevisClass, String name, int primitive, String gui, int position) {
        JsonType type = new JsonType();
        type.setJevisclass(jevisClass);
        type.setName(name);
        type.setPrimitiveType(primitive);
        type.setGuiType(gui);
        type.setGUIPosition(position);
        return type;
    }

    static JsonClassRelationship rel(String start, String end, int type) {
        JsonClassRelationship rel = new JsonClassRelationship();
        rel.setStart(start);
        rel.setEnd(end);
        rel.setType(type);
        return rel;
    }

    static JsonJEVisClass cls(Fake env, String name, boolean unique, JsonType... types) {
        JsonJEVisClass c = new JsonJEVisClass();
        c.setName(name);
        c.setUnique(unique);
        c.setTypes(new ArrayList<>(Arrays.asList(types)));
        c.setRelationships(new ArrayList<>());
        env.classes.put(name, c);
        return c;
    }

    static void classRel(Fake env, String start, String end, int type) {
        env.classes.get(start).getRelationships().add(rel(start, end, type));
    }

    private Fake env;
    private WebObjects.Ctx ctx;

    @Before
    public void setUp() {
        env = new Fake();
        cls(env, "System", false);
        cls(env, "Directory", false);
        cls(env, "Organization", false);
        cls(env, "Data Directory", false);
        cls(env, "Calculation Directory", false);
        cls(env, "Group Directory", false);
        cls(env, "Settings", true, type("Settings", "Note", PrimitiveType.STRING, "Text", 0));
        JsonType[] dataTypes = {
                type("Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Data", "Period", PrimitiveType.STRING, "Period", 1),
                type("Data", "Medium", PrimitiveType.STRING, "Dynamic Enum", 2)};
        cls(env, "Data", false, dataTypes);
        cls(env, "Clean Data", false,
                type("Clean Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Clean Data", "Period", PrimitiveType.STRING, "Period", 1),
                type("Clean Data", "Conversion to Differential", PrimitiveType.BOOLEAN, "Check Box", 2),
                type("Clean Data", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 3),
                type("Clean Data", "GapFilling Enabled", PrimitiveType.BOOLEAN, "Check Box", 4),
                type("Clean Data", "Period Alignment", PrimitiveType.BOOLEAN, "Check Box", 5),
                type("Clean Data", "Value is a Quantity", PrimitiveType.BOOLEAN, "Check Box", 6),
                type("Clean Data", "Value Multiplier", PrimitiveType.DOUBLE, "Number", 7),
                type("Clean Data", "Value Offset", PrimitiveType.DOUBLE, "Number", 8),
                type("Clean Data", "Gap Filling Config", PrimitiveType.STRING, "Gap Filling Config", 9));
        cls(env, "Limit Alarm", false, type("Limit Alarm", "Target", PrimitiveType.STRING, "Object Target", 0));
        cls(env, "Calculation", false,
                type("Calculation", "Expression", PrimitiveType.STRING, "Text", 0),
                type("Calculation", "Static Value", PrimitiveType.DOUBLE, "Number", 1),
                type("Calculation", "All Zero Value", PrimitiveType.DOUBLE, "Number", 2));
        cls(env, "Input", false,
                type("Input", "Identifier", PrimitiveType.STRING, "Text", 0),
                type("Input", "Input Data", PrimitiveType.STRING, "Attribute Target", 1),
                type("Input", "Input Data Type", PrimitiveType.STRING, "Dynamic Enum", 2));
        cls(env, "Link", false);
        cls(env, "Enum", false, type("Enum", "JEVisClass", PrimitiveType.STRING, "Text", 0));
        cls(env, "Constants", false, type("Constants", "Attribute", PrimitiveType.STRING, "Text", 0),
                type("Constants", "Entries", PrimitiveType.STRING, "Text", 1));
        cls(env, "User", false, type("User", "Password", PrimitiveType.PASSWORD_PBKDF2, "Password PBKDF2", 0));
        cls(env, "Thing", false,
                type("Thing", "Secret", PrimitiveType.STRING, "Password", 9),
                type("Thing", "Since", PrimitiveType.STRING, "Date", 1),
                type("Thing", "Zone", PrimitiveType.STRING, "Time Zone", 2),
                type("Thing", "Kind", PrimitiveType.STRING, "String Enum", 3),
                type("Thing", "Photo", PrimitiveType.FILE, "File Selector", 4),
                type("Thing", "Location", PrimitiveType.FILE, "GPS", 5),
                type("Thing", "Count", PrimitiveType.LONG, "Number", 6),
                type("Thing", "Text", PrimitiveType.STRING, null, 0),
                type("Thing", "Choice", PrimitiveType.SELECTION, null, 7),
                type("Thing", "Language", PrimitiveType.STRING, "Language Selector", 8));
        for (String dir : Arrays.asList("Data Directory", "Calculation Directory", "Group Directory")) {
            classRel(env, dir, "Directory", ClassRelationship.INHERIT);
            classRel(env, dir, "Organization", ClassRelationship.OK_PARENT);
        }
        classRel(env, "Clean Data", "Data", ClassRelationship.INHERIT);
        classRel(env, "Data", "Data Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Clean Data", "Data", ClassRelationship.OK_PARENT);
        classRel(env, "Limit Alarm", "Data", ClassRelationship.OK_PARENT);
        classRel(env, "Settings", "Data", ClassRelationship.OK_PARENT);
        classRel(env, "Calculation", "Calculation Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Input", "Calculation", ClassRelationship.OK_PARENT);
        classRel(env, "Link", "Data Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Thing", "Organization", ClassRelationship.OK_PARENT);
        cls(env, "MQTT Broker", false,
                type("MQTT Broker", "Client Certificate", PrimitiveType.FILE, "File Selector", 0),
                type("MQTT Broker", "Client Key", PrimitiveType.FILE, "File Selector", 1));
        classRel(env, "MQTT Broker", "Organization", ClassRelationship.OK_PARENT);
        classRel(env, "Constants", "Enum", ClassRelationship.OK_PARENT);
        classRel(env, "Organization", "System", ClassRelationship.OK_PARENT);
        classRel(env, "Organization", "Organization", ClassRelationship.OK_PARENT);

        JsonI18nClass dataI18n = new JsonI18nClass();
        dataI18n.setJevisclass("Data");
        dataI18n.getNames().put("de", "Daten");
        JsonI18nType medium = new JsonI18nType();
        medium.setType("Medium");
        medium.setNames(Collections.singletonMap("de", "Medium"));
        Map<String, Json18nEnum> enums = new LinkedHashMap<>();
        enums.put("WATER", i18nEnum("Wasser", 2));
        enums.put("ELECTRICITY", i18nEnum("Strom", 1));
        medium.setEnums(enums);
        dataI18n.setTypes(new ArrayList<>(Collections.singletonList(medium)));
        env.i18n.add(dataI18n);

        env.add(ROOT, "System", "System", null);
        env.add(ORG, "Musterwerk", "Organization", ROOT);
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        env.add(CALC_DIR, "Berechnungen", "Calculation Directory", ORG);
        env.add(GROUP_DIR, "Gruppen", "Group Directory", ORG);
        env.add(OTHER, "Anderer Standort", "Organization", ROOT);
        env.add(METER, "Zähler 1", "Data", DATA_DIR);
        env.add(CLEAN, "Bereinigt", "Clean Data", METER);
        env.add(ALARM, "Grenzwert", "Limit Alarm", METER);
        env.add(CALC, "Summe", "Calculation", CALC_DIR);
        env.add(INPUT, "a", "Input", CALC);
        env.add(LINK, "Verweis", "Link", DATA_DIR);
        env.links.put(LINK, CALC);
        env.add(ENUM, "Thing enums", "Enum", ROOT);
        env.add(CONSTANTS, "Kind", "Constants", ENUM);
        env.add(THING, "Ding", "Thing", ORG);
        env.add(USER, "erika", "User", ORG);

        DateTime t = new DateTime(2026, 1, 1, 0, 0);
        env.sample(METER, "Value", t, "1.0");
        env.sample(METER, "Value", t.plusMinutes(15), "2.0");
        env.sample(METER, "Value", t.plusMinutes(30), "3.0");
        env.sample(METER, "Period", t, "PT15M");
        env.sample(CLEAN, "Value", t, "1.0");
        env.sample(ALARM, "Target", t, METER + ":Value");
        env.sample(CALC, "Expression", t, "#{a}*2");
        env.sample(INPUT, "Identifier", t, "a");
        env.sample(INPUT, "Input Data", t, CLEAN + ":Value");
        env.sample(ENUM, "JEVisClass", t, "Thing");
        env.sample(CONSTANTS, "Attribute", t, "Kind");
        env.sample(CONSTANTS, "Entries", t, "Small;Large");
        env.sample(THING, "Secret", t, "geheim");
        env.sample(USER, "Password", t, "********");
        JsonAttribute settings = new JsonAttribute();
        settings.setType("Value");
        settings.setInputSampleRate("PT15M");
        settings.setDisplaySampleRate("PT15M");
        env.settings.put(METER + ":Value", settings);

        /* site manager: root not readable, rights on the organisation subtree */
        env.rights(ROOT, false, false, false, false);
        env.rights(ENUM, true, false, false, false);
        env.rights(OTHER, false, false, false, false);
        for (long id : new long[]{ORG, DATA_DIR, CALC_DIR, GROUP_DIR, METER, CLEAN, ALARM, CALC, INPUT, LINK, THING, USER}) {
            env.rights(id, true, true, true, true);
        }
        ctx = new WebObjects.Ctx(env, "de");
    }

    static Json18nEnum i18nEnum(String name, int position) {
        Json18nEnum e = new Json18nEnum();
        e.setNames(Collections.singletonMap("de", name));
        e.setPositions(Collections.singletonMap("de", position));
        return e;
    }

    static String json(Object... keyValues) {
        StringBuilder s = new StringBuilder("{");
        for (int i = 0; i < keyValues.length; i += 2) {
            if (i > 0) s.append(',');
            s.append('"').append(keyValues[i]).append("\":");
            Object v = keyValues[i + 1];
            if (v instanceof String && !((String) v).startsWith("{") && !((String) v).startsWith("[")) s.append('"').append(v).append('"');
            else s.append(v);
        }
        return s.append('}').toString();
    }

    static int status(WebObjects.Env e, ThrowingReply call) throws Exception {
        try {
            return call.get().status;
        } catch (WebEdit.Stop stop) {
            return stop.reply.status;
        }
    }

    static String code(ThrowingReply call) throws Exception {
        try {
            call.get();
            return null;
        } catch (WebEdit.Stop stop) {
            @SuppressWarnings("unchecked") Map<String, Object> body = stop.reply.body instanceof Map ? (Map<String, Object>) stop.reply.body : null;
            return body != null ? (String) body.get("code") : String.valueOf(stop.reply.status);
        }
    }

    interface ThrowingReply {
        WebEdit.Reply get() throws Exception;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> field(Map<String, Object> object, String name) {
        for (Map<String, Object> f : (List<Map<String, Object>>) object.get("attributes")) {
            if (name.equals(f.get("name"))) return f;
        }
        return null;
    }

    // ---------------------------------------------------------------- tree

    @Test
    public void rootsAreReadableObjectsWithoutReadableParent() throws Exception {
        List<Map<String, Object>> roots = WebObjects.tree(ctx, null);
        List<Object> ids = new ArrayList<>();
        for (Map<String, Object> r : roots) ids.add(r.get("id"));
        assertTrue(ids.contains(ORG));
        assertTrue(ids.contains(ENUM));
        assertFalse(ids.contains(ROOT));
        assertFalse(ids.contains(OTHER));

        env.sysAdmin = true;
        List<Map<String, Object>> admin = WebObjects.tree(ctx, null);
        assertEquals(1, admin.size());
        assertEquals(ROOT, admin.get(0).get("id"));
    }

    @Test
    public void orphanRootsCarryTheirVirtualFolder() throws Exception {
        /* module objects and the user's groups whose folders the user cannot read */
        cls(env, "Control Center", false);
        cls(env, "Control Center Plugin", false);
        cls(env, "Notes Plugin", false);
        cls(env, "Group", false);
        cls(env, "Building", false);
        classRel(env, "Notes Plugin", "Control Center Plugin", ClassRelationship.INHERIT);
        env.add(200, "Control Center", "Control Center", ROOT);
        env.add(201, "Notiz Plugin", "Notes Plugin", 200L);
        env.add(202, "Office 1 Notizen Modul", "Group", OTHER);
        env.add(203, "Büro 1", "Building", OTHER);
        env.add(204, "Einzelstück", "Thing", OTHER);
        env.rights(200, false, false, false, false);
        for (long id : new long[]{201, 202, 203, 204}) env.rights(id, true, false, false, false);
        ctx = new WebObjects.Ctx(env, "de");

        Map<Object, Object> group = new HashMap<>();
        for (Map<String, Object> r : WebObjects.tree(ctx, null)) group.put(r.get("id"), r.get("rootGroup"));
        assertEquals("PLUGINS", group.get(201L));
        assertEquals("GROUPS", group.get(202L));
        assertNull(group.get(203L));
        assertTrue(group.containsKey(203L));
        assertNull(group.get(ORG));
        assertEquals("OTHER", group.get(204L));
        assertNull(group.get(ENUM)); /* has a readable child: a real tree */

        /* children lists carry no virtual folder */
        for (Map<String, Object> r : WebObjects.tree(ctx, ORG)) assertFalse(r.containsKey("rootGroup"));
        /* Sys Admins see the real tree: System has no parent */
        env.sysAdmin = true;
        assertNull(WebObjects.tree(ctx, null).get(0).get("rootGroup"));
    }

    @Test
    public void childrenDirectoriesFirstThenByName() throws Exception {
        List<Map<String, Object>> children = WebObjects.tree(ctx, ORG);
        assertEquals(CALC_DIR, children.get(0).get("id"));
        assertEquals(true, children.get(0).get("isDirectory"));
        assertEquals(GROUP_DIR, children.get(1).get("id"));
        assertEquals(DATA_DIR, children.get(2).get("id"));
        Map<String, Object> dataDir = children.get(2);
        assertEquals(true, dataDir.get("hasChildren"));
        assertEquals(true, dataDir.get("canCreate"));

        List<Map<String, Object>> meters = WebObjects.tree(ctx, DATA_DIR);
        Map<String, Object> link = meters.stream().filter(m -> m.get("id").equals(LINK)).findFirst().orElseThrow();
        assertEquals(true, link.get("isLink"));
        assertEquals("Calculation", link.get("icon"));
        assertEquals(CALC, ((Map<?, ?>) link.get("link")).get("id"));

        env.recycle(env.object(ALARM));
        List<Map<String, Object>> below = WebObjects.tree(ctx, METER);
        assertEquals(1, below.size());
        assertEquals("Daten", WebObjects.tree(ctx, DATA_DIR).get(1).get("classLabel"));
    }

    @Test
    public void unreadableParentIsNotFound() throws Exception {
        assertEquals(404, status(env, () -> WebEdit.Reply.ok(WebObjects.tree(ctx, OTHER))));
    }

    @Test
    public void pathAndSearch() throws Exception {
        assertEquals(Arrays.asList(ORG, DATA_DIR, METER, CLEAN), WebObjects.path(ctx, CLEAN).get("ids"));
        List<Map<String, Object>> hits = WebObjects.search(ctx, "zähler", null, null);
        assertEquals(1, hits.size());
        assertEquals(Arrays.asList("Musterwerk", "Messwerte"), hits.get(0).get("path"));
        assertEquals(2, WebObjects.search(ctx, "", "Data", 10).size());
        assertEquals(1, WebObjects.search(ctx, String.valueOf(CALC), null, 10).size());
        assertTrue(WebObjects.search(ctx, "Anderer", null, 10).isEmpty());
    }

    @Test
    public void navigationFlag() {
        Map<Long, Long> parents = new HashMap<>(env.parents);
        List<JsonObject> all = new ArrayList<>(env.objects.values());
        List<JsonObject> readable = new ArrayList<>();
        for (JsonObject o : all) if (env.canRead(o)) readable.add(o);
        assertTrue(WebObjects.managesObjects(false, all, readable, parents, env::canWrite));
        env.writable.remove(GROUP_DIR);
        assertFalse(WebObjects.managesObjects(false, all, readable, parents, env::canWrite));
        assertTrue(WebObjects.managesObjects(true, all, readable, parents, env::canWrite));
    }

    // ---------------------------------------------------------------- form

    @Test
    public void editorsFollowTheControlCenter() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("Secret", "password");
        expected.put("Since", "date");
        expected.put("Zone", "timezone");
        expected.put("Kind", "enum");
        expected.put("Photo", "file");
        expected.put("Location", "gps");
        expected.put("Count", "integer");
        expected.put("Text", "text");
        expected.put("Choice", "selection");
        expected.put("Language", "language");
        for (Map.Entry<String, String> e : expected.entrySet()) {
            assertEquals(e.getKey(), e.getValue(), WebObjects.editor("Thing", ctx.type("Thing", e.getKey())));
        }
        assertEquals("number", WebObjects.editor("Data", ctx.type("Data", "Value")));
        assertEquals("period", WebObjects.editor("Data", ctx.type("Data", "Period")));
        assertEquals("dynamicEnum", WebObjects.editor("Data", ctx.type("Data", "Medium")));
        assertEquals("json", WebObjects.editor("Clean Data", ctx.type("Clean Data", "Gap Filling Config")));
        assertEquals("gapFilling", WebObjects.schema(ctx.type("Clean Data", "Gap Filling Config")));
        assertEquals("expression", WebObjects.editor("Calculation", ctx.type("Calculation", "Expression")));
        assertEquals("attributeTarget", WebObjects.editor("Input", ctx.type("Input", "Input Data")));
        assertEquals("passwordHash", WebObjects.editor("User", ctx.type("User", "Password")));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void formInGuiOrderWithOptionsAndMaskedPasswords() throws Exception {
        Map<String, Object> thing = WebObjects.object(ctx, THING);
        List<Map<String, Object>> fields = (List<Map<String, Object>>) thing.get("attributes");
        assertEquals("Text", fields.get(0).get("name"));
        assertEquals("Secret", fields.get(fields.size() - 1).get("name"));
        Map<String, Object> secret = field(thing, "Secret");
        assertNull(secret.get("value"));
        assertEquals(true, secret.get("isSet"));
        List<Map<String, Object>> kinds = (List<Map<String, Object>>) field(thing, "Kind").get("options");
        assertEquals("Small", kinds.get(0).get("value"));
        assertEquals(2, kinds.size());
        assertNotNull(thing.get("version"));

        Map<String, Object> user = field(WebObjects.object(ctx, USER), "Password");
        assertNull(user.get("value"));
        assertEquals(true, user.get("isSet"));

        Map<String, Object> meter = WebObjects.object(ctx, METER);
        Map<String, Object> value = field(meter, "Value");
        assertEquals(3.0, value.get("value"));
        assertEquals(3L, value.get("sampleCount"));
        assertEquals("PT15M", value.get("inputSampleRate"));
        List<Map<String, Object>> media = (List<Map<String, Object>>) field(meter, "Medium").get("options");
        assertEquals("ELECTRICITY", media.get(0).get("value"));
        assertEquals("Strom", media.get(0).get("label"));

        Map<String, Object> alarm = field(WebObjects.object(ctx, ALARM), "Target");
        List<Map<String, Object>> targets = (List<Map<String, Object>>) alarm.get("target");
        assertEquals(METER, targets.get(0).get("id"));
        assertEquals("Value", targets.get(0).get("attribute"));
        assertEquals("Zähler 1", targets.get(0).get("name"));

        Map<String, Object> history = WebObjects.samples(ctx, THING, "Secret", null, null, null);
        assertNull(((List<Map<String, Object>>) history.get("samples")).get(0).get("value"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void expressionWithInputs() throws Exception {
        Map<String, Object> expression = (Map<String, Object>) field(WebObjects.object(ctx, CALC), "Expression").get("value");
        assertEquals("#{a}*2", expression.get("expression"));
        List<Map<String, Object>> inputs = (List<Map<String, Object>>) expression.get("inputs");
        assertEquals(1, inputs.size());
        assertEquals("a", inputs.get(0).get("identifier"));
        assertEquals("Bereinigt", inputs.get(0).get("targetName"));

        String body = "{\"value\":{\"expression\":\"#{a}+#{b}\",\"inputs\":[{\"id\":" + INPUT + ",\"identifier\":\"a\",\"target\":\""
                + CLEAN + ":Value\"},{\"identifier\":\"b\",\"target\":\"" + METER + ":Value\",\"inputType\":\"PERIOD\"}]}}";
        WebEdit.Reply reply = WebObjects.setValue(ctx, CALC, "Expression", body);
        assertEquals(200, reply.status);
        assertEquals("#{a}+#{b}", env.latest(CALC, "Expression"));
        JsonObject b = env.child(CALC, "b");
        assertNotNull(b);
        assertEquals(METER + ":Value", env.latest(b.getId(), "Input Data"));
        assertEquals("PERIOD", env.latest(b.getId(), "Input Data Type"));

        /* inputs not listed go to the recycle bin; an unreadable target is refused */
        WebObjects.setValue(ctx, CALC, "Expression", "{\"value\":{\"inputs\":[{\"id\":" + b.getId() + ",\"identifier\":\"b\"}]}}");
        assertNotNull(env.object(INPUT).getDeleteTS());
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, CALC, "Expression",
                "{\"value\":{\"inputs\":[{\"identifier\":\"c\",\"target\":\"" + OTHER + ":Value\"}]}}")));
    }

    // ---------------------------------------------------------------- values

    @Test
    public void valuesAreValidatedPerEditor() throws Exception {
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, METER, "Value", json("value", "abc"))));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, METER, "Period", json("value", "15 minutes"))));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, THING, "Zone", json("value", "Mars/Olympus"))));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, THING, "Kind", json("value", "Medium"))));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, METER, "Medium", json("value", "GAS"))));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, ALARM, "Target", json("value", OTHER + ":Value"))));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, ALARM, "Target", json("value", "x:y"))));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, CLEAN, "Gap Filling Config", json("value", "[{\"boundary\": {}}]"))));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, THING, "Count", json("value", "1.5"))));

        WebObjects.setValue(ctx, METER, "Value", json("value", 42.5, "from", "2026-02-01T00:00:00+01:00"));
        assertEquals("42.5", env.latest(METER, "Value"));
        WebObjects.setValue(ctx, METER, "Period", json("value", "PT1H"));
        assertEquals("PT1H", env.latest(METER, "Period"));
        WebObjects.setValue(ctx, THING, "Since", json("value", "2026-03-01T00:00:00.000+01:00"));
        assertEquals(new DateTime("2026-03-01T00:00:00.000+01:00").getMillis(), new DateTime(env.latest(THING, "Since")).getMillis());
        /* the web form sends plain dates, ISO date-times without milliseconds and plain times; stored as the CC does */
        WebObjects.setValue(ctx, THING, "Since", json("value", "2026-04-02"));
        DateTime since = new DateTime(env.latest(THING, "Since"));
        assertEquals(new org.joda.time.LocalDate(2026, 4, 2).toDateTimeAtStartOfDay(ctx.zone).getMillis(), since.getMillis());
        assertTrue(env.latest(THING, "Since").matches("2026-04-02T00:00:00\\.000.*"));
        WebObjects.setValue(ctx, THING, "Since", json("value", "2026-04-02T14:15:00+02:00"));
        assertEquals(new DateTime("2026-04-02T14:15:00+02:00").getMillis(), new DateTime(env.latest(THING, "Since")).getMillis());
        DateTime clock = WebObjects.dateValue("07:30", ctx.zone);
        assertEquals(7, clock.getHourOfDay());
        assertEquals(30, clock.getMinuteOfHour());
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, THING, "Since", json("value", "02.04.2026"))));
        WebObjects.setValue(ctx, THING, "Kind", json("value", "Large"));
        WebObjects.setValue(ctx, ALARM, "Target", json("value", CLEAN + ":Value;" + METER));
        WebObjects.setValue(ctx, CLEAN, "Gap Filling Config", json("value", "[{\"name\":\"Stufe 1\",\"type\":\"INTERPOLATION\",\"boundary\":\"3600000\"}]"));
        assertTrue(env.latest(CLEAN, "Gap Filling Config").contains("\n"));
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("CREATE_SAMPLE " + METER + ":Value|1|web:admin-object-value")));
    }

    @Test
    public void writesNeedRightsVersionAndInteractiveLogin() throws Exception {
        env.writable.remove(THING);
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.setValue(ctx, THING, "Text", json("value", "x"))));
        env.writable.add(THING);
        assertEquals(409, status(env, () -> WebObjects.setValue(ctx, THING, "Text", json("value", "x", "version", "old"))));
        String version = WebObjects.sampleVersion(null);
        assertEquals(200, status(env, () -> WebObjects.setValue(ctx, THING, "Text", json("value", "x", "version", version))));
        env.interactive = false;
        assertEquals(403, status(env, () -> WebObjects.setValue(ctx, THING, "Text", json("value", "y"))));
    }

    @Test
    public void checkboxWithAValueCanBeChangedWithItsVersion() throws Exception {
        /* stored as "0" in the sample table, "false" in the attribute list (live: every change of "Enabled" got 409) */
        env.sample(CLEAN, "Enabled", new DateTime(2026, 12, 1, 0, 0, DateTimeZone.UTC), "0");
        String version = (String) field(WebObjects.object(ctx, CLEAN), "Enabled").get("version");
        assertEquals(200, status(env, () -> WebObjects.setValue(ctx, CLEAN, "Enabled", json("value", true, "version", version))));
        assertEquals(409, status(env, () -> WebObjects.setValue(ctx, CLEAN, "Enabled", json("value", false, "version", version))));
    }

    @Test
    public void passwordsAreReplacedNeverShown() throws Exception {
        WebEdit.Reply reply = WebObjects.setValue(ctx, THING, "Secret", json("value", "neu-geheim"));
        @SuppressWarnings("unchecked") Map<String, Object> f = (Map<String, Object>) reply.body;
        assertNull(f.get("value"));
        assertEquals("neu-geheim", env.latest(THING, "Secret"));
        assertEquals(WebObjects.CODE_PASSWORD, code(() -> WebObjects.setValue(ctx, USER, "Password", json("value", "kurz"))));
        assertEquals(200, status(env, () -> WebObjects.setValue(ctx, USER, "Password", json("value", "lang-genug-123"))));
    }

    @Test
    public void filesGpsSettingsAndHistory() throws Exception {
        WebObjects.uploadFile(ctx, THING, "Photo", "2026-05-01T10:00:00", "bild.png", new byte[]{1, 2, 3});
        assertEquals("bild.png", env.latest(THING, "Photo"));
        WebObjects.FileContent file = WebObjects.file(ctx, THING, "Photo", null);
        assertEquals(3, file.content.length);

        WebObjects.setValue(ctx, THING, "Location", "{\"value\":{\"lat\":52.5,\"lon\":13.4,\"ele\":34}}");
        @SuppressWarnings("unchecked") Map<String, Object> gps = (Map<String, Object>) field(WebObjects.object(ctx, THING), "Location").get("value");
        assertEquals(52.5, gps.get("lat"));
        assertEquals(13.4, gps.get("lon"));

        WebObjects.setSettings(ctx, METER, "Value", "{\"displaySampleRate\":\"PT1H\",\"displayUnit\":{\"label\":\"kWh\",\"formula\":\"kWh\",\"prefix\":\"\"}}");
        assertEquals("PT1H", env.settings.get(METER + ":Value").getDisplaySampleRate());
        assertEquals("PT15M", env.settings.get(METER + ":Value").getInputSampleRate());
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setSettings(ctx, METER, "Value", "{\"inputSampleRate\":\"x\"}")));
        /* the web form sends a changed unit as text: it becomes the label */
        WebObjects.setSettings(ctx, METER, "Value", "{\"inputUnit\":\"m³/h\"}");
        assertEquals("m³/h", env.settings.get(METER + ":Value").getInputUnit().getLabel());
        assertNotNull(env.settings.get(METER + ":Value").getInputUnit().getFormula());
        assertEquals("kWh", env.settings.get(METER + ":Value").getDisplayUnit().getLabel());

        @SuppressWarnings("unchecked") List<Map<String, Object>> history = (List<Map<String, Object>>) WebObjects.samples(ctx, METER, "Value", null, null, 2).get("samples");
        assertEquals(2, history.size());
        assertEquals("3.0", history.get(0).get("value"));

        env.deletable.remove(METER);
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.deleteSamples(ctx, METER, "Value", "2026-01-01T00:15:00", null, null)));
        env.deletable.add(METER);
        WebEdit.Reply noReason = WebObjects.deleteSamples(ctx, METER, "Value", "2026-01-01T00:15:00", null, null);
        assertEquals("R11: deleting values of a data row needs a reason", 400, noReason.status);
        assertEquals(3, env.count(METER, "Value"));
        WebObjects.deleteSamples(ctx, METER, "Value", "2026-01-01T00:15:00", null, null, false, "Wrong value");
        assertEquals(2, env.count(METER, "Value"));
        WebObjects.deleteSamples(ctx, METER, "Value", null, "2026-01-01T00:00:00", "2026-01-01T01:00:00", false, "Test data");
        assertEquals(0, env.count(METER, "Value"));
    }

    @Test
    public void gpxRoundTrip() {
        Map<String, Double> point = WebObjects.gpxPoint(WebObjects.gpx(48.1, 11.5, 520));
        assertEquals(48.1, point.get("lat"), 0);
        assertEquals(11.5, point.get("lon"), 0);
        assertEquals(520, point.get("ele"), 0);
        assertNull(WebObjects.gpxPoint("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><gpx/>".getBytes(StandardCharsets.UTF_8)));
    }

    // ---------------------------------------------------------------- classes and create

    @Test
    @SuppressWarnings("unchecked")
    public void allowedClassesWithDefaultAndTemplates() throws Exception {
        List<Map<String, Object>> classes = WebObjects.classes(ctx, DATA_DIR);
        List<Object> names = new ArrayList<>();
        for (Map<String, Object> c : classes) names.add(c.get("name"));
        assertTrue(names.containsAll(Arrays.asList("Data", "Link", "Data Directory")));
        Map<String, Object> data = classes.stream().filter(c -> "Data".equals(c.get("name"))).findFirst().orElseThrow();
        assertEquals(true, data.get("default"));
        assertEquals(8, ((List<Object>) data.get("templates")).size());

        /* unique classes only once */
        List<Object> below = new ArrayList<>();
        for (Map<String, Object> c : WebObjects.classes(ctx, METER)) below.add(c.get("name"));
        assertTrue(below.contains("Settings"));
        env.add(500, "Einstellungen", "Settings", METER);
        below.clear();
        for (Map<String, Object> c : WebObjects.classes(ctx, METER)) below.add(c.get("name"));
        assertFalse(below.contains("Settings"));
        assertTrue(below.contains("Clean Data"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void createWithDefaultsCountAndCleanData() throws Exception {
        assertEquals(WebObjects.CODE_CLASS_NOT_ALLOWED, code(() -> WebObjects.create(ctx, json("parent", DATA_DIR, "jevisClass", "Calculation", "name", "X"))));
        env.creatable.remove(DATA_DIR);
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.create(ctx, json("parent", DATA_DIR, "jevisClass", "Data", "name", "X"))));
        env.creatable.add(DATA_DIR);

        WebEdit.Reply reply = WebObjects.create(ctx, json("parent", DATA_DIR, "jevisClass", "Data", "name", "Strom", "count", 2,
                "withCleanData", true, "localNames", "{\"en\":\"Power\",\"de\":\"alt\"}"));
        assertEquals(201, reply.status);
        List<Map<String, Object>> created = (List<Map<String, Object>>) reply.body;
        assertEquals(2, created.size());
        assertEquals("Strom 1", created.get(0).get("name"));
        long first = (Long) created.get(0).get("id");
        assertEquals("Power 1", WebObjects.localNames(env.object(first)).get("en"));
        assertEquals("Strom 1", WebObjects.localNames(env.object(first)).get("de"));
        assertEquals("PT15M", env.latest(first, "Period"));
        assertEquals("PT15M", env.settings.get(first + ":Value").getInputSampleRate());
        long periodTs = env.samples.get(first + ":Period").firstKey();
        assertEquals(1990, new DateTime(periodTs).getYear());
        List<Long> children = env.children(first);
        assertEquals(1, children.size());
        assertEquals("Clean Data", env.object(children.get(0)).getJevisClass());
        assertEquals("PT15M", env.latest(children.get(0), "Period"));
        assertTrue(env.log.contains("CREATE_OBJECT " + first + ":Strom 1|web:admin-object-create"));

        WebEdit.Reply calc = WebObjects.create(ctx, json("parent", CALC_DIR, "jevisClass", "Calculation", "name", "Neu"));
        long calcId = (Long) ((List<Map<String, Object>>) calc.body).get(0).get("id");
        assertEquals("0", env.latest(calcId, "Static Value"));
        assertEquals("0", env.latest(calcId, "All Zero Value"));

        env.add(500, "Einstellungen", "Settings", METER);
        assertEquals(WebObjects.CODE_CLASS_NOT_ALLOWED, code(() -> WebObjects.create(ctx, json("parent", METER, "jevisClass", "Settings", "name", "Noch eine"))));
        assertEquals(400, status(env, () -> WebObjects.create(ctx, json("parent", DATA_DIR, "jevisClass", "Data", "name", "X", "count", 100))));
        env.interactive = false;
        assertEquals(403, status(env, () -> WebObjects.create(ctx, json("parent", DATA_DIR, "jevisClass", "Data", "name", "X"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void createFromTemplate() throws Exception {
        WebEdit.Reply reply = WebObjects.create(ctx, json("parent", DATA_DIR, "jevisClass", "Data", "name", "Hauptzähler", "template", "electricCounter"));
        long data = (Long) ((List<Map<String, Object>>) reply.body).get(0).get("id");
        long clean = env.children(data).get(0);
        assertEquals("true", env.latest(clean, "Conversion to Differential"));
        assertEquals("true", env.latest(clean, "Value is a Quantity"));
        assertEquals("1.0", env.latest(clean, "Value Multiplier"));
        assertTrue(env.latest(clean, "Gap Filling Config").contains("Stufe 2"));
        WebObjects.validateJson("gapFilling", new com.fasterxml.jackson.databind.ObjectMapper().getNodeFactory().textNode(env.latest(clean, "Gap Filling Config")));
        assertNotNull(env.settings.get(clean + ":Value").getInputUnit());
        assertEquals(400, status(env, () -> WebObjects.create(ctx, json("parent", CALC_DIR, "jevisClass", "Calculation", "name", "X", "template", "electricCounter"))));
    }

    // ---------------------------------------------------------------- rename, move, delete, link

    @Test
    public void renameWithLocalNames() throws Exception {
        String version = WebObjects.objectVersion(env, env.object(METER));
        assertEquals(409, status(env, () -> WebObjects.rename(ctx, METER, json("name", "X", "version", "alt"))));
        WebObjects.rename(ctx, METER, json("name", "Hauptzähler", "version", version, "localNames", "{\"en\":\"Main meter\",\"de\":\"alt\",\"fr\":\"\"}"));
        JsonObject meter = env.object(METER);
        assertEquals("Hauptzähler", meter.getName());
        Map<String, String> names = WebObjects.localNames(meter);
        assertEquals("Hauptzähler", names.get("de"));
        assertEquals("Main meter", names.get("en"));
        assertFalse(names.containsKey("fr"));
        String v2 = WebObjects.objectVersion(env, meter);
        assertEquals(WebObjects.CODE_SYS_ADMIN, code(() -> WebObjects.rename(ctx, METER, json("name", "Y", "version", v2, "isPublic", true))));
    }

    @Test
    public void moveChecksSubtreeClassesAndRights() throws Exception {
        String version = WebObjects.objectVersion(env, env.object(DATA_DIR));
        assertEquals(WebObjects.CODE_INTO_ITSELF, code(() -> WebObjects.move(ctx, DATA_DIR, json("parent", METER, "version", version))));
        String meterVersion = WebObjects.objectVersion(env, env.object(METER));
        assertEquals(WebObjects.CODE_CLASS_NOT_ALLOWED, code(() -> WebObjects.move(ctx, METER, json("parent", CALC_DIR, "version", meterVersion))));
        env.add(15, "Zweite Messwerte", "Data Directory", ORG);
        env.rights(15, true, true, false, true);
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.move(ctx, METER, json("parent", 15, "version", meterVersion))));
        env.creatable.add(15L);
        assertEquals(409, status(env, () -> WebObjects.move(ctx, METER, json("parent", 15, "version", "alt"))));
        assertEquals(200, WebObjects.move(ctx, METER, json("parent", 15, "version", meterVersion)).status);
        assertEquals(Collections.singletonList(METER + "->15"), env.moves);
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("UPDATE_OBJECT move " + METER + ":Zähler 1 from " + DATA_DIR + " to 15")));

        /* an object of the recycle bin is restored */
        env.recycle(env.object(ALARM));
        assertEquals(200, WebObjects.move(ctx, ALARM, json("parent", 15)).status);
        assertNull(env.object(ALARM).getDeleteTS());
        assertEquals(Long.valueOf(15), env.parent(ALARM));
    }

    @Test
    public void deleteToRecycleBin() throws Exception {
        env.deletable.remove(THING);
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.delete(ctx, THING, null)));
        env.deletable.add(THING);
        assertEquals(409, status(env, () -> WebObjects.delete(ctx, THING, "alt")));
        assertEquals(204, WebObjects.delete(ctx, THING, WebObjects.objectVersion(env, env.object(THING))).status);
        assertNotNull(env.object(THING).getDeleteTS());
        assertTrue(env.log.contains("MARK_AS_DELETE_OBJECT " + THING + ":Ding|web:admin-object-delete"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void linkShowsTheTargetsAttributes() throws Exception {
        WebEdit.Reply reply = WebObjects.link(ctx, METER, json("parent", ORG));
        Map<String, Object> link = (Map<String, Object>) reply.body;
        long id = (Long) link.get("id");
        assertEquals("Link", env.object(id).getJevisClass());
        assertEquals(Long.valueOf(METER), env.links.get(id));
        assertEquals("Zähler 1", env.object(id).getName());

        Map<String, Object> form = WebObjects.object(ctx, id);
        assertEquals(METER, ((Map<String, Object>) form.get("attributesOf")).get("id"));
        assertNotNull(field(form, "Value"));
        WebObjects.setValue(ctx, id, "Period", json("value", "PT1H"));
        assertEquals("PT1H", env.latest(METER, "Period"));
    }

    @Test
    public void secretKeyFilesNeedWriteRight() throws Exception {
        long broker = 62, copies = 16;
        env.add(broker, "Broker", "MQTT Broker", ORG);
        env.rights(broker, true, true, true, true);
        WebObjects.uploadFile(ctx, broker, "Client Key", "2026-05-01T10:00:00", "client.key", new byte[]{1, 2});
        WebObjects.uploadFile(ctx, broker, "Client Certificate", "2026-05-01T10:00:00", "client.crt", new byte[]{3});
        assertEquals(2, WebObjects.file(ctx, broker, "Client Key", null).content.length);
        @SuppressWarnings("unchecked") Map<String, Object> key = (Map<String, Object>) field(WebObjects.object(ctx, broker), "Client Key").get("value");
        assertNotNull(key.get("url"));
        assertNull(key.get("locked"));

        /* read right only: the key is listed but not handed out, the certificate still is */
        env.writable.remove(broker);
        try {
            WebObjects.file(ctx, broker, "Client Key", null);
            fail("a secret key file needs write right");
        } catch (WebEdit.Stop stop) {
            assertEquals(403, stop.reply.status);
        }
        assertEquals(1, WebObjects.file(ctx, broker, "Client Certificate", null).content.length);
        @SuppressWarnings("unchecked") Map<String, Object> locked = (Map<String, Object>) field(WebObjects.object(ctx, broker), "Client Key").get("value");
        assertEquals("client.key", locked.get("fileName"));
        assertNull(locked.get("url"));
        assertEquals(Boolean.TRUE, locked.get("locked"));
        @SuppressWarnings("unchecked") List<Map<String, Object>> history = (List<Map<String, Object>>) WebObjects.samples(ctx, broker, "Client Key", null, null, 5).get("samples");
        assertNull(((Map<?, ?>) history.get(0).get("value")).get("url"));

        /* copy with values: the key stays behind, the certificate is copied */
        env.add(copies, "Kopien", "Organization", ORG);
        env.rights(copies, true, true, true, true);
        WebObjects.Job job = copy(broker, json("parent", copies, "name", "Broker 2", "recursive", true, "withValues", true));
        assertEquals("done", job.state);
        JsonObject copy = env.child(copies, "Broker 2");
        assertEquals(0, env.count(copy.getId(), "Client Key"));
        assertEquals(1, env.count(copy.getId(), "Client Certificate"));
        assertTrue(job.errors.stream().anyMatch(e -> e.contains("Client Key")));
    }

    // ---------------------------------------------------------------- copy

    private WebObjects.Job copy(long source, String body) throws Exception {
        WebObjects.Jobs jobs = new WebObjects.Jobs(Runnable::run);
        WebEdit.Reply reply = WebObjects.startCopy(ctx, jobs, () -> env, source, body);
        assertEquals(202, reply.status);
        String job = (String) ((Map<?, ?>) reply.body).get("job");
        return jobs.get(job, ME);
    }

    @Test
    public void copySubtreeWithValuesAndRemappedTargets() throws Exception {
        env.add(15, "Kopien", "Data Directory", ORG);
        env.rights(15, true, true, true, true);
        WebObjects.Job job = copy(METER, json("parent", 15, "name", "Zähler 2", "recursive", true, "withValues", true));
        assertEquals("done", job.state);
        assertTrue(job.errors.isEmpty());
        assertEquals(3, job.objects);
        assertEquals(job.total, job.samples);

        JsonObject meter = env.child(15, "Zähler 2");
        assertNotNull(meter);
        assertEquals(3, env.count(meter.getId(), "Value"));
        assertEquals("PT15M", env.settings.get(meter.getId() + ":Value").getInputSampleRate());
        JsonObject alarm = env.child(meter.getId(), "Grenzwert");
        assertEquals(meter.getId() + ":Value", env.latest(alarm.getId(), "Target"));
        assertEquals("Zähler 2", WebObjects.localNames(meter).get("de"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("web:admin-object-copy")));
    }

    @Test
    public void copyOptionsAndCalculationInputs() throws Exception {
        WebObjects.Job job = copy(CALC, json("parent", CALC_DIR, "recursive", true, "withValues", false, "count", 2));
        assertEquals("done", job.state);
        JsonObject first = env.child(CALC_DIR, "Summe 1");
        assertNotNull(env.child(CALC_DIR, "Summe 2"));
        assertEquals("#{a}*2", env.latest(first.getId(), "Expression"));
        JsonObject input = env.child(first.getId(), "a");
        /* the target lies outside the copied subtree: unchanged */
        assertEquals(CLEAN + ":Value", env.latest(input.getId(), "Input Data"));

        /* an input pointing into the copied subtree is remapped, unless switched off */
        env.add(15, "Kopien", "Data Directory", ORG);
        env.rights(15, true, true, true, true);
        env.add(16, "Rechnung", "Calculation", METER);
        env.add(17, "x", "Input", 16L);
        env.sample(17, "Input Data", new DateTime(2026, 1, 1, 0, 0), CLEAN + ":Value");
        copy(METER, json("parent", 15, "name", "A", "recursive", true));
        JsonObject a = env.child(15, "A");
        JsonObject calc = env.child(a.getId(), "Rechnung");
        JsonObject x = env.child(calc.getId(), "x");
        JsonObject clean = env.child(a.getId(), "Bereinigt");
        assertEquals(clean.getId() + ":Value", env.latest(x.getId(), "Input Data"));
        /* withValues off: no measured values, but the configuration */
        assertEquals(0, env.count(a.getId(), "Value"));
        assertEquals("PT15M", env.latest(a.getId(), "Period"));

        copy(METER, json("parent", 15, "name", "B", "recursive", true, "remapTargets", false, "withSettings", false));
        JsonObject b = env.child(15, "B");
        JsonObject bx = env.child(env.child(b.getId(), "Rechnung").getId(), "x");
        assertNull(env.latest(bx.getId(), "Input Data"));
        /* without the configuration only the class defaults */
        assertEquals("PT15M", env.latest(b.getId(), "Period"));
        assertEquals(1990, new DateTime(env.samples.get(b.getId() + ":Period").firstKey()).getYear());
    }

    @Test
    public void copyKeepsLinksAsLinks() throws Exception {
        env.add(15, "Kopien", "Data Directory", ORG);
        env.rights(15, true, true, true, true);
        copy(DATA_DIR, json("parent", 15, "name", "Messwerte Kopie", "recursive", true));
        JsonObject copyDir = env.child(15, "Messwerte Kopie");
        JsonObject link = env.child(copyDir.getId(), "Verweis");
        assertEquals("Link", link.getJevisClass());
        assertEquals(Long.valueOf(CALC), env.links.get(link.getId()));
        assertTrue(env.children(link.getId()).isEmpty());
    }

    @Test
    public void copyRules() throws Exception {
        assertEquals(WebObjects.CODE_INTO_ITSELF, code(() -> WebObjects.startCopy(ctx, new WebObjects.Jobs(Runnable::run), () -> env, DATA_DIR,
                json("parent", METER, "recursive", true))));
        assertEquals(WebObjects.CODE_CLASS_NOT_ALLOWED, code(() -> WebObjects.startCopy(ctx, new WebObjects.Jobs(Runnable::run), () -> env, METER,
                json("parent", CALC_DIR))));
        env.creatable.remove(DATA_DIR);
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.startCopy(ctx, new WebObjects.Jobs(Runnable::run), () -> env, METER,
                json("parent", DATA_DIR))));
        env.creatable.add(DATA_DIR);

        /* one running job per user; jobs of others are not visible */
        List<Runnable> queued = new ArrayList<>();
        WebObjects.Jobs jobs = new WebObjects.Jobs(queued::add);
        WebEdit.Reply first = WebObjects.startCopy(ctx, jobs, () -> env, METER, json("parent", DATA_DIR));
        assertEquals(WebObjects.CODE_JOB_RUNNING, code(() -> WebObjects.startCopy(ctx, jobs, () -> env, METER, json("parent", DATA_DIR))));
        String id = (String) ((Map<?, ?>) first.body).get("job");
        assertEquals(404, status(env, () -> WebEdit.Reply.ok(jobs.get(id, 999).json())));
        WebObjects.cancel(jobs, env, id);
        queued.get(0).run();
        assertEquals("cancelled", jobs.get(id, ME).state);
        assertEquals(0, jobs.get(id, ME).objects);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void linkToTheRecycleBinIsMarked() throws Exception {
        env.objects.get(CALC).setDeleteTS("2026-11-30");
        Map<String, Object> form = WebObjects.object(ctx, LINK);
        Map<String, Object> link = (Map<String, Object>) ((Map<String, Object>) form.get("object")).get("link");
        assertEquals(Boolean.TRUE, link.get("deleted"));
        assertEquals(CALC, link.get("id"));
        assertTrue(((List<?>) form.get("attributes")).isEmpty());
        assertNull(form.get("attributesOf"));

        env.objects.get(CALC).setDeleteTS(null);
        link = (Map<String, Object>) ((Map<String, Object>) WebObjects.object(ctx, LINK).get("object")).get("link");
        assertNull(link.get("deleted"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void inputsShowTheTargetsParentAndLabelledTypes() throws Exception {
        JsonI18nClass inputI18n = new JsonI18nClass();
        inputI18n.setJevisclass("Input");
        JsonI18nType type = new JsonI18nType();
        type.setType("Input Data Type");
        Map<String, Json18nEnum> enums = new LinkedHashMap<>();
        enums.put("PERIODIC", i18nEnum("Periodisch", 1));
        enums.put("STATIC", i18nEnum("Statisch", 2));
        type.setEnums(enums);
        inputI18n.setTypes(new ArrayList<>(Collections.singletonList(type)));
        env.i18n.add(inputI18n);
        ctx = new WebObjects.Ctx(env, "de");

        Map<String, Object> expression = (Map<String, Object>) field(WebObjects.object(ctx, CALC), "Expression").get("value");
        Map<String, Object> input = ((List<Map<String, Object>>) expression.get("inputs")).get(0);
        assertEquals("Bereinigt", input.get("targetName"));
        assertEquals("Zähler 1", input.get("targetParentName"));
        List<Map<String, Object>> types = (List<Map<String, Object>>) expression.get("inputTypes");
        assertEquals("PERIODIC", types.get(0).get("value"));
        assertEquals("Periodisch", types.get(0).get("label"));
        assertEquals("Statisch", types.get(1).get("label"));
        /* values without a label keep their name */
        assertTrue(types.stream().anyMatch(t -> "ASYNC".equals(t.get("value")) && "ASYNC".equals(t.get("label"))));

        /* the Input itself: a dynamic enum with the same labels */
        List<Map<String, Object>> options = (List<Map<String, Object>>) field(WebObjects.object(ctx, INPUT), "Input Data Type").get("options");
        assertEquals("Periodisch", options.get(0).get("label"));

        /* target fields name the target's parent too */
        List<Map<String, Object>> targets = (List<Map<String, Object>>) field(WebObjects.object(ctx, ALARM), "Target").get("target");
        assertEquals("Zähler 1", targets.get(0).get("name"));
        assertEquals("Messwerte", targets.get(0).get("parentName"));
    }

    @Test
    public void unitsAreStoredLikeTheControlCenter() throws Exception {
        List<Map<String, Object>> units = WebObjects.unitList();
        Map<String, Object> kwh = null;
        for (Map<String, Object> u : units) {
            assertNotNull(u.get("formula"));
            assertFalse(((String) u.get("prefix")).isEmpty());
            if ("kWh".equals(u.get("label"))) kwh = u;
        }
        assertNotNull(kwh);
        assertEquals("energy", kwh.get("group"));
        assertTrue(units.stream().anyMatch(u -> "°C".equals(u.get("label"))));
        assertTrue(units.stream().anyMatch(u -> "m³".equals(u.get("label"))));
        assertEquals("", units.get(0).get("label"));
        assertEquals("one", units.get(0).get("formula"));
        assertEquals("NONE", units.get(0).get("prefix"));

        /* an entry of the list is stored as sent; a known label becomes that entry */
        WebObjects.setSettings(ctx, METER, "Value", "{\"displayUnit\":{\"label\":\"kWh\",\"formula\":\"" + kwh.get("formula") + "\",\"prefix\":\"" + kwh.get("prefix") + "\"}}");
        JsonUnit display = env.settings.get(METER + ":Value").getDisplayUnit();
        assertEquals("kWh", display.getLabel());
        assertEquals(kwh.get("formula"), display.getFormula());
        WebObjects.setSettings(ctx, METER, "Value", "{\"inputUnit\":\"kWh\"}");
        assertEquals(kwh.get("formula"), env.settings.get(METER + ":Value").getInputUnit().getFormula());
        assertEquals(kwh.get("prefix"), env.settings.get(METER + ":Value").getInputUnit().getPrefix());
        /* no prefix is stored as NONE, never as "" */
        WebObjects.setSettings(ctx, METER, "Value", "{\"inputUnit\":{\"label\":\"x\",\"formula\":\"one\",\"prefix\":\"\"}}");
        assertEquals("NONE", env.settings.get(METER + ":Value").getInputUnit().getPrefix());
        WebObjects.setSettings(ctx, METER, "Value", "{\"inputUnit\":\"Fässer\"}");
        assertEquals("NONE", env.settings.get(METER + ":Value").getInputUnit().getPrefix());
        assertEquals("Fässer", env.settings.get(METER + ":Value").getInputUnit().getLabel());
    }

    @Test
    public void remapTargetStrings() {
        Map<Long, Long> ids = new HashMap<>();
        ids.put(20L, 120L);
        ids.put(21L, 121L);
        assertEquals("120:Value;121;99:Value", WebObjects.remapTargets("20:Value;21;99:Value", ids));
        assertEquals("abc", WebObjects.remapTargets("abc", ids));
        assertNull(WebObjects.parseTargets("1:a;x"));
        assertEquals(2, WebObjects.parseTargets("1:a;2").size());
    }

    @Test
    public void historyMarksEstimatedValues() throws Exception {
        env.samples.get(METER + ":Value").lastEntry().getValue().setNote("split(38,w)");
        @SuppressWarnings("unchecked") List<Map<String, Object>> history =
                (List<Map<String, Object>>) WebObjects.samples(ctx, METER, "Value", null, null, null).get("samples");
        @SuppressWarnings("unchecked") Map<String, Object> mark = (Map<String, Object>) history.get(0).get("mark");
        assertEquals(0.38, mark.get("est"));
        assertEquals(Collections.singletonList("split"), mark.get("kinds"));
        assertEquals("38 % aus Ablesungen verteilt (gewichtet)", mark.get("text"));
        assertEquals("split(38,w)", history.get(0).get("note"));
        assertFalse(history.get(1).containsKey("mark"));
    }

    // ---------------------------------------------------------------- finer site roles: settings with "Konfiguration"

    static final long ACCESS_GROUP = 80, DATA_GROUP = 81, CONFIG_GROUP = 82;

    /** the organisation uses areas, the meter belongs to "Daten"; the caller has Daten "Ansehen" and no write right */
    private AreaRulesTest.FakeLookup areaSite(org.jevis.commons.permission.SiteAreas.Level config) {
        AreaRulesTest.FakeLookup lookup = new AreaRulesTest.FakeLookup();
        lookup.add(ORG, "Musterwerk", "Organization", null);
        lookup.add(GROUP_DIR, "Gruppen", "Group Directory", ORG);
        lookup.add(ACCESS_GROUP, "Musterwerk – Zugang", "Group", GROUP_DIR);
        lookup.add(DATA_GROUP, "Musterwerk – Daten", "Group", GROUP_DIR);
        lookup.add(CONFIG_GROUP, "Musterwerk – Konfiguration", "Group", GROUP_DIR);
        lookup.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        lookup.add(METER, "Zähler 1", "Data", DATA_DIR);
        lookup.own(ORG, ACCESS_GROUP);
        lookup.own(METER, DATA_GROUP);
        lookup.memberships.put(DATA_GROUP, org.jevis.commons.permission.SiteAreas.Level.VIEW.mask);
        lookup.memberships.put(CONFIG_GROUP, config.mask);
        env.areaRules = new AreaRules(lookup);
        env.writable.remove(METER);
        env.deletable.remove(METER);
        return lookup;
    }

    @Test
    public void areaDirectoriesAreNotShownDeletable() throws Exception {
        areaSite(org.jevis.commons.permission.SiteAreas.Level.EDIT);
        env.deletable.add(DATA_DIR);
        Map<String, Object> dir = null;
        for (Map<String, Object> r : WebObjects.tree(ctx, ORG)) if (Long.valueOf(DATA_DIR).equals(r.get("id"))) dir = r;
        assertNotNull(dir);
        assertEquals(Boolean.FALSE, dir.get("canDelete"));
        assertEquals(Boolean.FALSE, WebObjects.object(ctx, DATA_DIR).get("canDelete"));
        /* without areas the object right counts */
        env.areaRules = null;
        assertEquals(Boolean.TRUE, WebObjects.object(ctx, DATA_DIR).get("canDelete"));
    }

    @Test
    public void configEditIsEnoughForTheSettingsOfARow() throws Exception {
        areaSite(org.jevis.commons.permission.SiteAreas.Level.EDIT);
        WebObjects.setValue(ctx, METER, "Period", json("value", "PT1H"));
        assertEquals("PT1H", env.latest(METER, "Period"));
        WebObjects.setSettings(ctx, METER, "Value", "{\"displaySampleRate\":\"PT1H\"}");
        assertEquals("PT1H", env.settings.get(METER + ":Value").getDisplaySampleRate());
        /* values stay with the write right */
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.setValue(ctx, METER, "Value", json("value", 1.5))));
        /* the form shows the settings editable, the values not */
        Map<String, Object> form = WebObjects.object(ctx, METER);
        assertEquals(Boolean.FALSE, field(form, "Period").get("readOnly"));
        assertEquals(Boolean.TRUE, field(form, "Value").get("readOnly"));
        /* deleting settings samples needs Konfiguration "Löschen" */
        String t = "2026-01-01T00:00:00+01:00";
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.deleteSamples(ctx, METER, "Period", t, null, null)));
        areaSite(org.jevis.commons.permission.SiteAreas.Level.DELETE);
        assertNull(code(() -> WebObjects.deleteSamples(ctx, METER, "Period", t, null, null)));
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.deleteSamples(ctx, METER, "Value", t, null, null)));
    }

    @Test
    public void settingsWithoutConfigNeedTheWriteRight() throws Exception {
        areaSite(org.jevis.commons.permission.SiteAreas.Level.VIEW);
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.setValue(ctx, METER, "Period", json("value", "PT1H"))));
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebObjects.setSettings(ctx, METER, "Value", "{\"displaySampleRate\":\"PT1H\"}")));
        assertEquals(Boolean.TRUE, field(WebObjects.object(ctx, METER), "Period").get("readOnly"));
    }
}
