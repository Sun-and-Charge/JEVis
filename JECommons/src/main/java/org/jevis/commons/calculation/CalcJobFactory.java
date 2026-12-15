/**
 * Copyright (C) JEVis contributors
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
package org.jevis.commons.calculation;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.database.SampleHandler;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.jevis.commons.datetime.PeriodArithmetic;
import org.jevis.commons.datetime.PeriodHelper;
import org.jevis.commons.object.plugin.TargetHelper;
import org.joda.time.DateTime;
import org.joda.time.Interval;
import org.joda.time.Period;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.jevis.commons.calculation.CalcInputType.ASYNC;
import static org.jevis.commons.calculation.CalcInputType.PERIODIC;

/**
 * Factory that creates {@link CalcJob} instances from JEVis Calculation objects.
 * <p>
 * Three overloads are provided:
 * <ul>
 *   <li>{@link #getCurrentCalcJob} — normal service mode; derives the start time from the
 *       last output sample and iterates forward.</li>
 *   <li>{@link #getCalcJobForTimeFrame(SampleHandler, JEVisDataSource, JEVisObject, DateTime, DateTime, Boolean)}
 *       — explicit time window with an absolute-aggregation flag.</li>
 *   <li>{@link #getCalcJobForTimeFrame(SampleHandler, JEVisDataSource, JEVisObject, DateTime, DateTime, AggregationPeriod)}
 *       — explicit time window with a named aggregation period.</li>
 * </ul>
 * Note: {@link #lastEndTime} is stateful — a single factory instance should not be reused
 * across independent jobs unless that carry-over behaviour is desired.
 */
public class CalcJobFactory {

    private static final Logger logger = LogManager.getLogger(CalcJobFactory.class);
    private final CalcJob calcJob;
    private List<JEVisObject> calcInputObjects = new ArrayList<>();
    private DateTime lastEndTime;
    private boolean lastFetchTruncated;
    private Period periodicInputPeriod;

    public CalcJobFactory() {
        this.calcJob = new CalcJob();
    }

    /**
     * @return true if the most recent {@link #getCurrentCalcJob} call had to clamp its input
     * fetch window at the 10,000-period safety limit, meaning genuine backlog remains beyond
     * what was just fetched and another pass is worthwhile.
     */
    public boolean isLastFetchTruncated() {
        return lastFetchTruncated;
    }

    public CalcJob getCalcJobForTimeFrame(SampleHandler sampleHandler, JEVisDataSource ds, JEVisObject jevisObject,
                                          DateTime startTime, DateTime endTime, AggregationPeriod aggregationPeriod) {
        return getCalcJobForTimeFrame(sampleHandler, ds, jevisObject, startTime, endTime, AggregationInterval.of(aggregationPeriod));
    }

    /** as above with a fixed step or a free interval (item 04 B) */
    public CalcJob getCalcJobForTimeFrame(SampleHandler sampleHandler, JEVisDataSource ds, JEVisObject jevisObject,
                                          DateTime startTime, DateTime endTime, AggregationInterval aggregationPeriod) {
        this.calcInputObjects.clear();
        calcJob.getCalcInputObjects().clear();
        calcJob.getOutputs().clear();

        logger.info("-------------------------------------------");
        long calcObjID = jevisObject.getID();
        logger.info("Create calc job for object with JEVis id {}", calcObjID);

        String expression = sampleHandler.getLastSample(jevisObject, Calculation.EXPRESSION.getName(), "");
        if (expression == null || expression.equals("")) {
            throw new RuntimeException("No expression");
        }

        List<JEVisAttribute> outputAttributes = getAllOutputAttributes(jevisObject);
        if (outputAttributes.isEmpty()) {
            throw new RuntimeException("No output target");
        }

        logger.debug("start time is: {}, end time ist: {}", startTime, endTime);

        List<CalcInputObject> calcInputObjects = getInputDataObjects(jevisObject, ds, startTime, endTime, aggregationPeriod);
        if (calcInputObjects.isEmpty()) {
            throw new RuntimeException("No input objects");
        }

        logger.debug("{} inputs found", calcInputObjects.size());
        Double staticValue = null;
        Double allZeroValue = null;
        try {
            staticValue = sampleHandler.getLastSample(jevisObject, Calculation.STATIC_VALUE.getName(), 0.0);
            JEVisAttribute allZeroValueAtt = jevisObject.getAttribute(Calculation.ALL_ZERO_VALUE.getName());
            if (allZeroValueAtt.hasSample())
                allZeroValue = allZeroValueAtt.getLatestSample().getValueAsDouble();
        } catch (Exception e) {
            logger.error(e);
        }

        calcJob.setCalcInputObjects(calcInputObjects);
        calcJob.setExpression(expression);
        calcJob.setOutputAttributes(outputAttributes);
        calcJob.setCalcObjID(calcObjID);
        calcJob.setStaticValue(staticValue);
        calcJob.setAllZeroValue(allZeroValue);
        calcJob.setPeriod(periodicInputPeriod);
        calcJob.setNonPeriodicQuantitiesPerPeriod(true);

        return calcJob;
    }

    public CalcJob getCalcJobForTimeFrame(SampleHandler sampleHandler, JEVisDataSource ds, JEVisObject jevisObject,
                                          DateTime startTime, DateTime endTime, Boolean absolute) {
        this.calcInputObjects.clear();
        calcJob.getCalcInputObjects().clear();
        calcJob.getOutputs().clear();

        logger.info("-------------------------------------------");
        long calcObjID = jevisObject.getID();
        logger.info("Create calc job for object with jevis id {}", calcObjID);

        String expression = sampleHandler.getLastSample(jevisObject, Calculation.EXPRESSION.getName(), "");
        if (expression == null || expression.equals("")) {
            throw new RuntimeException("No expression");
        }

        List<JEVisAttribute> outputAttributes = getAllOutputAttributes(jevisObject);
        if (outputAttributes.isEmpty()) {
            throw new RuntimeException("No output target");
        }

        logger.debug("start time is: {}, end time is: {}", startTime, endTime);

        List<CalcInputObject> calcInputObjects = getInputDataObjects(jevisObject, ds, startTime, endTime, absolute);
        if (calcInputObjects.isEmpty()) {
            throw new RuntimeException("No input objects");
        }

        logger.debug("{} inputs found", calcInputObjects.size());
        Double staticValue = null;
        Double allZeroValue = null;
        try {
            staticValue = sampleHandler.getLastSample(jevisObject, Calculation.STATIC_VALUE.getName(), 0.0);
            JEVisAttribute allZeroValueAtt = jevisObject.getAttribute(Calculation.ALL_ZERO_VALUE.getName());
            if (allZeroValueAtt.hasSample())
                allZeroValue = allZeroValueAtt.getLatestSample().getValueAsDouble();
        } catch (Exception e) {
            logger.error("Failed to read calc configuration for {}: {}", calcObjID, e.getMessage(), e);
        }

        calcJob.setCalcInputObjects(calcInputObjects);
        calcJob.setExpression(expression);
        calcJob.setOutputAttributes(outputAttributes);
        calcJob.setCalcObjID(calcObjID);
        calcJob.setStaticValue(staticValue);
        calcJob.setAllZeroValue(allZeroValue);
        calcJob.setNonPeriodicQuantitiesPerPeriod(false);

        return calcJob;
    }

    public CalcJob getCurrentCalcJob(SampleHandler sampleHandler, JEVisDataSource ds, JEVisObject jevisObject) {
        this.calcInputObjects.clear();
        calcJob.getCalcInputObjects().clear();
        calcJob.getOutputs().clear();

        logger.info("-------------------------------------------");
        long calcObjID = jevisObject.getID();
        logger.info("Create calc job for object with jevis id {}", calcObjID);

        String expression = sampleHandler.getLastSample(jevisObject, Calculation.EXPRESSION.getName(), "");
        if (expression == null || expression.isEmpty()) {
            throw new RuntimeException("No expression");
        }

        List<JEVisAttribute> outputAttributes = getAllOutputAttributes(jevisObject);
        if (outputAttributes.isEmpty()) {
            throw new RuntimeException("No output target");
        }

        DateTime startTime;
        if (lastEndTime == null) {
            startTime = getStartTimeFromOutputs(ds, outputAttributes, getCalcInputObjects(jevisObject));
            /* the last period is always calculated again, e.g. for async values that arrived after it (#2310) */
            if (!startTime.equals(new DateTime(0))) {
                JEVisObject object = outputAttributes.get(0).getObject();
                Period period = CleanDataObject.getPeriodForDate(object, startTime);
                int reprocessingPeriods = getReprocessingPeriods(sampleHandler, jevisObject);
                startTime = startTime.minus(period.multipliedBy(reprocessingPeriods));
            }

        } else startTime = lastEndTime;
        logger.debug("start time is: {}", startTime);

        List<CalcInputObject> calcInputObjects = getInputDataObjects(jevisObject, startTime, ds);
        if (calcInputObjects.isEmpty()) {
            throw new RuntimeException("No input objects");
        }

        logger.debug("{} inputs found", calcInputObjects.size());

        try {
            String normalizedExpr = CalcExpressions.normalize(expression);
            /* syntax check only: evaluating with dummy values fails on valid formulas, e.g. a/(b-c) with b = c */
            CalcExpressions.create(normalizedExpr).toRPN();
        } catch (com.udojava.evalex.Expression.ExpressionException e) {
            throw new RuntimeException("Invalid calculation expression: " + expression, e);
        }

        Double staticValue = null;
        Double allZeroValue = null;
        try {
            staticValue = sampleHandler.getLastSample(jevisObject, Calculation.STATIC_VALUE.getName(), 0.0);
            JEVisAttribute allZeroValueAtt = jevisObject.getAttribute(Calculation.ALL_ZERO_VALUE.getName());
            if (allZeroValueAtt.hasSample())
                allZeroValue = allZeroValueAtt.getLatestSample().getValueAsDouble();
        } catch (Exception e) {
            throw new RuntimeException("Error reading other attributes.", e);
        }

        calcJob.setCalcInputObjects(calcInputObjects);
        calcJob.setExpression(expression);
        calcJob.setOutputAttributes(outputAttributes);
        calcJob.setCalcObjID(calcObjID);
        calcJob.setStaticValue(staticValue);
        calcJob.setAllZeroValue(allZeroValue);
        calcJob.setNonPeriodicQuantitiesPerPeriod(false);

        return calcJob;
    }

    private List<JEVisAttribute> getAllOutputAttributes(JEVisObject jevisObject) {
        List<JEVisAttribute> outputAttributes = new ArrayList<>();
        try {
            JEVisClass outputClass = jevisObject.getDataSource().getJEVisClass(Calculation.OUTPUT_DATA.getName());
            List<JEVisObject> outputs = jevisObject.getChildren(outputClass, false);
            for (JEVisObject output : outputs) {
                JEVisAttribute targetAttr = output.getAttribute(Calculation.OUTPUT_DATA.getName());
                TargetHelper targetHelper = new TargetHelper(output.getDataSource(), targetAttr);
                if (!targetHelper.getAttribute().isEmpty()) {
                    JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);
                    if (valueAttribute == null) {
                        logger.error("Cant find output for id {}, using fallback 'Value' Attribute ", output.getID());
                        outputAttributes.add(targetHelper.getObject().get(0).getAttribute("Value"));
                    } else {
                        outputAttributes.add(valueAttribute);
                    }
                } else {
                    logger.error("No output configure for id {}", output.getID());
                }

            }
        } catch (Exception ex) {
            logger.fatal(ex);
        }
        return outputAttributes;
    }

    private DateTime getStartTimeFromOutputs(JEVisDataSource ds, List<JEVisAttribute> outputAttributes, List<JEVisObject> inputDataObjects) {
        DateTime startTime = null;
        final DateTime ultimateStart = new DateTime(0);
        for (JEVisAttribute valueAttribute : outputAttributes) {
            //if a attribute is without date -> start whole calculation
            DateTime ts = null;
            try {
                if (valueAttribute.hasSample()) {
                    ds.reloadAttribute(valueAttribute);
                    JEVisSample smp = valueAttribute.getLatestSample();

                    if (startTime == null && smp != null) {
                        Period period = CleanDataObject.getPeriodForDate(valueAttribute.getObject(), smp.getTimestamp());
                        ts = smp.getTimestamp().plus(period);
                    }

                    if (ts != null && !ts.equals(ultimateStart)) {
                        startTime = ts;
                    }
                }

                if (startTime == null) {
                    startTime = ultimateStart;
                    break;
                }
            } catch (Exception e) {
                logger.error(e);
            }
        }
        DateTime startTimeFromInputs = ultimateStart;

        for (JEVisObject obj : inputDataObjects) {
            JEVisAttribute targetAttr = null;
            try {
                ds.reloadAttribute(obj);
            } catch (Exception e) {
                logger.error("Could not reload attributes for object {}:{}", obj.getName(), obj.getID(), e);
            }

            try {
                JEVisAttribute attribute = obj.getAttribute(Calculation.INPUT_TYPE.getName());
                if (attribute != null) {
                    JEVisSample latestSample = attribute.getLatestSample();
                    if (latestSample != null && latestSample.getValueAsString().equals(ASYNC.toString())) {
                        continue;
                    }
                }

                targetAttr = obj.getAttribute(Calculation.INPUT_DATA.getName());
                TargetHelper targetHelper = new TargetHelper(ds, targetAttr);
                JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);
                ds.reloadAttribute(valueAttribute.getObject());
                if (startTimeFromInputs.isBefore(valueAttribute.getTimestampOfFirstSample())) {
                    DateTime timestampOfFirstSample = valueAttribute.getTimestampOfFirstSample();
                    if (timestampOfFirstSample != null) {
                        startTimeFromInputs = timestampOfFirstSample;
                    }
                }
            } catch (JEVisException e) {
                logger.error(e);
            }

            /**
             * check needed for empty data rows
             */

            if (startTime == null)
                throw new IllegalStateException("Could not determine start time — no output samples found");
            if (startTime.equals(ultimateStart)) {
                if (!startTimeFromInputs.equals(ultimateStart))
                    startTime = startTimeFromInputs;
            }

            /**
             * check needed for gaps in data
             */

            if (startTimeFromInputs.isAfter(startTime)) startTime = startTimeFromInputs;
        }


        if (startTime == null) {
            throw new IllegalStateException("Cant calculate a start date");
        }
        return startTime;
    }

    private List<JEVisObject> getCalcInputObjects(JEVisObject calcObject) {
        if (calcInputObjects == null || calcInputObjects.isEmpty()) {
            try {
                JEVisClass inputClass = calcObject.getDataSource().getJEVisClass(Calculation.INPUT.getName());
                calcInputObjects = calcObject.getChildren(inputClass, false);
            } catch (JEVisException e) {
                calcInputObjects = new ArrayList<>();
            }
        }
        return calcInputObjects;
    }

    private List<CalcInputObject> getInputDataObjects(JEVisObject jevisObject, DateTime startTime, JEVisDataSource ds) {
        lastFetchTruncated = false;
        periodicInputPeriod = null;
        List<CalcInputObject> calcObjects = new ArrayList<>();
        Interval fromTo = null;
        DateTime endTime = new DateTime(2050, 12, 31, 23, 59, 59, 999);
        boolean allAsync = true;
        DateTime lastAsyncTS = endTime;

        List<JEVisObject> calcInputObjects = getCalcInputObjects(jevisObject);
        for (JEVisObject child : calcInputObjects) {
            try {
                JEVisAttribute attribute = child.getAttribute(Calculation.INPUT_TYPE.getName());
                String inputTypeString = attribute.getLatestSample().getValueAsString();
                CalcInputType inputType = CalcInputType.valueOf(inputTypeString);
                if (inputType.equals(PERIODIC)) {
                    JEVisAttribute targetAttr = child.getAttribute(Calculation.INPUT_DATA.getName());
                    TargetHelper targetHelper = new TargetHelper(ds, targetAttr);
                    JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);
                    if (valueAttribute != null) {
                        JEVisSample latestSample = valueAttribute.getLatestSample();
                        if (latestSample != null) {
                            DateTime latestTimeStamp = latestSample.getTimestamp();
                            if (latestTimeStamp.isBefore(endTime)) {
                                endTime = latestTimeStamp;
                            }
                            if (periodicInputPeriod == null) {
                                AggregationPeriod inputAggregation = getInputAggregation(child);
                                periodicInputPeriod = inputAggregation != AggregationPeriod.NONE
                                        ? AggregationPeriod.getJodaPeriod(inputAggregation)
                                        : CleanDataObject.getPeriodForDate(valueAttribute.getObject(), latestTimeStamp);
                            }
                        } else {
                            throw new RuntimeException("Cant find valid latest sample for input data with id " + child.getID());
                        }
                    } else {
                        throw new RuntimeException("Cant find valid attribute for input data with id " + child.getID());
                    }
                } else if (inputType.equals(ASYNC)) {
                    JEVisAttribute targetAttr = child.getAttribute(Calculation.INPUT_DATA.getName());
                    TargetHelper targetHelper = new TargetHelper(ds, targetAttr);
                    JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);
                    if (valueAttribute != null) {
                        JEVisSample latestSample = valueAttribute.getLatestSample();
                        if (latestSample != null) {
                            DateTime latestTimeStamp = latestSample.getTimestamp();
                            if (latestTimeStamp.isBefore(lastAsyncTS)) {
                                lastAsyncTS = latestTimeStamp;
                            }
                        } else {
                            throw new RuntimeException("Cant find valid latest sample for input data with id " + child.getID());
                        }
                    } else {
                        throw new RuntimeException("Cant find valid attribute for input data with id " + child.getID());
                    }
                }

                if (inputType != ASYNC) {
                    allAsync = false;
                }

            } catch (Exception e) {
                /* keep the reason (no target, target not found, no samples, ...) in the log */
                throw new RuntimeException("Cant find valid values for input data with id " + child.getID()
                        + ": " + e.getMessage(), e);
            }
        }


        for (JEVisObject child : calcInputObjects) {
            try {
                JEVisAttribute targetAttr = child.getAttribute(Calculation.INPUT_DATA.getName());
                TargetHelper targetHelper = new TargetHelper(ds, targetAttr);
                JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);

                if (fromTo == null && (startTime.isBefore(endTime) || startTime.equals(endTime))) {
                    fromTo = new Interval(startTime, endTime);
                } else {
                    continue;
                }

                Period period = CleanDataObject.getPeriodForDate(valueAttribute.getObject(), startTime);

                if (period.equals(Period.ZERO) || PeriodArithmetic.periodsInAnInterval(fromTo, period) < 10000) {

                    /**
                     * is this minus really necessary? do tests...
                     * disabled for  now, concrete testing for aggregated values is needed
                     */
//                        endTime = new DateTime().minus(valueAttribute.getInputSampleRate());
//                        endTime = new DateTime();
                } else {
                    DateTime limitedMaxDate = startTime;
                    int i = 0;
                    while (i < 10000 && (limitedMaxDate.isBefore(endTime) || limitedMaxDate.equals(endTime))) {
                        limitedMaxDate = PeriodHelper.addPeriodToDate(limitedMaxDate, period);
                        i++;
                    }

                    if (!limitedMaxDate.equals(startTime)) {
                        endTime = limitedMaxDate;
                        lastFetchTruncated = true;
                        logger.info("Set Limited max date: {} for {}:{}", limitedMaxDate, child.getName(), child.getID());
                    }
                }
            } catch (JEVisException e) {
                logger.error("Error determining process limit on {}:{}", child.getName(), child.getID(), e);
                throw new RuntimeException("Error determining process limit on " + child.getName() + ":" + child.getID() + " " + e);
            }
        }

        lastEndTime = endTime;

        for (JEVisObject child : calcInputObjects) {
            try {
                JEVisAttribute targetAttr = child.getAttribute(Calculation.INPUT_DATA.getName());

                TargetHelper targetHelper = new TargetHelper(ds, targetAttr);
                JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);

                String identifier = child.getAttribute(Calculation.IDENTIFIER.getName()).getLatestSample().getValueAsString();
                String inputTypeString = child.getAttribute(Calculation.INPUT_TYPE.getName()).getLatestSample().getValueAsString();
                CalcInputType inputType = CalcInputType.valueOf(inputTypeString);

                CalcInputObject calcObject = new CalcInputObject(identifier, inputType, valueAttribute);
                AggregationPeriod inputAggregation = getInputAggregation(child);
                if (inputAggregation != AggregationPeriod.NONE && (inputType == PERIODIC || inputType == ASYNC)) {
                    /* aggregation per input (#2033); the last, possibly incomplete period is calculated again in the next run */
                    /* aligned in the zone the input is aggregated in (site zone): days start at local midnight, not at 00:00 UTC
                       (outputs were stamped at 01:00 local and the clean data of a daily output stayed 0, 2026-12-15) */
                    calcObject.buildSamplesFromInputType(valueAttribute, inputType,
                            alignToAggregationStart(startTime.withZone(calcObject.getDateTimeZone()), inputAggregation), allAsync ? lastAsyncTS : endTime, inputAggregation);
                } else if (allAsync) {
                    calcObject.buildSamplesFromInputType(valueAttribute, inputType, startTime, lastAsyncTS);
                } else if (inputType == ASYNC) {
                    /* async values are assigned to the period of the periodic inputs they fall into (#2310) */
                    DateTime asyncEnd = endTime;
                    if (periodicInputPeriod != null && !periodicInputPeriod.equals(Period.ZERO)) {
                        asyncEnd = PeriodHelper.addPeriodToDate(endTime, periodicInputPeriod).minusMillis(1);
                    }
                    calcObject.buildSamplesFromInputType(valueAttribute, inputType, startTime, asyncEnd);
                    if (!calcObject.isQuantity()) {
                        calcObject.addLastSampleBefore(startTime);
                    }
                } else {
                    calcObject.buildSamplesFromInputType(valueAttribute, inputType, startTime, endTime);
                }
                logger.info("Got {} samples for id {}", calcObject.getSamples().size(), calcObject.getIdentifier());
                calcObjects.add(calcObject);
            } catch (Exception e) {
                logger.error("Error getting samples for {}:{}", child.getName(), child.getID(), e);
                throw new RuntimeException("Error getting samples for " + child.getName() + ":" + child.getID() + " " + e);
            }
        }


        if (allAsync) {
            List<DateTime> allDates = new ArrayList<>();
            calcObjects.forEach(calcInputObject -> calcInputObject.getSamples().forEach(jeVisSample -> {
                try {
                    if (!allDates.contains(jeVisSample.getTimestamp())) {
                        allDates.add(jeVisSample.getTimestamp());
                    }
                } catch (JEVisException e) {
                    logger.error("Could not get Date for {} of sample {}", calcInputObject.getIdentifier(), jeVisSample, e);
                }
            }));

            calcObjects.forEach(calcInputObject -> {
                Map<DateTime, JEVisSample> map = new HashMap<>();
                JEVisAttribute attribute = null;
                for (JEVisSample jeVisSample : calcInputObject.getSamples()) {
                    try {
                        map.put(jeVisSample.getTimestamp(), jeVisSample);
                        if (attribute == null) {
                            attribute = jeVisSample.getAttribute();
                        }
                    } catch (JEVisException e) {
                        logger.error("", e);
                    }
                }

                for (DateTime dateTime : allDates) {
                    if (!map.containsKey(dateTime)) {
                        VirtualSample sample = new VirtualSample(dateTime, 0.0);
                        sample.setAttribute(attribute);
                        calcInputObject.getSamples().add(sample);
                    }
                }
            });
        }

        return calcObjects;
    }

    private List<CalcInputObject> getInputDataObjects(JEVisObject jevisObject, JEVisDataSource ds, DateTime startTime, DateTime endTime, AggregationInterval aggregationPeriod) {
        List<CalcInputObject> calcObjects = new ArrayList<>();

        try {
            for (JEVisObject child : getCalcInputObjects(jevisObject)) { //Todo differentiate based on input type
                JEVisAttribute targetAttr = child.getAttribute(Calculation.INPUT_DATA.getName());
                TargetHelper targetHelper = new TargetHelper(ds, targetAttr);
                JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);

                String identifier = child.getAttribute(Calculation.IDENTIFIER.getName()).getLatestSample().getValueAsString();
                String inputTypeString = child.getAttribute(Calculation.INPUT_TYPE.getName()).getLatestSample().getValueAsString();
                CalcInputType inputType = CalcInputType.valueOf(inputTypeString);

                CalcInputObject calcInputObject = new CalcInputObject(identifier, inputType, valueAttribute);
                calcInputObject.buildSamplesFromInputType(valueAttribute, inputType, startTime, endTime, aggregationPeriod);
                logger.info("Got {} samples for id {}", calcInputObject.getSamples().size(), calcInputObject.getIdentifier());
                calcObjects.add(calcInputObject);
            }
        } catch (Exception ex) {
            logger.fatal(ex);
        }
        return calcObjects;
    }


    private List<CalcInputObject> getInputDataObjects(JEVisObject jevisObject, JEVisDataSource ds, DateTime startTime, DateTime endTime, Boolean absolute) {
        List<CalcInputObject> calcObjects = new ArrayList<>();

        try {
            /**
             * find the combined end interval
             * hotfix to calculate inputs with different time range
             * Discussion: we handle the error here or do we throw an error and the caller has to take care of this?
             */
            List<JEVisObject> inputObjectList = getCalcInputObjects(jevisObject);
//            List<DateTime> lastSampleList = new ArrayList<>();
//            DateTime combinedEndTime = startTime;
//            for (JEVisObject child : inputObjectList) {
//                JEVisAttribute targetAttr = child.getAttribute(Calculation.INPUT_DATA.getName());
//                TargetHelper targetHelper = new TargetHelper(ds, targetAttr);
//                JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);
//                if (valueAttribute != null && valueAttribute.hasSample()) {
//                    lastSampleList.add(valueAttribute.getTimestampFromLastSample());
//                }
//            }
//            for (DateTime ts : lastSampleList) {
//                if (ts.isBefore(combinedEndTime) && ts.isAfter(startTime)) {
//                    combinedEndTime = ts;
//                }
//            }


            for (JEVisObject child : inputObjectList) { //Todo differenciate based on input type
                JEVisAttribute targetAttr = child.getAttribute(Calculation.INPUT_DATA.getName());
                TargetHelper targetHelper = new TargetHelper(ds, targetAttr);
                JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);

                String identifier = child.getAttribute(Calculation.IDENTIFIER.getName()).getLatestSample().getValueAsString();
                String inputTypeString = child.getAttribute(Calculation.INPUT_TYPE.getName()).getLatestSample().getValueAsString();
                CalcInputType inputType = CalcInputType.valueOf(inputTypeString);

                CalcInputObject calcInputObject = new CalcInputObject(identifier, inputType, valueAttribute);
                calcInputObject.buildSamplesFromInputType(valueAttribute, inputType, startTime, endTime, absolute);
                logger.info("Got samples for id {}", calcInputObject.getIdentifier());
                calcObjects.add(calcInputObject);
            }
        } catch (JEVisException ex) {
            logger.fatal(ex);
        }
        return calcObjects;
    }


    /**
     * Number of periods to step back from the last output sample before resuming, so retroactive
     * upstream corrections landing up to N periods in the past get picked up automatically.
     * Defaults to 1 (today's behavior: only the last output period is redone).
     */
    /**
     * Start of the aggregation period that contains {@code date}, so that the aggregated value of the period in which
     * the calculation starts is included (its timestamp is the start of the period).
     */
    static DateTime alignToAggregationStart(DateTime date, AggregationPeriod aggregationPeriod) {
        switch (aggregationPeriod) {
            case MINUTELY:
                return date.minuteOfHour().roundFloorCopy();
            case QUARTER_HOURLY:
                DateTime hour = date.hourOfDay().roundFloorCopy();
                return hour.plusMinutes((date.getMinuteOfHour() / 15) * 15);
            case HOURLY:
                return date.hourOfDay().roundFloorCopy();
            case DAILY:
                return date.withTimeAtStartOfDay();
            case WEEKLY:
                return date.withDayOfWeek(1).withTimeAtStartOfDay();
            case MONTHLY:
                return date.withDayOfMonth(1).withTimeAtStartOfDay();
            case QUARTERLY:
                return date.withDayOfMonth(1).withMonthOfYear(((date.getMonthOfYear() - 1) / 3) * 3 + 1).withTimeAtStartOfDay();
            case YEARLY:
                return date.withDayOfYear(1).withTimeAtStartOfDay();
            default:
                return date;
        }
    }

    private AggregationPeriod getInputAggregation(JEVisObject input) {
        try {
            JEVisAttribute attribute = input.getAttribute(Calculation.INPUT_AGGREGATION.getName());
            if (attribute != null && attribute.hasSample()) {
                String value = attribute.getLatestSample().getValueAsString();
                if (value != null && !value.trim().isEmpty()) {
                    return AggregationPeriod.valueOf(value.trim());
                }
            }
        } catch (Exception e) {
            logger.warn("Could not read aggregation of input {}:{}", input.getName(), input.getID(), e);
        }
        return AggregationPeriod.NONE;
    }

    private int getReprocessingPeriods(SampleHandler sampleHandler, JEVisObject jevisObject) {
        Long reprocessingPeriods = sampleHandler.getLastSample(jevisObject, Calculation.REPROCESSING_PERIODS.getName(), 1L);
        return Math.max(1, reprocessingPeriods.intValue());
    }

    /**
     * Resolves which JEVis objects this Calculation writes to and reads from, without building a
     * full {@link CalcJob}. Used by callers (e.g. {@code CalcLauncher}) to build a producer/consumer
     * graph across all enabled Calculations, so same-cycle chains can be executed in dependency
     * order instead of arbitrary/parallel order.
     */
    public CalcDependencyInfo resolveDependencyInfo(JEVisObject jevisObject, JEVisDataSource ds) {
        List<Long> outputObjectIds = new ArrayList<>();
        for (JEVisAttribute attribute : getAllOutputAttributes(jevisObject)) {
            try {
                outputObjectIds.add(attribute.getObject().getID());
            } catch (Exception e) {
                logger.error("Could not resolve output object for dependency graph, calc id {}", jevisObject.getID(), e);
            }
        }

        List<Long> inputObjectIds = new ArrayList<>();
        for (JEVisObject inputChild : getCalcInputObjects(jevisObject)) {
            try {
                JEVisAttribute targetAttr = inputChild.getAttribute(Calculation.INPUT_DATA.getName());
                TargetHelper targetHelper = new TargetHelper(ds, targetAttr);
                if (!targetHelper.getAttribute().isEmpty()) {
                    JEVisAttribute valueAttribute = targetHelper.getAttribute().get(0);
                    if (valueAttribute != null) {
                        inputObjectIds.add(valueAttribute.getObject().getID());
                    }
                }
            } catch (Exception e) {
                logger.error("Could not resolve input target for dependency graph, calc id {}, input id {}", jevisObject.getID(), inputChild.getID(), e);
            }
        }

        return new CalcDependencyInfo(jevisObject.getID(), outputObjectIds, inputObjectIds);
    }

    public enum Calculation {

        CLASS("Calculation"),
        EXPRESSION("Expression"),
        ENABLED("Enabled"),
        INPUT("Input"),
        INPUT_DATA("Input Data"),
        OUTPUT_DATA("Output"),
        IDENTIFIER("Identifier"),
        INPUT_TYPE("Input Data Type"),
        STATIC_VALUE("Static Value"),
        ALL_ZERO_VALUE("All Zero Value"),
        REPROCESSING_PERIODS("Reprocessing Periods"),
        INPUT_AGGREGATION("Aggregation Period");

        private final String name;

        Calculation(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

    }

    /**
     * Producer/consumer resolution for one Calculation, used only for dependency graph building.
     */
    public static class CalcDependencyInfo {
        private final long calcObjectId;
        private final List<Long> outputObjectIds;
        private final List<Long> inputObjectIds;

        public CalcDependencyInfo(long calcObjectId, List<Long> outputObjectIds, List<Long> inputObjectIds) {
            this.calcObjectId = calcObjectId;
            this.outputObjectIds = outputObjectIds;
            this.inputObjectIds = inputObjectIds;
        }

        public long getCalcObjectId() {
            return calcObjectId;
        }

        public List<Long> getOutputObjectIds() {
            return outputObjectIds;
        }

        public List<Long> getInputObjectIds() {
            return inputObjectIds;
        }
    }

}
