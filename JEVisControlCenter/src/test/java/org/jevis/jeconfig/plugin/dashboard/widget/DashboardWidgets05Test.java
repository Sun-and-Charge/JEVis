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
import javafx.scene.paint.Color;
import org.jevis.jeconfig.plugin.dashboard.config2.RankingNode;
import org.jevis.jeconfig.plugin.dashboard.config2.TasksNode;
import org.jevis.jeconfig.plugin.dashboard.config2.VideoNode;
import org.joda.time.LocalDate;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Tender point 05: stored blocks of the Video, Tasks and Ranking widgets (the same JSON as the web app writes), the
 * ranking logic (same as the web app's ranking.ts), the tasks answer and the video content check.
 */
public class DashboardWidgets05Test {

    private final ObjectMapper mapper = new ObjectMapper();

    // ---------------------------------------------------------------- stored blocks

    @Test
    public void defaultBlocksMatchTheWebApp() throws Exception {
        assertEquals(mapper.readTree("{\"objectID\":\"-1\",\"autoplay\":true,\"loop\":true,\"muted\":true,\"controls\":false}"),
                mapper.valueToTree(new VideoNode()));
        assertEquals(mapper.readTree("{\"sources\":[\"ACTION\",\"NONCONFORMITY\",\"MAINTENANCE\",\"APPOINTMENT\",\"READING\"],"
                        + "\"objectID\":\"-1\",\"status\":\"DUE\",\"days\":14,\"limit\":10,\"showSite\":true,\"showResponsible\":true}"),
                mapper.valueToTree(new TasksNode()));
        assertEquals(mapper.readTree("{\"order\":\"DESC\",\"top\":0,\"showAverage\":true,\"colorMode\":\"RANK\",\"target\":null,"
                        + "\"goodColor\":\"0x2e7d32ff\",\"badColor\":\"0xc62828ff\",\"divisors\":[]}"),
                mapper.valueToTree(new RankingNode()));
    }

    @Test
    public void rankingBlockRoundTrip() throws Exception {
        String stored = "{\"order\":\"ASC\",\"top\":3,\"showAverage\":false,\"colorMode\":\"TARGET\",\"target\":120.5,"
                + "\"goodColor\":\"0x00ff00ff\",\"badColor\":\"0xff0000ff\",\"divisors\":["
                + "{\"row\":\"-1-23684-Value\",\"objectID\":\"30001\",\"attribute\":\"Value\",\"value\":null,\"unit\":\"m²\"},"
                + "{\"row\":\"-1-23685-Value\",\"objectID\":null,\"attribute\":\"Value\",\"value\":250.0,\"unit\":\"MA\"}],\"future\":1}";
        RankingNode node = mapper.treeToValue(mapper.readTree(stored), RankingNode.class);
        assertEquals("ASC", node.getOrder());
        assertEquals(Long.valueOf(30001L), node.divisorOf("-1-23684-Value").getDivisorObjectID());
        assertEquals(250d, node.divisorOf("-1-23685-Value").getValue(), 0d);
        assertNull(node.divisorOf("-1-23685-Value").getDivisorObjectID());
        JsonNode written = mapper.valueToTree(node);
        assertEquals("30001", written.path("divisors").get(0).path("objectID").asText());
        assertTrue(written.path("divisors").get(1).path("objectID").isNull());
        assertEquals(120.5, written.path("target").asDouble(), 0d);
    }

    @Test
    public void tasksQuery() throws Exception {
        TasksNode node = mapper.treeToValue(mapper.readTree("{\"sources\":[\"ACTION\",\"reading\",\"BOGUS\"],\"objectID\":\"4711\","
                + "\"status\":\"overdue\",\"days\":7,\"limit\":5}"), TasksNode.class);
        assertEquals("web/tasks?sources=ACTION,READING&scope=4711&status=OVERDUE&days=7&limit=5&lang=de", node.query("de"));
        node.setScopeID(-1);
        assertEquals("-1", node.getObjectID());
        node.setSources(Collections.emptyList());
        assertNull(node.query("de"));
    }

    // ---------------------------------------------------------------- ranking

    private static RankingModel.Input input(String key, Double value, Double divisor) {
        return new RankingModel.Input(key, key, value, "kWh", value != null ? RankingModel.State.OK : RankingModel.State.NO_DATA,
                Color.BLUE, divisor, 1);
    }

    @Test
    public void rankingSortsDividesAndPutsMissingLast() {
        RankingNode node = new RankingNode();
        node.setDivisors(Arrays.asList(
                new RankingNode.Divisor("a", 1L, "Value", null, "m²"),
                new RankingNode.Divisor("b", null, null, 10d, "m²"),
                new RankingNode.Divisor("c", 2L, "Value", null, "m²")));
        List<RankingModel.Input> inputs = Arrays.asList(
                input("a", 1000d, 100d),   // 10 kWh/m²
                input("b", 300d, null),    // 30 kWh/m² (fixed divisor)
                input("c", 500d, 0d),      // divisor 0 -> "–"
                input("d", 20d, null),     // no divisor: 20 kWh
                input("e", null, null));   // no data
        RankingModel.View view = RankingModel.view(node, inputs);
        assertEquals(Arrays.asList("b", "d", "a", "c", "e"), keys(view));
        assertEquals(30d, view.entries.get(0).value, 1e-9);
        assertEquals("kWh/m²", view.entries.get(0).unit);
        assertEquals(RankingModel.State.NO_DIVISOR, view.entries.get(3).state);
        assertNull(view.entries.get(3).value);
        assertEquals(Integer.valueOf(1), view.entries.get(0).getRank());
        assertNull(view.entries.get(4).getRank());
        assertEquals(1d, view.entries.get(0).getShare(), 1e-9);
        assertEquals(20d, view.average, 1e-9);
        assertEquals("", view.unit);
    }

    @Test
    public void rankingTopAndColours() {
        RankingNode node = new RankingNode();
        node.setTop(2);
        List<RankingModel.Input> inputs = Arrays.asList(input("a", 1d, null), input("b", 3d, null), input("c", 2d, null));
        RankingModel.View view = RankingModel.view(node, inputs);
        assertEquals(Arrays.asList("b", "c"), keys(view));
        assertEquals(1, view.more);
        Color good = Color.web(RankingNode.DEFAULT_GOOD_COLOR);
        Color bad = Color.web(RankingNode.DEFAULT_BAD_COLOR);
        /* DESC: rank 1 is the largest value = bad colour (low is good) */
        assertEquals(bad, view.entries.get(0).getColor());
        assertEquals(good.interpolate(bad, 0.5), view.entries.get(1).getColor());
        assertEquals(2.5, view.average, 1e-9);
        assertEquals("kWh", view.unit);

        node.setTop(0);
        node.setOrder("ASC");
        view = RankingModel.view(node, inputs);
        assertEquals(Arrays.asList("a", "c", "b"), keys(view));
        assertEquals(good, view.entries.get(0).getColor());
        assertEquals(bad, view.entries.get(2).getColor());

        node.setColorMode("TARGET");
        node.setTarget(2d);
        view = RankingModel.view(node, inputs);
        assertEquals(good, view.entries.get(1).getColor());
        assertEquals(bad, view.entries.get(2).getColor());

        node.setColorMode("SINGLE");
        node.setShowAverage(false);
        view = RankingModel.view(node, inputs);
        assertEquals(Color.BLUE, view.entries.get(0).getColor());
        assertNull(view.average);
    }

    @Test
    public void rowKeysLikeTheServer() {
        List<String> keys = RankingModel.rowKeys(Arrays.asList(new long[]{-1, 5}, new long[]{-1, 6}, new long[]{-1, 5}, new long[]{-1, 5}),
                Arrays.asList("Value", "Value", "Value", "Value"));
        assertEquals(Arrays.asList("-1-5-Value", "-1-6-Value", "-1-5-Value-2", "-1-5-Value-3"), keys);
    }

    private static List<String> keys(RankingModel.View view) {
        return view.entries.stream().map(e -> e.key).collect(java.util.stream.Collectors.toList());
    }

    // ---------------------------------------------------------------- tasks answer

    @Test
    public void parsesTheTasksAnswer() throws Exception {
        String answer = "{\"items\":[{\"kind\":\"ACTION\",\"id\":11,\"planId\":10,\"number\":\"MW 012\",\"title\":\"Druckluft prüfen\","
                + "\"detail\":null,\"due\":\"2026-12-01\",\"overdue\":true,\"status\":\"offen\",\"responsible\":\"Technik\","
                + "\"site\":{\"id\":3,\"name\":\"Musterwerk\"},\"link\":{\"name\":\"actionPlans\",\"query\":{\"plan\":\"10\",\"id\":\"11\"}}},"
                + "{\"kind\":\"READING\",\"id\":20,\"planId\":null,\"number\":null,\"title\":\"Runde\",\"detail\":\"3/5\",\"due\":null,"
                + "\"overdue\":false,\"status\":\"OPEN\",\"responsible\":null,\"site\":null}],\"total\":7}";
        TaskList list = TaskList.parse(mapper.readTree(answer));
        assertEquals(2, list.items.size());
        assertEquals(7, list.total);
        assertEquals(5, list.more());
        TaskList.Item action = list.items.get(0);
        assertEquals("MW 012 Druckluft prüfen", action.heading());
        assertEquals(Long.valueOf(10L), action.planId);
        assertEquals(new LocalDate(2026, 12, 1), action.due);
        assertTrue(action.overdue);
        assertEquals("Musterwerk", action.site);
        TaskList.Item reading = list.items.get(1);
        assertNull(reading.planId);
        assertNull(reading.due);
        assertEquals("Runde", reading.heading());
        assertEquals("3/5", reading.detail);

        /* the dashboard data answer wraps it in "tasks" */
        assertEquals(2, TaskList.parse(mapper.readTree("{\"tasks\":" + answer + "}")).items.size());
        assertEquals(0, TaskList.parse(null).items.size());
    }

    // ---------------------------------------------------------------- video files

    @Test
    public void recognisesVideoFiles() {
        byte[] mp4 = new byte[32];
        System.arraycopy("ftypisom".getBytes(StandardCharsets.ISO_8859_1), 0, mp4, 4, 8);
        assertEquals("mp4", VideoFiles.type(mp4));
        byte[] heic = new byte[32];
        System.arraycopy("ftypheic".getBytes(StandardCharsets.ISO_8859_1), 0, heic, 4, 8);
        assertNull(VideoFiles.type(heic));
        byte[] webm = new byte[40];
        webm[0] = 0x1a;
        webm[1] = 0x45;
        webm[2] = (byte) 0xdf;
        webm[3] = (byte) 0xa3;
        System.arraycopy("webm".getBytes(StandardCharsets.ISO_8859_1), 0, webm, 20, 4);
        assertEquals("webm", VideoFiles.type(webm));
        assertNull(VideoFiles.type("not a video at all".getBytes(StandardCharsets.ISO_8859_1)));
        assertNull(VideoFiles.type(null));
    }
}
