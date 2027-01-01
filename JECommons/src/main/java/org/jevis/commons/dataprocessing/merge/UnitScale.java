/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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
package org.jevis.commons.dataprocessing.merge;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Factor between two consumption unit labels of the same kind (R07): energy Wh/kWh/MWh/GWh, volume l/m³ (also "m3",
 * "m^3"). Unknown or different kinds give null; an empty unit on either side counts as the same unit.
 */
public final class UnitScale {

    private static final Map<String, double[]> UNITS = new HashMap<>();

    static {
        /* {kind, factor to the base unit}; kind 1 = energy (Wh), 2 = volume (l) */
        UNITS.put("wh", new double[]{1, 1});
        UNITS.put("kwh", new double[]{1, 1e3});
        UNITS.put("mwh", new double[]{1, 1e6});
        UNITS.put("gwh", new double[]{1, 1e9});
        UNITS.put("l", new double[]{2, 1});
        UNITS.put("m³", new double[]{2, 1e3});
        UNITS.put("m3", new double[]{2, 1e3});
        UNITS.put("m^3", new double[]{2, 1e3});
    }

    private UnitScale() {
    }

    /** @return the factor turning a value in {@code from} into {@code to}, null when not convertible */
    public static Double factor(String from, String to) {
        String a = norm(from), b = norm(to);
        if (a.isEmpty() || b.isEmpty() || a.equals(b)) return 1d;
        double[] ua = UNITS.get(a), ub = UNITS.get(b);
        if (ua == null || ub == null || ua[0] != ub[0]) return null;
        return ua[1] / ub[1];
    }

    private static String norm(String unit) {
        if (unit == null) return "";
        return unit.trim().replace(" ", "").toLowerCase(Locale.ROOT);
    }
}
