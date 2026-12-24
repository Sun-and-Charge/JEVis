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

import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.WebObjectsTest.classRel;
import static org.jevis.rest.web.WebObjectsTest.cls;
import static org.junit.Assert.*;

/** R08: UTILMD master data as suggestions for the meters of the site (neutral ids, see synthetic-utilmd-change.txt). */
public class WebMasterDataTest {

    static final long SERVER = 30, CHANNEL_DIR = 31, CHANNEL = 32, UTILMD = 33, MSCONS = 34, METER_DIR = 40, METER = 41,
            REGISTER = 42, ROW = 50, OTHER_METER = 43;
    static final String MELO = "DE0009999999999000000000000000042";
    static final DateTime CREATED = new DateTime(2026, 12, 15, 7, 0, DateTimeZone.UTC);
    static final String RECORD = "{\"created\":\"2026-12-15T07:00:00.000Z\",\"document\":\"E03\",\"transaction\":\"VORGANG0001\","
            + "\"checkId\":\"55620\",\"validFrom\":\"2026-12-31T23:00:00.000Z\",\"marketLocation\":\"99999999990\","
            + "\"meteringLocations\":[\"" + MELO + "\"],\"balancing\":\"RLM\","
            + "\"meters\":[{\"number\":\"1EMH0099999999\",\"type\":\"LAZ\",\"meteringLocation\":\"" + MELO + "\"}],"
            + "\"registers\":[{\"obis\":\"1-1:1.29.0\",\"meter\":\"1EMH0099999999\",\"name\":\"HT\"},{\"obis\":\"1-1:2.29.0\",\"meter\":\"1EMH0099999999\"}],"
            + "\"transformers\":[{\"kind\":\"MIW\",\"factor\":\"200\",\"meters\":[\"1EMH0099999999\"]}],\"skipped\":[\"SEQ+Z81\"]}";

    WebObjectsTest.Fake env;
    WebObjects.Ctx ctx;

    @Before
    public void setUp() {
        env = new WebObjectsTest.Fake();
        WebDataSourcesTest.dataCollectorClasses(env);
        for (String c : Arrays.asList("UTILMD Parser", "MSCONS Parser", "MSCONS Data Point Directory", "MSCONS Data Point",
                "Measurement Instrument", "Meter Register", "Measurement Directory")) cls(env, c, false);
        /* real meters are heirs of "Measurement Instrument"; registers are allowed below them by inheritance */
        cls(env, "Electricity Measurement Instrument", false);
        classRel(env, "Electricity Measurement Instrument", "Measurement Instrument", org.jevis.api.JEVisConstants.ClassRelationship.INHERIT);
        classRel(env, "Meter Register", "Measurement Instrument", org.jevis.api.JEVisConstants.ClassRelationship.OK_PARENT);
        classRel(env, "MSCONS Data Point Directory", "MSCONS Parser", org.jevis.api.JEVisConstants.ClassRelationship.OK_PARENT);
        classRel(env, "MSCONS Data Point", "MSCONS Data Point Directory", org.jevis.api.JEVisConstants.ClassRelationship.OK_PARENT);
        env.add(WebDataSourcesTest.ROOT, "System", "System", null);
        env.add(WebDataSourcesTest.ORG, "Musterwerk", "Organization", WebDataSourcesTest.ROOT);
        env.add(WebDataSourcesTest.SOURCE_DIR, "Datenquellen", "Data Source Directory", WebDataSourcesTest.ORG);
        env.add(SERVER, "Netzbetreiber", "Test Server", WebDataSourcesTest.SOURCE_DIR);
        env.add(CHANNEL_DIR, "Kanäle", "Channel Directory", SERVER);
        env.add(CHANNEL, "Postfach", "Test Channel", CHANNEL_DIR);
        env.add(UTILMD, "UTILMD", "UTILMD Parser", CHANNEL);
        env.add(MSCONS, "MSCONS", "MSCONS Parser", CHANNEL);
        env.add(METER_DIR, "Messstellen", "Measurement Directory", WebDataSourcesTest.ORG);
        env.add(METER, "Zähler Einspeisung", "Electricity Measurement Instrument", METER_DIR);
        env.add(OTHER_METER, "Zähler Halle", "Measurement Instrument", METER_DIR);
        env.add(REGISTER, "Lastgang", "Meter Register", METER);
        env.add(WebDataSourcesTest.DATA_DIR, "Messwerte", "Data Directory", WebDataSourcesTest.ORG);
        env.add(ROW, "Lastgang", "Data", WebDataSourcesTest.DATA_DIR);
        DateTime t0 = new DateTime(2026, 1, 1, 0, 0, DateTimeZone.UTC);
        env.sample(METER, "Meter Point", t0, MELO);
        env.sample(METER, "Device Number", t0, "1EMH0011111111");
        env.sample(METER, "Conversion Factor", t0, "200.0");
        env.sample(OTHER_METER, "Meter Point", t0, "DE0009999999999000000000000000043");
        env.sample(REGISTER, "Code", t0, "1-1:1.29.0");
        env.sample(REGISTER, "Target", t0, ROW + ":Value");
        env.sample(UTILMD, "Master Data", CREATED, RECORD);
        env.samples.get(UTILMD + ":Master Data").lastEntry().getValue().setNote("open");
        for (JsonObject object : new ArrayList<>(env.objects.values())) env.rights(object.getId(), true, true, true, true);
        ctx = new WebObjects.Ctx(env, "de");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object v) {
        return (List<Map<String, Object>>) v;
    }

    static List<String> ids(Map<String, Object> record) {
        List<String> ids = new ArrayList<>();
        for (Map<String, Object> c : list(record.get("changes"))) ids.add((String) c.get("id"));
        return ids;
    }

    @Test
    public void matchesTheMeterByMeteringLocationAndListsTheDifferences() throws Exception {
        Map<String, Object> result = WebMasterData.list(ctx, SERVER);
        Map<String, Object> record = list(result.get("records")).get(0);
        assertEquals("open", record.get("status"));
        assertEquals(METER, ((Number) ((Map<String, Object>) record.get("meter")).get("id")).longValue());
        assertEquals(Arrays.asList("field:Market Location", "field:Device Number", "field:Balancing Method",
                "register:1-1:2.29.0", "mapping:1-1:1.29.0"), ids(record));
        Map<String, Object> device = list(record.get("changes")).get(1);
        assertEquals("1EMH0011111111", device.get("current"));
        assertEquals("1EMH0099999999", device.get("proposed"));
        assertEquals("factor 200 = 200.0: no change", false, ids(record).contains("field:Conversion Factor"));
    }

    @Test
    public void acceptWritesTheChosenChangesAndKeepsTheRestOpen() throws Exception {
        String body = "{\"parser\":" + UTILMD + ",\"ts\":\"" + CREATED + "\",\"changes\":[\"field:Market Location\","
                + "\"register:1-1:2.29.0\",\"mapping:1-1:1.29.0\"]}";
        WebEdit.Reply reply = WebMasterData.accept(ctx, SERVER, body);
        assertEquals("open", ((Map<String, Object>) reply.body).get("status"));
        assertEquals("99999999990", env.latest(METER, "Market Location"));
        assertTrue("valid from the record", env.samples.get(METER + ":Market Location").containsKey(new DateTime("2026-12-31T23:00:00.000Z").getMillis()));
        JsonObject register = null, point = null;
        for (JsonObject o : env.objects.values()) {
            if ("Meter Register".equals(o.getJevisClass()) && o.getId() != REGISTER) register = o;
            if ("MSCONS Data Point".equals(o.getJevisClass())) point = o;
        }
        assertNotNull(register);
        assertEquals("1-1:2.29.0", env.latest(register.getId(), "Code"));
        assertEquals("ENERGY", env.latest(register.getId(), "Kind"));
        assertNotNull("directory and point created", point);
        assertEquals(MELO + "|1-1:1.29.0", env.latest(point.getId(), "Messlukation"));
        assertEquals(ROW + ":Value", env.latest(point.getId(), "Target"));
        assertEquals("START", env.latest(point.getId(), "Date Time"));

        Map<String, Object> record = list(WebMasterData.list(ctx, SERVER).get("records")).get(0);
        assertEquals(Arrays.asList("field:Device Number", "field:Balancing Method"), ids(record));

        reply = WebMasterData.accept(ctx, SERVER, "{\"parser\":" + UTILMD + ",\"ts\":\"" + CREATED
                + "\",\"changes\":[\"field:Device Number\",\"field:Balancing Method\"]}");
        assertEquals("accepted", ((Map<String, Object>) reply.body).get("status"));
        JsonSample stored = env.samples.get(UTILMD + ":Master Data").lastEntry().getValue();
        assertTrue(stored.getNote(), stored.getNote().startsWith("accepted"));
        assertEquals("accepted", list(WebMasterData.list(ctx, SERVER).get("records")).get(0).get("status"));
    }

    @Test
    public void nothingIsWrittenWithoutTheRightsAndAChosenMeterMustBeOfTheSite() throws Exception {
        env.writable.remove(METER);
        String body = "{\"parser\":" + UTILMD + ",\"ts\":\"" + CREATED + "\",\"changes\":[\"register:1-1:2.29.0\",\"field:Market Location\"]}";
        try {
            WebMasterData.accept(ctx, SERVER, body);
            fail("no write right on the meter");
        } catch (WebEdit.Stop stop) {
            assertEquals(403, stop.reply.status);
        }
        assertNull(env.latest(METER, "Market Location"));
        long registers = env.objects.values().stream().filter(o -> "Meter Register".equals(o.getJevisClass())).count();
        assertEquals("register not created either", 1, registers);
        try {
            WebMasterData.accept(ctx, SERVER, "{\"parser\":" + UTILMD + ",\"ts\":\"" + CREATED + "\",\"meter\":999,\"changes\":[\"field:Market Location\"]}");
            fail("unknown meter");
        } catch (WebEdit.Stop stop) {
            assertEquals(400, stop.reply.status);
        }
    }

    @Test
    public void withoutMatchTheMetersOfTheSiteAreOfferedAndDismissCloses() throws Exception {
        env.sample(METER, "Meter Point", new DateTime(2026, 2, 1, 0, 0, DateTimeZone.UTC), "DE0009999999999000000000000000044");
        env.sample(METER, "Device Number", new DateTime(2026, 2, 1, 0, 0, DateTimeZone.UTC), "OTHER");
        Map<String, Object> record = list(WebMasterData.list(ctx, SERVER).get("records")).get(0);
        assertNull(record.get("meter"));
        assertEquals(2, list(record.get("candidates")).size());
        /* chosen by the user: the metering location itself is then a change */
        WebMasterData.accept(ctx, SERVER, "{\"parser\":" + UTILMD + ",\"ts\":\"" + CREATED + "\",\"meter\":" + OTHER_METER
                + ",\"changes\":[\"field:Meter Point\"]}");
        assertEquals(MELO, env.latest(OTHER_METER, "Meter Point"));

        WebMasterData.dismiss(ctx, SERVER, "{\"parser\":" + UTILMD + ",\"ts\":\"" + CREATED + "\"}");
        assertEquals("dismissed", list(WebMasterData.list(ctx, SERVER).get("records")).get(0).get("status"));
    }

    @Test
    public void registerKindFromObis() {
        assertEquals("TOTAL", WebMasterData.kind("1-1:1.8.0", null).name());
        assertEquals("HT", WebMasterData.kind("1-1:1.8.1", null).name());
        assertEquals("NT", WebMasterData.kind("1-1:1.8.2", null).name());
        assertEquals("ENERGY", WebMasterData.kind("1-1:2.29.0", null).name());
        assertEquals("NT", WebMasterData.kind("1-1:1.29.0", "NT").name());
        assertEquals("OTHER", WebMasterData.kind("1-1:32.7.0", null).name());
    }
}
