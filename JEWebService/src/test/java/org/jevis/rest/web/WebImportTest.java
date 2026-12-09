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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jevis.api.JEVisConstants.ClassRelationship;
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

import static org.jevis.rest.web.WebDataSourcesTest.list;
import static org.jevis.rest.web.WebDataSourcesTest.map;
import static org.jevis.rest.web.WebObjectsTest.*;
import static org.junit.Assert.*;

/** E10.4 CSV/XLSX import: parsing, detection, preview, conflicts, limits and tokens; neutral test data. */
public class WebImportTest {

    static final long ROOT = 1, ORG = 10, DATA_DIR = 11, ROW_A = 20, CLEAN_A = 21, ROW_B = 22, COUNTER = 23, TEXT = 24, HIDDEN = 25;
    static final long ME = 100;
    static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");
    static final ObjectMapper MAPPER = new ObjectMapper();

    static final String SEMICOLON = "Zeitstempel;Zähler A;Zähler B\n"
            + "01.12.2026 00:00;1,5;1.234,5\n"
            + "01.12.2026 00:15;2,5;2.000,25\n"
            + "01.12.2026 00:30;;3,0\n";

    private WebObjectsTest.Fake env;
    private WebObjects.Ctx ctx;
    private long[] clock;
    private WebImport.Store store;

    @Before
    public void setUp() {
        env = new WebObjectsTest.Fake();
        cls(env, "System", false);
        cls(env, "Directory", false);
        cls(env, "Organization", false);
        cls(env, "Data Directory", false);
        cls(env, "User", false);
        cls(env, "Data", false,
                type("Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Data", "Period", PrimitiveType.STRING, "Period", 1),
                type("Data", "Photo", PrimitiveType.FILE, "File Selector", 2));
        cls(env, "Clean Data", false,
                type("Clean Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Clean Data", "Period", PrimitiveType.STRING, "Period", 1));
        cls(env, "Counter", false, type("Counter", "Value", PrimitiveType.LONG, null, 0));
        cls(env, "String Data", false, type("String Data", "Value", PrimitiveType.STRING, "Text", 0));
        classRel(env, "Data Directory", "Directory", ClassRelationship.INHERIT);
        classRel(env, "Clean Data", "Data", ClassRelationship.INHERIT);
        classRel(env, "Clean Data", "Data", ClassRelationship.OK_PARENT);

        env.add(ROOT, "System", "System", null);
        env.add(ORG, "Musterwerk", "Organization", ROOT);
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        env.add(ROW_A, "Zähler A", "Data", DATA_DIR);
        env.add(CLEAN_A, "Zähler A bereinigt", "Clean Data", ROW_A);
        env.add(ROW_B, "Zähler B", "Data", DATA_DIR);
        env.add(COUNTER, "Impulse", "Counter", DATA_DIR);
        env.add(TEXT, "Status", "String Data", DATA_DIR);
        env.add(HIDDEN, "Fremd", "Data", ORG);
        env.add(ME, "import.test", "User", ORG);
        for (JsonObject object : new ArrayList<>(env.objects.values())) env.rights(object.getId(), true, true, true, true);
        env.unreadable.add(HIDDEN);
        env.unreadable.add(ROOT);

        env.sample(ROW_A, "Value", new DateTime(2026, 12, 1, 0, 15, BERLIN), "9");
        for (int i = 0; i < 5; i++) env.sample(CLEAN_A, "Value", new DateTime(2026, 11, 30, 23, 0, BERLIN).plusMinutes(15 * i), "1");

        ctx = new WebObjects.Ctx(env, "de");
        clock = new long[]{1_000_000L};
        store = new WebImport.Store(() -> clock[0]);
    }

    @After
    public void tearDown() {
        WebImport.maxValues = WebImport.MAX_VALUES;
    }

    // ---------------------------------------------------------------- helpers

    Map<String, Object> upload(String name, byte[] content) throws Exception {
        WebEdit.Reply reply = WebImport.upload(ctx, store, name, content);
        assertEquals(200, reply.status);
        return map(reply.body);
    }

    Map<String, Object> upload(String name, String content) throws Exception {
        return upload(name, content.getBytes(StandardCharsets.UTF_8));
    }

    static Map<String, Object> column(int column, long id) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("column", column);
        c.put("target", id + ":Value");
        return c;
    }

    static Map<String, Object> stamp(int column, String format) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("column", column);
        s.put("format", format);
        return s;
    }

    /** the body of preview and import for a semicolon file with a date-time column 0 */
    static Map<String, Object> body(String token, String decimal, String thousand, String format, Object... columns) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", token);
        body.put("delimiter", ";");
        body.put("quote", "\"");
        body.put("headerRows", 1);
        body.put("decimalSeparator", decimal);
        if (thousand != null) body.put("thousandSeparator", thousand);
        body.put("timezone", "Europe/Berlin");
        body.put("timestamp", Collections.singletonMap("dateTime", stamp(0, format)));
        body.put("columns", Arrays.asList(columns));
        body.put("conflict", "keep");
        body.put("recalculate", false);
        return body;
    }

    static String json(Map<String, Object> body) throws Exception {
        return MAPPER.writeValueAsString(body);
    }

    Map<String, Object> preview(Map<String, Object> body) throws Exception {
        return WebImport.preview(ctx, store, json(body));
    }

    Map<String, Object> importValues(Map<String, Object> body) throws Exception {
        WebEdit.Reply reply = WebImport.apply(ctx, store, json(body));
        assertEquals(200, reply.status);
        return map(reply.body);
    }

    static String token(Map<String, Object> upload) {
        return (String) upload.get("token");
    }

    JsonSample sampleAt(long id, DateTime ts) {
        TreeMap<Long, JsonSample> samples = env.samples.get(id + ":Value");
        return samples != null ? samples.get(ts.getMillis()) : null;
    }

    // ---------------------------------------------------------------- CSV parsing and detection

    @Test
    public void csvRecordsWithQuotesAndLineBreaks() {
        String text = "a;\"b;c\";\"d \"\"x\"\"\"\r\n\r\n1;\"zwei\nZeilen\";3\n4;5;6";
        List<WebImport.Record> records = WebImport.readCsv(text, ';', '"', 0);
        assertEquals(3, records.size());
        assertEquals(Arrays.asList("a", "b;c", "d \"x\""), records.get(0).cells);
        assertEquals(1, records.get(0).line);
        assertEquals(Arrays.asList("1", "zwei\nZeilen", "3"), records.get(1).cells);
        assertEquals(3, records.get(1).line);
        assertEquals(Arrays.asList("4", "5", "6"), records.get(2).cells);
        assertEquals(5, records.get(2).line);
        /* without quote character the quotes stay */
        assertEquals("\"b", WebImport.readCsv("a;\"b;c\"", ';', (char) 0, 0).get(0).cells.get(1));
    }

    @Test
    public void detectsSemicolonCommaDecimalAndThousands() throws Exception {
        Map<String, Object> answer = upload("werte.csv", SEMICOLON);
        assertNotNull(token(answer));
        assertEquals("werte.csv", answer.get("fileName"));
        assertNull(answer.get("sheets"));
        Map<String, Object> detected = map(answer.get("detected"));
        assertEquals("UTF-8", detected.get("charset"));
        assertEquals(";", detected.get("delimiter"));
        assertEquals("\"", detected.get("quote"));
        assertEquals(1, detected.get("headerRows"));
        assertEquals(",", detected.get("decimalSeparator"));
        assertEquals(".", detected.get("thousandSeparator"));
        List<Map<String, Object>> columns = list(detected.get("columns"));
        assertEquals(3, columns.size());
        assertEquals("Zeitstempel", columns.get(0).get("header"));
        assertEquals("DATETIME", columns.get(0).get("kind"));
        assertEquals("dd.MM.yyyy HH:mm", columns.get(0).get("format"));
        assertEquals("NUMBER", columns.get(1).get("kind"));
        assertEquals("NUMBER", columns.get(2).get("kind"));
        List<List<String>> rows = (List<List<String>>) answer.get("rows");
        assertEquals(3, rows.size());
        assertEquals(Arrays.asList("01.12.2026 00:30", "", "3,0"), rows.get(2));
        assertEquals(3, answer.get("totalRows"));
    }

    @Test
    public void detectsCommaIsoAndDotDecimal() throws Exception {
        Map<String, Object> detected = map(upload("werte.csv", "time,value\n2026-12-01T00:00:00+01:00,1.5\n2026-12-01T00:15:00+01:00,2.5\n").get("detected"));
        assertEquals(",", detected.get("delimiter"));
        assertEquals(".", detected.get("decimalSeparator"));
        assertNull(detected.get("thousandSeparator"));
        assertEquals(1, detected.get("headerRows"));
        List<Map<String, Object>> columns = list(detected.get("columns"));
        assertEquals("DATETIME", columns.get(0).get("kind"));
        assertEquals("ISO", columns.get(0).get("format"));
        assertEquals("NUMBER", columns.get(1).get("kind"));
    }

    @Test
    public void detectsTabDateTimeColumnsAndHeaderRows() throws Exception {
        Map<String, Object> detected = map(upload("werte.txt", "Datum\tUhrzeit\tWert\tKommentar\tLeer\n"
                + "01.12.2026\t00:00\t1\tok\t\n01.12.2026\t00:15\t2\tok\t\n").get("detected"));
        assertEquals("\t", detected.get("delimiter"));
        List<Map<String, Object>> columns = list(detected.get("columns"));
        assertEquals("DATE", columns.get(0).get("kind"));
        assertEquals("dd.MM.yyyy", columns.get(0).get("format"));
        assertEquals("TIME", columns.get(1).get("kind"));
        assertEquals("HH:mm", columns.get(1).get("format"));
        assertEquals("NUMBER", columns.get(2).get("kind"));
        assertEquals("TEXT", columns.get(3).get("kind"));
        assertEquals("EMPTY", columns.get(4).get("kind"));

        /* a title line before the header */
        detected = map(upload("werte.csv", "Export Musterwerk\nZeit;Wert\n2026-12-01 00:00:00;1\n2026-12-01 00:15:00;2\n").get("detected"));
        assertEquals(2, detected.get("headerRows"));
        assertEquals("yyyy-MM-dd HH:mm:ss", list(detected.get("columns")).get(0).get("format"));
        /* no header */
        assertEquals(0, map(upload("werte.csv", "2026-12-01 00:00:00;1\n2026-12-01 00:15:00;2\n").get("detected")).get("headerRows"));
    }

    @Test
    public void detectsCharset() throws Exception {
        byte[] ansi = "Zeit;Zähler\n2026-12-01 00:00:00;1\n".getBytes(Charset.forName("windows-1252"));
        Map<String, Object> answer = upload("werte.csv", ansi);
        assertEquals("windows-1252", map(answer.get("detected")).get("charset"));
        assertEquals("Zähler", list(map(answer.get("detected")).get("columns")).get(1).get("header"));
        byte[] utf8 = "Zeit;Zähler\n".getBytes(StandardCharsets.UTF_8);
        byte[] bom = new byte[utf8.length + 3];
        bom[0] = (byte) 0xEF;
        bom[1] = (byte) 0xBB;
        bom[2] = (byte) 0xBF;
        System.arraycopy(utf8, 0, bom, 3, utf8.length);
        assertEquals("UTF-8", WebImport.detectCharset(bom));
        assertEquals("Zeit;Zähler\n", WebImport.decode(bom, "UTF-8"));
    }

    @Test
    public void numbersWithSeparators() {
        assertEquals(1234.5, WebImport.parseNumber("1.234,5", null, ',', '.'), 1e-9);
        assertEquals(1234.5, WebImport.parseNumber("1 234,5", null, ',', (char) 0), 1e-9);
        assertEquals(1234.5, WebImport.parseNumber("1,234.5", null, '.', ','), 1e-9);
        assertEquals(-0.25, WebImport.parseNumber("-0,25", null, ',', (char) 0), 1e-9);
        assertEquals(1.5e3, WebImport.parseNumber("1.5E3", null, '.', (char) 0), 1e-9);
        assertEquals("XLSX number cells as they are", 1.5, WebImport.parseNumber("1.5", 1.5d, ',', '.'), 1e-9);
        for (String bad : Arrays.asList("abc", "1,2,3", "1.5", "NaN", "")) {
            try {
                WebImport.parseNumber(bad, null, ',', (char) 0);
                fail(bad);
            } catch (NumberFormatException e) {
                /* expected */
            }
        }
    }

    @Test
    public void daylightSavingTime() throws Exception {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        assertEquals("gap: moved forward", Instant.parse("2026-03-29T01:30:00Z"), WebImport.atZone(LocalDateTime.of(2026, 3, 29, 2, 30), berlin));
        assertEquals("overlap: earlier offset", Instant.parse("2026-10-25T00:30:00Z"), WebImport.atZone(LocalDateTime.of(2026, 10, 25, 2, 30), berlin));

        String token = token(upload("sommerzeit.csv", "Zeit;Wert\n2026-03-29 01:30;1\n2026-03-29 02:30;2\n2026-10-25 02:30;3\n"));
        Map<String, Object> result = importValues(body(token, ".", null, "yyyy-MM-dd HH:mm", column(1, ROW_B)));
        assertEquals(3, list(result.get("rows")).get(0).get("written"));
        assertEquals("2", sampleAt(ROW_B, new DateTime("2026-03-29T01:30:00Z")).getValue());
        assertEquals("3", sampleAt(ROW_B, new DateTime("2026-10-25T00:30:00Z")).getValue());
    }

    // ---------------------------------------------------------------- preview and import

    @Test
    public void previewCountsValuesConflictsAndErrors() throws Exception {
        String token = token(upload("werte.csv", SEMICOLON));
        Map<String, Object> preview = preview(body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A), column(2, ROW_B)));
        List<Map<String, Object>> rows = list(preview.get("rows"));
        Map<String, Object> a = rows.get(0);
        assertEquals(1, a.get("column"));
        Map<String, Object> target = map(a.get("target"));
        assertEquals(ROW_A, ((Number) target.get("id")).longValue());
        assertEquals("Value", target.get("attribute"));
        assertEquals("Zähler A", target.get("name"));
        assertEquals(Arrays.asList("Musterwerk", "Messwerte"), target.get("path"));
        assertEquals("the empty cell is skipped", 2, a.get("values"));
        assertEquals(new DateTime(2026, 12, 1, 0, 0, BERLIN).getMillis(), new DateTime(a.get("first")).getMillis());
        assertEquals(new DateTime(2026, 12, 1, 0, 15, BERLIN).getMillis(), new DateTime(a.get("last")).getMillis());
        assertEquals(1, a.get("conflicts"));
        assertEquals(0, a.get("errors"));
        assertEquals(true, a.get("allowed"));
        assertNull(a.get("reason"));
        assertEquals(3, rows.get(1).get("values"));
        assertEquals(0, rows.get(1).get("conflicts"));
        assertEquals(0, preview.get("skippedLines"));
        assertTrue(list(preview.get("errors")).isEmpty());
        List<Map<String, Object>> samples = list(preview.get("samples"));
        assertEquals(3, samples.size());
        assertEquals(2, samples.get(0).get("line"));
        assertEquals(Arrays.asList(1.5, 1234.5), samples.get(0).get("values"));
        assertEquals(Arrays.asList(null, 3.0), samples.get(2).get("values"));
        assertEquals("nothing written by the preview", "9", env.latest(ROW_A, "Value"));
    }

    @Test
    public void importKeepsOrOverwritesExistingValues() throws Exception {
        String token = token(upload("werte.csv", SEMICOLON));
        Map<String, Object> body = body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A), column(2, ROW_B));
        body.put("note", "Testlauf");
        Map<String, Object> result = importValues(body);
        List<Map<String, Object>> rows = list(result.get("rows"));
        assertEquals(1, rows.get(0).get("written"));
        assertEquals(1, rows.get(0).get("kept"));
        assertEquals(0, rows.get(0).get("failed"));
        assertEquals(3, rows.get(1).get("written"));
        assertNull(result.get("dependents"));
        DateTime t0 = new DateTime(2026, 12, 1, 0, 0, BERLIN);
        assertEquals("kept", "9", sampleAt(ROW_A, t0.plusMinutes(15)).getValue());
        assertEquals("1.5", sampleAt(ROW_A, t0).getValue());
        assertEquals("CSV Import by import.test; Testlauf", sampleAt(ROW_A, t0).getNote());
        assertEquals("1234.5", sampleAt(ROW_B, t0).getValue());
        assertEquals("2000.25", sampleAt(ROW_B, t0.plusMinutes(15)).getValue());
        assertEquals("3", sampleAt(ROW_B, t0.plusMinutes(30)).getValue());
        assertEquals("one log entry per target", 1, env.log.stream().filter(l -> l.contains(ROW_A + ":Value") && l.contains("web:admin-import")).count());

        body.put("conflict", "overwrite");
        /* R11: overwriting needs a reason */
        assertEquals(400, WebImport.apply(ctx, store, json(body)).status);
        body.put("reason", "Corrected readings");
        rows = list(importValues(body).get("rows"));
        assertEquals(2, rows.get(0).get("written"));
        assertEquals(0, rows.get(0).get("kept"));
        assertEquals("2.5", sampleAt(ROW_A, t0.plusMinutes(15)).getValue());
    }

    @Test
    public void errorsSkipTheLineOrTheCell() throws Exception {
        String token = token(upload("werte.csv", "Zeit;A;B\n2026-12-01 00:00;1;x\nkaputt;2;3\n2026-12-01 00:30;3;4\n"));
        Map<String, Object> body = body(token, ".", null, "yyyy-MM-dd HH:mm", column(1, ROW_B), column(2, COUNTER));
        Map<String, Object> preview = preview(body);
        assertEquals(1, preview.get("skippedLines"));
        List<Map<String, Object>> errors = list(preview.get("errors"));
        assertEquals(2, errors.size());
        assertEquals(2, errors.get(0).get("line"));
        assertEquals(2, errors.get(0).get("column"));
        assertEquals(3, errors.get(1).get("line"));
        assertEquals(0, errors.get(1).get("column"));
        List<Map<String, Object>> rows = list(preview.get("rows"));
        assertEquals(2, rows.get(0).get("values"));
        assertEquals(1, rows.get(1).get("values"));
        assertEquals(1, rows.get(1).get("errors"));

        rows = list(importValues(body).get("rows"));
        assertEquals(2, rows.get(0).get("written"));
        assertEquals(1, rows.get(1).get("written"));
        assertEquals("4", env.latest(COUNTER, "Value"));

        /* integers for LONG attributes */
        token = token(upload("werte.csv", "Zeit;A\n2026-12-01 00:00;1.5\n"));
        assertEquals(1, list(preview(body(token, ".", null, "yyyy-MM-dd HH:mm", column(1, COUNTER))).get("rows")).get(0).get("errors"));
    }

    @Test
    public void dateAndTimeColumnsAndTextTargets() throws Exception {
        String token = token(upload("werte.csv", "Datum;Uhrzeit;Status\n01.12.2026;06:00;Anlage an\n01.12.2026;18:30;Anlage aus\n"));
        Map<String, Object> body = body(token, ".", null, null, column(2, TEXT));
        Map<String, Object> timestamp = new LinkedHashMap<>();
        timestamp.put("date", stamp(0, "dd.MM.yyyy"));
        timestamp.put("time", stamp(1, "HH:mm"));
        body.put("timestamp", timestamp);
        assertEquals(2, list(importValues(body).get("rows")).get(0).get("written"));
        assertEquals("Anlage aus", sampleAt(TEXT, new DateTime(2026, 12, 1, 18, 30, BERLIN)).getValue());
        assertEquals("Anlage an", sampleAt(TEXT, new DateTime(2026, 12, 1, 6, 0, BERLIN)).getValue());
    }

    @Test
    public void xlsxWorkbook() throws Exception {
        byte[] content;
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Werte");
            workbook.createSheet("Notizen").createRow(0).createCell(0).setCellValue("nichts");
            CellStyle dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat("dd.mm.yyyy hh:mm"));
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Zeitstempel");
            header.createCell(1).setCellValue("Zähler A");
            for (int i = 0; i < 3; i++) {
                Row row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(LocalDateTime.of(2026, 12, 2, 0, 0).plusMinutes(15L * i));
                row.getCell(0).setCellStyle(dateStyle);
                row.createCell(1).setCellValue(10.25 + i);
            }
            workbook.write(out);
            content = out.toByteArray();
        }
        Map<String, Object> answer = upload("werte.xlsx", content);
        assertEquals(Arrays.asList("Werte", "Notizen"), answer.get("sheets"));
        Map<String, Object> detected = map(answer.get("detected"));
        assertNull(detected.get("delimiter"));
        assertEquals(1, detected.get("headerRows"));
        List<Map<String, Object>> columns = list(detected.get("columns"));
        assertEquals("DATETIME", columns.get(0).get("kind"));
        assertEquals("yyyy-MM-dd HH:mm:ss", columns.get(0).get("format"));
        assertEquals("NUMBER", columns.get(1).get("kind"));
        assertEquals(Arrays.asList("2026-12-02 00:00:00", "10.25"), ((List<?>) answer.get("rows")).get(0));

        /* date cells and number cells are read as they are, whatever format and separators are sent */
        Map<String, Object> body = body(token(answer), ",", ".", "dd.MM.yyyy", column(1, ROW_B));
        body.put("sheet", "Werte");
        Map<String, Object> result = importValues(body);
        assertEquals(3, list(result.get("rows")).get(0).get("written"));
        assertEquals("12.25", sampleAt(ROW_B, new DateTime(2026, 12, 2, 0, 30, BERLIN)).getValue());

        body.put("sheet", "Unbekannt");
        assertEquals("BAD_FORMAT", code(() -> WebImport.apply(ctx, store, json(body))));
    }

    @Test
    public void recalculateResetsDerivedDependents() throws Exception {
        String token = token(upload("werte.csv", SEMICOLON));
        Map<String, Object> body = body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A));
        body.put("recalculate", true);
        Map<String, Object> dependents = map(importValues(body).get("dependents"));
        assertEquals(1L, dependents.get("rows"));
        assertEquals("clean values from 00:00 on", 1L, dependents.get("samples"));
        assertEquals(4, env.count(CLEAN_A, "Value"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains(CLEAN_A + ":Value") && l.contains("web:admin-import-reset")));

        /* a dependent that is itself a target of the import keeps the imported values */
        body = body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A), column(2, CLEAN_A));
        body.put("recalculate", true);
        body.put("conflict", "overwrite");
        body.put("reason", "Corrected readings");
        assertEquals(0L, map(importValues(body).get("dependents")).get("rows"));
        assertEquals("1234.5", sampleAt(CLEAN_A, new DateTime(2026, 12, 1, 0, 0, BERLIN)).getValue());
    }

    @Test
    public void rightsOfTheTargets() throws Exception {
        env.writable.remove(ROW_B);
        String token = token(upload("werte.csv", SEMICOLON));
        Map<String, Object> body = body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A), column(2, ROW_B));
        Map<String, Object> b = list(preview(body).get("rows")).get(1);
        assertEquals(false, b.get("allowed"));
        assertEquals("NO_RIGHT", b.get("reason"));
        b = list(importValues(body).get("rows")).get(1);
        assertEquals(0, b.get("written"));
        assertEquals("NO_RIGHT", b.get("reason"));
        assertNull(env.latest(ROW_B, "Value"));

        assertEquals("NO_TARGET", code(() -> WebEdit.Reply.ok(preview(body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, HIDDEN))))));
        env.interactive = false;
        assertEquals("preview allowed for API keys", 2, list(preview(body).get("rows")).size());
        assertEquals(403, status(env, () -> WebImport.apply(ctx, store, json(body))));
    }

    @Test
    public void requestErrors() throws Exception {
        String token = token(upload("werte.csv", SEMICOLON));
        Map<String, Object> body = body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A));
        body.remove("timestamp");
        assertEquals("NO_TIMESTAMP", code(() -> WebEdit.Reply.ok(preview(body))));
        assertEquals(422, status(env, () -> WebEdit.Reply.ok(preview(body))));
        assertEquals("BAD_FORMAT", code(() -> WebEdit.Reply.ok(preview(body(token, ",", ".", "dd.MM.yyyy tt", column(1, ROW_A))))));
        Map<String, Object> zone = body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A));
        zone.put("timezone", "Mars/Olympus");
        assertEquals("BAD_FORMAT", code(() -> WebEdit.Reply.ok(preview(zone))));
        assertEquals("NO_TARGET", code(() -> WebEdit.Reply.ok(preview(body(token, ",", ".", "dd.MM.yyyy HH:mm")))));
        assertEquals("time stamp column", "NO_TARGET", code(() -> WebEdit.Reply.ok(preview(body(token, ",", ".", "dd.MM.yyyy HH:mm", column(0, ROW_A))))));
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("column", 1);
        file.put("target", ROW_A + ":Photo");
        assertEquals("not a number or text attribute", "NO_TARGET", code(() -> WebEdit.Reply.ok(preview(body(token, ",", ".", "dd.MM.yyyy HH:mm", file)))));
        assertEquals("same target twice", "NO_TARGET", code(() -> WebEdit.Reply.ok(preview(body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A), column(2, ROW_A))))));
    }

    @Test
    public void limits() throws Exception {
        String token = token(upload("werte.csv", SEMICOLON));
        Object[] many = new Object[51];
        for (int i = 0; i < many.length; i++) many[i] = column(i + 1, ROW_A);
        assertEquals("TOO_LARGE", code(() -> WebEdit.Reply.ok(preview(body(token, ",", ".", "dd.MM.yyyy HH:mm", many)))));
        WebImport.maxValues = 4;
        Map<String, Object> body = body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A), column(2, ROW_B));
        assertEquals("5 values", "TOO_LARGE", code(() -> WebImport.apply(ctx, store, json(body))));
        assertEquals(422, status(env, () -> WebEdit.Reply.ok(preview(body))));
        assertEquals("nothing written", "9", env.latest(ROW_A, "Value"));

        assertEquals("BAD_FORMAT", code(() -> WebImport.upload(ctx, store, "werte.pdf", "x".getBytes(StandardCharsets.UTF_8))));
        assertEquals("BAD_FORMAT", code(() -> WebImport.upload(ctx, store, "werte.xlsx", "kein zip".getBytes(StandardCharsets.UTF_8))));
        assertEquals(400, status(env, () -> WebImport.upload(ctx, store, "werte.csv", new byte[0])));
        assertEquals(413, status(env, () -> WebImport.upload(ctx, store, "werte.csv", new byte[WebImport.MAX_FILE_BYTES + 1])));
    }

    @Test
    public void tokensExpireAndBelongToTheUser() throws Exception {
        String token = token(upload("werte.csv", SEMICOLON));
        Map<String, Object> body = body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A));
        assertEquals(1, list(preview(body).get("rows")).size());
        assertEquals("another user", "IMPORT_EXPIRED", code(() -> {
            store.get(ME + 1, token);
            return null;
        }));
        clock[0] += WebImport.TTL_MS + 1;
        assertEquals("IMPORT_EXPIRED", code(() -> WebEdit.Reply.ok(preview(body))));
        assertEquals(404, status(env, () -> WebImport.apply(ctx, store, json(body))));
        assertEquals("IMPORT_EXPIRED", code(() -> WebEdit.Reply.ok(preview(body(UUID.randomUUID().toString(), ",", ".", "ISO", column(1, ROW_A))))));

        /* at most five files per user: the oldest goes */
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            clock[0] += 1000;
            tokens.add(token(upload("werte" + i + ".csv", SEMICOLON)));
        }
        assertEquals(5, store.size());
        String oldest = tokens.get(0);
        assertEquals("IMPORT_EXPIRED", code(() -> {
            store.get(ME, oldest);
            return null;
        }));
        assertNotNull(store.get(ME, tokens.get(5)));
    }

    @Test
    public void parseAgainWithOtherSettings() throws Exception {
        String token = token(upload("werte.csv", SEMICOLON));
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("token", token);
        settings.put("delimiter", ",");
        settings.put("headerRows", 0);
        Map<String, Object> answer = WebImport.reparse(ctx, store, json(settings));
        assertEquals(token, answer.get("token"));
        Map<String, Object> detected = map(answer.get("detected"));
        assertEquals(",", detected.get("delimiter"));
        assertEquals(0, detected.get("headerRows"));
        assertEquals(4, ((List<?>) answer.get("rows")).size());
    }

    // ---------------------------------------------------------------- R11 plausibility

    @Test
    public void plausibilityWarningsNeedConfirmation() throws Exception {
        /* the clean data of row A is a counter with a difference limit of 20 */
        env.sample(CLEAN_A, "Conversion to Differential", new DateTime(2026, 1, 1, 0, 0, BERLIN), "true");
        env.sample(CLEAN_A, "Limits Configuration", new DateTime(2026, 1, 1, 0, 0, BERLIN), "[{\"min\":\"0\",\"max\":\"20\"}]");
        String file = "Zeit;A\n"
                + "01.12.2026 01:00;10\n"     // after the stored 9 at 00:15: fine
                + "01.12.2026 01:15;8\n"      // falls
                + "01.12.2026 01:30;40\n";    // difference 32 > 20
        String token = token(upload("zaehler.csv", file));
        Map<String, Object> body = body(token, ",", ".", "dd.MM.yyyy HH:mm", column(1, ROW_A));

        Map<String, Object> row = list(preview(body).get("rows")).get(0);
        assertEquals(2, row.get("warnings"));
        List<Map<String, Object>> first = list(row.get("firstWarnings"));
        assertEquals("COUNTER_FALLING", first.get(0).get("code"));
        assertEquals("Zählerstand fällt: 8 < 10", first.get(0).get("text"));
        assertEquals(8.0, first.get(0).get("value"));
        assertEquals("2026-12-01T01:15:00.000+01:00", first.get(0).get("timestamp"));
        assertEquals("OUT_OF_LIMITS", first.get(1).get("code"));

        WebEdit.Reply reply = WebImport.apply(ctx, store, json(body));
        assertEquals(409, reply.status);
        Map<String, Object> warning = list(map(reply.body).get("warnings")).get(0);
        assertEquals(2, warning.get("count"));
        assertEquals(1, warning.get("column"));
        assertNull("nothing is overwritten", map(reply.body).get("reasonRequired"));
        assertNull(sampleAt(ROW_A, new DateTime(2026, 12, 1, 1, 15, BERLIN)));

        body.put("confirmWarnings", true);
        assertEquals(3, list(importValues(body).get("rows")).get(0).get("written"));
        assertEquals("8", sampleAt(ROW_A, new DateTime(2026, 12, 1, 1, 15, BERLIN)).getValue());
    }

    @Test
    public void rowsWithoutCounterOrLimitsHaveNoWarnings() throws Exception {
        String token = token(upload("werte.csv", SEMICOLON));
        Map<String, Object> row = list(preview(body(token, ",", ".", "dd.MM.yyyy HH:mm", column(2, ROW_B))).get("rows")).get(0);
        assertEquals(0, row.get("warnings"));
        assertTrue(list(row.get("firstWarnings")).isEmpty());
    }
}
