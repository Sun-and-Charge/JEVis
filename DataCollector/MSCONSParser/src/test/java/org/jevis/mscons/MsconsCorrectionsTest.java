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
package org.jevis.mscons;

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** R08: a later file replaces the values of its period, an identical repeat and an older late file change nothing. */
class MsconsCorrectionsTest {

    static final DateTime T0 = new DateTime(2026, 11, 1, 0, 0, DateTimeZone.UTC);
    static final DateTime DAY1 = new DateTime(2026, 11, 2, 6, 0, DateTimeZone.UTC);
    static final DateTime DAY2 = new DateTime(2026, 11, 3, 6, 0, DateTimeZone.UTC);

    static List<MsconsSample> values(double... v) {
        List<MsconsSample> list = new ArrayList<>();
        for (int i = 0; i < v.length; i++) {
            MsconsSample s = new MsconsSample();
            s.setStart(T0.plusMinutes(15 * i));
            s.setEnd(T0.plusMinutes(15 * (i + 1)));
            s.setQuantity(v[i]);
            list.add(s);
        }
        return list;
    }

    /** what the importer would store */
    static Map<Long, MsconsCorrections.Stored> store(MsconsCorrections.Decision d, Map<Long, MsconsCorrections.Stored> db) {
        for (MsconsCorrections.Write w : d.writes) db.put(w.ts.getMillis(), new MsconsCorrections.Stored(w.value, w.note));
        return db;
    }

    @Test
    void firstFileWritesEverything() {
        MsconsCorrections.Decision d = MsconsCorrections.decide(values(1, 2, 3), DAY1, false, new HashMap<>());
        assertEquals(3, d.writes.size());
        assertFalse(d.writes.get(0).replace);
        assertEquals("MSCONS 2026-11-02T06:00Z", d.writes.get(0).note);
        assertEquals(T0.getMillis(), d.writes.get(0).ts.getMillis());
    }

    @Test
    void endStampUsesTheIntervalEnd() {
        MsconsCorrections.Decision d = MsconsCorrections.decide(values(1), DAY1, true, new HashMap<>());
        assertEquals(T0.plusMinutes(15).getMillis(), d.writes.get(0).ts.getMillis());
    }

    @Test
    void identicalRepeatChangesNothing() {
        Map<Long, MsconsCorrections.Stored> db = store(MsconsCorrections.decide(values(1, 2, 3), DAY1, false, new HashMap<>()), new HashMap<>());
        MsconsCorrections.Decision again = MsconsCorrections.decide(values(1, 2, 3), DAY1, false, db);
        assertTrue(again.writes.isEmpty());
        assertEquals(3, again.repeated);
    }

    @Test
    void laterFileReplacesChangedValues() {
        Map<Long, MsconsCorrections.Stored> db = store(MsconsCorrections.decide(values(1, 2, 3), DAY1, false, new HashMap<>()), new HashMap<>());
        MsconsCorrections.Decision d = MsconsCorrections.decide(values(1, 5, 3), DAY2, false, db);
        assertEquals(3, d.writes.size(), "all values get the note of the newer file");
        assertEquals(1, d.replaced);
        assertTrue(d.writes.get(1).replace);
        assertFalse(d.writes.get(0).replace, "same value: only the note changes, no recalculation");
        assertEquals("MSCONS 2026-11-03T06:00Z", d.writes.get(1).note);
    }

    @Test
    void olderFileArrivingLateKeepsTheNewerValues() {
        Map<Long, MsconsCorrections.Stored> db = store(MsconsCorrections.decide(values(1, 5, 3), DAY2, false, new HashMap<>()), new HashMap<>());
        MsconsCorrections.Decision d = MsconsCorrections.decide(values(1, 2, 3), DAY1, false, db);
        assertTrue(d.writes.isEmpty());
        assertEquals(3, d.older);
    }

    @Test
    void valuesWithoutMsconsNoteAreReplacedWhenDifferent() {
        Map<Long, MsconsCorrections.Stored> db = new HashMap<>();
        db.put(T0.getMillis(), new MsconsCorrections.Stored(9, "Händisch korrigiert"));
        db.put(T0.plusMinutes(15).getMillis(), new MsconsCorrections.Stored(2, null));
        MsconsCorrections.Decision d = MsconsCorrections.decide(values(1, 2), DAY1, false, db);
        assertTrue(d.writes.get(0).replace);
        assertFalse(d.writes.get(1).replace);
        assertEquals(2, d.writes.size());
    }

    @Test
    void sameFileTimeWithAnotherValueReplaces() {
        Map<Long, MsconsCorrections.Stored> db = store(MsconsCorrections.decide(values(1), DAY1, false, new HashMap<>()), new HashMap<>());
        MsconsCorrections.Decision d = MsconsCorrections.decide(values(4), DAY1, false, db);
        assertEquals(1, d.replaced);
    }

    @Test
    void noteRoundTrip() {
        assertEquals(DAY1.getMillis(), MsconsCorrections.createdOf("MSCONS 2026-11-02T06:00Z · Ersatzwert").getMillis());
        assertNull(MsconsCorrections.createdOf("Händisch"));
        assertNull(MsconsCorrections.createdOf(null));
    }
}
