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
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.classes.JC;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.dataprocessing.VirtualSample;
import org.jevis.commons.unit.ChartUnits.QuantityUnits;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

import static org.jevis.commons.constants.NoteConstants.User.USER_VALUE;
import static org.jevis.commons.utils.CommonMethods.getNextSiteRecursive;

/**
 * Loads and holds the input samples for one variable of a JEVis Calculation object.
 * <p>
 * Three {@code buildSamplesFromInputType} overloads exist for different aggregation modes:
 * <ol>
 *   <li>No aggregation — raw samples in the given time range.</li>
 *   <li>{@link org.jevis.commons.dataprocessing.AggregationPeriod} — server-side aggregation.</li>
 *   <li>{@code Boolean absolute} — sums or averages within the window into a single sample.</li>
 * </ol>
 * If a sibling "User Data" object exists whose name contains the source object's name,
 * user-entered override values replace the raw samples in the loaded range.
 */
public class CalcInputObject {

    private static final Logger logger = LogManager.getLogger(CalcInputObject.class);
    private final String identifier;
    private final JEVisAttribute valueAttribute;
    private final CalcInputType inputType;
    private List<JEVisSample> samples;
    private DateTimeZone dateTimeZone = DateTimeZone.getDefault();
    private Boolean quantity;

    public CalcInputObject(String identifier, CalcInputType inputType, JEVisAttribute valueAttribute) {
        this.identifier = identifier;
        this.inputType = inputType;
        this.valueAttribute = valueAttribute;

        try {
            JEVisClass siteClass = valueAttribute.getObject().getDataSource().getJEVisClass(JC.MonitoredObject.Building.name);
            JEVisObject site = getNextSiteRecursive(valueAttribute.getObject(), siteClass);
            JEVisAttribute zoneAtt = site.getAttribute(JC.MonitoredObject.Building.a_Timezone);
            if (zoneAtt.hasSample()) {
                String zoneStr = zoneAtt.getLatestSample().getValueAsString();
                dateTimeZone = DateTimeZone.forID(zoneStr);
            }
        } catch (Exception e) {
            logger.error("Could not get Site timezone for object {}:{}", valueAttribute.getObject().getName(), valueAttribute.getObject().getID(), e);
        }
    }

    /** the zone the input is aggregated in: the site's time zone, else the default zone */
    public DateTimeZone getDateTimeZone() {
        return dateTimeZone;
    }

    /** for tests: whether the input holds amounts, instead of reading the unit */
    void setQuantity(Boolean quantity) {
        this.quantity = quantity;
    }

    /**
     * @return true if the input has a quantity unit (energy, volume, …) whose values can be summed
     */
    public boolean isQuantity() {
        if (quantity == null) {
            try {
                QuantityUnits qu = new QuantityUnits();
                boolean isQuantity = qu.isQuantityUnit(valueAttribute.getDisplayUnit());
                quantity = qu.isQuantityIfCleanData(valueAttribute, isQuantity);
            } catch (Exception e) {
                logger.error("Could not determine quantity of input {}", identifier, e);
                quantity = true;
            }
        }
        return quantity;
    }

    /**
     * Adds the last sample before {@code startTime} to the samples of an async input, so that a non-quantity value
     * that is still valid at the start of the calculation range is known (upstream issue #2310).
     */
    public void addLastSampleBefore(DateTime startTime) {
        samples = samples == null ? new ArrayList<>() : new ArrayList<>(samples);
        try {
            DateTime first = valueAttribute.getTimestampOfFirstSample();
            if (first == null || !first.isBefore(startTime)) {
                return;
            }
            DateTime end = startTime.minusMillis(1);
            for (Period lookBack : new Period[]{Period.days(1), Period.days(31), Period.days(366), null}) {
                DateTime from = lookBack != null ? startTime.minus(lookBack) : first;
                boolean reachedFirst = !from.isAfter(first);
                List<JEVisSample> before = valueAttribute.getSamples(reachedFirst ? first : from, end);
                if (!before.isEmpty()) {
                    samples.add(0, before.get(before.size() - 1));
                    return;
                }
                if (reachedFirst) {
                    return;
                }
            }
        } catch (Exception e) {
            logger.error("Could not get last sample before {} of input {}", startTime, identifier, e);
        }
    }

    /**
     * The sample of this input that applies at {@code date}, for showing the inputs of a calculation: for a
     * non-periodic or static input the last value at or before the date (the first one if all are later), otherwise
     * the first sample (e.g. the total of the time frame).
     *
     * @return null without samples
     */
    public JEVisSample sampleValidAt(DateTime date) {
        if (samples == null || samples.isEmpty()) return null;
        /* periodic inputs and amounts of the time frame are one total (absolute mode) */
        if (inputType != CalcInputType.NON_PERIODIC && inputType != CalcInputType.STATIC || samples.size() == 1) return samples.get(0);
        JEVisSample valid = null;
        JEVisSample earliest = null;
        for (JEVisSample sample : samples) {
            try {
                DateTime ts = sample.getTimestamp();
                if (earliest == null || ts.isBefore(earliest.getTimestamp())) earliest = sample;
                if (!ts.isAfter(date) && (valid == null || ts.isAfter(valid.getTimestamp()))) valid = sample;
            } catch (Exception e) {
                logger.warn("Could not read sample of input {}", identifier, e);
            }
        }
        return valid != null ? valid : earliest;
    }

    public CalcInputType getInputType() {
        return inputType;
    }

    public JEVisAttribute getValueAttribute() {
        return valueAttribute;
    }

    public String getIdentifier() {
        return identifier;
    }

    public List<JEVisSample> getSamples() {
        return samples;
    }

    public void setSamples(List<JEVisSample> samples) {
        this.samples = samples;
    }


    public void buildSamplesFromInputType(JEVisAttribute valueAttribute, CalcInputType inputType, DateTime startTime, DateTime endTime) {

        List<JEVisSample> returnSamples = new ArrayList<>();
        try {
            valueAttribute.getDataSource().reloadAttribute(valueAttribute);
        } catch (Exception e) {
            logger.error("Could not reload attribute. ", e);
        }

        JEVisObject correspondingUserDataObject = findUserDataObject(valueAttribute);
        boolean foundUserDataObject = correspondingUserDataObject != null;

        switch (inputType) {
            case ASYNC:
            case PERIODIC:
                //todo try to make it better for incomplete periods (aggregation)
                returnSamples = valueAttribute.getSamples(startTime, endTime);

                if (foundUserDataObject) {
                    returnSamples = getUserData(startTime, endTime, correspondingUserDataObject, returnSamples);
                }

                break;
            case STATIC:
                JEVisSample constant = valueAttribute.getLatestSample();
                if (constant != null) {
                    returnSamples.add(constant);
                } else {
                    throw new IllegalArgumentException("Constant with id " + valueAttribute.getObject().getID() + " has no value");
                }
                break;
            case NON_PERIODIC:
                returnSamples = valueAttribute.getAllSamples();

                if (foundUserDataObject) {
                    returnSamples = getUserData(startTime, endTime, correspondingUserDataObject, returnSamples);
                }

                break;
        }

        this.samples = returnSamples;

    }

    public void buildSamplesFromInputType(JEVisAttribute valueAttribute, CalcInputType inputType, DateTime startTime, DateTime endTime, AggregationPeriod aggregationPeriod) {
        buildSamplesFromInputType(valueAttribute, inputType, startTime, endTime, AggregationInterval.of(aggregationPeriod));
    }

    /** as above with a fixed step or a free interval (item 04 B); all inputs use the same grid */
    public void buildSamplesFromInputType(JEVisAttribute valueAttribute, CalcInputType inputType, DateTime startTime, DateTime endTime, AggregationInterval aggregationPeriod) {

        List<JEVisSample> returnSamples = new ArrayList<>();
        try {
            valueAttribute.getDataSource().reloadAttribute(valueAttribute);
        } catch (Exception e) {
            logger.error("Could not reload attribute. ", e);
        }

        JEVisObject correspondingUserDataObject = findUserDataObject(valueAttribute);
        boolean foundUserDataObject = correspondingUserDataObject != null;

        switch (inputType) {
            case ASYNC:
            case PERIODIC:
                returnSamples = valueAttribute.getSamples(startTime, endTime, true, aggregationPeriod.toString(), ManipulationMode.NONE.toString(), dateTimeZone.getID());

                if (foundUserDataObject) {
                    returnSamples = getUserData(startTime, endTime, correspondingUserDataObject, returnSamples);
                }

                break;
            case STATIC:
                JEVisSample constant = valueAttribute.getLatestSample();
                if (constant != null) {
                    returnSamples.add(constant);
                } else {
                    throw new IllegalArgumentException("Constant with id " + valueAttribute.getObject().getID() + " has no value");
                }
                break;
            case NON_PERIODIC:
                returnSamples = valueAttribute.getAllSamples();

                if (foundUserDataObject) {
                    returnSamples = getUserData(startTime, endTime, correspondingUserDataObject, returnSamples);
                }

                break;
        }

        this.samples = returnSamples;

    }

    public void buildSamplesFromInputType(JEVisAttribute valueAttribute, CalcInputType inputType, DateTime startTime, DateTime endTime, Boolean absolute) {

        List<JEVisSample> returnSamples = new ArrayList<>();
        try {
            valueAttribute.getDataSource().reloadAttribute(valueAttribute);
        } catch (Exception e) {
            logger.error("Could not reload attribute. ", e);
        }

        JEVisObject correspondingUserDataObject = findUserDataObject(valueAttribute);
        boolean foundUserDataObject = correspondingUserDataObject != null;

        switch (inputType) {
            case ASYNC:
            case PERIODIC:
                try {
                    QuantityUnits qu = new QuantityUnits();
                    List<JEVisSample> tempList = valueAttribute.getSamples(startTime, endTime, true, AggregationPeriod.NONE.toString(), ManipulationMode.NONE.toString(), dateTimeZone.getID());

                    if (!tempList.isEmpty()) {

                        if (foundUserDataObject) {
                            tempList = getUserData(startTime, endTime, correspondingUserDataObject, tempList);
                        }

                        boolean isQuantity = qu.isQuantityUnit(valueAttribute.getDisplayUnit());
                        isQuantity = qu.isQuantityIfCleanData(valueAttribute, isQuantity);

                        double sum = 0.0;
                        for (JEVisSample sample : tempList) {
                            sum += sample.getValueAsDouble();
                        }
                        if (!isQuantity) {
                            sum = sum / tempList.size();
                        }
                        VirtualSample virtualSample = new VirtualSample(startTime, sum);
                        virtualSample.setNote("");
                        returnSamples.add(virtualSample);
                    }
                } catch (Exception e) {
                    logger.error("Could not generate samples: ", e);
                }
                break;
            case STATIC:
                JEVisSample constant = valueAttribute.getLatestSample();
                if (constant != null) {
                    returnSamples.add(constant);
                } else {
                    throw new IllegalArgumentException("Constant with id " + valueAttribute.getObject().getID() + " has no value");
                }
                break;
            case NON_PERIODIC:
                returnSamples = valueAttribute.getAllSamples();

                if (foundUserDataObject) {
                    returnSamples = getUserData(startTime, endTime, correspondingUserDataObject, returnSamples);
                }
                if (isQuantity()) {
                    /* amounts: the total of the values in the time frame, like a periodic quantity (2026-11-27) */
                    returnSamples = Collections.singletonList(sumIn(returnSamples, startTime, endTime));
                }

                break;
        }

        this.samples = returnSamples;

    }

    /** one sample at {@code start} with the sum of the values in [start, end] */
    private static JEVisSample sumIn(List<JEVisSample> samples, DateTime start, DateTime end) {
        double sum = 0d;
        for (JEVisSample sample : samples) {
            try {
                DateTime ts = sample.getTimestamp();
                Double value = sample.getValueAsDouble();
                if (value != null && !ts.isBefore(start) && !ts.isAfter(end)) sum += value;
            } catch (Exception e) {
                logger.warn("Could not read sample {}", sample, e);
            }
        }
        VirtualSample virtualSample = new VirtualSample(start, sum);
        virtualSample.setNote("");
        return virtualSample;
    }

    private List<JEVisSample> getUserData(DateTime startTime, DateTime endTime, JEVisObject correspondingUserDataObject, List<JEVisSample> tempList) {
        try {
            SortedMap<DateTime, JEVisSample> map = new TreeMap<>();
            for (JEVisSample jeVisSample : tempList) {
                map.put(jeVisSample.getTimestamp(), jeVisSample);
            }

            JEVisAttribute userDataValueAttribute = correspondingUserDataObject.getAttribute("Value");
            List<JEVisSample> userValues = userDataValueAttribute.getSamples(startTime, endTime);

            for (JEVisSample userValue : userValues) {
                DateTime ts = userValue.getTimestamp();
                try {
                    JEVisSample original = map.get(ts);
                    String note = "";
                    JEVisAttribute sampleAttribute = valueAttribute;
                    if (original != null) {
                        note += original.getNote();
                        sampleAttribute = original.getAttribute();
                    }
                    VirtualSample virtualSample = new VirtualSample(ts, userValue.getValueAsDouble());
                    virtualSample.setNote(note + "," + USER_VALUE);
                    virtualSample.setAttribute(sampleAttribute);

                    map.remove(ts);
                    map.put(ts, virtualSample);
                } catch (Exception e) {
                    logger.error("Error applying user value for {}", ts, e);
                }
            }

            tempList = new ArrayList<>(map.values());
        } catch (Exception e) {
            logger.error("Could not apply user data", e);
        }
        return tempList;
    }

    /**
     * Searches siblings of the given attribute's owner object for a "User Data" object
     * whose name contains the owner's name, returning it if found, {@code null} otherwise.
     */
    private JEVisObject findUserDataObject(JEVisAttribute attr) {
        try {
            JEVisObject object = attr.getObject();
            JEVisClass userDataClass = attr.getDataSource().getJEVisClass("User Data");
            for (JEVisObject parent : object.getParents()) {
                for (JEVisObject child : parent.getChildren()) {
                    if (child.getJEVisClass().equals(userDataClass) && child.getName().contains(object.getName())) {
                        return child;
                    }
                }
            }
        } catch (Exception e) {
            logger.error("Could not find user data object for {}", attr.getObject().getID(), e);
        }
        return null;
    }
}
