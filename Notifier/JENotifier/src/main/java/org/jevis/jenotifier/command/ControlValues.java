/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of Notifier.
 * <p>
 * Notifier is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * Notifier is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * Notifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * Notifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier.command;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

/**
 * Conversion and validation of control point values (NUMBER / BOOLEAN) between the text of a command, the device and
 * the result.
 */
public final class ControlValues {

    /** longest value text the server stores ({@code device_command.old_value} / {@code readback_value}) */
    public static final int MAX_VALUE_LENGTH = 64;

    private ControlValues() {
    }

    /**
     * @return {@link Boolean} for BOOLEAN, {@link Double} for NUMBER
     * @throws IllegalArgumentException if the text is not a valid value of the type
     */
    public static Object parse(Command.ValueType type, String text) {
        return type == Command.ValueType.BOOLEAN ? parseBoolean(text) : parseNumber(text);
    }

    /** {@code true}/{@code false} (any case) or {@code 1}/{@code 0} */
    public static boolean parseBoolean(String text) {
        if (text != null) {
            String t = text.trim();
            if (t.equalsIgnoreCase("true") || t.equals("1")) return true;
            if (t.equalsIgnoreCase("false") || t.equals("0")) return false;
        }
        throw new IllegalArgumentException("Not a Boolean value (true/false/1/0): " + text);
    }

    /** a finite number with '.' as decimal separator */
    public static double parseNumber(String text) {
        if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException("No value");
        String t = text.trim();
        double d;
        try {
            d = Double.parseDouble(t);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Not a number: " + text);
        }
        if (Double.isNaN(d) || Double.isInfinite(d) || t.endsWith("d") || t.endsWith("D") || t.endsWith("f") || t.endsWith("F")) {
            throw new IllegalArgumentException("Not a number: " + text);
        }
        return d;
    }

    /** true if the number has no fractional part */
    public static boolean isIntegral(double d) {
        return !Double.isInfinite(d) && d == Math.rint(d);
    }

    /**
     * The value as text for results and payloads: numbers without exponent and trailing zeros ({@code 21}, {@code 21.5}),
     * booleans as {@code true}/{@code false}, others with {@code toString()}; null stays null.
     */
    public static String format(Object value) {
        if (value == null) return null;
        if (value instanceof Boolean) return value.toString();
        if (value instanceof Float || value instanceof Double) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) return String.valueOf(d);
            /* Float through its own text, so 21.1f is "21.1" and not 21.100000381… */
            BigDecimal bd = value instanceof Float ? new BigDecimal(value.toString()) : BigDecimal.valueOf(d);
            bd = bd.stripTrailingZeros();
            return bd.scale() < 0 ? bd.setScale(0).toPlainString() : bd.toPlainString();
        }
        if (value instanceof BigDecimal) {
            BigDecimal bd = ((BigDecimal) value).stripTrailingZeros();
            return bd.scale() < 0 ? bd.setScale(0).toPlainString() : bd.toPlainString();
        }
        return value.toString();
    }

    /**
     * The MQTT payload: {@code {value}} in the template replaced by the value; booleans as {@code true}/{@code false}
     * or, with "Boolean as number", as {@code 1}/{@code 0}. Empty template = {@code {value}}.
     */
    public static byte[] mqttPayload(String template, Object value, boolean booleanAsNumber) {
        String text;
        if (value instanceof Boolean) {
            text = booleanAsNumber ? (((Boolean) value) ? "1" : "0") : value.toString();
        } else {
            text = format(value);
        }
        String t = template == null || template.isEmpty() ? Command.DEFAULT_PAYLOAD : template;
        return t.replace("{value}", text).getBytes(StandardCharsets.UTF_8);
    }

    /** an MQTT payload as value text: UTF-8, trimmed, at most {@value #MAX_VALUE_LENGTH} characters */
    public static String payloadText(byte[] payload) {
        if (payload == null) return null;
        return truncate(new String(payload, StandardCharsets.UTF_8).trim(), MAX_VALUE_LENGTH);
    }

    public static String truncate(String text, int max) {
        if (text == null || text.length() <= max) return text;
        return max <= 1 ? text.substring(0, max) : text.substring(0, max - 1) + "…";
    }
}
