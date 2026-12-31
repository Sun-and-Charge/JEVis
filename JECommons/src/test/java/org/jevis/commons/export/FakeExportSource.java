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

import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.SampleHistory;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * In-memory export source with a small neutral site "Musterwerk" (no customer data).
 */
class FakeExportSource implements ExportSource {

    static final DateTimeZone ZONE = DateTimeZone.forID("Europe/Berlin");
    static final DateTime DAY = new DateTime(2026, 11, 6, 0, 0, ZONE);
    static final String SECRET = "geheim-Passwort-123";

    final Map<Long, JsonObject> objects = new LinkedHashMap<>();
    final Map<Long, Long> parents = new HashMap<>();
    final Set<Long> unreadable = new HashSet<>();
    final Map<String, JsonJEVisClass> classes = new HashMap<>();
    final Map<Long, Map<String, JsonAttribute>> attributes = new HashMap<>();
    final Map<String, List<JsonSample>> samples = new HashMap<>();
    final Map<String, byte[]> files = new HashMap<>();
    final List<JsonRelationship> relationships = new ArrayList<>();
    final List<SampleHistory.Entry> corrections = new ArrayList<>();
    final List<JsonUserLogEntry> userLog = new ArrayList<>();
    /** tender point 14 */
    final List<org.jevis.commons.ws.sql.operation.DeviceCommand> deviceCommands = new ArrayList<>();

    FakeExportSource() {
        cls("Organization", null);
        cls("Building", null);
        cls("Directory", null);
        cls("Data Directory", "Directory");
        cls("Data", null, type("Value", 1, "Number with Unit"));
        cls("String Data", null);
        cls("Base Data", null);
        cls("Clean Data", "Data", type("Value is a Quantity", 4, "Check Box"));
        cls("Math Data", "Data");
        cls("Forecast Data", "Data");
        cls("Data Notes", null);
        cls("Calculation", null);
        cls("Input", null);
        cls("Output", null);
        cls("Measurement Instrument", null);
        cls("Electricity Measurement Instrument", "Measurement Instrument");
        cls("Meter Register", null);
        cls("Alarm Configuration", null);
        cls("Data Source", null, type("Password", 0, "Password"), type("Host", 0, "Text"));
        cls("User", null, type("Password", 7, "Password PBKDF2"));
        cls("Group", null);
        cls("Report", null);
        cls("Periodic Report", "Report");

        object(1, null, "Musterwerk", "Organization");
        object(2, 1L, "Daten", "Data Directory");
        object(3, 2L, "Strom", "Directory");
        object(4, 3L, "Strom - Gesamt", "Data");
        object(5, 4L, "Strom - Gesamt - Bereinigt", "Clean Data");
        object(6, 5L, "Notizen", "Data Notes");
        object(7, 3L, "Verborgen", "Data");
        object(8, 7L, "Lesbar darunter", "Data");
        object(9, 3L, "Rechenergebnis", "Data");
        object(10, 3L, "Mittelwert", "Math Data");
        object(11, 1L, "Berechnungen", "Directory");
        object(12, 11L, "Verdopplung", "Calculation");
        object(13, 12L, "a", "Input");
        object(14, 12L, "Ausgabe", "Output");
        object(15, 1L, "Zähler", "Directory");
        object(16, 15L, "Hauptzähler", "Electricity Measurement Instrument");
        object(17, 16L, "Bezug", "Meter Register");
        object(18, 1L, "Alarme", "Directory");
        object(19, 18L, "Grenzwert Strom", "Alarm Configuration");
        object(20, 1L, "Datenquelle", "Data Source");
        object(21, 1L, "Verwaltung", "Directory");
        object(22, 21L, "max", "User");
        object(23, 21L, "Musterwerk – Daten", "Group");
        object(24, 1L, "Berichte", "Directory");
        object(25, 24L, "Monatsbericht", "Periodic Report");
        object(26, 3L, "Im Papierkorb", "Data").setDeleteTS("2026-11-01T00:00:00.000Z");
        object(100, null, "Andere Organisation", "Organization");
        object(101, 100L, "Fremde Reihe", "Data");
        unreadable.add(7L);

        JsonI18n de = new JsonI18n();
        de.setKey("en");
        de.setValue("Data");
        objects.get(2L).setI18n(new ArrayList<>(Collections.singletonList(de)));

        for (int i = 0; i < 8; i++) {
            DateTime t = DAY.plusMinutes(15 * i);
            sample(4, "Value", t, String.valueOf(100 + i), i == 0 ? "Notiz;mit Semikolon" : "");
            sample(5, "Value", t, String.valueOf(1.5 * (i + 1)), "");
            sample(9, "Value", t, String.valueOf(2 * (100 + i)), "");
            sample(8, "Value", t, "7", "");
            sample(7, "Value", t, "99", "");
            sample(26, "Value", t, "5", "");
        }
        sample(10, "Value", DAY, "42.5", "");
        sample(101, "Value", DAY, "1", "");
        unit(4, "kWh");
        unit(5, "kWh");
        sample(5, "Value is a Quantity", DAY.minusDays(10), "true", "");
        sample(6, "Value", DAY.plusHours(1), "Zähler getauscht", "");
        sample(6, "Tag", DAY.plusHours(1), "Wartung", "");
        sample(6, "User", DAY.plusHours(1), "max", "");
        sample(12, "Expression", DAY.minusDays(10), "#{a}*2", "");
        sample(13, "Identifier", DAY.minusDays(10), "a", "");
        sample(13, "Input Data", DAY.minusDays(10), "4:Value", "");
        sample(14, "Output", DAY.minusDays(10), "9:Value", "");
        sample(16, "Device Number", DAY.minusDays(10), "Z-0001", "");
        sample(17, "Code", DAY.minusDays(10), "1.8.0", "");
        sample(17, "Kind", DAY.minusDays(10), "Bezug", "");
        sample(17, "Target", DAY.minusDays(10), "4", "");
        sample(20, "Password", DAY.minusDays(10), SECRET, "");
        sample(20, "Host", DAY.minusDays(10), "logger.example", "");
        sample(22, "Password", DAY.minusDays(10), SECRET, "");
        sample(22, "First Name", DAY.minusDays(10), "Max", "");

        String log = "[{\"attribute\":\"Value\",\"timeStamp\":\"" + DAY.plusMinutes(30) + "\",\"isValue\":812.5,"
                + "\"operator\":\">\",\"shouldBeValue\":700.0,\"object\":5,\"alarmType\":\"L1\",\"logValue\":1,\"tolerance\":5.0}]";
        fileSample(19, "Log File", DAY.plusHours(2), "alarm.json", log.getBytes(StandardCharsets.UTF_8));
        String key = "5|Value|" + DAY.plusMinutes(30).getMillis() + "|L1";
        sample(19, "Alarm Acknowledgements", DAY.plusHours(3), "{\"action\":\"ack\",\"alarms\":[\"" + key + "\"]}", "Checked by max");
        fileSample(25, "Last Report", DAY.plusHours(5), "Monatsbericht.xlsx", new byte[]{1, 2, 3, 4});

        rel(22, 23, JEVisConstants.ObjectRelationship.MEMBER_READ);
        rel(4, 23, JEVisConstants.ObjectRelationship.OWNER);
        rel(3, 23, JEVisConstants.ObjectRelationship.OWNER);

        SampleHistory.Entry e = new SampleHistory.Entry();
        e.id = 1;
        e.object = 4;
        e.attribute = "Value";
        e.timestamp = DAY.getMillis();
        e.kind = "UPDATE";
        e.oldValue = "99";
        e.newValue = "100";
        e.changedAt = DAY.plusDays(1).getMillis();
        e.userId = 22;
        e.userName = "max";
        e.reason = "Ablesefehler";
        e.source = "web:entry";
        corrections.add(e);

        userLog.add(log(1, 22, 4L, DAY.plusHours(1), "web:entry"));
        userLog.add(log(2, 999, 101L, DAY.plusHours(1), "fremd"));
        userLog.add(log(3, 999, null, DAY.plusHours(1), "fremd ohne Objekt"));
    }

    private static JsonUserLogEntry log(long id, long user, Long object, DateTime time, String details) {
        JsonUserLogEntry e = new JsonUserLogEntry();
        e.setId(id);
        e.setUserId(user);
        e.setUserName(user == 22 ? "max" : "other");
        e.setTimestamp(time.getMillis());
        e.setAction("UPDATE_ATTRIBUTE");
        e.setObjectId(object);
        e.setDetails(details);
        return e;
    }

    private static JsonType type(String name, int primitive, String gui) {
        JsonType t = new JsonType();
        t.setName(name);
        t.setPrimitiveType(primitive);
        t.setGuiType(gui);
        return t;
    }

    void cls(String name, String parent, JsonType... types) {
        JsonJEVisClass c = new JsonJEVisClass();
        c.setName(name);
        List<JsonClassRelationship> rels = new ArrayList<>();
        if (parent != null) {
            JsonClassRelationship r = new JsonClassRelationship();
            r.setStart(name);
            r.setEnd(parent);
            r.setType(0);
            rels.add(r);
        }
        c.setRelationships(rels);
        c.setTypes(new ArrayList<>(Arrays.asList(types)));
        classes.put(name, c);
    }

    JsonObject object(long id, Long parent, String name, String cls) {
        JsonObject o = new JsonObject();
        o.setId(id);
        o.setName(name);
        o.setJevisClass(cls);
        objects.put(id, o);
        if (parent != null) parents.put(id, parent);
        return o;
    }

    JsonAttribute attribute(long id, String name) {
        return attributes.computeIfAbsent(id, k -> new LinkedHashMap<>()).computeIfAbsent(name, n -> {
            JsonAttribute a = new JsonAttribute();
            a.setType(n);
            a.setObjectID(id);
            JsonType type = new ExportClasses(classes).type(objects.get(id).getJevisClass(), n);
            a.setPrimitiveType(type != null ? type.getPrimitiveType() : 0);
            return a;
        });
    }

    void sample(long id, String attribute, DateTime time, String value, String note) {
        JsonSample s = new JsonSample();
        s.setTs(JsonFactory.sampleDTF.print(time.withZone(DateTimeZone.UTC)));
        s.setValue(value);
        s.setNote(note);
        samples.computeIfAbsent(id + ":" + attribute, k -> new ArrayList<>()).add(s);
        JsonAttribute a = attribute(id, attribute);
        a.setLatestValue(s);
        a.setSampleCount(a.getSampleCount() + 1);
    }

    void fileSample(long id, String attribute, DateTime time, String name, byte[] content) {
        sample(id, attribute, time, name, "");
        attribute(id, attribute).setPrimitiveType(JEVisConstants.PrimitiveType.FILE);
        files.put(id + ":" + attribute + ":" + time.getMillis(), content);
    }

    private void unit(long id, String label) {
        JsonUnit unit = new JsonUnit();
        unit.setLabel(label);
        unit.setFormula(label);
        unit.setPrefix("");
        attribute(id, "Value").setInputUnit(unit);
        attribute(id, "Value").setDisplayUnit(unit);
    }

    void rel(long from, long to, int type) {
        JsonRelationship r = new JsonRelationship();
        r.setFrom(from);
        r.setTo(to);
        r.setType(type);
        relationships.add(r);
    }

    @Override
    public JsonObject object(long id) {
        return objects.get(id);
    }

    @Override
    public boolean canRead(JsonObject object) {
        return object != null && !unreadable.contains(object.getId());
    }

    @Override
    public Long parent(long id) {
        return parents.get(id);
    }

    @Override
    public List<Long> children(long id) {
        List<Long> result = new ArrayList<>();
        for (Map.Entry<Long, Long> e : parents.entrySet()) if (e.getValue() == id) result.add(e.getKey());
        return result;
    }

    @Override
    public Map<String, JsonJEVisClass> classes() {
        return classes;
    }

    @Override
    public List<JsonAttribute> attributes(long id) {
        return new ArrayList<>(attributes.getOrDefault(id, Collections.emptyMap()).values());
    }

    @Override
    public List<JsonSample> samples(long id, String attribute, DateTime from, DateTime until) {
        List<JsonSample> result = new ArrayList<>();
        for (JsonSample s : samples.getOrDefault(id + ":" + attribute, Collections.emptyList())) {
            long t = JsonFactory.sampleDTF.parseDateTime(s.getTs()).getMillis();
            if (from != null && t < from.getMillis()) continue;
            if (until != null && t > until.getMillis()) continue;
            result.add(s);
        }
        return result;
    }

    @Override
    public byte[] file(long id, String attribute, JsonSample sample) {
        return files.get(id + ":" + attribute + ":" + JsonFactory.sampleDTF.parseDateTime(sample.getTs()).getMillis());
    }

    @Override
    public List<JsonRelationship> relationships(long id) {
        List<JsonRelationship> result = new ArrayList<>();
        for (JsonRelationship r : relationships) if (r.getFrom() == id || r.getTo() == id) result.add(r);
        return result;
    }

    @Override
    public List<SampleHistory.Entry> corrections(Collection<Long> rows, long changedFrom, long changedUntil) {
        List<SampleHistory.Entry> result = new ArrayList<>();
        for (SampleHistory.Entry e : corrections) {
            if (rows.contains(e.object) && e.changedAt >= changedFrom && e.changedAt <= changedUntil) result.add(e);
        }
        return result;
    }

    @Override
    public List<org.jevis.commons.ws.sql.operation.DeviceCommand> deviceCommands(Collection<Long> objects, long from, long until) {
        List<org.jevis.commons.ws.sql.operation.DeviceCommand> result = new ArrayList<>();
        for (org.jevis.commons.ws.sql.operation.DeviceCommand c : deviceCommands) {
            boolean match = objects.contains(c.writePoint) || (c.site != null && objects.contains(c.site));
            if (match && c.requestedAt >= from && c.requestedAt <= until) result.add(c);
        }
        return result;
    }

    @Override
    public void userLog(long from, long until, UserLogSink sink) throws Exception {
        for (JsonUserLogEntry e : userLog) if (e.getTimestamp() >= from && e.getTimestamp() <= until) sink.accept(e);
    }
}
