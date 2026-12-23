/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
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
package org.jevis.jeconfig.application.Chart.data;

import org.jevis.commons.dataprocessing.ValueMarks;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class MarkStyleTest {

    @Test
    public void tagShowsTheEstimatedShareInTheLanguage() {
        /* only distributed from meter readings: "verteilt"; filled or replaced values: "geschätzt" */
        assertEquals("verteilt 38 %", MarkStyle.tag(ValueMarks.of("diff,split(38)"), "de"));
        assertEquals("distributed 38 %", MarkStyle.tag(ValueMarks.of("diff,split(38)"), "en"));
        assertEquals("verteilt 40 %", MarkStyle.tag(ValueMarks.of("diff,split(40),mx"), "de"));
        assertEquals("geschätzt 100 %", MarkStyle.tag(ValueMarks.of("gap(Interpolation)"), "de"));
        assertEquals("verteilt 12 %", MarkStyle.tag(ValueMarks.of("Aggregation(SUM),est(12,split)"), "de"));
        assertEquals("geschätzt 12 %", MarkStyle.tag(ValueMarks.of("Aggregation(SUM),est(12,split,gap)"), "de"));
        assertEquals("estimated 12 %", MarkStyle.tag(ValueMarks.of("Aggregation(SUM),est(12,split,gap)"), "en"));
    }

    @Test
    public void tagOfAMarkWithoutShareAndOfNoMark() {
        assertEquals("markiert", MarkStyle.tag(ValueMarks.of("diff,mx"), "de"));
        assertEquals("marked", MarkStyle.tag(ValueMarks.of("userValue"), "en"));
        assertEquals("", MarkStyle.tag(ValueMarks.of("diff,alignment(no)"), "de"));
        assertEquals("", MarkStyle.tag(null, "de"));
    }

    @Test
    public void chartLabelOnlyForMarksWithoutClassicLabel() {
        assertEquals("~38%", MarkStyle.chartLabel("diff,split(38,w)"));
        assertEquals("~38%", MarkStyle.chartLabel("Aggregation(SUM),est(38,split,gap)"));
        assertEquals("~100%", MarkStyle.chartLabel("Aggregation(SUM),est(100,gap)"));
        assertEquals("MX", MarkStyle.chartLabel("diff,mx"));
        assertEquals("~40%, MX", MarkStyle.chartLabel("diff,split(40),mx"));
        /* gap and limit keep their classic labels G / L2, split(0) is no mark */
        assertNull(MarkStyle.chartLabel("gap(Interpolation)"));
        assertNull(MarkStyle.chartLabel("limit(Default)"));
        assertNull(MarkStyle.chartLabel("diff,split(0)"));
        assertNull(MarkStyle.chartLabel(null));
        assertNull(MarkStyle.chartLabel(""));
    }

    @Test
    public void marksOnlyWhenSwitchedOn() {
        /* rows and widgets show the marks only with "showEstimated" (off by default) */
        assertTrue(MarkStyle.marks("diff,split(38)", false).isEmpty());
        assertFalse(MarkStyle.marks("diff,split(38)", true).isEmpty());
        assertEquals("", MarkStyle.tag(MarkStyle.marks("gap(Interpolation)", false), "de"));
    }

    @Test
    public void dashboardValueGetsTheTagOnlyWhenTheWidgetShowsMarks() {
        assertEquals("10,00 kWh \u00b7 verteilt 38 %", MarkStyle.withTag("10,00 kWh", "diff,split(38)", true, "de"));
        assertEquals("10,00 kWh \u00b7 estimated 100 %", MarkStyle.withTag("10,00 kWh", "gap(Interpolation)", true, "en"));
        assertEquals("10,00 kWh", MarkStyle.withTag("10,00 kWh", "diff,split(38)", false, "de"));
        assertEquals("10,00 kWh", MarkStyle.withTag("10,00 kWh", "diff", true, "de"));
        assertEquals("", MarkStyle.withTag("", "diff,split(38)", true, "de"));
    }

    @Test
    public void percentKeepsTinySharesVisible() {
        assertEquals(0, MarkStyle.percent(0));
        assertEquals(1, MarkStyle.percent(0.003));
        assertEquals(38, MarkStyle.percent(0.381));
        assertEquals(100, MarkStyle.percent(1.5));
    }

    @Test
    public void shareTextOfASeries() {
        assertEquals("davon nicht gemessen 25 %", MarkStyle.shareText(0.25, "de"));
        assertEquals("of which not measured 25 %", MarkStyle.shareText(0.25, "en"));
        assertEquals("", MarkStyle.shareText(0, "de"));
        assertEquals("", MarkStyle.shareText(Double.NaN, "de"));
    }

    @Test
    public void estimatedShareIsWeightedByTheValues() {
        /* 100 fully estimated (gap) of 400 → 25 %; the split value 300 with split(0) adds nothing */
        double share = MarkStyle.estimatedShare(Arrays.asList(100d, 300d), Arrays.asList("gap(Interpolation)", "diff,split(0)"));
        assertEquals(0.25, share, 1e-9);
        assertEquals(0, MarkStyle.estimatedShare(Arrays.asList(1d, 2d), Arrays.asList("diff", null)), 1e-9);
        assertEquals(0, MarkStyle.estimatedShare(Collections.emptyList(), Collections.emptyList()), 1e-9);
        /* half of 200 distributed → 50 % of 200 of 400 = 25 % */
        assertEquals(0.25, MarkStyle.estimatedShare(Arrays.asList(200d, 200d), Arrays.asList("split(50)", "diff")), 1e-9);
    }

    @Test
    public void joinSkipsEmptyParts() {
        assertEquals("G, geschätzt 100 %", MarkStyle.join(", ", "G", "geschätzt 100 %"));
        assertEquals("a", MarkStyle.join("\n", null, "a", " "));
        assertNull(MarkStyle.join(", ", null, ""));
    }

    @Test
    public void markerStyleIsDashedForEstimatedValues() {
        assertEquals("strokeColor=0x112233ff; fillColor= 0x112233ff;strokeDashPattern=0",
                MarkStyle.markerStyle("0x112233ff", "0xaabbccff", false));
        String estimated = MarkStyle.markerStyle("0x112233ff", "0xaabbccff", true);
        assertTrue(estimated.contains("strokeColor=0xaabbccff"));
        assertTrue(estimated.contains(MarkStyle.ESTIMATED_DASH));
    }
}
