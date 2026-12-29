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
package org.jevis.commons.export;

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.Assert.*;

public class ExportScheduleTest {

    private static final DateTimeZone ZONE = DateTimeZone.forID("Europe/Berlin");

    private static DateTime at(int y, int m, int d, int h, int min) {
        return new DateTime(y, m, d, h, min, ZONE);
    }

    @Test
    public void dailyIsDueOnceAfterItsTime() {
        ExportSchedule s = ExportSchedule.parse("daily", "02:30", null, "Europe/Berlin");
        assertNull(s.due(at(2026, 12, 28, 2, 0), at(2026, 12, 27, 2, 30)));
        DateTime due = s.due(at(2026, 12, 28, 2, 35), at(2026, 12, 27, 2, 30));
        assertEquals(at(2026, 12, 28, 2, 30), due);
        /* already run */
        assertNull(s.due(at(2026, 12, 28, 3, 0), at(2026, 12, 28, 2, 30)));
        /* never run */
        assertEquals(at(2026, 12, 28, 2, 30), s.due(at(2026, 12, 28, 9, 0), null));
        assertEquals(at(2026, 12, 29, 2, 30), s.nextPlanned(at(2026, 12, 28, 9, 0)));
    }

    @Test
    public void weeklyAndMonthlyRunOnTheirDay() {
        ExportSchedule weekly = ExportSchedule.parse("WEEKLY", "06:00", "1", "Europe/Berlin");
        /* 2026-12-28 is a Monday */
        assertEquals(at(2026, 12, 28, 6, 0), weekly.lastPlanned(at(2026, 12, 31, 12, 0)));
        assertEquals(at(2027, 1, 4, 6, 0), weekly.nextPlanned(at(2026, 12, 31, 12, 0)));
        ExportSchedule monthly = ExportSchedule.parse("MONTHLY", "01:00", "3", "Europe/Berlin");
        assertEquals(at(2026, 12, 3, 1, 0), monthly.lastPlanned(at(2026, 12, 28, 12, 0)));
        /* a missed run older than two days is not caught up */
        assertNull(monthly.due(at(2026, 12, 28, 12, 0), null));
        assertEquals(at(2026, 12, 3, 1, 0), monthly.due(at(2026, 12, 4, 12, 0), at(2026, 11, 3, 1, 0)));
    }

    @Test
    public void periodsBeforeThePlannedRun() {
        DateTime planned = at(2026, 12, 3, 1, 0);
        DateTime[] day = ExportSchedule.period(ExportSchedule.Period.LAST_DAY, planned, ZONE);
        assertEquals(at(2026, 12, 2, 0, 0), day[0]);
        assertEquals(at(2026, 12, 3, 0, 0).minusMillis(1), day[1]);
        DateTime[] week = ExportSchedule.period(ExportSchedule.Period.LAST_WEEK, planned, ZONE);
        assertEquals(at(2026, 11, 23, 0, 0), week[0]);
        assertEquals(at(2026, 11, 30, 0, 0).minusMillis(1), week[1]);
        DateTime[] month = ExportSchedule.period(ExportSchedule.Period.LAST_MONTH, planned, ZONE);
        assertEquals(at(2026, 11, 1, 0, 0), month[0]);
        assertEquals(at(2026, 12, 1, 0, 0).minusMillis(1), month[1]);
        DateTime[] year = ExportSchedule.period(ExportSchedule.Period.LAST_YEAR, planned, ZONE);
        assertEquals(at(2025, 1, 1, 0, 0), year[0]);
    }

    @Test
    public void invalidSchedulesAreRefused() {
        for (String[] bad : new String[][]{{"HOURLY", "01:00", "1"}, {"WEEKLY", "01:00", "8"}, {"MONTHLY", "01:00", "31"},
                {"DAILY", "25:00", null}}) {
            try {
                ExportSchedule.parse(bad[0], bad[1], bad[2], "Europe/Berlin");
                fail(Arrays.toString(bad));
            } catch (ExportRequest.Invalid e) {
                assertEquals("SCHEDULE", e.code);
            }
        }
    }

    @Test
    public void csvQuotingAndXlsxLimit() throws Exception {
        Path file = Files.createTempFile("table", ".csv");
        try (ExportTable table = new ExportTable(file, Arrays.asList("a", "b", "c"), Collections.singletonList("b"))) {
            table.row("x;y", 1.5, "zeile\nzwei \"q\"");
            table.row(null, Double.NaN, 1.0E-5);
            assertEquals(2, table.rows());
        }
        byte[] bytes = Files.readAllBytes(file);
        assertEquals((byte) 0xEF, bytes[0]);
        String text = new String(bytes, 3, bytes.length - 3, java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(text.startsWith("a;b;c\r\n\"x;y\";1.5;\"zeile\nzwei \"\"q\"\"\"\r\n;;0.00001\r\n"));
        List<List<String>> rows = new ArrayList<>();
        ExportTable.read(file, rows::add);
        assertEquals(Arrays.asList("x;y", "1.5", "zeile\nzwei \"q\""), rows.get(1));
        Path xlsx = Files.createTempFile("table", ".xlsx");
        assertTrue(ExportTable.toXlsx(file, 2, Collections.singleton(1), xlsx, "Werte"));
        assertTrue(Files.size(xlsx) > 0);
        assertFalse(ExportTable.toXlsx(file, ExportTable.XLSX_MAX_ROWS + 1, Collections.singleton(1), xlsx, "Werte"));
        Files.delete(file);
        Files.delete(xlsx);
    }
}
