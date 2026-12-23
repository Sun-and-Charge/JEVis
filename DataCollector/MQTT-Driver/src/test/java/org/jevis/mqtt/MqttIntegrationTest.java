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

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt3.Mqtt3BlockingClient;
import io.moquette.broker.Server;
import io.moquette.broker.config.IConfig;
import io.moquette.broker.config.MemoryConfig;
import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The standing connection against an embedded Moquette broker (MQTT 3.1.1; Moquette 0.17 has no MQTT 5): receiving,
 * persistent session, reconnect after a broker restart, changes of settings and channels, TLS, topic browser.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class MqttIntegrationTest {

    private Server broker;
    private int port;
    private Properties brokerProperties;

    @BeforeEach
    void startBroker() throws Exception {
        port = freePort();
        brokerProperties = baseProperties(port);
        broker = new Server();
        broker.startServer(new MemoryConfig(brokerProperties));
    }

    @AfterEach
    void stopBroker() {
        MqttConnections.closeAll();
        if (broker != null) broker.stopServer();
    }

    static Properties baseProperties(int port) {
        Properties p = new Properties();
        p.setProperty(IConfig.HOST_PROPERTY_NAME, "127.0.0.1");
        p.setProperty(IConfig.PORT_PROPERTY_NAME, String.valueOf(port));
        p.setProperty(IConfig.ALLOW_ANONYMOUS_PROPERTY_NAME, "true");
        p.setProperty(IConfig.PERSISTENCE_ENABLED_PROPERTY_NAME, "false");
        p.setProperty(IConfig.ENABLE_TELEMETRY_NAME, "false");
        p.setProperty(IConfig.WEB_SOCKET_PORT_PROPERTY_NAME, "disabled");
        return p;
    }

    static int freePort() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    MqttSettings settings(String clientId) {
        return MqttSettings.builder().host("127.0.0.1").port(port).clientId(clientId).keepAlive(10)
                .version(MqttSettings.Version.V3_1_1).connectTimeout(5).build();
    }

    static ChannelSettings channel(long id, String topic, ChannelSettings.Format format, String path) {
        return new ChannelSettings(id, "Kanal " + id, topic, format, path, null, null, 0, null, id + "00:Value", false);
    }

    void publish(String topic, String payload, boolean retain) {
        Mqtt3BlockingClient publisher = MqttClient.builder().useMqttVersion3().identifier("test-publisher-" + UUID.randomUUID())
                .serverHost("127.0.0.1").serverPort(port).buildBlocking();
        publisher.connect();
        try {
            publisher.publishWith().topic(topic).qos(MqttQos.AT_LEAST_ONCE).retain(retain).payload(payload.getBytes(StandardCharsets.UTF_8)).send();
        } finally {
            publisher.disconnect();
        }
    }

    static void await(String what, BooleanSupplier condition, long millis) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) fail("timeout: " + what);
            Thread.sleep(50);
        }
    }

    static void awaitSubscribed(MqttConnection c, String... filters) throws InterruptedException {
        Set<String> expected = new TreeSet<>(Arrays.asList(filters));
        await("subscribed " + expected, () -> c.subscribedFilters().equals(expected), 10_000);
    }

    /** drains the channel until the count is reached */
    static List<MqttMessage> collect(MqttConnection c, long channel, int count) throws InterruptedException {
        List<MqttMessage> all = new ArrayList<>();
        await(count + " messages", () -> {
            all.addAll(c.drain(channel));
            return all.size() >= count;
        }, 10_000);
        return all;
    }

    @Test
    void receivesAndImports() throws Exception {
        ChannelSettings strom = channel(1, "werk/halle1/strom", ChannelSettings.Format.JSON, "ENERGY.Total");
        ChannelSettings alle = channel(2, "werk/+/temp", ChannelSettings.Format.PLAIN, null);
        MqttConnections.Obtained o = MqttConnections.obtain(101, settings("jevis-test-101"), Arrays.asList(strom, alle));
        assertTrue(o.created);
        assertTrue(o.connection.awaitConnected(10_000));
        awaitSubscribed(o.connection, "werk/+/temp", "werk/halle1/strom");

        publish("werk/halle1/strom", "{\"ENERGY\":{\"Total\":1234.5}}", false);
        publish("werk/halle2/temp", "21,5", false);
        publish("werk/halle2/strom", "{\"ENERGY\":{\"Total\":1}}", false);
        await("routing", () -> o.connection.state() == MqttConnection.State.CONNECTED, 1000);
        Thread.sleep(500);

        Map<Long, List<ParsedValue>> imported = new HashMap<>();
        MqttRun.Report report = MqttRun.process(o.connection, Arrays.asList(strom, alle), DateTimeZone.UTC, (ch, values) -> {
            imported.computeIfAbsent(ch.id, k -> new ArrayList<>()).addAll(values);
            return true;
        }, System.currentTimeMillis());
        assertFalse(report.hasProblems(), report.summary());
        assertEquals(1234.5, imported.get(1L).get(0).value);
        assertEquals(21.5, imported.get(2L).get(0).value);
        assertTrue(o.connection.statusText(DateTimeZone.UTC).startsWith("CONNECTED since "));

        /* same settings: the connection stays, new channels are subscribed, removed ones unsubscribed */
        MqttConnections.Obtained again = MqttConnections.obtain(101, settings("jevis-test-101"), Collections.singletonList(channel(3, "lager/#", ChannelSettings.Format.PLAIN, null)));
        assertFalse(again.created);
        assertSame(o.connection, again.connection);
        awaitSubscribed(o.connection, "lager/#");
        publish("lager/kalt", "4", false);
        assertEquals("4", new String(collect(o.connection, 3, 1).get(0).payload, StandardCharsets.UTF_8));

        /* changed connection settings: a new connection, the old one is closed */
        MqttSettings changed = MqttSettings.builder().host("127.0.0.1").port(port).clientId("jevis-test-101").keepAlive(20)
                .version(MqttSettings.Version.V3_1_1).build();
        MqttConnections.Obtained replaced = MqttConnections.obtain(101, changed, Collections.singletonList(channel(3, "lager/#", ChannelSettings.Format.PLAIN, null)));
        assertTrue(replaced.created);
        assertEquals(MqttConnection.State.CLOSED, o.connection.state());
        assertTrue(replaced.connection.awaitConnected(10_000));

        /* disabled: retainOnly closes it */
        MqttConnections.retainOnly(Collections.singleton(999L));
        assertEquals(MqttConnection.State.CLOSED, replaced.connection.state());
        assertNull(MqttConnections.get(101));
    }

    @Test
    void persistentSessionDeliversMessagesPublishedWhileDisconnected() throws Exception {
        ChannelSettings strom = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null);
        MqttConnections.Obtained o = MqttConnections.obtain(102, settings("jevis-test-102"), Collections.singletonList(strom));
        assertTrue(o.connection.awaitConnected(10_000));
        awaitSubscribed(o.connection, "werk/halle1/strom");
        MqttConnections.close(102);
        assertEquals(MqttConnection.State.CLOSED, o.connection.state());

        publish("werk/halle1/strom", "1", false);
        publish("werk/halle1/strom", "2", false);

        MqttConnections.Obtained next = MqttConnections.obtain(102, settings("jevis-test-102"), Collections.singletonList(strom));
        assertTrue(next.created);
        assertTrue(next.connection.awaitConnected(10_000));
        List<MqttMessage> messages = collect(next.connection, 1, 2);
        assertEquals("1", new String(messages.get(0).payload, StandardCharsets.UTF_8));
        assertEquals("2", new String(messages.get(1).payload, StandardCharsets.UTF_8));
    }

    @Test
    void reconnectsAfterBrokerRestart() throws Exception {
        ChannelSettings strom = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null);
        MqttConnections.Obtained o = MqttConnections.obtain(103, settings("jevis-test-103"), Collections.singletonList(strom));
        assertTrue(o.connection.awaitConnected(10_000));
        awaitSubscribed(o.connection, "werk/halle1/strom");

        broker.stopServer();
        await("disconnected", () -> o.connection.state() == MqttConnection.State.DISCONNECTED, 10_000);
        assertNotNull(o.connection.lastError());
        assertTrue(o.connection.statusText(DateTimeZone.UTC).startsWith("DISCONNECTED since "));

        broker = new Server();
        broker.startServer(new MemoryConfig(baseProperties(port)));
        /* the new broker has no session: the driver subscribes again */
        await("reconnected", () -> o.connection.state() == MqttConnection.State.CONNECTED, 30_000);
        awaitSubscribed(o.connection, "werk/halle1/strom");
        publish("werk/halle1/strom", "7", false);
        assertEquals("7", new String(collect(o.connection, 1, 1).get(0).payload, StandardCharsets.UTF_8));
    }

    @Test
    void unreachableBrokerIsReported() throws Exception {
        int closed = freePort();
        MqttSettings s = MqttSettings.builder().host("127.0.0.1").port(closed).version(MqttSettings.Version.V3_1_1).connectTimeout(2).build();
        MqttConnections.Obtained o = MqttConnections.obtain(104, s, Collections.singletonList(channel(1, "a", ChannelSettings.Format.PLAIN, null)));
        assertFalse(o.connection.awaitConnected(1500));
        await("error", () -> o.connection.lastError() != null, 10_000);
        assertNotEquals(MqttConnection.State.CONNECTED, o.connection.state());
    }

    @Test
    void retainedMessagesWithoutTimestampAreNotImported() throws Exception {
        publish("werk/halle1/strom", "5", true);
        ChannelSettings strom = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null);
        MqttConnections.Obtained o = MqttConnections.obtain(105, settings("jevis-test-105"), Collections.singletonList(strom));
        assertTrue(o.connection.awaitConnected(10_000));
        List<MqttMessage> messages = collect(o.connection, 1, 1);
        /* Moquette 0.17 does not always set the retain flag on the retained message for a new persistent session */
        Assumptions.assumeTrue(messages.get(0).retained, "broker did not set the retain flag");
        assertTrue(PayloadParser.parse(messages.get(0), strom, DateTimeZone.UTC).isEmpty());
    }

    @Test
    void topicBrowser() throws Exception {
        publish("werk/halle1/strom", "{\"ENERGY\":{\"Total\":12.5}}", true);
        publish("werk/halle1/temp", "21.5", true);
        MqttBrowser.Result r = MqttBrowser.browse(settings(null), "werk/#", 1);
        assertEquals(2, r.topics.size());
        assertEquals("JSON", r.topics.get(0).format());
        assertEquals("ENERGY.Total", r.topics.get(0).paths().get(0).name);
        assertTrue(r.topics.get(0).retained);
        assertEquals(21.5, r.topics.get(1).numeric());

        MqttSettings unreachable = MqttSettings.builder().host("127.0.0.1").port(freePort()).version(MqttSettings.Version.V3_1_1).connectTimeout(2).build();
        MqttBrowser.BrowseException e = assertThrows(MqttBrowser.BrowseException.class, () -> MqttBrowser.browse(unreachable, "#", 1));
        assertTrue(e.getMessage().startsWith("Connection to mqtt://127.0.0.1:"), e.getMessage());
    }

    @Test
    void tlsWithOwnCaCertificate(@TempDir Path dir) throws Exception {
        File keytool = new File(System.getProperty("java.home"), "bin/keytool" + (System.getProperty("os.name").toLowerCase().contains("win") ? ".exe" : ""));
        Assumptions.assumeTrue(keytool.isFile(), "keytool not found");
        Path store = dir.resolve("broker.p12");
        Path ca = dir.resolve("ca.pem");
        String pass = "test-" + UUID.randomUUID();
        run(keytool.getPath(), "-genkeypair", "-alias", "broker", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=localhost",
                "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-validity", "2", "-keystore", store.toString(), "-storetype", "PKCS12",
                "-storepass", pass, "-keypass", pass);
        run(keytool.getPath(), "-exportcert", "-rfc", "-alias", "broker", "-keystore", store.toString(), "-storetype", "PKCS12",
                "-storepass", pass, "-file", ca.toString());

        broker.stopServer();
        int sslPort = freePort();
        Properties p = baseProperties(port);
        p.setProperty(IConfig.SSL_PORT_PROPERTY_NAME, String.valueOf(sslPort));
        p.setProperty(IConfig.SSL_PROVIDER, "JDK");
        p.setProperty(IConfig.JKS_PATH_PROPERTY_NAME, store.toString());
        p.setProperty(IConfig.KEY_STORE_TYPE, "pkcs12");
        p.setProperty(IConfig.KEY_STORE_PASSWORD_PROPERTY_NAME, pass);
        p.setProperty(IConfig.KEY_MANAGER_PASSWORD_PROPERTY_NAME, pass);
        broker = new Server();
        broker.startServer(new MemoryConfig(p));

        MqttSettings tls = MqttSettings.builder().host("localhost").port(sslPort).tls(true).caCertificate(Files.readAllBytes(ca))
                .clientId("jevis-test-106").version(MqttSettings.Version.V3_1_1).connectTimeout(5).build();
        ChannelSettings strom = channel(1, "werk/halle1/strom", ChannelSettings.Format.PLAIN, null);
        MqttConnections.Obtained o = MqttConnections.obtain(106, tls, Collections.singletonList(strom));
        assertTrue(o.connection.awaitConnected(10_000), String.valueOf(o.connection.lastError()));
        awaitSubscribed(o.connection, "werk/halle1/strom");
        publish("werk/halle1/strom", "9", false);
        assertEquals("9", new String(collect(o.connection, 1, 1).get(0).payload, StandardCharsets.UTF_8));

        /* client certificate and PKCS#8 key (mutual TLS configuration; Moquette does not ask for it, the handshake works) */
        java.security.KeyStore ks = java.security.KeyStore.getInstance("PKCS12");
        try (java.io.InputStream in = Files.newInputStream(store)) {
            ks.load(in, pass.toCharArray());
        }
        java.security.Key key = ks.getKey("broker", pass.toCharArray());
        byte[] keyPem = ("-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(key.getEncoded())
                + "\n-----END PRIVATE KEY-----\n").getBytes(StandardCharsets.US_ASCII);
        assertNotNull(Pem.keyManagerFactory(Files.readAllBytes(ca), keyPem));
        MqttSettings mtls = MqttSettings.builder().host("localhost").port(sslPort).tls(true).caCertificate(Files.readAllBytes(ca))
                .clientCertificate(Files.readAllBytes(ca)).clientKey(keyPem).clientId("jevis-test-108")
                .version(MqttSettings.Version.V3_1_1).connectTimeout(5).build();
        MqttConnections.Obtained withCert = MqttConnections.obtain(108, mtls, Collections.singletonList(strom));
        assertTrue(withCert.connection.awaitConnected(10_000), String.valueOf(withCert.connection.lastError()));

        /* without the CA (system trust store) the self-signed broker certificate is refused */
        MqttSettings untrusted = MqttSettings.builder().host("localhost").port(sslPort).tls(true).clientId("jevis-test-107")
                .version(MqttSettings.Version.V3_1_1).connectTimeout(5).build();
        MqttConnections.Obtained refused = MqttConnections.obtain(107, untrusted, Collections.singletonList(strom));
        assertFalse(refused.connection.awaitConnected(3000));
    }

    private static void run(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(process.waitFor(60, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue(), out);
    }
}
