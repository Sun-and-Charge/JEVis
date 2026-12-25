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
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.iso.ActionItem;
import org.jevis.commons.iso.IsoJson;
import org.joda.time.DateTime;
import org.junit.Test;

import static org.jevis.rest.web.FakeEditStore.ZONE;
import static org.jevis.rest.web.FakeEditStore.obj;
import static org.junit.Assert.*;

/**
 * Measured saving of an action against a baseline (R19 part 3): the field "Baseline" of {@code PUT
 * /actions/items/{id}} with the note at the start, and {@code GET /actions/items/{id}/savings}.
 */
public class WebSavingsTest {

    private static final DateTime NOW = new DateTime(2026, 12, 25, 10, 0, ZONE);
    private static final DateTime EARLIER = new DateTime(2026, 11, 1, 8, 0, ZONE);
    private static final String DATA = IsoJson.ATTRIBUTE_DATA;
    private static final String NOTES = ResourceWebNotes.CLASS_DATA_NOTES;
    private static final String MODEL = "{\"version\":1,\"role\":\"EXPECTED\",\"name\":\"Gas Verwaltung\",\"target\":25,\"drivers\":[],"
            + "\"aggregation\":\"MONTHLY\",\"zone\":\"Europe/Berlin\",\"period\":{\"mode\":\"FIXED\",\"from\":\"2025-01-01\",\"to\":\"2026-01-01\"},"
            + "\"coefficients\":[100.0],\"rSquared\":0.91,\"cvRmse\":0.08,\"outputs\":{\"expected\":40,\"deviation\":41}}";

    /* organisation 1 > plan 10 > directory 11 > action 12 (No 4, done 1.3.2026);
       folder 3 > gas 20 > clean 25 (measured); folder 3 > expected 40; calculations 5 > model 30, other calculation 31 */
    static FakeEditStore store(String action) {
        FakeEditStore store = new FakeEditStore();
        store.add(obj(1, "Organisation", ResourceWebNavigation.CLASS_ORGANIZATION, 0),
                obj(10, "Plan", ActionItem.PLAN_CLASS_NAME, 1),
                obj(11, "Action Directory", "Action Directory", 10),
                obj(12, "AP 004 - LED Halle", ActionItem.CLASS_NAME, 11),
                obj(3, "Daten", "Data Directory", 1),
                obj(20, "Gas", "Data", 3),
                obj(25, "Gas clean", "Clean Data", 20),
                obj(40, "Gas Verwaltung – Erwartungswert", "Data", 3),
                obj(5, "Berechnungen", "Calculation Directory", 1),
                obj(30, "Gas Verwaltung – Erwartungswert", "Calculation", 5),
                obj(31, "Andere", "Calculation", 5));
        store.type("Data", null, "Value", JEVisConstants.PrimitiveType.DOUBLE);
        store.type("Clean Data", "Data", "Value", JEVisConstants.PrimitiveType.DOUBLE);
        store.type("Calculation", null, "Regression Model", JEVisConstants.PrimitiveType.STRING);
        store.type(NOTES, null, "Value", JEVisConstants.PrimitiveType.STRING, "Tag", JEVisConstants.PrimitiveType.STRING,
                "User", JEVisConstants.PrimitiveType.STRING);
        store.sample(10, ActionItem.PLAN_ATTRIBUTE_PREFIX, EARLIER, "AP", null);
        store.sample(30, "Regression Model", EARLIER, MODEL, null);
        store.file(12, DATA, EARLIER, "DataModel_v2_202611010800.json", action);
        /* 2025: 100 per month; from March 2026 expected 100, measured 90 */
        for (int m = 1; m <= 12; m++) store.sample(25, "Value", new DateTime(2025, m, 2, 0, 0, ZONE), "100", null);
        for (int m = 3; m <= 12; m++) {
            store.sample(40, "Value", new DateTime(2026, m, 2, 0, 0, ZONE), "100", null);
            store.sample(25, "Value", new DateTime(2026, m, 2, 0, 0, ZONE), "90", null);
        }
        store.sample(25, "Value", new DateTime(2026, 3, 1, 0, 0, ZONE), "0", null);
        store.write.add(12L);
        store.write.add(20L);
        store.create.add(20L);
        store.delete.add(20L);
        return store;
    }

    static final String DONE = "{\"No\": 4, \"Title\": \"LED Halle\", \"Done Date\": \"2026-03-01T00:00:00.000+01:00\","
            + " \"Consumption\": {\"Diff\": 2000.0}, \"Deleted\": false}";

    static WebEdit.Reply put(FakeEditStore store, String baseline) throws Exception {
        String body = "{\"version\":\"" + WebEdit.version(store.latest(12, DATA)) + "\",\"fields\":{\"Baseline\":" + baseline + "}}";
        return WebEdit.call(store, s -> ResourceWebEditIso.update(s, ResourceWebEditIso.Kind.ACTIONS, 12, body, "de", NOW));
    }

    static ObjectNode stored(FakeEditStore store) {
        return IsoJsonTree.parse(store.latestFile(12, DATA));
    }

    @Test
    public void baselineIsValidatedAndTheNoteWritten() throws Exception {
        FakeEditStore store = store(DONE);
        WebEdit.Reply reply = put(store, "{\"mode\":\"MODEL\",\"model\":30,\"writeNote\":true}");
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        JsonNode baseline = stored(store).get("Baseline");
        assertEquals("MODEL", baseline.get("mode").asText());
        assertEquals(30, baseline.get("model").asLong());
        assertEquals(12, baseline.get("baselineMonths").asInt());
        assertFalse(baseline.has("writeNote"));
        String note = baseline.get("note").asText();
        long notesObject = Long.parseLong(note.substring(0, note.indexOf('-')));
        assertEquals(NOTES, store.object(notesObject).getJevisClass());
        assertEquals(20, (long) store.object(notesObject).getParent());
        DateTime start = new DateTime(2026, 3, 1, 0, 0, ZONE);
        assertEquals(notesObject + "-" + start.getMillis(), note);
        assertEquals("Maßnahme AP 004 LED Halle umgesetzt", store.at(notesObject, "Value", start).getValue());
        assertTrue(FakeEditStore.json(reply).get("baseline").get("note").asText().equals(note));

        /* another date moves the note */
        reply = put(store, "{\"mode\":\"MODEL\",\"model\":30,\"from\":\"2026-04-01\",\"writeNote\":true}");
        assertEquals(200, reply.status);
        DateTime april = new DateTime(2026, 4, 1, 0, 0, ZONE);
        assertNull(store.at(notesObject, "Value", start));
        assertNotNull(store.at(notesObject, "Value", april));
        assertEquals(notesObject + "-" + april.getMillis(), stored(store).get("Baseline").get("note").asText());

        /* removing the baseline leaves the note */
        reply = put(store, "null");
        assertEquals(200, reply.status);
        assertFalse(stored(store).has("Baseline"));
        assertNotNull(store.at(notesObject, "Value", april));
    }

    @Test
    public void invalidBaselines() throws Exception {
        FakeEditStore store = store(DONE);
        WebEdit.Reply reply = put(store, "{\"mode\":\"X\"}");
        assertEquals(400, reply.status);
        assertTrue(String.valueOf(reply.body).contains("mode must be MODEL or ROW"));
        reply = put(store, "{\"mode\":\"MODEL\",\"model\":31,\"baselineMonths\":50}");
        assertEquals(400, reply.status);
        assertTrue(String.valueOf(reply.body).contains("readable regression model"));
        assertTrue(String.valueOf(reply.body).contains("baselineMonths must be 1 to 36"));
        reply = put(store, "{\"mode\":\"ROW\",\"row\":5,\"from\":\"1.3.2026\"}");
        assertTrue(String.valueOf(reply.body).contains("row must be a readable data row"));
        assertTrue(String.valueOf(reply.body).contains("from must be yyyy-MM-dd"));
        store.hidden.add(30L);
        store.add();
        reply = put(store, "{\"mode\":\"MODEL\",\"model\":30}");
        assertEquals(400, reply.status);
    }

    @Test
    public void savingsAgainstTheModel() throws Exception {
        FakeEditStore store = store(DONE);
        assertEquals(200, put(store, "{\"mode\":\"MODEL\",\"model\":30}").status);
        WebEdit.Reply reply = WebEdit.call(store, s -> WebSavings.savings(s, 12, "2026-11-30", NOW));
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        JsonNode json = FakeEditStore.json(reply);
        assertEquals("OK", json.get("status").asText());
        assertEquals("2026-03-01", json.get("from").asText());
        assertEquals(9, json.get("months").size());
        JsonNode march = json.get("months").get(0);
        assertEquals(100, march.get("expected").asDouble(), 1e-9);
        assertEquals(90, march.get("measured").asDouble(), 1e-9);
        assertEquals(10, march.get("saving").asDouble(), 1e-9);
        assertEquals(90, json.get("months").get(8).get("cumulative").asDouble(), 1e-9);
        assertEquals(90, json.get("total").get("saving").asDouble(), 1e-9);
        assertEquals(275, json.get("total").get("days").asInt());
        assertEquals(2000, json.get("planned").get("diff").asDouble(), 1e-9);
        assertEquals("Gas Verwaltung", json.get("model").get("name").asText());
        assertEquals("2025-01-01", json.get("model").get("period").get("from").asText());
        assertEquals("kWh", json.get("unit").asText());

        /* until today: December is running */
        json = FakeEditStore.json(WebEdit.call(store, s -> WebSavings.savings(s, 12, null, NOW)));
        assertEquals("RUNNING", json.get("months").get(9).get("status").asText());
        assertEquals(90, json.get("total").get("saving").asDouble(), 1e-9);

        /* an expected row of an older model (not cut at 0) with a negative step: counted as 0 */
        store.sample(40, "Value", new DateTime(2026, 3, 3, 0, 0, ZONE), "-50", null);
        json = FakeEditStore.json(WebEdit.call(store, s -> WebSavings.savings(s, 12, "2026-11-30", NOW)));
        assertEquals(100, json.get("months").get(0).get("expected").asDouble(), 1e-9);
        assertEquals(90, json.get("total").get("saving").asDouble(), 1e-9);

        /* a model fitted on the period of the measure */
        store.sample(30, "Regression Model", NOW, MODEL.replace("\"to\":\"2026-01-01\"", "\"to\":\"2026-06-01\""), null);
        json = FakeEditStore.json(WebEdit.call(store, s -> WebSavings.savings(s, 12, "2026-11-30", NOW)));
        assertEquals("MODEL_OUTSIDE", json.get("status").asText());
    }

    @Test
    public void savingsAgainstARowAndStatuses() throws Exception {
        FakeEditStore store = store(DONE);
        assertEquals(200, put(store, "{\"mode\":\"ROW\",\"row\":25,\"baselineMonths\":12}").status);
        JsonNode json = FakeEditStore.json(WebEdit.call(store, s -> WebSavings.savings(s, 12, "2026-11-30", NOW)));
        assertEquals("OK", json.get("status").asText());
        assertEquals(100, json.get("baseline").asDouble(), 1e-9);
        assertEquals(10, json.get("months").get(1).get("saving").asDouble(), 1e-9);

        /* without baseline months before the start */
        assertEquals(200, put(store, "{\"mode\":\"ROW\",\"row\":25,\"from\":\"2025-01-01\"}").status);
        json = FakeEditStore.json(WebEdit.call(store, s -> WebSavings.savings(s, 12, "2026-11-30", NOW)));
        assertEquals("NO_BASELINE", json.get("status").asText());

        /* not done yet: forecast only */
        FakeEditStore planned = store("{\"No\": 5, \"Title\": \"Pumpen\", \"Planned Date\": \"2027-02-01T00:00:00.000+01:00\"}");
        assertEquals(200, put(planned, "{\"mode\":\"MODEL\",\"model\":30}").status);
        json = FakeEditStore.json(WebEdit.call(planned, s -> WebSavings.savings(s, 12, null, NOW)));
        assertEquals("NOT_STARTED", json.get("status").asText());
        assertTrue(json.get("forecastOnly").asBoolean());

        FakeEditStore none = store("{\"No\": 6, \"Title\": \"Ohne\"}");
        json = FakeEditStore.json(WebEdit.call(none, s -> WebSavings.savings(s, 12, null, NOW)));
        assertEquals("NO_BASELINE", json.get("status").asText());
    }
}
