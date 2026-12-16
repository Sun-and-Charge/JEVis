/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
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
package org.jevis.commons.utils;

import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * The order of object lists: names compared like {@link AlphanumComparator} (numbers inside names by their value,
 * "Halle 2" before "Halle 10"), but without regard to upper/lower case and with umlauts next to their base letter
 * ("Ärger" next to "Anlage", not after "Z"). Lists of objects from several places are ordered by their path from the
 * organisation down (organisation, site, folders), each level compared this way, then by the name.
 * <p>
 * The web app uses the same rule ({@code JEWebApp/src/nav/order.ts}).
 */
public final class NaturalOrder {

    /** Names: case-insensitive, umlauts by their base letter, numbers by value; {@code null} and empty last. */
    public static final Comparator<String> NAMES = NaturalOrder::compare;

    private static final ThreadLocal<Collator> COLLATOR = ThreadLocal.withInitial(() -> {
        Collator collator = Collator.getInstance(Locale.GERMAN);
        collator.setStrength(Collator.SECONDARY);
        return collator;
    });

    private NaturalOrder() {
    }

    /** Compares two names; {@code null} and empty names come last. */
    public static int compare(String a, String b) {
        boolean noA = a == null || a.isEmpty();
        boolean noB = b == null || b.isEmpty();
        if (noA || noB) return noA == noB ? 0 : noA ? 1 : -1;
        Collator collator = COLLATOR.get();
        int i = 0, j = 0;
        int la = a.length(), lb = b.length();
        while (i < la && j < lb) {
            int ei = chunkEnd(a, i), ej = chunkEnd(b, j);
            boolean da = isDigit(a.charAt(i)), db = isDigit(b.charAt(j));
            int result;
            if (da && db) {
                result = compareNumbers(a.substring(i, ei), b.substring(j, ej));
            } else {
                result = collator.compare(a.substring(i, ei), b.substring(j, ej));
            }
            if (result != 0) return result;
            i = ei;
            j = ej;
        }
        if (i < la || j < lb) return i < la ? 1 : -1;
        /* equal for the user ("Halle" vs "halle", "01" vs "1"): keep a stable order */
        return a.compareTo(b);
    }

    /**
     * Compares two paths from the top down, level by level; a path that is the start of the other comes first (the
     * site itself before its folders). {@code null} counts as an empty path.
     */
    public static int comparePaths(List<String> a, List<String> b) {
        int na = a == null ? 0 : a.size();
        int nb = b == null ? 0 : b.size();
        for (int k = 0; k < Math.min(na, nb); k++) {
            int result = compare(a.get(k), b.get(k));
            if (result != 0) return result;
        }
        return Integer.compare(na, nb);
    }

    /**
     * Order as in the tree: path and name together compared level by level, so folders and entries of the same level
     * are ordered by name and the entries below an object follow right after it.
     */
    public static <T> Comparator<T> byPathAndName(Function<T, List<String>> path, Function<T, String> name) {
        return (x, y) -> comparePaths(withName(path.apply(x), name.apply(x)), withName(path.apply(y), name.apply(y)));
    }

    private static List<String> withName(List<String> path, String name) {
        List<String> levels = new java.util.ArrayList<>(path == null ? java.util.Collections.emptyList() : path);
        levels.add(name);
        return levels;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int chunkEnd(String s, int start) {
        boolean digit = isDigit(s.charAt(start));
        int end = start + 1;
        while (end < s.length() && isDigit(s.charAt(end)) == digit) end++;
        return end;
    }

    private static int compareNumbers(String x, String y) {
        String a = stripZeros(x), b = stripZeros(y);
        if (a.length() != b.length()) return Integer.compare(a.length(), b.length());
        return a.compareTo(b);
    }

    private static String stripZeros(String digits) {
        int k = 0;
        while (k < digits.length() - 1 && digits.charAt(k) == '0') k++;
        return digits.substring(k);
    }
}
