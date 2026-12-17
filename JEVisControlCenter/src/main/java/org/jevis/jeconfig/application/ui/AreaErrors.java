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

import org.jevis.commons.i18n.I18n;

import java.util.*;

/**
 * Write errors of the finer site roles (docs/WEB-API.md "Finer site roles"): the web service answers 403 with
 * {@code {code, message}} and the codes {@code AREA_CONFIG} (settings of data rows need "Konfiguration"),
 * {@code AREA_NOTES} (notes need "Betrieb") and {@code AREA_DIRECTORY} (top folders of areas only for Sys Admins).
 * JEAPI-WS keeps the code in the exception text ("[403] AREA_CONFIG: …"); this class finds it and gives the
 * German/English text of the web ({@code edit.error.AREA_*}). {@link Notify#error} uses it for every error.
 */
public final class AreaErrors {

    public static final String CONFIG = "AREA_CONFIG";
    public static final String NOTES = "AREA_NOTES";
    public static final String DIRECTORY = "AREA_DIRECTORY";
    public static final List<String> CODES = Collections.unmodifiableList(Arrays.asList(CONFIG, NOTES, DIRECTORY));

    private AreaErrors() {
    }

    /**
     * @return the area code in the text, or null
     */
    public static String codeOf(String text) {
        if (text == null) return null;
        for (String code : CODES) if (text.contains(code)) return code;
        return null;
    }

    /**
     * @return the area code in the message of the exception or one of its causes, or null
     */
    public static String codeOf(Throwable error) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable t = error; t != null && seen.add(t); t = t.getCause()) {
            String code = codeOf(t.getMessage());
            if (code != null) return code;
        }
        return null;
    }

    /**
     * @return the key of the text of the code in the language files, null for other codes
     */
    public static String key(String code) {
        return code != null && CODES.contains(code) ? "permission.area.error." + code.toLowerCase(Locale.ROOT) : null;
    }

    /**
     * @return the translated text of the code, null for other codes
     */
    public static String text(String code) {
        String key = key(code);
        return key == null ? null : I18n.getInstance().getString(key);
    }

    /**
     * The text to show for an error: the text of the area code if the text or the exception carries one, else the
     * given text.
     */
    public static String explain(String text, Throwable error) {
        String code = codeOf(error);
        if (code == null) code = codeOf(text);
        return code == null ? text : text(code);
    }
}
