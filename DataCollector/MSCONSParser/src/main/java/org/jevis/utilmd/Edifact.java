/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVis.
 * <p>
 * JEVis is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation in version 3.
 * <p>
 * JEVis is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with JEVis. If not, see
 * <http://www.gnu.org/licenses/>.
 */
package org.jevis.utilmd;

import java.util.ArrayList;
import java.util.List;

/**
 * R08: an EDIFACT interchange split into segments, elements and components with the separators of the UNA segment
 * (default {@code :+.? '}); the release character is removed from the values.
 */
public final class Edifact {

    /** one segment: tag and elements, each a list of components */
    public static final class Segment {
        public final String tag;
        public final List<List<String>> elements;

        Segment(String tag, List<List<String>> elements) {
            this.tag = tag;
            this.elements = elements;
        }

        /** component c of element e (1 = first element after the tag), "" when missing */
        public String get(int e, int c) {
            if (e < 1 || e > elements.size()) return "";
            List<String> components = elements.get(e - 1);
            return c < components.size() ? components.get(c) : "";
        }

        public String get(int e) {
            return get(e, 0);
        }

        @Override
        public String toString() {
            return tag + elements;
        }
    }

    private Edifact() {
    }

    /** the message type of the first UNH segment (e.g. "MSCONS", "UTILMD"), null when the text has none */
    public static String messageType(String text) {
        for (Segment s : parse(text)) {
            if ("UNH".equals(s.tag)) return s.get(2, 0).trim().isEmpty() ? null : s.get(2, 0).trim();
        }
        return null;
    }

    public static List<Segment> parse(String text) {
        char component = ':', element = '+', release = '?', terminator = '\'';
        String body = text.replace("\uFEFF", "");
        int start = body.indexOf("UNA");
        if (start >= 0 && start < 8 && body.length() >= start + 9) {
            component = body.charAt(start + 3);
            element = body.charAt(start + 4);
            release = body.charAt(start + 6);
            terminator = body.charAt(start + 8);
            body = body.substring(start + 9);
        }
        List<Segment> segments = new ArrayList<>();
        List<List<String>> elements = new ArrayList<>();
        List<String> components = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        boolean released = false;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (released) {
                value.append(c);
                released = false;
            } else if (c == release) {
                released = true;
            } else if (c == component) {
                components.add(value.toString());
                value.setLength(0);
            } else if (c == element) {
                components.add(value.toString());
                value.setLength(0);
                elements.add(components);
                components = new ArrayList<>();
            } else if (c == terminator) {
                components.add(value.toString());
                value.setLength(0);
                elements.add(components);
                components = new ArrayList<>();
                String tag = elements.get(0).get(0).trim();
                if (!tag.isEmpty()) segments.add(new Segment(tag, new ArrayList<>(elements.subList(1, elements.size()))));
                elements = new ArrayList<>();
            } else if (c != '\r' && c != '\n') {
                value.append(c);
            }
        }
        return segments;
    }
}
