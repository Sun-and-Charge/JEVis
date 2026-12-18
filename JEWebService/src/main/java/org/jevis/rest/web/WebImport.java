/**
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

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.json.JsonType;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.SamplePlausibility;
import org.jevis.commons.ws.sql.SampleHistory;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalAccessor;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Stage E10.4 CSV/XLSX import (docs/WEB-API.md "E10.4 data sources, channels and CSV import"): the browser uploads the
 * file once ({@link Store}), the server detects the format and parses it like the Control Center
 * {@code CSVImportDialog} (CSV with the JDK, XLSX with POI), previews the values per target attribute with the
 * conflicts and writes them in chunks.
 */
final class WebImport {

    static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    static final int MAX_VALUES = 500_000;
    /** the limit of values per import ({@link #MAX_VALUES}; lowered by tests) */
    static int maxValues = MAX_VALUES;
    static final int MAX_COLUMNS = 50;
    static final int PREVIEW_ROWS = 50;
    static final int MAX_ERRORS = 50;
    static final int MAX_SAMPLES = 20;
    static final int CHUNK = 5_000;
    static final int MAX_FILES_PER_USER = 5;
    static final long TTL_MS = 60L * 60 * 1000;
    /** rows looked at for the detection of delimiter, header rows, decimal separator and column kinds */
    static final int DETECT_ROWS = 200;

    static final String CODE_EXPIRED = "IMPORT_EXPIRED";
    static final String CODE_NO_TIMESTAMP = "NO_TIMESTAMP";
    static final String CODE_BAD_FORMAT = "BAD_FORMAT";
    static final String CODE_NO_TARGET = "NO_TARGET";
    static final String CODE_TOO_LARGE = "TOO_LARGE";
    static final String LOG_IMPORT = "admin-import";
    static final String LOG_IMPORT_RESET = "admin-import-reset";
    static final String ISO = "ISO";

    static final String KIND_DATETIME = "DATETIME";
    static final String KIND_DATE = "DATE";
    static final String KIND_TIME = "TIME";
    static final String KIND_NUMBER = "NUMBER";
    static final String KIND_TEXT = "TEXT";
    static final String KIND_EMPTY = "EMPTY";

    /** canonical texts of XLSX date cells */
    static final String XLSX_DATETIME = "yyyy-MM-dd HH:mm:ss";
    static final String XLSX_DATE = "yyyy-MM-dd";
    static final String XLSX_TIME = "HH:mm:ss";

    /** detected date-time patterns, the best first (European order before US order) */
    static final List<String> DATETIME_FORMATS = Collections.unmodifiableList(Arrays.asList(
            ISO, "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd HH:mm:ss.SSS",
            "dd.MM.yyyy HH:mm:ss", "dd.MM.yyyy HH:mm", "dd.MM.yyyy H:mm", "dd.MM.yy HH:mm:ss", "dd.MM.yy HH:mm",
            "dd/MM/yyyy HH:mm:ss", "dd/MM/yyyy HH:mm", "MM/dd/yyyy HH:mm:ss", "MM/dd/yyyy HH:mm",
            "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm", "dd-MM-yyyy HH:mm:ss", "dd-MM-yyyy HH:mm"));
    static final List<String> DATE_FORMATS = Collections.unmodifiableList(Arrays.asList(
            "yyyy-MM-dd", "dd.MM.yyyy", "dd.MM.yy", "dd/MM/yyyy", "MM/dd/yyyy", "yyyy/MM/dd", "dd-MM-yyyy"));
    static final List<String> TIME_FORMATS = Collections.unmodifiableList(Arrays.asList(
            "HH:mm:ss", "HH:mm", "H:mm:ss", "H:mm", "HH:mm:ss.SSS"));

    private static final Pattern PLAIN_NUMBER = Pattern.compile("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?$");
    private static final Pattern COMMA_DECIMAL = Pattern.compile("^[+-]?\\d+,\\d+$");
    private static final Pattern DOT_DECIMAL = Pattern.compile("^[+-]?\\d+\\.\\d+$");
    private static final Pattern DOT_THOUSANDS = Pattern.compile("^[+-]?\\d{1,3}(\\.\\d{3})+$");
    private static final Pattern DOT_THOUSANDS_COMMA_DECIMAL = Pattern.compile("^[+-]?\\d{1,3}(\\.\\d{3})+,\\d+$");
    private static final Pattern COMMA_THOUSANDS_DOT_DECIMAL = Pattern.compile("^[+-]?\\d{1,3}(,\\d{3})+\\.\\d+$");
    private static final char[] DELIMITERS = {';', ',', '\t', '|'};

    private WebImport() {
    }

    // ---------------------------------------------------------------- uploaded files

    /** one uploaded file, kept in memory for the user */
    static final class Upload {
        final String token;
        final long userId;
        final String fileName;
        final byte[] content;
        final boolean xlsx;
        final long created;

        Upload(String token, long userId, String fileName, byte[] content, boolean xlsx, long created) {
            this.token = token;
            this.userId = userId;
            this.fileName = fileName;
            this.content = content;
            this.xlsx = xlsx;
            this.created = created;
        }
    }

    /** the uploaded files: bound to the user, expire after {@link #TTL_MS}, at most {@link #MAX_FILES_PER_USER} each */
    static final class Store {
        private final LongSupplier clock;
        private final Map<String, Upload> uploads = new ConcurrentHashMap<>();

        Store(LongSupplier clock) {
            this.clock = clock;
        }

        synchronized Upload put(long userId, String fileName, byte[] content, boolean xlsx) {
            cleanup();
            List<Upload> mine = new ArrayList<>();
            for (Upload u : uploads.values()) {
                if (u.userId == userId) mine.add(u);
            }
            mine.sort(Comparator.comparingLong(u -> u.created));
            for (int i = 0; i <= mine.size() - MAX_FILES_PER_USER; i++) uploads.remove(mine.get(i).token);
            Upload upload = new Upload(UUID.randomUUID().toString(), userId, fileName, content, xlsx, clock.getAsLong());
            uploads.put(upload.token, upload);
            return upload;
        }

        synchronized Upload get(long userId, String token) throws WebEdit.Stop {
            cleanup();
            Upload upload = token != null ? uploads.get(token) : null;
            if (upload == null || upload.userId != userId) {
                throw WebAdmin.stop(404, CODE_EXPIRED, "The uploaded file has expired, please upload it again");
            }
            return upload;
        }

        synchronized int size() {
            return uploads.size();
        }

        private void cleanup() {
            long now = clock.getAsLong();
            uploads.values().removeIf(u -> now - u.created > TTL_MS);
        }
    }

    static final Store STORE = new Store(System::currentTimeMillis);

    // ---------------------------------------------------------------- records

    /** one line (CSV) or row (XLSX) with its 1-based number in the file; XLSX cells also have their typed value */
    static final class Record {
        final int line;
        final List<String> cells;
        /** null, a {@link LocalDateTime} (date cell) or a {@link Double} (number cell) per cell; null for CSV */
        final List<Object> values;

        Record(int line, List<String> cells, List<Object> values) {
            this.line = line;
            this.cells = cells;
            this.values = values;
        }

        String cell(int index) {
            return index >= 0 && index < cells.size() && cells.get(index) != null ? cells.get(index) : "";
        }

        Object value(int index) {
            return values != null && index >= 0 && index < values.size() ? values.get(index) : null;
        }

        boolean empty() {
            for (String c : cells) {
                if (c != null && !c.trim().isEmpty()) return false;
            }
            return true;
        }
    }

    static WebEdit.Stop error(String code, String message) {
        return WebAdmin.stop(422, code, message);
    }

    /** the charset of a byte order mark or valid UTF-8, else windows-1252 (as the CC reads files on Windows) */
    static String detectCharset(byte[] content) {
        if (content.length >= 3 && (content[0] & 0xFF) == 0xEF && (content[1] & 0xFF) == 0xBB && (content[2] & 0xFF) == 0xBF) return "UTF-8";
        if (content.length >= 2 && (content[0] & 0xFF) == 0xFE && (content[1] & 0xFF) == 0xFF) return "UTF-16BE";
        if (content.length >= 2 && (content[0] & 0xFF) == 0xFF && (content[1] & 0xFF) == 0xFE) return "UTF-16LE";
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(content));
            return "UTF-8";
        } catch (CharacterCodingException e) {
            return "windows-1252";
        }
    }

    static String decode(byte[] content, String charset) throws WebEdit.Stop {
        Charset cs;
        try {
            cs = Charset.forName(charset);
        } catch (Exception e) {
            throw error(CODE_BAD_FORMAT, "Unknown charset " + charset);
        }
        String text = new String(content, cs);
        if (!text.isEmpty() && text.charAt(0) == '﻿') text = text.substring(1);
        return text;
    }

    /** a delimiter or quote of the settings: one character, "\t"/"tab" for the tab, empty = none (quote only) */
    static char character(String text, String field, boolean allowNone) throws WebEdit.Stop {
        if (text == null || text.isEmpty()) {
            if (allowNone) return 0;
            throw error(CODE_BAD_FORMAT, field + " missing");
        }
        if ("\\t".equals(text) || "tab".equalsIgnoreCase(text) || "\t".equals(text)) return '\t';
        if (text.length() != 1) throw error(CODE_BAD_FORMAT, field + " must be one character");
        return text.charAt(0);
    }

    static String characterText(char c) {
        return c == 0 ? "" : String.valueOf(c);
    }

    /**
     * Splits CSV text into records: fields separated by the delimiter, quoted fields may contain the delimiter, line
     * breaks and doubled quotes; blank lines are skipped. The line number is the line the record starts on.
     */
    static List<Record> readCsv(String text, char delimiter, char quote, int maxRecords) {
        List<Record> records = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        int line = 1, start = 1;
        int n = text.length();
        for (int i = 0; i <= n; i++) {
            char c = i < n ? text.charAt(i) : '\n';
            boolean end = i == n;
            if (quoted && !end) {
                if (c == quote) {
                    if (i + 1 < n && text.charAt(i + 1) == quote) {
                        cell.append(quote);
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    if (c == '\n') line++;
                    cell.append(c);
                }
                continue;
            }
            if (quote != 0 && c == quote && cell.toString().trim().isEmpty() && !end) {
                cell.setLength(0);
                quoted = true;
            } else if (c == delimiter && !end) {
                cells.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n' || c == '\r' || end) {
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') i++;
                cells.add(cell.toString());
                cell.setLength(0);
                Record record = new Record(start, cells, null);
                if (!record.empty()) {
                    records.add(record);
                    if (maxRecords > 0 && records.size() >= maxRecords) return records;
                }
                cells = new ArrayList<>();
                line++;
                start = line;
                if (end) break;
            } else {
                cell.append(c);
            }
        }
        return records;
    }

    /** the quote character: '"' if the text has one, else "'" if a field starts with it, else '"' */
    static char detectQuote(String text) {
        if (text.indexOf('"') >= 0) return '"';
        if (Pattern.compile("(^|[;,\\t|])'", Pattern.MULTILINE).matcher(text).find()) return '\'';
        return '"';
    }

    /** the delimiter giving the most lines with the same number (at least 2) of fields; ";" before "," on a tie */
    static char detectDelimiter(String text, char quote) {
        char best = ';';
        double bestShare = -1;
        for (char d : DELIMITERS) {
            List<Record> records = readCsv(text, d, quote, DETECT_ROWS);
            if (records.isEmpty()) continue;
            Map<Integer, Integer> counts = new HashMap<>();
            for (Record r : records) counts.merge(r.cells.size(), 1, Integer::sum);
            int mode = 0, modeCount = 0;
            for (Map.Entry<Integer, Integer> e : counts.entrySet()) {
                if (e.getValue() > modeCount || (e.getValue() == modeCount && e.getKey() > mode)) {
                    mode = e.getKey();
                    modeCount = e.getValue();
                }
            }
            if (mode < 2) continue;
            double share = (double) modeCount / records.size();
            if (share > bestShare + 1e-9) {
                bestShare = share;
                best = d;
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- XLSX

    static List<String> sheets(byte[] content) throws WebEdit.Stop {
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) names.add(workbook.getSheetName(i));
            return names;
        } catch (Exception e) {
            throw error(CODE_BAD_FORMAT, "Not a readable XLSX file");
        }
    }

    /** the rows of the sheet (default the first) as records; date cells as {@link LocalDateTime}, numbers as Double */
    static List<Record> readXlsx(byte[] content, String sheetName) throws WebEdit.Stop {
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            Sheet sheet;
            if (sheetName == null || sheetName.isEmpty()) {
                if (workbook.getNumberOfSheets() == 0) throw error(CODE_BAD_FORMAT, "The workbook has no sheet");
                sheet = workbook.getSheetAt(0);
            } else {
                sheet = workbook.getSheet(sheetName);
                if (sheet == null) throw error(CODE_BAD_FORMAT, "Unknown sheet " + sheetName);
            }
            List<Record> records = new ArrayList<>();
            for (Row row : sheet) {
                List<String> cells = new ArrayList<>();
                List<Object> values = new ArrayList<>();
                int last = Math.max(row.getLastCellNum(), 0);
                for (int c = 0; c < last; c++) {
                    Cell cell = row.getCell(c);
                    Object value = null;
                    String text = "";
                    if (cell != null) {
                        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
                        switch (type) {
                            case NUMERIC:
                                if (DateUtil.isCellDateFormatted(cell)) {
                                    LocalDateTime time = cell.getLocalDateTimeCellValue();
                                    value = time;
                                    text = dateCellText(time, cell.getNumericCellValue(), cell.getCellStyle().getDataFormatString());
                                } else {
                                    double d = cell.getNumericCellValue();
                                    value = d;
                                    text = plain(d);
                                }
                                break;
                            case STRING:
                                text = cell.getStringCellValue();
                                break;
                            case BOOLEAN:
                                text = String.valueOf(cell.getBooleanCellValue());
                                break;
                            default:
                                break;
                        }
                    }
                    cells.add(text);
                    values.add(value);
                }
                Record record = new Record(row.getRowNum() + 1, cells, values);
                if (!record.empty()) records.add(record);
            }
            return records;
        } catch (WebEdit.Stop stop) {
            throw stop;
        } catch (Exception e) {
            throw error(CODE_BAD_FORMAT, "Not a readable XLSX file");
        }
    }

    /** a date cell as text in the canonical patterns: date and time, date only or time only by the cell format */
    static String dateCellText(LocalDateTime time, double raw, String format) {
        String f = format == null ? "" : format.toLowerCase(Locale.ROOT).replaceAll("\"[^\"]*\"", "").replaceAll("\\[[^]]*]", "");
        boolean date = f.contains("y") || f.contains("d");
        boolean clock = f.contains("h") || f.contains("s");
        if (!date && !clock) {
            date = true;
            clock = true;
        }
        if (raw < 1 && clock) date = false;
        if (date && clock) return time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        if (date) return time.toLocalDate().toString();
        return time.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
    }

    static String plain(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return String.valueOf(value);
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    // ---------------------------------------------------------------- formats

    /** a {@link DateTimeFormatter} of the pattern (strict, years without era), null for {@link #ISO} */
    static DateTimeFormatter formatter(String pattern) throws WebEdit.Stop {
        if (pattern == null || pattern.trim().isEmpty() || ISO.equalsIgnoreCase(pattern.trim())) return null;
        StringBuilder converted = new StringBuilder();
        boolean literal = false;
        for (char c : pattern.trim().toCharArray()) {
            if (c == '\'') literal = !literal;
            converted.append(!literal && c == 'y' ? 'u' : c);
        }
        try {
            return DateTimeFormatter.ofPattern(converted.toString(), Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
        } catch (IllegalArgumentException e) {
            throw error(CODE_BAD_FORMAT, "Invalid format " + pattern + ": " + e.getMessage());
        }
    }

    private static DateTimeFormatter detectFormatter(String pattern) {
        try {
            return formatter(pattern);
        } catch (WebEdit.Stop e) {
            return null;
        }
    }

    /** a local date-time in the zone; overlaps take the earlier offset, gaps move forward by the gap (as the CC) */
    static Instant atZone(LocalDateTime time, ZoneId zone) {
        return ZonedDateTime.ofLocal(time, zone, null).toInstant();
    }

    /** an ISO date-time with or without offset, a date-time with a space, or an ISO date (midnight) */
    static Instant parseIso(String text, ZoneId zone) {
        String t = text.trim();
        try {
            return OffsetDateTime.parse(t).toInstant();
        } catch (Exception e) {
            /* next */
        }
        try {
            return ZonedDateTime.parse(t).toInstant();
        } catch (Exception e) {
            /* next */
        }
        try {
            return atZone(LocalDateTime.parse(t.replace(' ', 'T')), zone);
        } catch (Exception e) {
            /* next */
        }
        try {
            return OffsetDateTime.parse(t.replace(' ', 'T')).toInstant();
        } catch (Exception e) {
            /* next */
        }
        return atZone(LocalDate.parse(t).atStartOfDay(), zone);
    }

    /** a time stamp of a date-time column; XLSX date cells are taken as they are */
    static Instant parseDateTime(String text, Object value, DateTimeFormatter format, ZoneId zone) {
        if (value instanceof LocalDateTime) return atZone((LocalDateTime) value, zone);
        String t = text.trim();
        if (t.isEmpty()) throw new DateTimeException("empty");
        if (format == null) return parseIso(t, zone);
        TemporalAccessor parsed = format.parseBest(t, ZonedDateTime::from, OffsetDateTime::from, LocalDateTime::from, LocalDate::from);
        if (parsed instanceof ZonedDateTime) return ((ZonedDateTime) parsed).toInstant();
        if (parsed instanceof OffsetDateTime) return ((OffsetDateTime) parsed).toInstant();
        if (parsed instanceof LocalDateTime) return atZone((LocalDateTime) parsed, zone);
        return atZone(((LocalDate) parsed).atStartOfDay(), zone);
    }

    static LocalDate parseDate(String text, Object value, DateTimeFormatter format) {
        if (value instanceof LocalDateTime) return ((LocalDateTime) value).toLocalDate();
        String t = text.trim();
        if (format == null) return t.length() > 10 ? LocalDate.parse(t.substring(0, 10)) : LocalDate.parse(t);
        return format.parse(t, LocalDate::from);
    }

    static LocalTime parseTime(String text, Object value, DateTimeFormatter format) {
        if (value instanceof LocalDateTime) return ((LocalDateTime) value).toLocalTime();
        String t = text.trim();
        if (format == null) return LocalTime.parse(t);
        return format.parse(t, LocalTime::from);
    }

    /**
     * A number with the separators: spaces and the thousand separator are removed, the decimal separator becomes a
     * dot; XLSX number cells are taken as they are.
     *
     * @throws NumberFormatException if it is not a number
     */
    static double parseNumber(String text, Object value, char decimal, char thousand) {
        if (value instanceof Double) return (Double) value;
        StringBuilder s = new StringBuilder();
        for (char c : text.trim().toCharArray()) {
            if (c == ' ' || c == (char) 0xA0 || c == (char) 0x202F) continue;
            if (thousand != 0 && c == thousand) continue;
            /* a separator that is neither the decimal nor the thousand separator makes the cell invalid */
            if ((c == '.' || c == ',') && c != decimal) throw new NumberFormatException("Not a number");
            s.append(c == decimal ? '.' : c);
        }
        String plain = s.toString();
        if (!PLAIN_NUMBER.matcher(plain).matches()) throw new NumberFormatException("Not a number");
        double d = Double.parseDouble(plain);
        if (Double.isNaN(d) || Double.isInfinite(d)) throw new NumberFormatException("Not a number");
        return d;
    }

    // ---------------------------------------------------------------- detection

    /** the decimal separator voted by the number cells (a dot unless more cells use a comma) */
    static char detectDecimal(List<Record> records) {
        int comma = 0, dot = 0;
        for (Record r : records) {
            for (int i = 0; i < r.cells.size(); i++) {
                if (r.value(i) != null) continue;
                String c = r.cell(i).trim();
                if (COMMA_DECIMAL.matcher(c).matches() || DOT_THOUSANDS_COMMA_DECIMAL.matcher(c).matches()) comma++;
                else if (COMMA_THOUSANDS_DOT_DECIMAL.matcher(c).matches()) dot++;
                else if (DOT_DECIMAL.matcher(c).matches() && !DOT_THOUSANDS.matcher(c).matches()) dot++;
            }
        }
        return comma > dot ? ',' : '.';
    }

    /** the thousand separator seen in number cells with the decimal separator, 0 if none */
    static char detectThousand(List<Record> records, char decimal) {
        for (Record r : records) {
            for (int i = 0; i < r.cells.size(); i++) {
                if (r.value(i) != null) continue;
                String c = r.cell(i).trim();
                if (decimal == ',' && (DOT_THOUSANDS_COMMA_DECIMAL.matcher(c).matches())) return '.';
                if (decimal == '.' && COMMA_THOUSANDS_DOT_DECIMAL.matcher(c).matches()) return ',';
            }
        }
        return 0;
    }

    /** the kind and format of a column from its non-empty cells */
    static String[] detectKind(List<Record> rows, int column, char decimal, char thousand) {
        List<Record> filled = new ArrayList<>();
        for (Record r : rows) {
            if (!r.cell(column).trim().isEmpty()) filled.add(r);
        }
        if (filled.isEmpty()) return new String[]{KIND_EMPTY, null};
        ZoneId utc = ZoneOffset.UTC;
        for (String pattern : DATETIME_FORMATS) {
            DateTimeFormatter f = detectFormatter(pattern);
            if (f == null && !ISO.equals(pattern)) continue;
            if (all(filled, r -> {
                String t = r.cell(column).trim();
                if (r.value(column) instanceof LocalDateTime) return t.length() > 10;
                if (f == null && !t.contains("T")) return false;
                parseDateTime(t, null, f, utc);
                return true;
            })) {
                if (allNative(filled, column)) return new String[]{KIND_DATETIME, XLSX_DATETIME};
                return new String[]{KIND_DATETIME, pattern};
            }
        }
        for (String pattern : DATE_FORMATS) {
            DateTimeFormatter f = detectFormatter(pattern);
            if (all(filled, r -> {
                if (r.value(column) instanceof LocalDateTime) return r.cell(column).trim().length() == 10;
                f.parse(r.cell(column).trim(), LocalDate::from);
                return true;
            })) {
                return new String[]{KIND_DATE, allNative(filled, column) ? XLSX_DATE : pattern};
            }
        }
        for (String pattern : TIME_FORMATS) {
            DateTimeFormatter f = detectFormatter(pattern);
            if (all(filled, r -> {
                if (r.value(column) instanceof LocalDateTime) return r.cell(column).trim().length() == 8;
                f.parse(r.cell(column).trim(), LocalTime::from);
                return true;
            })) {
                return new String[]{KIND_TIME, allNative(filled, column) ? XLSX_TIME : pattern};
            }
        }
        if (all(filled, r -> {
            parseNumber(r.cell(column), r.value(column), decimal, thousand);
            return true;
        })) {
            return new String[]{KIND_NUMBER, null};
        }
        return new String[]{KIND_TEXT, null};
    }

    private interface Check {
        boolean test(Record r) throws Exception;
    }

    private static boolean all(List<Record> rows, Check check) {
        for (Record r : rows) {
            try {
                if (!check.test(r)) return false;
            } catch (Exception e) {
                return false;
            }
        }
        return true;
    }

    private static boolean allNative(List<Record> rows, int column) {
        for (Record r : rows) {
            if (!(r.value(column) instanceof LocalDateTime)) return false;
        }
        return true;
    }

    private static boolean looksLikeData(Record r) {
        for (int i = 0; i < r.cells.size(); i++) {
            if (r.value(i) != null) return true;
            String t = r.cell(i).trim();
            if (t.isEmpty() || !Character.isDigit(t.charAt(0)) && t.charAt(0) != '-' && t.charAt(0) != '+') continue;
            String[] kind = detectKind(Collections.singletonList(r), i, ',', (char) 0);
            if (!KIND_TEXT.equals(kind[0])) return true;
            kind = detectKind(Collections.singletonList(r), i, '.', (char) 0);
            if (!KIND_TEXT.equals(kind[0])) return true;
        }
        return false;
    }

    /** header rows: the rows before the first one with a date, time or number cell and the usual number of fields */
    static int detectHeaderRows(List<Record> records) {
        Map<Integer, Integer> counts = new HashMap<>();
        int limit = Math.min(records.size(), DETECT_ROWS);
        for (int i = 0; i < limit; i++) counts.merge(records.get(i).cells.size(), 1, Integer::sum);
        int mode = 0, modeCount = 0;
        for (Map.Entry<Integer, Integer> e : counts.entrySet()) {
            if (e.getValue() > modeCount) {
                mode = e.getKey();
                modeCount = e.getValue();
            }
        }
        for (int i = 0; i < Math.min(records.size(), 20); i++) {
            Record r = records.get(i);
            if ((r.values != null || r.cells.size() == mode) && looksLikeData(r)) return i;
        }
        return 0;
    }

    // ---------------------------------------------------------------- upload and format

    /** the settings of the format step; null = detect */
    static final class Format {
        String sheet;
        String charset;
        Character delimiter;
        Character quote;
        Integer headerRows;
        Character decimal;
        Character thousand;
    }

    /** the file read with the format, missing settings detected */
    static final class Table {
        final Format format;
        final List<Record> records;
        final List<String> sheets;

        Table(Format format, List<Record> records, List<String> sheets) {
            this.format = format;
            this.records = records;
            this.sheets = sheets;
        }

        List<Record> data() {
            int header = Math.min(format.headerRows, records.size());
            return records.subList(header, records.size());
        }
    }

    static boolean isXlsx(String fileName) {
        return fileName != null && fileName.toLowerCase(Locale.ROOT).endsWith(".xlsx");
    }

    static boolean isCsv(String fileName) {
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        return lower.endsWith(".csv") || lower.endsWith(".txt");
    }

    static Table read(Upload upload, Format given) throws WebEdit.Stop {
        Format format = new Format();
        List<Record> records;
        List<String> sheets = null;
        if (upload.xlsx) {
            sheets = sheets(upload.content);
            format.sheet = given.sheet != null && !given.sheet.isEmpty() ? given.sheet : sheets.isEmpty() ? null : sheets.get(0);
            records = readXlsx(upload.content, format.sheet);
        } else {
            format.charset = given.charset != null && !given.charset.trim().isEmpty() ? given.charset.trim() : detectCharset(upload.content);
            String text = decode(upload.content, format.charset);
            format.quote = given.quote != null ? given.quote : detectQuote(text);
            format.delimiter = given.delimiter != null ? given.delimiter : detectDelimiter(text, format.quote);
            if (format.delimiter == 0) throw error(CODE_BAD_FORMAT, "delimiter missing");
            if (format.delimiter.equals(format.quote)) throw error(CODE_BAD_FORMAT, "delimiter and quote must differ");
            records = readCsv(text, format.delimiter, format.quote, 0);
        }
        if (given.headerRows != null && given.headerRows < 0) throw error(CODE_BAD_FORMAT, "headerRows must not be negative");
        format.headerRows = given.headerRows != null ? given.headerRows : detectHeaderRows(records);
        List<Record> sample = records.subList(Math.min(format.headerRows, records.size()), Math.min(records.size(), format.headerRows + DETECT_ROWS));
        format.decimal = given.decimal != null ? given.decimal : detectDecimal(sample);
        format.thousand = given.thousand != null ? given.thousand : given.decimal != null ? Character.valueOf((char) 0) : detectThousand(sample, format.decimal);
        if (format.thousand != 0 && format.thousand.equals(format.decimal)) throw error(CODE_BAD_FORMAT, "thousandSeparator equals decimalSeparator");
        return new Table(format, records, sheets);
    }

    /** {@code {token?, fileName, sheets?, detected: {…, columns}, rows, totalRows}} of a read file */
    static Map<String, Object> describe(Upload upload, Table table, boolean withToken) {
        Format f = table.format;
        List<Record> data = table.data();
        List<Record> sample = data.subList(0, Math.min(data.size(), DETECT_ROWS));
        int width = 0;
        for (Record r : table.records.subList(0, Math.min(table.records.size(), f.headerRows + DETECT_ROWS))) width = Math.max(width, r.cells.size());
        Record header = f.headerRows > 0 && f.headerRows <= table.records.size() ? table.records.get(f.headerRows - 1) : null;
        List<Map<String, Object>> columns = new ArrayList<>();
        for (int c = 0; c < width; c++) {
            String[] kind = detectKind(sample, c, f.decimal, f.thousand);
            Map<String, Object> column = new LinkedHashMap<>();
            column.put("index", c);
            String h = header != null ? header.cell(c).trim() : null;
            column.put("header", h == null || h.isEmpty() ? null : h);
            column.put("kind", kind[0]);
            column.put("format", kind[1]);
            columns.add(column);
        }
        Map<String, Object> detected = new LinkedHashMap<>();
        detected.put("charset", f.charset);
        detected.put("delimiter", f.delimiter != null ? characterText(f.delimiter) : null);
        detected.put("quote", f.quote != null ? characterText(f.quote) : null);
        detected.put("headerRows", f.headerRows);
        detected.put("decimalSeparator", String.valueOf(f.decimal));
        detected.put("thousandSeparator", f.thousand != 0 ? String.valueOf(f.thousand) : null);
        detected.put("columns", columns);
        List<List<String>> rows = new ArrayList<>();
        for (Record r : data.subList(0, Math.min(data.size(), PREVIEW_ROWS))) {
            List<String> cells = new ArrayList<>(r.cells);
            while (cells.size() < width) cells.add("");
            rows.add(cells);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        if (withToken) result.put("token", upload.token);
        result.put("fileName", upload.fileName);
        result.put("sheets", table.sheets);
        result.put("detected", detected);
        result.put("rows", rows);
        result.put("totalRows", data.size());
        return result;
    }

    /** {@code POST import/files}: keeps the file for the user and answers the detected format with the first rows */
    static WebEdit.Reply upload(WebObjects.Ctx ctx, Store store, String fileName, byte[] content) throws Exception {
        String name = fileName == null || fileName.trim().isEmpty() ? "import.csv" : fileName.trim();
        if (content == null || content.length == 0) throw WebEdit.Stop.badRequest("Empty file");
        if (content.length > MAX_FILE_BYTES) throw WebAdmin.stop(413, CODE_TOO_LARGE, "The file is larger than 20 MB");
        boolean xlsx = isXlsx(name);
        if (!xlsx && !isCsv(name)) throw error(CODE_BAD_FORMAT, "Only .csv, .txt and .xlsx files can be imported");
        if (xlsx && (content.length < 2 || content[0] != 'P' || content[1] != 'K')) throw error(CODE_BAD_FORMAT, "Not an XLSX file");
        Upload probe = new Upload(null, ctx.env.userId(), name, content, xlsx, 0);
        Table table = read(probe, new Format());
        Upload upload = store.put(ctx.env.userId(), name, content, xlsx);
        return WebEdit.Reply.ok(describe(upload, table, true));
    }

    /** {@code POST import/parse} {@code {token, sheet?, charset?, delimiter?, quote?, headerRows?, decimalSeparator?}} */
    static Map<String, Object> reparse(WebObjects.Ctx ctx, Store store, String body) throws Exception {
        JsonNode json = WebEdit.body(body);
        Upload upload = store.get(ctx.env.userId(), WebObjects.text(json.get("token")));
        Format format = format(json, false);
        return describe(upload, read(upload, format), true);
    }

    private static Format format(JsonNode json, boolean required) throws WebEdit.Stop {
        Format f = new Format();
        f.sheet = WebObjects.text(json.get("sheet"));
        f.charset = WebObjects.text(json.get("charset"));
        if (json.has("delimiter") && !json.get("delimiter").isNull()) f.delimiter = character(json.get("delimiter").asText(), "delimiter", false);
        if (json.has("quote") && !json.get("quote").isNull()) f.quote = character(json.get("quote").asText(), "quote", true);
        JsonNode header = json.get("headerRows");
        if (header != null && !header.isNull()) {
            if (!header.canConvertToInt()) throw error(CODE_BAD_FORMAT, "headerRows must be a number");
            f.headerRows = header.asInt();
        } else if (required) {
            f.headerRows = 0;
        }
        String decimal = WebObjects.text(json.get("decimalSeparator"));
        if (decimal != null && !decimal.isEmpty()) {
            if (!".".equals(decimal) && !",".equals(decimal)) throw error(CODE_BAD_FORMAT, "decimalSeparator must be \".\" or \",\"");
            f.decimal = decimal.charAt(0);
        } else if (required) {
            f.decimal = '.';
        }
        String thousand = WebObjects.text(json.get("thousandSeparator"));
        if (thousand != null) {
            if (thousand.length() > 1) throw error(CODE_BAD_FORMAT, "thousandSeparator must be one character");
            f.thousand = thousand.isEmpty() ? (char) 0 : thousand.charAt(0);
        } else if (required) {
            f.thousand = (char) 0;
        }
        return f;
    }

    // ---------------------------------------------------------------- preview and import

    /** one value column with its target attribute */
    static final class Column {
        final int index;
        final JsonObject object;
        final String attribute;
        final JsonType type;
        final boolean allowed;

        Column(int index, JsonObject object, String attribute, JsonType type, boolean allowed) {
            this.index = index;
            this.object = object;
            this.attribute = attribute;
            this.type = type;
            this.allowed = allowed;
        }

        boolean numeric() {
            return type.getPrimitiveType() != JEVisConstants.PrimitiveType.STRING;
        }
    }

    /** one time stamp column */
    static final class Stamp {
        final int column;
        final String pattern;
        final DateTimeFormatter format;

        Stamp(int column, String pattern, DateTimeFormatter format) {
            this.column = column;
            this.pattern = pattern;
            this.format = format;
        }
    }

    /** the body of preview and import */
    static final class Request {
        Upload upload;
        Table table;
        ZoneId zone;
        Stamp dateTime, date, time;
        final List<Column> columns = new ArrayList<>();
        boolean overwrite;
        boolean recalculate;
        String note;
        /** R11: reason of overwritten conflicts (one for the whole import) */
        String reason;
        /** R11: the plausibility warnings are confirmed */
        boolean confirmWarnings;
        /** R11: language of the warning texts */
        String language;
    }

    private static Stamp stamp(JsonNode node, String field) throws WebEdit.Stop {
        if (node == null || !node.isObject()) throw error(CODE_NO_TIMESTAMP, "timestamp." + field + " missing");
        JsonNode column = node.get("column");
        if (column == null || !column.canConvertToInt() || column.asInt() < 0) throw error(CODE_NO_TIMESTAMP, "timestamp." + field + ".column missing");
        String pattern = WebObjects.text(node.get("format"));
        if (pattern == null || pattern.trim().isEmpty()) pattern = ISO;
        return new Stamp(column.asInt(), pattern.trim(), formatter(pattern));
    }

    static Request request(WebObjects.Ctx ctx, Store store, String body) throws Exception {
        WebObjects.Env env = ctx.env;
        JsonNode json = WebEdit.body(body);
        Request request = new Request();
        request.upload = store.get(env.userId(), WebObjects.text(json.get("token")));
        request.table = read(request.upload, format(json, true));
        String zone = WebObjects.text(json.get("timezone"));
        try {
            request.zone = zone == null || zone.trim().isEmpty() ? ZoneId.systemDefault() : ZoneId.of(zone.trim());
        } catch (Exception e) {
            throw error(CODE_BAD_FORMAT, "Unknown time zone " + zone);
        }
        JsonNode timestamp = json.get("timestamp");
        if (timestamp == null || !timestamp.isObject()) throw error(CODE_NO_TIMESTAMP, "timestamp missing");
        if (timestamp.hasNonNull("dateTime")) {
            request.dateTime = stamp(timestamp.get("dateTime"), "dateTime");
        } else if (timestamp.hasNonNull("date") || timestamp.hasNonNull("time")) {
            request.date = stamp(timestamp.get("date"), "date");
            request.time = stamp(timestamp.get("time"), "time");
        } else {
            throw error(CODE_NO_TIMESTAMP, "timestamp needs dateTime or date and time");
        }
        Set<Integer> stampColumns = new HashSet<>();
        for (Stamp s : Arrays.asList(request.dateTime, request.date, request.time)) {
            if (s != null) stampColumns.add(s.column);
        }

        JsonNode columns = json.get("columns");
        if (columns == null || !columns.isArray() || columns.size() == 0) throw error(CODE_NO_TARGET, "No value column with a target");
        if (columns.size() > MAX_COLUMNS) throw error(CODE_TOO_LARGE, "At most " + MAX_COLUMNS + " value columns");
        Set<Integer> used = new HashSet<>();
        Set<String> targets = new HashSet<>();
        for (JsonNode c : columns) {
            JsonNode index = c.get("column");
            if (index == null || !index.canConvertToInt() || index.asInt() < 0) throw error(CODE_NO_TARGET, "column missing");
            int column = index.asInt();
            if (stampColumns.contains(column)) throw error(CODE_NO_TARGET, "Column " + (column + 1) + " is the time stamp");
            if (!used.add(column)) throw error(CODE_NO_TARGET, "Column " + (column + 1) + " is used twice");
            List<WebObjects.Target> parsed = WebObjects.parseTargets(WebObjects.text(c.get("target")));
            if (parsed == null || parsed.size() != 1) throw error(CODE_NO_TARGET, "Column " + (column + 1) + ": target must be \"<id>:<attribute>\"");
            WebObjects.Target t = parsed.get(0);
            JsonObject object = WebObjects.readable(env, t.id);
            if (object == null) throw error(CODE_NO_TARGET, "Column " + (column + 1) + ": target " + t.id + " not found or not readable");
            String attribute = t.attribute != null ? t.attribute : WebObjects.ATTRIBUTE_VALUE;
            JsonType type = ctx.type(object.getJevisClass(), attribute);
            if (type == null) throw error(CODE_NO_TARGET, "Column " + (column + 1) + ": " + object.getName() + " has no attribute " + attribute);
            int primitive = type.getPrimitiveType();
            if (primitive != JEVisConstants.PrimitiveType.DOUBLE && primitive != JEVisConstants.PrimitiveType.LONG
                    && primitive != JEVisConstants.PrimitiveType.STRING) {
                throw error(CODE_NO_TARGET, "Column " + (column + 1) + ": " + attribute + " is not a number or text attribute");
            }
            if (!targets.add(object.getId() + ":" + attribute)) throw error(CODE_NO_TARGET, "The target " + object.getId() + ":" + attribute + " is used twice");
            request.columns.add(new Column(column, object, attribute, type, env.canWrite(object)));
        }
        String conflict = WebObjects.text(json.get("conflict"));
        if (conflict != null && !conflict.isEmpty() && !"keep".equals(conflict) && !"overwrite".equals(conflict)) {
            throw WebEdit.Stop.badRequest("conflict must be keep or overwrite");
        }
        request.overwrite = "overwrite".equals(conflict);
        request.recalculate = WebEdit.optionalBool(json, "recalculate");
        request.reason = WebEdit.reason(json, "reason");
        request.confirmWarnings = WebEdit.optionalBool(json, "confirmWarnings");
        request.language = ctx.lang;
        String note = WebObjects.text(json.get("note"));
        request.note = note == null || note.trim().isEmpty() ? null : note.trim();
        return request;
    }

    /** the parsed values per value column (by time stamp) with the errors */
    static final class Parsed {
        final List<TreeMap<Long, String>> values = new ArrayList<>();
        final int[] errorCount;
        final List<Map<String, Object>> errors = new ArrayList<>();
        final List<Map<String, Object>> samples = new ArrayList<>();
        int skippedLines;
        long total;

        Parsed(int columns) {
            errorCount = new int[columns];
            for (int i = 0; i < columns; i++) values.add(new TreeMap<>());
        }

        void error(int line, int column, String message) {
            if (errors.size() < MAX_ERRORS) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("line", line);
                e.put("column", column);
                e.put("message", message);
                errors.add(e);
            }
        }
    }

    static Instant timestamp(Request request, Record r) {
        if (request.dateTime != null) {
            Stamp s = request.dateTime;
            return parseDateTime(r.cell(s.column), r.value(s.column), s.format, request.zone);
        }
        LocalDate date = parseDate(r.cell(request.date.column), r.value(request.date.column), request.date.format);
        LocalTime time = parseTime(r.cell(request.time.column), r.value(request.time.column), request.time.format);
        return atZone(LocalDateTime.of(date, time), request.zone);
    }

    private static String iso(long millis, ZoneId zone) {
        return WebEdit.iso(millis, DateTimeZone.forID(zone.getId()));
    }

    /** parses all data lines; more than {@link #MAX_VALUES} values give {@code 422 TOO_LARGE} */
    static Parsed parse(Request request) throws WebEdit.Stop {
        Format f = request.table.format;
        Parsed parsed = new Parsed(request.columns.size());
        for (Record r : request.table.data()) {
            Instant ts;
            try {
                ts = timestamp(request, r);
            } catch (Exception e) {
                parsed.skippedLines++;
                int column = request.dateTime != null ? request.dateTime.column : request.date.column;
                parsed.error(r.line, column, "Invalid time stamp \"" + stampText(request, r) + "\"");
                continue;
            }
            long millis = ts.toEpochMilli();
            List<Object> lineValues = new ArrayList<>();
            for (int i = 0; i < request.columns.size(); i++) {
                Column c = request.columns.get(i);
                String text = r.cell(c.index).trim();
                Object value = r.value(c.index);
                if (text.isEmpty() && value == null) {
                    lineValues.add(null);
                    continue;
                }
                try {
                    String stored;
                    Object shown;
                    if (!c.numeric()) {
                        stored = text;
                        shown = text;
                    } else {
                        double d = parseNumber(text, value, f.decimal, f.thousand);
                        if (c.type.getPrimitiveType() == JEVisConstants.PrimitiveType.LONG) {
                            if (d != Math.rint(d) || Math.abs(d) > 9.0e15) throw new NumberFormatException("Not an integer");
                            stored = String.valueOf((long) d);
                        } else {
                            stored = plain(d);
                        }
                        shown = d;
                    }
                    if (parsed.values.get(i).put(millis, stored) == null) parsed.total++;
                    lineValues.add(shown);
                    if (parsed.total > maxValues) throw error(CODE_TOO_LARGE, "More than " + maxValues + " values, please split the file");
                } catch (NumberFormatException e) {
                    parsed.errorCount[i]++;
                    parsed.error(r.line, c.index, e.getMessage() + " \"" + text + "\"");
                    lineValues.add(null);
                }
            }
            if (parsed.samples.size() < MAX_SAMPLES) {
                Map<String, Object> sample = new LinkedHashMap<>();
                sample.put("line", r.line);
                sample.put("timestamp", iso(millis, request.zone));
                sample.put("values", lineValues);
                parsed.samples.add(sample);
            }
        }
        return parsed;
    }

    private static String stampText(Request request, Record r) {
        if (request.dateTime != null) return r.cell(request.dateTime.column).trim();
        return (r.cell(request.date.column).trim() + " " + r.cell(request.time.column).trim()).trim();
    }

    private static Map<String, Object> target(WebObjects.Ctx ctx, Column c) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", c.object.getId());
        json.put("attribute", c.attribute);
        json.put("name", WebObjects.localName(c.object, ctx.lang));
        json.put("path", WebDataSettings.pathNames(ctx, c.object.getId()));
        json.put("unit", WebDataSources.unitLabel(ctx.env, c.object.getId(), c.attribute));
        return json;
    }

    /** the time stamps of the parsed values that already have a value in the target attribute */
    private static Set<Long> existing(WebObjects.Ctx ctx, Column c, TreeMap<Long, String> values) throws Exception {
        if (values.isEmpty()) return new HashSet<>();
        Set<Long> stored = ctx.env.timestamps(c.object.getId(), c.attribute,
                new DateTime(values.firstKey(), DateTimeZone.UTC), new DateTime(values.lastKey(), DateTimeZone.UTC));
        Set<Long> result = new HashSet<>();
        for (Long ts : stored) {
            if (values.containsKey(ts)) result.add(ts);
        }
        return result;
    }

    /**
     * {@code POST import/preview} → {@code {rows: [{column, target: {id, attribute, name, path, unit}, values, first,
     * last, conflicts, errors, allowed, reason}], skippedLines, errors, samples}}.
     */
    static Map<String, Object> preview(WebObjects.Ctx ctx, Store store, String body) throws Exception {
        Request request = request(ctx, store, body);
        Parsed parsed = parse(request);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < request.columns.size(); i++) {
            Column c = request.columns.get(i);
            TreeMap<Long, String> values = parsed.values.get(i);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("column", c.index);
            row.put("target", target(ctx, c));
            row.put("values", values.size());
            row.put("first", values.isEmpty() ? null : iso(values.firstKey(), request.zone));
            row.put("last", values.isEmpty() ? null : iso(values.lastKey(), request.zone));
            Set<Long> conflicts = existing(ctx, c, values);
            row.put("conflicts", conflicts.size());
            row.put("errors", parsed.errorCount[i]);
            List<SamplePlausibility.Warning> warnings = c.allowed ? warnings(ctx, request, c, values, conflicts)
                    : Collections.emptyList();
            row.put("warnings", warnings.size());
            row.put("firstWarnings", warningsJson(warnings, request.zone));
            row.put("allowed", c.allowed);
            row.put("reason", c.allowed ? null : WebDataSettings.REASON_NO_RIGHT);
            rows.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows);
        result.put("skippedLines", parsed.skippedLines);
        result.put("errors", parsed.errors);
        result.put("samples", parsed.samples);
        return result;
    }

    /** the account of the caller for the sample note ("CSV Import by …", as the CC) */
    static String account(WebObjects.Env env) {
        JsonObject user = env.object(env.userId());
        return user != null && user.getName() != null ? user.getName() : String.valueOf(env.userId());
    }

    /**
     * {@code POST import} → {@code {rows: [{column, target, written, kept, failed, allowed, reason}], dependents:
     * {rows, samples}|null}}: writes the values per target in chunks of {@link #CHUNK}; "keep" leaves existing values.
     */
    static WebEdit.Reply apply(WebObjects.Ctx ctx, Store store, String body) throws Exception {
        WebObjects.Env env = ctx.env;
        WebObjects.requireInteractive(env);
        Request request = request(ctx, store, body);
        Parsed parsed = parse(request);
        String note = "CSV Import by " + account(env) + (request.note != null ? "; " + request.note : "");
        DateTimeZone zone = DateTimeZone.forID(request.zone.getId());

        /* R11: plausibility warnings need confirmWarnings, overwritten conflicts a reason */
        boolean overwritesConflicts = false;
        List<Map<String, Object>> warningRows = new ArrayList<>();
        for (int i = 0; i < request.columns.size(); i++) {
            Column c = request.columns.get(i);
            if (!c.allowed) continue;
            Set<Long> conflicts = existing(ctx, c, parsed.values.get(i));
            if (request.overwrite && !conflicts.isEmpty()) overwritesConflicts = true;
            List<SamplePlausibility.Warning> warnings = warnings(ctx, request, c, parsed.values.get(i), conflicts);
            if (warnings.isEmpty()) continue;
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("column", c.index);
            w.put("target", target(ctx, c));
            w.put("count", warnings.size());
            w.put("first", warningsJson(warnings, request.zone));
            warningRows.add(w);
        }
        if (!warningRows.isEmpty() && !request.confirmWarnings) {
            Map<String, Object> conflict = new LinkedHashMap<>();
            conflict.put("warnings", warningRows);
            if (overwritesConflicts) conflict.put("reasonRequired", true);
            return WebEdit.Reply.conflict(conflict);
        }
        if (overwritesConflicts && request.reason == null) return WebEdit.Reply.reasonRequired();
        env.correction(request.reason, SampleHistory.SOURCE_IMPORT);
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<Long, Long> firstWritten = new LinkedHashMap<>();
        for (int i = 0; i < request.columns.size(); i++) {
            Column c = request.columns.get(i);
            TreeMap<Long, String> values = parsed.values.get(i);
            int written = 0, kept = 0, failed = 0;
            if (c.allowed) {
                Set<Long> existing = request.overwrite ? Collections.emptySet() : existing(ctx, c, values);
                List<JsonSample> samples = new ArrayList<>();
                Long first = null;
                for (Map.Entry<Long, String> e : values.entrySet()) {
                    if (existing.contains(e.getKey())) {
                        kept++;
                        continue;
                    }
                    samples.add(WebEdit.sample(new DateTime(e.getKey(), zone), e.getValue(), note));
                }
                for (int from = 0; from < samples.size(); from += CHUNK) {
                    List<JsonSample> chunk = new ArrayList<>(samples.subList(from, Math.min(samples.size(), from + CHUNK)));
                    try {
                        env.writeSamples(c.object.getId(), c.attribute, c.type.getPrimitiveType(), chunk);
                        written += chunk.size();
                        long chunkFirst = JsonFactory.sampleDTF.parseDateTime(chunk.get(0).getTs()).getMillis();
                        if (first == null || chunkFirst < first) first = chunkFirst;
                    } catch (Exception e) {
                        failed += chunk.size();
                    }
                }
                env.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(c.object.getId(), c.attribute, written, LOG_IMPORT));
                if (first != null) firstWritten.merge(c.object.getId(), first, Math::min);
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("column", c.index);
            row.put("target", target(ctx, c));
            row.put("written", written);
            row.put("kept", kept);
            row.put("failed", failed);
            row.put("allowed", c.allowed);
            row.put("reason", c.allowed ? null : WebDataSettings.REASON_NO_RIGHT);
            rows.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows);
        result.put("dependents", request.recalculate ? resetDependents(ctx, request, firstWritten) : null);
        return WebEdit.Reply.ok(result);
    }

    // ---------------------------------------------------------------- R11 plausibility

    static final int MAX_WARNINGS_SHOWN = 5;
    static final String ATTRIBUTE_DIFFERENTIAL = "Conversion to Differential";
    static final String ATTRIBUTE_LIMITS_ENABLED = "Limits Enabled";
    static final String ATTRIBUTE_LIMITS = "Limits Configuration";

    /**
     * R11: the plausibility warnings of the values a column writes (without the kept conflicts), like the manual
     * entry: only the "Value" of raw number rows; counters (clean data child, or base data, with "Conversion to
     * Differential") are compared with the reading before, the limits of "Stufe 1" of the clean data count when
     * "Limits Enabled" is not switched off.
     */
    static List<SamplePlausibility.Warning> warnings(WebObjects.Ctx ctx, Request request, Column c,
                                                     TreeMap<Long, String> values, Set<Long> conflicts) {
        try {
            WebObjects.Env env = ctx.env;
            if (!c.numeric() || values.isEmpty() || !WebObjects.ATTRIBUTE_VALUE.equals(c.attribute)
                    || !SampleHistory.isRawClass(c.object.getJevisClass(), env.classes())) {
                return Collections.emptyList();
            }
            JsonObject clean = cleanChild(ctx, c.object);
            JsonObject differential = clean != null ? clean
                    : ResourceWebEditValues.CLASS_BASE_DATA.equals(c.object.getJevisClass()) ? c.object : null;
            boolean counter = differential != null && "true".equalsIgnoreCase(latest(env, differential.getId(), ATTRIBUTE_DIFFERENTIAL));
            Double min = null, max = null;
            if (clean != null) {
                String enabled = latest(env, clean.getId(), ATTRIBUTE_LIMITS_ENABLED);
                if (enabled == null || "true".equalsIgnoreCase(enabled.trim()) || "1".equals(enabled.trim())) {
                    JsonSample limitsSample = new JsonSample();
                    limitsSample.setValue(latest(env, clean.getId(), ATTRIBUTE_LIMITS));
                    org.jevis.commons.json.JsonLimitsConfig limits = ResourceWebEditValues.firstLimits(limitsSample);
                    if (limits != null) {
                        min = ResourceWebEditValues.parseDouble(limits.getMin());
                        max = ResourceWebEditValues.parseDouble(limits.getMax());
                    }
                }
            }
            if (!counter && min == null && max == null) return Collections.emptyList();
            TreeMap<Long, Double> numbers = new TreeMap<>();
            for (Map.Entry<Long, String> e : values.entrySet()) {
                if (!request.overwrite && conflicts.contains(e.getKey())) continue;
                Double d = ResourceWebEditValues.parseDouble(e.getValue());
                if (d != null) numbers.put(e.getKey(), d);
            }
            if (numbers.isEmpty()) return Collections.emptyList();
            Double previous = null;
            if (counter) {
                long first = numbers.firstKey();
                List<JsonSample> before = env.samples(c.object.getId(), c.attribute,
                        new DateTime(first, DateTimeZone.UTC).minusDays(366), new DateTime(first - 1, DateTimeZone.UTC), 100_000);
                if (before != null && !before.isEmpty()) {
                    previous = ResourceWebEditValues.parseDouble(before.get(before.size() - 1).getValue());
                }
            }
            return SamplePlausibility.check(numbers, previous, counter, min, max, request.language);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /** the first (lowest id) Clean Data (or heir) child of the row outside the recycle bin, null if none */
    private static JsonObject cleanChild(WebObjects.Ctx ctx, JsonObject row) {
        Set<String> classes = new HashSet<>(ctx.heirs(WebObjects.CLASS_CLEAN_DATA));
        classes.add(WebObjects.CLASS_CLEAN_DATA);
        JsonObject clean = null;
        for (Long id : ctx.env.children(row.getId())) {
            JsonObject child = ctx.env.object(id);
            if (child == null || WebAdmin.deleted(child) || !classes.contains(child.getJevisClass())) continue;
            if (clean == null || child.getId() < clean.getId()) clean = child;
        }
        return clean;
    }

    private static String latest(WebObjects.Env env, long id, String attribute) throws Exception {
        List<JsonSample> latest = env.latestSamples(id, attribute, 1);
        return latest != null && !latest.isEmpty() ? latest.get(0).getValue() : null;
    }

    /** the first {@value #MAX_WARNINGS_SHOWN} warnings as {@code [{timestamp, value, code, text}]} */
    static List<Map<String, Object>> warningsJson(List<SamplePlausibility.Warning> warnings, ZoneId zone) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (SamplePlausibility.Warning w : warnings) {
            if (result.size() >= MAX_WARNINGS_SHOWN) break;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("timestamp", iso(w.timestamp, zone));
            json.put("value", w.value);
            json.put("code", w.code);
            json.put("text", w.text);
            result.add(json);
        }
        return result;
    }

    /**
     * Resets the derived dependents of the written targets from the first written time stamp on (write right on each,
     * end of the chain first); targets of this import are left alone.
     */
    static Map<String, Object> resetDependents(WebObjects.Ctx ctx, Request request, Map<Long, Long> firstWritten) throws Exception {
        long rows = 0, samples = 0, skipped = 0;
        if (!firstWritten.isEmpty()) {
            WebDerived.Model model = WebDerived.model(WebDerived.graph(ctx.env));
            Set<Long> targets = new HashSet<>();
            for (Column c : request.columns) targets.add(c.object.getId());
            Map<Long, Long> from = new LinkedHashMap<>();
            for (Map.Entry<Long, Long> e : firstWritten.entrySet()) {
                for (Long dependent : model.derivedDependents(Collections.singletonList(e.getKey()))) {
                    if (!targets.contains(dependent)) from.merge(dependent, e.getValue(), Math::min);
                }
            }
            DateTimeZone zone = DateTimeZone.forID(request.zone.getId());
            for (Long id : model.deleteOrder(new ArrayList<>(from.keySet()))) {
                JsonObject row = WebObjects.readable(ctx.env, id);
                DateTime start = new DateTime(from.get(id), zone);
                if (row == null || !WebObjects.canReset(ctx.env, row)) {
                    if (ctx.env.stats(id, WebObjects.ATTRIBUTE_VALUE, start, null).count > 0) skipped++;
                    continue;
                }
                samples += WebDataSettings.resetRow(ctx, row, start, LOG_IMPORT_RESET);
                rows++;
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows);
        result.put("samples", samples);
        result.put("skipped", skipped);
        return result;
    }
}
