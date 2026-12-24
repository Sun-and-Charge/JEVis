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

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class LoadProfileFiguresTest {
    private static final DateTimeZone ZONE = DateTimeZone.forID("Europe/Berlin");

    private static List<LoadProfileFigures.Point> quarterHours(DateTime from, DateTime to, double value) {
        List<LoadProfileFigures.Point> list = new ArrayList<>();
        for (DateTime ts = from.plusMinutes(15); !ts.isAfter(to); ts = ts.plusMinutes(15)) {
            list.add(new LoadProfileFigures.Point(ts, value));
        }
        return list;
    }

    private static void set(List<LoadProfileFigures.Point> points, DateTime ts, double value) {
        for (int i = 0; i < points.size(); i++) {
            if (points.get(i).ts.isEqual(ts)) points.set(i, new LoadProfileFigures.Point(ts, value));
        }
    }

    private static LoadProfileFigures.Settings settings() {
        LoadProfileFigures.Settings s = new LoadProfileFigures.Settings();
        s.zone = ZONE;
        s.hlzf = TariffTimes.parse("Dez-Feb: Mo-Fr 11:00-13:00");
        s.holiday = d -> d.getMonthValue() == 1 && d.getDayOfMonth() == 1;
        s.price = at -> 0.012;
        return s;
    }

    @Test
    public void monthsWithTariffZonesPeaksAndReactiveExcess() {
        DateTime from = new DateTime(2026, 1, 1, 0, 0, ZONE);
        DateTime now = new DateTime(2026, 2, 15, 12, 0, ZONE);
        List<LoadProfileFigures.Point> active = quarterHours(from, now, 1);
        /* Wednesday 14 January 11:00-11:15 (HT, HLZF) and Sunday 4 January 02:45-03:00 (NT) */
        set(active, new DateTime(2026, 1, 14, 11, 15, ZONE), 10);
        set(active, new DateTime(2026, 1, 4, 3, 0, ZONE), 6);
        List<LoadProfileFigures.Point> reactive = quarterHours(from, now, 0.6);

        List<LoadProfileFigures.Figures> figures = LoadProfileFigures.year(active, "kWh", reactive, "kvarh", 2026, settings(), now);
        assertEquals("January, running February, year", 3, figures.size());
        LoadProfileFigures.Figures jan = figures.get(0);
        assertFalse(jan.running);
        assertEquals(2976, jan.intervals);
        assertEquals(2976, jan.expectedIntervals);
        assertEquals(2990d, jan.active, 1e-9);
        /* 21 working days (1 January is a holiday) × 64 quarter hours + the spike */
        assertEquals(21 * 64 + 9, jan.activeHT, 1e-9);
        assertEquals(jan.active - jan.activeHT, jan.activeNT, 1e-9);
        assertEquals(40d, jan.peak.value, 1e-9);
        assertEquals(new DateTime(2026, 1, 14, 11, 0, ZONE), jan.peak.at);
        assertEquals(40d, jan.peakHT.value, 1e-9);
        assertEquals(24d, jan.peakNT.value, 1e-9);
        assertEquals(new DateTime(2026, 1, 4, 2, 45, ZONE), jan.peakNT.at);
        assertEquals(40d, jan.peakHLZF.value, 1e-9);
        assertEquals(1785.6, jan.reactive, 1e-6);
        assertEquals(1785.6, jan.reactiveHT + jan.reactiveNT, 1e-6);
        assertEquals(50d, jan.freeShare, 1e-9);
        assertEquals(1495d, jan.reactiveFree, 1e-9);
        assertEquals(290.6, jan.reactiveExcess, 1e-6);
        assertEquals(290.6 * 0.012, jan.reactiveCost, 1e-6);
        assertEquals(2990 / Math.sqrt(2990d * 2990 + 1785.6 * 1785.6), jan.cosPhi, 1e-9);
        assertEquals(2990 / 40d, jan.fullLoadHours, 1e-9);

        LoadProfileFigures.Figures feb = figures.get(1);
        assertTrue(feb.running);
        assertEquals(1392, feb.expectedIntervals);
        assertEquals(1392, feb.intervals);
        assertEquals(4d, feb.peak.value, 1e-9);

        LoadProfileFigures.Figures year = figures.get(2);
        assertEquals(0, year.month);
        assertEquals(2990d + 1392, year.active, 1e-9);
        assertEquals(40d, year.peak.value, 1e-9);
        assertEquals(jan.reactiveExcess + feb.reactiveExcess, year.reactiveExcess, 1e-9);
    }

    @Test
    public void powerRowWithoutReactiveAndDaylightSaving() {
        DateTime from = new DateTime(2026, 3, 1, 0, 0, ZONE);
        DateTime to = new DateTime(2026, 4, 1, 0, 0, ZONE);
        List<LoadProfileFigures.Point> active = quarterHours(from, to, 8);
        LoadProfileFigures.Settings s = settings();
        s.hlzf = null;
        List<LoadProfileFigures.Figures> figures = LoadProfileFigures.year(active, "kW", null, null, 2026, s,
                new DateTime(2026, 4, 1, 0, 0, ZONE));
        LoadProfileFigures.Figures march = figures.get(2);
        assertEquals("one hour less", 31 * 96 - 4, march.expectedIntervals);
        assertEquals(march.expectedIntervals, march.intervals);
        assertEquals((31 * 96 - 4) * 2d, march.active, 1e-9);
        assertEquals(8d, march.peak.value, 1e-9);
        assertNull(march.peakHLZF);
        assertNull(march.reactive);
        assertNull(march.cosPhi);
        assertNull(march.reactiveExcess);
        assertEquals(0, figures.get(0).intervals);
        assertNull(figures.get(0).fullLoadHours);
    }

    @Test
    public void reactiveOnlyWhereActiveHasValues() {
        DateTime from = new DateTime(2026, 1, 1, 0, 0, ZONE);
        DateTime now = new DateTime(2026, 1, 3, 0, 0, ZONE);
        /* active processed up to 2 January, reactive up to 3 January */
        List<LoadProfileFigures.Point> active = quarterHours(from, new DateTime(2026, 1, 2, 0, 0, ZONE), 1);
        List<LoadProfileFigures.Point> reactive = quarterHours(from, now, 0.6);
        LoadProfileFigures.Figures jan = LoadProfileFigures.year(active, "kWh", reactive, "kvarh", 2026, settings(), now).get(0);
        assertEquals(96d, jan.active, 1e-9);
        assertEquals(96 * 0.6, jan.reactive, 1e-9);
        assertEquals(96 * 0.1, jan.reactiveExcess, 1e-9);
    }

    @Test
    public void unitKinds() {
        assertEquals(LoadProfileFigures.Kind.ENERGY, LoadProfileFigures.kind("kWh"));
        assertEquals(LoadProfileFigures.Kind.ENERGY, LoadProfileFigures.kind("kvarh"));
        assertEquals(LoadProfileFigures.Kind.ENERGY, LoadProfileFigures.kind("MWh"));
        assertEquals(LoadProfileFigures.Kind.POWER, LoadProfileFigures.kind("kW"));
        assertEquals(LoadProfileFigures.Kind.POWER, LoadProfileFigures.kind("kvar"));
        assertEquals(LoadProfileFigures.Kind.UNKNOWN, LoadProfileFigures.kind("m³"));
        assertEquals("kW", LoadProfileFigures.powerUnit("kWh"));
        assertEquals("kvar", LoadProfileFigures.powerUnit("kvarh"));
        assertEquals("kWh", LoadProfileFigures.energyUnit("kW"));
    }
}
