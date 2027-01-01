/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.dataprocessing.merge;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.jevis.commons.utils.CommonMethods;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.joda.time.Period;
import org.joda.time.format.DateTimeFormat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Runs a Series Merge object in JEDataProcessor (R07, docs/CANONICAL-SERIES.md section 5): computes the merged values
 * and writes only what changed to the output Data row (the first Data child of the merge object). A change in the past
 * deletes the output's clean values and the dependent calculation outputs from there, so they are processed again.
 * Range: once a day (first run of a local day, or an empty output) everything from the definition's start; otherwise
 * from the start of the previous month or {@code now − wait time − 1 day}, whichever is earlier.
 */
public final class SeriesMergeJob {

    private static final Logger logger = LogManager.getLogger(SeriesMergeJob.class);
    static final String CLASS_DATA = "Data";
    static final String CLASS_CLEAN = "Clean Data";
    static final String CLASS_INVOICE = "Energy Invoice";
    static final String VALUE = "Value";
    /** without a definition start a full run goes back this far */
    static final int DEFAULT_HISTORY_DAYS = 730;

    private final JEVisDataSource ds;
    private final JEVisObject merge;

    public SeriesMergeJob(JEVisObject merge) throws Exception {
        this.merge = merge;
        this.ds = merge.getDataSource();
    }

    public static boolean isMerge(JEVisObject object) {
        try {
            return object != null && SeriesMergeDefinition.CLASS_NAME.equals(object.getJEVisClassName());
        } catch (Exception e) {
            return false;
        }
    }

    /** runs once; errors end up in the Status attribute */
    public void run() {
        DateTimeZone zone = CommonMethods.getTimeZone(merge);
        DateTime now = new DateTime(zone);
        String status;
        try {
            status = runChecked(now, zone);
        } catch (SeriesMergeDefinition.Invalid e) {
            status = "ERROR " + e.getMessage();
        } catch (Exception e) {
            logger.error("Series merge {}:{} failed", merge.getName(), merge.getID(), e);
            status = "ERROR " + e.getMessage();
        }
        writeStatus(now, status);
    }

    String runChecked(DateTime now, DateTimeZone zone) throws Exception {
        SeriesMergeDefinition def = SeriesMergeDefinition.parse(latestString(merge, SeriesMergeDefinition.ATTRIBUTE_DEFINITION));
        JEVisObject output = firstChild(merge, CLASS_DATA);
        if (output == null) throw new IllegalStateException("Output row missing");
        JEVisAttribute value = output.getAttribute(VALUE);
        long wait = waitHours() * 3_600_000L;

        boolean full = !value.hasSample() || !ranToday(now);
        DateTime from;
        if (full) {
            from = def.start != null ? def.start.toDateTimeAtStartOfDay(zone) : now.minusDays(DEFAULT_HISTORY_DAYS).withTimeAtStartOfDay();
        } else {
            DateTime month = now.minusMonths(1).withDayOfMonth(1).withTimeAtStartOfDay();
            DateTime waitStart = now.minus(wait).minusDays(1).withTimeAtStartOfDay();
            from = month.isBefore(waitStart) ? month : waitStart;
        }

        SeriesMergeRun.Computation c = SeriesMergeRun.compute(def, new JevisEnv(ds), zone, from, now, now.getMillis(), wait);

        /* write only the differences; a full run also removes values outside the new series (start or period changed) */
        DateTime first = full ? new DateTime(1990, 1, 1, 0, 0, zone) : c.periodStamps.isEmpty() ? now : c.periodStamps.get(0);
        java.util.TreeMap<Long, JEVisSample> existing = new java.util.TreeMap<>();
        for (JEVisSample s : value.getSamples(first, now)) existing.put(s.getTimestamp().getMillis(), s);
        java.util.Set<Long> kept = new java.util.HashSet<>();
        List<JEVisSample> write = new ArrayList<>();
        DateTime firstChange = null;
        for (SeriesMergeRun.Out o : c.values) {
            JEVisSample old = existing.get(o.ts.getMillis());
            if (old != null) kept.add(o.ts.getMillis());
            boolean same = old != null && Math.abs(old.getValueAsDouble() - o.value) < 1e-9 && Objects.equals(old.getNote(), o.note);
            if (same) continue;
            write.add(value.buildSample(o.ts, o.value, o.note));
            if (firstChange == null || o.ts.isBefore(firstChange)) firstChange = o.ts;
        }
        /* gone values, deleted as runs of neighbouring stored values (before writing) */
        Long runStart = null, runEnd = null;
        for (Long ts : existing.keySet()) {
            if (!kept.contains(ts)) {
                if (runStart == null) runStart = ts;
                runEnd = ts;
                continue;
            }
            if (runStart != null) firstChange = deleteRun(value, runStart, runEnd, zone, firstChange);
            runStart = null;
        }
        if (runStart != null) firstChange = deleteRun(value, runStart, runEnd, zone, firstChange);
        if (!write.isEmpty()) value.addSamples(write);
        if (firstChange != null) resetDerived(output, firstChange);

        /* gaps only between the first and the last value; the cells after the last value are "Daten bis" */
        int gaps = 0, provisional = 0, last = -1;
        for (int i = 0; i < c.periods.size(); i++) if (c.periods.get(i).value != null) last = i;
        boolean seen = false;
        for (int i = 0; i <= last; i++) {
            SeriesMerge.Result r = c.periods.get(i);
            if (r.value != null) seen = true;
            else if (seen) gaps++;
            if (r.value != null && r.provisional) provisional++;
        }
        StringBuilder status = new StringBuilder("OK ").append(DateTimeFormat.forPattern("dd.MM.yyyy HH:mm").print(now));
        status.append(" | ").append(full ? "vollständig" : "laufend").append(", ").append(write.size()).append(" Werte geschrieben");
        DateTime until = c.values.isEmpty() ? null : c.values.get(c.values.size() - 1).ts;
        if (until == null) {
            JEVisSample latest = value.getLatestSample();
            if (latest != null) until = latest.getTimestamp();
        }
        if (until != null) status.append(" | Daten bis ").append(DateTimeFormat.forPattern("dd.MM.yyyy HH:mm").print(until.withZone(zone)));
        if (gaps > 0) status.append(" | ").append(gaps).append(" Lücken");
        if (provisional > 0) status.append(" | ").append(provisional).append(" vorläufig");
        if (!c.warnings.isEmpty()) status.append(" | Warnungen: ").append(String.join("; ", c.warnings));
        return status.toString();
    }

    private static DateTime deleteRun(JEVisAttribute value, long from, long until, DateTimeZone zone, DateTime firstChange) throws Exception {
        value.deleteSamplesBetween(new DateTime(from, zone), new DateTime(until, zone));
        DateTime f = new DateTime(from, zone);
        return firstChange == null || f.isBefore(firstChange) ? f : firstChange;
    }

    /** deletes the output's clean values (and the calculation outputs depending on it) from the first change */
    private void resetDerived(JEVisObject output, DateTime from) {
        try {
            List<JEVisObject> cleans = output.getChildren(ds.getJEVisClass(CLASS_CLEAN), false);
            for (JEVisObject clean : cleans) {
                JEVisAttribute v = clean.getAttribute(VALUE);
                if (v != null && v.hasSample() && !v.getTimestampOfLastSample().isBefore(from)) {
                    v.deleteSamplesBetween(from, v.getTimestampOfLastSample());
                }
            }
            List<JEVisObject> chain = new ArrayList<>(cleans);
            chain.add(output);
            CommonMethods.cleanDependentObjects(chain, from);
        } catch (Exception e) {
            logger.error("Could not reset the rows derived from {}:{}", output.getName(), output.getID(), e);
        }
    }

    private boolean ranToday(DateTime now) {
        try {
            JEVisAttribute status = merge.getAttribute(SeriesMergeDefinition.ATTRIBUTE_STATUS);
            if (status == null || !status.hasSample()) return false;
            /* the web service writes PENDING after a change of the definition: compute everything again */
            String text = status.getLatestSample().getValueAsString();
            if (text != null && text.startsWith(SeriesMergeDefinition.STATUS_PENDING)) return false;
            return status.getLatestSample().getTimestamp().withZone(now.getZone()).toLocalDate().equals(now.toLocalDate());
        } catch (Exception e) {
            return false;
        }
    }

    private int waitHours() {
        try {
            JEVisAttribute a = merge.getAttribute(SeriesMergeDefinition.ATTRIBUTE_WAIT_TIME);
            if (a != null && a.hasSample()) return Math.max(0, a.getLatestSample().getValueAsLong().intValue());
        } catch (Exception ignored) {
            /* default */
        }
        return SeriesMergeDefinition.DEFAULT_WAIT_HOURS;
    }

    private void writeStatus(DateTime now, String status) {
        try {
            JEVisAttribute a = merge.getAttribute(SeriesMergeDefinition.ATTRIBUTE_STATUS);
            if (a != null) a.buildSample(now, status.length() > 2000 ? status.substring(0, 2000) : status).commit();
        } catch (Exception e) {
            logger.error("Could not write the status of {}:{}", merge.getName(), merge.getID(), e);
        }
    }

    static String latestString(JEVisObject object, String attribute) throws Exception {
        JEVisAttribute a = object.getAttribute(attribute);
        if (a == null || !a.hasSample()) return null;
        return a.getLatestSample().getValueAsString();
    }

    private JEVisObject firstChild(JEVisObject parent, String className) throws Exception {
        List<JEVisObject> children = parent.getChildren(ds.getJEVisClass(className), false);
        return children.isEmpty() ? null : children.get(0);
    }

    /**
     * The source labels (key → label) when the row is the output of a merged series or its clean row, else empty
     * (readable source marks in reports and the Control Center).
     */
    public static Map<String, String> labelsOf(JEVisObject row) {
        try {
            if (row == null) return Collections.emptyMap();
            JEVisObject parent = firstParent(row);
            if (parent != null && CLASS_CLEAN.equals(row.getJEVisClassName())) parent = firstParent(parent);
            if (!isMerge(parent)) return Collections.emptyMap();
            return SeriesMergeDefinition.parse(latestString(parent, SeriesMergeDefinition.ATTRIBUTE_DEFINITION)).labels();
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private static JEVisObject firstParent(JEVisObject object) throws Exception {
        List<JEVisObject> parents = object.getParents();
        return parents == null || parents.isEmpty() ? null : parents.get(0);
    }

    static String normalise(String meterPoint) {
        return meterPoint == null ? "" : meterPoint.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    /** sources read through the JEVis data source (with the service user's rights) */
    static final class JevisEnv implements SeriesMergeRun.Env {
        private final JEVisDataSource ds;

        JevisEnv(JEVisDataSource ds) {
            this.ds = ds;
        }

        @Override
        public SeriesMergeRun.RowData row(long id, DateTime from, DateTime to) throws Exception {
            JEVisObject row = ds.getObject(id);
            if (row == null) return null;
            JEVisAttribute value = row.getAttribute(VALUE);
            if (value == null) return null;
            Period period = CleanDataObject.getPeriodForDate(row, to);
            String unit = null;
            try {
                if (value.getDisplayUnit() != null) unit = value.getDisplayUnit().getLabel();
                if ((unit == null || unit.isEmpty()) && value.getInputUnit() != null) unit = value.getInputUnit().getLabel();
            } catch (Exception ignored) {
                /* no unit */
            }
            List<SeriesMergeRun.Sample> samples = new ArrayList<>();
            for (JEVisSample s : value.getSamples(from, to)) {
                try {
                    samples.add(new SeriesMergeRun.Sample(s.getTimestamp(), s.getValueAsDouble()));
                } catch (Exception ignored) {
                    /* not a number */
                }
            }
            return new SeriesMergeRun.RowData(period, unit, samples);
        }

        @Override
        public List<SeriesMergeRun.Invoice> invoices(long directory, String meterPoint) throws Exception {
            JEVisObject dir = ds.getObject(directory);
            if (dir == null) return Collections.emptyList();
            List<SeriesMergeRun.Invoice> result = new ArrayList<>();
            String wanted = normalise(meterPoint);
            List<JEVisObject> found = new ArrayList<>();
            collectInvoices(dir, found, 0);
            for (JEVisObject inv : found) {
                try {
                    if (!wanted.equals(normalise(latestString(inv, "Meter Point")))) continue;
                    String start = latestString(inv, "Period Start"), end = latestString(inv, "Period End"), cons = latestString(inv, "Consumption");
                    if (start == null || end == null || cons == null) continue;
                    String unit = null;
                    JEVisAttribute ca = inv.getAttribute("Consumption");
                    if (ca != null && ca.getDisplayUnit() != null) unit = ca.getDisplayUnit().getLabel();
                    result.add(new SeriesMergeRun.Invoice(LocalDate.parse(start.substring(0, 10)), LocalDate.parse(end.substring(0, 10)),
                            Double.parseDouble(cons.trim()), unit));
                } catch (Exception e) {
                    logger.debug("Skipping invoice {}", inv.getID(), e);
                }
            }
            return result;
        }

        private static void collectInvoices(JEVisObject parent, List<JEVisObject> found, int depth) throws Exception {
            if (depth > 6) return;
            for (JEVisObject child : parent.getChildren()) {
                if (CLASS_INVOICE.equals(child.getJEVisClassName())) found.add(child);
                else collectInvoices(child, found, depth + 1);
            }
        }
    }
}
