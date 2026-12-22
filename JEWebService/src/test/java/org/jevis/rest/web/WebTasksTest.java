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
import org.jevis.commons.appointment.Appointment;
import org.jevis.commons.iso.ActionItem;
import org.jevis.commons.iso.NonconformityItem;
import org.jevis.commons.maintenance.MaintenanceEntry;
import org.joda.time.DateTime;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.jevis.rest.web.FakeEditStore.*;
import static org.junit.Assert.*;

/**
 * The open entries of the dashboard widget "Tasks" and {@code GET /web/tasks} (tender point 05).
 */
public class WebTasksTest {

    /* the reading round fixture (building 2 "Musterwerk", round 7001 escalated, due 2026-11-01, today 2026-11-13) plus
       action plan 500 (actions 511 open overdue, 512 due in 5 days, 513 done, 514 open without date, 515 hidden),
       nonconformity plan 600 (621 open due in 20 days, 622 closed), maintenance 701 planned in the past, 702 done,
       703 in progress tomorrow, appointments 801 open overdue, 802 done, 803 open in 3 days (in building 5) */
    private static final DateTime NOW = new DateTime(2026, 11, 13, 10, 30, 15, ZONE);
    private static final DateTime T = new DateTime(2026, 1, 1, 0, 0, ZONE);

    private static FakeEditStore store() {
        FakeEditStore store = ResourceWebReadingRoundsTest.store();
        store.add(obj(500, "Aktionsplan", ActionItem.PLAN_CLASS_NAME, 2),
                obj(510, "Action Directory", "Action Directory", 500),
                obj(511, "1", ActionItem.CLASS_NAME, 510),
                obj(512, "2", ActionItem.CLASS_NAME, 510),
                obj(513, "3", ActionItem.CLASS_NAME, 510),
                obj(514, "4", ActionItem.CLASS_NAME, 510),
                obj(515, "5", ActionItem.CLASS_NAME, 510),
                obj(600, "Abweichungen", NonconformityItem.PLAN_CLASS_NAME, 2),
                obj(621, "1", NonconformityItem.CLASS_NAME, 600),
                obj(622, "2", NonconformityItem.CLASS_NAME, 600),
                obj(700, "Wartung", MaintenanceEntry.DIRECTORY_CLASS_NAME, 2),
                obj(701, "Update", MaintenanceEntry.CLASS_NAME, 700),
                obj(702, "Old", MaintenanceEntry.CLASS_NAME, 700),
                obj(703, "Running", MaintenanceEntry.CLASS_NAME, 700),
                obj(800, "Termine", Appointment.DIRECTORY_CLASS_NAME, 2),
                obj(801, "Prüfung", Appointment.CLASS_NAME, 800),
                obj(802, "Erledigt", Appointment.CLASS_NAME, 800),
                obj(810, "Termine", Appointment.DIRECTORY_CLASS_NAME, 5),
                obj(803, "Kalibrierung", Appointment.CLASS_NAME, 810));
        store.hidden.add(515L);
        store.sample(500, ActionItem.PLAN_ATTRIBUTE_PREFIX, T, "MW", null);
        action(store, 511, 1, "Druckluft prüfen", "Offen", "2026-11-01T00:00:00.000+01:00", null, "Max");
        action(store, 512, 2, "Beleuchtung", "Offen", "2026-11-18T00:00:00.000+01:00", null, null);
        action(store, 513, 3, "Pumpe", "Erledigt", "2026-10-01T00:00:00.000+02:00", null, null);
        action(store, 514, 4, "Ohne Datum", "Offen", null, null, null);
        action(store, 515, 5, "Verborgen", "Offen", "2026-11-01T00:00:00.000+01:00", null, null);
        store.file(621, "Data", T, "data.json", "{\"Nr\":1,\"Title\":\"Leck\",\"Responsible Person\":\"Erika\","
                + "\"Planned Date\":\"2026-12-03T00:00:00.000+01:00\"}");
        store.file(622, "Data", T, "data.json", "{\"Nr\":2,\"Title\":\"Zu\",\"Planned Date\":\"2026-11-01T00:00:00.000+01:00\","
                + "\"Done Date\":\"2026-11-02T00:00:00.000+01:00\"}");
        store.sample(701, "Data", T, "{\"title\":\"Server update\",\"start\":\"2026-11-10T18:00\",\"status\":\"PLANNED\"}", null);
        store.sample(702, "Data", T, "{\"title\":\"Old\",\"start\":\"2026-11-01T18:00\",\"status\":\"DONE\"}", null);
        store.sample(703, "Data", T, "{\"title\":\"Running\",\"start\":\"2026-11-14T08:00\",\"status\":\"IN_PROGRESS\"}", null);
        store.sample(801, "Data", T, "{\"title\":\"Prüfung\",\"due\":\"2026-11-11T09:00\",\"status\":\"OPEN\"}", null);
        store.sample(802, "Data", T, "{\"title\":\"Erledigt\",\"due\":\"2026-11-11T09:00\",\"status\":\"DONE\"}", null);
        store.sample(803, "Data", T, "{\"title\":\"Kalibrierung\",\"due\":\"2026-11-16T09:00\",\"status\":\"OPEN\"}", null);
        return store;
    }

    private static void action(FakeEditStore store, long id, int no, String title, String status, String planned,
                               String done, String responsible) {
        StringBuilder json = new StringBuilder("{\"No\":" + no + ",\"Title\":\"" + title + "\",\"Status Tags\":\"" + status + "\"");
        if (planned != null) json.append(",\"Planned Date\":\"").append(planned).append("\"");
        if (done != null) json.append(",\"Done Date\":\"").append(done).append("\"");
        if (responsible != null) json.append(",\"Responsible\":\"").append(responsible).append("\"");
        store.file(id, "Data", T, "data.json", json.append("}").toString());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("items");
    }

    private static List<String> keys(Map<String, Object> result) {
        List<String> keys = new ArrayList<>();
        for (Map<String, Object> item : items(result)) keys.add(item.get("kind") + ":" + item.get("id"));
        return keys;
    }

    private static Map<String, Object> list(FakeEditStore store, String sources, Long scope, String status, Integer days,
                                            Integer limit) throws Exception {
        return WebTasks.list(store, WebTasks.Query.parse(sources, scope, status, days, limit), NOW);
    }

    @Test
    public void dueEntriesOfAllSourcesOverdueFirst() throws Exception {
        Map<String, Object> result = list(store(), null, null, null, null, 100);
        /* overdue by due date: action 511 and round (11-01, by title), maintenance 701 (11-10), appointment 801 (11-11);
           then due within 14 days: maintenance 703 (11-14), appointment 803 (11-16), action 512 (11-18) */
        assertEquals(List.of("ACTION:511", "READING:7001", "MAINTENANCE:701", "APPOINTMENT:801", "MAINTENANCE:703",
                "APPOINTMENT:803", "ACTION:512"), keys(result));
        assertEquals(7, result.get("total"));
    }

    @Test
    public void itemsCarryNumberDueSiteAndLink() throws Exception {
        JsonNode items = MAPPER.valueToTree(list(store(), null, null, "OPEN", null, 100).get("items"));
        JsonNode action = null;
        JsonNode round = null;
        JsonNode nc = null;
        for (JsonNode item : items) {
            if (item.get("id").asLong() == 511) action = item;
            if (item.get("id").asLong() == 7001) round = item;
            if (item.get("id").asLong() == 621) nc = item;
        }
        assertNotNull(action);
        assertEquals("MW 001", action.get("number").asText());
        assertEquals("Druckluft prüfen", action.get("title").asText());
        assertEquals("2026-11-01", action.get("due").asText());
        assertTrue(action.get("overdue").asBoolean());
        assertEquals("Offen", action.get("status").asText());
        assertEquals("Max", action.get("responsible").asText());
        assertEquals(500, action.get("planId").asLong());
        assertEquals(2, action.get("site").get("id").asLong());
        assertEquals("Musterwerk", action.get("site").get("name").asText());
        assertEquals("actionPlans", action.get("link").get("name").asText());
        assertEquals("500", action.get("link").get("query").get("plan").asText());
        assertEquals("511", action.get("link").get("query").get("id").asText());

        assertNotNull(round);
        assertEquals("ESCALATED", round.get("status").asText());
        assertTrue(round.get("overdue").asBoolean());
        assertTrue(round.get("detail").asText().matches("\\d+/\\d+"));
        assertEquals("readings", round.get("link").get("name").asText());
        assertEquals("7001", round.get("link").get("query").get("round").asText());

        assertNotNull(nc);
        assertFalse(nc.get("overdue").asBoolean());
        assertEquals("Erika", nc.get("responsible").asText());
        assertEquals("nonconformities", nc.get("link").get("name").asText());
    }

    @Test
    public void openListsEverythingOpenButNothingDoneOrHidden() throws Exception {
        List<String> keys = keys(list(store(), null, null, "OPEN", null, 100));
        assertTrue(keys.containsAll(List.of("ACTION:514", "NONCONFORMITY:621")));
        for (String closed : List.of("ACTION:513", "ACTION:515", "NONCONFORMITY:622", "MAINTENANCE:702", "APPOINTMENT:802")) {
            assertFalse(closed, keys.contains(closed));
        }
        /* entries without due date at the end */
        assertEquals("ACTION:514", keys.get(keys.size() - 1));
    }

    @Test
    public void overdueOnlyAndDays() throws Exception {
        assertEquals(List.of("ACTION:511", "READING:7001", "MAINTENANCE:701", "APPOINTMENT:801"),
                keys(list(store(), null, null, "OVERDUE", null, 100)));
        /* 1 day: only what is overdue or due until tomorrow */
        assertEquals(List.of("ACTION:511", "READING:7001", "MAINTENANCE:701", "APPOINTMENT:801", "MAINTENANCE:703"),
                keys(list(store(), null, null, "DUE", 1, 100)));
        /* 30 days include the nonconformity of 2026-12-03 */
        assertTrue(keys(list(store(), null, null, "DUE", 30, 100)).contains("NONCONFORMITY:621"));
    }

    @Test
    public void sourcesScopeAndLimit() throws Exception {
        assertEquals(List.of("ACTION:511", "APPOINTMENT:801", "APPOINTMENT:803", "ACTION:512"),
                keys(list(store(), "action,APPOINTMENT", null, null, null, 100)));
        /* building 5 holds only appointment 803 */
        assertEquals(List.of("APPOINTMENT:803"), keys(list(store(), null, 5L, null, null, 100)));
        Map<String, Object> limited = list(store(), null, null, null, null, 2);
        assertEquals(2, items(limited).size());
        assertEquals(7, limited.get("total"));
    }

    @Test
    public void unknownSourcesAndStatusAreRejected() {
        try {
            WebTasks.Query.parse("ACTION,TODO", null, null, null, null);
            fail();
        } catch (WebEdit.Stop e) {
            assertEquals(400, e.reply.status);
        }
        try {
            WebTasks.Query.parse(null, null, "LATE", null, null);
            fail();
        } catch (WebEdit.Stop e) {
            assertEquals(400, e.reply.status);
        }
    }

    @Test
    public void widgetConfigurationBecomesTheQuery() {
        Map<String, Object> config = org.jevis.commons.dashboard.DashboardReader.tasks(null);
        WebTasks.Query query = WebTasks.Query.of(config);
        assertEquals(5, query.sources.size());
        assertEquals("DUE", query.status);
        assertEquals(14, query.days);
        assertEquals(10, query.limit);
        assertNull(query.scope);
    }
}
