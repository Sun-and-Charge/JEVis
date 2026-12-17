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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.joda.time.format.ISODateTimeFormat;

import java.util.*;

/**
 * Stage E10.5 (docs/WEB-API.md "E10.5 service status", part 2): the problems of the data pipeline in the readable
 * part of a site: data sources with an error or overdue channels, stuck clean data rows and calculations, and
 * periodic reports with an overdue or failed run. Latest and first time stamps are read with one grouped query per
 * attribute ({@link WebObjects.Env#timeRanges}); every list is sorted worst first and capped at {@value #MAX_ITEMS}.
 */
final class WebHealth {

    static final int MAX_ITEMS = 200;
    /** data sources with files a parser could not read in these last days are listed */
    static final int FAILED_FILE_DAYS = 7;
    /** the minimum allowed lag of a clean data row or calculation output */
    static final long MIN_LAG_MS = 2L * 3600 * 1000;
    static final long DAY_MS = 24L * 3600 * 1000;
    static final int FAILED_DAYS = 30;
    static final int MAX_REQUEST_SAMPLES = 2000;

    static final String ATTRIBUTE_ENABLED = "Enabled";
    static final String ATTRIBUTE_PERIOD = WebObjects.ATTRIBUTE_PERIOD;
    static final String ATTRIBUTE_VALUE = WebObjects.ATTRIBUTE_VALUE;
    static final String INPUT_PERIODIC = "PERIODIC";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private WebHealth() {
    }

    // ---------------------------------------------------------------- rules

    /** max(2 x period, 2 h); 2 h for a zero or unknown period */
    static long allowedLag(Long periodMs) {
        return periodMs == null || periodMs <= 0 ? MIN_LAG_MS : Math.max(2 * periodMs, MIN_LAG_MS);
    }

    /** the length of an ISO period ending at {@code reference} (months and years by the calendar), 0 for zero, null if invalid */
    static Long periodMs(String iso, long reference) {
        if (iso == null || iso.trim().isEmpty()) return null;
        try {
            Period period = Period.parse(iso.trim());
            DateTime end = new DateTime(reference);
            return end.getMillis() - end.minus(period).getMillis();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** a clean data row is stuck when it is empty or {@code rawLast - cleanLast > allowedLag(period)} (raw row has values) */
    static boolean cleanStuck(long rawLast, Long cleanLast, Long periodMs) {
        return cleanLast == null || rawLast - cleanLast > allowedLag(periodMs);
    }

    /** {@code rawLast - cleanLast}; {@code rawLast - rawFirst} when the clean row is empty */
    static long cleanLag(long rawFirst, long rawLast, Long cleanLast) {
        return cleanLast == null ? rawLast - rawFirst : rawLast - cleanLast;
    }

    /** the earliest of the latest time stamps of the inputs (inputs without values left out), null if none */
    static Long inputsLast(Collection<Long> lastOfInputs) {
        Long min = null;
        for (Long last : lastOfInputs) {
            if (last != null && (min == null || last < min)) min = last;
        }
        return min;
    }

    /**
     * An output is stuck when the inputs have values and the output row has none or
     * {@code inputsLast - outputLast > allowedLag(output period)}.
     */
    static boolean outputStuck(Long inputsLast, Long outputLast, Long periodMs) {
        if (inputsLast == null) return false;
        return outputLast == null || inputsLast - outputLast > allowedLag(periodMs);
    }

    /** whether an input counts for {@code inputsLast}: periodic inputs (also without a type) */
    static boolean periodicInput(String inputType) {
        return inputType == null || inputType.trim().isEmpty() || INPUT_PERIODIC.equalsIgnoreCase(inputType.trim());
    }

    /** "Start Record" with its offset in the zone, null if it cannot be parsed */
    static DateTime startRecord(String raw, DateTimeZone zone) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return ISODateTimeFormat.dateTimeParser().withOffsetParsed().parseDateTime(raw.trim()).withZone(zone);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The end of the period starting at "Start Record" (one schedule period later, as the report on demand) plus one
     * day; null for an unknown (custom) schedule or without start.
     */
    static DateTime overdueSince(DateTime startRecord, String schedule) {
        if (startRecord == null || schedule == null) return null;
        String s = schedule.trim().toUpperCase(Locale.ROOT);
        if (!ResourceWebReportOnDemand.SCHEDULES.contains(s)) return null;
        return ResourceWebReportOnDemand.next(startRecord, s, 1).plusDays(1);
    }

    /** one failed on-demand request */
    static final class Failed {
        final String id;
        final DateTime period;
        final DateTime requestedAt;
        final String message;
        final DateTime failedAt;

        Failed(String id, DateTime period, DateTime requestedAt, String message, DateTime failedAt) {
            this.id = id;
            this.period = period;
            this.requestedAt = requestedAt;
            this.message = message;
            this.failedAt = failedAt;
        }
    }

    private static DateTime sampleTime(JsonSample sample) {
        Long millis = sample != null ? ResourceWebNotes.millis(sample.getTs()) : null;
        return millis != null ? new DateTime(millis) : null;
    }

    /**
     * The requests whose latest status is {@code FAILED}, newest failure first. Requests and statuses are the JSON
     * samples of "On Demand Request" and "On Demand Status"; a failure without its request has no period.
     */
    static List<Failed> failedRequests(List<JsonSample> requests, List<JsonSample> statuses) {
        Map<String, JsonNode> requestById = new HashMap<>();
        Map<String, DateTime> requestedAt = new HashMap<>();
        if (requests != null) {
            for (JsonSample sample : requests) {
                try {
                    JsonNode node = MAPPER.readTree(sample.getValue());
                    if (node == null || !node.hasNonNull("id")) continue;
                    requestById.put(node.get("id").asText(), node);
                    requestedAt.put(node.get("id").asText(), sampleTime(sample));
                } catch (Exception e) {
                    /* not a request */
                }
            }
        }
        Map<String, JsonNode> lastStatus = new LinkedHashMap<>();
        Map<String, DateTime> statusAt = new HashMap<>();
        if (statuses != null) {
            List<JsonSample> sorted = new ArrayList<>(statuses);
            sorted.sort(Comparator.comparing(s -> {
                DateTime t = sampleTime(s);
                return t != null ? t.getMillis() : Long.MIN_VALUE;
            }));
            for (JsonSample sample : sorted) {
                try {
                    JsonNode node = MAPPER.readTree(sample.getValue());
                    if (node == null || !node.hasNonNull("id")) continue;
                    lastStatus.put(node.get("id").asText(), node);
                    statusAt.put(node.get("id").asText(), sampleTime(sample));
                } catch (Exception e) {
                    /* not a status */
                }
            }
        }
        List<Failed> result = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : lastStatus.entrySet()) {
            if (!ResourceWebReportOnDemand.FAILED.equals(e.getValue().path("status").asText())) continue;
            JsonNode request = requestById.get(e.getKey());
            DateTime period = null;
            if (request != null && request.hasNonNull("start")) {
                try {
                    period = ISODateTimeFormat.dateTimeParser().withOffsetParsed().parseDateTime(request.get("start").asText());
                } catch (IllegalArgumentException ex) {
                    /* no period */
                }
            }
            String message = e.getValue().hasNonNull("message") ? e.getValue().get("message").asText() : null;
            result.add(new Failed(e.getKey(), period, requestedAt.get(e.getKey()), message, statusAt.get(e.getKey())));
        }
        result.sort(Comparator.comparing((Failed f) -> f.failedAt != null ? -f.failedAt.getMillis() : Long.MAX_VALUE));
        return result;
    }

    // ---------------------------------------------------------------- answer

    private static String iso(Long millis, WebObjects.Ctx ctx) {
        return millis != null ? WebEdit.iso(millis, ctx.zone) : null;
    }

    private static Map<String, Object> section(List<Map<String, Object>> items, int total) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("total", total);
        json.put("items", items);
        return json;
    }

    private static Long last(Map<Long, long[]> ranges, long id) {
        long[] range = ranges.get(id);
        return range != null ? range[1] : null;
    }

    /** {@code GET health?site=}: the problems in the readable part of the site (site managers: their sites) */
    static Map<String, Object> health(WebObjects.Ctx ctx, Long site) throws Exception {
        WebObjects.Env env = ctx.env;
        /* finer site roles: users with "Daten" or "Konfiguration" (edit) see the readout part ("sources") of their sites */
        WebServices.Access access = WebServices.requireReadoutAccess(env);
        if (site != null) WebObjects.require(env, site);
        long now = DateTime.now().getMillis();

        List<JsonObject> cleans = new ArrayList<>();
        List<JsonObject> calcs = new ArrayList<>();
        List<JsonObject> reports = new ArrayList<>();
        Map<String, Boolean> reportClasses = new HashMap<>();
        for (JsonObject object : env.objects()) {
            String cls = object.getJevisClass();
            if (cls == null || WebObjects.deleted(object)) continue;
            boolean clean = WebObjects.CLASS_CLEAN_DATA.equals(cls);
            boolean calc = WebObjects.CLASS_CALCULATION.equals(cls);
            boolean report = reportClasses.computeIfAbsent(cls, c -> ctx.isA(c, ResourceWebReports.CLASS_PERIODIC_REPORT));
            if (!clean && !calc && !report) continue;
            if (!env.canRead(object)) continue;
            if (site != null && !WebObjects.atOrBelow(env, object.getId(), site)) continue;
            if (!access.inScope(env, object.getId())) continue;
            if (clean) cleans.add(object);
            else if (calc) calcs.add(object);
            else reports.add(object);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("checkedAt", WebEdit.iso(now, ctx.zone));
        result.put("sources", sources(ctx, site, access));
        result.put("cleanData", cleanData(ctx, cleans));
        result.put("calculations", calculations(ctx, calcs));
        result.put("reports", reports(ctx, reports, now));
        return result;
    }

    // ---------------------------------------------------------------- sources

    @SuppressWarnings("unchecked")
    static Map<String, Object> sources(WebObjects.Ctx ctx, Long site, WebServices.Access access) throws Exception {
        /* readout sites and (site managers without content rights) the managed sites, read-only */
        Set<Long> viewSites = access.sysAdmin ? Collections.emptySet() : AreaReadouts.viewSites(ctx.env, access.sites, access.readoutSites);
        WebObjects.Ctx view = viewSites.isEmpty() ? ctx : AreaReadouts.view(ctx, viewSites);
        Map<String, Object> list = WebDataSources.list(view, site, o -> access.inReadoutScope(ctx.env, o.getId()));
        List<Map<String, Object>> problems = new ArrayList<>();
        for (Map<String, Object> source : (List<Map<String, Object>>) list.get("sources")) {
            if (!Boolean.TRUE.equals(source.get("enabled"))) continue;
            Map<String, Object> channels = (Map<String, Object>) source.get("channels");
            int overdue = ((Number) channels.get("overdue")).intValue();
            boolean error = WebDataSources.STATE_ERROR.equals(source.get("lastRunState"));
            /* files a parser could not read in the last 7 days (kept at the channel, "Failed Files") */
            Object lastFailed = source.get("lastFailedFile");
            boolean failedFiles = lastFailed != null && new DateTime(lastFailed).isAfter(DateTime.now().minusDays(FAILED_FILE_DAYS));
            if (!error && overdue == 0 && !failedFiles) continue;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", source.get("id"));
            json.put("name", source.get("name"));
            json.put("path", source.get("path"));
            json.put("state", source.get("lastRunState"));
            json.put("message", source.get("lastRunMessage"));
            json.put("lastRun", source.get("lastRun"));
            json.put("overdueChannels", overdue);
            json.put("lastFailedFile", failedFiles ? lastFailed : null);
            json.put("withoutTarget", channels.get("withoutTarget"));
            problems.add(json);
        }
        /* errors first, then the most overdue channels; path and name break ties */
        problems.sort(Comparator.comparing((Map<String, Object> s) -> !WebDataSources.STATE_ERROR.equals(s.get("state")))
                .thenComparing(s -> -((Number) s.get("overdueChannels")).intValue())
                .thenComparing(WebDataSources.ORDER));
        int total = problems.size();
        return section(new ArrayList<>(problems.subList(0, Math.min(total, MAX_ITEMS))), total);
    }

    // ---------------------------------------------------------------- clean data

    private static final class Stuck {
        JsonObject object;
        long lag;
        Map<String, Object> json;
    }

    static Map<String, Object> cleanData(WebObjects.Ctx ctx, List<JsonObject> cleans) throws Exception {
        WebObjects.Env env = ctx.env;
        List<Long> ids = new ArrayList<>();
        for (JsonObject c : cleans) ids.add(c.getId());
        Map<Long, String> enabled = env.latestValues(ids, ATTRIBUTE_ENABLED);
        List<JsonObject> active = new ArrayList<>();
        Map<Long, JsonObject> rawOf = new HashMap<>();
        for (JsonObject clean : cleans) {
            /* as JEDataProcessor (AbstractCliApp.isEnabled): a missing "Enabled" is disabled */
            if (!WebAdmin.bool(enabled.get(clean.getId()))) continue;
            Long parent = env.parent(clean.getId());
            JsonObject raw = parent != null ? WebObjects.readable(env, parent) : null;
            if (raw == null) continue;
            active.add(clean);
            rawOf.put(clean.getId(), raw);
        }
        List<Long> activeIds = new ArrayList<>();
        Set<Long> rawIds = new LinkedHashSet<>();
        for (JsonObject clean : active) {
            activeIds.add(clean.getId());
            rawIds.add(rawOf.get(clean.getId()).getId());
        }
        Map<Long, String> periods = env.latestValues(activeIds, ATTRIBUTE_PERIOD);
        Map<Long, long[]> rawRanges = env.timeRanges(rawIds, ATTRIBUTE_VALUE);
        Map<Long, long[]> cleanRanges = env.timeRanges(activeIds, ATTRIBUTE_VALUE);

        List<Stuck> stuck = new ArrayList<>();
        for (JsonObject clean : active) {
            long id = clean.getId();
            JsonObject raw = rawOf.get(id);
            long[] rawRange = rawRanges.get(raw.getId());
            if (rawRange == null) continue;
            Long periodMs = periodMs(periods.get(id), rawRange[1]);
            /* asynchronous rows (zero period) are not checked */
            if (periodMs != null && periodMs == 0) continue;
            Long cleanLast = last(cleanRanges, id);
            if (!cleanStuck(rawRange[1], cleanLast, periodMs)) continue;
            Stuck s = new Stuck();
            s.object = clean;
            s.lag = cleanLag(rawRange[0], rawRange[1], cleanLast);
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("name", WebObjects.localName(clean, ctx.lang));
            json.put("path", null);
            json.put("rawId", raw.getId());
            json.put("rawLast", iso(rawRange[1], ctx));
            json.put("cleanLast", iso(cleanLast, ctx));
            json.put("lagMs", s.lag);
            json.put("periodMs", periodMs);
            json.put("canWrite", env.canWrite(clean));
            s.json = json;
            stuck.add(s);
        }
        return finish(ctx, stuck);
    }

    /** worst (largest lag) first, then id; the first {@value #MAX_ITEMS} get their path */
    private static Map<String, Object> finish(WebObjects.Ctx ctx, List<Stuck> stuck) {
        stuck.sort(Comparator.comparing((Stuck s) -> -s.lag)
                .thenComparing(s -> WebObjects.localName(s.object, ctx.lang), NaturalOrder.NAMES)
                .thenComparing(s -> s.object.getId()));
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < Math.min(stuck.size(), MAX_ITEMS); i++) {
            Stuck s = stuck.get(i);
            s.json.put("path", WebDataSettings.pathNames(ctx, s.object.getId()));
            items.add(s.json);
        }
        return section(items, stuck.size());
    }

    // ---------------------------------------------------------------- calculations

    /** a target row with its attribute */
    private static final class Ref {
        final JsonObject row;
        final String attribute;

        Ref(JsonObject row, String attribute) {
            this.row = row;
            this.attribute = attribute;
        }
    }

    private static Ref ref(WebObjects.Env env, String value) {
        List<WebObjects.Target> targets = WebObjects.parseTargets(value);
        if (targets == null || targets.isEmpty()) return null;
        JsonObject row = WebObjects.readable(env, targets.get(0).id);
        if (row == null) return null;
        return new Ref(row, targets.get(0).attribute != null ? targets.get(0).attribute : ATTRIBUTE_VALUE);
    }

    /** the time ranges of (row, attribute) pairs, one query per attribute */
    private static Map<String, long[]> ranges(WebObjects.Env env, Collection<Ref> refs) throws Exception {
        Map<String, Set<Long>> byAttribute = new LinkedHashMap<>();
        for (Ref r : refs) byAttribute.computeIfAbsent(r.attribute, k -> new LinkedHashSet<>()).add(r.row.getId());
        Map<String, long[]> result = new HashMap<>();
        for (Map.Entry<String, Set<Long>> e : byAttribute.entrySet()) {
            for (Map.Entry<Long, long[]> r : env.timeRanges(e.getValue(), e.getKey()).entrySet()) {
                result.put(r.getKey() + ":" + e.getKey(), r.getValue());
            }
        }
        return result;
    }

    static Map<String, Object> calculations(WebObjects.Ctx ctx, List<JsonObject> calcs) throws Exception {
        WebObjects.Env env = ctx.env;
        List<Long> calcIds = new ArrayList<>();
        for (JsonObject c : calcs) calcIds.add(c.getId());
        Map<Long, String> enabled = env.latestValues(calcIds, ATTRIBUTE_ENABLED);
        Map<Long, List<Long>> outputsOf = new LinkedHashMap<>();
        Map<Long, List<Long>> inputsOf = new LinkedHashMap<>();
        List<Long> outputIds = new ArrayList<>();
        List<Long> inputIds = new ArrayList<>();
        List<JsonObject> active = new ArrayList<>();
        for (JsonObject calc : calcs) {
            /* as JECalc: a missing "Enabled" is disabled */
            if (!WebAdmin.bool(enabled.get(calc.getId()))) continue;
            active.add(calc);
            List<Long> outs = new ArrayList<>();
            List<Long> ins = new ArrayList<>();
            for (JsonObject child : WebObjects.readableChildren(env, calc.getId())) {
                if (WebDerived.CLASS_OUTPUT.equals(child.getJevisClass())) outs.add(child.getId());
                else if (WebDerived.CLASS_INPUT.equals(child.getJevisClass())) ins.add(child.getId());
            }
            Collections.sort(outs);
            outputsOf.put(calc.getId(), outs);
            inputsOf.put(calc.getId(), ins);
            outputIds.addAll(outs);
            inputIds.addAll(ins);
        }
        Map<Long, String> outputValues = env.latestValues(outputIds, WebDerived.ATTRIBUTE_OUTPUT);
        Map<Long, String> inputValues = env.latestValues(inputIds, WebDerived.ATTRIBUTE_INPUT_DATA);
        Map<Long, String> inputTypes = env.latestValues(inputIds, WebObjects.INPUT_TYPE);
        Map<Long, Ref> outputRefs = new HashMap<>();
        Map<Long, Ref> inputRefs = new HashMap<>();
        for (Long id : outputIds) {
            Ref r = ref(env, outputValues.get(id));
            if (r != null) outputRefs.put(id, r);
        }
        for (Long id : inputIds) {
            if (!periodicInput(inputTypes.get(id))) continue;
            Ref r = ref(env, inputValues.get(id));
            if (r != null) inputRefs.put(id, r);
        }
        List<Ref> all = new ArrayList<>(outputRefs.values());
        all.addAll(inputRefs.values());
        Map<String, long[]> times = ranges(env, all);
        Set<Long> outputRows = new LinkedHashSet<>();
        for (Ref r : outputRefs.values()) outputRows.add(r.row.getId());
        Map<Long, String> outputPeriods = env.latestValues(outputRows, ATTRIBUTE_PERIOD);

        List<Stuck> stuck = new ArrayList<>();
        for (JsonObject calc : active) {
            List<Long> lasts = new ArrayList<>();
            Long inputsFirst = null;
            for (Long input : inputsOf.get(calc.getId())) {
                Ref r = inputRefs.get(input);
                long[] range = r != null ? times.get(r.row.getId() + ":" + r.attribute) : null;
                if (range == null) continue;
                lasts.add(range[1]);
                if (inputsFirst == null || range[0] < inputsFirst) inputsFirst = range[0];
            }
            Long inputsLast = inputsLast(lasts);
            if (inputsLast == null) continue;
            boolean isStuck = false;
            long lag = Long.MIN_VALUE;
            boolean canWrite = true;
            List<Map<String, Object>> outputs = new ArrayList<>();
            for (Long output : outputsOf.get(calc.getId())) {
                Ref r = outputRefs.get(output);
                if (r == null) continue;
                long[] range = times.get(r.row.getId() + ":" + r.attribute);
                Long outputLast = range != null ? range[1] : null;
                Long periodMs = periodMs(outputPeriods.get(r.row.getId()), inputsLast);
                if (outputStuck(inputsLast, outputLast, periodMs)) {
                    isStuck = true;
                    lag = Math.max(lag, inputsLast - (outputLast != null ? outputLast : inputsFirst));
                }
                canWrite &= env.canWrite(r.row);
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("id", r.row.getId());
                o.put("name", WebObjects.localName(r.row, ctx.lang));
                o.put("last", iso(outputLast, ctx));
                outputs.add(o);
            }
            if (!isStuck) continue;
            Stuck s = new Stuck();
            s.object = calc;
            s.lag = lag;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", calc.getId());
            json.put("name", WebObjects.localName(calc, ctx.lang));
            json.put("path", null);
            json.put("outputs", outputs);
            json.put("inputsLast", iso(inputsLast, ctx));
            json.put("lagMs", lag);
            json.put("canWrite", canWrite);
            s.json = json;
            stuck.add(s);
        }
        return finish(ctx, stuck);
    }

    // ---------------------------------------------------------------- reports

    private static DateTimeZone zone(String raw, DateTimeZone fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        try {
            return DateTimeZone.forID(raw.trim());
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    static Map<String, Object> reports(WebObjects.Ctx ctx, List<JsonObject> reports, long now) throws Exception {
        WebObjects.Env env = ctx.env;
        List<Long> ids = new ArrayList<>();
        for (JsonObject r : reports) ids.add(r.getId());
        Map<Long, String> enabled = env.latestValues(ids, ResourceWebReports.ATTRIBUTE_ENABLED);
        Map<Long, String> schedules = env.latestValues(ids, ResourceWebReports.ATTRIBUTE_SCHEDULE);
        Map<Long, String> starts = env.latestValues(ids, ResourceWebReportOnDemand.ATTRIBUTE_START_RECORD);
        Map<Long, String> zones = env.latestValues(ids, ResourceWebReportOnDemand.ATTRIBUTE_TIME_ZONE);
        Map<Long, long[]> outputs = env.timeRanges(ids, ResourceWebReports.ATTRIBUTE_PDF);
        Map<Long, long[]> statuses = env.timeRanges(ids, ResourceWebReportOnDemand.ATTRIBUTE_STATUS);
        DateTime failedFrom = new DateTime(now - FAILED_DAYS * DAY_MS);

        final class Entry {
            JsonObject report;
            DateTime overdueSince;
            List<Failed> failed;
            Map<String, Object> json;
        }
        List<Entry> entries = new ArrayList<>();
        for (JsonObject report : reports) {
            long id = report.getId();
            /* as JEReport and JEStatus: a missing "Enabled" is disabled */
            if (!WebAdmin.bool(enabled.get(id))) continue;
            DateTimeZone zone = zone(zones.get(id), ctx.zone);
            DateTime start = startRecord(starts.get(id), zone);
            String schedule = schedules.get(id) != null ? schedules.get(id).trim().toUpperCase(Locale.ROOT) : null;
            DateTime since = overdueSince(start, schedule);
            boolean overdue = since != null && since.getMillis() < now;
            List<Failed> failed = Collections.emptyList();
            long[] statusRange = statuses.get(id);
            if (statusRange != null && statusRange[1] >= failedFrom.getMillis()) {
                /* requests a day older than the window, so failures early in it still find their request */
                List<JsonSample> requests = env.samples(id, ResourceWebReportOnDemand.ATTRIBUTE_REQUEST,
                        failedFrom.minusDays(1), null, MAX_REQUEST_SAMPLES);
                List<JsonSample> states = env.samples(id, ResourceWebReportOnDemand.ATTRIBUTE_STATUS, failedFrom, null,
                        MAX_REQUEST_SAMPLES);
                failed = failedRequests(requests, states);
            }
            if (!overdue && failed.isEmpty()) continue;
            Entry e = new Entry();
            e.report = report;
            e.overdueSince = overdue ? since : null;
            e.failed = failed;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            json.put("name", WebObjects.localName(report, ctx.lang));
            json.put("path", null);
            json.put("startRecord", start != null ? WebEdit.iso(start.getMillis(), ctx.zone) : null);
            json.put("schedule", schedule);
            json.put("overdueSince", e.overdueSince != null ? WebEdit.iso(e.overdueSince.getMillis(), ctx.zone) : null);
            json.put("lastOutput", iso(last(outputs, id), ctx));
            List<Map<String, Object>> list = new ArrayList<>();
            for (Failed f : failed) {
                Map<String, Object> fj = new LinkedHashMap<>();
                fj.put("period", f.period != null ? WebEdit.iso(f.period.getMillis(), ctx.zone) : null);
                fj.put("requestedAt", f.requestedAt != null ? WebEdit.iso(f.requestedAt.getMillis(), ctx.zone) : null);
                fj.put("message", f.message);
                list.add(fj);
            }
            json.put("failedRequests", list);
            e.json = json;
            entries.add(e);
        }
        /* overdue first (longest overdue first), then the most failures, then id */
        entries.sort(Comparator.comparing((Entry e) -> e.overdueSince == null)
                .thenComparing(e -> e.overdueSince != null ? e.overdueSince.getMillis() : 0L)
                .thenComparing(e -> -e.failed.size())
                .thenComparing(e -> WebObjects.localName(e.report, ctx.lang), NaturalOrder.NAMES)
                .thenComparing(e -> e.report.getId()));
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < Math.min(entries.size(), MAX_ITEMS); i++) {
            Entry e = entries.get(i);
            e.json.put("path", WebDataSettings.pathNames(ctx, e.report.getId()));
            items.add(e.json);
        }
        return section(items, entries.size());
    }
}
