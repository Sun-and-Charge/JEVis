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
import org.joda.time.LocalDateTime;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Monthly figures of an electricity load profile (R15): active and reactive energy in the high (HT) and low (NT) tariff,
 * peak power in total, HT, NT and in the high-load time windows (HLZF) with the start of its interval, cos φ, full-load
 * hours and the reactive energy above the free share.
 * <p>
 * Values are stamped at the end of their interval; the interval is the median distance of the active values. A row
 * in an energy unit (Wh, kWh, MWh, varh, kvarh, Mvarh) holds the energy per interval (power = energy / interval
 * hours); a row in a power unit (W, kW, MW, var, kvar, Mvar) holds the mean power (energy = power × interval hours).
 * Months are calendar months in the zone of the settings, by the start of the interval. Reactive values count only at
 * time stamps that also have an active value. The price of the reactive excess is per reactive energy unit in the
 * currency of the cost (e.g. €/kvarh).
 */
public final class LoadProfileFigures {

    private LoadProfileFigures() {
    }

    public enum Kind {ENERGY, POWER, UNKNOWN}

    /**
     * A value of the row: time stamp (end of the interval) and value.
     */
    public static final class Point {
        public final DateTime ts;
        public final double value;

        public Point(DateTime ts, double value) {
            this.ts = ts;
            this.value = value;
        }
    }

    /**
     * Peak power and the start of its interval.
     */
    public static final class Peak {
        public final double value;
        public final DateTime at;

        public Peak(double value, DateTime at) {
            this.value = value;
            this.at = at;
        }
    }

    public static final class Settings {
        /**
         * zone of the months and the schedules
         */
        public DateTimeZone zone = DateTimeZone.UTC;
        /**
         * high tariff times, {@code null} = {@link TariffTimes#DEFAULT}
         */
        public TariffTimes ht;
        /**
         * high-load time windows, {@code null} = none
         */
        public TariffTimes hlzf;
        /**
         * holidays of the site (NT, outside HLZF), may be {@code null}
         */
        public Predicate<java.time.LocalDate> holiday;
        /**
         * free share of the reactive energy in % of the active energy valid at a time, {@code null} result = 50
         */
        public Function<DateTime, Double> freeShare;
        /**
         * price of the reactive excess in the currency of the cost per reactive energy unit (e.g. €/kvarh) valid at a
         * time, {@code null} result = no cost
         */
        public Function<DateTime, Double> price;
    }

    /**
     * Figures of one month ({@code month} 1–12) or of the year ({@code month} 0).
     */
    public static final class Figures {
        public int month;
        public DateTime from;
        public DateTime to;
        public boolean running;
        public double active;
        public double activeHT;
        public double activeNT;
        public Double reactive;
        public Double reactiveHT;
        public Double reactiveNT;
        public Peak peak;
        public Peak peakHT;
        public Peak peakNT;
        public Peak peakHLZF;
        public Double cosPhi;
        public Double fullLoadHours;
        public Double freeShare;
        public Double reactiveFree;
        public Double reactiveExcess;
        public Double price;
        public Double reactiveCost;
        public int intervals;
        public long expectedIntervals;
    }

    /**
     * @return {@link Kind#ENERGY} for Wh/varh units with a prefix, {@link Kind#POWER} for W/var units, else
     * {@link Kind#UNKNOWN}
     */
    public static Kind kind(String unit) {
        if (unit == null) return Kind.UNKNOWN;
        String u = unit.trim().replace("·", "").replace(" ", "");
        if (u.matches("[kMG]?(Wh|varh|VArh|VAh)")) return Kind.ENERGY;
        if (u.matches("[kMG]?(W|var|VAr|VA)")) return Kind.POWER;
        return Kind.UNKNOWN;
    }

    /**
     * @return the power unit of an energy unit (kWh → kW) or the unit itself
     */
    public static String powerUnit(String unit) {
        if (kind(unit) == Kind.ENERGY) return unit.trim().substring(0, unit.trim().length() - 1);
        return unit;
    }

    /**
     * @return the energy unit of a power unit (kW → kWh) or the unit itself
     */
    public static String energyUnit(String unit) {
        if (kind(unit) == Kind.POWER) return unit.trim() + "h";
        return unit;
    }

    /**
     * @return median distance of the time stamps in milliseconds, 0 with fewer than two values
     */
    public static long step(List<Point> points) {
        if (points == null || points.size() < 2) return 0L;
        List<Long> gaps = new ArrayList<>();
        for (int i = 1; i < points.size(); i++) {
            long gap = points.get(i).ts.getMillis() - points.get(i - 1).ts.getMillis();
            if (gap > 0) gaps.add(gap);
        }
        if (gaps.isEmpty()) return 0L;
        Collections.sort(gaps);
        return gaps.get(gaps.size() / 2);
    }

    /**
     * @param active       active values in time order
     * @param activeUnit   unit of the active row
     * @param reactive     reactive values in time order, {@code null} if there is no reactive row
     * @param reactiveUnit unit of the reactive row
     * @param year         calendar year in the zone of the settings
     * @param settings     schedules, free share and price
     * @param now          months starting after it are left out; the month containing it is marked running
     * @return the months of the year (up to {@code now}) followed by the year (month 0)
     */
    public static List<Figures> year(List<Point> active, String activeUnit, List<Point> reactive, String reactiveUnit,
                                     int year, Settings settings, DateTime now) {
        DateTimeZone zone = settings.zone != null ? settings.zone : DateTimeZone.UTC;
        TariffTimes ht = settings.ht != null ? settings.ht : TariffTimes.parse(TariffTimes.DEFAULT);
        long step = step(active);
        double hours = step / 3600000d;
        Kind activeKind = kind(activeUnit);
        Kind reactiveKind = kind(reactiveUnit);

        List<Figures> months = new ArrayList<>();
        for (int m = 1; m <= 12; m++) {
            DateTime from = new DateTime(year, m, 1, 0, 0, zone);
            if (now != null && from.isAfter(now)) break;
            Figures f = new Figures();
            f.month = m;
            f.from = from;
            f.to = from.plusMonths(1);
            f.running = now != null && now.isBefore(f.to);
            long until = f.running ? now.getMillis() : f.to.getMillis();
            f.expectedIntervals = step > 0 ? Math.max(0L, (until - from.getMillis()) / step) : 0L;
            if (reactive != null) {
                f.reactive = 0d;
                f.reactiveHT = 0d;
                f.reactiveNT = 0d;
            }
            months.add(f);
        }

        for (Point p : active) {
            DateTime start = step > 0 ? p.ts.minus(step).withZone(zone) : p.ts.withZone(zone);
            Figures f = monthOf(months, start, year);
            if (f == null) continue;
            double energy = activeKind == Kind.POWER ? p.value * hours : p.value;
            double power = activeKind == Kind.ENERGY && hours > 0 ? p.value / hours : p.value;
            LocalDateTime local = start.toLocalDateTime();
            boolean isHT = ht.isHighTariff(local, settings.holiday);
            f.intervals++;
            f.active += energy;
            if (isHT) {
                f.activeHT += energy;
                f.peakHT = max(f.peakHT, power, start);
            } else {
                f.activeNT += energy;
                f.peakNT = max(f.peakNT, power, start);
            }
            f.peak = max(f.peak, power, start);
            if (settings.hlzf != null && settings.hlzf.isHighTariff(local, settings.holiday)) {
                f.peakHLZF = max(f.peakHLZF, power, start);
            }
        }

        if (reactive != null) {
            /* only intervals that also have an active value (a row processed later, a gap in one of the rows) */
            Set<Long> activeTimes = new HashSet<>();
            for (Point p : active) activeTimes.add(p.ts.getMillis());
            long reactiveStep = step(reactive);
            double reactiveHours = (reactiveStep > 0 ? reactiveStep : step) / 3600000d;
            for (Point p : reactive) {
                if (!activeTimes.contains(p.ts.getMillis())) continue;
                long s = reactiveStep > 0 ? reactiveStep : step;
                DateTime start = s > 0 ? p.ts.minus(s).withZone(zone) : p.ts.withZone(zone);
                Figures f = monthOf(months, start, year);
                if (f == null) continue;
                double energy = reactiveKind == Kind.POWER ? p.value * reactiveHours : p.value;
                f.reactive += energy;
                if (ht.isHighTariff(start.toLocalDateTime(), settings.holiday)) {
                    f.reactiveHT += energy;
                } else {
                    f.reactiveNT += energy;
                }
            }
        }

        Figures total = new Figures();
        total.month = 0;
        total.from = new DateTime(year, 1, 1, 0, 0, zone);
        total.to = total.from.plusYears(1);
        if (reactive != null) {
            total.reactive = 0d;
            total.reactiveHT = 0d;
            total.reactiveNT = 0d;
            total.reactiveFree = 0d;
            total.reactiveExcess = 0d;
        }
        for (Figures f : months) {
            derive(f, settings);
            total.running |= f.running;
            total.active += f.active;
            total.activeHT += f.activeHT;
            total.activeNT += f.activeNT;
            total.intervals += f.intervals;
            total.expectedIntervals += f.expectedIntervals;
            total.peak = max(total.peak, f.peak);
            total.peakHT = max(total.peakHT, f.peakHT);
            total.peakNT = max(total.peakNT, f.peakNT);
            total.peakHLZF = max(total.peakHLZF, f.peakHLZF);
            if (reactive != null) {
                total.reactive += f.reactive;
                total.reactiveHT += f.reactiveHT;
                total.reactiveNT += f.reactiveNT;
                total.reactiveFree += f.reactiveFree;
                total.reactiveExcess += f.reactiveExcess;
                if (f.reactiveCost != null) total.reactiveCost = (total.reactiveCost != null ? total.reactiveCost : 0d) + f.reactiveCost;
            }
        }
        total.cosPhi = cosPhi(total.active, total.reactive);
        total.fullLoadHours = total.peak != null && total.peak.value > 0 ? total.active / total.peak.value : null;
        months.add(total);
        return months;
    }

    private static void derive(Figures f, Settings settings) {
        f.cosPhi = cosPhi(f.active, f.reactive);
        f.fullLoadHours = f.peak != null && f.peak.value > 0 ? f.active / f.peak.value : null;
        if (f.reactive != null) {
            Double share = settings.freeShare != null ? settings.freeShare.apply(f.from) : null;
            f.freeShare = share != null ? share : 50d;
            f.reactiveFree = f.freeShare / 100d * f.active;
            f.reactiveExcess = Math.max(0d, f.reactive - f.reactiveFree);
            f.price = settings.price != null ? settings.price.apply(f.from) : null;
            f.reactiveCost = f.price != null ? f.reactiveExcess * f.price : null;
        }
    }

    private static Double cosPhi(double active, Double reactive) {
        if (reactive == null) return null;
        double apparent = Math.sqrt(active * active + reactive * reactive);
        return apparent > 0 ? active / apparent : null;
    }

    private static Figures monthOf(List<Figures> months, DateTime start, int year) {
        if (start.getYear() != year) return null;
        int m = start.getMonthOfYear();
        return m <= months.size() ? months.get(m - 1) : null;
    }

    private static Peak max(Peak current, double value, DateTime at) {
        return current == null || value > current.value ? new Peak(value, at) : current;
    }

    private static Peak max(Peak current, Peak other) {
        if (other == null) return current;
        return current == null || other.value > current.value ? other : current;
    }
}
