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

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * R15 demo: a reactive energy row (kvarh per interval) derived from a replayed active energy row, so the load profile
 * figures show cos φ and a reactive energy excess. Pure parts; writing is in {@link ReactiveDemoWriter}.
 * <p>
 * cos φ by the start of the interval (site zone): November to February 0.89, March to October 0.93, each ±0.01 by a
 * fixed pattern; working days 06:00-09:00 (machines starting) 0.82. With a free share of 50 % (cos φ 0.894) this gives
 * a small excess in the winter months and none in summer.
 */
public final class ReactiveDemo {

    static final ZoneId ZONE = ReplayPlanner.ZONE;

    /** one derived row: active source row and reactive target row */
    static final class Mapping {
        final long source;
        final long target;

        Mapping(long source, long target) {
            this.source = source;
            this.target = target;
        }
    }

    private ReactiveDemo() {
    }

    /**
     * @param json {@code [{"source": <active row id>, "target": <reactive row id>}]}, empty or null = none
     */
    static List<Mapping> parse(String json, List<String> problems) {
        List<Mapping> list = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return list;
        try {
            JsonNode root = new ObjectMapper().readTree(json);
            if (root == null || !root.isArray()) {
                problems.add("no JSON array");
                return list;
            }
            for (JsonNode n : root) {
                long source = n.path("source").asLong(0);
                long target = n.path("target").asLong(0);
                if (source <= 0 || target <= 0 || source == target) {
                    problems.add("invalid entry " + n);
                    continue;
                }
                list.add(new Mapping(source, target));
            }
        } catch (Exception e) {
            problems.add(e.getMessage());
        }
        return list;
    }

    /**
     * @param start start of the interval
     * @return cos φ of the demo for the interval
     */
    static double cosPhi(Instant start) {
        LocalDateTime local = LocalDateTime.ofInstant(start, ZONE);
        int month = local.getMonthValue();
        boolean winter = month >= 11 || month <= 2;
        boolean workingDay = local.getDayOfWeek() != DayOfWeek.SATURDAY && local.getDayOfWeek() != DayOfWeek.SUNDAY;
        int hour = local.getHour();
        if (workingDay && hour >= 6 && hour < 9) return 0.82;
        long minute = start.getEpochSecond() / 60;
        double jitter = ((minute * 2654435761L) >>> 7) % 21 / 1000d - 0.01;
        return (winter ? 0.89 : 0.93) + jitter;
    }

    /**
     * @param active active energy of the interval
     * @param start  start of the interval
     * @return reactive energy of the interval (3 decimals), 0 for no or negative active energy
     */
    public static double reactive(double active, Instant start) {
        if (!(active > 0)) return 0d;
        double cos = cosPhi(start);
        double tan = Math.sqrt(1 - cos * cos) / cos;
        return Math.round(active * tan * 1000d) / 1000d;
    }
}
