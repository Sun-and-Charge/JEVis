/**
 * Copyright (C) 2015 Envidatec GmbH <info@envidatec.com>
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
package org.jevis.commons.dataprocessing.function;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisUnit;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.commons.unit.ChartUnits.QuantityUnits;
import org.jevis.commons.unit.JEVisUnitImp;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.*;

import java.util.ArrayList;
import java.util.List;

/**
 * @author Gerrit Schutz <gerrit.schutz@sunandcharge.com>
 */
public class AggregationProcessor {
    private static final Logger logger = LogManager.getLogger(AggregationProcessor.class);
    private final SQLDataSource ds;
    private final WorkDays workDays;
    private final AggregationPeriod aggregation;
    private final AggregationTools aggregationTools;
    private final DateTimeZone zone;

    public AggregationProcessor(SQLDataSource ds, AggregationTools aggregationTools, WorkDays workDays, AggregationPeriod aggregation) {
        this.ds = ds;
        this.workDays = workDays;
        zone = workDays.getDateTimeZone();
        this.aggregation = aggregation;
        this.aggregationTools = aggregationTools;
    }

    private int getLastPos(List<JsonSample> result, boolean isQuantity, int lastPos, List<Interval> emptyIntervals, Interval interval, DateTime intervalStart, DateTime intervalEnd, Period newPeriod, List<JsonSample> samples) {
        Period oldPeriod = null;
        if (samples.size() > 1) {
            oldPeriod = new Period(new DateTime(samples.get(0).getTs()), new DateTime(samples.get(1).getTs()));
        }

        List<JsonSample> samplesInPeriod = new ArrayList<>();
        lastPos = aggregateSamplesToPeriod(lastPos, samplesInPeriod, intervalStart, intervalEnd, samples);

        boolean hasSamples = false;
        Double sum = 0d;
        List<Double> values = new ArrayList<>();
        List<ValueMarks> marks = new ArrayList<>();

        for (JsonSample sample : samplesInPeriod) {
            double value = Double.parseDouble(sample.getValue());
            sum += value;
            values.add(value);
            marks.add(ValueMarks.of(sample.getNote()));
            hasSamples = true;
        }

        if (hasSamples && !isQuantity) {
            sum = sum / samplesInPeriod.size();
        }

        if (hasSamples) {
            JsonSample resultSum = new JsonSample();
            resultSum.setTs(intervalStart.toString());
            resultSum.setValue(sum.toString());
            String note = null;
            if (oldPeriod != null && newPeriod != null) {
                note = "Aggregation(" + oldPeriod + "/" + newPeriod + "," + samplesInPeriod.size() + ")";
            }
            /* R12: the marks of the aggregated values stay visible as est(p,kinds) */
            ValueMarks combined = ValueMarks.combine(values, marks);
            note = ValueMarks.append(note, combined.toEstToken());
            /* R07: the source shares of merged values stay visible as srcs(…) */
            note = ValueMarks.append(note, combined.toSourceToken());
            if (note != null) resultSum.setNote(note);
            result.add(resultSum);
            logger.debug("created aggregation sample: {}", resultSum.toString());
        } else {
            emptyIntervals.add(interval);
        }
        return lastPos;
    }

    /** the samples before {@code to} (all samples without an end) */
    static List<JsonSample> beforeEnd(List<JsonSample> samples, DateTime to) {
        if (to == null || samples.isEmpty()) return samples;
        List<JsonSample> result = new ArrayList<>(samples.size());
        for (JsonSample sample : samples) {
            if (new DateTime(sample.getTs()).isBefore(to)) result.add(sample);
        }
        return result;
    }

    public int aggregateSamplesToPeriod(int lastPos, List<JsonSample> samplesInPeriod, DateTime intervalStart, DateTime intervalEnd, List<JsonSample> samples) {
        for (int i = lastPos; i < samples.size(); i++) {
            DateTime sampleTS = new DateTime(samples.get(i).getTs()).withZone(zone);
            if ((sampleTS.withZone(zone).isEqual(intervalStart) || (sampleTS.withZone(zone).isAfter(intervalStart) && sampleTS.withZone(zone).isBefore(intervalEnd)))) {
                //logger.info("add sample: " + samples.get(i));
                samplesInPeriod.add(samples.get(i));
                logger.debug("aggregate {} to interval {}-{} ", samples.get(i), intervalStart, intervalEnd);
            } else if (sampleTS.isAfter(intervalEnd) && i > 0) {
                lastPos = i - 1;
                break;
            }
        }
        return lastPos;
    }

    public List<JsonSample> getJsonResult(List<JsonSample> inputSamples, JsonAttribute jsonAttribute, DateTime from, DateTime to) {
        List<JsonSample> result = new ArrayList<>();

        try {

            List<Interval> intervals = aggregationTools.buildIntervals(from, to);
            /* the request is [from, to): the value at "to" itself fell into the last bucket whenever that bucket
               reached past "to" (weeks not ending on a Monday), days and months never took it (2026-12-15) */
            inputSamples = beforeEnd(inputSamples, to);

            int lastPos = 0;
            List<Interval> emptyIntervals = new ArrayList<>();
            JEVisUnit unit = new JEVisUnitImp(jsonAttribute.getDisplayUnit());
            QuantityUnits qu = new QuantityUnits();
            boolean isQuantity = qu.isQuantityIfCleanData(ds, jsonAttribute, qu.isQuantityUnit(unit));
            for (Interval interval : intervals) {
                DateTime intervalStart = interval.getStart().withZone(zone);
                DateTime intervalEnd = interval.getEnd().withZone(zone);

                Period newPeriod = null;
                try {
                    newPeriod = new Period(intervalStart, intervalEnd);
                } catch (Exception e) {
                    logger.error("Could not get new Period: ", e);
                }

                lastPos = getLastPos(result, isQuantity, lastPos, emptyIntervals, interval, intervalStart, intervalEnd, newPeriod, inputSamples);
            }

            /* R12: an empty period of a sum is 0 (as before), of a mean value it stays empty */
            if (isQuantity && from != null && to != null) {
                for (Interval emptyInterval : emptyIntervals) {
                    if (emptyInterval.getStart().equals(from)
                            || (emptyInterval.getStart().isAfter(from) && emptyInterval.getStart().isBefore(to))
                            || emptyInterval.getStart().equals(to)) {
                        JsonSample resultSum = new JsonSample();
                        resultSum.setTs(emptyInterval.getStart().toString());
                        resultSum.setValue(Double.toString(0d));

                        resultSum.setNote("Aggregation(" + emptyInterval.getStart().toString() + "/" + emptyInterval.getEnd().toString() + ")");
                        result.add(resultSum);
                    }
                }
            }

            result.sort((o1, o2) -> DateTimeComparator.getInstance().compare(new DateTime(o1.getTs()), new DateTime(o2.getTs())));
        } catch (Exception e) {
            logger.error("Could not generate aggregated samples", e);
        }

        return result;
    }
}
