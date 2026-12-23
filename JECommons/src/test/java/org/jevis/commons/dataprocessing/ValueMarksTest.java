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
package org.jevis.commons.dataprocessing;

import org.junit.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.Assert.*;

public class ValueMarksTest {

    @Test
    public void unmarkedNotes() {
        assertSame(ValueMarks.NONE, ValueMarks.of(null));
        assertSame(ValueMarks.NONE, ValueMarks.of(""));
        assertSame(ValueMarks.NONE, ValueMarks.of("alignment(yes,900s),diff,agg(yes,4,sum)"));
        assertSame(ValueMarks.NONE, ValueMarks.of("split(0)"));
        assertNull(ValueMarks.NONE.toJson("de"));
    }

    @Test
    public void splitShareAndText() {
        ValueMarks m = ValueMarks.of("alignment(no),diff,split(38)");
        assertEquals(0.38, m.getEstimatedShare(), 1e-9);
        assertTrue(m.getKinds().contains(ValueMarks.KIND_SPLIT));
        assertEquals("38 % aus Ablesungen verteilt", m.text("de"));
        assertEquals("38 % distributed from meter readings", m.text("en"));
        assertEquals("38 % aus Ablesungen verteilt (gewichtet)", ValueMarks.of("split(38,w)").text("de"));
        assertEquals("100 % distributed from meter readings (linear, reference without values)",
                ValueMarks.of("split(100,l)").text("en"));
    }

    @Test
    public void gapLimitDeltaUserExchange() {
        ValueMarks gap = ValueMarks.of("gap(Interpolation)");
        assertEquals(1, gap.getEstimatedShare(), 0);
        assertEquals("Lücke gefüllt (Interpolation)", gap.text("de"));
        ValueMarks limit = ValueMarks.of("limit(Step1)");
        assertEquals(0, limit.getEstimatedShare(), 0);
        assertEquals("Grenzwert überschritten", limit.text("de"));
        assertEquals("Limit exceeded, replaced (default value)", ValueMarks.of("limit(Default)").text("en"));
        assertEquals(1, ValueMarks.of("delta(Median)").getEstimatedShare(), 0);
        ValueMarks user = ValueMarks.of("diff,userValue");
        assertEquals(0, user.getEstimatedShare(), 0);
        assertEquals("Manuell geänderter Wert", user.text("de"));
        ValueMarks both = ValueMarks.of("split(60),mx");
        assertEquals("60 % aus Ablesungen verteilt; Zählerwechsel im Zeitraum", both.text("de"));
        assertTrue(both.isDistributedOnly());
        assertTrue(ValueMarks.of("diff,split(38)").isDistributedOnly());
        assertFalse(gap.isDistributedOnly());
        assertFalse(user.isDistributedOnly());
    }

    @Test
    public void tokensKeepCommasInParentheses() {
        assertEquals(Arrays.asList("alignment(yes,900s)", "split(20,w)", "mx"),
                ValueMarks.tokens("alignment(yes,900s),split(20,w),mx"));
        assertEquals("split(38,w)", ValueMarks.splitToken(0.381, 'w'));
        assertEquals("split(1)", ValueMarks.splitToken(0.002, null));
        assertEquals("a,split(5)", ValueMarks.append("a", "split(5)"));
        assertEquals("split(5)", ValueMarks.append(null, "split(5)"));
    }

    @Test
    public void aggregation() {
        ValueMarks combined = ValueMarks.combine(Arrays.asList(100d, 300d, null),
                Arrays.asList(ValueMarks.of("split(100)"), ValueMarks.NONE, ValueMarks.of("gap(Default)")));
        assertEquals(0.25, combined.getEstimatedShare(), 1e-9);
        assertEquals("est(25,split,gap)", combined.toEstToken());
        ValueMarks parsed = ValueMarks.of("Aggregation(4/1,2)," + combined.toEstToken());
        assertEquals(0.25, parsed.getEstimatedShare(), 1e-9);
        assertEquals("25 % geschätzt (aus Ablesungen verteilt, Lücke gefüllt)", parsed.text("de"));
        assertFalse(parsed.isDistributedOnly());
        Map<String, Object> json = parsed.toJson("en");
        assertEquals(0.25, (Double) json.get("est"), 0);
        assertEquals(Arrays.asList("split", "gap"), json.get("kinds"));
        assertEquals("25 % estimated (distributed from meter readings, gap filled)", json.get("text"));
        /* only distributed values: no "geschätzt" */
        ValueMarks distributed = ValueMarks.of("Aggregation(4/1,2),est(38,split)");
        assertEquals("38 % aus Ablesungen verteilt", distributed.text("de"));
        assertEquals("38 % distributed from meter readings", distributed.text("en"));
        assertEquals("38 % aus Ablesungen verteilt (Zählerwechsel)", ValueMarks.of("Aggregation(4/1,2),est(38,split,exchange)").text("de"));
        assertSame(ValueMarks.NONE, ValueMarks.combine(Arrays.asList(1d), Arrays.asList(ValueMarks.NONE)));
    }
}
