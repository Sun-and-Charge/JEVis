/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import org.junit.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class ReactiveDemoTest {

    private static Instant at(int y, int mo, int d, int h, int mi) {
        return LocalDateTime.of(y, mo, d, h, mi).atZone(ReactiveDemo.ZONE).toInstant();
    }

    @Test
    public void cosPhiBySeasonAndMorning() {
        /* 2026-12-07 Monday, 2026-07-06 Monday, 2026-12-05 Saturday */
        assertEquals(0.82, ReactiveDemo.cosPhi(at(2026, 12, 7, 7, 0)), 1e-9);
        assertEquals(0.89, ReactiveDemo.cosPhi(at(2026, 12, 7, 12, 0)), 0.0100001);
        assertEquals(0.93, ReactiveDemo.cosPhi(at(2026, 7, 6, 12, 0)), 0.0100001);
        assertNotEquals("no morning dip on Saturday", 0.82, ReactiveDemo.cosPhi(at(2026, 12, 5, 7, 0)), 1e-6);
    }

    @Test
    public void winterHasAnExcessOverHalfTheActiveEnergy() {
        double winterActive = 0, winterReactive = 0, summerActive = 0, summerReactive = 0;
        for (Instant t = at(2026, 12, 1, 0, 0); t.isBefore(at(2027, 1, 1, 0, 0)); t = t.plusSeconds(900)) {
            winterActive += 10;
            winterReactive += ReactiveDemo.reactive(10, t);
        }
        for (Instant t = at(2026, 7, 1, 0, 0); t.isBefore(at(2026, 8, 1, 0, 0)); t = t.plusSeconds(900)) {
            summerActive += 10;
            summerReactive += ReactiveDemo.reactive(10, t);
        }
        assertTrue(winterReactive > 0.5 * winterActive);
        assertTrue(summerReactive < 0.5 * summerActive);
        assertEquals(0d, ReactiveDemo.reactive(0, at(2026, 7, 1, 0, 0)), 0d);
        assertEquals(0d, ReactiveDemo.reactive(-3, at(2026, 7, 1, 0, 0)), 0d);
    }

    @Test
    public void parseMappings() {
        List<String> problems = new ArrayList<>();
        List<ReactiveDemo.Mapping> list = ReactiveDemo.parse("[{\"source\": 1, \"target\": 2}, {\"source\": 3}]", problems);
        assertEquals(1, list.size());
        assertEquals(2L, list.get(0).target);
        assertEquals(1, problems.size());
        assertTrue(ReactiveDemo.parse(" ", problems).isEmpty());
    }
}
