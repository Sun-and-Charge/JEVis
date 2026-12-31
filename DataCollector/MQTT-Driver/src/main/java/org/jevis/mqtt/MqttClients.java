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
import com.hivemq.client.mqtt.MqttClientBuilder;
import com.hivemq.client.mqtt.MqttClientSslConfig;
import com.hivemq.client.mqtt.MqttClientSslConfigBuilder;
import com.hivemq.client.mqtt.MqttClientTransportConfig;
import com.hivemq.client.mqtt.MqttClientTransportConfigBuilder;
import com.hivemq.client.mqtt.MqttGlobalPublishFilter;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.datatypes.MqttTopicFilter;
import com.hivemq.client.mqtt.mqtt3.Mqtt3AsyncClient;
import com.hivemq.client.mqtt.mqtt3.lifecycle.Mqtt3ClientConnectedContext;
import com.hivemq.client.mqtt.mqtt3.message.auth.Mqtt3SimpleAuth;
import com.hivemq.client.mqtt.mqtt3.message.connect.Mqtt3Connect;
import com.hivemq.client.mqtt.mqtt3.message.connect.Mqtt3ConnectBuilder;
import com.hivemq.client.mqtt.mqtt3.message.subscribe.Mqtt3Subscribe;
import com.hivemq.client.mqtt.mqtt3.message.subscribe.Mqtt3Subscription;
import com.hivemq.client.mqtt.mqtt3.message.subscribe.suback.Mqtt3SubAckReturnCode;
import com.hivemq.client.mqtt.mqtt3.message.unsubscribe.Mqtt3Unsubscribe;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.lifecycle.Mqtt5ClientConnectedContext;
import com.hivemq.client.mqtt.mqtt5.message.auth.Mqtt5SimpleAuth;
import com.hivemq.client.mqtt.mqtt5.message.connect.Mqtt5Connect;
import com.hivemq.client.mqtt.mqtt5.message.connect.Mqtt5ConnectBuilder;
import com.hivemq.client.mqtt.mqtt5.message.subscribe.Mqtt5RetainHandling;
import com.hivemq.client.mqtt.mqtt5.message.subscribe.Mqtt5Subscribe;
import com.hivemq.client.mqtt.mqtt5.message.subscribe.Mqtt5Subscription;
import com.hivemq.client.mqtt.mqtt5.message.subscribe.suback.Mqtt5SubAckReasonCode;
import com.hivemq.client.mqtt.mqtt5.message.unsubscribe.Mqtt5Unsubscribe;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * MQTT 3.1.1 and 5 clients (HiveMQ MQTT Client) behind one small interface, built from {@link MqttSettings}.
 */
public final class MqttClients {

    private MqttClients() {
    }

    /** receives the messages; called on a client thread, must not block */
    public interface MessageHandler {
        void message(String topic, byte[] payload, boolean retained);
    }

    /** connection state changes; called on a client thread, must not block */
    public interface Listener {
        void connected(boolean sessionPresent);

        void disconnected(Throwable cause);
    }

    /** a client of one MQTT version */
    public interface Transport {
        /** connects; the future gives "session present" */
        CompletableFuture<Boolean> connect(boolean cleanStart, long sessionExpirySeconds);

        /** subscribes with QoS 0 or 1; fails if the broker refuses a filter */
        CompletableFuture<Void> subscribe(List<String> filters, int qos);

        CompletableFuture<Void> unsubscribe(List<String> filters);

        CompletableFuture<Void> disconnect();

        /**
         * Publishes one message (used by the JENotifier write driver); the future completes when the broker
         * acknowledged it (QoS 1 and 2) or when it was sent (QoS 0) and fails if the broker refused it.
         */
        default CompletableFuture<Void> publish(String topic, byte[] payload, int qos, boolean retain) {
            CompletableFuture<Void> f = new CompletableFuture<>();
            f.completeExceptionally(new UnsupportedOperationException("publish"));
            return f;
        }
    }

    /**
     * A new client: TLS from the settings, automatic reconnect (1 s … 2 min) if asked, messages of all subscriptions
     * (also of the persistent session) to the handler.
     */
    public static Transport create(MqttSettings settings, String clientId, boolean autoReconnect, MessageHandler handler,
                                   Listener listener) throws Exception {
        if (settings.host == null || settings.host.isEmpty()) throw new IllegalArgumentException("No host configured");
        MqttClientTransportConfigBuilder transport = MqttClientTransportConfig.builder()
                .serverHost(settings.host).serverPort(settings.port)
                .mqttConnectTimeout(settings.connectTimeoutSeconds, TimeUnit.SECONDS)
                .socketConnectTimeout(settings.connectTimeoutSeconds, TimeUnit.SECONDS);
        if (settings.tls) transport = transport.sslConfig(sslConfig(settings));
        MqttClientBuilder builder = MqttClient.builder().identifier(clientId).transportConfig(transport.build());
        if (autoReconnect) {
            builder = builder.automaticReconnect().initialDelay(1, TimeUnit.SECONDS).maxDelay(120, TimeUnit.SECONDS).applyAutomaticReconnect();
        }
        if (settings.version == MqttSettings.Version.V3_1_1) {
            Mqtt3AsyncClient client = builder.useMqttVersion3()
                    .addConnectedListener(ctx -> listener.connected(((Mqtt3ClientConnectedContext) ctx).getConnAck().isSessionPresent()))
                    .addDisconnectedListener(ctx -> listener.disconnected(ctx.getCause()))
                    .buildAsync();
            client.publishes(MqttGlobalPublishFilter.ALL, p -> handler.message(p.getTopic().toString(), p.getPayloadAsBytes(), p.isRetain()));
            return new V3(client, settings);
        }
        Mqtt5AsyncClient client = builder.useMqttVersion5()
                .addConnectedListener(ctx -> listener.connected(((Mqtt5ClientConnectedContext) ctx).getConnAck().isSessionPresent()))
                .addDisconnectedListener(ctx -> listener.disconnected(ctx.getCause()))
                .buildAsync();
        client.publishes(MqttGlobalPublishFilter.ALL, p -> handler.message(p.getTopic().toString(), p.getPayloadAsBytes(), p.isRetain()));
        return new V5(client, settings);
    }

    static MqttClientSslConfig sslConfig(MqttSettings settings) throws Exception {
        MqttClientSslConfigBuilder ssl = MqttClientSslConfig.builder()
                .handshakeTimeout(settings.connectTimeoutSeconds, TimeUnit.SECONDS);
        if (settings.caCertificate != null) ssl = ssl.trustManagerFactory(Pem.trustManagerFactory(settings.caCertificate));
        if (settings.clientCertificate != null || settings.clientKey != null) {
            if (settings.clientCertificate == null || settings.clientKey == null) {
                throw new IllegalArgumentException("Client certificate and client key are only used together");
            }
            ssl = ssl.keyManagerFactory(Pem.keyManagerFactory(settings.clientCertificate, settings.clientKey));
        }
        return ssl.build();
    }

    private static MqttQos qos(int qos) {
        return qos >= 1 ? MqttQos.AT_LEAST_ONCE : MqttQos.AT_MOST_ONCE;
    }

    /** QoS 0, 1 or 2 of a published message (values outside = 1) */
    static MqttQos publishQos(int qos) {
        switch (qos) {
            case 0:
                return MqttQos.AT_MOST_ONCE;
            case 2:
                return MqttQos.EXACTLY_ONCE;
            default:
                return MqttQos.AT_LEAST_ONCE;
        }
    }

    private static List<MqttTopicFilter> topicFilters(List<String> filters) {
        List<MqttTopicFilter> list = new ArrayList<>();
        for (String f : filters) list.add(MqttTopicFilter.of(f));
        return list;
    }

    private static final class V5 implements Transport {
        private final Mqtt5AsyncClient client;
        private final MqttSettings settings;

        V5(Mqtt5AsyncClient client, MqttSettings settings) {
            this.client = client;
            this.settings = settings;
        }

        @Override
        public CompletableFuture<Boolean> connect(boolean cleanStart, long sessionExpirySeconds) {
            Mqtt5ConnectBuilder connect = Mqtt5Connect.builder().cleanStart(cleanStart).keepAlive(settings.keepAlive);
            if (sessionExpirySeconds > 0) connect = connect.sessionExpiryInterval(sessionExpirySeconds);
            byte[] password = settings.password != null ? settings.password.getBytes(StandardCharsets.UTF_8) : null;
            if (settings.user != null && password != null) {
                connect = connect.simpleAuth(Mqtt5SimpleAuth.builder().username(settings.user).password(password).build());
            } else if (settings.user != null) {
                connect = connect.simpleAuth(Mqtt5SimpleAuth.builder().username(settings.user).build());
            } else if (password != null) {
                connect = connect.simpleAuth(Mqtt5SimpleAuth.builder().password(password).build());
            }
            return client.connect(connect.build()).thenApply(ack -> ack.isSessionPresent());
        }

        @Override
        public CompletableFuture<Void> subscribe(List<String> filters, int qos) {
            List<Mqtt5Subscription> subscriptions = new ArrayList<>();
            for (String f : filters) {
                subscriptions.add(Mqtt5Subscription.builder().topicFilter(f).qos(qos(qos))
                        .retainHandling(Mqtt5RetainHandling.SEND_IF_SUBSCRIPTION_DOES_NOT_EXIST).build());
            }
            return client.subscribe(Mqtt5Subscribe.builder().addSubscriptions(subscriptions).build()).thenAccept(ack -> {
                List<Mqtt5SubAckReasonCode> codes = ack.getReasonCodes();
                for (int i = 0; i < codes.size(); i++) {
                    if (codes.get(i).isError()) {
                        throw new IllegalStateException("The broker refused the subscription " + filters.get(Math.min(i, filters.size() - 1)) + " (" + codes.get(i) + ")");
                    }
                }
            });
        }

        @Override
        public CompletableFuture<Void> unsubscribe(List<String> filters) {
            return client.unsubscribe(Mqtt5Unsubscribe.builder().addTopicFilters(topicFilters(filters)).build()).thenApply(ack -> null);
        }

        @Override
        public CompletableFuture<Void> publish(String topic, byte[] payload, int qos, boolean retain) {
            return client.publishWith().topic(topic).payload(payload).qos(publishQos(qos)).retain(retain).send()
                    .thenAccept(result -> {
                        if (result.getError().isPresent()) {
                            throw new IllegalStateException("The broker refused the message on " + topic + ": " + result.getError().get().getMessage(), result.getError().get());
                        }
                    });
        }

        @Override
        public CompletableFuture<Void> disconnect() {
            return client.disconnect();
        }
    }

    private static final class V3 implements Transport {
        private final Mqtt3AsyncClient client;
        private final MqttSettings settings;

        V3(Mqtt3AsyncClient client, MqttSettings settings) {
            this.client = client;
            this.settings = settings;
        }

        @Override
        public CompletableFuture<Boolean> connect(boolean cleanStart, long sessionExpirySeconds) {
            Mqtt3ConnectBuilder connect = Mqtt3Connect.builder().cleanSession(cleanStart).keepAlive(settings.keepAlive);
            if (settings.user != null) {
                connect = settings.password != null
                        ? connect.simpleAuth(Mqtt3SimpleAuth.builder().username(settings.user).password(settings.password.getBytes(StandardCharsets.UTF_8)).build())
                        : connect.simpleAuth(Mqtt3SimpleAuth.builder().username(settings.user).build());
            }
            return client.connect(connect.build()).thenApply(ack -> ack.isSessionPresent());
        }

        @Override
        public CompletableFuture<Void> subscribe(List<String> filters, int qos) {
            List<Mqtt3Subscription> subscriptions = new ArrayList<>();
            for (String f : filters) subscriptions.add(Mqtt3Subscription.builder().topicFilter(f).qos(qos(qos)).build());
            return client.subscribe(Mqtt3Subscribe.builder().addSubscriptions(subscriptions).build()).thenAccept(ack -> {
                List<Mqtt3SubAckReturnCode> codes = ack.getReturnCodes();
                for (int i = 0; i < codes.size(); i++) {
                    if (codes.get(i).isError()) {
                        throw new IllegalStateException("The broker refused the subscription " + filters.get(Math.min(i, filters.size() - 1)));
                    }
                }
            });
        }

        @Override
        public CompletableFuture<Void> unsubscribe(List<String> filters) {
            return client.unsubscribe(Mqtt3Unsubscribe.builder().addTopicFilters(topicFilters(filters)).build());
        }

        @Override
        public CompletableFuture<Void> publish(String topic, byte[] payload, int qos, boolean retain) {
            /* MQTT 3: a refused or lost message completes the future exceptionally */
            return client.publishWith().topic(topic).payload(payload).qos(publishQos(qos)).retain(retain).send()
                    .thenApply(published -> null);
        }

        @Override
        public CompletableFuture<Void> disconnect() {
            return client.disconnect();
        }
    }
}
