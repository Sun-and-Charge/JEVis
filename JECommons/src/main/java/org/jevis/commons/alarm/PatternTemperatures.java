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
package org.jevis.commons.alarm;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;

import java.util.*;

/**
 * Reads the daily mean temperatures of the temperature row of a rule "Erwartungswert" (attribute "Value" of
 * {@link PatternCheck.Settings#temperatureRow}), for JEAlarm and the expected band of the charts.
 */
public final class PatternTemperatures {
    private static final Logger logger = LogManager.getLogger(PatternTemperatures.class);

    private PatternTemperatures() {
    }

    /**
     * @return the daily means by local day between from and to; empty without a temperature row, without read access
     * or without values (the rule then works without adjustment)
     */
    public static Map<LocalDate, Double> load(JEVisDataSource ds, PatternCheck.Settings settings, DateTime from,
                                              DateTime to, DateTimeZone zone) {
        if (settings == null || settings.temperatureRow == null || ds == null) return Collections.emptyMap();
        try {
            JEVisObject row = ds.getObject(settings.temperatureRow);
            JEVisAttribute value = row == null ? null : row.getAttribute("Value");
            if (value == null) {
                logger.warn("Temperature row {} of a rule 'Erwartungswert' is not readable", settings.temperatureRow);
                return Collections.emptyMap();
            }
            List<AlarmRuleEvaluator.Point> points = new ArrayList<>();
            for (JEVisSample sample : value.getSamples(from, to)) {
                Double v = sample.getValueAsDouble();
                if (v != null && Double.isFinite(v)) points.add(new AlarmRuleEvaluator.Point(sample.getTimestamp(), v));
            }
            return TemperatureModel.dailyMeans(points, zone);
        } catch (Exception e) {
            logger.error("Could not read temperature row {}", settings.temperatureRow, e);
            return Collections.emptyMap();
        }
    }
}
