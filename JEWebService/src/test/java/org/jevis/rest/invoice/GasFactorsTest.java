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
package org.jevis.rest.invoice;

import org.junit.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Calorific value and state number read from gas invoices (neutral sample texts).
 */
public class GasFactorsTest {

    private static final LocalDate NOV = LocalDate.of(2026, 11, 1);
    private static final LocalDate NOV_END = LocalDate.of(2026, 11, 30);

    private static EInvoice invoice(String... notes) {
        EInvoice invoice = new EInvoice();
        for (String note : notes) invoice.notes.add(note);
        return invoice;
    }

    private static GasFactors.Factor only(List<GasFactors.Factor> factors, GasFactors.Kind kind) {
        GasFactors.Factor found = null;
        for (GasFactors.Factor f : factors) {
            if (f.kind == kind) {
                assertNull("one " + kind, found);
                found = f;
            }
        }
        return found;
    }

    @Test
    public void bothFromTheDemoNoteWithThePeriodOfTheInvoice() {
        List<GasFactors.Factor> factors = GasFactors.read(
                invoice("Verbrauch 12345 m³ × Zustandszahl 0,9535 × Brennwert 11,234 kWh/m³"), NOV, NOV_END, null);
        assertEquals(2, factors.size());
        assertEquals(new BigDecimal("0.9535"), only(factors, GasFactors.Kind.STATE_NUMBER).value);
        GasFactors.Factor calorific = only(factors, GasFactors.Kind.CALORIFIC_VALUE);
        assertEquals(new BigDecimal("11.234"), calorific.value);
        assertEquals(NOV, calorific.from);
        assertEquals(NOV_END, calorific.to);
    }

    @Test
    public void lineTextsUseThePeriodOfTheLine() {
        EInvoice invoice = new EInvoice();
        EInvoice.Line october = new EInvoice.Line();
        october.name = "Arbeitspreis Erdgas";
        october.periodStart = LocalDate.of(2026, 10, 1);
        october.periodEnd = LocalDate.of(2026, 10, 31);
        october.texts.add("Abrechnungsbrennwert: 11.05 kWh/m³");
        october.texts.add("Zustandszahl: 0.9612");
        EInvoice.Line november = new EInvoice.Line();
        november.name = "Arbeitspreis Erdgas";
        november.periodStart = NOV;
        november.periodEnd = NOV_END;
        november.texts.add("Brennwert (Hs,eff) 11,31 kWh/m³");
        invoice.lines.add(october);
        invoice.lines.add(november);

        List<GasFactors.Factor> factors = GasFactors.read(invoice, LocalDate.of(2026, 10, 1), NOV_END, null);
        assertEquals(3, factors.size());
        assertEquals(LocalDate.of(2026, 10, 1), factors.get(0).from);
        assertEquals(new BigDecimal("11.05"), factors.get(0).value);
        assertEquals(GasFactors.Kind.STATE_NUMBER, factors.get(1).kind);
        assertEquals(NOV, factors.get(2).from);
        assertEquals(new BigDecimal("11.31"), factors.get(2).value);
    }

    @Test
    public void theSameValueTwiceCountsOnceDifferentValuesAreLeftOut() {
        List<String> warnings = new ArrayList<>();
        List<GasFactors.Factor> factors = GasFactors.read(invoice("Brennwert 11,2 kWh/m³", "Brennwert: 11.2",
                "Zustandszahl 0,95", "Zustandszahl 0,96"), NOV, NOV_END, warnings);
        assertEquals(1, factors.size());
        assertEquals(GasFactors.Kind.CALORIFIC_VALUE, factors.get(0).kind);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("state number"));
    }

    @Test
    public void wordsAndDatesAreNoValues() {
        assertTrue(GasFactors.read(invoice("Wartung Brennwertkessel 2 Stück", "Brennwert gültig ab 01.11.2026",
                "Zustandszahl siehe Anlage", "Gas 1.234 m³"), NOV, NOV_END, null).isEmpty());
    }

    @Test
    public void implausibleValuesAreReadAndJudgedLater() {
        List<GasFactors.Factor> factors = GasFactors.read(invoice("Brennwert 3,5 kWh/m³", "Zustandszahl 0,9"), NOV, NOV_END, null);
        assertFalse(only(factors, GasFactors.Kind.CALORIFIC_VALUE).kind.plausible(new BigDecimal("3.5")));
        assertTrue(GasFactors.Kind.STATE_NUMBER.plausible(only(factors, GasFactors.Kind.STATE_NUMBER).value));
        assertTrue(GasFactors.Kind.CALORIFIC_VALUE.plausible(new BigDecimal("8")));
        assertTrue(GasFactors.Kind.CALORIFIC_VALUE.plausible(new BigDecimal("13")));
        assertFalse(GasFactors.Kind.STATE_NUMBER.plausible(new BigDecimal("1.01")));
    }

    @Test
    public void jsonRoundTrip() {
        List<GasFactors.Factor> factors = GasFactors.read(
                invoice("Zustandszahl 0,9535", "Brennwert 11,234 kWh/m³"), NOV, null, null);
        List<GasFactors.Factor> back = GasFactors.fromJson(GasFactors.toJson(factors));
        assertEquals(2, back.size());
        assertEquals(GasFactors.Kind.STATE_NUMBER, back.get(0).kind);
        assertEquals(new BigDecimal("0.9535"), back.get(0).value);
        assertEquals(NOV, back.get(1).from);
        assertNull(back.get(1).to);
        assertTrue(GasFactors.fromJson("not json").isEmpty());
        assertTrue(GasFactors.fromJson(null).isEmpty());
    }

    @Test
    public void analysisOfAGasInvoiceCarriesTheFactors() {
        EInvoice invoice = invoice("Zustandszahl 0,9535", "Brennwert 11,234 kWh/m³");
        invoice.number = "G-1";
        invoice.net = BigDecimal.TEN;
        invoice.gross = BigDecimal.TEN;
        invoice.periodStart = NOV;
        invoice.periodEnd = NOV_END;
        InvoiceAnalysis.Analysis analysis = InvoiceAnalysis.analyse(invoice);
        assertEquals(2, analysis.gasFactors.size());
    }
}
