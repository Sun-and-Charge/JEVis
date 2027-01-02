/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.start;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.time.ZoneId;
import java.util.Locale;

import static org.junit.Assert.*;

/** Start module: the answer of GET /web/start. */
public class StartPageTest {

    private static final String ANSWER = "{\"scope\":{\"id\":1,\"name\":\"Musterwerk\"},\"areas\":["
            + "{\"key\":\"alarms\",\"count\":2,\"items\":[{\"kind\":\"ALARM\",\"id\":11,\"title\":\"Hauptzähler\",\"detail\":\"Grenzwert\","
            + "\"time\":\"2027-01-02T08:00:00.000+01:00\",\"overdue\":true,\"site\":{\"id\":1,\"name\":\"Musterwerk\"}}],\"link\":{}},"
            + "{\"key\":\"datasources\",\"count\":3,\"entries\":1,\"items\":[{\"kind\":\"DATA_SOURCE\",\"id\":5,\"title\":\"Logger\",\"count\":3,\"site\":null}]},"
            + "{\"key\":\"invoices\",\"count\":0,\"items\":[]}]}";

    @Test
    public void readsAreasAndItems() throws Exception {
        StartPage page = StartPage.of(new ObjectMapper().readTree(ANSWER));
        assertEquals("Musterwerk", page.scopeName);
        assertEquals(3, page.areas.size());
        StartPage.Area alarms = page.areas.get(0);
        assertEquals("Alarm Plugin", alarms.module());
        assertEquals("error", alarms.variant());
        assertEquals("Hauptzähler", alarms.items.get(0).title);
        assertEquals("Musterwerk", alarms.items.get(0).site);
        assertEquals(3, page.areas.get(1).items.get(0).count);
        assertFalse(page.areas.get(1).hasMore());
        assertTrue(alarms.hasMore());
        assertNull(page.areas.get(1).items.get(0).site);
        assertEquals("ok", page.areas.get(2).variant());
        assertEquals("Accounting Plugin", page.areas.get(2).module());
        assertEquals(2, page.urgent().size());
        assertFalse(page.allDone());
    }

    @Test
    public void allDoneOnlyWithAreas() throws Exception {
        assertTrue(StartPage.of(new ObjectMapper().readTree("{\"areas\":[{\"key\":\"alarms\",\"count\":0,\"items\":[]}]}")).allDone());
        assertFalse(StartPage.of(new ObjectMapper().readTree("{\"areas\":[]}")).allDone());
        assertFalse(StartPage.of(null).allDone());
    }

    @Test
    public void formatsDatesAndTimes() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        assertEquals("05.01.2027", StartPage.formatTime("2027-01-05", berlin, Locale.GERMANY));
        assertEquals("02.01.2027 08:00", StartPage.formatTime("2027-01-02T07:00:00.000Z", berlin, Locale.GERMANY));
        assertEquals("2027-01-05", StartPage.formatTime("2027-01-05", berlin, Locale.ENGLISH));
        assertEquals("", StartPage.formatTime(null, berlin, Locale.GERMANY));
        assertEquals("bald", StartPage.formatTime("bald", berlin, Locale.GERMANY));
    }
}
