/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.charts;

import org.joda.time.Period;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class RegressionModelDialogsTest {

    @Test
    public void defaultAggregationFollowsTheRowPeriod() {
        assertEquals("DAILY", RegressionModelDialogs.aggregationOfPeriod(Period.days(1)));
        assertEquals("WEEKLY", RegressionModelDialogs.aggregationOfPeriod(Period.weeks(1)));
        assertEquals("MONTHLY", RegressionModelDialogs.aggregationOfPeriod(Period.months(1)));
        assertEquals("", RegressionModelDialogs.aggregationOfPeriod(Period.minutes(15)));
        assertEquals("", RegressionModelDialogs.aggregationOfPeriod(Period.ZERO));
        assertEquals("", RegressionModelDialogs.aggregationOfPeriod(null));
    }
}
