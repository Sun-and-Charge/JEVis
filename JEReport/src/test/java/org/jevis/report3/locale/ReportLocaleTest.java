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

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class ReportLocaleTest {

    @Test
    void siteBeforeOrganisationBeforeSystem() {
        assertEquals(Locale.forLanguageTag("en-GB"), ReportLocale.resolve(Arrays.asList("en-GB", "de-AT", "de")));
        assertEquals(Locale.forLanguageTag("de-AT"), ReportLocale.resolve(Arrays.asList(null, "", "de-AT", "en")));
        assertEquals(Locale.forLanguageTag("de-CH"), ReportLocale.resolve(Arrays.asList(" ", "de-CH")));
    }

    @Test
    void systemLanguageIsMapped() {
        assertEquals(Locale.forLanguageTag("de-DE"), ReportLocale.resolve(Arrays.asList(null, null, "de")));
        assertEquals(Locale.forLanguageTag("en-GB"), ReportLocale.resolve(Arrays.asList(null, "en")));
        assertEquals(Locale.forLanguageTag("fr"), ReportLocale.resolve(Collections.singletonList("fr")));
        assertEquals(Locale.forLanguageTag("en-US"), ReportLocale.resolve(Collections.singletonList("en_US")));
    }

    @Test
    void invalidValuesFallThrough() {
        assertEquals(Locale.forLanguageTag("en-GB"), ReportLocale.resolve(Arrays.asList("Deutsch", "xx-YY", "de-ZZ", "en-GB")));
        assertEquals(Locale.forLanguageTag("es-419"), ReportLocale.resolve(Arrays.asList("de_DE_DE_DE!", "es-419")));
    }

    @Test
    void defaultIsGerman() {
        assertEquals(Locale.forLanguageTag("de-DE"), ReportLocale.resolve(null));
        assertEquals(Locale.forLanguageTag("de-DE"), ReportLocale.resolve(Collections.emptyList()));
        assertEquals(Locale.forLanguageTag("de-DE"), ReportLocale.resolve(Arrays.asList(null, "", "kauderwelsch")));
        assertEquals("de-DE", ReportLocale.DEFAULT.toLanguageTag());
    }

    @Test
    void parse() {
        assertNull(ReportLocale.parse(null));
        assertNull(ReportLocale.parse(""));
        assertNull(ReportLocale.parse("not a tag"));
        assertEquals("de-DE", ReportLocale.parse(" de-de ").toLanguageTag());
        assertEquals("nl-NL", ReportLocale.parse("nl-NL").toLanguageTag());
    }
}
