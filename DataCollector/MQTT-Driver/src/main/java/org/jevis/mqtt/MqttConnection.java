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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The standing connection of one MQTT Broker data source: persistent session,
 * QoS 1 subscriptions of the channel topics, automatic reconnect, messages buffered per channel until the next run.
 */
public final class MqttConnection implements AutoCloseable {

    private static final Logger logger = LogManager.getLogger(MqttConnection.class);

    /** session expiry of the persistent session (MQTT 5): 7 days */
    public static final long SESSION_EXPIRY_SECONDS = 7L * 24 * 3600;

    public enum State {CONNECTING, CONNECTED, DISCONNECTED, CLOSED}

    /** subscription changes run here, not on the threads of the client */
    private static final ExecutorService SYNC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mqtt-subscriptions");
        t.setDaemon(true);
        return t;
    });

    private final long sourceId;
    private final MqttSettings settings;
    private final String fingerprint;
    private final int bufferCapacity;

    private volatile List<ChannelSettings> routes = Collections.emptyList();
    private final Map<Long, ChannelBuffer> buffers = new ConcurrentHashMap<>();
    private final Map<Long, IntervalFilter> intervals = new ConcurrentHashMap<>();
    private final Map<String, Map<Long, String>> aliases = new ConcurrentHashMap<>();
    private final AtomicLong unmatched = new AtomicLong();

    private final Object lock = new Object();
    /** the reduced filters the channels need */
    private List<String> desired = Collections.emptyList();
    /** the filters subscribed in the current session */
    private final Set<String> subscribed = new TreeSet<>();
    private final Set<String> inFlight = new TreeSet<>();
    private boolean everConnected;

    private volatile State state = State.CONNECTING;
    private volatile long stateSince = System.currentTimeMillis();
    private volatile String lastError;
    private volatile MqttClients.Transport transport;
    /** receive time of the last connect with a kept session, 0 without */
    private volatile long sessionResumedAt;
    /** values of queued messages stored at their receive time (no own time stamp), since the last resumed session */
    private final AtomicLong queuedAtReceiveTime = new AtomicLong();
    /** messages received this long after a connect with kept session count as queued by the broker */
    static final long QUEUED_WINDOW_MILLIS = 3000;

    public MqttConnection(long sourceId, MqttSettings settings, int bufferCapacity) {
        this.sourceId = sourceId;
        this.settings = settings;
        this.fingerprint = settings.fingerprint();
        this.bufferCapacity = bufferCapacity;
    }

    public long sourceId() {
        return sourceId;
    }

    public MqttSettings settings() {
        return settings;
    }

    public String fingerprint() {
        return fingerprint;
    }

    /**
     * Sets the routes and opens the connection (persistent session). A failing first connect is retried by the client
     * (automatic reconnect); the state shows it.
     */
    public void start(Collection<ChannelSettings> channels) {
        updateChannels(channels);
        String clientId = settings.clientIdFor(sourceId);
        try {
            transport = MqttClients.create(settings, clientId, true, this::onMessage, new MqttClients.Listener() {
                @Override
                public void connected(boolean sessionPresent) {
                    onConnected(sessionPresent);
                }

                @Override
                public void disconnected(Throwable cause) {
                    onDisconnected(cause);
                }
            });
        } catch (Exception e) {
            setState(State.DISCONNECTED, message(e));
            logger.error("MQTT source {}: client could not be created: {}", sourceId, message(e));
            return;
        }
        logger.info("MQTT source {}: connecting to {} as {} ({})", sourceId, settings.address(), clientId, settings.version);
        transport.connect(false, SESSION_EXPIRY_SECONDS).whenComplete((present, e) -> {
            if (e != null) {
                logger.warn("MQTT source {}: connect failed: {}", sourceId, message(e));
                setState(State.DISCONNECTED, message(e) + versionHint(settings, e));
            }
        });
    }

    /** the routes of the channels; buffers of channels that are gone are dropped, subscriptions are synchronised */
    public void updateChannels(Collection<ChannelSettings> channels) {
        List<ChannelSettings> list = new ArrayList<>();
        Set<String> filters = new TreeSet<>();
        Set<Long> ids = new HashSet<>();
        for (ChannelSettings c : channels) {
            if (c.problem() != null) continue;
            list.add(c);
            ids.add(c.id);
            filters.addAll(c.filters());
        }
        routes = Collections.unmodifiableList(list);
        buffers.keySet().retainAll(ids);
        intervals.keySet().retainAll(ids);
        synchronized (lock) {
            desired = TopicFilter.reduce(filters);
        }
        SYNC.execute(this::sync);
    }

    /** the subscriptions this connection aims for, joined: changes when the channel topics change */
    public String subscriptionFingerprint() {
        synchronized (lock) {
            return String.join("\n", desired);
        }
    }

    /** the filters subscribed in the current session (for tests and logging) */
    Set<String> subscribedFilters() {
        synchronized (lock) {
            return new TreeSet<>(subscribed);
        }
    }

    /** subscribes what is missing and unsubscribes what is no longer needed (when connected) */
    void sync() {
        MqttClients.Transport t = transport;
        if (t == null || state != State.CONNECTED) return;
        List<String> add = new ArrayList<>();
        List<String> remove = new ArrayList<>();
        synchronized (lock) {
            for (String f : desired) if (!subscribed.contains(f) && !inFlight.contains(f)) add.add(f);
            for (String f : subscribed) if (!desired.contains(f) && !inFlight.contains(f)) remove.add(f);
            inFlight.addAll(add);
            inFlight.addAll(remove);
        }
        if (!add.isEmpty()) {
            logger.info("MQTT source {}: subscribe {}", sourceId, add);
            t.subscribe(add, 1).whenComplete((v, e) -> {
                synchronized (lock) {
                    inFlight.removeAll(add);
                    if (e == null) subscribed.addAll(add);
                }
                if (e != null) {
                    lastError = "Subscription failed: " + message(e);
                    logger.error("MQTT source {}: subscription of {} failed: {}", sourceId, add, message(e));
                }
            });
        }
        if (!remove.isEmpty()) {
            logger.info("MQTT source {}: unsubscribe {}", sourceId, remove);
            t.unsubscribe(remove).whenComplete((v, e) -> {
                synchronized (lock) {
                    inFlight.removeAll(remove);
                    if (e == null) remove.forEach(subscribed::remove);
                }
                if (e != null) logger.warn("MQTT source {}: unsubscribe of {} failed: {}", sourceId, remove, message(e));
            });
        }
    }

    private void onConnected(boolean sessionPresent) {
        synchronized (lock) {
            /* without session the broker has no subscriptions; after a restart of the collector we do not know them */
            if (!sessionPresent || !everConnected) subscribed.clear();
            inFlight.clear();
            everConnected = true;
        }
        sessionResumedAt = sessionPresent ? System.currentTimeMillis() : 0;
        queuedAtReceiveTime.set(0);
        logger.info("MQTT source {}: connected to {} (session present: {})", sourceId, settings.address(), sessionPresent);
        setState(State.CONNECTED, null);
        SYNC.execute(this::sync);
    }

    private void onDisconnected(Throwable cause) {
        if (state == State.CLOSED) return;
        String error = cause != null ? message(cause) + versionHint(settings, cause) : "connection lost";
        logger.warn("MQTT source {}: disconnected from {}: {}", sourceId, settings.address(), error);
        setState(State.DISCONNECTED, error);
    }

    /** a message of the broker: to the buffer of every channel whose filter matches */
    void onMessage(String topic, byte[] payload, boolean retained) {
        long now = System.currentTimeMillis();
        Map<Long, String> messageAliases = null;
        Sparkplug.Topic sp = Sparkplug.topic(topic);
        if (sp != null) {
            if (sp.isBirth()) {
                try {
                    aliases.put(sp.aliasKey(), Sparkplug.aliases(Sparkplug.decode(payload)));
                } catch (IOException e) {
                    logger.debug("MQTT source {}: birth on {} could not be decoded", sourceId, topic);
                }
            }
            messageAliases = aliases.get(sp.aliasKey());
        }
        long resumed = sessionResumedAt;
        boolean queued = !retained && resumed > 0 && now - resumed <= QUEUED_WINDOW_MILLIS;
        MqttMessage message = new MqttMessage(topic, payload, now, retained, messageAliases, queued);
        boolean matched = false;
        for (ChannelSettings channel : routes) {
            if (!channel.accepts(topic)) continue;
            matched = true;
            if (buffers.computeIfAbsent(channel.id, k -> new ChannelBuffer(bufferCapacity)).add(message)) {
                logger.debug("MQTT source {}: buffer of channel {} full, oldest message dropped", sourceId, channel.id);
            }
        }
        if (!matched) unmatched.incrementAndGet();
    }

    private void setState(State newState, String error) {
        synchronized (lock) {
            if (state == State.CLOSED) return;
            if (state != newState) {
                state = newState;
                stateSince = System.currentTimeMillis();
            }
            if (error != null) lastError = error;
            lock.notifyAll();
        }
    }

    /** waits until connected, at most the time given; true if connected */
    public boolean awaitConnected(long millis) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        synchronized (lock) {
            while (state != State.CONNECTED && state != State.CLOSED) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                lock.wait(left);
            }
            return state == State.CONNECTED;
        }
    }

    /**
     * Takes over the buffered messages, minimum interval states and Sparkplug aliases of the connection this one
     * replaces (settings changed): the broker acknowledged these messages already and will not send them again.
     */
    public void adopt(MqttConnection old) {
        int count = 0;
        for (Map.Entry<Long, ChannelBuffer> e : old.buffers.entrySet()) {
            List<MqttMessage> messages = e.getValue().drain();
            count += messages.size();
            requeue(e.getKey(), messages);
        }
        intervals.putAll(old.intervals);
        aliases.putAll(old.aliases);
        if (count > 0) logger.info("MQTT source {}: {} buffered messages taken over from the old connection", sourceId, count);
    }

    /** all buffered messages per channel (the buffers are emptied) */
    public Map<Long, List<MqttMessage>> drainAll() {
        Map<Long, List<MqttMessage>> all = new LinkedHashMap<>();
        for (Map.Entry<Long, ChannelBuffer> e : buffers.entrySet()) {
            List<MqttMessage> messages = e.getValue().drain();
            if (!messages.isEmpty()) all.put(e.getKey(), messages);
        }
        return all;
    }

    /** puts messages kept from an earlier process back into the buffers, before the newer ones */
    public void restore(Map<Long, List<MqttMessage>> messages) {
        int count = 0;
        for (Map.Entry<Long, List<MqttMessage>> e : messages.entrySet()) {
            count += e.getValue().size();
            requeue(e.getKey(), e.getValue());
        }
        if (count > 0) logger.info("MQTT source {}: {} messages of the last run of the collector taken back", sourceId, count);
    }

    /** the messages of the channel since the last call, oldest first */
    public List<MqttMessage> drain(long channelId) {
        ChannelBuffer buffer = buffers.get(channelId);
        return buffer != null ? buffer.drain() : Collections.emptyList();
    }

    /** puts messages back after a failed import */
    public void requeue(long channelId, List<MqttMessage> messages) {
        if (messages.isEmpty()) return;
        buffers.computeIfAbsent(channelId, k -> new ChannelBuffer(bufferCapacity)).requeue(messages);
    }

    /** the number of messages of the channel dropped because its buffer was full, since the last call */
    public long takeDropped(long channelId) {
        ChannelBuffer buffer = buffers.get(channelId);
        return buffer != null ? buffer.takeDropped() : 0;
    }

    /** messages that matched no channel since the last call */
    public long takeUnmatched() {
        return unmatched.getAndSet(0);
    }

    /** the minimum interval filter of the channel (kept between runs); null without minimum interval */
    public IntervalFilter intervalFilter(ChannelSettings channel, DateTimeZone zone) {
        if (channel.minimumInterval <= 0) {
            intervals.remove(channel.id);
            return null;
        }
        return intervals.compute(channel.id, (id, f) -> f != null && f.intervalSeconds() == channel.minimumInterval
                && f.zone().equals(zone) ? f : new IntervalFilter(channel.minimumInterval, zone));
    }

    public State state() {
        return state;
    }

    public long stateSince() {
        return stateSince;
    }

    public String lastError() {
        return lastError;
    }

    /** {@code CONNECTED since <time>}, {@code DISCONNECTED since <time>: <error>}, … */
    public String statusText(DateTimeZone zone) {
        State s = state;
        String text = s + " since " + new DateTime(stateSince, zone);
        if (s != State.CONNECTED && lastError != null) text += ": " + lastError;
        long queued = queuedAtReceiveTime.get();
        if (queued > 0) {
            text += "; " + queued + (queued == 1 ? " value" : " values") + " delivered late by the broker after the reconnect at "
                    + new DateTime(sessionResumedAt, zone) + " have no time stamp of their own and were stored at the receive time";
        }
        return text;
    }

    /** counts values of queued messages that were stored at their receive time */
    public void addQueuedAtReceiveTime(long count) {
        if (count > 0) queuedAtReceiveTime.addAndGet(count);
    }

    @Override
    public void close() {
        MqttClients.Transport t;
        synchronized (lock) {
            if (state == State.CLOSED) return;
            state = State.CLOSED;
            stateSince = System.currentTimeMillis();
            t = transport;
            lock.notifyAll();
        }
        if (t != null) {
            try {
                t.disconnect().get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                logger.debug("MQTT source {}: disconnect: {}", sourceId, message(e));
            }
        }
        logger.info("MQTT source {}: connection closed", sourceId);
    }

    /**
     * A hint for brokers that only speak MQTT 3.1.1 (they answer an MQTT 5 connect with an invalid CONNACK or close the
     * connection): empty if it does not apply.
     */
    static String versionHint(MqttSettings settings, Throwable e) {
        if (settings.version != MqttSettings.Version.V5) return "";
        String m = message(e);
        return m.contains("CONNACK") || m.contains("protocol version") || m.contains("UNSUPPORTED_PROTOCOL_VERSION")
                ? " (the broker may only support MQTT 3.1.1: set \"MQTT Version\" to 3.1.1)" : "";
    }

    /** a short message of an exception without causes' stack, unwrapped from completion exceptions */
    static String message(Throwable e) {
        Throwable t = e;
        while ((t instanceof java.util.concurrent.CompletionException || t instanceof java.util.concurrent.ExecutionException)
                && t.getCause() != null) {
            t = t.getCause();
        }
        String m = t.getMessage();
        String text = t.getClass().getSimpleName() + (m != null && !m.isEmpty() ? ": " + m.split("\n")[0].trim() : "");
        return text.length() > 300 ? text.substring(0, 300) : text;
    }
}
