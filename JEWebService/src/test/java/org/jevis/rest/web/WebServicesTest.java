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
import org.jevis.api.JEVisConstants.ClassRelationship;
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.WebDataSourcesTest.*;
import static org.jevis.rest.web.WebDataSourcesTest.DATA_DIR;
import static org.jevis.rest.web.WebDataSourcesTest.ORG;
import static org.jevis.rest.web.WebDataSourcesTest.ROOT;
import static org.jevis.rest.web.WebObjectsTest.*;
import static org.junit.Assert.*;

/** E10.5 services (state, silent, cycle, update) and the health of the data pipeline; neutral test data. */
public class WebServicesTest {

    static final long SERVICE_DIR = 60, CALC_SERVICE = 61, STATUS_SERVICE = 62, GROUPS = 63;
    static final long CALC = 70, INPUT = 71, OUTPUT = 72, CALC_ROW = 73, STATIC_INPUT = 74, CONST_ROW = 75;
    static final long REPORT_DIR = 80, REPORT_LATE = 81, REPORT_OK = 82, REPORT_FAILED = 83;
    static final long HOUR = 3600_000L;

    private WebObjectsTest.Fake env;
    private WebObjects.Ctx ctx;
    private DateTime now;

    @Before
    public void setUp() {
        env = new WebObjectsTest.Fake();
        dataCollectorClasses(env);
        cls(env, "Service", false);
        cls(env, "Service Directory", false);
        cls(env, "Group Directory", false);
        cls(env, "JECalc", false,
                type("JECalc", "Enable", PrimitiveType.BOOLEAN, "Check Box", 0),
                type("JECalc", "Max Number Threads", PrimitiveType.LONG, null, 1),
                type("JECalc", "Cycle Time", PrimitiveType.LONG, null, 2),
                type("JECalc", "Status", PrimitiveType.LONG, null, 3));
        cls(env, "JEStatus", false,
                type("JEStatus", "Enable", PrimitiveType.BOOLEAN, "Check Box", 0),
                type("JEStatus", "Cycle Time", PrimitiveType.LONG, null, 1),
                type("JEStatus", "Status", PrimitiveType.LONG, null, 2));
        classRel(env, "JECalc", "Service", ClassRelationship.INHERIT);
        classRel(env, "JEStatus", "Service", ClassRelationship.INHERIT);
        cls(env, "Calculation", false, type("Calculation", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 0));
        cls(env, "Input", false,
                type("Input", "Input Data", PrimitiveType.STRING, "Attribute Target", 0),
                type("Input", "Input Data Type", PrimitiveType.STRING, null, 1));
        cls(env, "Output", false, type("Output", "Output", PrimitiveType.STRING, "Attribute Target", 0));
        cls(env, "Report", false, type("Report", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 0));
        cls(env, "Periodic Report", false,
                type("Periodic Report", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 0),
                type("Periodic Report", "Schedule", PrimitiveType.STRING, null, 1),
                type("Periodic Report", "Start Record", PrimitiveType.STRING, null, 2));
        classRel(env, "Periodic Report", "Report", ClassRelationship.INHERIT);

        env.add(ROOT, "System", "System", null);
        env.add(ORG, "Musterwerk", "Organization", ROOT);
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        env.add(SOURCE_DIR, "Datenquellen", "Data Source Directory", ORG);
        env.add(SERVER, "Leitsystem", "Test Server", SOURCE_DIR);
        env.add(CHANNEL_DIR, "Kanäle", "Channel Directory", SERVER);
        env.add(CHANNEL_A, "Kanal A", "Test Channel", CHANNEL_DIR);
        env.add(ROW_A, "Zähler A", "Data", DATA_DIR);
        env.add(CLEAN_A, "Zähler A bereinigt", "Clean Data", ROW_A);
        env.add(ROW_B, "Zähler B", "Data", DATA_DIR);
        env.add(GROUPS, "Gruppen", "Group Directory", ORG);
        env.add(SERVICE_DIR, "Dienste", "Service Directory", ROOT);
        env.add(CALC_SERVICE, "JECalc", "JECalc", SERVICE_DIR);
        env.add(STATUS_SERVICE, "JEStatus", "JEStatus", SERVICE_DIR);
        env.add(CALC, "Summe", "Calculation", DATA_DIR);
        env.add(INPUT, "a", "Input", CALC);
        env.add(STATIC_INPUT, "k", "Input", CALC);
        env.add(OUTPUT, "Ergebnis", "Output", CALC);
        env.add(CALC_ROW, "Summe Ergebnis", "Data", DATA_DIR);
        env.add(CONST_ROW, "Konstante", "Data", DATA_DIR);
        env.add(REPORT_DIR, "Berichte", "Directory", ORG);
        env.add(REPORT_LATE, "Monatsbericht", "Periodic Report", REPORT_DIR);
        env.add(REPORT_OK, "Tagesbericht", "Periodic Report", REPORT_DIR);
        env.add(REPORT_FAILED, "Wochenbericht", "Periodic Report", REPORT_DIR);
        env.add(OTHER_ORG, "Anderer Standort", "Organization", ROOT);
        env.add(OTHER_SOURCE_DIR, "Datenquellen", "Data Source Directory", OTHER_ORG);
        env.add(HIDDEN_SERVER, "Fremd", "Test Server", OTHER_SOURCE_DIR);

        now = DateTime.now();
        DateTime t0 = now.minusDays(10);
        /* services: JECalc ran 5 hours ago with a 15 min cycle (silent), JEStatus idle */
        env.sample(CALC_SERVICE, "Enable", t0, "true");
        env.sample(CALC_SERVICE, "Cycle Time", t0, "900000");
        env.sample(CALC_SERVICE, "Max Number Threads", t0, "4");
        env.sample(CALC_SERVICE, "Status", now.minusHours(7), "1");
        env.sample(CALC_SERVICE, "Status", now.minusHours(6), "2");
        env.sample(CALC_SERVICE, "Status", now.minusHours(5), "2");
        env.sample(STATUS_SERVICE, "Enable", t0, "true");
        env.sample(STATUS_SERVICE, "Status", now.minusDays(3), "1");

        /* data source with an error */
        env.sample(SERVER, "Enabled", t0, "true");
        env.sample(SERVER, "Latest reported", t0, "24");
        env.sample(SERVER, "Last Run", now.minusHours(1), now.minusHours(1).toString());
        env.samples.get(SERVER + ":Last Run").lastEntry().getValue().setNote("ERROR: Timeout | next: " + now.plusMinutes(14));
        env.sample(CHANNEL_A, "Last Readout", t0, now.minusHours(1).toString());
        env.sample(CHANNEL_A, "Target ID", t0, ROW_A + ":Value");

        /* raw row with values up to now, clean data 5 hours behind with 15 min period */
        for (int h = 48; h >= 0; h--) env.sample(ROW_A, "Value", now.minusHours(h), String.valueOf(h));
        env.sample(CLEAN_A, "Enabled", t0, "true");
        env.sample(CLEAN_A, "Period", t0, "PT15M");
        env.sample(CLEAN_A, "Value", now.minusHours(5), "1");

        /* calculation: input up to now, output 3 days behind; the static input is old and does not count */
        env.sample(CALC, "Enabled", t0, "true");
        env.sample(INPUT, "Input Data", t0, ROW_A + ":Value");
        env.sample(INPUT, "Input Data Type", t0, "PERIODIC");
        env.sample(STATIC_INPUT, "Input Data", t0, String.valueOf(CONST_ROW));
        env.sample(STATIC_INPUT, "Input Data Type", t0, "STATIC");
        env.sample(CONST_ROW, "Value", now.minusDays(300), "7");
        env.sample(OUTPUT, "Output", t0, CALC_ROW + ":Value");
        env.sample(CALC_ROW, "Period", t0, "PT1H");
        env.sample(CALC_ROW, "Value", now.minusDays(3), "1");

        /* reports: monthly two months behind, daily up to date, weekly with a failed on-demand run */
        env.sample(REPORT_LATE, "Enabled", t0, "true");
        env.sample(REPORT_LATE, "Schedule", t0, "MONTHLY");
        env.sample(REPORT_LATE, "Start Record", t0, now.minusMonths(3).withDayOfMonth(1).withTimeAtStartOfDay().toString());
        env.sample(REPORT_OK, "Enabled", t0, "true");
        env.sample(REPORT_OK, "Schedule", t0, "DAILY");
        env.sample(REPORT_OK, "Start Record", t0, now.withTimeAtStartOfDay().toString());
        env.sample(REPORT_FAILED, "Enabled", t0, "true");
        env.sample(REPORT_FAILED, "Schedule", t0, "WEEKLY");
        env.sample(REPORT_FAILED, "Start Record", t0, now.withTimeAtStartOfDay().toString());
        env.sample(REPORT_FAILED, "On Demand Request", now.minusDays(2),
                "{\"id\":\"r1\",\"start\":\"2026-11-02T00:00:00.000+01:00\",\"requestedBy\":100}");
        env.sample(REPORT_FAILED, "On Demand Status", now.minusDays(2).plusMinutes(5),
                "{\"id\":\"r1\",\"status\":\"RUNNING\"}");
        env.sample(REPORT_FAILED, "On Demand Status", now.minusDays(2).plusMinutes(9),
                "{\"id\":\"r1\",\"status\":\"FAILED\",\"message\":\"No data\"}");

        for (JsonObject object : new ArrayList<>(env.objects.values())) env.rights(object.getId(), true, true, true, true);
        env.rights(ROOT, false, false, false, false);
        for (long id : new long[]{OTHER_ORG, OTHER_SOURCE_DIR, HIDDEN_SERVER, SERVICE_DIR, CALC_SERVICE, STATUS_SERVICE}) {
            env.unreadable.add(id);
            env.writable.remove(id);
        }
        ctx = new WebObjects.Ctx(env, "de");
    }

    /** a JSON body (maps and null values included) */
    private static String body(Object... keyValues) throws Exception {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) map.put((String) keyValues[i], keyValues[i + 1]);
        return new ObjectMapper().writeValueAsString(map);
    }

    private static JsonSample sample(long millis, String value) {
        return WebEdit.sample(new DateTime(millis), value, null);
    }

    // ---------------------------------------------------------------- pure rules

    @Test
    public void stateFromStatus() {
        assertEquals("RUNNING", WebServices.stateOf(2L));
        assertEquals("IDLE", WebServices.stateOf(1L));
        assertEquals("STOPPED", WebServices.stateOf(0L));
        assertNull(WebServices.stateOf(null));
        assertNull(WebServices.stateOf(5L));
    }

    @Test
    public void statusRunFindsTheStartOfEqualValues() {
        long t = new DateTime(2026, 12, 1, 12, 0).getMillis();
        List<JsonSample> samples = Arrays.asList(sample(t, "2"), sample(t - HOUR, "2"), sample(t - 2 * HOUR, "2.0"),
                sample(t - 3 * HOUR, "1"), sample(t - 4 * HOUR, "2"));
        WebServices.StatusRun run = WebServices.statusRun(samples, 0);
        assertEquals(Long.valueOf(2), run.value);
        assertEquals(Long.valueOf(t), run.lastReport);
        assertEquals(Long.valueOf(t - 2 * HOUR), run.since);
        /* not before the window */
        assertEquals(Long.valueOf(t - HOUR), WebServices.statusRun(samples, t - HOUR - 1).since);
        WebServices.StatusRun none = WebServices.statusRun(Collections.emptyList(), 0);
        assertNull(none.value);
        assertNull(none.lastReport);
        assertNull(none.since);
    }

    @Test
    public void silentRule() {
        long now = new DateTime(2026, 12, 1, 12, 0).getMillis();
        /* 15 min cycle: 2 h minimum */
        assertEquals(2 * HOUR, WebServices.silentAfter(900_000L));
        assertEquals(3 * 6 * HOUR, WebServices.silentAfter(6 * HOUR));
        assertEquals(2 * HOUR, WebServices.silentAfter(null));
        assertTrue(WebServices.silent(true, true, "RUNNING", now - 2 * HOUR - 1, 900_000L, now));
        assertFalse(WebServices.silent(true, true, "RUNNING", now - 2 * HOUR, 900_000L, now));
        assertTrue(WebServices.silent(true, true, "IDLE", now - 3 * HOUR, null, now));
        assertFalse(WebServices.silent(true, true, "IDLE", now - 17 * HOUR, 6 * HOUR, now));
        /* not per run, disabled, stopped or without status */
        assertFalse(WebServices.silent(false, true, "RUNNING", now - 30 * HOUR, 900_000L, now));
        assertFalse(WebServices.silent(true, false, "RUNNING", now - 30 * HOUR, 900_000L, now));
        assertFalse(WebServices.silent(true, true, "STOPPED", now - 30 * HOUR, 900_000L, now));
        assertFalse(WebServices.silent(true, true, null, null, 900_000L, now));
    }

    @Test
    public void cycleValidation() throws Exception {
        ObjectMapper m = new ObjectMapper();
        assertEquals(10_000L, WebServices.validCycle(m.readTree("10000")));
        assertEquals(604_800_000L, WebServices.validCycle(m.readTree("604800000")));
        assertEquals(900_000L, WebServices.validCycle(m.readTree("\"900000\"")));
        for (String bad : Arrays.asList("9999", "604800001", "1500.5", "\"abc\"", "true", "null", "-1")) {
            assertEquals(bad, WebServices.CODE_BAD_CYCLE, code(() -> {
                WebServices.validCycle(m.readTree(bad));
                return null;
            }));
        }
    }

    @Test
    public void diskEntries() {
        Map<String, Object> root = WebServices.diskEntry("/ (/dev/sda1)", "/dev/sda1", "ext4", 1000, 250);
        assertEquals("/", root.get("mount"));
        assertEquals("/dev/sda1", root.get("name"));
        assertEquals(1000L, root.get("totalBytes"));
        assertEquals(250L, root.get("freeBytes"));
        assertEquals("D:\\", WebServices.diskEntry("Daten (D:)", "Daten", "NTFS", 10, 5).get("mount"));
        assertEquals("C:\\", WebServices.diskEntry("C:\\", "OS", "NTFS", 10, 5).get("mount"));
        assertNull(WebServices.diskEntry("/run (tmpfs)", "tmpfs", "tmpfs", 1000, 1000));
        assertNull(WebServices.diskEntry("/proc (proc)", "proc", "proc", 0, 0));
        assertNull(WebServices.diskEntry("/mnt/x (x)", "x", "ext4", 0, 0));
    }

    @Test
    public void cleanDataRules() {
        assertEquals(2 * HOUR, WebHealth.allowedLag(900_000L));
        assertEquals(4 * 24 * HOUR, WebHealth.allowedLag(2 * 24 * HOUR));
        assertEquals(2 * HOUR, WebHealth.allowedLag(null));
        assertEquals(2 * HOUR, WebHealth.allowedLag(0L));
        long raw = 100 * HOUR;
        assertTrue(WebHealth.cleanStuck(raw, null, 900_000L));
        assertTrue(WebHealth.cleanStuck(raw, raw - 2 * HOUR - 1, 900_000L));
        assertFalse(WebHealth.cleanStuck(raw, raw - 2 * HOUR, 900_000L));
        assertFalse(WebHealth.cleanStuck(raw, raw - 40 * HOUR, 24 * HOUR));
        assertTrue(WebHealth.cleanStuck(raw, raw - 49 * HOUR, 24 * HOUR));
        assertEquals(5 * HOUR, WebHealth.cleanLag(raw - 50 * HOUR, raw, raw - 5 * HOUR));
        assertEquals(50 * HOUR, WebHealth.cleanLag(raw - 50 * HOUR, raw, null));
    }

    @Test
    public void periodLengths() {
        long ref = new DateTime(2026, 3, 1, 0, 0, DateTimeZone.UTC).getMillis();
        assertEquals(Long.valueOf(900_000L), WebHealth.periodMs("PT15M", ref));
        assertEquals(Long.valueOf(0L), WebHealth.periodMs("PT0S", ref));
        /* February 2026 */
        assertEquals(Long.valueOf(28 * 24 * HOUR), WebHealth.periodMs("P1M", ref));
        assertNull(WebHealth.periodMs("monthly", ref));
        assertNull(WebHealth.periodMs(null, ref));
    }

    @Test
    public void calculationRules() {
        assertEquals(Long.valueOf(5), WebHealth.inputsLast(Arrays.asList(9L, null, 5L, 7L)));
        assertNull(WebHealth.inputsLast(Arrays.asList(null, null)));
        assertNull(WebHealth.inputsLast(Collections.emptyList()));
        long in = 100 * HOUR;
        assertFalse(WebHealth.outputStuck(null, null, 900_000L));
        assertTrue(WebHealth.outputStuck(in, null, 900_000L));
        assertTrue(WebHealth.outputStuck(in, in - 3 * HOUR, HOUR));
        assertFalse(WebHealth.outputStuck(in, in - 2 * HOUR, HOUR));
        assertFalse(WebHealth.outputStuck(in, in - 2 * HOUR, null));
        assertTrue(WebHealth.periodicInput(null));
        assertTrue(WebHealth.periodicInput("periodic"));
        assertFalse(WebHealth.periodicInput("STATIC"));
        assertFalse(WebHealth.periodicInput("ASYNC"));
    }

    @Test
    public void reportOverdue() {
        DateTimeZone zone = DateTimeZone.forID("Europe/Berlin");
        DateTime start = WebHealth.startRecord("2026-11-01T00:00:00.000+01:00", zone);
        assertEquals(new DateTime(2026, 12, 2, 0, 0, zone), WebHealth.overdueSince(start, "MONTHLY"));
        assertEquals(new DateTime(2026, 11, 9, 0, 0, zone), WebHealth.overdueSince(start, "weekly"));
        assertEquals(new DateTime(2026, 11, 3, 0, 0, zone), WebHealth.overdueSince(start, "DAILY"));
        assertEquals(new DateTime(2027, 2, 2, 0, 0, zone), WebHealth.overdueSince(start, "QUARTERLY"));
        assertNull(WebHealth.overdueSince(start, "CUSTOM"));
        assertNull(WebHealth.overdueSince(null, "DAILY"));
        assertNull(WebHealth.startRecord("not a date", zone));
    }

    @Test
    public void failedRequestsUseTheLatestStatus() {
        long t = new DateTime(2026, 12, 1, 12, 0).getMillis();
        List<JsonSample> requests = Arrays.asList(
                sample(t, "{\"id\":\"a\",\"start\":\"2026-11-01T00:00:00.000+01:00\"}"),
                sample(t + 1, "{\"id\":\"b\",\"start\":\"2026-10-01T00:00:00.000+02:00\"}"),
                sample(t + 2, "no json"));
        List<JsonSample> statuses = Arrays.asList(
                sample(t + 10, "{\"id\":\"a\",\"status\":\"FAILED\",\"message\":\"first\"}"),
                sample(t + 20, "{\"id\":\"a\",\"status\":\"DONE\"}"),
                sample(t + 15, "{\"id\":\"b\",\"status\":\"FAILED\",\"message\":\"Template missing\"}"),
                sample(t + 30, "{\"id\":\"c\",\"status\":\"FAILED\"}"));
        List<WebHealth.Failed> failed = WebHealth.failedRequests(requests, statuses);
        assertEquals(2, failed.size());
        assertEquals("c", failed.get(0).id);
        assertNull(failed.get(0).period);
        assertEquals("b", failed.get(1).id);
        assertEquals("Template missing", failed.get(1).message);
        assertEquals(new DateTime("2026-10-01T00:00:00.000+02:00").getMillis(), failed.get(1).period.getMillis());
        assertEquals(t + 1, failed.get(1).requestedAt.getMillis());
    }

    // ---------------------------------------------------------------- services

    @Test
    public void sysAdminSeesVersionsAndDisk() throws Exception {
        env.sysAdmin = true;
        Map<String, Object> result = WebServices.list(ctx);
        assertEquals(true, result.get("canWrite"));
        assertTrue(result.containsKey("disk"));
        List<Map<String, Object>> services = list(result.get("services"));
        assertEquals(2, services.size());
        Map<String, Object> calc = services.get(0);
        assertEquals(CALC_SERVICE, ((Number) calc.get("id")).longValue());
        assertEquals("SILENT", calc.get("state"));
        assertEquals(true, calc.get("perRun"));
        assertEquals(900_000L, calc.get("cycleMs"));
        assertEquals(4L, calc.get("maxThreads"));
        assertEquals(WebEdit.iso(now.minusHours(6).getMillis(), ctx.zone), calc.get("stateSince"));
        assertEquals(WebEdit.iso(now.minusHours(5).getMillis(), ctx.zone), calc.get("lastReport"));
        assertNotNull(map(calc.get("versions")).get("Enable"));
        Map<String, Object> status = services.get(1);
        assertEquals("IDLE", status.get("state"));
        assertEquals(false, status.get("perRun"));
        assertNull(status.get("cycleMs"));
        assertNull(map(status.get("versions")).get("Cycle Time"));
    }

    @Test
    public void leftOverServiceObjectIsUnused() throws Exception {
        env.sysAdmin = true;
        /* a second JECalc that reports, and a third one silent for 10 days */
        env.add(170, "JECalc B", "JECalc", SERVICE_DIR);
        env.sample(170, "Enable", now.minusDays(40), "true");
        env.sample(170, "Cycle Time", now.minusDays(40), "900000");
        env.sample(170, "Status", now.minusMinutes(3), "2");
        env.add(171, "JECalc C", "JECalc", SERVICE_DIR);
        env.sample(171, "Enable", now.minusDays(40), "true");
        env.sample(171, "Cycle Time", now.minusDays(40), "900000");
        env.sample(171, "Status", now.minusDays(10), "1");
        Map<Long, Object> states = new HashMap<>();
        for (Map<String, Object> service : list(WebServices.list(ctx).get("services"))) {
            states.put(((Number) service.get("id")).longValue(), service.get("state"));
        }
        assertEquals("RUNNING", states.get(170L));
        assertEquals("UNUSED", states.get(171L));
        /* silent for 5 hours only: a real outage, stays SILENT */
        assertEquals("SILENT", states.get(CALC_SERVICE));
    }

    @Test
    public void unusedRule() {
        long t = now.getMillis(), day = 24 * 3600 * 1000L;
        assertTrue(WebServices.unused("SILENT", t - 8 * day, true, t));
        assertTrue(WebServices.unused("SILENT", null, true, t));
        assertFalse(WebServices.unused("SILENT", t - 6 * day, true, t));
        assertFalse(WebServices.unused("SILENT", t - 8 * day, false, t));
        assertFalse(WebServices.unused("STOPPED", t - 8 * day, true, t));
    }

    @Test
    public void siteManagerSeesOnlyReadableServicesReadOnly() throws Exception {
        /* no read right on the service objects: none listed */
        Map<String, Object> result = WebServices.list(ctx);
        assertEquals(false, result.get("canWrite"));
        assertFalse(result.containsKey("disk"));
        assertTrue(list(result.get("services")).isEmpty());

        /* read right on one of them (e.g. the collector at the own site): only that one */
        env.unreadable.remove(CALC_SERVICE);
        List<Map<String, Object>> services = list(WebServices.list(ctx).get("services"));
        assertEquals(1, services.size());
        assertEquals(CALC_SERVICE, ((Number) services.get(0).get("id")).longValue());
        assertFalse(services.get(0).containsKey("versions"));
    }

    @Test
    public void othersAreRefused() throws Exception {
        env.writable.remove(GROUPS);
        assertEquals(403, status(env, () -> WebEdit.Reply.ok(WebServices.list(ctx))));
        assertEquals(403, status(env, () -> WebEdit.Reply.ok(WebHealth.health(ctx, null))));
    }

    @Test
    public void updateChecksVersionsAndLogs() throws Exception {
        String enableVersion = WebEdit.iso(now.minusDays(10).getMillis(), DateTimeZone.getDefault());
        /* site manager: 403 */
        assertEquals(403, status(env, () -> WebServices.update(ctx, CALC_SERVICE,
                body("enabled", false, "versions", Collections.singletonMap("Enable", enableVersion)))));
        env.sysAdmin = true;
        assertEquals(WebServices.CODE_BAD_CYCLE, code(() -> WebServices.update(ctx, CALC_SERVICE,
                body("cycleMs", 5000, "versions", Collections.singletonMap("Cycle Time", enableVersion)))));
        assertEquals(400, status(env, () -> WebServices.update(ctx, CALC_SERVICE, body("enabled", false))));
        assertEquals(WebServices.CODE_NOT_A_SERVICE, code(() -> WebServices.update(ctx, ROW_A,
                body("enabled", false, "versions", Collections.singletonMap("Enable", enableVersion)))));
        /* stale version: 409 with the current service */
        WebEdit.Reply conflict = WebServices.update(ctx, CALC_SERVICE,
                body("enabled", false, "versions", Collections.singletonMap("Enable", now.minusDays(11).toString())));
        assertEquals(409, conflict.status);
        assertEquals("true", env.latest(CALC_SERVICE, "Enable"));

        Map<String, Object> versions = new LinkedHashMap<>();
        versions.put("Enable", enableVersion);
        versions.put("Cycle Time", enableVersion);
        WebEdit.Reply ok = WebServices.update(ctx, CALC_SERVICE, body("enabled", false, "cycleMs", 60000, "versions", versions));
        assertEquals(200, ok.status);
        assertEquals("false", env.latest(CALC_SERVICE, "Enable"));
        assertEquals("60000", env.latest(CALC_SERVICE, "Cycle Time"));
        Map<String, Object> body = map(ok.body);
        assertEquals(false, body.get("enabled"));
        assertEquals(60000L, body.get("cycleMs"));
        /* disabled: no longer silent */
        assertEquals("RUNNING", body.get("state"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains(CALC_SERVICE + ":Enable|true -> false|web:service.update")));
        assertTrue(env.log.stream().anyMatch(l -> l.contains(CALC_SERVICE + ":Cycle Time|900000 -> 60000|web:service.update")));

        /* null version for an attribute without samples */
        WebEdit.Reply first = WebServices.update(ctx, STATUS_SERVICE,
                body("cycleMs", 600000, "versions", Collections.singletonMap("Cycle Time", null)));
        assertEquals(200, first.status);
    }

    // ---------------------------------------------------------------- health

    @Test
    public void filesWithParserErrorsOfTheLastWeekAreAProblem() throws Exception {
        /* a source without run error and without overdue channel, only a kept file */
        env.sample(SERVER, "Enabled", T0, "true");
        DateTime old = DateTime.now().minusDays(WebHealth.FAILED_FILE_DAYS + 1);
        env.samples.computeIfAbsent(CHANNEL_A + ":Failed Files", k -> new java.util.TreeMap<>())
                .put(old.getMillis(), WebEdit.sample(old, "alt.csv", "Datei: alt.csv\nZeile 2: Wert nicht lesbar"));
        Map<String, Object> source = byIdOrNull(list(map(WebHealth.health(ctx, null).get("sources")).get("items")), SERVER);
        assertTrue("older than a week: only the run error counts", source == null || source.get("lastFailedFile") == null);

        DateTime recent = DateTime.now().minusHours(2);
        env.samples.get(CHANNEL_A + ":Failed Files").put(recent.getMillis(), WebEdit.sample(recent, "neu.csv", "Datei: neu.csv\nZeile 2: Wert nicht lesbar"));
        source = byIdOrNull(list(map(WebHealth.health(ctx, null).get("sources")).get("items")), SERVER);
        assertNotNull(source);
        assertEquals(recent.getMillis(), new DateTime(source.get("lastFailedFile").toString()).getMillis());
    }

    private static Map<String, Object> byIdOrNull(List<Map<String, Object>> items, long id) {
        for (Map<String, Object> item : items) if (((Number) item.get("id")).longValue() == id) return item;
        return null;
    }

    @Test
    public void healthListsTheProblems() throws Exception {
        Map<String, Object> health = WebHealth.health(ctx, null);
        assertNotNull(health.get("checkedAt"));

        Map<String, Object> sources = map(health.get("sources"));
        assertEquals(1, sources.get("total"));
        Map<String, Object> source = list(sources.get("items")).get(0);
        assertEquals(SERVER, ((Number) source.get("id")).longValue());
        assertEquals("ERROR", source.get("state"));
        assertEquals("Timeout", source.get("message"));

        Map<String, Object> clean = map(health.get("cleanData"));
        assertEquals(1, clean.get("total"));
        Map<String, Object> row = list(clean.get("items")).get(0);
        assertEquals(CLEAN_A, ((Number) row.get("id")).longValue());
        assertEquals(ROW_A, ((Number) row.get("rawId")).longValue());
        assertEquals(5 * HOUR, row.get("lagMs"));
        assertEquals(900_000L, row.get("periodMs"));
        assertEquals(Arrays.asList("Musterwerk", "Messwerte", "Zähler A"), row.get("path"));
        assertEquals(true, row.get("canWrite"));

        Map<String, Object> calcs = map(health.get("calculations"));
        assertEquals(1, calcs.get("total"));
        Map<String, Object> calc = list(calcs.get("items")).get(0);
        assertEquals(CALC, ((Number) calc.get("id")).longValue());
        assertEquals(3 * 24 * HOUR, calc.get("lagMs"));
        assertEquals(WebEdit.iso(now.getMillis(), ctx.zone), calc.get("inputsLast"));
        assertEquals(CALC_ROW, ((Number) list(calc.get("outputs")).get(0).get("id")).longValue());

        Map<String, Object> reports = map(health.get("reports"));
        assertEquals(2, reports.get("total"));
        List<Map<String, Object>> items = list(reports.get("items"));
        assertEquals(REPORT_LATE, ((Number) items.get(0).get("id")).longValue());
        assertNotNull(items.get(0).get("overdueSince"));
        assertEquals("MONTHLY", items.get(0).get("schedule"));
        assertEquals(REPORT_FAILED, ((Number) items.get(1).get("id")).longValue());
        assertNull(items.get(1).get("overdueSince"));
        Map<String, Object> failed = list(items.get(1).get("failedRequests")).get(0);
        assertEquals("No data", failed.get("message"));
        assertNotNull(failed.get("period"));
    }

    @Test
    public void healthSkipsDisabledAndAsynchronousRows() throws Exception {
        env.sample(CLEAN_A, "Period", now.minusDays(1), "PT0S");
        env.sample(CALC, "Enabled", now.minusDays(1), "false");
        env.sample(SERVER, "Enabled", now.minusDays(1), "false");
        Map<String, Object> health = WebHealth.health(ctx, null);
        assertEquals(0, map(health.get("cleanData")).get("total"));
        assertEquals(0, map(health.get("calculations")).get("total"));
        assertEquals(0, map(health.get("sources")).get("total"));
    }

    @Test
    public void healthOfASiteOutsideTheManagedSitesIsEmpty() throws Exception {
        env.unreadable.remove(OTHER_ORG);
        Map<String, Object> health = WebHealth.health(ctx, OTHER_ORG);
        assertEquals(0, map(health.get("cleanData")).get("total"));
        assertEquals(0, map(health.get("reports")).get("total"));
        /* not readable: 404 */
        env.unreadable.add(OTHER_ORG);
        assertEquals(404, status(env, () -> WebEdit.Reply.ok(WebHealth.health(ctx, OTHER_ORG))));
    }
}
