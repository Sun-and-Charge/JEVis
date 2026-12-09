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
package org.jevis.jeconfig.application.correction;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.jeapi.ws.CorrectionContext;
import org.jevis.jeapi.ws.JEVisAttributeWS;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeapi.ws.SampleHistoryEntry;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.After;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Pure logic of the traceable corrections (R11): which rows need a reason, URL building, history mapping.
 */
public class CorrectionsTest {

    @After
    public void resetDefaultSource() {
        CorrectionContext.setDefaultSource(null);
    }

    @Test
    public void rawRowsNeedAReasonForValueOnly() {
        assertTrue(Corrections.needsReason("Value", Collections.singletonList("Data")));
        assertTrue(Corrections.needsReason("Value", Collections.singletonList("String Data")));
        assertTrue(Corrections.needsReason("Value", Collections.singletonList("Base Data")));
        /* an heir of a raw class */
        assertTrue(Corrections.needsReason("Value", Arrays.asList("Special Meter Data", "Data")));
        assertFalse(Corrections.needsReason("Period", Collections.singletonList("Data")));
        assertFalse(Corrections.needsReason("Value", Collections.emptyList()));
        assertFalse(Corrections.needsReason("Value", (List<String>) null));
    }

    @Test
    public void derivedRowsNeedNoReasonEvenWhenTheyInheritData() {
        assertFalse(Corrections.needsReason("Value", Arrays.asList("Clean Data", "Data")));
        assertFalse(Corrections.needsReason("Value", Arrays.asList("Math Data", "Data")));
        assertFalse(Corrections.needsReason("Value", Arrays.asList("Forecast Data", "Data")));
        assertFalse(Corrections.needsReason("Value", Collections.singletonList("Data Notes")));
    }

    @Test
    public void reasonAndSourceAreEncodedQueryParameters() {
        assertEquals("v1/objects/1/attributes/Value/samples/?reason=Ablesefehler%20%C3%A4%26%3D&source=cc",
                CorrectionContext.appendTo("v1/objects/1/attributes/Value/samples/", " Ablesefehler ä&= ", "cc"));
        assertEquals("x?from=1&reason=a&source=cc", CorrectionContext.appendTo("x?from=1", "a", "cc"));
        assertEquals("x?source=cc", CorrectionContext.appendTo("x", "  ", "cc"));
        assertEquals("x", CorrectionContext.appendTo("x", null, null));
    }

    @Test
    public void reasonIsCutToTheServerLimit() {
        char[] chars = new char[1200];
        Arrays.fill(chars, 'a');
        String reason = CorrectionContext.normalizeReason(new String(chars));
        assertEquals(CorrectionContext.MAX_REASON_LENGTH, reason.length());
        assertNull(CorrectionContext.normalizeReason(" \n "));
    }

    @Test
    public void reasonTravelsWithTheThreadAndIsRestored() throws Exception {
        CorrectionContext.setDefaultSource("cc");
        assertEquals("x?source=cc", CorrectionContext.appendTo("x"));
        String inner = CorrectionContext.call("outer", null, () ->
                CorrectionContext.call("inner", "api", () -> CorrectionContext.appendTo("x")));
        assertEquals("x?reason=inner&source=api", inner);
        assertNull(CorrectionContext.currentReason());
        Corrections.run("Zähler getauscht", () -> assertEquals("x?reason=Z%C3%A4hler%20getauscht&source=cc", CorrectionContext.appendTo("x")));
        assertNull(CorrectionContext.currentReason());
    }

    @Test
    public void deleteAndHistoryUrls() {
        DateTime from = new DateTime(2026, 1, 1, 0, 0, DateTimeZone.UTC);
        DateTime until = new DateTime(2026, 2, 1, 12, 30, DateTimeZone.UTC);
        assertEquals("s?from=20260101T000000&until=20260201T123000", JEVisAttributeWS.deleteResource("s", from, until));
        assertEquals("s?until=20260201T123000", JEVisAttributeWS.deleteResource("s", null, until));
        assertEquals("s", JEVisAttributeWS.deleteResource("s", null, null));
        String history = JEVisDataSourceWS.sampleHistoryResource(42, "Value", from, until);
        assertTrue(history, history.endsWith("objects/42/attributes/Value/history?from=20260101T000000&until=20260201T123000"));
        assertTrue(JEVisDataSourceWS.sampleHistoryResource(42, "Value", null, null).endsWith("objects/42/attributes/Value/history"));
    }

    @Test
    public void historyJsonIsMappedAndGroupedNewestFirst() throws Exception {
        String json = "[{\"id\":1,\"timestamp\":\"2026-03-01T00:00:00.000Z\",\"kind\":\"UPDATE\",\"oldValue\":\"10\",\"oldNote\":\"\","
                + "\"newValue\":\"12\",\"newNote\":\"\",\"changedAt\":\"2026-03-02T08:00:00.000Z\",\"user\":\"Demo\",\"reason\":\"Tippfehler\",\"source\":\"cc\",\"extra\":1},"
                + "{\"id\":2,\"timestamp\":\"2026-03-01T00:00:00.000Z\",\"kind\":\"DELETE\",\"oldValue\":\"12\",\"newValue\":null,"
                + "\"changedAt\":\"2026-03-03T08:00:00.000Z\",\"user\":\"Demo\",\"reason\":\"doppelt\",\"source\":\"web:delete\"},"
                + "{\"id\":3,\"timestamp\":\"2026-03-05T00:00:00.000Z\",\"kind\":\"UPDATE\",\"oldValue\":\"1\",\"newValue\":\"2\",\"changedAt\":1772611200000}]";
        ObjectMapper mapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
        List<SampleHistoryEntry> entries = Arrays.asList(mapper.readValue(json, SampleHistoryEntry[].class));
        assertEquals(3, entries.size());

        Map<Long, List<SampleHistoryEntry>> byTs = Corrections.byTimestamp(entries);
        assertEquals(2, byTs.size());
        List<SampleHistoryEntry> first = byTs.get(new DateTime(2026, 3, 1, 0, 0, DateTimeZone.UTC).getMillis());
        assertEquals(2, first.size());
        assertEquals(Long.valueOf(2), first.get(0).getId());
        assertTrue(first.get(0).isDelete());
        assertEquals("12 → gelöscht", Corrections.change(first.get(0), "gelöscht"));
        assertEquals("10 → 12", Corrections.change(first.get(1), "gelöscht"));
        assertNotNull(byTs.get(new DateTime(2026, 3, 5, 0, 0, DateTimeZone.UTC).getMillis()).get(0).getChangedAtAsDateTime());
    }

    @Test
    public void unreadableTimesAreNull() {
        assertNull(SampleHistoryEntry.parseTime(null));
        assertNull(SampleHistoryEntry.parseTime("kein Datum"));
        assertEquals(1772611200000L, SampleHistoryEntry.parseTime("1772611200000").getMillis());
    }
}
