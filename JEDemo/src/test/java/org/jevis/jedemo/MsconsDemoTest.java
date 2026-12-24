/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import org.jevis.mscons.Messlokation;
import org.jevis.mscons.MsconsParser;
import org.jevis.mscons.MsconsPojo;
import org.jevis.mscons.MsconsSample;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

import static org.junit.Assert.*;

/** R08 demo MSCONS files, read back with the real parser (neutral ids). */
public class MsconsDemoTest {

    static final String MELO = "DE0009999999999000000000000000042";

    static MsconsDemo.Export export() {
        List<String> problems = new ArrayList<>();
        List<MsconsDemo.Export> list = MsconsDemo.parse("[{\"row\":42,\"folder\":\"/tmp/x\",\"meteringLocation\":\"" + MELO + "\"}]", problems);
        assertTrue(problems.toString(), problems.isEmpty());
        return list.get(0);
    }

    /** consumption values every 15 min of the day (value = index) */
    static List<MsconsDemo.Value> day(LocalDate day) {
        List<MsconsDemo.Value> list = new ArrayList<>();
        Instant t = day.atStartOfDay(MsconsDemo.ZONE).toInstant();
        Instant end = day.plusDays(1).atStartOfDay(MsconsDemo.ZONE).toInstant();
        for (int i = 0; t.isBefore(end); i++, t = t.plusSeconds(900)) list.add(new MsconsDemo.Value(t, 10 + i / 100.0));
        return list;
    }

    static List<MsconsSample> parse(String text, MsconsPojo[] pojo) {
        MsconsParser parser = new MsconsParser(new ByteArrayInputStream(text.getBytes(StandardCharsets.ISO_8859_1)));
        assertTrue(parser.parse());
        pojo[0] = parser.getMsconsPojo();
        assertEquals(1, pojo[0].getMesslokation().size());
        Messlokation l = pojo[0].getMesslokation().get(0);
        assertEquals(MELO, l.getMesslokationNumber());
        return l.getSampleList();
    }

    @Test
    public void deliveriesFollowTheCalendarDay() {
        assertEquals("[ORIGINAL 2026-12-12 created 2026-12-13T06:00+01:00[Europe/Berlin]]", MsconsDemo.deliveries(LocalDate.of(2026, 12, 12)).toString());
        assertTrue("13th not delivered", MsconsDemo.deliveries(LocalDate.of(2026, 12, 13)).isEmpty());
        assertEquals(MsconsDemo.Kind.SUBSTITUTE, MsconsDemo.deliveries(LocalDate.of(2026, 12, 20)).get(0).kind);
        List<MsconsDemo.Delivery> d21 = MsconsDemo.deliveries(LocalDate.of(2026, 12, 21));
        assertEquals(2, d21.size());
        assertEquals(MsconsDemo.Kind.CORRECTION, d21.get(1).kind);
        assertEquals(LocalDate.of(2026, 12, 20), d21.get(1).day);
        assertTrue("correction is newer than the substitute file",
                d21.get(1).created.isAfter(MsconsDemo.deliveries(LocalDate.of(2026, 12, 20)).get(0).created));
        List<MsconsDemo.Delivery> d27 = MsconsDemo.deliveries(LocalDate.of(2026, 12, 27));
        assertEquals(Arrays.asList(MsconsDemo.Kind.ORIGINAL, MsconsDemo.Kind.REPEAT), Arrays.asList(d27.get(0).kind, d27.get(1).kind));
        assertNotEquals(MsconsDemo.fileName(export(), d27.get(0)), MsconsDemo.fileName(export(), d27.get(1)));
    }

    @Test
    public void normalDayRoundTrip() {
        LocalDate day = LocalDate.of(2026, 12, 15);
        MsconsDemo.Delivery d = MsconsDemo.deliveries(day).get(0);
        String text = MsconsDemo.message(export(), d, MsconsDemo.intervals(day(day), day, 15, false));
        MsconsPojo[] pojo = new MsconsPojo[1];
        List<MsconsSample> samples = parse(text, pojo);
        assertEquals(96, samples.size());
        assertEquals(day.atStartOfDay(MsconsDemo.ZONE).toInstant().toEpochMilli(), samples.get(0).getStart().getMillis());
        assertEquals(10.0, samples.get(0).getQuantity(), 1e-9);
        assertEquals(10.95, samples.get(95).getQuantity(), 1e-9);
        assertEquals("1-1:1.29.0", samples.get(0).getObis());
        assertEquals(d.created.toInstant().toEpochMilli(), pojo[0].createdAt().getMillis());
        assertTrue(text, text.contains("UNT+" + (10 + 96 * 3 + 1) + "+1"));
    }

    @Test
    public void daylightSavingDaysKeepTheirLength() {
        MsconsPojo[] pojo = new MsconsPojo[1];
        LocalDate autumn = LocalDate.of(2026, 10, 25), spring = LocalDate.of(2027, 3, 28);
        assertEquals(100, parse(MsconsDemo.message(export(), MsconsDemo.deliveries(autumn).get(0),
                MsconsDemo.intervals(day(autumn), autumn, 15, false)), pojo).size());
        List<MsconsSample> s = parse(MsconsDemo.message(export(), MsconsDemo.deliveries(spring).get(0),
                MsconsDemo.intervals(day(spring), spring, 15, false)), pojo);
        assertEquals(92, s.size());
        for (int i = 1; i < s.size(); i++) assertEquals(s.get(i - 1).getEnd().getMillis(), s.get(i).getStart().getMillis());
    }

    @Test
    public void substituteValuesAreMarkedAndLower() {
        LocalDate day = LocalDate.of(2026, 12, 20);
        MsconsDemo.Delivery d = MsconsDemo.deliveries(day).get(0);
        List<MsconsSample> s = parse(MsconsDemo.message(export(), d, MsconsDemo.intervals(day(day), day, 15, false)), new MsconsPojo[1]);
        long marked = s.stream().filter(x -> "67".equals(x.getQualifier())).count();
        assertEquals("08:00-10:00", 8, marked);
        MsconsSample eight = s.get(32);
        assertEquals("67", eight.getQualifier());
        assertEquals(Math.round((10 + 32 / 100.0) * 0.8 * 1000) / 1000.0, eight.getQuantity(), 1e-9);
        assertNotNull(eight.getStatus());
        assertEquals("220", s.get(31).getQualifier());
    }

    @Test
    public void countersGiveTheDifferenceToTheNextReading() {
        LocalDate day = LocalDate.of(2026, 12, 15);
        List<MsconsDemo.Value> readings = new ArrayList<>();
        Instant t = day.atStartOfDay(MsconsDemo.ZONE).toInstant();
        for (int i = 0; i <= 96; i++) readings.add(new MsconsDemo.Value(t.plusSeconds(900L * i), 1000 + 2.5 * i));
        readings.set(50, new MsconsDemo.Value(readings.get(50).ts, 0)); /* falling counter */
        readings.add(new MsconsDemo.Value(t.plusSeconds(60), 5)); /* off the grid */
        readings.sort(Comparator.comparing(v -> v.ts));
        List<MsconsDemo.Interval> list = MsconsDemo.intervals(readings, day, 15, true);
        assertEquals(96, list.size());
        assertEquals(2.5, list.get(0).quantity, 1e-9);
        assertEquals(0, list.get(49).quantity, 1e-9);
        assertEquals(2.5, list.get(95).quantity, 1e-9);
    }

    @Test
    public void daysCatchUpFromTheStateAndStopYesterday() {
        LocalDate today = LocalDate.of(2026, 12, 24);
        assertEquals(Collections.singletonList(LocalDate.of(2026, 12, 23)), MsconsDemo.days(null, null, today));
        assertEquals(3, MsconsDemo.days(LocalDate.of(2026, 12, 20), null, today).size());
        assertTrue(MsconsDemo.days(LocalDate.of(2026, 12, 23), null, today).isEmpty());
        assertEquals(MsconsDemo.MAX_DAYS_PER_RUN, MsconsDemo.days(null, LocalDate.of(2026, 1, 1), today).size());
        Map<Long, LocalDate> state = MsconsDemo.parseState(MsconsDemo.formatState(Collections.singletonMap(42L, LocalDate.of(2026, 12, 23))));
        assertEquals(LocalDate.of(2026, 12, 23), state.get(42L));
        List<String> problems = new ArrayList<>();
        assertTrue(MsconsDemo.parse("[{\"row\":42}]", problems).isEmpty());
        assertEquals(1, problems.size());
    }
}
