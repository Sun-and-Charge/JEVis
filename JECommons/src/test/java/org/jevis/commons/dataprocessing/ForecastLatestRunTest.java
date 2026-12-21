/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the terms of the GNU General Public
 * License as published by the Free Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with JECommons. If not, see
 * <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.dataprocessing;

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;

/**
 * A forecast without "Keep Values" that is far behind jumps to the newest cycle: the same "Last Run" the catch-up
 * loop would reach for its last run, without the runs in between.
 */
public class ForecastLatestRunTest {

    private static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");
    private static final long MINUTE = 60_000L;
    private static final long HOUR = 60 * MINUTE;
    private static final long DAY = 24 * HOUR;

    /** the "Last Run" of the last run of the loop in ProcessManager (isReady → run → nextRun) */
    private static DateTime byLoop(DateTime lastRun, long cycle, DateTimeZone zone, DateTime latestInput) {
        DateTime run = lastRun;
        DateTime last = lastRun;
        while (!run.plus(cycle).isAfter(latestInput)) {
            last = run;
            run = ForecastDataObject.nextRun(run, cycle, zone);
        }
        return last;
    }

    @Test
    public void missingLastRunFrom1990JumpsToTheNewestQuarterHour() {
        DateTime lastRun = new DateTime(1990, 1, 1, 0, 0, DateTimeZone.UTC);
        DateTime latestInput = new DateTime(2026, 12, 21, 10, 7, DateTimeZone.UTC);
        DateTime latest = ForecastDataObject.latestRun(lastRun, 15 * MINUTE, BERLIN, latestInput);
        assertEquals(new DateTime(2026, 12, 21, 9, 45, DateTimeZone.UTC).getMillis(), latest.getMillis());
    }

    @Test
    public void notReadyStaysWhereItIs() {
        DateTime lastRun = new DateTime(2026, 12, 21, 10, 0, DateTimeZone.UTC);
        DateTime latestInput = new DateTime(2026, 12, 21, 10, 14, DateTimeZone.UTC);
        assertEquals(lastRun, ForecastDataObject.latestRun(lastRun, 15 * MINUTE, BERLIN, latestInput));
    }

    @Test
    public void dailyCycleKeepsMidnightAcrossTheChanges() {
        DateTime lastRun = new DateTime(2026, 1, 1, 0, 0, BERLIN).withZone(DateTimeZone.UTC);
        DateTime latestInput = new DateTime(2026, 12, 21, 5, 0, BERLIN).withZone(DateTimeZone.UTC);
        DateTime latest = ForecastDataObject.latestRun(lastRun, DAY, BERLIN, latestInput);
        assertEquals(new DateTime(2026, 12, 20, 0, 0, BERLIN).getMillis(), latest.getMillis());
        assertEquals(byLoop(lastRun, DAY, BERLIN, latestInput).getMillis(), latest.getMillis());
    }

    @Test
    public void sameResultAsTheLoopForManyCases() {
        Random random = new Random(7);
        long[] cycles = {15 * MINUTE, HOUR, 6 * HOUR, DAY, 7 * DAY};
        for (int i = 0; i < 300; i++) {
            long cycle = cycles[random.nextInt(cycles.length)];
            DateTime lastRun = new DateTime(2024, 1, 1, 0, 0, BERLIN).plusMinutes(15 * random.nextInt(4 * 24 * 300))
                    .withZone(DateTimeZone.UTC);
            DateTime latestInput = lastRun.plusMinutes(random.nextInt(60 * 24 * 400));
            DateTime expected = byLoop(lastRun, cycle, BERLIN, latestInput);
            DateTime actual = ForecastDataObject.latestRun(lastRun, cycle, BERLIN, latestInput);
            assertEquals("cycle " + cycle + " from " + lastRun + " to " + latestInput, expected.getMillis(), actual.getMillis());
        }
    }
}
