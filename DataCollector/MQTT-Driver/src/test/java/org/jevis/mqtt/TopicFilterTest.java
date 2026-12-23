/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MQTT-Driver.
 * <p>
 * MQTT-Driver is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * MQTT-Driver is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MQTT-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MQTT-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mqtt;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TopicFilterTest {

    @Test
    void validFilters() {
        assertNull(TopicFilter.problem("werk/halle1/strom"));
        assertNull(TopicFilter.problem("werk/+/strom"));
        assertNull(TopicFilter.problem("werk/#"));
        assertNull(TopicFilter.problem("#"));
        assertNull(TopicFilter.problem("+"));
        assertNotNull(TopicFilter.problem(""));
        assertNotNull(TopicFilter.problem(null));
        assertNotNull(TopicFilter.problem("werk/#/strom"));
        assertNotNull(TopicFilter.problem("werk/halle#"));
        assertNotNull(TopicFilter.problem("werk/halle+/strom"));
    }

    @Test
    void singleLevelWildcard() {
        assertTrue(TopicFilter.matches("werk/+/strom", "werk/halle1/strom"));
        assertTrue(TopicFilter.matches("werk/+/strom", "werk//strom"));
        assertFalse(TopicFilter.matches("werk/+/strom", "werk/halle1/a/strom"));
        assertFalse(TopicFilter.matches("werk/+", "werk"));
        assertTrue(TopicFilter.matches("+/+", "/werk"));
    }

    @Test
    void multiLevelWildcard() {
        assertTrue(TopicFilter.matches("werk/#", "werk/halle1/strom"));
        assertTrue(TopicFilter.matches("werk/#", "werk"));
        assertTrue(TopicFilter.matches("#", "werk/halle1"));
        assertFalse(TopicFilter.matches("werk/#", "werkstatt/strom"));
        assertFalse(TopicFilter.matches("werk/halle1", "werk/halle1/strom"));
        assertTrue(TopicFilter.matches("werk/halle1/strom", "werk/halle1/strom"));
    }

    @Test
    void dollarTopicsAreNotMatchedByLeadingWildcards() {
        assertFalse(TopicFilter.matches("#", "$SYS/broker/uptime"));
        assertFalse(TopicFilter.matches("+/broker/uptime", "$SYS/broker/uptime"));
        assertTrue(TopicFilter.matches("$SYS/#", "$SYS/broker/uptime"));
    }

    @Test
    void covers() {
        assertTrue(TopicFilter.covers("werk/#", "werk/halle1/strom"));
        assertTrue(TopicFilter.covers("werk/#", "werk/+/strom"));
        assertTrue(TopicFilter.covers("werk/+/strom", "werk/halle1/strom"));
        assertTrue(TopicFilter.covers("#", "werk/#"));
        assertFalse(TopicFilter.covers("werk/halle1/#", "werk/+/strom"));
        assertFalse(TopicFilter.covers("werk/+/strom", "werk/halle1/#"));
        assertFalse(TopicFilter.covers("werk/+", "werk/#"));
        assertFalse(TopicFilter.covers("#", "$SYS/broker"));
    }

    @Test
    void reduceKeepsFiltersNotCoveredByOthers() {
        List<String> reduced = TopicFilter.reduce(Arrays.asList("werk/halle1/strom", "werk/#", "werk/halle1/strom", "lager/+/temp", "lager/a/temp"));
        assertEquals(Arrays.asList("lager/+/temp", "werk/#"), reduced);
        assertEquals(Arrays.asList("werk/+/strom", "werk/halle1/#"), TopicFilter.reduce(Arrays.asList("werk/halle1/#", "werk/+/strom")));
    }
}
