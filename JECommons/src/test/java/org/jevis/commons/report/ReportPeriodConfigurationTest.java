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

import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.FixedPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** Item 04 B: the "Aggregation" attribute of a report link holds a step name or a free interval. */
public class ReportPeriodConfigurationTest {

    private static ReportPeriodConfiguration config() {
        return new ReportPeriodConfiguration(AggregationPeriod.DAILY, ManipulationMode.NONE, PeriodMode.CURRENT, FixedPeriod.NONE);
    }

    @Test
    public void freeIntervalIsWrittenAsIsoText() {
        ReportPeriodConfiguration c = config();
        c.setAggregationInterval(AggregationInterval.parse("PT17M"));
        assertEquals(AggregationPeriod.CUSTOM, c.getReportAggregation());
        assertEquals("PT17M", c.getAggregationText());
    }

    @Test
    public void fixedStepReplacesTheFreeInterval() {
        ReportPeriodConfiguration c = config();
        c.setAggregationInterval(AggregationInterval.parse("P2M"));
        c.setReportAggregation(AggregationPeriod.HOURLY);
        assertNull(c.getFreeInterval());
        assertEquals("HOURLY", c.getAggregationText());
        c.setAggregationInterval(AggregationInterval.parseOrNone("MONTHLY"));
        assertEquals("MONTHLY", c.getAggregationText());
    }
}
