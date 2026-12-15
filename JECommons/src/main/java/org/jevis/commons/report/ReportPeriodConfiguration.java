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
package org.jevis.commons.report;

import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.FixedPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;

public class ReportPeriodConfiguration {
    private AggregationPeriod reportAggregation;
    private ManipulationMode reportManipulation;
    private PeriodMode periodMode;
    private FixedPeriod fixedPeriod;
    /* item 04 B: free interval such as PT17M; the aggregation is CUSTOM then */
    private AggregationInterval freeInterval;

    public ReportPeriodConfiguration(AggregationPeriod reportAggregation, ManipulationMode reportManipulation, PeriodMode periodMode, FixedPeriod fixedPeriod) {
        this.reportAggregation = reportAggregation;
        this.reportManipulation = reportManipulation;
        this.periodMode = periodMode;
        this.fixedPeriod = fixedPeriod;
    }

    public AggregationPeriod getReportAggregation() {
        return reportAggregation;
    }

    public void setReportAggregation(AggregationPeriod reportAggregation) {
        this.freeInterval = null;
        this.reportAggregation = reportAggregation;
    }

    /** the free interval or {@code null} for a fixed step */
    public AggregationInterval getFreeInterval() {
        return freeInterval;
    }

    /** a free interval (aggregation becomes CUSTOM) or a fixed step */
    public void setAggregationInterval(AggregationInterval interval) {
        if (interval != null && interval.isFree()) {
            this.reportAggregation = AggregationPeriod.CUSTOM;
            this.freeInterval = interval;
        } else {
            setReportAggregation(interval != null ? interval.getAggregationPeriod() : AggregationPeriod.NONE);
        }
    }

    /** the value of the "Aggregation" attribute: the step name or the free interval (PT17M) */
    public String getAggregationText() {
        if (freeInterval != null) return freeInterval.toString();
        return reportAggregation != null ? reportAggregation.toString() : null;
    }

    public ManipulationMode getReportManipulation() {
        return reportManipulation;
    }

    public void setReportManipulation(ManipulationMode reportManipulation) {
        this.reportManipulation = reportManipulation;
    }

    public PeriodMode getPeriodMode() {
        return periodMode;
    }

    public void setPeriodMode(PeriodMode periodMode) {
        this.periodMode = periodMode;
    }

    public FixedPeriod getFixedPeriod() {
        return fixedPeriod;
    }

    public void setFixedPeriod(FixedPeriod fixedPeriod) {
        this.fixedPeriod = fixedPeriod;
    }

    @Override
    public String toString() {
        return "ReportPeriodConfiguration{" +
                "reportAggregation=" + getAggregationText() +
                ", reportManipulation=" + reportManipulation +
                ", periodMode=" + periodMode +
                ", fixedPeriod=" + fixedPeriod +
                '}';
    }
}
