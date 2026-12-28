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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LibreOffice template profiles per locale for JODConverter ({@code templateProfileDir}): {@code <dir>/<tag>/user/
 * registrymodifications.xcu} sets the locale ("Gebietsschema") in which LibreOffice writes numbers and dates of formats
 * without a language, e.g. "#,##0.00" as "1.234,56" for de-DE.
 */
public final class OfficeProfiles {
    private static final Logger logger = LogManager.getLogger(OfficeProfiles.class);
    static final String DIRECTORY = "jereport-lo-profiles";
    static final String REGISTRY = "registrymodifications.xcu";
    private static final Map<String, Path> PROFILES = new ConcurrentHashMap<>();

    private OfficeProfiles() {
    }

    /**
     * The template profile of the locale under {@code <java.io.tmpdir>/jereport-lo-profiles}, written once per JVM.
     *
     * @return null if it cannot be written (LibreOffice then uses its own default locale)
     */
    public static Path templateProfile(Locale locale) {
        if (locale == null) return null;
        String tag = locale.toLanguageTag();
        Path existing = PROFILES.get(tag);
        if (existing != null) return existing;
        try {
            Path written = write(Paths.get(System.getProperty("java.io.tmpdir"), DIRECTORY), locale);
            PROFILES.putIfAbsent(tag, written);
            return written;
        } catch (IOException | RuntimeException e) {
            logger.warn("Could not write the LibreOffice profile for {}", tag, e);
            return null;
        }
    }

    /**
     * Writes {@code <base>/<tag>/user/registrymodifications.xcu} unless it already has this content.
     *
     * @return the profile directory {@code <base>/<tag>} (the one JODConverter expects, with "user" in it)
     */
    static Path write(Path base, Locale locale) throws IOException {
        String tag = locale.toLanguageTag();
        if (!tag.matches("[A-Za-z0-9-]+")) throw new IOException("Unexpected locale tag " + tag);
        Path profile = base.resolve(tag);
        Path user = profile.resolve("user");
        Files.createDirectories(user);
        Path file = user.resolve(REGISTRY);
        byte[] content = registry(locale).getBytes(StandardCharsets.UTF_8);
        if (Files.isRegularFile(file) && Arrays.equals(Files.readAllBytes(file), content)) return profile;
        Path temp = Files.createTempFile(user, REGISTRY, ".tmp");
        try {
            Files.write(temp, content);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicNotSupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        return profile;
    }

    /** the LibreOffice user registry that sets the locale (Tools - Options - Language Settings - Locale setting) */
    static String registry(Locale locale) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<oor:items xmlns:oor=\"http://openoffice.org/2001/registry\" xmlns:xs=\"http://www.w3.org/2001/XMLSchema\""
                + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">\n"
                + "<item oor:path=\"/org.openoffice.Setup/L10N\"><prop oor:name=\"ooSetupSystemLocale\" oor:op=\"fuse\"><value>"
                + locale.toLanguageTag() + "</value></prop></item>\n"
                + "</oor:items>\n";
    }
}
