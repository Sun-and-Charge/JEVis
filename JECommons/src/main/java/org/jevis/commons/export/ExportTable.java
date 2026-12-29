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
package org.jevis.commons.export;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * One CSV table of the export, written streaming (docs/EXPORT-HANDOVER.md "CSV conventions"): UTF-8 with BOM,
 * separator ';', CRLF, RFC 4180 quoting, decimal point. {@link #toXlsx} converts the finished file into an XLSX with
 * the same columns (numbers as numeric cells) when it is below the Excel row limit.
 */
public final class ExportTable implements Closeable {

    public static final char SEPARATOR = ';';
    public static final String LINE_END = "\r\n";
    /** data rows of one Excel sheet (1 048 576 rows minus the header) */
    public static final int XLSX_MAX_ROWS = 1_048_575;
    private static final int XLSX_MAX_CELL = 32_767;

    private final Path file;
    private final String[] columns;
    private final Set<Integer> numeric;
    private final Writer writer;
    private long rows;

    /**
     * @param numeric names of the columns written as numbers into the XLSX
     */
    public ExportTable(Path file, List<String> columns, Collection<String> numeric) throws IOException {
        this.file = file;
        this.columns = columns.toArray(new String[0]);
        this.numeric = new HashSet<>();
        for (int i = 0; i < this.columns.length; i++) if (numeric != null && numeric.contains(this.columns[i])) this.numeric.add(i);
        Files.createDirectories(file.getParent());
        OutputStream out = new BufferedOutputStream(Files.newOutputStream(file), 1 << 16);
        out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        this.writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        line(Arrays.asList((Object[]) this.columns));
        rows = 0;
    }

    public Path file() {
        return file;
    }

    public Set<Integer> numericColumns() {
        return numeric;
    }

    /** @return the data rows written so far */
    public long rows() {
        return rows;
    }

    /** writes one data row; null = empty, numbers without exponent, everything else as text */
    public void row(Object... values) throws IOException {
        line(Arrays.asList(values));
    }

    private void line(List<Object> values) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(SEPARATOR);
            sb.append(quote(text(values.get(i))));
        }
        sb.append(LINE_END);
        writer.write(sb.toString());
        rows++;
    }

    /** @return the text of a cell */
    public static String text(Object value) {
        if (value == null) return "";
        if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) return "";
            return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
        }
        if (value instanceof BigDecimal) return ((BigDecimal) value).toPlainString();
        return value.toString();
    }

    /** @return the field quoted if it holds the separator, a quote, CR or LF */
    public static String quote(String text) {
        if (text.indexOf(SEPARATOR) < 0 && text.indexOf('"') < 0 && text.indexOf('\n') < 0 && text.indexOf('\r') < 0) {
            return text;
        }
        return '"' + text.replace("\"", "\"\"") + '"';
    }

    @Override
    public void close() throws IOException {
        writer.close();
    }

    // ---------------------------------------------------------------- reading and XLSX

    /**
     * Reads a table written by this class (BOM, ';', quotes).
     *
     * @param consumer receives each line as list of fields, the header first
     */
    public static void read(Path csv, java.util.function.Consumer<List<String>> consumer) throws IOException {
        try (Reader reader = new BufferedReader(new InputStreamReader(Files.newInputStream(csv), StandardCharsets.UTF_8), 1 << 16)) {
            int c = reader.read();
            if (c == 0xFEFF) c = reader.read();
            List<String> fields = new ArrayList<>();
            StringBuilder field = new StringBuilder();
            boolean quoted = false, any = false;
            while (c != -1) {
                char ch = (char) c;
                if (quoted) {
                    if (ch == '"') {
                        int next = reader.read();
                        if (next == '"') {
                            field.append('"');
                        } else {
                            quoted = false;
                            c = next;
                            continue;
                        }
                    } else {
                        field.append(ch);
                    }
                } else if (ch == '"') {
                    quoted = true;
                    any = true;
                } else if (ch == SEPARATOR) {
                    fields.add(field.toString());
                    field.setLength(0);
                    any = true;
                } else if (ch == '\r') {
                    /* part of CRLF */
                } else if (ch == '\n') {
                    fields.add(field.toString());
                    consumer.accept(fields);
                    fields = new ArrayList<>();
                    field.setLength(0);
                    any = false;
                } else {
                    field.append(ch);
                    any = true;
                }
                c = reader.read();
            }
            if (any || field.length() > 0) {
                fields.add(field.toString());
                consumer.accept(fields);
            }
        }
    }

    /**
     * Converts a finished table into XLSX (streaming, 500 rows in memory).
     *
     * @return false (nothing written) if the table has more rows than one sheet holds
     */
    public static boolean toXlsx(Path csv, long rows, Set<Integer> numeric, Path xlsx, String sheetName) throws IOException {
        if (rows > XLSX_MAX_ROWS) return false;
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(500)) {
            workbook.setCompressTempFiles(true);
            SXSSFSheet sheet = workbook.createSheet(safeSheetName(sheetName));
            CellStyle header = workbook.createCellStyle();
            Font bold = workbook.createFont();
            bold.setBold(true);
            header.setFont(bold);
            sheet.createFreezePane(0, 1);
            int[] index = {0};
            read(csv, fields -> {
                Row row = sheet.createRow(index[0]);
                for (int i = 0; i < fields.size(); i++) {
                    Cell cell = row.createCell(i);
                    String text = fields.get(i);
                    if (index[0] == 0) {
                        cell.setCellValue(text);
                        cell.setCellStyle(header);
                    } else if (numeric.contains(i) && !text.isEmpty()) {
                        try {
                            cell.setCellValue(Double.parseDouble(text));
                        } catch (NumberFormatException e) {
                            cell.setCellValue(cut(text));
                        }
                    } else {
                        cell.setCellValue(cut(text));
                    }
                }
                index[0]++;
            });
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(xlsx))) {
                workbook.write(out);
            }
            workbook.dispose();
        }
        return true;
    }

    private static String cut(String text) {
        return text.length() > XLSX_MAX_CELL ? text.substring(0, XLSX_MAX_CELL) : text;
    }

    static String safeSheetName(String name) {
        String s = name == null || name.trim().isEmpty() ? "Export" : name.replaceAll("[\\\\/?*\\[\\]:]", "_");
        return s.length() > 31 ? s.substring(0, 31) : s;
    }
}
