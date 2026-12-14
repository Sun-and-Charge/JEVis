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
import org.jevis.commons.iso.Medium;
import org.jevis.commons.ws.json.JsonObject;
import org.joda.time.DateTime;
import org.joda.time.DateTimeUtils;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.ResourceWebCo2Test.*;
import static org.junit.Assert.*;

/** R17 targets and the comparison of actual, previous year and target; action plan media; neutral test data. */
public class ResourceWebTargetsTest {

    WebObjectsTest.Fake env;
    WebObjects.Ctx ctx;
    DateTimeZone zone;

    @Before
    public void setUp() {
        env = fixture();
        zone = DateTimeZone.getDefault();
        ctx = new WebObjects.Ctx(env, "de");
    }

    void monthly(long row, int year, double... values) {
        for (int m = 0; m < values.length; m++) {
            env.sample(row, "Value", new DateTime(year, m + 1, 1, 0, 0, zone), String.valueOf(values[m]));
        }
    }

    JsonNode compare(String body) throws Exception {
        return json(ResourceWebTargets.compare(ctx, body));
    }

    // ---------------------------------------------------------------- targets

    @Test
    public void readAndWriteTargets() throws Exception {
        JsonNode targets = json(ResourceWebTargets.targets(ctx, MAIN_CLEAN));
        assertEquals(0, targets.get("targets").size());
        assertEquals("kWh", targets.get("unit").asText());
        assertEquals(MAIN, targets.get("dataId").asLong());
        assertTrue(targets.get("canWrite").asBoolean());

        env.sample(MAIN, "Targets", day(zone, 2025, 1, 1), "{\"targets\": [{\"year\": 2026, \"mode\": \"ABSOLUTE\", \"value\": 5, \"note\": \"alt\"}], \"by\": \"demo\"}");
        WebEdit.Reply reply = ResourceWebTargets.putTargets(ctx, MAIN_CLEAN,
                "{\"targets\": [{\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2025, \"percent\": 10}]}");
        assertEquals(200, reply.status);
        JsonNode stored = MAPPER.readTree(env.latest(MAIN, "Targets"));
        assertEquals("written on the data object", "demo", stored.get("by").asText());
        assertEquals("unknown keys kept", "alt", stored.get("targets").get(0).get("note").asText());
        assertEquals("REDUCTION", stored.get("targets").get(0).get("mode").asText());
        assertNull(env.latest(MAIN_CLEAN, "Targets"));
        assertEquals(1, body(reply).get("targets").size());
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("CREATE_SAMPLE " + MAIN + ":Targets") && l.endsWith("web:targets")));
    }

    @Test
    public void targetValidationAndRights() throws Exception {
        WebEdit.Reply reply = call(store -> ResourceWebTargets.putTargets(ctx, MAIN,
                "{\"targets\": [{\"year\": 1990, \"mode\": \"ABSOLUTE\", \"value\": -1}, {\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2027, \"percent\": 200}]}"));
        assertEquals(400, reply.status);
        assertTrue(body(reply).get("messages").size() >= 4);
        assertEquals(400, call(store -> ResourceWebTargets.putTargets(ctx, MAIN, "{}")).status);
        assertEquals(404, call(store -> ResourceWebTargets.putTargets(ctx, DATA_DIR, "{\"targets\": []}")).status);
        env.writable.remove(MAIN);
        reply = call(store -> ResourceWebTargets.putTargets(ctx, MAIN_CLEAN, "{\"targets\": []}"));
        assertEquals(403, reply.status);
        assertFalse(json(ResourceWebTargets.targets(ctx, MAIN_CLEAN)).get("canWrite").asBoolean());
        env.unreadable.add(MAIN_CLEAN);
        assertEquals(404, call(store -> WebEdit.Reply.ok(ResourceWebTargets.targets(ctx, MAIN_CLEAN))).status);
    }

    // ---------------------------------------------------------------- comparison of a row

    @Test
    public void compareSingleRow() throws Exception {
        monthly(MAIN_CLEAN, 2025, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100, 100);
        monthly(MAIN_CLEAN, 2026, 90, 110, 0);
        env.samples.get(MAIN_CLEAN + ":Value").get(new DateTime(2026, 2, 1, 0, 0, zone).getMillis()).setNote("split(50)");
        env.sample(MAIN, "Targets", day(zone, 2025, 6, 1), "{\"targets\": [{\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2025, \"percent\": 10}]}");
        JsonNode result = compare("{\"objectId\": " + MAIN + ", \"kind\": \"CONSUMPTION\", \"year\": 2026}");
        assertEquals("kWh", result.get("unit").asText());
        assertEquals(1, result.get("rows").size());
        assertEquals(MAIN_CLEAN, result.get("rows").get(0).get("id").asLong());
        JsonNode months = result.get("months");
        assertEquals(12, months.size());
        JsonNode jan = months.get(0);
        assertEquals("2026-01", jan.get("month").asText());
        assertEquals(90d, jan.get("actual").asDouble(), 1e-9);
        assertEquals(100d, jan.get("previousYear").asDouble(), 1e-9);
        assertEquals("1080 by the flat base year profile", 90d, jan.get("target").asDouble(), 1e-9);
        assertEquals(-10d, jan.get("deltaPrevious").asDouble(), 1e-9);
        assertEquals(-10d, jan.get("deltaPreviousPct").asDouble(), 1e-9);
        assertEquals(0d, jan.get("deltaTarget").asDouble(), 1e-9);
        assertTrue(jan.get("est").isNull());
        assertEquals(0.5, months.get(1).get("est").asDouble(), 1e-9);
        assertEquals("0 is a value", 0d, months.get(2).get("actual").asDouble(), 1e-9);
        assertTrue("no value: null", months.get(3).get("actual").isNull());
        assertTrue(months.get(3).get("deltaPrevious").isNull());
        JsonNode year = result.get("year");
        assertEquals(200d, year.get("actual").asDouble(), 1e-9);
        assertEquals("year to date", 300d, year.get("previousYear").asDouble(), 1e-9);
        assertEquals(270d, year.get("target").asDouble(), 1e-9);
        assertTrue(result.get("notes").toString().contains("bis einschließlich März 2026"));
    }

    /** months are counted in the site's time zone: 01.01. 00:00 Berlin is 31.12. 23:00 on a UTC server */
    @Test
    public void monthsInTheSiteTimeZone() throws Exception {
        DateTimeZone previous = DateTimeZone.getDefault();
        DateTimeZone berlin = DateTimeZone.forID("Europe/Berlin");
        try {
            DateTimeZone.setDefault(DateTimeZone.UTC);
            ctx = new WebObjects.Ctx(env, "de");
            env.siteZone = berlin;
            for (int m = 1; m <= 3; m++) {
                env.sample(MAIN_CLEAN, "Value", new DateTime(2026, m, 1, 0, 0, berlin), String.valueOf(10 * m));
            }
            JsonNode months = compare("{\"objectId\": " + MAIN + ", \"kind\": \"CONSUMPTION\", \"year\": 2026}").get("months");
            assertEquals(10d, months.get(0).get("actual").asDouble(), 1e-9);
            assertEquals(20d, months.get(1).get("actual").asDouble(), 1e-9);
            assertEquals(30d, months.get(2).get("actual").asDouble(), 1e-9);
        } finally {
            DateTimeZone.setDefault(previous);
        }
    }

    /** a reduction against a base year with only two months: targets only for those months, no yearly target */
    @Test
    public void reductionAgainstAnIncompleteBaseYear() throws Exception {
        env.sample(MAIN_CLEAN, "Value", new DateTime(2025, 11, 1, 0, 0, zone), "200");
        env.sample(MAIN_CLEAN, "Value", new DateTime(2025, 12, 1, 0, 0, zone), "100");
        monthly(MAIN_CLEAN, 2026, 50, 50, 50, 50, 50, 50, 50, 50, 50, 50, 170);
        env.sample(MAIN, "Targets", day(zone, 2025, 6, 1), "{\"targets\": [{\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2025, \"percent\": 10}]}");
        JsonNode result = compare("{\"objectId\": " + MAIN + ", \"kind\": \"CONSUMPTION\", \"year\": 2026}");
        JsonNode months = result.get("months");
        assertTrue("no base value in January", months.get(0).get("target").isNull());
        assertEquals(180d, months.get(10).get("target").asDouble(), 1e-9);
        assertEquals(-10d, months.get(10).get("deltaTarget").asDouble(), 1e-9);
        assertEquals(90d, months.get(11).get("target").asDouble(), 1e-9);
        assertTrue("no yearly target from two months", result.get("year").get("target").isNull());
        assertTrue(result.get("notes").toString().contains("Ziel nur für diese Monate"));
    }

    @Test
    public void percentNullForZeroReference() throws Exception {
        monthly(MAIN_CLEAN, 2025, 0, 50);
        monthly(MAIN_CLEAN, 2026, 10, 60);
        JsonNode result = compare("{\"objectId\": " + MAIN_CLEAN + ", \"kind\": \"CONSUMPTION\", \"year\": 2026}");
        JsonNode jan = result.get("months").get(0);
        assertEquals(10d, jan.get("deltaPrevious").asDouble(), 1e-9);
        assertTrue("previous year 0", jan.get("deltaPreviousPct").isNull());
        assertTrue("no target", jan.get("target").isNull());
        assertTrue(jan.get("deltaTargetPct").isNull());
        assertEquals(20d, result.get("months").get(1).get("deltaPreviousPct").asDouble(), 1e-9);
        assertTrue(result.get("notes").toString().contains("Kein Ziel für 2026"));
    }

    @Test
    public void absoluteTargetByDaysAndNormalisedRow() throws Exception {
        env.sample(MAIN, "Targets", day(zone, 2025, 6, 1), "{\"targets\": [{\"year\": 2026, \"mode\": \"ABSOLUTE\", \"value\": 365}]}");
        monthly(MAIN_CLEAN, 2026, 1);
        monthly(SUB_CLEAN, 2026, 40);
        monthly(SUB_CLEAN, 2025, 20);
        JsonNode result = compare("{\"objectId\": " + MAIN_CLEAN + ", \"kind\": \"CONSUMPTION\", \"year\": 2026, \"normalisedRowId\": " + SUB + "}");
        JsonNode jan = result.get("months").get(0);
        assertEquals("actual from the normalised row", 40d, jan.get("actual").asDouble(), 1e-9);
        assertEquals(20d, jan.get("previousYear").asDouble(), 1e-9);
        assertEquals("by days", 31d, jan.get("target").asDouble(), 1e-9);
        assertEquals(28d, result.get("months").get(1).get("target").asDouble(), 1e-9);
    }

    @Test
    public void compareValidation() throws Exception {
        WebEdit.Reply reply = call(store -> WebEdit.Reply.ok(ResourceWebTargets.compare(ctx, "{\"kind\": \"X\", \"year\": 1800}")));
        assertEquals(400, reply.status);
        assertEquals(3, body(reply).get("messages").size());
        assertEquals("medium required for a total", 400, call(store -> WebEdit.Reply.ok(ResourceWebTargets.compare(ctx,
                "{\"objectId\": " + ORG + ", \"kind\": \"CONSUMPTION\", \"year\": 2026}"))).status);
        assertEquals(400, call(store -> WebEdit.Reply.ok(ResourceWebTargets.compare(ctx,
                "{\"objectId\": " + ORG + ", \"kind\": \"CONSUMPTION\", \"year\": 2026, \"medium\": \"GAS\", \"normalisedRowId\": " + MAIN + "}"))).status);
        assertEquals("no CO₂ row yet", 400, call(store -> WebEdit.Reply.ok(ResourceWebTargets.compare(ctx,
                "{\"objectId\": " + MAIN + ", \"kind\": \"CO2\", \"year\": 2026}"))).status);
        env.unreadable.add(ORG);
        assertEquals(404, call(store -> WebEdit.Reply.ok(ResourceWebTargets.compare(ctx,
                "{\"objectId\": " + ORG + ", \"kind\": \"CO2\", \"year\": 2026}"))).status);
    }

    // ---------------------------------------------------------------- comparison of a scope

    @Test
    public void scopeConsumptionSumAndTargets() throws Exception {
        monthly(MAIN_CLEAN, 2026, 100, 100);
        monthly(SUB_CLEAN, 2026, 10);
        monthly(BY_METER_CLEAN, 2026, 1000);
        env.sample(MAIN, "Targets", day(zone, 2025, 6, 1), "{\"targets\": [{\"year\": 2026, \"mode\": \"ABSOLUTE\", \"value\": 365}]}");
        JsonNode result = compare("{\"objectId\": " + ORG + ", \"kind\": \"CONSUMPTION\", \"year\": 2026, \"medium\": \"ELECTRICITY\"}");
        assertEquals("main and sub meter count (nested: warning only), the meter row does not", 2, result.get("rows").size());
        assertEquals(110d, result.get("months").get(0).get("actual").asDouble(), 1e-9);
        assertTrue("the sub meter has no target", result.get("months").get(0).get("target").isNull());
        assertTrue(result.get("notes").toString().contains("Unterzähler Strom"));
        env.sample(SUB, "Targets", day(zone, 2025, 6, 1), "{\"targets\": [{\"year\": 2026, \"mode\": \"ABSOLUTE\", \"value\": 730}]}");
        result = compare("{\"objectId\": " + ORG + ", \"kind\": \"CONSUMPTION\", \"year\": 2026, \"medium\": \"ELECTRICITY\"}");
        assertEquals("sum of the row targets", 93d, result.get("months").get(0).get("target").asDouble(), 1e-9);
        JsonNode feb = result.get("months").get(1);
        assertEquals("February: only the main meter has a value", "INCOMPLETE", feb.get("status").asText());
        assertEquals(1, feb.get("rowsWithValue").asInt());
        assertEquals(2, feb.get("rowCount").asInt());
        assertEquals("the value is shown", 100d, feb.get("actual").asDouble(), 1e-9);
        assertTrue("but not compared", feb.get("deltaTarget").isNull());
        assertTrue(result.get("months").get(0).get("status").isNull());
        assertEquals("the year: January only (like for like)", 31 + 62, result.get("year").get("target").asDouble(), 1e-9);
        assertEquals("2026-01", result.get("year").get("lastMonth").asText());
        assertTrue(result.get("notes").toString().contains("Februar 2026 unvollständig (1 von 2 Zeilen"));
        assertTrue(result.get("notes").toString().contains("es fehlt: Unterzähler Strom"));
    }

    @Test
    public void runningMonthIsNotCompared() throws Exception {
        DateTimeUtils.setCurrentMillisFixed(new DateTime(2026, 3, 14, 12, 0, zone).getMillis());
        try {
            monthly(MAIN_CLEAN, 2025, 100, 100, 100);
            monthly(MAIN_CLEAN, 2026, 90, 95, 40);
            JsonNode result = compare("{\"objectId\": " + MAIN + ", \"kind\": \"CONSUMPTION\", \"year\": 2026}");
            JsonNode march = result.get("months").get(2);
            assertEquals("RUNNING", march.get("status").asText());
            assertEquals(40d, march.get("actual").asDouble(), 1e-9);
            assertEquals(100d, march.get("previousYear").asDouble(), 1e-9);
            assertTrue("half a month against a whole one: no deviation", march.get("deltaPrevious").isNull());
            assertTrue("a single row has no row counts", march.get("rowCount").isNull());
            assertEquals(185d, result.get("year").get("actual").asDouble(), 1e-9);
            assertEquals(200d, result.get("year").get("previousYear").asDouble(), 1e-9);
            assertEquals("2026-02", result.get("year").get("lastMonth").asText());
            assertTrue(result.get("notes").toString().contains("März 2026 läuft noch"));
            assertTrue(result.get("notes").toString().contains("bis einschließlich Februar 2026"));
            /* a past year has no running month */
            assertTrue(compare("{\"objectId\": " + MAIN + ", \"kind\": \"CONSUMPTION\", \"year\": 2025}").get("months").get(2).get("status").isNull());
        } finally {
            DateTimeUtils.setCurrentMillisSystem();
        }
    }

    @Test
    public void scopeMixedUnits() throws Exception {
        env.sample(GAS, "Medium", day(zone, 2021, 1, 1), "ELECTRICITY");
        WebEdit.Reply reply = call(store -> WebEdit.Reply.ok(ResourceWebTargets.compare(ctx,
                "{\"objectId\": " + ORG + ", \"kind\": \"CONSUMPTION\", \"year\": 2026, \"medium\": \"ELECTRICITY\"}")));
        assertEquals(400, reply.status);
        assertEquals(Arrays.asList("MWh", "kWh"), Arrays.asList(body(reply).get("units").get(0).asText(), body(reply).get("units").get(1).asText()));
        assertTrue(body(reply).get("messages").get(0).asText().contains("MWh"));
    }

    @Test
    public void scopeCo2() throws Exception {
        ResourceWebCo2.setup(ctx, ORG, "{\"rowIds\": [" + MAIN_CLEAN + ", " + GAS_CLEAN + "]}");
        JsonNode site = json(ResourceWebCo2.site(ctx, ORG));
        long mainCo2 = rowOf(site, MAIN_CLEAN).get("co2RowId").asLong();
        long gasCo2 = rowOf(site, GAS_CLEAN).get("co2RowId").asLong();
        monthly(mainCo2, 2026, 40);
        monthly(gasCo2, 2026, 60);
        monthly(gasCo2, 2025, 50);
        JsonNode result = compare("{\"objectId\": " + ORG + ", \"kind\": \"CO2\", \"year\": 2026}");
        assertEquals("kg", result.get("unit").asText());
        assertEquals(2, result.get("rows").size());
        assertEquals(100d, result.get("months").get(0).get("actual").asDouble(), 1e-9);
        assertEquals(50d, result.get("months").get(0).get("previousYear").asDouble(), 1e-9);
        assertEquals(100d, result.get("months").get(0).get("deltaPreviousPct").asDouble(), 1e-9);
        assertTrue("the sub meter counts but has no CO₂ row", result.get("notes").toString().contains("Unterzähler Strom"));
        /* a single row: its CO₂ row */
        result = compare("{\"objectId\": " + GAS + ", \"kind\": \"CO2\", \"year\": 2026}");
        assertEquals(60d, result.get("months").get(0).get("actual").asDouble(), 1e-9);
        assertEquals("kg", result.get("unit").asText());
        /* the building has no counted rows */
        result = compare("{\"objectId\": " + BUILDING + ", \"kind\": \"CO2\", \"year\": 2026}");
        assertEquals(0, result.get("rows").size());
        assertTrue(result.get("months").get(0).get("actual").isNull());
    }

    // ---------------------------------------------------------------- action plan media

    @Test
    public void planMediaUseTheSiteTable() throws Exception {
        WebCo2.Model model = new WebCo2.Model(ctx);
        long now = new DateTime(2026, 6, 1, 0, 0, zone).getMillis();
        List<Medium> media = Medium.parseList(env.latest(PLAN, "Custom Medium"));
        Map<String, Object> power = WebCo2.planMedium(model, PLAN, media.get(0), now);
        assertEquals(0.38, (Double) power.get("co2"), 1e-9);
        assertEquals(0.5, (Double) power.get("ownCo2"), 1e-9);
        assertEquals("ELECTRICITY", power.get("dataMedium"));
        JsonNode source = json(power.get("co2Source"));
        assertEquals("TABLE", source.get("kind").asText());
        assertEquals(F_POWER, source.get("factorId").asLong());
        assertEquals("2026-01-01", source.get("validFrom").asText());
        Map<String, Object> heat = WebCo2.planMedium(model, PLAN, media.get(1), now);
        assertEquals(0.2, (Double) heat.get("co2"), 1e-9);
        assertEquals("PLAN", json(heat.get("co2Source")).get("kind").asText());
        assertEquals("HEAT", heat.get("dataMedium"));
        Map<String, Object> wood = WebCo2.planMedium(model, PLAN, media.get(2), now);
        assertNull(wood.get("dataMedium"));
        Map<String, Object> process = WebCo2.planMedium(model, PLAN, media.get(3), now);
        assertEquals("stored dataMedium, kg/kWh table value", 0.201, (Double) process.get("co2"), 1e-9);

        JsonObject plan = env.object(PLAN);
        ResourceWebModules.Lookup lookup = new ResourceWebModules.Lookup(env.objects.values(), env.objects.values(), env.parents);
        Map<String, Object> json = ResourceWebIso.actionPlanJson(plan, name -> env.latest(PLAN, name), Collections.emptyList(),
                id -> null, id -> null, id -> 0, lookup, new LocalDate(2026, 6, 1), zone,
                medium -> WebCo2.planMedium(model, PLAN, medium, now));
        JsonNode first = json(json).get("media").get(0);
        assertEquals(0.38, first.get("co2").asDouble(), 1e-9);
        assertEquals("TABLE", first.get("co2Source").get("kind").asText());
        /* without a model (old signature): the plan's own value */
        json = ResourceWebIso.actionPlanJson(plan, name -> env.latest(PLAN, name), Collections.emptyList(),
                id -> null, id -> null, id -> 0, lookup, new LocalDate(2026, 6, 1), zone);
        first = json(json).get("media").get(0);
        assertEquals(0.5, first.get("co2").asDouble(), 1e-9);
        assertEquals("PLAN", first.get("co2Source").get("kind").asText());
        assertEquals("ELECTRICITY", first.get("dataMedium").asText());
    }
}
