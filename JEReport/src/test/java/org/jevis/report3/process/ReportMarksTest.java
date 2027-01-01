/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.process;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jevis.report3.TemplateTransformator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jxls.common.Context;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ReportMarksTest {

    private static Map<String, Object> value(double value, String note) {
        Map<String, Object> map = new HashMap<>();
        map.put("value", value);
        map.put("unit", "kWh");
        map.put("timestamp", 46000d);
        ReportMarks.put(map, note);
        return map;
    }

    private static Map<String, Object> link(Map<String, Object>... values) {
        Map<String, Object> link = new HashMap<>();
        link.put("value", new ArrayList<>(Arrays.asList(values)));
        return link;
    }

    @Test
    void valueMapGetsShareAndGermanText() {
        Map<String, Object> map = value(12, "diff,split(38)");
        assertEquals(0.38, (Double) map.get(ReportMarks.EST), 1e-9);
        assertEquals("38 % aus Ablesungen verteilt", map.get(ReportMarks.MARK));

        Map<String, Object> exchange = value(12, "diff,mx");
        assertEquals(0d, (Double) exchange.get(ReportMarks.EST), 1e-9);
        assertEquals("Zählerwechsel im Zeitraum", exchange.get(ReportMarks.MARK));

        Map<String, Object> plain = value(12, "diff,alignment(no)");
        assertFalse(plain.containsKey(ReportMarks.EST));
        assertFalse(plain.containsKey(ReportMarks.MARK));
        assertFalse(value(1, null).containsKey(ReportMarks.MARK));
    }

    @Test
    void mergedSeriesValuesGetTheirSourcesWithLabels() {
        Map<String, String> labels = new java.util.LinkedHashMap<>();
        labels.put("GLT", "Leittechnik");
        Map<String, Object> map = new HashMap<>();
        ReportMarks.put(map, "src(GLT:72,MSCONS:28)", labels);
        assertEquals(0d, (Double) map.get(ReportMarks.EST), 1e-9);
        assertEquals("Quelle: Leittechnik 72 %, MSCONS 28 %", map.get(ReportMarks.SOURCE));
        assertEquals(map.get(ReportMarks.SOURCE), map.get(ReportMarks.MARK));
        /* a sum the report makes keeps the source shares */
        assertEquals("srcs(GLT:75,MSCONS:25)", ReportMarks.combinedNote(Arrays.asList(300d, 100d), Arrays.asList("src(GLT)", "src(MSCONS)")));
    }

    @Test
    void combinedNoteOfASumTheReportMakes() {
        assertEquals("est(25,gap)", ReportMarks.combinedNote(Arrays.asList(100d, 300d), Arrays.asList("gap(Interpolation)", "diff")));
        assertNull(ReportMarks.combinedNote(Arrays.asList(100d, 300d), Arrays.asList("diff", null)));
        assertNull(ReportMarks.combinedNote(Collections.emptyList(), Collections.emptyList()));
    }

    @Test
    void valueOwnerOnlyForCellsShowingOneValue() {
        assertEquals("link.value[0]", ReportMarks.valueOwner("${link.value[0].value}"));
        assertEquals("s", ReportMarks.valueOwner("${s.value}"));
        assertEquals("power.value[i]", ReportMarks.valueOwner(" ${ power.value[i].value } "));
        assertNull(ReportMarks.valueOwner("${s.unit}"));
        assertNull(ReportMarks.valueOwner("${s.timestamp}"));
        assertNull(ReportMarks.valueOwner("Summe ${s.value}"));
        assertNull(ReportMarks.valueOwner("${a.value} ${b.value}"));
        assertNull(ReportMarks.valueOwner(42d));
        assertNull(ReportMarks.valueOwner(null));
    }

    @Test
    void shareOfEvaluatedValues() {
        assertEquals(0.5, ReportMarks.share(0.5), 1e-9);
        assertEquals(0.5, ReportMarks.share("0.5"), 1e-9);
        assertEquals(0, ReportMarks.share("x"), 1e-9);
        assertEquals(0, ReportMarks.share(null), 1e-9);
    }

    private static void comment(Sheet sheet, Cell cell, String text) {
        CreationHelper helper = sheet.getWorkbook().getCreationHelper();
        ClientAnchor anchor = helper.createClientAnchor();
        anchor.setCol1(cell.getColumnIndex());
        anchor.setRow1(cell.getRowIndex());
        anchor.setCol2(cell.getColumnIndex() + 3);
        anchor.setRow2(cell.getRowIndex() + 2);
        Comment comment = sheet.createDrawingPatriarch().createCellComment(anchor);
        comment.setString(helper.createRichTextString(text));
        cell.setCellComment(comment);
    }

    @Test
    void transformerMarksEstimatedCellsOnly(@TempDir Path dir) throws Exception {
        XSSFWorkbook template = new XSSFWorkbook();
        Sheet sheet = template.createSheet("Werte");
        Cell title = sheet.createRow(0).createCell(0);
        title.setCellValue("Werte");
        comment(sheet, title, "jx:area(lastCell=\"B4\")");
        Row r1 = sheet.createRow(1);
        r1.createCell(0).setCellValue("${split.value[0].value}");
        r1.createCell(1).setCellValue("${split.value[0].unit}");
        sheet.createRow(2).createCell(0).setCellValue("${plain.value[0].value}");
        Cell each = sheet.createRow(3).createCell(0);
        each.setCellValue("${s.value}");
        comment(sheet, each, "jx:each(items=\"months.value\" var=\"s\" lastCell=\"A4\")");
        File file = dir.resolve("marks.xlsx").toFile();
        try (OutputStream out = new FileOutputStream(file)) {
            template.write(out);
        }
        template.close();

        Map<String, Object> data = new HashMap<>();
        data.put("split", link(value(120, "diff,split(38)")));
        data.put("plain", link(value(80, "diff")));
        data.put("months", link(value(10, "diff"), value(20, "gap(Interpolation)"), value(30, "diff,mx")));

        TemplateTransformator transformator = new TemplateTransformator();
        transformator.transform(file, new Context(data));
        try (Workbook result = new XSSFWorkbook(new ByteArrayInputStream(transformator.getOutputBytes()))) {
            Sheet filled = result.getSheet("Werte");
            Cell split = filled.getRow(1).getCell(0);
            assertEquals(120, split.getNumericCellValue(), 1e-9);
            assertMarked(result, split, "38 % aus Ablesungen verteilt");
            assertUnmarked(result, filled.getRow(1).getCell(1));
            assertUnmarked(result, filled.getRow(2).getCell(0));
            assertUnmarked(result, filled.getRow(3).getCell(0));
            Cell gap = filled.getRow(4).getCell(0);
            assertEquals(20, gap.getNumericCellValue(), 1e-9);
            assertMarked(result, gap, "Lücke gefüllt (Interpolation)");
            /* a meter exchange alone (est 0) is no estimated value */
            assertUnmarked(result, filled.getRow(5).getCell(0));
        }
    }

    private static void assertMarked(Workbook workbook, Cell cell, String text) {
        Font font = workbook.getFontAt(cell.getCellStyle().getFontIndex());
        assertTrue(font.getItalic(), cell.getAddress() + " italic");
        assertEquals(MarkingPoiTransformer.GREY, font.getColor(), cell.getAddress() + " grey");
        assertNotNull(cell.getCellComment(), cell.getAddress() + " comment");
        assertEquals(text, cell.getCellComment().getString().getString());
    }

    private static void assertUnmarked(Workbook workbook, Cell cell) {
        Font font = workbook.getFontAt(cell.getCellStyle().getFontIndex());
        assertFalse(font.getItalic(), cell.getAddress() + " not italic");
        assertNull(cell.getCellComment(), cell.getAddress() + " no comment");
    }
}
