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
package org.jevis.jeconfig.dialog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class WebApiTest {

    @Test
    public void typedNumbersAcceptCommaAndPoint() {
        assertEquals(12.5, WebApi.parse("12,5"), 1e-9);
        assertEquals(12.5, WebApi.parse(" 12.5 "), 1e-9);
        assertEquals(250.0, WebApi.parse("250"), 1e-9);
        assertNull(WebApi.parse(""));
        assertNull(WebApi.parse("abc"));
        assertNull(WebApi.parse(null));
    }

    @Test
    public void idsAreCollectedFromNumbersAndRowReferences() throws Exception {
        JsonNode answer = new ObjectMapper().readTree("{\"id\": 5, \"dataDir\": 6, \"total\": {\"id\": 7, \"name\": \"Fläche\"}, \"rest\": null}");
        List<Long> ids = new ArrayList<>();
        WebApi.collectIds(answer, ids, "id", "dataDir", "total", "rest", "missing");
        assertEquals(Arrays.asList(5L, 6L, 7L), ids);
    }

    @Test
    public void shareHistoryNamesTheValidFromDatesOnlyWhenTheShareChanges() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String single = AllocationDialog.historyText(mapper.readTree("[{\"validFrom\": \"2026-01-01\", \"percent\": 25.0}]"));
        assertEquals(false, single.contains("2026"));
        String two = AllocationDialog.historyText(mapper.readTree("[{\"validFrom\": \"2026-01-01\", \"percent\": 25.0}, {\"validFrom\": \"2026-07-01\", \"percent\": 20.0}]"));
        assertEquals(2, two.split(" · ").length);
    }
}
