/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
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

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.jedemo.ReplayPlanner.Offset;
import org.jevis.jedemo.ReplayPlanner.Sample;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Lasting changes of replayed rows from a date (R19 demo of a measure: "Gas consumption 12 % lower from the done
 * date"), configured in the service attribute "Replay Adjustments" as a JSON list
 * {@code [{"row": 23570, "from": "2026-04-01", "factor": 0.88}]}.
 * <p>
 * A copy gets the factor when its target time lies on or after {@code from} and its source time (target minus the
 * row's offset) lies before {@code from}: the source values before the date are the unchanged ones, so from one
 * offset after the date on the source is already lowered and the factor is not applied twice. Interval values are
 * multiplied; for counter readings the increments are multiplied (the reading keeps its course, it only rises more
 * slowly). The values already written since {@code from} are corrected once by the R19 setup ({@link #rewrite}).
 */
final class ReplayAdjustments {

    private static final Logger logger = LogManager.getLogger(ReplayAdjustments.class);
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private ReplayAdjustments() {
    }

    /** one entry of the attribute "Replay Adjustments" */
    static final class Adjustment {
        /** raw data row (class Data) */
        public long row;
        /** first local day of the change, "yyyy-MM-dd" */
        public String from;
        /** factor for the values (interval values) or the increments (counter readings) */
        public double factor = 1;

        Adjustment() {
        }

        Adjustment(long row, String from, double factor) {
            this.row = row;
            this.from = from;
            this.factor = factor;
        }

        boolean valid() {
            try {
                return row > 0 && factor > 0 && !Double.isInfinite(factor) && LocalDate.parse(from) != null;
            } catch (Exception e) {
                return false;
            }
        }

        Instant start() {
            return LocalDate.parse(from).atStartOfDay(ReplayPlanner.ZONE).toInstant();
        }
    }

    /** @return the valid entries of the JSON list; empty for an empty or unreadable value */
    static List<Adjustment> parse(String json) {
        if (json == null || json.trim().isEmpty()) return Collections.emptyList();
        try {
            List<Adjustment> result = new ArrayList<>();
            for (Adjustment a : Arrays.asList(MAPPER.readValue(json, Adjustment[].class))) {
                if (a != null && a.valid()) result.add(a);
                else logger.warn("Ignored invalid entry in \"{}\"", DemoConfig.A_REPLAY_ADJUSTMENTS);
            }
            return result;
        } catch (Exception e) {
            logger.error("Could not read \"{}\": {}", DemoConfig.A_REPLAY_ADJUSTMENTS, e.getMessage());
            return Collections.emptyList();
        }
    }

    /** @return the JSON text of the list (for the setup that writes the attribute) */
    static String format(List<Adjustment> adjustments) {
        try {
            return MAPPER.writeValueAsString(adjustments);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** @return the entries of one row */
    static List<Adjustment> of(long row, List<Adjustment> all) {
        List<Adjustment> result = new ArrayList<>();
        if (all != null) for (Adjustment a : all) if (a.row == row) result.add(a);
        return result;
    }

    /**
     * Applies the entries to the planned copies of one cycle.
     *
     * @param planned   the planned samples of one row (sorted), from {@link ReplayPlanner#plan}
     * @param lastValue the row's last written value (start of a counter reading)
     * @param counter   the planned values are counter readings
     * @param offset    the row's replay offset (source = target minus offset)
     * @return the adjusted samples; the same list if no entry covers them
     */
    static List<Sample> apply(List<Sample> planned, Object lastValue, boolean counter, Offset offset,
                              List<Adjustment> adjustments) {
        if (adjustments == null || adjustments.isEmpty() || planned.isEmpty() || offset == null) return planned;
        return scale(planned, lastValue, counter, s -> factor(s.getTimestamp(), offset, adjustments));
    }

    /**
     * The one-time correction of the values already written since the entry's date: every sample on or after
     * {@code from} gets the factor (they were all copied from unchanged source values, as the date lies less than
     * one offset in the past when the entry is created).
     *
     * @param written   the row's samples from {@code from} on (sorted)
     * @param lastValue the value of the last sample before {@code from} (start of a counter reading)
     * @return the corrected samples (only those that change)
     */
    static List<Sample> rewrite(List<Sample> written, Object lastValue, boolean counter, Adjustment adjustment) {
        Instant start = adjustment.start();
        List<Sample> scaled = scale(written, lastValue, counter,
                s -> s.getTimestamp().isBefore(start) ? 1 : adjustment.factor);
        List<Sample> changed = new ArrayList<>();
        for (int i = 0; i < scaled.size(); i++) {
            if (!same(scaled.get(i).getValue(), written.get(i).getValue())) changed.add(scaled.get(i));
        }
        return changed;
    }

    /** @return the product of the factors of the entries that cover a target time */
    static double factor(Instant target, Offset offset, List<Adjustment> adjustments) {
        double f = 1;
        ZonedDateTime local = target.atZone(ReplayPlanner.ZONE);
        Instant source = offset.subtract(local).toInstant();
        for (Adjustment a : adjustments) {
            Instant start = a.start();
            if (!target.isBefore(start) && source.isBefore(start)) f *= a.factor;
        }
        return f;
    }

    private interface FactorOf {
        double of(Sample s);
    }

    private static List<Sample> scale(List<Sample> samples, Object lastValue, boolean counter, FactorOf factorOf) {
        List<Sample> result = new ArrayList<>(samples.size());
        Double previous = counter && lastValue instanceof Number ? ((Number) lastValue).doubleValue() : null;
        double shift = 0;
        boolean changed = false;
        for (Sample s : samples) {
            Object value = s.getValue();
            if (!(value instanceof Number)) {
                result.add(s);
                continue;
            }
            double v = ((Number) value).doubleValue();
            double factor = factorOf.of(s);
            if (counter) {
                /* the increment from the previous reading is scaled; the shift carries over to all later readings */
                if (previous != null && factor != 1) shift += Math.max(0, v - previous) * (factor - 1);
                previous = v;
                if (shift != 0) changed = true;
                result.add(new Sample(s.getTimestamp(), ReplayPlanner.tidy(v + shift)));
            } else if (factor != 1) {
                changed = true;
                result.add(new Sample(s.getTimestamp(), ReplayPlanner.tidy(v * factor)));
            } else {
                result.add(s);
            }
        }
        return changed ? result : samples;
    }

    private static boolean same(Object a, Object b) {
        if (a instanceof Number && b instanceof Number) {
            return ((Number) a).doubleValue() == ((Number) b).doubleValue();
        }
        return a == null ? b == null : a.equals(b);
    }
}
