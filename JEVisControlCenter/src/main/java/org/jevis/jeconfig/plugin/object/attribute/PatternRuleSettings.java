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

import org.jevis.commons.alarm.ExpectedProfile;
import org.jevis.commons.alarm.PatternCheck;
import org.jevis.commons.alarm.TemperatureModel;
import org.jevis.commons.json.JsonAlarmConfig;
import org.jevis.commons.json.JsonAlarmPattern;

import java.util.List;

/**
 * Form model of an alarm rule "Erwartungswert" (learned pattern, docs/ALARMS-OUTAGE.md) in the {@link AlarmEditor}:
 * the stored {@link JsonAlarmPattern} with the defaults filled in, the two checks as switches, and back. Same limits
 * as the web service ({@code PUT /web/rows/{rowId}/alarm-settings}).
 */
final class PatternRuleSettings {
    static final int MIN_WEEKS = 1;
    static final int MAX_WEEKS = 52;
    static final int MIN_SLOTS = 1;
    static final int MAX_SLOTS = 96;
    static final double MIN_PERCENT = 1;
    static final double MAX_PERCENT = 1000;
    /** limits of the heating and cooling base in degrees Celsius (as the web service) */
    static final double MIN_BASE = -30;
    static final double MAX_BASE = 40;
    /** id of a new pattern rule if free (as the web service) */
    static final String PREFERRED_ID = "3";

    int weeks = PatternCheck.DEFAULT_WEEKS;
    ExpectedProfile.Sensitivity sensitivity = ExpectedProfile.Sensitivity.MEDIUM;
    boolean curve = true;
    int slots = PatternCheck.DEFAULT_SLOTS;
    boolean daily = true;
    double dailyPercent = PatternCheck.DEFAULT_DAILY_PERCENT;
    boolean excludeAcknowledged = false;
    /** SEASON: same season of the last 3 years (the weeks are the fallback); WEEKS: only the last weeks */
    PatternCheck.Learning learning = PatternCheck.Learning.SEASON;
    /** outside temperature row, null = no temperature adjustment */
    Long temperatureRow;
    double heatingBase = TemperatureModel.DEFAULT_HEATING_BASE;
    double coolingBase = TemperatureModel.DEFAULT_COOLING_BASE;

    /** the stored settings with the defaults for missing values; a switched off check keeps its default value */
    static PatternRuleSettings of(JsonAlarmPattern json) {
        PatternRuleSettings s = new PatternRuleSettings();
        if (json == null) return s;
        if (json.getWeeks() != null && json.getWeeks() > 0) s.weeks = json.getWeeks();
        s.sensitivity = ExpectedProfile.Sensitivity.parse(json.getSensitivity());
        if (json.getSlots() != null) {
            if (json.getSlots() <= 0) s.curve = false;
            else s.slots = json.getSlots();
        }
        if (json.getDailyPercent() != null) {
            if (json.getDailyPercent() <= 0) s.daily = false;
            else s.dailyPercent = json.getDailyPercent();
        }
        s.excludeAcknowledged = Boolean.TRUE.equals(json.getExcludeAcknowledged());
        s.learning = PatternCheck.Learning.parse(json.getLearning());
        if (json.getTemperatureRow() != null && json.getTemperatureRow() > 0) s.temperatureRow = json.getTemperatureRow();
        if (json.getHeatingBase() != null && Double.isFinite(json.getHeatingBase())) s.heatingBase = json.getHeatingBase();
        if (json.getCoolingBase() != null && Double.isFinite(json.getCoolingBase())) s.coolingBase = json.getCoolingBase();
        return s;
    }

    /**
     * the older fields all written, a switched off check as 0; of the season and temperature keys only the values
     * that differ from the defaults (missing learning = SEASON, no temperature row, bases 15 / 18 °C)
     */
    JsonAlarmPattern toJson() {
        JsonAlarmPattern json = new JsonAlarmPattern();
        json.setWeeks(weeks);
        json.setSensitivity(sensitivity.name());
        json.setSlots(curve ? slots : 0);
        json.setDailyPercent(daily ? dailyPercent : 0d);
        json.setExcludeAcknowledged(excludeAcknowledged);
        if (learning != PatternCheck.Learning.SEASON) json.setLearning(learning.name());
        json.setTemperatureRow(temperatureRow);
        if (heatingBase != TemperatureModel.DEFAULT_HEATING_BASE) json.setHeatingBase(heatingBase);
        if (coolingBase != TemperatureModel.DEFAULT_COOLING_BASE) json.setCoolingBase(coolingBase);
        return json;
    }

    /** @return null if the settings can be stored, else the reason (German, English) */
    String[] problem() {
        if (!curve && !daily) {
            return new String[]{"Verlauf und Tagessumme können nicht beide ausgeschaltet sein.",
                    "The curve check and the daily total check cannot both be off."};
        }
        if (weeks < MIN_WEEKS || weeks > MAX_WEEKS) {
            return new String[]{"Lernzeitraum: 1 bis 52 Wochen.", "Learning period: 1 to 52 weeks."};
        }
        if (curve && (slots < MIN_SLOTS || slots > MAX_SLOTS)) {
            return new String[]{"Werte in Folge: 1 bis 96.", "Values in a row: 1 to 96."};
        }
        if (daily && (Double.isNaN(dailyPercent) || dailyPercent < MIN_PERCENT || dailyPercent > MAX_PERCENT)) {
            return new String[]{"Abweichung der Tagessumme: 1 bis 1000 %.", "Deviation of the daily total: 1 to 1000 %."};
        }
        if (!baseInRange(heatingBase) || !baseInRange(coolingBase)) {
            return new String[]{"Heiz- und Kühlgrenze: −30 bis 40 °C.", "Heating and cooling base: −30 to 40 °C."};
        }
        if (heatingBase > coolingBase) {
            return new String[]{"Die Heizgrenze darf nicht über der Kühlgrenze liegen.",
                    "The heating base must not be above the cooling base."};
        }
        return null;
    }

    private static boolean baseInRange(double value) {
        return !Double.isNaN(value) && value >= MIN_BASE && value <= MAX_BASE;
    }

    /** makes the rule a pattern rule: the keys of the other kinds are removed (as the web service does) */
    static void applyTo(JsonAlarmConfig rule, JsonAlarmPattern pattern) {
        rule.setPattern(pattern);
        rule.setLimit(null);
        rule.setLimitData(null);
        rule.setOperator(null);
        rule.setAverage(null);
        rule.setNoData(null);
    }

    /** a new pattern rule with the defaults, id 3 if free (as the web service) */
    static JsonAlarmConfig newRule(List<JsonAlarmConfig> existing, String name) {
        JsonAlarmConfig rule = new JsonAlarmConfig();
        rule.setName(name);
        boolean free = existing.stream().noneMatch(c -> PREFERRED_ID.equals(c.getId()));
        rule.setId(free ? PREFERRED_ID : AlarmEditor.nextId(existing));
        applyTo(rule, new PatternRuleSettings().toJson());
        return rule;
    }
}
