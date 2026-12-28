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
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.classes.JC;

import java.util.*;
import java.util.regex.Pattern;

/**
 * The locale of a report's PDF (numbers and dates of formats without a language, e.g. "#,##0.00"): the "Locale" of
 * the nearest Building above the report, else of the nearest Organization, else the System "Language", else de-DE.
 */
public final class ReportLocale {
    private static final Logger logger = LogManager.getLogger(ReportLocale.class);

    public static final Locale DEFAULT = Locale.forLanguageTag("de-DE");
    private static final Set<String> LANGUAGES = new HashSet<>(Arrays.asList(Locale.getISOLanguages()));
    private static final Set<String> COUNTRIES = new HashSet<>(Arrays.asList(Locale.getISOCountries()));
    private static final Pattern UN_M49 = Pattern.compile("\\d{3}");

    private ReportLocale() {
    }

    /**
     * The first valid value of the candidates (in order: site, organisation, system language); invalid values are
     * logged and skipped, empty ones skipped silently. Without a valid value {@link #DEFAULT}.
     */
    public static Locale resolve(List<String> candidates) {
        if (candidates != null) {
            for (String candidate : candidates) {
                if (candidate == null || candidate.trim().isEmpty()) continue;
                Locale locale = parse(candidate);
                if (locale != null) return locale;
                logger.warn("Ignoring invalid locale '{}' for the report PDF", candidate);
            }
        }
        return DEFAULT;
    }

    /**
     * A BCP-47 tag ("de-DE", "en_GB" is accepted too) as locale; a bare "de" becomes de-DE and "en" en-GB, other bare
     * languages stay as they are.
     *
     * @return null if the value is empty or no known language/country
     */
    public static Locale parse(String value) {
        if (value == null) return null;
        String tag = value.trim().replace('_', '-');
        if (tag.isEmpty()) return null;
        if (tag.equalsIgnoreCase("de")) return DEFAULT;
        if (tag.equalsIgnoreCase("en")) return Locale.forLanguageTag("en-GB");
        Locale locale;
        try {
            locale = new Locale.Builder().setLanguageTag(tag).build();
        } catch (IllformedLocaleException e) {
            return null;
        }
        if (!LANGUAGES.contains(locale.getLanguage())) return null;
        String country = locale.getCountry();
        if (!country.isEmpty() && !COUNTRIES.contains(country) && !UN_M49.matcher(country).matches()) return null;
        return locale;
    }

    /** the locale of the report's PDF, {@link #DEFAULT} if it cannot be read */
    public static Locale of(JEVisObject report) {
        try {
            return resolve(candidates(report));
        } catch (Exception e) {
            logger.warn("Could not read the locale of report {}, using {}", report != null ? report.getID() : null, DEFAULT.toLanguageTag(), e);
            return DEFAULT;
        }
    }

    /** "Locale" of the Buildings above the report (nearest first), then of the Organizations, then the System "Language" */
    static List<String> candidates(JEVisObject report) throws Exception {
        List<String> buildings = new ArrayList<>();
        List<String> organisations = new ArrayList<>();
        String system = null;
        boolean systemSeen = false;
        Set<Long> seen = new HashSet<>();
        JEVisObject current = report;
        while (current != null && seen.add(current.getID())) {
            String className = current.getJEVisClassName();
            if (JC.MonitoredObject.Building.name.equals(className)) {
                buildings.add(value(current, JC.MonitoredObject.Building.a_Locale));
            } else if (JC.Organization.name.equals(className)) {
                organisations.add(value(current, JC.Organization.a_Locale));
            } else if (JC.System.name.equals(className)) {
                system = value(current, JC.System.a_Language);
                systemSeen = true;
            }
            List<JEVisObject> parents = current.getParents();
            current = parents == null || parents.isEmpty() ? null : parents.get(0);
        }
        if (!systemSeen && report != null) system = systemLanguage(report.getDataSource());
        List<String> result = new ArrayList<>(buildings);
        result.addAll(organisations);
        result.add(system);
        return result;
    }

    private static String systemLanguage(JEVisDataSource ds) {
        try {
            JEVisClass systemClass = ds.getJEVisClass(JC.System.name);
            if (systemClass == null) return null;
            for (JEVisObject system : ds.getObjects(systemClass, false)) {
                String language = value(system, JC.System.a_Language);
                if (language != null && !language.trim().isEmpty()) return language;
            }
        } catch (Exception e) {
            logger.debug("No system language", e);
        }
        return null;
    }

    /** the latest value of the attribute, null if the class has no such attribute (yet) or it is empty */
    private static String value(JEVisObject object, String attributeName) {
        try {
            JEVisAttribute attribute = object.getAttribute(attributeName);
            if (attribute == null) return null;
            JEVisSample sample = attribute.getLatestSample();
            return sample != null ? sample.getValueAsString() : null;
        } catch (Exception e) {
            logger.debug("Could not read {} of {}", attributeName, object.getID(), e);
            return null;
        }
    }
}
