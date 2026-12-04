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
package org.jevis.report3.docx;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Name;
import org.apache.poi.xddf.usermodel.chart.*;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.*;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * R04: Word template filled from the computed workbook; neutral demo values.
 */
class DocxFillerTest {

    private static byte[] workbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            CellStyle oneDecimal = wb.createCellStyle();
            oneDecimal.setDataFormat(wb.createDataFormat().getFormat("#,##0.0"));
            CellStyle date = wb.createCellStyle();
            date.setDataFormat(wb.createDataFormat().getFormat("dd.mm.yyyy"));
            XSSFSheet summary = wb.createSheet("Übersicht");
            XSSFRow r0 = summary.createRow(0);
            r0.createCell(0).setCellValue("Berichtszeitraum");
            r0.createCell(1).setCellValue("Oktober 2026");
            XSSFRow r3 = summary.createRow(3);
            r3.createCell(1).setCellValue(12345.67);
            r3.getCell(1).setCellStyle(oneDecimal);
            r3.createCell(2).setCellFormula("B4*2");
            r3.getCell(2).setCellStyle(oneDecimal);
            r3.createCell(3).setCellValue(46296); // 2026-10-01
            r3.getCell(3).setCellStyle(date);
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            Name name = wb.createName();
            name.setNameName("Gesamt");
            name.setRefersToFormula("'Übersicht'!$B$4");

            XSSFSheet months = wb.createSheet("Monatswerte");
            String[] header = {"Monat", "Strom", "Gas"};
            XSSFRow h = months.createRow(0);
            for (int c = 0; c < header.length; c++) h.createCell(c).setCellValue(header[c]);
            String[] labels = {"Jan", "Feb", "Mrz"};
            for (int r = 0; r < labels.length; r++) {
                XSSFRow row = months.createRow(r + 1);
                row.createCell(0).setCellValue(labels[r]);
                row.createCell(1).setCellValue(1000.0 + r);
                row.getCell(1).setCellStyle(oneDecimal);
                row.createCell(2).setCellValue(2000.5 + r);
                row.getCell(2).setCellStyle(oneDecimal);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static XWPFDocument reopen(byte[] bytes) throws Exception {
        return new XWPFDocument(new ByteArrayInputStream(bytes));
    }

    private static byte[] write(XWPFDocument doc) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.write(out);
        doc.close();
        return out.toByteArray();
    }

    @Test
    void valuesAlsoWhenWordSplitsThePlaceholder() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFParagraph p = doc.createParagraph();
        p.createRun().setText("Verbrauch {{Über");
        XWPFRun bold = p.createRun();
        bold.setBold(true);
        bold.setText("sicht!B4}} kWh, doppelt {{'Übersicht'!C4}}, ab {{Übersicht!D4}}; ");
        p.createRun().setText("Summe {{Gesamt}} – {{Übersicht!A1}}: {{Übersicht!B1}} – {{Fehlt!A1}} {{NichtDa}}");
        XWPFDocument out = reopen(DocxFiller.fill(write(doc), workbook()));
        assertEquals("Verbrauch 12.345,7 kWh, doppelt 24.691,3, ab 01.10.2026; Summe 12.345,7 – Berichtszeitraum: Oktober 2026 – #REF! #REF!",
                out.getParagraphs().get(0).getText());
        // the replacement takes the formatting of the run where the placeholder starts
        assertFalse(out.getParagraphs().get(0).getRuns().get(0).isBold());
    }

    @Test
    void englishTemplateFormatsNumbersInEnglish() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createStyles();
        XWPFParagraph p = doc.createParagraph();
        p.createRun().setText("{{Gesamt}}");
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(workbook()))) {
            DocxFiller.fill(doc, new WorkbookValues(wb, Locale.UK));
        }
        assertEquals("12,345.7", doc.getParagraphs().get(0).getText());
    }

    @Test
    void tableFromARange() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Vorher");
        XWPFRun directive = doc.createParagraph().createRun();
        directive.setFontFamily("Arial");
        directive.setFontSize(9);
        directive.setText("{{#tabelle Monatswerte!A1:C4}}");
        doc.createParagraph().createRun().setText("Nachher");
        XWPFDocument out = reopen(DocxFiller.fill(write(doc), workbook()));
        assertEquals(1, out.getTables().size());
        XWPFTable table = out.getTables().get(0);
        assertEquals(4, table.getNumberOfRows());
        assertEquals("Monat", table.getRow(0).getCell(0).getText());
        assertTrue(table.getRow(0).getCell(1).getParagraphs().get(0).getRuns().get(0).isBold());
        assertEquals("2.002,5", table.getRow(3).getCell(2).getText());
        XWPFRun cellRun = table.getRow(2).getCell(0).getParagraphs().get(0).getRuns().get(0);
        assertEquals("Arial", cellRun.getFontFamily());
        assertEquals(9.0, cellRun.getFontSizeAsDouble(), 1e-9);
        assertEquals(ParagraphAlignment.RIGHT, table.getRow(1).getCell(1).getParagraphs().get(0).getAlignment());
        // order kept, directive paragraph gone
        List<IBodyElement> body = out.getBodyElements();
        assertEquals("Vorher", ((XWPFParagraph) body.get(0)).getText());
        assertTrue(body.get(1) instanceof XWPFTable);
        assertEquals("Nachher", ((XWPFParagraph) body.get(2)).getText());
    }

    @Test
    void rowTemplateRepeatedForTheRange() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(3, 3);
        table.getRow(0).getCell(0).setText("Monat");
        table.getRow(1).getCell(0).setText("{{#zeilen Monatswerte!A2:C4}}");
        XWPFRun italic = table.getRow(1).getCell(1).getParagraphs().get(0).createRun();
        italic.setItalic(true);
        italic.setText("x");
        table.getRow(2).getCell(0).setText("Summe {{Gesamt}}");
        XWPFDocument out = reopen(DocxFiller.fill(write(doc), workbook()));
        XWPFTable t = out.getTables().get(0);
        assertEquals(5, t.getNumberOfRows());
        assertEquals("Monat", t.getRow(0).getCell(0).getText());
        assertEquals("Jan", t.getRow(1).getCell(0).getText());
        assertEquals("1.000,0", t.getRow(1).getCell(1).getText());
        assertTrue(t.getRow(1).getCell(1).getParagraphs().get(0).getRuns().get(0).isItalic());
        assertEquals("Mrz", t.getRow(3).getCell(0).getText());
        assertEquals("2.002,5", t.getRow(3).getCell(2).getText());
        assertEquals("Summe 12.345,7", t.getRow(4).getCell(0).getText());
    }

    @Test
    void chartGetsCategoriesSeriesNamesAndValues() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFRun run = doc.createParagraph().createRun();
        XWPFChart chart = doc.createChart(run, 5000000, 3000000);
        XDDFCategoryAxis x = chart.createCategoryAxis(AxisPosition.BOTTOM);
        XDDFValueAxis y = chart.createValueAxis(AxisPosition.LEFT);
        XDDFChartData data = chart.createData(ChartTypes.BAR, x, y);
        data.addSeries(XDDFDataSourcesFactory.fromArray(new String[]{"a"}),
                XDDFDataSourcesFactory.fromArray(new Double[]{1.0}));
        chart.plot(data);
        // alternative text of the drawing
        XmlObject[] docPr = run.getCTR().selectPath(
                "declare namespace wp='http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing' .//wp:docPr");
        assertEquals(1, docPr.length);
        try (XmlCursor cursor = docPr[0].newCursor()) {
            cursor.setAttributeText(new javax.xml.namespace.QName("descr"), "{{#diagramm Monatswerte!A1:C4}}");
        }
        XWPFDocument out = reopen(DocxFiller.fill(write(doc), workbook()));
        XDDFChartData filled = out.getCharts().get(0).getChartSeries().get(0);
        assertEquals(2, filled.getSeriesCount());
        XDDFChartData.Series gas = filled.getSeries(1);
        assertEquals(3, gas.getCategoryData().getPointCount());
        assertEquals("Feb", gas.getCategoryData().getPointAt(1));
        assertEquals(2001.5, gas.getValuesData().getPointAt(1).doubleValue(), 1e-9);
        assertTrue(gas.getValuesData().getDataRangeReference().endsWith("$C$2:$C$4"));
        assertEquals("Strom", out.getCharts().get(0).getWorkbook().getSheetAt(0).getRow(0).getCell(1).getStringCellValue());
    }

    @Test
    void directivesAndNumbers() {
        assertEquals("Monatswerte!A1:C4", DocxFiller.directiveRef("#Tabelle  Monatswerte!A1:C4", "#tabelle", "#table"));
        assertNull(DocxFiller.directiveRef("#tabellen x", "#tabelle"));
        assertNull(DocxFiller.directiveRef("Übersicht!B4", "#tabelle"));
        assertTrue(DocxFiller.looksNumeric("12.345,7"));
        assertTrue(DocxFiller.looksNumeric("-3,5 %"));
        assertTrue(DocxFiller.looksNumeric("1.234 kWh"));
        assertFalse(DocxFiller.looksNumeric("Jan"));
        assertFalse(DocxFiller.looksNumeric(""));
    }
}
