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
package org.jevis.jeconfig.plugin.action.data;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.jevis.jeconfig.gson.GsonBuilder;
import org.junit.Test;

import java.lang.reflect.Type;
import java.util.List;

import static org.junit.Assert.*;

/** R17: action plan media keep their data medium when saved, the table factor wins but is never saved. */
public class MediumCo2Test {

    private static final Type LIST = new TypeToken<List<Medium>>() {
    }.getType();

    @Test
    public void dataMediumKeptTableFactorNotSaved() {
        Gson gson = GsonBuilder.createDefaultBuilder().create();
        List<Medium> media = gson.fromJson("[{\"id\":\"1\",\"name\":\"Prozessgas\",\"co2\":0.3,\"dataMedium\":\"GAS\"},"
                + "{\"id\":\"2\",\"name\":\"Strom\",\"co2\":0.5}]", LIST);
        assertEquals("GAS", media.get(0).getDataMedium());
        assertNull(media.get(1).getDataMedium());
        Medium power = media.get(1);
        assertFalse(power.isTableFactor());
        assertEquals(0.5, power.getEffectiveCo2(), 1e-9);
        power.setTableFactor(0.38, "Strom UBA (UBA Strommix 2025), 01.01.2026");
        assertTrue(power.isTableFactor());
        assertEquals(0.38, power.getEffectiveCo2(), 1e-9);
        assertEquals("the plan's own value stays", 0.5, power.getCo2(), 1e-9);

        String saved = gson.toJson(media, LIST);
        assertTrue(saved.contains("\"dataMedium\": \"GAS\""));
        assertFalse("the table factor is not saved", saved.contains("0.38"));
        assertFalse(saved.contains("UBA"));
        List<Medium> again = gson.fromJson(saved, LIST);
        assertEquals(0.5, again.get(1).getCo2(), 1e-9);
        assertEquals("GAS", again.get(0).getDataMedium());
    }
}
