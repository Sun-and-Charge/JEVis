/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.dialog;

import org.jevis.commons.report.template.StandardReportTemplate;
import org.jevis.commons.report.template.TemplateCheck;
import org.jevis.jeconfig.dialog.ReportTemplateRows.Link;
import org.jevis.jeconfig.plugin.reports.ReportRunStatus;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class ReportTemplateRowsTest {

    @Test
    public void standardDecision() {
        assertTrue(ReportTemplateRows.isStandard(false, null));
        assertTrue(ReportTemplateRows.isStandard(true, StandardReportTemplate.NOTE));
        assertFalse(ReportTemplateRows.isStandard(true, StandardReportTemplate.NOTE_UPLOADED));
        assertFalse(ReportTemplateRows.isStandard(true, null));
        assertFalse(ReportTemplateRows.isStandard(true, ""));
    }

    @Test
    public void nextVariableSkipsUsedAndCompanions() {
        Set<String> used = new HashSet<>(Arrays.asList("r1", "r2_vj", "Zaehler_Value_NONE_CURRENT"));
        assertEquals("r3", ReportTemplateRows.nextVariable(used));
        assertEquals("r4", ReportTemplateRows.nextVariable(used));
        assertTrue(used.contains("r3"));
        assertEquals("r1", ReportTemplateRows.nextVariable(new HashSet<>()));
    }

    @Test
    public void rowsPairPreviousYear() {
        List<StandardReportTemplate.Row> rows = ReportTemplateRows.rows(Arrays.asList(
                new Link("r1", "Strom"),
                new Link("r2_vj", "Gas (Vorjahr)"),
                new Link("r1_vj", "Strom (Vorjahr)"),
                new Link("r2", "Gas"),
                new Link("r3_vj", "Waise"),
                new Link(null, "ohne Variable"),
                new Link("r1", "doppelt")));
        assertEquals(3, rows.size());
        assertEquals("r1", rows.get(0).variable);
        assertEquals("Strom", rows.get(0).title);
        assertEquals("r1_vj", rows.get(0).previousVariable);
        assertEquals("r2", rows.get(1).variable);
        assertEquals("r2_vj", rows.get(1).previousVariable);
        /* no base row: a row of its own */
        assertEquals("r3_vj", rows.get(2).variable);
        assertNull(rows.get(2).previousVariable);
    }

    @Test
    public void generatedTemplateUsesAllVariables() throws Exception {
        List<StandardReportTemplate.Row> rows = ReportTemplateRows.rows(Arrays.asList(
                new Link("r1", "Strom"), new Link("r1_vj", "Strom (Vorjahr)"), new Link("r2", "Gas")));
        byte[] xlsx = StandardReportTemplate.build("Bericht", rows, Locale.GERMAN);
        assertEquals(new HashSet<>(Arrays.asList("r1", "r1_vj", "r2")), TemplateCheck.variables(xlsx));
        List<String> order = TemplateCheck.variablesInOrder(xlsx);
        List<String> links = Arrays.asList("r2", "x", "r1_vj", "r1");
        assertEquals(Arrays.asList("r1", "r1_vj", "r2", "x"), ReportTemplateRows.inTemplateOrder(links, links, order));
    }

    @Test
    public void fileName() {
        assertEquals("Monat_Strom.xlsx", ReportTemplateRows.fileName("Monat/Strom"));
        assertEquals("Bericht.xlsx", ReportTemplateRows.fileName("  "));
    }

    @Test
    public void runStatusText() {
        ReportRunStatus status = ReportRunStatus.parse("{\"status\":\"OK\",\"message\":null,"
                + "\"periodStart\":\"2026-11-01T00:00:00.000+01:00\",\"periodEnd\":\"2026-11-30T23:59:59.999+01:00\","
                + "\"at\":\"2026-12-01T06:15:00.000+01:00\",\"kind\":\"SCHEDULED\"}");
        assertNotNull(status);
        assertEquals("plugin.reports.runstatus.ok", status.statusKey());
        assertEquals("Letzter Lauf: OK \u00b7 01.11.2026\u201330.11.2026 \u00b7 01.12.2026 06:15",
                status.text(key -> "Letzter Lauf: OK", DateTimeZone.forOffsetHours(1)));
        assertNull(status.tooltip());

        ReportRunStatus waiting = ReportRunStatus.parse("{\"status\":\"WAITING\",\"message\":\"Keine Daten: r2\"}");
        assertEquals("plugin.reports.runstatus.waiting", waiting.statusKey());
        assertEquals("Keine Daten: r2", waiting.tooltip());
        assertEquals("wartet auf Daten", waiting.text(key -> "wartet auf Daten", DateTimeZone.UTC));

        assertNull(ReportRunStatus.parse(null));
        assertNull(ReportRunStatus.parse("kein json"));
        assertNull(ReportRunStatus.parse("{\"message\":\"x\"}"));
        assertNull(ReportRunStatus.parse("{\"status\":\"NEU\"}").statusKey());
    }
}
