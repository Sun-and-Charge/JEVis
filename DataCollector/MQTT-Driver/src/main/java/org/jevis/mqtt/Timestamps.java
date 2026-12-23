/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MQTT-Driver.
 * <p>
 * MQTT-Driver is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * MQTT-Driver is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MQTT-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MQTT-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mqtt;

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.DateTimeFormatter;
import org.joda.time.format.ISODateTimeFormat;

import java.math.BigDecimal;

/**
 * Time stamps in payloads: ISO 8601 (with or without offset; without one in the given zone) or epoch numbers whose
 * unit is detected from their size (seconds, milliseconds, microseconds, nanoseconds).
 */
public final class Timestamps {

    private Timestamps() {
    }

    private static final DateTimeFormatter ISO = ISODateTimeFormat.dateTimeParser().withOffsetParsed();

    /** epoch millis of an epoch number: below 1e11 seconds, below 1e14 ms, below 1e17 µs, else ns */
    public static long epochMillis(double value) {
        double abs = Math.abs(value);
        if (abs < 1e11) return Math.round(value * 1000d);
        if (abs < 1e14) return Math.round(value);
        if (abs < 1e17) return Math.round(value / 1000d);
        return Math.round(value / 1_000_000d);
    }

    /**
     * The time stamp of a text: an epoch number or ISO 8601 ({@code 2026-12-01T10:00:00Z}, also with a space instead
     * of 'T'); without offset in the zone.
     *
     * @throws IllegalArgumentException if the text is no time stamp
     */
    public static DateTime parse(String text, DateTimeZone zone) {
        if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException("empty time stamp");
        String t = text.trim();
        if (t.matches("-?\\d+(\\.\\d+)?")) {
            return new DateTime(epochMillis(new BigDecimal(t).doubleValue()), zone);
        }
        if (t.length() > 10 && t.charAt(10) == ' ') t = t.substring(0, 10) + "T" + t.substring(11);
        try {
            boolean hasOffset = t.endsWith("Z") || t.matches(".*T.*[+-]\\d{2}(:?\\d{2})?$");
            if (hasOffset) return ISO.parseDateTime(t).withZone(zone);
            return ISODateTimeFormat.dateTimeParser().withZone(zone).parseDateTime(t);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("not a time stamp: '" + shorten(t) + "'");
        }
    }

    static String shorten(String text) {
        return text.length() > 60 ? text.substring(0, 60) + "…" : text;
    }
}
