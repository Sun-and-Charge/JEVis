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

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;

import java.util.prefs.Preferences;

/**
 * User preference "Bewegungen reduzieren" (menu Optionen): no blinking or other animations that only draw attention,
 * like {@code prefers-reduced-motion} in the web app. Stored per user in the preferences of the Control Center.
 */
public final class ReducedMotion {

    private static final Preferences PREFERENCES = Preferences.userRoot().node("JEVis.JEConfig.Motion");
    private static final String KEY = "reduce";
    private static BooleanProperty property;

    private ReducedMotion() {
    }

    /** the preference; changes are stored at once */
    public static synchronized BooleanProperty property() {
        if (property == null) {
            property = new SimpleBooleanProperty(PREFERENCES.getBoolean(KEY, false));
            property.addListener((o, before, now) -> PREFERENCES.putBoolean(KEY, now));
        }
        return property;
    }

    public static boolean isReduced() {
        return property().get();
    }
}
