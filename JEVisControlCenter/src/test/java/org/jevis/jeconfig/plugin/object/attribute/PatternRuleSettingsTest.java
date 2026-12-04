/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.object.attribute;

import com.fasterxml.jackson.databind.JsonNode;
import org.jevis.commons.alarm.AlarmRule;
import org.jevis.commons.alarm.ExpectedProfile;
import org.jevis.commons.alarm.PatternCheck;
import org.jevis.commons.json.JsonAlarmConfig;
import org.jevis.commons.json.JsonAlarmPattern;
import org.jevis.commons.json.JsonTools;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class PatternRuleSettingsTest {

    /** as the editor stores the attribute: List.toString of the rules */
    private static String store(List<JsonAlarmConfig> rules) {
        return rules.toString();
    }

    private static List<JsonAlarmConfig> read(String json) throws Exception {
        return new ArrayList<>(Arrays.asList(JsonTools.objectMapper().readValue(json, JsonAlarmConfig[].class)));
    }

    @Test
    public void newRuleHasDefaultsAndOnlyThePattern() throws Exception {
        List<JsonAlarmConfig> rules = new ArrayList<>();
        JsonAlarmConfig rule = PatternRuleSettings.newRule(rules, "Expected");
        assertEquals("3", rule.getId());
        assertNull(rule.getLimit());
        assertNull(rule.getLimitData());
        assertNull(rule.getOperator());
        assertNull(rule.getNoData());
        assertNull(rule.getAverage());
        assertEquals("PATTERN", AlarmEditor.kindOf(rule));

        JsonNode pattern = JsonTools.objectMapper().readTree(store(Arrays.asList(rule))).get(0).get("pattern");
        assertEquals(4, pattern.get("weeks").asInt());
        assertEquals("MEDIUM", pattern.get("sensitivity").asText());
        assertEquals(4, pattern.get("slots").asInt());
        assertEquals(25, pattern.get("dailyPercent").asDouble(), 0);
        assertFalse(pattern.get("excludeAcknowledged").asBoolean());

        /* JEAlarm reads it as a pattern rule with the defaults */
        AlarmRule parsed = AlarmRule.parse(read(store(Arrays.asList(rule))), "test").get(0);
        assertEquals(AlarmRule.Kind.PATTERN, parsed.getKind());
        assertEquals(PatternCheck.DEFAULT_WEEKS, parsed.getPattern().weeks);
        assertEquals(PatternCheck.DEFAULT_SLOTS, parsed.getPattern().slots);
        assertEquals(PatternCheck.DEFAULT_DAILY_PERCENT, parsed.getPattern().dailyPercent, 0);
    }

    @Test
    public void newRuleTakesAnotherIdWhenThreeIsUsed() {
        List<JsonAlarmConfig> rules = new ArrayList<>();
        for (String id : new String[]{"0", "1", "3"}) {
            JsonAlarmConfig c = new JsonAlarmConfig();
            c.setId(id);
            rules.add(c);
        }
        assertEquals("4", PatternRuleSettings.newRule(rules, "Expected").getId());
    }

    @Test
    public void switchedOffChecksAreStoredAsZeroAndReadBack() throws Exception {
        PatternRuleSettings s = new PatternRuleSettings();
        s.weeks = 12;
        s.sensitivity = ExpectedProfile.Sensitivity.HIGH;
        s.curve = false;
        s.slots = 6;
        s.dailyPercent = 40;
        s.excludeAcknowledged = true;
        JsonAlarmPattern json = s.toJson();
        assertEquals(Integer.valueOf(0), json.getSlots());
        assertEquals(40d, json.getDailyPercent(), 0);

        PatternRuleSettings back = PatternRuleSettings.of(json);
        assertFalse(back.curve);
        assertEquals(PatternCheck.DEFAULT_SLOTS, back.slots);
        assertTrue(back.daily);
        assertEquals(12, back.weeks);
        assertEquals(ExpectedProfile.Sensitivity.HIGH, back.sensitivity);
        assertTrue(back.excludeAcknowledged);

        s.curve = true;
        s.daily = false;
        JsonAlarmConfig rule = new JsonAlarmConfig();
        PatternRuleSettings.applyTo(rule, s.toJson());
        PatternCheck.Settings engine = AlarmRule.parse(read(store(Arrays.asList(rule))), "test").get(0).getPattern();
        assertEquals(6, engine.slots);
        assertNull("daily check off", engine.dailyPercent);
        assertEquals(ExpectedProfile.Sensitivity.HIGH, engine.sensitivity);
        assertTrue(engine.excludeAcknowledged);
    }

    @Test
    public void missingValuesMeanTheDefaults() {
        PatternRuleSettings s = PatternRuleSettings.of(new JsonAlarmPattern());
        assertEquals(PatternCheck.DEFAULT_WEEKS, s.weeks);
        assertEquals(ExpectedProfile.Sensitivity.MEDIUM, s.sensitivity);
        assertTrue(s.curve);
        assertTrue(s.daily);
        assertEquals(PatternCheck.DEFAULT_DAILY_PERCENT, s.dailyPercent, 0);
        assertNull(s.problem());
    }

    @Test
    public void problems() {
        PatternRuleSettings s = new PatternRuleSettings();
        s.curve = false;
        s.daily = false;
        assertNotNull(s.problem());
        s = new PatternRuleSettings();
        s.weeks = 0;
        assertNotNull(s.problem());
        s.weeks = 53;
        assertNotNull(s.problem());
        s = new PatternRuleSettings();
        s.slots = 97;
        assertNotNull(s.problem());
        s.curve = false;
        assertNull("switched off check is not checked", s.problem());
        s = new PatternRuleSettings();
        s.dailyPercent = 0.5;
        assertNotNull(s.problem());
    }

    @Test
    public void makingARulePatternRemovesTheOtherKeys() {
        JsonAlarmConfig rule = new JsonAlarmConfig();
        rule.setId("0");
        rule.setLimit("10");
        rule.setOperator(">");
        rule.setAverage("60");
        rule.setTolerance("5");
        PatternRuleSettings.applyTo(rule, new PatternRuleSettings().toJson());
        assertNull(rule.getLimit());
        assertNull(rule.getOperator());
        assertNull(rule.getAverage());
        assertEquals("tolerance kept as for other rules", "5", rule.getTolerance());
        assertEquals("PATTERN", AlarmEditor.kindOf(rule));
    }

    @Test
    public void existingRulesRoundTripUnchanged() throws Exception {
        String stored = "[{\"name\":\"Grenzwert\",\"id\":\"0\",\"limit\":\"100\",\"operator\":\">\",\"tolerance\":\"0\"},"
                + "{\"name\":\"Vergleich\",\"id\":\"1\",\"limitData\":\"4711:Value\",\"operator\":\"<\",\"tolerance\":\"10\",\"average\":\"60\"},"
                + "{\"name\":\"Ausfall\",\"id\":\"2\",\"noData\":\"120\"},"
                + "{\"name\":\"Erwartungswert\",\"id\":\"3\",\"pattern\":{\"weeks\":6}}]";
        List<JsonAlarmConfig> rules = read(stored);
        assertEquals("STATIC", AlarmEditor.kindOf(rules.get(0)));
        assertEquals("DYNAMIC", AlarmEditor.kindOf(rules.get(1)));
        assertEquals("NO_DATA", AlarmEditor.kindOf(rules.get(2)));
        assertEquals("PATTERN", AlarmEditor.kindOf(rules.get(3)));

        /* the editor writes the older keys as null (unchanged behaviour); the values stay the same */
        JsonNode before = JsonTools.objectMapper().readTree(stored);
        JsonNode after = withoutNulls(JsonTools.objectMapper().readTree(store(rules)));
        assertEquals(before, after);
        /* and a second save gives the same text */
        assertEquals(store(rules), store(read(store(rules))));
    }

    private static JsonNode withoutNulls(JsonNode node) {
        if (node.isObject()) {
            com.fasterxml.jackson.databind.node.ObjectNode object = (com.fasterxml.jackson.databind.node.ObjectNode) node;
            List<String> nulls = new ArrayList<>();
            object.fieldNames().forEachRemaining(name -> {
                if (object.get(name).isNull()) nulls.add(name);
            });
            object.remove(nulls);
            object.elements().forEachRemaining(PatternRuleSettingsTest::withoutNulls);
        } else if (node.isArray()) {
            node.elements().forEachRemaining(PatternRuleSettingsTest::withoutNulls);
        }
        return node;
    }
}
