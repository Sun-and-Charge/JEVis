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

import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonType;
import org.jevis.mqtt.MqttBrowser;
import org.jevis.mqtt.MqttSettings;
import org.jevis.mqtt.MqttTypes;
import org.joda.time.DateTime;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.jevis.rest.web.WebObjectsTest.*;
import static org.junit.Assert.*;

/** The MQTT topic browser endpoint with a fake broker connection. */
public class WebMqttTest {

    static final long BROKER = 900, OTHER = 901;
    static final DateTime T0 = new DateTime(2026, 1, 5, 0, 0);

    WebObjectsTest.Fake env;
    WebObjects.Ctx ctx;
    final List<Object[]> calls = new ArrayList<>();
    MqttBrowser.Collector collector;
    WebMqtt.Browser original;

    @Before
    public void setUp() {
        env = new WebObjectsTest.Fake();
        WebDataSourcesTest.dataCollectorClasses(env);
        List<JsonType> types = new ArrayList<>();
        int i = 0;
        for (String name : new String[]{"Host", "Port", "User", "Client ID", "MQTT Version", "Connection Timeout"}) {
            types.add(type(MqttTypes.BROKER_CLASS, name, PrimitiveType.STRING, "Text", i++));
        }
        types.add(type(MqttTypes.BROKER_CLASS, "TLS", PrimitiveType.BOOLEAN, "Check Box", i++));
        types.add(type(MqttTypes.BROKER_CLASS, "Password", PrimitiveType.STRING, "Password", i++));
        types.add(type(MqttTypes.BROKER_CLASS, "CA Certificate", PrimitiveType.FILE, "File Selector", i));
        cls(env, MqttTypes.BROKER_CLASS, false, types.toArray(new JsonType[0]));
        classRel(env, MqttTypes.BROKER_CLASS, "Data Server", org.jevis.api.JEVisConstants.ClassRelationship.INHERIT);
        env.add(1, "System", "System", null);
        env.add(2, "Musterwerk", "Organization", 1L);
        env.add(3, "Datenquellen", "Data Source Directory", 2L);
        env.add(BROKER, "Broker Halle", MqttTypes.BROKER_CLASS, 3L);
        env.add(OTHER, "Leitsystem", "Test Server", 3L);
        env.writable.add(BROKER);
        env.writable.add(OTHER);
        env.sample(BROKER, "Host", T0, "broker.example");
        env.sample(BROKER, "Port", T0, "8883");
        env.sample(BROKER, "TLS", T0, "true");
        env.sample(BROKER, "User", T0, "jevis");
        env.sample(BROKER, "Password", T0, "geheim-placeholder");
        env.sample(BROKER, "MQTT Version", T0, "3.1.1");
        env.sample(BROKER, "Connection Timeout", T0, "60");
        env.writeFile(BROKER, "CA Certificate", T0, "ca.pem", "-----BEGIN CERTIFICATE-----".getBytes(StandardCharsets.US_ASCII));
        ctx = new WebObjects.Ctx(env, "de");

        collector = new MqttBrowser.Collector();
        original = WebMqtt.browser;
        WebMqtt.browser = (settings, filter, seconds) -> {
            calls.add(new Object[]{settings, filter, seconds});
            return collector.result(filter, seconds);
        };
    }

    @After
    public void tearDown() {
        WebMqtt.browser = original;
    }

    static int status(WebEdit.Stop stop) {
        return stop.reply.status;
    }

    @SuppressWarnings("unchecked")
    static String code(WebEdit.Stop stop) {
        return String.valueOf(((Map<String, Object>) stop.reply.body).get("code"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void browsesWithTheSourceSettings() throws Exception {
        collector.message("werk/halle1/strom", "{\"ENERGY\":{\"Total\":1234.5,\"Power\":[1,2]}}".getBytes(StandardCharsets.UTF_8), false);
        collector.message("werk/halle1/temp", "21.5".getBytes(StandardCharsets.UTF_8), true);
        WebEdit.Reply reply = WebMqtt.browse(ctx, BROKER, "{\"filter\":\"werk/#\",\"seconds\":3}");
        assertEquals(200, reply.status);

        MqttSettings settings = (MqttSettings) calls.get(0)[0];
        assertEquals("broker.example", settings.host);
        assertEquals(8883, settings.port);
        assertTrue(settings.tls);
        assertEquals("jevis", settings.user);
        assertEquals("geheim-placeholder", settings.password);
        assertEquals(MqttSettings.Version.V3_1_1, settings.version);
        assertEquals("the browse waits at most 10 s for the connection", 10, settings.connectTimeoutSeconds);
        assertNotNull(settings.caCertificate);
        assertEquals("werk/#", calls.get(0)[1]);
        assertEquals(3, calls.get(0)[2]);

        Map<String, Object> body = (Map<String, Object>) reply.body;
        assertEquals("werk/#", body.get("filter"));
        assertEquals(2L, body.get("messages"));
        assertEquals(false, body.get("more"));
        List<Map<String, Object>> topics = (List<Map<String, Object>>) body.get("topics");
        Map<String, Object> strom = topics.get(0);
        assertEquals("werk/halle1/strom", strom.get("topic"));
        assertEquals("JSON", strom.get("format"));
        assertEquals("utf8", strom.get("encoding"));
        List<Map<String, Object>> paths = (List<Map<String, Object>>) strom.get("paths");
        assertEquals(3, paths.size());
        assertEquals("ENERGY.Total", paths.get(0).get("path"));
        assertEquals(1234.5, paths.get(0).get("value"));
        assertEquals("ENERGY.Power.0", paths.get(1).get("path"));
        assertTrue(((List<?>) strom.get("metrics")).isEmpty());
        Map<String, Object> temp = topics.get(1);
        assertEquals(21.5, temp.get("numeric"));
        assertEquals(true, temp.get("retained"));
        assertEquals("PLAIN", temp.get("format"));

        assertEquals(1, env.log.size());
        assertTrue(env.log.get(0), env.log.get(0).startsWith("UPDATE_OBJECT 900:Broker Halle|"));
        assertTrue(env.log.get(0).endsWith("admin-datasource-mqtt-browse"));
        assertFalse("no secret in the log", env.log.get(0).contains("geheim"));
    }

    @Test
    public void defaultsAndLimits() throws Exception {
        WebMqtt.browse(ctx, BROKER, null);
        WebMqtt.browse(ctx, BROKER, "{\"seconds\":120,\"filter\":\" \"}");
        WebMqtt.browse(ctx, BROKER, "{\"seconds\":0}");
        assertEquals("#", calls.get(0)[1]);
        assertEquals(5, calls.get(0)[2]);
        assertEquals("#", calls.get(1)[1]);
        assertEquals(30, calls.get(1)[2]);
        assertEquals(1, calls.get(2)[2]);
    }

    @Test
    public void rejectsInvalidRequests() throws Exception {
        for (String body : new String[]{"{\"filter\":\"werk/#/strom\"}", "{\"filter\":\"werk/hal+le\"}", "{\"seconds\":\"5\"}", "{\"filter\":5}", "[1]"}) {
            try {
                WebMqtt.browse(ctx, BROKER, body);
                fail(body);
            } catch (WebEdit.Stop stop) {
                assertEquals(body, 400, status(stop));
            }
        }
        assertTrue(calls.isEmpty());
        assertTrue(env.log.isEmpty());
    }

    @Test
    public void needsWriteRightAndAnMqttBroker() throws Exception {
        env.writable.remove(BROKER);
        try {
            WebMqtt.browse(ctx, BROKER, null);
            fail();
        } catch (WebEdit.Stop stop) {
            assertEquals(403, status(stop));
            assertEquals(WebObjects.CODE_RIGHTS, code(stop));
        }
        try {
            WebMqtt.browse(ctx, OTHER, null);
            fail();
        } catch (WebEdit.Stop stop) {
            assertEquals(400, status(stop));
            assertEquals(WebMqtt.CODE_NOT_MQTT, code(stop));
        }
        try {
            WebMqtt.browse(ctx, 3, null);
            fail();
        } catch (WebEdit.Stop stop) {
            assertEquals(400, status(stop));
            assertEquals(WebDataSources.CODE_NOT_A_DATA_SOURCE, code(stop));
        }
        env.writable.add(BROKER);
        env.interactive = false;
        try {
            WebMqtt.browse(ctx, BROKER, null);
            fail();
        } catch (WebEdit.Stop stop) {
            assertEquals(403, status(stop));
        }
        assertTrue(calls.isEmpty());
    }

    @Test
    public void connectionErrorsAre502() throws Exception {
        WebMqtt.browser = (settings, filter, seconds) -> {
            throw new MqttBrowser.BrowseException("Connection to mqtts://broker.example:8883 failed: refused");
        };
        try {
            WebMqtt.browse(ctx, BROKER, null);
            fail();
        } catch (WebEdit.Stop stop) {
            assertEquals(502, status(stop));
            assertEquals(WebMqtt.CODE_MQTT_CONNECT, code(stop));
        }
        env.sample(BROKER, "Host", T0.plusDays(1), "");
        try {
            WebMqtt.browse(ctx, BROKER, null);
            fail();
        } catch (WebEdit.Stop stop) {
            assertEquals(400, status(stop));
            assertEquals("Host is empty", ((Map<?, ?>) stop.reply.body).get("message"));
        }
    }

    @Test
    public void connectTimeout() {
        assertNull(WebMqtt.connectTimeout(null));
        assertNull(WebMqtt.connectTimeout("x"));
        assertNull(WebMqtt.connectTimeout("0"));
        assertEquals(Integer.valueOf(4), WebMqtt.connectTimeout("4"));
    }
}
