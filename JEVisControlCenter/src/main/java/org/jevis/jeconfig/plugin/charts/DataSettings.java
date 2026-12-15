/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.charts;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import org.jevis.api.JEVisObject;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.jeconfig.application.Chart.AnalysisTimeFrame;

public class DataSettings {
    private final SimpleObjectProperty<AggregationPeriod> aggregationPeriod = new SimpleObjectProperty<>(this, "aggregationPeriod", AggregationPeriod.NONE);
    private final SimpleObjectProperty<ManipulationMode> manipulationMode = new SimpleObjectProperty<>(this, "manipulatonMode", ManipulationMode.NONE);
    private final SimpleObjectProperty<AnalysisTimeFrame> analysisTimeFrame = new SimpleObjectProperty<>(this, "analysisTimeFrame", null);
    private final SimpleObjectProperty<WorkDays> workDays = new SimpleObjectProperty<>(this, "workDays", new WorkDays(null));
    private ObjectProperty<JEVisObject> currentAnalysis = null;
    private AggregationInterval freeInterval;
    private boolean forecastEnabled = true;
    private OnTheFlyForecast onTheFlyForecast = null;

    public DataSettings() {
    }

    public AggregationPeriod getAggregationPeriod() {
        return aggregationPeriod.get();
    }

    public void setAggregationPeriod(AggregationPeriod aggregationPeriod) {
        this.freeInterval = null;
        this.aggregationPeriod.set(aggregationPeriod);
    }

    /** the free interval (item 04 B, e.g. PT17M), {@code null} for a fixed step; the aggregation period is CUSTOM then */
    public AggregationInterval getFreeInterval() {
        return freeInterval;
    }

    /** the fixed step or the free interval */
    public AggregationInterval getAggregationInterval() {
        return freeInterval != null ? freeInterval : AggregationInterval.of(getAggregationPeriod());
    }

    public void setAggregationInterval(AggregationInterval interval) {
        if (interval != null && interval.isFree()) {
            setAggregationPeriod(AggregationPeriod.CUSTOM);
            this.freeInterval = interval;
        } else {
            setAggregationPeriod(interval != null ? interval.getAggregationPeriod() : AggregationPeriod.NONE);
        }
    }

    public SimpleObjectProperty<AggregationPeriod> aggregationPeriodProperty() {
        return aggregationPeriod;
    }

    public ManipulationMode getManipulationMode() {
        return manipulationMode.get();
    }

    public void setManipulationMode(ManipulationMode manipulationMode) {
        this.manipulationMode.set(manipulationMode);
    }

    public SimpleObjectProperty<ManipulationMode> manipulationModeProperty() {
        return manipulationMode;
    }

    public AnalysisTimeFrame getAnalysisTimeFrame() {
        return analysisTimeFrame.get();
    }

    public void setAnalysisTimeFrame(AnalysisTimeFrame analysisTimeFrame) {
        this.analysisTimeFrame.set(analysisTimeFrame);
    }

    public SimpleObjectProperty<AnalysisTimeFrame> analysisTimeFrameProperty() {
        return analysisTimeFrame;
    }

    public JEVisObject getCurrentAnalysis() {
        if (currentAnalysis != null) {
            return currentAnalysis.get();
        } else return null;
    }

    public void setCurrentAnalysis(JEVisObject currentAnalysis) {
        this.currentAnalysis.set(currentAnalysis);
        if (currentAnalysis != null) {
            setWorkDays(new WorkDays(currentAnalysis));
        }
    }

    public void setCurrentAnalysisProperty(ObjectProperty<JEVisObject> property) {
        this.currentAnalysis = property;
    }

    public ObjectProperty<JEVisObject> currentAnalysisProperty() {
        return currentAnalysis;
    }

    public WorkDays getWorkDays() {
        return workDays.get();
    }

    public void setWorkDays(WorkDays workDays) {
        this.workDays.set(workDays);
    }

    public SimpleObjectProperty<WorkDays> workDaysProperty() {
        return workDays;
    }

    public boolean isForecastEnabled() {
        return forecastEnabled;
    }

    public void setForecastEnabled(boolean forecastEnabled) {
        this.forecastEnabled = forecastEnabled;
    }

    /**
     * Forecast calculated on the fly for one data row of the current analysis, not saved (#2242).
     */
    public OnTheFlyForecast getOnTheFlyForecast() {
        return onTheFlyForecast;
    }

    public void setOnTheFlyForecast(OnTheFlyForecast onTheFlyForecast) {
        this.onTheFlyForecast = onTheFlyForecast;
    }
}
