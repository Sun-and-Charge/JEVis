/**
 * Copyright (C) JEVis contributors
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
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisSample;
import org.jevis.commons.constants.NoteConstants;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.jevis.commons.dataprocessing.processor.workflow.*;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.commons.i18n.I18n;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.joda.time.format.PeriodFormat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.jevis.commons.constants.NoteConstants.User.USER_VALUE;

/**
 * @author broder
 */
public class DifferentialStep implements ProcessStep {

    private static final Logger logger = LogManager.getLogger(DifferentialStep.class);

    @Override
    public void run(ResourceManager resourceManager) throws Exception {
        DateTime benchStart = new DateTime();
        CleanDataObject cleanDataObject = resourceManager.getCleanDataObject();
        List<CleanInterval> intervals = resourceManager.getIntervals();
        List<JEVisSample> rawSamples = resourceManager.getRawSamplesDown();
        List<DifferentialRule> listConversionToDifferential = cleanDataObject.getDifferentialRules();
        List<JEVisSample> listCounterOverflow = cleanDataObject.getCounterOverflow();
        Map<DateTime, JEVisSample> userDataMap = resourceManager.getUserDataMap();
        WorkDays workDays = new WorkDays(cleanDataObject.getCleanObject());
        DateTimeZone timeZone = workDays.getDateTimeZone();

        int rawPointer = 0;
        boolean valueIsQuantityRow = cleanDataObject.getValueIsQuantity();
        for (CleanInterval interval : intervals) {
            int compare = interval.getCompare();
            Boolean isDifferential = interval.isDifferential();

            DateTime start = interval.getInterval().getStart();
            DateTime end = interval.getInterval().getEnd();
            /* the real bounds of the clean period: PrepareStep builds sub-daily intervals as [start + 1 s, end) and
               longer ones with a second cut off at both ends, so raw values in that second (asynchronous rows with
               any time stamp) fell into no interval and were lost (2026-12-15) */
            DateTime periodStart = start.minusSeconds(1);
            DateTime periodFrom = interval.getDate();
            DateTime periodTo = interval.getDate().withZone(timeZone).plus(interval.getOutputPeriod()).withZone(DateTimeZone.UTC);

            boolean samplesInInterval = true;
            while (samplesInInterval && rawPointer < rawSamples.size()) {
                JEVisSample jeVisSample = rawSamples.get(rawPointer);
                DateTime timeStamp = jeVisSample.getTimestamp();

                if (userDataMap.containsKey(timeStamp)) {
                    jeVisSample = userDataMap.get(timeStamp);
                }

                if (compare > 0
                        && (interval.getOutputPeriod().getDays() == 0 && interval.getOutputPeriod().getWeeks() == 0 && interval.getOutputPeriod().getMonths() == 0 && interval.getOutputPeriod().getYears() == 0)
                        && timeStamp.isAfter(periodStart) && !timeStamp.isAfter(end)) {
                    //raw data  period is smaller than clean data period, e.g. 15-minute values -> day values
                    interval.getRawSamples().add(jeVisSample);
                    rawPointer++;
                } else if (compare > 0
                        && (interval.getOutputPeriod().getDays() == 1 || interval.getOutputPeriod().getWeeks() == 1 || interval.getOutputPeriod().getMonths() == 1 || interval.getOutputPeriod().getYears() == 1)
                        && (isDifferential
                        /* counter readings: the reading at the end of the period closes it, the one at its start
                           belongs to the period before (value = reading at the end - reading at the start) */
                        ? (timeStamp.isAfter(periodFrom) && !timeStamp.isAfter(periodTo))
                        : (!timeStamp.isBefore(periodFrom) && timeStamp.isBefore(periodTo)))) {
                    //raw data  period is smaller than clean data period, e.g. 15-minute values -> month/year values
                    interval.getRawSamples().add(jeVisSample);
                    rawPointer++;
                } else if (compare < 0 && isDifferential && interval.getOutputPeriod().equals(Period.minutes(5))) {
                    /* counter readings into 5 minutes: like other periods, a reading belongs to the interval that ends
                       with it (the interpolation below turned 1713 kWh into 0.5, 2026-11-27) */
                    if (timeStamp.isEqual(interval.getDate())) {
                        interval.getRawSamples().add(jeVisSample);
                        rawPointer++;
                    } else if (timeStamp.isBefore(interval.getDate())) {
                        rawPointer++;
                    } else samplesInInterval = false;
                } else if (compare < 0 && !isDifferential && !valueIsQuantityRow && timeStamp.isEqual(interval.getDate())
                        && (interval.getOutputPeriod().getDays() > 0 || interval.getOutputPeriod().getWeeks() > 0 || interval.getOutputPeriod().getMonths() > 0)) {
                    /* mean values into days, weeks or months: the clean value of a day is stamped at its start, as
                       the raw value (a month mean was never assigned and every day got 0, 2026-11-27) */
                    interval.getRawSamples().add(jeVisSample);
                    rawPointer++;
                } else if (compare < 0
                        && ((timeStamp.isEqual(end) && !interval.getOutputPeriod().equals(Period.minutes(5)))
                        || (interval.getOutputPeriod().equals(Period.minutes(5)) && (timeStamp.isEqual(interval.getInterval().getEnd()) || (timeStamp.isAfter(interval.getInterval().getStart()) && timeStamp.isBefore(interval.getInterval().getEnd())))))) {
                    //raw data  period is bigger than clean data period, e.g. day values -> 15-minute values

                    if (interval.getOutputPeriod().equals(Period.minutes(5))) {
                        if (isDifferential) {
                            if (rawPointer == 1) {
                                Double newValue = jeVisSample.getValueAsDouble() - ((jeVisSample.getValueAsDouble() - rawSamples.get(0).getValueAsDouble()) / 2);
                                VirtualSample virtualSample = new VirtualSample(timeStamp, newValue);
                                virtualSample.setNote(jeVisSample.getNote());
                                interval.getRawSamples().add(virtualSample);
                                rawPointer--;
                                break;
                            } else if (rawPointer > 1 && (interval.getDate().getMinuteOfHour() % 5 == 0 || interval.getDate().getMinuteOfHour() % 10 == 0)) {
                                Double newValue = jeVisSample.getValueAsDouble() - ((jeVisSample.getValueAsDouble() - rawSamples.get(rawPointer - 1).getValueAsDouble()) / 2);
                                VirtualSample virtualSample = new VirtualSample(timeStamp, newValue);
                                virtualSample.setNote(jeVisSample.getNote());
                                interval.getRawSamples().add(virtualSample);
                                rawPointer--;
                                break;
                            } else if (rawPointer > 1 && rawSamples.size() > rawPointer + 1 && (interval.getDate().getMinuteOfHour() == 0 || interval.getDate().getMinuteOfHour() % 15 == 0)) {
                                Double newValue = jeVisSample.getValueAsDouble() - ((rawSamples.get(rawPointer + 1).getValueAsDouble() - rawSamples.get(rawPointer - 1).getValueAsDouble()) / 3);
                                VirtualSample virtualSample = new VirtualSample(timeStamp, newValue);
                                virtualSample.setNote(jeVisSample.getNote());
                                interval.getRawSamples().add(virtualSample);
                                rawPointer--;
                                break;
                            } else interval.getRawSamples().add(jeVisSample);
                        } else {
                            interval.getRawSamples().add(jeVisSample);
                            if (rawPointer > 0) {
                                rawPointer--;
                            }
                            break;
                        }
                    } else {
                        interval.getRawSamples().add(jeVisSample);
                    }

                    rawPointer++;
                } else if (compare == 0 && !isDifferential && (timeStamp.isEqual(interval.getDate()))) {
                    //raw data period equal clean data period
                    interval.getRawSamples().add(jeVisSample);
                    rawPointer++;
                } else if (compare == 0 && (timeStamp.isEqual(end) || (timeStamp.isAfter(start) && timeStamp.isBefore(end)))) {
                    //raw data period equal clean data period
                    interval.getRawSamples().add(jeVisSample);
                    rawPointer++;
                } else if (timeStamp.isBefore(start)) {
                    rawPointer++;
                } else samplesInInterval = false;
            }
        }

        if (listConversionToDifferential != null) {

            DateTime firstTS = null;
            for (CleanInterval interval : intervals) {
                if (!interval.getRawSamples().isEmpty()) {
                    firstTS = interval.getRawSamples().get(0).getTimestamp();
                    break;
                }
            }

            DateTime lastDiffTS = firstTS;
            Double lastDiffVal = rawSamples.get(0).getValueAsDouble();
            CleanInterval lastInterval = null;
            boolean found = false;

            //Find with loaded raw samples
            for (int i = rawSamples.size() - 1; i > -1; i--) {
                JEVisSample sample = rawSamples.get(i);
                if (sample.getTimestamp().isBefore(firstTS)) {
                    lastDiffVal = sample.getValueAsDouble();
                    lastDiffTS = sample.getTimestamp();
                    found = true;
                    break;
                }
            }

            //Find with new raw samples
            if (!found) {
                for (JEVisSample smp : rawSamples) {
                    if (smp.getTimestamp().isEqual(firstTS) || smp.getTimestamp().isBefore(firstTS)) {
                        if (smp.getTimestamp().isEqual(firstTS)) {
                            logger.debug("Searching for new first diff value");
                            List<PeriodRule> periods = new ArrayList<>();
                            periods.addAll(cleanDataObject.getCleanDataPeriodAlignment());
                            periods.addAll(cleanDataObject.getRawDataPeriodAlignment());
                            Period maxPeriod = cleanDataObject.getMaxPeriod(periods);
                            DateTime newFirstTs = firstTS;
                            DateTime timestampOfFirstSample = cleanDataObject.getRawAttribute().getTimestampOfFirstSample();
                            List<JEVisSample> samples = new ArrayList<>();

                            while (timestampOfFirstSample.isBefore(newFirstTs) && samples.size() < 2 && !maxPeriod.equals(Period.ZERO)) {
                                newFirstTs = newFirstTs.minus(maxPeriod);
                                samples = cleanDataObject.getRawAttribute().getSamples(newFirstTs, firstTS);
                            }

                            for (int i = samples.size() - 1; i > -1; i--) {
                                JEVisSample sample = samples.get(i);
                                if (sample.getTimestamp().isBefore(firstTS)) {
                                    lastDiffVal = sample.getValueAsDouble();
                                    lastDiffTS = sample.getTimestamp();
                                    found = true;
                                    break;
                                }
                            }

                        } else if (smp.getTimestamp().isBefore(firstTS)) {
                            lastDiffVal = smp.getValueAsDouble();
                            lastDiffTS = smp.getTimestamp();
                        }
                    } else break;
                }
            }

            //Last fallback
            if (!found) {
                Period period = CleanDataObject.getPeriodForDate(cleanDataObject.getRawDataPeriodAlignment(), lastDiffTS);
                DateTime approximateLastDate = lastDiffTS.minus(period).minus(period);
                List<JEVisSample> samples = cleanDataObject.getRawAttribute().getSamples(approximateLastDate, lastDiffTS);
                for (JEVisSample smp : samples) {
                    if (smp.getTimestamp().isBefore(firstTS)) {
                        lastDiffVal = smp.getValueAsDouble();
                        lastDiffTS = smp.getTimestamp();
                    } else break;
                }
            }

            logger.debug("[{}] use differential mode with starting value {}", cleanDataObject.getCleanObject().getID(), lastDiffVal);

            for (CleanInterval interval : intervals) {
                if (interval.isDifferential()) {
                    for (JEVisSample curSample : interval.getRawSamples()) {

                        int index = interval.getRawSamples().indexOf(curSample);
                        DateTime tmpTimeStamp = curSample.getTimestamp();

                        Double rawValue = curSample.getValueAsDouble();

                        if (rawValue == null) {
                            continue;
                        }

                        if (curSample.getNote().contains(NoteConstants.Differential.COUNTER_CHANGE)) {
                            lastDiffVal = rawValue;
                            continue;
                        }

                        Double cleanedVal = rawValue - lastDiffVal;

                        if (interval.getInputPeriod().equals(Period.months(1))) {

                            /* days in local time: a reading on the 1st 00:00 is the last day of the month before in
                               UTC and was split as a reading in the middle of a month (2026-11-27) */
                            DateTime localTs = curSample.getTimestamp().withZone(timeZone);
                            DateTime localLast = lastDiffTS != null ? lastDiffTS.withZone(timeZone) : null;
                            int dayOfMonth = localTs.getDayOfMonth();

                            int maxDaysLastMonth = localTs.minusMonths(1).dayOfMonth().getMaximumValue();

                            int daysOfLastMonth = 0;
                            if (localLast != null && localLast.getDayOfMonth() == 1) {
                                daysOfLastMonth = maxDaysLastMonth - (localLast.getDayOfMonth() - 1);
                            } else if (localLast != null && localLast.getDayOfMonth() > 1) {
                                daysOfLastMonth = maxDaysLastMonth - localLast.getDayOfMonth();
                            } else {
                                daysOfLastMonth = maxDaysLastMonth;
                            }

                            double divisor = dayOfMonth + daysOfLastMonth;

                            if (dayOfMonth == 1 && daysOfLastMonth == maxDaysLastMonth && divisor > 1) {
                                divisor -= 1;
                            }

                            double dayValue = cleanedVal / divisor;
                            tmpTimeStamp = tmpTimeStamp.withZone(timeZone).withDayOfMonth(1).withHourOfDay(0).withMinuteOfHour(0).withSecondOfMinute(0).withMillisOfSecond(0);

                            if (dayOfMonth > 1 && index == 0 && lastInterval != null && lastInterval.getResult().getValueAsDouble() == null) {

                                double lastValue = dayValue * daysOfLastMonth;
                                cleanedVal = dayValue * dayOfMonth;

                                lastInterval.getResult().setTimeStamp(tmpTimeStamp.minusMonths(1).withDayOfMonth(1).withHourOfDay(0).withMinuteOfHour(0).withSecondOfMinute(0).withMillisOfSecond(0));
                                lastInterval.getResult().setValue(lastValue);
                                lastInterval.getResult().setNote("");

                            } else if (dayOfMonth > 1 && index == 0 && lastInterval != null && lastInterval.getResult().getValueAsDouble() != null) {

                                cleanedVal = dayValue * dayOfMonth;

                                double lastSampleValue = lastInterval.getResult().getValueAsDouble();
                                double lastValue = (dayValue * daysOfLastMonth) + lastSampleValue;

                                lastInterval.getResult().setValue(lastValue);
                            }
                        }

                        String note = curSample.getNote();

                        if (cleanedVal < 0) {
                            logger.warn("[{}] Warning possible counter overflow or periodic reset", cleanDataObject.getCleanObject().getID());

                            if (!cleanDataObject.isResetByPeriod()) {
                                for (JEVisSample counterOverflow : listCounterOverflow) {
                                    if (counterOverflow != null && curSample.getTimestamp().isAfter(counterOverflow.getTimestamp())
                                            && counterOverflow.getValueAsDouble() != 0.0) {
                                        cleanedVal = (counterOverflow.getValueAsDouble() - lastDiffVal) + rawValue;
                                        note += "," + NoteConstants.Differential.COUNTER_OVERFLOW;
                                        break;
                                    }
                                }
                            } else if (lastDiffTS != null) {
                                Period resetPeriod = cleanDataObject.getResetPeriod();
                                DateTime localDT = tmpTimeStamp.withZone(timeZone);
                                DateTime lastLocalDT = lastDiffTS.withZone(timeZone);

                                DateTime yearStart = new DateTime(localDT.getYear(), 1, 1, 0, 0, 0, 0, timeZone);
                                DateTime monthStart = new DateTime(localDT.getYear(), localDT.getMonthOfYear(), 1, 0, 0, 0, 0, timeZone);
                                DateTime weekStart = localDT.withDayOfWeek(1).withTimeAtStartOfDay().withZone(timeZone);
                                DateTime dayStart = localDT.withTimeAtStartOfDay().withZone(timeZone);

                                if (Period.years(1).equals(resetPeriod)
                                        && !yearStart.isBefore(lastLocalDT) && !yearStart.isAfter(localDT)) {
                                    cleanedVal = rawValue;
                                    note += "," + NoteConstants.Differential.RESET_BY_PERIOD;
                                } else if (Period.months(1).equals(resetPeriod)
                                        && !monthStart.isBefore(lastLocalDT) && !monthStart.isAfter(localDT)) {
                                    cleanedVal = rawValue;
                                    note += "," + NoteConstants.Differential.RESET_BY_PERIOD;
                                } else if (Period.weeks(1).equals(resetPeriod)
                                        && !weekStart.isBefore(lastLocalDT) && !weekStart.isAfter(localDT)) {
                                    cleanedVal = rawValue;
                                    note += "," + NoteConstants.Differential.RESET_BY_PERIOD;
                                } else if (Period.days(1).equals(resetPeriod)
                                        && !dayStart.isBefore(lastLocalDT) && !dayStart.isAfter(localDT)) {
                                    cleanedVal = rawValue;
                                    note += "," + NoteConstants.Differential.RESET_BY_PERIOD;
                                }
                            }

                            //Check for error value in raw counter data
                            if (lastDiffTS != null && lastDiffVal > 0 && rawValue == 0) {
                                cleanedVal = null;
                                note = NoteConstants.Differential.WRONG_COUNTER_VALUE;
                            }
                        }

                        note += "," + NoteConstants.Differential.DIFFERENTIAL_ON;

                        if (interval.getResult().getValueAsDouble() == null) {
                            interval.getResult().setValue(cleanedVal);
                            interval.getResult().setNote(note);
                        } else if (cleanedVal != null) {
                            interval.getResult().setValue(interval.getResult().getValueAsDouble() + cleanedVal);
                        }
                        lastDiffVal = rawValue;
                        lastDiffTS = curSample.getTimestamp();
                    }
                } else {

                    boolean valueIsQuantity = cleanDataObject.getValueIsQuantity();

                    List<JEVisSample> currentRawSamples = interval.getRawSamples();
                    String note = null;
                    if (interval.getResult().getNote() == null) {
                        int i = intervals.indexOf(interval);
                        if (currentRawSamples.isEmpty() && i > 0) {
                            while (note == null && i > 0) {
                                List<JEVisSample> lastRawSamples = intervals.get(i - 1).getRawSamples();
                                if (!lastRawSamples.isEmpty()) {
                                    note = lastRawSamples.get(lastRawSamples.size() - 1).getNote();
                                }
                                i--;
                            }

                            if (note == null) {
                                note = "";
                            }
                        } else if (!currentRawSamples.isEmpty()) {
                            note = currentRawSamples.get(currentRawSamples.size() - 1).getNote();
                        } else {
                            note = "";
                        }
                    } else {
                        note = interval.getResult().getNote();
                    }

                    if (!note.isEmpty()) note += ",";

                    Double currentValue;
                    if (currentRawSamples != null && !valueIsQuantity) {
                        currentValue = calcAvgSample(currentRawSamples);
                        interval.getResult().setValue(currentValue);

                        int size = currentRawSamples.size();
                        if (size > 1) {
                            note += "avg" + size + ")";
                        } else {
                            note += "avg";
                        }
                    } else if (currentRawSamples != null) {
                        if (interval.getCompare() < 0 && interval.getOutputPeriod().equals(Period.minutes(5))) {
                            double df = 3d;
                            try {
                                df = (double) interval.getInputPeriod().toStandardDuration().getMillis() / (double) interval.getOutputPeriod().toStandardDuration().getMillis();
                            } catch (Exception e) {
                                logger.error("Could not determine periods for div factor", e);
                            }
                            currentValue = calcDiffSample(currentRawSamples, df);
                        } else {
                            currentValue = calcSumSample(currentRawSamples);
                        }
                        interval.getResult().setValue(currentValue);

                        int size = currentRawSamples.size();
                        if (size > 1) {
                            note += "sum" + size + ")";
                        } else {
                            note += "sum)";
                        }
                    } else {
                        //TODO: what to do
                        logger.info("Missing feature");
                    }
                    if (userDataMap.containsKey(interval.getResult().getTimestamp())) {
                        note += "," + USER_VALUE;
                    }
                    interval.getResult().setNote(note);
                }
                lastInterval = interval;
            }
        }

        logger.debug("{} finished in {}", this.getClass().getSimpleName(), new Period(benchStart, new DateTime()).toString(PeriodFormat.wordBased(I18n.getInstance().getLocale())));
    }

    private Double calcAvgSample(List<JEVisSample> currentRawSamples) {
        if (currentRawSamples.size() > 0) {
            Double value = 0.0;
            for (JEVisSample sample : currentRawSamples) {
                try {
                    Double valueAsDouble = sample.getValueAsDouble();
                    value += valueAsDouble;
                } catch (JEVisException ex) {
                    logger.error(ex);
                }
            }
            return value / currentRawSamples.size();
        } else return null; /* a mean of no values is no value */
    }

    private Double calcSumSample(List<JEVisSample> currentRawSamples) {
        Double value = 0.0;
        for (JEVisSample sample : currentRawSamples) {
            try {
                Double valueAsDouble = sample.getValueAsDouble();
                value += valueAsDouble;
            } catch (JEVisException ex) {
                logger.error(ex);
            }
        }
        return value;
    }

    private Double calcDiffSample(List<JEVisSample> currentRawSamples, double df) {
        Double value = 0.0;
        for (JEVisSample sample : currentRawSamples) {
            try {
                Double valueAsDouble = sample.getValueAsDouble();
                value = valueAsDouble / df;
            } catch (JEVisException ex) {
                logger.error(ex);
            }
        }
        return value;
    }
}
