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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.trc.InputVariableType;
import org.jevis.commons.trc.RCTemplate;
import org.jevis.commons.trc.TemplateInput;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.SampleHistory;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.api.JEVisConstants;
import org.jevis.rest.invoice.GasFactors;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Takes the calorific value and the state number of a gas invoice over into the rows the contract's cost calculation
 * reads (the template inputs named Brennwert / Zustandszahl, e.g. a Base Data row or the supplier's "State Number"),
 * valid from the start of the billing period. Nothing is written if the value in force is the same, if another value
 * not from an invoice import (e.g. entered by hand) is already set at that date (kept, warning), or if the value is
 * implausible. Each outcome is one entry of the check result's {@code factors} (docs/ENERGY-INVOICES.md "Gas factors").
 */
public final class InvoiceFactorUpdate {

    private static final Logger logger = LogManager.getLogger(InvoiceFactorUpdate.class);

    /** start of the note of a value written by an invoice import; such a value may be replaced by a later invoice */
    public static final String NOTE_MARKER = "Rechnungsimport";

    public static final String WRITTEN = "written";
    public static final String UNCHANGED = "unchanged";
    /** another value (not from an invoice) is set at that date and stays */
    public static final String KEPT = "kept";
    public static final String IMPLAUSIBLE = "implausible";
    public static final String NO_TARGET = "noTarget";
    public static final String NO_RIGHT = "noRight";
    public static final String NO_DATE = "noDate";
    public static final String ERROR = "error";

    /** where a factor goes: an object and attribute of an input of the contract's template */
    public static final class Target {
        public final long object;
        public final String attribute;
        public final String variable;

        public Target(long object, String attribute, String variable) {
            this.object = object;
            this.attribute = attribute;
            this.variable = variable;
        }
    }

    /** reads and writes the target values (SQL in the service, a fake in tests) */
    public interface Store {
        /** @return the name if the object is readable and not in the recycle bin, else null */
        String name(long object) throws Exception;

        boolean canWrite(long object) throws Exception;

        /** @return the sample exactly at the time, else null */
        JsonSample at(long object, String attribute, DateTime time) throws Exception;

        /** @return the latest sample at or before the time, else null */
        JsonSample inForce(long object, String attribute, DateTime time) throws Exception;

        /**
         * Writes the value (correction history with the reason, if the object's values are recorded) and resets the
         * results that depend on it from the time on.
         */
        void write(long object, String attribute, DateTime time, String value, String note, String reason) throws Exception;
    }

    private InvoiceFactorUpdate() {
    }

    /** @return the kind the input stands for (by variable name, filter or attribute), null if none */
    static GasFactors.Kind kindOf(TemplateInput input) {
        String text = String.join(" ", Objects.toString(input.getVariableName(), ""), Objects.toString(input.getFilter(), ""),
                Objects.toString(input.getAttributeName(), ""));
        for (GasFactors.Kind kind : GasFactors.Kind.values()) {
            if (kind == GasFactors.Kind.CALORIFIC_VALUE && text.matches("(?isu).*(brennwert|calorific|heating[ _]?value).*")) return kind;
            if (kind == GasFactors.Kind.STATE_NUMBER && text.matches("(?isu).*(zustandszahl|state[ _]?number).*")) return kind;
        }
        return null;
    }

    /**
     * @param template the template linked with the configuration ({@code ResultCalculator.link}), so the inputs carry
     *                 their objects
     * @return the targets per kind (each object and attribute once)
     */
    public static Map<GasFactors.Kind, List<Target>> targets(RCTemplate template) {
        Map<GasFactors.Kind, List<Target>> result = new LinkedHashMap<>();
        if (template == null) return result;
        for (TemplateInput input : template.getTemplateInputs()) {
            if (InputVariableType.FORMULA.toString().equals(input.getVariableType())) continue;
            Long object = input.getObjectID();
            if (object == null || object <= 0 || input.getAttributeName() == null) continue;
            GasFactors.Kind kind = kindOf(input);
            if (kind == null) continue;
            List<Target> list = result.computeIfAbsent(kind, k -> new ArrayList<>());
            boolean known = false;
            for (Target t : list) known |= t.object == object && t.attribute.equals(input.getAttributeName());
            if (!known) list.add(new Target(object, input.getAttributeName(), input.getVariableName()));
        }
        return result;
    }

    /**
     * @param invoice label for notes and reasons, e.g. "R-2026-11 (Energieversorger Nord)"
     * @return one entry per factor and target
     */
    public static List<Map<String, Object>> apply(Store store, List<GasFactors.Factor> factors,
                                                  Map<GasFactors.Kind, List<Target>> targets, DateTimeZone zone, String invoice) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (GasFactors.Factor factor : factors) {
            List<Target> list = targets.get(factor.kind);
            if (list == null || list.isEmpty()) {
                result.add(entry(factor, null, null, NO_TARGET));
                continue;
            }
            for (Target target : list) {
                Map<String, Object> entry;
                try {
                    entry = applyOne(store, factor, target, zone, invoice);
                } catch (Exception e) {
                    logger.warn("Could not take over the {} of invoice {} into {}:{}", factor.kind, invoice, target.object, target.attribute, e);
                    entry = entry(factor, target, null, ERROR);
                }
                result.add(entry);
            }
        }
        return result;
    }

    private static Map<String, Object> applyOne(Store store, GasFactors.Factor factor, Target target, DateTimeZone zone,
                                                String invoice) throws Exception {
        String name = store.name(target.object);
        if (name == null) return entry(factor, target, null, NO_RIGHT);
        if (factor.from == null) return named(entry(factor, target, null, NO_DATE), name);
        if (!factor.kind.plausible(factor.value)) return named(entry(factor, target, null, IMPLAUSIBLE), name);

        DateTime from = new org.joda.time.LocalDate(factor.from.getYear(), factor.from.getMonthValue(), factor.from.getDayOfMonth())
                .toDateTimeAtStartOfDay(zone);
        JsonSample at = store.at(target.object, target.attribute, from);
        boolean replacesInvoiceValue = false;
        if (at != null) {
            if (same(at.getValue(), factor)) return named(entry(factor, target, at.getValue(), UNCHANGED), name);
            if (!fromInvoice(at.getNote())) return named(entry(factor, target, at.getValue(), KEPT), name);
            replacesInvoiceValue = true;
        } else {
            JsonSample inForce = store.inForce(target.object, target.attribute, from);
            if (inForce != null && same(inForce.getValue(), factor)) {
                return named(entry(factor, target, inForce.getValue(), UNCHANGED), name);
            }
        }
        if (!store.canWrite(target.object)) return named(entry(factor, target, at != null ? at.getValue() : null, NO_RIGHT), name);
        String note = NOTE_MARKER + " " + invoice;
        store.write(target.object, target.attribute, from, factor.value.toPlainString(), note,
                replacesInvoiceValue ? "Korrigierte Rechnung " + invoice : null);
        return named(entry(factor, target, at != null ? at.getValue() : null, WRITTEN), name);
    }

    /** @return whether a note marks a value written by an invoice import */
    static boolean fromInvoice(String note) {
        return note != null && note.trim().startsWith(NOTE_MARKER);
    }

    static boolean same(String stored, GasFactors.Factor factor) {
        try {
            double value = Double.parseDouble(stored.trim().replace(',', '.'));
            return Math.abs(value - factor.value.doubleValue()) <= 1e-9 * Math.max(1, Math.abs(value));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Map<String, Object> entry(GasFactors.Factor factor, Target target, String previous, String status) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("kind", factor.kind.name());
        json.put("value", factor.value.doubleValue());
        json.put("from", factor.from != null ? factor.from.toString() : null);
        if (target != null) {
            json.put("object", target.object);
            json.put("attribute", target.attribute);
        }
        if (previous != null) {
            try {
                json.put("previous", Double.parseDouble(previous.trim()));
            } catch (RuntimeException e) {
                json.put("previous", previous);
            }
        }
        json.put("status", status);
        if (IMPLAUSIBLE.equals(status)) {
            json.put("min", factor.kind.min);
            json.put("max", factor.kind.max);
        }
        return json;
    }

    private static Map<String, Object> named(Map<String, Object> entry, String name) {
        entry.put("objectName", name);
        return entry;
    }

    /** the store of the web service: the request user's rights, correction history, dependent results reset */
    static Store sqlStore(SQLDataSource ds, ResourceWebModules.Lookup lookup) {
        WebEdit.Store store = WebEdit.sqlStore(ds, lookup);
        return new Store() {
            @Override
            public String name(long object) throws Exception {
                JsonObject o = WebEdit.readable(store, object);
                return o != null ? o.getName() : null;
            }

            @Override
            public boolean canWrite(long object) throws Exception {
                JsonObject o = WebEdit.readable(store, object);
                return o != null && store.rights().canWrite(o);
            }

            @Override
            public JsonSample at(long object, String attribute, DateTime time) throws Exception {
                List<JsonSample> samples = store.samples(object, attribute, time, time, 1);
                return samples == null || samples.isEmpty() ? null : samples.get(0);
            }

            @Override
            public JsonSample inForce(long object, String attribute, DateTime time) throws Exception {
                List<JsonSample> samples = store.samples(object, attribute, new DateTime(0L, DateTimeZone.UTC), time, Long.MAX_VALUE);
                return samples == null || samples.isEmpty() ? null : samples.get(samples.size() - 1);
            }

            @Override
            public void write(long object, String attribute, DateTime time, String value, String note, String reason) throws Exception {
                JsonObject o = WebEdit.readable(store, object);
                if (o == null) throw new IllegalStateException("Object " + object + " is not readable");
                store.correction(reason, SampleHistory.SOURCE_INVOICE);
                WebEdit.writeSample(store, object, attribute,
                        WebEdit.primitiveType(store, o, attribute, JEVisConstants.PrimitiveType.DOUBLE),
                        WebEdit.sample(time, value, note), "invoiceGasFactors");
                if (ResourceWebEditValues.ATTRIBUTE_VALUE.equals(attribute) && WebEdit.MANUAL_ROW_CLASSES.contains(o.getJevisClass())) {
                    ResourceWebEditValues.resetDependents(store, o, time);
                }
            }
        };
    }
}
