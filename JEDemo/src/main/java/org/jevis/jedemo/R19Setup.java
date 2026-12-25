/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.utils.CommonMethods;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jedemo.ReplayPlanner.Sample;
import org.joda.time.DateTime;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Demo setup of tender point R19 (option {@code -o r19Setup=dryrun|apply}, single mode with the demo organisation):
 * floor areas and an allocation by area with rest row, the object groups "Bürogebäude" and "Produktionshallen", a
 * regression baseline of the site gas and a measure whose measured saving is shown against it. The saving itself
 * comes from the replay: the raw main gas meter is lowered by {@link #FACTOR} from {@link #FROM} (attribute "Replay
 * Adjustments" of the JEDemo service, values already written since then corrected once, dependents recalculated).
 * <p>
 * Everything goes through the web service endpoints of R19 (rights and checks as in the web app). Each step looks
 * up its result by name first, so a second run does nothing; the dry run only reports.
 */
public final class R19Setup {

    public static final String DRY_RUN = "dryrun";
    public static final String APPLY = "apply";

    /** done date of the demo measure = first day of the lower gas consumption */
    static final String FROM = "2026-11-01"; /* user 2026-12-25: model over a full year before the measure */
    static final double FACTOR = 0.88;
    /** model period: the replayed temperature starts in November 2025 */
    static final String MODEL_FROM = "2025-11-01";

    static final String SITE = "Musterwerk";
    static final String GAS_RAW = "Gas - Hauptzähler (Volumen)";
    static final String GAS_ENERGY = "Gas - Hauptzähler (Energie)";
    static final String GAS_ADMIN = "Gas - Verwaltung";
    static final String TEMPERATURE = "Temperatur";
    static final String ACTION_TITLE = "Abwärme der Kompressoren nutzen";
    static final String ALLOCATION = "Heizung Verwaltung nach Fläche";
    static final String MODEL = "Gas Hauptzähler Basislinie";
    static final String GROUP_OFFICE = "Bürogebäude";
    static final String GROUP_HALLS = "Produktionshallen";
    static final String[] OFFICE_ROWS = {"Strom - Verwaltung - Administration", "Strom - Verwaltung - Sales & Marketing"};
    static final String[] HALL_ROWS = {"Strom - Produktion - Fertigung", "Strom - Produktion - Logistik",
            "Strom - Produktion - Verpackung"};
    /** target areas (m², valid from 2025-01-01) and the change of one of them during 2026 */
    static final String[][] AREAS = {{"Büro EG", "420"}, {"Büro OG", "380"}, {"Kantine", "200"}};
    static final String TOTAL_AREA = "Verwaltung gesamt";
    static final double TOTAL_AREA_VALUE = 1250;
    static final String AREA_VALID_FROM = "2025-01-01";
    static final String CHANGED_AREA = "Büro OG";
    static final double CHANGED_AREA_VALUE = 450;
    static final String CHANGED_AREA_FROM = "2026-07-01";

    private static final Logger logger = LogManager.getLogger(R19Setup.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int WRITE_CHUNK = 5000;

    private final JEVisDataSource ds;
    private final JEVisDataSourceWS ws;
    private final boolean apply;
    private boolean resetDependents;
    private final List<String> report = new ArrayList<>();
    private int problems;
    private final List<String> manual = new ArrayList<>();

    public R19Setup(JEVisDataSource ds, boolean apply) {
        this.ds = ds;
        this.ws = ds instanceof JEVisDataSourceWS ? (JEVisDataSourceWS) ds : null;
        this.apply = apply;
    }

    /** repair: reset the dependents of the lowered row again although its adjustment exists */
    public void setResetDependents(boolean resetDependents) {
        this.resetDependents = resetDependents;
    }

    public List<String> getReport() {
        return report;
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
     * @param organisationId the demo organisation
     * @param service        the JEDemo service object (attribute "Replay Adjustments")
     */
    public void run(long organisationId, JEVisObject service) throws JEVisException {
        line("INFO", (apply ? "apply" : "dry run") + " of the R19 demo setup for organisation " + organisationId);
        if (ws == null) {
            problem("the data source is not the web service client, nothing done");
            return;
        }
        JEVisObject org = ds.getObject(organisationId);
        if (org == null || !DemoConfig.isDemoName(org.getName())) {
            problem("organisation " + organisationId + " is missing or its name does not contain \"Demo\", nothing done");
            return;
        }
        JEVisObject site = find(org, "Building", SITE);
        JEVisObject gasRaw = site != null ? find(site, "Data", GAS_RAW) : null;
        JEVisObject gasEnergy = site != null ? clean(find(site, "Data", GAS_ENERGY)) : null;
        JEVisObject gasAdmin = site != null ? clean(find(site, "Data", GAS_ADMIN)) : null;
        JEVisObject temperature = site != null ? clean(find(site, "Data", TEMPERATURE)) : null;
        List<Long> office = cleanRows(site, OFFICE_ROWS);
        List<Long> halls = cleanRows(site, HALL_ROWS);
        if (site == null) problem("site \"" + SITE + "\" not found");
        if (gasRaw == null) problem("raw row \"" + GAS_RAW + "\" not found");
        if (gasEnergy == null) problem("clean data of \"" + GAS_ENERGY + "\" not found");
        if (gasAdmin == null) problem("clean data of \"" + GAS_ADMIN + "\" not found");
        if (temperature == null) problem("clean data of \"" + TEMPERATURE + "\" not found");
        if (service == null) problem("JEDemo service object not found");
        if (problems > 0) return;
        line("INFO", "site " + site.getID() + ", lowered raw row " + gasRaw.getID() + ", measured row " + gasEnergy.getID()
                + ", allocation source " + gasAdmin.getID() + ", temperature " + temperature.getID());

        replayAdjustment(service, gasRaw);
        allocation(site, gasAdmin);
        groups(org, office, halls);
        Long model = model(site, gasEnergy, temperature);
        measure(site, model);
        line("INFO", "done: " + problems + " problem(s), " + manual.size() + " manual step(s)");
    }

    // --------------------------------------------------------------------------------------------- replay adjustment

    private void replayAdjustment(JEVisObject service, JEVisObject row) throws JEVisException {
        JEVisAttribute attribute = service.getAttribute(DemoConfig.A_REPLAY_ADJUSTMENTS);
        if (attribute == null) {
            problem("the JEDemo class has no attribute \"" + DemoConfig.A_REPLAY_ADJUSTMENTS
                    + "\" (deploy var/classes and restart the web service); gas row not lowered");
            return;
        }
        JEVisSample latest = attribute.getLatestSample();
        List<ReplayAdjustments.Adjustment> all = new ArrayList<>(
                ReplayAdjustments.parse(latest != null ? latest.getValueAsString() : null));
        if (!ReplayAdjustments.of(row.getID(), all).isEmpty()) {
            line("SKIP", "replay adjustment of " + row.getName() + " [" + row.getID() + "] exists");
            if (resetDependents) {
                line("UPDATE", "dependents of " + row.getID() + " reset from " + FROM + " (repair option)");
                if (apply) resetDependents(row);
            }
            return;
        }
        ReplayAdjustments.Adjustment adjustment = new ReplayAdjustments.Adjustment(row.getID(), FROM, FACTOR);
        all.add(adjustment);

        JEVisAttribute value = row.getAttribute("Value");
        Instant start = adjustment.start();
        List<JEVisSample> since = value.getSamples(new DateTime(start.toEpochMilli()), new DateTime());
        List<JEVisSample> before = value.getSamples(new DateTime(start.minusSeconds(40L * 86400).toEpochMilli()),
                new DateTime(start.toEpochMilli() - 1));
        Object lastValue = before.isEmpty() ? null : before.get(before.size() - 1).getValue();
        List<Sample> written = new ArrayList<>();
        for (JEVisSample s : since) written.add(new Sample(Instant.ofEpochMilli(s.getTimestamp().getMillis()), s.getValue()));
        boolean counter = DemoJob.isCounter(row);
        List<Sample> corrected = ReplayAdjustments.rewrite(written, lastValue, counter, adjustment);
        line("UPDATE", "\"" + DemoConfig.A_REPLAY_ADJUSTMENTS + "\" += {row " + row.getID() + ", from " + FROM
                + ", factor " + FACTOR + "}; " + corrected.size() + " of " + written.size() + " values since " + FROM
                + " × " + FACTOR + (counter ? " (counter: increments)" : "") + ", then recalculation of the dependents from "
                + FROM);
        if (!apply) return;

        attribute.addSamples(java.util.Collections.singletonList(
                attribute.buildSample(new DateTime(), ReplayAdjustments.format(all))));
        for (int i = 0; i < corrected.size(); i += WRITE_CHUNK) {
            List<JEVisSample> chunk = new ArrayList<>();
            for (Sample s : corrected.subList(i, Math.min(corrected.size(), i + WRITE_CHUNK))) {
                chunk.add(value.buildSample(new DateTime(s.getTimestamp().toEpochMilli()), s.getValue()));
            }
            value.addSamples(chunk);
        }
        resetDependents(row);
    }

    /**
     * Deletes the values of the derived rows of {@code row} from {@link #FROM} on, as the Control Center does after
     * manual values ({@link CommonMethods#cleanDependentObjects}); JEDataProcessor and JECalc fill them again. (The
     * web endpoint "recalculate" is not open to API keys.)
     */
    private void resetDependents(JEVisObject row) {
        DateTime from = new DateTime(LocalDate.parse(FROM).atStartOfDay(ReplayPlanner.ZONE).toInstant().toEpochMilli());
        CommonMethods.cleanDependentObjects(java.util.Collections.singletonList(row), from);
        line("INFO", "dependents of " + row.getID() + " reset from " + FROM + " (JEDataProcessor/JECalc recalculate them)");
    }

    // ------------------------------------------------------------------------------------------------- allocation

    private void allocation(JEVisObject site, JEVisObject source) throws JEVisException {
        JsonNode list = ws.getJson("web/allocations?site=" + site.getID());
        for (JsonNode a : list.path("allocations")) {
            if (ALLOCATION.equals(a.path("name").asText())) {
                line("SKIP", "allocation \"" + ALLOCATION + "\" [" + a.path("id").asLong() + "] exists");
                areaChange(site, false);
                return;
            }
        }
        JsonNode areas = ws.getJson("web/allocations/areas?site=" + site.getID()).path("areas");
        ObjectNode body = allocationBody(source.getID(), areas);
        JEVisDataSourceWS.JsonAnswer preview = ws.postJsonAnswer("web/allocations/preview", body);
        if (preview.code / 100 != 2 || preview.body.path("problems").size() > 0) {
            problem("allocation preview: " + (preview.code / 100 != 2 ? message(preview) : preview.body.path("problems").toString()));
            return;
        }
        StringBuilder shares = new StringBuilder();
        for (JsonNode s : preview.body.path("shares")) shares.append(s.path("name").asText()).append(' ')
                .append(s.path("history").path(0).path("percent").asText()).append(" %, ");
        shares.append("Rest ").append(preview.body.path("rest").path("history").path(0).path("percent").asText()).append(" %");
        line("CREATE", "allocation \"" + ALLOCATION + "\" of " + source.getID() + " by area with rest row: " + shares
                + " (" + preview.body.path("objects").size() + " objects)");
        if (!apply) {
            line("CREATE", "area change \"Fläche – " + CHANGED_AREA + "\" = " + CHANGED_AREA_VALUE + " m² from " + CHANGED_AREA_FROM);
            return;
        }
        JEVisDataSourceWS.JsonAnswer created = ws.postJsonAnswer("web/allocations", body);
        if (apiKeyRefused(created)) {
            manual("allocation \"" + ALLOCATION + "\": web app > Umlagen > new, source " + source.getID()
                    + ", basis area, total \"Fläche – " + TOTAL_AREA + "\" (" + TOTAL_AREA_VALUE + " m²), targets "
                    + areasText() + " valid from " + AREA_VALID_FROM + "; then run this setup again (area change)");
            return;
        }
        if (created.code != 201) {
            problem("allocation: " + message(created));
            return;
        }
        line("INFO", "allocation [" + created.body.path("id").asLong() + "] created");
        areaChange(site, true);
    }

    /** request body: existing area rows by name, missing ones as new areas */
    static ObjectNode allocationBody(long source, JsonNode existingAreas) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("name", ALLOCATION).put("source", source).put("basis", "AREA");
        Long total = areaId(existingAreas, TOTAL_AREA);
        if (total != null) body.put("total", total);
        else body.putObject("totalNew").put("name", TOTAL_AREA).put("value", TOTAL_AREA_VALUE).put("validFrom", AREA_VALID_FROM);
        ArrayNode targets = body.putArray("targets");
        for (String[] a : AREAS) {
            ObjectNode t = targets.addObject().put("name", a[0]);
            Long id = areaId(existingAreas, a[0]);
            if (id != null) t.put("area", id);
            else t.putObject("newArea").put("name", a[0]).put("value", Double.parseDouble(a[1])).put("validFrom", AREA_VALID_FROM);
        }
        return body;
    }

    static Long areaId(JsonNode areas, String name) {
        String wanted = "Fläche – " + name;
        for (JsonNode a : areas) if (wanted.equals(a.path("name").asText())) return a.path("id").asLong();
        return null;
    }

    /** the second value of one area row (shares change from that date) */
    private void areaChange(JEVisObject site, boolean newAllocation) throws JEVisException {
        Long id = areaId(ws.getJson("web/allocations/areas?site=" + site.getID()).path("areas"), CHANGED_AREA);
        if (id == null) {
            if (apply) problem("area row \"Fläche – " + CHANGED_AREA + "\" not found");
            else line("CREATE", "area change \"Fläche – " + CHANGED_AREA + "\" = " + CHANGED_AREA_VALUE + " m² from " + CHANGED_AREA_FROM);
            return;
        }
        JEVisObject area = ds.getObject(id);
        JEVisAttribute value = area.getAttribute("Value");
        DateTime at = new DateTime(LocalDate.parse(CHANGED_AREA_FROM).atStartOfDay(ReplayPlanner.ZONE).toInstant().toEpochMilli());
        for (JEVisSample s : value.getAllSamples()) {
            if (s.getTimestamp().getMillis() == at.getMillis()) {
                line("SKIP", "area change of \"" + area.getName() + "\" [" + id + "] exists");
                return;
            }
        }
        line("CREATE", "area change \"" + area.getName() + "\" [" + id + "] = " + CHANGED_AREA_VALUE + " m² from " + CHANGED_AREA_FROM);
        if (!apply) return;
        value.addSamples(java.util.Collections.singletonList(value.buildSample(at, CHANGED_AREA_VALUE)));
        if (!newAllocation) {
            /* the allocation rows that use this area are calculated again from the change */
            CommonMethods.cleanDependentObjects(java.util.Collections.singletonList(area), at);
        }
    }

    // ------------------------------------------------------------------------------------------------------ groups

    private void groups(JEVisObject org, List<Long> office, List<Long> halls) throws JEVisException {
        JsonNode list = ws.getJson("web/groups?scope=" + org.getID());
        Long area = areaId(ws.getJson("web/allocations/areas?site=" + find(org, "Building", SITE).getID()).path("areas"), TOTAL_AREA);
        group(org, list, GROUP_OFFICE, office, area);
        group(org, list, GROUP_HALLS, halls, null);
    }

    private void group(JEVisObject org, JsonNode list, String name, List<Long> rows, Long area) throws JEVisException {
        for (JsonNode g : list.path("groups")) {
            if (name.equals(g.path("name").asText())) {
                line("SKIP", "group \"" + name + "\" [" + g.path("id").asLong() + "] exists");
                return;
            }
        }
        if (rows.isEmpty()) {
            problem("group \"" + name + "\": no member rows found");
            return;
        }
        ObjectNode body = groupBody(org.getID(), name, rows, area);
        line("CREATE", "group \"" + name + "\" with rows " + rows + (area != null ? ", area " + area : ""));
        if (!apply) return;
        JEVisDataSourceWS.JsonAnswer created = ws.postJsonAnswer("web/groups", body);
        if (apiKeyRefused(created)) {
            manual("group \"" + name + "\": web app > Gruppen > new, scope " + org.getID() + ", medium electricity, kWh, rows "
                    + rows + (area != null ? ", area row " + area : ""));
            return;
        }
        if (created.code != 201) problem("group \"" + name + "\": " + message(created));
        else line("INFO", "group \"" + name + "\" [" + created.body.path("id").asLong() + "] created");
    }

    static ObjectNode groupBody(long scope, String name, List<Long> rows, Long area) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("name", name).put("medium", "ELECTRICITY").put("unit", "kWh").put("aggregation", "QUARTER_HOURLY")
                .put("scope", scope);
        if (area != null) body.put("area", area);
        ArrayNode members = body.putArray("members");
        for (Long id : rows) members.addObject().put("id", id).put("kind", "ROW");
        return body;
    }

    // ------------------------------------------------------------------------------------------------------- model

    private Long model(JEVisObject site, JEVisObject target, JEVisObject driver) throws JEVisException {
        JsonNode list = ws.getJson("web/regression-models?site=" + site.getID());
        for (JsonNode m : list.path("models")) {
            if (MODEL.equals(m.path("name").asText())) {
                line("SKIP", "regression model \"" + MODEL + "\" [" + m.path("calc").asLong() + "] exists");
                return m.path("calc").asLong();
            }
        }
        ObjectNode body = MAPPER.createObjectNode();
        body.put("name", MODEL).put("target", target.getID()).put("aggregation", "DAILY");
        body.putArray("drivers").add(driver.getID());
        body.putObject("period").put("mode", "FIXED").put("from", MODEL_FROM).put("to", FROM);
        JEVisDataSourceWS.JsonAnswer preview = ws.postJsonAnswer("web/regression-models/preview", body);
        if (preview.code / 100 != 2 || !preview.body.path("ok").asBoolean()) {
            problem("regression model preview: " + (preview.code / 100 != 2 ? message(preview) : preview.body.path("problem").asText()));
            return null;
        }
        line("CREATE", String.format(Locale.ROOT, "regression model \"%s\": %d ~ %d, DAILY, %s .. %s, n=%d, R²=%.3f",
                MODEL, target.getID(), driver.getID(), preview.body.path("period").path("from").asText(),
                preview.body.path("period").path("to").asText(), preview.body.path("n").asInt(),
                preview.body.path("rSquared").asDouble()));
        if (!apply) return null;
        JEVisDataSourceWS.JsonAnswer created = ws.postJsonAnswer("web/regression-models", body);
        if (created.code != 201) {
            problem("regression model: " + message(created));
            return null;
        }
        long calc = created.body.path("calc").asLong();
        line("INFO", "regression model [" + calc + "] created (JECalc computes its rows)");
        return calc;
    }

    // ----------------------------------------------------------------------------------------------------- measure

    private void measure(JEVisObject site, Long model) throws JEVisException {
        JsonNode plans = ws.getJson("web/actionplans").path("plans");
        JsonNode plan = null, item = null;
        for (JsonNode p : plans) {
            if (p.path("site").path("id").asLong() != site.getID()) continue;
            for (JsonNode a : p.path("actions")) {
                if (ACTION_TITLE.equals(a.path("title").asText())) {
                    plan = p;
                    item = a;
                }
            }
        }
        if (item == null) {
            problem("measure \"" + ACTION_TITLE + "\" not found in the action plan of " + SITE);
            return;
        }
        long id = item.path("id").asLong();
        String done = doneStatus(plan.path("statuses"));
        String doneDate = item.path("doneDate").asText("");
        boolean statusOk = done == null || done.equals(item.path("status").asText());
        boolean dateOk = doneDate.startsWith(FROM);
        String version = item.path("version").asText();
        if (statusOk && dateOk) {
            line("SKIP", "measure " + id + " \"" + ACTION_TITLE + "\" is done on " + FROM);
        } else {
            line("UPDATE", "measure " + id + " \"" + ACTION_TITLE + "\": status " + item.path("status").asText() + " -> "
                    + done + ", done date " + (doneDate.isEmpty() ? "–" : doneDate) + " -> " + FROM);
            if (apply) {
                ObjectNode body = MAPPER.createObjectNode().put("version", version);
                ObjectNode fields = body.putObject("fields");
                if (done != null) fields.put("Status Tags", done);
                fields.put("Done Date", FROM);
                JEVisDataSourceWS.JsonAnswer answer = ws.putJsonAnswer("web/actions/items/" + id, body);
                if (answer.code / 100 != 2) {
                    problem("measure " + id + ": " + message(answer));
                    return;
                }
                version = answer.body.path("version").asText(version);
            }
        }
        JsonNode baseline = item.path("baseline");
        if (model != null && baseline.path("model").asLong() == model && FROM.equals(baseline.path("from").asText())) {
            line("SKIP", "baseline of measure " + id + " exists");
            return;
        }
        line(baseline.isMissingNode() || baseline.isNull() ? "CREATE" : "UPDATE", "baseline of measure " + id
                + ": model " + (model != null ? model : "(new)") + ", from " + FROM + ", note at the done date");
        if (!apply || model == null) return;
        ObjectNode body = MAPPER.createObjectNode().put("version", version);
        body.putObject("fields").putObject("Baseline").put("mode", "MODEL").put("model", model).put("from", FROM)
                .put("writeNote", true);
        JEVisDataSourceWS.JsonAnswer answer = ws.putJsonAnswer("web/actions/items/" + id, body);
        if (answer.code / 100 != 2) problem("baseline of measure " + id + ": " + message(answer));
    }

    /** @return the plan's status meaning done ("Erledigt"/"Done"), null if it has none */
    static String doneStatus(JsonNode statuses) {
        for (JsonNode s : statuses) {
            String t = s.asText();
            if (t.equalsIgnoreCase("Erledigt") || t.equalsIgnoreCase("Done") || t.equalsIgnoreCase("Abgeschlossen")) return t;
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------------ helpers

    private List<Long> cleanRows(JEVisObject site, String[] names) throws JEVisException {
        List<Long> ids = new ArrayList<>();
        if (site == null) return ids;
        for (String name : names) {
            JEVisObject clean = clean(find(site, "Data", name));
            if (clean != null) ids.add(clean.getID());
            else line("WARN", "row \"" + name + "\" not found, left out");
        }
        return ids;
    }

    /** depth-first search for an object of the class with exactly that name */
    static JEVisObject find(JEVisObject parent, String className, String name) throws JEVisException {
        if (parent == null) return null;
        for (JEVisObject child : parent.getChildren()) {
            if (className.equals(child.getJEVisClassName()) && name.equals(child.getName())) return child;
        }
        for (JEVisObject child : parent.getChildren()) {
            JEVisObject hit = find(child, className, name);
            if (hit != null) return hit;
        }
        return null;
    }

    private static JEVisObject clean(JEVisObject data) throws JEVisException {
        if (data == null) return null;
        for (JEVisObject child : data.getChildren()) {
            if ("Clean Data".equals(child.getJEVisClassName())) return child;
        }
        return null;
    }

    /** web object writes need a user login; the service account's API key is refused with 403 */
    static boolean apiKeyRefused(JEVisDataSourceWS.JsonAnswer answer) {
        return answer.code == 403 && answer.body.toString().contains("API key");
    }

    private static String areasText() {
        StringBuilder sb = new StringBuilder();
        for (String[] a : AREAS) sb.append(sb.length() > 0 ? ", " : "").append(a[0]).append(' ').append(a[1]).append(" m²");
        return sb.toString();
    }

    public List<String> getManualSteps() {
        return manual;
    }

    private void manual(String text) {
        manual.add(text);
        line("MANUAL", text + " (web object writes are not open to API keys)");
    }

    private static String message(JEVisDataSourceWS.JsonAnswer answer) {
        JsonNode m = answer.body.path("messages");
        return "HTTP " + answer.code + " " + (m.isArray() && m.size() > 0 ? m.toString() : answer.body.toString());
    }

    private void line(String kind, String text) {
        String l = String.format("%-6s %s", kind, text);
        report.add(l);
        logger.info(l);
    }

    private void problem(String text) {
        problems++;
        line("PROBLEM", text);
    }
}
