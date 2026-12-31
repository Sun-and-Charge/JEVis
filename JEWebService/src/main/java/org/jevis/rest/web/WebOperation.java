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
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.classes.JC;
import org.jevis.commons.permission.SiteAreas;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.operation.DeviceCommand;
import org.jevis.commons.ws.sql.operation.DeviceCommandStore;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.math.BigDecimal;
import java.util.*;

/**
 * Tender point 14 "Steuerung" (docs/WRITE-BACK.md section 4): control points ("Steuerungen") of a site, commands to
 * write their value to a device, the audit "Steuerungsprotokoll", and the side of the JENotifier instances (claim, result,
 * heartbeat). The data access is {@link WebObjects.Env} (objects, rights, samples) and {@link Ops} (commands, user
 * log, the server-side writes of the setpoint row), so that the rules are tested without a database.
 */
final class WebOperation {

    private static final Logger logger = LogManager.getLogger(WebOperation.class);

    static final String CLASS_CONTROL_POINT = JC.ControlPoint.name;
    static final String CLASS_NOTIFIER = "JENotifier";
    static final String CLASS_DATA = "Data";
    static final String VALUE = "Value";
    static final List<String> CONNECTION_CLASSES = Collections.unmodifiableList(Arrays.asList("OPC UA Server", "MQTT Broker", "Modbus Master"));
    static final String NUMBER = "NUMBER";
    static final String BOOLEAN = "BOOLEAN";
    static final int PAGE = 500;
    static final int MAX_EXPORT = 100_000;
    static final int MAX_WAIT_SECONDS = 30;
    static final int CLAIM_SCAN = 200;
    static final String SOURCE_CC_DIRECT = "cc-direct";
    static final String SETPOINT_NOTE = "device";

    static final String CODE_NO_EXECUTE = "NO_EXECUTE";
    static final String CODE_DISABLED = "DISABLED";
    static final String CODE_INVALID_VALUE = "INVALID_VALUE";
    static final String CODE_OPEN_COMMAND = "OPEN_COMMAND";
    static final String CODE_UNREACHABLE = "NOTIFIER_UNREACHABLE";
    static final String CODE_NOT_AVAILABLE = "NOT_AVAILABLE";
    static final String CODE_NOT_CANCELLABLE = "NOT_CANCELLABLE";
    static final String CODE_NOT_A_NOTIFIER = "NOT_A_NOTIFIER";
    static final String CODE_NOT_CLAIMED = "NOT_CLAIMED";
    static final String CODE_TIMEOUT = "TIMEOUT";
    static final String CODE_SYS_ADMIN = "SYS_ADMIN";

    private WebOperation() {
    }

    /**
     * Commands, user log and the writes the server does on its own (no rights of the caller, no correction history).
     */
    interface Ops {
        DeviceCommandStore commands();

        /** execute right of the caller (Sys Admins: always) */
        boolean canExecute(JsonObject object);

        /** user_log entry DEVICE_WRITE of the caller, always written (also for Sys Admins and API keys) */
        void log(long objectId, String details);

        /** creates a row below the control point without checking the caller's rights */
        JsonObject createRow(long parent, String name, Map<String, String> localNames) throws Exception;

        /** writes the sample into "Value" of the row without rights check and without correction history */
        void writeValue(long rowId, JsonSample sample) throws Exception;

        /** account name of the caller */
        String account();

        long now();

        NotifierRegistry notifiers();

        /** whether the caller may change the direct release "Steuern" of the point ({@link OperationRelease}) */
        default boolean canRelease(JsonObject point) {
            return false;
        }

        /** a command was inserted: wake up the waiting JENotifier polls */
        default void signal() {
        }
    }

    // ---------------------------------------------------------------- settings

    /** the settings of a control point (attributes with the defaults of docs/WRITE-BACK.md section 1) */
    static final class Point {
        JsonObject object;
        Long connection;
        String address;
        String valueType = NUMBER;
        String dataType;
        String payload;
        boolean booleanAsNumber;
        boolean retain;
        Integer qos;
        Double min, max, step;
        String unit;
        String labelOn, labelOff;
        Long readBackRow;
        String readBackTopic;
        Long notifier;
        int timeout = DeviceCommand.DEFAULT_TIMEOUT_SECONDS;
        boolean confirm = true;
        boolean enabled = true;
    }

    static Point point(WebObjects.Env env, JsonObject object) {
        Map<String, String> values = new HashMap<>();
        List<JsonAttribute> attributes = env.attributes(object.getId());
        if (attributes != null) {
            for (JsonAttribute a : attributes) {
                if (a.getLatestValue() != null && a.getLatestValue().getValue() != null) values.put(a.getType(), a.getLatestValue().getValue());
            }
        }
        Point p = new Point();
        p.object = object;
        p.connection = targetId(values.get(JC.ControlPoint.a_Connection));
        p.address = blankToNull(values.get(JC.ControlPoint.a_Address));
        String type = blankToNull(values.get(JC.ControlPoint.a_ValueType));
        p.valueType = type != null && BOOLEAN.equalsIgnoreCase(type.trim()) ? BOOLEAN : NUMBER;
        p.dataType = blankToNull(values.get(JC.ControlPoint.a_DataType));
        p.payload = blankToNull(values.get(JC.ControlPoint.a_Payload));
        p.booleanAsNumber = bool(values.get(JC.ControlPoint.a_BooleanAsNumber), false);
        p.retain = bool(values.get(JC.ControlPoint.a_Retain), false);
        Double qos = number(values.get(JC.ControlPoint.a_QoS));
        p.qos = qos != null && qos >= 0 && qos <= 2 ? (int) Math.round(qos) : null;
        p.min = number(values.get(JC.ControlPoint.a_Minimum));
        p.max = number(values.get(JC.ControlPoint.a_Maximum));
        p.step = number(values.get(JC.ControlPoint.a_Step));
        p.unit = blankToNull(values.get(JC.ControlPoint.a_Unit));
        p.labelOn = blankToNull(values.get(JC.ControlPoint.a_LabelOn));
        p.labelOff = blankToNull(values.get(JC.ControlPoint.a_LabelOff));
        p.readBackRow = targetId(values.get(JC.ControlPoint.a_ReadBackRow));
        p.readBackTopic = blankToNull(values.get(JC.ControlPoint.a_ReadBackTopic));
        p.notifier = targetId(values.get(JC.ControlPoint.a_JENotifier));
        Double timeout = number(values.get(JC.ControlPoint.a_Timeout));
        p.timeout = timeout != null && timeout >= 1 ? (int) Math.min(3600, Math.round(timeout)) : DeviceCommand.DEFAULT_TIMEOUT_SECONDS;
        p.confirm = bool(values.get(JC.ControlPoint.a_Confirm), true);
        p.enabled = bool(values.get(JC.ControlPoint.a_Enabled), true);
        return p;
    }

    /** the object id of an object target ("123", "123:Value"), null if none */
    static Long targetId(String value) {
        if (value == null) return null;
        String text = value.trim();
        int colon = text.indexOf(':');
        if (colon >= 0) text = text.substring(0, colon).trim();
        try {
            long id = Long.parseLong(text);
            return id > 0 ? id : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String blankToNull(String text) {
        return text == null || text.trim().isEmpty() ? null : text.trim();
    }

    static boolean bool(String text, boolean fallback) {
        if (text == null || text.trim().isEmpty()) return fallback;
        String t = text.trim();
        return t.equalsIgnoreCase("true") || t.equals("1") || t.equals("1.0");
    }

    static Double number(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            double d = Double.parseDouble(text.trim());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Checks a requested value against the point (docs/WRITE-BACK.md section 3).
     *
     * @return the value as stored: a number with '.' and without trailing zeros, or {@code true}/{@code false}
     * @throws WebEdit.Stop {@code 400 INVALID_VALUE}
     */
    static String normalize(Point p, JsonNode value) throws WebEdit.Stop {
        if (value == null || value.isNull() || value.isMissingNode()) throw invalid("The value is missing");
        if (BOOLEAN.equals(p.valueType)) {
            if (value.isBoolean()) return String.valueOf(value.asBoolean());
            String t = value.isNumber() ? value.asText() : value.isTextual() ? value.asText().trim() : null;
            if (t != null) {
                if (t.equalsIgnoreCase("true") || t.equals("1")) return "true";
                if (t.equalsIgnoreCase("false") || t.equals("0")) return "false";
            }
            throw invalid("The value must be true or false (1 or 0)");
        }
        BigDecimal number;
        try {
            if (value.isNumber()) number = value.decimalValue();
            else if (value.isTextual() && value.asText().trim().matches("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?")) number = new BigDecimal(value.asText().trim());
            else throw invalid("The value must be a number with '.' as decimal separator");
        } catch (NumberFormatException e) {
            throw invalid("The value must be a number");
        }
        double d = number.doubleValue();
        if (!Double.isFinite(d)) throw invalid("The value must be a finite number");
        if (p.min != null && d < p.min - 1e-9) throw invalid("The value is below the minimum " + plain(p.min));
        if (p.max != null && d > p.max + 1e-9) throw invalid("The value is above the maximum " + plain(p.max));
        if (p.step != null && p.step > 0) {
            double base = p.min != null ? p.min : 0;
            double k = (d - base) / p.step;
            if (Math.abs(k - Math.rint(k)) > 1e-6) throw invalid("The value must be a multiple of the step " + plain(p.step)
                    + (p.min != null ? " from " + plain(p.min) : ""));
        }
        String text = number.compareTo(BigDecimal.ZERO) == 0 ? "0" : number.stripTrailingZeros().toPlainString();
        if (text.length() > DeviceCommand.MAX_VALUE_LENGTH) throw invalid("The value is too long");
        return text;
    }

    static String plain(double d) {
        return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
    }

    private static WebEdit.Stop invalid(String message) {
        return WebAdmin.stop(400, CODE_INVALID_VALUE, message);
    }

    // ---------------------------------------------------------------- objects

    static boolean isControlPoint(WebObjects.Ctx ctx, JsonObject object) {
        return object != null && ctx.isA(object.getJevisClass(), CLASS_CONTROL_POINT);
    }

    /** the readable control point outside the recycle bin, else {@code 404} */
    static JsonObject readablePoint(WebObjects.Ctx ctx, long id) throws WebEdit.Stop {
        JsonObject object = ctx.env.object(id);
        if (WebAdmin.deleted(object) || !ctx.env.canRead(object) || !isControlPoint(ctx, object)) {
            throw WebEdit.Stop.notFound("Control point not found");
        }
        return object;
    }

    /** the readable site (organisation or building) outside the recycle bin, else {@code 404} */
    static JsonObject readableSite(WebObjects.Env env, long id) throws WebEdit.Stop {
        JsonObject site = env.object(id);
        if (WebAdmin.deleted(site) || !env.canRead(site) || !WebAdmin.SITE_CLASSES.contains(site.getJevisClass())) {
            throw WebEdit.Stop.notFound("Site not found");
        }
        return site;
    }

    /** the parent, or for an object of the recycle bin the place it was deleted from */
    static Long placeOf(WebObjects.Env env, long id) {
        Long parent = env.parent(id);
        if (parent != null) return parent;
        List<Long> deletedFrom = env.deletedParents(id);
        return deletedFrom == null || deletedFrom.isEmpty() ? null : deletedFrom.get(0);
    }

    /** whether the object is the site or (also from the recycle bin) below it */
    static boolean below(WebObjects.Env env, long id, long site) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            if (current == site) return true;
            current = placeOf(env, current);
        }
        return false;
    }

    /** the nearest organisation or building above the object (also from the recycle bin) */
    static Long siteOf(WebObjects.Env env, long id) {
        Set<Long> seen = new HashSet<>();
        Long current = placeOf(env, id);
        while (current != null && seen.add(current)) {
            JsonObject object = env.object(current);
            if (object == null) return null;
            if (WebAdmin.SITE_CLASSES.contains(object.getJevisClass())) return current;
            current = placeOf(env, current);
        }
        return null;
    }

    /** names from the site of the object down to its parent, " / " separated */
    static String path(WebObjects.Ctx ctx, long id) {
        LinkedList<String> names = new LinkedList<>();
        Set<Long> seen = new HashSet<>();
        Long current = placeOf(ctx.env, id);
        while (current != null && seen.add(current)) {
            JsonObject object = ctx.env.object(current);
            if (object == null) break;
            names.addFirst(WebObjects.localName(object, ctx.lang));
            if (WebAdmin.SITE_CLASSES.contains(object.getJevisClass())) break;
            current = placeOf(ctx.env, current);
        }
        return String.join(" / ", names);
    }

    /** the readable control points (outside the recycle bin) at or below the site, all if the site is null */
    static List<JsonObject> points(WebObjects.Ctx ctx, Long site) {
        List<JsonObject> result = new ArrayList<>();
        for (JsonObject object : ctx.env.objects()) {
            if (WebAdmin.deleted(object) || !isControlPoint(ctx, object) || !ctx.env.canRead(object)) continue;
            if (site != null && !below(ctx.env, object.getId(), site)) continue;
            result.add(object);
        }
        result.sort(Comparator.comparing((JsonObject o) -> path(ctx, o.getId()), NaturalOrder.NAMES)
                .thenComparing(o -> WebObjects.localName(o, ctx.lang), NaturalOrder.NAMES).thenComparingLong(JsonObject::getId));
        return result;
    }

    /** the setpoint row: the child "Data" named "Sollwert", else the first child "Data"; null if none */
    static JsonObject setpointRow(WebObjects.Ctx ctx, long point) {
        JsonObject first = null;
        for (Long id : ctx.env.children(point)) {
            JsonObject child = ctx.env.object(id);
            if (WebAdmin.deleted(child) || !ctx.isA(child.getJevisClass(), CLASS_DATA)) continue;
            if (JC.ControlPoint.SETPOINT_ROW.equalsIgnoreCase(child.getName().trim())) return child;
            if (first == null) first = child;
        }
        return first;
    }

    private static Map<String, Object> latestValue(WebObjects.Env env, Long row) {
        if (row == null) return null;
        try {
            List<JsonSample> latest = env.latestSamples(row, VALUE, 1);
            if (latest == null || latest.isEmpty()) return null;
            JsonSample s = latest.get(0);
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("value", s.getValue());
            json.put("ts", WebEdit.iso(JsonFactory.sampleDTF.parseDateTime(s.getTs()).getMillis(), DateTimeZone.getDefault()));
            return json;
        } catch (Exception e) {
            logger.debug("Could not read the latest value of {}", row, e);
            return null;
        }
    }

    /** the reason a point cannot be operated now: DISABLED, NOTIFIER_UNREACHABLE or null */
    static String unavailable(Point p, Ops ops) {
        if (!p.enabled) return CODE_DISABLED;
        if (!ops.notifiers().reachable(p.notifier, ops.now())) return CODE_UNREACHABLE;
        return null;
    }

    static Map<String, Object> pointJson(WebObjects.Ctx ctx, Ops ops, Point p, DeviceCommand latest) {
        JsonObject o = p.object;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", o.getId());
        json.put("name", WebObjects.localName(o, ctx.lang));
        json.put("path", path(ctx, o.getId()));
        json.put("site", siteOf(ctx.env, o.getId()));
        json.put("valueType", p.valueType);
        json.put("unit", p.unit);
        json.put("min", p.min);
        json.put("max", p.max);
        json.put("step", p.step);
        Map<String, Object> labels = new LinkedHashMap<>();
        boolean de = "de".equals(ctx.lang);
        labels.put("on", p.labelOn != null ? p.labelOn : de ? "Ein" : "On");
        labels.put("off", p.labelOff != null ? p.labelOff : de ? "Aus" : "Off");
        json.put("labels", labels);
        json.put("enabled", p.enabled);
        json.put("confirm", p.confirm);
        json.put("canOperate", ops.canExecute(o));
        json.put("canEdit", ctx.env.canWrite(o));
        json.put("canRelease", ops.canRelease(o));
        json.put("connection", p.connection);
        json.put("notifier", p.notifier);
        json.put("unavailable", unavailable(p, ops));
        JsonObject row = setpointRow(ctx, o.getId());
        json.put("setpoint", latestValue(ctx.env, row != null ? row.getId() : null));
        /* the actual value only with read right on the Read Back Row (a deleted row counts as unreadable) */
        boolean actualHidden = false;
        if (p.readBackRow != null) {
            JsonObject readBack = ctx.env.object(p.readBackRow);
            actualHidden = readBack == null || WebAdmin.deleted(readBack) || !ctx.env.canRead(readBack);
        }
        json.put("actual", actualHidden ? null : latestValue(ctx.env, p.readBackRow));
        json.put("actualHidden", actualHidden);
        json.put("openCommand", latest != null && latest.isOpen() ? commandJson(latest) : null);
        Map<String, Object> last = null;
        if (latest != null) {
            last = new LinkedHashMap<>();
            last.put("status", latest.status);
            last.put("ts", WebEdit.iso(latest.finishedAt != null ? latest.finishedAt : latest.requestedAt, DateTimeZone.getDefault()));
            last.put("user", latest.requestedName);
            last.put("value", latest.value);
        }
        json.put("last", last);
        return json;
    }

    static Map<String, Object> commandJson(DeviceCommand c) {
        DateTimeZone zone = DateTimeZone.getDefault();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", c.id);
        json.put("point", c.writePoint);
        json.put("site", c.site);
        json.put("value", c.value);
        json.put("status", c.status);
        json.put("final", !c.isOpen());
        json.put("userId", c.requestedBy);
        json.put("user", c.requestedName);
        json.put("requestedAt", WebEdit.iso(c.requestedAt, zone));
        json.put("source", c.source);
        json.put("reason", c.reason);
        json.put("notifier", c.notifier);
        json.put("claimedAt", c.claimedAt != null ? WebEdit.iso(c.claimedAt, zone) : null);
        json.put("finishedAt", c.finishedAt != null ? WebEdit.iso(c.finishedAt, zone) : null);
        json.put("oldValue", c.oldValue);
        json.put("readbackValue", c.readbackValue);
        json.put("message", c.message);
        json.put("target", c.target);
        json.put("timeout", c.timeoutSeconds);
        return json;
    }

    private static void sweep(Ops ops) {
        try {
            ops.commands().sweep(ops.now());
        } catch (Exception e) {
            logger.error("Could not check the timeouts of the device commands", e);
        }
    }

    private static void requireTable(Ops ops) throws WebEdit.Stop {
        if (!ops.commands().isAvailable()) {
            throw WebAdmin.stop(503, CODE_NOT_AVAILABLE, "The table device_command is missing (database migration V19)");
        }
    }

    /**
     * The navigation count (docs/WEB-API.md point 14): {@code operation} = number of readable control points outside the
     * recycle bin; the web app hides "Steuerung" when it is 0 for the chosen scope.
     */
    static Map<String, Object> moduleCounts(Collection<JsonObject> readable) {
        int count = 0;
        for (JsonObject object : readable) {
            if (CLASS_CONTROL_POINT.equals(object.getJevisClass()) && !WebAdmin.deleted(object)) count++;
        }
        return Collections.singletonMap("operation", count);
    }

    // ---------------------------------------------------------------- people

    /** {@code GET /web/operation?site=}: the readable control points */
    static Map<String, Object> list(WebObjects.Ctx ctx, Ops ops, Long site) throws Exception {
        if (site != null) readableSite(ctx.env, site);
        List<JsonObject> points = points(ctx, site);
        Map<Long, DeviceCommand> latest = new HashMap<>();
        if (ops.commands().isAvailable() && !points.isEmpty()) {
            sweep(ops);
            List<Long> ids = new ArrayList<>();
            for (JsonObject p : points) ids.add(p.getId());
            latest = ops.commands().latest(ids);
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject object : points) list.add(pointJson(ctx, ops, point(ctx.env, object), latest.get(object.getId())));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("site", site);
        result.put("points", list);
        result.put("available", ops.commands().isAvailable());
        JsonObject directory = site != null ? directory(ctx, site) : null;
        result.put("directory", directory != null ? directory.getId() : null);
        result.put("directoryName", directory != null ? WebObjects.localName(directory, ctx.lang) : null);
        return result;
    }

    /**
     * The site's "Control Point Directory" for "Neue Steuerung": the topmost one whose nearest site is this site and
     * below which the caller may create control points; null if none.
     */
    static JsonObject directory(WebObjects.Ctx ctx, long site) {
        JsonObject best = null;
        int bestDepth = Integer.MAX_VALUE;
        for (JsonObject object : ctx.env.objects()) {
            if (WebAdmin.deleted(object) || !SiteAreas.CLASS_CONTROL_POINT_DIRECTORY.equals(object.getJevisClass())) continue;
            if (!ctx.env.canRead(object) || !ctx.env.canCreate(object, CLASS_CONTROL_POINT)) continue;
            Long nearest = siteOf(ctx.env, object.getId());
            if (nearest == null || nearest != site) continue;
            int depth = 0;
            Set<Long> seen = new HashSet<>();
            for (Long p = ctx.env.parent(object.getId()); p != null && seen.add(p) && p != site; p = ctx.env.parent(p)) depth++;
            if (depth < bestDepth || depth == bestDepth && best != null && object.getId() < best.getId()) {
                best = object;
                bestDepth = depth;
            }
        }
        return best;
    }

    /** the details of the user log entries: {@code value=…, status=…, command=…} */
    static String details(String value, String status, Object command, String extra) {
        return "value=" + value + ", status=" + status + ", command=" + (command != null ? command : "-")
                + (extra != null && !extra.isEmpty() ? ", " + extra : "");
    }

    /**
     * {@code POST /web/operation/{id}/commands {value, reason?, source?}}: 202 with the command; 400 invalid value,
     * 403 no execute right, 404 unknown point, 409 open command, 423 disabled, 503 JENotifier unreachable.
     * Every request on an existing point is logged (DEVICE_WRITE), refused ones with {@code status=REFUSED_<code>}.
     */
    static WebEdit.Reply request(WebObjects.Ctx ctx, Ops ops, long id, JsonNode body) throws Exception {
        JsonObject object = readablePoint(ctx, id);
        JsonNode valueNode = body.get("value");
        String given = valueNode == null || valueNode.isNull() ? null : DeviceCommand.truncate(valueNode.asText(), DeviceCommand.MAX_VALUE_LENGTH);
        Point p = point(ctx.env, object);
        try {
            if (!ops.canExecute(object)) throw WebAdmin.stop(403, CODE_NO_EXECUTE, "Operating this control point needs the execute right on it");
            if (!p.enabled) throw WebAdmin.stop(423, CODE_DISABLED, "The control point is disabled");
            String value = normalize(p, valueNode);
            requireTable(ops);
            sweep(ops);
            DeviceCommand open = ops.commands().open(id);
            if (open != null) {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("code", CODE_OPEN_COMMAND);
                error.put("message", "The control point has an open command");
                error.put("command", commandJson(open));
                throw new WebEdit.Stop(new WebEdit.Reply(409, error));
            }
            if (!ops.notifiers().reachable(p.notifier, ops.now())) {
                throw WebAdmin.stop(503, CODE_UNREACHABLE, "JENotifier is not reachable (no heartbeat for two minutes)");
            }
            String reason = WebEdit.text(body, "reason");
            reason = reason == null || reason.trim().isEmpty() ? null : DeviceCommand.truncate(reason.trim(), DeviceCommand.MAX_REASON_LENGTH);
            DeviceCommand c = new DeviceCommand();
            c.writePoint = id;
            c.site = siteOf(ctx.env, id);
            c.value = value;
            c.requestedBy = ctx.env.userId();
            c.requestedName = ops.account();
            c.requestedAt = ops.now();
            c.source = source(body, ctx.env.interactive());
            c.reason = reason;
            c.status = DeviceCommand.PENDING;
            c.target = (p.connection != null ? String.valueOf(p.connection) : "-") + ":" + (p.address != null ? p.address : "");
            c.timeoutSeconds = p.timeout;
            ops.commands().insert(c);
            ops.log(id, details(value, c.status, c.id, "source=" + c.source));
            ops.signal();
            return new WebEdit.Reply(202, commandJson(c));
        } catch (WebEdit.Stop stop) {
            Object code = stop.reply.body instanceof Map ? ((Map<?, ?>) stop.reply.body).get("code") : null;
            ops.log(id, details(given, "REFUSED_" + (code != null ? code : stop.reply.status), null, null));
            throw stop;
        }
    }

    /** the source named by the client if allowed, else {@code web} (people) or {@code api} (API keys) */
    static String source(JsonNode body, boolean interactive) {
        JsonNode node = body.get("source");
        String given = node != null && node.isTextual() ? node.asText().trim().toLowerCase(Locale.ROOT) : null;
        if (given != null && DeviceCommand.REQUEST_SOURCES.contains(given)) return given;
        return interactive ? DeviceCommand.SOURCE_WEB : DeviceCommand.SOURCE_API;
    }

    /** the command if the caller can read its control point (also from the recycle bin), else {@code 404} */
    static DeviceCommand visibleCommand(WebObjects.Ctx ctx, Ops ops, long commandId) throws Exception {
        requireTable(ops);
        sweep(ops);
        DeviceCommand c = ops.commands().get(commandId);
        JsonObject point = c != null ? ctx.env.object(c.writePoint) : null;
        if (point == null || !ctx.env.canRead(point)) throw WebEdit.Stop.notFound("Command not found");
        return c;
    }

    /** {@code GET /web/operation/commands/{id}} */
    static Map<String, Object> command(WebObjects.Ctx ctx, Ops ops, long commandId) throws Exception {
        return commandJson(visibleCommand(ctx, ops, commandId));
    }

    /** {@code DELETE /web/operation/commands/{id}}: cancels a PENDING command (same user or execute right on the point) */
    static WebEdit.Reply cancel(WebObjects.Ctx ctx, Ops ops, long commandId) throws Exception {
        DeviceCommand c = visibleCommand(ctx, ops, commandId);
        JsonObject point = ctx.env.object(c.writePoint);
        if (c.requestedBy != ctx.env.userId() && !ops.canExecute(point)) {
            throw WebAdmin.stop(403, CODE_NO_EXECUTE, "Only the requesting user or users who may operate the point can cancel the command");
        }
        if (!ops.commands().cancel(commandId, ops.now())) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", CODE_NOT_CANCELLABLE);
            error.put("message", "Only pending commands can be cancelled");
            error.put("command", commandJson(ops.commands().get(commandId)));
            return new WebEdit.Reply(409, error);
        }
        DeviceCommand cancelled = ops.commands().get(commandId);
        ops.log(c.writePoint, details(c.value, DeviceCommand.CANCELLED, c.id, null));
        return WebEdit.Reply.ok(commandJson(cancelled));
    }

    /** the query of the Steuerungsprotokoll */
    static final class LogQuery {
        Long site;
        Long point;
        Long from, until;
        List<String> statuses = new ArrayList<>();
        Long before;
        int limit = PAGE;
    }

    static LogQuery logQuery(Long site, Long point, String from, String until, String status, Long before) throws WebEdit.Stop {
        LogQuery q = new LogQuery();
        q.site = site;
        q.point = point;
        q.from = from == null || from.trim().isEmpty() ? null : WebEdit.timestamp(from, DateTimeZone.getDefault(), "from").getMillis();
        q.until = until == null || until.trim().isEmpty() ? null : WebEdit.timestamp(until, DateTimeZone.getDefault(), "until").getMillis();
        if (status != null) {
            for (String s : status.split("[,;\\s]+")) {
                if (s.trim().isEmpty()) continue;
                String upper = s.trim().toUpperCase(Locale.ROOT);
                if (!DeviceCommand.STATUSES.contains(upper)) throw WebEdit.Stop.badRequest("Invalid status " + s);
                q.statuses.add(upper);
            }
        }
        q.before = before;
        return q;
    }

    /** the commands of the query the caller may see (read right on the point, also in the recycle bin), newest first */
    static List<DeviceCommand> logEntries(WebObjects.Ctx ctx, Ops ops, LogQuery q) throws Exception {
        requireTable(ops);
        sweep(ops);
        if (q.site != null) readableSite(ctx.env, q.site);
        Set<Long> points = new LinkedHashSet<>();
        if (q.point != null) {
            JsonObject object = ctx.env.object(q.point);
            if (object == null || !ctx.env.canRead(object) || !isControlPoint(ctx, object)) throw WebEdit.Stop.notFound("Control point not found");
            if (q.site == null || below(ctx.env, q.point, q.site)) points.add(q.point);
        } else {
            for (JsonObject object : ctx.env.objects()) {
                if (!isControlPoint(ctx, object) || !ctx.env.canRead(object)) continue;
                if (q.site != null && !below(ctx.env, object.getId(), q.site)) continue;
                points.add(object.getId());
            }
        }
        if (points.isEmpty()) return new ArrayList<>();
        DeviceCommand.Filter f = new DeviceCommand.Filter();
        f.points = points;
        f.from = q.from;
        f.until = q.until;
        f.statuses = q.statuses;
        f.beforeId = q.before;
        f.limit = q.limit;
        return ops.commands().query(f);
    }

    /** {@code GET /web/operation/log?format=json}: one page of 500, {@code next} = the {@code before} of the next page */
    static Map<String, Object> log(WebObjects.Ctx ctx, Ops ops, LogQuery q) throws Exception {
        q.limit = PAGE;
        List<DeviceCommand> entries = logEntries(ctx, ops, q);
        List<Map<String, Object>> list = new ArrayList<>();
        Map<Long, String> names = new HashMap<>();
        for (DeviceCommand c : entries) {
            Map<String, Object> json = commandJson(c);
            json.put("pointName", names.computeIfAbsent(c.writePoint, id -> pointName(ctx, id)));
            json.put("pointPath", ctx.env.object(c.writePoint) != null ? path(ctx, c.writePoint) : null);
            list.add(json);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("commands", list);
        result.put("next", entries.size() == PAGE ? entries.get(entries.size() - 1).id : null);
        return result;
    }

    static String pointName(WebObjects.Ctx ctx, long id) {
        JsonObject object = ctx.env.object(id);
        return object != null ? WebObjects.localName(object, ctx.lang) : String.valueOf(id);
    }

    static List<String> logHeaders(String language) {
        return "de".equals(language)
                ? Arrays.asList("Zeit", "Steuerung", "Pfad", "Benutzer", "Quelle", "Wert", "Alter Wert", "Rückmeldung", "Status",
                "Meldung", "Begründung", "Befehl", "Beendet")
                : Arrays.asList("Time", "Control point", "Path", "User", "Source", "Value", "Old value", "Read back", "Status",
                "Message", "Reason", "Command", "Finished");
    }

    static List<Object> logCells(WebObjects.Ctx ctx, DeviceCommand c) {
        DateTimeZone zone = DateTimeZone.getDefault();
        return Arrays.asList(new DateTime(c.requestedAt, zone), pointName(ctx, c.writePoint),
                ctx.env.object(c.writePoint) != null ? path(ctx, c.writePoint) : null, c.requestedName, c.source, c.value,
                c.oldValue, c.readbackValue, c.status, c.message, c.reason, c.id, c.finishedAt != null ? new DateTime(c.finishedAt, zone) : null);
    }

    /** the whole matching range (at most {@link #MAX_EXPORT} commands) for CSV and XLSX */
    static List<DeviceCommand> exportEntries(WebObjects.Ctx ctx, Ops ops, LogQuery q) throws Exception {
        List<DeviceCommand> all = new ArrayList<>();
        q.limit = 5000;
        while (all.size() < MAX_EXPORT) {
            List<DeviceCommand> page = logEntries(ctx, ops, q);
            all.addAll(page);
            if (page.size() < q.limit) break;
            q.before = page.get(page.size() - 1).id;
        }
        return all.size() > MAX_EXPORT ? all.subList(0, MAX_EXPORT) : all;
    }

    /** {@code GET /web/operation/connections?site=}: the readable connection data sources for the picker */
    static Map<String, Object> connections(WebObjects.Ctx ctx, Long site) throws Exception {
        if (site != null) readableSite(ctx.env, site);
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject object : ctx.env.objects()) {
            if (WebAdmin.deleted(object) || !ctx.env.canRead(object)) continue;
            String kind = null;
            for (String cls : CONNECTION_CLASSES) if (ctx.isA(object.getJevisClass(), cls)) kind = cls;
            if (kind == null) continue;
            if (site != null && !below(ctx.env, object.getId(), site)) continue;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", object.getId());
            json.put("name", WebObjects.localName(object, ctx.lang));
            json.put("className", object.getJevisClass());
            json.put("kind", kind);
            json.put("path", path(ctx, object.getId()));
            list.add(json);
        }
        list.sort(Comparator.comparing((Map<String, Object> m) -> (String) m.get("path"), NaturalOrder.NAMES)
                .thenComparing(m -> (String) m.get("name"), NaturalOrder.NAMES));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("connections", list);
        return result;
    }

    /**
     * {@code POST /web/operation/direct-log {connection?, address, value, message?}}: the CC OPC browser "Wert setzen"
     * (commissioning, Sys Admins only) logs DEVICE_WRITE with source {@code cc-direct}.
     */
    static WebEdit.Reply directLog(WebObjects.Ctx ctx, Ops ops, JsonNode body) throws Exception {
        if (!ctx.env.sysAdmin()) throw WebAdmin.stop(403, CODE_SYS_ADMIN, "Only Sys Admins write values directly");
        String address = WebEdit.text(body, "address");
        if (address == null || address.trim().isEmpty()) throw WebEdit.Stop.badRequest("address missing");
        JsonNode valueNode = body.get("value");
        if (valueNode == null || valueNode.isNull()) throw WebEdit.Stop.badRequest("value missing");
        JsonNode connectionNode = body.get("connection");
        Long connection = connectionNode != null && connectionNode.canConvertToLong() ? connectionNode.asLong() : null;
        String message = WebEdit.text(body, "message");
        String value = DeviceCommand.truncate(valueNode.asText(), DeviceCommand.MAX_VALUE_LENGTH);
        String extra = "source=" + SOURCE_CC_DIRECT + ", connection=" + (connection != null ? connection : "-") + ", address="
                + DeviceCommand.truncate(address.trim(), 200) + (message != null && !message.trim().isEmpty()
                ? ", message=" + DeviceCommand.truncate(message.trim(), 200) : "");
        String status = body.hasNonNull("status") && body.get("status").isTextual()
                ? DeviceCommand.truncate(body.get("status").asText().trim().toUpperCase(Locale.ROOT), 12) : "DIRECT";
        ops.log(connection != null ? connection : 0L, details(value, status, null, extra));
        return WebEdit.Reply.noContent();
    }

    // ---------------------------------------------------------------- JENotifier

    /** the JENotifier service object the caller reads, else {@code 404}; another class answers {@code 400} */
    static JsonObject notifierService(WebObjects.Ctx ctx, long serviceId) throws WebEdit.Stop {
        JsonObject service = ctx.env.object(serviceId);
        if (WebAdmin.deleted(service) || !ctx.env.canRead(service)) throw WebEdit.Stop.notFound("Service not found");
        if (!ctx.isA(service.getJevisClass(), CLASS_NOTIFIER)) {
            throw WebAdmin.stop(400, CODE_NOT_A_NOTIFIER, "The service object is no JENotifier");
        }
        return service;
    }

    /** attribute "Default" of the service object: missing or empty = true */
    static boolean isDefault(WebObjects.Env env, long serviceId) {
        List<JsonAttribute> attributes = env.attributes(serviceId);
        if (attributes != null) {
            for (JsonAttribute a : attributes) {
                if (JC.Service.JENotifier.a_Default.equals(a.getType())) {
                    return a.getLatestValue() == null || bool(a.getLatestValue().getValue(), true);
                }
            }
        }
        return true;
    }

    /** whether the instance serves the point: its JENotifier, or for points without one a default instance */
    static boolean assigned(Point p, long serviceId, boolean serviceIsDefault) {
        return p.notifier != null ? p.notifier == serviceId : serviceIsDefault;
    }

    /**
     * Claims the PENDING commands of the instance atomically (one {@code UPDATE … WHERE status='PENDING'} each) and
     * returns them in the JSON the JENotifier reads ({@code org.jevis.jenotifier.command.Command#fromJson}).
     */
    static List<Map<String, Object>> claim(WebObjects.Ctx ctx, Ops ops, long serviceId) throws Exception {
        notifierService(ctx, serviceId);
        List<Map<String, Object>> result = new ArrayList<>();
        if (!ops.commands().isAvailable()) return result;
        sweep(ops);
        boolean serviceIsDefault = isDefault(ctx.env, serviceId);
        for (DeviceCommand c : ops.commands().pending(CLAIM_SCAN)) {
            JsonObject object = ctx.env.object(c.writePoint);
            if (object == null || WebAdmin.deleted(object)) {
                /* fallback to the cancel in SQLDataSource.markAsDeletedObject/deleteObject: never hand out such a command */
                if (ops.commands().cancelForPoints(Collections.singleton(c.writePoint), ops.now()) > 0) {
                    ops.log(c.writePoint, "value=" + c.value + ", status=CANCELLED, command=" + c.id + ", message="
                            + DeviceCommand.POINT_DELETED_MESSAGE);
                }
                continue;
            }
            if (!isControlPoint(ctx, object)) continue;
            Point p = point(ctx.env, object);
            if (!assigned(p, serviceId, serviceIsDefault)) continue;
            if (!ops.commands().claim(c.id, serviceId, ops.now())) continue;
            result.add(notifierJson(ctx, c, p));
        }
        return result;
    }

    /** one claimed command for the JENotifier (docs/WRITE-BACK.md "JENotifier command JSON") */
    static Map<String, Object> notifierJson(WebObjects.Ctx ctx, DeviceCommand c, Point p) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", c.id);
        json.put("value", c.value);
        Map<String, Object> cp = new LinkedHashMap<>();
        cp.put("id", c.writePoint);
        cp.put("name", WebObjects.localName(p.object, "de"));
        cp.put("valueType", p.valueType);
        cp.put("dataType", p.dataType);
        cp.put("address", p.address);
        cp.put("payload", p.payload);
        cp.put("booleanAsNumber", p.booleanAsNumber);
        cp.put("retain", p.retain);
        cp.put("qos", p.qos);
        cp.put("readBackTopic", p.readBackTopic);
        cp.put("timeout", c.timeoutSeconds);
        json.put("controlPoint", cp);
        Map<String, Object> connection = null;
        if (p.connection != null) {
            connection = new LinkedHashMap<>();
            connection.put("id", p.connection);
            JsonObject object = ctx.env.object(p.connection);
            connection.put("className", object != null ? object.getJevisClass() : null);
        }
        json.put("connection", connection);
        return json;
    }

    /**
     * {@code POST /web/notifier/{serviceId}/commands/{id}/result {status, oldValue, readbackValue, message}}: WRITTEN
     * stores the value in the setpoint row; a result after the timeout is kept in the message ({@code 409 TIMEOUT}).
     */
    static WebEdit.Reply result(WebObjects.Ctx ctx, Ops ops, long serviceId, long commandId, JsonNode body) throws Exception {
        notifierService(ctx, serviceId);
        requireTable(ops);
        String status = WebEdit.text(body, "status");
        status = status != null ? status.trim().toUpperCase(Locale.ROOT) : null;
        if (!DeviceCommand.WRITTEN.equals(status) && !DeviceCommand.FAILED.equals(status)) {
            throw WebEdit.Stop.badRequest("status must be WRITTEN or FAILED");
        }
        String oldValue = optionalText(body, "oldValue");
        String readback = optionalText(body, "readbackValue");
        String message = optionalText(body, "message");
        sweep(ops);
        DeviceCommand before = ops.commands().get(commandId);
        if (before == null) throw WebEdit.Stop.notFound("Command not found");
        long now = ops.now();
        DeviceCommandStore.Finish finish = ops.commands().finish(commandId, serviceId, status, oldValue, readback, message, now);
        DeviceCommand after = ops.commands().get(commandId);
        if (finish == DeviceCommandStore.Finish.REFUSED) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", CODE_NOT_CLAIMED);
            error.put("message", "The command is not claimed by this JENotifier");
            error.put("status", after.status);
            return new WebEdit.Reply(409, error);
        }
        ops.log(after.writePoint, details(after.value, finish == DeviceCommandStore.Finish.LATE ? "LATE_" + status : status, after.id,
                message != null ? "message=" + DeviceCommand.truncate(message, 200) : null));
        if (finish == DeviceCommandStore.Finish.LATE) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", CODE_TIMEOUT);
            error.put("message", "The command had timed out; the result is kept in its message");
            error.put("command", commandJson(after));
            return new WebEdit.Reply(409, error);
        }
        if (DeviceCommand.WRITTEN.equals(status)) {
            try {
                storeSetpoint(ctx, ops, after, now);
            } catch (Exception e) {
                logger.error("Could not store the setpoint of command {} in the setpoint row of {}", commandId, after.writePoint, e);
            }
        }
        return WebEdit.Reply.ok(commandJson(after));
    }

    private static String optionalText(JsonNode body, String field) {
        JsonNode node = body.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    /** the value of a WRITTEN command into the "Sollwert" row (created if missing), time stamp = finished_at */
    static void storeSetpoint(WebObjects.Ctx ctx, Ops ops, DeviceCommand c, long finishedAt) throws Exception {
        JsonObject point = ctx.env.object(c.writePoint);
        if (point == null || WebAdmin.deleted(point)) return;
        JsonObject row = setpointRow(ctx, c.writePoint);
        if (row == null) {
            Map<String, String> names = new LinkedHashMap<>();
            names.put("de", JC.ControlPoint.SETPOINT_ROW);
            names.put("en", "Setpoint");
            row = ops.createRow(c.writePoint, JC.ControlPoint.SETPOINT_ROW, names);
        }
        String value = c.value;
        if ("true".equalsIgnoreCase(value)) value = "1";
        else if ("false".equalsIgnoreCase(value)) value = "0";
        ops.writeValue(row.getId(), WebEdit.sample(new DateTime(finishedAt), value, SETPOINT_NOTE));
    }

    /** {@code POST /web/notifier/{serviceId}/heartbeat {version, host, drivers}} */
    static Map<String, Object> heartbeat(WebObjects.Ctx ctx, Ops ops, long serviceId, JsonNode body) throws Exception {
        notifierService(ctx, serviceId);
        List<String> drivers = new ArrayList<>();
        JsonNode list = body.get("drivers");
        if (list != null && list.isArray()) for (JsonNode d : list) if (d.isTextual()) drivers.add(DeviceCommand.truncate(d.asText(), 64));
        boolean serviceIsDefault = isDefault(ctx.env, serviceId);
        ops.notifiers().record(serviceId, DeviceCommand.truncate(optionalText(body, "version"), 64),
                DeviceCommand.truncate(optionalText(body, "host"), 255), drivers, serviceIsDefault, ops.now());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("serviceId", serviceId);
        result.put("default", serviceIsDefault);
        return result;
    }
}
