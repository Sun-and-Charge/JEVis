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
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonObject;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.ResourceWebCo2Test.*;
import static org.jevis.rest.web.WebObjectsTest.type;
import static org.junit.Assert.*;

/**
 * Regression model rows (item 04 A): preview, create, read, change check, recalculation and list on the fake
 * environment of the CO₂ tests; target = gas, drivers = heat and water, daily values y = 5 + 2·x1 + 0.1·x2.
 */
public class WebRegressionModelsTest {

    WebObjectsTest.Fake env;
    WebObjects.Ctx ctx;
    DateTimeZone zone;
    final DateTime now = new DateTime(2026, 12, 15, 10, 0, DateTimeZone.getDefault());
    final Map<Long, TreeMap<Long, Double>> values = new HashMap<>();
    WebRegressionModels.Series series;

    @Before
    public void setUp() {
        env = fixture();
        env.classes.get("Calculation").getTypes().add(type("Calculation", "Regression Model", PrimitiveType.STRING, "Text Area", 6));
        env.classes.get("Input").getTypes().add(type("Input", "Aggregation Period", PrimitiveType.STRING, "Dynamic Enum", 3));
        zone = DateTimeZone.getDefault();
        ctx = new WebObjects.Ctx(env, "de");
        Random random = new Random(3);
        TreeMap<Long, Double> y = new TreeMap<>(), x1 = new TreeMap<>(), x2 = new TreeMap<>();
        for (LocalDate d = new LocalDate(2024, 12, 1); d.isBefore(new LocalDate(2026, 12, 15)); d = d.plusDays(1)) {
            long t = d.toDateTimeAtStartOfDay(zone).getMillis();
            double a = random.nextDouble() * 20, b = random.nextDouble() * 100;
            x1.put(t, a);
            x2.put(t, b);
            y.put(t, 5 + 2 * a + 0.1 * b);
        }
        values.put(GAS_CLEAN, y);
        values.put(HEAT_CLEAN, x1);
        values.put(WATER_CLEAN, x2);
        series = (rowId, aggregation, from, to) -> {
            assertEquals("DAILY", aggregation);
            TreeMap<Long, Double> all = values.getOrDefault(rowId, new TreeMap<>());
            return new TreeMap<>(all.subMap(from.getMillis(), true, to.getMillis(), false));
        };
    }

    static String body(String name, String period) {
        return "{" + (name != null ? "\"name\":\"" + name + "\"," : "") + "\"target\":" + GAS + ",\"drivers\":[" + HEAT_CLEAN + "," + WATER
                + "],\"aggregation\":\"DAILY\",\"period\":" + period + "}";
    }

    static final String FIXED_2025 = "{\"mode\":\"FIXED\",\"from\":\"2025-01-01\",\"to\":\"2026-01-01\"}";

    @Test
    public void preview() throws Exception {
        JsonNode fit = json(WebRegressionModels.preview(ctx, series, body(null, FIXED_2025), now));
        assertTrue(fit.toString(), fit.get("ok").asBoolean());
        assertEquals(365, fit.get("n").asInt());
        assertEquals(5, fit.get("coefficients").get(0).asDouble(), 1e-6);
        assertEquals(2, fit.get("coefficients").get(1).asDouble(), 1e-6);
        assertEquals(0.1, fit.get("coefficients").get(2).asDouble(), 1e-6);
        assertEquals("2025-01-01", fit.get("period").get("from").asText());
        assertTrue(fit.get("expression").asText().contains("* #{x2}"));

        /* relative: 3 months up to the newest complete day (14.12.2026) */
        fit = json(WebRegressionModels.preview(ctx, series, body(null, "{\"mode\":\"RELATIVE\",\"months\":3}"), now));
        assertEquals("2026-12-15", fit.get("period").get("to").asText());
        assertEquals("2026-09-15", fit.get("period").get("from").asText());

        /* too few points */
        fit = json(WebRegressionModels.preview(ctx, series, body(null, "{\"mode\":\"FIXED\",\"from\":\"2026-12-10\",\"to\":\"2026-12-12\"}"), now));
        assertFalse(fit.get("ok").asBoolean());
        assertEquals("TOO_FEW_POINTS", fit.get("problem").asText());
    }

    @Test
    public void validation() throws Exception {
        WebEdit.Reply reply = call(store -> WebRegressionModels.create(ctx, series, "{\"target\":\"x\",\"drivers\":[],\"aggregation\":\"HOURLY\",\"period\":{\"mode\":\"X\"}}", now));
        assertEquals(400, reply.status);
        String text = String.valueOf(reply.body);
        for (String part : new String[]{"Missing name", "Missing target", "At least one driver", "aggregation must be", "period.mode"}) {
            assertTrue(text, text.contains(part));
        }
        reply = call(store -> WebRegressionModels.create(ctx, series, body("M", "{\"mode\":\"FIXED\",\"from\":\"2026-01-01\",\"to\":\"2025-01-01\"}"), now));
        assertTrue(String.valueOf(reply.body).contains("from must be before to"));
        reply = call(store -> WebRegressionModels.create(ctx, series, body("M", "{\"mode\":\"RELATIVE\"}"), now));
        assertTrue(String.valueOf(reply.body).contains("Invalid relative period"));
        reply = call(store -> WebRegressionModels.preview(ctx, series, body(null, FIXED_2025).replace(String.valueOf(WATER), "999"), now) != null ? WebEdit.Reply.ok(null) : null);
        assertEquals(404, reply.status);
        /* a data row and its own clean data are the same row */
        reply = call(store -> WebRegressionModels.preview(ctx, series, body(null, FIXED_2025).replace(String.valueOf(WATER), String.valueOf(GAS_CLEAN)), now) != null ? WebEdit.Reply.ok(null) : null);
        assertEquals(400, reply.status);
        reply = call(store -> WebRegressionModels.preview(ctx, series, body(null, FIXED_2025).replace(String.valueOf(WATER), "999"), now) != null ? WebEdit.Reply.ok(null) : null);
        assertEquals(404, reply.status);
    }

    @Test
    public void createReadRefitList() throws Exception {
        WebEdit.Reply reply = call(store -> WebRegressionModels.create(ctx, series, body("Gas-Modell", FIXED_2025), now));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        JsonNode model = json(reply.body);

        JsonObject calcRoot = env.child(ORG, "Berechnungen");
        JsonObject expectedCalc = env.child(calcRoot.getId(), "Gas-Modell – Erwartungswert");
        JsonObject deviationCalc = env.child(calcRoot.getId(), "Gas-Modell – Abweichung");
        assertNotNull(expectedCalc);
        assertNotNull(deviationCalc);
        assertEquals(expectedCalc.getId(), model.get("calc").asLong());
        assertEquals(deviationCalc.getId(), model.get("deviation").asLong());
        assertTrue(model.get("canWrite").asBoolean());

        JsonObject expectedRow = env.child(DATA_DIR, "Gas-Modell – Erwartungswert");
        JsonObject deviationRow = env.child(DATA_DIR, "Gas-Modell – Abweichung");
        assertEquals(expectedRow.getId(), model.get("outputs").get("expected").asLong());
        assertEquals(deviationRow.getId(), model.get("outputs").get("deviation").asLong());
        JsonObject clean = childOfClass(env, expectedRow.getId(), "Clean Data");
        assertEquals("[" + GAS_CLEAN + "," + GAS + "]", model.get("targetRows").toString());
        assertEquals(GAS_CLEAN, model.get("target").asLong());
        assertEquals("EXPECTED", model.get("outputRows").get(String.valueOf(clean.getId())).asText());
        assertEquals("DEVIATION", model.get("outputRows").get(String.valueOf(deviationRow.getId())).asText());
        assertEquals("P1D", env.latest(clean.getId(), "Period"));
        assertEquals("true", env.latest(clean.getId(), "Value is a Quantity"));
        assertEquals("true", env.latest(clean.getId(), "Enabled"));
        assertEquals("MWh", env.settings.get(expectedRow.getId() + ":Value").getInputUnit().getLabel());

        String expression = env.latest(expectedCalc.getId(), "Expression");
        assertTrue(expression, expression.matches("MAX\\(0, 5(\\.\\d+)? [+-] .* \\* #\\{x1} [+-] .* \\* #\\{x2}\\)"));
        assertTrue(env.latest(deviationCalc.getId(), "Expression").startsWith("#{y} - MAX(0, 5"));
        JsonObject x1 = env.child(expectedCalc.getId(), "x1");
        assertEquals(HEAT_CLEAN + ":Value", env.latest(x1.getId(), "Input Data"));
        assertEquals("PERIODIC", env.latest(x1.getId(), "Input Data Type"));
        assertEquals("DAILY", env.latest(x1.getId(), "Aggregation Period"));
        assertNull("no target input in the model calculation", env.child(expectedCalc.getId(), "y"));
        assertEquals(GAS_CLEAN + ":Value", env.latest(env.child(deviationCalc.getId(), "y").getId(), "Input Data"));
        assertEquals(expectedRow.getId() + ":Value", env.latest(childOfClass(env, expectedCalc.getId(), "Output").getId(), "Output"));
        assertEquals(deviationRow.getId() + ":Value", env.latest(childOfClass(env, deviationCalc.getId(), "Output").getId(), "Output"));
        assertEquals("true", env.latest(expectedCalc.getId(), "Enabled"));
        assertTrue(env.latest(deviationCalc.getId(), "Regression Model").contains("\"DEVIATION\""));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("regression-create")));

        /* the same name again */
        reply = call(store -> WebRegressionModels.create(ctx, series, body("gas-modell", FIXED_2025), now));
        assertEquals(400, reply.status);
        assertTrue(String.valueOf(reply.body).contains("exists already"));

        /* read: unchanged; also through the deviation calculation */
        JsonNode read = json(WebRegressionModels.read(ctx, series, expectedCalc.getId(), now));
        assertFalse(read.get("changed").asBoolean());
        assertEquals("2025-01-01", read.get("current").get("from").asText());
        assertEquals(expectedCalc.getId(), json(WebRegressionModels.read(ctx, series, deviationCalc.getId(), now)).get("calc").asLong());

        /* data in the model period change: y + 1 in 2025 */
        for (Map.Entry<Long, Double> e : values.get(GAS_CLEAN).entrySet()) {
            if (e.getKey() < new LocalDate(2026, 1, 1).toDateTimeAtStartOfDay(zone).getMillis()) e.setValue(e.getValue() + 1);
        }
        read = json(WebRegressionModels.read(ctx, series, expectedCalc.getId(), now));
        assertTrue(read.get("changed").asBoolean());

        /* refit: an old version is a conflict, the current one recalculates */
        reply = call(store -> WebRegressionModels.refit(ctx, series, expectedCalc.getId(), "{\"version\":\"old\"}", now));
        assertEquals(409, reply.status);
        String version = read.get("version").asText();
        DateTime later = now.plusMinutes(5);
        reply = call(store -> WebRegressionModels.refit(ctx, series, expectedCalc.getId(), "{\"version\":\"" + version + "\"}", later));
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        JsonNode refitted = json(reply.body);
        assertEquals(6, refitted.get("coefficients").get(0).asDouble(), 1e-6);
        assertNotEquals(version, refitted.get("version").asText());
        assertTrue(env.latest(expectedCalc.getId(), "Expression").startsWith("MAX(0, 6"));
        assertTrue(env.latest(deviationCalc.getId(), "Expression").startsWith("#{y} - MAX(0, 6"));
        assertFalse(json(WebRegressionModels.read(ctx, series, expectedCalc.getId(), later)).get("changed").asBoolean());
        assertTrue(env.log.stream().anyMatch(l -> l.contains("regression-refit")));

        /* list of the site */
        JsonNode list = json(WebRegressionModels.list(ctx, ORG, Collections.emptyList()));
        assertEquals(1, list.get("models").size());
        assertEquals("Gas-Modell", list.get("models").get(0).get("name").asText());
        /* by rows: the clean expected row and the target find it, another row does not */
        assertEquals(1, json(WebRegressionModels.list(ctx, null, Collections.singletonList(clean.getId()))).get("models").size());
        assertEquals(1, json(WebRegressionModels.list(ctx, null, Collections.singletonList(GAS_CLEAN))).get("models").size());
        assertEquals(0, json(WebRegressionModels.list(ctx, null, Collections.singletonList(MAIN_CLEAN))).get("models").size());
    }

    @Test
    public void relativePeriodMovesOnRefit() throws Exception {
        WebEdit.Reply reply = call(store -> WebRegressionModels.create(ctx, series, body("Rollend", "{\"mode\":\"RELATIVE\",\"months\":3}"), now));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        JsonNode model = json(reply.body);
        assertEquals("2026-09-15", model.get("period").get("from").asText());
        long calc = model.get("calc").asLong();
        /* one more day of data: the period moves by a day */
        long t = new LocalDate(2026, 12, 15).toDateTimeAtStartOfDay(zone).getMillis();
        values.get(GAS_CLEAN).put(t, 50.0);
        values.get(HEAT_CLEAN).put(t, 20.0);
        values.get(WATER_CLEAN).put(t, 50.0);
        DateTime tomorrow = now.plusDays(1);
        JsonNode read = json(WebRegressionModels.read(ctx, series, calc, tomorrow));
        assertEquals("2026-09-16", read.get("current").get("from").asText());
        reply = call(store -> WebRegressionModels.refit(ctx, series, calc, "{\"version\":\"" + model.get("version").asText() + "\"}", tomorrow));
        assertEquals(200, reply.status);
        assertEquals("2026-12-16", json(reply.body).get("period").get("to").asText());
        assertEquals("RELATIVE", json(reply.body).get("period").get("mode").asText());
    }

    /**
     * The analysis loader builds month buckets from the start it is asked for. A relative monthly model loaded from the
     * middle of a month got buckets from the 16th to the 15th: other coefficients than the same period as fixed dates,
     * and "changed" right after the fit (live demo, 2026-12-16).
     */
    @Test
    public void relativeMonthlyModelUsesCalendarMonths() throws Exception {
        WebRegressionModels.Series monthly = (rowId, aggregation, from, to) -> {
            assertEquals("MONTHLY", aggregation);
            TreeMap<Long, Double> all = values.getOrDefault(rowId, new TreeMap<>());
            TreeMap<Long, Double> result = new TreeMap<>();
            for (DateTime start = from; start.isBefore(to); start = start.plusMonths(1)) {
                DateTime end = start.plusMonths(1).isAfter(to) ? to : start.plusMonths(1);
                SortedMap<Long, Double> part = all.subMap(start.getMillis(), true, end.getMillis(), false);
                if (part.isEmpty()) continue;
                double sum = 0;
                for (double v : part.values()) sum += v;
                result.put(start.getMillis(), sum);
            }
            return result;
        };
        String monthlyBody = "{\"name\":\"Monat\",\"target\":" + GAS + ",\"drivers\":[" + HEAT_CLEAN + "," + WATER
                + "],\"aggregation\":\"MONTHLY\",\"period\":";
        JsonNode relative = json(WebRegressionModels.preview(ctx, monthly, monthlyBody + "{\"mode\":\"RELATIVE\",\"months\":12}}", now));
        assertEquals("2025-12-01", relative.get("period").get("from").asText());
        assertEquals("2026-12-01", relative.get("period").get("to").asText());
        JsonNode fixed = json(WebRegressionModels.preview(ctx, monthly, monthlyBody + "{\"mode\":\"FIXED\",\"from\":\"2025-12-01\",\"to\":\"2026-12-01\"}}", now));
        for (int i = 0; i < 3; i++) {
            assertEquals("coefficient " + i, fixed.get("coefficients").get(i).asDouble(), relative.get("coefficients").get(i).asDouble(), 1e-9);
        }

        WebEdit.Reply reply = call(store -> WebRegressionModels.create(ctx, monthly, monthlyBody + "{\"mode\":\"RELATIVE\",\"months\":12}}", now));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        JsonNode read = json(WebRegressionModels.read(ctx, monthly, json(reply.body).get("calc").asLong(), now));
        assertFalse("unchanged data right after the fit", read.get("changed").asBoolean());
    }

    @Test
    public void rights() throws Exception {
        env.writable.clear();
        env.creatable.clear();
        env.deletable.clear();
        WebEdit.Reply reply = call(store -> WebRegressionModels.create(ctx, series, body("Gas-Modell", FIXED_2025), now));
        assertEquals(403, reply.status);
        assertNull(env.child(ORG, "Berechnungen"));
    }
}
