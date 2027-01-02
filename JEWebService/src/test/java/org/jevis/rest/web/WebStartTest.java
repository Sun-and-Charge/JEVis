/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Start page areas (design system 12, phase 7). */
public class WebStartTest {

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @Test
    @SuppressWarnings("unchecked")
    public void alarmsInScopeCountedTopFiveListed() {
        List<Map<String, Object>> alarms = new ArrayList<>();
        for (long row = 1; row <= 8; row++) {
            alarms.add(map("row", map("id", row, "name", "Reihe " + row), "typeName", "Grenzwert",
                    "timestamp", "2027-01-02T10:00:00.000+01:00", "site", map("id", 10L, "name", "Musterwerk")));
        }
        Map<String, Object> area = WebStart.alarmsArea(alarms, row -> row != 3L);
        assertEquals("alarms", area.get("key"));
        assertEquals(7, area.get("count"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) area.get("items");
        assertEquals(5, items.size());
        assertEquals("Reihe 1", items.get(0).get("title"));
        assertEquals("Reihe 4", items.get(2).get("title"));
        assertEquals("alarms", ((Map<String, Object>) items.get(0).get("link")).get("name"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void tasksKeepTheirLinkAndTotal() {
        Map<String, Object> task = map("kind", "ACTION", "id", 42L, "number", "MW 001", "title", "Druckluft", "due", "2027-01-05",
                "overdue", true, "responsible", "Max Mustermann", "site", null,
                "link", map("name", "actionPlans", "query", map("plan", "7", "id", "42")));
        Map<String, Object> area = WebStart.tasksArea(WebStart.ACTIONS, map("items", Collections.singletonList(task), "total", 12), "actionPlans");
        assertEquals(12, area.get("count"));
        Map<String, Object> item = ((List<Map<String, Object>>) area.get("items")).get(0);
        assertEquals("MW 001 Druckluft", item.get("title"));
        assertEquals("Max Mustermann", item.get("detail"));
        assertEquals(true, item.get("overdue"));
        assertEquals("42", ((Map<String, Object>) ((Map<String, Object>) item.get("link")).get("query")).get("id"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void dataSourcesCountOverdueTargetsMostFirst() {
        List<Map<String, Object>> sources = Arrays.asList(
                map("id", 1L, "name", "A", "channels", map("overdue", 0)),
                map("id", 2L, "name", "B", "channels", map("overdue", 2)),
                map("id", 3L, "name", "C", "channels", map("overdue", 5)));
        Map<String, Object> area = WebStart.dataSourcesArea(sources);
        assertEquals(7, area.get("count"));
        assertEquals(2, area.get("entries"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) area.get("items");
        assertEquals(2, items.size());
        assertEquals("C", items.get(0).get("title"));
        assertEquals(5, items.get(0).get("count"));
        assertEquals(3L, ((Map<String, Object>) ((Map<String, Object>) items.get(0).get("link")).get("params")).get("id"));
    }

    @Test
    public void onlyRecentDeviationsCount() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        DateTime now = new DateTime(2027, 1, 2, 12, 0, DateTimeZone.forID("Europe/Berlin"));
        DateTime since = now.minusDays(WebStart.INVOICE_DAYS);
        assertNotNull(WebStart.deviationSince(mapper.readTree("{\"status\":\"DEVIATION\",\"checkedAt\":\"2026-12-20T08:00:00.000+01:00\"}"), since));
        assertNull(WebStart.deviationSince(mapper.readTree("{\"status\":\"DEVIATION\",\"checkedAt\":\"2026-11-01T08:00:00.000+01:00\"}"), since));
        assertNull(WebStart.deviationSince(mapper.readTree("{\"status\":\"OK\",\"checkedAt\":\"2026-12-20T08:00:00.000+01:00\"}"), since));
        assertNull(WebStart.deviationSince(mapper.readTree("{\"status\":\"DEVIATION\"}"), since));
        assertNull(WebStart.deviationSince(null, since));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void invoicesNewestFirstWithFilterLink() {
        List<WebStart.Deviation> list = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            WebStart.Deviation d = new WebStart.Deviation();
            d.id = i;
            d.seller = "Energieversorger Nord";
            d.number = "R-" + i;
            d.checkedAt = new DateTime(2026, 12, 10 + i, 8, 0, DateTimeZone.UTC);
            list.add(d);
        }
        Map<String, Object> area = WebStart.invoicesArea(list);
        assertEquals(6, area.get("count"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) area.get("items");
        assertEquals(5, items.size());
        assertEquals("Energieversorger Nord · R-6", items.get(0).get("title"));
        assertEquals("DEVIATION", ((Map<String, Object>) ((Map<String, Object>) area.get("link")).get("query")).get("check"));
    }

    @Test
    public void areasInTileOrder() {
        Map<String, Map<String, Object>> areas = new LinkedHashMap<>();
        areas.put(WebStart.INVOICES, map("key", WebStart.INVOICES));
        areas.put(WebStart.ALARMS, map("key", WebStart.ALARMS));
        areas.put(WebStart.ACTIONS, map("key", WebStart.ACTIONS));
        List<Map<String, Object>> ordered = WebStart.ordered(areas);
        assertEquals(Arrays.asList("alarms", "actions", "invoices"), Arrays.asList(ordered.get(0).get("key"), ordered.get(1).get("key"), ordered.get(2).get("key")));
        assertTrue(WebStart.ordered(new LinkedHashMap<>()).isEmpty());
    }
}
