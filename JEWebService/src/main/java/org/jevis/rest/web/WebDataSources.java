/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.web;

import com.fasterxml.jackson.databind.JsonNode;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.datasource.ReadoutCheck;
import org.jevis.commons.driver.DataCollectorTypes;
import org.jevis.commons.driver.FailedFiles;
import org.jevis.commons.utils.JEVisDates;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.json.JsonType;
import org.jevis.commons.ws.json.JsonUnit;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;

import java.util.*;

/**
 * Stage E10.4 (docs/WEB-API.md "E10.4 data sources, channels and CSV import"): the data source overview with the
 * state of the last run, the target objects (channels and data points) of a source, the manual trigger, the sources
 * of a data row and the creation of a target object together with its data row, on the {@link WebObjects.Env} of the
 * object administration.
 */
final class WebDataSources {

    static final String CLASS_DATA_SOURCE = DataCollectorTypes.DataSource.NAME;
    static final String CLASS_CHANNEL = DataCollectorTypes.Channel.NAME;
    static final String CLASS_STRING_DATA = WebDataSettings.CLASS_STRING_DATA;
    static final String ATTRIBUTE_ENABLED = DataCollectorTypes.DataSource.ENABLE;
    static final String ATTRIBUTE_MANUAL_TRIGGER = DataCollectorTypes.DataSource.MANUAL_TRIGGER;
    static final String ATTRIBUTE_LAST_RUN = DataCollectorTypes.DataSource.LAST_RUN;
    static final String ATTRIBUTE_CYCLE_TIME = DataCollectorTypes.DataSource.CYCLE_TIME;
    static final String ATTRIBUTE_TIMEZONE = DataCollectorTypes.DataSource.TIMEZONE;
    static final String ATTRIBUTE_LATEST_REPORTED = "Latest reported";
    static final String ATTRIBUTE_LAST_READOUT = DataCollectorTypes.Channel.LAST_READOUT;
    /** the attributes holding the target of a channel or data point, in the order they are looked for */
    static final List<String> TARGET_ATTRIBUTES = ReadoutCheck.TARGET_ATTRIBUTES;
    /** classes whose form lists the sources ({@code sources}) */
    static final List<String> ROW_CLASSES = Collections.unmodifiableList(Arrays.asList(WebObjects.CLASS_DATA, CLASS_STRING_DATA));

    static final String CODE_NOT_A_DATA_SOURCE = "NOT_A_DATA_SOURCE";
    static final String CODE_NOT_A_TARGET_CLASS = "NOT_A_TARGET_CLASS";
    static final String STATE_OK = "OK";
    static final String STATE_ERROR = "ERROR";
    static final String STATE_IDLE = "IDLE";
    static final String LOG_TRIGGER = "admin-datasource-trigger";
    static final String LOG_TARGET_OBJECT = "admin-target-object";

    private WebDataSources() {
    }

    // ---------------------------------------------------------------- classes

    static boolean isDataSource(WebObjects.Ctx ctx, String cls) {
        return cls != null && ctx.isA(cls, CLASS_DATA_SOURCE);
    }

    static boolean isChannel(WebObjects.Ctx ctx, String cls) {
        return cls != null && ctx.isA(cls, CLASS_CHANNEL);
    }

    /** the target attribute of a class ("Target", "Target ID" or "Target Id"), null if it has none */
    static String targetAttribute(WebObjects.Ctx ctx, String cls) {
        if (cls == null) return null;
        for (String name : TARGET_ATTRIBUTES) {
            if (ctx.type(cls, name) != null) return name;
        }
        return null;
    }

    /** the nearest data source at or above the object (readable or not), null if none */
    static JsonObject dataSourceOf(WebObjects.Ctx ctx, long id) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            JsonObject object = ctx.env.object(current);
            if (object == null || WebObjects.deleted(object)) return null;
            if (isDataSource(ctx, object.getJevisClass())) return object;
            current = ctx.env.parent(current);
        }
        return null;
    }

    // ---------------------------------------------------------------- last run

    /** the state of a data source run from the note of its latest "Last Run" sample ({@code DataSource.finishCurrentRun}) */
    static final class RunState {
        final String state;
        final String message;
        final DateTime next;

        RunState(String state, String message, DateTime next) {
            this.state = state;
            this.message = message;
            this.next = next;
        }
    }

    /**
     * Parses {@code "OK | next: <ts>"}, {@code "ERROR[: <msg>] | next: <ts>"} and {@code "IDLE: <ts>"}; an unknown
     * note gives the state null, a time stamp that can not be parsed the next run null.
     */
    static RunState runState(String note) {
        if (note == null || note.trim().isEmpty()) return new RunState(null, null, null);
        String text = note.trim();
        String marker = " | next: ";
        int next = text.lastIndexOf(marker);
        String head = next >= 0 ? text.substring(0, next).trim() : text;
        String nextText = next >= 0 ? text.substring(next + marker.length()).trim() : null;
        if (head.startsWith(STATE_IDLE)) {
            String rest = head.substring(STATE_IDLE.length()).trim();
            if (rest.startsWith(":")) rest = rest.substring(1).trim();
            return new RunState(STATE_IDLE, null, lenientTime(nextText != null ? nextText : rest));
        }
        if (head.startsWith(STATE_ERROR)) {
            String rest = head.substring(STATE_ERROR.length()).trim();
            String message = rest.startsWith(":") ? rest.substring(1).trim() : null;
            return new RunState(STATE_ERROR, message == null || message.isEmpty() ? null : message, lenientTime(nextText));
        }
        if (head.startsWith(STATE_OK)) return new RunState(STATE_OK, null, lenientTime(nextText));
        return new RunState(null, null, lenientTime(nextText));
    }

    /** an ISO date-time (Joda {@code toString()}) or the JEVis default date format, null if neither */
    static DateTime lenientTime(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String value = text.trim();
        try {
            return new DateTime(value);
        } catch (Exception e) {
            /* next format */
        }
        try {
            return JEVisDates.parseDefaultDate(value);
        } catch (Exception e) {
            /* next format */
        }
        try {
            return new DateTime(value.replace(' ', 'T'));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The "Latest reported" of the JEStatus service (the limit of data sources without their own value), null if
     * there is no service or no value
     */
    static Long serviceHours(WebObjects.Env env) throws Exception {
        List<Long> ids = new ArrayList<>();
        for (JsonObject object : env.objects()) {
            if (ReadoutCheck.CLASS_SERVICE.equals(object.getJevisClass()) && !WebObjects.deleted(object)) ids.add(object.getId());
        }
        if (ids.isEmpty()) return null;
        Collections.sort(ids);
        Map<Long, String> values = env.latestValues(ids, ATTRIBUTE_LATEST_REPORTED);
        for (Long id : ids) {
            Long hours = ReadoutCheck.hours(values.get(id));
            if (hours != null) return hours;
        }
        return null;
    }

    private static Long longValue(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            try {
                return (long) Double.parseDouble(raw.trim());
            } catch (NumberFormatException e2) {
                return null;
            }
        }
    }

    private static String iso(DateTime time, WebObjects.Ctx ctx) {
        return time != null ? WebEdit.iso(time.getMillis(), ctx.zone) : null;
    }

    // ---------------------------------------------------------------- target objects of a source

    /** one target object below a data source */
    static final class TargetObject {
        final JsonObject object;
        final String attribute;
        final JsonObject channel;
        final List<String> path;

        TargetObject(JsonObject object, String attribute, JsonObject channel, List<String> path) {
            this.object = object;
            this.attribute = attribute;
            this.channel = channel;
            this.path = path;
        }
    }

    private static List<JsonObject> sortedChildren(WebObjects.Ctx ctx, long id) {
        List<JsonObject> children = WebObjects.readableChildren(ctx.env, id);
        children.sort(Comparator.comparing((JsonObject o) -> !ctx.isDirectory(o.getJevisClass()))
                .thenComparing(o -> WebObjects.localName(o, ctx.lang), NaturalOrder.NAMES)
                .thenComparing(JsonObject::getId));
        return children;
    }

    /** the readable target objects below the source in tree order, with their nearest channel (itself if a channel) */
    static List<TargetObject> targetObjects(WebObjects.Ctx ctx, JsonObject source) {
        ReadoutCheck.Tree<JsonObject> tree = new ReadoutCheck.Tree<JsonObject>() {
            @Override
            public long id(JsonObject object) {
                return object.getId();
            }

            @Override
            public List<JsonObject> children(JsonObject object) {
                return sortedChildren(ctx, object.getId());
            }

            @Override
            public boolean isDataSource(JsonObject object) {
                return WebDataSources.isDataSource(ctx, object.getJevisClass());
            }

            @Override
            public boolean isChannel(JsonObject object) {
                return WebDataSources.isChannel(ctx, object.getJevisClass());
            }

            @Override
            public String targetAttribute(JsonObject object) {
                return WebDataSources.targetAttribute(ctx, object.getJevisClass());
            }
        };
        List<TargetObject> result = new ArrayList<>();
        for (ReadoutCheck.Found<JsonObject> f : ReadoutCheck.targetObjects(tree, source, o -> WebObjects.localName(o, ctx.lang))) {
            result.add(new TargetObject(f.object, f.attribute, f.channel, f.path));
        }
        return result;
    }

    /**
     * the objects below the source that can hold new channels or data points: everything readable that is neither a
     * target object nor another data source (channel directories, file channels, parsers, data point directories),
     * in tree order with the names from the source to the object
     */
    static List<Map<String, Object>> containers(WebObjects.Ctx ctx, JsonObject source) {
        List<Map<String, Object>> result = new ArrayList<>();
        collectContainers(ctx, source.getId(), new ArrayList<>(), result, new HashSet<>());
        return result;
    }

    private static void collectContainers(WebObjects.Ctx ctx, long parent, List<String> path, List<Map<String, Object>> result,
                                          Set<Long> seen) {
        for (JsonObject child : sortedChildren(ctx, parent)) {
            if (!seen.add(child.getId())) continue;
            if (isDataSource(ctx, child.getJevisClass()) || targetAttribute(ctx, child.getJevisClass()) != null) continue;
            String name = WebObjects.localName(child, ctx.lang);
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("id", child.getId());
            c.put("name", name);
            c.put("className", child.getJevisClass());
            c.put("classLabel", ctx.classLabel(child.getJevisClass()));
            c.put("path", new ArrayList<>(path));
            result.add(c);
            List<String> below = new ArrayList<>(path);
            below.add(name);
            collectContainers(ctx, child.getId(), below, result, seen);
        }
    }

    /** the latest value per object of each attribute (one query per attribute) */
    private static Map<String, Map<Long, String>> latest(WebObjects.Env env, Collection<Long> ids, Collection<String> attributes) throws Exception {
        Map<String, Map<Long, String>> result = new HashMap<>();
        for (String attribute : attributes) {
            result.put(attribute, ids.isEmpty() ? new HashMap<>() : env.latestValues(ids, attribute));
        }
        return result;
    }

    // ---------------------------------------------------------------- overview and detail

    /** the data of one source for the overview and the detail */
    private static final class SourceInfo {
        JsonObject source;
        List<TargetObject> targets;
        /** all channels below the source (also those without target object, e.g. e-invoice channels) */
        List<JsonObject> channels;
        Map<String, Object> json;
    }

    /** the attribute with the files a parser could not read ({@link FailedFiles}) */
    static final String ATTRIBUTE_FAILED_FILES = FailedFiles.ATTRIBUTE;
    /** kept files at most listed per channel on the detail page */
    static final int MAX_FAILED_FILES = 50;

    /**
     * The kept files of the channels, newest first: channel, time stamp (for the download), file name and the parser
     * errors (note of the sample)
     */
    private static List<Map<String, Object>> failedFiles(WebObjects.Ctx ctx, List<JsonObject> channels, Map<Long, long[]> ranges) throws Exception {
        List<Map<String, Object>> result = new ArrayList<>();
        for (JsonObject channel : channels) {
            if (!ranges.containsKey(channel.getId())) continue;
            List<JsonSample> samples = ctx.env.latestSamples(channel.getId(), ATTRIBUTE_FAILED_FILES, MAX_FAILED_FILES);
            if (samples == null) continue;
            for (JsonSample sample : samples) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("channel", ref(ctx, channel));
                f.put("ts", WebObjects.isoTs(sample.getTs(), ctx.zone));
                f.put("name", sample.getValue());
                String note = sample.getNote();
                /* the first line is the key (name, size, checksum); the rest are the errors */
                int cut = note != null ? note.indexOf('\n') : -1;
                f.put("errors", note == null ? null : cut >= 0 ? note.substring(cut + 1) : "");
                f.put("info", note == null ? null : cut >= 0 ? note.substring(0, cut) : note);
                result.add(f);
            }
        }
        result.sort((a, b) -> String.valueOf(b.get("ts")).compareTo(String.valueOf(a.get("ts"))));
        return result;
    }

    /** the channels below the source in tree order; data sources below are skipped (listed on their own) */
    static List<JsonObject> channelObjects(WebObjects.Ctx ctx, JsonObject source) {
        List<JsonObject> result = new ArrayList<>();
        collectChannels(ctx, source.getId(), result, new HashSet<>());
        return result;
    }

    private static void collectChannels(WebObjects.Ctx ctx, long parent, List<JsonObject> result, Set<Long> seen) {
        for (JsonObject child : sortedChildren(ctx, parent)) {
            if (!seen.add(child.getId()) || isDataSource(ctx, child.getJevisClass())) continue;
            if (isChannel(ctx, child.getJevisClass())) result.add(child);
            collectChannels(ctx, child.getId(), result, seen);
        }
    }

    private static List<SourceInfo> load(WebObjects.Ctx ctx, List<JsonObject> sources, boolean details) throws Exception {
        WebObjects.Env env = ctx.env;
        DateTime now = DateTime.now(ctx.zone);
        List<Long> sourceIds = new ArrayList<>();
        for (JsonObject s : sources) sourceIds.add(s.getId());
        Map<String, Map<Long, String>> sourceValues = latest(env, sourceIds, Arrays.asList(ATTRIBUTE_ENABLED, ATTRIBUTE_MANUAL_TRIGGER,
                ATTRIBUTE_CYCLE_TIME, ATTRIBUTE_TIMEZONE, ATTRIBUTE_LATEST_REPORTED));

        List<SourceInfo> infos = new ArrayList<>();
        Set<Long> targetIds = new LinkedHashSet<>();
        Set<Long> channelIds = new LinkedHashSet<>();
        for (JsonObject source : sources) {
            SourceInfo info = new SourceInfo();
            info.source = source;
            info.targets = targetObjects(ctx, source);
            info.channels = channelObjects(ctx, source);
            for (TargetObject t : info.targets) {
                targetIds.add(t.object.getId());
                if (t.channel != null) channelIds.add(t.channel.getId());
            }
            infos.add(info);
        }
        Map<String, Map<Long, String>> targetValues = latest(env, targetIds, TARGET_ATTRIBUTES);
        Map<Long, String> readouts = channelIds.isEmpty() ? new HashMap<>() : env.latestValues(channelIds, ATTRIBUTE_LAST_READOUT);
        Long serviceHours = serviceHours(env);
        /* kept files with parser errors: newest per channel (one query) */
        Set<Long> allChannels = new LinkedHashSet<>();
        for (SourceInfo info : infos) for (JsonObject c : info.channels) allChannels.add(c.getId());
        Map<Long, long[]> failedRanges = allChannels.isEmpty() ? new HashMap<>() : env.timeRanges(allChannels, ATTRIBUTE_FAILED_FILES);

        /* the rows the targets point to: newest value per attribute and period (one query each) */
        Map<String, Set<Long>> rowsByAttribute = new HashMap<>();
        Set<Long> rowIds = new LinkedHashSet<>();
        for (SourceInfo info : infos) {
            for (TargetObject t : info.targets) {
                List<ReadoutCheck.Target> parsed = ReadoutCheck.targets(targetValues.get(t.attribute).get(t.object.getId()));
                if (parsed == null) continue;
                for (ReadoutCheck.Target target : parsed) {
                    rowsByAttribute.computeIfAbsent(target.attributeOrValue(), k -> new LinkedHashSet<>()).add(target.id);
                    rowIds.add(target.id);
                }
            }
        }
        Map<String, Map<Long, long[]>> newest = new HashMap<>();
        for (Map.Entry<String, Set<Long>> e : rowsByAttribute.entrySet()) newest.put(e.getKey(), env.timeRanges(e.getValue(), e.getKey()));
        Map<Long, String> periods = rowIds.isEmpty() ? new HashMap<>() : env.latestValues(rowIds, ReadoutCheck.ATTRIBUTE_PERIOD);

        for (SourceInfo info : infos) {
            JsonObject source = info.source;
            long id = source.getId();
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("name", WebObjects.localName(source, ctx.lang));
            json.put("className", source.getJevisClass());
            json.put("classLabel", ctx.classLabel(source.getJevisClass()));
            json.put("path", WebDataSettings.pathNames(ctx, id));
            json.put("enabled", WebAdmin.bool(sourceValues.get(ATTRIBUTE_ENABLED).get(id)));
            json.put("manualTrigger", WebAdmin.bool(sourceValues.get(ATTRIBUTE_MANUAL_TRIGGER).get(id)));
            json.put("hasManualTrigger", ctx.type(source.getJevisClass(), ATTRIBUTE_MANUAL_TRIGGER) != null);
            json.put("cycleMs", longValue(sourceValues.get(ATTRIBUTE_CYCLE_TIME).get(id)));
            String zone = sourceValues.get(ATTRIBUTE_TIMEZONE).get(id);
            json.put("timezone", zone == null || zone.trim().isEmpty() ? null : zone.trim());
            List<JsonSample> lastRun = env.latestSamples(id, ATTRIBUTE_LAST_RUN, 1);
            JsonSample run = lastRun != null && !lastRun.isEmpty() ? lastRun.get(0) : null;
            RunState state = runState(run != null ? run.getNote() : null);
            json.put("lastRun", run != null ? WebObjects.isoTs(run.getTs(), ctx.zone) : null);
            json.put("lastRunState", state.state);
            json.put("lastRunMessage", state.message);
            json.put("nextRun", iso(state.next, ctx));
            Long sourceHours = longValue(sourceValues.get(ATTRIBUTE_LATEST_REPORTED).get(id));
            json.put("latestReportedHours", sourceHours);
            /* ReadoutCheck: the source value, else the JEStatus service value, else 24 h; disabled sources are not checked */
            Long limit = ReadoutCheck.limitHours(sourceHours, serviceHours);
            json.put("limitHours", limit);
            Long hours = Boolean.TRUE.equals(json.get("enabled")) ? limit : null;

            int overdue = 0, withoutTarget = 0;
            List<Map<String, Object>> targets = new ArrayList<>();
            for (TargetObject t : info.targets) {
                String readoutText = t.channel != null ? readouts.get(t.channel.getId()) : null;
                DateTime readout = lenientTime(readoutText);
                String targetValue = targetValues.get(t.attribute).get(t.object.getId());
                List<WebObjects.Target> parsed = WebObjects.parseTargets(targetValue);
                if (parsed == null || parsed.isEmpty()) withoutTarget++;
                List<ReadoutCheck.Row> rows = new ArrayList<>();
                if (parsed != null) {
                    for (WebObjects.Target target : parsed) {
                        String attribute = target.attribute != null ? target.attribute : ReadoutCheck.ATTRIBUTE_VALUE;
                        long[] range = newest.getOrDefault(attribute, Collections.emptyMap()).get(target.id);
                        rows.add(new ReadoutCheck.Row(target.id, attribute, range != null ? new DateTime(range[1], ctx.zone) : null,
                                ReadoutCheck.period(periods.get(target.id))));
                    }
                }
                ReadoutCheck.Reason reason = ReadoutCheck.overdue(hours, t.channel != null, readout, rows, now);
                boolean late = reason != null;
                if (late) overdue++;
                if (!details) continue;
                Map<String, Object> tj = new LinkedHashMap<>();
                tj.put("id", t.object.getId());
                tj.put("name", WebObjects.localName(t.object, ctx.lang));
                tj.put("className", t.object.getJevisClass());
                tj.put("classLabel", ctx.classLabel(t.object.getJevisClass()));
                tj.put("channel", t.channel != null ? ref(ctx, t.channel) : null);
                tj.put("path", t.path);
                tj.put("lastReadout", readout != null ? iso(readout, ctx) : readoutText);
                tj.put("overdue", late);
                tj.put("overdueReason", reason != null ? reason.name() : null);
                tj.put("targetAttribute", t.attribute);
                tj.put("targetValue", targetValue);
                List<Map<String, Object>> rowList = targetList(ctx, parsed);
                for (Map<String, Object> row : rowList) {
                    if (Boolean.TRUE.equals(row.get("missing"))) continue;
                    long rowId = (Long) row.get("id");
                    row.put("missingDays", missingDays(ctx, rowId, (String) row.get("attribute"),
                            ReadoutCheck.period(periods.get(rowId)), now));
                }
                tj.put("targets", rowList);
                tj.put("canWrite", env.canWrite(t.object));
                targets.add(tj);
            }
            Map<String, Object> channels = new LinkedHashMap<>();
            channels.put("total", info.targets.size());
            channels.put("overdue", overdue);
            channels.put("withoutTarget", withoutTarget);
            json.put("channels", channels);
            json.put("canWrite", env.canWrite(source));
            Long newestFailed = null;
            for (JsonObject c : info.channels) {
                long[] range = failedRanges.get(c.getId());
                if (range != null && (newestFailed == null || range[1] > newestFailed)) newestFailed = range[1];
            }
            json.put("lastFailedFile", newestFailed != null ? WebEdit.iso(newestFailed, ctx.zone) : null);
            if (details) {
                json.put("failedFiles", failedFiles(ctx, info.channels, failedRanges));
                json.put("targets", targets);
                json.put("containers", containers(ctx, source));
            }
            info.json = json;
        }
        return infos;
    }

    /** R08: days checked for missing values on the detail page (yesterday and the 30 days before) */
    static final int MISSING_DAYS_WINDOW = 31;

    /**
     * R08 {@code {from, until, count, days: [{date, found, expected}]}} of a row with a period that divides a day,
     * null otherwise (asynchronous or monthly rows, or an unreadable row)
     */
    static Map<String, Object> missingDays(WebObjects.Ctx ctx, long row, String attribute, org.joda.time.Period period, DateTime now) {
        JsonObject rowObject = period == null ? null : WebObjects.readable(ctx.env, row);
        if (rowObject == null) return null;
        /* days of the site, not of the server (UTC on the live server cut the newest hour off the last day) */
        DateTimeZone siteZone = ctx.env.siteZone(rowObject);
        DateTimeZone zone = siteZone != null ? siteZone : ctx.zone;
        org.joda.time.LocalDate until = now.withZone(zone).toLocalDate().minusDays(1);
        org.joda.time.LocalDate from = until.minusDays(MISSING_DAYS_WINDOW - 1);
        List<Long> times = new ArrayList<>();
        try {
            for (JsonSample sample : ctx.env.samples(row, attribute, from.toDateTimeAtStartOfDay(zone),
                    until.plusDays(1).toDateTimeAtStartOfDay(zone), 200_000)) {
                DateTime ts = lenientTime(sample.getTs());
                if (ts != null) times.add(ts.getMillis());
            }
        } catch (Exception e) {
            return null;
        }
        if (org.jevis.commons.datasource.MissingDays.step(period) == 0) return null;
        List<org.jevis.commons.datasource.MissingDays.Day> days = org.jevis.commons.datasource.MissingDays.of(times, period, zone, from, until);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("from", from.toString());
        json.put("until", until.toString());
        json.put("count", days.size());
        List<Map<String, Object>> list = new ArrayList<>();
        for (org.jevis.commons.datasource.MissingDays.Day day : days) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("date", day.date.toString());
            d.put("found", day.found);
            d.put("expected", day.expected);
            list.add(d);
        }
        json.put("days", list);
        return json;
    }

    private static Map<String, Object> ref(WebObjects.Ctx ctx, JsonObject object) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", object.getId());
        json.put("name", WebObjects.localName(object, ctx.lang));
        return json;
    }

    /** {@code [{id, attribute, name, path, className, missing}]}, the attribute "Value" when the target names none */
    static List<Map<String, Object>> targetList(WebObjects.Ctx ctx, List<WebObjects.Target> targets) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (targets == null) return result;
        for (WebObjects.Target t : targets) {
            JsonObject object = WebObjects.readable(ctx.env, t.id);
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", t.id);
            json.put("attribute", t.attribute != null ? t.attribute : WebObjects.ATTRIBUTE_VALUE);
            json.put("name", object != null ? WebObjects.localName(object, ctx.lang) : null);
            json.put("path", object != null ? WebDataSettings.pathNames(ctx, object.getId()) : new ArrayList<>());
            json.put("className", object != null ? object.getJevisClass() : null);
            json.put("missing", object == null);
            result.add(json);
        }
        return result;
    }

    /** {@code GET datasources?site=}: the readable data sources (below the site), sorted by path, then name */
    static Map<String, Object> list(WebObjects.Ctx ctx, Long site) throws Exception {
        return list(ctx, site, null);
    }

    /** {@link #list(WebObjects.Ctx, Long)} of the sources that pass the filter (null = all; E10.5 site managers) */
    static Map<String, Object> list(WebObjects.Ctx ctx, Long site, java.util.function.Predicate<JsonObject> filter) throws Exception {
        WebObjects.Env env = ctx.env;
        if (site != null) WebObjects.require(env, site);
        List<JsonObject> sources = new ArrayList<>();
        Map<String, Boolean> sourceClasses = new HashMap<>();
        for (JsonObject object : env.objects()) {
            if (WebObjects.deleted(object) || object.getJevisClass() == null) continue;
            if (!sourceClasses.computeIfAbsent(object.getJevisClass(), c -> isDataSource(ctx, c)) || !env.canRead(object)) continue;
            if (site != null && !WebObjects.atOrBelow(env, object.getId(), site)) continue;
            if (filter != null && !filter.test(object)) continue;
            sources.add(object);
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (SourceInfo info : load(ctx, sources, false)) list.add(info.json);
        list.sort(ORDER);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sources", list);
        return result;
    }

    @SuppressWarnings("unchecked")
    /** Data sources by path from the organisation down, then name ({@link NaturalOrder}), then id. */
    static final Comparator<Map<String, Object>> ORDER = NaturalOrder.<Map<String, Object>>byPathAndName(
            WebDataSources::pathOf, s -> (String) s.get("name")).thenComparing(s -> (Long) s.get("id"));

    @SuppressWarnings("unchecked")
    static List<String> pathOf(Map<String, Object> source) {
        return (List<String>) source.get("path");
    }

    static JsonObject requireSource(WebObjects.Ctx ctx, long id) throws WebEdit.Stop {
        JsonObject source = WebObjects.require(ctx.env, id);
        if (!isDataSource(ctx, source.getJevisClass())) throw WebAdmin.stop(400, CODE_NOT_A_DATA_SOURCE, "Not a data source");
        return source;
    }

    /** {@code GET datasources/{id}}: the source with its target objects */
    static Map<String, Object> detail(WebObjects.Ctx ctx, long id) throws Exception {
        JsonObject source = requireSource(ctx, id);
        return load(ctx, Collections.singletonList(source), true).get(0).json;
    }

    /** {@code POST datasources/{id}/trigger}: "Manual Trigger" = true at now */
    static WebEdit.Reply trigger(WebObjects.Ctx ctx, long id) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonObject source = requireSource(ctx, id);
        if (!ctx.env.canWrite(source)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No write right on this data source");
        if (ctx.type(source.getJevisClass(), ATTRIBUTE_MANUAL_TRIGGER) == null) {
            throw WebObjects.invalid("This data source has no manual trigger");
        }
        WebDataSettings.write(ctx, source, ATTRIBUTE_MANUAL_TRIGGER, DateTime.now(ctx.zone), "true", LOG_TRIGGER);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("manualTrigger", true);
        return WebEdit.Reply.ok(result);
    }

    // ---------------------------------------------------------------- sources of a data row

    /** adds {@code sources} to {@code GET objects/{id}} of Data and String Data */
    static void addBlocks(WebObjects.Ctx ctx, JsonObject object, Map<String, Object> result) throws Exception {
        if (ROW_CLASSES.contains(object.getJevisClass())) result.put("sources", sources(ctx, object.getId()));
    }

    /**
     * The readable target objects below a data source whose latest target value references the row, through any
     * attribute: {@code [{id, name, className, classLabel, dataSource: {id, name}|null, attribute, targetAttribute}]}.
     */
    static List<Map<String, Object>> sources(WebObjects.Ctx ctx, long row) throws Exception {
        return new ArrayList<>(WebOrigin.of(ctx).channels().getOrDefault(row, Collections.emptyList()));
    }

    /** row id -> {@link #sources} of the row, for all rows at once (target attributes in batches) */
    static Map<Long, List<Map<String, Object>>> sourceIndex(WebObjects.Ctx ctx) throws Exception {
        WebObjects.Env env = ctx.env;
        Map<String, List<Long>> byAttribute = new LinkedHashMap<>();
        Map<String, String> attributeOfClass = new HashMap<>();
        for (JsonObject object : env.objects()) {
            if (WebObjects.deleted(object) || object.getJevisClass() == null) continue;
            String attribute = attributeOfClass.computeIfAbsent(object.getJevisClass(), c -> {
                String a = targetAttribute(ctx, c);
                return a != null ? a : "";
            });
            if (!attribute.isEmpty()) byAttribute.computeIfAbsent(attribute, k -> new ArrayList<>()).add(object.getId());
        }
        Map<Long, List<Map<String, Object>>> result = new HashMap<>();
        for (Map.Entry<String, List<Long>> e : byAttribute.entrySet()) {
            Map<Long, String> values = env.latestValues(e.getValue(), e.getKey());
            List<Long> ids = new ArrayList<>(values.keySet());
            Collections.sort(ids);
            for (Long id : ids) {
                List<WebObjects.Target> targets = WebObjects.parseTargets(values.get(id));
                if (targets == null || targets.isEmpty()) continue;
                JsonObject object = WebObjects.readable(env, id);
                JsonObject source = object != null ? dataSourceOf(ctx, id) : null;
                if (source == null) continue;
                Set<Long> rows = new HashSet<>();
                for (WebObjects.Target t : targets) {
                    if (!rows.add(t.id)) continue;
                    Map<String, Object> json = new LinkedHashMap<>();
                    json.put("id", object.getId());
                    json.put("name", WebObjects.localName(object, ctx.lang));
                    json.put("className", object.getJevisClass());
                    json.put("classLabel", ctx.classLabel(object.getJevisClass()));
                    json.put("dataSource", env.canRead(source) ? ref(ctx, source) : null);
                    json.put("attribute", t.attribute != null ? t.attribute : WebObjects.ATTRIBUTE_VALUE);
                    json.put("targetAttribute", e.getKey());
                    result.computeIfAbsent(t.id, k -> new ArrayList<>()).add(json);
                }
            }
        }
        return result;
    }

    // ---------------------------------------------------------------- new target object with data row

    /** editors that are not set when a target object is created (set later in the object form) */
    static final List<String> FORM_ONLY_EDITORS = Collections.unmodifiableList(Arrays.asList(
            "password", "passwordHash", "file", "html", "gps", "expression"));

    /**
     * {@code GET objects/{id}/target-classes}: the classes with a target attribute allowed below the object (a data
     * source or an object below one) with the fields the creation dialog offers ({@code field} of E10.2 without value;
     * the target, passwords and files are left out): {@code [{name, label, icon, targetAttribute, canCreate,
     * fields}]}, empty outside data sources.
     */
    static List<Map<String, Object>> targetClasses(WebObjects.Ctx ctx, long parentId) throws Exception {
        JsonObject parent = WebObjects.require(ctx.env, parentId);
        List<Map<String, Object>> result = new ArrayList<>();
        if (dataSourceOf(ctx, parent.getId()) == null) return result;
        for (String cls : WebObjects.allowedChildren(ctx, parent)) {
            String targetAttribute = targetAttribute(ctx, cls);
            if (targetAttribute == null) continue;
            JsonObject probe = new JsonObject();
            probe.setId(-1L);
            probe.setName(cls);
            probe.setJevisClass(cls);
            List<Map<String, Object>> fields = new ArrayList<>();
            for (JsonType type : ctx.types(cls)) {
                if (TARGET_ATTRIBUTES.contains(type.getName()) || ATTRIBUTE_LAST_READOUT.equals(type.getName())) continue;
                if (FORM_ONLY_EDITORS.contains(WebObjects.editor(cls, type))) continue;
                JsonAttribute empty = new JsonAttribute();
                empty.setType(type.getName());
                Map<String, Object> field = WebObjects.field(ctx, probe, type, empty, false);
                field.remove("version");
                fields.add(field);
            }
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("name", cls);
            json.put("label", ctx.classLabel(cls));
            json.put("icon", cls);
            json.put("targetAttribute", targetAttribute);
            json.put("canCreate", ctx.env.canCreate(parent, cls));
            json.put("fields", fields);
            result.add(json);
        }
        result.sort(Comparator.comparing(c -> (String) c.get("label"), NaturalOrder.NAMES));
        return result;
    }

    private static String requiredName(JsonNode node, String field) throws WebEdit.Stop {
        String name = WebObjects.text(node != null ? node.get(field) : null);
        if (name == null || name.trim().isEmpty()) throw WebEdit.Stop.badRequest(field + " missing");
        if (name.trim().length() > 255) throw WebEdit.Stop.badRequest(field + " too long");
        return name.trim();
    }

    private static Map<String, String> names(WebObjects.Ctx ctx, String name) {
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, name);
        return names;
    }

    /**
     * {@code POST objects/{parent}/target-object} {@code {className, name, attributes: {<name>: <value>}, row: {parent,
     * name, unit?, period?, cleanData}}}: creates the target object, the data row (with Clean Data) and sets the target
     * to {@code "<row>:Value"}; all or nothing.
     */
    static WebEdit.Reply createTargetObject(WebObjects.Ctx ctx, long parentId, String body) throws Exception {
        WebObjects.Env env = ctx.env;
        WebObjects.requireInteractive(env);
        JsonNode json = WebEdit.body(body);
        JsonObject parent = WebObjects.require(env, parentId);
        if (dataSourceOf(ctx, parent.getId()) == null) {
            throw WebAdmin.stop(400, WebObjects.CODE_CLASS_NOT_ALLOWED, "The parent is not a data source or below one");
        }
        String cls = WebEdit.text(json, "className");
        if (cls == null || !ctx.classes.containsKey(cls)) throw WebEdit.Stop.badRequest("Unknown class");
        String targetAttribute = targetAttribute(ctx, cls);
        if (targetAttribute == null) throw WebAdmin.stop(422, CODE_NOT_A_TARGET_CLASS, "The class has no target attribute");
        if (!WebObjects.allowedChildren(ctx, parent).contains(cls)) {
            throw WebAdmin.stop(400, WebObjects.CODE_CLASS_NOT_ALLOWED, "This class is not allowed below " + parent.getName());
        }
        if (!env.canCreate(parent, cls)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No right to create objects here");
        String name = requiredName(json, "name");

        /* the attributes, checked before anything is created */
        JsonObject probe = new JsonObject();
        probe.setId(-1L);
        probe.setName(name);
        probe.setJevisClass(cls);
        Map<JsonType, String> values = new LinkedHashMap<>();
        JsonNode attributes = json.get("attributes");
        if (attributes != null && !attributes.isNull()) {
            if (!attributes.isObject()) throw WebEdit.Stop.badRequest("attributes must be an object");
            Iterator<Map.Entry<String, JsonNode>> it = attributes.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                JsonType type = ctx.type(cls, e.getKey());
                if (type == null) throw WebObjects.invalid("Unknown attribute " + e.getKey());
                if (TARGET_ATTRIBUTES.contains(type.getName())) throw WebObjects.invalid("The target is set by the server");
                String editor = WebObjects.editor(cls, type);
                if ("password".equals(editor) || "passwordHash".equals(editor)) {
                    throw WebObjects.invalid("Passwords are set in the object form (" + e.getKey() + ")");
                }
                if ("file".equals(editor) || "html".equals(editor) || "gps".equals(editor) || "expression".equals(editor)) {
                    throw WebObjects.invalid("Files are set in the object form (" + e.getKey() + ")");
                }
                if (e.getValue() == null || e.getValue().isNull() || (e.getValue().isTextual() && e.getValue().asText().trim().isEmpty())) continue;
                try {
                    values.put(type, WebObjects.validate(ctx, probe, type, editor, e.getValue()));
                } catch (WebEdit.Stop stop) {
                    throw WebObjects.invalid(e.getKey() + ": " + stop.getMessage());
                }
            }
        }

        JsonNode rowNode = json.get("row");
        if (rowNode == null || !rowNode.isObject()) throw WebEdit.Stop.badRequest("row missing");
        Long rowParentId = WebObjects.id(rowNode.get("parent"));
        if (rowParentId == null) throw WebEdit.Stop.badRequest("row.parent missing");
        JsonObject rowParent = WebObjects.require(env, rowParentId);
        if (!WebObjects.allowedChildren(ctx, rowParent).contains(WebObjects.CLASS_DATA)) {
            throw WebAdmin.stop(400, WebObjects.CODE_CLASS_NOT_ALLOWED, "A data row is not allowed below " + rowParent.getName());
        }
        if (!env.canCreate(rowParent, WebObjects.CLASS_DATA)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No right to create the data row here");
        String rowName = requiredName(rowNode, "name");
        JsonNode unitNode = rowNode.get("unit");
        JsonUnit unit = unitNode != null && !unitNode.isNull() && !(unitNode.isTextual() && unitNode.asText().trim().isEmpty())
                ? WebObjects.unit(unitNode) : null;
        String period = WebObjects.DEFAULT_PERIOD;
        String periodText = WebObjects.text(rowNode.get("period"));
        if (periodText != null && !periodText.trim().isEmpty()) {
            try {
                period = Period.parse(periodText.trim()).toString();
            } catch (Exception e) {
                throw WebObjects.invalid("Not an ISO period (e.g. PT15M)");
            }
        }
        JsonNode cleanNode = rowNode.get("cleanData");
        if (cleanNode != null && !cleanNode.isNull() && !cleanNode.isBoolean()) throw WebEdit.Stop.badRequest("Invalid cleanData");
        boolean cleanData = cleanNode == null || cleanNode.isNull() || cleanNode.asBoolean();

        List<JsonObject> created = new ArrayList<>();
        try {
            DateTime now = DateTime.now(ctx.zone);
            JsonObject object = env.create(parent.getId(), cls, name, names(ctx, name));
            created.add(object);
            env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), LOG_TARGET_OBJECT));
            for (Map.Entry<JsonType, String> e : values.entrySet()) {
                WebDataSettings.write(ctx, object, e.getKey().getName(), now, e.getValue(), LOG_TARGET_OBJECT);
            }

            JsonObject row = env.create(rowParent.getId(), WebObjects.CLASS_DATA, rowName, names(ctx, rowName));
            created.add(row);
            env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(row.getId(), row.getName(), LOG_TARGET_OBJECT));
            WebObjects.applyDefaults(ctx, row, cleanData, period);
            JsonObject clean = null;
            for (JsonObject child : WebObjects.readableChildren(env, row.getId())) {
                if (WebObjects.CLASS_CLEAN_DATA.equals(child.getJevisClass())) clean = child;
            }
            if (cleanData && clean == null) throw new IllegalStateException("No right to create the clean data row");
            if (unit != null) {
                WebObjects.rates(ctx, row, period, unit);
                if (clean != null) WebObjects.rates(ctx, clean, period, unit);
            }
            WebDataSettings.write(ctx, object, targetAttribute, now, row.getId() + ":" + WebObjects.ATTRIBUTE_VALUE, LOG_TARGET_OBJECT);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("object", ref(ctx, object));
            result.put("row", ref(ctx, row));
            Map<String, Object> cleanJson = null;
            if (clean != null) {
                cleanJson = new LinkedHashMap<>();
                cleanJson.put("id", clean.getId());
            }
            result.put("clean", cleanJson);
            return WebEdit.Reply.created(result);
        } catch (Exception e) {
            /* all or nothing: remove what was created (the row takes its clean data with it) */
            for (int i = created.size() - 1; i >= 0; i--) {
                JsonObject object = created.get(i);
                try {
                    env.deleteForever(object);
                    env.log(SQLDataSource.LOG_EVENT.DELETE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), LOG_TARGET_OBJECT + "-rollback"));
                } catch (Exception rollback) {
                    e.addSuppressed(rollback);
                }
            }
            throw e;
        }
    }

    /** the unit label of an attribute (display unit, else input unit), null if none */
    static String unitLabel(WebObjects.Env env, long id, String attribute) {
        JsonAttribute a = WebObjects.attribute(env, id, attribute);
        if (a == null) return null;
        JsonUnit unit = a.getDisplayUnit() != null && a.getDisplayUnit().getLabel() != null && !a.getDisplayUnit().getLabel().isEmpty()
                ? a.getDisplayUnit() : a.getInputUnit();
        return unit != null && unit.getLabel() != null && !unit.getLabel().isEmpty() ? unit.getLabel() : null;
    }
}
