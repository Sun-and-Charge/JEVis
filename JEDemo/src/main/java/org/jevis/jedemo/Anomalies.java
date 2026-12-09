/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.jedemo.ReplayPlanner.Sample;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Planned deviations in replayed raw rows, so the demo shows the alarm rule "Erwartungswert" (docs/DEMO.md
 * "Anomalies"): in the chosen weeks, on one weekday between two local times, the replayed values of a row are raised
 * (factor > 1) or lowered. For counter readings the increments in the window are scaled, so the reading keeps rising.
 */
final class Anomalies {
    private static final Logger logger = LogManager.getLogger(Anomalies.class);
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private Anomalies() {
    }

    /** one entry of the attribute "Anomalies" */
    static final class Anomaly {
        /** raw data row (class Data) */
        public long row;
        /** factor for the values (interval values) or the increments (counter readings) in the window */
        public double factor = 1.6;
        /** ISO weekday 1 (Monday) to 7 */
        public int weekday = 3;
        /** local start time "HH:mm" (inclusive) */
        public String from = "01:00";
        /** local end time "HH:mm" (exclusive) */
        public String to = "04:00";
        /** in ISO weeks whose number modulo everyWeeks is weekOffset (every 4th week: 0 = weeks 4, 8, …) */
        public int everyWeeks = 4;
        public int weekOffset = 0;

        boolean valid() {
            try {
                return row > 0 && factor > 0 && !Double.isInfinite(factor) && weekday >= 1 && weekday <= 7
                        && everyWeeks >= 1 && LocalTime.parse(from).isBefore(LocalTime.parse(to));
            } catch (Exception e) {
                return false;
            }
        }

        boolean covers(ZonedDateTime local) {
            if (local.getDayOfWeek() != DayOfWeek.of(weekday)) return false;
            if (local.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) % everyWeeks != Math.floorMod(weekOffset, everyWeeks)) return false;
            LocalTime time = local.toLocalTime();
            return !time.isBefore(LocalTime.parse(from)) && time.isBefore(LocalTime.parse(to));
        }
    }

    /** @return the valid entries of the JSON list; empty for an empty or unreadable value */
    static List<Anomaly> parse(String json) {
        if (json == null || json.trim().isEmpty()) return Collections.emptyList();
        try {
            List<Anomaly> result = new ArrayList<>();
            for (Anomaly a : Arrays.asList(MAPPER.readValue(json, Anomaly[].class))) {
                if (a != null && a.valid()) result.add(a);
                else logger.warn("Ignored invalid anomaly entry in \"{}\"", DemoConfig.A_ANOMALIES);
            }
            return result;
        } catch (Exception e) {
            logger.error("Could not read \"{}\": {}", DemoConfig.A_ANOMALIES, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * @param planned   the planned samples of one row (sorted), from {@link ReplayPlanner#plan}
     * @param lastValue the row's last written value (start of a counter reading)
     * @param counter   the planned values are counter readings
     * @return the samples with the deviation applied; the same list if no entry covers them
     */
    static List<Sample> apply(List<Sample> planned, Object lastValue, boolean counter, List<Anomaly> anomalies) {
        if (anomalies == null || anomalies.isEmpty() || planned.isEmpty()) return planned;
        List<Sample> result = new ArrayList<>(planned.size());
        Double previous = counter && lastValue instanceof Number ? ((Number) lastValue).doubleValue() : null;
        double extra = 0;
        boolean changed = false;
        for (Sample s : planned) {
            Object value = s.getValue();
            if (!(value instanceof Number)) {
                result.add(s);
                continue;
            }
            double v = ((Number) value).doubleValue();
            double factor = factor(s, anomalies);
            if (counter) {
                if (previous != null && factor != 1) extra += Math.max(0, v - previous) * (factor - 1);
                previous = v;
                if (extra != 0) changed = true;
                result.add(new Sample(s.getTimestamp(), ReplayPlanner.tidy(v + extra)));
            } else if (factor != 1) {
                changed = true;
                result.add(new Sample(s.getTimestamp(), v * factor));
            } else {
                result.add(s);
            }
        }
        return changed ? result : planned;
    }

    private static double factor(Sample s, List<Anomaly> anomalies) {
        ZonedDateTime local = s.getTimestamp().atZone(ReplayPlanner.ZONE);
        double factor = 1;
        for (Anomaly a : anomalies) {
            if (a.covers(local)) factor *= a.factor;
        }
        return factor;
    }
}
