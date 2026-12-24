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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonObject;
import org.joda.time.DateTime;
import org.junit.Test;

import java.util.*;
import java.util.function.Predicate;

import static org.jevis.rest.web.FakeEditStore.ZONE;
import static org.jevis.rest.web.FakeEditStore.obj;
import static org.junit.Assert.*;

/**
 * Load profile figures (R15): meter list and monthly figures with the settings of the matching cost calculation.
 */
public class ResourceWebLoadFiguresTest {

    private static final DateTime NOW = new DateTime(2026, 2, 15, 12, 0, ZONE);
    private static final DateTime OLD = new DateTime(2025, 1, 1, 0, 0, ZONE);
    private static final String MI = "Measurement Instrument";
    private static final String EMI = ResourceWebLoadFigures.CLASS_ELECTRICITY_METER;
    private static final String REGISTER = WebMeterRegisters.CLASS_METER_REGISTER;
    private static final String CONFIGURATION = ResourceWebContracts.CLASS_CONFIGURATION;

    /* organisation 1 > building 2 > directory 3 > meters 101 "Hauptzähler" (row 201 PT15M kWh, clean 211, reactive
       register 301 -> row 202 kvarh, market location MALO-1), 102 "Monatszähler" (row 203 P1M), hidden 103 (row 201),
       104 "Ohne Recht" (hidden row 207), 105 "Nebenzähler" (row 205 PT1H kW, no configuration); configuration 50
       (market location "MALO-1; DE0001") with supplier 80 and grid operator 81 */
    private static final class Env implements ResourceWebLoadFigures.Env {
        final FakeEditStore store = new FakeEditStore();
        final ResourceWebContractsTest.TestStore contracts = new ResourceWebContractsTest.TestStore();
        final Map<Long, String> units = new HashMap<>();

        @Override
        public WebEdit.Store store() {
            return store;
        }

        @Override
        public ResourceWebContracts.Store contracts() {
            return contracts;
        }

        @Override
        public String unit(long rowId) {
            return units.get(rowId);
        }

        @Override
        public Predicate<java.time.LocalDate> holidays(JsonObject meter) {
            return d -> d.getMonthValue() == 1 && d.getDayOfMonth() == 1;
        }
    }

    private static Env env() {
        Env env = new Env();
        FakeEditStore store = env.store;
        store.add(obj(1, "Musterfirma", ResourceWebNavigation.CLASS_ORGANIZATION, 0),
                obj(2, "Musterwerk", ResourceWebNavigation.CLASS_BUILDING, 1),
                obj(3, "Messstellen", ResourceWebRegisters.CLASS_MEASUREMENT_DIRECTORY, 2),
                obj(101, "Hauptzähler", EMI, 3),
                obj(102, "Monatszähler", EMI, 3),
                obj(103, "Verborgen", EMI, 3),
                obj(104, "Ohne Recht", EMI, 3),
                obj(105, "Nebenzähler", EMI, 3),
                obj(10, "Daten", "Data Directory", 2),
                obj(201, "Strom Bezug", "Data", 10),
                obj(211, "Strom Bezug bereinigt", "Clean Data", 201),
                obj(202, "Blindarbeit", "Data", 10),
                obj(203, "Monatswerte", "Data", 10),
                obj(205, "Nebenzähler Leistung", "Data", 10),
                obj(207, "Verborgene Reihe", "Data", 10),
                obj(301, "Blindarbeit", REGISTER, 101),
                obj(40, "Abrechnung", "Accounting Configuration Directory", 2),
                obj(50, "Strom RLM", CONFIGURATION, 40),
                obj(80, "Lieferant", ResourceWebLoadFigures.CLASS_SUPPLIER, 2),
                obj(81, "Netzbetreiber", ResourceWebLoadFigures.CLASS_GRID_OPERATOR, 2));
        store.hidden.add(103L);
        store.hidden.add(207L);
        Object[] meterTypes = {"Online ID", JEVisConstants.PrimitiveType.STRING, "Market Location", JEVisConstants.PrimitiveType.STRING,
                "Meter Point", JEVisConstants.PrimitiveType.STRING, "Balancing Method", JEVisConstants.PrimitiveType.STRING};
        store.type(MI, null, meterTypes);
        store.type(EMI, MI, meterTypes);
        store.type("Data", null, "Value", JEVisConstants.PrimitiveType.DOUBLE, "Period", JEVisConstants.PrimitiveType.STRING);
        store.type("Clean Data", "Data", "Value", JEVisConstants.PrimitiveType.DOUBLE, "Period", JEVisConstants.PrimitiveType.STRING);
        store.type(REGISTER, null, WebMeterRegisters.ATTRIBUTE_TARGET, JEVisConstants.PrimitiveType.STRING,
                WebMeterRegisters.ATTRIBUTE_KIND, JEVisConstants.PrimitiveType.STRING,
                WebMeterRegisters.ATTRIBUTE_CODE, JEVisConstants.PrimitiveType.STRING);
        store.type(CONFIGURATION, null);
        store.type(ResourceWebLoadFigures.CLASS_SUPPLIER, null, "HT Times", JEVisConstants.PrimitiveType.STRING);
        store.type(ResourceWebLoadFigures.CLASS_GRID_OPERATOR, null);
        store.type(ResourceWebNavigation.CLASS_BUILDING, null);

        store.sample(101, "Online ID", OLD, "201:Value", null);
        store.sample(101, "Market Location", OLD, "MALO-1", null);
        store.sample(101, "Balancing Method", OLD, "RLM", null);
        store.sample(102, "Online ID", OLD, "203", null);
        store.sample(103, "Online ID", OLD, "201", null);
        store.sample(104, "Online ID", OLD, "207", null);
        store.sample(105, "Online ID", OLD, "205", null);
        store.sample(105, "Market Location", OLD, "MALO-9", null);
        store.sample(201, "Period", OLD, "PT15M", null);
        store.sample(211, "Period", OLD, "PT15M", null);
        store.sample(202, "Period", OLD, "PT15M", null);
        store.sample(203, "Period", OLD, "P1M", null);
        store.sample(205, "Period", OLD, "PT1H", null);
        store.sample(207, "Period", OLD, "PT15M", null);
        store.sample(301, WebMeterRegisters.ATTRIBUTE_TARGET, OLD, "202:Value", null);
        store.sample(301, WebMeterRegisters.ATTRIBUTE_KIND, OLD, "REACTIVE", null);
        store.sample(301, WebMeterRegisters.ATTRIBUTE_CODE, OLD, "1-1:3.8.0", null);
        env.units.put(211L, "kWh");
        env.units.put(201L, "kWh");
        env.units.put(202L, "kvarh");
        env.units.put(205L, "kW");

        store.sample(80, "HT Times", OLD, "Mo-Fr 06:00-22:00", null);
        store.sample(81, ResourceWebLoadFigures.ATTRIBUTE_HLZF, OLD, "Dez-Feb: Mo-Fr 11:00-13:00", null);
        store.sample(81, ResourceWebLoadFigures.ATTRIBUTE_FREE_SHARE, OLD, "40", null);
        store.sample(81, ResourceWebLoadFigures.ATTRIBUTE_PRICE, new DateTime(2026, 2, 1, 9, 0, ZONE), "1.5", null);
        env.contracts.file(50, "Template File", "configuration.json", "{\"selectedInputs\":["
                + "{\"objectClass\":\"Electricity Supply Contractor\",\"id\":\"in-1\",\"variableName\":\"times\",\"variableType\":\"STRING\",\"objectID\":80},"
                + "{\"objectClass\":\"Electricity Grid Operator\",\"id\":\"in-2\",\"variableName\":\"hlzf\",\"variableType\":\"STRING\",\"objectID\":81}],"
                + "\"linkedOutputs\":[],\"templateSelection\":60,\"marketLocationNumber\":\"MALO-1; DE0001\"}");

        DateTime from = new DateTime(2026, 1, 1, 0, 0, ZONE);
        DateTime spike = new DateTime(2026, 1, 14, 11, 15, ZONE);
        for (DateTime ts = from.plusMinutes(15); !ts.isAfter(NOW); ts = ts.plusMinutes(15)) {
            store.sample(211, "Value", ts, ts.equals(spike) ? "10" : "1", null);
            store.sample(202, "Value", ts, "0.6", null);
            if (ts.getMinuteOfHour() == 0) store.sample(205, "Value", ts, "8", null);
        }
        return env;
    }

    @SuppressWarnings("unchecked")
    private static <T> T get(Object map, String key) {
        return (T) ((Map<String, Object>) map).get(key);
    }

    private static int status(Env env, long id, Integer year) {
        try {
            ResourceWebLoadFigures.figuresJson(env, id, year, "de", NOW);
            return 200;
        } catch (ResourceWebLoadFigures.WebException e) {
            return e.status;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    public void listsLoadProfileMeters() throws Exception {
        Env env = env();
        List<Map<String, Object>> list = ResourceWebLoadFigures.listJson(env, 2L);
        assertEquals(2, list.size());
        Map<String, Object> main = list.get(0);
        assertEquals(101L, main.get("id"));
        assertEquals("MALO-1", main.get("marketLocation"));
        assertEquals("RLM", main.get("balancingMethod"));
        assertEquals((Object) 2L, get(main.get("site"), "id"));
        assertEquals((Object) 201L, get(main.get("active"), "id"));
        assertEquals("kWh", get(main.get("active"), "unit"));
        assertEquals("PT15M", get(main.get("active"), "period"));
        assertEquals((Object) 202L, get(main.get("reactive"), "id"));
        assertEquals("kvarh", get(main.get("reactive"), "unit"));
        assertEquals(105L, list.get(1).get("id"));
        assertNull(list.get(1).get("reactive"));
        assertEquals(2, ResourceWebLoadFigures.listJson(env, null).size());
        assertTrue(ResourceWebLoadFigures.listJson(env, 999L).isEmpty());
        assertTrue(ResourceWebLoadFigures.isLoadProfile(env.store, env.store.object(101)));
        assertFalse(ResourceWebLoadFigures.isLoadProfile(env.store, env.store.object(102)));
        assertFalse(ResourceWebLoadFigures.isLoadProfile(env.store, env.store.object(104)));
        new ObjectMapper().writeValueAsString(list);
    }

    @Test
    public void figuresWithTheSettingsOfTheConfiguration() throws Exception {
        Map<String, Object> answer = ResourceWebLoadFigures.figuresJson(env(), 101, 2026, "de", NOW);
        new ObjectMapper().writeValueAsString(answer);
        assertEquals(2026, answer.get("year"));
        assertEquals("Europe/Berlin", answer.get("zone"));
        Map<String, Object> units = get(answer, "units");
        assertEquals("kWh", units.get("energy"));
        assertEquals("kW", units.get("power"));
        assertEquals("kvarh", units.get("reactiveEnergy"));
        assertEquals("kvar", units.get("reactivePower"));
        Map<String, Object> settings = get(answer, "settings");
        assertEquals("configuration", settings.get("source"));
        assertEquals((Object) 50L, get(settings.get("configuration"), "id"));
        assertEquals("Mo-Fr 06:00-22:00", settings.get("htTimes"));
        assertEquals("Dez-Feb: Mo-Fr 11:00-13:00", settings.get("hlzf"));
        assertEquals(40d, settings.get("freeShare"));
        assertEquals(1.5, settings.get("price"));
        assertTrue(((List<?>) answer.get("warnings")).isEmpty());

        List<Map<String, Object>> months = get(answer, "months");
        assertEquals("January and the running February", 2, months.size());
        Map<String, Object> jan = months.get(0);
        assertEquals(1, jan.get("month"));
        assertEquals("2026-01-01T00:00:00.000+01:00", jan.get("from"));
        assertEquals(false, jan.get("running"));
        assertEquals(2985d, (double) jan.get("active"), 1e-9);
        assertEquals(40d, (double) get(jan.get("peak"), "value"), 1e-9);
        assertEquals("2026-01-14T11:00:00.000+01:00", get(jan.get("peak"), "at"));
        assertEquals(40d, (double) get(jan.get("peakHLZF"), "value"), 1e-9);
        assertEquals(4d, (double) get(jan.get("peakNT"), "value"), 1e-9);
        assertEquals(1785.6, (double) jan.get("reactive"), 1e-6);
        assertEquals(1194d, (double) jan.get("reactiveFree"), 1e-9);
        assertEquals(591.6, (double) jan.get("reactiveExcess"), 1e-6);
        assertNull("price valid from 1 February", jan.get("price"));
        assertNull(jan.get("reactiveCost"));
        assertEquals(2976, jan.get("intervals"));
        assertEquals(2976L, jan.get("expectedIntervals"));
        Map<String, Object> feb = months.get(1);
        assertEquals(true, feb.get("running"));
        assertEquals(1.5, feb.get("price"));
        assertEquals("1.5 ct/kvarh", (double) feb.get("reactiveExcess") * 0.015, (double) feb.get("reactiveCost"), 1e-9);
        Map<String, Object> total = get(answer, "total");
        assertEquals(0, total.get("month"));
        assertEquals(40d, (double) get(total.get("peak"), "value"), 1e-9);
    }

    @Test
    public void defaultsWithoutConfigurationAndReactiveRegister() throws Exception {
        Env env = env();
        Map<String, Object> answer = ResourceWebLoadFigures.figuresJson(env, 105, null, "en", NOW);
        assertEquals(2026, answer.get("year"));
        Map<String, Object> settings = get(answer, "settings");
        assertEquals("default", settings.get("source"));
        assertNull(settings.get("configuration"));
        assertEquals("Mo-Fr 06:00-22:00", settings.get("htTimes"));
        assertNull(settings.get("hlzf"));
        assertEquals(50d, settings.get("freeShare"));
        assertNull(settings.get("price"));
        List<String> types = new ArrayList<>();
        for (Map<String, Object> warning : ResourceWebLoadFiguresTest.<List<Map<String, Object>>>get(answer, "warnings")) {
            types.add((String) warning.get("type"));
        }
        assertEquals(Arrays.asList("NO_CONFIGURATION", "NO_REACTIVE"), types);
        Map<String, Object> units = get(answer, "units");
        assertEquals("kWh", units.get("energy"));
        assertEquals("kW", units.get("power"));
        assertNull(units.get("reactiveEnergy"));
        Map<String, Object> jan = ResourceWebLoadFiguresTest.<List<Map<String, Object>>>get(answer, "months").get(0);
        /* 744 hours of 8 kW */
        assertEquals(744 * 8d, (double) jan.get("active"), 1e-9);
        assertEquals(8d, (double) get(jan.get("peak"), "value"), 1e-9);
        assertNull(jan.get("reactive"));
        assertNull(jan.get("cosPhi"));
        assertNull(jan.get("peakHLZF"));

        env.units.put(205L, "m³");
        Map<String, Object> unknown = ResourceWebLoadFigures.figuresJson(env, 105, 2026, "de", NOW);
        boolean found = false;
        for (Map<String, Object> warning : ResourceWebLoadFiguresTest.<List<Map<String, Object>>>get(unknown, "warnings")) {
            found |= "UNIT_UNKNOWN".equals(warning.get("type"));
        }
        assertTrue(found);
    }

    @Test
    public void unreadableTimesAreWarned() throws Exception {
        Env env = env();
        env.store.sample(80, "HT Times", new DateTime(2026, 1, 2, 0, 0, ZONE), "irgendwann", null);
        Map<String, Object> answer = ResourceWebLoadFigures.figuresJson(env, 101, 2026, "de", NOW);
        assertEquals("TIMES_INVALID", ResourceWebLoadFiguresTest.<List<Map<String, Object>>>get(answer, "warnings").get(0).get("type"));
        assertEquals("Mo-Fr 06:00-22:00", get(answer.get("settings"), "htTimes"));
    }

    @Test
    public void errors() {
        Env env = env();
        assertEquals(404, status(env, 999, 2026));
        assertEquals("not a meter", 404, status(env, 3, 2026));
        assertEquals("monthly row", 404, status(env, 102, 2026));
        assertEquals(403, status(env, 103, 2026));
        assertEquals("row not readable", 403, status(env, 104, 2026));
        assertEquals(400, status(env, 101, 1999));
        assertEquals(200, status(env, 101, 2030));
    }
}
