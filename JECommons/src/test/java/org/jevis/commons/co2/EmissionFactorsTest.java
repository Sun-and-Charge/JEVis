/**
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
package org.jevis.commons.co2;

import org.jevis.commons.object.DataMedium;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/** Factor table, resolution, value steps, units and plan media (R17); neutral test data. */
public class EmissionFactorsTest {

    static final DateTimeZone ZONE = DateTimeZone.forID("Europe/Berlin");
    static final long ROOT = 1, ORG = 10, BUILDING = 20, ORG_DIR = 11, BUILDING_DIR = 21, ROW = 30, OTHER_ORG = 40;
    static final long F_ORG_POWER = 100, F_ORG_GAS = 101, F_BUILDING_POWER = 102, F_BUILDING_POWER_2 = 103, F_OVERRIDE = 104;

    static final class MapTree implements EmissionFactors.Tree {
        final Map<Long, Long> parents = new HashMap<>();
        final Map<Long, String> classes = new HashMap<>();

        MapTree add(long id, String cls, Long parent) {
            classes.put(id, cls);
            if (parent != null) parents.put(id, parent);
            return this;
        }

        @Override
        public Long parent(long id) {
            return parents.get(id);
        }

        @Override
        public String className(long id) {
            return classes.get(id);
        }
    }

    static long ms(int year, int month, int day) {
        return new DateTime(year, month, day, 0, 0, ZONE).getMillis();
    }

    static EmissionFactors.Factor factor(long id, DataMedium medium, String unit, Object... tsAndValue) {
        Map<Long, Double> values = new HashMap<>();
        for (int i = 0; i + 1 < tsAndValue.length; i += 2) values.put((Long) tsAndValue[i], (Double) tsAndValue[i + 1]);
        return new EmissionFactors.Factor(id, "Faktor " + id, medium, "Musterquelle", unit, values);
    }

    private MapTree tree() {
        return new MapTree()
                .add(ROOT, "System", null)
                .add(ORG, "Organization", ROOT)
                .add(ORG_DIR, "Base Data Directory", ORG)
                .add(BUILDING, "Building", ORG)
                .add(BUILDING_DIR, "Base Data Directory", BUILDING)
                .add(ROW, "Clean Data", BUILDING)
                .add(OTHER_ORG, "Organization", ROOT)
                .add(F_ORG_POWER, EmissionFactors.CLASS_NAME, ORG_DIR)
                .add(F_ORG_GAS, EmissionFactors.CLASS_NAME, ORG_DIR)
                .add(F_BUILDING_POWER, EmissionFactors.CLASS_NAME, BUILDING_DIR)
                .add(F_BUILDING_POWER_2, EmissionFactors.CLASS_NAME, BUILDING_DIR)
                .add(F_OVERRIDE, EmissionFactors.CLASS_NAME, ORG_DIR);
    }

    private List<EmissionFactors.Factor> factors() {
        return Arrays.asList(
                factor(F_ORG_POWER, DataMedium.ELECTRICITY, "g/kWh", ms(2025, 1, 1), 400d),
                factor(F_ORG_GAS, DataMedium.GAS, "g/kWh", ms(2025, 1, 1), 201d),
                factor(F_BUILDING_POWER_2, DataMedium.ELECTRICITY, "g/kWh", ms(2025, 1, 1), 999d),
                factor(F_BUILDING_POWER, DataMedium.ELECTRICITY, "kg/kWh", ms(2025, 1, 1), 0.38d, ms(2026, 1, 1), 0.36d),
                factor(F_OVERRIDE, DataMedium.HEAT, "g/kWh", ms(2025, 1, 1), 150d));
    }

    @Test
    public void sitesAndTables() {
        MapTree tree = tree();
        assertEquals(Long.valueOf(BUILDING), EmissionFactors.nearestSite(tree, ROW));
        assertEquals(Arrays.asList(BUILDING, ORG), EmissionFactors.siteChain(tree, ROW));
        assertNull(EmissionFactors.nearestSite(tree, ROOT));
        Map<Long, EmissionFactors.SiteTable> tables = EmissionFactors.tables(tree, factors());
        assertEquals(3, tables.get(ORG).getFactors().size());
        EmissionFactors.SiteTable building = tables.get(BUILDING);
        assertEquals("lowest id wins", F_BUILDING_POWER, building.chosen(DataMedium.ELECTRICITY).getId());
        EmissionFactors.Factor second = building.getFactors().get(1);
        assertEquals(F_BUILDING_POWER_2, second.getId());
        assertTrue("conflict", building.isConflict(second));
        assertFalse(building.isConflict(building.getFactors().get(0)));
        assertNull(tables.get(OTHER_ORG));
    }

    @Test
    public void resolution() {
        MapTree tree = tree();
        Map<Long, EmissionFactors.SiteTable> tables = EmissionFactors.tables(tree, factors());
        EmissionFactors.Resolution r = EmissionFactors.resolve(tree, ROW, null, DataMedium.ELECTRICITY, tables);
        assertEquals(EmissionFactors.Reason.SITE_TABLE, r.getReason());
        assertEquals("the building's own factor wins", F_BUILDING_POWER, r.getFactor().getId());
        r = EmissionFactors.resolve(tree, ROW, null, DataMedium.GAS, tables);
        assertEquals("falls back to the organisation", F_ORG_GAS, r.getFactor().getId());
        r = EmissionFactors.resolve(tree, ROW, null, DataMedium.WATER, tables);
        assertEquals(EmissionFactors.Reason.NO_FACTOR, r.getReason());
        assertNull(r.getFactor());
        r = EmissionFactors.resolve(tree, ROW, null, null, tables);
        assertEquals(EmissionFactors.Reason.NO_MEDIUM, r.getReason());
        EmissionFactors.Factor override = factors().get(4);
        r = EmissionFactors.resolve(tree, ROW, override, DataMedium.ELECTRICITY, tables);
        assertEquals(EmissionFactors.Reason.OVERRIDE, r.getReason());
        assertEquals(F_OVERRIDE, r.getFactor().getId());
        r = EmissionFactors.resolve(tree, ROW, override, null, tables);
        assertEquals("an override needs no medium", EmissionFactors.Reason.OVERRIDE, r.getReason());
    }

    @Test
    public void valueAtSteps() {
        EmissionFactors.Factor f = factor(1, DataMedium.ELECTRICITY, "g/kWh", ms(2025, 1, 1), 400d, ms(2026, 1, 1), 380d);
        assertNull("nothing before the first sample", EmissionFactors.valueAt(f, ms(2024, 12, 31)));
        assertEquals(400d, EmissionFactors.valueAt(f, ms(2025, 1, 1)), 1e-9);
        assertEquals(400d, EmissionFactors.valueAt(f, ms(2025, 12, 31)), 1e-9);
        assertEquals(380d, EmissionFactors.valueAt(f, ms(2026, 1, 1)), 1e-9);
        assertEquals(380d, EmissionFactors.valueAt(f, ms(2030, 6, 1)), 1e-9);
        assertEquals(Long.valueOf(ms(2026, 1, 1)), EmissionFactors.validFrom(f, ms(2026, 5, 1)));
        assertNull(EmissionFactors.validFrom(f, ms(2020, 5, 1)));
        assertNull(EmissionFactors.valueAt(null, ms(2026, 1, 1)));
    }

    @Test
    public void unitConversion() {
        assertEquals(1d, EmissionFactors.gramsPerKwh("g/kWh"), 1e-12);
        assertEquals(1d, EmissionFactors.gramsPerKwh(""), 1e-12);
        assertEquals(1d, EmissionFactors.gramsPerKwh(null), 1e-12);
        assertEquals(1000d, EmissionFactors.gramsPerKwh("kg/kWh"), 1e-9);
        assertEquals(1000d, EmissionFactors.gramsPerKwh("t/MWh"), 1e-9);
        assertEquals(0.001d, EmissionFactors.gramsPerKwh("g/MWh"), 1e-12);
        assertEquals(1d, EmissionFactors.gramsPerKwh("kg/MWh"), 1e-12);
        assertEquals(1000d, EmissionFactors.gramsPerKwh("kg CO₂/kWh"), 1e-9);
        assertNull(EmissionFactors.gramsPerKwh("kg/m³"));
        assertNull(EmissionFactors.gramsPerKwh("kWh"));
        EmissionFactors.Factor f = factor(1, DataMedium.ELECTRICITY, "t/MWh", ms(2025, 1, 1), 0.4d);
        assertEquals(400d, EmissionFactors.valueAt(f, ms(2025, 2, 1)), 1e-9);
        assertNull("unknown unit", EmissionFactors.valueAt(factor(2, DataMedium.GAS, "l", ms(2025, 1, 1), 1d), ms(2025, 2, 1)));

        assertEquals(0.001, EmissionFactors.kwhFactor("Wh"), 1e-12);
        assertEquals(1d, EmissionFactors.kwhFactor("kWh"), 1e-12);
        assertEquals(1000d, EmissionFactors.kwhFactor("MWh"), 1e-12);
        assertEquals(1_000_000d, EmissionFactors.kwhFactor("GWh"), 1e-12);
        assertNull(EmissionFactors.kwhFactor("m³"));
        assertNull(EmissionFactors.kwhFactor("l"));
        assertNull(EmissionFactors.kwhFactor(null));
    }

    @Test
    public void planMediumMatch() {
        assertEquals(DataMedium.ELECTRICITY, EmissionFactors.planMedium("Strom"));
        assertEquals(DataMedium.ELECTRICITY, EmissionFactors.planMedium("ELECTRICITY"));
        assertEquals(DataMedium.ELECTRICITY, EmissionFactors.planMedium("electricity"));
        assertEquals(DataMedium.GAS, EmissionFactors.planMedium("Erdgas"));
        /* Biogas and Ökostrom keep their own plan factor unless a data medium is chosen */
        assertNull(EmissionFactors.planMedium("Biogas"));
        assertNull(EmissionFactors.planMedium("Ökostrom"));
        assertEquals(DataMedium.GAS, EmissionFactors.planMedium("GAS", "Biogas"));
        assertEquals(DataMedium.HEAT, EmissionFactors.planMedium("Fernwärme"));
        assertEquals(DataMedium.HEAT, EmissionFactors.planMedium("FERNWAERME"));
        assertEquals(DataMedium.HEAT, EmissionFactors.planMedium("Warme"));
        assertEquals(DataMedium.COLD, EmissionFactors.planMedium("Kälte"));
        assertEquals(DataMedium.OIL, EmissionFactors.planMedium("Heizöl"));
        assertEquals(DataMedium.OIL, EmissionFactors.planMedium("Öl"));
        assertEquals(DataMedium.STEAM, EmissionFactors.planMedium("Dampf"));
        assertEquals(DataMedium.COMPRESSED_AIR, EmissionFactors.planMedium("Druckluft"));
        assertEquals(DataMedium.WATER, EmissionFactors.planMedium("Wasser"));
        assertEquals("a word of the name", DataMedium.ELECTRICITY, EmissionFactors.planMedium("Strom Halle 2"));
        assertNull(EmissionFactors.planMedium("Holzpellets"));
        assertNull(EmissionFactors.planMedium(""));
        assertNull(EmissionFactors.planMedium(null));
        assertEquals("stored key wins", DataMedium.GAS, EmissionFactors.planMedium("GAS", "Strom"));
        assertEquals("invalid stored key: name", DataMedium.ELECTRICITY, EmissionFactors.planMedium("nonsense", "Strom"));
    }

    @Test
    public void effectiveForPlan() {
        MapTree tree = tree();
        long plan = 500;
        tree.add(plan, "Action Plan", BUILDING);
        Map<Long, EmissionFactors.SiteTable> tables = EmissionFactors.tables(tree, factors());
        EmissionFactors.Effective e = EmissionFactors.effective(tree, plan, DataMedium.ELECTRICITY, tables, ms(2026, 6, 1));
        assertNotNull(e);
        assertEquals(0.36, e.getKgPerKwh(), 1e-9);
        assertEquals(F_BUILDING_POWER, e.getFactor().getId());
        assertEquals(Long.valueOf(ms(2026, 1, 1)), e.getValidFrom());
        assertNull("before the first value: the plan's own value", EmissionFactors.effective(tree, plan, DataMedium.ELECTRICITY, tables, ms(2020, 1, 1)));
        assertNull(EmissionFactors.effective(tree, plan, DataMedium.WATER, tables, ms(2026, 6, 1)));
        assertNull(EmissionFactors.effective(tree, plan, null, tables, ms(2026, 6, 1)));
    }

    @Test
    public void targetIds() {
        assertEquals(Long.valueOf(42), EmissionFactors.targetId("42"));
        assertEquals(Long.valueOf(42), EmissionFactors.targetId("42:Value"));
        assertNull(EmissionFactors.targetId(""));
        assertNull(EmissionFactors.targetId("x"));
        assertNull(EmissionFactors.targetId(null));
    }
    @Test
    public void rowMediumFromNamesAndFolders() {
        assertEquals(DataMedium.ELECTRICITY, EmissionFactors.rowMedium("Strom - Außenlager Süd"));
        assertEquals(DataMedium.ELECTRICITY, EmissionFactors.rowMedium("Stromzähler Halle 2"));
        assertEquals(DataMedium.ELECTRICITY, EmissionFactors.rowMedium("Elektroheizung"));
        assertEquals(DataMedium.GAS, EmissionFactors.rowMedium("Gasverbrauch Kantine"));
        assertEquals(DataMedium.HEAT, EmissionFactors.rowMedium("Fernwärmezähler"));
        assertEquals(DataMedium.HEAT, EmissionFactors.rowMedium("Wärmemenge Verwaltung"));
        assertEquals(DataMedium.OIL, EmissionFactors.rowMedium("Heizöltank"));
        assertEquals(DataMedium.WATER, EmissionFactors.rowMedium("Wasserzähler"));
        assertEquals(DataMedium.COMPRESSED_AIR, EmissionFactors.rowMedium("Druckluftnetz"));
        assertEquals(DataMedium.COLD, EmissionFactors.rowMedium("Kältemaschine 1"));
        /* not a medium */
        assertNull(EmissionFactors.rowMedium("Gastronomie"));
        assertNull(EmissionFactors.rowMedium("Ölfilter"));
        assertNull(EmissionFactors.rowMedium("Wärmepumpe Halle"));
        assertNull(EmissionFactors.rowMedium("Hauptstromzähler"));
        assertNull(EmissionFactors.rowMedium("Außentemperatur"));
        assertNull(EmissionFactors.rowMedium(""));
        assertNull(EmissionFactors.rowMedium(null));
    }
}
