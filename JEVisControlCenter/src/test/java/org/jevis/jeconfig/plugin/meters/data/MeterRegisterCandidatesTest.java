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
package org.jevis.jeconfig.plugin.meters.data;

import org.jevis.commons.object.MeterRegisters;
import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class MeterRegisterCandidatesTest {

    private static MeterRegisterCandidates.Channel mscons(long id, String obis, long row, String rowName) {
        return new MeterRegisterCandidates.Channel(null, id, obis, "MSCONS Data Point", row, rowName, "kWh",
                Map.of("Messlokation", "DE0001|" + obis));
    }

    @Test
    public void parseTargetId() {
        assertEquals(Long.valueOf(4711), MeterRegisterData.parseTargetId("4711:Value"));
        assertEquals(Long.valueOf(4711), MeterRegisterData.parseTargetId(" 4711 "));
        assertEquals(Long.valueOf(4711), MeterRegisterData.parseTargetId("4711:Value;4712:Value"));
        assertNull(MeterRegisterData.parseTargetId(""));
        assertNull(MeterRegisterData.parseTargetId("abc:Value"));
        assertNull(MeterRegisterData.parseTargetId(null));
    }

    @Test
    public void channelClasses() {
        assertTrue(MeterRegisterCandidates.isChannelClass("CSV Channel"));
        assertTrue(MeterRegisterCandidates.isChannelClass("MSCONS Data Point"));
        assertTrue(MeterRegisterCandidates.isChannelClass("SQL Request"));
        assertFalse(MeterRegisterCandidates.isChannelClass("Data"));
        assertFalse(MeterRegisterCandidates.isChannelClass(null));
    }

    @Test
    public void siblingsOfTheMainChannel() {
        MeterRegisterCandidates.Channel total = mscons(1, "1-1:1.8.0", 100, "Strom gesamt");
        MeterRegisterCandidates.Channel ht = mscons(2, "1-1:1.8.1", 101, "Strom HT");
        MeterRegisterCandidates.Channel nt = mscons(3, "1-1:1.8.2", 102, "Strom NT");
        MeterRegisterCandidates.Channel other = new MeterRegisterCandidates.Channel(null, 4, "x", "MSCONS Data Point", 103L,
                "Anderer Zähler", "kWh", Map.of("Messlokation", "DE0002|1-1:1.8.0"));

        List<MeterRegisterCandidates.Candidate> result = MeterRegisterCandidates.assemble(List.of(total),
                List.of(other, total, ht, nt), Collections.emptySet(), 100L, Collections.emptyList());

        assertEquals(4, result.size());
        /* DEVICE first, main register first among them */
        assertEquals(Long.valueOf(100), result.get(0).getRowId());
        assertTrue(result.get(0).isMain());
        assertEquals(MeterRegisters.Kind.TOTAL, result.get(0).getKind());
        /* HT and NT exist: the total does not count */
        assertFalse(result.get(0).isCountsToConsumption());
        assertEquals("HT", result.get(1).getName());
        assertEquals("1-1:1.8.1", result.get(1).getCode());
        assertTrue(result.get(1).isCountsToConsumption());
        assertEquals("NT", result.get(2).getName());
        assertEquals(MeterRegisters.Match.SOURCE, result.get(3).getMatch());
        assertEquals("Anderer Zähler", result.get(3).getName());
    }

    @Test
    public void existingRegisterRowsAreLeftOut() {
        MeterRegisterCandidates.Channel total = mscons(1, "1-1:1.8.0", 100, "Strom gesamt");
        MeterRegisterCandidates.Channel ht = mscons(2, "1-1:1.8.1", 101, "Strom HT");
        Set<Long> registerRows = new HashSet<>(List.of(100L));
        List<MeterRegisterCandidates.Candidate> result = MeterRegisterCandidates.assemble(List.of(total),
                List.of(total, ht), registerRows, 100L, List.of(MeterRegisters.Kind.TOTAL));
        assertEquals(1, result.size());
        assertEquals(Long.valueOf(101), result.get(0).getRowId());
        assertFalse(result.get(0).isMain());
        assertEquals(MeterRegisters.Match.DEVICE, result.get(0).getMatch());
    }
}
