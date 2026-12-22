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

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.alarm.AlarmAcknowledgements;
import org.jevis.commons.alarm.AlarmKey;
import org.jevis.commons.alarm.AlarmConfiguration;
import org.jevis.commons.alarm.AlarmType;
import org.jevis.commons.alarm.OutageEvent;
import org.jevis.commons.alarm.OutageLogic;
import org.jevis.commons.alarm.OutageState;
import org.jevis.commons.json.JsonAlarm;
import org.jevis.commons.json.JsonTools;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.joda.time.Period;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.ISODateTimeFormat;

import javax.security.sasl.AuthenticationException;
import java.io.File;
import java.nio.file.Files;
import java.util.*;

/**
 * Alarms for the web app, view only (see docs/WEB-API.md, W4.5), like the Control Center's "Alarm Plugin": JEAlarm
 * writes the alarms it finds as JSON files ({@link JsonAlarm}[]) into the attribute "Log File" of an "Alarm
 * Configuration"; entries of several configurations with the same {@link AlarmKey} are one alarm line, acknowledged
 * per alarm ({@link AlarmAcknowledgements}).
 * <p>
 * Only configurations the user may read, that are enabled and not in the recycle bin are used; names and paths of rows
 * and sites are only given if the user may read them.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebAlarms {

    static final String CLASS_ALARM_CONFIGURATION = AlarmConfiguration.CLASS_NAME;
    static final String ATTRIBUTE_ENABLED = "Enabled";
    static final String ATTRIBUTE_CHECKED = AlarmConfiguration.ALARM_CHECKED;
    static final String ATTRIBUTE_LOG_FILE = "Log File";
    static final String STATE_OPEN = "open";
    static final String STATE_CHECKED = "checked";
    static final String STATE_ALL = "all";
    static final String CHECKED_BY_PREFIX = "Checked by ";
    /**
     * At most this many alarms in the answer of {@code GET /alarms}
     */
    static final int MAX_ALARMS = 5000;
    static final int DEFAULT_DAYS = 7;
    /**
     * Upper bound of the log file samples read per configuration
     */
    static final int FETCH_LIMIT = 50000;

    private static final Logger logger = LogManager.getLogger(ResourceWebAlarms.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ---------------------------------------------------------------- endpoint

    @GET
    @Path("alarms")
    @Produces(MediaType.APPLICATION_JSON)
    public Response alarms(@Context HttpHeaders httpHeaders, @QueryParam("from") String from,
                           @QueryParam("to") String to, @QueryParam("state") String state,
                           @QueryParam("timeZone") String timeZone, @QueryParam("lang") String lang) {
        DateTimeZone zone = ResourceWebNotes.zone(timeZone);
        DateTime[] range;
        String normalizedState;
        try {
            range = dayRange(from, to, zone, LocalDate.now(zone));
            normalizedState = state(state);
        } catch (IllegalArgumentException ex) {
            return Response.status(Response.Status.BAD_REQUEST).entity(ex.getMessage()).type(MediaType.TEXT_PLAIN)
                    .header("Cache-Control", "no-store").build();
        }
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(httpHeaders::getRequestHeader);
            ResourceWebModules.Lookup lookup = ResourceWebModules.lookup(ds);
            ResourceWebRegisters.Classes classes = ResourceWebRegisters.Classes.fromCache();
            Map<String, Object> result = alarmsJson(lookup, classes, sqlStore(ds), range[0], range[1], normalizedState,
                    zone, ResourceWebRegisters.language(lang), WebEdit.sqlRights(ds.getUserManager()));
            return Response.ok(MAPPER.writeValueAsString(result)).type(MediaType.APPLICATION_JSON)
                    .header("Cache-Control", "no-store").build();
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not load the alarms", ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    // ---------------------------------------------------------------- parameters

    /**
     * Days in the time zone, default the last {@link #DEFAULT_DAYS} days up to today, at most one year.
     *
     * @throws IllegalArgumentException for invalid days, {@code to} before {@code from} or more than one year
     */
    static DateTime[] dayRange(String from, String to, DateTimeZone zone, LocalDate today) {
        return ResourceWebNotes.dayRange(from, to, zone, today, Period.days(DEFAULT_DAYS), Period.years(1), "1 year");
    }

    /**
     * @return {@code open} (default), {@code checked} or {@code all}
     * @throws IllegalArgumentException for other values
     */
    static String state(String state) {
        if (state == null || state.trim().isEmpty()) return STATE_OPEN;
        String value = state.trim().toLowerCase(Locale.ROOT);
        if (STATE_OPEN.equals(value) || STATE_CHECKED.equals(value) || STATE_ALL.equals(value)) return value;
        throw new IllegalArgumentException("Invalid state");
    }

    // ---------------------------------------------------------------- data access

    /**
     * Samples, files and units of one request.
     */
    interface Store {
        /**
         * @return the samples of the attribute in the time frame (both inclusive), oldest first
         */
        List<JsonSample> samples(long id, String attribute, DateTime from, DateTime to, long limit) throws Exception;

        /**
         * @return the latest sample of the attribute or null
         */
        JsonSample latest(long id, String attribute) throws Exception;

        /**
         * @return the content of a file sample, null if the file does not exist
         */
        byte[] file(long id, String attribute, JsonSample sample) throws Exception;

        /**
         * @return the label of the display unit of the attribute, null if none
         */
        String unit(long id, String attribute) throws Exception;
    }

    static Store sqlStore(SQLDataSource ds) {
        return new Store() {
            @Override
            public List<JsonSample> samples(long id, String attribute, DateTime from, DateTime to, long limit) throws Exception {
                return ds.getSamples(id, attribute, from, to, limit);
            }

            @Override
            public JsonSample latest(long id, String attribute) throws Exception {
                return ds.getLastSample(id, attribute);
            }

            @Override
            public byte[] file(long id, String attribute, JsonSample sample) throws Exception {
                return sampleFile(Config.getFileDir(), id, attribute, sample);
            }

            @Override
            public String unit(long id, String attribute) {
                return ResourceWebRegisters.unitLabel(ds.getAttribute(id, attribute));
            }
        };
    }

    /**
     * Reads the file of a file sample directly from the file directory, like {@code ResourceSample}:
     * {@code <file dir>/<id>/<attribute>/<UTC yyyyMMddHHmmss>_<file name>}. Stored names with a path, {@code ..} or
     * control characters are rejected, as is any file that would lie outside the attribute's directory.
     *
     * @return the content, null if the name is not safe or the file does not exist
     */
    static byte[] sampleFile(File fileDir, long id, String attribute, JsonSample sample) throws Exception {
        File file = sampleFilePath(fileDir, id, attribute, sample);
        return file != null ? Files.readAllBytes(file.toPath()) : null;
    }

    /**
     * @return the readable file of a file sample in the file directory, null if the names are unsafe or it is missing
     */
    static File sampleFilePath(File fileDir, long id, String attribute, JsonSample sample) {
        String name = sample.getValue();
        if (!isSafeStoredName(name) || !isSafeStoredName(attribute)) return null;
        DateTime ts = JsonFactory.sampleDTF.parseDateTime(sample.getTs());
        File dir = new File(new File(fileDir, String.valueOf(id)), attribute);
        File file = new File(dir, DateTimeFormat.forPattern("yyyyMMddHHmmss").withZoneUTC().print(ts) + "_" + name);
        java.nio.file.Path dirPath = dir.toPath().toAbsolutePath().normalize();
        if (!dirPath.equals(file.toPath().toAbsolutePath().normalize().getParent())) return null;
        return file.isFile() && file.canRead() ? file : null;
    }

    /**
     * @return whether the stored file name (or attribute name) can be used as part of a path: not empty, no
     * {@code ..}, no slash or backslash, no control characters
     */
    static boolean isSafeStoredName(String name) {
        if (name == null || name.trim().isEmpty() || name.contains("..") || name.contains("/") || name.contains("\\")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            if (Character.isISOControl(name.charAt(i))) return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- configurations

    static boolean isTrue(JsonSample sample) {
        if (sample == null || sample.getValue() == null) return false;
        String value = sample.getValue().trim();
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }

    /**
     * @return the acknowledgements of one configuration: all samples of "Alarm Acknowledgements" and "Alarm Checked"
     */
    static AlarmAcknowledgements acknowledgements(long configuration, Store store) {
        try {
            DateTime from = new DateTime(0L, DateTimeZone.UTC), to = new DateTime(9999, 1, 1, 0, 0, DateTimeZone.UTC);
            return AlarmAcknowledgements.of(ackSamples(store.samples(configuration, AlarmAcknowledgements.ATTRIBUTE, from, to, FETCH_LIMIT)),
                    ackSamples(store.samples(configuration, ATTRIBUTE_CHECKED, from, to, FETCH_LIMIT)));
        } catch (Exception e) {
            logger.warn("Could not read the acknowledgements of {}", configuration, e);
            return AlarmAcknowledgements.of(null, null);
        }
    }

    private static List<AlarmAcknowledgements.Sample> ackSamples(List<JsonSample> samples) {
        List<AlarmAcknowledgements.Sample> result = new ArrayList<>();
        if (samples == null) return result;
        for (JsonSample sample : samples) {
            Long millis = ResourceWebNotes.millis(sample.getTs());
            if (millis != null) result.add(new AlarmAcknowledgements.Sample(millis, sample.getValue(), sample.getNote()));
        }
        return result;
    }

    /**
     * @return the readable "Alarm Configuration" objects that are not in the recycle bin and are enabled (latest
     * sample of "Enabled" is true)
     */
    static List<JsonObject> configurations(ResourceWebModules.Lookup lookup, Store store) {
        List<JsonObject> result = new ArrayList<>();
        for (JsonObject object : lookup.readableOfClass(CLASS_ALARM_CONFIGURATION)) {
            if (ResourceWebIso.isDeleted(object)) continue;
            try {
                if (isTrue(store.latest(object.getId(), ATTRIBUTE_ENABLED))) result.add(object);
            } catch (Exception e) {
                logger.warn("Could not read {} of {}", ATTRIBUTE_ENABLED, object.getId(), e);
            }
        }
        return result;
    }

    /**
     * One alarm: an entry of a log file.
     */
    static final class Alarm {
        final long configuration;
        final long millis;
        final long logged;
        final int index;
        final JsonAlarm json;

        Alarm(long configuration, long millis, long logged, int index, JsonAlarm json) {
            this.configuration = configuration;
            this.millis = millis;
            this.logged = logged;
            this.index = index;
            this.json = json;
        }
    }

    /**
     * @return the entries of the log file samples in the time frame; unreadable files are skipped (logged)
     */
    static List<Alarm> alarmsOf(long configuration, DateTime from, DateTime to, Store store) throws Exception {
        List<Alarm> alarms = new ArrayList<>();
        for (JsonSample sample : store.samples(configuration, ATTRIBUTE_LOG_FILE, from, to, FETCH_LIMIT)) {
            Long logged = ResourceWebNotes.millis(sample.getTs());
            JsonAlarm[] entries = read(configuration, sample, store);
            if (logged == null || entries == null) continue;
            for (int i = 0; i < entries.length; i++) {
                JsonAlarm entry = entries[i];
                Long millis = entry != null ? alarmMillis(entry.getTimeStamp()) : null;
                if (millis == null) {
                    logger.debug("Alarm {} of {} at {} without valid time stamp", i, configuration, sample.getTs());
                    continue;
                }
                alarms.add(new Alarm(configuration, millis, logged, i, entry));
            }
        }
        return alarms;
    }

    /**
     * @return the entries of a log file, null if it cannot be read
     */
    static JsonAlarm[] read(long configuration, JsonSample sample, Store store) {
        try {
            byte[] bytes = store.file(configuration, ATTRIBUTE_LOG_FILE, sample);
            if (bytes == null) {
                logger.warn("Alarm log file of {} at {} not found", configuration, sample.getTs());
                return null;
            }
            JsonAlarm[] entries = JsonTools.objectMapper().readValue(bytes, JsonAlarm[].class);
            return entries != null ? entries : new JsonAlarm[0];
        } catch (Exception e) {
            logger.warn("Could not read the alarm log file of {} at {}", configuration, sample.getTs(), e);
            return null;
        }
    }

    /**
     * @return the time of an alarm ({@code DateTime.toString()} of JEAlarm, ISO 8601), null if invalid
     */
    static Long alarmMillis(String timeStamp) {
        if (timeStamp == null || timeStamp.trim().isEmpty()) return null;
        try {
            return new DateTime(timeStamp.trim()).getMillis();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- lines

    /**
     * One alarm line: the log entries of all configurations with the same {@link AlarmKey}.
     */
    static final class Line {
        final String key;
        final long millis;
        final JsonAlarm json;
        long logged;
        /** per configuration id its state for this alarm, in the order of the configurations */
        final Map<Long, AlarmAcknowledgements.State> states = new LinkedHashMap<>();

        Line(String key, long millis, long logged, JsonAlarm json) {
            this.key = key;
            this.millis = millis;
            this.logged = logged;
            this.json = json;
        }

        boolean checked() {
            for (AlarmAcknowledgements.State state : states.values()) if (!state.checked) return false;
            return true;
        }
    }

    /**
     * @return the alarm lines of the log file samples in the time frame of the configurations (newest first), each
     * with the state per configuration; entries without object get the object 0 in the key
     */
    static List<Line> lines(List<JsonObject> configurations, Store store, DateTime from, DateTime to) {
        Map<String, Line> lines = new LinkedHashMap<>();
        for (JsonObject configuration : configurations) {
            List<Alarm> alarms;
            try {
                alarms = alarmsOf(configuration.getId(), from, to, store);
            } catch (Exception e) {
                logger.warn("Could not read the alarms of {}", configuration.getId(), e);
                continue;
            }
            if (alarms.isEmpty()) continue;
            AlarmAcknowledgements acks = acknowledgements(configuration.getId(), store);
            for (Alarm alarm : alarms) {
                JsonAlarm entry = alarm.json;
                String key = AlarmKey.of(entry.getObject() != null ? entry.getObject() : 0L, entry.getAttribute(),
                        alarm.millis, entry.getAlarmType());
                Line line = lines.get(key);
                if (line == null) {
                    line = new Line(key, alarm.millis, alarm.logged, entry);
                    lines.put(key, line);
                } else if (alarm.logged < line.logged) {
                    line.logged = alarm.logged;
                }
                AlarmAcknowledgements.State state = acks.state(key, alarm.logged);
                AlarmAcknowledgements.State previous = line.states.get(alarm.configuration);
                /* logged several times by one configuration: open if any of them is open */
                if (previous == null || (previous.checked && !state.checked)) line.states.put(alarm.configuration, state);
            }
        }
        List<Line> result = new ArrayList<>(lines.values());
        result.sort(Comparator.comparingLong((Line l) -> l.millis).reversed()
                .thenComparing(Comparator.comparingLong((Line l) -> l.logged).reversed())
                .thenComparing(l -> l.key));
        return result;
    }

    static boolean matches(Line line, String state) {
        if (STATE_OPEN.equals(state)) return !line.checked();
        if (STATE_CHECKED.equals(state)) return line.checked();
        return true;
    }

    // ---------------------------------------------------------------- answer

    /**
     * {@code GET /alarms}: the alarm lines of the log file samples in the time frame of the readable, enabled
     * configurations in the state, newest first.
     */
    static Map<String, Object> alarmsJson(ResourceWebModules.Lookup lookup, ResourceWebRegisters.Classes classes,
                                          Store store, DateTime from, DateTime to, String state, DateTimeZone zone,
                                          String language) throws Exception {
        return alarmsJson(lookup, classes, store, from, to, state, zone, language, WebEdit.Rights.NONE);
    }

    /**
     * {@code GET /alarms} with {@code canConfirm} per configuration (write or execute right).
     */
    static Map<String, Object> alarmsJson(ResourceWebModules.Lookup lookup, ResourceWebRegisters.Classes classes,
                                          Store store, DateTime from, DateTime to, String state, DateTimeZone zone,
                                          String language, WebEdit.Rights rights) throws Exception {
        List<JsonObject> configurations = configurations(lookup, store);
        List<Line> lines = new ArrayList<>();
        for (Line line : lines(configurations, store, from, to)) if (matches(line, state)) lines.add(line);
        boolean truncated = lines.size() > MAX_ALARMS;
        if (truncated) lines = new ArrayList<>(lines.subList(0, MAX_ALARMS));

        Set<String> buildingClasses = classes.withHeirs(ResourceWebNavigation.CLASS_BUILDING);
        Map<Long, Boolean> canConfirm = new HashMap<>();
        Map<Long, Map<String, Object>> rows = new HashMap<>();
        Map<String, Map<String, Object>> sites = new HashMap<>();
        Map<String, String> units = new HashMap<>();
        List<Map<String, Object>> list = new ArrayList<>();
        for (Line line : lines) {
            JsonAlarm entry = line.json;
            Long rowId = entry.getObject();
            long firstConfiguration = line.states.keySet().iterator().next();
            Map<String, Object> row = rowId != null
                    ? rows.computeIfAbsent(rowId, id -> ResourceWebNotes.rowJson(id, lookup, buildingClasses)) : null;
            Map<String, Object> site = sites.computeIfAbsent(rowId + "/" + firstConfiguration,
                    k -> site(rowId, firstConfiguration, lookup, buildingClasses));
            String attribute = entry.getAttribute();
            String unit = units.computeIfAbsent(rowId + "/" + attribute, k -> unit(rowId, attribute, lookup, store));

            List<Map<String, Object>> configs = new ArrayList<>();
            boolean lineCanConfirm = false;
            for (Map.Entry<Long, AlarmAcknowledgements.State> e : line.states.entrySet()) {
                boolean allowed = canConfirm.computeIfAbsent(e.getKey(),
                        id -> WebEdit.canConfirmAlarm(rights, lookup.object(id)));
                lineCanConfirm |= allowed;
                configs.add(configurationJson(lookup.object(e.getKey()), e.getValue(), zone, allowed));
            }

            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", line.key);
            json.put("timestamp", ISODateTimeFormat.dateTime().print(new DateTime(line.millis, zone)));
            json.put("logged", ISODateTimeFormat.dateTime().print(new DateTime(line.logged, zone)));
            json.put("checked", line.checked());
            json.put("canConfirm", lineCanConfirm);
            json.put("configurations", configs);
            json.put("row", row);
            json.put("site", site);
            json.put("attribute", attribute);
            json.put("isValue", entry.getIsValue());
            json.put("operator", operator(entry.getOperator()));
            json.put("shouldBeValue", entry.getShouldBeValue());
            json.put("tolerance", entry.getTolerance());
            json.put("unit", unit);
            AlarmType type = entry.getAlarmType() != null ? entry.getAlarmType() : AlarmType.NONE;
            json.put("type", type.name());
            json.put("typeName", typeName(type, language));
            json.put("logValue", entry.getLogValue());
            json.put("logValueName", logValueName(entry.getLogValue(), language));
            list.add(json);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("from", ISODateTimeFormat.dateTime().print(from));
        result.put("to", ISODateTimeFormat.dateTime().print(to));
        result.put("state", state);
        result.put("alarms", list);
        result.put("truncated", truncated);
        result.put("outages", outagesJson(lookup, buildingClasses, store, from, to, zone));
        return result;
    }

    /**
     * Data outages and transmission faults of the readable, enabled configurations (docs/ALARMS-OUTAGE.md): the open
     * ones ("Outage State") and those that ended in the time frame ("Outage Log"); open first, then newest first.
     * Independent of the confirmed state of the limit alarms.
     */
    static List<Map<String, Object>> outagesJson(ResourceWebModules.Lookup lookup, Set<String> buildingClasses, Store store,
                                                 DateTime from, DateTime to, DateTimeZone zone) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject configuration : configurations(lookup, store)) {
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("id", configuration.getId());
            config.put("name", configuration.getName());
            try {
                JsonSample state = store.latest(configuration.getId(), OutageState.ATTRIBUTE);
                for (OutageState.Open o : OutageState.fromJson(state != null ? state.getValue() : null).getOpen().values()) {
                    list.add(outageJson(o.kind, o.object, o.since, o.minutes, o.cause, o.opened, null, null, null, true,
                            config, lookup, buildingClasses, zone));
                }
                for (JsonSample sample : store.samples(configuration.getId(), OutageEvent.ATTRIBUTE, from, to, MAX_ALARMS)) {
                    for (OutageEvent e : outageEvents(sample.getValue())) {
                        if (!OutageEvent.END.equals(e.event)) continue;
                        Long ended = ResourceWebNotes.millis(sample.getTs());
                        list.add(outageJson(e.kind, e.object, e.since, e.minutes, e.cause, null, e.resumed, e.backfilled,
                                ended, false, config, lookup, buildingClasses, zone));
                    }
                }
            } catch (Exception ex) {
                logger.warn("Could not read the outages of {}", configuration.getId(), ex);
            }
        }
        list.sort(Comparator.comparing((Map<String, Object> m) -> !Boolean.TRUE.equals(m.get("open")))
                .thenComparing(m -> String.valueOf(m.get("since")), Comparator.reverseOrder()));
        return list.size() > MAX_ALARMS ? new ArrayList<>(list.subList(0, MAX_ALARMS)) : list;
    }

    static List<OutageEvent> outageEvents(String json) {
        List<OutageEvent> events = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return events;
        try {
            if (json.trim().startsWith("[")) {
                for (OutageEvent e : MAPPER.copy().configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                        .readValue(json, OutageEvent[].class)) {
                    if (e != null) events.add(e);
                }
            } else {
                OutageEvent e = OutageEvent.fromJson(json);
                if (e != null) events.add(e);
            }
        } catch (Exception e) {
            logger.warn("Could not read an outage log entry", e);
        }
        return events;
    }

    private static Map<String, Object> outageJson(String kind, long object, String since, int minutes, Long cause, String opened,
                                                  String resumed, Boolean backfilled, Long ended, boolean open,
                                                  Map<String, Object> configuration, ResourceWebModules.Lookup lookup,
                                                  Set<String> buildingClasses, DateTimeZone zone) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", configuration.get("id") + "-" + object + "-" + (open ? "open" : ended));
        json.put("kind", "SOURCE".equals(kind) ? "SOURCE" : "ROW");
        json.put("open", open);
        json.put("configuration", configuration);
        json.put("object", ResourceWebNotes.rowJson(object, lookup, buildingClasses));
        json.put("site", site(object, ((Number) configuration.get("id")).longValue(), lookup, buildingClasses));
        json.put("since", iso(since, zone));
        json.put("minutes", minutes);
        JsonObject causeObject = cause != null ? lookup.readable(cause) : null;
        Map<String, Object> causeJson = null;
        if (cause != null) {
            causeJson = new LinkedHashMap<>();
            causeJson.put("id", cause);
            causeJson.put("name", causeObject != null ? causeObject.getName() : null);
        }
        json.put("cause", causeJson);
        json.put("opened", iso(opened, zone));
        json.put("resumed", iso(resumed, zone));
        json.put("backfilled", backfilled);
        json.put("ended", ended != null ? ISODateTimeFormat.dateTime().print(new DateTime(ended, zone)) : null);
        return json;
    }

    private static String iso(String time, DateTimeZone zone) {
        DateTime t = OutageLogic.parse(time);
        return t != null ? ISODateTimeFormat.dateTime().print(t.withZone(zone)) : null;
    }

    static Map<String, Object> configurationJson(JsonObject configuration, AlarmAcknowledgements.State state,
                                                 DateTimeZone zone, boolean canConfirm) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", configuration.getId());
        json.put("name", configuration.getName());
        boolean isChecked = state != null && state.checked;
        json.put("checked", isChecked);
        json.put("checkedBy", isChecked ? state.by : null);
        json.put("checkedAt", isChecked && state.at != null
                ? ISODateTimeFormat.dateTime().print(new DateTime(state.at, zone)) : null);
        json.put("canConfirm", canConfirm);
        return json;
    }

    /**
     * @return the next readable building above the row, else above the configuration, else null
     */
    static Map<String, Object> site(Long rowId, long configuration, ResourceWebModules.Lookup lookup,
                                    Set<String> buildingClasses) {
        JsonObject row = lookup.object(rowId);
        Map<String, Object> site = row != null ? ResourceWebNotes.siteJson(row, lookup, buildingClasses) : null;
        if (site != null) return site;
        JsonObject config = lookup.object(configuration);
        return config != null ? ResourceWebNotes.siteJson(config, lookup, buildingClasses) : null;
    }

    /**
     * @return the display unit of the attribute of the row, {@code ""} if none or the row is not readable
     */
    static String unit(Long rowId, String attribute, ResourceWebModules.Lookup lookup, Store store) {
        if (rowId == null || attribute == null || lookup.readable(rowId) == null) return "";
        try {
            String unit = store.unit(rowId, attribute);
            return unit != null ? unit : "";
        } catch (Exception e) {
            logger.debug("Could not read the unit of {} of {}", attribute, rowId, e);
            return "";
        }
    }

    /**
     * Like the operator column of the Control Center's alarm table.
     */
    static String operator(String operator) {
        if (operator == null) return null;
        switch (operator) {
            case ">":
                return ">";
            case ">=":
            case "":
            case "≥":
                return "≥";
            case "=":
                return "=";
            case "!=":
            case "≠":
                return "≠";
            case "<":
                return "<";
            case "<=":
            case "≤":
                return "≤";
            default:
                return operator;
        }
    }

    /**
     * Like {@code Alarm.getTranslatedTypeName}.
     */
    static String typeName(AlarmType type, String language) {
        String key;
        switch (type) {
            case L1:
                key = "l1";
                break;
            case L2:
                key = "l2";
                break;
            case D1:
                key = "d1";
                break;
            case D2:
                key = "d2";
                break;
            case DYNAMIC:
                key = "dynamic";
                break;
            case STATIC:
                key = "static";
                break;
            case GAP:
                key = "gap";
                break;
            case PATTERN:
                key = "pattern";
                break;
            case PATTERN_DAY:
                key = "patternday";
                break;
            case NONE:
            default:
                key = "none";
        }
        String name = ResourceWebNotes.NoteTags.translate("plugin.alarm.table.translation." + key, language);
        return name != null ? name : type.name();
    }

    /**
     * Like {@code AlarmPlugin.getAlarm}: {@code 4} silent, {@code 2} standby, {@code 1} normal, else system.
     */
    static String logValueName(Integer logValue, String language) {
        String key;
        int value = logValue != null ? logValue : 0;
        switch (value) {
            case 4:
                key = "silent";
                break;
            case 2:
                key = "standby";
                break;
            case 1:
                key = "normal";
                break;
            case 0:
            default:
                key = "system";
        }
        String name = ResourceWebNotes.NoteTags.translate("plugin.alarm.table.alarm." + key, language);
        return name != null ? name : key;
    }

    // ---------------------------------------------------------------- navigation

    /**
     * @return {@code alarms}: number of readable, enabled configurations; {@code alarmsOpen}: number of open alarm
     * lines in the log file samples of the last {@link #DEFAULT_DAYS} days
     */
    /**
     * @return per site key ({@link ResourceWebModules#siteKey}) the number of configurations and of open alarms of the
     * last {@value #DEFAULT_DAYS} days, the site of an alarm as in the alarm list
     */
    static Map<String, int[]> countsBySite(ResourceWebModules.Lookup lookup, Store store, DateTime now) throws Exception {
        List<JsonObject> configurations = configurations(lookup, store);
        Map<String, int[]> counts = new LinkedHashMap<>();
        for (JsonObject configuration : configurations) {
            counts.computeIfAbsent(ResourceWebModules.siteKey(lookup.siteId(configuration)), k -> new int[2])[0]++;
        }
        Set<String> buildingClasses = ResourceWebRegisters.Classes.fromCache().withHeirs(ResourceWebNavigation.CLASS_BUILDING);
        Map<String, String> siteKeys = new HashMap<>();
        for (Line line : lines(configurations, store, now.minusDays(DEFAULT_DAYS), now)) {
            if (line.checked()) continue;
            Long rowId = line.json.getObject();
            long firstConfiguration = line.states.keySet().iterator().next();
            String key = siteKeys.computeIfAbsent(rowId + "/" + firstConfiguration, k -> {
                Map<String, Object> site = site(rowId, firstConfiguration, lookup, buildingClasses);
                return ResourceWebModules.siteKey(site != null ? site.get("id") : null);
            });
            counts.computeIfAbsent(key, k -> new int[2])[1]++;
        }
        return counts;
    }

    static Map<String, Object> moduleCounts(ResourceWebModules.Lookup lookup, Store store, DateTime now) {
        List<JsonObject> configurations = configurations(lookup, store);
        int open = 0;
        for (Line line : lines(configurations, store, now.minusDays(DEFAULT_DAYS), now)) {
            if (!line.checked()) open++;
        }
        Map<String, Object> modules = new LinkedHashMap<>();
        modules.put("alarms", configurations.size());
        modules.put("alarmsOpen", open);
        return modules;
    }
}
