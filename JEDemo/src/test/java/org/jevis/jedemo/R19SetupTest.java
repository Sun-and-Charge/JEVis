/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

/** Request bodies of the R19 demo setup. */
public class R19SetupTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    public void allocationReusesExistingAreasAndCreatesMissingOnes() throws Exception {
        JsonNode areas = MAPPER.readTree("[{\"id\":11,\"name\":\"Fläche – Büro EG\"},{\"id\":15,\"name\":\"Fläche – Verwaltung gesamt\"}]");
        ObjectNode body = R19Setup.allocationBody(99, areas);
        assertEquals(R19Setup.ALLOCATION, body.path("name").asText());
        assertEquals("AREA", body.path("basis").asText());
        assertEquals(99, body.path("source").asLong());
        assertEquals(15, body.path("total").asLong());
        assertTrue(body.path("totalNew").isMissingNode());
        assertEquals(3, body.path("targets").size());
        assertEquals(11, body.path("targets").path(0).path("area").asLong());
        assertEquals(380, body.path("targets").path(1).path("newArea").path("value").asDouble(), 0);
        assertEquals("2025-01-01", body.path("targets").path(2).path("newArea").path("validFrom").asText());
    }

    @Test
    public void allocationWithoutAreasCreatesTheTotal() throws Exception {
        ObjectNode body = R19Setup.allocationBody(99, MAPPER.readTree("[]"));
        assertTrue(body.path("total").isMissingNode());
        assertEquals(R19Setup.TOTAL_AREA_VALUE, body.path("totalNew").path("value").asDouble(), 0);
        assertNull(R19Setup.areaId(MAPPER.readTree("[]"), "Kantine"));
    }

    @Test
    public void groupBody() {
        ObjectNode body = R19Setup.groupBody(5, "Bürogebäude", Arrays.asList(1L, 2L), 15L);
        assertEquals("ELECTRICITY", body.path("medium").asText());
        assertEquals(5, body.path("scope").asLong());
        assertEquals(15, body.path("area").asLong());
        assertEquals("ROW", body.path("members").path(1).path("kind").asText());
        assertTrue(R19Setup.groupBody(5, "x", Arrays.asList(1L), null).path("area").isMissingNode());
    }

    @Test
    public void doneStatus() throws Exception {
        assertEquals("Erledigt", R19Setup.doneStatus(MAPPER.readTree("[\"In Planung\",\"Erledigt\"]")));
        assertNull(R19Setup.doneStatus(MAPPER.readTree("[\"Offen\"]")));
    }
}
