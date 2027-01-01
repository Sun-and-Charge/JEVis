/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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
package org.jevis.commons.dataprocessing.merge;

import org.jevis.commons.dataprocessing.merge.SeriesMergeRun.Computation;
import org.jevis.commons.dataprocessing.merge.SeriesMergeRun.Invoice;
import org.jevis.commons.dataprocessing.merge.SeriesMergeRun.RowData;
import org.jevis.commons.dataprocessing.merge.SeriesMergeRun.Sample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.joda.time.Period;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class SeriesMergeRunTest {

    private static final DateTimeZone BERLIN = DateTimeZone.forID("Europe/Berlin");

    /** in-memory sources */
    private static final class FakeEnv implements SeriesMergeRun.Env {
        final Map<Long, RowData> rows = new HashMap<>();
        final List<Invoice> invoices = new ArrayList<>();

        @Override
        public RowData row(long id, DateTime from, DateTime to) {
            RowData r = rows.get(id);
            if (r == null) return null;
            List<Sample> in = new ArrayList<>();
            for (Sample s : r.samples) if (!s.ts.isBefore(from) && !s.ts.isAfter(to)) in.add(s);
            return new RowData(r.period, r.unit, in);
        }

        @Override
        public List<Invoice> invoices(long directory, String meterPoint) {
            return invoices;
        }
    }

    /** end-stamped quarter hours of [from, to) with a constant value, leaving out [gapFrom, gapTo) */
    private static List<Sample> quarterHours(DateTime from, DateTime to, double value, DateTime gapFrom, DateTime gapTo) {
        List<Sample> list = new ArrayList<>();
        for (DateTime t = from.plusMinutes(15); !t.isAfter(to); t = t.plusMinutes(15)) {
            if (gapFrom != null && t.isAfter(gapFrom) && !t.isAfter(gapTo)) continue;
            list.add(new Sample(t, value));
        }
        return list;
    }

    private static SeriesMergeDefinition def(String json) throws Exception {
        return SeriesMergeDefinition.parse(json);
    }

    @Test
    public void quarterHoursFromTwoRowsWithAGap() throws Exception {
        DateTime day = new DateTime(2026, 12, 13, 0, 0, BERLIN);
        FakeEnv env = new FakeEnv();
        env.rows.put(1L, new RowData(Period.minutes(15), "kWh", quarterHours(day, day.plusDays(1), 1, day.plusHours(10), day.plusHours(12))));
        env.rows.put(2L, new RowData(Period.minutes(15), "kWh", quarterHours(day, day.plusDays(1), 2, null, null)));
        SeriesMergeDefinition d = def("{\"period\":\"PT15M\",\"unit\":\"kWh\",\"sources\":[{\"key\":\"GLT\",\"row\":1},{\"key\":\"MSCONS\",\"row\":2}]}");
        Computation c = SeriesMergeRun.compute(d, env, BERLIN, day, day.plusDays(1), day.plusDays(5).getMillis(), 0);
        assertEquals(96, c.values.size());
        double sum = 0;
        int fromMscons = 0;
        for (SeriesMergeRun.Out o : c.values) {
            sum += o.value;
            if (o.note.equals("src(MSCONS)")) fromMscons++;
        }
        assertEquals(8, fromMscons);
        assertEquals(88 + 16, sum, 1e-9);
        /* end-stamped like the sources */
        assertEquals(day.plusMinutes(15), c.values.get(0).ts);
    }

    @Test
    public void monthsFromDaysWithUnitConversion() throws Exception {
        DateTime nov = new DateTime(2026, 11, 1, 0, 0, BERLIN);
        FakeEnv env = new FakeEnv();
        List<Sample> days = new ArrayList<>();
        for (DateTime t = nov; t.isBefore(nov.plusMonths(1)); t = t.plusDays(1)) days.add(new Sample(t, 0.5));
        env.rows.put(1L, new RowData(Period.days(1), "MWh", days));
        SeriesMergeDefinition d = def("{\"period\":\"P1M\",\"unit\":\"kWh\",\"sources\":[{\"key\":\"GLT\",\"row\":1}]}");
        Computation c = SeriesMergeRun.compute(d, env, BERLIN, nov, nov.plusMonths(1), nov.plusMonths(2).getMillis(), 0);
        assertEquals(1, c.values.size());
        assertEquals(15000, c.values.get(0).value, 1e-6);
        assertEquals(nov, c.values.get(0).ts);
    }

    @Test
    public void invoiceDatesAreInclusiveAndFillTheMissingDays() throws Exception {
        DateTime nov = new DateTime(2026, 11, 1, 0, 0, BERLIN);
        FakeEnv env = new FakeEnv();
        List<Sample> days = new ArrayList<>();
        for (int i = 0; i < 20; i++) days.add(new Sample(nov.plusDays(i), 10));
        env.rows.put(1L, new RowData(Period.days(1), "kWh", days));
        env.invoices.add(new Invoice(new LocalDate(2026, 11, 1), new LocalDate(2026, 11, 30), 300, "kWh"));
        SeriesMergeDefinition d = def("{\"period\":\"P1D\",\"unit\":\"kWh\",\"sources\":[{\"key\":\"GLT\",\"row\":1},"
                + "{\"key\":\"RECHNUNG\",\"type\":\"INVOICE\",\"directory\":9,\"meterPoint\":\"DE01\"}]}");
        Computation c = SeriesMergeRun.compute(d, env, BERLIN, nov, nov.plusMonths(1), nov.plusMonths(2).getMillis(), 0);
        assertEquals(30, c.values.size());
        double sum = 0;
        for (SeriesMergeRun.Out o : c.values) sum += o.value;
        assertEquals(300, sum, 1e-9);
        assertEquals(10, c.values.get(25).value, 1e-9);
        assertTrue(c.values.get(25).note.startsWith("src(RECHNUNG)"));
    }

    @Test
    public void autumnDstDayHasOneHundredQuarterHours() throws Exception {
        DateTime day = new DateTime(2026, 10, 25, 0, 0, BERLIN);
        FakeEnv env = new FakeEnv();
        env.rows.put(1L, new RowData(Period.minutes(15), "kWh", quarterHours(day, day.plusDays(1), 1, null, null)));
        SeriesMergeDefinition d = def("{\"period\":\"PT15M\",\"unit\":\"kWh\",\"sources\":[{\"key\":\"GLT\",\"row\":1}]}");
        Computation c = SeriesMergeRun.compute(d, env, BERLIN, day, day.plusDays(1), day.plusDays(3).getMillis(), 0);
        assertEquals(100, c.values.size());
    }

    @Test
    public void incompatibleUnitWarnsAndSkipsTheSource() throws Exception {
        DateTime day = new DateTime(2026, 12, 1, 0, 0, BERLIN);
        FakeEnv env = new FakeEnv();
        env.rows.put(1L, new RowData(Period.days(1), "m³", Collections.singletonList(new Sample(day, 5))));
        SeriesMergeDefinition d = def("{\"period\":\"P1D\",\"unit\":\"kWh\",\"sources\":[{\"key\":\"GAS\",\"row\":1}]}");
        Computation c = SeriesMergeRun.compute(d, env, BERLIN, day, day.plusDays(1), day.plusDays(3).getMillis(), 0);
        assertTrue(c.values.isEmpty());
        assertTrue(c.warnings.get(0).startsWith("unit:GAS"));
        SeriesMergeDefinition withFactor = def("{\"period\":\"P1D\",\"unit\":\"kWh\",\"sources\":[{\"key\":\"GAS\",\"row\":1,\"factor\":10.5}]}");
        assertEquals(52.5, SeriesMergeRun.compute(withFactor, env, BERLIN, day, day.plusDays(1), day.plusDays(3).getMillis(), 0).values.get(0).value, 1e-9);
    }

    @Test
    public void definitionValidation() {
        String[] bad = {
                "{\"period\":\"PT5M\",\"sources\":[{\"key\":\"A\",\"row\":1}]}",
                "{\"sources\":[]}",
                "{\"sources\":[{\"key\":\"with space\",\"row\":1}]}",
                "{\"sources\":[{\"key\":\"A\",\"row\":1},{\"key\":\"a\",\"row\":2}]}",
                "{\"sources\":[{\"key\":\"A\"}]}",
                "{\"sources\":[{\"key\":\"A\",\"type\":\"INVOICE\",\"directory\":1}]}",
                "{\"sources\":[{\"key\":\"A\",\"row\":1,\"from\":\"2026-02-01\",\"until\":\"2026-01-01\"}]}",
                "not json"
        };
        for (String json : bad) {
            try {
                SeriesMergeDefinition.parse(json);
                fail("accepted " + json);
            } catch (SeriesMergeDefinition.Invalid expected) {
                assertNotNull(expected.code);
            }
        }
    }

    @Test
    public void definitionRoundTrip() throws Exception {
        String json = "{\"period\":\"P1D\",\"unit\":\"kWh\",\"start\":\"2025-01-01\",\"sources\":[{\"key\":\"GLT\",\"label\":\"Leittechnik\",\"row\":1,\"from\":\"2026-06-01\"},"
                + "{\"key\":\"RE\",\"type\":\"invoice\",\"directory\":9,\"meterPoint\":\"DE01\"}]}";
        SeriesMergeDefinition d = SeriesMergeDefinition.parse(json);
        SeriesMergeDefinition again = SeriesMergeDefinition.parse(d.toJson());
        assertEquals("P1D", again.period);
        assertEquals(new LocalDate(2025, 1, 1), again.start);
        assertEquals("Leittechnik", again.labels().get("GLT"));
        assertEquals("RE", again.labels().get("RE"));
        assertTrue(again.sources.get(1).isInvoice());
        assertEquals(new LocalDate(2026, 6, 1), again.sources.get(0).from);
        assertEquals(1000d, UnitScale.factor("MWh", "kWh"), 1e-9);
        assertEquals(1000d, UnitScale.factor("m³", "l"), 1e-9);
        assertNull(UnitScale.factor("kWh", "m³"));
    }
}
