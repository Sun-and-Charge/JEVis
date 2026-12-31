/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.operation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * Values of a {@link ControlPoint}: the same checks as the web service (min/max, step counted from min or 0,
 * docs/WRITE-BACK.md section 12) before a command is sent, rounding of slider values to the step, the text sent in
 * the command and the text shown to the user. No JavaFX.
 */
public final class ControlPointValues {

    /** the value is below the minimum */
    public static final String BELOW_MIN = "BELOW_MIN";
    /** the value is above the maximum */
    public static final String ABOVE_MAX = "ABOVE_MAX";
    /** the value is no multiple of the step */
    public static final String STEP = "STEP";
    /** not a finite number */
    public static final String NOT_A_NUMBER = "NOT_A_NUMBER";

    private static final double EPSILON = 1e-9;

    private ControlPointValues() {
    }

    /**
     * @return null if the server will accept the value, else {@link #BELOW_MIN}, {@link #ABOVE_MAX}, {@link #STEP} or
     * {@link #NOT_A_NUMBER}; booleans are always valid
     */
    public static String check(ControlPoint point, double value) {
        if (point.isBoolean()) return null;
        if (!Double.isFinite(value)) return NOT_A_NUMBER;
        if (point.min != null && value < point.min - EPSILON) return BELOW_MIN;
        if (point.max != null && value > point.max + EPSILON) return ABOVE_MAX;
        if (point.step != null && point.step > 0) {
            double base = point.min != null ? point.min : 0;
            double k = (value - base) / point.step;
            if (Math.abs(k - Math.rint(k)) > 1e-6) return STEP;
        }
        return null;
    }

    /**
     * A value of a slider or ± buttons as the point accepts it: within min/max and on the next step (counted from min or
     * 0); booleans become 1 or 0.
     */
    public static double snap(ControlPoint point, double value) {
        if (point.isBoolean()) return value != 0 ? 1 : 0;
        if (!Double.isFinite(value)) return value;
        double result = value;
        if (point.step != null && point.step > 0) {
            BigDecimal step = BigDecimal.valueOf(point.step);
            BigDecimal base = BigDecimal.valueOf(point.min != null ? point.min : 0);
            BigDecimal k = BigDecimal.valueOf(value).subtract(base).divide(step, 0, RoundingMode.HALF_UP);
            result = base.add(k.multiply(step)).doubleValue();
        }
        if (point.min != null && result < point.min) result = point.min;
        if (point.max != null && result > point.max) result = point.max;
        if (point.step != null && point.step > 0 && point.max != null && check(point, result) != null) {
            /* max is no step: the highest step below it */
            BigDecimal step = BigDecimal.valueOf(point.step);
            BigDecimal base = BigDecimal.valueOf(point.min != null ? point.min : 0);
            BigDecimal k = BigDecimal.valueOf(result).subtract(base).divide(step, 0, RoundingMode.FLOOR);
            result = base.add(k.multiply(step)).doubleValue();
        }
        return result;
    }

    /** the value of the command: booleans {@code true}/{@code false}, numbers plain with '.' ({@code 21.5}, {@code 0}) */
    public static String commandValue(ControlPoint point, double value) {
        if (point.isBoolean()) return value != 0 ? "true" : "false";
        BigDecimal number = BigDecimal.valueOf(value);
        return number.compareTo(BigDecimal.ZERO) == 0 ? "0" : number.stripTrailingZeros().toPlainString();
    }

    /**
     * A value of the server as the user reads it: booleans with the labels ("Ein"/"Aus"), numbers in the locale with
     * the unit; "–" for null.
     */
    public static String display(ControlPoint point, String value, Locale locale) {
        if (value == null || value.trim().isEmpty()) return "–";
        if (point.isBoolean()) {
            Boolean b = toBoolean(value);
            return b == null ? value : b ? point.labelOn : point.labelOff;
        }
        Double number = toNumber(value);
        if (number == null) return value;
        String text = number(number, locale);
        return point.unit != null && !point.unit.isEmpty() ? text + " " + point.unit : text;
    }

    /** the number in the locale without grouping, up to 6 fraction digits ("21,5") */
    public static String number(double value, Locale locale) {
        NumberFormat format = NumberFormat.getNumberInstance(locale != null ? locale : Locale.getDefault());
        format.setMaximumFractionDigits(6);
        format.setGroupingUsed(false);
        return format.format(value);
    }

    /** "true"/"1" → true, "false"/"0" → false, else null (also "1.0"/"0.0" of a Data row) */
    public static Boolean toBoolean(String value) {
        if (value == null) return null;
        String t = value.trim();
        if (t.equalsIgnoreCase("true")) return true;
        if (t.equalsIgnoreCase("false")) return false;
        Double number = toNumber(t);
        if (number == null) return null;
        if (number == 1) return true;
        if (number == 0) return false;
        return null;
    }

    /** a value text of the server as number ({@code true} = 1), null if none */
    public static Double toNumber(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        String t = value.trim();
        if (t.equalsIgnoreCase("true")) return 1d;
        if (t.equalsIgnoreCase("false")) return 0d;
        try {
            double d = Double.parseDouble(t);
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
