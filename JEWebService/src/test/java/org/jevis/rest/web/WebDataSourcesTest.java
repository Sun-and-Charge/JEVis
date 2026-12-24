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

import org.jevis.api.JEVisConstants.ClassRelationship;
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonObject;
import org.joda.time.DateTime;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.WebObjectsTest.*;
import static org.junit.Assert.*;

/** E10.4 data source overview, target objects, trigger, sources of a row and new target objects; neutral test data. */
public class WebDataSourcesTest {

    static final long ROOT = 1, ORG = 10, DATA_DIR = 11, SOURCE_DIR = 12, OTHER_ORG = 13, OTHER_SOURCE_DIR = 14;
    static final long SERVER = 20, CHANNEL_DIR = 21, CHANNEL_A = 22, CHANNEL_B = 23, CSV_CHANNEL = 24, POINT = 25, POINT_MISSING = 26;
    static final long SERVER_IDLE = 27, PLAIN_SOURCE = 28;
    static final long ROW_A = 30, ROW_B = 31, CLEAN_A = 32, TEXT_ROW = 33, ALARM = 40, HIDDEN_SERVER = 50;
    static final DateTime T0 = new DateTime(2026, 12, 1, 0, 0);

    private WebObjectsTest.Fake env;
    private WebObjects.Ctx ctx;

    static void dataCollectorClasses(WebObjectsTest.Fake env) {
        cls(env, "System", false);
        cls(env, "Directory", false);
        cls(env, "Organization", false);
        cls(env, "Data Directory", false);
        cls(env, "Data Source Directory", false);
        cls(env, "Channel Directory", false);
        cls(env, "Data Source", false,
                type("Data Source", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 0),
                type("Data Source", "Timezone", PrimitiveType.STRING, "Time Zone", 1),
                type("Data Source", "Last Run", PrimitiveType.STRING, "Date Time", 2),
                type("Data Source", "Cycle Time", PrimitiveType.LONG, null, 3),
                type("Data Source", "Latest reported", PrimitiveType.LONG, null, 4));
        cls(env, "Data Server", false,
                type("Data Server", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 0),
                type("Data Server", "Timezone", PrimitiveType.STRING, "Time Zone", 1),
                type("Data Server", "Last Run", PrimitiveType.STRING, "Date Time", 2),
                type("Data Server", "Cycle Time", PrimitiveType.LONG, null, 3),
                type("Data Server", "Latest reported", PrimitiveType.LONG, null, 4),
                type("Data Server", "Manual Trigger", PrimitiveType.BOOLEAN, "Check Box", 5));
        cls(env, "Test Server", false,
                type("Test Server", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 0),
                type("Test Server", "Timezone", PrimitiveType.STRING, "Time Zone", 1),
                type("Test Server", "Last Run", PrimitiveType.STRING, "Date Time", 2),
                type("Test Server", "Cycle Time", PrimitiveType.LONG, null, 3),
                type("Test Server", "Latest reported", PrimitiveType.LONG, null, 4),
                type("Test Server", "Manual Trigger", PrimitiveType.BOOLEAN, "Check Box", 5),
                type("Test Server", "Password", PrimitiveType.STRING, "Password", 6));
        cls(env, "Channel", false, type("Channel", "Last Readout", PrimitiveType.STRING, "Date Time", 0));
        cls(env, "Test Channel", false,
                type("Test Channel", "Last Readout", PrimitiveType.STRING, "Date Time", 0),
                type("Test Channel", "Node ID", PrimitiveType.STRING, "Text", 1),
                type("Test Channel", "Target ID", PrimitiveType.STRING, "Attribute Target", 2),
                type("Test Channel", "Secret", PrimitiveType.STRING, "Password", 3));
        cls(env, "CSV Channel", false,
                type("CSV Channel", "Last Readout", PrimitiveType.STRING, "Date Time", 0),
                type("CSV Channel", "Path", PrimitiveType.STRING, "Text", 1));
        cls(env, "CSV Data Point", false,
                type("CSV Data Point", "Target", PrimitiveType.STRING, "Attribute Target", 0),
                type("CSV Data Point", "Value Index", PrimitiveType.LONG, null, 1));
        cls(env, "Data", false,
                type("Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Data", "Period", PrimitiveType.STRING, "Period", 1));
        cls(env, "Clean Data", false,
                type("Clean Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0),
                type("Clean Data", "Period", PrimitiveType.STRING, "Period", 1));
        cls(env, "String Data", false, type("String Data", "Value", PrimitiveType.STRING, "Text", 0));
        cls(env, "Limit Alarm", false, type("Limit Alarm", "Target", PrimitiveType.STRING, "Object Target", 0));

        for (String dir : Arrays.asList("Data Directory", "Data Source Directory", "Channel Directory")) {
            classRel(env, dir, "Directory", ClassRelationship.INHERIT);
        }
        classRel(env, "Data Directory", "Organization", ClassRelationship.OK_PARENT);
        classRel(env, "Data Source Directory", "Organization", ClassRelationship.OK_PARENT);
        classRel(env, "Data Server", "Data Source", ClassRelationship.INHERIT);
        classRel(env, "Test Server", "Data Server", ClassRelationship.INHERIT);
        classRel(env, "Data Source", "Data Source Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Channel Directory", "Test Server", ClassRelationship.OK_PARENT);
        classRel(env, "Test Channel", "Channel", ClassRelationship.INHERIT);
        classRel(env, "CSV Channel", "Channel", ClassRelationship.INHERIT);
        classRel(env, "Test Channel", "Channel Directory", ClassRelationship.OK_PARENT);
        classRel(env, "CSV Channel", "Channel Directory", ClassRelationship.OK_PARENT);
        classRel(env, "CSV Data Point", "CSV Channel", ClassRelationship.OK_PARENT);
        classRel(env, "Clean Data", "Data", ClassRelationship.INHERIT);
        classRel(env, "Data", "Data Directory", ClassRelationship.OK_PARENT);
        classRel(env, "String Data", "Data Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Clean Data", "Data", ClassRelationship.OK_PARENT);
        classRel(env, "Limit Alarm", "Data", ClassRelationship.OK_PARENT);
    }

    @Before
    public void setUp() {
        env = new WebObjectsTest.Fake();
        dataCollectorClasses(env);
        env.add(ROOT, "System", "System", null);
        env.add(ORG, "Musterwerk", "Organization", ROOT);
        env.add(DATA_DIR, "Messwerte", "Data Directory", ORG);
        env.add(SOURCE_DIR, "Datenquellen", "Data Source Directory", ORG);
        env.add(SERVER, "Leitsystem", "Test Server", SOURCE_DIR);
        env.add(CHANNEL_DIR, "Kanäle", "Channel Directory", SERVER);
        env.add(CHANNEL_A, "Kanal A", "Test Channel", CHANNEL_DIR);
        env.add(CHANNEL_B, "Kanal B", "Test Channel", CHANNEL_DIR);
        env.add(CSV_CHANNEL, "Dateiablage", "CSV Channel", CHANNEL_DIR);
        env.add(POINT, "Spalte 2", "CSV Data Point", CSV_CHANNEL);
        env.add(POINT_MISSING, "Spalte 3", "CSV Data Point", CSV_CHANNEL);
        env.add(SERVER_IDLE, "Altanlage", "Test Server", SOURCE_DIR);
        env.add(PLAIN_SOURCE, "Ohne Auslöser", "Data Source", SOURCE_DIR);
        env.add(ROW_A, "Zähler A", "Data", DATA_DIR);
        env.add(ROW_B, "Zähler B", "Data", DATA_DIR);
        env.add(CLEAN_A, "Zähler A bereinigt", "Clean Data", ROW_A);
        env.add(TEXT_ROW, "Status", "String Data", DATA_DIR);
        env.add(ALARM, "Grenzwert", "Limit Alarm", ROW_A);
        env.add(OTHER_ORG, "Anderer Standort", "Organization", ROOT);
        env.add(OTHER_SOURCE_DIR, "Datenquellen", "Data Source Directory", OTHER_ORG);
        env.add(HIDDEN_SERVER, "Fremd", "Test Server", OTHER_SOURCE_DIR);

        DateTime now = DateTime.now();
        env.sample(SERVER, "Enabled", T0, "true");
        env.sample(SERVER, "Cycle Time", T0, "900000");
        env.sample(SERVER, "Timezone", T0, "Europe/Berlin");
        env.sample(SERVER, "Latest reported", T0, "24");
        env.sample(SERVER, "Last Run", T0.plusHours(1), T0.plusHours(1).toString());
        env.samples.get(SERVER + ":Last Run").lastEntry().getValue().setNote("ERROR: Timeout | next: 2026-12-01T01:15:00.000+01:00");
        env.sample(SERVER_IDLE, "Enabled", T0, "false");
        env.sample(CHANNEL_A, "Last Readout", T0, now.minusHours(1).toString());
        env.sample(CHANNEL_A, "Target ID", T0, ROW_A + ":Value");
        env.sample(CHANNEL_B, "Last Readout", T0, now.minusHours(48).toString());
        env.sample(CHANNEL_B, "Target ID", T0, "");
        env.sample(POINT, "Target", T0, String.valueOf(ROW_B));
        env.sample(POINT_MISSING, "Target", T0, "999:Value");
        env.sample(ALARM, "Target", T0, ROW_A + ":Value");

        for (JsonObject object : new ArrayList<>(env.objects.values())) env.rights(object.getId(), true, true, true, true);
        env.rights(ROOT, false, false, false, false);
        for (long id : new long[]{OTHER_ORG, OTHER_SOURCE_DIR, HIDDEN_SERVER}) {
            env.unreadable.add(id);
            env.writable.remove(id);
        }
        ctx = new WebObjects.Ctx(env, "de");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    static Map<String, Object> byId(List<Map<String, Object>> list, long id) {
        for (Map<String, Object> m : list) {
            if (((Number) m.get("id")).longValue() == id) return m;
        }
        return null;
    }

    // ---------------------------------------------------------------- last run and overdue

    @Test
    public void filesWithParserErrorsAreListedNewestFirst() throws Exception {
        DateTime older = DateTime.now().minusDays(3), newer = DateTime.now().minusHours(2);
        env.samples.computeIfAbsent(CHANNEL_A + ":Failed Files", k -> new java.util.TreeMap<>()).put(older.getMillis(),
                WebEdit.sample(older, "tag-1.csv", "Datei: tag-1.csv · 120 Bytes · abc\nZeile 3, Spalte 7: Wert nicht lesbar"));
        env.samples.computeIfAbsent(CHANNEL_B + ":Failed Files", k -> new java.util.TreeMap<>()).put(newer.getMillis(),
                WebEdit.sample(newer, "tag-2.csv", "Datei: tag-2.csv · 80 Bytes · def\nZeile 4: Datum/Zeit nicht lesbar"));

        Map<String, Object> detail = WebDataSources.detail(ctx, SERVER);
        List<Map<String, Object>> files = list(detail.get("failedFiles"));
        assertEquals(2, files.size());
        assertEquals("tag-2.csv", files.get(0).get("name"));
        assertEquals(CHANNEL_B, ((Number) map(files.get(0).get("channel")).get("id")).longValue());
        assertEquals("Zeile 4: Datum/Zeit nicht lesbar", files.get(0).get("errors"));
        assertEquals("Datei: tag-2.csv · 80 Bytes · def", files.get(0).get("info"));
        assertEquals(new DateTime(detail.get("lastFailedFile").toString()).getMillis(), newer.getMillis());

        Map<String, Object> listed = byId(list(WebDataSources.list(ctx, null).get("sources")), SERVER);
        assertNotNull(listed.get("lastFailedFile"));
        assertNull("the list carries only the newest time", listed.get("failedFiles"));
    }

    @Test
    public void runStateFromTheNote() {
        WebDataSources.RunState ok = WebDataSources.runState("OK | next: 2026-12-03T10:15:00.000+01:00");
        assertEquals("OK", ok.state);
        assertNull(ok.message);
        assertEquals(new DateTime("2026-12-03T10:15:00.000+01:00").getMillis(), ok.next.getMillis());

        WebDataSources.RunState error = WebDataSources.runState("ERROR: SocketTimeoutException: Read timed out | next: 2026-12-03T10:15:00.000+01:00");
        assertEquals("ERROR", error.state);
        assertEquals("SocketTimeoutException: Read timed out", error.message);
        assertNotNull(error.next);

        WebDataSources.RunState plainError = WebDataSources.runState("ERROR | next: 2026-12-03T10:15:00.000+01:00");
        assertEquals("ERROR", plainError.state);
        assertNull(plainError.message);

        /* a message containing the separator keeps everything before the last one */
        assertEquals("a | b", WebDataSources.runState("ERROR: a | b | next: 2026-12-03T10:15:00.000+01:00").message);

        WebDataSources.RunState idle = WebDataSources.runState("IDLE: 2026-12-03T11:00:00.000+01:00");
        assertEquals("IDLE", idle.state);
        assertEquals(new DateTime("2026-12-03T11:00:00.000+01:00").getMillis(), idle.next.getMillis());

        WebDataSources.RunState unparsable = WebDataSources.runState("OK | next: bald");
        assertEquals("OK", unparsable.state);
        assertNull(unparsable.next);

        assertNull(WebDataSources.runState(null).state);
        assertNull(WebDataSources.runState("irgendwas").state);
    }

    /**
     * ReadoutCheck for every kind of driver (as JEStatus): channels with their own target (OPC UA, Loytec, JEVis
     * server, Revolution Pi with "Target ID"; DWD, SQL, EC-Predictor, VIDA350 with "Target"), file channels with data
     * points (FTP, sFTP, HTTP, SOAP, e-mail, local folder with CSV/XML/JSON/XLSX/MSCONS points), e-invoice channels
     * without target objects, multi-row targets, asynchronous rows, disabled and nested sources, source and service
     * limits.
     */
    @Test
    public void overdueForEveryKindOfDriver() throws Exception {
        long mix = 60, dir = 61, opc = 62, opcStatus = 63, dwd = 64, ecp = 65, ftp = 66, csvFresh = 67, csvStale = 68;
        long invoice = 69, never = 70, multi = 71, async = 72, nested = 73, nestedChannel = 74, service = 75;
        long rQuarter = 80, rStale = 81, rDay = 82, rForecast = 83, rAsync = 84;
        cls(env, "JEStatus", false, type("JEStatus", "Latest reported", PrimitiveType.LONG, null, 0));
        cls(env, "E-Invoice Parser", false, type("E-Invoice Parser", "Target Directory", PrimitiveType.STRING, "Object Target", 0));
        DateTime now = DateTime.now();
        env.add(mix, "Mischbetrieb", "Test Server", SOURCE_DIR);
        env.add(dir, "Kanäle", "Channel Directory", mix);
        env.add(opc, "OPC Zähler", "Test Channel", dir);
        env.add(opcStatus, "OPC nur Status", "Test Channel", dir);
        env.add(dwd, "DWD Tageswerte", "Test Channel", dir);
        env.add(ecp, "Prognose", "Test Channel", dir);
        env.add(ftp, "FTP Tagesdatei", "CSV Channel", dir);
        env.add(csvFresh, "Spalte frisch", "CSV Data Point", ftp);
        env.add(csvStale, "Spalte alt", "CSV Data Point", ftp);
        env.add(invoice, "Rechnungen", "CSV Channel", dir);
        env.add(invoice + 100, "E-Rechnung", "E-Invoice Parser", invoice);
        env.add(never, "Neu", "Test Channel", dir);
        env.add(multi, "Mehrere Reihen", "Test Channel", dir);
        env.add(async, "Ereignisse", "Test Channel", dir);
        env.add(nested, "Unterquelle", "Test Server", dir);
        env.add(nestedChannel, "Unterkanal", "Test Channel", nested);
        env.add(service, "JEStatus", "JEStatus", ROOT);
        for (long r : new long[]{rQuarter, rStale, rDay, rForecast, rAsync}) env.add(r, "Reihe " + r, "Data", DATA_DIR);
        for (JsonObject object : new ArrayList<>(env.objects.values())) env.rights(object.getId(), true, true, true, true);
        env.rights(ROOT, false, false, false, false);

        env.sample(mix, "Enabled", T0, "true");
        env.sample(nested, "Enabled", T0, "false");
        env.sample(service, "Latest reported", T0, "24");
        env.sample(rQuarter, "Period", T0, "PT15M");
        env.sample(rQuarter, "Value", now.minusMinutes(30), "1");
        env.sample(rStale, "Period", T0, "PT15M");
        env.sample(rStale, "Value", now.minusDays(3), "1");
        env.sample(rDay, "Period", T0, "P1D");
        env.sample(rDay, "Value", now.minusHours(40), "1");
        env.sample(rForecast, "Period", T0, "PT15M");
        env.sample(rForecast, "Value", now.plusDays(2), "1");
        env.sample(rAsync, "Period", T0, "PT0S");
        env.sample(rAsync, "Value", now.minusDays(20), "1");

        /* OPC UA / Loytec: read an hour ago, row fresh */
        env.sample(opc, "Target ID", T0, rQuarter + ":Value");
        env.sample(opc, "Last Readout", T0, now.minusHours(1).toString());
        /* status values only: the readout goes on, the row stopped three days ago */
        env.sample(opcStatus, "Target ID", T0, String.valueOf(rStale));
        env.sample(opcStatus, "Last Readout", T0, now.minusMinutes(10).toString());
        /* DWD daily values: "Last Readout" is the time of the newest value, 40 h ago */
        env.sample(dwd, "Target ID", T0, String.valueOf(rDay));
        env.sample(dwd, "Last Readout", T0, now.minusHours(40).toString());
        /* EC-Predictor: forecast in the future */
        env.sample(ecp, "Target ID", T0, String.valueOf(rForecast));
        env.sample(ecp, "Last Readout", T0, now.plusDays(2).toString());
        /* file channel: one column fresh, one stopped */
        env.sample(ftp, "Last Readout", T0, now.minusHours(2).toString());
        env.sample(csvFresh, "Target", T0, String.valueOf(rQuarter));
        env.sample(csvStale, "Target", T0, rStale + ":Value");
        /* e-invoice channel: read once a month, no target object, not checked */
        env.sample(invoice, "Last Readout", T0, now.minusDays(25).toString());
        /* a new channel that never read anything */
        env.sample(never, "Target ID", T0, String.valueOf(rQuarter));
        /* several rows in one target: one stopped */
        env.sample(multi, "Target ID", T0, rQuarter + ":Value;" + rStale + ":Value");
        env.sample(multi, "Last Readout", T0, now.minusHours(1).toString());
        /* asynchronous row: old values, the readout decides */
        env.sample(async, "Target ID", T0, String.valueOf(rAsync));
        env.sample(async, "Last Readout", T0, now.minusHours(2).toString());
        /* nested source disabled: not checked although never read */
        env.sample(nestedChannel, "Target ID", T0, String.valueOf(rStale));
        ctx = new WebObjects.Ctx(env, "de");

        Map<String, Object> detail = WebDataSources.detail(ctx, mix);
        assertNull("no own value", detail.get("latestReportedHours"));
        assertEquals("the JEStatus service value", 24L, detail.get("limitHours"));
        Map<String, Object> reasons = new LinkedHashMap<>();
        for (Map<String, Object> t : list(detail.get("targets"))) reasons.put((String) t.get("name"), t.get("overdueReason"));
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("Spalte alt", "ROW_LATE");
        expected.put("Spalte frisch", null);
        expected.put("DWD Tageswerte", null);
        expected.put("Ereignisse", null);
        expected.put("Mehrere Reihen", "ROW_LATE");
        expected.put("Neu", "NO_READOUT");
        expected.put("OPC nur Status", "ROW_LATE");
        expected.put("OPC Zähler", null);
        expected.put("Prognose", null);
        assertEquals("e-invoice channel and the nested source not listed", expected, reasons);
        assertEquals(4, map(detail.get("channels")).get("overdue"));

        /* the asynchronous channel is late once its readout is older than the limit */
        env.sample(async, "Last Readout", T0.plusDays(1), now.minusHours(30).toString());
        /* an own limit of the source wins; the daily channel keeps its grace of two days */
        env.sample(mix, "Latest reported", T0, "1");
        detail = WebDataSources.detail(ctx, mix);
        assertEquals(1L, detail.get("limitHours"));
        assertEquals("READOUT_LATE", byName(list(detail.get("targets")), "Ereignisse").get("overdueReason"));
        assertNull(byName(list(detail.get("targets")), "DWD Tageswerte").get("overdueReason"));
        /* 0 switches the check off */
        env.sample(mix, "Latest reported", T0.plusDays(1), "0");
        assertEquals(0, map(WebDataSources.detail(ctx, mix).get("channels")).get("overdue"));
        /* disabled sources are not checked */
        env.sample(mix, "Latest reported", T0.plusDays(2), "24");
        env.sample(mix, "Enabled", T0.plusDays(1), "false");
        assertEquals(0, map(WebDataSources.detail(ctx, mix).get("channels")).get("overdue"));
        /* the nested source on its own once enabled: never read */
        env.sample(nested, "Enabled", T0.plusDays(1), "true");
        assertEquals("NO_READOUT", list(WebDataSources.detail(ctx, nested).get("targets")).get(0).get("overdueReason"));
    }

    static Map<String, Object> byName(List<Map<String, Object>> list, String name) {
        for (Map<String, Object> m : list) {
            if (name.equals(m.get("name"))) return m;
        }
        return null;
    }

    // ---------------------------------------------------------------- overview and detail

    @Test
    public void overviewListsReadableSourcesWithState() throws Exception {
        List<Map<String, Object>> sources = list(WebDataSources.list(ctx, null).get("sources"));
        assertEquals(Arrays.asList("Altanlage", "Leitsystem", "Ohne Auslöser"), names(sources));
        Map<String, Object> server = byId(sources, SERVER);
        assertEquals("Test Server", server.get("className"));
        assertEquals(Arrays.asList("Musterwerk", "Datenquellen"), server.get("path"));
        assertEquals(true, server.get("enabled"));
        assertEquals(false, server.get("manualTrigger"));
        assertEquals(true, server.get("hasManualTrigger"));
        assertEquals(900000L, server.get("cycleMs"));
        assertEquals("Europe/Berlin", server.get("timezone"));
        assertEquals("ERROR", server.get("lastRunState"));
        assertEquals("Timeout", server.get("lastRunMessage"));
        assertEquals(new DateTime("2026-12-01T01:15:00.000+01:00").getMillis(), new DateTime(server.get("nextRun")).getMillis());
        assertEquals(T0.plusHours(1).getMillis(), new DateTime(server.get("lastRun")).getMillis());
        assertEquals(24L, server.get("latestReportedHours"));
        Map<String, Object> channels = map(server.get("channels"));
        assertEquals(4, channels.get("total"));
        assertEquals("both points of the channel without readout; channel B has no target and is not checked", 2, channels.get("overdue"));
        assertEquals(1, channels.get("withoutTarget"));
        assertNull("not in the overview", server.get("targets"));

        Map<String, Object> idle = byId(sources, SERVER_IDLE);
        assertEquals(false, idle.get("enabled"));
        assertNull(idle.get("lastRun"));
        assertNull(idle.get("lastRunState"));
        assertEquals(0, map(idle.get("channels")).get("total"));
        assertEquals(false, byId(sources, PLAIN_SOURCE).get("hasManualTrigger"));

        /* site filter */
        assertEquals(3, list(WebDataSources.list(ctx, ORG).get("sources")).size());
        assertEquals(0, list(WebDataSources.list(ctx, DATA_DIR).get("sources")).size());
        assertEquals(404, status(env, () -> WebEdit.Reply.ok(WebDataSources.list(ctx, OTHER_ORG))));

        /* a Sys Admin sees the other site too */
        env.sysAdmin = true;
        assertEquals(4, list(WebDataSources.list(new WebObjects.Ctx(env, "de"), null).get("sources")).size());
    }

    static List<String> names(List<Map<String, Object>> list) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> m : list) names.add((String) m.get("name"));
        return names;
    }

    @Test
    public void detailListsTargetObjectsInTreeOrder() throws Exception {
        Map<String, Object> detail = WebDataSources.detail(ctx, SERVER);
        List<Map<String, Object>> targets = list(detail.get("targets"));
        assertEquals("tree order: Dateiablage before Kanal A", Arrays.asList("Spalte 2", "Spalte 3", "Kanal A", "Kanal B"), names(targets));

        Map<String, Object> a = targets.get(2);
        assertEquals("Target ID", a.get("targetAttribute"));
        assertEquals(CHANNEL_A, ((Number) map(a.get("channel")).get("id")).longValue());
        assertEquals(Collections.singletonList("Kanäle"), a.get("path"));
        assertEquals(false, a.get("overdue"));
        assertNotNull(a.get("lastReadout"));
        Map<String, Object> target = list(a.get("targets")).get(0);
        assertEquals(ROW_A, ((Number) target.get("id")).longValue());
        assertEquals("Value", target.get("attribute"));
        assertEquals("Zähler A", target.get("name"));
        assertEquals(Arrays.asList("Musterwerk", "Messwerte"), target.get("path"));
        assertEquals("Data", target.get("className"));
        assertEquals(false, target.get("missing"));
        assertEquals(true, a.get("canWrite"));

        Map<String, Object> b = targets.get(3);
        assertEquals("no target: not checked", false, b.get("overdue"));
        assertTrue(list(b.get("targets")).isEmpty());

        Map<String, Object> point = targets.get(0);
        assertEquals(CSV_CHANNEL, ((Number) map(point.get("channel")).get("id")).longValue());
        assertEquals(Arrays.asList("Kanäle", "Dateiablage"), point.get("path"));
        assertNull(point.get("lastReadout"));
        assertEquals(true, point.get("overdue"));
        assertEquals("a target without attribute means Value", "Value", list(point.get("targets")).get(0).get("attribute"));

        /* containers for new channels: directories and file channels, not target objects */
        List<Map<String, Object>> containers = list(detail.get("containers"));
        assertEquals("Kanäle", containers.get(0).get("name"));
        assertEquals(Collections.emptyList(), containers.get(0).get("path"));
        assertTrue(names(containers).contains("Dateiablage"));
        assertFalse(names(containers).contains("Kanal A"));

        Map<String, Object> missing = list(targets.get(1).get("targets")).get(0);
        assertEquals(999L, ((Number) missing.get("id")).longValue());
        assertEquals(true, missing.get("missing"));
        assertNull(missing.get("name"));

        /* unreadable target objects are not listed */
        env.unreadable.add(POINT_MISSING);
        assertEquals(3, list(WebDataSources.detail(new WebObjects.Ctx(env, "de"), SERVER).get("targets")).size());

        assertEquals("NOT_A_DATA_SOURCE", code(() -> WebEdit.Reply.ok(WebDataSources.detail(ctx, ROW_A))));
        assertEquals("404", code(() -> WebEdit.Reply.ok(WebDataSources.detail(ctx, HIDDEN_SERVER))));
    }

    @Test
    public void detailListsMissingDaysOfQuarterHourRows() throws Exception {
        /* R08: row B (quarter hours) complete for a week except three days ago; row A without period: not checked */
        env.sample(ROW_B, "Period", T0, "PT15M");
        org.joda.time.DateTimeZone zone = ctx.zone;
        org.joda.time.LocalDate today = DateTime.now(zone).toLocalDate();
        org.joda.time.LocalDate gap = today.minusDays(3);
        for (org.joda.time.LocalDate day = today.minusDays(7); day.isBefore(today); day = day.plusDays(1)) {
            if (day.equals(gap)) continue;
            DateTime t = day.toDateTimeAtStartOfDay(zone), end = day.plusDays(1).toDateTimeAtStartOfDay(zone);
            for (; t.isBefore(end); t = t.plusMinutes(15)) env.sample(ROW_B, "Value", t, "1");
        }
        List<Map<String, Object>> targets = list(WebDataSources.detail(ctx, SERVER).get("targets"));
        Map<String, Object> rowB = list(targets.get(0).get("targets")).get(0);
        Map<String, Object> missing = map(rowB.get("missingDays"));
        assertEquals(1, missing.get("count"));
        Map<String, Object> day = list(missing.get("days")).get(0);
        assertEquals(gap.toString(), day.get("date"));
        assertEquals(0, day.get("found"));
        assertEquals(today.minusDays(1).toString(), missing.get("until"));
        assertNull("no period: not checked", list(targets.get(2).get("targets")).get(0).get("missingDays"));
    }

    @Test
    public void missingDaysAreCountedInTheSiteZone() throws Exception {
        /* R08 live: the server runs in UTC, the site in Europe/Berlin; complete local days must not lose their last hour */
        org.joda.time.DateTimeZone site = org.joda.time.DateTimeZone.forID("Pacific/Kiritimati");
        env.siteZone = site;
        env.sample(ROW_B, "Period", T0, "PT15M");
        org.joda.time.LocalDate today = DateTime.now(site).toLocalDate();
        for (org.joda.time.LocalDate day = today.minusDays(5); day.isBefore(today); day = day.plusDays(1)) {
            DateTime t = day.toDateTimeAtStartOfDay(site), end = day.plusDays(1).toDateTimeAtStartOfDay(site);
            for (; t.isBefore(end); t = t.plusMinutes(15)) env.sample(ROW_B, "Value", t, "1");
        }
        Map<String, Object> rowB = list(list(WebDataSources.detail(ctx, SERVER).get("targets")).get(0).get("targets")).get(0);
        Map<String, Object> missing = map(rowB.get("missingDays"));
        assertEquals(String.valueOf(missing.get("days")), 0, missing.get("count"));
        assertEquals(today.minusDays(1).toString(), missing.get("until"));
    }

    // ---------------------------------------------------------------- trigger

    @Test
    public void triggerNeedsWriteRight() throws Exception {
        WebEdit.Reply reply = WebDataSources.trigger(ctx, SERVER);
        assertEquals(200, reply.status);
        assertEquals(true, map(reply.body).get("manualTrigger"));
        assertEquals("true", env.latest(SERVER, "Manual Trigger"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains(SERVER + ":Manual Trigger") && l.contains("web:admin-datasource-trigger")));
        assertEquals(true, byId(list(WebDataSources.list(ctx, null).get("sources")), SERVER).get("manualTrigger"));

        env.writable.remove(SERVER_IDLE);
        assertEquals("RIGHTS", code(() -> WebDataSources.trigger(ctx, SERVER_IDLE)));
        assertNull(env.latest(SERVER_IDLE, "Manual Trigger"));
        assertEquals("INVALID_VALUE", code(() -> WebDataSources.trigger(ctx, PLAIN_SOURCE)));
        assertEquals("NOT_A_DATA_SOURCE", code(() -> WebDataSources.trigger(ctx, CHANNEL_A)));
        env.interactive = false;
        assertEquals(403, status(env, () -> WebDataSources.trigger(ctx, SERVER)));
    }

    // ---------------------------------------------------------------- sources of a data row

    @Test
    public void sourcesOfADataRow() throws Exception {
        List<Map<String, Object>> sources = list(WebObjects.object(ctx, ROW_A).get("sources"));
        assertEquals("the alarm target is not a source", 1, sources.size());
        Map<String, Object> source = sources.get(0);
        assertEquals(CHANNEL_A, ((Number) source.get("id")).longValue());
        assertEquals("Kanal A", source.get("name"));
        assertEquals("Test Channel", source.get("className"));
        assertEquals(SERVER, ((Number) map(source.get("dataSource")).get("id")).longValue());
        assertEquals("Value", source.get("attribute"));
        assertEquals("Target ID", source.get("targetAttribute"));

        List<Map<String, Object>> b = list(WebObjects.object(ctx, ROW_B).get("sources"));
        assertEquals(1, b.size());
        assertEquals(POINT, ((Number) b.get(0).get("id")).longValue());
        assertEquals("Value", b.get(0).get("attribute"));

        assertTrue(list(WebObjects.object(ctx, TEXT_ROW).get("sources")).isEmpty());
        assertFalse("only Data and String Data", WebObjects.object(ctx, CLEAN_A).containsKey("sources"));

        /* an unreadable channel is not listed */
        env.unreadable.add(CHANNEL_A);
        assertTrue(list(WebObjects.object(new WebObjects.Ctx(env, "de"), ROW_A).get("sources")).isEmpty());
    }

    @Test
    public void originOfRowsFromDataSources() throws Exception {
        assertEquals("channel", WebObjects.item(ctx, env.object(ROW_A)).get("origin"));
        assertEquals("channel", WebObjects.item(ctx, env.object(ROW_B)).get("origin"));
        assertNull("no channel", WebObjects.item(ctx, env.object(TEXT_ROW)).get("origin"));
        assertNull("only the row itself", WebObjects.item(ctx, env.object(CLEAN_A)).get("origin"));
        assertNull("the alarm target is no source", WebObjects.item(ctx, env.object(CHANNEL_A)).get("origin"));
        assertNull(WebObjects.item(ctx, env.object(DATA_DIR)).get("origin"));

        env.unreadable.add(CHANNEL_A);
        assertNull(WebObjects.item(new WebObjects.Ctx(env, "de"), env.object(ROW_A)).get("origin"));
    }

    // ---------------------------------------------------------------- new target object with data row

    static String newChannel(long rowParent, String extra) {
        return "{\"className\":\"Test Channel\",\"name\":\"Kanal C\",\"attributes\":{\"Node ID\":\"ns=2;s=Zaehler.C\"" + extra + "},"
                + "\"row\":{\"parent\":" + rowParent + ",\"name\":\"Zähler C\",\"unit\":\"kWh\",\"period\":\"PT1H\",\"cleanData\":true}}";
    }

    @Test
    public void createTargetObjectWithRow() throws Exception {
        WebEdit.Reply reply = WebDataSources.createTargetObject(ctx, CHANNEL_DIR, newChannel(DATA_DIR, ""));
        assertEquals(201, reply.status);
        Map<String, Object> body = map(reply.body);
        long channel = ((Number) map(body.get("object")).get("id")).longValue();
        long row = ((Number) map(body.get("row")).get("id")).longValue();
        long clean = ((Number) map(body.get("clean")).get("id")).longValue();
        assertEquals("Kanal C", env.object(channel).getName());
        assertEquals("Test Channel", env.object(channel).getJevisClass());
        assertEquals(Long.valueOf(CHANNEL_DIR), env.parent(channel));
        assertEquals("ns=2;s=Zaehler.C", env.latest(channel, "Node ID"));
        assertEquals(row + ":Value", env.latest(channel, "Target ID"));
        assertEquals("Data", env.object(row).getJevisClass());
        assertEquals(Long.valueOf(DATA_DIR), env.parent(row));
        assertEquals("PT1H", env.latest(row, "Period"));
        assertEquals(Long.valueOf(row), env.parent(clean));
        assertEquals("Clean Data", env.object(clean).getJevisClass());
        JsonAttribute settings = env.settings.get(row + ":Value");
        assertEquals("kWh", settings.getInputUnit().getLabel());
        assertEquals("kWh", settings.getDisplayUnit().getLabel());
        assertEquals("PT1H", settings.getInputSampleRate());
        assertEquals("kWh", env.settings.get(clean + ":Value").getDisplayUnit().getLabel());
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("CREATE_OBJECT " + channel) && l.contains("web:admin-target-object")));

        /* the new channel is the source of the new row */
        List<Map<String, Object>> sources = list(WebObjects.object(ctx, row).get("sources"));
        assertEquals(channel, ((Number) sources.get(0).get("id")).longValue());

        /* without clean data, default period */
        reply = WebDataSources.createTargetObject(ctx, CSV_CHANNEL, "{\"className\":\"CSV Data Point\",\"name\":\"Spalte 4\","
                + "\"attributes\":{\"Value Index\":4},\"row\":{\"parent\":" + DATA_DIR + ",\"name\":\"Zähler D\",\"cleanData\":false}}");
        body = map(reply.body);
        assertNull(body.get("clean"));
        long point = ((Number) map(body.get("object")).get("id")).longValue();
        long rowD = ((Number) map(body.get("row")).get("id")).longValue();
        assertEquals("4", env.latest(point, "Value Index"));
        assertEquals(rowD + ":Value", env.latest(point, "Target"));
        assertEquals("PT15M", env.latest(rowD, "Period"));
    }

    @Test
    public void targetClassesWithTheirFields() throws Exception {
        List<Map<String, Object>> classes = WebDataSources.targetClasses(ctx, CHANNEL_DIR);
        assertEquals("CSV Channel has no target", 1, classes.size());
        Map<String, Object> channel = classes.get(0);
        assertEquals("Test Channel", channel.get("name"));
        assertEquals("Target ID", channel.get("targetAttribute"));
        assertEquals(true, channel.get("canCreate"));
        List<String> fields = new ArrayList<>();
        for (Map<String, Object> f : list(channel.get("fields"))) fields.add((String) f.get("name"));
        assertEquals("no target, readout or password", Collections.singletonList("Node ID"), fields);
        assertEquals("text", list(channel.get("fields")).get(0).get("editor"));
        assertEquals("Value Index", list(WebDataSources.targetClasses(ctx, CSV_CHANNEL).get(0).get("fields")).get(0).get("name"));
        assertTrue("outside a data source", WebDataSources.targetClasses(ctx, DATA_DIR).isEmpty());
    }

    @Test
    public void createTargetObjectChecksBeforeCreating() throws Exception {
        int objects = env.objects.size();
        assertEquals("NOT_A_TARGET_CLASS", code(() -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR,
                "{\"className\":\"CSV Channel\",\"name\":\"x\",\"row\":{\"parent\":" + DATA_DIR + ",\"name\":\"y\"}}")));
        assertEquals("CLASS_NOT_ALLOWED", code(() -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR,
                "{\"className\":\"CSV Data Point\",\"name\":\"x\",\"row\":{\"parent\":" + DATA_DIR + ",\"name\":\"y\"}}")));
        assertEquals("parent outside a data source", "CLASS_NOT_ALLOWED", code(() -> WebDataSources.createTargetObject(ctx, DATA_DIR, newChannel(DATA_DIR, ""))));
        assertEquals("row parent not a data directory", "CLASS_NOT_ALLOWED", code(() -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR, newChannel(SOURCE_DIR, ""))));
        assertEquals("passwords are not set here", "INVALID_VALUE", code(() -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR,
                newChannel(DATA_DIR, ",\"Secret\":\"geheim\""))));
        assertEquals("the target is set by the server", "INVALID_VALUE", code(() -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR,
                newChannel(DATA_DIR, ",\"Target ID\":\"" + ROW_A + ":Value\""))));
        assertEquals("INVALID_VALUE", code(() -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR, newChannel(DATA_DIR, ",\"Unbekannt\":\"1\""))));
        assertEquals("INVALID_VALUE", code(() -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR,
                newChannel(DATA_DIR, "").replace("PT1H", "stündlich"))));

        /* rights: create below the parent and below the row parent */
        env.creatable.remove(DATA_DIR);
        assertEquals("RIGHTS", code(() -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR, newChannel(DATA_DIR, ""))));
        env.creatable.add(DATA_DIR);
        env.creatable.remove(CHANNEL_DIR);
        assertEquals("RIGHTS", code(() -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR, newChannel(DATA_DIR, ""))));
        env.creatable.add(CHANNEL_DIR);
        env.interactive = false;
        assertEquals(403, status(env, () -> WebDataSources.createTargetObject(ctx, CHANNEL_DIR, newChannel(DATA_DIR, ""))));
        assertEquals("nothing created", objects, env.objects.size());
    }

    @Test
    public void createTargetObjectIsAllOrNothing() {
        int objects = env.objects.size();
        env.failCreate.add("Clean Data");
        try {
            WebDataSources.createTargetObject(ctx, CHANNEL_DIR, newChannel(DATA_DIR, ""));
            fail("the clean data row can not be created");
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("Clean Data"));
        }
        assertEquals("channel and row removed again", objects, env.objects.size());
        assertEquals(2, env.deletedForever.size());
        assertTrue(env.log.stream().anyMatch(l -> l.startsWith("DELETE_OBJECT") && l.contains("rollback")));
    }

    // ---------------------------------------------------------------- finer site roles: overdue readouts

    static final long GROUP_DIR = 60, ACCESS = 61, DATA_GROUP = 62;

    /** the caller is no manager; the organisation uses areas and he has "Daten" at the given level */
    private void dataUser(org.jevis.commons.permission.SiteAreas.Level level) {
        AreaRulesTest.FakeLookup lookup = new AreaRulesTest.FakeLookup();
        lookup.add(ORG, "Musterwerk", "Organization", null);
        lookup.add(GROUP_DIR, "Gruppen", "Group Directory", ORG);
        lookup.add(ACCESS, "Musterwerk – Zugang", "Group", GROUP_DIR);
        lookup.add(DATA_GROUP, "Musterwerk – Daten", "Group", GROUP_DIR);
        lookup.own(ORG, ACCESS);
        lookup.memberships.put(DATA_GROUP, level.mask);
        env.areaRules = new AreaRules(lookup);
        /* the data sources belong to "Konfiguration": not readable, not writable */
        for (long id : new long[]{SOURCE_DIR, SERVER, CHANNEL_DIR, CHANNEL_A, CHANNEL_B, CSV_CHANNEL, POINT, POINT_MISSING, SERVER_IDLE, PLAIN_SOURCE}) {
            env.unreadable.add(id);
            env.writable.remove(id);
        }
        AreaReadouts.clearCache();
    }

    @Test
    public void dataEditorsSeeTheReadoutsOfTheirSiteReadOnly() throws Exception {
        dataUser(org.jevis.commons.permission.SiteAreas.Level.VIEW);
        assertTrue(list(WebDataSources.list(AreaReadouts.forCaller(ctx), ORG).get("sources")).isEmpty());
        assertEquals(403, status(env, () -> WebEdit.Reply.ok(WebHealth.health(ctx, ORG))));

        dataUser(org.jevis.commons.permission.SiteAreas.Level.EDIT);
        assertTrue("without the view nothing is readable", list(WebDataSources.list(ctx, ORG).get("sources")).isEmpty());
        List<Map<String, Object>> sources = list(WebDataSources.list(AreaReadouts.forCaller(ctx), ORG).get("sources"));
        Map<String, Object> server = byId(sources, SERVER);
        assertNotNull(server);
        assertEquals(Boolean.FALSE, server.get("canWrite"));
        assertEquals(2, ((Number) map(server.get("channels")).get("overdue")).intValue());
        assertNull("other sites stay hidden", byId(sources, HIDDEN_SERVER));
        Map<String, Object> detail = WebDataSources.detail(AreaReadouts.forCaller(ctx), SERVER);
        assertTrue(list(detail.get("targets")).stream().noneMatch(t -> Boolean.TRUE.equals(t.get("canWrite"))));
        /* write actions keep their rules */
        assertEquals(403, status(env, () -> WebDataSources.trigger(AreaReadouts.forCaller(ctx), SERVER)));

        WebServices.Access access = WebServices.requireReadoutAccess(env);
        assertEquals(java.util.Collections.singleton(ORG), access.readoutSites);
        assertTrue(access.sites.isEmpty());
        Map<String, Object> health = WebHealth.health(ctx, null);
        assertNotNull(byId(list(map(health.get("sources")).get("items")), SERVER));
        assertEquals(0, ((Number) map(health.get("cleanData")).get("total")).intValue());
        /* the services page stays with managers */
        assertEquals(403, status(env, () -> WebEdit.Reply.ok(WebServices.list(ctx))));
    }

    @Test
    public void managersSeeTheReadoutsOfTheirSitesReadOnly() throws Exception {
        /* user 2026-12-17: a site manager ("– Verwalten" only, no content rights) sees the readouts like the badge */
        dataUser(org.jevis.commons.permission.SiteAreas.Level.NONE);
        env.add(GROUP_DIR, "Gruppen", "Group Directory", ORG);
        env.rights(GROUP_DIR, true, true, true, false);
        for (long id : new long[]{DATA_DIR, ROW_A, ROW_B, CLEAN_A, TEXT_ROW, ALARM}) {
            env.unreadable.add(id);
            env.writable.remove(id);
        }
        assertEquals(java.util.Collections.singleton(ORG), WebServices.managedSites(env));
        assertTrue(AreaReadouts.sites(env).isEmpty());
        assertTrue("without the view nothing is readable", list(WebDataSources.list(ctx, ORG).get("sources")).isEmpty());

        List<Map<String, Object>> sources = list(WebDataSources.list(AreaReadouts.forCaller(ctx), ORG).get("sources"));
        Map<String, Object> server = byId(sources, SERVER);
        assertNotNull(server);
        assertEquals(Boolean.FALSE, server.get("canWrite"));
        assertNull("other sites stay hidden", byId(sources, HIDDEN_SERVER));
        assertNotNull(WebDataSources.detail(AreaReadouts.forCaller(ctx), SERVER));
        assertEquals(403, status(env, () -> WebDataSources.trigger(AreaReadouts.forCaller(ctx), SERVER)));

        Map<String, Object> health = WebHealth.health(ctx, ORG);
        assertNotNull(byId(list(map(health.get("sources")).get("items")), SERVER));

        /* the same numbers as the badge of the navigation */
        Map<String, Object> modules = new LinkedHashMap<>();
        AreaReadouts.addCounts(ctx, WebServices.managedSites(env), modules, new LinkedHashMap<>());
        assertEquals(2, ((Number) modules.get(AreaReadouts.KEY_OPEN)).intValue());
        AreaReadouts.clearCache();
    }

    @Test
    public void navigationCountsOverdueReadouts() {
        dataUser(org.jevis.commons.permission.SiteAreas.Level.EDIT);
        Map<String, Object> modules = new LinkedHashMap<>();
        Map<String, Map<String, Object>> bySite = new LinkedHashMap<>();
        AreaReadouts.addCounts(ctx, java.util.Collections.emptySet(), modules, bySite);
        assertEquals(2, ((Number) modules.get(AreaReadouts.KEY_OPEN)).intValue());
        assertTrue(((Number) modules.get(AreaReadouts.KEY_TOTAL)).intValue() >= 2);
        assertEquals(2, ((Number) bySite.get(String.valueOf(ORG)).get(AreaReadouts.KEY_OPEN)).intValue());

        /* without areas and rights nothing is added */
        env.areaRules = null;
        Map<String, Object> none = new LinkedHashMap<>();
        AreaReadouts.addCounts(ctx, java.util.Collections.emptySet(), none, new LinkedHashMap<>());
        assertTrue(none.isEmpty());
        AreaReadouts.clearCache();
    }
}
