/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.trc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.Assert.*;

public class TemplateHandlerTest {

    private static TemplateInput input(String id, String zone) {
        TemplateInput input = new TemplateInput();
        input.setId(id);
        input.setVariableName("v_" + id);
        input.setVariableType(InputVariableType.MAX.toString());
        input.setTariffZone(zone);
        return input;
    }

    @Test
    public void tariffZoneSurvivesSaving() throws Exception {
        RCTemplate template = new RCTemplate();
        template.setTemplateInputs(new ArrayList<>(Arrays.asList(input("a", TemplateInput.TARIFF_HLZF), input("b", null))));
        template.setTemplateFormulas(new ArrayList<>());
        template.setTemplateOutputs(new ArrayList<>());
        TemplateHandler handler = new TemplateHandler();
        handler.setRcTemplate(template);
        JsonNode json = handler.toJsonNode();
        assertEquals("HLZF", json.at("/templateInputs/0/tariffZone").asText());
        assertFalse("no field without a zone", json.get("templateInputs").get(1).has("tariffZone"));

        RCTemplate parsed = TemplateHandler.parse(new ObjectMapper().writeValueAsBytes(json));
        assertEquals(TemplateInput.TARIFF_HLZF, parsed.getTemplateInputs().get(0).getTariffZone());
        assertNull(parsed.getTemplateInputs().get(1).getTariffZone());
    }
}
