/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jevis.commons.alarm.AlarmRuleEvaluator;
import org.jevis.commons.alarm.PatternCheck;
import org.jevis.commons.chart.ExpectedBand;
import org.jevis.commons.chart.RowStatus;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

/** Alarm rules "Erwartungswert" (learned pattern) in the web (docs/ALARMS-OUTAGE.md, docs/WEB-API.md). */
public class ResourceWebAlarmPatternTest {

    private static final DateTimeZone ZONE = FakeEditStore.ZONE;
    private static final DateTime T1 = new DateTime(2026, 11, 10, 9, 0, 0, ZONE);
    private static final DateTime NOW = new DateTime(2026, 11, 26, 10, 0, 0, ZONE);

    private static String version() {
        return WebEdit.iso(T1.getMillis(), DateTimeZone.getDefault());
    }

    @Test
    public void patternRuleIsStoredWithOnlyTheSentSettings() throws Exception {
        FakeEditStore store = ResourceWebEditAlarmsTest.store();
        String put = "{\"version\":\"" + version() + "\",\"alarms\":{\"enabled\":true,\"rules\":["
                + "{\"kind\":\"PATTERN\",\"limit\":5,\"operator\":\"BIGGER\",\"average\":30,"
                + "\"pattern\":{\"sensitivity\":\"HIGH\",\"dailyPercent\":0}}]}}";
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebEditRowAlarms.update(s, 41, put, "de", NOW));
        assertEquals(reply.status + " " + reply.body, 200, reply.status);

        List<ObjectNode> stored = AlarmFormats.parseList(store.latest(41, "Alarm Config").getValue());
        ObjectNode rule = stored.get(stored.size() - 1);
        assertEquals("HIGH", rule.get("pattern").get("sensitivity").asText());
        assertEquals(0, rule.get("pattern").get("dailyPercent").asDouble(), 0);
        assertFalse(rule.get("pattern").has("weeks"));
        assertEquals("Erwartungswert", rule.get("name").asText());
        /* a pattern rule has no limit, operator or mean */
        assertTrue(rule.get("limit") == null || rule.get("limit").isNull());
        assertTrue(rule.get("operator") == null || rule.get("operator").isNull());
        assertFalse(rule.has("average"));

        JsonNode settings = FakeEditStore.json(ResourceWebEditRowAlarms.settings(store, 41, "de"));
        JsonNode rules = settings.get("alarms").get("rules");
        JsonNode read = rules.get(rules.size() - 1);
        assertEquals("PATTERN", read.get("kind").asText());
        assertTrue(read.get("complete").asBoolean());
        /* defaults for the missing settings */
        assertEquals(4, read.get("pattern").get("weeks").asInt());
        assertEquals(4, read.get("pattern").get("slots").asInt());
        assertEquals(0, read.get("pattern").get("dailyPercent").asDouble(), 0);
        assertFalse(read.get("pattern").get("excludeAcknowledged").asBoolean());
        /* the sent list replaces the stored rules */
        assertEquals(1, rules.size());
    }

    @Test
    public void seasonsAndTemperatureRowAreStoredAndRead() throws Exception {
        FakeEditStore store = ResourceWebEditAlarmsTest.store();
        String put = "{\"version\":\"" + version() + "\",\"alarms\":{\"rules\":[{\"kind\":\"PATTERN\",\"pattern\":"
                + "{\"learning\":\"WEEKS\",\"temperatureRow\":{\"id\":43},\"heatingBase\":14.5}}]}}";
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebEditRowAlarms.update(s, 41, put, "de", NOW));
        assertEquals(reply.status + " " + reply.body, 200, reply.status);
        ObjectNode rule = AlarmFormats.parseList(store.latest(41, "Alarm Config").getValue()).get(0);
        assertEquals("WEEKS", rule.get("pattern").get("learning").asText());
        assertEquals(43, rule.get("pattern").get("temperatureRow").asLong());
        assertEquals(14.5, rule.get("pattern").get("heatingBase").asDouble(), 0);
        assertFalse(rule.get("pattern").has("coolingBase"));

        JsonNode read = FakeEditStore.json(ResourceWebEditRowAlarms.settings(store, 41, "de")).get("alarms").get("rules").get(0).get("pattern");
        assertEquals("WEEKS", read.get("learning").asText());
        assertEquals(43, read.get("temperatureRow").get("id").asLong());
        assertEquals("Zähler Einspeisung – Einspeisung bereinigt", read.get("temperatureRow").get("name").asText());
        assertTrue(read.get("temperatureRow").get("readable").asBoolean());
        assertEquals(14.5, read.get("heatingBase").asDouble(), 0);
        assertEquals(18, read.get("coolingBase").asDouble(), 0);

        /* removing the temperature row; a rule without the keys reads as SEASON without temperature */
        String version = FakeEditStore.json(ResourceWebEditRowAlarms.settings(store, 41, "de")).get("version").asText();
        String id = rule.get("id").asText();
        String clear = "{\"version\":\"" + version + "\",\"alarms\":{\"rules\":[{\"id\":\"" + id
                + "\",\"kind\":\"PATTERN\",\"pattern\":{\"temperatureRow\":null}}]}}";
        assertEquals(200, WebEdit.call(store, s -> ResourceWebEditRowAlarms.update(s, 41, clear, "de", NOW.plusMinutes(1))).status);
        rule = AlarmFormats.parseList(store.latest(41, "Alarm Config").getValue()).get(0);
        assertFalse(rule.get("pattern").has("temperatureRow"));
        assertTrue(ResourceWebEditRowAlarms.patternJson(org.jevis.commons.json.JsonTools.objectMapper().readTree("{}")).get("temperatureRow") == null);
        assertEquals("SEASON", ResourceWebEditRowAlarms.patternJson(org.jevis.commons.json.JsonTools.objectMapper().readTree("{}")).get("learning"));
    }

    @Test
    public void invalidPatternSettingsAreRejected() throws Exception {
        String[] bad = {
                "{\"weeks\":0}", "{\"weeks\":2.5}", "{\"sensitivity\":\"EXTREME\"}", "{\"slots\":-1}",
                "{\"dailyPercent\":-5}", "{\"slots\":0,\"dailyPercent\":0}", "{\"excludeAcknowledged\":\"yes\"}", "5",
                "{\"learning\":\"YEARS\"}", "{\"temperatureRow\":{\"id\":51}}", "{\"temperatureRow\":\"x\"}",
                "{\"heatingBase\":50}", "{\"heatingBase\":20,\"coolingBase\":16}"
        };
        for (String pattern : bad) {
            FakeEditStore store = ResourceWebEditAlarmsTest.store();
            String put = "{\"version\":\"" + version() + "\",\"alarms\":{\"rules\":[{\"kind\":\"PATTERN\",\"pattern\":" + pattern + "}]}}";
            WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebEditRowAlarms.update(s, 41, put, "de", NOW));
            assertEquals(pattern + ": " + reply.body, 400, reply.status);
        }
    }

    @Test
    public void switchingAPatternRuleToStaticRemovesThePattern() throws Exception {
        FakeEditStore store = ResourceWebEditAlarmsTest.store();
        String put = "{\"version\":\"" + version() + "\",\"alarms\":{\"rules\":[{\"kind\":\"PATTERN\"}]}}";
        assertEquals(200, WebEdit.call(store, s -> ResourceWebEditRowAlarms.update(s, 41, put, "de", NOW)).status);
        JsonNode settings = FakeEditStore.json(ResourceWebEditRowAlarms.settings(store, 41, "de"));
        String id = settings.get("alarms").get("rules").get(0).get("id").asText();
        String change = "{\"version\":\"" + settings.get("version").asText() + "\",\"alarms\":{\"rules\":[{\"id\":\"" + id
                + "\",\"kind\":\"STATIC\",\"limit\":40,\"operator\":\"BIGGER\"}]}}";
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebEditRowAlarms.update(s, 41, change, "de", NOW.plusMinutes(1)));
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        ObjectNode rule = AlarmFormats.parseList(store.latest(41, "Alarm Config").getValue()).get(0);
        assertFalse(rule.has("pattern"));
        assertEquals("40", rule.get("limit").asText());
        JsonNode read = FakeEditStore.json(ResourceWebEditRowAlarms.settings(store, 41, "de")).get("alarms").get("rules").get(0);
        assertEquals("STATIC", read.get("kind").asText());
        assertTrue(read.get("pattern").isNull());
    }

    @Test
    public void expectedJson() {
        ExpectedBand.Result band = new ExpectedBand.Result();
        band.settings = new PatternCheck.Settings();
        band.fromRule = true;
        List<AlarmRuleEvaluator.Point> history = new java.util.ArrayList<>();
        DateTime start = new DateTime(2026, 10, 5, 0, 0, ZONE);
        for (int i = 0; i < 8 * 7 * 24; i++) history.add(new AlarmRuleEvaluator.Point(start.plusHours(i), 10));
        DateTime shown = start.plusWeeks(8).plusHours(3);
        band.points.addAll(PatternCheck.bands(history, java.util.Collections.singletonList(shown), band.settings, ZONE, null));
        java.util.Map<String, Object> json = ResourceWebAnalysis.expectedJson("r1", band);
        assertEquals("r1", json.get("row"));
        assertEquals(RowStatus.OK.name(), json.get("status"));
        assertEquals(Boolean.TRUE, json.get("fromRule"));
        @SuppressWarnings("unchecked")
        List<Object[]> points = (List<Object[]>) json.get("points");
        assertEquals(1, points.size());
        assertEquals(shown.getMillis(), points.get(0)[0]);
        assertEquals(10d, (double) points.get(0)[1], 1e-9);
    }
}
