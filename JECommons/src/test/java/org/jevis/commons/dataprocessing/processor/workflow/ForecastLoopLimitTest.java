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
package org.jevis.commons.dataprocessing.processor.workflow;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * A forecast or math row far behind catches up one cycle per run; the job ends after a time budget (and when the
 * service cancels it) and continues in the next service cycle instead of running into the service's time limit.
 */
public class ForecastLoopLimitTest {

    @Test
    public void goesOnWithinTheBudget() {
        assertNull(ProcessManager.forecastStopReason(false, 1_000, 1_000 + 59_000, 60_000));
    }

    @Test
    public void stopsWhenTheBudgetIsUsed() {
        assertEquals("time budget of 60 s used", ProcessManager.forecastStopReason(false, 1_000, 61_000, 60_000));
    }

    @Test
    public void stopsWhenCancelled() {
        assertEquals("cancelled", ProcessManager.forecastStopReason(true, 1_000, 1_000, 60_000));
    }

    @Test
    public void budgetZeroMeansNoTimeLimit() {
        assertNull(ProcessManager.forecastStopReason(false, 0, Long.MAX_VALUE / 2, 0));
    }

    @Test
    public void defaultBudgetEndsWellBeforeTheServiceTimeLimit() {
        long serviceLimit = 1_800_000L; /* JEDataProcessor: setMaxThreadTime(1800000L) */
        assertTrue(ProcessManager.DEFAULT_FORECAST_TIME_BUDGET <= serviceLimit / 2);
    }
}
