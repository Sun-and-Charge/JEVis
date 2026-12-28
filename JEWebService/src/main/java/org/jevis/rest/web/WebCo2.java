/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.web;

import com.fasterxml.jackson.databind.node.TextNode;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.co2.EmissionFactors;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.iso.Medium;
import org.jevis.commons.object.DataMedium;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.json.JsonUnit;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.joda.time.format.DateTimeFormat;

import java.util.*;

/**
 * Shared model of the CO₂ endpoints (tender point R17, docs/CO2-TARGETS.md): the factor table ({@link EmissionFactors}
 * on the objects of the request), the consumption rows of a site with their medium, unit, factor and CO₂ calculation,
 * the monthly sums of rows and the effective CO₂ factor of action plan media. Works on a {@link WebObjects.Env} so it
 * can be tested without a database; only objects the user may read are used.
 */
final class WebCo2 {

    static final String CLASS_FACTOR = EmissionFactors.CLASS_NAME;
    static final String CLASS_BASE_DATA_DIRECTORY = "Base Data Directory";
    static final String CLASS_DATA_DIRECTORY = "Data Directory";
    static final String CLASS_CALCULATION_DIRECTORY = "Calculation Directory";
    static final String CLASS_OUTPUT = "Output";
    static final String CLASS_MEASUREMENT_INSTRUMENT = "Measurement Instrument";
    static final String ATTRIBUTE_OUTPUT = "Output";
    static final String ATTRIBUTE_ENABLED = "Enabled";
    static final String ATTRIBUTE_QUANTITY = "Value is a Quantity";
    static final String ATTRIBUTE_DIFFERENTIAL = "Conversion to Differential";
    static final String ATTRIBUTE_ONLINE_ID = "Online ID";
    static final String ATTRIBUTE_MEDIUM = EmissionFactors.ATTRIBUTE_MEDIUM;
    static final String ATTRIBUTE_SOURCE = EmissionFactors.ATTRIBUTE_SOURCE;
    static final String ATTRIBUTE_FACTOR = EmissionFactors.DATA_ATTRIBUTE_FACTOR;
    static final String ATTRIBUTE_COUNTS = EmissionFactors.DATA_ATTRIBUTE_COUNTS_TO_TOTAL;
    static final String ATTRIBUTE_TARGETS = EmissionFactors.DATA_ATTRIBUTE_TARGETS;
    static final String INPUT_CONSUMPTION = "verbrauch";
    static final String INPUT_FACTOR = "faktor";
    static final String CO2_UNIT = "kg";
    static final String PREFIX = "CO₂ - ";

    /** status of a row (docs/CO2-TARGETS.md 2.2) */
    static final String OK = "OK", MISSING = "MISSING", CHANGED = "CHANGED", NO_ENERGY_UNIT = "NO_ENERGY_UNIT";

    private WebCo2() {
    }

    // ---------------------------------------------------------------- errors

    /** {@code {"messages": [...]}} with the status (E2 format) */
    static WebEdit.Stop stop(int status, String... messages) {
        return new WebEdit.Stop(reply(status, Arrays.asList(messages)));
    }

    static WebEdit.Reply reply(int status, List<String> messages) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messages", messages);
        return new WebEdit.Reply(status, body);
    }

    /** the readable object outside the recycle bin, else 404 */
    static JsonObject require(WebObjects.Env env, long id) throws WebEdit.Stop {
        JsonObject object = WebObjects.readable(env, id);
        if (object == null) throw stop(404, "Object not found");
        return object;
    }

    /** a readable Organization or Building, else 404 */
    static JsonObject requireSite(WebObjects.Env env, long id) throws WebEdit.Stop {
        JsonObject site = require(env, id);
        if (!EmissionFactors.SITE_CLASSES.contains(site.getJevisClass())) throw stop(404, "Not a site (organisation or building)");
        return site;
    }

    // ---------------------------------------------------------------- one calculation that makes a CO₂ row

    static final class Calc {
        final JsonObject calc;
        final long rowId;
        final JsonObject factorInput;
        final Long factorId;
        final String expression;
        final JsonObject output;
        final Long outputRowId;

        Calc(JsonObject calc, long rowId, JsonObject factorInput, Long factorId, String expression, JsonObject output, Long outputRowId) {
            this.calc = calc;
            this.rowId = rowId;
            this.factorInput = factorInput;
            this.factorId = factorId;
            this.expression = expression;
            this.output = output;
            this.outputRowId = outputRowId;
        }
    }

    /** one consumption row (Clean Data with "Value is a Quantity") */
    static final class Row {
        final JsonObject clean;
        final JsonObject data;
        String name;
        DataMedium medium;
        String unit;
        Double kwhFactor;
        boolean counts;
        /** tender point 15: the row is the direct target of a link in the view scope asked for, so it counts there */
        boolean linked;
        EmissionFactors.Resolution resolution;
        Calc calc;
        String status;
        boolean nested;

        Row(JsonObject clean, JsonObject data) {
            this.clean = clean;
            this.data = data;
        }

        long dataId() {
            return data != null ? data.getId() : clean.getId();
        }

        /** the clean data row of the CO₂ row (else its data row), null without CO₂ calculation */
        Long co2RowId;
    }

    // ---------------------------------------------------------------- model

    /** factors, calculations and rows of one request, read on first use */
    static final class Model {
        final WebObjects.Ctx ctx;
        final WebObjects.Env env;
        final EmissionFactors.Tree tree;
        private List<JsonObject> readable;
        private List<EmissionFactors.Factor> factors;
        private Map<Long, EmissionFactors.Factor> factorById;
        private Map<Long, EmissionFactors.SiteTable> tables;
        private Map<Long, Calc> calcByRow;
        private Set<Long> co2RowIds;
        private Map<Long, String> meterClassByTarget;

        Model(WebObjects.Ctx ctx) {
            this.ctx = ctx;
            this.env = ctx.env;
            this.tree = new EmissionFactors.Tree() {
                @Override
                public Long parent(long id) {
                    return env.parent(id);
                }

                @Override
                public String className(long id) {
                    JsonObject object = env.object(id);
                    return object != null ? object.getJevisClass() : null;
                }
            };
        }

        /** readable objects outside the recycle bin */
        List<JsonObject> readable() {
            if (readable == null) {
                readable = new ArrayList<>();
                for (JsonObject object : env.objects()) {
                    if (!WebObjects.deleted(object) && env.canRead(object)) readable.add(object);
                }
                readable.sort(Comparator.comparingLong(JsonObject::getId));
            }
            return readable;
        }

        List<JsonObject> readableOfClass(String cls) {
            List<JsonObject> result = new ArrayList<>();
            for (JsonObject object : readable()) {
                if (cls.equals(object.getJevisClass())) result.add(object);
            }
            return result;
        }

        void invalidate() {
            readable = null;
            factors = null;
            factorById = null;
            tables = null;
            calcByRow = null;
            co2RowIds = null;
        }

        List<EmissionFactors.Factor> factors() throws Exception {
            if (factors == null) {
                factors = new ArrayList<>();
                List<JsonObject> objects = readableOfClass(CLASS_FACTOR);
                List<Long> ids = ids(objects);
                Map<Long, String> media = env.latestValues(ids, ATTRIBUTE_MEDIUM);
                Map<Long, String> sources = env.latestValues(ids, ATTRIBUTE_SOURCE);
                for (JsonObject object : objects) {
                    Map<Long, Double> values = new HashMap<>();
                    for (JsonSample sample : env.samples(object.getId(), WebObjects.ATTRIBUTE_VALUE, null, null, Long.MAX_VALUE)) {
                        Double value = number(sample.getValue());
                        if (value != null) values.put(JsonFactory.sampleDTF.parseDateTime(sample.getTs()).getMillis(), value);
                    }
                    factors.add(new EmissionFactors.Factor(object.getId(), WebObjects.localName(object, ctx.lang),
                            DataMedium.parse(media.get(object.getId())), sources.get(object.getId()),
                            unit(env, object.getId()), values));
                }
                factorById = new HashMap<>();
                for (EmissionFactors.Factor f : factors) factorById.put(f.getId(), f);
                tables = EmissionFactors.tables(tree, factors);
            }
            return factors;
        }

        EmissionFactors.Factor factor(Long id) throws Exception {
            factors();
            return id != null ? factorById.get(id) : null;
        }

        Map<Long, EmissionFactors.SiteTable> tables() throws Exception {
            factors();
            return tables;
        }

        /** the factors whose nearest site is the site, by id */
        List<EmissionFactors.Factor> siteFactors(long site) throws Exception {
            EmissionFactors.SiteTable table = tables().get(site);
            return table != null ? table.getFactors() : new ArrayList<>();
        }

        /** CO₂ calculations (inputs {@code verbrauch} and {@code faktor}) by the id of the consumption row */
        Map<Long, Calc> calcs() throws Exception {
            if (calcByRow == null) {
                calcByRow = new HashMap<>();
                co2RowIds = new HashSet<>();
                List<JsonObject> calcs = readableOfClass(WebObjects.CLASS_CALCULATION);
                Map<Long, List<JsonObject>> inputs = new HashMap<>();
                Map<Long, JsonObject> outputs = new HashMap<>();
                List<Long> inputIds = new ArrayList<>(), outputIds = new ArrayList<>();
                for (JsonObject calc : calcs) {
                    List<JsonObject> list = WebObjects.inputs(env, calc.getId());
                    inputs.put(calc.getId(), list);
                    inputIds.addAll(ids(list));
                    List<JsonObject> outs = WebDataSettings.outputs(env, calc.getId());
                    if (!outs.isEmpty()) {
                        outputs.put(calc.getId(), outs.get(0));
                        outputIds.add(outs.get(0).getId());
                    }
                }
                Map<Long, String> identifiers = env.latestValues(inputIds, WebObjects.INPUT_IDENTIFIER);
                Map<Long, String> targets = env.latestValues(inputIds, WebObjects.INPUT_DATA);
                Map<Long, String> outputTargets = env.latestValues(outputIds, ATTRIBUTE_OUTPUT);
                Map<Long, String> expressions = env.latestValues(ids(calcs), WebObjects.ATTRIBUTE_EXPRESSION);
                for (JsonObject calc : calcs) {
                    JsonObject consumption = null, factor = null;
                    for (JsonObject input : inputs.get(calc.getId())) {
                        String identifier = identifiers.get(input.getId());
                        if (INPUT_CONSUMPTION.equals(identifier) && consumption == null) consumption = input;
                        if (INPUT_FACTOR.equals(identifier) && factor == null) factor = input;
                    }
                    if (consumption == null || factor == null) continue;
                    Long rowId = EmissionFactors.targetId(targets.get(consumption.getId()));
                    if (rowId == null || calcByRow.containsKey(rowId)) continue;
                    JsonObject output = outputs.get(calc.getId());
                    Long outputRow = output != null ? EmissionFactors.targetId(outputTargets.get(output.getId())) : null;
                    calcByRow.put(rowId, new Calc(calc, rowId, factor, EmissionFactors.targetId(targets.get(factor.getId())),
                            expressions.get(calc.getId()), output, outputRow));
                    if (outputRow != null) {
                        co2RowIds.add(outputRow);
                        for (Long child : env.children(outputRow)) co2RowIds.add(child);
                    }
                }
            }
            return calcByRow;
        }

        /** whether the row is a CO₂ row (output of a CO₂ calculation or its clean data) */
        boolean isCo2Row(long id) throws Exception {
            calcs();
            return co2RowIds.contains(id);
        }

        /** the clean data row of the CO₂ row of a calculation (else its data row), null if none */
        Long co2Row(Calc calc) {
            if (calc == null || calc.outputRowId == null) return null;
            JsonObject output = WebObjects.readable(env, calc.outputRowId);
            if (output == null) return null;
            for (JsonObject child : WebObjects.readableChildren(env, output.getId())) {
                if (WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) return child.getId();
            }
            return output.getId();
        }

        /** meter class name by the id of the data row its "Online ID" points to */
        Map<Long, String> meterClasses() throws Exception {
            if (meterClassByTarget == null) {
                meterClassByTarget = new HashMap<>();
                List<JsonObject> meters = new ArrayList<>();
                for (JsonObject object : env.objects()) {
                    if (!WebObjects.deleted(object) && ctx.isA(object.getJevisClass(), CLASS_MEASUREMENT_INSTRUMENT)) meters.add(object);
                }
                Map<Long, String> online = env.latestValues(ids(meters), ATTRIBUTE_ONLINE_ID);
                for (JsonObject meter : meters) {
                    Long target = EmissionFactors.targetId(online.get(meter.getId()));
                    if (target != null) meterClassByTarget.putIfAbsent(target, meter.getJevisClass());
                }
            }
            return meterClassByTarget;
        }

        /**
         * The consumption rows below the object (Clean Data with "Value is a Quantity", CO₂ rows excluded) with medium,
         * unit, factor, CO₂ calculation, status and the nested warning.
         */
        List<Row> rows(long below) throws Exception {
            List<Row> rows = new ArrayList<>();
            List<JsonObject> cleans = new ArrayList<>();
            /* tender point 15: a view scope (cost centre, view, plant) also holds the rows its links point to */
            Set<Long> roots = new HashSet<>();
            roots.add(below);
            JsonObject scope = env.object(below);
            Set<Long> direct = new HashSet<>();
            if (scope != null && WebObjects.followsLinks(ctx, scope.getJevisClass())) {
                direct.addAll(WebObjects.linkedTargets(env, below));
                if (WebObjects.CLASS_LINK.equals(scope.getJevisClass())) {
                    Long target = env.linkTarget(below);
                    if (target != null) direct.add(target);
                }
                roots.addAll(direct);
            }
            for (JsonObject object : readableOfClass(WebObjects.CLASS_CLEAN_DATA)) {
                if (!WebObjects.atOrBelowAny(env, object.getId(), roots) || isCo2Row(object.getId())) continue;
                /* a Clean Data row below another one (e.g. "Stundendaten") is a second view of the same consumption */
                Long parent = env.parent(object.getId());
                JsonObject p = parent != null ? env.object(parent) : null;
                if (p != null && WebObjects.CLASS_CLEAN_DATA.equals(p.getJevisClass())) continue;
                cleans.add(object);
            }
            Map<Long, String> quantity = env.latestValues(ids(cleans), ATTRIBUTE_QUANTITY);
            for (JsonObject clean : cleans) {
                if (!WebAdmin.bool(quantity.get(clean.getId()))) continue;
                rows.add(new Row(clean, dataOf(clean)));
            }
            fill(rows);
            /* a row a link points to directly was placed in the view on purpose: it counts there without "Counts to Total" */
            for (Row r : rows) r.linked = direct.contains(r.clean.getId()) || (r.data != null && direct.contains(r.data.getId()));
            /* by the folders above the row, then its name (as in the tree) */
            Map<Long, List<String>> paths = new HashMap<>();
            for (Row r : rows) {
                long id = (r.data != null ? r.data : r.clean).getId();
                paths.put(r.clean.getId(), WebDataSettings.pathNames(ctx, id));
            }
            rows.sort(Comparator.comparing((Row r) -> paths.get(r.clean.getId()), NaturalOrder::comparePaths)
                    .thenComparing(r -> r.name, NaturalOrder.NAMES)
                    .thenComparingLong(r -> r.clean.getId()));
            return rows;
        }

        /**
         * The data row a Clean Data row belongs to: the first parent that is a data row but no Clean Data (a Clean Data
         * row below another one, e.g. "Stundendaten", belongs to the Data row above both); null if none is readable.
         */
        JsonObject dataOf(JsonObject clean) throws Exception {
            Long parent = env.parent(clean.getId());
            for (int depth = 0; parent != null && depth < 16; depth++) {
                JsonObject p = WebObjects.readable(env, parent);
                if (p == null || !WebDataSettings.isDataRow(ctx, p.getJevisClass())) return null;
                if (!WebObjects.CLASS_CLEAN_DATA.equals(p.getJevisClass())) return p;
                parent = env.parent(p.getId());
            }
            return null;
        }

        /** a single row: a Clean Data row, or a data row (its first Clean Data child if it has one) */
        Row row(JsonObject object) throws Exception {
            JsonObject clean = object;
            if (!WebObjects.CLASS_CLEAN_DATA.equals(object.getJevisClass())) {
                for (JsonObject child : WebObjects.readableChildren(env, object.getId())) {
                    if (WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) {
                        clean = child;
                        break;
                    }
                }
            }
            JsonObject data = null;
            if (clean != object) {
                data = object;
            } else {
                data = dataOf(clean);
            }
            Row row = new Row(clean, data);
            fill(Collections.singletonList(row));
            return row;
        }

        private void fill(List<Row> rows) throws Exception {
            Set<Long> ids = new LinkedHashSet<>();
            for (Row row : rows) {
                ids.add(row.clean.getId());
                if (row.data != null) ids.add(row.data.getId());
            }
            Map<Long, String> media = env.latestValues(ids, ATTRIBUTE_MEDIUM);
            Map<Long, String> overrides = env.latestValues(ids, ATTRIBUTE_FACTOR);
            Map<Long, String> counts = env.latestValues(ids, ATTRIBUTE_COUNTS);
            Map<Long, Calc> calcs = calcs();
            for (Row row : rows) {
                JsonObject named = row.data != null ? row.data : row.clean;
                row.name = WebObjects.localName(named, ctx.lang);
                row.medium = medium(row, media);
                row.unit = unit(env, row.clean.getId());
                row.kwhFactor = EmissionFactors.kwhFactor(row.unit);
                row.counts = WebAdmin.bool(ownOrParent(row, counts));
                EmissionFactors.Factor override = factor(EmissionFactors.targetId(ownOrParent(row, overrides)));
                row.resolution = EmissionFactors.resolve(tree, row.clean.getId(), override, row.medium, tables());
                row.calc = calcs.get(row.clean.getId());
                if (row.calc == null && row.data != null) row.calc = calcs.get(row.data.getId());
                row.co2RowId = co2Row(row.calc);
                row.status = status(row);
            }
            /* nested: a counted row above or below another counted row of the same medium */
            for (Row row : rows) {
                if (!row.counts) continue;
                for (Row other : rows) {
                    if (other == row || !other.counts || other.dataId() == row.dataId() || other.medium != row.medium) continue;
                    if (WebObjects.atOrBelow(env, other.dataId(), row.dataId()) || WebObjects.atOrBelow(env, row.dataId(), other.dataId())) {
                        row.nested = true;
                        break;
                    }
                }
            }
        }

        private DataMedium medium(Row row, Map<Long, String> media) throws Exception {
            DataMedium medium = DataMedium.parse(media.get(row.clean.getId()));
            if (medium == null && row.data != null) medium = DataMedium.parse(media.get(row.data.getId()));
            if (medium != null) return medium;
            Map<Long, String> meters = meterClasses();
            medium = DataMedium.fromMeterClass(meters.get(row.clean.getId()));
            if (medium == null && row.data != null) medium = DataMedium.fromMeterClass(meters.get(row.data.getId()));
            if (medium != null) return medium;
            Long current = env.parent(row.dataId());
            for (int depth = 0; current != null && depth < 10; depth++) {
                JsonObject object = env.object(current);
                if (object == null) break;
                medium = DataMedium.fromMeterClass(object.getJevisClass());
                if (medium != null) return medium;
                current = env.parent(current);
            }
            return null;
        }
    }

    /** the value of the clean row, else of its data row; null if both are empty */
    static String ownOrParent(Row row, Map<Long, String> values) {
        String own = values.get(row.clean.getId());
        if (own != null && !own.trim().isEmpty()) return own;
        String parent = row.data != null ? values.get(row.data.getId()) : null;
        return parent != null && !parent.trim().isEmpty() ? parent : null;
    }

    static String status(Row row) {
        if (row.kwhFactor == null) return NO_ENERGY_UNIT;
        if (row.resolution.getFactor() == null) return row.resolution.getReason().name();
        if (row.calc == null) return MISSING;
        if (!Objects.equals(row.calc.factorId, row.resolution.getFactor().getId())) return CHANGED;
        if (!expression(row.kwhFactor).equals(row.calc.expression != null ? row.calc.expression.trim() : null)) return CHANGED;
        return OK;
    }

    /** {@code #{verbrauch} * #{faktor} * <k> / 1000}: kg from the consumption in the unit and the factor in g/kWh */
    static String expression(double kwhFactor) {
        return "#{" + INPUT_CONSUMPTION + "} * #{" + INPUT_FACTOR + "} * " + WebDataSettings.plain(kwhFactor) + " / 1000";
    }

    // ---------------------------------------------------------------- helpers

    static List<Long> ids(Collection<JsonObject> objects) {
        List<Long> ids = new ArrayList<>();
        for (JsonObject object : objects) ids.add(object.getId());
        return ids;
    }

    static Double number(String text) {
        if (text == null) return null;
        try {
            double value = Double.parseDouble(text.trim());
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** the unit label of "Value": input unit (the unit of the stored values), else display unit; null if none */
    static String unit(WebObjects.Env env, long id) {
        JsonAttribute a = WebObjects.attribute(env, id, WebObjects.ATTRIBUTE_VALUE);
        if (a == null) return null;
        for (JsonUnit unit : Arrays.asList(a.getInputUnit(), a.getDisplayUnit())) {
            if (unit != null && unit.getLabel() != null && !unit.getLabel().trim().isEmpty()) return unit.getLabel().trim();
        }
        return null;
    }

    /** a unit from its label (as the generic form stores it) */
    static JsonUnit unitOf(String label) {
        try {
            return WebObjects.unit(TextNode.valueOf(label));
        } catch (WebEdit.Stop e) {
            return null;
        }
    }


    /** the time zone of a site (its Work Days / Time Zone, inherited), else the request's */
    static DateTimeZone zone(WebObjects.Ctx ctx, JsonObject site) {
        DateTimeZone zone = null;
        try {
            zone = site != null ? ctx.env.siteZone(site) : null;
        } catch (Exception e) {
            zone = null;
        }
        return zone != null ? zone : ctx.zone;
    }

    /** the time zone of the site an object belongs to */
    static DateTimeZone zoneOfSite(Model model, long objectId) {
        Long siteId = EmissionFactors.nearestSite(model.tree, objectId);
        return zone(model.ctx, siteId != null ? model.ctx.env.object(siteId) : null);
    }

    /** the date of a time stamp in the zone, yyyy-MM-dd */
    static String date(long millis, DateTimeZone zone) {
        return DateTimeFormat.forPattern("yyyy-MM-dd").print(new DateTime(millis, zone));
    }

    /** the period of a row: its "Period", else the sample rate of "Value", else PT15M */
    static String period(WebObjects.Env env, long id) throws Exception {
        String period = WebObjects.latestValue(env, id, WebObjects.ATTRIBUTE_PERIOD);
        try {
            if (period != null && !Period.parse(period.trim()).equals(Period.ZERO)) return Period.parse(period.trim()).toString();
        } catch (Exception e) {
            /* next */
        }
        JsonAttribute value = WebObjects.attribute(env, id, WebObjects.ATTRIBUTE_VALUE);
        if (value != null && value.getInputSampleRate() != null && !value.getInputSampleRate().trim().isEmpty()) {
            try {
                if (!Period.parse(value.getInputSampleRate().trim()).equals(Period.ZERO)) return value.getInputSampleRate().trim();
            } catch (Exception e) {
                /* default */
            }
        }
        return WebObjects.DEFAULT_PERIOD;
    }

    static final Map<DataMedium, String[]> MEDIUM_NAMES = new EnumMap<>(DataMedium.class);

    static {
        MEDIUM_NAMES.put(DataMedium.ELECTRICITY, new String[]{"Strom", "Electricity"});
        MEDIUM_NAMES.put(DataMedium.HEAT, new String[]{"Wärme", "Heat"});
        MEDIUM_NAMES.put(DataMedium.COLD, new String[]{"Kälte", "Cold"});
        MEDIUM_NAMES.put(DataMedium.GAS, new String[]{"Gas", "Gas"});
        MEDIUM_NAMES.put(DataMedium.WATER, new String[]{"Wasser", "Water"});
        MEDIUM_NAMES.put(DataMedium.STEAM, new String[]{"Dampf", "Steam"});
        MEDIUM_NAMES.put(DataMedium.COMPRESSED_AIR, new String[]{"Druckluft", "Compressed air"});
        MEDIUM_NAMES.put(DataMedium.AIR, new String[]{"Luft", "Air"});
        MEDIUM_NAMES.put(DataMedium.NITROGEN, new String[]{"Stickstoff", "Nitrogen"});
        MEDIUM_NAMES.put(DataMedium.OIL, new String[]{"Heizöl", "Oil"});
        MEDIUM_NAMES.put(DataMedium.OTHER, new String[]{"Sonstiges", "Other"});
    }

    static String mediumName(DataMedium medium, String lang) {
        String[] names = MEDIUM_NAMES.get(medium);
        if (names == null) return medium.name();
        return WebDataSettings.german(lang) ? names[0] : names[1];
    }

    // ---------------------------------------------------------------- monthly sums

    /** monthly sums of a row in a year with the values and marks of each month (for the estimated share) */
    static final class Monthly {
        final Double[] sums = new Double[12];
        final List<List<Double>> values = new ArrayList<>();
        final List<List<ValueMarks>> marks = new ArrayList<>();
        /** number of months with a value */
        int months;

        Monthly() {
            for (int m = 0; m < 12; m++) {
                values.add(new ArrayList<>());
                marks.add(new ArrayList<>());
            }
        }
    }

    /** sums of "Value" per calendar month of the year in the zone, months without values null */
    static Monthly monthly(WebObjects.Env env, long rowId, int year, DateTimeZone zone) throws Exception {
        Monthly result = new Monthly();
        DateTime from = new DateTime(year, 1, 1, 0, 0, zone);
        DateTime until = from.plusYears(1).minusMillis(1);
        for (JsonSample sample : env.samples(rowId, WebObjects.ATTRIBUTE_VALUE, from, until, Long.MAX_VALUE)) {
            Double value = number(sample.getValue());
            if (value == null) continue;
            int m = JsonFactory.sampleDTF.parseDateTime(sample.getTs()).withZone(zone).getMonthOfYear() - 1;
            result.sums[m] = result.sums[m] == null ? value : result.sums[m] + value;
            result.values.get(m).add(value);
            result.marks.get(m).add(ValueMarks.of(sample.getNote()));
        }
        for (Double sum : result.sums) {
            if (sum != null) result.months++;
        }
        return result;
    }

    /** estimated share per month over all parts ({@link ValueMarks#combine}), null when nothing is estimated */
    static Double[] estimated(List<Monthly> parts) {
        Double[] result = new Double[12];
        for (int m = 0; m < 12; m++) {
            List<Double> values = new ArrayList<>();
            List<ValueMarks> marks = new ArrayList<>();
            for (Monthly part : parts) {
                values.addAll(part.values.get(m));
                marks.addAll(part.marks.get(m));
            }
            if (marks.isEmpty()) continue;
            double share = ValueMarks.combine(values, marks).getEstimatedShare();
            result[m] = share > 0 ? share : null;
        }
        return result;
    }

    // ---------------------------------------------------------------- action plan media (docs/CO2-TARGETS.md 4)

    /**
     * The CO₂ keys of a plan medium: {@code co2} (effective, kg/kWh), {@code co2Source} ({@code {kind: TABLE, factorId,
     * validFrom, name}} or {@code {kind: PLAN}}), {@code dataMedium} (stored or matched by name) and {@code ownCo2}
     * (the plan's own value).
     *
     * @param model null: the plan's own value
     */
    static Map<String, Object> planMedium(Model model, long planId, Medium medium, long now) {
        Map<String, Object> json = new LinkedHashMap<>();
        DataMedium dataMedium = EmissionFactors.planMedium(medium.getDataMedium(), medium.getName());
        EmissionFactors.Effective effective = null;
        if (model != null && dataMedium != null) {
            try {
                effective = EmissionFactors.effective(model.tree, planId, dataMedium, model.tables(), now);
            } catch (Exception e) {
                effective = null;
            }
        }
        Map<String, Object> source = new LinkedHashMap<>();
        if (effective != null) {
            json.put("co2", effective.getKgPerKwh());
            source.put("kind", "TABLE");
            source.put("factorId", effective.getFactor().getId());
            source.put("validFrom", effective.getValidFrom() != null ? date(effective.getValidFrom(), zoneOfSite(model, planId)) : null);
            source.put("name", effective.getFactor().getName());
            source.put("source", effective.getFactor().getSource());
        } else {
            json.put("co2", medium.getCo2());
            source.put("kind", "PLAN");
        }
        json.put("co2Source", source);
        json.put("dataMedium", dataMedium != null ? dataMedium.name() : null);
        json.put("ownCo2", medium.getCo2());
        return json;
    }

    /** writes a sample of the attribute at the time and logs it ({@code web:<action>}) */
    static void write(WebObjects.Ctx ctx, JsonObject object, String attribute, DateTime ts, String value, String action) throws Exception {
        WebDataSettings.write(ctx, object, attribute, ts, value, action);
    }

    static void logCreate(WebObjects.Env env, JsonObject object, String action) {
        env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), action));
    }
}
