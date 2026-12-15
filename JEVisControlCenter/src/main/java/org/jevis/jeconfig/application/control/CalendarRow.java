/**
 * Copyright (C) JEVis contributors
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
package org.jevis.jeconfig.application.control;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class CalendarRow {
    private String countryCode;
    private String countryName;
    private String stateCode;
    private String stateName;

    public CalendarRow(String countryCode, String countryName, String stateCode, String stateName) {
        this.countryCode = countryCode;
        this.countryName = countryName;
        this.stateCode = stateCode;
        this.stateName = stateName;
    }

    public CalendarRow(String countryCode, String countryName) {
        this.countryCode = countryCode;
        this.countryName = countryName;
        this.stateCode = "";
        this.stateName = "";
    }

    /** the stored value "country,state" (e.g. "DE,NW"), or only "country" / "country," for a country calendar */
    public CalendarRow(String value) {
        List<String> tempList = new ArrayList<>(Arrays.asList(value.trim().split(",", -1)));
        this.countryCode = tempList.get(0).trim();
        this.stateCode = tempList.size() > 1 ? tempList.get(1).trim() : "";
    }

    /** the readable name ("Deutschland Nordrhein-Westfalen"), the codes when the names are not known */
    @Override
    public String toString() {
        if (countryName != null && !countryName.isEmpty()) {
            return stateName != null && !stateName.isEmpty() ? countryName + " " + stateName : countryName;
        }
        return stateCode != null && !stateCode.isEmpty() ? countryCode + "," + stateCode : String.valueOf(countryCode);
    }

    public String getCountryCode() {
        return countryCode;
    }

    public String getCountryName() {
        return countryName;
    }

    public String getStateCode() {
        return stateCode;
    }

    public String getStateName() {
        return stateName;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj instanceof CalendarRow) {
            CalendarRow otherObject = (CalendarRow) obj;
            return java.util.Objects.equals(this.getCountryCode(), otherObject.getCountryCode())
                    && java.util.Objects.equals(this.getStateCode(), otherObject.getStateCode());
        } else return false;
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(getCountryCode(), getStateCode());
    }
}
