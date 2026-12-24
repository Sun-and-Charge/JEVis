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
package org.jevis.mscons;

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * R08: which values of an MSCONS file are written. Every imported value carries the note
 * {@code MSCONS <creation time> [· Ersatzwert | · Vorschlagswert] [· STS <codes>]}; a later file replaces the values of
 * its period, an identical repeat and an older file arriving late change nothing.
 */
public final class MsconsCorrections {

    static final String PREFIX = "MSCONS ";
    static final String SEP = " · ";

    private MsconsCorrections() {
    }

    /** A stored sample of the target. */
    public static final class Stored {
        final double value;
        final String note;

        public Stored(double value, String note) {
            this.value = value;
            this.note = note;
        }
    }

    /** A value to write; {@code replace} if it replaces a stored one (dependent data is reset). */
    public static final class Write {
        public final DateTime ts;
        public final double value;
        public final String note;
        public final boolean replace;

        Write(DateTime ts, double value, String note, boolean replace) {
            this.ts = ts;
            this.value = value;
            this.note = note;
            this.replace = replace;
        }
    }

    /** Result of {@link #decide}: the writes and how many values were skipped as repeat or as older. */
    public static final class Decision {
        public final List<Write> writes = new ArrayList<>();
        public int repeated;
        public int older;
        public int replaced;
    }

    public static String note(DateTime created, MsconsSample sample) {
        StringBuilder sb = new StringBuilder(PREFIX).append(created == null ? "?" : created.withZone(DateTimeZone.UTC).toString("yyyy-MM-dd'T'HH:mm'Z'"));
        if ("67".equals(sample.getQualifier())) sb.append(SEP).append("Ersatzwert");
        else if ("201".equals(sample.getQualifier())) sb.append(SEP).append("Vorschlagswert");
        if (sample.getStatus() != null) sb.append(SEP).append("STS ").append(sample.getStatus());
        return sb.toString();
    }

    /** The creation time in an MSCONS note, null if the note is not one. */
    public static DateTime createdOf(String note) {
        if (note == null || !note.startsWith(PREFIX)) return null;
        String rest = note.substring(PREFIX.length());
        int sep = rest.indexOf(SEP);
        String time = sep >= 0 ? rest.substring(0, sep) : rest;
        try {
            return DateTime.parse(time.trim());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * @param samples the values of one data point in the file
     * @param created creation time of the file (message date, else UNB date)
     * @param useEnd  time stamp = interval end ("Date Time" END) instead of start
     * @param stored  stored samples of the target in the period, by time stamp (millis)
     */
    public static Decision decide(List<MsconsSample> samples, DateTime created, boolean useEnd, Map<Long, Stored> stored) {
        Decision d = new Decision();
        for (MsconsSample sample : samples) {
            DateTime ts = useEnd ? sample.getEnd() : sample.getStart();
            if (ts == null) continue;
            String note = note(created, sample);
            Stored old = stored.get(ts.getMillis());
            if (old == null) {
                d.writes.add(new Write(ts, sample.getQuantity(), note, false));
                continue;
            }
            DateTime oldCreated = createdOf(old.note);
            if (oldCreated != null && created != null && oldCreated.isAfter(created)) {
                d.older++;
                continue;
            }
            boolean sameValue = Math.abs(old.value - sample.getQuantity()) < 1e-9;
            if (sameValue && note.equals(old.note)) {
                d.repeated++;
                continue;
            }
            d.writes.add(new Write(ts, sample.getQuantity(), note, !sameValue));
            if (!sameValue) d.replaced++;
        }
        return d;
    }
}
