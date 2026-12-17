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
package org.jevis.jeconfig.application.ui;

import org.jevis.api.JEVisException;
import org.junit.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.PropertyResourceBundle;

import static org.junit.Assert.*;

public class AreaErrorsTest {

    @Test
    public void findsTheCodeInTheTextOfJeapiWs() {
        assertEquals(AreaErrors.CONFIG, AreaErrors.codeOf("[403] AREA_CONFIG: Changing the settings needs the area"));
        assertEquals(AreaErrors.NOTES, AreaErrors.codeOf("[403] AREA_NOTES: Adding notes to this row needs …"));
        assertEquals(AreaErrors.DIRECTORY, AreaErrors.codeOf("Missing rights to move Daten: AREA_DIRECTORY: Only Sys Admins …"));
        assertNull(AreaErrors.codeOf("[403] User is not allowed to post samples"));
        assertNull(AreaErrors.codeOf((String) null));
    }

    @Test
    public void findsTheCodeInTheCauses() {
        JEVisException server = new JEVisException("[403] AREA_CONFIG: …", 403);
        Exception wrapped = new Exception("Could not commit to server", server);
        assertEquals(AreaErrors.CONFIG, AreaErrors.codeOf(wrapped));
        assertNull(AreaErrors.codeOf(new Exception("Could not commit to server", new JEVisException("[500] ", 500))));
        assertNull(AreaErrors.codeOf((Throwable) null));
    }

    @Test
    public void mapsTheCodesToKeys() {
        assertEquals("permission.area.error.area_config", AreaErrors.key(AreaErrors.CONFIG));
        assertEquals("permission.area.error.area_notes", AreaErrors.key(AreaErrors.NOTES));
        assertEquals("permission.area.error.area_directory", AreaErrors.key(AreaErrors.DIRECTORY));
        assertNull(AreaErrors.key("AREA_OTHER"));
        assertNull(AreaErrors.key(null));
    }

    @Test
    public void textsAreTheWordingOfTheWeb() throws Exception {
        PropertyResourceBundle de = bundle("/JEVis_de.properties");
        PropertyResourceBundle en = bundle("/JEVis_en.properties");
        assertEquals("Einstellungen von Datenreihen ändern dürfen nur Benutzer mit „Konfiguration“ ab „Bearbeiten“.",
                de.getString(AreaErrors.key(AreaErrors.CONFIG)));
        assertEquals("Notizen anlegen und ändern dürfen nur Benutzer mit „Betrieb“ ab „Bearbeiten“.",
                de.getString(AreaErrors.key(AreaErrors.NOTES)));
        assertEquals("Den obersten Ordner eines Bereichs kann nur ein Sys Admin löschen oder verschieben.",
                de.getString(AreaErrors.key(AreaErrors.DIRECTORY)));
        for (String code : AreaErrors.CODES) {
            assertFalse(en.getString(AreaErrors.key(code)).isEmpty());
            assertNotEquals(de.getString(AreaErrors.key(code)), en.getString(AreaErrors.key(code)));
        }
        assertEquals("Only a Sys Admin can delete or move the top folder of an area.", en.getString(AreaErrors.key(AreaErrors.DIRECTORY)));
    }

    @Test
    public void explainKeepsOtherErrors() {
        assertEquals("Speichern fehlgeschlagen", AreaErrors.explain("Speichern fehlgeschlagen", new Exception("[500] ")));
        assertNotEquals("Speichern fehlgeschlagen", AreaErrors.explain("Speichern fehlgeschlagen", new Exception("[403] AREA_NOTES: …")));
    }

    private static PropertyResourceBundle bundle(String name) throws Exception {
        try (InputStream in = AreaErrorsTest.class.getResourceAsStream(name)) {
            assertNotNull(name, in);
            return new PropertyResourceBundle(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }
}
