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
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.alarm.AlarmType;
import org.jevis.commons.alarm.OutageLogic;
import org.jevis.commons.alarm.OutageState;
import org.jevis.commons.chart.RowDefinition;
import org.jevis.commons.dashboard.DashboardDefinition;
import org.jevis.commons.dashboard.DashboardResult;
import org.jevis.commons.dashboard.WidgetDefinition;
import org.jevis.commons.json.JsonAlarm;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.ISODateTimeFormat;

import java.text.NumberFormat;
import java.util.*;

/**
 * Tender point 06: the faults of the rows of value widgets in the dashboard data ({@code faults}: open alarm, data
 * overdue, value outside "Limit 1"), see docs/WEB-API.md "Tender point 06". The open alarms and outages are read once
 * per request ({@link States}) and also used for the status of the map places ({@link WebMap}).
 */
final class WebFaults {

    static final String ALARM = "ALARM";
    static final String OVERDUE = "OVERDUE";
    static final String LIMITS = "LIMITS";
    static final String CLASS_DATA = WebObjects.CLASS_DATA;
    static final String CLASS_STRING_DATA = "String Data";
    static final String CLASS_CLEAN_DATA = WebObjects.CLASS_CLEAN_DATA;
    static final String ATTRIBUTE_PERIOD = "Period";
    static final String ATTRIBUTE_VALUE = "Value";
    static final String ATTRIBUTE_LIMITS_ENABLED = WebDataSettings.ATTRIBUTE_LIMITS_ENABLED;
    static final String ATTRIBUTE_LIMITS = WebDataSettings.ATTRIBUTE_LIMITS;
    /** the widget types whose rows get {@code faults} */
    static final Set<String> TYPES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(WidgetDefinition.TYPE_VALUE,
            WidgetDefinition.TYPE_GAUGE, WidgetDefinition.TYPE_LINEAR_GAUGE, WidgetDefinition.TYPE_BATTERY,
            WidgetDefinition.TYPE_SHAPE, WidgetDefinition.TYPE_RANKING, WidgetDefinition.TYPE_TABLE,
            WidgetDefinition.TYPE_PIE, WidgetDefinition.TYPE_STRING_VALUE)));

    private static final Logger logger = LogManager.getLogger(WebFaults.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private WebFaults() {
    }

    // ---------------------------------------------------------------- states of one request

    /**
     * An open (unacknowledged) alarm line of an object: the oldest one of the last
     * {@value ResourceWebAlarms#DEFAULT_DAYS} days.
     */
    static final class OpenAlarm {
        final long millis;
        final JsonAlarm entry;

        OpenAlarm(long millis, JsonAlarm entry) {
            this.millis = millis;
            this.entry = entry;
        }
    }

    /**
     * The open alarms and outages of the readable, enabled alarm configurations, read once per request.
     */
    static final class States {
        private final WebEdit.Store store;
        private final DateTime now;
        private Map<Long, OpenAlarm> alarms;
        private List<OpenAlarm> alarmLines;
        private Map<Long, OutageState.Open> outages;

        States(WebEdit.Store store, DateTime now) {
            this.store = store;
            this.now = now;
        }

        DateTime now() {
            return now;
        }

        /** by row object: the oldest open alarm line */
        Map<Long, OpenAlarm> alarms() {
            load();
            return alarms;
        }

        /** all open alarm lines (one per alarm, for counting) */
        List<OpenAlarm> alarmLines() {
            load();
            return alarmLines;
        }

        private void load() {
            if (alarms != null) return;
            alarms = new HashMap<>();
            alarmLines = new ArrayList<>();
            try {
                ResourceWebAlarms.Store alarmStore = alarmStore(store);
                List<JsonObject> configurations = ResourceWebAlarms.configurations(store.lookup(), alarmStore);
                for (ResourceWebAlarms.Line line : ResourceWebAlarms.lines(configurations, alarmStore,
                        now.minusDays(ResourceWebAlarms.DEFAULT_DAYS), now)) {
                    if (line.checked() || line.json.getObject() == null) continue;
                    OpenAlarm open = new OpenAlarm(line.millis, line.json);
                    alarmLines.add(open);
                    alarms.merge(line.json.getObject(), open, (a, b) -> a.millis <= b.millis ? a : b);
                }
            } catch (Exception e) {
                logger.warn("Could not read the open alarms", e);
            }
        }

        /** by object (row or data source): the open outage with the oldest {@code since} */
        Map<Long, OutageState.Open> outages() {
            if (outages != null) return outages;
            outages = new HashMap<>();
            try {
                ResourceWebAlarms.Store alarmStore = alarmStore(store);
                for (JsonObject configuration : ResourceWebAlarms.configurations(store.lookup(), alarmStore)) {
                    JsonSample state = store.latest(configuration.getId(), OutageState.ATTRIBUTE);
                    for (OutageState.Open o : OutageState.fromJson(state != null ? state.getValue() : null).getOpen().values()) {
                        if (o == null) continue;
                        outages.merge(o.object, o, (a, b) -> millis(a.since) <= millis(b.since) ? a : b);
                    }
                }
            } catch (Exception e) {
                logger.warn("Could not read the open outages", e);
            }
            return outages;
        }
    }

    static long millis(String time) {
        DateTime t = OutageLogic.parse(time);
        return t != null ? t.getMillis() : Long.MAX_VALUE;
    }

    /**
     * @return the samples and files of the request for the alarm reader
     */
    static ResourceWebAlarms.Store alarmStore(WebEdit.Store store) {
        return new ResourceWebAlarms.Store() {
            @Override
            public List<JsonSample> samples(long id, String attribute, DateTime from, DateTime to, long limit) throws Exception {
                return store.samples(id, attribute, from, to, limit);
            }

            @Override
            public JsonSample latest(long id, String attribute) throws Exception {
                return store.latest(id, attribute);
            }

            @Override
            public byte[] file(long id, String attribute, JsonSample sample) throws Exception {
                return store.file(id, attribute, sample);
            }

            @Override
            public String unit(long id, String attribute) {
                return store.unit(id, attribute);
            }
        };
    }

    // ---------------------------------------------------------------- dashboard data

    /**
     * Adds {@code faults} to every row of the value widgets of the data answer (not to rows without read permission).
     */
    @SuppressWarnings("unchecked")
    static void addFaults(WebEdit.Store store, DashboardDefinition definition, DashboardResult result,
                          Map<String, Object> data, States states, String language) {
        try {
            Map<String, Object> widgets = (Map<String, Object>) data.get("widgets");
            if (widgets == null || definition.getWidgets() == null) return;
            Rows rows = new Rows(store, states, language);
            for (WidgetDefinition widget : definition.getWidgets()) {
                if (!TYPES.contains(widget.getType())) continue;
                Object json = widgets.get(String.valueOf(widget.getUuid()));
                DashboardResult.WidgetResult widgetResult = result.getWidgets().get(String.valueOf(widget.getUuid()));
                if (!(json instanceof Map) || widgetResult == null) continue;
                Object list = ((Map<String, Object>) json).get("rows");
                if (!(list instanceof List)) continue;
                Map<String, RowDefinition> byKey = new HashMap<>();
                for (RowDefinition row : widget.getRows()) {
                    if (row.getKey() != null) byKey.putIfAbsent(row.getKey(), row);
                }
                int decimals = widget.isDecimalsAuto() ? 2 : widget.getDecimals();
                for (Object r : (List<Object>) list) {
                    if (!(r instanceof Map)) continue;
                    Map<String, Object> rowJson = (Map<String, Object>) r;
                    if ("NO_PERMISSION".equals(rowJson.get("status"))) continue;
                    RowDefinition row = byKey.get(String.valueOf(rowJson.get("key")));
                    List<Map<String, Object>> faults = row != null
                            ? rows.faults(row, widgetResult.getFrom(), widgetResult.getTo(),
                            rowJson.get("unit") != null ? String.valueOf(rowJson.get("unit")) : null, decimals, zone(widgetResult, result))
                            : new ArrayList<>();
                    rowJson.put("faults", faults);
                }
            }
        } catch (Exception e) {
            logger.warn("Could not add the faults of the dashboard rows", e);
        }
    }

    private static DateTimeZone zone(DashboardResult.WidgetResult widget, DashboardResult result) {
        if (widget.getFrom() != null) return widget.getFrom().getZone();
        if (result.getFrom() != null) return result.getFrom().getZone();
        return DateTimeZone.getDefault();
    }

    /**
     * The faults of rows, with the objects and settings read once per request.
     */
    static final class Rows {
        private final WebEdit.Store store;
        private final States states;
        private final boolean german;
        private final Map<String, Optional<JsonSample>> latest = new HashMap<>();

        Rows(WebEdit.Store store, States states, String language) {
            this.store = store;
            this.states = states;
            this.german = !"en".equals(ResourceWebRegisters.language(language));
        }

        List<Map<String, Object>> faults(RowDefinition row, DateTime from, DateTime to, String unit, int decimals,
                                         DateTimeZone zone) throws Exception {
            List<Map<String, Object>> faults = new ArrayList<>();
            ResourceWebModules.Lookup lookup = store.lookup();
            JsonObject object = lookup.readable(row.getObjectId());
            if (object == null) return faults;
            JsonObject raw = raw(lookup, object);
            JsonObject clean = clean(lookup, object, raw);

            /* ALARM: the row, its raw parent or its clean data child */
            OpenAlarm alarm = null;
            for (JsonObject related : Arrays.asList(object, raw, clean)) {
                if (related == null) continue;
                OpenAlarm a = states.alarms().get(related.getId());
                if (a != null && (alarm == null || a.millis < alarm.millis)) alarm = a;
            }
            if (alarm != null) faults.add(fault(ALARM, new DateTime(alarm.millis, zone), alarmText(alarm.entry, decimals)));

            /* OVERDUE: an open outage, else the raw row is two periods late */
            OutageState.Open outage = null;
            for (JsonObject related : Arrays.asList(object, raw, clean)) {
                if (related == null) continue;
                OutageState.Open o = states.outages().get(related.getId());
                if (o != null && (outage == null || millis(o.since) < millis(outage.since))) outage = o;
            }
            if (outage != null) {
                DateTime since = OutageLogic.parse(outage.since);
                faults.add(fault(OVERDUE, since != null ? since.withZone(zone) : null, overdueText(since, zone)));
            } else if (raw != null) {
                DateTime newest = time(latest(raw.getId(), ATTRIBUTE_VALUE));
                Period period = period(latestValue(raw.getId(), ATTRIBUTE_PERIOD));
                if (overdue(newest, period, states.now())) {
                    faults.add(fault(OVERDUE, newest.withZone(zone), overdueText(newest, zone)));
                }
            }

            /* LIMITS: the newest value of the row in the interval outside "Limit 1" */
            if (clean != null && to != null) {
                double[] limit = limit(clean.getId());
                if (limit != null) {
                    JsonSample sample = newest(object.getId(), row.getAttribute() != null ? row.getAttribute() : ATTRIBUTE_VALUE, from, to);
                    Double value = WebFaults.number(sample);
                    if (value != null) {
                        boolean above = !Double.isNaN(limit[1]) && value > limit[1];
                        boolean below = !Double.isNaN(limit[0]) && value < limit[0];
                        if (above || below) {
                            faults.add(fault(LIMITS, time(sample).withZone(zone),
                                    limitText(value, unit, above, above ? limit[1] : limit[0], decimals)));
                        }
                    }
                }
            }
            return faults;
        }

        /** the newest sample in the interval: the latest sample if it lies in it, else the last of the week before {@code to} */
        private JsonSample newest(long id, String attribute, DateTime from, DateTime to) throws Exception {
            JsonSample last = latest(id, attribute);
            DateTime t = time(last);
            if (t == null) return null;
            if (!t.isAfter(to)) return from == null || !t.isBefore(from) ? last : null;
            DateTime start = from != null && from.isAfter(to.minusDays(7)) ? from : to.minusDays(7);
            List<JsonSample> samples = store.samples(id, attribute, start, to, 100000);
            return samples == null || samples.isEmpty() ? null : samples.get(samples.size() - 1);
        }

        /** {min, max} of the first step of an enabled limits configuration (NaN = open), null if none */
        private double[] limit(long clean) {
            if (!WebAdmin.bool(latestValue(clean, ATTRIBUTE_LIMITS_ENABLED))) return null;
            return limitOf(latestValue(clean, ATTRIBUTE_LIMITS));
        }

        private JsonSample latest(long id, String attribute) {
            return latest.computeIfAbsent(id + "/" + attribute, k -> {
                try {
                    return Optional.ofNullable(store.latest(id, attribute));
                } catch (Exception e) {
                    logger.debug("Could not read {} of {}", attribute, id, e);
                    return Optional.empty();
                }
            }).orElse(null);
        }

        private String latestValue(long id, String attribute) {
            JsonSample sample = latest(id, attribute);
            return sample != null ? sample.getValue() : null;
        }

        private String alarmText(JsonAlarm entry, int decimals) {
            String unit = entry.getObject() != null ? store.unit(entry.getObject(), entry.getAttribute() != null ? entry.getAttribute() : ATTRIBUTE_VALUE) : null;
            StringBuilder text = new StringBuilder(german ? "Alarm" : "Alarm");
            AlarmType type = entry.getAlarmType();
            if (type != null && type != AlarmType.NONE) {
                text.append(" (").append(ResourceWebAlarms.typeName(type, german ? "de" : "en")).append(")");
            }
            if (entry.getIsValue() != null) {
                text.append(": ").append(number(entry.getIsValue(), decimals)).append(unit(unit));
                String operator = ResourceWebAlarms.operator(entry.getOperator());
                if (operator != null && entry.getShouldBeValue() != null) {
                    text.append(' ').append(operator).append(' ').append(number(entry.getShouldBeValue(), decimals)).append(unit(unit));
                }
            }
            return text.toString();
        }

        private String overdueText(DateTime since, DateTimeZone zone) {
            String time = since != null ? DateTimeFormat.forPattern(german ? "dd.MM.yyyy HH:mm" : "yyyy-MM-dd HH:mm")
                    .print(since.withZone(zone)) : null;
            if (german) return time != null ? "Keine neuen Werte seit " + time : "Keine neuen Werte";
            return time != null ? "No new values since " + time : "No new values";
        }

        private String limitText(double value, String unit, boolean above, double limit, int decimals) {
            if (german) {
                return "Letzter Wert " + number(value, decimals) + unit(unit) + (above ? " über" : " unter") + " Grenze 1 ("
                        + (above ? "max. " : "min. ") + number(limit, decimals) + ")";
            }
            return "Latest value " + number(value, decimals) + unit(unit) + (above ? " above" : " below") + " limit 1 ("
                    + (above ? "max. " : "min. ") + number(limit, decimals) + ")";
        }

        private String number(double value, int decimals) {
            NumberFormat format = NumberFormat.getNumberInstance(german ? Locale.GERMANY : Locale.ENGLISH);
            format.setMaximumFractionDigits(Math.max(0, decimals));
            format.setMinimumFractionDigits(0);
            return format.format(value);
        }

        private static String unit(String unit) {
            return unit != null && !unit.trim().isEmpty() ? " " + unit.trim() : "";
        }
    }

    // ---------------------------------------------------------------- rules

    /**
     * @return the raw data row of the row: itself (Data, String Data) or the parent of a Clean Data row; null otherwise
     */
    static JsonObject raw(ResourceWebModules.Lookup lookup, JsonObject row) {
        String cls = row.getJevisClass();
        if (CLASS_DATA.equals(cls) || CLASS_STRING_DATA.equals(cls)) return row;
        if (CLASS_CLEAN_DATA.equals(cls)) {
            Long parent = lookup.parent(row.getId());
            JsonObject p = parent != null ? lookup.object(parent) : null;
            if (p != null && (CLASS_DATA.equals(p.getJevisClass()) || CLASS_STRING_DATA.equals(p.getJevisClass()))) return p;
        }
        return null;
    }

    /**
     * @return the Clean Data object of the row: itself or the first Clean Data child of its raw row; null otherwise
     */
    static JsonObject clean(ResourceWebModules.Lookup lookup, JsonObject row, JsonObject raw) {
        if (CLASS_CLEAN_DATA.equals(row.getJevisClass())) return row;
        if (raw == null) return null;
        JsonObject first = null;
        for (JsonObject child : lookup.children(raw.getId())) {
            if (!CLASS_CLEAN_DATA.equals(child.getJevisClass()) || ResourceWebIso.isDeleted(child)) continue;
            if (first == null || child.getId() < first.getId()) first = child;
        }
        return first;
    }

    /**
     * Overdue without an open outage: the newest raw value is older than two periods (rows with a fixed period
     * shorter than a month only)
     */
    static boolean overdue(DateTime newest, Period period, DateTime now) {
        if (newest == null || period == null) return false;
        if (period.getYears() > 0 || period.getMonths() > 0) return false;
        return newest.plus(period).plus(period).isBefore(now);
    }

    static Period period(String raw) {
        return org.jevis.commons.datasource.ReadoutCheck.period(raw);
    }

    /**
     * @return {min, max} of the first entry of a limits configuration (a JSON array or object with {@code min}/
     * {@code max}; NaN = no bound), null if none or both bounds are missing
     */
    static double[] limitOf(String config) {
        if (config == null || config.trim().isEmpty()) return null;
        try {
            JsonNode node = MAPPER.readTree(config);
            if (node != null && node.isArray()) node = node.size() > 0 ? node.get(0) : null;
            if (node == null || !node.isObject()) return null;
            double min = bound(node.get("min"));
            double max = bound(node.get("max"));
            return Double.isNaN(min) && Double.isNaN(max) ? null : new double[]{min, max};
        } catch (Exception e) {
            return null;
        }
    }

    private static double bound(JsonNode node) {
        if (node == null || node.isNull()) return Double.NaN;
        if (node.isNumber()) return node.asDouble();
        String text = node.asText("").trim().replace(',', '.');
        if (text.isEmpty()) return Double.NaN;
        try {
            double value = Double.parseDouble(text);
            return Double.isInfinite(value) ? Double.NaN : value;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    static DateTime time(JsonSample sample) {
        if (sample == null || sample.getTs() == null) return null;
        Long millis = ResourceWebNotes.millis(sample.getTs());
        return millis != null ? new DateTime(millis) : null;
    }

    static Double number(JsonSample sample) {
        if (sample == null || sample.getValue() == null) return null;
        try {
            double value = Double.parseDouble(sample.getValue().trim());
            return Double.isNaN(value) || Double.isInfinite(value) ? null : value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Map<String, Object> fault(String kind, DateTime since, String text) {
        Map<String, Object> fault = new LinkedHashMap<>();
        fault.put("kind", kind);
        fault.put("since", since != null ? ISODateTimeFormat.dateTime().print(since) : null);
        fault.put("text", text);
        return fault;
    }

    /**
     * @return the faults ordered alarm, overdue, limits (the worst first)
     */
    static List<Map<String, Object>> ordered(List<Map<String, Object>> faults) {
        List<String> order = Arrays.asList(ALARM, OVERDUE, LIMITS);
        faults.sort(Comparator.comparingInt(f -> order.indexOf(String.valueOf(f.get("kind")))));
        return faults;
    }

    static final int MAX_ROW_IDS = 500;

    /**
     * {@code GET /web/rows/faults?ids=1,2}: the faults of single rows (for the Control Center, whose dashboards compute
     * the values themselves); LIMITS is checked against the newest sample of the row. Unreadable ids are left out.
     *
     * @throws WebEdit.Stop {@code 400} for an empty or invalid list or more than {@value #MAX_ROW_IDS} ids
     */
    static Map<String, Object> rowFaults(WebEdit.Store store, String ids, String language, DateTimeZone zone, DateTime now)
            throws Exception {
        Set<Long> list = new LinkedHashSet<>();
        if (ids != null) {
            for (String part : ids.split(",")) {
                String id = part.trim();
                if (id.isEmpty()) continue;
                try {
                    long value = Long.parseLong(id);
                    if (value <= 0) throw WebEdit.Stop.badRequest("Invalid id: " + id);
                    list.add(value);
                } catch (NumberFormatException e) {
                    throw WebEdit.Stop.badRequest("Invalid id: " + id);
                }
            }
        }
        if (list.isEmpty()) throw WebEdit.Stop.badRequest("No ids");
        if (list.size() > MAX_ROW_IDS) throw WebEdit.Stop.badRequest("At most " + MAX_ROW_IDS + " ids");
        Rows rows = new Rows(store, new States(store, now), language);
        Map<String, Object> byId = new LinkedHashMap<>();
        for (long id : list) {
            if (store.lookup().readable(id) == null) continue;
            RowDefinition row = new RowDefinition();
            row.setKey(String.valueOf(id));
            row.setObjectId(id);
            row.setAttribute(ATTRIBUTE_VALUE);
            String unit = null;
            try {
                unit = store.unit(id, ATTRIBUTE_VALUE);
            } catch (Exception e) {
                logger.debug("No unit of {}", id, e);
            }
            byId.put(String.valueOf(id), ordered(rows.faults(row, null, now, unit, 2, zone)));
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("faults", byId);
        return answer;
    }
}
