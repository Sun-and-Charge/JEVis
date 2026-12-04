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

import org.jevis.commons.json.JsonAlarm;
import org.joda.time.DateTime;

import java.util.regex.Pattern;

/**
 * Identity of an alarm across configurations (docs/ALARMS-OUTAGE.md "Acknowledgement per alarm"):
 * {@code <object>|<attribute>|<epoch ms>|<type>}. Log entries with the same key are one alarm line.
 */
public final class AlarmKey {

    private static final Pattern VALID = Pattern.compile("\\d{1,19}\\|[^|\\p{Cntrl}]{0,200}\\|-?\\d{1,19}\\|[A-Z0-9_]{1,30}");

    private AlarmKey() {
    }

    public static String of(long object, String attribute, long millis, AlarmType type) {
        return object + "|" + (attribute != null ? attribute.replace("|", "") : "") + "|" + millis + "|"
                + (type != null ? type : AlarmType.NONE).name();
    }

    /** @return the key of a log entry, null without object or valid time stamp */
    public static String of(JsonAlarm alarm) {
        if (alarm == null || alarm.getObject() == null) return null;
        Long millis = millis(alarm.getTimeStamp());
        return millis != null ? of(alarm.getObject(), alarm.getAttribute(), millis, alarm.getAlarmType()) : null;
    }

    /** @return the time of a log entry ({@code DateTime.toString()} of JEAlarm, ISO 8601), null if invalid */
    public static Long millis(String timeStamp) {
        if (timeStamp == null || timeStamp.trim().isEmpty()) return null;
        try {
            return new DateTime(timeStamp.trim()).getMillis();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static boolean isValid(String key) {
        return key != null && VALID.matcher(key).matches();
    }

    /** @return the object id of a valid key, null otherwise */
    public static Long object(String key) {
        return isValid(key) ? Long.valueOf(key.substring(0, key.indexOf('|'))) : null;
    }

    /** @return the time of a valid key, null otherwise */
    public static Long time(String key) {
        if (!isValid(key)) return null;
        String[] parts = key.split("\\|", -1);
        return Long.valueOf(parts[2]);
    }
}
