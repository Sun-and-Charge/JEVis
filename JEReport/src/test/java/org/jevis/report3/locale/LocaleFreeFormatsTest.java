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
package org.jevis.report3.locale;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class LocaleFreeFormatsTest {

    @Test
    void stripsLanguagePrefixes() {
        assertEquals("#,##0.00", LocaleFreeFormats.strip("[$-407]#,##0.00"));
        assertEquals("#,##0", LocaleFreeFormats.strip("[$-409]#,##0"));
        assertEquals("+0.0%;-0.0%;0.0%", LocaleFreeFormats.strip("[$-407]+0.0%;-0.0%;0.0%"));
        assertEquals("0.0%;-0.0%", LocaleFreeFormats.strip("[$-407]0.0%;[$-407]-0.0%"));
        assertEquals("dd.MM.yyyy HH:mm", LocaleFreeFormats.strip("[$-407]dd.MM.yyyy HH:mm"));
        assertEquals("#,##0.00", LocaleFreeFormats.strip("[$-10407]#,##0.00"));
    }

    @Test
    void keepsCurrencyAndNames() {
        assertEquals("#,##0.00 [$€-407]", LocaleFreeFormats.strip("#,##0.00 [$€-407]"));
        assertEquals("[$-407]MMMM yyyy", LocaleFreeFormats.strip("[$-407]MMMM yyyy"));
        assertEquals("[$-407]MMM yyyy", LocaleFreeFormats.strip("[$-407]MMM yyyy"));
        assertEquals("[$-407]DDDD, dd.MM.", LocaleFreeFormats.strip("[$-407]DDDD, dd.MM."));
        assertEquals("#,##0.00\" mmm\"", LocaleFreeFormats.strip("[$-407]#,##0.00\" mmm\""), "quoted text is no month name");
        assertEquals("General", LocaleFreeFormats.strip("General"));
        assertNull(LocaleFreeFormats.strip((String) null));
    }

    @Test
    void stripsTheWorkbook() throws Exception {
        byte[] original;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            DataFormat format = wb.createDataFormat();
            Sheet sheet = wb.createSheet("Daten");
            Row row = sheet.createRow(0);
            String[] codes = {"[$-407]#,##0.00", "[$-409]0.0%", "[$-407]MMM yyyy", "#,##0 [$€-407]", "0.000"};
            for (int i = 0; i < codes.length; i++) {
                CellStyle style = wb.createCellStyle();
                style.setDataFormat(format.getFormat(codes[i]));
                Cell cell = row.createCell(i);
                cell.setCellValue(1234.5);
                cell.setCellStyle(style);
            }
            row.createCell(5).setCellValue("${r1.sum}");
            wb.write(out);
            original = out.toByteArray();
        }
        byte[] stripped = LocaleFreeFormats.strip(original);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(stripped))) {
            Row row = wb.getSheet("Daten").getRow(0);
            assertEquals("#,##0.00", row.getCell(0).getCellStyle().getDataFormatString());
            assertEquals("0.0%", row.getCell(1).getCellStyle().getDataFormatString());
            assertEquals("[$-407]MMM yyyy", row.getCell(2).getCellStyle().getDataFormatString());
            assertEquals("#,##0 [$€-407]", row.getCell(3).getCellStyle().getDataFormatString());
            assertEquals("0.000", row.getCell(4).getCellStyle().getDataFormatString());
            assertEquals(1234.5, row.getCell(0).getNumericCellValue());
            assertEquals("${r1.sum}", row.getCell(5).getStringCellValue());
        }
        assertSame(stripped, LocaleFreeFormats.strip(stripped), "nothing left to change");
    }
}
