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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.api.JEVisUnit;
import org.jevis.commons.object.DataMedium;
import org.joda.time.DateTime;

import java.text.Normalizer;
import java.util.*;

/**
 * CO₂ factors per site and medium (tender point R17, docs/CO2-TARGETS.md 1.1 and 2.1).
 * <p>
 * An "Emission Factor" object (inherits Base Data) keeps the factor as samples of "Value" (step function, each sample
 * valid from its time stamp until the next one) for the medium of its "Medium" attribute. The factor table of a site
 * (Organization or Building) are the factors whose nearest site is that site; several factors of one medium in a
 * site: the one with the lowest id is used, the others are conflicts. A data row uses its "Emission Factor" override,
 * else the table of its nearest site that has a factor for the medium of the row (a building's factor wins over the
 * one of its organisation).
 * <p>
 * The resolution works on plain data ({@link Tree}, {@link Factor}) so it can be tested without a data source; the
 * methods taking {@link JEVisObject}s are thin adapters for the Control Center and the services.
 */
public final class EmissionFactors {

    public static final String CLASS_NAME = "Emission Factor";
    public static final String ATTRIBUTE_VALUE = "Value";
    public static final String ATTRIBUTE_SOURCE = "Source";
    public static final String ATTRIBUTE_MEDIUM = DataMedium.ATTRIBUTE_NAME;
    /** Data attribute: override of the factor (object target) */
    public static final String DATA_ATTRIBUTE_FACTOR = "Emission Factor";
    /** Data attribute: the row counts to building/site totals ("Zählt zur Summe") */
    public static final String DATA_ATTRIBUTE_COUNTS_TO_TOTAL = "Counts to Total";
    /** Data attribute: yearly targets (JSON, {@link Targets}) */
    public static final String DATA_ATTRIBUTE_TARGETS = "Targets";
    public static final List<String> SITE_CLASSES = Collections.unmodifiableList(Arrays.asList("Organization", "Building"));
    /** unit of a factor value */
    public static final String UNIT = "g/kWh";

    private static final Logger logger = LogManager.getLogger(EmissionFactors.class);
    private static final Map<String, DataMedium> PLAN_MEDIA = new HashMap<>();

    static {
        put(DataMedium.ELECTRICITY, "strom", "electricity", "elektrizitat", "power");
        /* no "biogas" / "okostrom": their factors differ from the medium's table factor, they keep the plan value unless
           a data medium is chosen explicitly */
        put(DataMedium.GAS, "gas", "erdgas", "naturalgas");
        put(DataMedium.HEAT, "warme", "fernwarme", "heat", "districtheating", "heizwarme", "nahwarme");
        put(DataMedium.COLD, "kalte", "fernkalte", "cold", "cooling", "districtcooling");
        put(DataMedium.OIL, "heizol", "ol", "oil", "heatingoil");
        put(DataMedium.STEAM, "dampf", "steam");
        put(DataMedium.COMPRESSED_AIR, "druckluft", "compressedair");
        put(DataMedium.WATER, "wasser", "water");
    }

    private EmissionFactors() {
    }

    private static void put(DataMedium medium, String... names) {
        for (String name : names) PLAN_MEDIA.put(name, medium);
    }

    /** why a row has (or has no) factor */
    public enum Reason {
        OVERRIDE, SITE_TABLE, NO_MEDIUM, NO_FACTOR
    }

    /** parent and class of objects (server objects, JEVis objects or test data) */
    public interface Tree {
        /** @return the parent id or null */
        Long parent(long id);

        /** @return the class name or null if the object is unknown */
        String className(long id);
    }

    /** one Emission Factor object as plain data */
    public static final class Factor {
        private final long id;
        private final String name;
        private final DataMedium medium;
        private final String source;
        private final String unit;
        private final NavigableMap<Long, Double> values;

        /**
         * @param unit   the unit of the values (input unit of "Value"), empty = g/kWh
         * @param values time stamp (ms) → value in the unit
         */
        public Factor(long id, String name, DataMedium medium, String source, String unit, Map<Long, Double> values) {
            this.id = id;
            this.name = name;
            this.medium = medium;
            this.source = source;
            this.unit = unit;
            this.values = values != null ? new TreeMap<>(values) : new TreeMap<>();
        }

        public long getId() {
            return id;
        }

        public String getName() {
            return name;
        }

        public DataMedium getMedium() {
            return medium;
        }

        public String getSource() {
            return source;
        }

        public String getUnit() {
            return unit;
        }

        /** @return time stamp (ms) → value in {@link #getUnit()} */
        public NavigableMap<Long, Double> getValues() {
            return Collections.unmodifiableNavigableMap(values);
        }
    }

    /** the factor table of one site */
    public static final class SiteTable {
        private final long site;
        private final Map<DataMedium, List<Factor>> byMedium = new EnumMap<>(DataMedium.class);
        private final List<Factor> all = new ArrayList<>();

        SiteTable(long site) {
            this.site = site;
        }

        public long getSite() {
            return site;
        }

        /** @return all factors of the site by id */
        public List<Factor> getFactors() {
            List<Factor> list = new ArrayList<>(all);
            list.sort(Comparator.comparingLong(Factor::getId));
            return list;
        }

        /** @return the factor used for the medium (lowest id), null if none */
        public Factor chosen(DataMedium medium) {
            List<Factor> list = medium != null ? byMedium.get(medium) : null;
            return list == null || list.isEmpty() ? null : list.get(0);
        }

        /** @return whether the factor is not used because another factor of its medium has a lower id */
        public boolean isConflict(Factor factor) {
            Factor chosen = chosen(factor.getMedium());
            return chosen != null && chosen.getId() != factor.getId();
        }

        void add(Factor factor) {
            all.add(factor);
            if (factor.getMedium() == null) return;
            List<Factor> list = byMedium.computeIfAbsent(factor.getMedium(), k -> new ArrayList<>());
            list.add(factor);
            list.sort(Comparator.comparingLong(Factor::getId));
        }
    }

    /** the factor of a row and why */
    public static final class Resolution {
        private final Factor factor;
        private final Reason reason;

        public Resolution(Factor factor, Reason reason) {
            this.factor = factor;
            this.reason = reason;
        }

        /** @return the factor, null for {@link Reason#NO_MEDIUM} and {@link Reason#NO_FACTOR} */
        public Factor getFactor() {
            return factor;
        }

        public Reason getReason() {
            return reason;
        }
    }

    /** the effective factor of an action plan medium (docs/CO2-TARGETS.md 4) */
    public static final class Effective {
        private final double kgPerKwh;
        private final Factor factor;
        private final Long validFrom;

        Effective(double kgPerKwh, Factor factor, Long validFrom) {
            this.kgPerKwh = kgPerKwh;
            this.factor = factor;
            this.validFrom = validFrom;
        }

        public double getKgPerKwh() {
            return kgPerKwh;
        }

        /** @return the table factor */
        public Factor getFactor() {
            return factor;
        }

        /** @return the time stamp (ms) of the value used */
        public Long getValidFrom() {
            return validFrom;
        }
    }

    // ---------------------------------------------------------------- sites and tables

    /** @return the nearest Organization or Building at or above the object, null if none */
    public static Long nearestSite(Tree tree, long id) {
        List<Long> chain = siteChain(tree, id);
        return chain.isEmpty() ? null : chain.get(0);
    }

    /** @return the Organizations and Buildings at or above the object, nearest first */
    public static List<Long> siteChain(Tree tree, long id) {
        List<Long> sites = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            if (SITE_CLASSES.contains(tree.className(current))) sites.add(current);
            current = tree.parent(current);
        }
        return sites;
    }

    /** @return the factor tables by site id; a factor belongs to its nearest site, factors outside a site are left out */
    public static Map<Long, SiteTable> tables(Tree tree, Collection<Factor> factors) {
        Map<Long, SiteTable> tables = new HashMap<>();
        for (Factor factor : factors) {
            Long site = nearestSite(tree, factor.getId());
            if (site == null) continue;
            tables.computeIfAbsent(site, SiteTable::new).add(factor);
        }
        return tables;
    }

    /**
     * The factor of a data row.
     *
     * @param rowId    the row (its site chain is used)
     * @param override the factor named in the row's "Emission Factor" attribute (resolved by the caller, null if
     *                 none or not a known factor)
     * @param medium   the medium of the row, null if unknown
     * @param tables   {@link #tables(Tree, Collection)}
     */
    public static Resolution resolve(Tree tree, long rowId, Factor override, DataMedium medium, Map<Long, SiteTable> tables) {
        if (override != null) return new Resolution(override, Reason.OVERRIDE);
        if (medium == null) return new Resolution(null, Reason.NO_MEDIUM);
        Factor factor = tableFactor(tree, rowId, medium, tables);
        return factor != null ? new Resolution(factor, Reason.SITE_TABLE) : new Resolution(null, Reason.NO_FACTOR);
    }

    /** @return the table factor for the medium from the nearest site of the object that has one, null if none */
    public static Factor tableFactor(Tree tree, long id, DataMedium medium, Map<Long, SiteTable> tables) {
        if (medium == null) return null;
        for (Long site : siteChain(tree, id)) {
            SiteTable table = tables.get(site);
            Factor factor = table != null ? table.chosen(medium) : null;
            if (factor != null) return factor;
        }
        return null;
    }

    // ---------------------------------------------------------------- values and units

    /** @return the factor in g/kWh valid at the time (last sample at or before it), null before the first sample or for an unknown unit */
    public static Double valueAt(Factor factor, long time) {
        if (factor == null) return null;
        Map.Entry<Long, Double> entry = factor.values.floorEntry(time);
        Double toGrams = gramsPerKwh(factor.getUnit());
        if (entry == null || entry.getValue() == null || toGrams == null || !Double.isFinite(entry.getValue())) return null;
        return entry.getValue() * toGrams;
    }

    /** @return the time stamp (ms) of the sample valid at the time, null before the first sample */
    public static Long validFrom(Factor factor, long time) {
        if (factor == null) return null;
        Map.Entry<Long, Double> entry = factor.values.floorEntry(time);
        return entry != null ? entry.getKey() : null;
    }

    /**
     * @return the multiplier from the unit of a factor to g/kWh ({@code g/kWh}, {@code kg/kWh} = {@code t/MWh},
     * {@code g/MWh}, {@code kg/MWh}, {@code t/GWh}); 1 for an empty unit, null if unknown
     */
    public static Double gramsPerKwh(String unit) {
        String u = normaliseUnit(unit);
        if (u.isEmpty()) return 1d;
        int slash = u.indexOf('/');
        if (slash <= 0 || slash == u.length() - 1) return null;
        Double mass = massInGrams(u.substring(0, slash));
        Double energy = kwhFactor(u.substring(slash + 1));
        if (mass == null || energy == null) return null;
        return mass / energy;
    }

    private static Double massInGrams(String unit) {
        switch (unit) {
            case "g":
                return 1d;
            case "kg":
                return 1000d;
            case "t":
                return 1_000_000d;
            default:
                return null;
        }
    }

    /** @return the conversion of an energy unit to kWh (Wh 0.001, kWh 1, MWh 1000, GWh 1000000), null if not an energy unit */
    public static Double kwhFactor(String unit) {
        String u = normaliseUnit(unit).toLowerCase(Locale.ROOT);
        switch (u) {
            case "wh":
                return 0.001;
            case "kwh":
                return 1d;
            case "mwh":
                return 1000d;
            case "gwh":
                return 1_000_000d;
            default:
                return null;
        }
    }

    /** blanks and the substance (CO₂, CO2e) removed: "kg CO₂/kWh" → "kg/kWh" */
    private static String normaliseUnit(String unit) {
        if (unit == null) return "";
        String u = unit.replaceAll("\\s+", "");
        u = u.replaceAll("(?i)co(2|₂)(-?eq|e)?", "");
        return u.trim();
    }

    // ---------------------------------------------------------------- action plan media

    /**
     * @return the {@link DataMedium} of an action plan medium name (Strom/Electricity, Gas/Erdgas, Wärme/Fernwärme/Heat,
     * Kälte/Cold, Heizöl/Öl/Oil, Dampf, Druckluft, Wasser; case and umlauts ignored; also a single word of the name
     * or the enum name), null if none matches
     */
    public static DataMedium planMedium(String planMediumName) {
        if (planMediumName == null || planMediumName.trim().isEmpty()) return null;
        DataMedium exact = DataMedium.parse(planMediumName.trim().replace(' ', '_'));
        if (exact != null) return exact;
        String whole = fold(planMediumName).replaceAll("[^a-z]", "");
        DataMedium medium = PLAN_MEDIA.get(whole);
        if (medium != null) return medium;
        for (String word : fold(planMediumName).split("[^a-z]+")) {
            medium = PLAN_MEDIA.get(word);
            if (medium != null) return medium;
        }
        return null;
    }

    /** word beginnings for row names ("Stromzähler", "Gasverbrauch"); longer ones first, no "öl" (Ölfilter) */
    private static final String[][] ROW_PREFIXES = {
            {"fernwarme", "HEAT"}, {"heizwarme", "HEAT"}, {"nahwarme", "HEAT"}, {"fernkalte", "COLD"},
            {"druckluft", "COMPRESSED_AIR"}, {"heizol", "OIL"}, {"erdgas", "GAS"}, {"elektr", "ELECTRICITY"},
            {"strom", "ELECTRICITY"}, {"wasser", "WATER"}, {"warme", "HEAT"}, {"kalte", "COLD"}, {"dampf", "STEAM"},
            {"gas", "GAS"}};

    /**
     * A medium suggested by the name of a data row or folder: {@link #planMedium(String)}, else a word that starts with
     * a medium ("Stromzähler Halle", "Gasverbrauch"; not "Gast…", "Wärmepumpe…"); compounds with the medium inside ("Hauptstromzähler",
     * "Warmwasser") are not matched.
     *
     * @return the medium or null
     */
    public static DataMedium rowMedium(String name) {
        DataMedium medium = planMedium(name);
        if (medium != null || name == null) return medium;
        for (String word : fold(name).split("[^a-z]+")) {
            /* Gastronomie; a heat pump row is mostly its electricity */
            if (word.startsWith("gast") || word.startsWith("warmepumpe")) continue;
            for (String[] prefix : ROW_PREFIXES) {
                if (word.startsWith(prefix[0])) return DataMedium.valueOf(prefix[1]);
            }
        }
        return null;
    }

    /** @return the stored {@code dataMedium} of a plan medium if valid, else the match by name */
    public static DataMedium planMedium(String dataMedium, String planMediumName) {
        DataMedium stored = DataMedium.parse(dataMedium);
        return stored != null ? stored : planMedium(planMediumName);
    }

    /** lower case without accents; ä/ae → a, ö/oe → o, ü/ue → u, ß → ss */
    static String fold(String text) {
        String lower = text.toLowerCase(Locale.ROOT).replace("ß", "ss");
        String plain = Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return plain.replace("ae", "a").replace("oe", "o").replace("ue", "u");
    }

    /**
     * The effective factor of an action plan medium: the table factor of the plan's site chain for the medium, valid at
     * the time, in kg/kWh.
     *
     * @return null if the site table has no factor (valid at the time) for the medium: the plan's own value applies
     */
    public static Effective effective(Tree tree, long planId, DataMedium medium, Map<Long, SiteTable> tables, long time) {
        Factor factor = tableFactor(tree, planId, medium, tables);
        Double grams = valueAt(factor, time);
        if (grams == null) return null;
        return new Effective(grams / 1000d, factor, validFrom(factor, time));
    }

    // ---------------------------------------------------------------- JEVis adapters

    /** {@link Tree} over a JEVis data source */
    public static Tree tree(JEVisDataSource ds) {
        return new Tree() {
            private final Map<Long, JEVisObject> cache = new HashMap<>();

            private JEVisObject get(long id) {
                return cache.computeIfAbsent(id, k -> {
                    try {
                        return ds.getObject(k);
                    } catch (Exception e) {
                        return null;
                    }
                });
            }

            @Override
            public Long parent(long id) {
                try {
                    JEVisObject object = get(id);
                    List<JEVisObject> parents = object != null ? object.getParents() : null;
                    return parents == null || parents.isEmpty() ? null : parents.get(0).getID();
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            public String className(long id) {
                try {
                    JEVisObject object = get(id);
                    return object != null ? object.getJEVisClassName() : null;
                } catch (Exception e) {
                    return null;
                }
            }
        };
    }

    /** @return all Emission Factor objects of the data source the user may read, as plain data */
    public static List<Factor> factors(JEVisDataSource ds) {
        List<Factor> result = new ArrayList<>();
        try {
            JEVisClass factorClass = ds.getJEVisClass(CLASS_NAME);
            if (factorClass == null) return result;
            for (JEVisObject object : ds.getObjects(factorClass, false)) {
                Factor factor = factor(object);
                if (factor != null) result.add(factor);
            }
        } catch (Exception e) {
            logger.warn("Could not read the emission factors", e);
        }
        return result;
    }

    /** @return the Emission Factor object as plain data, null if it cannot be read */
    public static Factor factor(JEVisObject object) {
        try {
            Map<Long, Double> values = new HashMap<>();
            String unit = null;
            JEVisAttribute value = object.getAttribute(ATTRIBUTE_VALUE);
            if (value != null) {
                JEVisUnit input = value.getInputUnit();
                unit = input != null ? input.getLabel() : null;
                if (unit == null || unit.trim().isEmpty()) {
                    JEVisUnit display = value.getDisplayUnit();
                    unit = display != null ? display.getLabel() : null;
                }
                for (JEVisSample sample : value.getAllSamples()) {
                    try {
                        values.put(sample.getTimestamp().getMillis(), sample.getValueAsDouble());
                    } catch (Exception e) {
                        /* not a number */
                    }
                }
            }
            return new Factor(object.getID(), object.getName(), DataMedium.parse(latest(object, ATTRIBUTE_MEDIUM)),
                    latest(object, ATTRIBUTE_SOURCE), unit, values);
        } catch (Exception e) {
            logger.warn("Could not read emission factor {}", object, e);
            return null;
        }
    }

    private static String latest(JEVisObject object, String attribute) throws Exception {
        JEVisAttribute a = object.getAttribute(attribute);
        if (a == null || !a.hasSample()) return null;
        JEVisSample sample = a.getLatestSample();
        return sample != null ? sample.getValueAsString() : null;
    }

    /**
     * The factor of a data row (Data, Clean Data, …): its "Emission Factor" override (of the row, else of its parent
     * data object), else the site table by medium.
     */
    public static Resolution factorFor(JEVisObject row) {
        try {
            JEVisDataSource ds = row.getDataSource();
            List<Factor> factors = factors(ds);
            Map<Long, Factor> byId = new HashMap<>();
            for (Factor f : factors) byId.put(f.getId(), f);
            Tree tree = tree(ds);
            Factor override = null;
            String target = ownOrParent(row, DATA_ATTRIBUTE_FACTOR);
            Long overrideId = targetId(target);
            if (overrideId != null) override = byId.get(overrideId);
            return resolve(tree, row.getID(), override, DataMedium.of(row), tables(tree, factors));
        } catch (Exception e) {
            logger.warn("Could not determine the emission factor of {}", row, e);
            return new Resolution(null, Reason.NO_FACTOR);
        }
    }

    /** @return the factor in g/kWh valid at the time, null if none */
    public static Double valueAt(JEVisObject factorObject, DateTime time) {
        Factor factor = factor(factorObject);
        return factor != null && time != null ? valueAt(factor, time.getMillis()) : null;
    }

    /**
     * The effective factor of an action plan medium (docs/CO2-TARGETS.md 4) for the Control Center.
     *
     * @param plan           the action plan object
     * @param dataMedium     the stored {@code dataMedium} of the plan medium, may be null
     * @param planMediumName the name of the plan medium
     * @return null if the plan's own value applies
     */
    public static Effective effectiveForPlan(JEVisObject plan, String dataMedium, String planMediumName, DateTime time) {
        try {
            DataMedium medium = planMedium(dataMedium, planMediumName);
            if (medium == null) return null;
            JEVisDataSource ds = plan.getDataSource();
            Tree tree = tree(ds);
            return effective(tree, plan.getID(), medium, tables(tree, factors(ds)), time.getMillis());
        } catch (Exception e) {
            logger.warn("Could not determine the CO2 factor of medium {} of plan {}", planMediumName, plan, e);
            return null;
        }
    }

    /** @return the latest value of the attribute of the object, else of its parent data object (Clean Data → Data) */
    static String ownOrParent(JEVisObject object, String attribute) throws Exception {
        String own = latest(object, attribute);
        if (own != null && !own.trim().isEmpty()) return own;
        List<JEVisObject> parents = object.getParents();
        JEVisObject parent = parents == null || parents.isEmpty() ? null : parents.get(0);
        if (parent != null && parent.getAttribute(ATTRIBUTE_VALUE) != null) {
            String inherited = latest(parent, attribute);
            if (inherited != null && !inherited.trim().isEmpty()) return inherited;
        }
        return null;
    }

    /** @return the object id of a target {@code "<id>[:<attribute>]"}, null if empty or invalid */
    public static Long targetId(String target) {
        if (target == null) return null;
        String id = target.split("[:;]")[0].trim();
        try {
            return id.isEmpty() ? null : Long.parseLong(id);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
