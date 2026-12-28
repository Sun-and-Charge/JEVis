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
package org.jevis.report3.templates;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jevis.commons.report.template.StandardReportTemplate;
import org.jevis.report3.TemplateTransformator;
import org.jevis.report3.data.reportlink.LinkSummary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jxls.common.Context;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Tender point 07: the generated standard template renders with JXLS as JEReport does */
public class StandardTemplateRenderTest {

    static Map<String, Object> link(String unit, double... values) {
        List<Map<String, Object>> list = new ArrayList<>();
        double day = 46022.0; /* 1.1.2026 as Excel date */
        for (double v : values) {
            Map<String, Object> sample = new HashMap<>();
            sample.put("timestamp", day++);
            sample.put("value", v);
            sample.put("unit", unit);
            list.add(sample);
        }
        Map<String, Object> link = new HashMap<>();
        link.put("Value", list);
        link.put("value", list);
        LinkSummary.put(link);
        return link;
    }

    static Cell cell(Sheet sheet, String ref) {
        CellAddress a = new CellAddress(ref);
        Row row = sheet.getRow(a.getRow());
        return row != null ? row.getCell(a.getColumn()) : null;
    }

    @Test
    void rendersOverviewAndDataSheets(@TempDir Path dir) throws Exception {
        List<StandardReportTemplate.Row> rows = Arrays.asList(
                new StandardReportTemplate.Row("r1", "Strom - Gesamt", "r1_vj"),
                new StandardReportTemplate.Row("r2", "Gas", null));
        File template = dir.resolve("standard.xlsx").toFile();
        Files.write(template.toPath(), StandardReportTemplate.build("Monatsbericht Musterwerk", rows, Locale.GERMAN));

        Map<String, Object> data = new HashMap<>();
        Map<String, Object> report = new HashMap<>();
        report.put("name", "Monatsbericht Musterwerk");
        report.put("site", "Musterwerk");
        report.put("period", "Januar 2026");
        report.put("createdAt", "01.02.2026 06:00");
        data.put("report", report);
        data.put("r1", link("kWh", 100, 200, 300));
        data.put("r1_vj", link("kWh", 400, 100));
        data.put("r2", link("m³", 5));
        Context context = new Context(data);
        context.getConfig().setIsFormulaProcessingRequired(true);

        TemplateTransformator transformator = new TemplateTransformator();
        transformator.transform(template, context);
        assertNotNull(transformator.getOutputBytes());

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(transformator.getOutputBytes()))) {
            Sheet overview = wb.getSheet("Übersicht");
            assertEquals("Monatsbericht Musterwerk", cell(overview, "A1").getStringCellValue());
            assertEquals("Musterwerk", cell(overview, "A2").getStringCellValue());
            assertEquals("Zeitraum: Januar 2026", cell(overview, "A3").getStringCellValue());
            assertEquals("kWh", cell(overview, "B8").getStringCellValue());
            assertEquals(600.0, cell(overview, "C8").getNumericCellValue(), 1e-9);
            assertEquals(200.0, cell(overview, "D8").getNumericCellValue(), 1e-9);
            assertEquals(100.0, cell(overview, "E8").getNumericCellValue(), 1e-9);
            assertEquals(300.0, cell(overview, "F8").getNumericCellValue(), 1e-9);
            assertEquals(500.0, cell(overview, "G8").getNumericCellValue(), 1e-9);
            Cell deviation = cell(overview, "H8");
            assertEquals(CellType.FORMULA, deviation.getCellType());
            assertEquals(0.2, deviation.getNumericCellValue(), 1e-9);
            assertEquals(5.0, cell(overview, "C9").getNumericCellValue(), 1e-9);
            assertEquals("\u2013", cell(overview, "G9").getStringCellValue());

            Sheet first = wb.getSheet("1 Strom - Gesamt");
            assertEquals("Strom - Gesamt", cell(first, "A1").getStringCellValue());
            assertEquals(46022.0, cell(first, "A3").getNumericCellValue(), 1e-9);
            assertEquals(100.0, cell(first, "B3").getNumericCellValue(), 1e-9);
            assertEquals(300.0, cell(first, "B5").getNumericCellValue(), 1e-9);
            assertEquals("kWh", cell(first, "C5").getStringCellValue());
            Sheet gas = wb.getSheet("2 Gas");
            assertEquals(5.0, cell(gas, "B3").getNumericCellValue(), 1e-9);
            assertEquals(3, wb.getNumberOfSheets());
        }
    }
}
