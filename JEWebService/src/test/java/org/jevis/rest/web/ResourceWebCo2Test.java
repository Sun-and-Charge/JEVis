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
import org.jevis.api.JEVisConstants.ClassRelationship;
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonType;
import org.jevis.commons.ws.json.JsonUnit;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.WebObjectsTest.*;
import static org.junit.Assert.*;

/** R17 CO₂ factor table, wizard and "Zählt zur Summe" (docs/CO2-TARGETS.md); neutral test data. */
public class ResourceWebCo2Test {

    static final long ROOT = 1, ORG = 10, DATA_DIR = 11, BASE_DIR = 12, BUILDING = 20;
    static final long MAIN = 30, MAIN_CLEAN = 31, SUB = 32, SUB_CLEAN = 33, GAS = 34, GAS_CLEAN = 35;
    static final long WATER = 36, WATER_CLEAN = 37, HEAT = 38, HEAT_CLEAN = 39, NOMED = 40, NOMED_CLEAN = 41;
    static final long BY_METER = 42, BY_METER_CLEAN = 43;
    static final long F_POWER = 50, F_POWER_2 = 51, F_GAS = 52, METER = 60, PLAN = 70;
    static final ObjectMapper MAPPER = new ObjectMapper();

    WebObjectsTest.Fake env;
    WebObjects.Ctx ctx;
    DateTimeZone zone;

    static DateTime day(DateTimeZone zone, int year, int month, int day) {
        return new DateTime(year, month, day, 0, 0, zone);
    }

    static JsonType[] rowTypes(String cls) {
        return new JsonType[]{
                type(cls, "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type(cls, "Period", PrimitiveType.STRING, "Period", 1),
                type(cls, "Medium", PrimitiveType.STRING, "Dynamic Enum", 2),
                type(cls, "Value is a Quantity", PrimitiveType.BOOLEAN, "Check Box", 5),
                type(cls, "Emission Factor", PrimitiveType.STRING, "Object Target", 23),
                type(cls, "Counts to Total", PrimitiveType.BOOLEAN, "Check Box", 24),
                type(cls, "Targets", PrimitiveType.STRING, "Text Area", 25)};
    }

    /** the classes and objects of the R17 tests: a site with meters, factors and an action plan */
    static WebObjectsTest.Fake fixture() {
        WebObjectsTest.Fake env = new WebObjectsTest.Fake();
        DateTimeZone zone = DateTimeZone.getDefault();
        for (String c : Arrays.asList("System", "Directory", "Organization", "Building", "Data Directory",
                "Calculation Directory", "Base Data Directory", "Measurement Instrument")) {
            cls(env, c, false);
        }
        cls(env, "Data", false, rowTypes("Data"));
        List<JsonType> cleanTypes = new ArrayList<>(Arrays.asList(rowTypes("Clean Data")));
        cleanTypes.add(type("Clean Data", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 3));
        cleanTypes.add(type("Clean Data", "Conversion to Differential", PrimitiveType.BOOLEAN, "Check Box", 6));
        cleanTypes.add(type("Clean Data", "Period Alignment", PrimitiveType.BOOLEAN, "Check Box", 8));
        cls(env, "Clean Data", false, cleanTypes.toArray(new JsonType[0]));
        cls(env, "Emission Factor", false,
                type("Emission Factor", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Emission Factor", "Medium", PrimitiveType.STRING, "Dynamic Enum", 2),
                type("Emission Factor", "Source", PrimitiveType.STRING, "Text", 4),
                type("Emission Factor", "Value is a Quantity", PrimitiveType.BOOLEAN, "Check Box", 5),
                type("Emission Factor", "Conversion to Differential", PrimitiveType.BOOLEAN, "Check Box", 7));
        cls(env, "Calculation", false,
                type("Calculation", "Expression", PrimitiveType.STRING, "Text", 0),
                type("Calculation", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 1),
                type("Calculation", "Static Value", PrimitiveType.DOUBLE, "Number", 2),
                type("Calculation", "All Zero Value", PrimitiveType.DOUBLE, "Number", 3));
        cls(env, "Input", false,
                type("Input", "Identifier", PrimitiveType.STRING, "Text", 0),
                type("Input", "Input Data", PrimitiveType.STRING, "Attribute Target", 1),
                type("Input", "Input Data Type", PrimitiveType.STRING, "Dynamic Enum", 2));
        cls(env, "Output", false, type("Output", "Output", PrimitiveType.STRING, "Attribute Target", 0));
        cls(env, "Electricity Measurement Instrument", false,
                type("Electricity Measurement Instrument", "Online ID", PrimitiveType.STRING, "Object Target", 0));
        cls(env, "Action Plan v2", false, type("Action Plan v2", "Custom Medium", PrimitiveType.STRING, "Text", 0));
        for (String dir : Arrays.asList("Data Directory", "Calculation Directory", "Base Data Directory")) {
            classRel(env, dir, "Directory", ClassRelationship.INHERIT);
            classRel(env, dir, "Organization", ClassRelationship.OK_PARENT);
            classRel(env, dir, "Building", ClassRelationship.OK_PARENT);
            classRel(env, dir, dir, ClassRelationship.OK_PARENT);
        }
        classRel(env, "Clean Data", "Data", ClassRelationship.INHERIT);
        classRel(env, "Emission Factor", "Data", ClassRelationship.INHERIT);
        classRel(env, "Electricity Measurement Instrument", "Measurement Instrument", ClassRelationship.INHERIT);
        classRel(env, "Data", "Data Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Clean Data", "Data", ClassRelationship.OK_PARENT);
        classRel(env, "Emission Factor", "Base Data Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Calculation", "Calculation Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Input", "Calculation", ClassRelationship.OK_PARENT);
        classRel(env, "Output", "Calculation", ClassRelationship.OK_PARENT);

        env.add(ROOT, "System", "System", null);
        env.add(ORG, "Musterwerk", "Organization", ROOT);
        env.add(DATA_DIR, "Daten", "Data Directory", ORG);
        env.add(BASE_DIR, "Stammdaten", "Base Data Directory", ORG);
        env.add(BUILDING, "Halle 1", "Building", ORG);
        row(env, MAIN, MAIN_CLEAN, "Hauptzähler Strom", DATA_DIR, "ELECTRICITY", "kWh", true);
        row(env, SUB, SUB_CLEAN, "Unterzähler Strom", MAIN, "ELECTRICITY", "kWh", true);
        row(env, GAS, GAS_CLEAN, "Gas", DATA_DIR, "GAS", "MWh", true);
        row(env, WATER, WATER_CLEAN, "Wasser", DATA_DIR, "WATER", "m³", false);
        row(env, HEAT, HEAT_CLEAN, "Wärme", DATA_DIR, "HEAT", "kWh", false);
        row(env, NOMED, NOMED_CLEAN, "Ohne Medium", DATA_DIR, null, "kWh", false);
        row(env, BY_METER, BY_METER_CLEAN, "Zähler über ID", DATA_DIR, null, "kWh", false);
        env.add(METER, "Stromzähler", "Electricity Measurement Instrument", BUILDING);
        env.sample(METER, "Online ID", day(zone, 2020, 1, 1), BY_METER + ":Value");

        factor(env, F_POWER, "Strom UBA", "ELECTRICITY", "g/kWh", day(zone, 2025, 1, 1), "400", day(zone, 2026, 1, 1), "380");
        factor(env, F_POWER_2, "Strom alt", "ELECTRICITY", "g/kWh", day(zone, 2025, 1, 1), "999");
        factor(env, F_GAS, "Erdgas", "GAS", "kg/kWh", day(zone, 2025, 1, 1), "0.201");
        env.sample(F_POWER, "Source", day(zone, 2025, 1, 1), "UBA Strommix 2025");

        env.add(PLAN, "Aktionsplan", "Action Plan v2", ORG);
        env.sample(PLAN, "Custom Medium", day(zone, 2025, 1, 1),
                "[{\"id\":\"1\",\"name\":\"Strom\",\"co2\":0.5},{\"id\":\"2\",\"name\":\"Fernwärme\",\"co2\":0.2},"
                        + "{\"id\":\"3\",\"name\":\"Holz\",\"co2\":0.1},{\"id\":\"4\",\"name\":\"Prozessgas\",\"co2\":0.3,\"dataMedium\":\"GAS\"}]");
        for (JsonObject object : new ArrayList<>(env.objects.values())) env.rights(object.getId(), true, true, true, true);
        return env;
    }

    static void row(WebObjectsTest.Fake env, long data, long clean, String name, long parent, String medium, String unit, boolean counts) {
        DateTime start = day(DateTimeZone.getDefault(), 2020, 1, 1);
        env.add(data, name, "Data", parent);
        env.add(clean, "Bereinigte Daten", "Clean Data", data);
        if (medium != null) env.sample(data, "Medium", start, medium);
        if (counts) env.sample(data, "Counts to Total", start, "true");
        env.sample(clean, "Value is a Quantity", start, "true");
        env.sample(clean, "Period", start, "PT15M");
        unit(env, data, unit);
        unit(env, clean, unit);
    }

    static void unit(WebObjectsTest.Fake env, long id, String label) {
        JsonAttribute a = new JsonAttribute();
        a.setType("Value");
        JsonUnit unit = new JsonUnit();
        unit.setLabel(label);
        a.setInputUnit(unit);
        a.setDisplayUnit(unit);
        a.setInputSampleRate("PT15M");
        a.setDisplaySampleRate("PT15M");
        env.settings.put(id + ":Value", a);
    }

    static void factor(WebObjectsTest.Fake env, long id, String name, String medium, String unit, Object... tsAndValue) {
        env.add(id, name, "Emission Factor", BASE_DIR);
        env.sample(id, "Medium", day(DateTimeZone.getDefault(), 2020, 1, 1), medium);
        for (int i = 0; i + 1 < tsAndValue.length; i += 2) env.sample(id, "Value", (DateTime) tsAndValue[i], (String) tsAndValue[i + 1]);
        unit(env, id, unit);
    }

    static JsonNode json(Object value) {
        return MAPPER.valueToTree(value);
    }

    static JsonNode body(WebEdit.Reply reply) {
        return json(reply.body);
    }

    static WebEdit.Reply call(WebEdit.Action action) throws Exception {
        return WebEdit.call(null, action);
    }

    static JsonNode rowOf(JsonNode site, long id) {
        for (JsonNode row : site.get("rows")) {
            if (row.get("id").asLong() == id) return row;
        }
        return null;
    }

    static JsonObject childOfClass(WebObjectsTest.Fake env, long parent, String cls) {
        for (Long child : env.children(parent)) {
            if (cls.equals(env.object(child).getJevisClass())) return env.object(child);
        }
        return null;
    }

    @Before
    public void setUp() {
        env = fixture();
        zone = DateTimeZone.getDefault();
        ctx = new WebObjects.Ctx(env, "de");
    }

    // ---------------------------------------------------------------- reading

    @Test
    public void sites() throws Exception {
        JsonNode sites = json(ResourceWebCo2.sites(ctx));
        assertEquals(2, sites.size());
        /* in tree order: the site before the hall below it */
        assertEquals("Musterwerk", sites.get(0).get("name").asText());
        assertEquals("Halle 1", sites.get(1).get("name").asText());
        assertEquals(3, sites.get(0).get("factors").asInt());
        assertEquals(0, sites.get(0).get("co2Rows").asInt());
        env.unreadable.add(BUILDING);
        assertEquals(1, json(ResourceWebCo2.sites(ctx)).size());
    }

    @Test
    public void siteDetail() throws Exception {
        JsonNode site = json(ResourceWebCo2.site(ctx, ORG));
        assertEquals("Musterwerk", site.get("site").get("name").asText());
        JsonNode factors = site.get("factors");
        assertEquals(3, factors.size());
        assertEquals("UBA Strommix 2025", factors.get(0).get("source").asText());
        assertEquals(2, factors.get(0).get("values").size());
        assertEquals("2025-01-01", factors.get(0).get("values").get(0).get("validFrom").asText());
        assertFalse(factors.get(0).get("conflict").asBoolean());
        assertTrue("second factor of the medium", factors.get(1).get("conflict").asBoolean());
        assertEquals("kg/kWh converted to g/kWh", 201d, factors.get(2).get("values").get(0).get("value").asDouble(), 1e-9);

        assertEquals("all quantity rows", 7, site.get("rows").size());
        JsonNode main = rowOf(site, MAIN_CLEAN);
        assertEquals(MAIN, main.get("dataId").asLong());
        assertEquals("Hauptzähler Strom", main.get("name").asText());
        assertEquals("ELECTRICITY", main.get("medium").asText());
        assertTrue(main.get("countsToTotal").asBoolean());
        assertEquals(F_POWER, main.get("factorId").asLong());
        assertEquals("SITE_TABLE", main.get("factorReason").asText());
        assertEquals("MISSING", main.get("status").asText());
        assertTrue("nested with the sub meter", main.get("nested").asBoolean());
        assertTrue(rowOf(site, SUB_CLEAN).get("nested").asBoolean());
        assertFalse(rowOf(site, GAS_CLEAN).get("nested").asBoolean());
        assertEquals(1000d, rowOf(site, GAS_CLEAN).get("kwhFactor").asDouble(), 1e-9);
        assertEquals("NO_ENERGY_UNIT", rowOf(site, WATER_CLEAN).get("status").asText());
        assertEquals("NO_FACTOR", rowOf(site, HEAT_CLEAN).get("status").asText());
        assertEquals("NO_MEDIUM", rowOf(site, NOMED_CLEAN).get("status").asText());
        assertEquals("medium of the meter (Online ID)", "ELECTRICITY", rowOf(site, BY_METER_CLEAN).get("medium").asText());

        JsonNode suggestions = site.get("planSuggestions");
        assertEquals("only Fernwärme: Strom and Prozessgas (GAS) have a table factor, Holz no medium", 1, suggestions.size());
        assertEquals("HEAT", suggestions.get(0).get("dataMedium").asText());
        assertEquals(200d, suggestions.get(0).get("value").asDouble(), 1e-9);
        assertTrue(suggestions.get(0).get("validFrom").asText().endsWith("-01-01"));
        assertTrue(site.get("canEditFactors").asBoolean());
    }

    @Test
    public void buildingFactorAndOverride() throws Exception {
        /* a factor of the building wins over the organisation; an override wins over both */
        env.add(90, "Stammdaten", "Base Data Directory", BUILDING);
        env.add(91, "Strom Halle", "Emission Factor", 90L);
        env.sample(91, "Medium", day(zone, 2020, 1, 1), "ELECTRICITY");
        env.sample(91, "Value", day(zone, 2025, 1, 1), "300");
        env.add(92, "Daten", "Data Directory", (Long) BUILDING);
        row(env, 93, 94, "Halle Strom", 92, "ELECTRICITY", "kWh", false);
        assertEquals(91, rowOf(json(ResourceWebCo2.site(ctx, ORG)), 94).get("factorId").asLong());
        assertEquals(F_POWER, rowOf(json(ResourceWebCo2.site(ctx, ORG)), MAIN_CLEAN).get("factorId").asLong());
        env.sample(93, "Emission Factor", day(zone, 2020, 1, 1), String.valueOf(F_GAS));
        JsonNode row = rowOf(json(ResourceWebCo2.site(ctx, BUILDING)), 94);
        assertEquals(F_GAS, row.get("factorId").asLong());
        assertEquals("OVERRIDE", row.get("factorReason").asText());
        assertEquals(1, json(ResourceWebCo2.site(ctx, BUILDING)).get("factors").size());
    }

    @Test
    public void siteRights() throws Exception {
        env.unreadable.add(ORG);
        WebEdit.Reply reply = call(store -> WebEdit.Reply.ok(ResourceWebCo2.site(ctx, ORG)));
        assertEquals(404, reply.status);
        assertTrue(body(reply).get("messages").isArray());
        reply = call(store -> WebEdit.Reply.ok(ResourceWebCo2.site(ctx, DATA_DIR)));
        assertEquals("not a site", 404, reply.status);
    }

    // ---------------------------------------------------------------- factors

    @Test
    public void createAndChangeFactors() throws Exception {
        String body = "[{\"medium\": \"HEAT\", \"source\": \"Lieferantenangabe\", \"values\": [{\"validFrom\": \"2026-01-01\", \"value\": 200}]},"
                + "{\"id\": " + F_POWER + ", \"medium\": \"ELECTRICITY\", \"name\": \"Strom UBA neu\", \"values\": ["
                + "{\"validFrom\": \"2027-01-01\", \"value\": 350}, {\"validFrom\": \"2025-01-01\", \"delete\": true}]},"
                + "{\"id\": " + F_GAS + ", \"medium\": \"GAS\", \"values\": [{\"validFrom\": \"2026-01-01\", \"value\": 190}]}]";
        WebEdit.Reply reply = ResourceWebCo2.putFactors(ctx, ORG, body);
        assertEquals(200, reply.status);
        JsonObject dir = env.child(BASE_DIR, "CO₂-Faktoren");
        assertNotNull("directory created below Stammdaten", dir);
        JsonObject heat = env.child(dir.getId(), "CO₂-Faktor Wärme");
        assertNotNull(heat);
        assertEquals("HEAT", env.latest(heat.getId(), "Medium"));
        assertEquals("Lieferantenangabe", env.latest(heat.getId(), "Source"));
        assertEquals("false", env.latest(heat.getId(), "Value is a Quantity"));
        assertEquals("false", env.latest(heat.getId(), "Conversion to Differential"));
        assertEquals("200", env.latest(heat.getId(), "Value"));
        assertEquals("g/kWh", env.settings.get(heat.getId() + ":Value").getInputUnit().getLabel());
        assertEquals("Strom UBA neu", env.object(F_POWER).getName());
        assertEquals(2, env.count(F_POWER, "Value"));
        assertEquals("350", env.latest(F_POWER, "Value"));
        assertEquals("written in the unit of the factor (kg/kWh)", "0.19", env.latest(F_GAS, "Value"));
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("DELETE_SAMPLE " + F_POWER + ":Value") && l.endsWith("web:co2-factors")));
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("CREATE_OBJECT " + heat.getId())));
        JsonNode site = body(reply);
        assertEquals(4, site.get("factors").size());
        assertEquals("HEAT now has a factor", 0, site.get("planSuggestions").size());
        assertEquals("MISSING", rowOf(site, HEAT_CLEAN).get("status").asText());
    }

    @Test
    public void validFromIsMidnightOfTheSiteNotOfTheServer() throws Exception {
        /* live: the server runs in UTC, the site in Europe/Berlin; a site zone other than the JVM's shows the same */
        DateTimeZone site = DateTimeZone.forID(DateTimeZone.getDefault().getID().equals("Pacific/Auckland") ? "Europe/Berlin" : "Pacific/Auckland");
        env.siteZone = site;
        String body = "[{\"medium\": \"HEAT\", \"values\": [{\"validFrom\": \"2026-01-01\", \"value\": 200}]}]";
        WebEdit.Reply reply = ResourceWebCo2.putFactors(ctx, ORG, body);
        assertEquals(200, reply.status);
        JsonObject heat = env.child(env.child(BASE_DIR, "CO₂-Faktoren").getId(), "CO₂-Faktor Wärme");
        assertEquals(Long.valueOf(new DateTime(2026, 1, 1, 0, 0, site).getMillis()), env.samples.get(heat.getId() + ":Value").firstKey());
        JsonNode factor = null;
        for (JsonNode f : body(reply).get("factors")) if (f.get("id").asLong() == heat.getId()) factor = f;
        assertNotNull(factor);
        assertEquals("shown as the day of the site", "2026-01-01", factor.get("values").get(0).get("validFrom").asText());
    }

    @Test
    public void factorValidationAndRights() throws Exception {
        WebEdit.Reply reply = call(store -> ResourceWebCo2.putFactors(ctx, ORG,
                "[{\"values\": [{\"validFrom\": \"2026-01-01\", \"value\": -1}, {\"validFrom\": \"x\", \"value\": 1}, {\"value\": 1}]}]"));
        assertEquals(400, reply.status);
        assertEquals("medium, negative value, invalid date, missing date", 4, body(reply).get("messages").size());
        assertEquals(400, call(store -> ResourceWebCo2.putFactors(ctx, ORG, "{}")).status);
        assertEquals("not a factor", 400, call(store -> ResourceWebCo2.putFactors(ctx, ORG, "[{\"id\": " + MAIN + ", \"medium\": \"GAS\"}]")).status);
        env.writable.remove(F_POWER);
        assertEquals(403, call(store -> ResourceWebCo2.putFactors(ctx, ORG, "[{\"id\": " + F_POWER + ", \"medium\": \"ELECTRICITY\"}]")).status);
        env.creatable.remove(BASE_DIR);
        reply = call(store -> ResourceWebCo2.putFactors(ctx, ORG, "[{\"medium\": \"HEAT\"}]"));
        assertEquals(403, reply.status);
        assertTrue(body(reply).get("messages").get(0).asText().contains("create"));
        assertFalse(json(ResourceWebCo2.site(ctx, ORG)).get("canEditFactors").asBoolean());
        env.interactive = false;
        assertEquals("API keys", 403, call(store -> ResourceWebCo2.putFactors(ctx, ORG, "[]")).status);
        assertTrue("nothing written", env.log.isEmpty());
    }

    // ---------------------------------------------------------------- wizard

    /**
     * A Clean Data row below another one ("Stundendaten") is a second view of the same consumption: not listed, so the
     * wizard makes one CO₂ row per meter; the single-row lookup still finds its Data row.
     */
    @Test
    public void nestedCleanRowIsNoSecondConsumptionRow() throws Exception {
        long hourly = 44;
        DateTime start = day(DateTimeZone.getDefault(), 2020, 1, 1);
        env.add(hourly, "Stundendaten", "Clean Data", GAS_CLEAN);
        env.sample(hourly, "Value is a Quantity", start, "true");
        unit(env, hourly, "MWh");
        env.rights(hourly, true, true, true, true);
        JsonNode gas = null;
        for (JsonNode row : json(ResourceWebCo2.site(ctx, ORG)).get("rows")) {
            assertNotEquals("nested clean row not listed", hourly, row.get("id").asLong());
            if (row.get("id").asLong() == GAS_CLEAN) gas = row;
        }
        assertEquals("Gas", gas.get("name").asText());
        assertEquals("MISSING", gas.get("status").asText());

        JsonNode preview = json(ResourceWebCo2.preview(ctx, ORG, "{\"rowIds\": [" + GAS_CLEAN + ", " + hourly + "]}"));
        assertEquals(2, preview.size());
        assertEquals("the row itself", GAS_CLEAN, preview.get(0).get("rowId").asLong());
        assertEquals("CREATE", preview.get(0).get("action").asText());
        assertEquals("CO₂ - Gas", preview.get(0).get("calcName").asText());
        assertEquals("NOT_FOUND", preview.get(1).get("reason").asText());

        WebCo2.Row single = new WebCo2.Model(ctx).row(env.objects.get(hourly));
        assertEquals("Gas", single.name);
        assertEquals(org.jevis.commons.object.DataMedium.GAS, single.medium);
    }

    @Test
    public void previewAndCreate() throws Exception {
        JsonNode preview = json(ResourceWebCo2.preview(ctx, ORG, "{}"));
        Set<Long> creates = new HashSet<>();
        JsonNode gas = null;
        for (JsonNode step : preview) {
            assertEquals("CREATE", step.get("action").asText());
            creates.add(step.get("rowId").asLong());
            if (step.get("rowId").asLong() == GAS_CLEAN) gas = step;
        }
        assertEquals(new HashSet<>(Arrays.asList(MAIN_CLEAN, SUB_CLEAN, GAS_CLEAN, BY_METER_CLEAN)), creates);
        assertEquals("CO₂ - Gas", gas.get("calcName").asText());
        assertEquals("#{verbrauch} * #{faktor} * 1000 / 1000", gas.get("expression").asText());

        preview = json(ResourceWebCo2.preview(ctx, ORG, "{\"rowIds\": [" + WATER_CLEAN + ", 999, " + GAS + "]}"));
        assertEquals(3, preview.size());
        assertEquals("SKIP", preview.get(0).get("action").asText());
        assertEquals("NO_ENERGY_UNIT", preview.get(0).get("reason").asText());
        assertEquals("NOT_FOUND", preview.get(1).get("reason").asText());
        assertEquals("the data id selects its clean row", "CREATE", preview.get(2).get("action").asText());

        WebEdit.Reply reply = ResourceWebCo2.setup(ctx, ORG, "{\"rowIds\": [" + GAS_CLEAN + "]}");
        assertEquals(200, reply.status);
        assertEquals(1, body(reply).get("created").asInt());
        assertEquals(0, body(reply).get("failed").size());

        JsonObject co2Dir = env.child(DATA_DIR, "CO₂");
        assertNotNull("Daten/CO₂ created", co2Dir);
        JsonObject calcRoot = env.child(ORG, "Berechnungen");
        assertNotNull(calcRoot);
        JsonObject calcDir = env.child(calcRoot.getId(), "CO₂");
        assertNotNull(calcDir);
        JsonObject data = env.child(co2Dir.getId(), "CO₂ - Gas");
        assertNotNull(data);
        JsonObject clean = childOfClass(env, data.getId(), "Clean Data");
        assertNotNull("clean data child", clean);
        assertEquals("kg", env.settings.get(data.getId() + ":Value").getInputUnit().getLabel());
        assertEquals("kg", env.settings.get(clean.getId() + ":Value").getDisplayUnit().getLabel());
        assertEquals("PT15M", env.latest(clean.getId(), "Period"));
        assertEquals("true", env.latest(clean.getId(), "Value is a Quantity"));
        assertEquals("processed by JEDataProcessor", "true", env.latest(clean.getId(), "Enabled"));
        assertEquals("false", env.latest(clean.getId(), "Conversion to Differential"));
        assertEquals("true", env.latest(clean.getId(), "Period Alignment"));
        assertEquals("GAS", env.latest(data.getId(), "Medium"));
        assertEquals("true", env.latest(data.getId(), "Counts to Total"));

        JsonObject calc = env.child(calcDir.getId(), "CO₂ - Gas");
        assertNotNull(calc);
        assertEquals("#{verbrauch} * #{faktor} * 1000 / 1000", env.latest(calc.getId(), "Expression"));
        assertEquals("true", env.latest(calc.getId(), "Enabled"));
        JsonObject consumption = env.child(calc.getId(), "verbrauch");
        JsonObject factor = env.child(calc.getId(), "faktor");
        assertEquals(GAS_CLEAN + ":Value", env.latest(consumption.getId(), "Input Data"));
        assertEquals("PERIODIC", env.latest(consumption.getId(), "Input Data Type"));
        assertEquals(F_GAS + ":Value", env.latest(factor.getId(), "Input Data"));
        assertEquals("NON_PERIODIC", env.latest(factor.getId(), "Input Data Type"));
        JsonObject output = childOfClass(env, calc.getId(), "Output");
        assertEquals(data.getId() + ":Value", env.latest(output.getId(), "Output"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("web:co2-setup")));

        JsonNode site = json(ResourceWebCo2.site(ctx, ORG));
        JsonNode gasRow = rowOf(site, GAS_CLEAN);
        assertEquals("OK", gasRow.get("status").asText());
        assertEquals(calc.getId(), gasRow.get("co2CalcId").asLong());
        assertEquals("the clean data of the CO₂ row", clean.getId(), gasRow.get("co2RowId").asLong());
        assertNull("CO₂ rows are not consumption rows", rowOf(site, clean.getId()));
        assertEquals(1, json(ResourceWebCo2.sites(ctx)).get(0).get("co2Rows").asInt());

        /* again: the gas row is up to date, the others are created; then nothing is left */
        reply = ResourceWebCo2.setup(ctx, ORG, "{}");
        assertEquals(3, body(reply).get("created").asInt());
        reply = ResourceWebCo2.setup(ctx, ORG, null);
        assertEquals("never a second calculation", 0, body(reply).get("created").asInt());
        assertEquals(0, body(reply).get("updated").asInt());
        long gasCalcs = env.children(calcDir.getId()).stream().filter(id -> env.object(id).getName().equals("CO₂ - Gas")).count();
        assertEquals(1, gasCalcs);
    }

    @Test
    public void updateChangedFactorAndUnit() throws Exception {
        ResourceWebCo2.setup(ctx, ORG, "{\"rowIds\": [" + GAS_CLEAN + "]}");
        JsonNode gasRow = rowOf(json(ResourceWebCo2.site(ctx, ORG)), GAS_CLEAN);
        long calcId = gasRow.get("co2CalcId").asLong();
        long co2Clean = gasRow.get("co2RowId").asLong();
        long co2Data = env.parent(co2Clean);
        for (int m = 1; m <= 3; m++) {
            env.sample(co2Data, "Value", day(zone, 2026, m, 1), "10");
            env.sample(co2Clean, "Value", day(zone, 2026, m, 1), "10");
        }
        /* override and unit changed */
        env.sample(GAS, "Emission Factor", day(zone, 2026, 1, 1), String.valueOf(F_POWER_2));
        unit(env, GAS_CLEAN, "kWh");
        JsonNode row = rowOf(json(ResourceWebCo2.site(ctx, ORG)), GAS_CLEAN);
        assertEquals("CHANGED", row.get("status").asText());
        assertEquals("OVERRIDE", row.get("factorReason").asText());
        boolean update = false;
        for (JsonNode step : json(ResourceWebCo2.preview(ctx, ORG, "{}"))) {
            if (step.get("rowId").asLong() == GAS_CLEAN) update = "UPDATE".equals(step.get("action").asText());
        }
        assertTrue(update);
        WebEdit.Reply reply = ResourceWebCo2.setup(ctx, ORG, "{\"rowIds\": [" + GAS_CLEAN + "]}");
        assertEquals(1, body(reply).get("updated").asInt());
        assertEquals(F_POWER_2 + ":Value", env.latest(env.child(calcId, "faktor").getId(), "Input Data"));
        assertEquals("#{verbrauch} * #{faktor} * 1 / 1000", env.latest(calcId, "Expression"));
        assertEquals("output reset", 0, env.count(co2Data, "Value"));
        assertEquals("and its clean data", 0, env.count(co2Clean, "Value"));
        assertEquals("OK", rowOf(json(ResourceWebCo2.site(ctx, ORG)), GAS_CLEAN).get("status").asText());
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("DELETE_SAMPLE " + co2Data + ":Value") && l.endsWith("web:co2-setup")));
    }

    @Test
    public void setupRights() throws Exception {
        env.creatable.remove(ORG);
        env.creatable.remove(DATA_DIR);
        JsonNode preview = json(ResourceWebCo2.preview(ctx, ORG, "{}"));
        assertEquals(4, preview.size());
        for (JsonNode step : preview) {
            assertEquals("SKIP", step.get("action").asText());
            assertEquals("NO_RIGHT", step.get("reason").asText());
        }
        WebEdit.Reply reply = ResourceWebCo2.setup(ctx, ORG, "{}");
        assertEquals(0, body(reply).get("created").asInt());
        assertEquals(4, body(reply).get("skipped").asInt());
        assertEquals(400, call(store -> ResourceWebCo2.setup(ctx, ORG, "{\"rowIds\": \"x\"}")).status);
        env.interactive = false;
        assertEquals(403, call(store -> ResourceWebCo2.setup(ctx, ORG, "{}")).status);
    }

    @Test
    public void setupRollsBackOnFailure() throws Exception {
        env.failCreate.add("Calculation");
        WebEdit.Reply reply = ResourceWebCo2.setup(ctx, ORG, "{\"rowIds\": [" + GAS_CLEAN + "]}");
        assertEquals(1, body(reply).get("failed").size());
        assertEquals(GAS_CLEAN, body(reply).get("failed").get(0).get("rowId").asLong());
        JsonObject co2Dir = env.child(DATA_DIR, "CO₂");
        assertNull("the CO₂ data row is removed again", env.child(co2Dir.getId(), "CO₂ - Gas"));
    }

    // ---------------------------------------------------------------- counts to total

    @Test
    public void countsToTotal() throws Exception {
        WebEdit.Reply reply = ResourceWebCo2.countsToTotal(ctx, WATER_CLEAN, "{\"value\": true}");
        assertEquals(200, reply.status);
        assertEquals(WATER, body(reply).get("dataId").asLong());
        assertEquals("true", env.latest(WATER, "Counts to Total"));
        assertNull("not on the clean row", env.latest(WATER_CLEAN, "Counts to Total"));
        /* an own value of the clean row would hide the data row's: written there too */
        env.sample(MAIN_CLEAN, "Counts to Total", day(zone, 2020, 1, 1), "true");
        ResourceWebCo2.countsToTotal(ctx, MAIN_CLEAN, "{\"value\": false}");
        assertEquals("false", env.latest(MAIN, "Counts to Total"));
        assertEquals("false", env.latest(MAIN_CLEAN, "Counts to Total"));
        assertFalse(rowOf(json(ResourceWebCo2.site(ctx, ORG)), MAIN_CLEAN).get("countsToTotal").asBoolean());
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("CREATE_SAMPLE " + WATER + ":Counts to Total") && l.endsWith("web:co2-counts-to-total")));

        assertEquals(400, call(store -> ResourceWebCo2.countsToTotal(ctx, WATER, "{\"value\": \"yes\"}")).status);
        assertEquals(404, call(store -> ResourceWebCo2.countsToTotal(ctx, DATA_DIR, "{\"value\": true}")).status);
        env.writable.remove(WATER);
        WebEdit.Reply denied = call(store -> ResourceWebCo2.countsToTotal(ctx, WATER_CLEAN, "{\"value\": false}"));
        assertEquals(403, denied.status);
        assertTrue(body(denied).get("messages").isArray());
    }

    @Test
    public void countsToTotalBulk() throws Exception {
        WebEdit.Reply reply = ResourceWebCo2.countsToTotalBulk(ctx, ORG,
                "[{\"rowId\": " + WATER_CLEAN + ", \"value\": true}, {\"rowId\": " + MAIN + ", \"value\": false}]");
        assertEquals(2, body(reply).get("changed").asInt());
        assertEquals("true", env.latest(WATER, "Counts to Total"));
        assertEquals("false", env.latest(MAIN, "Counts to Total"));
        reply = call(store -> ResourceWebCo2.countsToTotalBulk(ctx, BUILDING, "[{\"rowId\": " + WATER_CLEAN + ", \"value\": true}, {\"value\": 1}]"));
        assertEquals("not below the building, missing rowId", 400, reply.status);
        assertEquals(2, body(reply).get("messages").size());
        env.writable.remove(GAS);
        int before = env.log.size();
        assertEquals("all or nothing", 403, call(store -> ResourceWebCo2.countsToTotalBulk(ctx, ORG,
                "[{\"rowId\": " + WATER_CLEAN + ", \"value\": false}, {\"rowId\": " + GAS_CLEAN + ", \"value\": false}]")).status);
        assertEquals(before, env.log.size());
    }
    // ---------------------------------------------------------------- medium

    @Test
    public void suggestedMediumFromNameOrFolder() throws Exception {
        env.add(95, "Strom", "Data Directory", DATA_DIR);
        row(env, 96, 97, "Halle 3", 95L, null, "kWh", false);
        row(env, 98, 99, "Gasverbrauch Kantine", DATA_DIR, null, "kWh", false);
        for (long id = 95; id <= 99; id++) env.rights(id, true, true, true, true);
        JsonNode site = json(ResourceWebCo2.site(ctx, ORG));
        assertEquals("by the folder", "ELECTRICITY", rowOf(site, 97).get("suggestedMedium").asText());
        JsonNode path = rowOf(site, 97).get("path");
        assertEquals("folders only, without the row's own name", "Strom", path.get(path.size() - 1).asText());
        assertEquals("by the name", "GAS", rowOf(site, 99).get("suggestedMedium").asText());
        assertTrue("nothing to suggest", rowOf(site, NOMED_CLEAN).get("suggestedMedium").isNull());
        assertFalse("rows with a medium have none", rowOf(site, GAS_CLEAN).has("suggestedMedium"));
    }

    @Test
    public void medium() throws Exception {
        WebEdit.Reply reply = ResourceWebCo2.medium(ctx, NOMED_CLEAN, "{\"medium\": \"GAS\"}");
        assertEquals(200, reply.status);
        assertEquals(NOMED, body(reply).get("dataId").asLong());
        assertEquals("GAS", env.latest(NOMED, "Medium"));
        assertNull("not on the clean row", env.latest(NOMED_CLEAN, "Medium"));
        JsonNode row = rowOf(json(ResourceWebCo2.site(ctx, ORG)), NOMED_CLEAN);
        assertEquals("GAS", row.get("medium").asText());
        assertEquals("MISSING", row.get("status").asText());
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("CREATE_SAMPLE " + NOMED + ":Medium") && l.endsWith("web:co2-medium")));

        assertEquals("enum names only", 400, call(store -> ResourceWebCo2.medium(ctx, NOMED_CLEAN, "{\"medium\": \"Gas\"}")).status);
        assertEquals(400, call(store -> ResourceWebCo2.medium(ctx, NOMED_CLEAN, "{}")).status);
        assertEquals(404, call(store -> ResourceWebCo2.medium(ctx, DATA_DIR, "{\"medium\": \"GAS\"}")).status);
        env.writable.remove(NOMED);
        assertEquals(403, call(store -> ResourceWebCo2.medium(ctx, NOMED_CLEAN, "{\"medium\": \"HEAT\"}")).status);
    }

    @Test
    public void mediumBulk() throws Exception {
        WebEdit.Reply reply = ResourceWebCo2.mediumBulk(ctx, ORG,
                "[{\"rowId\": " + NOMED_CLEAN + ", \"medium\": \"HEAT\"}, {\"rowId\": " + BY_METER + ", \"medium\": \"ELECTRICITY\"}]");
        assertEquals(2, body(reply).get("changed").asInt());
        assertEquals("HEAT", env.latest(NOMED, "Medium"));
        assertEquals("ELECTRICITY", env.latest(BY_METER, "Medium"));
        reply = call(store -> ResourceWebCo2.mediumBulk(ctx, BUILDING, "[{\"rowId\": " + NOMED_CLEAN + ", \"medium\": \"GAS\"}, {\"rowId\": " + GAS + ", \"medium\": \"steam\"}]"));
        assertEquals("not below the building, bad medium", 400, reply.status);
        assertEquals(2, body(reply).get("messages").size());
        env.writable.remove(GAS);
        int before = env.log.size();
        assertEquals("all or nothing", 403, call(store -> ResourceWebCo2.mediumBulk(ctx, ORG,
                "[{\"rowId\": " + NOMED_CLEAN + ", \"medium\": \"GAS\"}, {\"rowId\": " + GAS_CLEAN + ", \"medium\": \"GAS\"}]")).status);
        assertEquals(before, env.log.size());
    }
}
