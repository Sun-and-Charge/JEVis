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
import org.joda.time.DateTimeZone;

import java.util.*;

/**
 * One run of an MQTT source, independent of JEVis: drains the buffers of the channels, parses the messages, applies
 * the minimum interval and hands the values to a sink (the JEVis import in the driver).
 */
public final class MqttRun {

    private static final Logger logger = LogManager.getLogger(MqttRun.class);

    private MqttRun() {
    }

    /** writes the values of a channel; false if the import failed (the messages are then kept for the next run) */
    public interface Sink {
        boolean accept(ChannelSettings channel, List<ParsedValue> values) throws Exception;
    }

    /** what a run did */
    public static final class Report {
        public int imported;
        public int unreadable;
        /** values of messages the broker kept during a disconnect, without own time stamp: stored at receive time */
        public int queuedAtReceiveTime;
        public long dropped;
        public int failedImports;
        /** the first problem per channel, in channel order */
        public final Map<String, String> problems = new LinkedHashMap<>();

        public boolean hasProblems() {
            return unreadable > 0 || dropped > 0 || failedImports > 0 || !problems.isEmpty();
        }

        /** a short text for "Last Run" (no payloads beyond a short quote, no secrets) */
        public String summary() {
            List<String> parts = new ArrayList<>();
            if (unreadable > 0) parts.add(unreadable + (unreadable == 1 ? " message" : " messages") + " could not be read");
            if (dropped > 0) parts.add(dropped + (dropped == 1 ? " message" : " messages") + " dropped (buffer full)");
            if (failedImports > 0) parts.add(failedImports + (failedImports == 1 ? " import" : " imports") + " failed");
            StringBuilder text = new StringBuilder(String.join(", ", parts));
            if (!problems.isEmpty()) {
                Map.Entry<String, String> first = problems.entrySet().iterator().next();
                if (text.length() > 0) text.append(", e.g. ");
                text.append(first.getKey()).append(": ").append(first.getValue());
                if (problems.size() > 1) text.append(" (+").append(problems.size() - 1).append(" more channels)");
            }
            return text.toString();
        }
    }

    /**
     * Processes the buffered messages of all channels.
     *
     * @param now epoch ms, the end of the running minimum intervals is compared with it
     */
    public static Report process(MqttConnection connection, Collection<ChannelSettings> channels, DateTimeZone zone, Sink sink, long now) {
        Report report = new Report();
        for (ChannelSettings channel : channels) {
            String label = channel.name + " (" + channel.id + ")";
            String problem = channel.problem();
            if (problem == null && channel.target == null) problem = "no target";
            if (problem != null) {
                report.problems.put(label, problem);
                /* nothing can be imported: do not let the buffer grow */
                connection.drain(channel.id);
                connection.takeDropped(channel.id);
                continue;
            }
            List<MqttMessage> messages = connection.drain(channel.id);
            long dropped = connection.takeDropped(channel.id);
            report.dropped += dropped;
            if (dropped > 0) logger.warn("MQTT {}: {} messages dropped, the buffer was full", label, dropped);
            List<ParsedValue> values = new ArrayList<>();
            for (MqttMessage message : messages) {
                try {
                    List<ParsedValue> parsed = PayloadParser.parse(message, channel, zone);
                    if (message.queued) for (ParsedValue v : parsed) if (v.atReceiveTime) report.queuedAtReceiveTime++;
                    values.addAll(parsed);
                } catch (PayloadParser.PayloadException e) {
                    report.unreadable++;
                    report.problems.putIfAbsent(label, e.getMessage() + " (topic " + message.topic + ")");
                    logger.warn("MQTT {}: message on {} not read: {}", label, message.topic, e.getMessage());
                }
            }
            IntervalFilter interval = connection.intervalFilter(channel, zone);
            IntervalFilter.State before = interval != null ? interval.snapshot() : null;
            if (interval != null) values = interval.apply(values, now);
            if (values.isEmpty()) {
                logger.debug("MQTT {}: {} messages, nothing to import", label, messages.size());
                continue;
            }
            boolean ok;
            try {
                ok = sink.accept(channel, values);
            } catch (Exception e) {
                ok = false;
                logger.error("MQTT {}: import failed", label, e);
            }
            if (ok) {
                report.imported += values.size();
                logger.info("MQTT {}: {} messages, {} values imported", label, messages.size(), values.size());
            } else {
                report.failedImports++;
                report.problems.putIfAbsent(label, "import into the target failed");
                /* the filter goes back to its state before, so the requeued messages are taken again next run */
                if (interval != null) interval.restore(before);
                connection.requeue(channel.id, messages);
            }
        }
        if (report.queuedAtReceiveTime > 0) {
            connection.addQueuedAtReceiveTime(report.queuedAtReceiveTime);
            logger.warn("MQTT source {}: {} values delivered late by the broker have no time stamp of their own, stored at the receive time",
                    connection.sourceId(), report.queuedAtReceiveTime);
        }
        long unmatched = connection.takeUnmatched();
        if (unmatched > 0) logger.debug("MQTT source {}: {} messages matched no channel", connection.sourceId(), unmatched);
        return report;
    }
}
