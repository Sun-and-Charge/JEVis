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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.api.JEVisConstants.ClassRelationship;
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.json.JsonType;
import org.jevis.commons.ws.sql.operation.DeviceCommand;
import org.jevis.commons.ws.sql.operation.DeviceCommandMemoryStore;
import org.joda.time.DateTime;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.WebObjectsTest.*;
import static org.junit.Assert.*;

/**
 * Tender point 14 "Steuerung": rights, value checks, open commands, disabled points, the JENotifier claim with its
 * assignment, results (also late ones), timeouts, cancel, the Steuerungsprotokoll and the setpoint row.
 */
public class WebOperationTest {

    static final long ORG = 1, SITE = 2, DIR = 3, HEATING = 4, FAN = 5, OTHER_SITE = 6, OTHER_POINT = 7, BROKER = 8;
    static final long DEFAULT_NOTIFIER = 50, PI_NOTIFIER = 51, NOT_A_NOTIFIER = 52, DELETED_POINT = 9;
    static final long T0 = 1_800_000_000_000L;
    static final ObjectMapper MAPPER = new ObjectMapper();

    /** {@link WebOperation.Ops} in memory */
    static class Ops implements WebOperation.Ops {
        final WebObjectsTest.Fake env;
        final DeviceCommandMemoryStore store = new DeviceCommandMemoryStore();
        /* started long ago: no start grace */
        NotifierRegistry registry = new NotifierRegistry(0L);
        final Set<Long> executable = new HashSet<>();
        final List<String> log = new ArrayList<>();
        final List<String> written = new ArrayList<>();
        long now = T0;
        int signals;

        Ops(WebObjectsTest.Fake env) {
            this.env = env;
        }

        @Override
        public org.jevis.commons.ws.sql.operation.DeviceCommandStore commands() {
            return store;
        }

        @Override
        public boolean canExecute(JsonObject object) {
            return env.sysAdmin || executable.contains(object.getId());
        }

        @Override
        public void log(long objectId, String details) {
            log.add(objectId + "|" + details);
        }

        @Override
        public JsonObject createRow(long parent, String name, Map<String, String> localNames) {
            return env.create(parent, WebOperation.CLASS_DATA, name, localNames);
        }

        @Override
        public void writeValue(long rowId, JsonSample sample) {
            env.writeSamples(rowId, WebOperation.VALUE, PrimitiveType.DOUBLE, Collections.singletonList(sample));
            written.add(rowId + "=" + sample.getValue() + "|" + sample.getNote());
        }

        @Override
        public String account() {
            return "operator";
        }

        @Override
        public long now() {
            return now;
        }

        @Override
        public NotifierRegistry notifiers() {
            return registry;
        }

        @Override
        public void signal() {
            signals++;
        }
    }

    private WebObjectsTest.Fake env;
    private Ops ops;
    private WebObjects.Ctx ctx;

    private static JsonType t(String name, int primitive, int position) {
        return type(WebOperation.CLASS_CONTROL_POINT, name, primitive, null, position);
    }

    @Before
    public void setUp() {
        env = new WebObjectsTest.Fake();
        cls(env, "Directory", false);
        cls(env, "Organization", false);
        cls(env, "Building", false);
        cls(env, "Control Point Directory", false);
        cls(env, "Data", false, type("Data", "Value", PrimitiveType.DOUBLE, "Number with Unit", 0));
        cls(env, "MQTT Broker", false);
        cls(env, "Service", false);
        cls(env, "JENotifier", false, type("JENotifier", "Default", PrimitiveType.BOOLEAN, "Check Box", 0));
        cls(env, "JEDataCollector", false);
        cls(env, WebOperation.CLASS_CONTROL_POINT, false,
                t("Connection", PrimitiveType.STRING, 0), t("Address", PrimitiveType.STRING, 1), t("Value Type", PrimitiveType.STRING, 2),
                t("Minimum", PrimitiveType.DOUBLE, 3), t("Maximum", PrimitiveType.DOUBLE, 4), t("Step", PrimitiveType.DOUBLE, 5),
                t("Unit", PrimitiveType.STRING, 6), t("JENotifier", PrimitiveType.STRING, 7), t("Timeout", PrimitiveType.LONG, 8),
                t("Enabled", PrimitiveType.BOOLEAN, 9), t("Read Back Row", PrimitiveType.STRING, 10),
                t("Read Back Topic", PrimitiveType.STRING, 11), t("Payload", PrimitiveType.STRING, 12), t("QoS", PrimitiveType.LONG, 13));
        classRel(env, "Control Point Directory", "Directory", ClassRelationship.INHERIT);
        classRel(env, "JENotifier", "Service", ClassRelationship.INHERIT);
        classRel(env, "JEDataCollector", "Service", ClassRelationship.INHERIT);

        env.add(ORG, "Example Org", "Organization", null);
        env.add(SITE, "Werk A", "Building", ORG);
        env.add(DIR, "Steuerungen", "Control Point Directory", SITE);
        env.add(HEATING, "Heizung – Sollwert", WebOperation.CLASS_CONTROL_POINT, DIR);
        env.add(FAN, "Lüftung – Freigabe", WebOperation.CLASS_CONTROL_POINT, DIR);
        env.add(OTHER_SITE, "Werk B", "Building", ORG);
        env.add(OTHER_POINT, "Pumpe", WebOperation.CLASS_CONTROL_POINT, OTHER_SITE);
        env.add(BROKER, "Broker", "MQTT Broker", SITE);
        env.add(DEFAULT_NOTIFIER, "JENotifier Server", "JENotifier", null);
        env.add(PI_NOTIFIER, "JENotifier Pi", "JENotifier", null);
        env.add(NOT_A_NOTIFIER, "Collector", "JEDataCollector", null);
        DateTime set = new DateTime(T0 - 100_000);
        env.sample(HEATING, "Connection", set, String.valueOf(BROKER));
        env.sample(HEATING, "Address", set, "demo/heizung/set");
        env.sample(HEATING, "Value Type", set, "NUMBER");
        env.sample(HEATING, "Minimum", set, "16");
        env.sample(HEATING, "Maximum", set, "24");
        env.sample(HEATING, "Step", set, "0.5");
        env.sample(HEATING, "Unit", set, "°C");
        env.sample(HEATING, "Read Back Topic", set, "demo/heizung/state");
        env.sample(FAN, "Value Type", set, "BOOLEAN");
        env.sample(FAN, "Connection", set, String.valueOf(BROKER));
        env.sample(FAN, "Address", set, "demo/fan/set");
        env.sample(FAN, "JENotifier", set, String.valueOf(PI_NOTIFIER));
        env.sample(PI_NOTIFIER, "Default", set, "false");
        ops = new Ops(env);
        ops.executable.add(HEATING);
        ops.executable.add(FAN);
        ops.registry.record(DEFAULT_NOTIFIER, "1.0", "server", Collections.singletonList("MQTT Broker"), true, T0);
        ops.registry.record(PI_NOTIFIER, "1.0", "pi", Collections.singletonList("MQTT Broker"), false, T0);
        ctx = new WebObjects.Ctx(env, "de");
    }

    private static JsonNode body(String json) throws Exception {
        return MAPPER.readTree(json);
    }

    private WebEdit.Reply request(long point, String json) throws Exception {
        try {
            return WebOperation.request(ctx, ops, point, body(json));
        } catch (WebEdit.Stop stop) {
            return stop.reply;
        }
    }

    private static Object code(WebEdit.Reply reply) {
        return ((Map<?, ?>) reply.body).get("code");
    }

    @SuppressWarnings("unchecked")
    private static long commandId(WebEdit.Reply reply) {
        return ((Number) ((Map<String, Object>) reply.body).get("id")).longValue();
    }

    @Test
    public void listShowsReadablePointsWithRightsAndState() throws Exception {
        env.rights(FAN, true, true, false, false);
        ops.executable.remove(FAN);
        Map<String, Object> list = WebOperation.list(ctx, ops, SITE);
        List<?> points = (List<?>) list.get("points");
        assertEquals("only the points of the site", 2, points.size());
        Map<?, ?> heating = (Map<?, ?>) points.get(0);
        assertEquals(HEATING, ((Number) heating.get("id")).longValue());
        assertEquals("Werk A / Steuerungen", heating.get("path"));
        assertEquals("NUMBER", heating.get("valueType"));
        assertEquals(16.0, heating.get("min"));
        assertEquals("°C", heating.get("unit"));
        assertEquals(true, heating.get("canOperate"));
        assertEquals("Ein", ((Map<?, ?>) heating.get("labels")).get("on"));
        assertNull(heating.get("unavailable"));
        Map<?, ?> fan = (Map<?, ?>) points.get(1);
        assertEquals("read only without execute right", false, fan.get("canOperate"));
        assertEquals(true, fan.get("canEdit"));

        env.rights(HEATING, false, false, false, false);
        assertEquals(1, ((List<?>) WebOperation.list(ctx, ops, SITE).get("points")).size());
        assertEquals(3 - 1, ((List<?>) WebOperation.list(ctx, ops, null).get("points")).size());
        try {
            WebOperation.list(ctx, ops, HEATING);
            fail("a point is no site");
        } catch (WebEdit.Stop stop) {
            assertEquals(404, stop.reply.status);
        }
    }

    @Test
    public void requestChecksRightsEnabledValueAndOpenCommand() throws Exception {
        ops.executable.remove(HEATING);
        assertEquals(403, request(HEATING, "{\"value\": 21}").status);
        assertEquals(WebOperation.CODE_NO_EXECUTE, code(request(HEATING, "{\"value\": 21}")));
        assertTrue("refusals are logged too", ops.log.get(0).contains("status=REFUSED_NO_EXECUTE"));
        ops.executable.add(HEATING);

        assertEquals(400, request(HEATING, "{\"value\": 25}").status);
        assertEquals(WebOperation.CODE_INVALID_VALUE, code(request(HEATING, "{\"value\": 15.5}")));
        assertEquals("not on the step", 400, request(HEATING, "{\"value\": 21.3}").status);
        assertEquals(400, request(HEATING, "{\"value\": \"21,5\"}").status);
        assertEquals(400, request(HEATING, "{}").status);
        assertEquals(400, request(FAN, "{\"value\": \"ein\"}").status);
        assertEquals(404, request(BROKER, "{\"value\": 1}").status);

        WebEdit.Reply ok = request(HEATING, "{\"value\": \"21.50\", \"reason\": \"zu kalt\", \"source\": \"web-widget\"}");
        assertEquals(202, ok.status);
        DeviceCommand c = ops.store.get(commandId(ok));
        assertEquals("21.5", c.value);
        assertEquals(DeviceCommand.PENDING, c.status);
        assertEquals("web-widget", c.source);
        assertEquals("zu kalt", c.reason);
        assertEquals(Long.valueOf(SITE), c.site);
        assertEquals("operator", c.requestedName);
        assertEquals(BROKER + ":demo/heizung/set", c.target);
        assertEquals(1, ops.signals);
        assertTrue(ops.log.get(ops.log.size() - 1).startsWith(HEATING + "|value=21.5, status=PENDING, command=" + c.id));

        WebEdit.Reply open = request(HEATING, "{\"value\": 22}");
        assertEquals(409, open.status);
        assertEquals(WebOperation.CODE_OPEN_COMMAND, code(open));
        assertNotNull(((Map<?, ?>) open.body).get("command"));

        env.sample(FAN, "Enabled", new DateTime(T0), "false");
        assertEquals(423, request(FAN, "{\"value\": true}").status);
    }

    @Test
    public void booleanValuesAndSourceDefaults() throws Exception {
        WebEdit.Reply reply = request(FAN, "{\"value\": 1}");
        assertEquals(202, reply.status);
        DeviceCommand c = ops.store.get(commandId(reply));
        assertEquals("true", c.value);
        assertEquals("web", c.source);
        ops.store.cancel(c.id, T0);
        env.interactive = false;
        DeviceCommand c2 = ops.store.get(commandId(request(FAN, "{\"value\": \"FALSE\", \"source\": \"schedule\"}")));
        assertEquals("false", c2.value);
        assertEquals("API keys default to api, schedule is reserved", "api", c2.source);
    }

    @Test
    public void unreachableNotifierAnswers503() throws Exception {
        ops.now = T0 + NotifierRegistry.UNREACHABLE_AFTER_MS + 1;
        WebEdit.Reply reply = request(FAN, "{\"value\": true}");
        assertEquals(503, reply.status);
        assertEquals(WebOperation.CODE_UNREACHABLE, code(reply));
        ops.registry.record(PI_NOTIFIER, "1.0", "pi", null, false, ops.now);
        assertEquals(202, request(FAN, "{\"value\": true}").status);
        assertEquals("the default instance is still unreachable", 503, request(HEATING, "{\"value\": 20}").status);
        Map<?, ?> heating = (Map<?, ?>) ((List<?>) WebOperation.list(ctx, ops, SITE).get("points")).get(0);
        assertEquals(WebOperation.CODE_UNREACHABLE, heating.get("unavailable"));
    }

    @Test
    public void claimOnlyByTheAssignedInstance() throws Exception {
        long heating = commandId(request(HEATING, "{\"value\": 20}"));
        long fan = commandId(request(FAN, "{\"value\": true}"));

        List<Map<String, Object>> pi = WebOperation.claim(ctx, ops, PI_NOTIFIER);
        assertEquals(1, pi.size());
        assertEquals(fan, ((Number) pi.get(0).get("id")).longValue());
        List<Map<String, Object>> server = WebOperation.claim(ctx, ops, DEFAULT_NOTIFIER);
        assertEquals(1, server.size());
        Map<String, Object> json = server.get(0);
        assertEquals(heating, ((Number) json.get("id")).longValue());
        assertEquals("20", json.get("value"));
        Map<?, ?> cp = (Map<?, ?>) json.get("controlPoint");
        assertEquals(HEATING, ((Number) cp.get("id")).longValue());
        assertEquals("NUMBER", cp.get("valueType"));
        assertEquals("demo/heizung/set", cp.get("address"));
        assertEquals("demo/heizung/state", cp.get("readBackTopic"));
        assertEquals(30, cp.get("timeout"));
        assertNull(cp.get("qos"));
        assertEquals(false, cp.get("retain"));
        Map<?, ?> connection = (Map<?, ?>) json.get("connection");
        assertEquals(BROKER, ((Number) connection.get("id")).longValue());
        assertEquals("MQTT Broker", connection.get("className"));
        assertEquals(DeviceCommand.CLAIMED, ops.store.get(heating).status);
        assertEquals(Long.valueOf(DEFAULT_NOTIFIER), ops.store.get(heating).notifier);
        assertTrue("nothing left", WebOperation.claim(ctx, ops, DEFAULT_NOTIFIER).isEmpty());

        /* the JSON is what the JENotifier client parses */
        JsonNode parsed = MAPPER.readTree(MAPPER.writeValueAsString(server));
        assertTrue(parsed.isArray());
        assertEquals("MQTT Broker", parsed.get(0).path("connection").path("className").asText());
    }

    @Test
    public void unknownOrForeignInstancesCannotClaim() throws Exception {
        request(HEATING, "{\"value\": 20}");
        try {
            WebOperation.claim(ctx, ops, NOT_A_NOTIFIER);
            fail("no JENotifier");
        } catch (WebEdit.Stop stop) {
            assertEquals(400, stop.reply.status);
        }
        try {
            WebOperation.claim(ctx, ops, 999);
            fail("unknown");
        } catch (WebEdit.Stop stop) {
            assertEquals(404, stop.reply.status);
        }
        env.rights(DEFAULT_NOTIFIER, false, false, false, false);
        try {
            WebOperation.claim(ctx, ops, DEFAULT_NOTIFIER);
            fail("no read right on the service object");
        } catch (WebEdit.Stop stop) {
            assertEquals(404, stop.reply.status);
        }
        assertTrue("the Pi is not the default instance", WebOperation.claim(ctx, ops, PI_NOTIFIER).isEmpty());
        assertEquals(1, ops.store.pending(10).size());
    }

    @Test
    public void writtenResultStoresTheSetpointRow() throws Exception {
        long id = commandId(request(HEATING, "{\"value\": 21.5}"));
        WebOperation.claim(ctx, ops, DEFAULT_NOTIFIER);
        WebEdit.Reply foreign = WebOperation.result(ctx, ops, PI_NOTIFIER, id, body("{\"status\": \"WRITTEN\"}"));
        assertEquals(409, foreign.status);
        try {
            WebOperation.result(ctx, ops, DEFAULT_NOTIFIER, id, body("{\"status\": \"DONE\"}"));
            fail("invalid status");
        } catch (WebEdit.Stop stop) {
            assertEquals(400, stop.reply.status);
        }
        ops.now = T0 + 3000;
        WebEdit.Reply reply = WebOperation.result(ctx, ops, DEFAULT_NOTIFIER, id,
                body("{\"status\": \"WRITTEN\", \"oldValue\": \"20\", \"readbackValue\": \"21.5\", \"message\": null}"));
        assertEquals(200, reply.status);
        DeviceCommand c = ops.store.get(id);
        assertEquals(DeviceCommand.WRITTEN, c.status);
        assertEquals("20", c.oldValue);
        JsonObject row = env.child(HEATING, "Sollwert");
        assertNotNull("the setpoint row is created", row);
        assertEquals("Data", row.getJevisClass());
        assertEquals("21.5", env.latest(row.getId(), "Value"));
        assertEquals(row.getId() + "=21.5|device", ops.written.get(0));
        assertTrue(ops.log.get(ops.log.size() - 1).contains("status=WRITTEN, command=" + id));
        Map<?, ?> heating = (Map<?, ?>) ((List<?>) WebOperation.list(ctx, ops, SITE).get("points")).get(0);
        assertEquals("21.5", ((Map<?, ?>) heating.get("setpoint")).get("value"));
        assertEquals("WRITTEN", ((Map<?, ?>) heating.get("last")).get("status"));
        assertNull(heating.get("openCommand"));

        /* a boolean point: the existing row gets 1/0 */
        long fan = commandId(request(FAN, "{\"value\": true}"));
        WebOperation.claim(ctx, ops, PI_NOTIFIER);
        JsonObject fanRow = env.create(FAN, "Data", "Sollwert", new HashMap<>());
        WebOperation.result(ctx, ops, PI_NOTIFIER, fan, body("{\"status\": \"WRITTEN\"}"));
        assertEquals("1", env.latest(fanRow.getId(), "Value"));
    }

    @Test
    public void failedResultKeepsTheMessageAndStoresNoSetpoint() throws Exception {
        long id = commandId(request(HEATING, "{\"value\": 18}"));
        WebOperation.claim(ctx, ops, DEFAULT_NOTIFIER);
        WebOperation.result(ctx, ops, DEFAULT_NOTIFIER, id, body("{\"status\": \"FAILED\", \"message\": \"BadNotWritable\"}"));
        assertEquals(DeviceCommand.FAILED, ops.store.get(id).status);
        assertEquals("BadNotWritable", ops.store.get(id).message);
        assertNull(env.child(HEATING, "Sollwert"));
        assertEquals("a new command is possible", 202, request(HEATING, "{\"value\": 18.5}").status);
    }

    @Test
    public void timeoutAndLateResult() throws Exception {
        long id = commandId(request(HEATING, "{\"value\": 19}"));
        WebOperation.claim(ctx, ops, DEFAULT_NOTIFIER);
        ops.now = T0 + 36_000;
        Map<String, Object> read = WebOperation.command(ctx, ops, id);
        assertEquals("checked on every read", DeviceCommand.TIMEOUT, read.get("status"));
        assertEquals(true, read.get("final"));
        ops.registry.record(DEFAULT_NOTIFIER, "1.0", "server", null, true, ops.now);
        assertEquals("the timed out command is no longer open", 202, request(HEATING, "{\"value\": 20}").status);
        WebEdit.Reply late = WebOperation.result(ctx, ops, DEFAULT_NOTIFIER, id, body("{\"status\": \"WRITTEN\", \"readbackValue\": \"19\"}"));
        assertEquals(409, late.status);
        assertEquals(WebOperation.CODE_TIMEOUT, code(late));
        assertEquals(DeviceCommand.TIMEOUT, ops.store.get(id).status);
        assertEquals("Late result WRITTEN", ops.store.get(id).message);
        assertNull("no setpoint from a late result", env.child(HEATING, "Sollwert"));
    }

    @Test
    public void cancelOnlyPendingBySameUserOrOperator() throws Exception {
        long id = commandId(request(HEATING, "{\"value\": 20}"));
        WebEdit.Reply cancelled = WebOperation.cancel(ctx, ops, id);
        assertEquals(200, cancelled.status);
        assertEquals(DeviceCommand.CANCELLED, ops.store.get(id).status);
        assertTrue(ops.log.get(ops.log.size() - 1).contains("status=CANCELLED"));
        assertEquals(409, WebOperation.cancel(ctx, ops, id).status);

        long claimed = commandId(request(HEATING, "{\"value\": 20.5}"));
        WebOperation.claim(ctx, ops, DEFAULT_NOTIFIER);
        WebEdit.Reply refused = WebOperation.cancel(ctx, ops, claimed);
        assertEquals(409, refused.status);
        assertEquals(WebOperation.CODE_NOT_CANCELLABLE, code(refused));

        /* someone else's pending command without execute right */
        DeviceCommand other = new DeviceCommand();
        other.writePoint = FAN;
        other.value = "true";
        other.requestedBy = 4711;
        other.requestedAt = ops.now;
        other.source = "web";
        ops.store.insert(other);
        ops.executable.remove(FAN);
        try {
            WebOperation.cancel(ctx, ops, other.id);
            fail("no right to cancel");
        } catch (WebEdit.Stop stop) {
            assertEquals(403, stop.reply.status);
        }
        env.rights(FAN, false, false, false, false);
        try {
            WebOperation.command(ctx, ops, other.id);
            fail("unreadable point");
        } catch (WebEdit.Stop stop) {
            assertEquals(404, stop.reply.status);
        }
    }

    @Test
    public void logOfReadablePointsWithKeysetPagingAndDeletedPoints() throws Exception {
        env.add(DELETED_POINT, "Alt", WebOperation.CLASS_CONTROL_POINT, null).setDeleteTS("2026-12-01T00:00:00.000Z");
        env.deletedParents.put(DELETED_POINT, Collections.singletonList(DIR));
        for (int i = 0; i < 3; i++) {
            DeviceCommand c = new DeviceCommand();
            c.writePoint = i == 0 ? DELETED_POINT : i == 1 ? OTHER_POINT : HEATING;
            c.value = "1";
            c.requestedAt = T0 + i;
            c.status = DeviceCommand.WRITTEN;
            c.source = "web";
            ops.store.insert(c);
        }
        WebOperation.LogQuery q = WebOperation.logQuery(SITE, null, null, null, null, null);
        Map<String, Object> page = WebOperation.log(ctx, ops, q);
        List<?> commands = (List<?>) page.get("commands");
        assertEquals("the site's points incl. the deleted one", 2, commands.size());
        assertEquals(HEATING, ((Number) ((Map<?, ?>) commands.get(0)).get("point")).longValue());
        assertEquals("Alt", ((Map<?, ?>) commands.get(1)).get("pointName"));
        assertNull(page.get("next"));
        assertEquals(3, ((List<?>) WebOperation.log(ctx, ops, WebOperation.logQuery(null, null, null, null, "written", null)).get("commands")).size());
        assertEquals(0, ((List<?>) WebOperation.log(ctx, ops, WebOperation.logQuery(null, null, null, null, "FAILED", null)).get("commands")).size());
        assertEquals(1, ((List<?>) WebOperation.log(ctx, ops, WebOperation.logQuery(null, null, null, null, null, 2L)).get("commands")).size());
        env.rights(HEATING, false, false, false, false);
        assertEquals(1, ((List<?>) WebOperation.log(ctx, ops, WebOperation.logQuery(SITE, null, null, null, null, null)).get("commands")).size());
        try {
            WebOperation.logQuery(null, null, null, null, "DONE", null);
            fail("invalid status");
        } catch (WebEdit.Stop stop) {
            assertEquals(400, stop.reply.status);
        }
        List<DeviceCommand> all = WebOperation.exportEntries(ctx, ops, WebOperation.logQuery(null, null, null, null, null, null));
        assertEquals(2, all.size());
        String csv = ResourceWebOperation.csv(ctx, all);
        assertTrue(csv.startsWith("\uFEFFZeit;Steuerung;Pfad;Benutzer"));
        assertTrue(csv.contains("Pumpe"));
        assertTrue(ResourceWebOperation.xlsx(ctx, all).length > 100);
    }

    @Test
    public void connectionsAndDirectLog() throws Exception {
        Map<String, Object> result = WebOperation.connections(ctx, SITE);
        List<?> list = (List<?>) result.get("connections");
        assertEquals(1, list.size());
        assertEquals("MQTT Broker", ((Map<?, ?>) list.get(0)).get("kind"));
        try {
            WebOperation.directLog(ctx, ops, body("{\"address\": \"ns=2;s=X\", \"value\": 1}"));
            fail("Sys Admins only");
        } catch (WebEdit.Stop stop) {
            assertEquals(403, stop.reply.status);
        }
        env.sysAdmin = true;
        assertEquals(204, WebOperation.directLog(ctx, ops, body("{\"address\": \"ns=2;s=X\", \"value\": 1, \"connection\": 8}")).status);
        assertTrue(ops.log.get(0).startsWith("8|value=1, status=DIRECT"));
        assertTrue(ops.log.get(0).contains("source=cc-direct"));
    }

    @Test
    public void heartbeatRecordsTheInstance() throws Exception {
        NotifierRegistry registry = ops.registry;
        registry.clear();
        ops.now = T0 + 5000;
        Map<String, Object> answer = WebOperation.heartbeat(ctx, ops, PI_NOTIFIER,
                body("{\"version\": \"2.0\", \"host\": \"pi\", \"drivers\": [\"MQTT Broker\", \"Modbus Master\"]}"));
        assertEquals(false, answer.get("default"));
        assertTrue(registry.reachable(PI_NOTIFIER, ops.now));
        assertFalse("no default instance seen", registry.reachable(null, ops.now));
        assertEquals(Arrays.asList("MQTT Broker", "Modbus Master"), registry.instance(PI_NOTIFIER).drivers);
        WebOperation.heartbeat(ctx, ops, DEFAULT_NOTIFIER, body("{}"));
        assertTrue("Default attribute missing = default", registry.reachable(null, ops.now));
        assertFalse(registry.reachable(null, ops.now + NotifierRegistry.UNREACHABLE_AFTER_MS + 1));
        assertEquals("pi", registry.json(PI_NOTIFIER, ops.now, true, org.joda.time.DateTimeZone.UTC).get("host"));
    }

    @Test
    public void valueRules() throws Exception {
        WebOperation.Point p = new WebOperation.Point();
        p.min = 16.0;
        p.max = 24.0;
        p.step = 0.5;
        assertEquals("16", WebOperation.normalize(p, MAPPER.readTree("16.0")));
        assertEquals("23.5", WebOperation.normalize(p, MAPPER.readTree("\"23.50\"")));
        assertEquals("24", WebOperation.normalize(p, MAPPER.readTree("24")));
        p.step = 0.0;
        assertEquals("17.123", WebOperation.normalize(p, MAPPER.readTree("17.123")));
        p.min = null;
        p.max = null;
        assertEquals("0", WebOperation.normalize(p, MAPPER.readTree("-0.0")));
        assertEquals("1000000", WebOperation.normalize(p, MAPPER.readTree("1e6")));
        assertEquals(Long.valueOf(8800), WebOperation.targetId("8800:Value"));
        assertNull(WebOperation.targetId(""));
        assertNull(WebOperation.targetId("abc"));
    }

    @Test
    public void sharingAcceptsOperateOnlyForOperation() throws Exception {
        org.jevis.commons.permission.SiteAreas.UserAreas areas = WebAdmin.userAreas(body("{\"areas\": {\"OPERATION\": \"OPERATE\"}}"));
        assertEquals(org.jevis.commons.permission.SiteAreas.Level.OPERATE, areas.levels.get(org.jevis.commons.permission.SiteAreas.Area.OPERATION));
        try {
            WebAdmin.userAreas(body("{\"areas\": {\"DATA\": \"OPERATE\"}}"));
            fail("OPERATE only in OPERATION");
        } catch (WebEdit.Stop stop) {
            assertEquals(400, stop.reply.status);
        }
        org.jevis.commons.permission.SiteAreas.UserAreas edit = org.jevis.commons.permission.SiteAreas.presetLevels(
                org.jevis.commons.permission.SiteSharing.Preset.EDIT);
        edit.levels.put(org.jevis.commons.permission.SiteAreas.Area.OPERATION, org.jevis.commons.permission.SiteAreas.Level.OPERATE);
        edit.manage = false;
        assertEquals("Steuerung is not part of a preset", "EDIT", WebAdmin.derivedPreset(edit, null));
    }

    @Test
    public void unseenInstancesCountAsReachableShortlyAfterTheStart() throws Exception {
        NotifierRegistry fresh = new NotifierRegistry(T0);
        assertTrue("unseen instance within the start grace", fresh.reachable(PI_NOTIFIER, T0 + 1000));
        assertTrue("no default instance seen yet", fresh.reachable(null, T0 + NotifierRegistry.UNREACHABLE_AFTER_MS));
        assertFalse(fresh.reachable(PI_NOTIFIER, T0 + NotifierRegistry.UNREACHABLE_AFTER_MS + 1));
        assertFalse(fresh.reachable(null, T0 + NotifierRegistry.UNREACHABLE_AFTER_MS + 1));
        fresh.record(PI_NOTIFIER, "1.0", "pi", null, false, T0 + 1000);
        assertTrue(fresh.reachable(PI_NOTIFIER, T0 + 1000 + NotifierRegistry.UNREACHABLE_AFTER_MS));

        /* a web service restart: the request is accepted and stays PENDING until claimed or timed out */
        ops.registry.clear();
        assertEquals(503, request(FAN, "{\"value\": true}").status);
        Ops restarted = new Ops(env);
        restarted.registry = new NotifierRegistry(T0 - 1000);
        restarted.executable.add(FAN);
        WebEdit.Reply reply;
        try {
            reply = WebOperation.request(ctx, restarted, FAN, body("{\"value\": true}"));
        } catch (WebEdit.Stop stop) {
            reply = stop.reply;
        }
        assertEquals(202, reply.status);
        assertEquals(DeviceCommand.PENDING, restarted.store.get(commandId(reply)).status);
        Map<?, ?> fan = (Map<?, ?>) ((List<?>) WebOperation.list(ctx, restarted, SITE).get("points")).get(1);
        assertNull(fan.get("unavailable"));
        restarted.now = T0 + 36_000;
        WebOperation.list(ctx, restarted, SITE);
        assertEquals(DeviceCommand.TIMEOUT, restarted.store.get(commandId(reply)).status);
    }

    @Test
    public void actualValueOnlyWithReadOnTheReadBackRow() throws Exception {
        env.add(20, "Heizung – Ist", "Data", DIR);
        env.sample(20, "Value", new DateTime(T0 - 1000), "20.5");
        env.sample(HEATING, "Read Back Row", new DateTime(T0 - 1000), "20:Value");
        Map<?, ?> heating = (Map<?, ?>) ((List<?>) WebOperation.list(ctx, ops, SITE).get("points")).get(0);
        assertEquals("20.5", ((Map<?, ?>) heating.get("actual")).get("value"));
        assertEquals(false, heating.get("actualHidden"));
        env.rights(20, false, false, false, false);
        heating = (Map<?, ?>) ((List<?>) WebOperation.list(ctx, ops, SITE).get("points")).get(0);
        assertNull(heating.get("actual"));
        assertEquals(true, heating.get("actualHidden"));
        Map<?, ?> fan = (Map<?, ?>) ((List<?>) WebOperation.list(ctx, ops, SITE).get("points")).get(1);
        assertEquals("no Read Back Row: nothing hidden", false, fan.get("actualHidden"));
    }

    @Test
    public void pendingCommandsOfDeletedPointsAreCancelledNotClaimed() throws Exception {
        long heating = commandId(request(HEATING, "{\"value\": 20}"));
        long fan = commandId(request(FAN, "{\"value\": true}"));
        env.objects.get(HEATING).setDeleteTS("2026-12-31T10:00:00.000Z");
        env.objects.remove(FAN);
        assertTrue(WebOperation.claim(ctx, ops, DEFAULT_NOTIFIER).isEmpty());
        assertTrue(WebOperation.claim(ctx, ops, PI_NOTIFIER).isEmpty());
        for (long id : new long[]{heating, fan}) {
            assertEquals(DeviceCommand.CANCELLED, ops.store.get(id).status);
            assertEquals(DeviceCommand.POINT_DELETED_MESSAGE, ops.store.get(id).message);
        }
        assertEquals("Steuerung gelöscht", DeviceCommand.POINT_DELETED_MESSAGE);
        assertTrue(ops.log.get(ops.log.size() - 1).contains("status=CANCELLED, command="));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void listAnswersTheDirectoryForNewPointsOnlyWithCreateRight() throws Exception {
        Map<String, Object> none = WebOperation.list(ctx, ops, SITE);
        assertNull("no create right", none.get("directory"));
        env.creatable.add(DIR);
        Map<String, Object> with = WebOperation.list(ctx, ops, SITE);
        assertEquals(DIR, ((Number) with.get("directory")).longValue());
        assertEquals("Steuerungen", with.get("directoryName"));
        /* another site's directory is not this site's; without site no directory */
        assertNull(WebOperation.list(ctx, ops, OTHER_SITE).get("directory"));
        assertNull(WebOperation.list(ctx, ops, null).get("directory"));
        /* a deeper directory loses against the topmost one */
        env.add(60, "Unterordner", "Control Point Directory", DIR);
        env.creatable.add(60L);
        assertEquals(DIR, ((Number) WebOperation.list(ctx, ops, SITE).get("directory")).longValue());
        env.creatable.remove(DIR);
        assertEquals(60L, ((Number) WebOperation.list(ctx, ops, SITE).get("directory")).longValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void listTellsWhoMayReleaseAPoint() throws Exception {
        Ops releasing = new Ops(env) {
            @Override
            public boolean canRelease(JsonObject point) {
                return point.getId() == HEATING;
            }
        };
        List<Map<String, Object>> points = (List<Map<String, Object>>) WebOperation.list(ctx, releasing, SITE).get("points");
        for (Map<String, Object> p : points) {
            assertEquals(((Number) p.get("id")).longValue() == HEATING, p.get("canRelease"));
        }
        List<Map<String, Object>> plain = (List<Map<String, Object>>) WebOperation.list(ctx, ops, SITE).get("points");
        assertEquals(false, plain.get(0).get("canRelease"));
    }

    @Test
    public void navigationCountsReadablePointsOutsideTheRecycleBin() {
        List<JsonObject> readable = new ArrayList<>();
        for (JsonObject o : env.objects()) if (env.canRead(o)) readable.add(o);
        assertEquals(3, WebOperation.moduleCounts(readable).get("operation"));
        env.object(OTHER_POINT).setDeleteTS("2026-12-31T10:00:00.000+01:00");
        assertEquals(2, WebOperation.moduleCounts(readable).get("operation"));
        assertEquals(2, ResourceWebModules.moduleCounts(readable).get("operation"));
    }
}
