/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.data.reportlink;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Tender point 07: summary fields of a link map */
public class LinkSummaryTest {

    static Map<String, Object> sample(Object value, String unit) {
        Map<String, Object> map = new HashMap<>();
        map.put("timestamp", 46000.0);
        map.put("value", value);
        map.put("unit", unit);
        return map;
    }

    static Map<String, Object> link(List<Map<String, Object>> values) {
        Map<String, Object> link = new HashMap<>();
        link.put("Value", values);
        link.put("value", values);
        return link;
    }

    @Test
    public void numbers() {
        Map<String, Object> link = link(Arrays.asList(sample(10.0, "kWh"), sample(30.5, "kWh"), sample("kein Wert", "kWh"),
                sample(-4L, "kWh"), sample(Double.NaN, "kWh")));
        LinkSummary.put(link);
        assertEquals(36.5, (Double) link.get("sum"), 1e-9);
        assertEquals(36.5 / 3, (Double) link.get("avg"), 1e-9);
        assertEquals(-4.0, link.get("min"));
        assertEquals(30.5, link.get("max"));
        assertEquals(3, link.get("count"));
        assertEquals(10.0, link.get("first"));
        assertEquals(-4.0, link.get("last"));
        assertEquals("kWh", link.get("unit"));
    }

    @Test
    public void noData() {
        /* the placeholder of a period without data (ProcessHelper.defSampleMap) */
        Map<String, Object> link = link(Collections.singletonList(sample("NO DATA", "NO UNIT")));
        LinkSummary.put(link);
        assertNull(link.get("sum"));
        assertNull(link.get("avg"));
        assertNull(link.get("min"));
        assertNull(link.get("max"));
        assertNull(link.get("first"));
        assertNull(link.get("last"));
        assertEquals(0, link.get("count"));
        assertEquals("", link.get("unit"));

        Map<String, Object> empty = new HashMap<>();
        LinkSummary.put(empty);
        assertEquals(0, empty.get("count"));
        assertEquals("", empty.get("unit"));
    }

    @Test
    public void existingFieldsKept() {
        Map<String, Object> link = link(Collections.singletonList(sample(5.0, "m³")));
        link.put("unit", Collections.singletonMap("value", "Attribut"));
        LinkSummary.put(link);
        assertEquals(Collections.singletonMap("value", "Attribut"), link.get("unit"));
        assertEquals(5.0, link.get("sum"));
    }
}
