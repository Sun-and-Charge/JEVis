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
package org.jevis.commons.report;

import org.joda.time.DateTime;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Tender point 07 "Jetzt ausführen": the period a run now renders, shared by JEReport (which runs it) and the web
 * service (which shows it before asking): the last complete period of the schedule, i.e. the period that ended last
 * before now, aligned like "Start Record" (same time of day, day of week or month).
 */
public final class RunNowPeriod {

    /** schedules a run now accepts (as report on demand) */
    public static final List<String> SCHEDULES = Collections.unmodifiableList(Arrays.asList("DAILY", "WEEKLY", "MONTHLY",
            "QUARTERLY", "YEARLY"));

    private RunNowPeriod() {
    }

    /**
     * @param startRecord "Start Record" in the report's time zone
     * @return the start of the last complete period (Start Record plus or minus whole periods), null for a schedule
     * other than DAILY … YEARLY or without Start Record
     */
    public static DateTime lastCompleteStart(String schedule, DateTime startRecord, DateTime now) {
        if (schedule == null || startRecord == null) return null;
        String s = schedule.trim().toUpperCase(Locale.ROOT);
        if (!SCHEDULES.contains(s)) return null;
        /* the largest k (also negative) with startRecord + (k + 1) periods <= now */
        int k = 0;
        if (!step(startRecord, s, 1).isAfter(now)) {
            while (!step(startRecord, s, k + 2).isAfter(now)) k++;
        } else {
            while (step(startRecord, s, k + 1).isAfter(now)) k--;
        }
        return step(startRecord, s, k);
    }

    /** {@code start} plus {@code count} periods of the schedule (counted from start, so a month end does not drift) */
    public static DateTime step(DateTime start, String schedule, int count) {
        switch (schedule) {
            case "WEEKLY":
                return start.plusWeeks(count);
            case "MONTHLY":
                return start.plusMonths(count);
            case "QUARTERLY":
                return start.plusMonths(3 * count);
            case "YEARLY":
                return start.plusYears(count);
            default:
                return start.plusDays(count);
        }
    }
}
