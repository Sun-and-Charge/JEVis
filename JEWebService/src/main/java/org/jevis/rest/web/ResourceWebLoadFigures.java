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

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisObject;
import org.jevis.commons.datetime.HolidayCalendar;
import org.jevis.commons.object.MeterRegisters;
import org.jevis.commons.trc.LoadProfileFigures;
import org.jevis.commons.trc.SelectionTemplate;
import org.jevis.commons.trc.TariffTimes;
import org.jevis.commons.trc.TemplateInput;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.local.LocalDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.joda.time.format.ISODateTimeFormat;

import javax.security.sasl.AuthenticationException;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Load profile figures of electricity meters (R15, docs/LOAD-PROFILE-FIGURES.md): {@code GET /web/load-figures/meters}
 * lists the readable electricity meters whose main register row has a period of at most one hour,
 * {@code GET /web/load-figures/meters/{id}?year=} gives the monthly figures ({@link LoadProfileFigures}).
 */
@Path("/JEWebService/v1/web")
public class ResourceWebLoadFigures {

    static final String CLASS_ELECTRICITY_METER = "Electricity Measurement Instrument";
    static final String CLASS_SUPPLIER = "Electricity Supply Contractor";
    static final String CLASS_GRID_OPERATOR = "Electricity Grid Operator";
    static final String ATTRIBUTE_MARKET_LOCATION = "Market Location";
    static final String ATTRIBUTE_METER_POINT = "Meter Point";
    static final String ATTRIBUTE_BALANCING_METHOD = "Balancing Method";
    static final String ATTRIBUTE_HT_TIMES = "HT Times";
    static final String ATTRIBUTE_HLZF = "High Load Time Windows";
    static final String ATTRIBUTE_FREE_SHARE = "Reactive Energy Free Share";
    static final String ATTRIBUTE_PRICE = "Reactive Energy Price";
    static final String VALUE = ResourceWebRegisters.ATTRIBUTE_VALUE;
    static final long MAX_PERIOD_MILLIS = 3600L * 1000;
    static final DateTime HISTORY_START = new DateTime(1990, 1, 1, 0, 0, DateTimeZone.UTC);

    private static final Logger logger = LogManager.getLogger(ResourceWebLoadFigures.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    static class WebException extends Exception {
        final int status;

        WebException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    /**
     * What the figures need besides the store (production: the {@link SQLDataSource} of the request).
     */
    interface Env {
        WebEdit.Store store();

        ResourceWebContracts.Store contracts();

        /**
         * @return the display unit of the row's values, null if none
         */
        String unit(long rowId);

        /**
         * @return the holidays of the site of the meter, may be null
         */
        Predicate<java.time.LocalDate> holidays(JsonObject meter);
    }

    // ---------------------------------------------------------------- endpoints

    @GET
    @Path("load-figures/meters")
    @Produces(MediaType.APPLICATION_JSON)
    public Response meters(@Context HttpHeaders httpHeaders, @QueryParam("site") Long site) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(httpHeaders::getRequestHeader);
            return json(listJson(env(ds), site));
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not list the load profile meters", ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    @GET
    @Path("load-figures/meters/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response figures(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("year") Integer year,
                            @QueryParam("lang") String lang) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(httpHeaders::getRequestHeader);
            String language = lang != null ? ResourceWebRegisters.language(lang) : ResourceWebCosts.language(httpHeaders);
            return json(figuresJson(env(ds), id, year, language, DateTime.now()));
        } catch (WebException ex) {
            return Response.status(ex.status).entity(ex.getMessage()).type(MediaType.TEXT_PLAIN)
                    .header("Cache-Control", "no-store").build();
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not calculate the load profile figures of {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    private static Env env(SQLDataSource ds) {
        WebEdit.Store store = WebEdit.sqlStore(ds);
        ResourceWebContracts.Store contracts = ResourceWebContracts.sqlStore(ds);
        LocalDataSource local = new LocalDataSource(ds);
        return new Env() {
            @Override
            public WebEdit.Store store() {
                return store;
            }

            @Override
            public ResourceWebContracts.Store contracts() {
                return contracts;
            }

            @Override
            public String unit(long rowId) {
                return store.unit(rowId, VALUE);
            }

            @Override
            public Predicate<java.time.LocalDate> holidays(JsonObject meter) {
                try {
                    JEVisObject object = local.getObject(meter.getId());
                    return object != null ? HolidayCalendar.forObject(object) : null;
                } catch (Exception e) {
                    logger.debug("Could not read the holidays of {}", meter.getId(), e);
                    return null;
                }
            }
        };
    }

    // ---------------------------------------------------------------- meters

    /**
     * A load profile meter: the main register row and the row whose values are used (its Clean Data child if
     * readable), the optional reactive register.
     */
    static final class Meter {
        JsonObject meter;
        JsonObject site;
        JsonObject activeRow;
        JsonObject activeValues;
        String activeUnit;
        String activePeriod;
        JsonObject reactiveRow;
        JsonObject reactiveValues;
        String reactiveUnit;
        String marketLocation;
        String meterPoint;
        String balancingMethod;
    }

    /**
     * {@code GET /load-figures/meters}
     */
    static List<Map<String, Object>> listJson(Env env, Long siteId) throws Exception {
        WebEdit.Store store = env.store();
        ResourceWebModules.Lookup lookup = store.lookup();
        Set<String> classes = store.classes().withHeirs(CLASS_ELECTRICITY_METER);
        List<JsonObject> candidates;
        if (siteId != null) {
            JsonObject site = WebEdit.readable(store, siteId);
            if (site == null) return new ArrayList<>();
            candidates = ResourceWebRegisters.below(site, classes, lookup);
        } else {
            candidates = ResourceWebRegisters.readableOfClasses(lookup, classes);
        }
        List<Meter> meters = new ArrayList<>();
        for (JsonObject object : candidates) {
            Meter meter = meter(env, object);
            if (meter != null) meters.add(meter);
        }
        meters.sort(Comparator.comparing((Meter m) -> m.meter.getName(), NaturalOrder.NAMES)
                .thenComparingLong(m -> m.meter.getId()));
        List<Map<String, Object>> list = new ArrayList<>();
        for (Meter meter : meters) list.add(meterJson(meter));
        return list;
    }

    /**
     * @return the meter if it is a readable load profile meter with a readable main row of at most one hour, else null
     */
    static Meter meter(Env env, JsonObject object) throws Exception {
        WebEdit.Store store = env.store();
        ResourceWebModules.Lookup lookup = store.lookup();
        if (object == null || ResourceWebIso.isDeleted(object) || lookup.readable(object.getId()) == null) return null;
        if (!store.classes().withHeirs(CLASS_ELECTRICITY_METER).contains(object.getJevisClass())) return null;
        Long mainRowId = WebMeterRegisters.mainRowId(store, object);
        JsonObject row = mainRowId != null ? WebEdit.readable(store, mainRowId) : null;
        if (row == null) return null;
        JsonObject values = values(store, row);
        String period = period(store, values, row);
        if (!fine(period)) return null;

        Meter meter = new Meter();
        meter.meter = object;
        meter.site = ResourceWebRegisters.nearestOfClass(object, ResourceWebNavigation.CLASS_BUILDING, lookup);
        meter.activeRow = row;
        meter.activeValues = values;
        meter.activeUnit = env.unit(values.getId());
        meter.activePeriod = period;
        meter.marketLocation = text(store.latest(object.getId(), ATTRIBUTE_MARKET_LOCATION));
        meter.meterPoint = text(store.latest(object.getId(), ATTRIBUTE_METER_POINT));
        meter.balancingMethod = text(store.latest(object.getId(), ATTRIBUTE_BALANCING_METHOD));
        for (WebMeterRegisters.Register register : WebMeterRegisters.active(WebMeterRegisters.registers(store, object, mainRowId, false))) {
            if (register.kind != MeterRegisters.Kind.REACTIVE || register.rowId == null) continue;
            JsonObject reactive = WebEdit.readable(store, register.rowId);
            if (reactive == null) continue;
            meter.reactiveRow = reactive;
            meter.reactiveValues = values(store, reactive);
            meter.reactiveUnit = env.unit(meter.reactiveValues.getId());
            break;
        }
        return meter;
    }

    /**
     * @return whether the meter is listed by {@code GET /load-figures/meters} (for the link from the meters page)
     */
    static boolean isLoadProfile(WebEdit.Store store, JsonObject object) {
        try {
            if (object == null || !store.classes().withHeirs(CLASS_ELECTRICITY_METER).contains(object.getJevisClass())) return false;
            Long mainRowId = WebMeterRegisters.mainRowId(store, object);
            JsonObject row = mainRowId != null ? WebEdit.readable(store, mainRowId) : null;
            return row != null && fine(period(store, values(store, row), row));
        } catch (Exception e) {
            logger.debug("Could not check the load profile of {}", object.getId(), e);
            return false;
        }
    }

    /**
     * @return the first readable Clean Data child of the row, else the row
     */
    private static JsonObject values(WebEdit.Store store, JsonObject row) throws Exception {
        JsonObject clean = ResourceWebEditValues.cleanChild(store, row);
        return clean != null ? clean : row;
    }

    private static String period(WebEdit.Store store, JsonObject values, JsonObject row) throws Exception {
        String period = text(store.latest(values.getId(), ResourceWebRegisters.ATTRIBUTE_PERIOD));
        if (period == null && values != row) period = text(store.latest(row.getId(), ResourceWebRegisters.ATTRIBUTE_PERIOD));
        return period;
    }

    /**
     * @return whether the ISO period is positive and at most one hour
     */
    static boolean fine(String period) {
        if (period == null) return false;
        try {
            Period p = Period.parse(period.trim());
            if (p.getYears() != 0 || p.getMonths() != 0 || p.getWeeks() != 0 || p.getDays() != 0) return false;
            long millis = p.toStandardDuration().getMillis();
            return millis > 0 && millis <= MAX_PERIOD_MILLIS;
        } catch (Exception e) {
            return false;
        }
    }

    private static Map<String, Object> meterJson(Meter meter) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", meter.meter.getId());
        json.put("name", meter.meter.getName());
        json.put("site", meter.site != null ? ref(meter.site) : null);
        json.put("marketLocation", meter.marketLocation);
        json.put("balancingMethod", meter.balancingMethod);
        Map<String, Object> active = ref(meter.activeRow);
        active.put("unit", meter.activeUnit);
        active.put("period", meter.activePeriod);
        json.put("active", active);
        Map<String, Object> reactive = null;
        if (meter.reactiveRow != null) {
            reactive = ref(meter.reactiveRow);
            reactive.put("unit", meter.reactiveUnit);
        }
        json.put("reactive", reactive);
        return json;
    }

    private static Map<String, Object> ref(JsonObject object) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", object.getId());
        json.put("name", object.getName());
        return json;
    }

    // ---------------------------------------------------------------- figures

    /**
     * Schedules, free share and price of the meter: from the matching accounting configuration or the defaults.
     */
    static final class Contract {
        JsonObject configuration;
        JsonObject supplier;
        JsonObject grid;
        String htTimes;
        String hlzf;
    }

    /**
     * @return the first readable accounting configuration (by id) whose "Marktlokation" matches the meter's market
     * location or meter point, with its supplier and grid operator; null if none
     */
    static Contract contract(Env env, Meter meter) throws Exception {
        WebEdit.Store store = env.store();
        ResourceWebModules.Lookup lookup = store.lookup();
        ResourceWebRegisters.Classes classes = store.classes();
        List<JsonObject> configurations = ResourceWebRegisters.readableOfClasses(lookup,
                classes.withHeirs(ResourceWebContracts.CLASS_CONFIGURATION));
        configurations.sort(Comparator.comparingLong(JsonObject::getId));
        Set<String> suppliers = classes.withHeirs(CLASS_SUPPLIER);
        Set<String> grids = classes.withHeirs(CLASS_GRID_OPERATOR);
        for (JsonObject configuration : configurations) {
            SelectionTemplate selection;
            try {
                selection = ResourceWebCosts.selection(configuration.getId(), env.contracts());
            } catch (Exception e) {
                logger.debug("Could not read the configuration {}", configuration.getId(), e);
                continue;
            }
            if (selection == null) continue;
            String location = selection.getMarketLocationNumber();
            if (!(meter.marketLocation != null && InvoiceCheck.matches(location, meter.marketLocation))
                    && !(meter.meterPoint != null && InvoiceCheck.matches(location, meter.meterPoint))) continue;
            Contract contract = new Contract();
            contract.configuration = configuration;
            for (TemplateInput input : selection.getSelectedInputs()) {
                Long id = input.getObjectID();
                JsonObject object = id != null && id > 0 ? WebEdit.readable(store, id) : null;
                if (object == null) continue;
                if (contract.supplier == null && suppliers.contains(object.getJevisClass())) contract.supplier = object;
                if (contract.grid == null && grids.contains(object.getJevisClass())) contract.grid = object;
            }
            if (contract.supplier != null) contract.htTimes = text(store.latest(contract.supplier.getId(), ATTRIBUTE_HT_TIMES));
            if (contract.grid != null) contract.hlzf = text(store.latest(contract.grid.getId(), ATTRIBUTE_HLZF));
            return contract;
        }
        return null;
    }

    /**
     * {@code GET /load-figures/meters/{id}}
     *
     * @param year null: the current year in the site zone
     */
    static Map<String, Object> figuresJson(Env env, long id, Integer year, String language, DateTime now) throws Exception {
        WebEdit.Store store = env.store();
        ResourceWebModules.Lookup lookup = store.lookup();
        JsonObject object = lookup.object(id);
        if (object == null || ResourceWebIso.isDeleted(object)
                || !store.classes().withHeirs(CLASS_ELECTRICITY_METER).contains(object.getJevisClass())) {
            throw new WebException(404, "Unknown meter");
        }
        if (lookup.readable(id) == null) throw new WebException(403, "No read right on the meter");
        Long mainRowId = WebMeterRegisters.mainRowId(store, object);
        JsonObject mainRow = mainRowId != null ? lookup.object(mainRowId) : null;
        if (mainRow == null || ResourceWebIso.isDeleted(mainRow)) throw new WebException(404, "The meter has no row");
        if (lookup.readable(mainRowId) == null) throw new WebException(403, "No read right on the row of the meter");
        Meter meter = meter(env, object);
        if (meter == null) throw new WebException(404, "The meter has no load profile (period of at most one hour)");

        boolean de = "de".equals(language);
        DateTimeZone zone = store.workDay(object).zone;
        int y = year != null ? year : now.withZone(zone).getYear();
        if (y < 2000 || y > 2100) throw new WebException(400, "Invalid year");
        List<Map<String, Object>> warnings = new ArrayList<>();

        LoadProfileFigures.Settings settings = new LoadProfileFigures.Settings();
        settings.zone = zone;
        settings.holiday = env.holidays(object);
        Contract contract = contract(env, meter);
        if (contract == null) {
            warn(warnings, "NO_CONFIGURATION", de ? "Keine Kostenrechnung mit der Marktlokation des Zählers: es gelten HT Mo-Fr 06:00-22:00, keine Hochlastzeitfenster und 50 % Blindarbeit frei"
                    : "No cost calculation with the market location of the meter: HT Mo-Fr 06:00-22:00, no high-load time windows and 50 % free reactive energy are used");
        }
        String htTimes = contract != null ? contract.htTimes : null;
        String hlzf = contract != null ? contract.hlzf : null;
        if (htTimes != null && !htTimes.trim().isEmpty()) {
            settings.ht = TariffTimes.tryParse(htTimes);
            if (settings.ht == null) {
                warn(warnings, "TIMES_INVALID", de ? "Die HT-Zeiten \"" + htTimes + "\" sind nicht lesbar, es gilt Mo-Fr 06:00-22:00"
                        : "The HT times \"" + htTimes + "\" cannot be read, Mo-Fr 06:00-22:00 is used");
            }
        }
        if (hlzf != null && !hlzf.trim().isEmpty()) {
            settings.hlzf = TariffTimes.tryParse(hlzf);
            if (settings.hlzf == null) {
                warn(warnings, "TIMES_INVALID", de ? "Die Hochlastzeitfenster \"" + hlzf + "\" sind nicht lesbar"
                        : "The high-load time windows \"" + hlzf + "\" cannot be read");
            }
        }
        JsonObject grid = contract != null ? contract.grid : null;
        NavigableMap<Long, Double> freeShares = grid != null ? history(store, grid.getId(), ATTRIBUTE_FREE_SHARE) : new TreeMap<>();
        NavigableMap<Long, Double> prices = grid != null ? history(store, grid.getId(), ATTRIBUTE_PRICE) : new TreeMap<>();
        settings.freeShare = validAt(freeShares);
        /* the price is in ct/kvarh unless its unit names euros (€/kvarh, EUR/kvarh); the cost is in € */
        String priceUnit = grid != null ? store.unit(grid.getId(), ATTRIBUTE_PRICE) : null;
        double toEuro = euroPrice(priceUnit) ? 1d : 0.01d;
        Function<DateTime, Double> priceAt = validAt(prices);
        settings.price = at -> {
            Double p = priceAt.apply(at);
            return p != null ? p * toEuro : null;
        };

        if (LoadProfileFigures.kind(meter.activeUnit) == LoadProfileFigures.Kind.UNKNOWN) {
            warn(warnings, "UNIT_UNKNOWN", de ? "Die Einheit \"" + nullText(meter.activeUnit) + "\" ist keine Energie- oder Leistungseinheit: Spitzen sind nicht umgerechnet"
                    : "The unit \"" + nullText(meter.activeUnit) + "\" is no energy or power unit: peaks are not converted");
        }
        if (meter.reactiveRow == null) {
            warn(warnings, "NO_REACTIVE", de ? "Der Zähler hat kein Zählwerk der Art Blindenergie" : "The meter has no register of the kind reactive energy");
        } else if (LoadProfileFigures.kind(meter.reactiveUnit) == LoadProfileFigures.Kind.UNKNOWN) {
            warn(warnings, "UNIT_UNKNOWN", de ? "Die Einheit \"" + nullText(meter.reactiveUnit) + "\" der Blindarbeit ist keine Energie- oder Leistungseinheit"
                    : "The unit \"" + nullText(meter.reactiveUnit) + "\" of the reactive energy is no energy or power unit");
        }

        DateTime from = new DateTime(y, 1, 1, 0, 0, zone);
        DateTime to = from.plusYears(1).plusDays(1);
        List<LoadProfileFigures.Point> active = points(store, meter.activeValues, meter.activeRow, from, to);
        List<LoadProfileFigures.Point> reactive = meter.reactiveValues != null
                ? points(store, meter.reactiveValues, meter.reactiveRow, from, to) : null;
        List<LoadProfileFigures.Figures> figures = LoadProfileFigures.year(active, meter.activeUnit, reactive,
                meter.reactiveUnit, y, settings, now);

        Map<String, Object> json = new LinkedHashMap<>();
        json.put("meter", meterJson(meter));
        json.put("year", y);
        json.put("zone", zone.getID());
        Map<String, Object> units = new LinkedHashMap<>();
        units.put("energy", LoadProfileFigures.energyUnit(meter.activeUnit));
        units.put("power", LoadProfileFigures.powerUnit(meter.activeUnit));
        units.put("reactiveEnergy", meter.reactiveRow != null ? LoadProfileFigures.energyUnit(meter.reactiveUnit) : null);
        units.put("reactivePower", meter.reactiveRow != null ? LoadProfileFigures.powerUnit(meter.reactiveUnit) : null);
        json.put("units", units);

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("source", contract != null ? "configuration" : "default");
        s.put("configuration", contract != null ? ref(contract.configuration) : null);
        s.put("htTimes", settings.ht != null ? htTimes : TariffTimes.DEFAULT);
        s.put("hlzf", settings.hlzf != null ? hlzf : null);
        Double share = latest(freeShares);
        s.put("freeShare", share != null ? share : 50d);
        s.put("price", latest(prices));
        s.put("priceUnit", priceUnit != null && !priceUnit.trim().isEmpty() ? priceUnit : "ct/kvarh");
        s.put("costUnit", "€");
        json.put("settings", s);

        List<Map<String, Object>> months = new ArrayList<>();
        Map<String, Object> total = null;
        for (LoadProfileFigures.Figures f : figures) {
            if (f.month == 0) {
                total = figuresJson(f, zone, toEuro);
            } else {
                months.add(figuresJson(f, zone, toEuro));
            }
        }
        json.put("months", months);
        json.put("total", total);
        json.put("warnings", warnings);
        return json;
    }

    /**
     * @return whether a price unit is in euros (€/kvarh, EUR/kvarh); otherwise the price is in ct per unit
     */
    static boolean euroPrice(String unit) {
        if (unit == null) return false;
        String u = unit.trim().toUpperCase(java.util.Locale.ROOT);
        return u.startsWith("€") || u.startsWith("EUR");
    }

    private static void warn(List<Map<String, Object>> warnings, String type, String text) {
        Map<String, Object> warning = new LinkedHashMap<>();
        warning.put("type", type);
        warning.put("text", text);
        warnings.add(warning);
    }

    private static String nullText(String text) {
        return text != null ? text : "";
    }

    static Map<String, Object> figuresJson(LoadProfileFigures.Figures f, DateTimeZone zone, double toEuro) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("month", f.month);
        json.put("from", iso(f.from, zone));
        json.put("to", iso(f.to, zone));
        json.put("running", f.running);
        json.put("active", f.active);
        json.put("activeHT", f.activeHT);
        json.put("activeNT", f.activeNT);
        json.put("reactive", f.reactive);
        json.put("reactiveHT", f.reactiveHT);
        json.put("reactiveNT", f.reactiveNT);
        json.put("peak", peak(f.peak, zone));
        json.put("peakHT", peak(f.peakHT, zone));
        json.put("peakNT", peak(f.peakNT, zone));
        json.put("peakHLZF", peak(f.peakHLZF, zone));
        json.put("cosPhi", f.cosPhi);
        json.put("fullLoadHours", f.fullLoadHours);
        json.put("freeShare", f.freeShare);
        json.put("reactiveFree", f.reactiveFree);
        json.put("reactiveExcess", f.reactiveExcess);
        json.put("price", f.price != null ? f.price / toEuro : null);
        json.put("reactiveCost", f.reactiveCost);
        json.put("intervals", f.intervals);
        json.put("expectedIntervals", f.expectedIntervals);
        return json;
    }

    private static Map<String, Object> peak(LoadProfileFigures.Peak peak, DateTimeZone zone) {
        if (peak == null) return null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("value", peak.value);
        json.put("at", iso(peak.at, zone));
        return json;
    }

    /**
     * @return the values of the Clean Data row; the raw row's if the Clean Data row has none in the time frame (not yet
     * processed, e.g. a new row)
     */
    private static List<LoadProfileFigures.Point> points(WebEdit.Store store, JsonObject values, JsonObject row,
                                                         DateTime from, DateTime to) throws Exception {
        List<LoadProfileFigures.Point> points = points(store, values.getId(), from, to);
        if (points.isEmpty() && row != null && row.getId() != values.getId()) points = points(store, row.getId(), from, to);
        return points;
    }

    private static List<LoadProfileFigures.Point> points(WebEdit.Store store, long id, DateTime from, DateTime to) throws Exception {
        List<LoadProfileFigures.Point> points = new ArrayList<>();
        for (JsonSample sample : store.samples(id, VALUE, from, to, Long.MAX_VALUE)) {
            Double value = number(sample.getValue());
            Long millis = ResourceWebNotes.millis(sample.getTs());
            if (value == null || millis == null) continue;
            points.add(new LoadProfileFigures.Point(new DateTime(millis, DateTimeZone.UTC), value));
        }
        return points;
    }

    /**
     * @return valid-from time (millis) -> value of the numeric samples of the attribute
     */
    private static NavigableMap<Long, Double> history(WebEdit.Store store, long id, String attribute) throws Exception {
        NavigableMap<Long, Double> map = new TreeMap<>();
        for (JsonSample sample : store.samples(id, attribute, HISTORY_START, new DateTime(4102444800000L, DateTimeZone.UTC), 10000)) {
            Double value = number(sample.getValue());
            Long millis = ResourceWebNotes.millis(sample.getTs());
            if (value != null && millis != null) map.put(millis, value);
        }
        return map;
    }

    /**
     * @return the value valid at a time: the last at or before the end of its day (a value dated during a day is valid
     * for the whole day, as prices in the cost calculation), else null
     */
    private static Function<DateTime, Double> validAt(NavigableMap<Long, Double> history) {
        return at -> {
            Map.Entry<Long, Double> entry = history.floorEntry(at.plusDays(1).withTimeAtStartOfDay().getMillis() - 1);
            return entry != null ? entry.getValue() : null;
        };
    }

    private static Double latest(NavigableMap<Long, Double> history) {
        return history.isEmpty() ? null : history.lastEntry().getValue();
    }

    private static Double number(String value) {
        if (value == null) return null;
        try {
            double d = Double.parseDouble(value.trim().replace(',', '.'));
            return Double.isNaN(d) || Double.isInfinite(d) ? null : d;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String text(JsonSample sample) {
        if (sample == null || sample.getValue() == null) return null;
        String text = sample.getValue().trim();
        return text.isEmpty() ? null : text;
    }

    private static String iso(DateTime dateTime, DateTimeZone zone) {
        return dateTime != null ? ISODateTimeFormat.dateTime().print(dateTime.withZone(zone)) : null;
    }

    private static Response json(Object value) throws Exception {
        return Response.ok(MAPPER.writeValueAsString(value)).type(MediaType.APPLICATION_JSON)
                .header("Cache-Control", "no-store").build();
    }
}
