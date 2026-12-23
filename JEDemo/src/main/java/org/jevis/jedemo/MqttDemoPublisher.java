/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt3.Mqtt3BlockingClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5BlockingClient;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.joda.time.DateTime;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Sends the new values of the configured demo rows to the MQTT broker of "MQTT Publications" (see {@link MqttPlan})
 * and remembers the last value sent per row in "MQTT State". Only rows below the demo organisations are sent. With
 * dry run nothing is sent, the messages are logged.
 */
final class MqttDemoPublisher {

    static final String A_PUBLICATIONS = "MQTT Publications";
    static final String A_PASSWORD = "MQTT Password";
    static final String A_STATE = "MQTT State";

    /** without state the first run sends the values of the last hour */
    static final Duration FIRST_WINDOW = Duration.ofHours(1);

    private static final Logger logger = LogManager.getLogger(MqttDemoPublisher.class);

    /** the Sparkplug sequence number of this process */
    private static final int[] SEQ = {0};

    /** sends the messages; replaced in tests */
    interface Sender {
        void send(MqttPlan.Config config, String password, List<MqttPlan.Message> messages) throws Exception;
    }

    private final JEVisDataSource ds;
    private final boolean dryRun;
    private final Sender sender;

    MqttDemoPublisher(JEVisDataSource ds, boolean dryRun) {
        this(ds, dryRun, MqttDemoPublisher::sendHiveMq);
    }

    MqttDemoPublisher(JEVisDataSource ds, boolean dryRun, Sender sender) {
        this.ds = ds;
        this.dryRun = dryRun;
        this.sender = sender;
    }

    void run(JEVisObject service, Map<Long, String> allowed, Instant now) {
        try {
            List<String> problems = new ArrayList<>();
            MqttPlan.Config config = MqttPlan.parse(latest(service, A_PUBLICATIONS), problems);
            for (String p : problems) logger.error("'{}': {}", A_PUBLICATIONS, p);
            if (config == null || config.isEmpty()) return;

            Map<Long, Instant> state = MqttPlan.parseState(latest(service, A_STATE));
            Map<Long, Instant> newState = new TreeMap<>(state);
            Map<Long, List<MqttPlan.Value>> values = new HashMap<>();
            List<MqttPlan.Publication> publications = new ArrayList<>();
            for (MqttPlan.Publication p : config.publications) {
                if (!allowed.containsKey(p.row)) {
                    logger.error("MQTT: row {} is not below a demo organisation, not sent", p.row);
                    continue;
                }
                publications.add(p);
                if (values.containsKey(p.row)) continue;
                Instant from = state.getOrDefault(p.row, now.minus(FIRST_WINDOW));
                List<MqttPlan.Value> list = values(p.row, from, now);
                values.put(p.row, list);
                if (!list.isEmpty()) newState.put(p.row, list.get(list.size() - 1).ts);
            }
            /* a state (plain value, ON/OFF) is sent every run like a device reporting its state, also without a new value */
            for (MqttPlan.Publication p : publications) {
                if (p.format != MqttPlan.Format.PLAIN && p.format != MqttPlan.Format.TEXT) continue;
                if (!values.get(p.row).isEmpty() || usedWithHistory(publications, p.row)) continue;
                MqttPlan.Value latest = latestValue(p.row);
                if (latest != null) values.put(p.row, Collections.singletonList(latest));
            }
            List<MqttPlan.Message> messages = MqttPlan.messages(publications, values, ReplayPlanner.ZONE, SEQ);
            if (messages.isEmpty()) {
                logger.info("MQTT: no new values to send");
                return;
            }
            if (dryRun) {
                logger.info("[dry run] MQTT: would send {} messages to {}:{}", messages.size(), config.host, config.port);
                for (MqttPlan.Message m : messages) logger.info("[dry run]   {}", m);
                return;
            }
            sender.send(config, latest(service, A_PASSWORD), messages);
            logger.info("MQTT: {} messages sent to {}:{}", messages.size(), config.host, config.port);
            if (!newState.equals(state)) {
                service.getAttribute(A_STATE).buildSample(new DateTime(now.toEpochMilli()), MqttPlan.formatState(newState)).commit();
            }
        } catch (Exception e) {
            /* the next run sends the values again (state unchanged) */
            logger.error("MQTT: demo values not sent: {}", e.getMessage());
            logger.debug("MQTT", e);
        }
    }

    /** true if the row is also sent with all its values (JSON, Sparkplug): those must not be sent twice */
    private static boolean usedWithHistory(List<MqttPlan.Publication> publications, long row) {
        for (MqttPlan.Publication p : publications) {
            if (p.row == row && (p.format == MqttPlan.Format.JSON || p.format == MqttPlan.Format.SPARKPLUG_B)) return true;
        }
        return false;
    }

    private MqttPlan.Value latestValue(long rowId) throws Exception {
        JEVisObject row = ds.getObject(rowId);
        JEVisAttribute value = row != null ? row.getAttribute("Value") : null;
        JEVisSample s = value != null ? value.getLatestSample() : null;
        Double d = s != null ? s.getValueAsDouble() : null;
        return d != null && !d.isNaN() && !d.isInfinite() ? new MqttPlan.Value(Instant.ofEpochMilli(s.getTimestamp().getMillis()), d) : null;
    }

    /** the numeric values of the row's "Value" in (from, to], oldest first */
    private List<MqttPlan.Value> values(long rowId, Instant from, Instant to) throws Exception {
        List<MqttPlan.Value> list = new ArrayList<>();
        JEVisObject row = ds.getObject(rowId);
        JEVisAttribute value = row != null ? row.getAttribute("Value") : null;
        if (value == null) return list;
        for (JEVisSample s : value.getSamples(new DateTime(from.toEpochMilli() + 1), new DateTime(to.toEpochMilli()))) {
            Double d = s.getValueAsDouble();
            Instant ts = Instant.ofEpochMilli(s.getTimestamp().getMillis());
            if (d != null && !d.isNaN() && !d.isInfinite() && ts.isAfter(from) && !ts.isAfter(to)) list.add(new MqttPlan.Value(ts, d));
        }
        list.sort(Comparator.comparing(v -> v.ts));
        return list;
    }

    private static String latest(JEVisObject o, String attribute) throws Exception {
        JEVisAttribute a = o.getAttribute(attribute);
        if (a == null) return null;
        JEVisSample s = a.getLatestSample();
        return s != null ? s.getValueAsString() : null;
    }

    /** one connection per run, clean session, QoS 1 */
    static void sendHiveMq(MqttPlan.Config config, String password, List<MqttPlan.Message> messages) {
        String id = config.clientId != null && !config.clientId.trim().isEmpty() ? config.clientId.trim() : "jedemo";
        boolean v3 = config.version != null && config.version.trim().startsWith("3");
        byte[] pw = password != null && !password.isEmpty() ? password.getBytes(StandardCharsets.UTF_8) : null;
        String user = config.user != null && !config.user.trim().isEmpty() ? config.user.trim() : null;
        if (v3) {
            Mqtt3BlockingClient c = MqttClient.builder().useMqttVersion3().identifier(id)
                    .serverHost(config.host.trim()).serverPort(config.port).buildBlocking();
            if (user != null) c.connectWith().cleanSession(true).simpleAuth().username(user).password(pw != null ? pw : new byte[0]).applySimpleAuth().send();
            else c.connectWith().cleanSession(true).send();
            try {
                for (MqttPlan.Message m : messages) c.publishWith().topic(m.topic).qos(MqttQos.AT_LEAST_ONCE).payload(m.payload).send();
            } finally {
                c.disconnect();
            }
        } else {
            Mqtt5BlockingClient c = MqttClient.builder().useMqttVersion5().identifier(id)
                    .serverHost(config.host.trim()).serverPort(config.port).buildBlocking();
            if (user != null) {
                if (pw != null) c.connectWith().cleanStart(true).simpleAuth().username(user).password(pw).applySimpleAuth().send();
                else c.connectWith().cleanStart(true).simpleAuth().username(user).applySimpleAuth().send();
            } else {
                c.connectWith().cleanStart(true).send();
            }
            try {
                for (MqttPlan.Message m : messages) c.publishWith().topic(m.topic).qos(MqttQos.AT_LEAST_ONCE).payload(m.payload).send();
            } finally {
                c.disconnect();
            }
        }
    }
}
