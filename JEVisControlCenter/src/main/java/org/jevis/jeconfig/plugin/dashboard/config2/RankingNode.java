/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.dashboard.config2;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.ArrayList;
import java.util.List;

/**
 * Stored block {@code "ranking"} of the ranking widget (tender point 05): order, top n, average line, colour mode and
 * one optional divisor per row (a row or a fixed value). Colours as the CC writes them ({@code 0xRRGGBBAA}).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.ALWAYS)
@JsonPropertyOrder({"order", "top", "showAverage", "colorMode", "target", "goodColor", "badColor", "divisors"})
public class RankingNode {
    public static final String DEFAULT_GOOD_COLOR = "0x2e7d32ff";
    public static final String DEFAULT_BAD_COLOR = "0xc62828ff";

    private String order = "DESC";
    private int top = 0;
    private boolean showAverage = true;
    private String colorMode = "RANK";
    private Double target = null;
    private String goodColor = DEFAULT_GOOD_COLOR;
    private String badColor = DEFAULT_BAD_COLOR;
    private List<Divisor> divisors = new ArrayList<>();

    public String getOrder() {
        return order;
    }

    public void setOrder(String order) {
        this.order = "ASC".equalsIgnoreCase(order) ? "ASC" : "DESC";
    }

    public int getTop() {
        return top;
    }

    public void setTop(int top) {
        this.top = Math.max(0, top);
    }

    public boolean isShowAverage() {
        return showAverage;
    }

    public void setShowAverage(boolean showAverage) {
        this.showAverage = showAverage;
    }

    public String getColorMode() {
        return colorMode;
    }

    public void setColorMode(String colorMode) {
        String mode = colorMode != null ? colorMode.toUpperCase() : "";
        this.colorMode = mode.equals("TARGET") || mode.equals("SINGLE") ? mode : "RANK";
    }

    public Double getTarget() {
        return target;
    }

    public void setTarget(Double target) {
        this.target = target != null && Double.isFinite(target) ? target : null;
    }

    public String getGoodColor() {
        return goodColor;
    }

    public void setGoodColor(String goodColor) {
        this.goodColor = goodColor != null && !goodColor.isEmpty() ? goodColor : DEFAULT_GOOD_COLOR;
    }

    public String getBadColor() {
        return badColor;
    }

    public void setBadColor(String badColor) {
        this.badColor = badColor != null && !badColor.isEmpty() ? badColor : DEFAULT_BAD_COLOR;
    }

    public List<Divisor> getDivisors() {
        return divisors;
    }

    public void setDivisors(List<Divisor> divisors) {
        this.divisors = divisors != null ? new ArrayList<>(divisors) : new ArrayList<>();
    }

    /** @return the divisor of the row key, or null */
    @JsonIgnore
    public Divisor divisorOf(String rowKey) {
        if (rowKey == null) return null;
        for (Divisor divisor : divisors) {
            if (rowKey.equals(divisor.getRow())) return divisor;
        }
        return null;
    }

    /**
     * Divisor of one row: a row ({@code objectID} + {@code attribute}, latest sample at or before the end of the
     * interval) or a fixed {@code value}, with the unit shown after the row unit.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonPropertyOrder({"row", "objectID", "attribute", "value", "unit"})
    public static class Divisor {
        private String row;
        private String objectID;
        private String attribute = "Value";
        private Double value;
        private String unit = "";

        public Divisor() {
        }

        public Divisor(String row, Long objectID, String attribute, Double value, String unit) {
            this.row = row;
            setDivisorObjectID(objectID);
            this.attribute = attribute != null ? attribute : "Value";
            setValue(value);
            setUnit(unit);
        }

        public String getRow() {
            return row;
        }

        public void setRow(String row) {
            this.row = row;
        }

        @JsonProperty("objectID")
        public String getObjectID() {
            return objectID;
        }

        @JsonProperty("objectID")
        public void setObjectID(String objectID) {
            this.objectID = objectID;
        }

        /** @return the divisor object id, null if there is none */
        @JsonIgnore
        public Long getDivisorObjectID() {
            if (objectID == null) return null;
            try {
                long id = Long.parseLong(objectID.trim());
                return id > 0 ? id : null;
            } catch (Exception e) {
                return null;
            }
        }

        @JsonIgnore
        public void setDivisorObjectID(Long id) {
            this.objectID = id != null && id > 0 ? String.valueOf(id) : null;
        }

        public String getAttribute() {
            return attribute;
        }

        public void setAttribute(String attribute) {
            this.attribute = attribute;
        }

        public Double getValue() {
            return value;
        }

        public void setValue(Double value) {
            this.value = value != null && Double.isFinite(value) ? value : null;
        }

        public String getUnit() {
            return unit;
        }

        public void setUnit(String unit) {
            this.unit = unit != null ? unit : "";
        }

        /** @return true if the divisor is used (a row or a fixed value is set) */
        @JsonIgnore
        public boolean isUsed() {
            return getDivisorObjectID() != null || value != null;
        }
    }
}
