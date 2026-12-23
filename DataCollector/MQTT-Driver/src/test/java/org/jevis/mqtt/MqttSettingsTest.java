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
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class MqttSettingsTest {

    static MqttSettings.Builder base() {
        return MqttSettings.builder().host("broker.example").port(1883).user("jevis").password("geheim").clientId("jevis-1")
                .keepAlive(60).version(MqttSettings.Version.V5);
    }

    @Test
    void defaults() {
        MqttSettings s = MqttSettings.builder().host(" broker.example ").build();
        assertEquals("broker.example", s.host);
        assertEquals(1883, s.port);
        assertEquals(60, s.keepAlive);
        assertEquals(MqttSettings.Version.V5, s.version);
        assertEquals("jevis-42", s.clientIdFor(42));
        assertEquals(8883, MqttSettings.builder().host("h").tls(true).port("").build().port);
        assertEquals(9000, MqttSettings.builder().host("h").port("9000").build().port);
        assertEquals(MqttSettings.Version.V3_1_1, MqttSettings.Version.parse("3.1.1"));
        assertEquals(MqttSettings.Version.V5, MqttSettings.Version.parse("5"));
        assertEquals(MqttSettings.Version.V5, MqttSettings.Version.parse(null));
    }

    @Test
    void fromAttributeValues() {
        Map<String, String> values = new HashMap<>();
        values.put(MqttTypes.HOST, "broker.example");
        values.put(MqttTypes.TLS, "true");
        values.put(MqttTypes.KEEP_ALIVE, "30.0");
        values.put(MqttTypes.MQTT_VERSION, "3.1.1");
        values.put(MqttTypes.CONNECTION_TIMEOUT, "5");
        Map<String, byte[]> files = new HashMap<>();
        files.put(MqttTypes.CA_CERTIFICATE, "PEM".getBytes(StandardCharsets.US_ASCII));
        MqttSettings s = MqttSettings.builder().from(values, files).build();
        assertTrue(s.tls);
        assertEquals(8883, s.port);
        assertEquals(30, s.keepAlive);
        assertEquals(5, s.connectTimeoutSeconds);
        assertEquals(MqttSettings.Version.V3_1_1, s.version);
        assertNotNull(s.caCertificate);
        assertNull(s.clientKey);
        assertFalse(s.toString().contains("geheim"));
    }

    @Test
    void fingerprintChangesWithEveryConnectionSetting() {
        String fp = base().build().fingerprint();
        assertEquals(fp, base().build().fingerprint());
        assertEquals(fp, base().connectTimeout(30).build().fingerprint(), "the connect timeout needs no reconnect");
        assertFalse(fp.contains("geheim"));
        List<Consumer<MqttSettings.Builder>> changes = Arrays.asList(
                b -> b.host("broker2.example"),
                b -> b.port(1884),
                b -> b.tls(true).port(1883),
                b -> b.user("other"),
                b -> b.password("anders"),
                b -> b.clientId("jevis-2"),
                b -> b.keepAlive(30),
                b -> b.version(MqttSettings.Version.V3_1_1),
                b -> b.caCertificate(new byte[]{1}),
                b -> b.clientCertificate(new byte[]{1}),
                b -> b.clientKey(new byte[]{1}));
        for (int i = 0; i < changes.size(); i++) {
            MqttSettings.Builder b = base();
            changes.get(i).accept(b);
            assertNotEquals(fp, b.build().fingerprint(), "change " + i);
        }
        /* null and empty user are the same; a file and no file differ */
        assertEquals(base().user(null).build().fingerprint(), base().user("").build().fingerprint());
    }
}
