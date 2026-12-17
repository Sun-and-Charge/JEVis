/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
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
package org.jevis.jeconfig.application.navigation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class OverdueReadoutsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** organisation 1 with building 2, building 3 below 2, organisation 4 */
    private static JsonNode navigation(boolean readouts) throws Exception {
        return MAPPER.readTree(("{'admin': {'users': true, 'readouts': " + readouts + "},"
                + "'modules': {'alarms': 2, 'readouts': 40, 'readoutsOpen': 9},"
                + "'modulesBySite': {'2': {'readouts': 10, 'readoutsOpen': 3}, '3': {'readoutsOpen': 4},"
                + " '4': {'readouts': 5}, 'none': {'readoutsOpen': 2}},"
                + "'sites': [{'id': 1, 'name': 'Org A', 'parentId': null}, {'id': 2, 'name': 'Werk B', 'parentId': 1},"
                + " {'id': 3, 'name': 'Halle C', 'parentId': 2}, {'id': 4, 'name': 'Org D'}]}").replace('\'', '"'));
    }

    @Test
    public void hiddenWithoutReadouts() throws Exception {
        assertFalse(OverdueReadouts.of(navigation(false)).isVisible());
        assertEquals(0, OverdueReadouts.of(navigation(false)).open(0));
        assertFalse(OverdueReadouts.of(null).isVisible());
        assertFalse(OverdueReadouts.of(MAPPER.readTree("{\"admin\": {\"users\": true}}")).isVisible());
    }

    @Test
    public void sumsTheChosenSiteAndTheSitesBelow() throws Exception {
        OverdueReadouts readouts = OverdueReadouts.of(navigation(true));
        assertTrue(readouts.isVisible());
        assertEquals("all sites: the total of the server", 9, readouts.open(0));
        assertEquals(7, readouts.open(1));
        assertEquals(7, readouts.open(2));
        assertEquals(4, readouts.open(3));
        assertEquals(0, readouts.open(4));
        assertEquals(0, readouts.open(99));
    }

    @Test
    public void loadsDeeperSitesFirst() throws Exception {
        OverdueReadouts readouts = OverdueReadouts.of(navigation(true));
        List<String> names = new ArrayList<>();
        for (OverdueReadouts.Site site : readouts.sitesToLoad(0)) names.add(site.name);
        assertEquals(Arrays.asList("Halle C", "Werk B"), names);
        names.clear();
        for (OverdueReadouts.Site site : readouts.sitesToLoad(3)) names.add(site.name);
        assertEquals(Arrays.asList("Halle C"), names);
        assertTrue(readouts.sitesToLoad(4).isEmpty());
    }

    @Test
    public void linesOfTheOverdueTargets() throws Exception {
        JsonNode list = MAPPER.readTree("{\"sources\": [{\"id\": 11, \"channels\": {\"overdue\": 2}}, {\"id\": 12, \"channels\": {\"overdue\": 0}}]}");
        assertEquals(Arrays.asList(11L), OverdueReadouts.sourcesWithOverdue(list));

        JsonNode detail = MAPPER.readTree(("{'id': 11, 'name': 'Zähler-Server', 'limitHours': 24, 'targets': ["
                + "{'name': 'Kanal 1', 'channel': {'id': 21, 'name': 'Kanal 1'}, 'lastReadout': '2026-12-15T08:00:00.000+01:00',"
                + " 'overdue': true, 'overdueReason': 'READOUT_LATE', 'targets': [{'id': 31, 'attribute': 'Value', 'name': 'Strom'}]},"
                + "{'name': 'Punkt 2', 'channel': {'id': 22, 'name': 'Kanal 2'}, 'lastReadout': null, 'overdue': true,"
                + " 'overdueReason': 'NO_READOUT', 'targets': []},"
                + "{'name': 'Punkt 3', 'overdue': false, 'targets': []}]}").replace('\'', '"'));
        List<OverdueReadouts.Line> lines = OverdueReadouts.lines("Werk B", detail, "ohne Ziel");
        assertEquals(2, lines.size());
        OverdueReadouts.Line first = lines.get(0);
        assertEquals("Werk B", first.site);
        assertEquals("Zähler-Server", first.source);
        assertEquals("Kanal 1", first.channel);
        assertEquals("Strom", first.target);
        assertEquals("READOUT_LATE", first.reason);
        assertEquals("16.12.2026 08:00", OverdueReadouts.format(first.overdueSince, ZoneOffset.ofHours(1)));
        OverdueReadouts.Line second = lines.get(1);
        assertEquals("Punkt 2 (Kanal 2)", second.channel);
        assertEquals("ohne Ziel", second.target);
        assertNull("never read out: no time", second.overdueSince);
        assertEquals(Long.valueOf(24), second.limitHours);
    }

    @Test
    public void overdueSinceAndFormat() {
        assertEquals("2026-12-17T10:00+01:00", OverdueReadouts.overdueSince("2026-12-16T10:00:00.000+01:00", 24L));
        assertNull(OverdueReadouts.overdueSince(null, 24L));
        assertNull(OverdueReadouts.overdueSince("2026-12-16T10:00:00.000+01:00", null));
        assertNull(OverdueReadouts.overdueSince("gestern", 24L));
        assertEquals("–", OverdueReadouts.format(null, ZoneId.of("UTC")));
        assertEquals("gestern", OverdueReadouts.format("gestern", ZoneId.of("UTC")));
        assertEquals("16.12.2026 09:00", OverdueReadouts.format("2026-12-16T10:00:00.000+01:00", ZoneId.of("UTC")));
    }
}
