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
package org.jevis.commons.object;

import org.jevis.commons.object.MeterRegisters.ChannelKey;
import org.jevis.commons.object.MeterRegisters.Kind;
import org.jevis.commons.object.MeterRegisters.Match;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class MeterRegistersTest {

    private static Map<String, String> attrs(String... kv) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) map.put(kv[i], kv[i + 1]);
        return map;
    }

    @Test
    public void kindsParseTolerantly() {
        assertEquals(Kind.HT, Kind.parse(" ht "));
        assertEquals(Kind.OTHER, Kind.parse(null));
        assertEquals(Kind.OTHER, Kind.parse("Tarif 3"));
    }

    @Test
    public void counterKindsAreRead() {
        assertTrue(MeterRegisters.isRead(Kind.HT, false));
        assertTrue(MeterRegisters.isRead(Kind.VOLUME, false));
        assertFalse(MeterRegisters.isRead(Kind.TEMPERATURE, true));
        assertFalse(MeterRegisters.isRead(Kind.FLOW, true));
        assertTrue(MeterRegisters.isRead(Kind.OTHER, true));
        assertFalse(MeterRegisters.isRead(Kind.OTHER, false));
    }

    @Test
    public void defaultCountsAvoidDoubleCounting() {
        assertTrue(MeterRegisters.defaultCounts(Kind.HT, Arrays.asList(Kind.TOTAL, Kind.HT, Kind.NT)));
        assertFalse(MeterRegisters.defaultCounts(Kind.TOTAL, Arrays.asList(Kind.TOTAL, Kind.HT, Kind.NT)));
        assertTrue(MeterRegisters.defaultCounts(Kind.TOTAL, Collections.singletonList(Kind.TOTAL)));
        assertFalse(MeterRegisters.defaultCounts(Kind.VOLUME, Arrays.asList(Kind.ENERGY, Kind.VOLUME)));
        assertTrue(MeterRegisters.defaultCounts(Kind.VOLUME, Arrays.asList(Kind.VOLUME, Kind.VOLUME)));
        assertFalse(MeterRegisters.defaultCounts(Kind.TEMPERATURE, Collections.singletonList(Kind.TEMPERATURE)));
    }

    @Test
    public void kindFromObis() {
        assertEquals(Kind.HT, MeterRegisters.guessKind("1-0:1.8.1", "kWh"));
        assertEquals(Kind.NT, MeterRegisters.guessKind("1.8.2", null));
        assertEquals(Kind.TOTAL, MeterRegisters.guessKind("1-1:1.8.0*255", "kWh"));
        assertEquals(Kind.ENERGY, MeterRegisters.guessKind("1-1:1.29.0", "kWh"));
    }

    @Test
    public void kindFromUnit() {
        assertEquals(Kind.ENERGY, MeterRegisters.guessKind("4", "MWh"));
        assertEquals(Kind.VOLUME, MeterRegisters.guessKind(null, "m\u00b3"));
        assertEquals(Kind.FLOW, MeterRegisters.guessKind(null, "m\u00b3/h"));
        assertEquals(Kind.REACTIVE, MeterRegisters.guessKind("1-1:3.8.0", "kWh"));
        assertEquals(Kind.REACTIVE, MeterRegisters.guessKind(null, "kvarh"));
        assertEquals(Kind.TOTAL, MeterRegisters.guessKind("1-1:1.8.0", null));
        assertFalse(MeterRegisters.isRead(Kind.REACTIVE, true));
        assertFalse(MeterRegisters.defaultCounts(Kind.REACTIVE, java.util.Collections.singletonList(Kind.REACTIVE)));
        assertEquals(Kind.TEMPERATURE, MeterRegisters.guessKind("ns=2;s=WMZ1.Vorlauf", "\u00b0C"));
        assertEquals(Kind.OTHER, MeterRegisters.guessKind(null, "kW"));
        assertEquals(Kind.OTHER, MeterRegisters.guessKind(null, null));
    }

    @Test
    public void msconsKeySplitsMarketLocationAndObis() {
        ChannelKey key = MeterRegisters.channelKey(attrs("Messlukation", "DE0001|1-1:1.8.1", "Target", "12:Value"));
        assertEquals("DE0001", key.device);
        assertEquals("1-1:1.8.1", key.code);
    }

    @Test
    public void mappingIdentifierWithValueIndex() {
        ChannelKey key = MeterRegisters.channelKey(attrs("Mapping Identifier", "12345678", "Value Index", "3"));
        assertEquals("12345678", key.device);
        assertEquals("3", key.code);
    }

    @Test
    public void nodeIdPrefixIsTheDevice() {
        ChannelKey key = MeterRegisters.channelKey(attrs("Node ID", "ns=2;s=WMZ1.Energie"));
        assertEquals("ns=2;s=WMZ1", key.device);
        assertEquals("ns=2;s=WMZ1.Energie", key.code);
        assertNull(MeterRegisters.channelKey(attrs("Node ID", "Energie")).device);
    }

    @Test
    public void matchByDevice() {
        ChannelKey a = MeterRegisters.channelKey(attrs("Messlukation", "DE0001|1.8.1"));
        ChannelKey b = MeterRegisters.channelKey(attrs("Messlukation", "DE0001|1.8.2"));
        ChannelKey c = MeterRegisters.channelKey(attrs("Messlukation", "DE0002|1.8.1"));
        assertEquals(Match.DEVICE, MeterRegisters.match(a, b));
        assertEquals(Match.SOURCE, MeterRegisters.match(a, c));
        assertEquals(Match.SOURCE, MeterRegisters.match(MeterRegisters.channelKey(attrs()), MeterRegisters.channelKey(attrs())));
    }
}
