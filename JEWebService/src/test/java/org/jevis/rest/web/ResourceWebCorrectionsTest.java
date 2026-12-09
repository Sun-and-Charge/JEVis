/**
 * Copyright (C) JEVis contributors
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

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jevis.commons.ws.sql.SampleHistory;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.util.*;

import static org.junit.Assert.*;

/** R11: the corrections overview, its export and the markers of analyses; neutral test data. */
public class ResourceWebCorrectionsTest {

    static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");
    static final DateTime TS = new DateTime(2026, 11, 1, 0, 0, BERLIN);

    static ResourceWebCorrections.RowInfo row() {
        Map<String, Object> site = new LinkedHashMap<>();
        site.put("id", 10L);
        site.put("name", "Musterwerk");
        return new ResourceWebCorrections.RowInfo(20, "Zähler A", "Musterwerk / Messwerte", "kWh", site, 2, BERLIN);
    }

    static SampleHistory.Entry entry(String kind, String oldValue, String newValue, String reason, String user, String source) {
        SampleHistory.Entry e = new SampleHistory.Entry();
        e.id = 1;
        e.object = 20;
        e.attribute = "Value";
        e.timestamp = TS.getMillis();
        e.kind = kind;
        e.oldValue = oldValue;
        e.oldNote = "import";
        e.newValue = newValue;
        e.newNote = newValue != null ? "Manuelle Dateneingabe; a \"quoted\" note" : null;
        e.changedAt = TS.plusDays(3).plusHours(9).getMillis();
        e.userId = 100;
        e.userName = user;
        e.reason = reason;
        e.source = source;
        return e;
    }

    @Test
    public void valuesWithTheDecimalsOfTheRow() {
        assertEquals("1.234,50", ResourceWebCorrections.formatValue("1234.5", 2, "de"));
        assertEquals("1,234.50", ResourceWebCorrections.formatValue("1234.5", 2, "en"));
        assertEquals("1.235", ResourceWebCorrections.formatValue("1234.5", 0, "de"));
        assertEquals("on", ResourceWebCorrections.formatValue("on", 2, "de"));
        assertNull(ResourceWebCorrections.formatValue(null, 2, "de"));
        assertEquals("1234,50", ResourceWebCorrections.plainValue("1234.5", 2, "de"));
        assertEquals("1234.50", ResourceWebCorrections.plainValue("1234.5", 2, "en"));
    }

    /** a correction that only changes digits beyond the row's decimals shows them */
    @Test
    public void moreDigitsWhenTheChangeWouldNotShow() {
        assertEquals(13, ResourceWebCorrections.shownDecimals("3024.2999999999997", "3024.3", 1));
        assertEquals("3.024,2999999999997", ResourceWebCorrections.formatValue("3024.2999999999997", 1, 13, "de"));
        assertEquals("3.024,3", ResourceWebCorrections.formatValue("3024.3", 1, 13, "de"));
        assertEquals(1, ResourceWebCorrections.shownDecimals("18.6", "16.8", 1));
        assertEquals(2, ResourceWebCorrections.shownDecimals("1.5", "1.5", 2));
        assertEquals(0, ResourceWebCorrections.shownDecimals("on", "off", 0));
        assertEquals(3, ResourceWebCorrections.shownDecimals("10.004", "10.0", 0));
        assertEquals(1, ResourceWebCorrections.shownDecimals("5", null, 1));
    }

    @Test
    public void itemJson() {
        Map<String, Object> json = new ResourceWebCorrections.Item(
                entry("UPDATE", "1200", "120", "Typo", "test.user", "web:entry"), row(), "de").json();
        assertEquals(20L, json.get("rowId"));
        assertEquals("Zähler A", json.get("name"));
        assertEquals("Musterwerk / Messwerte", json.get("path"));
        assertEquals("kWh", json.get("unit"));
        assertEquals("2026-11-01T00:00:00.000+01:00", json.get("timestamp"));
        assertEquals("1.200,00", json.get("oldValue"));
        assertEquals("120,00", json.get("newValue"));
        assertEquals("1200", json.get("oldRaw"));
        assertEquals("120", json.get("newRaw"));
        assertEquals("2026-11-04T09:00:00.000+01:00", json.get("changedAt"));
        assertEquals("test.user", json.get("user"));
        assertEquals("Typo", json.get("reason"));
        assertEquals("web:entry", json.get("source"));
    }

    @Test
    public void csvExport() {
        List<ResourceWebCorrections.Item> items = Arrays.asList(
                new ResourceWebCorrections.Item(entry("UPDATE", "1200", "120.5", "Typo; checked", "test.user", "web:entry"), row(), "de"),
                new ResourceWebCorrections.Item(entry("DELETE", "7", null, "Double reading", "test.user", "cc"), row(), "de"));
        String csv = ResourceWebCorrections.csv(items, "de");
        String[] lines = csv.split("\r\n");
        assertTrue("BOM for Excel", lines[0].startsWith("﻿Standort;Datenreihe;Pfad;Einheit;Zeitpunkt des Werts;Art;"
                + "Alter Wert;Neuer Wert;Alte Notiz;Neue Notiz;Geändert am;Benutzer;Grund;Quelle"));
        assertEquals("Musterwerk;Zähler A;Musterwerk / Messwerte;kWh;01.11.2026 00:00:00;Geändert;1200,00;120,50;import;"
                + "\"Manuelle Dateneingabe; a \"\"quoted\"\" note\";04.11.2026 09:00:00;test.user;\"Typo; checked\";Web: Werteingabe", lines[1]);
        assertEquals("Musterwerk;Zähler A;Musterwerk / Messwerte;kWh;01.11.2026 00:00:00;Gelöscht;7,00;;import;;"
                + "04.11.2026 09:00:00;test.user;Double reading;Control Center", lines[2]);
        assertTrue(ResourceWebCorrections.csv(items, "en").contains("Site;Data row;Path;Unit;Time of the value;Kind"));
        assertTrue(ResourceWebCorrections.csv(items, "en").contains(";2026-11-01 00:00:00;Changed;1200.00;120.50;"));
    }

    @Test
    public void xlsxExport() throws Exception {
        List<ResourceWebCorrections.Item> items = Collections.singletonList(
                new ResourceWebCorrections.Item(entry("UPDATE", "1200", "120.5", "Typo", "test.user", "web:import"), row(), "de"));
        byte[] bytes = ResourceWebCorrections.xlsx(items, "de");
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheet("Korrekturen");
            assertEquals("Standort", sheet.getRow(0).getCell(0).getStringCellValue());
            assertEquals("Zähler A", sheet.getRow(1).getCell(1).getStringCellValue());
            assertEquals(1200.0, sheet.getRow(1).getCell(6).getNumericCellValue(), 0);
            assertEquals(120.5, sheet.getRow(1).getCell(7).getNumericCellValue(), 0);
            assertEquals("Web: Import", sheet.getRow(1).getCell(13).getStringCellValue());
        }
    }

    @Test
    public void filters() throws Exception {
        ResourceWebCorrections.RowInfo row = row();
        List<ResourceWebCorrections.Item> items = Arrays.asList(
                new ResourceWebCorrections.Item(entry("UPDATE", "1", "2", "Typo", "first.user", "web:entry"), row, "de"),
                new ResourceWebCorrections.Item(entry("DELETE", "3", null, "Double", "second.user", "cc"), row, "de"));
        DateTime now = new DateTime(2026, 12, 9, 12, 0, BERLIN);
        assertEquals(2, ResourceWebCorrections.Query.of(null, null, null, null, null, null, null, now).matching(items).size());
        assertEquals(1, ResourceWebCorrections.Query.of(null, null, null, "second.user", null, null, null, now).matching(items).size());
        assertEquals(1, ResourceWebCorrections.Query.of(null, null, null, "100", "delete", null, null, now).matching(items).size());
        assertEquals(1, ResourceWebCorrections.Query.of(null, null, null, null, null, "web:entry", null, now).matching(items).size());
        assertEquals(1, ResourceWebCorrections.Query.of(null, null, null, null, null, null, "TYPO", now).matching(items).size());
        assertEquals("search in the row name", 2, ResourceWebCorrections.Query.of(null, null, null, null, null, null, "zähler", now).matching(items).size());
        ResourceWebCorrections.Query query = ResourceWebCorrections.Query.of(null, null, null, null, null, null, null, now);
        assertEquals("default: the last 90 days", now.minusDays(90).getMillis(), query.changedFrom);
        query = ResourceWebCorrections.Query.of(null, "2026-11-01", "2026-11-30", null, null, null, null, now);
        assertEquals("a date as until means the whole day", new DateTime(2026, 12, 1, 0, 0).getMillis() - 1, query.changedUntil);
        try {
            ResourceWebCorrections.Query.of(null, null, null, null, "CHANGE", null, null, now);
            fail();
        } catch (WebEdit.Stop stop) {
            assertEquals(400, stop.reply.status);
        }
    }

    @Test
    public void cleanDataPeriodsOfCorrectedRawValues() {
        List<Long> shown = Arrays.asList(1000L, 2000L, 3000L);
        assertEquals(Arrays.asList(1000L, 3000L), ResourceWebCorrections.toPeriods(Arrays.asList(1500L, 1000L, 3500L, 500L), shown));
        assertTrue(ResourceWebCorrections.toPeriods(Collections.singletonList(500L), shown).isEmpty());
    }
}
