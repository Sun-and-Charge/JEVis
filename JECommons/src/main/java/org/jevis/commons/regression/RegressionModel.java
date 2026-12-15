/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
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
package org.jevis.commons.regression;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A saved regression model (item 04 A), stored as JSON in the attribute {@value #ATTRIBUTE} of its "Erwartungswert"
 * calculation; the "Abweichung" calculation holds {@code {"role":"DEVIATION","model":<calc id>}}. Unknown keys are
 * ignored so later versions can add fields.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class RegressionModel {

    public static final String ATTRIBUTE = "Regression Model";
    public static final String ROLE_EXPECTED = "EXPECTED";
    public static final String ROLE_DEVIATION = "DEVIATION";
    public static final String MODE_FIXED = "FIXED";
    public static final String MODE_RELATIVE = "RELATIVE";

    public int version = 1;
    public String role = ROLE_EXPECTED;
    /** DEVIATION only: the calculation holding the model */
    public Long model;
    public String name;
    /** clean data row of the target (Y) */
    public Long target;
    public List<Driver> drivers = new ArrayList<>();
    /** DAILY, WEEKLY or MONTHLY */
    public String aggregation;
    public String zone;
    public ModelPeriod period;
    public double[] coefficients;
    public double[] standardErrors;
    public double[] p;
    public Integer n;
    public Double rSquared;
    public Double adjustedRSquared;
    public Double rmse;
    public Double cvRmse;
    public String fittedAt;
    public String fittedBy;
    public String fingerprint;
    /** the "Abweichung" calculation */
    public Long deviation;
    /** output Data rows: "expected" and "deviation" */
    public Map<String, Long> outputs = new LinkedHashMap<>();

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Driver {
        public long id;
        public String identifier;

        public Driver() {
        }

        public Driver(long id, String identifier) {
            this.id = id;
            this.identifier = identifier;
        }
    }

    /** FIXED: [from, to) as local dates; RELATIVE: amount + unit, from/to = the dates of the last fit */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ModelPeriod {
        public String mode = MODE_FIXED;
        public String from;
        public String to;
        public Integer months;
        public Integer weeks;
        public Integer days;
    }
}
