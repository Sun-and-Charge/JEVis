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

import org.jevis.commons.trc.RCTemplate;
import org.jevis.commons.trc.TemplateInput;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.rest.invoice.GasFactors;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static org.junit.Assert.*;

/**
 * Calorific value and state number of a gas invoice taken over into the rows of the contract (user decisions
 * 2026-12-18: automatically; a different value set by hand at that date stays, with a warning).
 */
public class InvoiceFactorUpdateTest {

    private static final DateTimeZone Z = DateTimeZone.forID("Europe/Berlin");
    private static final long BASE_DATA = 100;
    private static final long SUPPLIER = 200;
    private static final LocalDate NOV = LocalDate.of(2026, 11, 1);
    private static final DateTime NOV_START = new DateTime(2026, 11, 1, 0, 0, Z);

    /** samples per "object:attribute", sorted by time */
    static class Fake implements InvoiceFactorUpdate.Store {
        final Map<String, TreeMap<Long, JsonSample>> samples = new HashMap<>();
        final Set<Long> readOnly = new HashSet<>();
        final List<String> writes = new ArrayList<>();
        final List<String> reasons = new ArrayList<>();

        void put(long object, String attribute, DateTime ts, String value, String note) {
            JsonSample sample = new JsonSample();
            sample.setTs(ts.toString());
            sample.setValue(value);
            sample.setNote(note);
            samples.computeIfAbsent(object + ":" + attribute, k -> new TreeMap<>()).put(ts.getMillis(), sample);
        }

        @Override
        public String name(long object) {
            return "Objekt " + object;
        }

        @Override
        public boolean canWrite(long object) {
            return !readOnly.contains(object);
        }

        @Override
        public JsonSample at(long object, String attribute, DateTime time) {
            TreeMap<Long, JsonSample> map = samples.get(object + ":" + attribute);
            return map == null ? null : map.get(time.getMillis());
        }

        @Override
        public JsonSample inForce(long object, String attribute, DateTime time) {
            TreeMap<Long, JsonSample> map = samples.get(object + ":" + attribute);
            Map.Entry<Long, JsonSample> entry = map == null ? null : map.floorEntry(time.getMillis());
            return entry == null ? null : entry.getValue();
        }

        @Override
        public void write(long object, String attribute, DateTime time, String value, String note, String reason) {
            writes.add(object + ":" + attribute + "@" + time.withZone(Z).toLocalDate() + "=" + value + " " + note);
            reasons.add(reason);
            put(object, attribute, time, value, note);
        }
    }

    private static TemplateInput input(String variable, long object, String attribute, String filter, String type) {
        TemplateInput input = new TemplateInput();
        input.setVariableName(variable);
        input.setObjectID(object);
        input.setAttributeName(attribute);
        input.setFilter(filter);
        input.setVariableType(type);
        return input;
    }

    /** as the demo gas template: Brennwert from a Base Data row, Zustandszahl from the supplier */
    private static Map<GasFactors.Kind, List<InvoiceFactorUpdate.Target>> demoTargets() {
        RCTemplate template = new RCTemplate();
        template.setTemplateInputs(new ArrayList<>(Arrays.asList(
                input("Brennwert_Wert", BASE_DATA, "Value", "Brennwert", "NON_PERIODIC"),
                input("Zustandszahl_Wert", SUPPLIER, "State Number", null, "NON_PERIODIC"),
                input("Verbrauch_m3", 300, "Value", "Gaszähler", "SUM"),
                input("Brennwert_Formel", 0, "Value", null, "FORMULA"))));
        return InvoiceFactorUpdate.targets(template);
    }

    private static List<GasFactors.Factor> factors(String calorific, String state) {
        List<GasFactors.Factor> list = new ArrayList<>();
        if (calorific != null) list.add(new GasFactors.Factor(GasFactors.Kind.CALORIFIC_VALUE, new BigDecimal(calorific), NOV, LocalDate.of(2026, 11, 30)));
        if (state != null) list.add(new GasFactors.Factor(GasFactors.Kind.STATE_NUMBER, new BigDecimal(state), NOV, LocalDate.of(2026, 11, 30)));
        return list;
    }

    @Test
    public void targetsFromTheTemplateInputs() {
        Map<GasFactors.Kind, List<InvoiceFactorUpdate.Target>> targets = demoTargets();
        assertEquals(1, targets.get(GasFactors.Kind.CALORIFIC_VALUE).size());
        assertEquals(BASE_DATA, targets.get(GasFactors.Kind.CALORIFIC_VALUE).get(0).object);
        assertEquals("State Number", targets.get(GasFactors.Kind.STATE_NUMBER).get(0).attribute);
        assertEquals(SUPPLIER, targets.get(GasFactors.Kind.STATE_NUMBER).get(0).object);
    }

    @Test
    public void newValuesAreWrittenFromTheStartOfThePeriod() {
        Fake fake = new Fake();
        fake.put(BASE_DATA, "Value", new DateTime(2026, 1, 1, 0, 0, Z), "11.1", "Manuelle Eingabe");
        fake.put(SUPPLIER, "State Number", new DateTime(2025, 1, 1, 0, 0, Z), "0.9535", null);

        List<Map<String, Object>> result = InvoiceFactorUpdate.apply(fake, factors("11.234", "0.9612"), demoTargets(), Z, "G-11 (Versorger)");

        assertEquals(Arrays.asList("100:Value@2026-11-01=11.234 Rechnungsimport G-11 (Versorger)",
                "200:State Number@2026-11-01=0.9612 Rechnungsimport G-11 (Versorger)"), fake.writes);
        assertEquals(InvoiceFactorUpdate.WRITTEN, result.get(0).get("status"));
        assertEquals("Objekt 100", result.get(0).get("objectName"));
        assertNull(result.get(0).get("previous"));
        assertNull("a new value needs no reason", fake.reasons.get(0));
    }

    @Test
    public void theSameValueInForceIsNotWrittenAgain() {
        Fake fake = new Fake();
        fake.put(BASE_DATA, "Value", new DateTime(2026, 10, 1, 0, 0, Z), "11.234", null);
        fake.put(SUPPLIER, "State Number", NOV_START, "0.9612", null);

        List<Map<String, Object>> result = InvoiceFactorUpdate.apply(fake, factors("11.2340", "0.9612"), demoTargets(), Z, "G-11");

        assertTrue(fake.writes.isEmpty());
        assertEquals(InvoiceFactorUpdate.UNCHANGED, result.get(0).get("status"));
        assertEquals(InvoiceFactorUpdate.UNCHANGED, result.get(1).get("status"));
    }

    @Test
    public void aValueSetByHandAtThatDateStaysWithAWarning() {
        Fake fake = new Fake();
        fake.put(BASE_DATA, "Value", NOV_START, "11.0", "Manuelle Eingabe 2026-11-03");

        List<Map<String, Object>> result = InvoiceFactorUpdate.apply(fake, factors("11.234", null), demoTargets(), Z, "G-11");

        assertTrue(fake.writes.isEmpty());
        assertEquals(InvoiceFactorUpdate.KEPT, result.get(0).get("status"));
        assertEquals(11.0, (Double) result.get(0).get("previous"), 1e-9);
        assertEquals("11.0", fake.at(BASE_DATA, "Value", NOV_START).getValue());
    }

    @Test
    public void aCorrectedInvoiceReplacesTheValueOfTheEarlierInvoice() {
        Fake fake = new Fake();
        fake.put(BASE_DATA, "Value", NOV_START, "11.5", "Rechnungsimport G-11 (Versorger)");

        List<Map<String, Object>> result = InvoiceFactorUpdate.apply(fake, factors("11.234", null), demoTargets(), Z, "G-11a (Versorger)");

        assertEquals(InvoiceFactorUpdate.WRITTEN, result.get(0).get("status"));
        assertEquals(11.5, (Double) result.get(0).get("previous"), 1e-9);
        assertEquals("Korrigierte Rechnung G-11a (Versorger)", fake.reasons.get(0));
    }

    @Test
    public void implausibleValuesAreNotWritten() {
        Fake fake = new Fake();
        List<Map<String, Object>> result = InvoiceFactorUpdate.apply(fake, factors("3.5", "1.2"), demoTargets(), Z, "G-11");
        assertTrue(fake.writes.isEmpty());
        assertEquals(InvoiceFactorUpdate.IMPLAUSIBLE, result.get(0).get("status"));
        assertEquals(8.0, (Double) result.get(0).get("min"), 1e-9);
        assertEquals(InvoiceFactorUpdate.IMPLAUSIBLE, result.get(1).get("status"));
    }

    @Test
    public void withoutWriteRightOrTargetNothingIsWritten() {
        Fake fake = new Fake();
        fake.readOnly.add(SUPPLIER);
        Map<GasFactors.Kind, List<InvoiceFactorUpdate.Target>> targets = demoTargets();
        targets.remove(GasFactors.Kind.CALORIFIC_VALUE);

        List<Map<String, Object>> result = InvoiceFactorUpdate.apply(fake, factors("11.234", "0.9612"), targets, Z, "G-11");

        assertTrue(fake.writes.isEmpty());
        assertEquals(InvoiceFactorUpdate.NO_TARGET, result.get(0).get("status"));
        assertEquals(InvoiceFactorUpdate.NO_RIGHT, result.get(1).get("status"));
    }

    @Test
    public void aFailingWriteIsReportedAndTheOthersGoOn() {
        Fake fake = new Fake() {
            @Override
            public void write(long object, String attribute, DateTime time, String value, String note, String reason) {
                if (object == BASE_DATA) throw new IllegalStateException("database gone");
                super.write(object, attribute, time, value, note, reason);
            }
        };
        List<Map<String, Object>> result = InvoiceFactorUpdate.apply(fake, factors("11.234", "0.9612"), demoTargets(), Z, "G-11");
        assertEquals(InvoiceFactorUpdate.ERROR, result.get(0).get("status"));
        assertEquals(InvoiceFactorUpdate.WRITTEN, result.get(1).get("status"));
    }
}
