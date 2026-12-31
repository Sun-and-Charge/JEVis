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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

public class ExportRunnerTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final ObjectMapper mapper = new ObjectMapper();

    private ExportRequest request(Set<ExportPart> parts) {
        ExportRequest r = new ExportRequest();
        r.scope = 1;
        r.parts = parts;
        r.zone = FakeExportSource.ZONE;
        r.from = FakeExportSource.DAY;
        r.until = FakeExportSource.DAY.plusDays(2).minusMillis(1);
        r.language = "de";
        r.xlsx = true;
        r.validate();
        return r;
    }

    private Map<String, byte[]> run(FakeExportSource source, ExportRequest request, boolean manager) throws Exception {
        Path staging = tmp.newFolder().toPath();
        ExportContext ctx = new ExportContext(source, request, staging, manager);
        Path zip = tmp.getRoot().toPath().resolve("export-" + System.nanoTime() + ".zip");
        ExportRunner.Result result = ExportRunner.run(ctx, new ExportRunner.Creator(22, "max"), "job-1", zip);
        assertEquals(ExportRunner.sha256(zip), result.sha256);
        return unzip(Files.readAllBytes(zip));
    }

    static Map<String, byte[]> unzip(byte[] zip) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                entries.put(entry.getName(), read(in));
            }
        }
        return entries;
    }

    private static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static List<List<String>> csv(byte[] bytes) throws Exception {
        assertEquals((byte) 0xEF, bytes[0]);
        Path file = Files.createTempFile("export", ".csv");
        Files.write(file, bytes);
        List<List<String>> rows = new ArrayList<>();
        ExportTable.read(file, rows::add);
        Files.delete(file);
        return rows;
    }

    private static Set<String> column(List<List<String>> rows, String name) {
        int i = rows.get(0).indexOf(name);
        assertTrue("column " + name, i >= 0);
        Set<String> values = new LinkedHashSet<>();
        for (List<String> row : rows.subList(1, rows.size())) values.add(row.get(i));
        return values;
    }

    @Test
    public void handoverContainsEveryPartWithChecksums() throws Exception {
        FakeExportSource source = new FakeExportSource();
        Map<String, byte[]> zip = run(source, request(EnumSet.allOf(ExportPart.class)), true);

        for (String file : Arrays.asList("README.md", "manifest.json", "SHA256SUMS", "values/raw.csv", "values/raw.xlsx",
                "values/clean.csv", "values/calculated.csv", "readings/readings.csv", "metadata/objects.csv",
                "metadata/attributes.csv", "metadata/meters.csv", "metadata/tree.json", "notes/notes.csv",
                "alarms/alarms.csv", "alarms/acknowledgements.csv", "corrections/corrections.csv", "user-log/user-log.csv",
                "reports/index.csv", "configuration/calculations.json", "configuration/clean-data.json",
                "configuration/data-sources.json", "configuration/alarms.json", "configuration/reports.json",
                "configuration/users-rights.json", "jex/Musterwerk.jex")) {
            assertTrue("missing " + file, zip.containsKey(file));
        }

        /* SHA256SUMS covers every file except itself and matches the content */
        String sums = new String(zip.get("SHA256SUMS"), StandardCharsets.UTF_8);
        Set<String> listed = new HashSet<>();
        for (String line : sums.split("\n")) {
            String[] parts = line.split("  ", 2);
            listed.add(parts[1]);
            assertEquals(parts[1], sha256(zip.get(parts[1])), parts[0]);
        }
        Set<String> expected = new HashSet<>(zip.keySet());
        expected.remove("SHA256SUMS");
        assertEquals(expected, listed);

        /* the manifest lists the data files with the same checksums */
        JsonNode manifest = mapper.readTree(zip.get("manifest.json"));
        assertEquals("jevis-export", manifest.path("format").asText());
        assertEquals(1, manifest.path("scope").path("id").asInt());
        for (JsonNode file : manifest.path("files")) {
            assertEquals(sha256(zip.get(file.path("path").asText())), file.path("sha256").asText());
        }
        assertEquals(1, manifest.path("skippedUnreadable").asInt());
        assertTrue(manifest.path("secretsSkipped").asInt() >= 2);
        String readme = new String(zip.get("README.md"), StandardCharsets.UTF_8);
        assertTrue(readme.contains("Exportmatrix"));
        assertTrue(readme.contains(manifest.path("files").get(0).path("sha256").asText()));

        /* secrets never leave the server, in no part and not in the archive */
        for (Map.Entry<String, byte[]> e : zip.entrySet()) {
            byte[] content = e.getKey().endsWith(".jex") ? concat(unzip(e.getValue())) : e.getValue();
            assertFalse("secret in " + e.getKey(), new String(content, StandardCharsets.UTF_8).contains(FakeExportSource.SECRET));
        }
    }

    private static byte[] concat(Map<String, byte[]> entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] b : entries.values()) out.write(b, 0, b.length);
        return out.toByteArray();
    }

    private static String sha256(byte[] bytes) throws Exception {
        return ExportRunner.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test
    public void rawValuesWithPathsWithoutOutputsUnreadableAndRecycleBin() throws Exception {
        Map<String, byte[]> zip = run(new FakeExportSource(), request(EnumSet.of(ExportPart.VALUES_RAW)), false);
        List<List<String>> rows = csv(zip.get("values/raw.csv"));
        assertEquals(DataParts.VALUE_COLUMNS, rows.get(0));
        assertEquals(new LinkedHashSet<>(Arrays.asList("4", "8")), column(rows, "row_id"));
        assertTrue(column(rows, "path").contains("Musterwerk / Daten / Strom / Strom - Gesamt"));
        assertTrue(column(rows, "path").contains("Musterwerk / Daten / Strom / … / Lesbar darunter"));
        assertTrue(column(rows, "note").contains("Notiz;mit Semikolon"));
        assertTrue(column(rows, "timestamp").contains("2026-11-06T00:15:00.000+01:00"));
        assertEquals(16, rows.size() - 1);
        assertFalse(zip.containsKey("jex/Musterwerk.jex"));
    }

    @Test
    public void cleanValuesAggregatedPerHourAreSummedForQuantities() throws Exception {
        ExportRequest r = request(EnumSet.of(ExportPart.VALUES_CLEAN, ExportPart.VALUES_CALCULATED));
        r.aggregation = ExportRequest.Aggregation.HOUR;
        Map<String, byte[]> zip = run(new FakeExportSource(), r, false);
        List<List<String>> clean = csv(zip.get("values/clean.csv"));
        assertEquals(3, clean.size());
        /* 1.5 + 3 + 4.5 + 6 */
        assertEquals("15", clean.get(1).get(5));
        assertEquals("sum", clean.get(1).get(7));
        assertEquals("2026-11-06T00:00:00.000+01:00", clean.get(1).get(4));
        List<List<String>> calculated = csv(zip.get("values/calculated.csv"));
        assertEquals(new LinkedHashSet<>(Arrays.asList("9", "10")), column(calculated, "row_id"));
    }

    @Test
    public void wholePeriodReadsEachRowFromItsFirstToItsLastValueYearByYear() throws Exception {
        List<String> windows = new ArrayList<>();
        FakeExportSource source = new FakeExportSource() {
            @Override
            public List<JsonSample> samples(long id, String attribute, DateTime from, DateTime until) {
                if (id == 4) windows.add(from + " " + until);
                return super.samples(id, attribute, from, until);
            }
        };
        DateTime old = FakeExportSource.DAY.minusYears(3);
        source.sample(4, "Value", old, "42", "");
        source.attribute(4, "Value").setBegins(old.toString());
        source.attribute(4, "Value").setEnds(FakeExportSource.DAY.plusMinutes(105).toString());
        ExportRequest r = request(EnumSet.of(ExportPart.VALUES_RAW));
        r.allTime = true;
        r.validate();
        assertNull(r.from);
        Map<String, byte[]> zip = run(source, r, false);
        List<List<String>> rows = csv(zip.get("values/raw.csv"));
        assertTrue(column(rows, "value").contains("42"));
        assertEquals(17, rows.size() - 1);
        /* three years and a bit: four yearly windows, never one open query over the whole history */
        assertEquals(4, windows.size());
        assertFalse(windows.get(0).contains("null"));
        assertTrue(new String(zip.get("README.md"), StandardCharsets.UTF_8).contains("Zeitraum: gesamt"));
    }

    @Test
    public void zipEntryNamesAreAscii() {
        assertEquals("Testorganisation Loeschen", StructureParts.zipName("Testorganisation Löschen"));
        assertEquals("Strasse_Uebergabe_Cafe.pdf", StructureParts.zipName("Straße_Übergabe_Café.pdf"));
        assertEquals("___x", StructureParts.zipName("..\\..\\_.._x"));
    }

    @Test
    public void alarmsByAlarmTimeNotByLogTime() throws Exception {
        FakeExportSource source = new FakeExportSource();
        DateTime inPeriod = FakeExportSource.DAY.plusDays(1).plusHours(12), before = FakeExportSource.DAY.minusDays(1);
        String late = "[{\"attribute\":\"Value\",\"timeStamp\":\"" + inPeriod + "\",\"isValue\":900.0,\"operator\":\">\","
                + "\"shouldBeValue\":700.0,\"object\":5,\"alarmType\":\"L1\"},{\"attribute\":\"Value\",\"timeStamp\":\"" + before
                + "\",\"isValue\":901.0,\"operator\":\">\",\"shouldBeValue\":700.0,\"object\":5,\"alarmType\":\"L1\"}]";
        /* logged a week after the period (JEAlarm catching up), and the same alarm once more in a later log */
        source.fileSample(19, "Log File", FakeExportSource.DAY.plusDays(9), "late.json", late.getBytes(StandardCharsets.UTF_8));
        source.fileSample(19, "Log File", FakeExportSource.DAY.plusDays(10), "again.json", late.getBytes(StandardCharsets.UTF_8));
        List<List<String>> alarms = csv(run(source, request(EnumSet.of(ExportPart.ALARMS)), false).get("alarms/alarms.csv"));
        /* header, the alarm of the fixture log and the late logged one; the alarm before the period is left out */
        assertEquals(3, alarms.size());
        assertEquals(new LinkedHashSet<>(Arrays.asList("812.5", "900")), column(alarms, "is_value"));
    }

    @Test
    public void readingsNotesAlarmsCorrectionsReports() throws Exception {
        Map<String, byte[]> zip = run(new FakeExportSource(), request(EnumSet.of(ExportPart.READINGS, ExportPart.NOTES,
                ExportPart.ALARMS, ExportPart.CORRECTIONS, ExportPart.REPORTS, ExportPart.METADATA)), false);
        List<List<String>> readings = csv(zip.get("readings/readings.csv"));
        assertEquals(9, readings.size());
        assertEquals("1.8.0", readings.get(1).get(5));
        assertEquals("Z-0001", readings.get(1).get(3));

        List<List<String>> notes = csv(zip.get("notes/notes.csv"));
        assertEquals(Arrays.asList("6", "5", "Musterwerk / Daten / Strom / Strom - Gesamt / Strom - Gesamt - Bereinigt",
                "2026-11-06T01:00:00.000+01:00", "Zähler getauscht", "Wartung", "max"), notes.get(1));

        List<List<String>> alarms = csv(zip.get("alarms/alarms.csv"));
        assertEquals(2, alarms.size());
        assertEquals("812.5", alarms.get(1).get(8));
        assertEquals("true", alarms.get(1).get(14));
        assertEquals("max", alarms.get(1).get(15));
        assertEquals(2, csv(zip.get("alarms/acknowledgements.csv")).size());

        List<List<String>> corrections = csv(zip.get("corrections/corrections.csv"));
        assertEquals("Ablesefehler", corrections.get(1).get(13));

        List<List<String>> reports = csv(zip.get("reports/index.csv"));
        String file = reports.get(1).get(5);
        assertTrue(file.startsWith("reports/files/25/Last Report/20261106-050000_"));
        assertArrayEquals(new byte[]{1, 2, 3, 4}, zip.get(file));

        List<List<String>> meters = csv(zip.get("metadata/meters.csv"));
        assertEquals("4", meters.get(1).get(10));
        List<List<String>> objects = csv(zip.get("metadata/objects.csv"));
        assertFalse(column(objects, "id").contains("7"));
        assertFalse(column(objects, "id").contains("26"));
        assertFalse(column(objects, "id").contains("100"));
        assertTrue(column(objects, "local_names").contains("{\"en\":\"Data\"}"));
    }

    @Test
    public void configurationWithFormulaInputPathsAndRightsOnlyForManagers() throws Exception {
        Map<String, byte[]> zip = run(new FakeExportSource(), request(EnumSet.of(ExportPart.CONFIGURATION)), false);
        JsonNode calc = mapper.readTree(zip.get("configuration/calculations.json")).get(0);
        assertEquals("#{a}*2", calc.path("expression").asText());
        assertEquals("Musterwerk / Daten / Strom / Strom - Gesamt", calc.path("inputs").get(0).path("target").path("path").asText());
        assertEquals("Value", calc.path("inputs").get(0).path("target").path("attribute").asText());
        assertEquals(9, calc.path("outputs").get(0).path("target").path("id").asInt());
        JsonNode source = mapper.readTree(zip.get("configuration/data-sources.json")).get(0);
        assertEquals("logger.example", source.path("attributes").path("Host").asText());
        assertTrue(source.path("attributes").path("Password").isMissingNode());
        assertFalse(zip.containsKey("configuration/users-rights.json"));

        Map<String, byte[]> managed = run(new FakeExportSource(), request(EnumSet.of(ExportPart.CONFIGURATION)), true);
        JsonNode rights = mapper.readTree(managed.get("configuration/users-rights.json"));
        assertEquals("max", rights.path("users").get(0).path("account").asText());
        assertEquals("READ", rights.path("users").get(0).path("groups").get(0).path("rights").get(0).asText());
        assertEquals(3, rights.path("groups").get(0).path("owns").get(0).path("id").asInt());
    }

    @Test
    public void managerPartsAreRefusedForOthers() throws Exception {
        for (ExportPart part : Arrays.asList(ExportPart.USER_LOG, ExportPart.JEX)) {
            try {
                run(new FakeExportSource(), request(EnumSet.of(part)), false);
                fail("expected PART_RIGHTS for " + part);
            } catch (ExportRequest.Invalid e) {
                assertEquals("PART_RIGHTS", e.code);
            }
        }
    }

    private static org.jevis.commons.ws.sql.operation.DeviceCommand command(long id, long point, Long site, DateTime at, String status) {
        org.jevis.commons.ws.sql.operation.DeviceCommand c = new org.jevis.commons.ws.sql.operation.DeviceCommand();
        c.id = id;
        c.writePoint = point;
        c.site = site;
        c.value = "21.5";
        c.requestedBy = 22;
        c.requestedName = "max";
        c.requestedAt = at.getMillis();
        c.source = "web";
        c.status = status;
        c.notifier = 50L;
        c.finishedAt = at.plusSeconds(2).getMillis();
        c.oldValue = "20";
        c.readbackValue = "21.5";
        c.target = "8800:demo/set";
        return c;
    }

    @Test
    public void operationLogOfTheScopeForManagers() throws Exception {
        FakeExportSource source = new FakeExportSource();
        source.cls("Control Point", null);
        source.object(27, 1L, "Heizung – Sollwert", "Control Point");
        DateTime at = FakeExportSource.DAY.plusHours(2);
        source.deviceCommands.add(command(2, 27, 1L, at.plusMinutes(5), "FAILED"));
        source.deviceCommands.add(command(1, 27, 1L, at, "WRITTEN"));
        /* a point deleted since: still part of the site's log */
        source.deviceCommands.add(command(3, 999, 1L, at.plusMinutes(10), "TIMEOUT"));
        source.deviceCommands.add(command(4, 101, 100L, at, "WRITTEN"));
        source.deviceCommands.add(command(5, 27, 1L, FakeExportSource.DAY.minusDays(3), "WRITTEN"));
        Map<String, byte[]> zip = run(source, request(EnumSet.of(ExportPart.OPERATIONS)), true);
        List<List<String>> log = csv(zip.get("operations/commands.csv"));
        assertEquals("header + 3 commands of the period and scope", 4, log.size());
        assertEquals("id", log.get(0).get(0));
        assertEquals("oldest first", "1", log.get(1).get(0));
        assertTrue(log.get(1).get(3).startsWith("Musterwerk"));
        assertEquals("WRITTEN", log.get(1).get(7));
        assertEquals("3", log.get(3).get(0));
        assertTrue(zip.containsKey("operations/commands.xlsx"));
        assertTrue(new String(zip.get("README.md"), StandardCharsets.UTF_8).contains("Steuerungsprotokoll (`operations`) | ja"));
        try {
            run(new FakeExportSource(), request(EnumSet.of(ExportPart.OPERATIONS)), false);
            fail("expected PART_RIGHTS");
        } catch (ExportRequest.Invalid e) {
            assertEquals("PART_RIGHTS", e.code);
        }
        assertTrue(ExportPart.Preset.HANDOVER.parts().contains(ExportPart.OPERATIONS));
        assertFalse(ExportPart.Preset.DOCUMENTATION.parts().contains(ExportPart.OPERATIONS));
    }

    @Test
    public void userLogOnlyOfTheScope() throws Exception {
        Map<String, byte[]> zip = run(new FakeExportSource(), request(EnumSet.of(ExportPart.USER_LOG)), true);
        List<List<String>> log = csv(zip.get("user-log/user-log.csv"));
        assertEquals(2, log.size());
        assertEquals("1", log.get(1).get(0));
    }

    @Test
    public void jexIsReadableByTheControlCenterLayout() throws Exception {
        Map<String, byte[]> zip = run(new FakeExportSource(), request(EnumSet.of(ExportPart.JEX)), true);
        Map<String, byte[]> jex = unzip(zip.get("jex/Musterwerk.jex"));
        assertTrue(jex.containsKey("o_1.json"));
        assertTrue(jex.containsKey("1/o_2.json"));
        assertTrue(jex.containsKey("1/2/3/o_4.json"));
        assertTrue(jex.containsKey("1/2/3/a_4_Value.json"));
        /* the readable child of the unreadable row hangs below the nearest written ancestor */
        assertTrue(jex.containsKey("1/2/3/o_8.json"));
        assertFalse(jex.containsKey("1/2/3/o_7.json"));
        assertFalse(jex.keySet().stream().anyMatch(k -> k.contains("o_26.json") || k.contains("o_100.json")));
        assertTrue(jex.keySet().stream().anyMatch(k -> k.startsWith("1/24/a_25_Last Report/20261106050000000/")));
        assertFalse(jex.containsKey("1/a_20_Password.json"));
        assertFalse(jex.containsKey("1/21/a_22_Password.json"));

        JsonNode object = mapper.readTree(jex.get("1/o_2.json"));
        assertEquals("Daten", object.path("name").asText());
        assertEquals("Data Directory", object.path("class").asText());
        assertEquals("Data", object.path("lang").get(0).path("en").asText());
        JsonNode attribute = mapper.readTree(jex.get("1/2/3/a_4_Value.json"));
        assertEquals("Value", attribute.path("attribute").asText());
        assertEquals("kWh", attribute.path("unit").path("label").asText());
        assertEquals(8, attribute.path("samples").size());
        assertEquals("100", attribute.path("samples").get(0).path("v").asText());
        assertEquals(FakeExportSource.DAY.getMillis(),
                org.joda.time.DateTime.parse(attribute.path("samples").get(0).path("t").asText()).getMillis());

        JsonNode rels = mapper.readTree(jex.get("relationships.json"));
        assertEquals(3, rels.size());
        JsonNode manifest = mapper.readTree(jex.get("export-manifest.json"));
        assertEquals(2, manifest.path("formatVersion").asInt());
        assertTrue(manifest.path("complete").asBoolean());
        assertEquals(1, manifest.path("rootObjectIds").get(0).asInt());
    }

    @Test
    public void scopeBelowSiteStillStartsPathsAtTheSite() {
        FakeExportSource source = new FakeExportSource();
        ExportPaths paths = new ExportPaths(source, 3, "en");
        assertEquals(1, paths.start());
        assertEquals("Musterwerk / Data / Strom / Strom - Gesamt", paths.path(4));
        ExportPaths de = new ExportPaths(source, 1, "de");
        assertEquals("Musterwerk / Daten / Strom / … / Lesbar darunter", de.path(8));
        assertEquals("Musterwerk", de.path(1));
    }

    @Test
    public void unknownOrUnreadableScopeIsRefused() throws Exception {
        FakeExportSource source = new FakeExportSource();
        ExportRequest r = request(EnumSet.of(ExportPart.METADATA));
        r.scope = 7;
        try {
            new ExportContext(source, r, tmp.newFolder().toPath(), true);
            fail();
        } catch (ExportRequest.Invalid e) {
            assertEquals("SCOPE", e.code);
        }
    }

    @Test
    public void requestValidation() {
        ExportRequest r = new ExportRequest();
        r.parts = ExportPart.parse("handover");
        assertEquals(EnumSet.allOf(ExportPart.class), r.parts);
        try {
            r.validate();
            fail();
        } catch (ExportRequest.Invalid e) {
            assertEquals("PERIOD", e.code);
        }
        r.from = ExportRequest.bound("2026-01-01", FakeExportSource.ZONE, false);
        r.until = ExportRequest.bound("2026-12-31", FakeExportSource.ZONE, true);
        r.validate();
        assertEquals("2026-12-31T23:59:59.999+01:00", r.until.toString());
        assertEquals(EnumSet.of(ExportPart.METADATA, ExportPart.JEX), ExportPart.parse("metadata, jex"));
        try {
            ExportPart.parse("values-raw,unknown");
            fail();
        } catch (IllegalArgumentException expected) {
            /* unknown id */
        }
        assertTrue(ExportPart.Preset.HANDOVER.needsManager());
        assertFalse(ExportPart.Preset.DATA.needsManager());
    }
}
