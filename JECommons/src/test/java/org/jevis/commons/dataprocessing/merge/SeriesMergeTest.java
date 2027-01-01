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

import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.dataprocessing.merge.SeriesMerge.Cell;
import org.jevis.commons.dataprocessing.merge.SeriesMerge.Outcome;
import org.jevis.commons.dataprocessing.merge.SeriesMerge.Result;
import org.jevis.commons.dataprocessing.merge.SeriesMerge.Source;
import org.jevis.commons.dataprocessing.merge.SeriesMerge.Value;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class SeriesMergeTest {

    private static final long H = 3_600_000L;
    private static final long D = 24 * H;
    private static final long FAR = Long.MAX_VALUE / 4;

    private static List<Cell> cells(long size, int count) {
        List<Cell> cells = new ArrayList<>();
        for (int i = 0; i < count; i++) cells.add(new Cell(i * size, (i + 1) * size));
        return cells;
    }

    /** one value per listed cell index, amount = value */
    private static List<Value> fine(long size, int[] idx, double[] amount) {
        List<Value> values = new ArrayList<>();
        for (int i = 0; i < idx.length; i++) values.add(new Value(idx[i] * size, (idx[i] + 1) * size, amount[i]));
        return values;
    }

    private static Outcome merge(List<Cell> cells, Source... sources) {
        return SeriesMerge.merge(cells, Arrays.asList(sources), FAR, 0);
    }

    @Test
    public void higherPriorityWinsAndGapsComeFromTheNextSource() {
        List<Cell> cells = cells(H, 4);
        Source a = new Source("GLT", false, null, null, fine(H, new int[]{0, 1, 3}, new double[]{1, 2, 4}));
        Source b = new Source("MSCONS", false, null, null, fine(H, new int[]{0, 1, 2, 3}, new double[]{10, 20, 30, 40}));
        List<Result> r = merge(cells, a, b).results;
        assertEquals(1, r.get(0).value, 1e-9);
        assertEquals(2, r.get(1).value, 1e-9);
        assertEquals(30, r.get(2).value, 1e-9);
        assertEquals(4, r.get(3).value, 1e-9);
        assertEquals("src(GLT)", r.get(0).note());
        assertEquals("src(MSCONS)", r.get(2).note());
    }

    @Test
    public void validityLimitsASource() {
        List<Cell> cells = cells(H, 4);
        Source a = new Source("GLT", false, 2 * H, null, fine(H, new int[]{0, 1, 2, 3}, new double[]{1, 2, 3, 4}));
        Source b = new Source("MSCONS", false, null, null, fine(H, new int[]{0, 1, 2, 3}, new double[]{10, 20, 30, 40}));
        List<Result> r = merge(cells, a, b).results;
        assertEquals(10, r.get(0).value, 1e-9);
        assertEquals(20, r.get(1).value, 1e-9);
        assertEquals(3, r.get(2).value, 1e-9);
        assertEquals(4, r.get(3).value, 1e-9);
    }

    @Test
    public void partlyCoveredCellIsNotTakenByFineValues() {
        List<Cell> cells = cells(H, 1);
        /* only the first half hour of the hour */
        Source a = new Source("GLT", false, null, null, Collections.singletonList(new Value(0, H / 2, 5)));
        Source b = new Source("MSCONS", false, null, null, fine(H, new int[]{0}, new double[]{9}));
        assertEquals(9, merge(cells, a, b).results.get(0).value, 1e-9);
    }

    @Test
    public void invoiceFillsTheRestKeepingItsTotal() {
        List<Cell> days = cells(D, 10);
        Source glt = new Source("GLT", false, null, null, fine(D, new int[]{0, 1, 2, 3, 4, 5}, new double[]{10, 10, 10, 10, 10, 10}));
        Source inv = new Source("RECHNUNG", true, null, null, Collections.singletonList(new Value(0, 10 * D, 100)));
        Outcome o = merge(days, glt, inv);
        double sum = 0;
        for (Result r : o.results) sum += r.value;
        assertEquals(100, sum, 1e-9);
        for (int i = 6; i < 10; i++) {
            assertEquals(10, o.results.get(i).value, 1e-9);
            assertEquals("src(RECHNUNG),split(100)", o.results.get(i).note());
        }
        assertTrue(o.warnings.isEmpty());
    }

    @Test
    public void invoiceRanksAfterRowsWhateverItsPosition() {
        List<Cell> days = cells(D, 2);
        Source inv = new Source("RECHNUNG", true, null, null, Collections.singletonList(new Value(0, 2 * D, 50)));
        Source glt = new Source("GLT", false, null, null, fine(D, new int[]{0, 1}, new double[]{20, 22}));
        List<Result> r = merge(days, inv, glt).results;
        assertEquals(20, r.get(0).value, 1e-9);
        assertEquals(22, r.get(1).value, 1e-9);
        assertEquals("src(GLT)", r.get(1).note());
    }

    @Test
    public void coarseValueIsWeightedByARowOutsideItsValidity() {
        List<Cell> days = cells(D, 4);
        /* the profile row is valid only from day 4 on, but its values still weight the invoice */
        Source profile = new Source("GLT", false, 4 * D, null, fine(D, new int[]{0, 1, 2, 3}, new double[]{1, 1, 2, 4}));
        Source inv = new Source("RECHNUNG", true, null, null, Collections.singletonList(new Value(0, 4 * D, 80)));
        Outcome o = merge(days, profile, inv);
        assertEquals(10, o.results.get(0).value, 1e-9);
        assertEquals(10, o.results.get(1).value, 1e-9);
        assertEquals(20, o.results.get(2).value, 1e-9);
        assertEquals(40, o.results.get(3).value, 1e-9);
        assertEquals("src(RECHNUNG),split(100,w)", o.results.get(3).note());
        assertEquals(ValueMarks.WEIGHTED, (char) o.results.get(3).weighting);
    }

    @Test
    public void weightingToleratesAFewMissingReferenceCells() {
        List<Cell> days = cells(D, 10);
        /* the reference ends one day early (9 of 10 cells): still weighted, the last day gets the mean weight */
        int[] idx = {0, 1, 2, 3, 4, 5, 6, 7, 8};
        double[] v = {1, 1, 1, 1, 1, 1, 1, 1, 10};
        Source profile = new Source("GLT", false, 20 * D, null, fine(D, idx, v));
        Source inv = new Source("RECHNUNG", true, null, null, Collections.singletonList(new Value(0, 10 * D, 180)));
        Outcome o = merge(days, profile, inv);
        double mean = 18.0 / 9;
        double total = 18 + mean;
        assertEquals(180 * 10 / total, o.results.get(8).value, 1e-9);
        assertEquals(180 * mean / total, o.results.get(9).value, 1e-9);
        assertEquals(ValueMarks.WEIGHTED, (char) o.results.get(9).weighting);
        /* below 90 % coverage it stays linear */
        Source shortRef = new Source("GLT", false, 20 * D, null, fine(D, new int[]{0, 1, 2, 3, 4, 5, 6, 7}, new double[]{1, 1, 1, 1, 1, 1, 1, 10}));
        Outcome linear = merge(days, shortRef, inv);
        assertEquals(18, linear.results.get(7).value, 1e-9);
        assertEquals(null, linear.results.get(7).weighting);
    }

    @Test
    public void negativeRemainderCountsAsZeroWithAWarning() {
        List<Cell> days = cells(D, 3);
        Source glt = new Source("GLT", false, null, null, fine(D, new int[]{0, 1}, new double[]{40, 40}));
        Source inv = new Source("RECHNUNG", true, null, null, Collections.singletonList(new Value(0, 3 * D, 50)));
        Outcome o = merge(days, glt, inv);
        assertEquals(0, o.results.get(2).value, 1e-9);
        assertEquals(1, o.warnings.size());
        assertTrue(o.warnings.get(0).startsWith("negativeRemainder:RECHNUNG"));
    }

    @Test
    public void coarseValueOutsideItsValidityIsIgnored() {
        List<Cell> days = cells(D, 2);
        Source inv = new Source("RECHNUNG", true, D, null, Collections.singletonList(new Value(0, 2 * D, 50)));
        List<Result> r = merge(days, inv).results;
        assertNull(r.get(0).value);
        assertNull(r.get(1).value);
    }

    @Test
    public void cellWithoutSourceStaysEmpty() {
        List<Cell> cells = cells(H, 3);
        Source a = new Source("GLT", false, null, null, fine(H, new int[]{0, 2}, new double[]{1, 3}));
        List<Result> r = merge(cells, a).results;
        assertNull(r.get(1).value);
        assertEquals("", r.get(1).note());
        assertTrue(r.get(1).amounts.isEmpty());
    }

    @Test
    public void coarseValueOverPartialCellsSharesByTime() {
        /* a daily value into hours: 24 cells, each gets 1/24 */
        List<Cell> hours = cells(H, 24);
        Source daily = new Source("TAG", false, null, null, Collections.singletonList(new Value(0, D, 48)));
        List<Result> r = merge(hours, daily).results;
        for (Result x : r) assertEquals(2, x.value, 1e-9);
    }

    @Test
    public void provisionalWhileAHigherSourceHasNotDelivered() {
        List<Cell> cells = cells(H, 3);
        Source a = new Source("GLT", false, null, null, fine(H, new int[]{0}, new double[]{1}));
        Source b = new Source("MSCONS", false, null, null, fine(H, new int[]{0, 1, 2}, new double[]{10, 20, 30}));
        long now = 3 * H;
        Outcome o = SeriesMerge.merge(cells, Arrays.asList(a, b), now, H);
        assertFalse(o.results.get(0).provisional);   // GLT itself
        assertFalse(o.results.get(1).provisional);   // ended 2 h ago = not later than now − wait
        assertTrue(o.results.get(2).provisional);    // GLT may still deliver
        assertEquals(30, o.results.get(2).value, 1e-9);
    }

    @Test
    public void aggregationSumsDaysIntoAPeriodAndKeepsShares() {
        List<Cell> days = cells(D, 4);
        Source glt = new Source("GLT", false, null, null, fine(D, new int[]{0, 1, 2}, new double[]{30, 30, 30}));
        Source ms = new Source("MSCONS", false, null, null, fine(D, new int[]{0, 1, 2, 3}, new double[]{1, 1, 1, 10}));
        List<Result> cellsResult = merge(days, glt, ms).results;
        List<Result> periods = SeriesMerge.aggregate(cellsResult, Arrays.asList(new Cell(0, 2 * D), new Cell(2 * D, 4 * D)));
        assertEquals(60, periods.get(0).value, 1e-9);
        assertEquals("src(GLT)", periods.get(0).note());
        assertEquals(40, periods.get(1).value, 1e-9);
        assertEquals("src(GLT:75,MSCONS:25)", periods.get(1).note());
    }

    @Test
    public void aggregationWithAGapDayIsEmpty() {
        List<Cell> days = cells(D, 2);
        Source glt = new Source("GLT", false, null, null, fine(D, new int[]{0}, new double[]{30}));
        List<Result> periods = SeriesMerge.aggregate(merge(days, glt).results, Collections.singletonList(new Cell(0, 2 * D)));
        assertNull(periods.get(0).value);
    }

    @Test
    public void valueMarksReadAndCombineSources() {
        ValueMarks m = ValueMarks.of("src(GLT:72,MSCONS:28),split(30)");
        assertEquals(0.72, m.getSources().get("GLT"), 1e-9);
        assertEquals(0.28, m.getSources().get("MSCONS"), 1e-9);
        Map<String, String> labels = new HashMap<>();
        labels.put("GLT", "Gebäudeleittechnik");
        String text = m.text("de", labels);
        assertTrue(text, text.startsWith("Quelle: Gebäudeleittechnik 72 %, MSCONS 28 %"));
        assertEquals("Source: GLT", ValueMarks.of("src(GLT)").text("en"));

        ValueMarks combined = ValueMarks.combine(Arrays.asList(30d, 10d), Arrays.asList(ValueMarks.of("src(GLT)"), ValueMarks.of("src(MSCONS)")));
        assertEquals("srcs(GLT:75,MSCONS:25)", combined.toSourceToken());
        assertNull(combined.toEstToken());
        assertEquals(0.25, ValueMarks.of(combined.toSourceToken()).getSources().get("MSCONS"), 1e-9);
        assertNull(ValueMarks.of("diff").toSourceToken());
        assertTrue(ValueMarks.of("src(GLT)").toJson("de").containsKey("sources"));
    }
}
