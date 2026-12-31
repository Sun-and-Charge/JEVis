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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The demo "device" of tender point 14 (docs/WRITE-BACK.md section 9): it behaves like a small controller on the demo
 * MQTT broker. A value on {@code demo/musterwerk/steuerung/<name>/set} is checked like a controller would (limits,
 * step), and after a short delay the accepted value is published retained on {@code .../<name>/state}; invalid values
 * are ignored (the state stays) and logged. Without a retained state the initial value is published once.
 * <p>
 * No network here: messages come in through {@link #onMessage}, go out through {@link Out} after {@link Delay}
 * ({@link ControlDeviceRunner} connects it to the broker).
 */
final class ControlDevice {

    static final String PREFIX = "demo/musterwerk/steuerung";
    static final String SET = "set";
    static final String STATE = "state";
    static final String SET_FILTER = PREFIX + "/+/" + SET;
    static final String STATE_FILTER = PREFIX + "/+/" + STATE;
    /** a controller takes a moment before it reports the new value */
    static final long DELAY_MS = 1000;

    private static final Logger logger = LogManager.getLogger(ControlDevice.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    enum Kind {NUMBER, BOOLEAN}

    /** a value of the device */
    static final class Point {
        final String name;
        final Kind kind;
        final BigDecimal min;
        final BigDecimal max;
        final BigDecimal step;
        final String initial;

        Point(String name, Kind kind, String min, String max, String step, String initial) {
            this.name = name;
            this.kind = kind;
            this.min = min != null ? new BigDecimal(min) : null;
            this.max = max != null ? new BigDecimal(max) : null;
            this.step = step != null ? new BigDecimal(step) : null;
            this.initial = initial;
        }

        String setTopic() {
            return PREFIX + "/" + name + "/" + SET;
        }

        String stateTopic() {
            return PREFIX + "/" + name + "/" + STATE;
        }
    }

    static final Point HEATING = new Point("heizung-verwaltung-sollwert", Kind.NUMBER, "16", "24", "0.5", "21.0");
    static final Point VENTILATION = new Point("lueftung-halle-freigabe", Kind.BOOLEAN, null, null, null, "true");
    static final List<Point> POINTS = Collections.unmodifiableList(Arrays.asList(HEATING, VENTILATION));

    /** publishes a message (QoS 1) */
    interface Out {
        void publish(String topic, String payload, boolean retain);
    }

    /** runs a task later */
    interface Delay {
        void later(long millis, Runnable task);
    }

    /** the outcome of a check: the normalised value or the reason it was refused */
    static final class Check {
        final String value;
        final String problem;

        private Check(String value, String problem) {
            this.value = value;
            this.problem = problem;
        }

        static Check ok(String value) {
            return new Check(value, null);
        }

        static Check refused(String problem) {
            return new Check(null, problem);
        }

        boolean accepted() {
            return value != null;
        }
    }

    private final Out out;
    private final Delay delay;
    private final long delayMillis;
    /** the latest state per point name (retained messages of the broker and what this device published) */
    private final Map<String, String> states = new ConcurrentHashMap<>();

    ControlDevice(Out out, Delay delay, long delayMillis) {
        this.out = out;
        this.delay = delay;
        this.delayMillis = delayMillis;
    }

    /** the current state of a point, null if none is known */
    String state(String name) {
        return states.get(name);
    }

    /** a message from the broker (state or set topic) */
    void onMessage(String topic, String payload) {
        String stateOf = nameOf(topic, STATE);
        if (stateOf != null) {
            if (point(stateOf) != null && payload != null && !payload.trim().isEmpty()) states.put(stateOf, payload.trim());
            return;
        }
        String setOf = nameOf(topic, SET);
        if (setOf == null) return;
        Point p = point(setOf);
        if (p == null) {
            logger.warn("Control demo device: unknown point '{}' ({}), ignored", setOf, topic);
            return;
        }
        Check check = check(p, payload);
        if (!check.accepted()) {
            logger.warn("Control demo device: value '{}' for {} refused ({}), state stays {}", shorten(payload), p.name,
                    check.problem, states.getOrDefault(p.name, "unknown"));
            return;
        }
        logger.info("Control demo device: {} = {} accepted, state in {} ms", p.name, check.value, delayMillis);
        delay.later(delayMillis, () -> {
            states.put(p.name, check.value);
            out.publish(p.stateTopic(), check.value, true);
        });
    }

    /** publishes the initial value of every point without a known state (call after the retained states had time to arrive) */
    int publishInitialStates() {
        int n = 0;
        for (Point p : POINTS) {
            if (states.containsKey(p.name)) continue;
            states.put(p.name, p.initial);
            out.publish(p.stateTopic(), p.initial, true);
            logger.info("Control demo device: no state for {}, initial {} published", p.name, p.initial);
            n++;
        }
        return n;
    }

    static Point point(String name) {
        for (Point p : POINTS) if (p.name.equals(name)) return p;
        return null;
    }

    /** the point name of {@code demo/musterwerk/steuerung/<name>/<suffix>}, null for any other topic */
    static String nameOf(String topic, String suffix) {
        if (topic == null || !topic.startsWith(PREFIX + "/") || !topic.endsWith("/" + suffix)) return null;
        if (topic.length() < PREFIX.length() + suffix.length() + 2) return null;
        String middle = topic.substring(PREFIX.length() + 1, topic.length() - suffix.length() - 1);
        if (middle.isEmpty() || middle.contains("/") || middle.contains("+") || middle.contains("#")) return null;
        return middle;
    }

    /** checks a payload like the controller would: plain value or {@code {"value": …}} */
    static Check check(Point p, String payload) {
        String text = valueText(payload);
        if (text == null || text.isEmpty()) return Check.refused("empty value");
        if (p.kind == Kind.BOOLEAN) {
            switch (text.toLowerCase(Locale.ROOT)) {
                case "true":
                case "1":
                    return Check.ok("true");
                case "false":
                case "0":
                    return Check.ok("false");
                default:
                    return Check.refused("not true/false or 1/0");
            }
        }
        BigDecimal v;
        try {
            v = new BigDecimal(text);
        } catch (NumberFormatException e) {
            return Check.refused("not a number (decimal point '.')");
        }
        if (p.min != null && v.compareTo(p.min) < 0) return Check.refused("below the minimum " + p.min.toPlainString());
        if (p.max != null && v.compareTo(p.max) > 0) return Check.refused("above the maximum " + p.max.toPlainString());
        int scale = 1;
        if (p.step != null && p.step.signum() > 0) {
            BigDecimal base = p.min != null ? p.min : BigDecimal.ZERO;
            if (v.subtract(base).remainder(p.step).signum() != 0) return Check.refused("not a multiple of the step " + p.step.toPlainString());
            scale = Math.max(1, p.step.stripTrailingZeros().scale());
        }
        BigDecimal normalised = v.stripTrailingZeros();
        if (normalised.scale() < scale) normalised = normalised.setScale(scale, RoundingMode.UNNECESSARY);
        return Check.ok(normalised.toPlainString());
    }

    private static String valueText(String payload) {
        if (payload == null) return null;
        String text = payload.trim();
        if (text.startsWith("{")) {
            try {
                JsonNode value = MAPPER.readTree(text).get("value");
                return value != null && !value.isNull() && (value.isValueNode()) ? value.asText().trim() : null;
            } catch (Exception e) {
                return null;
            }
        }
        if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")) text = text.substring(1, text.length() - 1).trim();
        return text;
    }

    private static String shorten(String s) {
        if (s == null) return "";
        return s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }
}
