/**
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
package org.jevis.commons.dataprocessing.function;

import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Characterisation of the month assignment of {@link AggregationProcessor} (R12 survey, suspected bug b): a value is
 * counted in the month [start, end) of its time stamp. A 15-minute value stamped at its end (01.02. 00:00 for the
 * last quarter hour of January) therefore counts in February. JEDataProcessor sums consumption into days and months
 * the same way ([start, end), {@code DifferentialStep}), so analyses and monthly clean data agree; changing one of
 * them alone would make them differ. This test pins the convention so that a change is deliberate.
 */
public class AggregationMonthBoundaryTest {

    private static final DateTimeZone Z = DateTimeZone.forID("Europe/Berlin");

    private static JsonSample sample(DateTime t, double v) {
        JsonSample s = new JsonSample();
        s.setTs(t.withZone(DateTimeZone.UTC).toString());
        s.setValue(Double.toString(v));
        return s;
    }

    @Test
    public void endStampedQuarterHourAtMonthEndCountsInTheNextMonth() {
        WorkDays workDays = mock(WorkDays.class);
        when(workDays.getDateTimeZone()).thenReturn(Z);
        AggregationProcessor processor = new AggregationProcessor(null, null, workDays, AggregationPeriod.MONTHLY);

        List<JsonSample> samples = new ArrayList<>();
        samples.add(sample(new DateTime(2025, 1, 1, 0, 0, Z), 1));      // last quarter hour of December
        samples.add(sample(new DateTime(2025, 1, 1, 0, 15, Z), 2));     // first quarter hour of January
        samples.add(sample(new DateTime(2025, 1, 31, 23, 45, Z), 4));   // 23:30 – 23:45
        samples.add(sample(new DateTime(2025, 2, 1, 0, 0, Z), 8));      // last quarter hour of January
        samples.add(sample(new DateTime(2025, 2, 1, 0, 15, Z), 16));

        List<JsonSample> january = new ArrayList<>();
        processor.aggregateSamplesToPeriod(0, january, new DateTime(2025, 1, 1, 0, 0, Z), new DateTime(2025, 2, 1, 0, 0, Z), samples);
        double sum = 0;
        for (JsonSample s : january) sum += Double.parseDouble(s.getValue());
        /* [01.01. 00:00, 01.02. 00:00): includes December's last quarter hour, excludes January's last one */
        assertEquals(1 + 2 + 4, sum, 1e-9);
    }
}
