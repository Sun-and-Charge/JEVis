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
 * High tariff (HT) times of an electricity contract (R06), e.g. {@code Mo-Fr 06:00-22:00; Sa 07:00-13:00}, and high-load
 * time windows of a grid operator (R15), e.g. {@code Dez-Feb: Mo-Fr 11:00-13:00, 17:00-19:00; Mär-Nov: Mo-Fr 12:00-13:00}:
 * entries separated by {@code ;} or a line break, each with optional months and a colon ({@code Jan Feb Mär Apr Mai Jun
 * Jul Aug Sep Okt Nov Dez} or English names, ranges with {@code -} that may wrap over the year end, lists with
 * {@code ,}), days ({@code Mo Di Mi Do Fr Sa So} or {@code Mo Tu We Th Fr Sa Su}, ranges with {@code -}, lists with
 * {@code ,}) and one or more local time ranges separated by {@code ,} ({@code 24:00} for the end of the day). All other
 * times and the holidays of the site are outside (NT).
 */
public final class TariffTimes {
    public static final String DEFAULT = "Mo-Fr 06:00-22:00";
    private static final String RANGE = "\\d{1,2}:\\d{2}\\s*-\\s*\\d{1,2}:\\d{2}";
    private static final Pattern ENTRY = Pattern.compile("^\\s*(?:([A-Za-zÄÖÜäöü,\\- ]+?)\\s*:\\s*)?([A-Za-zÄÖÜäöü,\\- ]+?)\\s+(" + RANGE + "(?:\\s*,\\s*" + RANGE + ")*)\\s*$");
    private static final Pattern TIME_RANGE = Pattern.compile("(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})");
    private static final Map<String, Integer> DAYS = new HashMap<>();
    private static final Map<String, Integer> MONTHS = new HashMap<>();

    static {
        String[][] names = {{"mo"}, {"di", "tu"}, {"mi", "we"}, {"do", "th"}, {"fr"}, {"sa"}, {"so", "su"}};
        for (int i = 0; i < names.length; i++) {
            for (String name : names[i]) DAYS.put(name, i + 1);
        }
        String[][] months = {{"jan"}, {"feb"}, {"mär", "mar", "mrz"}, {"apr"}, {"mai", "may"}, {"jun"}, {"jul"}, {"aug"},
                {"sep"}, {"okt", "oct"}, {"nov"}, {"dez", "dec"}};
        for (int i = 0; i < months.length; i++) {
            for (String name : months[i]) MONTHS.put(name, i + 1);
        }
    }

    /**
     * one window: months (bit set 1..12), ISO day of week, minutes of the day [from, to)
     */
    private static final class Window {
        final int months;
        final int day;
        final int from;
        final int to;

        Window(int months, int day, int from, int to) {
            this.months = months;
            this.day = day;
            this.from = from;
            this.to = to;
        }
    }

    private final List<Window> windows;

    private TariffTimes(List<Window> windows) {
        this.windows = windows;
    }

    /**
     * @return the parsed times; {@code null} or blank text gives {@link #DEFAULT}
     * @throws IllegalArgumentException if the text cannot be read
     */
    public static TariffTimes parse(String text) {
        if (text == null || text.trim().isEmpty()) text = DEFAULT;
        List<Window> windows = new ArrayList<>();
        for (String entry : text.split("[;\\n]")) {
            if (entry.trim().isEmpty()) continue;
            Matcher m = ENTRY.matcher(entry);
            if (!m.matches()) throw new IllegalArgumentException("Invalid tariff times: " + entry.trim());
            int months = m.group(1) != null ? months(m.group(1)) : 0x1FFE;
            Set<Integer> days = days(m.group(2));
            Matcher r = TIME_RANGE.matcher(m.group(3));
            while (r.find()) {
                int from = minutes(r.group(1), r.group(2));
                int to = minutes(r.group(3), r.group(4));
                if (from >= to) throw new IllegalArgumentException("Invalid time range: " + r.group().trim());
                for (int day : days) windows.add(new Window(months, day, from, to));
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

    private static int months(String text) {
        int bits = 0;
        for (String part : text.split(",")) {
            String p = part.trim().toLowerCase(Locale.ROOT);
            if (p.isEmpty()) continue;
            String[] range = p.split("\\s*-\\s*");
            if (range.length > 2) throw new IllegalArgumentException("Invalid months: " + part);
            int first = month(range[0]);
            int last = range.length == 2 ? month(range[1]) : first;
            for (int mo = first; ; mo = mo % 12 + 1) {
                bits |= 1 << mo;
                if (mo == last) break;
            }
        }
        if (bits == 0) throw new IllegalArgumentException("No months: " + text);
        return bits;
    }

    private static int month(String name) {
        String key = name.trim();
        if (key.length() > 3) key = key.substring(0, 3);
        Integer month = MONTHS.get(key);
        if (month == null) throw new IllegalArgumentException("Unknown month: " + name);
        return month;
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
     * @param holiday holidays of the site (outside all day), may be {@code null}
     * @return true if the time is inside the windows (high tariff, high-load time window)
     */
    public boolean isHighTariff(LocalDateTime local, Predicate<java.time.LocalDate> holiday) {
        if (holiday != null && holiday.test(java.time.LocalDate.of(local.getYear(), local.getMonthOfYear(), local.getDayOfMonth()))) {
            return false;
        }
        int month = 1 << local.getMonthOfYear();
        int day = local.getDayOfWeek();
        int minute = local.getHourOfDay() * 60 + local.getMinuteOfHour();
        for (Window window : windows) {
            if ((window.months & month) != 0 && window.day == day && minute >= window.from && minute < window.to) return true;
        }
        return false;
    }
}
