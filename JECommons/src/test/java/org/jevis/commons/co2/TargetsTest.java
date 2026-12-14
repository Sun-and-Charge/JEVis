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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/** Targets JSON: parse, validation, write with unknown keys, year targets and the monthly spread (R17). */
public class TargetsTest {

    static final ObjectMapper MAPPER = new ObjectMapper();

    static JsonNode json(String text) throws Exception {
        return MAPPER.readTree(text);
    }

    @Test
    public void parseAndYearTargets() {
        List<Targets.Target> list = Targets.parse("{\"targets\": [{\"year\": 2027, \"mode\": \"ABSOLUTE\", \"value\": 120000, \"baseYear\": 2025},"
                + "{\"year\": 2026, \"mode\": \"reduction\", \"baseYear\": 2024, \"percent\": 10}]}");
        assertEquals(2, list.size());
        Targets.Target t2026 = Targets.forYear(list, 2026);
        assertEquals("sorted by year", 2026, list.get(0).getYear());
        assertTrue(t2026.isReduction());
        assertEquals(Integer.valueOf(2024), t2026.getBaseYear());
        assertEquals(90d, t2026.yearTarget(100d), 1e-9);
        assertNull("reduction without base total", t2026.yearTarget(null));
        Targets.Target t2027 = Targets.forYear(list, 2027);
        assertEquals(120000d, t2027.yearTarget(null), 1e-9);
        assertEquals(120000d, t2027.yearTarget(5d), 1e-9);
        assertNull(Targets.forYear(list, 2030));
        /* negative percent = growth */
        assertEquals(110d, new Targets.Target(2026, Targets.MODE_REDUCTION, 2025, -10d, null).yearTarget(100d), 1e-9);
    }

    @Test
    public void parseEmptyOrBroken() {
        assertTrue(Targets.parse(null).isEmpty());
        assertTrue(Targets.parse("").isEmpty());
        assertTrue(Targets.parse("not json").isEmpty());
        assertTrue(Targets.parse("{\"other\": 1}").isEmpty());
        assertEquals("a plain list is read too", 1, Targets.parse("[{\"year\": 2026, \"mode\": \"ABSOLUTE\", \"value\": 1}]").size());
        assertEquals("entries without year are left out", 0, Targets.parse("{\"targets\": [{\"mode\": \"ABSOLUTE\"}]}").size());
    }

    @Test
    public void validation() throws Exception {
        assertTrue(Targets.validate(json("[]")).isEmpty());
        assertTrue(Targets.validate(json("[{\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2024, \"percent\": 10},"
                + "{\"year\": 2027, \"mode\": \"ABSOLUTE\", \"value\": 0}]")).isEmpty());
        assertFalse(Targets.validate(json("{}")).isEmpty());
        assertFalse("year range", Targets.validate(json("[{\"year\": 1999, \"mode\": \"ABSOLUTE\", \"value\": 1}]")).isEmpty());
        assertFalse("year range", Targets.validate(json("[{\"year\": 2101, \"mode\": \"ABSOLUTE\", \"value\": 1}]")).isEmpty());
        assertFalse("one per year", Targets.validate(json("[{\"year\": 2026, \"mode\": \"ABSOLUTE\", \"value\": 1},"
                + "{\"year\": 2026, \"mode\": \"ABSOLUTE\", \"value\": 2}]")).isEmpty());
        assertFalse("mode", Targets.validate(json("[{\"year\": 2026, \"mode\": \"SOMETHING\", \"value\": 1}]")).isEmpty());
        assertFalse("percent range", Targets.validate(json("[{\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2025, \"percent\": 101}]")).isEmpty());
        assertTrue("-100 allowed", Targets.validate(json("[{\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2025, \"percent\": -100}]")).isEmpty());
        assertFalse("value >= 0", Targets.validate(json("[{\"year\": 2026, \"mode\": \"ABSOLUTE\", \"value\": -1}]")).isEmpty());
        assertFalse("base year before year", Targets.validate(json("[{\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2026, \"percent\": 5}]")).isEmpty());
        assertFalse("reduction needs a base year", Targets.validate(json("[{\"year\": 2026, \"mode\": \"REDUCTION\", \"percent\": 5}]")).isEmpty());
        assertFalse("value missing", Targets.validate(json("[{\"year\": 2026, \"mode\": \"ABSOLUTE\"}]")).isEmpty());
        assertEquals("all problems at once", 2, Targets.validate(json("[{\"year\": 1990, \"mode\": \"ABSOLUTE\", \"value\": -5}]")).size());
    }

    @Test
    public void writeKeepsUnknownKeys() throws Exception {
        String stored = "{\"targets\": [{\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2024, \"percent\": 10, \"comment\": \"Musterwerk\"},"
                + "{\"year\": 2025, \"mode\": \"ABSOLUTE\", \"value\": 5}], \"author\": \"demo\"}";
        String written = Targets.write(stored, json("[{\"year\": 2027, \"mode\": \"absolute\", \"value\": 100, \"percent\": 3},"
                + "{\"year\": 2026, \"mode\": \"REDUCTION\", \"baseYear\": 2025, \"percent\": 12}]"));
        JsonNode root = json(written);
        assertEquals("document key kept", "demo", root.get("author").asText());
        JsonNode list = root.get("targets");
        assertEquals("2025 removed", 2, list.size());
        assertEquals(2026, list.get(0).get("year").asInt());
        assertEquals("entry key kept", "Musterwerk", list.get(0).get("comment").asText());
        assertEquals(2025, list.get(0).get("baseYear").asInt());
        assertEquals(12, list.get(0).get("percent").asInt());
        assertEquals("ABSOLUTE", list.get(1).get("mode").asText());
        assertFalse("keys of the other mode dropped", list.get(1).has("percent"));
        assertEquals(1, Targets.parse(Targets.write(null, json("[{\"year\": 2026, \"mode\": \"ABSOLUTE\", \"value\": 1}]"))).size());
        assertEquals(0, Targets.list(Targets.write("broken", json("[]"))).size());
    }

    @Test
    public void monthlyByProfile() {
        Double[] base = new Double[12];
        Arrays.fill(base, 10d);
        base[0] = 30d;
        base[11] = 20d;
        double total = 30 + 20 + 10 * 10;
        double[] months = Targets.monthly(1500d, 2026, base);
        assertEquals(1500d * 30 / total, months[0], 1e-9);
        assertEquals(1500d * 10 / total, months[5], 1e-9);
        assertEquals(1500d * 20 / total, months[11], 1e-9);
        assertEquals(1500d, Arrays.stream(months).sum(), 1e-9);
        assertEquals(Double.valueOf(total), Targets.completeTotal(base));
    }

    @Test
    public void monthlyByDays() {
        double[] months = Targets.monthly(365d, 2026, null);
        assertEquals(31d, months[0], 1e-9);
        assertEquals(28d, months[1], 1e-9);
        assertEquals(30d, months[3], 1e-9);
        /* leap year */
        months = Targets.monthly(366d, 2028, null);
        assertEquals(29d, months[1], 1e-9);
        /* incomplete base year */
        Double[] base = new Double[12];
        Arrays.fill(base, 10d);
        base[4] = null;
        months = Targets.monthly(365d, 2026, base);
        assertEquals(31d, months[0], 1e-9);
        assertNull(Targets.completeTotal(base));
        /* base year total 0 */
        Arrays.fill(base, 0d);
        months = Targets.monthly(365d, 2026, base);
        assertEquals(30d, months[10], 1e-9);
    }

    @Test
    public void reductionAgainstAnIncompleteBaseYear() {
        Double[] base = new Double[12];
        base[10] = 200d;
        base[11] = 100d;
        Double[] months = Targets.monthlyReduction(base, 10);
        assertEquals(12, months.length);
        for (int m = 0; m < 10; m++) assertNull("no base value, no target", months[m]);
        assertEquals(180d, months[10], 1e-9);
        assertEquals(90d, months[11], 1e-9);
        assertNull(Targets.monthlyReduction(null, 10)[0]);
    }
}
