/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.Chart.data;

import com.fasterxml.jackson.databind.JsonNode;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.junit.Test;

import static org.junit.Assert.*;

public class AnalysisHandlerTest {

    private static DataModel modelWithAggregatedRow() {
        ChartData row = new ChartData();
        row.setId(2001);
        row.setAttributeString("Value");
        row.setAggregationPeriod(AggregationPeriod.DAILY);
        row.setManipulationMode(ManipulationMode.SUM);
        ChartModel chart = new ChartModel();
        chart.getChartData().add(row);
        DataModel model = new DataModel();
        model.getChartModels().add(chart);
        return model;
    }

    private static JsonNode firstRow(JsonNode node) {
        return node.get("chartModels").get(0).get("chartData").get(0);
    }

    @Test
    public void analysesDoNotSaveRowAggregation() {
        JsonNode row = firstRow(new AnalysisHandler().toJsonNode(modelWithAggregatedRow()));
        assertFalse(row.has("aggregationPeriod"));
        assertFalse(row.has("manipulationMode"));
    }

    @Test
    public void dashboardWidgetsKeepRowAggregation() {
        AnalysisHandler handler = new AnalysisHandler();
        JsonNode node = handler.toJsonNode(modelWithAggregatedRow(), true);
        assertEquals("DAILY", firstRow(node).get("aggregationPeriod").asText());
        assertEquals("SUM", firstRow(node).get("manipulationMode").asText());

        DataModel reloaded = new DataModel();
        handler.jsonToModel(node, reloaded);
        ChartData row = reloaded.getChartModels().get(0).getChartData().get(0);
        assertEquals(AggregationPeriod.DAILY, row.getAggregationPeriod());
        assertEquals(ManipulationMode.SUM, row.getManipulationMode());
    }

    @Test
    public void formulaColumnsSurviveALoadSaveRoundTrip() throws Exception {
        String json = "{\"type\":\"AnalysisHandler\",\"chartModels\":[{\"chartId\":0,\"chartName\":\"Halle\","
                + "\"chartType\":\"TABLE_V\",\"chartData\":[{\"id\":2001,\"attributeString\":\"Value\"},"
                + "{\"id\":2002,\"attributeString\":\"Value\"}],"
                + "\"formulaColumns\":[{\"id\":\"f1\",\"name\":\"Differenz Halle 1 - Halle 2\",\"expression\":\"[2001] - [2002:Value]\","
                + "\"unit\":\"kWh\",\"decimalDigits\":1,\"color\":\"#8a94a6\",\"showInChart\":false},"
                + "{\"name\":\"Summe\",\"expression\":\"[2001] + [2002]\"}]}]}";
        AnalysisHandler handler = new AnalysisHandler();
        DataModel model = new DataModel();
        handler.jsonToModel(new com.fasterxml.jackson.databind.ObjectMapper().readTree(json), model);

        java.util.List<org.jevis.commons.chart.FormulaColumnDefinition> columns = model.getChartModels().get(0).getFormulaColumns();
        assertEquals(2, columns.size());
        assertEquals("f1", columns.get(0).getId());
        assertEquals("[2001] - [2002:Value]", columns.get(0).getExpression());
        assertEquals(1, columns.get(0).getDecimalDigits());
        assertFalse(columns.get(0).isShowInChart());
        assertEquals("f2", columns.get(1).getId());
        assertTrue(columns.get(1).isShowInChart());

        JsonNode saved = handler.toJsonNode(model).get("chartModels").get(0).get("formulaColumns");
        assertEquals(2, saved.size());
        JsonNode first = saved.get(0);
        assertEquals("f1", first.get("id").asText());
        assertEquals("Differenz Halle 1 - Halle 2", first.get("name").asText());
        assertEquals("[2001] - [2002:Value]", first.get("expression").asText());
        assertEquals("kWh", first.get("unit").asText());
        assertEquals(1, first.get("decimalDigits").asInt());
        assertEquals("#8a94a6", first.get("color").asText());
        assertFalse(first.get("showInChart").asBoolean());
        assertFalse(saved.get(1).has("unit"));
        assertEquals(-1, saved.get(1).get("decimalDigits").asInt());

        DataModel reloaded = new DataModel();
        handler.jsonToModel(handler.toJsonNode(model), reloaded);
        assertEquals("[2001] + [2002]", reloaded.getChartModels().get(0).getFormulaColumns().get(1).getExpression());
    }

    @Test
    public void chartsWithoutFormulaColumnsWriteNone() {
        assertFalse(new AnalysisHandler().toJsonNode(modelWithAggregatedRow()).get("chartModels").get(0).has("formulaColumns"));
    }
}
