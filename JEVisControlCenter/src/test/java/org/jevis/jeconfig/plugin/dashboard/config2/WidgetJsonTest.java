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
package org.jevis.jeconfig.plugin.dashboard.config2;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Test;

import static org.junit.Assert.*;

public class WidgetJsonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) throws Exception {
        return MAPPER.readTree(text.replace('\'', '"'));
    }

    @Test
    public void readsTheControlPoint() throws Exception {
        assertEquals(Long.valueOf(9001), WidgetJson.controlPoint(json("{'controlPoint':9001}")));
        assertEquals("the web app may send a string", Long.valueOf(9001), WidgetJson.controlPoint(json("{'controlPoint':'9001'}")));
        assertNull(WidgetJson.controlPoint(json("{'controlPoint':null}")));
        assertNull(WidgetJson.controlPoint(json("{'controlPoint':0}")));
        assertNull(WidgetJson.controlPoint(json("{'controlPoint':'abc'}")));
        assertNull(WidgetJson.controlPoint(json("{}")));
        assertNull(WidgetJson.controlPoint(null));
    }

    @Test
    public void writesTheControlPointAsNumberOrNotAtAll() {
        ObjectNode node = MAPPER.createObjectNode();
        WidgetJson.putControlPoint(node, 9001L);
        assertTrue(node.get("controlPoint").isNumber());
        assertEquals(9001L, node.get("controlPoint").asLong());
        WidgetJson.putControlPoint(node, null);
        assertFalse(node.has("controlPoint"));
    }

    @Test
    public void keepsKeysTheControlCenterDoesNotKnow() throws Exception {
        JsonNode loaded = json("{'uuid':3,'WidgetType':'Slider','title':'alt','showEstimated':true,'controlPoint':9001,"
                + "'webOnly':{'a':1},'futureFlag':true,'backgroundColor':'#fff'}");
        ObjectNode written = (ObjectNode) json("{'uuid':3,'WidgetType':'Slider','title':'neu','minMax':{'minimum':0}}");
        WidgetJson.keepUnknown(written, loaded);
        assertEquals("written values win", "neu", written.get("title").asText());
        assertEquals(1, written.get("webOnly").get("a").asInt());
        assertTrue(written.get("futureFlag").asBoolean());
        assertFalse("left out on purpose (off)", written.has("showEstimated"));
        assertFalse("the setting was switched off", written.has("controlPoint"));
        assertFalse("old name of a managed key", written.has("backgroundColor"));
        assertTrue(written.has("minMax"));
        /* a copy, not the loaded node */
        ((ObjectNode) written.get("webOnly")).put("a", 2);
        assertEquals(1, loaded.get("webOnly").get("a").asInt());
        assertTrue(WidgetJson.isManaged("controlPoint"));
        assertTrue(WidgetJson.isManaged(JsonNames.Widget.DATA_HANDLER_NODE));
        assertFalse(WidgetJson.isManaged("webOnly"));
        assertSame(written, WidgetJson.keepUnknown(written, null));
    }
}
