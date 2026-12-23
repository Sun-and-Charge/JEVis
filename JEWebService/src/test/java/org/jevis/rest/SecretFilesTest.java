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

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SecretFilesTest {

    @Test
    public void keyFilesAreSecretCertificatesAreNot() {
        assertTrue(SecretFiles.isSecret("MQTT Broker", "Client Key"));
        assertTrue(SecretFiles.isSecret("sFTP Server", "SSH Private Key"));
        assertTrue(SecretFiles.isSecret("Loytec XML-DL Server", "Client Certificate"));
        assertFalse(SecretFiles.isSecret("MQTT Broker", "Client Certificate"));
        assertFalse(SecretFiles.isSecret("MQTT Broker", "CA Certificate"));
        assertFalse(SecretFiles.isSecret("sFTP Server", "Client Key"));
        assertFalse(SecretFiles.isSecret(null, "Client Key"));
        assertFalse(SecretFiles.isSecret("MQTT Broker", null));
    }
}
