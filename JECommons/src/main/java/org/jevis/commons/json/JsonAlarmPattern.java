/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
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
package org.jevis.commons.json;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Settings of an alarm rule "Erwartungswert" (learned pattern, docs/ALARMS-OUTAGE.md); missing values mean the
 * defaults (4 weeks, MEDIUM, 4 values in a row, daily total ±25 %). {@code slots} 0 switches the curve check off,
 * {@code dailyPercent} 0 the daily total check.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class JsonAlarmPattern {

    private Integer weeks;
    /** LOW, MEDIUM or HIGH */
    private String sensitivity;
    private Integer slots;
    private Double dailyPercent;
    private Boolean excludeAcknowledged;
    /** SEASON (default) or WEEKS */
    private String learning;
    /** temperature row (Data or Clean Data, attribute "Value", degrees Celsius) */
    private Long temperatureRow;
    private Double heatingBase;
    private Double coolingBase;

    public Integer getWeeks() {
        return weeks;
    }

    public void setWeeks(Integer weeks) {
        this.weeks = weeks;
    }

    public String getSensitivity() {
        return sensitivity;
    }

    public void setSensitivity(String sensitivity) {
        this.sensitivity = sensitivity;
    }

    public Integer getSlots() {
        return slots;
    }

    public void setSlots(Integer slots) {
        this.slots = slots;
    }

    public Double getDailyPercent() {
        return dailyPercent;
    }

    public void setDailyPercent(Double dailyPercent) {
        this.dailyPercent = dailyPercent;
    }

    public Boolean getExcludeAcknowledged() {
        return excludeAcknowledged;
    }

    public void setExcludeAcknowledged(Boolean excludeAcknowledged) {
        this.excludeAcknowledged = excludeAcknowledged;
    }

    public String getLearning() {
        return learning;
    }

    public void setLearning(String learning) {
        this.learning = learning;
    }

    public Long getTemperatureRow() {
        return temperatureRow;
    }

    public void setTemperatureRow(Long temperatureRow) {
        this.temperatureRow = temperatureRow;
    }

    public Double getHeatingBase() {
        return heatingBase;
    }

    public void setHeatingBase(Double heatingBase) {
        this.heatingBase = heatingBase;
    }

    public Double getCoolingBase() {
        return coolingBase;
    }

    public void setCoolingBase(Double coolingBase) {
        this.coolingBase = coolingBase;
    }
}
