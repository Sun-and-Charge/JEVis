/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVis.
 * <p>
 * JEVis is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation in version 3.
 * <p>
 * JEVis is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with JEVis. If not, see
 * <http://www.gnu.org/licenses/>.
 */
package org.jevis.utilmd;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** R08: UTILMD Strom master data, synthetic file after the examples of the MIG S2.2 (neutral ids). */
class UtilmdReaderTest {

    static String resource(String name) throws Exception {
        return new String(Files.readAllBytes(Paths.get(UtilmdReaderTest.class.getResource("/" + name).toURI())), StandardCharsets.UTF_8);
    }

    @Test
    void readsMarketAndMeteringLocationMeterRegistersAndTransformer() throws Exception {
        List<UtilmdRecord> records = UtilmdReader.read(resource("synthetic-utilmd-change.txt"));
        assertEquals(1, records.size());
        UtilmdRecord r = records.get(0);
        assertEquals("S2.2", r.version);
        assertEquals("E03", r.document);
        assertEquals("2026-12-15T07:00:00.000Z", r.created);
        assertEquals("9900000000001", r.sender);
        assertEquals("VORGANG0001", r.transaction);
        assertEquals("55620", r.checkId);
        assertEquals("ZW4", r.reason);
        assertEquals("2026-12-31T23:00:00.000Z", r.validFrom, "DTM+157 Änderung zum");
        assertEquals("99999999990", r.marketLocation);
        assertEquals(Arrays.asList("DE0009999999999000000000000000042"), r.meteringLocations);
        assertEquals("Z07", r.deliveryDirection, "the 'existing data' variant SEQ+Z81 is not read");
        assertEquals("RLM", r.balancing);
        assertEquals("Z53", r.measurement);
        assertEquals("E06", r.voltageLevel);
        assertEquals("180000", r.annualQuantity);

        assertEquals(1, r.meters.size());
        UtilmdRecord.Meter m = r.meters.get(0);
        assertEquals("1EMH0099999999", m.number);
        assertEquals("LAZ", m.type);
        assertEquals("ZRZ", m.direction);
        assertEquals("ZTZ", m.tariffs);
        assertEquals("DE0009999999999000000000000000042", m.meteringLocation);

        assertEquals(2, r.registers.size());
        assertEquals("1-1:1.29.0", r.registers.get(0).obis);
        assertEquals("HT", r.registers.get(0).name);
        assertEquals("1EMH0099999999", r.registers.get(0).meter);
        assertEquals("1-1:2.29.0", r.registers.get(1).obis);

        assertEquals("MIW", r.transformers.get(0).kind);
        assertEquals("200", r.transformers.get(0).factor);
        assertEquals(Arrays.asList("1EMH0099999999"), r.transformers.get(0).meters);
        assertEquals(Arrays.asList("SEQ+Z81"), r.skipped);
    }

    @Test
    void slpProfilesAndSeveralTransactions() {
        String text = "UNH+1+UTILMD:D:11A:UN:S2.2'BGM+Z14+D2'DTM+137:202612010600?+01:303'"
                + "IDE+24+A'DTM+92:202612312300?+00:303'LOC+Z16+99999999991'SEQ+Z01+1'CCI+++ZA6'CAV+E02'CAV+E14'"
                + "IDE+24+B'DTM+92:20270101:102'LOC+Z16+99999999992'UNT+12+1'";
        List<UtilmdRecord> records = UtilmdReader.read(text);
        assertEquals(2, records.size());
        assertEquals("2026-12-01T05:00:00.000Z", records.get(0).created, "offset +01");
        assertEquals("SLP", records.get(0).balancing);
        assertEquals(Arrays.asList("E02", "E14"), records.get(0).profiles);
        assertEquals("B", records.get(1).transaction);
        assertEquals("2026-12-31T23:00:00.000Z", records.get(1).validFrom, "format 102 is a German day");
        assertEquals("99999999992", records.get(1).marketLocation);
    }

    @Test
    void otherMessagesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> UtilmdReader.read("UNH+1+MSCONS:D:04B:UN:2.4c'UNT+2+1'"));
        assertThrows(IllegalArgumentException.class, () -> UtilmdReader.read("not EDIFACT"));
    }
}
