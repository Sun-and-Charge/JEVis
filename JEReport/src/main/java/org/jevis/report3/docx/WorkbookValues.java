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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Values of the computed report workbook by reference ({@code Sheet!B4}, {@code 'Sheet 1'!A1:F13}) or defined name,
 * formatted with the number format of the cell in the language of the Word template. Formula cells give their stored
 * result ({@link org.jevis.report3.TemplateTransformator} evaluates them).
 */
final class WorkbookValues {
    private static final Logger logger = LogManager.getLogger(WorkbookValues.class);
    private static final int MAX_CELLS = 20000;

    private final Workbook workbook;
    private final DataFormatter formatter;
    private final boolean german;

    WorkbookValues(XSSFWorkbook workbook, Locale locale) {
        this.workbook = workbook;
        this.formatter = new DataFormatter(locale);
        this.german = "de".equals(locale.getLanguage());
    }

    /**
     * @return the formatted value of a single cell (the first cell of a range), {@link DocxFiller#UNKNOWN} if the
     * reference is unknown
     */
    String text(String reference) {
        AreaReference area = area(reference);
        if (area == null) return DocxFiller.UNKNOWN;
        Cell cell = cell(area.getFirstCell());
        return cell != null ? format(cell) : "";
    }

    /**
     * @return the formatted rows of the range, empty if the reference is unknown
     */
    List<List<String>> range(String reference) {
        AreaReference area = area(reference);
        if (area == null) return Collections.emptyList();
        List<List<String>> rows = new ArrayList<>();
        for (List<Cell> row : cells(area)) {
            List<String> texts = new ArrayList<>();
            for (Cell cell : row) texts.add(cell != null ? format(cell) : "");
            rows.add(texts);
        }
        return rows;
    }

    /**
     * @return the rows of the range with numbers as {@link Double} and all other cells as formatted text (null if
     * empty), empty if the reference is unknown
     */
    List<List<Object>> chartRange(String reference) {
        AreaReference area = area(reference);
        if (area == null) return Collections.emptyList();
        List<List<Object>> rows = new ArrayList<>();
        for (List<Cell> row : cells(area)) {
            List<Object> values = new ArrayList<>();
            for (Cell cell : row) {
                CellType type = cell == null ? CellType.BLANK
                        : cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
                if (type == CellType.NUMERIC && !DateUtil.isCellDateFormatted(cell)) values.add(cell.getNumericCellValue());
                else if (type == CellType.BLANK || type == CellType.ERROR) values.add(null);
                else values.add(format(cell));
            }
            rows.add(values);
        }
        return rows;
    }

    /**
     * @return the area of a defined name or of a reference with sheet ({@code Sheet!A1}, {@code 'A b'!A1:B2}), null if
     * neither
     */
    AreaReference area(String reference) {
        String ref = reference != null ? reference.trim() : "";
        if (ref.isEmpty()) return null;
        try {
            Name name = ref.contains("!") ? null : workbook.getName(ref);
            if (name != null) {
                if (name.getSheetIndex() >= 0 || name.getRefersToFormula() == null) return null;
                ref = name.getRefersToFormula();
            }
            if (!ref.contains("!")) return null;
            AreaReference area = new AreaReference(ref, SpreadsheetVersion.EXCEL2007);
            String sheet = area.getFirstCell().getSheetName();
            if (sheet == null || workbook.getSheet(sheet) == null) return null;
            return area;
        } catch (Exception e) {
            logger.warn("Unknown reference {} in the Word template: {}", reference, e.getMessage());
            return null;
        }
    }

    private List<List<Cell>> cells(AreaReference area) {
        CellReference first = area.getFirstCell();
        CellReference last = area.getLastCell();
        Sheet sheet = workbook.getSheet(first.getSheetName());
        int rows = last.getRow() - first.getRow() + 1;
        int columns = last.getCol() - first.getCol() + 1;
        if ((long) rows * columns > MAX_CELLS) {
            logger.warn("Range {} has more than {} cells, cut", area.formatAsString(), MAX_CELLS);
            rows = Math.max(1, MAX_CELLS / Math.max(1, columns));
        }
        List<List<Cell>> list = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            Row row = sheet.getRow(first.getRow() + r);
            List<Cell> cells = new ArrayList<>();
            for (int c = 0; c < columns; c++) cells.add(row != null ? row.getCell(first.getCol() + c) : null);
            list.add(cells);
        }
        return list;
    }

    private Cell cell(CellReference ref) {
        Sheet sheet = workbook.getSheet(ref.getSheetName());
        Row row = sheet != null ? sheet.getRow(ref.getRow()) : null;
        return row != null ? row.getCell(ref.getCol()) : null;
    }

    /**
     * The text Excel shows for the cell (stored formula result, number format of the cell).
     */
    String format(Cell cell) {
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        switch (type) {
            case NUMERIC:
                CellStyle style = cell.getCellStyle();
                return formatter.formatRawCellContents(cell.getNumericCellValue(), style.getDataFormat(),
                        style.getDataFormatString());
            case STRING:
                return cell.getRichStringCellValue().getString();
            case BOOLEAN:
                return cell.getBooleanCellValue() ? (german ? "WAHR" : "TRUE") : (german ? "FALSCH" : "FALSE");
            default:
                return "";
        }
    }
}
