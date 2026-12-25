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
package org.jevis.commons.savings;

import org.joda.time.Days;
import org.joda.time.LocalDate;

import java.util.*;

/**
 * Measured saving of a measure against a baseline (tender point R19, part 3): per month expected and measured value,
 * the saving (expected − measured), its share and the cumulative saving (CUSUM) from the start of the measure.
 * <p>
 * Months are calendar months; the first and the last month may be partial (from / until). The month that is not over
 * yet is marked {@link #RUNNING}: it shows its values but is left out of the total and the CUSUM. A month without an
 * expected or a measured value is marked {@link #NO_DATA} and keeps the CUSUM.
 */
public final class MeasureSavings {

    public static final String OK = "OK";
    public static final String NOT_STARTED = "NOT_STARTED";
    public static final String NO_BASELINE = "NO_BASELINE";
    public static final String MODEL_OUTSIDE = "MODEL_OUTSIDE";
    public static final String NO_DATA = "NO_DATA";
    public static final String RUNNING = "RUNNING";
    public static final String MODE_MODEL = "MODEL";
    public static final String MODE_ROW = "ROW";
    public static final int MIN_BASELINE_MONTHS = 1, MAX_BASELINE_MONTHS = 36;

    private MeasureSavings() {
    }

    public static final class Month {
        /** yyyy-MM */
        public final String month;
        public final Double expected;
        public final Double measured;
        public final Double saving;
        public final Double savingPct;
        public final Double cumulative;
        /** null, {@link #RUNNING} or {@link #NO_DATA} */
        public final String status;

        Month(String month, Double expected, Double measured, Double saving, Double savingPct, Double cumulative, String status) {
            this.month = month;
            this.expected = expected;
            this.measured = measured;
            this.saving = saving;
            this.savingPct = savingPct;
            this.cumulative = cumulative;
            this.status = status;
        }
    }

    public static final class Result {
        public final List<Month> months = new ArrayList<>();
        public String status = OK;
        public Double saving;
        public Double savingPct;
        /** the days of the months in the total (partial first/last month counted by days) */
        public int days;
        public Double perYear;
        public final List<String> warnings = new ArrayList<>();
    }

    /** @return the key of a month, yyyy-MM */
    public static String key(LocalDate day) {
        return String.format("%04d-%02d", day.getYear(), day.getMonthOfYear());
    }

    /**
     * @param expected    monthly expected values (yyyy-MM → sum over the part of the month inside from…until)
     * @param measured    monthly measured values, same months
     * @param from        first day of the saving (inclusive)
     * @param until       last day (inclusive)
     * @param today       today in the site's zone (the month of today is running)
     * @param modelPeriod the period the model was fitted on ([from, to) days), null if none (ROW mode)
     */
    public static Result compute(Map<String, Double> expected, Map<String, Double> measured, LocalDate from, LocalDate until,
                                 LocalDate today, LocalDate[] modelPeriod) {
        Result result = new Result();
        if (from == null) {
            result.status = NO_BASELINE;
            return result;
        }
        if (from.isAfter(today)) {
            result.status = NOT_STARTED;
            return result;
        }
        if (modelPeriod != null && modelPeriod[0] != null && modelPeriod[1] != null
                && modelPeriod[1].isAfter(from) && modelPeriod[0].isBefore(until.plusDays(1))) {
            result.status = MODEL_OUTSIDE;
            result.warnings.add(MODEL_OUTSIDE);
        }
        double cumulative = 0, expectedSum = 0, savingSum = 0;
        int counted = 0;
        for (LocalDate month = from.withDayOfMonth(1); !month.isAfter(until); month = month.plusMonths(1)) {
            String key = key(month);
            Double e = expected != null ? expected.get(key) : null;
            Double m = measured != null ? measured.get(key) : null;
            LocalDate monthEnd = month.plusMonths(1);
            boolean running = monthEnd.isAfter(today);
            if (e == null || m == null) {
                result.months.add(new Month(key, e, m, null, null, running ? null : (counted > 0 ? cumulative : null), running ? RUNNING : NO_DATA));
                continue;
            }
            double saving = e - m;
            Double pct = e != 0 ? saving / Math.abs(e) * 100d : null;
            if (running) {
                result.months.add(new Month(key, e, m, saving, pct, null, RUNNING));
                continue;
            }
            cumulative += saving;
            expectedSum += e;
            savingSum += saving;
            counted++;
            LocalDate start = month.isBefore(from) ? from : month;
            LocalDate end = monthEnd.isAfter(until.plusDays(1)) ? until.plusDays(1) : monthEnd;
            result.days += Math.max(0, Days.daysBetween(start, end).getDays());
            result.months.add(new Month(key, e, m, saving, pct, cumulative, null));
        }
        if (counted == 0) {
            if (!MODEL_OUTSIDE.equals(result.status)) result.status = NO_DATA;
            return result;
        }
        result.saving = savingSum;
        result.savingPct = expectedSum != 0 ? savingSum / Math.abs(expectedSum) * 100d : null;
        result.perYear = result.days > 0 ? savingSum / result.days * 365d : null;
        return result;
    }

    /**
     * ROW mode: the mean of the months with a value among the {@code months} full months before the month of
     * {@code from}; null if none has a value; never below 0 (like the expected value of a model).
     */
    public static Double baseline(Map<String, Double> monthly, LocalDate from, int months) {
        double sum = 0;
        int n = 0;
        LocalDate first = from.withDayOfMonth(1).minusMonths(months);
        for (LocalDate m = first; m.isBefore(from.withDayOfMonth(1)); m = m.plusMonths(1)) {
            Double v = monthly.get(key(m));
            if (v == null) continue;
            sum += v;
            n++;
        }
        return n > 0 ? Math.max(0, sum / n) : null;
    }

    /**
     * ROW mode: the expected value per month = the baseline, scaled by the share of days of a partial first or last
     * month.
     */
    public static Map<String, Double> rowExpected(double baseline, LocalDate from, LocalDate until) {
        Map<String, Double> expected = new LinkedHashMap<>();
        for (LocalDate month = from.withDayOfMonth(1); !month.isAfter(until); month = month.plusMonths(1)) {
            LocalDate monthEnd = month.plusMonths(1);
            LocalDate start = month.isBefore(from) ? from : month;
            LocalDate end = monthEnd.isAfter(until.plusDays(1)) ? until.plusDays(1) : monthEnd;
            double share = (double) Days.daysBetween(start, end).getDays() / Days.daysBetween(month, monthEnd).getDays();
            expected.put(key(month), baseline * share);
        }
        return expected;
    }
}
