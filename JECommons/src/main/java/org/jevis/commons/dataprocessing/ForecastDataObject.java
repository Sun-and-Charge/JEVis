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
package org.jevis.commons.dataprocessing;


import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.constants.GapFillingBoundToSpecific;
import org.jevis.commons.constants.GapFillingReferencePeriod;
import org.jevis.commons.constants.GapFillingType;
import org.jevis.commons.database.ObjectHandler;
import org.jevis.commons.database.SampleHandler;
import org.jevis.commons.dataprocessing.processor.workflow.PeriodRule;
import org.jevis.commons.json.JsonGapFillingConfig;
import org.joda.time.DateTime;
import org.joda.time.DateTimeConstants;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.jevis.commons.constants.GapFillingReferencePeriod.ALL;
import static org.jevis.commons.constants.GapFillingReferencePeriod.MONTH;
import static org.jevis.commons.dataprocessing.CleanDataObject.AttributeName.PERIOD;
import static org.jevis.commons.dataprocessing.ForecastDataObject.AttributeName.*;

/**
 * @author broder
 */
public class ForecastDataObject {

    public static final String CLASS_NAME = "Forecast Data";
    public static final String VALUE_ATTRIBUTE_NAME = "Value";
    private static final Logger logger = LogManager.getLogger(ForecastDataObject.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final JEVisObject forecastDataObject;
    private final JEVisObject parentDataObject;
    private Boolean enabled;
    //additional attributes
    private final SampleHandler sampleHandler;
    private JEVisAttribute inputAttribute;
    private List<PeriodRule> periodInputData;

    private JEVisAttribute valueAttribute;
    private JEVisAttribute enabledAttribute;
    private JEVisAttribute keepValuesAttribute;
    private JEVisAttribute typeAttribute;
    private JEVisAttribute referencePeriodAttribute;
    private JEVisAttribute referencePeriodCountAttribute;
    private JEVisAttribute bindToSpecificAttribute;
    private JEVisAttribute forecastDurationAttribute;
    private JEVisAttribute forecastDurationCountAttribute;
    private JEVisAttribute periodAttribute;
    private DateTime lastRawDate;
    private int processingSize = 10000;
    private List<JEVisSample> sampleCache;

    private Period inputDataPeriod;
    private DateTimeZone zone;

    public ForecastDataObject(JEVisObject forecastObject, ObjectHandler objectHandler) {
        forecastDataObject = forecastObject;
        parentDataObject = objectHandler.getFirstParent(forecastObject);
        sampleHandler = new SampleHandler();
    }

    public void getAttributes() throws JEVisException {
        if (enabledAttribute == null) {
            enabledAttribute = getForecastDataObject().getAttribute(ENABLED.getAttributeName());
        }

        if (keepValuesAttribute == null) {
            keepValuesAttribute = getForecastDataObject().getAttribute(KEEP_VALUES.getAttributeName());
        }

        if (valueAttribute == null) {
            valueAttribute = getForecastDataObject().getAttribute(VALUE.getAttributeName());
        }

        if (typeAttribute == null) {
            typeAttribute = getForecastDataObject().getAttribute(TYPE.getAttributeName());
        }

        if (referencePeriodAttribute == null) {
            referencePeriodAttribute = getForecastDataObject().getAttribute(REFERENCE_PERIOD.getAttributeName());
        }

        if (referencePeriodCountAttribute == null) {
            referencePeriodCountAttribute = getForecastDataObject().getAttribute(REFERENCE_PERIOD_COUNT.getAttributeName());
        }

        if (bindToSpecificAttribute == null) {
            bindToSpecificAttribute = getForecastDataObject().getAttribute(BIND_TO_SPECIFIC.getAttributeName());
        }

        if (forecastDurationAttribute == null) {
            forecastDurationAttribute = getForecastDataObject().getAttribute(FORECAST_DURATION.getAttributeName());
        }

        if (forecastDurationCountAttribute == null) {
            forecastDurationCountAttribute = getForecastDataObject().getAttribute(FORECAST_DURATION_COUNT.getAttributeName());
        }

        if (periodAttribute == null) {
            periodAttribute = getParentDataObject().getAttribute(PERIOD.getAttributeName());
        }
    }

    public void reloadAttributes() throws JEVisException {
        getForecastDataObject().getDataSource().reloadAttribute(enabledAttribute);
        getForecastDataObject().getDataSource().reloadAttribute(valueAttribute);
        getForecastDataObject().getDataSource().reloadAttribute(keepValuesAttribute);
        getForecastDataObject().getDataSource().reloadAttribute(typeAttribute);
        getForecastDataObject().getDataSource().reloadAttribute(referencePeriodAttribute);
        getForecastDataObject().getDataSource().reloadAttribute(referencePeriodCountAttribute);
        getForecastDataObject().getDataSource().reloadAttribute(bindToSpecificAttribute);
        getForecastDataObject().getDataSource().reloadAttribute(forecastDurationAttribute);
        getForecastDataObject().getDataSource().reloadAttribute(forecastDurationCountAttribute);
        getParentDataObject().getDataSource().reloadAttribute(periodAttribute);
    }

    public Boolean getEnabled() {
        if (enabled == null)
            enabled = sampleHandler.getLastSample(getForecastDataObject(), ENABLED.getAttributeName(), false);
        return enabled;
    }

    public JEVisObject getForecastDataObject() {
        return forecastDataObject;
    }

    public JEVisObject getParentDataObject() {
        return parentDataObject;
    }

    public Map<DateTime, JEVisSample> getNotesMap() {
        Map<DateTime, JEVisSample> notesMap = new HashMap<>();
        try {
            final JEVisClass dataNoteClass = parentDataObject.getDataSource().getJEVisClass("Data Notes");
            for (JEVisObject obj : forecastDataObject.getParents().get(0).getChildren(dataNoteClass, true)) {
                if (obj.getName().contains(forecastDataObject.getName())) {
                    JEVisAttribute userNoteAttribute = obj.getAttribute("Value");
                    if (userNoteAttribute.hasSample()) {
                        for (JEVisSample smp : userNoteAttribute.getAllSamples()) {
                            notesMap.put(smp.getTimestamp(), smp);
                        }
                    }
                }
            }
        } catch (JEVisException e) {
        }
        return notesMap;
    }

    public String getName() {
        return forecastDataObject.getName() + ":" + forecastDataObject.getID();
    }

    public JEVisAttribute getValueAttribute() throws JEVisException {
        if (valueAttribute == null)
            valueAttribute = getForecastDataObject().getAttribute(VALUE.getAttributeName());
        return valueAttribute;
    }

    public JEVisAttribute getKeepValuesAttribute() throws JEVisException {
        if (keepValuesAttribute == null)
            keepValuesAttribute = getForecastDataObject().getAttribute(KEEP_VALUES.getAttributeName());
        return keepValuesAttribute;
    }

    public JEVisAttribute getInputAttribute() throws JEVisException {
        if (inputAttribute == null)
            inputAttribute = getParentDataObject().getAttribute(VALUE.getAttributeName());
        return inputAttribute;
    }

    public void setInputAttribute(JEVisAttribute inputAttribute) {
        this.valueAttribute = inputAttribute;
    }

    public JEVisAttribute getTypeAttribute() throws JEVisException {
        if (typeAttribute == null)
            typeAttribute = getForecastDataObject().getAttribute(TYPE.getAttributeName());
        return typeAttribute;
    }

    public JEVisAttribute getReferencePeriodAttribute() throws JEVisException {
        if (referencePeriodAttribute == null)
            referencePeriodAttribute = getForecastDataObject().getAttribute(REFERENCE_PERIOD.getAttributeName());
        return referencePeriodAttribute;
    }

    public JEVisAttribute getReferencePeriodCountAttribute() throws JEVisException {
        if (referencePeriodCountAttribute == null)
            referencePeriodCountAttribute = getForecastDataObject().getAttribute(REFERENCE_PERIOD_COUNT.getAttributeName());
        return referencePeriodCountAttribute;
    }

    public JEVisAttribute getBindToSpecificAttribute() throws JEVisException {
        if (bindToSpecificAttribute == null)
            bindToSpecificAttribute = getForecastDataObject().getAttribute(BIND_TO_SPECIFIC.getAttributeName());
        return bindToSpecificAttribute;
    }

    public JEVisAttribute getForecastDurationAttribute() throws JEVisException {
        if (forecastDurationAttribute == null)
            forecastDurationAttribute = getForecastDataObject().getAttribute(FORECAST_DURATION.getAttributeName());
        return forecastDurationAttribute;
    }

    public JEVisAttribute getForecastDurationCountAttribute() throws JEVisException {
        if (forecastDurationCountAttribute == null)
            forecastDurationCountAttribute = getForecastDataObject().getAttribute(FORECAST_DURATION_COUNT.getAttributeName());
        return forecastDurationCountAttribute;
    }

    public List<PeriodRule> getInputDataPeriodAlignment() {
        if (periodInputData == null) {
            periodInputData = new ArrayList<>();
            List<JEVisSample> allSamples = sampleHandler.getAllSamples(getParentDataObject(), PERIOD.getAttributeName());

            for (JEVisSample jeVisSample : allSamples) {

                try {
                    DateTime startOfPeriod = jeVisSample.getTimestamp();
                    String periodString = jeVisSample.getValueAsString();
                    Period p = new Period(periodString);
                    periodInputData.add(new PeriodRule(startOfPeriod, p));
                } catch (Exception e) {
                    logger.error("Could not create Period rule for sample {}", jeVisSample, e);
                }
            }

            if (allSamples.isEmpty()) {
                periodInputData.add(new PeriodRule(
                        new DateTime(1990, 1, 1, 0, 0, 0, 0),
                        Period.ZERO));
            }
        }
        return periodInputData;
    }

    public JEVisAttribute getEnabledAttribute() {
        return enabledAttribute;
    }

    public void setProcessingSize(int processingSize) {
        this.processingSize = processingSize;
    }

    public List<JEVisSample> getSampleCache() {
        if (this.sampleCache == null || this.sampleCache.isEmpty()) {
            GapFillingReferencePeriod referencePeriod = null;
            int referencePeriodCount = 6;
            try {
                if (getReferencePeriodAttribute().hasSample()) {
                    referencePeriod = GapFillingReferencePeriod.parse(getReferencePeriodAttribute().getLatestSample().getValueAsString());
                }
            } catch (JEVisException e) {
                logger.error("Could not get reference period from {}:{}, assuming default value of month", getForecastDataObject().getName(), getForecastDataObject().getID(), e);
                referencePeriod = MONTH;
            }

            try {
                if (getReferencePeriodCountAttribute().hasSample()) {
                    referencePeriodCount = getReferencePeriodCountAttribute().getLatestSample().getValueAsLong().intValue();
                }
            } catch (JEVisException e) {
                logger.error("Could not get reference period count from {}:{}, assuming default value of 6", getForecastDataObject().getName(), getForecastDataObject().getID(), e);
            }

            long duration = 0L;
            if (referencePeriod != null) {
                DateTime endDate = getStartDate();
                DateTime startDate = null;

                switch (referencePeriod) {
                    case DAY:
                        startDate = endDate.minusDays(referencePeriodCount);
                        break;
                    case MONTH:
                        startDate = endDate.minusMonths(referencePeriodCount);
                        break;
                    case WEEK:
                        startDate = endDate.minusWeeks(referencePeriodCount);
                        break;
                    case YEAR:
                        startDate = endDate.minusYears(referencePeriodCount);
                        break;
                    case ALL:
                        try {
                            sampleCache = getInputAttribute().getAllSamples();
                            return sampleCache;
                        } catch (JEVisException e) {
                            e.printStackTrace();
                        }
                        break;
                }

                try {
                    sampleCache = getInputAttribute().getSamples(startDate, endDate);
                    return sampleCache;
                } catch (JEVisException e) {
                    logger.error("Could not get samples from {}:{} in the interval {} to {}",
                            getForecastDataObject().getName(), getForecastDataObject().getID(), startDate, endDate, e);
                }
            }
            try {
                sampleCache = getInputAttribute().getAllSamples();
                return sampleCache;
            } catch (JEVisException ex) {
                ex.printStackTrace();
            }
            sampleCache = new ArrayList<>();
        }
        return sampleCache;
    }

    public DateTime getStartDate() {
        DateTime lastRun = getLastRun(this.getForecastDataObject()).withZone(getTimeZone());

        //align lastRun date to forecast duration

        DateTime alignedDate = lastRun;
        try {
            String forecastDuration = getForecastDurationAttribute().getLatestSample().getValueAsString();

            if (forecastDuration.equals("WEEKS")) {
                alignedDate = alignedDate.withDayOfWeek(1);
                forecastDuration = "DAYS";
            }

            switch (forecastDuration) {
                case "YEARS":
                    alignedDate = alignedDate.withMonthOfYear(1);
                case "MONTHS":
                    alignedDate = alignedDate.withDayOfMonth(1);
                case "DAYS":
                    alignedDate = alignedDate.withHourOfDay(0);
                case "HOURS":
                    alignedDate = alignedDate.withMinuteOfHour(0);
                case "MINUTES":
                    alignedDate = alignedDate.withSecondOfMinute(0);
            }
        } catch (Exception e) {
            logger.error(e);
        }

        return alignedDate.withZone(DateTimeZone.UTC);
    }

    public DateTime getEndDate() throws JEVisException {
        if (getForecastDurationAttribute().hasSample()) {
            String forecastDuration = getForecastDurationAttribute().getLatestSample().getValueAsString();
            int forecastDurationCount = 1;
            if (getForecastDurationCountAttribute().hasSample()) {
                forecastDurationCount = getForecastDurationCountAttribute().getLatestSample().getValueAsLong().intValue();
            }

            DateTime startDate = getStartDate().withZone(getTimeZone());
            switch (forecastDuration) {
                case "MINUTES":
                    return startDate.plusMinutes(forecastDurationCount).withZone(DateTimeZone.UTC);
                case "HOURS":
                    return startDate.plusHours(forecastDurationCount).withZone(DateTimeZone.UTC);
                case "DAYS":
                    return startDate.plusDays(forecastDurationCount).withZone(DateTimeZone.UTC);
                case "WEEKS":
                    return startDate.plusWeeks(forecastDurationCount).withZone(DateTimeZone.UTC);
                case "MONTHS":
                    return startDate.plusMonths(forecastDurationCount).withZone(DateTimeZone.UTC);
                case "YEARS":
                    return startDate.plusYears(forecastDurationCount).withZone(DateTimeZone.UTC);
            }
        }
        return null;
    }

    public boolean isReady(JEVisObject object) {
        DateTime lastRun = getLastRun(object);
        Long cycleTime = getCycleTime(object);
        DateTime nextRun = lastRun.plusMillis(cycleTime.intValue());
        try {
            DateTime lastTsOfInputData = getInputAttribute().getLatestSample().getTimestamp();
            return lastTsOfInputData.withZone(getTimeZone()).equals(nextRun) || lastTsOfInputData.withZone(getTimeZone()).isAfter(nextRun);
        } catch (Exception e) {
            logger.error("Could not get last ts of input data", e);
        }

        return false;
    }

    private DateTimeZone getTimeZone() {
        if (zone == null) {
            zone = DateTimeZone.UTC;

            JEVisAttribute timeZoneAttribute = null;
            try {
                timeZoneAttribute = getForecastDataObject().getAttribute("Timezone");
                if (timeZoneAttribute != null) {
                    JEVisSample lastTimeZoneSample = timeZoneAttribute.getLatestSample();
                    if (lastTimeZoneSample != null) {
                        zone = DateTimeZone.forID(lastTimeZoneSample.getValueAsString());
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return zone;
    }

    public DateTime getLastRun(JEVisObject object) {
        DateTime dateTime = new DateTime(1990, 1, 1, 0, 0, 0).withZone(getTimeZone());

        try {
            JEVisAttribute lastRunAttribute = object.getAttribute("Last Run");
            if (lastRunAttribute != null) {
                JEVisSample lastSample = lastRunAttribute.getLatestSample();
                if (lastSample != null) {
                    dateTime = new DateTime(lastSample.getValueAsString());
                }
            }

        } catch (Exception e) {
            logger.error("Could not get data source last run time: ", e);
        }

        return dateTime;
    }

    public Long getCycleTime(JEVisObject object) {
        Long aLong = null;

        try {
            JEVisAttribute lastRunAttribute = object.getAttribute("Cycle Time");
            if (lastRunAttribute != null) {
                JEVisSample lastSample = lastRunAttribute.getLatestSample();
                if (lastSample != null) {
                    aLong = lastSample.getValueAsLong();
                }
            }

        } catch (JEVisException e) {
            logger.error("Could not get data source cycle time: ", e);
        }

        return aLong;
    }

    public void finishCurrentRun(JEVisObject object) {
        Long cycleTime = getCycleTime(object);
        DateTime lastRun = getLastRun(object);
        try {
            JEVisAttribute lastRunAttribute = object.getAttribute("Last Run");
            if (lastRunAttribute != null) {
                DateTime dateTime = nextRun(lastRun, cycleTime, getTimeZone());
                JEVisSample newSample = lastRunAttribute.buildSample(DateTime.now(), dateTime);
                newSample.commit();
            }

        } catch (JEVisException e) {
            logger.error("Could not get data source last run time: ", e);
        }
    }

    /**
     * @return true if "Keep Values" is set: every run keeps its forecast (a forecast history)
     */
    public boolean keepsValues() {
        try {
            JEVisAttribute attribute = getKeepValuesAttribute();
            if (attribute != null && attribute.hasSample()) {
                JEVisSample latest = attribute.getLatestSample();
                return latest != null && Boolean.TRUE.equals(latest.getValueAsBoolean());
            }
        } catch (Exception e) {
            logger.warn("Could not read 'Keep Values' of {}", getName(), e);
        }
        return false;
    }

    /**
     * A forecast without "Keep Values" replaces all its values on every run, so catching up cycle by cycle only
     * writes forecasts that the next run deletes again: "Last Run" moves straight to the newest cycle that is ready.
     *
     * @return the new "Last Run", or null if it did not change
     */
    public DateTime jumpToLatestRun(JEVisObject object) {
        try {
            Long cycleTime = getCycleTime(object);
            JEVisSample latestInput = getInputAttribute().getLatestSample();
            if (cycleTime == null || cycleTime <= 0 || latestInput == null) return null;
            DateTime lastRun = getLastRun(object);
            DateTime latest = latestRun(lastRun, cycleTime, getTimeZone(), latestInput.getTimestamp());
            if (!latest.isAfter(lastRun)) return null;
            JEVisAttribute lastRunAttribute = object.getAttribute("Last Run");
            if (lastRunAttribute == null) return null;
            lastRunAttribute.buildSample(DateTime.now(), latest).commit();
            logger.info("Forecast {}: 'Last Run' moved from {} to {} (no 'Keep Values', older cycles are skipped)",
                    getName(), lastRun, latest);
            return latest;
        } catch (Exception e) {
            logger.error("Could not move 'Last Run' of {} to the newest cycle", getName(), e);
            return null;
        }
    }

    /**
     * The "Last Run" of the last run the catch-up loop would do: reachable from {@code lastRun} by
     * {@link #nextRun}, still ready ({@code run + cycle <= latestInput}, as {@link #isReady}), and the run after it
     * no longer ready. Returns {@code lastRun} if it is not ready.
     */
    static DateTime latestRun(DateTime lastRun, long cycleTime, DateTimeZone timeZone, DateTime latestInput) {
        if (lastRun == null || latestInput == null || cycleTime <= 0) return lastRun;
        if (lastRun.plus(cycleTime).isAfter(latestInput)) return lastRun;
        DateTime current = lastRun;
        if (cycleTime % DateTimeConstants.MILLIS_PER_DAY != 0) {
            /* shorter cycles advance in real time: skip whole cycles at once */
            long steps = (latestInput.getMillis() - lastRun.getMillis()) / cycleTime - 1;
            if (steps > 0) current = lastRun.plus(steps * cycleTime);
        }
        while (true) {
            DateTime next = nextRun(current, cycleTime, timeZone);
            if (!next.isAfter(current) || next.plus(cycleTime).isAfter(latestInput)) break;
            current = next;
        }
        return current;
    }

    /**
     * Last run plus cycle time. Cycles of whole days keep the local time of day across a DST change (00:00 stays
     * 00:00); shorter cycles advance in real time. Correcting a one-hour cycle by the DST offset would cancel the step
     * on the day of the change, and the forecast would never get past that day.
     */
    static DateTime nextRun(DateTime lastRun, long cycleTime, DateTimeZone timeZone) {
        DateTime dateTime = lastRun.plus(cycleTime);
        if (cycleTime % DateTimeConstants.MILLIS_PER_DAY == 0) {
            dateTime = fixTimeZoneOffset(timeZone, dateTime, timeZone.getOffset(lastRun));
        }
        return dateTime;
    }

    private static DateTime fixTimeZoneOffset(DateTimeZone tz, DateTime start, int offset) {
        int newOffset = tz.getOffset(start);

        if (newOffset > offset) {
            start = start.minus(newOffset - offset);
        } else if (newOffset < offset) {
            start = start.plus(offset - newOffset);
        }
        return start;
    }

    public JsonGapFillingConfig getJsonGapFillingConfig() throws JEVisException {
        JsonGapFillingConfig jsonGapFillingConfig = new JsonGapFillingConfig();

        String referencePeriodCount = "6";
        GapFillingType type = GapFillingType.parse(getTypeAttribute().getLatestSample().getValueAsString());

        GapFillingReferencePeriod referencePeriod = GapFillingReferencePeriod.parse(getReferencePeriodAttribute().getLatestSample().getValueAsString());

        if (getReferencePeriodCountAttribute().hasSample()) {
            referencePeriodCount = getReferencePeriodCountAttribute().getLatestSample().getValueAsString();
        }

        if (referencePeriod == ALL) {
            referencePeriodCount = String.valueOf(Integer.MAX_VALUE);
        }

        GapFillingBoundToSpecific bindToSpecific = GapFillingBoundToSpecific.parse(getBindToSpecificAttribute().getLatestSample().getValueAsString());

        jsonGapFillingConfig.setType(type.toString());
        jsonGapFillingConfig.setReferenceperiod(referencePeriod.toString());
        jsonGapFillingConfig.setReferenceperiodcount(referencePeriodCount);
        jsonGapFillingConfig.setBindtospecific(bindToSpecific.toString());

        return jsonGapFillingConfig;
    }

    public enum AttributeName {
        VALUE("Value"),
        ENABLED("Enabled"),
        TYPE("Type"),
        REFERENCE_PERIOD("Reference Period"),
        REFERENCE_PERIOD_COUNT("Reference Period Count"),
        BIND_TO_SPECIFIC("Bind To Specific"),
        FORECAST_DURATION("Forecast Duration"),
        FORECAST_DURATION_COUNT("Forecast Duration Count"),
        KEEP_VALUES("Keep Values");

        private final String attributeName;

        AttributeName(String attributeName) {
            this.attributeName = attributeName;
        }

        public String getAttributeName() {
            return attributeName;
        }
    }
}
