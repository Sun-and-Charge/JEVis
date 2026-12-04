/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.trc;

import org.joda.time.LocalDateTime;

import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * High tariff (HT) times of an electricity contract (R06), e.g. {@code Mo-Fr 06:00-22:00; Sa 07:00-13:00}: entries
 * separated by {@code ;} or a line break, each with days ({@code Mo Di Mi Do Fr Sa So} or {@code Mo Tu We Th Fr Sa Su},
 * ranges with {@code -}, lists with {@code ,}) and a local time range ({@code 24:00} for the end of the day). All other
 * times and the holidays of the site are low tariff (NT).
 */
public final class TariffTimes {
    public static final String DEFAULT = "Mo-Fr 06:00-22:00";
    private static final Pattern ENTRY = Pattern.compile("^\\s*([A-Za-zÄÖÜäöü,\\- ]+?)\\s+(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})\\s*$");
    private static final Map<String, Integer> DAYS = new HashMap<>();

    static {
        String[][] names = {{"mo"}, {"di", "tu"}, {"mi", "we"}, {"do", "th"}, {"fr"}, {"sa"}, {"so", "su"}};
        for (int i = 0; i < names.length; i++) {
            for (String name : names[i]) DAYS.put(name, i + 1);
        }
    }

    /**
     * minutes of the day [from, to) per ISO day of week (1 = Monday)
     */
    private final Map<Integer, List<int[]>> windows;

    private TariffTimes(Map<Integer, List<int[]>> windows) {
        this.windows = windows;
    }

    /**
     * @return the parsed times; {@code null} or blank text gives {@link #DEFAULT}
     * @throws IllegalArgumentException if the text cannot be read
     */
    public static TariffTimes parse(String text) {
        if (text == null || text.trim().isEmpty()) text = DEFAULT;
        Map<Integer, List<int[]>> windows = new HashMap<>();
        for (String entry : text.split("[;\\n]")) {
            if (entry.trim().isEmpty()) continue;
            Matcher m = ENTRY.matcher(entry);
            if (!m.matches()) throw new IllegalArgumentException("Invalid tariff times: " + entry.trim());
            int from = minutes(m.group(2), m.group(3));
            int to = minutes(m.group(4), m.group(5));
            if (from >= to) throw new IllegalArgumentException("Invalid time range: " + entry.trim());
            for (int day : days(m.group(1))) {
                windows.computeIfAbsent(day, k -> new ArrayList<>()).add(new int[]{from, to});
            }
        }
        if (windows.isEmpty()) throw new IllegalArgumentException("No tariff times");
        return new TariffTimes(windows);
    }

    /**
     * @return {@link #parse} or, if the text cannot be read, {@code null}
     */
    public static TariffTimes tryParse(String text) {
        try {
            return parse(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static int minutes(String hours, String minutes) {
        int h = Integer.parseInt(hours);
        int m = Integer.parseInt(minutes);
        if (h > 24 || m > 59 || (h == 24 && m > 0)) throw new IllegalArgumentException("Invalid time " + hours + ":" + minutes);
        return h * 60 + m;
    }

    private static Set<Integer> days(String text) {
        Set<Integer> days = new TreeSet<>();
        for (String part : text.split(",")) {
            String p = part.trim().toLowerCase(Locale.ROOT);
            if (p.isEmpty()) continue;
            String[] range = p.split("\\s*-\\s*");
            if (range.length > 2) throw new IllegalArgumentException("Invalid days: " + part);
            int first = day(range[0]);
            int last = range.length == 2 ? day(range[1]) : first;
            if (last < first) throw new IllegalArgumentException("Invalid days: " + part);
            for (int d = first; d <= last; d++) days.add(d);
        }
        if (days.isEmpty()) throw new IllegalArgumentException("No days: " + text);
        return days;
    }

    private static int day(String name) {
        String key = name.trim();
        if (key.length() > 2) key = key.substring(0, 2);
        Integer day = DAYS.get(key);
        if (day == null) throw new IllegalArgumentException("Unknown day: " + name);
        return day;
    }

    /**
     * @param local   local time of the site
     * @param holiday holidays of the site (NT all day), may be {@code null}
     * @return true if the time is high tariff
     */
    public boolean isHighTariff(LocalDateTime local, Predicate<java.time.LocalDate> holiday) {
        if (holiday != null && holiday.test(java.time.LocalDate.of(local.getYear(), local.getMonthOfYear(), local.getDayOfMonth()))) {
            return false;
        }
        List<int[]> day = windows.get(local.getDayOfWeek());
        if (day == null) return false;
        int minute = local.getHourOfDay() * 60 + local.getMinuteOfHour();
        for (int[] window : day) {
            if (minute >= window[0] && minute < window[1]) return true;
        }
        return false;
    }
}
