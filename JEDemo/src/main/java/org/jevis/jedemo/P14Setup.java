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
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.api.JEVisUnit;
import org.jevis.commons.classes.JC;
import org.jevis.commons.unit.JEVisUnitImp;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonUnit;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Demo setup of tender point 14 (option {@code -o p14Setup=dryrun|apply}, single mode with the demo organisation,
 * docs/WRITE-BACK.md section 9): below the site "Musterwerk"
 * <ul>
 *     <li>the Control Point Directory "Steuerungen" (an existing one of the site is used),</li>
 *     <li>the control points "Heizung Verwaltung – Sollwert" (NUMBER 16–24 °C, step 0.5) and "Lüftung Halle – Freigabe"
 *     (BOOLEAN Ein/Aus) on the demo MQTT broker (the point 13 demo source), each with its child Data "Sollwert",</li>
 *     <li>two MQTT channels on that broker for the state topics of the demo control device ({@link ControlDevice}),
 *     writing into two new Data rows (with Clean Data if the existing demo channels' rows have one) next to the rows of
 *     the existing demo channels; these rows are the "Read Back Row" of the points.</li>
 * </ul>
 * Rights and site areas are not changed: "Bedienung = Bedienen" for demo-verwalter is a manual step on the web page
 * "Freigaben" (the area setup creates the group "Musterwerk – Bedienung" there). Each step looks up its result by
 * name (channels by topic) first, so a second run does nothing; the dry run only reports.
 */
public final class P14Setup {

    public static final String DRY_RUN = "dryrun";
    public static final String APPLY = "apply";

    static final String SITE = "Musterwerk";
    static final String CLASS_BUILDING = "Building";
    static final String CLASS_DIRECTORY = "Control Point Directory";
    static final String CLASS_POINT = JC.ControlPoint.name;
    static final String CLASS_BROKER = "MQTT Broker";
    static final String CLASS_CHANNEL = "MQTT Channel";
    static final String CLASS_DATA = "Data";
    static final String CLASS_DATA_DIRECTORY = "Data Directory";
    static final String CLASS_CLEAN_DATA = "Clean Data";
    static final String CLASS_LINK = "Link";
    static final String DIRECTORY = "Steuerungen";
    static final String A_TOPIC = "Topic";
    static final String A_TARGET = "Target ID";
    static final String A_FORMAT = "Format";
    static final String A_TEXT_MAPPING = "Text Mapping";
    static final String A_PERIOD = "Period";
    static final String A_VALUE = "Value";
    /** the read-back rows receive a value only when the device reports one: no fixed period */
    static final String ASYNC_PERIOD = "PT0S";
    static final String OPERATOR = "demo-verwalter";

    private static final Logger logger = LogManager.getLogger(P14Setup.class);

    /** one control point of the demo with its read-back channel and row */
    static final class Demo {
        final ControlDevice.Point device;
        final String name;
        final String rowName;
        final Map<String, String> values = new LinkedHashMap<>();
        /** unit of "Value" of the read-back row (the point's unit), null for none */
        String rowUnit;

        Demo(ControlDevice.Point device, String name, String rowName) {
            this.device = device;
            this.name = name;
            this.rowName = rowName;
        }

        Demo set(String attribute, String value) {
            values.put(attribute, value);
            return this;
        }

        Demo rowUnit(String unit) {
            rowUnit = unit;
            return this;
        }
    }

    static final List<Demo> POINTS = Collections.unmodifiableList(java.util.Arrays.asList(
            common(new Demo(ControlDevice.HEATING, "Heizung Verwaltung – Sollwert", "Heizung Verwaltung – Sollwert (Rückmeldung)"))
                    .set(JC.ControlPoint.a_ValueType, "NUMBER")
                    .set(JC.ControlPoint.a_Minimum, "16")
                    .set(JC.ControlPoint.a_Maximum, "24")
                    .set(JC.ControlPoint.a_Step, "0.5")
                    .set(JC.ControlPoint.a_Unit, "°C")
                    .rowUnit("°C"),
            common(new Demo(ControlDevice.VENTILATION, "Lüftung Halle – Freigabe", "Lüftung Halle – Freigabe (Rückmeldung)"))
                    .set(JC.ControlPoint.a_ValueType, "BOOLEAN")
                    .set(JC.ControlPoint.a_LabelOn, "Ein")
                    .set(JC.ControlPoint.a_LabelOff, "Aus")
                    .set(JC.ControlPoint.a_BooleanAsNumber, "false")));

    private static Demo common(Demo d) {
        return d.set(JC.ControlPoint.a_Address, d.device.setTopic())
                .set(JC.ControlPoint.a_ReadBackTopic, d.device.stateTopic())
                .set(JC.ControlPoint.a_Payload, "{value}")
                .set(JC.ControlPoint.a_Retain, "false")
                .set(JC.ControlPoint.a_QoS, "1")
                .set(JC.ControlPoint.a_Timeout, "30")
                .set(JC.ControlPoint.a_Confirm, "true")
                .set(JC.ControlPoint.a_Enabled, "true");
    }

    /** a light copy of the object tree for planning (built from the data source, or by tests) */
    static final class Node {
        final long id;
        final String name;
        final String cls;
        Node parent;
        final List<Node> children = new ArrayList<>();
        /** latest values of the attributes the plan reads (MQTT Channel: Topic, Target ID) */
        final Map<String, String> values = new HashMap<>();
        /** Data: label of the input unit of "Value", null if none */
        String unit;

        Node(long id, String name, String cls) {
            this.id = id;
            this.name = name;
            this.cls = cls;
        }

        Node add(Node child) {
            child.parent = this;
            children.add(child);
            return child;
        }

        Node set(String attribute, String value) {
            values.put(attribute, value);
            return this;
        }

        Node unit(String label) {
            unit = label;
            return this;
        }
    }

    /** the unit of "Value" of a row: an existing object or the result of an earlier step */
    static final class UnitStep {
        final Long objectId;
        final Integer step;
        final String unit;

        UnitStep(Long objectId, Integer step, String unit) {
            this.objectId = objectId;
            this.step = step;
            this.unit = unit;
        }
    }

    /** the id of an object created by an earlier step, plus a suffix (e.g. ":Value" for a target) */
    static final class StepRef {
        final int step;
        final String suffix;

        StepRef(int step, String suffix) {
            this.step = step;
            this.suffix = suffix;
        }
    }

    /** one object to create with its settings; the parent is an existing object or the result of an earlier step */
    static final class Step {
        final String cls;
        final String name;
        final Long parentId;
        final Integer parentStep;
        /** attribute → String or {@link StepRef} */
        final Map<String, Object> values = new LinkedHashMap<>();

        Step(String cls, String name, Long parentId, Integer parentStep) {
            this.cls = cls;
            this.name = name;
            this.parentId = parentId;
            this.parentStep = parentStep;
        }
    }

    /** the plan: steps to write plus report lines (CREATE/SKIP/INFO/WARN/PROBLEM/MANUAL) */
    static final class Plan {
        final List<Step> steps = new ArrayList<>();
        final List<UnitStep> units = new ArrayList<>();
        final List<String> lines = new ArrayList<>();
        final List<String> manual = new ArrayList<>();
        int problems;

        void line(String kind, String text) {
            lines.add(String.format("%-6s %s", kind, text));
        }

        void problem(String text) {
            problems++;
            line("PROBLEM", text);
        }

        void manual(String text) {
            manual.add(text);
            line("MANUAL", text);
        }

        int create(Step step, String text) {
            steps.add(step);
            line("CREATE", text);
            return steps.size() - 1;
        }

        void unit(UnitStep step, String text) {
            units.add(step);
            line("UNIT", text);
        }
    }

    private final JEVisDataSource ds;
    private final boolean apply;
    private final List<String> report = new ArrayList<>();
    private final List<String> manual = new ArrayList<>();
    private int problems;
    private Long broker;

    public P14Setup(JEVisDataSource ds, boolean apply) {
        this.ds = ds;
        this.apply = apply;
    }

    /** the MQTT Broker to use when the organisation has more than one ({@code -o p14Broker=<id>}) */
    public void setBroker(Long broker) {
        this.broker = broker;
    }

    public List<String> getReport() {
        return report;
    }

    public List<String> getManualSteps() {
        return manual;
    }

    public int getProblems() {
        return problems;
    }

    /** writes the report as text file, returns its path */
    public Path write(Path dir, String name) throws IOException {
        Files.createDirectories(dir);
        Path file = dir.resolve(name + ".txt");
        Files.write(file, report, StandardCharsets.UTF_8);
        return file;
    }

    /**
     * @param service the JEDemo service object (to check the switch of the control device), may be null
     */
    public void run(long organisationId, JEVisObject service) throws JEVisException {
        log("INFO", (apply ? "apply" : "dry run") + " of the tender point 14 demo setup for organisation " + organisationId);
        JEVisObject org = ds.getObject(organisationId);
        if (org == null || !DemoConfig.isDemoName(org.getName())) {
            problem("organisation " + organisationId + " is missing or its name does not contain \"Demo\", nothing done");
            return;
        }
        for (String cls : new String[]{CLASS_DIRECTORY, CLASS_POINT, CLASS_CHANNEL, CLASS_DATA, CLASS_CLEAN_DATA}) {
            if (ds.getJEVisClass(cls) == null) {
                problem("class \"" + cls + "\" is missing on the server (deploy var/classes and restart the web service), nothing done");
                return;
            }
        }
        Plan plan = plan(tree(org, null), broker);
        if (service != null) deviceSwitch(plan, service);
        for (String l : plan.lines) log(l);
        problems += plan.problems;
        manual.addAll(plan.manual);
        if (!apply || plan.problems > 0) {
            if (apply) log("INFO", "nothing written because of the problems above");
            log("INFO", "done: " + problems + " problem(s), " + plan.steps.size() + " object(s) to create, " + plan.units.size() + " unit(s) to set, " + manual.size() + " manual step(s)");
            return;
        }
        Map<Integer, Long> created = new HashMap<>();
        int written = execute(plan, created);
        int units = executeUnits(plan, created);
        log("INFO", "done: " + problems + " problem(s), " + written + " of " + plan.steps.size() + " object(s) created, " + units + " of "
                + plan.units.size() + " unit(s) set, " + manual.size() + " manual step(s)");
    }

    /** a manual step if the demo control device is not switched on in "MQTT Publications" */
    static void deviceSwitch(Plan plan, JEVisObject service) {
        try {
            JEVisAttribute a = service.getAttribute(MqttDemoPublisher.A_PUBLICATIONS);
            JEVisSample s = a != null ? a.getLatestSample() : null;
            MqttPlan.Config config = MqttPlan.parse(s != null ? s.getValueAsString() : null, new ArrayList<>());
            if (ControlDeviceRunner.enabled(config)) {
                plan.line("SKIP", "control demo device is switched on (\"controlDevice\": true in \"" + MqttDemoPublisher.A_PUBLICATIONS
                        + "\", broker " + config.host + ":" + config.port + ")");
            } else {
                plan.manual("switch on the control demo device: JEDemo service object, \"" + MqttDemoPublisher.A_PUBLICATIONS
                        + "\" += \"controlDevice\": true (needs host/port of the demo broker), then restart jedemo.service");
            }
        } catch (Exception e) {
            plan.line("WARN", "\"" + MqttDemoPublisher.A_PUBLICATIONS + "\" not readable: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------------------------------------------- plan

    /**
     * The steps for the demo below the organisation (pure, see the tests).
     *
     * @param brokerId the MQTT Broker to use, null = the only one below the organisation
     */
    static Plan plan(Node org, Long brokerId) {
        Plan plan = new Plan();
        Node site = find(org, CLASS_BUILDING, SITE);
        if (site == null) {
            plan.problem("site \"" + SITE + "\" not found");
            return plan;
        }
        plan.line("INFO", "site " + site.name + " [" + site.id + "]");

        /* the demo broker (point 13 demo source) */
        List<Node> brokers = new ArrayList<>();
        collect(org, CLASS_BROKER, brokers);
        Node broker = null;
        if (brokerId != null) {
            for (Node b : brokers) if (b.id == brokerId) broker = b;
            if (broker == null) {
                plan.problem("MQTT Broker [" + brokerId + "] is not below the demo organisation");
                return plan;
            }
        } else if (brokers.size() == 1) {
            broker = brokers.get(0);
        } else if (brokers.isEmpty()) {
            plan.problem("no MQTT Broker below the demo organisation (the tender point 13 demo source)");
            return plan;
        } else {
            StringBuilder list = new StringBuilder();
            for (Node b : brokers) list.append(list.length() > 0 ? ", " : "").append(b.name).append(" [").append(b.id).append("]");
            plan.problem("several MQTT Brokers below the demo organisation (" + list + "), choose one with -o p14Broker=<id>");
            return plan;
        }
        plan.line("INFO", "connection: MQTT Broker " + broker.name + " [" + broker.id + "]");

        /* where the existing demo channels and their rows are */
        List<Node> channels = new ArrayList<>();
        collect(broker, CLASS_CHANNEL, channels);
        Node reference = null;
        Node referenceRow = null;
        for (Node c : channels) {
            Long target = targetId(c.values.get(A_TARGET));
            Node row = target != null ? byId(org, target) : null;
            if (row != null && CLASS_DATA.equals(row.cls) && row.parent != null) {
                reference = c;
                referenceRow = row;
                break;
            }
        }
        Node channelParent;
        Node rowFolder;
        String cleanName = null;
        if (reference != null) {
            channelParent = reference.parent;
            rowFolder = referenceRow.parent;
            Node clean = firstChild(referenceRow, CLASS_CLEAN_DATA);
            cleanName = clean != null ? clean.name : null;
            plan.line("INFO", "like the demo channel \"" + reference.name + "\" [" + reference.id + "]: channels below \"" + channelParent.name
                    + "\" [" + channelParent.id + "], rows below \"" + rowFolder.name + "\" [" + rowFolder.id + "]"
                    + (cleanName != null ? " with Clean Data \"" + cleanName + "\"" : " without Clean Data"));
        } else {
            channelParent = broker;
            rowFolder = firstChild(site, CLASS_DATA_DIRECTORY);
            if (rowFolder == null) {
                plan.problem("no demo channel with a target row below the broker and no Data Directory below " + site.name + ": no place for the read-back rows");
                return plan;
            }
            plan.line("WARN", "no demo channel with a target row below the broker: channels below the broker, rows below \""
                    + rowFolder.name + "\" [" + rowFolder.id + "] without Clean Data");
        }

        /* the directory of the site area Bedienung */
        Node directory = child(site, CLASS_DIRECTORY, DIRECTORY);
        if (directory == null) directory = firstChild(site, CLASS_DIRECTORY);
        Integer directoryStep = null;
        if (directory != null) {
            plan.line("SKIP", "Control Point Directory \"" + directory.name + "\" [" + directory.id + "] exists");
        } else {
            directoryStep = plan.create(new Step(CLASS_DIRECTORY, DIRECTORY, site.id, null),
                    "Control Point Directory \"" + DIRECTORY + "\" below " + site.name);
        }

        for (Demo d : POINTS) {
            /* read-back row */
            Node row = child(rowFolder, CLASS_DATA, d.rowName);
            Object rowRef;
            if (row != null) {
                plan.line("SKIP", "row \"" + d.rowName + "\" [" + row.id + "] exists");
                rowRef = String.valueOf(row.id);
                if (d.rowUnit != null) {
                    String current = trim(row.unit);
                    if (d.rowUnit.equals(current)) {
                        plan.line("SKIP", "row \"" + d.rowName + "\" [" + row.id + "] has the unit " + d.rowUnit);
                    } else if (current == null || current.isEmpty() || "one".equalsIgnoreCase(current)) {
                        plan.unit(new UnitStep(row.id, null, d.rowUnit), "row \"" + d.rowName + "\" [" + row.id + "]: unit " + d.rowUnit);
                    } else {
                        plan.line("WARN", "row \"" + d.rowName + "\" [" + row.id + "] has the unit " + current + ", not " + d.rowUnit
                                + "; left as it is");
                    }
                }
                if (cleanName != null && firstChild(row, CLASS_CLEAN_DATA) == null) {
                    Step clean = new Step(CLASS_CLEAN_DATA, cleanName, row.id, null);
                    clean.values.put(A_PERIOD, ASYNC_PERIOD);
                    plan.create(clean, "Clean Data \"" + cleanName + "\" below \"" + d.rowName + "\"");
                }
            } else {
                Step rowStep = new Step(CLASS_DATA, d.rowName, rowFolder.id, null);
                rowStep.values.put(A_PERIOD, ASYNC_PERIOD);
                int i = plan.create(rowStep, "row \"" + d.rowName + "\" below \"" + rowFolder.name + "\" (Period " + ASYNC_PERIOD + ")");
                rowRef = new StepRef(i, "");
                if (d.rowUnit != null) plan.unit(new UnitStep(null, i, d.rowUnit), "row \"" + d.rowName + "\": unit " + d.rowUnit);
                if (cleanName != null) {
                    Step clean = new Step(CLASS_CLEAN_DATA, cleanName, null, i);
                    clean.values.put(A_PERIOD, ASYNC_PERIOD);
                    plan.create(clean, "Clean Data \"" + cleanName + "\" below \"" + d.rowName + "\"");
                }
            }

            /* channel for the state topic */
            String topic = d.device.stateTopic();
            Node channel = null;
            for (Node c : channels) if (topic.equals(trim(c.values.get(A_TOPIC)))) channel = c;
            if (channel != null) {
                String target = trim(channel.values.get(A_TARGET));
                Long targetId = targetId(target);
                String expected = row != null ? String.valueOf(row.id) : null;
                if (expected != null && targetId != null && !expected.equals(String.valueOf(targetId))) {
                    plan.line("WARN", "channel \"" + channel.name + "\" [" + channel.id + "] for " + topic + " writes to " + target
                            + ", not to the row [" + row.id + "]; left as it is");
                } else {
                    plan.line("SKIP", "channel \"" + channel.name + "\" [" + channel.id + "] for " + topic + " exists");
                }
            } else {
                Step ch = new Step(CLASS_CHANNEL, d.rowName, channelParent.id, null);
                ch.values.put(A_TOPIC, topic);
                ch.values.put(A_FORMAT, "PLAIN");
                ch.values.put(A_TARGET, rowRef instanceof StepRef ? new StepRef(((StepRef) rowRef).step, ":Value") : rowRef + ":Value");
                if (d.device.kind == ControlDevice.Kind.BOOLEAN) ch.values.put(A_TEXT_MAPPING, "true=1;false=0");
                plan.create(ch, "MQTT Channel \"" + d.rowName + "\" below \"" + channelParent.name + "\": Topic " + topic
                        + " → row \"" + d.rowName + "\"" + (d.device.kind == ControlDevice.Kind.BOOLEAN ? ", Text Mapping true=1;false=0" : ""));
            }

            /* control point with its setpoint row */
            Node point = directory != null ? find(directory, CLASS_POINT, d.name) : null;
            if (point != null) {
                plan.line("SKIP", "control point \"" + d.name + "\" [" + point.id + "] exists");
                if (child(point, CLASS_DATA, JC.ControlPoint.SETPOINT_ROW) == null) {
                    plan.create(new Step(CLASS_DATA, JC.ControlPoint.SETPOINT_ROW, point.id, null),
                            "row \"" + JC.ControlPoint.SETPOINT_ROW + "\" below \"" + d.name + "\"");
                }
                continue;
            }
            Step p = new Step(CLASS_POINT, d.name, directory != null ? directory.id : null, directoryStep);
            p.values.putAll(d.values);
            p.values.put(JC.ControlPoint.a_Connection, String.valueOf(broker.id));
            p.values.put(JC.ControlPoint.a_ReadBackRow, rowRef);
            int pi = plan.create(p, "control point \"" + d.name + "\" below \"" + (directory != null ? directory.name : DIRECTORY) + "\": "
                    + describe(d) + ", Connection [" + broker.id + "], Read Back Row \"" + d.rowName + "\", JENotifier empty (default instance)");
            Step setpoint = new Step(CLASS_DATA, JC.ControlPoint.SETPOINT_ROW, null, pi);
            setpoint.values.put(A_PERIOD, ASYNC_PERIOD);
            plan.create(setpoint, "row \"" + JC.ControlPoint.SETPOINT_ROW + "\" below \"" + d.name + "\"");
        }

        plan.manual("rights (not changed by this setup): \"" + OPERATOR + "\" needs Bedienung = Bedienen on " + site.name
                + ": web app > Verwaltung > Freigaben > " + site.name + " > " + OPERATOR + " > Bedienung: Bedienen > Vorschau > Übernehmen"
                + " (creates the group \"" + site.name + " – Bedienung\"); the read-only demo account stays without Bedienen");
        return plan;
    }

    private static String describe(Demo d) {
        Map<String, String> v = d.values;
        if (d.device.kind == ControlDevice.Kind.NUMBER) {
            return "NUMBER " + v.get(JC.ControlPoint.a_Minimum) + "–" + v.get(JC.ControlPoint.a_Maximum) + " "
                    + v.get(JC.ControlPoint.a_Unit) + " step " + v.get(JC.ControlPoint.a_Step) + ", Address " + v.get(JC.ControlPoint.a_Address)
                    + ", Read Back Topic " + v.get(JC.ControlPoint.a_ReadBackTopic) + ", Payload {value}, Timeout 30, Confirm, Enabled";
        }
        return "BOOLEAN " + v.get(JC.ControlPoint.a_LabelOn) + "/" + v.get(JC.ControlPoint.a_LabelOff) + ", Address "
                + v.get(JC.ControlPoint.a_Address) + ", Read Back Topic " + v.get(JC.ControlPoint.a_ReadBackTopic)
                + ", Payload {value}, Boolean As Number false, Timeout 30, Confirm, Enabled";
    }

    /** the object id of a target value {@code "<id>"} or {@code "<id>:<attribute>"}, null if none */
    static Long targetId(String target) {
        String t = trim(target);
        if (t == null || t.isEmpty()) return null;
        int colon = t.indexOf(':');
        try {
            return Long.parseLong((colon >= 0 ? t.substring(0, colon) : t).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trim(String s) {
        return s != null ? s.trim() : null;
    }

    static Node byId(Node parent, long id) {
        if (parent.id == id) return parent;
        for (Node c : parent.children) {
            Node hit = byId(c, id);
            if (hit != null) return hit;
        }
        return null;
    }

    private static void collect(Node parent, String cls, List<Node> result) {
        for (Node c : parent.children) {
            if (cls.equals(c.cls)) result.add(c);
            collect(c, cls, result);
        }
    }

    static Node child(Node parent, String cls, String name) {
        for (Node c : parent.children) if (cls.equals(c.cls) && name.equals(c.name)) return c;
        return null;
    }

    static Node firstChild(Node parent, String cls) {
        for (Node c : parent.children) if (cls.equals(c.cls)) return c;
        return null;
    }

    /** depth-first search for an object of the class with exactly that name */
    static Node find(Node parent, String cls, String name) {
        Node direct = child(parent, cls, name);
        if (direct != null) return direct;
        for (Node c : parent.children) {
            Node hit = find(c, cls, name);
            if (hit != null) return hit;
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------------------- execute

    private Node tree(JEVisObject object, Node parent) throws JEVisException {
        Node node = new Node(object.getID(), object.getName(), object.getJEVisClassName());
        if (parent != null) parent.add(node);
        if (CLASS_CHANNEL.equals(node.cls)) {
            for (String a : new String[]{A_TOPIC, A_TARGET}) node.set(a, latest(object, a));
        }
        /* the unit only of the read-back rows (by name), not of every row of the organisation */
        if (CLASS_DATA.equals(node.cls) && POINTS.stream().anyMatch(d -> d.rowUnit != null && d.rowName.equals(node.name))) {
            JEVisAttribute value = object.getAttribute(A_VALUE);
            JEVisUnit unit = value != null ? value.getInputUnit() : null;
            node.unit(unit != null ? unit.getLabel() : null);
        }
        /* links are not followed: their targets are elsewhere in the tree */
        if (!CLASS_LINK.equals(node.cls)) for (JEVisObject child : object.getChildren()) tree(child, node);
        return node;
    }

    private static String latest(JEVisObject o, String attribute) throws JEVisException {
        JEVisAttribute a = o.getAttribute(attribute);
        JEVisSample s = a != null ? a.getLatestSample() : null;
        return s != null ? s.getValueAsString() : null;
    }

    private int execute(Plan plan, Map<Integer, Long> created) {
        DateTime now = new DateTime();
        /* the period of a row holds for its whole history (as the web app writes it) */
        DateTime periodStart = new DateTime(1990, 1, 1, 0, 0, DateTimeZone.forID("Europe/Berlin"));
        int written = 0;
        for (int i = 0; i < plan.steps.size(); i++) {
            Step step = plan.steps.get(i);
            Long parentId = step.parentId != null ? step.parentId : created.get(step.parentStep);
            try {
                JEVisObject parent = parentId != null ? ds.getObject(parentId) : null;
                if (parent == null) {
                    problem("parent of \"" + step.name + "\" missing (earlier step failed), left out");
                    continue;
                }
                JEVisObject object = parent.buildObject(step.name, ds.getJEVisClass(step.cls));
                object.commit();
                if (object.getID() == null || object.getID() <= 0) throw new IllegalStateException("no id for the new object");
                created.put(i, object.getID());
                for (Map.Entry<String, Object> e : step.values.entrySet()) {
                    String value;
                    if (e.getValue() instanceof StepRef) {
                        StepRef ref = (StepRef) e.getValue();
                        Long id = created.get(ref.step);
                        if (id == null) {
                            problem("\"" + step.name + "\" · " + e.getKey() + ": the referenced object was not created, left empty");
                            continue;
                        }
                        value = id + ref.suffix;
                    } else {
                        value = (String) e.getValue();
                    }
                    JEVisAttribute a = object.getAttribute(e.getKey());
                    if (a == null) {
                        problem("\"" + step.name + "\" [" + object.getID() + "] has no attribute \"" + e.getKey() + "\"");
                        continue;
                    }
                    a.addSamples(Collections.singletonList(a.buildSample(A_PERIOD.equals(e.getKey()) ? periodStart : now, value)));
                }
                log("INFO", step.cls + " [" + object.getID() + "] \"" + step.name + "\" created below [" + parentId + "]");
                written++;
            } catch (Exception e) {
                logger.error("Step {} failed", step.name, e);
                problem("\"" + step.name + "\": " + e.getMessage());
            }
        }
        return written;
    }

    /** the units of "Value" of the read-back rows (input and display unit) */
    private int executeUnits(Plan plan, Map<Integer, Long> created) {
        int written = 0;
        for (UnitStep step : plan.units) {
            Long id = step.objectId != null ? step.objectId : created.get(step.step);
            try {
                JEVisObject object = id != null ? ds.getObject(id) : null;
                JEVisAttribute value = object != null ? object.getAttribute(A_VALUE) : null;
                if (value == null) {
                    problem("unit " + step.unit + ": row " + (id != null ? "[" + id + "] " : "") + "missing or without \"" + A_VALUE + "\", left out");
                    continue;
                }
                JEVisUnit unit = unit(step.unit);
                value.setInputUnit(unit);
                value.setDisplayUnit(unit);
                value.commit();
                log("INFO", "row [" + id + "]: unit " + step.unit);
                written++;
            } catch (Exception e) {
                logger.error("Unit of {} failed", id, e);
                problem("unit of row [" + id + "]: " + e.getMessage());
            }
        }
        return written;
    }

    /** the unit with the formula the web app stores for it (°C = Celsius), label as given */
    static JEVisUnit unit(String label) {
        JsonUnit json;
        if ("°C".equals(label)) {
            json = JsonFactory.buildUnit(new JEVisUnitImp(tech.units.indriya.unit.Units.CELSIUS));
        } else {
            json = new JsonUnit();
            json.setFormula("one");
        }
        json.setLabel(label);
        if (json.getPrefix() == null || json.getPrefix().trim().isEmpty()) json.setPrefix("NONE");
        return new JEVisUnitImp(json);
    }

    private void log(String kind, String text) {
        log(String.format("%-6s %s", kind, text));
    }

    private void log(String line) {
        report.add(line);
        logger.info(line);
    }

    private void problem(String text) {
        problems++;
        log("PROBLEM", text);
    }
}
