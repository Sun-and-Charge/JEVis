/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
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
package org.jevis.jeconfig.plugin.dashboard.widget;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.commons.dashboard.DashboardReader;
import org.jevis.jeconfig.plugin.dashboard.config2.MapNode;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/**
 * Tender point 06: fault states of rows (order, merge, colours, request chunks) and the stored block of the Map widget
 * (the same JSON as the web app writes, read losslessly by the server's {@code DashboardReader.map}).
 */
public class DashboardWidgets06Test {

    private final ObjectMapper mapper = new ObjectMapper();

    // ---------------------------------------------------------------- faults

    @Test
    public void faultsAreParsedWorstFirst() throws Exception {
        JsonNode answer = mapper.readTree("{\"faults\":{"
                + "\"21\":[{\"kind\":\"LIMITS\",\"since\":\"2026-01-01T00:00:00+01:00\",\"text\":\"Wert über Grenzwert\"},"
                + "{\"kind\":\"OVERDUE\",\"since\":null,\"text\":\"Keine neuen Daten\"},"
                + "{\"kind\":\"ALARM\",\"since\":\"2026-01-02T00:00:00+01:00\",\"text\":\"Alarm offen\"},"
                + "{\"kind\":\"UNKNOWN\",\"text\":\"ignored\"}],"
                + "\"22\":[],\"x\":[{\"kind\":\"ALARM\",\"text\":\"bad id\"}]}}");
        Map<Long, List<Faults.Fault>> byId = Faults.parse(answer);
        assertEquals(new HashSet<>(Arrays.asList(21L, 22L)), byId.keySet());
        List<Faults.Fault> faults = byId.get(21L);
        assertEquals(Arrays.asList(Faults.ALARM, Faults.OVERDUE, Faults.LIMITS), kinds(faults));
        assertNull(faults.get(1).since);
        assertEquals("Alarm offen", faults.get(0).text);
        assertTrue(byId.get(22L).isEmpty());
        assertTrue(Faults.parse(null).isEmpty());
        assertTrue(Faults.parse(mapper.readTree("{}")).isEmpty());
    }

    @Test
    public void faultsOfSeveralRowsAreMergedWithoutDuplicates() {
        Map<Long, List<Faults.Fault>> byId = new HashMap<>();
        byId.put(1L, new ArrayList<>(Arrays.asList(new Faults.Fault(Faults.LIMITS, null, "a über Grenzwert"))));
        byId.put(2L, new ArrayList<>(Arrays.asList(new Faults.Fault(Faults.OVERDUE, null, "b überfällig"),
                new Faults.Fault(Faults.ALARM, null, "b Alarm"))));
        byId.put(3L, new ArrayList<>(Arrays.asList(new Faults.Fault(Faults.OVERDUE, null, "b überfällig"))));
        List<Faults.Fault> merged = Faults.of(Arrays.asList(1L, 2L, 3L, 4L, null), byId);
        assertEquals(Arrays.asList(Faults.ALARM, Faults.OVERDUE, Faults.LIMITS), kinds(merged));
        assertTrue(Faults.of(Collections.singletonList(4L), byId).isEmpty());
        assertTrue(Faults.of(null, byId).isEmpty());
    }

    @Test
    public void faultColours() {
        assertEquals("#c62828", Faults.color(Faults.ALARM));
        assertEquals("#ef6c00", Faults.color(Faults.OVERDUE));
        assertEquals("#f9a825", Faults.color(Faults.LIMITS));
    }

    @Test
    public void requestsHoldAtMost500Ids() {
        assertTrue(Faults.chunks(Collections.emptyList()).isEmpty());
        assertEquals(Collections.singletonList("1,2,3"), Faults.chunks(Arrays.asList(3L, 1L, 2L, 2L, -1L, 0L)));
        List<Long> many = new ArrayList<>();
        for (long i = 1; i <= 1001; i++) many.add(i);
        List<String> parts = Faults.chunks(many);
        assertEquals(3, parts.size());
        assertEquals(500, parts.get(0).split(",").length);
        assertEquals(500, parts.get(1).split(",").length);
        assertEquals("1001", parts.get(2));
    }

    @Test
    public void historyReducesLongSeries() {
        List<double[]> points = new ArrayList<>();
        for (int i = 0; i < 1000; i++) points.add(new double[]{i, i % 2});
        List<double[]> reduced = HistoryDialog.reduce(points, 100);
        assertEquals(100, reduced.size());
        assertEquals(4.5, reduced.get(0)[0], 1e-9);
        assertEquals(0.5, reduced.get(0)[1], 1e-9);
        assertSame(points, HistoryDialog.reduce(points, 1000));
    }

    // ---------------------------------------------------------------- map block

    @Test
    public void defaultMapBlockMatchesTheWebApp() throws Exception {
        assertEquals(mapper.readTree("{\"objectID\":\"-1\",\"zoom\":-1,\"lat\":null,\"lon\":null,\"showStatus\":true}"),
                mapper.valueToTree(new MapNode()));
    }

    @Test
    public void mapBlockRoundTripsThroughTheServerReader() throws Exception {
        MapNode node = new MapNode();
        node.setObjectID(4711);
        node.setZoom(12);
        node.setCentre(51.3, 9.4);
        node.setShowStatus(false);
        JsonNode json = mapper.valueToTree(node);
        assertEquals(mapper.readTree("{\"objectID\":\"4711\",\"zoom\":12,\"lat\":51.3,\"lon\":9.4,\"showStatus\":false}"), json);

        Map<String, Object> server = DashboardReader.map(json);
        assertEquals(4711L, ((Number) server.get("objectId")).longValue());
        assertEquals(12, server.get("zoom"));
        assertEquals(51.3, (Double) server.get("lat"), 0d);
        assertEquals(9.4, (Double) server.get("lon"), 0d);
        assertEquals(false, server.get("showStatus"));

        MapNode back = mapper.treeToValue(json, MapNode.class);
        assertEquals(json, mapper.valueToTree(back));

        Map<String, Object> defaults = DashboardReader.map(mapper.valueToTree(new MapNode()));
        assertNull(defaults.get("objectId"));
        assertEquals(-1, defaults.get("zoom"));
        assertNull(defaults.get("lat"));
        assertNull(defaults.get("lon"));
        assertEquals(true, defaults.get("showStatus"));
    }

    @Test
    public void invalidMapValuesAreNormalisedLikeTheServer() throws Exception {
        MapNode node = mapper.treeToValue(mapper.readTree(
                "{\"objectID\":\"abc\",\"zoom\":25,\"lat\":95,\"lon\":9.4,\"showStatus\":true,\"other\":1}"), MapNode.class);
        JsonNode json = mapper.valueToTree(node);
        assertEquals(mapper.readTree("{\"objectID\":\"-1\",\"zoom\":-1,\"lat\":null,\"lon\":null,\"showStatus\":true}"), json);
        Map<String, Object> server = DashboardReader.map(json);
        assertNull(server.get("lat"));
        assertEquals(-1, server.get("zoom"));

        MapNode half = new MapNode();
        half.setCentre(51.3, null);
        assertFalse(half.hasCentre());
        assertNull(mapper.valueToTree(half).get("lat").numberValue());
    }

    @Test
    public void embedAddressHoldsTheSettingsAndTheTokenOnlyInTheFragment() {
        MapNode node = new MapNode();
        assertEquals("/app/embed/map?scope=&zoom=-1", node.embedPath());
        node.setObjectID(12);
        node.setZoom(9);
        node.setCentre(50.1109, 8.6821);
        node.setShowStatus(false);
        assertEquals("/app/embed/map?scope=12&zoom=9&lat=50.110900&lon=8.682100&status=false", node.embedPath());
        assertEquals("#token=a.b%2Bc", MapNode.tokenFragment("a.b+c"));
        assertEquals("", MapNode.tokenFragment(null));
    }

    private static List<String> kinds(List<Faults.Fault> faults) {
        List<String> kinds = new ArrayList<>();
        for (Faults.Fault f : faults) kinds.add(f.kind);
        return kinds;
    }

    @Test
    public void historyEndsAtNow() {
        org.joda.time.DateTime now = new org.joda.time.DateTime(2026, 12, 23, 12, 30);
        org.joda.time.DateTime monday = new org.joda.time.DateTime(2026, 12, 21, 0, 0);
        org.joda.time.DateTime sunday = new org.joda.time.DateTime(2026, 12, 27, 23, 59);
        org.joda.time.Interval week = new org.joda.time.Interval(monday, sunday);
        assertEquals(new org.joda.time.Interval(monday, now), HistoryDialog.untilNow(week, now));
        org.joda.time.Interval past = new org.joda.time.Interval(monday.minusDays(7), monday);
        assertEquals(past, HistoryDialog.untilNow(past, now));
        assertEquals(new org.joda.time.Interval(now.minusDays(7), now), HistoryDialog.untilNow(null, now));
        assertEquals(new org.joda.time.Interval(now.minusDays(7), now), HistoryDialog.untilNow(new org.joda.time.Interval(now.plusDays(1), now.plusDays(2)), now));
    }
}
