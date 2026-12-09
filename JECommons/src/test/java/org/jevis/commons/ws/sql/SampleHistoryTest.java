/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.ws.sql;

import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonClassRelationship;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonJEVisClass;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/** R11: which writes the correction history records and what it records; neutral test data. */
public class SampleHistoryTest {

    private static final DateTime T0 = new DateTime(2026, 11, 1, 0, 0, DateTimeZone.UTC);

    private static JsonSample sample(DateTime ts, String value, String note) {
        JsonSample sample = new JsonSample();
        sample.setTs(JsonFactory.sampleDTF.print(ts));
        sample.setValue(value);
        sample.setNote(note);
        return sample;
    }

    private static SampleHistory.Change change() {
        return new SampleHistory.Change(20, "Value", 1_000L, 100, "test.user", "  Typo in the reading  ", "web:entry");
    }

    private static void inherit(Map<String, JsonJEVisClass> classes, String heir, String parent) {
        JsonJEVisClass c = classes.computeIfAbsent(heir, k -> {
            JsonJEVisClass json = new JsonJEVisClass();
            json.setName(k);
            json.setRelationships(new ArrayList<>());
            return json;
        });
        JsonClassRelationship rel = new JsonClassRelationship();
        rel.setStart(heir);
        rel.setEnd(parent);
        rel.setType(JEVisConstants.ClassRelationship.INHERIT);
        c.getRelationships().add(rel);
    }

    @Test
    public void onlyPeopleAreRecorded() {
        assertTrue(SampleHistory.recordsAuth(SQLDataSource.AuthMethod.ACCESS_TOKEN));
        assertTrue(SampleHistory.recordsAuth(SQLDataSource.AuthMethod.SESSION));
        assertTrue(SampleHistory.recordsAuth(SQLDataSource.AuthMethod.BASIC));
        assertFalse("services with an API key re-import in bulk", SampleHistory.recordsAuth(SQLDataSource.AuthMethod.API_KEY));
        assertFalse("internal requests", SampleHistory.recordsAuth(null));
    }

    @Test
    public void onlyValueOfRawClassesAndTheirHeirs() {
        Map<String, JsonJEVisClass> classes = new HashMap<>();
        inherit(classes, "Clean Data", "Data");
        inherit(classes, "Special Data", "Data");
        inherit(classes, "Special Clean Data", "Clean Data");
        assertTrue(SampleHistory.isRawClass("Data", classes));
        assertTrue(SampleHistory.isRawClass("String Data", classes));
        assertTrue(SampleHistory.isRawClass("Base Data", classes));
        assertTrue("heir of Data", SampleHistory.isRawClass("Special Data", classes));
        assertFalse("Clean Data inherits from Data but is derived", SampleHistory.isRawClass("Clean Data", classes));
        assertFalse(SampleHistory.isRawClass("Special Clean Data", classes));
        assertFalse(SampleHistory.isRawClass("Math Data", classes));
        assertFalse(SampleHistory.isRawClass("Forecast Data", classes));
        assertFalse(SampleHistory.isRawClass("Data Notes", classes));
        assertTrue(SampleHistory.appliesTo("Data", "Value", classes));
        assertFalse("other attributes are configuration", SampleHistory.appliesTo("Data", "Period", classes));
    }

    @Test
    public void unchangedValuesAndNewTimeStampsAreNoCorrection() {
        List<JsonSample> existing = Arrays.asList(sample(T0, "12.5", "import"), sample(T0.plusDays(1), "13", null));
        List<JsonSample> written = Arrays.asList(
                sample(T0, "12.50", "import"),              // same number, same note
                sample(T0.plusDays(1), "13", ""),           // null and empty note are the same
                sample(T0.plusDays(2), "14", "new"));       // new time stamp
        assertTrue(SampleHistory.updates(existing, written, change()).isEmpty());
    }

    @Test
    public void overwrittenValueOrNoteIsAnUpdate() {
        List<JsonSample> existing = Arrays.asList(sample(T0, "120", "import"), sample(T0.plusDays(1), "13", "a"));
        List<JsonSample> written = Arrays.asList(sample(T0, "12", "import"), sample(T0.plusDays(1), "13", "b"));
        List<SampleHistory.Entry> entries = SampleHistory.updates(existing, written, change());
        assertEquals(2, entries.size());
        SampleHistory.Entry first = entries.get(0);
        assertEquals(SampleHistory.KIND_UPDATE, first.kind);
        assertEquals(T0.getMillis(), first.timestamp);
        assertEquals("120", first.oldValue);
        assertEquals("12", first.newValue);
        assertEquals("import", first.oldNote);
        assertEquals("Typo in the reading", first.reason);
        assertEquals("web:entry", first.source);
        assertEquals(100, first.userId);
        assertEquals("test.user", first.userName);
        assertEquals(20, first.object);
        assertEquals("b", entries.get(1).newNote);
    }

    @Test
    public void deleteRecordsEveryDeletedSample() {
        List<SampleHistory.Entry> entries = SampleHistory.deletes(
                Arrays.asList(sample(T0, "1", "n1"), sample(T0.plusHours(1), "2", null)), change());
        assertEquals(2, entries.size());
        assertEquals(SampleHistory.KIND_DELETE, entries.get(0).kind);
        assertEquals("1", entries.get(0).oldValue);
        assertEquals("n1", entries.get(0).oldNote);
        assertNull(entries.get(0).newValue);
        assertEquals(T0.plusHours(1).getMillis(), entries.get(1).timestamp);
    }

    @Test
    public void reasonAndSource() {
        assertNull(SampleHistory.reason("   "));
        assertNull(SampleHistory.reason(null));
        assertEquals(SampleHistory.MAX_REASON, SampleHistory.reason(String.join("", Collections.nCopies(1200, "x"))).length());
        assertEquals("cc", SampleHistory.v1Source("CC"));
        assertEquals("app", SampleHistory.v1Source("app"));
        assertEquals("api", SampleHistory.v1Source(null));
        assertEquals("a v1 client cannot claim a web source", "api", SampleHistory.v1Source("web:entry"));
        assertEquals("api", new SampleHistory.Change(1, "Value", 0, 1, "u", null, "unknown").source);
    }

    @Test
    public void targetOfAnOutput() {
        assertEquals(Long.valueOf(42), SampleHistory.firstTargetId("42:Value"));
        assertEquals(Long.valueOf(42), SampleHistory.firstTargetId(" 42 "));
        assertEquals(Long.valueOf(7), SampleHistory.firstTargetId("7:Value;8:Value"));
        assertNull(SampleHistory.firstTargetId(""));
        assertNull(SampleHistory.firstTargetId("abc"));
    }

    @Test
    public void entryJsonForRestV1() {
        SampleHistory.Entry entry = SampleHistory.deletes(Collections.singletonList(sample(T0, "5", null)), change()).get(0);
        Map<String, Object> json = entry.toJson();
        assertEquals(new ArrayList<>(Arrays.asList("id", "object", "attribute", "timestamp", "kind", "oldValue", "oldNote",
                "newValue", "newNote", "changedAt", "userId", "user", "reason", "source")), new ArrayList<>(json.keySet()));
        assertEquals("2026-11-01T00:00:00.000Z", json.get("timestamp"));
        assertEquals("test.user", json.get("user"));
    }
}
