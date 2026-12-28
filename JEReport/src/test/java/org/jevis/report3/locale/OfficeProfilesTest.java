/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class OfficeProfilesTest {

    @Test
    void writesTheLocaleIntoTheUserRegistry(@TempDir Path dir) throws Exception {
        Path profile = OfficeProfiles.write(dir, Locale.forLanguageTag("de-DE"));
        assertEquals(dir.resolve("de-DE"), profile);
        assertTrue(Files.isDirectory(profile.resolve("user")), "JODConverter needs the user directory");
        String xcu = new String(Files.readAllBytes(profile.resolve("user/registrymodifications.xcu")), StandardCharsets.UTF_8);
        assertTrue(xcu.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"));
        assertTrue(xcu.contains("<item oor:path=\"/org.openoffice.Setup/L10N\"><prop oor:name=\"ooSetupSystemLocale\" oor:op=\"fuse\"><value>de-DE</value></prop></item>"), xcu);
        assertTrue(xcu.contains("xmlns:oor=\"http://openoffice.org/2001/registry\""));
        assertTrue(xcu.trim().endsWith("</oor:items>"));

        Path english = OfficeProfiles.write(dir, Locale.forLanguageTag("en-GB"));
        assertEquals(dir.resolve("en-GB"), english);
        assertTrue(new String(Files.readAllBytes(english.resolve("user/registrymodifications.xcu")), StandardCharsets.UTF_8)
                .contains("<value>en-GB</value>"));
    }

    @Test
    void isIdempotent(@TempDir Path dir) throws Exception {
        Locale locale = Locale.forLanguageTag("de-AT");
        Path file = OfficeProfiles.write(dir, locale).resolve("user/registrymodifications.xcu");
        FileTime old = FileTime.fromMillis(1_000_000_000_000L);
        Files.setLastModifiedTime(file, old);
        OfficeProfiles.write(dir, locale);
        assertEquals(old, Files.getLastModifiedTime(file), "unchanged file is not written again");
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.count(), "no temporary files left");
        }

        Files.write(file, "broken".getBytes(StandardCharsets.UTF_8));
        OfficeProfiles.write(dir, locale);
        assertEquals(OfficeProfiles.registry(locale), new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }

    @Test
    void templateProfileOncePerJvm() {
        assertNull(OfficeProfiles.templateProfile(null));
        Path first = OfficeProfiles.templateProfile(Locale.forLanguageTag("en-GB"));
        assertNotNull(first);
        assertTrue(first.endsWith(Path.of(OfficeProfiles.DIRECTORY, "en-GB")));
        assertSame(first, OfficeProfiles.templateProfile(Locale.forLanguageTag("en-GB")));
    }
}
