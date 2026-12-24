/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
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
package org.jevis.commons.trc;

import org.joda.time.LocalDateTime;
import org.junit.Test;

import static org.junit.Assert.*;

public class TariffTimesTest {

    @Test
    public void defaultAndRanges() {
        TariffTimes times = TariffTimes.parse(null);
        /* 2026-11-02 is a Monday */
        assertFalse(times.isHighTariff(new LocalDateTime(2026, 11, 2, 5, 59), null));
        assertTrue(times.isHighTariff(new LocalDateTime(2026, 11, 2, 6, 0), null));
        assertTrue(times.isHighTariff(new LocalDateTime(2026, 11, 6, 21, 59), null));
        assertFalse(times.isHighTariff(new LocalDateTime(2026, 11, 6, 22, 0), null));
        assertFalse(times.isHighTariff(new LocalDateTime(2026, 11, 7, 12, 0), null));
    }

    @Test
    public void listsNamesAndHolidays() {
        TariffTimes times = TariffTimes.parse("Mo,Mi 07:00-20:00\nSaturday 08:00-24:00; Tu-Tu 10:00-11:00");
        assertTrue(times.isHighTariff(new LocalDateTime(2026, 11, 4, 7, 0), null));
        assertFalse(times.isHighTariff(new LocalDateTime(2026, 11, 5, 7, 0), null));
        assertTrue(times.isHighTariff(new LocalDateTime(2026, 11, 7, 23, 59), null));
        assertTrue(times.isHighTariff(new LocalDateTime(2026, 11, 3, 10, 30), null));
        assertFalse("holiday is low tariff",
                times.isHighTariff(new LocalDateTime(2026, 11, 2, 12, 0), d -> d.getDayOfMonth() == 2));
    }

    @Test
    public void invalidTexts() {
        assertNull(TariffTimes.tryParse("Mo-Fr"));
        assertNull(TariffTimes.tryParse("Xy 06:00-22:00"));
        assertNull(TariffTimes.tryParse("Mo 22:00-06:00"));
        assertNull(TariffTimes.tryParse("Fr-Mo 06:00-22:00"));
        assertNull(TariffTimes.tryParse("Mo 06:00-25:00"));
        assertNotNull(TariffTimes.tryParse(" "));
    }

    @Test
    public void monthsAndSeveralRanges() {
        TariffTimes hlzf = TariffTimes.parse("Dez-Feb: Mo-Fr 11:00-13:00, 17:00-19:00; Mär-Mai, Sep-Nov: Mo-Fr 11:00-12:30");
        /* 2026-12-07 Monday, 2027-01-04 Monday, 2026-07-06 Monday, 2026-10-05 Monday */
        assertTrue(hlzf.isHighTariff(new LocalDateTime(2026, 12, 7, 11, 0), null));
        assertTrue(hlzf.isHighTariff(new LocalDateTime(2026, 12, 7, 18, 45), null));
        assertFalse(hlzf.isHighTariff(new LocalDateTime(2026, 12, 7, 13, 0), null));
        assertTrue("wraps over the year end", hlzf.isHighTariff(new LocalDateTime(2027, 1, 4, 17, 0), null));
        assertFalse("not in summer", hlzf.isHighTariff(new LocalDateTime(2026, 7, 6, 11, 0), null));
        assertTrue(hlzf.isHighTariff(new LocalDateTime(2026, 10, 5, 12, 15), null));
        assertFalse(hlzf.isHighTariff(new LocalDateTime(2026, 10, 5, 12, 30), null));
        assertFalse("weekend", hlzf.isHighTariff(new LocalDateTime(2026, 12, 5, 11, 0), null));
        TariffTimes english = TariffTimes.parse("Dec-Feb: Mo-Fr 11:00-13:00");
        assertTrue(english.isHighTariff(new LocalDateTime(2026, 2, 2, 12, 0), null));
        assertNull(TariffTimes.tryParse("Xyz: Mo 06:00-08:00"));
        assertNull(TariffTimes.tryParse("Jan: Mo 06:00-08:00, 09:00-08:00"));
    }
}
