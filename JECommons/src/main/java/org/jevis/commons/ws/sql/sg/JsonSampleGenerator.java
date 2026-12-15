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
package org.jevis.commons.ws.sql.sg;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.dataprocessing.function.AggregationProcessor;
import org.jevis.commons.dataprocessing.function.AggregationTools;
import org.jevis.commons.dataprocessing.function.InputProcessor;
import org.jevis.commons.dataprocessing.function.MathProcessor;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Interval;

import java.util.List;

public class JsonSampleGenerator {
    private static final Logger logger = LogManager.getLogger(JsonSampleGenerator.class);
    private final Interval interval;
    private final SQLDataSource ds;
    private final JsonAttribute attribute;
    private final JsonObject object;
    private final ManipulationMode manipulationMode;
    private final AggregationPeriod aggregationPeriod;
    /** the fixed step or a free interval (item 04 B); {@link #aggregationPeriod} is CUSTOM for a free interval */
    private final AggregationInterval aggregationInterval;
    private final WorkDays workDays;
    private final Boolean customWorkday;
    private final DateTimeZone timeZone;


    public JsonSampleGenerator(SQLDataSource ds, JsonObject object, JsonAttribute attribute, DateTime from, DateTime until, Boolean customWorkday, ManipulationMode manipulationMode, AggregationPeriod aggregationPeriod, DateTimeZone dateTimeZone) {
        this(ds, object, attribute, from, until, customWorkday, manipulationMode, AggregationInterval.of(aggregationPeriod), dateTimeZone);
    }

    public JsonSampleGenerator(SQLDataSource ds, JsonObject object, JsonAttribute attribute, DateTime from, DateTime until, Boolean customWorkday, ManipulationMode manipulationMode, AggregationInterval aggregationInterval, DateTimeZone dateTimeZone) {
        this.ds = ds;
        this.object = object;
        this.attribute = attribute;
        this.manipulationMode = manipulationMode;
        this.aggregationInterval = aggregationInterval == null ? AggregationInterval.NONE : aggregationInterval;
        this.aggregationPeriod = this.aggregationInterval.getAggregationPeriod();
        this.interval = new Interval(from, until);
        this.customWorkday = customWorkday;
        this.timeZone = dateTimeZone;

        this.workDays = new WorkDays(ds, object);
        this.workDays.setEnabled(customWorkday);
    }

    public List<JsonSample> getAggregatedSamples() {

        InputProcessor input = new InputProcessor(ds);
        AggregationTools aggregationTools = new AggregationTools(timeZone, workDays, aggregationInterval);

        /* free intervals: the grid is fixed, edge buckets are clipped to the request (AggregationInterval.buckets) */
        DateTime start = interval.getStart();
        DateTime end = interval.getEnd();

        List<JsonSample> inputSamples = input.getJsonResult(object, attribute, start, end);

        if (inputSamples.isEmpty()) return inputSamples;

        switch (aggregationPeriod) {
            case DAILY:
            case WEEKLY:
            case MONTHLY:
            case QUARTERLY:
            case YEARLY:
                workDays.setEnabled(true);
                break;
            default:
                workDays.setEnabled(aggregationInterval.isFree() && aggregationInterval.isDayOrLonger());
                break;
        }

        if (manipulationMode != ManipulationMode.NONE) {
            MathProcessor math = new MathProcessor(ds, aggregationTools, workDays, manipulationMode, aggregationPeriod);
            return math.getJsonResult(inputSamples, attribute, start, end);

        } else if (aggregationPeriod != AggregationPeriod.NONE) {
            AggregationProcessor aggregation = new AggregationProcessor(ds, aggregationTools, workDays, aggregationPeriod);

            return aggregation.getJsonResult(inputSamples, attribute, start, end);
        } else {
            return inputSamples;
        }
    }

    public Interval getInterval() {
        return interval;
    }

    public SQLDataSource getDs() {
        return ds;
    }

    public JsonAttribute getAttribute() {
        return attribute;
    }

    public JsonObject getObject() {
        return object;
    }

    public ManipulationMode getManipulationMode() {
        return manipulationMode;
    }

    public AggregationPeriod getAggregationPeriod() {
        return aggregationPeriod;
    }

    public Boolean getCustomWorkday() {
        return customWorkday;
    }

    public WorkDays getWorkDays() {
        return workDays;
    }
}
