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
import org.joda.time.DateTime;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.WebObjectsTest.*;
import static org.junit.Assert.*;

/** E10.3 clean data validation, calculation output, progress, recalculation and bulk changes; neutral test data. */
public class WebDataSettingsTest {

    static final long ROOT = 1, ORG = 10, DATA_DIR = 11, CALC_DIR = 12;
    static final long METER = 20, CLEAN = 21, MATH = 22, SUB = 23;
    static final long CALC = 30, INPUT = 31, OUTPUT = 32, CALC2 = 33, INPUT2 = 34, OUTPUT2 = 35, CALC3 = 36;
    static final long OUT = 40, OUT_CLEAN = 41, OUT2 = 42, RAW = 50;
    static final DateTime T0 = new DateTime(2026, 1, 1, 0, 0);
    static final ObjectMapper MAPPER = new ObjectMapper();

    private WebObjectsTest.Fake env;
    private WebObjects.Ctx ctx;

    @Before
    public void setUp() {
        env = new WebObjectsTest.Fake();
        cls(env, "System", false);
        cls(env, "Directory", false);
        cls(env, "Organization", false);
        cls(env, "Data Directory", false);
        cls(env, "Calculation Directory", false);
        cls(env, "Data", false,
                type("Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Data", "Period", PrimitiveType.STRING, "Period", 1));
        cls(env, "Clean Data", false,
                type("Clean Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Clean Data", "Period", PrimitiveType.STRING, "Period", 1),
                type("Clean Data", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 2),
                type("Clean Data", "Conversion to Differential", PrimitiveType.BOOLEAN, "Check Box", 3),
                type("Clean Data", "Value Multiplier", PrimitiveType.DOUBLE, "Number", 4),
                type("Clean Data", "Limits Enabled", PrimitiveType.BOOLEAN, "Check Box", 5),
                type("Clean Data", "Limits Configuration", PrimitiveType.STRING, "Limits Config", 6),
                type("Clean Data", "Delta Enabled", PrimitiveType.BOOLEAN, "Check Box", 7),
                type("Clean Data", "Delta Config", PrimitiveType.STRING, "Delta Config", 8),
                type("Clean Data", "GapFilling Enabled", PrimitiveType.BOOLEAN, "Check Box", 9),
                type("Clean Data", "Gap Filling Config", PrimitiveType.STRING, "Gap Filling Config", 10),
                type("Clean Data", "Period Alignment", PrimitiveType.BOOLEAN, "Check Box", 11),
                type("Clean Data", "Value is a Quantity", PrimitiveType.BOOLEAN, "Check Box", 12),
                type("Clean Data", "Value Offset", PrimitiveType.DOUBLE, "Number", 13));
        cls(env, "Math Data", false,
                type("Math Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Math Data", "Period", PrimitiveType.STRING, "Period", 1),
                type("Math Data", "Period Offset", PrimitiveType.LONG, "Number", 2),
                type("Math Data", "Last Run", PrimitiveType.STRING, "Text", 3),
                type("Math Data", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 4));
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
        for (String dir : Arrays.asList("Data Directory", "Calculation Directory")) {
            classRel(env, dir, "Directory", ClassRelationship.INHERIT);
            classRel(env, dir, "Organization", ClassRelationship.OK_PARENT);
        }
        classRel(env, "Clean Data", "Data", ClassRelationship.INHERIT);
        classRel(env, "Math Data", "Data", ClassRelationship.INHERIT);
        classRel(env, "Data", "Data Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Clean Data", "Data", ClassRelationship.OK_PARENT);
        classRel(env, "Calculation", "Calculation Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Input", "Calculation", ClassRelationship.OK_PARENT);
        classRel(env, "Output", "Calculation", ClassRelationship.OK_PARENT);

        env.add(ROOT, "System", "System", null);
        env.add(ORG, "Musterwerk", "Organization", ROOT);
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        env.add(CALC_DIR, "Berechnungen", "Calculation Directory", ORG);
        env.add(METER, "Zähler 1", "Data", DATA_DIR);
        env.add(CLEAN, "Bereinigt", "Clean Data", METER);
        env.add(MATH, "Monatswerte", "Math Data", CLEAN);
        env.add(SUB, "Unterzähler", "Data", METER);
        env.add(CALC, "Summe", "Calculation", CALC_DIR);
        env.add(INPUT, "a", "Input", CALC);
        env.add(OUTPUT, "Ergebnis", "Output", CALC);
        env.add(CALC2, "Weiter", "Calculation", CALC_DIR);
        env.add(INPUT2, "b", "Input", CALC2);
        env.add(OUTPUT2, "Ergebnis2", "Output", CALC2);
        env.add(CALC3, "Neu", "Calculation", CALC_DIR);
        env.add(OUT, "Summe Daten", "Data", DATA_DIR);
        env.add(OUT_CLEAN, "Summe bereinigt", "Clean Data", OUT);
        env.add(OUT2, "Weiter Daten", "Data", DATA_DIR);
        env.add(RAW, "Andere Messung", "Data", DATA_DIR);

        env.sample(INPUT, "Identifier", T0, "a");
        env.sample(INPUT, "Input Data", T0, CLEAN + ":Value");
        env.sample(OUTPUT, "Output", T0, OUT + ":Value");
        env.sample(INPUT2, "Identifier", T0, "b");
        env.sample(INPUT2, "Input Data", T0, OUT_CLEAN + ":Value");
        env.sample(OUTPUT2, "Output", T0, OUT2 + ":Value");
        env.sample(CALC, "Enabled", T0, "true");
        env.sample(CALC2, "Enabled", T0, "false");
        env.sample(CLEAN, "Period", T0, "PT1H");
        for (long row : new long[]{METER, CLEAN, MATH, SUB, OUT, OUT_CLEAN, OUT2, RAW}) {
            for (int h = 0; h < 4; h++) env.sample(row, "Value", T0.plusHours(h), String.valueOf(h + 1));
        }
        env.sample(MATH, "Period", T0, "PT1H");
        env.sample(MATH, "Period Offset", T0, "0");
        env.sample(MATH, "Last Run", T0.minusDays(1), T0.minusDays(1).toString());
        env.sample(MATH, "Last Run", T0.plusHours(1), T0.plusHours(1).toString());
        env.sample(MATH, "Last Run", T0.plusHours(2), T0.plusHours(2).toString());

        for (JsonObject object : new ArrayList<>(env.objects.values())) env.rights(object.getId(), true, true, true, true);
        env.writable.remove(OUT_CLEAN);
        ctx = new WebObjects.Ctx(env, "de");
    }

    static JsonNode tree(Object value) {
        return MAPPER.valueToTree(value);
    }

    // ---------------------------------------------------------------- derived rows

    @Test
    public void derivedRowsAndDeleteOrder() throws Exception {
        WebDerived.Model model = WebDerived.model(WebDerived.graph(env));
        assertTrue(model.derived(CLEAN));
        assertTrue(model.derived(MATH));
        assertTrue("calculation output", model.derived(OUT));
        assertFalse("plain data", model.derived(METER));
        assertFalse("plain data below a row", model.derived(SUB));
        assertFalse(model.derived(RAW));
        List<Long> dependents = model.derivedDependents(Collections.singletonList(METER));
        assertEquals(new HashSet<>(Arrays.asList(CLEAN, MATH, OUT, OUT_CLEAN, OUT2)), new HashSet<>(dependents));
        assertEquals(Arrays.asList(OUT2, OUT_CLEAN, OUT, MATH, CLEAN), model.deleteOrder(dependents));
        /* the recycle bin breaks the chain */
        env.objects.get(OUTPUT).setDeleteTS("2026-11-30 10:00:00");
        model = WebDerived.model(WebDerived.graph(env));
        assertFalse(model.derived(OUT));
        assertEquals(new HashSet<>(Arrays.asList(CLEAN, MATH)), new HashSet<>(model.derivedDependents(Collections.singletonList(METER))));
    }

    @Test
    public void storeDependentsAreDerivedRowsOnly() throws Exception {
        FakeEditStore store = new FakeEditStore();
        store.add(FakeEditStore.obj(11, "Messwerte", "Data Directory", 10),
                FakeEditStore.obj(20, "Zähler", "Data", 11),
                FakeEditStore.obj(21, "Bereinigt", "Clean Data", 20),
                FakeEditStore.obj(23, "Unterzähler", "Data", 20),
                FakeEditStore.obj(30, "Summe", "Calculation", 12),
                FakeEditStore.obj(31, "a", "Input", 30),
                FakeEditStore.obj(32, "out", "Output", 30),
                FakeEditStore.obj(40, "Summe Daten", "Data", 11));
        store.sample(31, "Input Data", T0, "21:Value", null);
        store.sample(32, "Output", T0, "40", null);
        WebDerived.Model model = WebDerived.model(WebDerived.graph(store));
        assertEquals(Arrays.asList(40L, 21L), model.deleteOrder(model.derivedDependents(Collections.singletonList(20L))));
    }

    // ---------------------------------------------------------------- clean data form

    @Test
    public void cleanDataValidFromFields() throws Exception {
        Map<String, Object> object = WebObjects.object(ctx, CLEAN);
        assertEquals("AT_DATE", field(object, "Period").get("validity"));
        assertEquals("AT_DATE", field(object, "Conversion to Differential").get("validity"));
        assertEquals("AT_DATE", field(object, "Value Multiplier").get("validity"));
        assertEquals("LAST", field(object, "Enabled").get("validity"));
        assertEquals("limits", field(object, "Limits Configuration").get("schema"));
        assertEquals("LAST", field(WebObjects.object(ctx, MATH), "Period").get("validity"));
    }

    @Test
    public void configValidation() throws Exception {
        String gap = "[{\"name\":\"Stufe 1\",\"type\":\"Interpolation\",\"boundary\":\"3600000\"},"
                + "{\"name\":\"Stufe 2\",\"type\":\"AVERAGE\",\"boundary\":2592000000,\"referenceperiod\":\"MONTH\","
                + "\"bindtospecific\":\"WEEKDAY\",\"referenceperiodcount\":\"1\",\"defaultvalue\":null}]";
        assertTrue(WebObjects.validateJson("gapFilling", tree(gap)).contains("Interpolation"));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> {
            WebObjects.validateJson("gapFilling", tree("[{\"type\":\"AVERAGE\",\"boundary\":\"-1\"}]"));
            return null;
        }));
        assertInvalid("gapFilling", "[{\"type\":\"REGRESSION\"}]", "type");
        assertInvalid("gapFilling", "[{\"type\":\"AVERAGE\",\"referenceperiodcount\":\"7\"}]", "referenceperiodcount");
        assertInvalid("gapFilling", "[{\"type\":\"DEFAULT_VALUE\",\"defaultvalue\":\"x\"}]", "defaultvalue");
        assertInvalid("gapFilling", "[{\"type\":\"AVERAGE\",\"referenceperiod\":\"HOUR\"}]", "referenceperiod");
        assertInvalid("limits", "[{\"min\":\"0\",\"max\":\"abc\"}]", "max");
        assertInvalid("delta", "{\"min\":\"0\",\"max\":\"5\",\"maxConfig\":{\"type\":\"AVERAGE\",\"bindtospecific\":\"X\"}}", "bindtospecific");
        /* a single limits object is step 1; empty values are allowed */
        assertTrue(WebObjects.validateJson("limits", tree("{\"min\":\"0\",\"max\":\"\"}")).contains("\"min\""));
        assertTrue(WebObjects.validateJson("delta", tree("{\"min\":\"0\",\"max\":\"50\",\"maxConfig\":null}")).contains("50"));

        /* through the form */
        String body = "{\"value\":[{\"type\":\"AVERAGE\",\"boundary\":\"abc\"}]}";
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebObjects.setValue(ctx, CLEAN, "Gap Filling Config", body)));
    }

    private static void assertInvalid(String schema, String json, String field) throws Exception {
        try {
            WebObjects.validateJson(schema, tree(json));
            fail("accepted " + json);
        } catch (WebEdit.Stop stop) {
            @SuppressWarnings("unchecked") Map<String, Object> body = (Map<String, Object>) stop.reply.body;
            assertEquals(WebObjects.CODE_INVALID_VALUE, body.get("code"));
            assertTrue(String.valueOf(body.get("message")), String.valueOf(body.get("message")).contains(field));
        }
    }

    @Test
    public void enablingWritesTheDefaultConfig() throws Exception {
        env.sample(CLEAN, "Delta Config", T0, "{\"min\":\"1\",\"max\":\"2\"}");
        assertEquals(200, WebObjects.setValue(ctx, CLEAN, "Limits Enabled", "{\"value\":true}").status);
        JsonNode limits = MAPPER.readTree(env.latest(CLEAN, "Limits Configuration"));
        assertEquals(2, limits.size());
        assertEquals("Stufe 1", limits.get(0).get("name").asText());
        assertTrue(limits.get(0).has("typeOfSubstituteValue"));

        WebObjects.setValue(ctx, CLEAN, "GapFilling Enabled", "{\"value\":true}");
        JsonNode gap = MAPPER.readTree(env.latest(CLEAN, "Gap Filling Config"));
        assertEquals("INTERPOLATION", gap.get(0).get("type").asText());
        assertEquals("3600000", gap.get(0).get("boundary").asText());
        assertEquals("WEEKDAY", gap.get(1).get("bindtospecific").asText());

        /* an existing configuration stays */
        WebObjects.setValue(ctx, CLEAN, "Delta Enabled", "{\"value\":true}");
        assertEquals("{\"min\":\"1\",\"max\":\"2\"}", env.latest(CLEAN, "Delta Config"));
        /* switching off writes nothing else */
        int before = env.count(CLEAN, "Limits Configuration");
        WebObjects.setValue(ctx, CLEAN, "Limits Enabled", "{\"value\":false}");
        assertEquals(before, env.count(CLEAN, "Limits Configuration"));
    }

    // ---------------------------------------------------------------- origin of rows

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object value) {
        return (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    private static Long viaId(Map<String, Object> entry) {
        Map<String, Object> via = (Map<String, Object>) entry.get("via");
        return via == null ? null : ((Number) via.get("id")).longValue();
    }

    private static long idOf(Map<String, Object> entry) {
        return ((Number) entry.get("id")).longValue();
    }

    @Test
    public void originOfCalculatedRows() throws Exception {
        assertEquals("calculation", WebObjects.item(ctx, env.object(OUT)).get("origin"));
        assertEquals("calculation", WebObjects.item(ctx, env.object(OUT2)).get("origin"));
        assertNull("measured row", WebObjects.item(ctx, env.object(METER)).get("origin"));
        assertNull("clean data of a calculated row keeps its class icon", WebObjects.item(ctx, env.object(OUT_CLEAN)).get("origin"));
        assertNull("no value attribute", WebObjects.item(ctx, env.object(CALC)).get("origin"));

        List<Map<String, Object>> by = rows(WebObjects.object(ctx, OUT).get("calculatedBy"));
        assertEquals(1, by.size());
        assertEquals(CALC, idOf(by.get(0)));
        assertEquals("Summe", by.get(0).get("name"));
        assertEquals(Arrays.asList("System", "Musterwerk", "Berechnungen"), by.get(0).get("path"));
        assertNull(viaId(by.get(0)));

        by = rows(WebObjects.object(ctx, OUT_CLEAN).get("calculatedBy"));
        assertEquals(CALC, idOf(by.get(0)));
        assertEquals(Long.valueOf(OUT), viaId(by.get(0)));

        assertTrue(rows(WebObjects.object(ctx, METER).get("calculatedBy")).isEmpty());
        assertTrue("clean data of a measured row", rows(WebObjects.object(ctx, CLEAN).get("calculatedBy")).isEmpty());
        assertFalse("no value attribute", WebObjects.object(ctx, CALC).containsKey("calculatedBy"));

        /* an unreadable calculation is neither shown nor marks the row */
        env.unreadable.add(CALC);
        WebObjects.Ctx other = new WebObjects.Ctx(env, "de");
        assertNull(WebObjects.item(other, env.object(OUT)).get("origin"));
        assertTrue(rows(WebObjects.object(other, OUT).get("calculatedBy")).isEmpty());
    }

    @Test
    public void calculationsUsingARow() throws Exception {
        /* the input points to the clean data below the meter */
        List<Map<String, Object>> used = rows(WebObjects.object(ctx, METER).get("usedIn"));
        assertEquals(1, used.size());
        assertEquals(CALC, idOf(used.get(0)));
        assertEquals("a", used.get(0).get("variable"));
        assertEquals(Long.valueOf(CLEAN), viaId(used.get(0)));
        assertEquals(Arrays.asList("System", "Musterwerk", "Berechnungen"), used.get(0).get("path"));

        used = rows(WebObjects.object(ctx, CLEAN).get("usedIn"));
        assertEquals(CALC, idOf(used.get(0)));
        assertNull(viaId(used.get(0)));

        /* a calculated row used by the next calculation */
        used = rows(WebObjects.object(ctx, OUT).get("usedIn"));
        assertEquals(1, used.size());
        assertEquals(CALC2, idOf(used.get(0)));
        assertEquals("b", used.get(0).get("variable"));
        assertEquals(Long.valueOf(OUT_CLEAN), viaId(used.get(0)));

        assertTrue(rows(WebObjects.object(ctx, RAW).get("usedIn")).isEmpty());
        assertTrue(rows(WebObjects.object(ctx, OUT2).get("usedIn")).isEmpty());

        /* without the identifier the name of the input object */
        env.sample(INPUT, "Identifier", T0.plusDays(1), "");
        assertEquals("a", rows(WebObjects.object(ctx, CLEAN).get("usedIn")).get(0).get("variable"));

        env.unreadable.add(CALC2);
        assertTrue(rows(WebObjects.object(new WebObjects.Ctx(env, "de"), OUT).get("usedIn")).isEmpty());
    }

    // ---------------------------------------------------------------- calculation and progress

    @Test
    @SuppressWarnings("unchecked")
    public void calculationBlockAndProgress() throws Exception {
        Map<String, Object> calc = WebObjects.object(ctx, CALC);
        Map<String, Object> block = (Map<String, Object>) calc.get("calculation");
        Map<String, Object> output = (Map<String, Object>) block.get("output");
        assertEquals(OUT, output.get("id"));
        assertEquals("Value", output.get("attribute"));
        assertEquals("Summe Daten", output.get("name"));
        assertEquals(Arrays.asList("System", "Musterwerk", "Messwerte"), output.get("path"));
        assertEquals("Data", output.get("className"));
        assertEquals(1, block.get("outputs"));
        assertEquals(true, block.get("canWrite"));
        Map<String, Object> progress = (Map<String, Object>) calc.get("progress");
        assertEquals(WebEdit.iso(T0.plusHours(3).getMillis(), ctx.zone), progress.get("last"));
        assertNull(progress.get("raw"));

        Map<String, Object> clean = (Map<String, Object>) WebObjects.object(ctx, CLEAN).get("progress");
        env.sample(METER, "Value", T0.plusHours(5), "9");
        clean = (Map<String, Object>) WebObjects.object(ctx, CLEAN).get("progress");
        assertEquals(WebEdit.iso(T0.plusHours(3).getMillis(), ctx.zone), clean.get("last"));
        assertEquals(WebEdit.iso(T0.plusHours(5).getMillis(), ctx.zone), clean.get("raw"));

        assertNull(((Map<String, Object>) WebObjects.object(ctx, CALC3).get("calculation")).get("output"));
        assertFalse(WebObjects.object(ctx, METER).containsKey("calculation"));
        assertTrue(WebObjects.object(ctx, METER).containsKey("progress"));
        assertFalse(WebObjects.object(ctx, DATA_DIR).containsKey("progress"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void setOutputTarget() throws Exception {
        WebEdit.Reply reply = WebDataSettings.setOutput(ctx, CALC, "{\"target\":\"" + OUT2 + "\"}");
        assertEquals(200, reply.status);
        assertEquals(OUT2 + ":Value", env.latest(OUTPUT, "Output"));
        assertEquals("Weiter_Daten", env.objects.get(OUTPUT).getName());
        Map<String, Object> output = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) reply.body).get("calculation")).get("output");
        assertEquals(OUT2, output.get("id"));
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("CREATE_SAMPLE " + OUTPUT + ":Output|1|web:admin-object-calc-output")));

        /* a clean data target is named after its data row */
        WebDataSettings.setOutput(ctx, CALC, "{\"target\":\"" + CLEAN + ":Value\"}");
        assertEquals("Zaehler_1", env.objects.get(OUTPUT).getName());

        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebDataSettings.setOutput(ctx, CALC, "{\"target\":\"" + DATA_DIR + "\"}")));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebDataSettings.setOutput(ctx, CALC, "{\"target\":\"" + OUT + ":Nope\"}")));
        assertEquals("400", code(() -> WebDataSettings.setOutput(ctx, CALC, "{}")));
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebDataSettings.setOutput(ctx, CALC, "{\"target\":\"" + OUT_CLEAN + "\"}")));
        env.writable.remove(CALC);
        assertEquals(WebObjects.CODE_RIGHTS, code(() -> WebDataSettings.setOutput(ctx, CALC, "{\"target\":\"" + OUT + "\"}")));

        /* a calculation without output gets one */
        WebDataSettings.setOutput(ctx, CALC3, "{\"target\":\"" + RAW + ":Value\"}");
        JsonObject created = env.child(CALC3, "Andere_Messung");
        assertNotNull(created);
        assertEquals("Output", created.getJevisClass());
        assertEquals(RAW + ":Value", env.latest(created.getId(), "Output"));
        /* a wrong object version is a conflict */
        assertEquals(409, status(env, () -> WebDataSettings.setOutput(ctx, CALC3, "{\"target\":\"" + RAW + "\",\"version\":\"x\"}")));
    }

    @Test
    public void setOutputCreatesADataRow() throws Exception {
        env.sample(CALC3, "Expression", T0, "#{a}");
        env.add(60, "c", "Input", CALC3);
        env.rights(60, true, true, true, true);
        env.sample(60, "Input Data", T0, CLEAN + ":Value");
        assertEquals(200, WebDataSettings.setOutput(ctx, CALC3, "{\"createIn\":" + DATA_DIR + "}").status);
        JsonObject data = env.child(DATA_DIR, "Neu");
        assertNotNull(data);
        assertEquals("Data", data.getJevisClass());
        assertEquals("PT1H", env.latest(data.getId(), "Period"));
        assertEquals("PT1H", env.settings.get(data.getId() + ":Value").getInputSampleRate());
        assertEquals(1, env.children(data.getId()).size());
        assertEquals("PT1H", env.latest(env.children(data.getId()).get(0), "Period"));
        JsonObject output = env.child(CALC3, "Neu");
        assertEquals(data.getId() + ":Value", env.latest(output.getId(), "Output"));

        assertEquals(WebObjects.CODE_CLASS_NOT_ALLOWED, code(() -> WebDataSettings.setOutput(ctx, CALC, "{\"createIn\":" + ORG + "}")));
    }

    // ---------------------------------------------------------------- recalculation

    @Test
    @SuppressWarnings("unchecked")
    public void recalculationPreview() throws Exception {
        String from = "{\"from\":\"" + T0.plusMinutes(90) + "\"}";
        Map<String, Object> preview = WebDataSettings.recalculatePreview(ctx, METER, from);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) preview.get("rows");
        List<Object> ids = new ArrayList<>();
        for (Map<String, Object> row : rows) ids.add(row.get("id"));
        assertEquals(Arrays.asList(CLEAN, MATH, OUT, OUT_CLEAN, OUT2), ids);
        assertEquals("CLEAN", rows.get(0).get("role"));
        assertEquals("MATH", rows.get(1).get("role"));
        assertEquals("CALC_OUTPUT", rows.get(2).get("role"));
        assertEquals(2L, rows.get(0).get("samples"));
        assertEquals(WebEdit.iso(T0.plusHours(2).getMillis(), ctx.zone), rows.get(0).get("first"));
        assertEquals(WebEdit.iso(T0.plusHours(3).getMillis(), ctx.zone), rows.get(0).get("last"));
        assertEquals(false, rows.get(3).get("allowed"));
        assertEquals("NO_RIGHT", rows.get(3).get("reason"));
        assertEquals(Arrays.asList("System", "Musterwerk", "Messwerte", "Zähler 1"), rows.get(0).get("path"));
        List<Map<String, Object>> calculations = (List<Map<String, Object>>) preview.get("calculations");
        assertEquals(2, calculations.size());
        assertEquals(CALC, calculations.get(0).get("id"));
        assertEquals(true, calculations.get(0).get("enabled"));
        assertEquals(false, calculations.get(1).get("enabled"));

        /* all values, other start objects */
        rows = (List<Map<String, Object>>) WebDataSettings.recalculatePreview(ctx, METER, "{\"from\":null}").get("rows");
        assertEquals(4L, rows.get(0).get("samples"));
        ids.clear();
        for (Map<String, Object> row : (List<Map<String, Object>>) WebDataSettings.recalculatePreview(ctx, CALC, "{}").get("rows")) ids.add(row.get("id"));
        assertEquals(Arrays.asList(OUT, OUT_CLEAN, OUT2), ids);
        ids.clear();
        for (Map<String, Object> row : (List<Map<String, Object>>) WebDataSettings.recalculatePreview(ctx, CLEAN, "").get("rows")) ids.add(row.get("id"));
        assertEquals(Arrays.asList(CLEAN, MATH, OUT, OUT_CLEAN, OUT2), ids);
        assertEquals(WebDataSettings.CODE_NOT_RECALCULABLE, code(() -> {
            WebDataSettings.recalculatePreview(ctx, DATA_DIR, "{}");
            return null;
        }));
        /* unreadable rows are not listed */
        env.unreadable.add(OUT2);
        rows = (List<Map<String, Object>>) WebDataSettings.recalculatePreview(ctx, METER, "{}").get("rows");
        assertEquals(4, rows.size());
    }

    /** areas on the site: the clean data of the sum (no write right) belongs to "Daten"; Konfiguration at the level */
    private void configArea(org.jevis.commons.permission.SiteAreas.Level config) {
        AreaRulesTest.FakeLookup lookup = new AreaRulesTest.FakeLookup();
        lookup.add(ORG, "Musterwerk", "Organization", null);
        lookup.add(90, "Gruppen", "Group Directory", ORG);
        lookup.add(91, "Musterwerk – Zugang", "Group", 90L);
        lookup.add(92, "Musterwerk – Daten", "Group", 90L);
        lookup.add(93, "Musterwerk – Konfiguration", "Group", 90L);
        lookup.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        lookup.add(OUT, "Summe Daten", "Data", DATA_DIR);
        lookup.add(OUT_CLEAN, "Summe bereinigt", "Clean Data", OUT);
        lookup.own(ORG, 91);
        lookup.own(OUT_CLEAN, 92);
        lookup.memberships.put(92L, org.jevis.commons.permission.SiteAreas.Level.VIEW.mask);
        lookup.memberships.put(93L, config.mask);
        env.areaRules = new AreaRules(lookup);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void configEditMayRecalculateRowsWhoseSettingsItChanges() throws Exception {
        String from = "{\"from\":\"" + T0.plusMinutes(90) + "\"}";
        configArea(org.jevis.commons.permission.SiteAreas.Level.EDIT);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) WebDataSettings.recalculatePreview(ctx, METER, from).get("rows");
        assertEquals(OUT_CLEAN, rows.get(3).get("id"));
        assertEquals(true, rows.get(3).get("allowed"));
        WebDataSettings.recalculate(ctx, METER, from);
        assertEquals(2, env.count(OUT_CLEAN, "Value"));

        /* Konfiguration "Ansehen" is not enough */
        configArea(org.jevis.commons.permission.SiteAreas.Level.VIEW);
        rows = (List<Map<String, Object>>) WebDataSettings.recalculatePreview(ctx, METER, from).get("rows");
        assertEquals(false, rows.get(3).get("allowed"));
        assertEquals("NO_RIGHT", rows.get(3).get("reason"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void recalculationDeletesDerivedValues() throws Exception {
        String from = "{\"from\":\"" + T0.plusMinutes(90) + "\"}";
        WebEdit.Reply reply = WebDataSettings.recalculate(ctx, METER, from);
        assertEquals(200, reply.status);
        Map<String, Object> result = (Map<String, Object>) reply.body;
        assertEquals(4L, result.get("rows"));
        assertEquals(8L, result.get("samples"));
        assertTrue(((List<?>) result.get("failed")).isEmpty());
        for (long row : new long[]{CLEAN, MATH, OUT, OUT2}) assertEquals(2, env.count(row, "Value"));
        for (long row : new long[]{METER, SUB, RAW, OUT_CLEAN}) assertEquals("untouched " + row, 4, env.count(row, "Value"));
        /* Last Run: the first stays, runs after "from" are removed */
        assertEquals(2, env.count(MATH, "Last Run"));
        assertEquals(T0.plusHours(1).toString(), env.latest(MATH, "Last Run"));
        /* end of the chain first, logged per row */
        List<String> resets = new ArrayList<>();
        for (String line : env.log) {
            if (line.startsWith("DELETE_SAMPLE") && line.contains(":Value|") && line.endsWith("web:admin-recalculate")) resets.add(line);
        }
        assertEquals(4, resets.size());
        assertTrue(resets.get(0), resets.get(0).startsWith("DELETE_SAMPLE " + OUT2 + ":Value|"));
        assertTrue(resets.get(3).startsWith("DELETE_SAMPLE " + CLEAN + ":Value|"));
        assertTrue(resets.get(3).endsWith("|2|web:admin-recalculate"));

        /* all values; API keys are refused */
        WebDataSettings.recalculate(ctx, CALC, "{\"from\":null}");
        assertEquals(0, env.count(OUT, "Value"));
        assertEquals(0, env.count(OUT2, "Value"));
        assertEquals(2, env.count(CLEAN, "Value"));
        env.interactive = false;
        assertEquals("403", code(() -> WebDataSettings.recalculate(ctx, METER, "{}")));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void deleteSamplesWithDependents() throws Exception {
        WebEdit.Reply reply = WebObjects.deleteSamples(ctx, METER, "Value", null, T0.plusHours(2).toString(), T0.plusHours(3).toString(), true, "Wrong values");
        assertEquals(200, reply.status);
        Map<String, Object> dependents = (Map<String, Object>) ((Map<String, Object>) reply.body).get("dependents");
        assertEquals(4L, dependents.get("rows"));
        assertEquals(8L, dependents.get("samples"));
        assertEquals("the clean data of the sum has values but no write right", 1L, dependents.get("skipped"));
        assertEquals(2, env.count(METER, "Value"));
        assertEquals(2, env.count(CLEAN, "Value"));
        assertEquals("plain data below the row stays", 4, env.count(SUB, "Value"));
        assertEquals("no write right", 4, env.count(OUT_CLEAN, "Value"));
        assertFalse(((Map<String, Object>) WebObjects.deleteSamples(ctx, RAW, "Value", null, T0.toString(), T0.toString()).body).containsKey("dependents"));
    }

    // ---------------------------------------------------------------- bulk changes

    @Test
    @SuppressWarnings("unchecked")
    public void bulkManualLimits() throws Exception {
        env.sample(CLEAN, "Limits Configuration", T0, "[{\"name\":\"Stufe 1\",\"min\":\"0\",\"max\":\"10\",\"typeOfSubstituteValue\":\"x\"}]");
        String body = "{\"action\":\"limits\",\"options\":{\"mode\":\"manual\",\"step1Max\":100,\"step2Min\":-5,\"step2Max\":\"200\"}}";
        Map<String, Object> preview = WebDataSettings.bulkPreview(ctx, ORG, body);
        List<Map<String, Object>> objects = (List<Map<String, Object>>) preview.get("objects");
        assertEquals(2, preview.get("count"));
        assertEquals(1, preview.get("allowedCount"));
        assertEquals(CLEAN, objects.get(0).get("id"));
        assertNotNull(objects.get(0).get("classLabel"));
        assertEquals("aus · Stufe 1: 0 … 10", objects.get(0).get("before"));
        assertEquals("Stufe 1: 0 … 100 · Stufe 2: -5 … 200", objects.get(0).get("after"));
        assertEquals("NO_RIGHT", objects.get(1).get("reason"));

        Map<String, Object> result = (Map<String, Object>) WebDataSettings.bulkApply(ctx, ORG, body).body;
        assertEquals(1, result.get("changed"));
        assertEquals(1, ((List<?>) result.get("failed")).size());
        JsonNode config = MAPPER.readTree(env.latest(CLEAN, "Limits Configuration"));
        assertEquals("100", config.get(0).get("max").asText());
        assertEquals("x", config.get(0).get("typeOfSubstituteValue").asText());
        assertEquals("-5", config.get(1).get("min").asText());
        assertEquals("true", env.latest(CLEAN, "Limits Enabled"));
        assertTrue(env.log.stream().anyMatch(l -> l.equals("CREATE_SAMPLE " + CLEAN + ":Limits Configuration|1|web:admin-bulk-limits")));
        assertNull(env.latest(OUT_CLEAN, "Limits Configuration"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void bulkAutoLimits() throws Exception {
        String body = "{\"action\":\"limits\",\"options\":{\"mode\":\"auto\",\"from\":\"" + T0 + "\",\"until\":\"" + T0.plusHours(3) + "\"}}";
        WebDataSettings.bulkApply(ctx, CLEAN, body);
        JsonNode config = MAPPER.readTree(env.latest(CLEAN, "Limits Configuration"));
        assertEquals("0", config.get(0).get("min").asText());
        assertEquals(4.6, config.get(0).get("max").asDouble(), 1e-9);
        assertEquals(9.2, config.get(1).get("max").asDouble(), 1e-9);
        /* no values in the range */
        String empty = "{\"action\":\"limits\",\"options\":{\"mode\":\"auto\",\"from\":\"" + T0.plusYears(1) + "\",\"until\":\"" + T0.plusYears(2) + "\"}}";
        Map<String, Object> preview = WebDataSettings.bulkPreview(ctx, CLEAN, empty);
        assertEquals("NO_VALUES", ((List<Map<String, Object>>) preview.get("objects")).get(0).get("reason"));
        assertEquals("400", code(() -> WebDataSettings.bulkApply(ctx, CLEAN, "{\"action\":\"limits\",\"options\":{\"mode\":\"auto\"}}")));
    }

    @Test
    public void bulkGapFillingMultiplierUnitPeriodEnabled() throws Exception {
        String gap = "{\"action\":\"gapFilling\",\"options\":{\"config\":[{\"name\":\"Stufe 1\",\"type\":\"STATIC\",\"boundary\":\"900000\"}]}}";
        WebDataSettings.bulkApply(ctx, DATA_DIR, gap);
        assertTrue(env.latest(CLEAN, "Gap Filling Config").contains("STATIC"));
        assertEquals("true", env.latest(CLEAN, "GapFilling Enabled"));
        assertEquals(WebObjects.CODE_INVALID_VALUE, code(() -> WebDataSettings.bulkApply(ctx, DATA_DIR,
                "{\"action\":\"gapFilling\",\"options\":{\"config\":[{\"type\":\"STATIC\",\"boundary\":\"-5\"}]}}")));

        DateTime validFrom = new DateTime(2026, 6, 1, 0, 0);
        env.sample(CLEAN, "Value Multiplier", validFrom, "1.0");
        WebDataSettings.bulkApply(ctx, DATA_DIR, "{\"action\":\"multiplier\",\"options\":{\"multiplier\":4,\"differential\":true,\"validFrom\":\"" + validFrom + "\"}}");
        assertEquals("4.0", env.latest(CLEAN, "Value Multiplier"));
        assertEquals("replaced at the same time", 1, env.count(CLEAN, "Value Multiplier"));
        assertEquals("true", env.latest(CLEAN, "Conversion to Differential"));

        WebDataSettings.bulkApply(ctx, DATA_DIR, "{\"action\":\"unitPeriod\",\"options\":{\"unit\":\"kWh\",\"period\":\"PT15M\",\"validFrom\":\"" + validFrom + "\"}}");
        JsonAttribute settings = env.settings.get(METER + ":Value");
        assertEquals("kWh", settings.getInputUnit().getLabel());
        assertEquals("kWh", settings.getDisplayUnit().getLabel());
        assertEquals("PT15M", settings.getInputSampleRate());
        assertEquals("PT15M", env.latest(MATH, "Period"));
        assertNull("no write right", env.settings.get(OUT_CLEAN + ":Value"));
        assertEquals("400", code(() -> WebDataSettings.bulkApply(ctx, DATA_DIR, "{\"action\":\"unitPeriod\",\"options\":{\"period\":\"PT1H\"}}")));

        WebDataSettings.bulkApply(ctx, ORG, "{\"action\":\"enabled\",\"options\":{\"enabled\":false,\"className\":\"Calculation\"}}");
        assertEquals("false", env.latest(CALC, "Enabled"));
        assertEquals("false", env.latest(CALC3, "Enabled"));
        assertNull("other classes unchanged", env.latest(CLEAN, "Enabled"));
        assertEquals("400", code(() -> WebDataSettings.bulkApply(ctx, ORG, "{\"action\":\"nope\"}")));
    }

    @Test
    public void bulkLimitsTheNumberOfObjects() throws Exception {
        for (int i = 0; i < WebDataSettings.MAX_BULK; i++) {
            long id = 100_000 + i;
            env.add(id, "Rechnung " + i, "Calculation", CALC_DIR);
        }
        assertEquals(WebDataSettings.CODE_TOO_MANY, code(() -> {
            WebDataSettings.bulkPreview(ctx, ORG, "{\"action\":\"enabled\",\"options\":{\"enabled\":true}}");
            return null;
        }));
        env.interactive = false;
        assertEquals("403", code(() -> WebDataSettings.bulkApply(ctx, CALC, "{\"action\":\"enabled\",\"options\":{\"enabled\":true}}")));
    }

    @Test
    public void bulkSummaryTexts() {
        assertEquals("aus · Stufe 1: 0 … 27,5", WebDataSettings.limitsSummary("false", "[{\"min\":\"0\",\"max\":\"27.5\"}]", "de"));
        assertEquals("Step 1: 0 … 27.5", WebDataSettings.limitsSummary("true", "[{\"min\":\"0\",\"max\":\"27.5\"}]", "en"));
        assertEquals("–", WebDataSettings.limitsSummary("true", null, "de"));
        assertEquals("Mittelwert bis 30 Tg. · letzter Wert bis 15 min", WebDataSettings.gapSummary("true",
                "[{\"type\":\"AVERAGE\",\"boundary\":\"2592000000\"},{\"type\":\"STATIC\",\"boundary\":\"900000\"}]", "de"));
        assertEquals("off · interpolation up to 2 h", WebDataSettings.gapSummary("false",
                "[{\"type\":\"INTERPOLATION\",\"boundary\":\"7200000\"}]", "en"));
    }
}
