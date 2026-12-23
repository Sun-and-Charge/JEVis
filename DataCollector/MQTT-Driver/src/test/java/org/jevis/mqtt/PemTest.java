/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MQTT-Driver.
 * <p>
 * MQTT-Driver is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * MQTT-Driver is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MQTT-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MQTT-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mqtt;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class PemTest {

    static byte[] pem(String type, byte[] der) {
        return ("-----BEGIN " + type + "-----\r\n" + Base64.getMimeEncoder().encodeToString(der) + "\r\n-----END " + type + "-----\r\n")
                .getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    void readsPkcs8Keys() throws Exception {
        for (String algorithm : new String[]{"RSA", "EC", "Ed25519"}) {
            KeyPairGenerator g = KeyPairGenerator.getInstance(algorithm);
            PrivateKey key = g.generateKeyPair().getPrivate();
            PrivateKey read = Pem.privateKey(pem("PRIVATE KEY", key.getEncoded()));
            assertArrayEquals(key.getEncoded(), read.getEncoded(), algorithm);
        }
    }

    @Test
    void explainsUnsupportedKeys() {
        GeneralSecurityException e = assertThrows(GeneralSecurityException.class, () -> Pem.privateKey(pem("RSA PRIVATE KEY", new byte[]{1, 2})));
        assertTrue(e.getMessage().contains("PKCS#8"));
        e = assertThrows(GeneralSecurityException.class, () -> Pem.privateKey(pem("ENCRYPTED PRIVATE KEY", new byte[]{1, 2})));
        assertTrue(e.getMessage().contains("encrypted"));
        e = assertThrows(GeneralSecurityException.class, () -> Pem.privateKey("no key".getBytes(StandardCharsets.US_ASCII)));
        assertTrue(e.getMessage().startsWith("Client key"));
        assertThrows(GeneralSecurityException.class, () -> Pem.certificates("no certificate".getBytes(StandardCharsets.US_ASCII), "CA certificate"));
    }

    @Test
    void clientCertificateNeedsKey() {
        MqttSettings s = MqttSettings.builder().host("broker.example").tls(true).clientCertificate(new byte[]{1}).build();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> MqttClients.sslConfig(s));
        assertEquals("Client certificate and client key are only used together", e.getMessage());
    }
}
