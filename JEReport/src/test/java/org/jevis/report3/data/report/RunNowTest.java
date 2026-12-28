/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.data.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/** Tender point 07: the period of "Jetzt ausführen" and the de-duplication of the run status */
public class RunNowTest {

    private static final DateTimeZone Z = DateTimeZone.forID("Europe/Berlin");
    private static final DateTime NOW = new DateTime(2026, 12, 28, 10, 15, Z);

    private static DateTime at(int y, int m, int d, int h) {
        return new DateTime(y, m, d, h, 0, Z);
    }

    @Test
    public void monthlyDueOrWaiting() {
        /* Start Record points at November: the scheduled run is due (or waiting for data) -> November */
        assertEquals(at(2026, 11, 1, 0), ReportExecutor.lastCompletePeriodStart("MONTHLY", at(2026, 11, 1, 0), NOW));
    }

    @Test
    public void monthlyCurrentPeriod() {
        /* Start Record already at December (November was sent): the last complete period is November again */
        assertEquals(at(2026, 11, 1, 0), ReportExecutor.lastCompletePeriodStart("MONTHLY", at(2026, 12, 1, 0), NOW));
        /* a Start Record in the future (new report) */
        assertEquals(at(2026, 11, 1, 0), ReportExecutor.lastCompletePeriodStart("monthly", at(2027, 2, 1, 0), NOW));
    }

    @Test
    public void monthlyLagging() {
        /* Start Record months behind: the latest complete month, not the one Start Record points at */
        assertEquals(at(2026, 11, 1, 0), ReportExecutor.lastCompletePeriodStart("MONTHLY", at(2026, 3, 1, 0), NOW));
    }

    @Test
    public void dailyWithWorkingDayStart() {
        /* a working day from 06:00: aligned like Start Record */
        assertEquals(at(2026, 12, 27, 6), ReportExecutor.lastCompletePeriodStart("DAILY", at(2026, 12, 1, 6), NOW));
        assertEquals(at(2026, 12, 26, 6), ReportExecutor.lastCompletePeriodStart("DAILY", at(2026, 12, 1, 6), at(2026, 12, 28, 5)));
    }

    @Test
    public void weeklyQuarterlyYearly() {
        /* weeks from Monday (2026-12-21 is a Monday) */
        assertEquals(at(2026, 12, 14, 0), ReportExecutor.lastCompletePeriodStart("WEEKLY", at(2026, 12, 14, 0), at(2026, 12, 23, 0)));
        assertEquals(at(2026, 12, 21, 0), ReportExecutor.lastCompletePeriodStart("WEEKLY", at(2026, 1, 5, 0), at(2026, 12, 28, 0)));
        assertEquals(at(2026, 7, 1, 0), ReportExecutor.lastCompletePeriodStart("QUARTERLY", at(2026, 1, 1, 0), NOW));
        assertEquals(at(2025, 1, 1, 0), ReportExecutor.lastCompletePeriodStart("YEARLY", at(2026, 1, 1, 0), NOW));
        assertEquals(at(2026, 1, 1, 0), ReportExecutor.lastCompletePeriodStart("YEARLY", at(2026, 1, 1, 0), at(2027, 1, 1, 0)));
    }

    @Test
    public void monthEndDoesNotDrift() {
        DateTime start = new DateTime(2026, 1, 31, 0, 0, Z);
        assertEquals(new DateTime(2026, 10, 31, 0, 0, Z), ReportExecutor.lastCompletePeriodStart("MONTHLY", start, NOW));
    }

    @Test
    public void daylightSavingKeepsLocalTime() {
        /* March 29th 2026 has 23 hours in Berlin */
        assertEquals(at(2026, 3, 29, 0), ReportExecutor.lastCompletePeriodStart("DAILY", at(2026, 3, 1, 0), at(2026, 3, 30, 0)));
    }

    @Test
    public void otherSchedulesRefused() {
        assertNull(ReportExecutor.lastCompletePeriodStart("CUSTOM", at(2026, 11, 1, 0), NOW));
        assertNull(ReportExecutor.lastCompletePeriodStart("NONE", at(2026, 11, 1, 0), NOW));
        assertNull(ReportExecutor.lastCompletePeriodStart(null, at(2026, 11, 1, 0), NOW));
        assertNull(ReportExecutor.lastCompletePeriodStart("MONTHLY", null, NOW));
    }

    @Test
    public void runStatusJson() throws Exception {
        String json = RunStatus.json(RunStatus.WAITING, "No new data: Strom - Gesamt", at(2026, 11, 1, 0), at(2026, 12, 1, 0), NOW, RunStatus.SCHEDULED);
        JsonNode node = new ObjectMapper().readTree(json);
        assertEquals("WAITING", node.get("status").asText());
        assertEquals("No new data: Strom - Gesamt", node.get("message").asText());
        assertEquals(at(2026, 11, 1, 0).getMillis(), new DateTime(node.get("periodStart").asText()).getMillis());
        assertEquals(at(2026, 12, 1, 0).getMillis(), new DateTime(node.get("periodEnd").asText()).getMillis());
        assertEquals(NOW.getMillis(), new DateTime(node.get("at").asText()).getMillis());
        assertEquals("SCHEDULED", node.get("kind").asText());
        assertTrue(new ObjectMapper().readTree(RunStatus.json(RunStatus.OK, null, null, null, NOW, RunStatus.NOW)).get("message").isNull());
        char[] longText = new char[800];
        Arrays.fill(longText, 'x');
        assertEquals(RunStatus.MAX_MESSAGE, new ObjectMapper().readTree(RunStatus.json(RunStatus.FAILED, new String(longText), null, null, NOW, RunStatus.NOW)).get("message").asText().length());
    }

    @Test
    public void runStatusDeduplicated() {
        DateTime start = at(2026, 11, 1, 0), end = at(2026, 12, 1, 0);
        String waiting = RunStatus.json(RunStatus.WAITING, "No new data: Gas", start, end, NOW.minusMinutes(15), RunStatus.SCHEDULED);
        /* the 15-min cycles while waiting add nothing, even with another message */
        assertFalse(RunStatus.isNew(waiting, RunStatus.WAITING, start, end, RunStatus.SCHEDULED));
        assertFalse(RunStatus.isNew(waiting, RunStatus.WAITING, start.withZone(DateTimeZone.UTC), end, RunStatus.SCHEDULED));
        /* a change of status or period adds a sample */
        assertTrue(RunStatus.isNew(waiting, RunStatus.OK, start, end, RunStatus.SCHEDULED));
        assertTrue(RunStatus.isNew(waiting, RunStatus.WAITING, end, end.plusMonths(1), RunStatus.SCHEDULED));
        /* the first status and every run now are written */
        assertTrue(RunStatus.isNew(null, RunStatus.WAITING, start, end, RunStatus.SCHEDULED));
        assertTrue(RunStatus.isNew("kaputt", RunStatus.WAITING, start, end, RunStatus.SCHEDULED));
        assertTrue(RunStatus.isNew(waiting, RunStatus.WAITING, start, end, RunStatus.NOW));
        String noPeriod = RunStatus.json(RunStatus.FAILED, "x", null, null, NOW, RunStatus.SCHEDULED);
        assertFalse(RunStatus.isNew(noPeriod, RunStatus.FAILED, null, null, RunStatus.SCHEDULED));
    }

    @Test
    public void noDataMessage() {
        assertNull(ReportExecutor.noDataMessage(Collections.emptyList()));
        assertEquals("No new data: Strom - Gesamt, Gas", ReportExecutor.noDataMessage(Arrays.asList("Strom - Gesamt", "Gas")));
        assertEquals("boom", ReportExecutor.shortText(new IllegalStateException("boom")));
        assertEquals("NullPointerException", ReportExecutor.shortText(new NullPointerException()));
    }
}
