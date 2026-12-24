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
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonClassRelationship;
import org.joda.time.DateTime;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.jevis.rest.web.FakeEditStore.ZONE;
import static org.jevis.rest.web.FakeEditStore.obj;
import static org.junit.Assert.*;

/**
 * Meters with several registers (R05): readings, exchange, rounds, route sheet, review, meter list, editing and the
 * candidates from the data source.
 */
public class WebMeterRegistersTest {

    private static final DateTime NOW = new DateTime(2026, 11, 13, 10, 30, 15, ZONE);
    private static final DateTime OLD = new DateTime(2026, 1, 1, 0, 0, ZONE);
    private static final DateTime D8 = new DateTime(2026, 11, 8, 0, 0, ZONE);
    private static final DateTime D9 = new DateTime(2026, 11, 9, 0, 0, ZONE);
    private static final DateTime D10 = new DateTime(2026, 11, 10, 0, 0, ZONE);
    private static final DateTime D11 = new DateTime(2026, 11, 11, 0, 0, ZONE);
    private static final String MI = "Measurement Instrument";
    private static final String EMI = "Electricity Measurement Instrument";
    private static final String REGISTER = WebMeterRegisters.CLASS_METER_REGISTER;
    private static final String MSCONS = "MSCONS Data Point";
    private static final String CSV = "CSV Data Point";
    private static final String ROUND = ResourceWebReadingRounds.CLASS_ROUND;

    /* organisation 1 > building 2 "Musterwerk" > directory 3 > meter 101 "Hauptzähler" (main row 201 "Strom HT",
       monthly counter) with the registers 301 "HT" (row 201), 302 "NT" (row 203, daily counter, 2 decimals),
       303 "Vorlauf" (row 204, temperature), 304 "Doppelt" (row 203 again: duplicate); meter 102 "Unterzähler" (row
       205) without registers; rows 207 "Strom Gesamt" and 208 "Nachbar HT" without meter */
    private static FakeEditStore store() {
        FakeEditStore store = new FakeEditStore();
        store.add(obj(1, "Musterfirma", ResourceWebNavigation.CLASS_ORGANIZATION, 0),
                obj(2, "Musterwerk", ResourceWebNavigation.CLASS_BUILDING, 1),
                obj(3, "Messstellen", ResourceWebRegisters.CLASS_MEASUREMENT_DIRECTORY, 2),
                obj(101, "Hauptzähler", EMI, 3),
                obj(102, "Unterzähler", EMI, 3),
                obj(10, "Daten", "Data Directory", 2),
                obj(201, "Strom HT", "Data", 10),
                obj(211, "Strom HT bereinigt", "Clean Data", 201),
                obj(203, "Strom NT", "Data", 10),
                obj(213, "Strom NT bereinigt", "Clean Data", 203),
                obj(204, "Vorlauf", "Data", 10),
                obj(205, "Unterzähler Strom", "Data", 10),
                obj(207, "Strom Gesamt", "Data", 10),
                obj(208, "Nachbar HT", "Data", 10),
                obj(301, "HT", REGISTER, 101),
                obj(302, "NT", REGISTER, 101),
                obj(303, "Vorlauf", REGISTER, 101),
                obj(304, "Doppelt", REGISTER, 101));
        Object[] meterTypes = {"Online ID", JEVisConstants.PrimitiveType.STRING, "Location", JEVisConstants.PrimitiveType.STRING,
                "Serial Number", JEVisConstants.PrimitiveType.STRING, "Meter Point", JEVisConstants.PrimitiveType.STRING,
                "Decimal Places", JEVisConstants.PrimitiveType.LONG};
        store.type(MI, null, meterTypes);
        store.type(EMI, MI, meterTypes);
        store.type("Data", null, "Value", JEVisConstants.PrimitiveType.DOUBLE, "Period", JEVisConstants.PrimitiveType.STRING);
        store.type("Clean Data", "Data", "Value", JEVisConstants.PrimitiveType.DOUBLE);
        store.type(REGISTER, null, WebMeterRegisters.ATTRIBUTE_CODE, JEVisConstants.PrimitiveType.STRING,
                WebMeterRegisters.ATTRIBUTE_TARGET, JEVisConstants.PrimitiveType.STRING,
                WebMeterRegisters.ATTRIBUTE_KIND, JEVisConstants.PrimitiveType.STRING,
                WebMeterRegisters.ATTRIBUTE_COUNTS, JEVisConstants.PrimitiveType.BOOLEAN,
                WebMeterRegisters.ATTRIBUTE_DECIMALS, JEVisConstants.PrimitiveType.LONG,
                WebMeterRegisters.ATTRIBUTE_REMARKS, JEVisConstants.PrimitiveType.STRING);
        JsonClassRelationship okParent = new JsonClassRelationship();
        okParent.setStart(REGISTER);
        okParent.setEnd(MI);
        okParent.setType(JEVisConstants.ClassRelationship.OK_PARENT);
        store.classMap.get(REGISTER).getRelationships().add(okParent);

        store.sample(101, "Online ID", OLD, "201:Value", null);
        store.sample(101, "Decimal Places", OLD, "1", null);
        store.sample(101, "Location", OLD, "Keller", null);
        store.sample(102, "Online ID", OLD, "205", null);
        store.sample(201, "Period", OLD, "P1M", null);
        store.sample(203, "Period", OLD, "P1D", null);
        store.sample(204, "Period", OLD, "P1D", null);
        store.sample(205, "Period", OLD, "P1M", null);
        store.sample(211, ResourceWebEditValues.ATTRIBUTE_DIFFERENTIAL, OLD, "true", null);
        store.sample(213, ResourceWebEditValues.ATTRIBUTE_DIFFERENTIAL, OLD, "true", null);
        register(store, 301, "201:Value", "1-0:1.8.1", "HT", null);
        register(store, 302, "203:Value", "1-0:1.8.2", "NT", "2");
        register(store, 303, "204:Value", null, "TEMPERATURE", null);
        register(store, 304, "203:Value", null, "OTHER", null);
        store.sample(201, "Value", D8, "100", null);
        store.sample(201, "Value", D9, "110", null);
        store.sample(201, "Value", D10, "120", null);
        store.sample(203, "Value", D8, "50", null);
        store.sample(203, "Value", D9, "55", null);
        store.sample(203, "Value", D10, "60", null);
        store.sample(204, "Value", D10, "45.5", null);
        store.sample(205, "Value", D10, "7", null);
        for (long id : new long[]{101, 201, 203, 205, 102}) store.write.add(id);
        store.create.add(101L);
        return store;
    }

    private static void register(FakeEditStore store, long id, String target, String code, String kind, String decimals) {
        store.sample(id, WebMeterRegisters.ATTRIBUTE_TARGET, OLD, target, null);
        if (code != null) store.sample(id, WebMeterRegisters.ATTRIBUTE_CODE, OLD, code, null);
        store.sample(id, WebMeterRegisters.ATTRIBUTE_KIND, OLD, kind, null);
        if (decimals != null) store.sample(id, WebMeterRegisters.ATTRIBUTE_DECIMALS, OLD, decimals, null);
    }

    private static ResourceWebRegisters.Translations translations(FakeEditStore store) {
        return new ResourceWebRegisters.Translations(Collections.emptyList(), "de", store.classes());
    }

    private static JsonNode readingsMeter(FakeEditStore store, long id) throws Exception {
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebReadings.list(s, translations(store), null, NOW));
        assertEquals(200, reply.status);
        for (JsonNode group : FakeEditStore.json(reply).get("groups")) {
            for (JsonNode meter : group.get("meters")) {
                if (meter.get("id").asLong() == id) return meter;
            }
        }
        fail("meter " + id + " not found");
        return null;
    }

    private static JsonNode meterRow(FakeEditStore store, long id) throws Exception {
        return FakeEditStore.MAPPER.valueToTree(ResourceWebEditRegisters.rowJson(store, translations(store),
                store.object(id), NOW.toLocalDate()));
    }

    // ---------------------------------------------------------------- GET /readings

    @Test
    public void meterWithoutRegistersIsUnchanged() throws Exception {
        FakeEditStore store = store();
        JsonNode meter = readingsMeter(store, 102);
        assertFalse(meter.has("registers"));
        assertEquals(205, meter.get("row").get("id").asLong());
        JsonNode row = meterRow(store, 102);
        assertFalse(row.has("meterRegisters"));
        assertFalse(row.has("exchangeRegisters"));
        assertFalse("no create right below the meter", row.get("canEditRegisters").asBoolean());
    }

    @Test
    public void readingsListTheRegistersInOrder() throws Exception {
        JsonNode meter = readingsMeter(store(), 101);
        assertEquals("the top level stays the main register", 201, meter.get("row").get("id").asLong());
        assertEquals(1, meter.get("row").get("decimals").asInt());
        JsonNode registers = meter.get("registers");
        assertEquals("the duplicate is left out", 3, registers.size());

        JsonNode ht = registers.get(0);
        assertEquals(301, ht.get("id").asLong());
        assertEquals("HT", ht.get("name").asText());
        assertEquals("1-0:1.8.1", ht.get("code").asText());
        assertEquals("HT", ht.get("kind").asText());
        assertTrue(ht.get("main").asBoolean());
        assertTrue(ht.get("read").asBoolean());
        assertTrue(ht.get("countsToConsumption").asBoolean());
        assertEquals(201, ht.get("row").get("id").asLong());
        assertEquals("OK", ht.get("due").asText());
        assertEquals(3, ht.get("readings").size());

        JsonNode nt = registers.get(1);
        assertEquals(302, nt.get("id").asLong());
        assertEquals("NT", nt.get("kind").asText());
        assertFalse(nt.get("main").asBoolean());
        assertTrue(nt.get("read").asBoolean());
        assertTrue(nt.get("countsToConsumption").asBoolean());
        assertEquals(203, nt.get("row").get("id").asLong());
        assertEquals("the register's decimal places", 2, nt.get("row").get("decimals").asInt());
        assertEquals("OVERDUE", nt.get("due").asText());
        assertFalse(nt.get("expected").isNull());
        assertTrue(nt.get("problem").isNull());

        JsonNode flow = registers.get(2);
        assertEquals("Vorlauf", flow.get("name").asText());
        assertEquals("TEMPERATURE", flow.get("kind").asText());
        assertFalse(flow.get("read").asBoolean());
        assertFalse(flow.get("countsToConsumption").asBoolean());
        assertEquals("NONE", flow.get("due").asText());
        assertTrue(flow.get("expected").isNull());
        assertTrue(flow.get("suggestedTimestamp").isNull());
        assertTrue(flow.get("problem").isNull());
        assertEquals(45.5, flow.get("readings").get(0).get("value").asDouble(), 0);
        assertEquals("the meter's decimal places", 1, flow.get("row").get("decimals").asInt());

        assertEquals("the most urgent due state of the read registers", "OVERDUE", meter.get("due").asText());
    }

    @Test
    public void mainRegisterWithoutOwnObject() throws Exception {
        FakeEditStore store = store();
        store.hidden.add(301L);
        JsonNode registers = readingsMeter(store, 101).get("registers");
        assertEquals(3, registers.size());
        JsonNode main = registers.get(0);
        assertTrue(main.get("id").isNull());
        assertTrue(main.get("main").asBoolean());
        assertEquals("Strom HT", main.get("name").asText());
        assertEquals("OTHER", main.get("kind").asText());
        assertTrue(main.get("code").isNull());
        assertFalse("HT/NT registers exist: the main register does not count", main.get("countsToConsumption").asBoolean());
    }

    @Test
    public void registerWithoutUsableRow() throws Exception {
        FakeEditStore store = store();
        store.add(obj(305, "Wirkleistung", REGISTER, 101), obj(206, "Berechnet", "Clean Data", 10));
        register(store, 305, "206:Value", null, "ENERGY", null);
        JsonNode registers = readingsMeter(store, 101).get("registers");
        JsonNode energy = registers.get(2);
        assertEquals("Wirkleistung", energy.get("name").asText());
        assertEquals(ResourceWebReadings.PROBLEM_NOT_MANUAL, energy.get("problem").asText());
        assertTrue(energy.get("row").isNull());
        assertEquals("NONE", energy.get("due").asText());
    }

    // ---------------------------------------------------------------- POST /readings/{meterId}

    private static WebEdit.Reply enter(FakeEditStore store, long meterId, String body) throws Exception {
        return WebEdit.call(store, s -> ResourceWebReadings.enter(s, meterId, body, "de", NOW));
    }

    @Test
    public void enterTheReadingOfARegister() throws Exception {
        FakeEditStore store = store();
        WebEdit.Reply reply = enter(store, 101, "{\"timestamp\":\"2026-11-12\",\"value\":71,\"row\":203,\"confirm\":true}");
        assertEquals(201, reply.status);
        assertEquals("71", store.at(203, "Value", new DateTime(2026, 11, 12, 0, 0, ZONE)).getValue());
        assertNull("nothing written to the main row", store.at(201, "Value", new DateTime(2026, 11, 12, 0, 0, ZONE)));
        assertTrue(store.logs.stream().anyMatch(l -> l.contains("203:Value|1|web:" + ResourceWebReadings.ACTION_ENTER)));

        /* the main row explicitly */
        assertEquals(201, enter(store, 101, "{\"timestamp\":\"2026-11-12\",\"value\":125,\"row\":201,\"confirm\":true}").status);

        assertEquals("not read by hand", 400, enter(store, 101, "{\"timestamp\":\"2026-11-12\",\"value\":40,\"row\":204}").status);
        assertEquals("not a register row", 400, enter(store, 101, "{\"timestamp\":\"2026-11-12\",\"value\":40,\"row\":207}").status);
        assertEquals("not a register row of a meter without registers", 400,
                enter(store, 102, "{\"timestamp\":\"2026-11-12\",\"value\":40,\"row\":203}").status);
        assertEquals(400, enter(store, 101, "{\"timestamp\":\"2026-11-12\",\"value\":40,\"row\":\"x\"}").status);

        store.write.remove(203L);
        assertEquals(403, enter(store, 101, "{\"timestamp\":\"2026-11-12\",\"value\":72,\"row\":203,\"confirm\":true}").status);
    }

    // ---------------------------------------------------------------- meter exchange

    private static WebEdit.Reply exchange(FakeEditStore store, String body) throws Exception {
        return WebEdit.call(store, s -> ResourceWebEditRegisters.exchange(s, 101, body, "de", NOW));
    }

    private static final DateTime EXCHANGE = new DateTime(2026, 11, 12, 12, 0, 0, ZONE);

    @Test
    public void exchangeWithRegisters() throws Exception {
        FakeEditStore store = store();
        WebEdit.Reply reply = exchange(store, "{\"timestamp\":\"2026-11-12T12:00:00\",\"oldReading\":121,\"newReading\":0,"
                + "\"registers\":[{\"row\":203,\"oldReading\":61,\"newReading\":0.5}]}");
        assertEquals(201, reply.status);
        JsonNode json = FakeEditStore.json(reply);
        assertEquals(201, json.get("rowId").asLong());
        assertEquals(203, json.get("registers").get(0).get("row").asLong());
        assertEquals(2, json.get("registers").get(0).get("samples").size());
        assertEquals("61", store.at(203, "Value", EXCHANGE.minusSeconds(1)).getValue());
        assertEquals(ResourceWebEditRegisters.NOTE_EXCHANGE, store.at(203, "Value", EXCHANGE.minusSeconds(1)).getNote());
        assertEquals("0.5", store.at(203, "Value", EXCHANGE).getValue());
        assertEquals("121", store.at(201, "Value", EXCHANGE.minusSeconds(1)).getValue());
        assertFalse("the temperature register is not exchanged", store.writes.stream().anyMatch(w -> w.startsWith("204/")));
    }

    @Test
    public void exchangeAsTheControlCenterSendsIt() throws Exception {
        FakeEditStore store = store();
        /* a read register whose row takes no manual values: its entry is ignored */
        store.add(obj(305, "Wirkleistung", REGISTER, 101), obj(206, "Berechnet", "Clean Data", 10));
        register(store, 305, "206:Value", null, "ENERGY", null);
        WebEdit.Reply reply = exchange(store, "{\"timestamp\":\"2026-11-12T12:00:00.000+01:00\",\"oldReading\":121,"
                + "\"newReading\":0,\"registers\":[{\"row\":203,\"oldReading\":61,\"newReading\":0},"
                + "{\"row\":206,\"oldReading\":5,\"newReading\":0}]}");
        assertEquals(201, reply.status);
        assertEquals(1, FakeEditStore.json(reply).get("registers").size());
        assertEquals("61", store.at(203, "Value", EXCHANGE.minusSeconds(1)).getValue());
        assertFalse(store.writes.stream().anyMatch(w -> w.startsWith("206/")));
    }

    @Test
    public void exchangeNeedsAllRegisters() throws Exception {
        FakeEditStore store = store();
        WebEdit.Reply reply = exchange(store, "{\"timestamp\":\"2026-11-12T12:00:00\",\"oldReading\":121,\"newReading\":0}");
        assertEquals(400, reply.status);
        assertEquals("Zählerstände für alle Zählwerke angeben", FakeEditStore.json(reply).get("messages").get(0).asText());
        assertEquals(400, exchange(store, "{\"timestamp\":\"2026-11-12T12:00:00\",\"oldReading\":121,\"newReading\":0,"
                + "\"registers\":[{\"row\":204,\"oldReading\":1,\"newReading\":0}]}").status);
        assertEquals(400, exchange(store, "{\"timestamp\":\"2026-11-12T12:00:00\",\"oldReading\":121,\"newReading\":0,"
                + "\"registers\":[{\"row\":203,\"oldReading\":-1,\"newReading\":0}]}").status);
        assertTrue(store.writes.isEmpty());

        /* the write right on every register row */
        store.write.remove(203L);
        assertEquals(403, exchange(store, "{\"timestamp\":\"2026-11-12T12:00:00\",\"oldReading\":121,\"newReading\":0,"
                + "\"registers\":[{\"row\":203,\"oldReading\":61,\"newReading\":0}]}").status);
        assertTrue(store.writes.isEmpty());
    }

    @Test
    public void exchangeWarningsPerRegister() throws Exception {
        FakeEditStore store = store();
        WebEdit.Reply reply = exchange(store, "{\"timestamp\":\"2026-11-12T12:00:00\",\"oldReading\":121,\"newReading\":0,"
                + "\"registers\":[{\"row\":203,\"oldReading\":50,\"newReading\":0}]}");
        assertEquals(409, reply.status);
        JsonNode warnings = FakeEditStore.json(reply).get("warnings");
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).asText(), warnings.get(0).asText().startsWith("NT: "));
        assertEquals(203, FakeEditStore.json(reply).get("registers").get(0).get("row").asLong());
        assertTrue(store.writes.isEmpty());
    }

    @Test
    public void exchangeIsRolledBack() throws Exception {
        FakeEditStore store = store();
        store.sample(201, "Value", EXCHANGE, "999", "vorher");
        store.failWritesOf.add("203/Value");
        try {
            exchange(store, "{\"timestamp\":\"2026-11-12T12:00:00\",\"oldReading\":121,\"newReading\":0,\"confirm\":true,"
                    + "\"reason\":\"Exchange\",\"registers\":[{\"row\":203,\"oldReading\":61,\"newReading\":0}]}");
            fail("the write error is thrown");
        } catch (IllegalStateException e) {
            /* expected */
        }
        assertNull("the main row's sample is removed again", store.at(201, "Value", EXCHANGE.minusSeconds(1)));
        assertEquals("the replaced sample is back", "999", store.at(201, "Value", EXCHANGE).getValue());
        assertEquals("vorher", store.at(201, "Value", EXCHANGE).getNote());
    }

    // ---------------------------------------------------------------- meter list

    @Test
    public void meterListWithRegisters() throws Exception {
        FakeEditStore store = store();
        JsonNode row = meterRow(store, 101);
        assertTrue(row.get("canEditRegisters").asBoolean());
        assertFalse("monthly main row: no load profile", row.get("loadProfile").asBoolean());
        JsonNode registers = row.get("meterRegisters");
        assertEquals("the duplicate is listed (flagged)", 4, registers.size());
        assertEquals("HT", registers.get(0).get("name").asText());
        assertTrue(registers.get(0).get("main").asBoolean());
        assertEquals(201, registers.get(0).get("row").get("id").asLong());
        assertEquals("kWh", registers.get(0).get("row").get("unit").asText());
        assertEquals(120, registers.get(0).get("last").get("value").asDouble(), 0);
        assertEquals(2, registers.get(1).get("decimals").asInt());
        assertFalse(registers.get(0).get("duplicate").asBoolean());
        JsonNode duplicate = registers.get(3);
        assertEquals("Doppelt", duplicate.get("name").asText());
        assertTrue(duplicate.get("duplicate").asBoolean());
        assertFalse(registers.get(0).get("version").asText().isEmpty());

        JsonNode exchange = row.get("exchangeRegisters");
        assertEquals(1, exchange.size());
        assertEquals(203, exchange.get(0).get("row").asLong());
        assertEquals("NT", exchange.get(0).get("name").asText());
        assertEquals(60, exchange.get(0).get("last").get("value").asDouble(), 0);

        /* create right without write right on the meter */
        store.write.remove(101L);
        assertFalse(meterRow(store, 101).get("canEditRegisters").asBoolean());
    }

    // ---------------------------------------------------------------- editing registers

    private static WebEdit.Reply create(FakeEditStore store, long meterId, String body) throws Exception {
        return WebEdit.call(store, s -> WebMeterRegisters.create(s, meterId, body, NOW));
    }

    private static WebEdit.Reply update(FakeEditStore store, long registerId, String body) throws Exception {
        return WebEdit.call(store, s -> WebMeterRegisters.update(s, 101, registerId, body, NOW));
    }

    @Test
    public void createRegister() throws Exception {
        FakeEditStore store = store();
        WebEdit.Reply reply = create(store, 101, "{\"name\":\"Gesamt\",\"code\":\"1-0:1.8.0\",\"kind\":\"TOTAL\","
                + "\"rowId\":207,\"decimals\":3,\"remarks\":\"Summenzählwerk\"}");
        assertEquals(201, reply.status);
        JsonNode json = FakeEditStore.json(reply);
        long id = json.get("id").asLong();
        assertEquals("Gesamt", json.get("name").asText());
        assertEquals("TOTAL", json.get("kind").asText());
        assertEquals(207, json.get("row").get("id").asLong());
        assertEquals(3, json.get("decimals").asInt());
        assertEquals("Summenzählwerk", json.get("remarks").asText());
        assertFalse("a total register does not count next to HT/NT", json.get("countsToConsumption").asBoolean());
        assertEquals(REGISTER, store.object(id).getJevisClass());
        assertEquals(101, store.object(id).getParent());
        assertEquals("207:Value", store.latest(id, WebMeterRegisters.ATTRIBUTE_TARGET).getValue());
        assertEquals("false", store.latest(id, WebMeterRegisters.ATTRIBUTE_COUNTS).getValue());
        assertTrue(store.logs.stream().anyMatch(l -> l.contains(id + ":Gesamt|web:" + WebMeterRegisters.ACTION_CREATE)));

        /* stored counting wins over the default */
        json = FakeEditStore.json(create(store, 101, "{\"name\":\"Blind\",\"kind\":\"OTHER\",\"countsToConsumption\":true}"));
        assertTrue(json.get("countsToConsumption").asBoolean());
        assertTrue(json.get("row").isNull());
    }

    @Test
    public void createRegisterValidation() throws Exception {
        FakeEditStore store = store();
        assertEquals(400, create(store, 101, "{\"kind\":\"HT\"}").status);
        assertEquals(400, create(store, 101, "{\"name\":\"X\",\"kind\":\"PEAK\"}").status);
        assertEquals(400, create(store, 101, "{\"name\":\"X\",\"decimals\":11}").status);
        assertEquals(400, create(store, 101, "{\"name\":\"X\",\"rowId\":3}").status);
        WebEdit.Reply reply = create(store, 101, "{\"name\":\"NT2\",\"rowId\":203}");
        assertEquals("the row already is a register's row", 400, reply.status);
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 129; i++) longName.append('x');
        assertEquals(400, create(store, 101, "{\"name\":\"" + longName + "\"}").status);
        assertEquals("no create right below the meter", 403, create(store, 102, "{\"name\":\"HT\"}").status);
        assertEquals(404, create(store, 999, "{\"name\":\"HT\"}").status);
        assertEquals(400, create(store, 101, "{\"name\":\"HT\"").status);
        assertTrue(store.writes.isEmpty());

        /* the main register without own object may get one */
        store.hidden.add(301L);
        store.add();
        assertEquals(201, create(store, 101, "{\"name\":\"Haupttarif\",\"kind\":\"HT\",\"rowId\":201}").status);
    }

    @Test
    public void updateRegister() throws Exception {
        FakeEditStore store = store();
        store.write.add(302L);
        String version = meterRow(store, 101).get("meterRegisters").get(1).get("version").asText();
        WebEdit.Reply conflict = update(store, 302, "{\"name\":\"NT\",\"kind\":\"NT\",\"rowId\":203,"
                + "\"version\":\"2025-01-01T00:00:00.000+01:00\"}");
        assertEquals(409, conflict.status);
        assertEquals("NT", FakeEditStore.json(conflict).get("name").asText());
        assertEquals(400, update(store, 302, "{\"name\":\"NT\",\"kind\":\"NT\"}").status);

        WebEdit.Reply reply = update(store, 302, "{\"name\":\"Niedertarif\",\"code\":\"1-0:1.8.2\",\"kind\":\"NT\","
                + "\"rowId\":203,\"decimals\":null,\"version\":\"" + version + "\"}");
        assertEquals(200, reply.status);
        assertTrue(store.renames.contains("302 Niedertarif"));
        assertEquals("", store.latest(302, WebMeterRegisters.ATTRIBUTE_DECIMALS).getValue());
        assertFalse("unchanged values are not written again",
                store.writes.stream().anyMatch(w -> w.startsWith("302/" + WebMeterRegisters.ATTRIBUTE_KIND)));
        assertTrue(store.logs.stream().anyMatch(l -> l.contains("web:" + WebMeterRegisters.ACTION_SAVE)));

        store.write.remove(302L);
        String current = FakeEditStore.json(reply).get("version").asText();
        assertEquals(403, update(store, 302, "{\"name\":\"NT\",\"kind\":\"NT\",\"version\":\"" + current + "\"}").status);
        assertEquals("not a register of this meter", 404, WebEdit.call(store, s -> WebMeterRegisters.update(s, 102, 302,
                "{\"name\":\"NT\",\"version\":\"none\"}", NOW)).status);
    }

    @Test
    public void deleteRegister() throws Exception {
        FakeEditStore store = store();
        String version = meterRow(store, 101).get("meterRegisters").get(1).get("version").asText();
        assertEquals("no delete right", 403, WebEdit.call(store, s -> WebMeterRegisters.delete(s, 101, 302, version)).status);
        store.delete.add(302L);
        assertEquals(409, WebEdit.call(store, s -> WebMeterRegisters.delete(s, 101, 302, "2025-01-01T00:00:00.000+01:00")).status);
        assertEquals(400, WebEdit.call(store, s -> WebMeterRegisters.delete(s, 101, 302, null)).status);
        assertEquals(204, WebEdit.call(store, s -> WebMeterRegisters.delete(s, 101, 302, version)).status);
        assertTrue(store.recycled.contains(302L));
        assertTrue(store.logs.stream().anyMatch(l -> l.contains("302:NT|web:" + WebMeterRegisters.ACTION_DELETE)));
        assertFalse("the data row is not touched", store.recycled.contains(203L));
        /* the duplicate now describes the NT row */
        JsonNode registers = readingsMeter(store, 101).get("registers");
        assertEquals("Doppelt", registers.get(2).get("name").asText());
    }

    // ---------------------------------------------------------------- rounds and route sheet

    private static void round(FakeEditStore store) {
        store.add(obj(7000, ResourceWebReadingRounds.CLASS_DIRECTORY, ResourceWebReadingRounds.CLASS_DIRECTORY, 2),
                obj(7001, "Monatsablesung", ROUND, 7000));
        store.sample(7001, ResourceWebReadingRounds.ATTRIBUTE_ENABLED, OLD, "true", null);
        store.sample(7001, ResourceWebReadingRounds.ATTRIBUTE_METERS, OLD, "[101]", null);
        store.sample(7001, ResourceWebReadingRounds.ATTRIBUTE_START_DATE, OLD, "2026-01-01", null);
        store.sample(7001, ResourceWebReadingRounds.ATTRIBUTE_PERIOD, OLD, "P1M", null);
        store.sample(7001, ResourceWebReadingRounds.ATTRIBUTE_LEAD_DAYS, OLD, "3", null);
    }

    private static boolean doneInRound(FakeEditStore store) throws Exception {
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebReadingRounds.readings(s, translations(store), 7001, NOW));
        assertEquals(200, reply.status);
        return FakeEditStore.json(reply).get("groups").get(0).get("meters").get(0).get("doneInRound").asBoolean();
    }

    @Test
    public void doneInRoundNeedsEveryReadRegister() throws Exception {
        FakeEditStore store = store();
        round(store);
        assertTrue(doneInRound(store));

        /* the NT register has no reading in the window of the round: not done (the temperature does not matter) */
        store.samples.get("203/Value").clear();
        store.sample(203, "Value", new DateTime(2026, 10, 1, 0, 0, ZONE), "40", null);
        assertFalse(doneInRound(store));

        /* also when the register cannot be read by the user (server-internal) */
        store.hidden.add(302L);
        store.add();
        assertFalse(doneInRound(store));
    }

    @Test
    public void routeSheetLinesPerRegister() throws Exception {
        FakeEditStore store = store();
        round(store);
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebReadingRounds.sheet(s, 7001, "de", null, "", NOW));
        assertEquals(200, reply.status);
        String text;
        try (PDDocument document = Loader.loadPDF(((ResourceWebReadingRounds.Pdf) reply.body).bytes)) {
            text = new PDFTextStripper().getText(document);
        }
        assertTrue(text, text.contains("1. Hauptzähler"));
        assertTrue(text, text.contains("NT (1-0:1.8.2)"));
        assertTrue(text, text.contains("60 kWh (10.11.2026)"));
        assertFalse("registers that are not read are not printed", text.contains("Vorlauf"));
        assertFalse(text.contains("Doppelt"));
    }

    @Test
    public void routeSheetPagesWithRegisters() throws Exception {
        RouteSheetPdf.Sheet sheet = new RouteSheetPdf.Sheet();
        sheet.roundName = "Monatsablesung";
        sheet.printed = "13.11.2026";
        for (int i = 1; i <= 12; i++) {
            RouteSheetPdf.Row row = new RouteSheetPdf.Row();
            row.position = i;
            row.name = "Zähler " + i;
            for (int r = 1; r <= 3; r++) {
                RouteSheetPdf.RegisterLine line = new RouteSheetPdf.RegisterLine();
                line.name = "Zählwerk " + i + "." + r;
                line.last = "1,0 kWh (02.10.2026)";
                row.registers.add(line);
            }
            sheet.rows.add(row);
        }
        String text;
        int pages;
        try (PDDocument document = Loader.loadPDF(RouteSheetPdf.render(sheet))) {
            pages = document.getNumberOfPages();
            text = new PDFTextStripper().getText(document);
        }
        assertTrue("12 blocks of 186 pt: three per page", pages >= 4);
        for (int i = 1; i <= 12; i++) {
            for (int r = 1; r <= 3; r++) assertTrue("register " + i + "." + r, text.contains("Zählwerk " + i + "." + r));
        }
        assertTrue(text.contains("Seite " + pages + " von " + pages));
    }

    // ---------------------------------------------------------------- review

    private static JsonNode reviewItems(FakeEditStore store) throws Exception {
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebReadingsReview.list(s, null, 365, NOW));
        assertEquals(200, reply.status);
        return FakeEditStore.json(reply).get("items");
    }

    @Test
    public void reviewPerRegister() throws Exception {
        FakeEditStore store = store();
        store.sample(203, "Value", D11, "40", null);
        store.sample(201, "Value", D11, "90", null);
        JsonNode items = reviewItems(store);
        List<Long> rows = new ArrayList<>();
        JsonNode nt = null;
        for (JsonNode item : items) {
            rows.add(item.get("row").get("id").asLong());
            if (item.get("row").get("id").asLong() == 203) nt = item;
            else assertFalse("no register for the main row", item.has("register"));
        }
        assertTrue(rows.toString(), rows.contains(201L));
        assertNotNull(rows.toString(), nt);
        assertEquals(302, nt.get("register").get("id").asLong());
        assertEquals("NT", nt.get("register").get("name").asText());
        assertEquals("1-0:1.8.2", nt.get("register").get("code").asText());
        assertEquals("NT", nt.get("register").get("kind").asText());
        assertEquals(101, nt.get("meterId").asLong());

        /* confirm the NT reading */
        store.add(obj(223, "Strom NT Notes", ResourceWebNotes.CLASS_DATA_NOTES, 203));
        store.write.add(223L);
        String body = "{\"timestamp\":\"2026-11-11T00:00:00.000+01:00\",\"action\":\"CONFIRM\",\"row\":203}";
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebReadingsReview.review(s, 101, body, "de", NOW));
        assertEquals(201, reply.status);
        assertTrue(store.at(223, "Value", D11).getValue().startsWith("Ablesung geprüft"));
        for (JsonNode item : reviewItems(store)) {
            assertFalse("confirmed", item.get("row").get("id").asLong() == 203
                    && item.get("timestamp").asText().startsWith("2026-11-11"));
        }

        String other = "{\"timestamp\":\"2026-11-11T00:00:00.000+01:00\",\"action\":\"CONFIRM\",\"row\":204}";
        assertEquals("not read by hand", 400, WebEdit.call(store, s -> ResourceWebReadingsReview.review(s, 101, other, "de", NOW)).status);
    }

    // ---------------------------------------------------------------- candidates

    /* data source 20 > MSCONS directory 22 > data points 401 (main row 201, DE000111|1-1:1.8.1), 402 (NT row 203:
       already a register), 403 (row 207, same market location, 1.8.0), 404 (row 208, other market location), 405 (CSV
       point in the same folder: other class); CSV directory 23 > points 501 (main row 205 of meter 102, Z7/3), 502
       (row 209, Z7/4), 503 (row 210, Z8/3) */
    private static FakeEditStore candidatesStore() {
        FakeEditStore store = store();
        store.add(obj(20, "Datenquelle", "MSCONS Server", 1),
                obj(22, "Datenpunkte", "MSCONS Data Point Directory", 20),
                obj(401, "1.8.1", MSCONS, 22),
                obj(402, "1.8.2", MSCONS, 22),
                obj(403, "1.8.0", MSCONS, 22),
                obj(404, "Nachbar 1.8.1", MSCONS, 22),
                obj(405, "CSV im Ordner", CSV, 22),
                obj(23, "CSV Punkte", "CSV Data Point Directory", 20),
                obj(501, "Z7 Wert 3", CSV, 23),
                obj(502, "Z7 Wert 4", CSV, 23),
                obj(503, "Z8 Wert 3", CSV, 23),
                obj(209, "Unterzähler Blind", "Data", 10),
                obj(210, "Fremdzähler", "Data", 10));
        store.type(MSCONS, null, "Messlokation", JEVisConstants.PrimitiveType.STRING, "Target", JEVisConstants.PrimitiveType.STRING);
        store.type(CSV, null, "Mapping Identifier", JEVisConstants.PrimitiveType.STRING,
                "Value Index", JEVisConstants.PrimitiveType.STRING, "Target", JEVisConstants.PrimitiveType.STRING);
        channel(store, 401, "Messlokation", "DE000111|1-1:1.8.1", "201:Value");
        channel(store, 402, "Messlokation", "DE000111|1-1:1.8.2", "203:Value");
        channel(store, 403, "Messlokation", "DE000111|1-1:1.8.0", "207:Value");
        channel(store, 404, "Messlokation", "DE000999|1-1:1.8.1", "208:Value");
        store.sample(405, "Mapping Identifier", OLD, "DE000111", null);
        store.sample(405, "Target", OLD, "209:Value", null);
        csv(store, 501, "Z7", "3", "205:Value");
        csv(store, 502, "Z7", "4", "209:Value");
        csv(store, 503, "Z8", "3", "210:Value");
        store.create.add(102L);
        return store;
    }

    private static void channel(FakeEditStore store, long id, String attribute, String value, String target) {
        store.sample(id, attribute, OLD, value, null);
        store.sample(id, "Target", OLD, target, null);
    }

    private static void csv(FakeEditStore store, long id, String mapping, String index, String target) {
        store.sample(id, "Mapping Identifier", OLD, mapping, null);
        store.sample(id, "Value Index", OLD, index, null);
        store.sample(id, "Target", OLD, target, null);
    }

    private static JsonNode candidates(FakeEditStore store, long meterId) throws Exception {
        WebEdit.Reply reply = WebEdit.call(store, s -> WebMeterRegisters.candidates(s, meterId));
        assertEquals(200, reply.status);
        return FakeEditStore.json(reply);
    }

    @Test
    public void candidatesFromMsconsSiblings() throws Exception {
        JsonNode json = candidates(candidatesStore(), 101);
        assertTrue(json.get("canCreate").asBoolean());
        JsonNode candidates = json.get("candidates");
        assertEquals(candidates.toString(), 2, candidates.size());
        JsonNode total = candidates.get(0);
        assertEquals("DEVICE", total.get("match").asText());
        assertEquals(403, total.get("channel").get("id").asLong());
        assertEquals("1.8.0", total.get("channel").get("name").asText());
        assertEquals(MSCONS, total.get("channel").get("className").asText());
        assertEquals(207, total.get("row").get("id").asLong());
        assertEquals("kWh", total.get("row").get("unit").asText());
        assertEquals("1-1:1.8.0", total.get("code").asText());
        assertEquals("TOTAL", total.get("kind").asText());
        assertEquals("Strom Gesamt", total.get("name").asText());
        assertFalse("a total next to HT/NT does not count", total.get("countsToConsumption").asBoolean());
        assertFalse(total.get("main").asBoolean());

        JsonNode neighbour = candidates.get(1);
        assertEquals("SOURCE", neighbour.get("match").asText());
        assertEquals(208, neighbour.get("row").get("id").asLong());
        assertEquals("HT", neighbour.get("kind").asText());
        assertEquals("HT", neighbour.get("name").asText());
    }

    @Test
    public void candidatesProposeTheMainRegister() throws Exception {
        FakeEditStore store = candidatesStore();
        store.hidden.add(301L);
        JsonNode candidates = candidates(store, 101).get("candidates");
        assertEquals(3, candidates.size());
        JsonNode main = candidates.get(0);
        assertTrue(main.get("main").asBoolean());
        assertEquals(401, main.get("channel").get("id").asLong());
        assertEquals(201, main.get("row").get("id").asLong());
        assertEquals("1-1:1.8.1", main.get("code").asText());
        assertEquals("HT", main.get("kind").asText());
        assertEquals("DEVICE", main.get("match").asText());
    }

    @Test
    public void candidatesFromCsvMappingIdentifier() throws Exception {
        FakeEditStore store = candidatesStore();
        JsonNode json = candidates(store, 102);
        JsonNode candidates = json.get("candidates");
        assertEquals(candidates.toString(), 3, candidates.size());
        assertTrue("the main register of a meter without registers", candidates.get(0).get("main").asBoolean());
        assertEquals(205, candidates.get(0).get("row").get("id").asLong());
        assertEquals("3", candidates.get(0).get("code").asText());
        assertEquals(502, candidates.get(1).get("channel").get("id").asLong());
        assertEquals("DEVICE", candidates.get(1).get("match").asText());
        assertEquals("4", candidates.get(1).get("code").asText());
        assertEquals("ENERGY", candidates.get(1).get("kind").asText());
        assertTrue(candidates.get(1).get("countsToConsumption").asBoolean());
        assertEquals(503, candidates.get(2).get("channel").get("id").asLong());
        assertEquals("SOURCE", candidates.get(2).get("match").asText());
        assertTrue(json.get("canCreate").asBoolean());

        store.hidden.add(502L);
        store.add();
        assertEquals("unreadable channels are not proposed", 2, candidates(store, 102).get("candidates").size());
        assertEquals(404, WebEdit.call(store, s -> WebMeterRegisters.candidates(s, 999)).status);
    }
}
