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
package org.jevis.commons.dataprocessing.processor.steps;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisSample;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.dataprocessing.processor.ReadingSplit;
import org.jevis.commons.dataprocessing.processor.workflow.CleanInterval;
import org.jevis.commons.dataprocessing.processor.workflow.PeriodRule;
import org.jevis.commons.dataprocessing.processor.workflow.ProcessStep;
import org.jevis.commons.dataprocessing.processor.workflow.ResourceManager;
import org.jevis.commons.datetime.PeriodComparator;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.commons.dataprocessing.processor.workflow.DifferentialRule;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Clean values of "reading rows" by distributing the consumption between counter readings day-exactly (R12,
 * docs/DATA-PROCESSING.md "Readings split day-exactly", {@link ReadingSplit}). A reading row is Clean Data with period
 * alignment and "Conversion to Differential" whose raw row has a period of a day or longer or no period (irregular
 * readings). For such a batch this step replaces period alignment, gap filling, differential and aggregation
 * alignment ({@link #unlessReadingSplit}); scaling, limits, delta and import run afterwards as for other rows.
 * <p>
 * The readings come from the raw row: those of the batch, the reading before its first clean period (and the one
 * before that when it belongs to a meter exchange) and the first reading after its last period. User data replaces a
 * raw reading of the same time stamp. A clean period gets a value only when its end is not after the last reading.
 */
public class ReadingSplitStep implements ProcessStep {

    private static final Logger logger = LogManager.getLogger(ReadingSplitStep.class);
    private static final long DAY = 24L * 3600 * 1000;

    /** runs {@code step} only for batches that were not calculated by the reading split */
    public static ProcessStep unlessReadingSplit(ProcessStep step) {
        return new ProcessStep() {
            @Override
            public void run(ResourceManager resourceManager) throws Exception {
                if (!resourceManager.isReadingSplit()) step.run(resourceManager);
            }

            @Override
            public String toString() {
                return step.toString();
            }
        };
    }

    /** a raw period of a day or longer, or none (irregular readings) */
    static boolean isReadingPeriod(Period raw) {
        if (raw == null || raw.equals(Period.ZERO)) return true;
        return raw.getYears() > 0 || raw.getMonths() > 0 || raw.getWeeks() > 0 || raw.getDays() > 0;
    }

    /**
     * Whether all intervals of the batch belong to a reading row. Clean periods before the start of the "Conversion
     * to Differential" setting are accepted when no reading lies before that start (settings saved on the day of the
     * first reading): they hold no reading, so the split leaves them empty as the former steps did.
     */
    public static boolean isReadingRow(CleanDataObject cleanDataObject, List<CleanInterval> intervals) {
        if (intervals == null || intervals.isEmpty()) return false;
        if (!Boolean.TRUE.equals(cleanDataObject.getIsPeriodAligned())) return false;
        boolean counterSeen = false;
        for (CleanInterval interval : intervals) {
            if (Boolean.TRUE.equals(interval.isDifferential())) {
                counterSeen = true;
            } else if (counterSeen || !noReadingBeforeCounterStart(cleanDataObject)) {
                return false;
            }
            Period output = interval.getOutputPeriod();
            if (output == null || output.equals(Period.ZERO)) return false;
            if (!isReadingPeriod(interval.getInputPeriod())) return false;
        }
        return counterSeen;
    }

    /** whether the first raw reading is not before the first "Conversion to Differential" = true setting */
    static boolean noReadingBeforeCounterStart(CleanDataObject cleanDataObject) {
        try {
            List<DifferentialRule> rules = cleanDataObject.getDifferentialRules();
            if (rules == null) return false;
            DateTime counterStart = null;
            for (DifferentialRule rule : rules) {
                if (rule.isDifferential()) {
                    counterStart = rule.getStartOfPeriod();
                    break;
                }
            }
            if (counterStart == null || cleanDataObject.getRawAttribute() == null) return false;
            DateTime firstReading = cleanDataObject.getRawAttribute().getTimestampOfFirstSample();
            return firstReading != null && !firstReading.isBefore(counterStart);
        } catch (Exception e) {
            logger.debug("Could not compare the first reading with the counter setting", e);
            return false;
        }
    }

    @Override
    public void run(ResourceManager resourceManager) throws Exception {
        CleanDataObject cleanDataObject = resourceManager.getCleanDataObject();
        List<CleanInterval> intervals = resourceManager.getIntervals();
        resourceManager.setReadingSplit(false);
        if (cleanDataObject == null || !isReadingRow(cleanDataObject, intervals)) return;

        DateTimeZone zone = new WorkDays(cleanDataObject.getCleanObject()).getDateTimeZone();
        if (zone == null) zone = resourceManager.getTimeZone() != null ? resourceManager.getTimeZone() : DateTimeZone.getDefault();

        List<ReadingSplit.Slot> slots = slots(intervals, zone);
        DateTime batchStart = new DateTime(slots.get(0).getStart(), zone);
        DateTime batchEnd = new DateTime(slots.get(slots.size() - 1).getEnd(), zone);

        JEVisAttribute raw = cleanDataObject.getRawAttribute();
        List<JEVisSample> samples = readings(raw, resourceManager.getRawSamplesDown(), batchStart, batchEnd);

        Map<Long, JEVisSample> userData = new HashMap<>();
        if (resourceManager.getUserDataMap() != null) {
            for (Map.Entry<DateTime, JEVisSample> e : resourceManager.getUserDataMap().entrySet()) {
                userData.put(e.getKey().getMillis(), e.getValue());
            }
        }
        List<ReadingSplit.Reading> readings = new ArrayList<>();
        for (JEVisSample sample : samples) {
            try {
                JEVisSample user = userData.get(sample.getTimestamp().getMillis());
                Double value = user != null ? user.getValueAsDouble() : sample.getValueAsDouble();
                if (value == null) continue;
                String note = sample.getNote();
                if (user != null) note = ValueMarks.append(note, ReadingSplit.TOKEN_USER_VALUE);
                readings.add(new ReadingSplit.Reading(sample.getTimestamp(), value, note));
            } catch (Exception e) {
                logger.warn("[{}] Could not read the reading {}", resourceManager.getID(), sample, e);
            }
        }

        ReadingSplit split = new ReadingSplit(zone);
        if (Boolean.TRUE.equals(cleanDataObject.isResetByPeriod())) {
            split.resetByPeriod(cleanDataObject.getResetPeriod());
        } else if (cleanDataObject.getCounterOverflow() != null) {
            for (JEVisSample overflow : cleanDataObject.getCounterOverflow()) {
                try {
                    Double value = overflow.getValueAsDouble();
                    if (value != null) split.counterOverflow(overflow.getTimestamp().getMillis(), value);
                } catch (Exception e) {
                    logger.warn("[{}] Could not read the counter overflow {}", resourceManager.getID(), overflow, e);
                }
            }
        }

        List<ReadingSplit.Span> reference = reference(cleanDataObject, readings, zone, resourceManager.getID());
        List<ReadingSplit.Result> results = split.split(readings, slots, reference);

        Map<DateTime, JEVisSample> notesMap = resourceManager.getNotesMap();
        for (int i = 0; i < intervals.size(); i++) {
            CleanInterval interval = intervals.get(i);
            ReadingSplit.Result result = results.get(i);
            String note = result.getNote() != null ? result.getNote() : "";
            if (result.getValue() != null && notesMap != null && notesMap.containsKey(interval.getResult().getTimestamp())) {
                note = ValueMarks.append(note, "userNotes");
            }
            interval.getResult().setValue(result.getValue());
            interval.getResult().setNote(note);
        }
        resourceManager.setReadingSplit(true);
        logger.info("[{}] Reading split of {} clean periods from {} readings{}", resourceManager.getID(), intervals.size(),
                readings.size(), reference != null ? ", weighted" : "");
    }

    /**
     * The clean periods of the intervals: days and longer are stamped at their start, shorter periods at their end
     * (PrepareStep), counted in local time.
     */
    static List<ReadingSplit.Slot> slots(List<CleanInterval> intervals, DateTimeZone zone) {
        List<ReadingSplit.Slot> slots = new ArrayList<>();
        long previousEnd = Long.MIN_VALUE;
        for (CleanInterval interval : intervals) {
            Period p = interval.getOutputPeriod();
            DateTime ts = interval.getResult().getTimestamp().withZone(zone);
            boolean startStamped = p.getYears() > 0 || p.getMonths() > 0 || p.getWeeks() > 0 || p.getDays() > 0;
            long start = startStamped ? ts.getMillis() : ts.minus(p).getMillis();
            long end = startStamped ? ts.plus(p).getMillis() : ts.getMillis();
            start = Math.max(start, previousEnd);
            end = Math.max(end, start);
            slots.add(new ReadingSplit.Slot(start, end));
            previousEnd = end;
        }
        return slots;
    }

    /**
     * The readings for the batch [from, to]: those inside, the one before (two when it belongs to an exchange pair)
     * and the first one after; taken from the loaded raw samples where possible, else from the raw row.
     */
    static List<JEVisSample> readings(JEVisAttribute raw, List<JEVisSample> loaded, DateTime from, DateTime to) throws JEVisException {
        List<JEVisSample> result = new ArrayList<>();
        List<JEVisSample> inside = raw.getSamples(from, to);
        JEVisSample before = null;
        JEVisSample beforeBefore = null;
        JEVisSample after = null;
        if (loaded != null && !loaded.isEmpty()) {
            /* the loaded samples are one contiguous query: the one before is only known when they reach into the
               batch, the one after only when they start before its end */
            boolean reachesBatch = !loaded.get(loaded.size() - 1).getTimestamp().isBefore(from);
            boolean startsBeforeEnd = !loaded.get(0).getTimestamp().isAfter(to);
            for (JEVisSample s : loaded) {
                DateTime ts = s.getTimestamp();
                if (ts.isBefore(from)) {
                    if (reachesBatch) {
                        beforeBefore = before;
                        before = s;
                    }
                } else if (ts.isAfter(to)) {
                    if (startsBeforeEnd) after = s;
                    break;
                }
            }
        }
        if (before == null) before = sampleBefore(raw, from);
        if (before != null && isExchange(before)) {
            if (beforeBefore == null || !beforeBefore.getTimestamp().isBefore(before.getTimestamp())) {
                beforeBefore = sampleBefore(raw, before.getTimestamp());
            }
            if (beforeBefore != null) result.add(beforeBefore);
        }
        if (before != null) result.add(before);
        if (inside != null) {
            for (JEVisSample s : inside) {
                DateTime ts = s.getTimestamp();
                if (!ts.isBefore(from) && !ts.isAfter(to)) result.add(s);
            }
        }
        if (after == null) after = sampleAfter(raw, to);
        if (after != null) result.add(after);
        return result;
    }

    private static boolean isExchange(JEVisSample sample) throws JEVisException {
        return ReadingSplit.isExchange(new ReadingSplit.Reading(0, 0, sample.getNote()));
    }

    /** the last sample before t, searched in growing windows back to the first sample of the row */
    static JEVisSample sampleBefore(JEVisAttribute raw, DateTime t) throws JEVisException {
        DateTime first = raw.getTimestampOfFirstSample();
        if (first == null || !first.isBefore(t)) return null;
        long window = DAY;
        while (true) {
            DateTime from = t.minus(window);
            if (from.isBefore(first)) from = first;
            List<JEVisSample> samples = raw.getSamples(from, t);
            JEVisSample found = null;
            if (samples != null) {
                for (JEVisSample s : samples) {
                    if (s.getTimestamp().isBefore(t)) found = s;
                }
            }
            if (found != null || !from.isAfter(first)) return found;
            window *= 4;
        }
    }

    /** the first sample after t, searched in growing windows up to the last sample of the row */
    static JEVisSample sampleAfter(JEVisAttribute raw, DateTime t) throws JEVisException {
        DateTime last = raw.getTimestampOfLastSample();
        if (last == null || !last.isAfter(t)) return null;
        long window = DAY;
        while (true) {
            DateTime to = t.plus(window);
            if (to.isAfter(last)) to = last;
            List<JEVisSample> samples = raw.getSamples(t, to);
            if (samples != null) {
                for (JEVisSample s : samples) {
                    if (s.getTimestamp().isAfter(t)) return s;
                }
            }
            if (!to.isBefore(last)) return null;
            window *= 4;
        }
    }

    /**
     * The values of the reference row ("Distribution Reference") around the readings as spans: values of a period
     * shorter than a day cover the period before their time stamp, days and longer the period from it, values without
     * period are instants.
     *
     * @return null without a readable reference row (linear distribution, no mark)
     */
    static List<ReadingSplit.Span> reference(CleanDataObject cleanDataObject, List<ReadingSplit.Reading> readings, DateTimeZone zone, Long id) {
        JEVisAttribute attribute;
        try {
            attribute = cleanDataObject.getDistributionReference();
        } catch (Exception e) {
            logger.warn("[{}] Could not read the distribution reference", id, e);
            return null;
        }
        if (attribute == null || readings.size() < 2) return null;
        try {
            List<PeriodRule> rules = attribute.getObject() != null
                    ? CleanDataObject.getPeriodAlignmentForObject(attribute.getObject())
                    : new ArrayList<>();
            Period max = Period.ZERO;
            PeriodComparator comparator = new PeriodComparator();
            for (PeriodRule rule : rules) {
                if (comparator.compare(rule.getPeriod(), max) > 0) max = rule.getPeriod();
            }
            long firstReading = Long.MAX_VALUE, lastReading = Long.MIN_VALUE;
            for (ReadingSplit.Reading r : readings) {
                firstReading = Math.min(firstReading, r.getTime());
                lastReading = Math.max(lastReading, r.getTime());
            }
            DateTime from = new DateTime(firstReading, zone).minus(max);
            DateTime to = new DateTime(lastReading, zone).plus(max);
            List<JEVisSample> samples = attribute.getSamples(from, to);
            List<ReadingSplit.Span> spans = new ArrayList<>();
            if (samples == null) return spans;
            for (JEVisSample sample : samples) {
                Double value = sample.getValueAsDouble();
                if (value == null || value.isNaN() || value.isInfinite()) continue;
                DateTime ts = sample.getTimestamp().withZone(zone);
                Period p = rules.isEmpty() ? Period.ZERO : CleanDataObject.getPeriodForDate(rules, ts);
                if (p == null || p.equals(Period.ZERO)) {
                    spans.add(new ReadingSplit.Span(ts, ts, value));
                } else if (p.getYears() > 0 || p.getMonths() > 0 || p.getWeeks() > 0 || p.getDays() > 0) {
                    spans.add(new ReadingSplit.Span(ts, ts.plus(p), value));
                } else {
                    spans.add(new ReadingSplit.Span(ts.minus(p), ts, value));
                }
            }
            return spans;
        } catch (Exception e) {
            logger.warn("[{}] Could not read the values of the distribution reference, distributing linearly", id, e);
            return null;
        }
    }
}
