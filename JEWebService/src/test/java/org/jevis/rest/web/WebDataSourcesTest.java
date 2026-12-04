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

    @Test
    public void overdueByLatestReported() {
        DateTime now = new DateTime(2026, 12, 3, 12, 0);
        assertFalse("no limit", WebDataSources.overdue(null, null, now));
        assertFalse("zero = no limit", WebDataSources.overdue(0L, null, now));
        assertTrue("never read", WebDataSources.overdue(24L, null, now));
        assertTrue(WebDataSources.overdue(24L, now.minusHours(25), now));
        assertFalse(WebDataSources.overdue(24L, now.minusHours(23), now));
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
        assertEquals("channel B and both points of the channel without readout", 3, channels.get("overdue"));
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
        assertEquals(true, b.get("overdue"));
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
}
