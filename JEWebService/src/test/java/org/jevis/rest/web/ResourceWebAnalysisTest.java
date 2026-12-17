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
import org.jevis.commons.chart.*;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class ResourceWebAnalysisTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    public void parsesAFullRequest() {
        EvaluationSettings s = ResourceWebAnalysis.parseSettings("{\"timeFrame\":\"LAST_7_DAYS\",\"aggregation\":\"DAILY\","
                + "\"manipulation\":\"SUM\",\"timeZone\":\"Europe/Berlin\"}");
        assertEquals(TimeFrame.LAST_7_DAYS, s.getTimeFrame());
        assertEquals(AggregationPeriod.DAILY, s.getAggregation());
        assertEquals(ManipulationMode.SUM, s.getManipulation());
        assertEquals(DateTimeZone.forID("Europe/Berlin"), s.getZone());
    }

    @Test
    public void freeIntervalIsParsedAndAnInvalidOneRefused() {
        EvaluationSettings s = ResourceWebAnalysis.parseSettings("{\"timeFrame\":\"LAST_7_DAYS\",\"aggregation\":\"PT17M\"}");
        assertEquals(AggregationPeriod.CUSTOM, s.getAggregation());
        assertEquals("PT17M", s.getAggregationInterval().toString());
        try {
            ResourceWebAnalysis.parseSettings("{\"aggregation\":\"P1DT2H\"}");
            fail("accepted two units");
        } catch (IllegalArgumentException expected) {
            // 400
        }
    }

    @Test
    public void unknownValuesFallBackToTheDefaults() {
        EvaluationSettings s = ResourceWebAnalysis.parseSettings("{\"timeFrame\":\"PREVIEW\",\"aggregation\":\"x\","
                + "\"manipulation\":null,\"timeZone\":\"Mars/Base\"}");
        assertEquals(TimeFrame.TODAY, s.getTimeFrame());
        assertEquals(AggregationPeriod.NONE, s.getAggregation());
        assertEquals(ManipulationMode.NONE, s.getManipulation());
        assertEquals(DateTimeZone.getDefault(), s.getZone());
        assertEquals(TimeFrame.TODAY, ResourceWebAnalysis.parseSettings("").getTimeFrame());
    }

    @Test
    public void customNeedsFromAndTo() {
        EvaluationSettings s = ResourceWebAnalysis.parseSettings("{\"timeFrame\":\"CUSTOM\",\"from\":\"2026-03-01T00:00:00Z\","
                + "\"to\":\"2026-03-02T00:00:00Z\",\"timeZone\":\"Europe/Berlin\"}");
        assertEquals(new DateTime("2026-03-01T00:00:00Z").getMillis(), s.getFrom().getMillis());
        assertEquals(DateTimeZone.forID("Europe/Berlin"), s.getFrom().getZone());
        for (String bad : Arrays.asList("{\"timeFrame\":\"CUSTOM\"}",
                "{\"timeFrame\":\"CUSTOM\",\"from\":\"2026-03-02T00:00:00Z\",\"to\":\"2026-03-01T00:00:00Z\"}",
                "{\"timeFrame\":\"CUSTOM\",\"from\":\"yesterday\",\"to\":\"2026-03-01T00:00:00Z\"}", "[1]", "{")) {
            try {
                ResourceWebAnalysis.parseSettings(bad);
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
    }

    @Test
    public void configHidesUnreadableRows() throws Exception {
        AnalysisDefinition def = new AnalysisDefinition();
        ChartDefinition chart = new ChartDefinition();
        chart.setId(0);
        chart.setName("Consumption");
        chart.setType(AnalysisChartType.LINE);
        chart.setHeight(Double.NaN);
        RowDefinition readable = new RowDefinition();
        readable.setKey("0-1-Value");
        readable.setObjectId(1);
        readable.setAttribute("Value");
        readable.setName("Meter A");
        readable.setUnitLabel("kWh");
        readable.setReadable(true);
        RowDefinition hidden = new RowDefinition();
        hidden.setKey("0-2-Value");
        hidden.setObjectId(2);
        hidden.setName("Secret");
        hidden.setUnitLabel("kWh");
        hidden.setReadable(false);
        chart.getRows().addAll(Arrays.asList(readable, hidden));
        def.getCharts().add(chart);

        Map<String, String> names = new HashMap<>();
        names.put("de", "Verbrauch");
        names.put("en", " ");
        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(ResourceWebAnalysis.configJson(7, "Usage", names, def)));
        assertEquals(7, json.get("id").asLong());
        assertEquals("Verbrauch", json.get("names").get("de").asText());
        assertFalse(json.get("names").has("en"));
        assertEquals("TODAY", json.get("defaults").get("timeFrame").asText());
        JsonNode c = json.get("charts").get(0);
        assertEquals("LINE", c.get("type").asText());
        assertTrue(c.get("height").isNull());
        assertEquals("Meter A", c.get("rows").get(0).get("name").asText());
        assertTrue(c.get("rows").get(0).get("readable").asBoolean());
        JsonNode h = c.get("rows").get(1);
        assertFalse(h.get("readable").asBoolean());
        assertTrue(h.get("name").isNull());
        assertTrue(h.get("unit").isNull());
    }

    @Test
    public void dataWritesSamplesAndStats() throws Exception {
        AnalysisResult result = new AnalysisResult();
        DateTimeZone zone = DateTimeZone.forID("Europe/Berlin");
        result.setFrom(new DateTime(2026, 3, 1, 0, 0, zone));
        result.setTo(new DateTime(2026, 3, 1, 23, 59, zone));
        ChartResult chart = new ChartResult(0);
        RowResult ok = new RowResult("0-1-Value", RowStatus.OK, null);
        ok.setUnit("kWh");
        ok.setSamples(Arrays.asList(new ChartSample(new DateTime(1000L, zone), 1.5, null),
                new ChartSample(new DateTime(2000L, zone), Double.NaN, "gap"),
                new ChartSample(new DateTime(3000L, zone), "open", null)));
        RowStatistics stats = new RowStatistics();
        stats.setMin(1.5);
        stats.setMax(1.5);
        stats.setSum(Double.POSITIVE_INFINITY);
        stats.setCount(1);
        ok.setStats(stats);
        chart.getRows().add(ok);
        chart.getRows().add(new RowResult("0-2-Value", RowStatus.NO_PERMISSION, null));
        RowResult pie = new RowResult("0-3-Value", RowStatus.OK, null);
        pie.setSamples(Arrays.asList(new ChartSample(new DateTime(1000L, zone), 2.0, null), new ChartSample(new DateTime(2000L, zone), 3.0, null)));
        pie.setPieValue(5.0);
        chart.getRows().add(pie);
        result.getCharts().add(chart);

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(ResourceWebAnalysis.dataJson(result)));
        assertEquals("2026-03-01T00:00:00.000+01:00", json.get("from").asText());
        JsonNode row = json.get("charts").get(0).get("rows").get(0);
        assertEquals("OK", row.get("status").asText());
        assertEquals(1000L, row.get("samples").get(0).get(0).asLong());
        assertEquals(1.5, row.get("samples").get(0).get(1).asDouble(), 0);
        assertTrue(row.get("samples").get(1).get(1).isNull());
        assertEquals("gap", row.get("samples").get(1).get(2).asText());
        assertEquals("open", row.get("samples").get(2).get(1).asText());
        assertTrue(row.get("stats").get("sum").isNull());
        assertTrue(row.get("stats").get("avg").isNull());
        JsonNode denied = json.get("charts").get(0).get("rows").get(1);
        assertEquals("NO_PERMISSION", denied.get("status").asText());
        assertEquals(0, denied.get("samples").size());
        assertFalse(denied.has("pieValue"));
        JsonNode pieRow = json.get("charts").get(0).get("rows").get(2);
        assertEquals(5.0, pieRow.get("pieValue").asDouble(), 0);
        assertEquals(0, pieRow.get("samples").size());
    }

    private static RowDefinition rowDefinition(long id) {
        RowDefinition row = new RowDefinition();
        row.setObjectId(id);
        row.setAttribute("Value");
        row.setKey("0-" + id + "-Value");
        return row;
    }

    @Test
    public void dataCarriesFormulaColumnsAndFirstLastStats() throws Exception {
        DateTimeZone zone = DateTimeZone.forID("Europe/Berlin");
        DateTime t0 = new DateTime(2026, 12, 1, 0, 0, zone);
        ChartDefinition definition = new ChartDefinition();
        definition.setId(0);
        definition.setType(AnalysisChartType.TABLE_V);
        definition.getRows().add(rowDefinition(2001));
        definition.getRows().add(rowDefinition(2002));
        definition.getRows().add(rowDefinition(2003));
        FormulaColumnDefinition diff = new FormulaColumnDefinition("f1", "Differenz Halle 1 − Halle 2", "[2001] - [2002]");
        diff.setColor("#8a94a6");
        definition.getFormulaColumns().add(diff);
        definition.getFormulaColumns().add(new FormulaColumnDefinition("f2", "Geheim", "[2001] + [2003]"));

        RowResult halle1 = new RowResult("0-2001-Value", RowStatus.OK, null);
        halle1.setUnit("kWh");
        halle1.setSamples(Arrays.asList(new ChartSample(t0, 10.0, "n"), new ChartSample(t0.plusDays(1), 20.0, null),
                new ChartSample(t0.plusDays(2), 30.0, null)));
        RowStatistics stats1 = new RowStatistics();
        stats1.setSum(60.0);
        stats1.setSumUnit("kWh");
        stats1.setCount(3);
        stats1.setFirst(10.0, t0.getMillis());
        stats1.setLast(30.0, t0.plusDays(2).getMillis());
        halle1.setStats(stats1);
        RowResult halle2 = new RowResult("0-2002-Value", RowStatus.OK, null);
        halle2.setUnit("kWh");
        halle2.setSamples(Arrays.asList(new ChartSample(t0, 7.0, null), new ChartSample(t0.plusDays(2), 9.5, null)));
        RowStatistics stats2 = new RowStatistics();
        stats2.setSum(16.5);
        stats2.setSumUnit("kWh");
        halle2.setStats(stats2);
        RowResult denied = new RowResult("0-2003-Value", RowStatus.NO_PERMISSION, null);

        AnalysisResult result = new AnalysisResult();
        ChartResult chart = new ChartResult(0);
        chart.getRows().addAll(Arrays.asList(halle1, halle2, denied));
        chart.setFormulas(FormulaColumns.evaluate(definition, chart.getRows()));
        result.getCharts().add(chart);

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(ResourceWebAnalysis.dataJson(result)));
        JsonNode first = json.get("charts").get(0).get("rows").get(0).get("stats");
        assertEquals(10.0, first.get("first").asDouble(), 0);
        assertEquals(t0.getMillis(), first.get("firstTs").asLong());
        assertEquals(30.0, first.get("last").asDouble(), 0);
        assertEquals(t0.plusDays(2).getMillis(), first.get("lastTs").asLong());

        JsonNode formulas = json.get("charts").get(0).get("formulas");
        assertEquals(2, formulas.size());
        JsonNode f = formulas.get(0);
        assertEquals("0-f1", f.get("key").asText());
        assertEquals("f1", f.get("id").asText());
        assertEquals("Differenz Halle 1 − Halle 2", f.get("name").asText());
        assertTrue(f.get("formula").asBoolean());
        assertEquals("#8a94a6", f.get("color").asText());
        assertEquals("OK", f.get("status").asText());
        assertEquals("kWh", f.get("unit").asText());
        assertEquals(2, f.get("samples").size());
        assertEquals(t0.getMillis(), f.get("samples").get(0).get(0).asLong());
        assertEquals(3.0, f.get("samples").get(0).get(1).asDouble(), 0);
        assertTrue(f.get("samples").get(0).get(2).isNull());
        assertEquals(20.5, f.get("samples").get(1).get(1).asDouble(), 0);
        JsonNode s = f.get("stats");
        assertEquals(3.0, s.get("min").asDouble(), 0);
        assertEquals(20.5, s.get("max").asDouble(), 0);
        assertEquals(11.75, s.get("avg").asDouble(), 0);
        assertEquals(23.5, s.get("sum").asDouble(), 0);
        assertEquals(2, s.get("count").asInt());
        assertEquals(3.0, s.get("first").asDouble(), 0);
        assertEquals(t0.getMillis(), s.get("firstTs").asLong());
        assertEquals(20.5, s.get("last").asDouble(), 0);
        assertEquals(t0.plusDays(2).getMillis(), s.get("lastTs").asLong());

        JsonNode secret = formulas.get(1);
        assertEquals("NO_PERMISSION", secret.get("status").asText());
        assertEquals(0, secret.get("samples").size());
        assertTrue(secret.get("stats").isNull());
        assertTrue(secret.get("unit").isNull());
    }

    @Test
    public void estimatedValuesGetAMarkAndTheStatsTheirShare() throws Exception {
        AnalysisResult result = new AnalysisResult();
        DateTimeZone zone = DateTimeZone.forID("Europe/Berlin");
        ChartResult chart = new ChartResult(0);
        RowResult row = new RowResult("0-1-Value", RowStatus.OK, null);
        row.setSamples(Arrays.asList(new ChartSample(new DateTime(1000L, zone), 10.0, "split(40)"),
                new ChartSample(new DateTime(2000L, zone), 30.0, null),
                new ChartSample(new DateTime(3000L, zone), 20.0, "Aggregation(PT15M/P1D,96),est(50,gap)")));
        RowStatistics stats = new RowStatistics();
        stats.setSum(60.0);
        stats.setCount(3);
        row.setStats(stats);
        chart.getRows().add(row);
        RowResult plain = new RowResult("0-2-Value", RowStatus.OK, null);
        plain.setSamples(Arrays.asList(new ChartSample(new DateTime(1000L, zone), 5.0, "Aggregation(PT15M/P1D,96)")));
        plain.setStats(new RowStatistics());
        chart.getRows().add(plain);
        result.getCharts().add(chart);

        JsonNode json = MAPPER.readTree(MAPPER.writeValueAsString(ResourceWebAnalysis.dataJson(result,
                new HashMap<>(), new HashMap<>(), "de")));
        JsonNode r = json.get("charts").get(0).get("rows").get(0);
        JsonNode split = r.get("samples").get(0);
        assertEquals(4, split.size());
        assertEquals("split(40)", split.get(2).asText());
        assertEquals(0.4, split.get(3).get("est").asDouble(), 0);
        assertEquals("split", split.get(3).get("kinds").get(0).asText());
        assertEquals("40 % anteilig aus Ablesungen verteilt", split.get(3).get("text").asText());
        assertEquals("unmarked values stay 3 long", 3, r.get("samples").get(1).size());
        JsonNode aggregated = r.get("samples").get(2).get(3);
        assertEquals(0.5, aggregated.get("est").asDouble(), 0);
        assertEquals("50 % geschätzt (Lücke gefüllt)", aggregated.get("text").asText());
        /* (10 * 0.4 + 30 * 0 + 20 * 0.5) / 60 */
        assertEquals(0.233, r.get("stats").get("est").asDouble(), 0);

        JsonNode p = json.get("charts").get(0).get("rows").get(1);
        assertEquals(3, p.get("samples").get(0).size());
        assertFalse("no est when nothing is estimated", p.get("stats").has("est"));

        JsonNode english = MAPPER.readTree(MAPPER.writeValueAsString(ResourceWebAnalysis.dataJson(result)));
        assertEquals("40 % distributed from meter readings",
                english.get("charts").get(0).get("rows").get(0).get("samples").get(0).get(3).get("text").asText());
    }
}
