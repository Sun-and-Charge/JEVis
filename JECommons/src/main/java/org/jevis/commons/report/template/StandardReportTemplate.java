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

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

/**
 * Tender point 07: the formatted standard report template generated from the report rows (web report editor and the
 * Control Center's report wizard). The workbook is a JXLS template for JEReport:
 * <ul>
 *     <li>sheet "Übersicht" / "Overview": {@code ${report.name}}, site, period and creation time, then from row 7 a
 *     table with one line per row: title, unit and the summary fields of the link map ({@code ${r1.sum}},
 *     {@code avg}, {@code min}, {@code max}); with a previous-year companion ({@code r1_vj}) its sum and the
 *     deviation as Excel formula, else "–";</li>
 *     <li>one sheet per row ({@code "<n> <title>"}) with date, value and unit of {@code r1.value} in a
 *     {@code jx:each} as the Control Center's data sheets.</li>
 * </ul>
 * The template is stored in "Template" with the note {@value #NOTE}, so an editor knows it may regenerate it.
 */
public final class StandardReportTemplate {

    /** note of the "Template" sample of a generated template */
    public static final String NOTE = "jevis-standard-template";
    /** note of an uploaded (own) template */
    public static final String NOTE_UPLOADED = "uploaded";
    /** suffix of the variable of a previous-year companion link */
    public static final String PREVIOUS_YEAR_SUFFIX = "_vj";
    /** first table line of the overview (1-based, as in the deviation formula) */
    public static final int FIRST_TABLE_ROW = 8;
    static final int MAX_SHEET_NAME = 31;
    static final String DASH = "\u2013";
    private static final String AUTHOR = "JEVis";

    private StandardReportTemplate() {
    }

    /** one report row: its template variable, title and the variable of its previous-year companion (or null) */
    public static final class Row {
        public final String variable;
        public final String title;
        public final String previousVariable;

        public Row(String variable, String title, String previousVariable) {
            if (variable == null || variable.trim().isEmpty()) throw new IllegalArgumentException("variable missing");
            this.variable = variable.trim();
            this.title = title != null && !title.trim().isEmpty() ? title.trim() : this.variable;
            this.previousVariable = previousVariable != null && !previousVariable.trim().isEmpty() ? previousVariable.trim() : null;
        }

        @Override
        public String toString() {
            return variable + " " + title + (previousVariable != null ? " / " + previousVariable : "");
        }
    }

    /** German texts for {@code de}, else English */
    static final class Texts {
        final String overview;
        final String period;
        final String created;
        final String row;
        final String unit;
        final String sum;
        final String avg;
        final String min;
        final String max;
        final String previous;
        final String deviation;
        final String date;
        final String value;

        Texts(Locale locale) {
            boolean de = locale != null && "de".equals(locale.getLanguage());
            overview = de ? "Übersicht" : "Overview";
            period = de ? "Zeitraum: " : "Period: ";
            created = de ? "Erstellt: " : "Created: ";
            row = de ? "Datenreihe" : "Data row";
            unit = de ? "Einheit" : "Unit";
            sum = de ? "Summe" : "Sum";
            avg = de ? "Mittelwert" : "Average";
            min = de ? "Minimum" : "Minimum";
            max = de ? "Maximum" : "Maximum";
            previous = de ? "Vorjahr (Summe)" : "Previous year (sum)";
            deviation = de ? "Abweichung %" : "Deviation %";
            date = de ? "Datum" : "Date";
            value = de ? "Wert" : "Value";
        }
    }

    /**
     * @param title  shown nowhere fixed (the overview uses {@code ${report.name}}); kept as workbook title
     * @param rows   the rows in template order; companion rows ({@code _vj}) are not listed here but named in
     *               {@link Row#previousVariable}
     * @param locale texts in German for {@code de}, else English
     * @return the XLSX bytes
     */
    public static byte[] build(String title, List<Row> rows, Locale locale) throws IOException {
        if (rows == null) rows = Collections.emptyList();
        Texts texts = new Texts(locale);
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (title != null) workbook.getProperties().getCoreProperties().setTitle(title);
            workbook.getProperties().getCoreProperties().setCreator(AUTHOR);
            Styles styles = new Styles(workbook, locale);
            overview(workbook, texts, rows, styles);
            Set<String> used = new HashSet<>();
            used.add(texts.overview.toLowerCase(Locale.ROOT));
            int n = 1;
            for (Row row : rows) {
                dataSheet(workbook, sheetName(n++, row.title, used), row, texts, styles);
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    // ---------------------------------------------------------------- sheets

    private static void overview(XSSFWorkbook workbook, Texts texts, List<Row> rows, Styles styles) {
        XSSFSheet sheet = workbook.createSheet(texts.overview);
        int last = FIRST_TABLE_ROW - 1 + rows.size();
        cell(sheet, 0, 0, "${report.name}", styles.title);
        comment(workbook, sheet, 0, 0, "jx:area(lastCell=\"H" + Math.max(last, FIRST_TABLE_ROW - 1) + "\")");
        cell(sheet, 1, 0, "${report.site}", null);
        cell(sheet, 2, 0, texts.period + "${report.period}", null);
        cell(sheet, 3, 0, texts.created + "${report.createdAt}", styles.small);

        String[] headers = {texts.row, texts.unit, texts.sum, texts.avg, texts.min, texts.max, texts.previous, texts.deviation};
        int headerRow = FIRST_TABLE_ROW - 2;
        for (int c = 0; c < headers.length; c++) cell(sheet, headerRow, c, headers[c], styles.header);

        int r = FIRST_TABLE_ROW - 1;
        for (Row row : rows) {
            int excelRow = r + 1;
            cell(sheet, r, 0, row.title, styles.text);
            cell(sheet, r, 1, "${" + row.variable + ".unit}", styles.text);
            cell(sheet, r, 2, "${" + row.variable + ".sum}", styles.number);
            cell(sheet, r, 3, "${" + row.variable + ".avg}", styles.number);
            cell(sheet, r, 4, "${" + row.variable + ".min}", styles.number);
            cell(sheet, r, 5, "${" + row.variable + ".max}", styles.number);
            if (row.previousVariable != null) {
                cell(sheet, r, 6, "${" + row.previousVariable + ".sum}", styles.number);
                XSSFCell deviation = sheet.getRow(r).createCell(7);
                deviation.setCellFormula(deviationFormula(excelRow));
                deviation.setCellStyle(styles.percent);
            } else {
                cell(sheet, r, 6, DASH, styles.center);
                cell(sheet, r, 7, DASH, styles.center);
            }
            r++;
        }
        int[] widths = {34, 10, 16, 16, 16, 16, 18, 14};
        for (int c = 0; c < widths.length; c++) sheet.setColumnWidth(c, widths[c] * 256);
        sheet.createFreezePane(0, FIRST_TABLE_ROW - 1);
        sheet.getPrintSetup().setLandscape(true);
        sheet.setFitToPage(true);
        sheet.getPrintSetup().setFitWidth((short) 1);
        sheet.getPrintSetup().setFitHeight((short) 0);
    }

    /** {@code =IF(OR(G8="",G8=0),"",C8/G8-1)} for the 1-based row */
    static String deviationFormula(int excelRow) {
        String g = "G" + excelRow;
        return "IF(OR(" + g + "=\"\"," + g + "=0),\"\",C" + excelRow + "/" + g + "-1)";
    }

    private static void dataSheet(XSSFWorkbook workbook, String name, Row row, Texts texts, Styles styles) {
        XSSFSheet sheet = workbook.createSheet(name);
        cell(sheet, 0, 0, row.title, styles.title);
        comment(workbook, sheet, 0, 0, "jx:area(lastCell=\"C3\")");
        cell(sheet, 1, 0, texts.date, styles.header);
        cell(sheet, 1, 1, texts.value, styles.header);
        cell(sheet, 1, 2, texts.unit, styles.header);
        cell(sheet, 2, 0, "${data.timestamp}", styles.date);
        cell(sheet, 2, 1, "${data.value}", styles.number);
        cell(sheet, 2, 2, "${data.unit}", styles.text);
        comment(workbook, sheet, 2, 0, "jx:each(items=\"" + row.variable + ".value\" var=\"data\" lastCell=\"C3\")");
        sheet.setColumnWidth(0, 20 * 256);
        sheet.setColumnWidth(1, 16 * 256);
        sheet.setColumnWidth(2, 10 * 256);
        sheet.createFreezePane(0, 2);
    }

    /**
     * @return {@code "<n> <title>"} without the characters Excel refuses, at most 31 characters, unique (case
     * ignored) among {@code used}, which it is added to
     */
    public static String sheetName(int n, String title, Set<String> used) {
        String clean = (title != null ? title : "").replaceAll("[\\[\\]:*?/\\\\]", " ").replaceAll("\\s+", " ").trim();
        while (clean.startsWith("'")) clean = clean.substring(1);
        while (clean.endsWith("'")) clean = clean.substring(0, clean.length() - 1);
        String base = (n + " " + clean).trim();
        if (base.length() > MAX_SHEET_NAME) base = base.substring(0, MAX_SHEET_NAME).trim();
        String name = base;
        int i = 2;
        while (used.contains(name.toLowerCase(Locale.ROOT)) || "history".equalsIgnoreCase(name)) {
            String suffix = " (" + i++ + ")";
            String head = base.length() + suffix.length() > MAX_SHEET_NAME ? base.substring(0, MAX_SHEET_NAME - suffix.length()).trim() : base;
            name = head + suffix;
        }
        used.add(name.toLowerCase(Locale.ROOT));
        return name;
    }

    // ---------------------------------------------------------------- cells

    private static XSSFCell cell(XSSFSheet sheet, int row, int column, String value, CellStyle style) {
        XSSFRow r = sheet.getRow(row);
        if (r == null) r = sheet.createRow(row);
        XSSFCell cell = r.createCell(column);
        cell.setCellValue(value);
        if (style != null) cell.setCellStyle(style);
        return cell;
    }

    private static void comment(XSSFWorkbook workbook, XSSFSheet sheet, int row, int column, String text) {
        XSSFDrawing drawing = sheet.createDrawingPatriarch();
        XSSFClientAnchor anchor = workbook.getCreationHelper().createClientAnchor();
        anchor.setCol1(column);
        anchor.setCol2(column + 3);
        anchor.setRow1(row);
        anchor.setRow2(row + 3);
        XSSFComment comment = drawing.createCellComment(anchor);
        comment.setString(workbook.getCreationHelper().createRichTextString(text));
        comment.setAuthor(AUTHOR);
        XSSFRow r = sheet.getRow(row);
        if (r == null) r = sheet.createRow(row);
        XSSFCell cell = r.getCell(column);
        if (cell == null) cell = r.createCell(column);
        cell.setCellComment(comment);
    }

    /** the cell styles of the template */
    private static final class Styles {
        final XSSFCellStyle title;
        final XSSFCellStyle small;
        final XSSFCellStyle header;
        final XSSFCellStyle text;
        final XSSFCellStyle center;
        final XSSFCellStyle number;
        final XSSFCellStyle percent;
        final XSSFCellStyle date;

        /**
         * @param locale the number formats carry its language ({@code [$-407]} German, else {@code [$-409]}), so the
         *               server's LibreOffice writes "1.234,56" in the PDF whatever its own language is
         */
        Styles(XSSFWorkbook workbook, Locale locale) {
            String lang = locale != null && "de".equals(locale.getLanguage()) ? "[$-407]" : "[$-409]";
            DataFormat format = workbook.createDataFormat();
            XSSFFont titleFont = workbook.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 16);
            title = workbook.createCellStyle();
            title.setFont(titleFont);

            XSSFFont smallFont = workbook.createFont();
            smallFont.setFontHeightInPoints((short) 9);
            smallFont.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
            small = workbook.createCellStyle();
            small.setFont(smallFont);

            XSSFFont bold = workbook.createFont();
            bold.setBold(true);
            header = bordered(workbook);
            header.setFont(bold);
            header.setFillForegroundColor(new XSSFColor(new byte[]{(byte) 0xDD, (byte) 0xE6, (byte) 0xF0}, null));
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setWrapText(true);
            header.setVerticalAlignment(VerticalAlignment.CENTER);

            text = bordered(workbook);
            center = bordered(workbook);
            center.setAlignment(HorizontalAlignment.CENTER);
            number = bordered(workbook);
            number.setDataFormat(format.getFormat(lang + "#,##0.00"));
            percent = bordered(workbook);
            percent.setDataFormat(format.getFormat(lang + "0.0%"));
            date = bordered(workbook);
            date.setDataFormat(format.getFormat(lang + "dd.MM.yyyy HH:mm"));
            date.setAlignment(HorizontalAlignment.LEFT);
        }

        private static XSSFCellStyle bordered(XSSFWorkbook workbook) {
            XSSFCellStyle style = workbook.createCellStyle();
            style.setBorderTop(BorderStyle.THIN);
            style.setBorderBottom(BorderStyle.THIN);
            style.setBorderLeft(BorderStyle.THIN);
            style.setBorderRight(BorderStyle.THIN);
            return style;
        }
    }
}
