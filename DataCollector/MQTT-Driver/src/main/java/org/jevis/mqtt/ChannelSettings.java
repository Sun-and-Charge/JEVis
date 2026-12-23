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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The settings of an MQTT Channel. Immutable.
 */
public final class ChannelSettings {

    public enum Format {
        PLAIN, JSON, SPARKPLUG_B;

        /** the format of the attribute value; empty or unknown = PLAIN */
        public static Format parse(String text) {
            if (text == null) return PLAIN;
            String t = text.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
            if (t.equals("JSON")) return JSON;
            if (t.startsWith("SPARKPLUG")) return SPARKPLUG_B;
            return PLAIN;
        }
    }

    public final long id;
    public final String name;
    public final String topic;
    public final Format format;
    public final String valuePath;
    public final String timestampPath;
    public final TextMapping textMapping;
    public final String textMappingSource;
    /** seconds, 0 = every value */
    public final long minimumInterval;
    public final String metric;
    /** the target string (e.g. {@code 123:Value}) */
    public final String target;
    /** the target attribute holds text (String Data) */
    public final boolean textTarget;
    private final List<String> filters;

    public ChannelSettings(long id, String name, String topic, Format format, String valuePath, String timestampPath,
                           String textMapping, long minimumInterval, String metric, String target, boolean textTarget) {
        this.id = id;
        this.name = name;
        this.topic = topic == null ? null : topic.trim();
        this.format = format == null ? Format.PLAIN : format;
        this.valuePath = blankToNull(valuePath);
        this.timestampPath = blankToNull(timestampPath);
        this.textMappingSource = blankToNull(textMapping);
        this.textMapping = TextMapping.parse(textMapping);
        this.minimumInterval = Math.max(0, minimumInterval);
        this.metric = blankToNull(metric);
        this.target = blankToNull(target);
        this.textTarget = textTarget;
        this.filters = filters(this.topic, this.format);
    }

    private static String blankToNull(String s) {
        return s == null || s.trim().isEmpty() ? null : s.trim();
    }

    /** the reason the channel can not be used, null if it can */
    public String problem() {
        String topicProblem = TopicFilter.problem(topic);
        if (topicProblem != null) return topicProblem;
        if (format == Format.SPARKPLUG_B && metric == null) return "Sparkplug Metric is empty";
        return null;
    }

    /** the topic filters to subscribe for this channel: the topic, for Sparkplug data topics also the birth topic */
    public List<String> filters() {
        return filters;
    }

    private static List<String> filters(String topic, Format format) {
        List<String> filters = new ArrayList<>();
        if (topic == null || !TopicFilter.isValid(topic)) return Collections.unmodifiableList(filters);
        filters.add(topic);
        if (format == Format.SPARKPLUG_B) {
            String birth = Sparkplug.birthFilter(topic);
            if (birth != null) filters.add(birth);
        }
        return Collections.unmodifiableList(filters);
    }

    /** whether a message on the topic goes to this channel */
    public boolean accepts(String messageTopic) {
        for (String filter : filters) {
            if (TopicFilter.matches(filter, messageTopic)) return true;
        }
        return false;
    }

    @Override
    public String toString() {
        return "MQTT Channel " + name + " (" + id + "): " + topic + " " + format
                + (valuePath != null ? " " + valuePath : "") + (metric != null ? " metric " + metric : "");
    }
}
