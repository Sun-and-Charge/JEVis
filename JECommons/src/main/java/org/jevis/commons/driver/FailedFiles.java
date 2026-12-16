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
package org.jevis.commons.driver;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.JEVisFileImp;
import org.joda.time.DateTime;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Files a parser could not read without errors: they are deleted from the source (FTP, sFTP, folder, e-mail) like
 * good files, but a copy is kept at the channel in the attribute {@value #ATTRIBUTE} with the errors as note, so
 * people can check them (web app: data source page, CC: attribute of the channel, JEStatus mail). Copies older than
 * {@value #KEEP_DAYS} days are removed. Temporary errors ({@link ParserReport#needsRetry()}) and parsers that failed
 * with an exception keep the files on the source, so they are read again.
 */
public final class FailedFiles {
    private static final Logger logger = LogManager.getLogger(FailedFiles.class);

    public static final String ATTRIBUTE = "Failed Files";
    public static final int KEEP_DAYS = 90;
    public static final int MAX_ERRORS = 20;
    /** the note travels in the upload URL: the error text is cut to this length */
    public static final int MAX_NOTE = 1500;
    static final String KEY_PREFIX = "Datei: ";

    private FailedFiles() {
    }

    /** a file of one run of a channel */
    public static final class Input {
        public final String name;
        public final byte[] bytes;

        public Input(String name, byte[] bytes) {
            this.name = name;
            this.bytes = bytes;
        }
    }

    /** what happens with the files of a run */
    public enum Action {
        /** all parsers read them without errors: delete (or move) as configured */
        DELETE,
        /** errors: keep a copy at the channel, then delete (or move) as configured */
        STORE_AND_DELETE,
        /** a parser failed or the errors are temporary: leave them on the source */
        KEEP
    }

    public static Action action(boolean parserFailed, List<ParserReport> reports) {
        if (parserFailed) return Action.KEEP;
        boolean errors = false;
        for (ParserReport report : reports) {
            if (report == null) continue;
            if (report.needsRetry()) return Action.KEEP;
            if (!report.errors().isEmpty()) errors = true;
        }
        return errors ? Action.STORE_AND_DELETE : Action.DELETE;
    }

    /** first line of the note: name, size and checksum (a file already kept is not kept twice) */
    public static String key(Input file) {
        return KEY_PREFIX + file.name + " · " + file.bytes.length + " Bytes · " + checksum(file.bytes);
    }

    /** the note of a kept file: key, number of files of the delivery and the errors of each parser */
    public static String note(Input file, int filesInRun, List<ParserReport> reports) {
        StringBuilder text = new StringBuilder(key(file));
        if (filesInRun > 1) text.append("\nTeil einer Lieferung mit ").append(filesInRun).append(" Dateien; die Fehler gelten für die Lieferung.");
        for (ParserReport report : reports) {
            if (report == null || report.errors().isEmpty()) continue;
            text.append("\n").append(report.summary(MAX_ERRORS));
        }
        return text.length() <= MAX_NOTE ? text.toString() : text.substring(0, MAX_NOTE - 1) + "…";
    }

    static String checksum(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 6; i++) hex.append(String.format("%02x", digest[i]));
            return hex.toString();
        } catch (Exception e) {
            return "-";
        }
    }

    /**
     * After the parsers of a channel ran: removes old copies, keeps copies of files with errors and says whether the
     * files may be deleted (or moved) from the source as configured. The files are read only when copies are needed.
     */
    public static boolean settle(JEVisObject channel, boolean parserFailed, List<ParserReport> reports,
                                 java.util.function.Supplier<List<Input>> files, DateTime now) {
        cleanup(channel, now);
        switch (action(parserFailed, reports)) {
            case DELETE:
                return true;
            case STORE_AND_DELETE: {
                List<Input> inputs = files.get();
                logger.warn("Channel {}:{}: parser errors, {} file(s) kept at the channel", channel.getID(), channel.getName(), inputs.size());
                return inputs.isEmpty() || store(channel, inputs, reports, now);
            }
            default:
                return false;
        }
    }

    /** removes the copies older than {@value #KEEP_DAYS} days (each run, also without new errors) */
    public static void cleanup(JEVisObject channel, DateTime now) {
        try {
            JEVisAttribute attribute = channel.getAttribute(ATTRIBUTE);
            if (attribute == null || !attribute.hasSample()) return;
            DateTime first = attribute.getTimestampOfFirstSample();
            DateTime limit = now.minusDays(KEEP_DAYS);
            if (first != null && first.isBefore(limit)) attribute.deleteSamplesBetween(new DateTime(1990, 1, 1, 0, 0), limit);
        } catch (Exception e) {
            logger.error("Could not remove old files with errors of channel {}:{}", channel.getID(), channel.getName(), e);
        }
    }

    /**
     * Keeps a copy of each file at the channel (a file kept in the last {@value #KEEP_DAYS} days with the same name,
     * size and checksum is not kept again). False if the channel has no
     * attribute {@value #ATTRIBUTE} or a copy could not be written: then the files must stay on the source.
     */
    public static boolean store(JEVisObject channel, List<Input> files, List<ParserReport> reports, DateTime now) {
        try {
            JEVisAttribute attribute = channel.getAttribute(ATTRIBUTE);
            if (attribute == null) {
                logger.warn("Channel {}:{} has no attribute {}, files with errors stay on the source", channel.getID(), channel.getName(), ATTRIBUTE);
                return false;
            }
            DateTime from = now.minusDays(KEEP_DAYS);
            Set<String> kept = new HashSet<>();
            List<JEVisSample> existing = attribute.hasSample() ? attribute.getSamples(from, now) : new ArrayList<>();
            for (JEVisSample sample : existing) {
                String note = sample.getNote();
                if (note != null) kept.add(note.split("\n", 2)[0]);
            }
            int i = 0;
            for (Input file : files) {
                if (kept.contains(key(file))) continue;
                /* one time stamp per file: samples of an attribute are unique by time stamp */
                JEVisSample sample = attribute.buildSample(now.plusMillis(i++), new JEVisFileImp(file.name, file.bytes), note(file, files.size(), reports));
                sample.commit();
            }
            return true;
        } catch (Exception e) {
            logger.error("Could not keep the files with errors of channel {}:{}", channel.getID(), channel.getName(), e);
            return false;
        }
    }
}
