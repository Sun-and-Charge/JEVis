/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.report.template;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;

import static org.junit.Assert.*;

/** Tender point 07: the generated standard template and the template check */
public class StandardReportTemplateTest {

    static List<StandardReportTemplate.Row> rows() {
        return Arrays.asList(
                new StandardReportTemplate.Row("r1", "Strom - Gesamt", "r1_vj"),
                new StandardReportTemplate.Row("r2", "Gas: Kessel/Halle [1]", null),
                new StandardReportTemplate.Row("r3", "Spitzenlast Musterwerk mit einem sehr langen Namen", null));
    }

    static XSSFWorkbook open(byte[] bytes) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(bytes));
    }

    static String text(XSSFSheet sheet, String ref) {
        CellAddress a = new CellAddress(ref);
        XSSFCell cell = sheet.getRow(a.getRow()).getCell(a.getColumn());
        return cell.getCellType() == CellType.FORMULA ? "=" + cell.getCellFormula() : cell.getStringCellValue();
    }

    static String comment(XSSFSheet sheet, String ref) {
        return sheet.getCellComment(new CellAddress(ref)).getString().getString();
    }

    @Test
    public void overviewSheet() throws Exception {
        try (XSSFWorkbook wb = open(StandardReportTemplate.build("Monatsbericht Musterwerk", rows(), Locale.GERMAN))) {
            assertEquals(4, wb.getNumberOfSheets());
            XSSFSheet sheet = wb.getSheetAt(0);
            assertEquals("Übersicht", sheet.getSheetName());
            assertEquals("${report.name}", text(sheet, "A1"));
            assertTrue(wb.getFontAt(sheet.getRow(0).getCell(0).getCellStyle().getFontIndex()).getBold());
            assertEquals("jx:area(lastCell=\"H10\")", comment(sheet, "A1"));
            assertEquals("${report.site}", text(sheet, "A2"));
            assertEquals("Zeitraum: ${report.period}", text(sheet, "A3"));
            assertEquals("Erstellt: ${report.createdAt}", text(sheet, "A4"));
            assertEquals("Datenreihe", text(sheet, "A7"));
            assertEquals("Abweichung %", text(sheet, "H7"));
            assertTrue(wb.getFontAt(sheet.getRow(6).getCell(0).getCellStyle().getFontIndex()).getBold());
            assertEquals("Strom - Gesamt", text(sheet, "A8"));
            assertEquals("${r1.unit}", text(sheet, "B8"));
            assertEquals("${r1.sum}", text(sheet, "C8"));
            assertEquals("${r1.avg}", text(sheet, "D8"));
            assertEquals("${r1.min}", text(sheet, "E8"));
            assertEquals("${r1.max}", text(sheet, "F8"));
            assertEquals("${r1_vj.sum}", text(sheet, "G8"));
            assertEquals("=IF(OR(G8=\"\",G8=0),\"\",C8/G8-1)", text(sheet, "H8"));
            assertEquals("[$-407]0.0%", sheet.getRow(7).getCell(7).getCellStyle().getDataFormatString());
            assertEquals("[$-407]#,##0.00", sheet.getRow(7).getCell(2).getCellStyle().getDataFormatString());
            assertEquals("${r2.sum}", text(sheet, "C9"));
            assertEquals("\u2013", text(sheet, "G9"));
            assertEquals("\u2013", text(sheet, "H9"));
            assertTrue(sheet.getColumnWidth(0) > sheet.getColumnWidth(1));
        }
    }

    @Test
    public void dataSheets() throws Exception {
        try (XSSFWorkbook wb = open(StandardReportTemplate.build("x", rows(), Locale.GERMAN))) {
            XSSFSheet first = wb.getSheetAt(1);
            assertEquals("1 Strom - Gesamt", first.getSheetName());
            assertEquals("Strom - Gesamt", text(first, "A1"));
            assertEquals("jx:area(lastCell=\"C3\")", comment(first, "A1"));
            assertEquals("Datum", text(first, "A2"));
            assertEquals("${data.timestamp}", text(first, "A3"));
            assertEquals("[$-407]dd.MM.yyyy HH:mm", first.getRow(2).getCell(0).getCellStyle().getDataFormatString());
            assertEquals("${data.value}", text(first, "B3"));
            assertEquals("${data.unit}", text(first, "C3"));
            assertEquals("jx:each(items=\"r1.value\" var=\"data\" lastCell=\"C3\")", comment(first, "A3"));
            assertEquals("2 Gas Kessel Halle 1", wb.getSheetAt(2).getSheetName());
            assertEquals(31, wb.getSheetAt(3).getSheetName().length());
            /* no data sheet for the companion */
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                assertFalse(wb.getSheetAt(i).getSheetName().contains("Vorjahr"));
            }
        }
    }

    @Test
    public void englishAndEmpty() throws Exception {
        try (XSSFWorkbook wb = open(StandardReportTemplate.build("x", Collections.emptyList(), Locale.ENGLISH))) {
            assertEquals(1, wb.getNumberOfSheets());
            assertEquals("Overview", wb.getSheetAt(0).getSheetName());
            assertEquals("Period: ${report.period}", text(wb.getSheetAt(0), "A3"));
            assertEquals("jx:area(lastCell=\"H7\")", comment(wb.getSheetAt(0), "A1"));
        }
    }

    @Test
    public void sheetNamesUnique() {
        Set<String> used = new HashSet<>();
        assertEquals("1 Strom", StandardReportTemplate.sheetName(1, "Strom", used));
        String a = StandardReportTemplate.sheetName(10, "Ein sehr langer Name für eine Datenreihe", used);
        String b = StandardReportTemplate.sheetName(10, "Ein sehr langer Name für eine Datenreihe", used);
        assertEquals(31, a.length());
        assertTrue(b.length() <= 31);
        assertNotEquals(a.toLowerCase(), b.toLowerCase());
        assertTrue(b.endsWith(" (2)"));
        assertEquals("2", StandardReportTemplate.sheetName(2, "'''", used));
    }

    @Test
    public void variablesOfTheStandardTemplate() throws Exception {
        byte[] xlsx = StandardReportTemplate.build("x", rows(), Locale.GERMAN);
        assertEquals(new TreeSet<>(Arrays.asList("r1", "r1_vj", "r2", "r3")), TemplateCheck.variables(xlsx));
        assertEquals(Arrays.asList("r1", "r1_vj", "r2", "r3"), TemplateCheck.variablesInOrder(xlsx));
        TemplateCheck.Result ok = TemplateCheck.check(xlsx, null, new HashSet<>(Arrays.asList("r1", "r1_vj", "r2", "r3")));
        assertNull(ok.error);
        assertTrue(ok.unknown.isEmpty());
        assertTrue(ok.unused.isEmpty());
        TemplateCheck.Result diff = TemplateCheck.check(xlsx, null, new HashSet<>(Arrays.asList("r1", "r1_vj", "r2", "r9")));
        assertEquals(Collections.singletonList("r3"), diff.unknown);
        assertEquals(Collections.singletonList("r9"), diff.unused);
    }

    @Test
    public void expressionNames() {
        Set<String> used = new TreeSet<>();
        TemplateCheck.expressions("Summe ${a.Value.value[0].value} und ${b.sum * 2 + size(c.value)} ${empty d ? 'x.y' : e.f}", used);
        assertEquals(new TreeSet<>(Arrays.asList("a", "b", "c", "d", "e")), used);
        Set<String> loops = new HashSet<>();
        used.clear();
        TemplateCheck.commands("jx:each(items=\"r7.value\" var=\"row\" lastCell=\"C3\")\njx:if(condition=\"r8.sum > 0\" lastCell=\"A1\")", used, loops);
        assertEquals(new TreeSet<>(Arrays.asList("r7", "r8")), used);
        assertEquals(Collections.singleton("row"), loops);
    }

    @Test
    public void docxOnlyOpened() throws Exception {
        byte[] xlsx = StandardReportTemplate.build("x", rows(), Locale.GERMAN);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XWPFDocument doc = new XWPFDocument()) {
            doc.createParagraph().createRun().setText("{{Übersicht!C8}}");
            doc.write(out);
        }
        assertNull(TemplateCheck.check(xlsx, out.toByteArray(), new HashSet<>(Arrays.asList("r1", "r1_vj", "r2", "r3"))).error);
        assertNotNull(TemplateCheck.check(xlsx, "kein Word".getBytes(), Collections.emptySet()).error);
        assertNotNull(TemplateCheck.check("kein Excel".getBytes(), null, Collections.emptySet()).error);
        try {
            TemplateCheck.variables("kein Excel".getBytes());
            fail();
        } catch (IllegalArgumentException expected) {
            /* ok */
        }
    }
    @Test
    public void loopIndexIsNoVariable() {
        java.util.Set<String> used = new java.util.LinkedHashSet<>();
        java.util.Set<String> loops = new java.util.HashSet<>();
        TemplateCheck.commands("jx:each(items=\"a.value\" var=\"m\" varIndex=\"i\" lastCell=\"J5\")", used, loops);
        TemplateCheck.expressions("${b.value[i].value}", used);
        used.removeAll(loops);
        org.junit.Assert.assertEquals(java.util.Arrays.asList("a", "b"), new java.util.ArrayList<>(used));
    }
}
