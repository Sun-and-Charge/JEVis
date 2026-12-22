/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.dashboard.widget;

import javafx.scene.paint.Color;
import org.jevis.jeconfig.plugin.dashboard.config2.RankingNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure logic of the ranking widget (tender point 05), the same as the web app's {@code dashboard/ranking.ts}: value
 * per row divided by its divisor, sorted by {@code order}, entries without value at the end, top n, rank, bar share,
 * colours (low value = good colour) and the average of the shown values.
 */
public final class RankingModel {

    public enum State {OK, NO_DATA, NO_PERMISSION, ERROR, NO_DIVISOR}

    /** One row of the widget with its value over the interval and the divisor value read for it. */
    public static final class Input {
        final String key;
        final String name;
        final Double value;
        final String unit;
        final State state;
        final Color color;
        /** the value read for a row divisor (null = missing / not readable); fixed divisors come from the node */
        final Double divisorValue;
        final int decimals;

        public Input(String key, String name, Double value, String unit, State state, Color color, Double divisorValue, int decimals) {
            this.key = key;
            this.name = name;
            this.value = value;
            this.unit = unit != null ? unit : "";
            this.state = state != null ? state : State.NO_DATA;
            this.color = color != null ? color : Color.web("#00538a");
            this.divisorValue = divisorValue;
            this.decimals = decimals;
        }
    }

    /** One shown entry. */
    public static final class Entry {
        public final String key;
        public final String name;
        /** ratio or the value itself, null = shown as "–" */
        public final Double value;
        public final String unit;
        public final State state;
        public final int decimals;
        Integer rank;
        Color color;
        double share;

        Entry(String key, String name, Double value, String unit, State state, Color color, int decimals) {
            this.key = key;
            this.name = name;
            this.value = value;
            this.unit = unit;
            this.state = state;
            this.color = color;
            this.decimals = decimals;
        }

        public Integer getRank() {
            return rank;
        }

        public Color getColor() {
            return color;
        }

        /** bar length 0 … 1 of the largest shown value */
        public double getShare() {
            return share;
        }
    }

    /** The shown entries. */
    public static final class View {
        public final List<Entry> entries;
        /** entries left out by {@code top} */
        public final int more;
        /** mean of the shown values, null without values or when switched off */
        public final Double average;
        public final Double averageShare;
        /** common unit of the shown values, "" if they differ */
        public final String unit;

        View(List<Entry> entries, int more, Double average, Double averageShare, String unit) {
            this.entries = entries;
            this.more = more;
            this.average = average;
            this.averageShare = averageShare;
            this.unit = unit;
        }
    }

    private RankingModel() {
    }

    /** @return the colour of a stored CC colour ({@code 0xRRGGBBAA}) or a CSS colour, the fallback if invalid */
    public static Color color(String stored, String fallback) {
        try {
            if (stored != null && !stored.isEmpty()) return Color.web(stored);
        } catch (Exception ignored) {
        }
        return Color.web(fallback);
    }

    public static View view(RankingNode node, List<Input> inputs) {
        List<Entry> valued = new ArrayList<>();
        List<Entry> rest = new ArrayList<>();
        for (Input input : inputs) {
            RankingNode.Divisor divisor = node.divisorOf(input.key);
            State state = input.state;
            Double value = input.value != null && Double.isFinite(input.value) ? input.value : null;
            String unit = input.unit;
            if (state == State.OK && value != null && divisor != null && divisor.isUsed()) {
                Double div = divisor.getValue() != null ? divisor.getValue() : input.divisorValue;
                if (div == null || div == 0d || !Double.isFinite(div)) {
                    state = State.NO_DIVISOR;
                    value = null;
                } else {
                    value = value / div;
                }
                if (divisor.getUnit() != null && !divisor.getUnit().isEmpty()) {
                    unit = input.unit + "/" + divisor.getUnit();
                }
            }
            if (state != State.OK) value = null;
            Entry entry = new Entry(input.key, input.name, value, unit, state, input.color, input.decimals);
            if (value != null) valued.add(entry);
            else rest.add(entry);
        }

        boolean asc = "ASC".equals(node.getOrder());
        valued.sort((a, b) -> asc ? Double.compare(a.value, b.value) : Double.compare(b.value, a.value));
        for (int i = 0; i < valued.size(); i++) valued.get(i).rank = i + 1;

        Color good = color(node.getGoodColor(), RankingNode.DEFAULT_GOOD_COLOR);
        Color bad = color(node.getBadColor(), RankingNode.DEFAULT_BAD_COLOR);
        int n = valued.size();
        for (Entry e : valued) {
            if ("RANK".equals(node.getColorMode())) {
                int lowIndex = asc ? e.rank - 1 : n - e.rank;
                e.color = good.interpolate(bad, n > 1 ? lowIndex / (double) (n - 1) : 0d);
            } else if ("TARGET".equals(node.getColorMode()) && node.getTarget() != null) {
                e.color = e.value <= node.getTarget() ? good : bad;
            }
        }

        List<Entry> sorted = new ArrayList<>(valued);
        sorted.addAll(rest);
        List<Entry> shown = node.getTop() > 0 && sorted.size() > node.getTop() ? new ArrayList<>(sorted.subList(0, node.getTop())) : sorted;
        double max = 0d;
        double sum = 0d;
        int count = 0;
        Set<String> units = new LinkedHashSet<>();
        for (Entry e : shown) {
            if (e.value == null) continue;
            max = Math.max(max, Math.abs(e.value));
            sum += e.value;
            count++;
            units.add(e.unit);
        }
        for (Entry e : shown) {
            e.share = e.value != null && max > 0 ? Math.max(0d, e.value) / max : 0d;
        }
        Double average = node.isShowAverage() && count > 0 ? sum / count : null;
        Double averageShare = average != null && max > 0 ? Math.max(0d, average) / max : null;
        return new View(shown, sorted.size() - shown.size(), average, averageShare, units.size() == 1 ? units.iterator().next() : "");
    }

    /**
     * The keys of the rows as the server's reader assigns them ({@code <chartId>-<objectId>-<attribute>}, later
     * duplicates get "-2", "-3" …), in the stored order of the rows.
     *
     * @param rows chart id, object id and attribute of each row in stored order
     */
    public static List<String> rowKeys(List<long[]> rows, List<String> attributes) {
        Set<String> keys = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            String base = rows.get(i)[0] + "-" + rows.get(i)[1] + "-" + attributes.get(i);
            String key = base;
            int n = 2;
            while (!keys.add(key)) key = base + "-" + n++;
            result.add(key);
        }
        return result;
    }
}
