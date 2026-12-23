/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * File attributes that hold secret keys (TLS client keys, SSH private keys). Reading right is not enough to
 * download them: the user needs write right on the object, as for changing the data source. The DataCollector
 * service user writes "Last Run" on its data sources and so keeps access.
 */
public final class SecretFiles {

    private static final Set<String> SECRET = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            key("MQTT Broker", "Client Key"),
            key("sFTP Server", "SSH Private Key"),
            /* PKCS#12 store with the client's private key */
            key("Loytec XML-DL Server", "Client Certificate"))));

    /** text attributes holding a secret (driver passwords stored as plain text the DataCollector needs) */
    private static final Set<String> SECRET_TEXT = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            key("MQTT Broker", "Password"),
            key("JEDemo", "MQTT Password"))));

    private SecretFiles() {
    }

    /** true if the text attribute of an object of this class holds a secret: shown only with write right */
    public static boolean isSecretText(String jevisClass, String attribute) {
        return jevisClass != null && attribute != null && SECRET_TEXT.contains(key(jevisClass, attribute));
    }

    /** the placeholder for a value that is not shown */
    public static final String MASK = "********";

    /**
     * Masks the latest values of an attribute list (REST v1): password hashes always, secret texts without write
     * right on the object.
     */
    public static void maskLatest(org.jevis.commons.ws.json.JsonObject obj, java.util.List<org.jevis.commons.ws.json.JsonAttribute> attributes, boolean canWrite) {
        if (attributes == null) return;
        for (org.jevis.commons.ws.json.JsonAttribute a : attributes) {
            if (a == null || a.getLatestValue() == null) continue;
            boolean hash = a.getPrimitiveType() == org.jevis.api.JEVisConstants.PrimitiveType.PASSWORD_PBKDF2
                    || ("User".equals(obj.getJevisClass()) && "Password".equals(a.getType()));
            if (hash || (!canWrite && isSecretText(obj.getJevisClass(), a.getType()))) a.getLatestValue().setValue(MASK);
        }
    }

    private static String key(String jevisClass, String attribute) {
        return jevisClass + "\u0000" + attribute;
    }

    /** true if the attribute of an object of this class holds a secret file */
    public static boolean isSecret(String jevisClass, String attribute) {
        return jevisClass != null && attribute != null && SECRET.contains(key(jevisClass, attribute));
    }

    public static final String MESSAGE = "This file holds a secret key and needs write right on the object";
}
