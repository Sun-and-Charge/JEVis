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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * R08 demo: writes the daily MSCONS files of {@link MsconsDemo} into a folder on the server (read there by a "Local
 * Folder Server" with an MSCONS parser). A day is written once the row has values up to its end; the last handled day
 * per row is kept in "MSCONS State", so a stopped service catches up (at most {@link MsconsDemo#MAX_DAYS_PER_RUN} days
 * per run). Files are written as ".part" and then renamed, so the collector never reads half a file.
 */
final class MsconsDemoWriter {

    static final String A_EXPORTS = "MSCONS Exports";
    static final String A_STATE = "MSCONS State";

    private static final Logger logger = LogManager.getLogger(MsconsDemoWriter.class);

    private final JEVisDataSource ds;
    private final boolean dryRun;

    MsconsDemoWriter(JEVisDataSource ds, boolean dryRun) {
        this.ds = ds;
        this.dryRun = dryRun;
    }

    void run(JEVisObject service, Map<Long, String> allowed, Instant now) {
        try {
            List<String> problems = new ArrayList<>();
            List<MsconsDemo.Export> exports = MsconsDemo.parse(latest(service, A_EXPORTS), problems);
            for (String p : problems) logger.error("'{}': {}", A_EXPORTS, p);
            if (exports.isEmpty()) return;
            Map<Long, LocalDate> state = MsconsDemo.parseState(latest(service, A_STATE));
            Map<Long, LocalDate> newState = new TreeMap<>(state);
            LocalDate today = now.atZone(MsconsDemo.ZONE).toLocalDate();
            for (MsconsDemo.Export export : exports) {
                if (!allowed.containsKey(export.row)) {
                    logger.error("MSCONS: row {} is not below a demo organisation, no files", export.row);
                    continue;
                }
                LocalDate last = export(export, state.get(export.row), today);
                if (last != null) newState.put(export.row, last);
            }
            if (newState.equals(state)) return;
            if (dryRun) {
                logger.info("[dry run] would store {}: {}", A_STATE, MsconsDemo.formatState(newState));
            } else {
                service.getAttribute(A_STATE).buildSample(new DateTime(now.toEpochMilli()), MsconsDemo.formatState(newState)).commit();
            }
        } catch (Exception e) {
            logger.error("MSCONS: demo files not written: {}", e.getMessage());
            logger.debug("MSCONS", e);
        }
    }

    /** @return the last day handled, null if none */
    private LocalDate export(MsconsDemo.Export export, LocalDate lastHandled, LocalDate today) throws Exception {
        JEVisObject row = ds.getObject(export.row);
        JEVisAttribute value = row != null ? row.getAttribute("Value") : null;
        if (value == null) {
            logger.error("MSCONS: row {} not found", export.row);
            return null;
        }
        JEVisSample newest = value.getLatestSample();
        if (newest == null) return null;
        Instant newestTs = Instant.ofEpochMilli(newest.getTimestamp().getMillis());
        boolean counter = DemoJob.isCounter(row);
        Path folder = Paths.get(export.folder);
        LocalDate handled = null;
        for (LocalDate day : MsconsDemo.days(lastHandled, export.firstDay, today)) {
            /* complete: the row has a value at the end of the day (counters need the reading at midnight) */
            Instant end = day.plusDays(1).atStartOfDay(MsconsDemo.ZONE).toInstant();
            Instant needed = counter ? end : end.minusSeconds(export.minutes * 60L);
            if (newestTs.isBefore(needed)) break;
            for (MsconsDemo.Delivery d : MsconsDemo.deliveries(day)) {
                List<MsconsDemo.Interval> intervals = MsconsDemo.intervals(values(value, d.day, export.minutes), d.day, export.minutes, counter);
                if (intervals.isEmpty()) {
                    logger.warn("MSCONS: row {} has no values on {}, no file", export.row, d.day);
                    continue;
                }
                String name = MsconsDemo.fileName(export, d);
                if (dryRun) {
                    logger.info("[dry run] MSCONS: would write {} ({}, {} values) to {}", name, d.kind, intervals.size(), folder);
                    continue;
                }
                write(folder, name, MsconsDemo.message(export, d, intervals));
                logger.info("MSCONS: {} written ({}, {} values)", name, d.kind, intervals.size());
            }
            if (MsconsDemo.deliveries(day).isEmpty()) logger.info("MSCONS: {} is not delivered (demo gap)", day);
            handled = day;
        }
        return handled;
    }

    /** the values of the day plus the first one of the next day (for counters) */
    private static List<MsconsDemo.Value> values(JEVisAttribute value, LocalDate day, int minutes) throws Exception {
        Instant from = day.atStartOfDay(MsconsDemo.ZONE).toInstant();
        Instant until = day.plusDays(1).atStartOfDay(MsconsDemo.ZONE).toInstant();
        List<MsconsDemo.Value> list = new ArrayList<>();
        for (JEVisSample s : value.getSamples(new DateTime(from.toEpochMilli()), new DateTime(until.toEpochMilli()))) {
            Double d = s.getValueAsDouble();
            if (d == null || d.isNaN() || d.isInfinite()) continue;
            list.add(new MsconsDemo.Value(Instant.ofEpochMilli(s.getTimestamp().getMillis()), d));
        }
        list.sort(Comparator.comparing(v -> v.ts));
        return list;
    }

    static void write(Path folder, String name, String text) throws IOException {
        Files.createDirectories(folder);
        Path part = folder.resolve(name + ".part");
        Files.write(part, text.getBytes(StandardCharsets.ISO_8859_1));
        Files.move(part, folder.resolve(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static String latest(JEVisObject o, String attribute) throws Exception {
        JEVisAttribute a = o.getAttribute(attribute);
        if (a == null) return null;
        JEVisSample s = a.getLatestSample();
        return s != null ? s.getValueAsString() : null;
    }
}
