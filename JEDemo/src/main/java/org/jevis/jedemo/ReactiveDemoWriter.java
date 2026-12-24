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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.joda.time.DateTime;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Writes the reactive demo rows ({@link ReactiveDemo}) each cycle: for every value of the active row after the newest
 * value of the reactive row (on the first run: the last 366 days) one reactive value with the same time stamp. Counter
 * rows are turned into interval values first (difference to the previous reading, negative = 0).
 */
public final class ReactiveDemoWriter {

    public static final String A_REACTIVE_ROWS = "Reactive Rows";
    static final Duration BACKFILL = Duration.ofDays(366);

    private static final Logger logger = LogManager.getLogger(ReactiveDemoWriter.class);

    private final JEVisDataSource ds;
    private final boolean dryRun;

    ReactiveDemoWriter(JEVisDataSource ds, boolean dryRun) {
        this.ds = ds;
        this.dryRun = dryRun;
    }

    /**
     * @return the target rows of the service's mappings (the replay leaves them alone)
     */
    static Set<Long> targets(JEVisObject service) {
        Set<Long> targets = new HashSet<>();
        try {
            for (ReactiveDemo.Mapping m : ReactiveDemo.parse(DemoJob.latestString(service, A_REACTIVE_ROWS), new ArrayList<>())) {
                targets.add(m.target);
            }
        } catch (Exception e) {
            logger.debug("Could not read '{}'", A_REACTIVE_ROWS, e);
        }
        return targets;
    }

    void run(JEVisObject service, Map<Long, String> allowed, Instant now) {
        try {
            List<String> problems = new ArrayList<>();
            List<ReactiveDemo.Mapping> mappings = ReactiveDemo.parse(DemoJob.latestString(service, A_REACTIVE_ROWS), problems);
            for (String p : problems) logger.error("'{}': {}", A_REACTIVE_ROWS, p);
            for (ReactiveDemo.Mapping m : mappings) {
                if (!allowed.containsKey(m.source) || !allowed.containsKey(m.target)) {
                    logger.error("Reactive demo: rows {} -> {} are not below a demo organisation, nothing written", m.source, m.target);
                    continue;
                }
                write(m, now);
            }
        } catch (Exception e) {
            logger.error("Reactive demo: not written: {}", e.getMessage());
            logger.debug("Reactive demo", e);
        }
    }

    private void write(ReactiveDemo.Mapping m, Instant now) throws Exception {
        JEVisObject source = ds.getObject(m.source);
        JEVisObject target = ds.getObject(m.target);
        JEVisAttribute active = source != null ? source.getAttribute("Value") : null;
        JEVisAttribute reactive = target != null ? target.getAttribute("Value") : null;
        if (active == null || reactive == null) {
            logger.error("Reactive demo: row {} or {} not found", m.source, m.target);
            return;
        }
        JEVisSample newest = reactive.getLatestSample();
        Instant from = newest != null ? Instant.ofEpochMilli(newest.getTimestamp().getMillis()) : now.minus(BACKFILL);
        boolean counter = DemoJob.isCounter(source);
        /* one interval more for counters and for the interval length */
        List<JEVisSample> samples = active.getSamples(new DateTime(from.minus(Duration.ofDays(1)).toEpochMilli()),
                new DateTime(now.toEpochMilli()));
        List<Instant> ts = new ArrayList<>();
        List<Double> values = new ArrayList<>();
        for (JEVisSample s : samples) {
            Double d = s.getValueAsDouble();
            if (d == null || d.isNaN() || d.isInfinite()) continue;
            ts.add(Instant.ofEpochMilli(s.getTimestamp().getMillis()));
            values.add(d);
        }
        long step = medianStep(ts);
        if (step <= 0) return;
        List<JEVisSample> write = new ArrayList<>();
        int planned = 0;
        for (int i = 0; i < ts.size(); i++) {
            Instant t = ts.get(i);
            if (!t.isAfter(from) || t.isAfter(now)) continue;
            double energy;
            if (counter) {
                if (i == 0) continue;
                energy = Math.max(0d, values.get(i) - values.get(i - 1));
            } else {
                energy = values.get(i);
            }
            double value = ReactiveDemo.reactive(energy, t.minusMillis(step));
            planned++;
            if (!dryRun) write.add(reactive.buildSample(new DateTime(t.toEpochMilli()), value));
            if (write.size() >= DemoJob.WRITE_CHUNK) {
                reactive.addSamples(write);
                write = new ArrayList<>();
            }
        }
        if (!write.isEmpty()) reactive.addSamples(write);
        if (planned == 0) return;
        logger.info("Reactive demo: {} values {} for row {} from row {}", planned, dryRun ? "would be written" : "written",
                m.target, m.source);
    }

    static long medianStep(List<Instant> ts) {
        List<Long> gaps = new ArrayList<>();
        for (int i = 1; i < ts.size(); i++) {
            long gap = ts.get(i).toEpochMilli() - ts.get(i - 1).toEpochMilli();
            if (gap > 0) gaps.add(gap);
        }
        if (gaps.isEmpty()) return 0L;
        Collections.sort(gaps);
        return gaps.get(gaps.size() / 2);
    }
}
