/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.ws.sql;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Plausibility of a series of values of one row (R11 CSV import, docs/CORRECTIONS.md), like the manual entry of the
 * web app: a counter reading lower than the reading before it (in the series or the last stored reading before it)
 * and values (for counters the difference to the reading before) outside the limits of "Stufe 1".
 */
public final class SamplePlausibility {

    public static final String CODE_COUNTER_FALLING = "COUNTER_FALLING";
    public static final String CODE_OUT_OF_LIMITS = "OUT_OF_LIMITS";

    private SamplePlausibility() {
    }

    /** one warning */
    public static final class Warning {
        public final long timestamp;
        public final double value;
        public final String code;
        public final String text;

        Warning(long timestamp, double value, String code, String text) {
            this.timestamp = timestamp;
            this.value = value;
            this.code = code;
            this.text = text;
        }
    }

    /**
     * @param values   the values by time stamp (ms), ascending
     * @param previous the last stored value before the first one (counters), null if none
     * @param counter  whether the row is a counter (clean data with "Conversion to Differential")
     * @param min      lower limit, null if none
     * @param max      upper limit, null if none
     * @param language "de" for German texts, else English
     * @return the warnings in time order
     */
    public static List<Warning> check(TreeMap<Long, Double> values, Double previous, boolean counter, Double min,
                                      Double max, String language) {
        boolean de = "de".equals(language);
        List<Warning> result = new ArrayList<>();
        Double before = previous;
        for (Map.Entry<Long, Double> e : values.entrySet()) {
            Double value = e.getValue();
            if (value == null || value.isNaN() || value.isInfinite()) continue;
            if (counter) {
                if (before != null) {
                    if (value < before) {
                        result.add(new Warning(e.getKey(), value, CODE_COUNTER_FALLING,
                                (de ? "Zählerstand fällt: " : "Counter reading falls: ") + format(value) + " < " + format(before)));
                    } else {
                        String limit = limitText(value - before, min, max, de, true);
                        if (limit != null) result.add(new Warning(e.getKey(), value, CODE_OUT_OF_LIMITS, limit));
                    }
                }
                before = value;
            } else {
                String limit = limitText(value, min, max, de, false);
                if (limit != null) result.add(new Warning(e.getKey(), value, CODE_OUT_OF_LIMITS, limit));
            }
        }
        return result;
    }

    private static String limitText(double value, Double min, Double max, boolean de, boolean difference) {
        String what = difference ? (de ? "Differenz " : "difference ") : "";
        String head = de ? "außerhalb der Grenzwerte: " : "outside the limits: ";
        if (min != null && value < min) return head + what + format(value) + " < " + format(min);
        if (max != null && value > max) return head + what + format(value) + " > " + format(max);
        return null;
    }

    /** a number without exponent and trailing zeros, rounded to 6 decimals */
    static String format(double value) {
        return BigDecimal.valueOf(value).setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
