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
import jakarta.ws.rs.core.Response;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.alarm.OutageState;
import org.jevis.commons.chart.RowDefinition;
import org.jevis.commons.chart.RowResult;
import org.jevis.commons.chart.RowStatus;
import org.jevis.commons.dashboard.DashboardDefinition;
import org.jevis.commons.dashboard.DashboardReader;
import org.jevis.commons.dashboard.DashboardResult;
import org.jevis.commons.dashboard.WidgetDefinition;
import org.joda.time.DateTime;
import org.joda.time.Period;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

import static org.jevis.rest.web.FakeEditStore.ZONE;
import static org.jevis.rest.web.FakeEditStore.obj;
import static org.junit.Assert.*;

/**
 * Tender point 06: faults of dashboard rows, the map places, the Map widget and the PMTiles file.
 */
public class WebFaultsMapTest {

    private static final DateTime NOW = new DateTime(2026, 12, 22, 10, 0, ZONE);
    private static final String VALUE = "Value";
    private static final String ALARM_CONFIGURATION = "Alarm Configuration";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /* Musterwerk 1 (lat/lon) > Halle 2 (Building, lat/lon) > meters 20 > Meter A 21 (Data, PT15M, late)
                                                                         > Meter A clean 22 (limits 0..100)
                                                                         Meter B 23 (Data, on time)
                                                                         Meter C 24 (Data, hidden)
                                                    > dashboards 30 > Halle overview 31
                              Lager 3 (Building, no coordinates)
       Alarm Configuration 40 (enabled) with an open alarm on 22 and an outage on 23
       Hidden site 5 (not readable, coordinates) */
    private static FakeEditStore store() throws Exception {
        FakeEditStore store = new FakeEditStore();
        store.add(obj(1, "Musterwerk", WebMap.CLASS_ORGANIZATION, 0),
                obj(2, "Halle", WebMap.CLASS_BUILDING, 1),
                obj(3, "Lager", WebMap.CLASS_BUILDING, 1),
                obj(5, "Hidden site", WebMap.CLASS_BUILDING, 0),
                obj(20, "Meters", "Data Directory", 2),
                obj(21, "Meter A", "Data", 20),
                obj(22, "Meter A clean", "Clean Data", 21),
                obj(23, "Meter B", "Data", 20),
                obj(24, "Meter C", "Data", 20),
                obj(30, "Dashboards", ResourceWebEditDashboard.CLASS_DIRECTORY, 2),
                obj(31, "Halle overview", ResourceWebEditDashboard.CLASS_DASHBOARD, 30),
                obj(40, "Alarms", ALARM_CONFIGURATION, 1));
        store.hidden.addAll(Arrays.asList(5L, 24L));
        store.type("Data", null, VALUE, JEVisConstants.PrimitiveType.DOUBLE);
        store.sample(1, "Latitude", NOW.minusDays(1), "52.52", null)
                .sample(1, "Longitude", NOW.minusDays(1), "13.405", null)
                .sample(2, "Latitude", NOW.minusDays(1), "52.53", null)
                .sample(2, "Longitude", NOW.minusDays(1), "13.41", null)
                .sample(3, "Latitude", NOW.minusDays(1), "95", null)
                .sample(5, "Latitude", NOW.minusDays(1), "48.1", null)
                .sample(5, "Longitude", NOW.minusDays(1), "11.5", null);
        /* Meter A: 15 minutes, the newest value 2 hours ago -> overdue */
        store.sample(21, "Period", NOW.minusYears(1), "PT15M", null)
                .sample(21, VALUE, NOW.minusHours(2), "10", null)
                .sample(22, VALUE, NOW.minusHours(2), "120", null)
                .sample(22, WebFaults.ATTRIBUTE_LIMITS_ENABLED, NOW.minusYears(1), "true", null)
                .sample(22, WebFaults.ATTRIBUTE_LIMITS, NOW.minusYears(1), "[{\"min\":\"0\",\"max\":\"100\"}]", null);
        /* Meter B: on time, but an open outage */
        store.sample(23, "Period", NOW.minusYears(1), "PT15M", null)
                .sample(23, VALUE, NOW.minusMinutes(10), "5", null);
        /* the alarm configuration */
        store.sample(40, ResourceWebAlarms.ATTRIBUTE_ENABLED, NOW.minusYears(1), "1", null);
        store.file(40, ResourceWebAlarms.ATTRIBUTE_LOG_FILE, NOW.minusHours(1), "log.json",
                "[{\"attribute\":\"Value\",\"timeStamp\":\"" + NOW.minusHours(3) + "\",\"isValue\":120.0,\"operator\":\">\","
                        + "\"shouldBeValue\":100.0,\"object\":22,\"alarmType\":\"L1\",\"logValue\":1}]");
        OutageState state = new OutageState();
        state.getOpen().put(OutageState.rowKey(23), new OutageState.Open("ROW", 23, NOW.minusHours(5).toString(),
                NOW.minusHours(4).toString(), 60, null));
        store.sample(40, OutageState.ATTRIBUTE, NOW.minusHours(1), state.toJson(), null);
        return store;
    }

    private static RowDefinition row(long id) {
        RowDefinition row = new RowDefinition();
        row.setKey(String.valueOf(id));
        row.setObjectId(id);
        row.setAttribute(VALUE);
        return row;
    }

    private static List<Map<String, Object>> faults(FakeEditStore store, long id, String language) throws Exception {
        WebFaults.Rows rows = new WebFaults.Rows(store, new WebFaults.States(store, NOW), language);
        return rows.faults(row(id), NOW.minusDays(1), NOW, "kWh", 1, ZONE);
    }

    private static List<String> kinds(List<Map<String, Object>> faults) {
        List<String> kinds = new ArrayList<>();
        for (Map<String, Object> f : faults) kinds.add((String) f.get("kind"));
        return kinds;
    }

    // ---------------------------------------------------------------- faults

    @Test
    public void rawRowGetsAlarmOfItsCleanDataAndOverdue() throws Exception {
        /* the limits are checked against the value of the row itself (raw 10 is inside, clean 120 is not) */
        List<Map<String, Object>> faults = faults(store(), 21, "de");
        assertEquals(Arrays.asList(WebFaults.ALARM, WebFaults.OVERDUE), kinds(faults));
        assertEquals("Alarm (Grenzwert Stufe 1): 120 kWh > 100 kWh", faults.get(0).get("text"));
        assertTrue((String) faults.get(1).get("text"), ((String) faults.get(1).get("text")).startsWith("Keine neuen Werte seit 22.12.2026 08:00"));
        assertEquals(NOW.minusHours(3).getMillis(), new DateTime(faults.get(0).get("since")).getMillis());
        assertEquals("Letzter Wert 120 kWh über Grenze 1 (max. 100)", faults(store(), 22, "de").get(2).get("text"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void rowFaultsForTheControlCenter() throws Exception {
        FakeEditStore store = store();
        Map<String, Object> answer = WebFaults.rowFaults(store, "21, 22,24,23", "de", ZONE, NOW);
        Map<String, Object> byId = (Map<String, Object>) answer.get("faults");
        /* 24 is hidden: left out; the clean row also gets LIMITS (newest sample, no interval) */
        assertEquals(Arrays.asList("21", "22", "23"), new ArrayList<>(byId.keySet()));
        assertEquals(Arrays.asList(WebFaults.ALARM, WebFaults.OVERDUE), kinds((List<Map<String, Object>>) byId.get("21")));
        assertEquals(Arrays.asList(WebFaults.ALARM, WebFaults.OVERDUE, WebFaults.LIMITS), kinds((List<Map<String, Object>>) byId.get("22")));
        assertEquals(Collections.singletonList(WebFaults.OVERDUE), kinds((List<Map<String, Object>>) byId.get("23")));
        for (String bad : new String[]{null, "", "x", "-3"}) {
            assertEquals(bad, 400, WebEdit.call(store, s -> WebEdit.Reply.ok(WebFaults.rowFaults(s, bad, "de", ZONE, NOW))).status);
        }
        StringBuilder many = new StringBuilder();
        for (int i = 1; i <= WebFaults.MAX_ROW_IDS + 1; i++) many.append(i).append(',');
        assertEquals(400, WebEdit.call(store, s -> WebEdit.Reply.ok(WebFaults.rowFaults(s, many.toString(), "de", ZONE, NOW))).status);
    }

    @Test
    public void textsFollowTheLanguage() throws Exception {
        List<Map<String, Object>> faults = faults(store(), 22, "en");
        assertEquals(Arrays.asList(WebFaults.ALARM, WebFaults.OVERDUE, WebFaults.LIMITS), kinds(faults));
        assertTrue((String) faults.get(1).get("text"), ((String) faults.get(1).get("text")).startsWith("No new values since 2026-12-22 08:00"));
        assertEquals("Latest value 120 kWh above limit 1 (max. 100)", faults.get(2).get("text"));
    }

    @Test
    public void openOutageIsOverdueEvenWithFreshValues() throws Exception {
        List<Map<String, Object>> faults = faults(store(), 23, "de");
        assertEquals(Collections.singletonList(WebFaults.OVERDUE), kinds(faults));
        assertEquals(NOW.minusHours(5).getMillis(), new DateTime(faults.get(0).get("since")).getMillis());
    }

    @Test
    public void noFaultsWithoutReadPermissionOrProblems() throws Exception {
        FakeEditStore store = store();
        assertTrue(faults(store, 24, "de").isEmpty());
        store.sample(23, OutageState.ATTRIBUTE, NOW, "{}", null);
        store.sample(40, OutageState.ATTRIBUTE, NOW, "{}", null);
        assertTrue(faults(store, 23, "de").isEmpty());
    }

    @Test
    public void checkedAlarmIsNoFault() throws Exception {
        FakeEditStore store = store();
        store.sample(40, ResourceWebAlarms.ATTRIBUTE_CHECKED, NOW.minusMinutes(5), "true", "checked");
        assertFalse(kinds(faults(store, 21, "de")).contains(WebFaults.ALARM));
    }

    @Test
    public void rules() {
        assertTrue(WebFaults.overdue(NOW.minusMinutes(31), Period.minutes(15), NOW));
        assertFalse(WebFaults.overdue(NOW.minusMinutes(29), Period.minutes(15), NOW));
        assertFalse(WebFaults.overdue(NOW.minusYears(1), Period.months(1), NOW));
        assertFalse(WebFaults.overdue(NOW.minusYears(1), null, NOW));
        assertArrayEquals(new double[]{0, 100}, WebFaults.limitOf("[{\"min\":0,\"max\":\"100\"}]"), 0);
        assertTrue(Double.isNaN(WebFaults.limitOf("[{\"min\":\"\",\"max\":\"5,5\"}]")[0]));
        assertEquals(5.5, WebFaults.limitOf("[{\"min\":\"\",\"max\":\"5,5\"}]")[1], 0);
        assertNull(WebFaults.limitOf("[{\"min\":\"\"}]"));
        assertNull(WebFaults.limitOf("[]"));
        assertNull(WebFaults.limitOf("no json"));
    }

    @Test
    public void addFaultsOnlyToValueWidgetsAndReadableRows() throws Exception {
        FakeEditStore store = store();
        String source = ("{'Widget':["
                + "{'uuid':1,'WidgetType':'Value','dataHandler':{'type':'AnalysisHandler','chartModels':[{'chartId':0,"
                + "'chartData':[{'id':21,'attributeString':'Value'},{'id':24,'attributeString':'Value'}]}]}},"
                + "{'uuid':2,'WidgetType':'Chart','dataHandler':{'type':'AnalysisHandler','chartModels':[{'chartId':0,"
                + "'chartData':[{'id':21,'attributeString':'Value'}]}]}},"
                + "{'uuid':3,'WidgetType':'Map','map':{'objectID':'1','zoom':12,'showStatus':false}}"
                + "]}").replace('\'', '"');
        DashboardDefinition definition = new DashboardReader().readDashboardFile(FakeEditStore.MAPPER.readTree(source));
        DashboardResult result = new DashboardResult();
        result.setFrom(NOW.minusDays(1));
        result.setTo(NOW);
        for (WidgetDefinition widget : definition.getWidgets()) {
            if (widget.getRows().isEmpty()) continue;
            DashboardResult.WidgetResult w = new DashboardResult.WidgetResult(DashboardResult.WidgetResult.Kind.VALUE);
            w.setFrom(NOW.minusDays(1));
            w.setTo(NOW);
            for (RowDefinition row : widget.getRows()) {
                RowResult r = new RowResult(row.getKey(), row.getObjectId() == 24 ? RowStatus.NO_PERMISSION : RowStatus.OK, null);
                w.getRows().add(r);
            }
            result.getWidgets().put(String.valueOf(widget.getUuid()), w);
        }
        Map<String, Object> data = ResourceWebDashboard.dataJson(result, "de");
        ResourceWebDashboard.addWidgetExtras(store, definition, result, data, NOW, "de");
        JsonNode json = FakeEditStore.MAPPER.valueToTree(data).get("widgets");
        JsonNode valueRows = json.get("1").get("rows");
        assertEquals(2, valueRows.get(0).get("faults").size());
        assertEquals("ALARM", valueRows.get(0).get("faults").get(0).get("kind").asText());
        assertFalse(valueRows.get(1).has("faults"));
        for (JsonNode r : json.get("2").get("rows")) assertFalse(r.has("faults"));

        JsonNode map = json.get("3").get("map");
        assertNotNull(json.get("3").toString(), map);
        assertEquals(2, map.get("places").size());
        assertEquals(1, map.get("missing").size());
    }

    // ---------------------------------------------------------------- map

    @Test
    public void placesWithStatusDashboardAndMissingCoordinates() throws Exception {
        FakeEditStore store = store();
        Map<String, Object> answer = WebMap.places(store, null, null, new WebFaults.States(store, NOW));
        JsonNode json = FakeEditStore.MAPPER.valueToTree(answer);
        assertFalse(json.get("tiles").asBoolean());
        assertEquals("© OpenStreetMap-Mitwirkende", json.get("attribution").asText());
        JsonNode places = json.get("places");
        assertEquals(2, places.size());
        JsonNode halle = places.get(0);
        assertEquals(2, halle.get("id").asLong());
        assertEquals("Building", halle.get("className").asText());
        assertEquals(52.53, halle.get("lat").asDouble(), 0);
        assertEquals(13.41, halle.get("lon").asDouble(), 0);
        assertEquals(1, halle.get("site").get("id").asLong());
        assertEquals(1, halle.get("status").get("alarms").asInt());
        assertEquals(1, halle.get("status").get("overdue").asInt());
        assertEquals(0, halle.get("status").get("limits").asInt());
        assertEquals(31, halle.get("dashboard").get("id").asLong());
        JsonNode werk = places.get(1);
        assertEquals(1, werk.get("id").asLong());
        assertTrue(werk.get("site").isNull());
        assertTrue(werk.get("dashboard").isNull());
        /* the organisation counts those of its buildings */
        assertEquals(1, werk.get("status").get("alarms").asInt());
        /* invalid latitude -> missing; not readable sites are left out */
        assertEquals(1, json.get("missing").size());
        assertEquals(3, json.get("missing").get(0).get("id").asLong());
        assertFalse(json.toString().contains("Hidden site"));
    }

    @Test
    public void scopeLimitsThePlacesAndMustBeReadable() throws Exception {
        FakeEditStore store = store();
        JsonNode json = FakeEditStore.MAPPER.valueToTree(WebMap.places(store, 2L, null, new WebFaults.States(store, NOW)));
        assertEquals(1, json.get("places").size());
        assertEquals(0, json.get("missing").size());
        try {
            WebMap.places(store, 5L, null, new WebFaults.States(store, NOW));
            fail("hidden scope");
        } catch (WebEdit.Stop e) {
            assertEquals(404, e.reply.status);
        }
        assertNull(ResourceWebMap.scope(null));
        assertNull(ResourceWebMap.scope("-1"));
        assertEquals(Long.valueOf(7), ResourceWebMap.scope("7"));
        try {
            ResourceWebMap.scope("x");
            fail();
        } catch (IllegalArgumentException expected) {
            /* 400 */
        }
    }

    @Test
    public void tilesFlagFollowsTheFile() throws Exception {
        FakeEditStore store = store();
        File tiles = folder.newFile("basemap.pmtiles");
        assertFalse((Boolean) WebMap.places(store, null, tiles, null).get("tiles"));
        Files.write(tiles.toPath(), new byte[]{1, 2, 3});
        assertTrue((Boolean) WebMap.places(store, null, tiles, null).get("tiles"));
    }

    @Test
    public void tilesAreServedWithRanges() throws Exception {
        File tiles = folder.newFile("basemap.pmtiles");
        byte[] content = new byte[1000];
        for (int i = 0; i < content.length; i++) content[i] = (byte) i;
        Files.write(tiles.toPath(), content);

        Response whole = ResourceWebMap.tilesFile(tiles, null, null);
        assertEquals(200, whole.getStatus());
        assertEquals("identity", whole.getHeaderString("Content-Encoding"));
        assertEquals("1000", whole.getHeaderString("Content-Length"));
        String etag = whole.getHeaderString("ETag");
        assertNotNull(etag);

        Response part = ResourceWebMap.tilesFile(tiles, "bytes=0-126", null);
        assertEquals(206, part.getStatus());
        assertEquals("bytes 0-126/1000", part.getHeaderString("Content-Range"));
        assertEquals("127", part.getHeaderString("Content-Length"));

        assertEquals(416, ResourceWebMap.tilesFile(tiles, "bytes=2000-", null).getStatus());
        assertEquals(304, ResourceWebMap.tilesFile(tiles, null, etag).getStatus());
        assertEquals(404, ResourceWebMap.tilesFile(new File(folder.getRoot(), "missing.pmtiles"), null, null).getStatus());
        assertEquals(404, ResourceWebMap.tilesFile(null, null, null).getStatus());
    }

    // ---------------------------------------------------------------- widget config

    @Test
    public void mapConfigIsNormalised() throws Exception {
        Map<String, Object> config = DashboardReader.map(FakeEditStore.MAPPER.readTree(
                "{\"objectID\":\"12\",\"zoom\":12,\"lat\":52.5,\"lon\":13.4,\"showStatus\":false}"));
        assertEquals(12L, config.get("objectId"));
        assertEquals(12, config.get("zoom"));
        assertEquals(52.5, (Double) config.get("lat"), 0);
        assertEquals(13.4, (Double) config.get("lon"), 0);
        assertEquals(false, config.get("showStatus"));

        Map<String, Object> defaults = DashboardReader.map(FakeEditStore.MAPPER.readTree(
                "{\"objectID\":\"-1\",\"zoom\":30,\"lat\":95,\"lon\":13.4}"));
        assertNull(defaults.get("objectId"));
        assertEquals(-1, defaults.get("zoom"));
        assertNull(defaults.get("lat"));
        assertNull(defaults.get("lon"));
        assertEquals(true, defaults.get("showStatus"));
        assertEquals(true, DashboardReader.map(null).get("showStatus"));
    }

    @Test
    public void coordinatesAreValidated() {
        assertArrayEquals(new double[]{-90, 90}, WebObjects.coordinateRange("Latitude"), 0);
        assertArrayEquals(new double[]{-180, 180}, WebObjects.coordinateRange("Longitude"), 0);
        assertNull(WebObjects.coordinateRange("Building Area"));
    }

    @Test
    public void historyKeepsTheStoredCalculationAndDropsTheWidgetPeriod() throws Exception {
        String source = ("{'Widget':[{'uuid':40,'WidgetType':'Value','dataHandler':{'type':'AnalysisHandler',"
                + "'forcedInterval':'P365D','chartModels':[{'chartId':-1,'chartData':[{'id':9,'attributeString':'Value',"
                + "'unitLabel':'kWh/Stk.','calculation':true,'calculationId':77,'aggregationPeriod':'YEARLY',"
                + "'manipulationMode':'AVERAGE','intervalEnabled':true}]}]}}]}").replace('\'', '"');
        DashboardDefinition dashboard = new DashboardReader().readDashboardFile(FakeEditStore.MAPPER.readTree(source));
        String key = dashboard.findWidget(40).getRows().get(0).getKey();
        org.jevis.commons.chart.AnalysisDefinition definition = ResourceWebDashboard.historyDefinition(dashboard, 40, key);
        assertNotNull(definition);
        assertTrue(definition.getForcedInterval() == null || definition.getForcedInterval().isEmpty());
        assertEquals(1, definition.getCharts().size());
        RowDefinition row = definition.getCharts().get(0).getRows().get(0);
        assertTrue(row.isCalculation());
        assertEquals(77, row.getCalculationId());
        assertNull(row.getAggregation());
        assertNull(row.getManipulation());
        assertFalse(row.isIntervalEnabled());
        assertEquals("0-9-Value", row.getKey());
        assertNull(ResourceWebDashboard.historyDefinition(dashboard, 40, "other"));
        assertNull(ResourceWebDashboard.historyDefinition(dashboard, 41, key));
    }
}
