/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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
import org.jevis.api.JEVisConstants.ClassRelationship;
import org.jevis.api.JEVisConstants.PrimitiveType;
import org.jevis.commons.ws.json.JsonObject;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Before;
import org.junit.Test;

import java.util.Map;

import static org.jevis.rest.web.ResourceWebCo2Test.*;
import static org.jevis.rest.web.WebObjectsTest.cls;
import static org.jevis.rest.web.WebObjectsTest.classRel;
import static org.jevis.rest.web.WebObjectsTest.type;
import static org.junit.Assert.*;

/**
 * Merged series (R07) on the fake environment of the CO₂ tests: main meter clean row (GLT, kWh, 15 min) with a gap,
 * gas clean row as the second source (MWh, converted), and a hidden row.
 */
public class WebMergesTest {

    static final long HIDDEN = 95, HIDDEN_CLEAN = 96;

    WebObjectsTest.Fake env;
    WebObjects.Ctx ctx;
    DateTimeZone zone;
    DateTime day;

    static void mergeClasses(WebObjectsTest.Fake env) {
        cls(env, "Series Merge", false,
                type("Series Merge", "Enabled", PrimitiveType.BOOLEAN, "Check Box", 0),
                type("Series Merge", "Definition", PrimitiveType.STRING, "Text Area", 1),
                type("Series Merge", "Wait Time", PrimitiveType.LONG, "Number", 2),
                type("Series Merge", "Status", PrimitiveType.STRING, "Text", 3));
        classRel(env, "Series Merge", "Data Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Series Merge", "Measurement Instrument", ClassRelationship.OK_PARENT);
        classRel(env, "Data", "Series Merge", ClassRelationship.OK_PARENT);
    }

    @Before
    public void setUp() {
        env = fixture();
        mergeClasses(env);
        zone = DateTimeZone.getDefault();
        ctx = new WebObjects.Ctx(env, "de");
        day = new DateTime(2026, 12, 13, 0, 0, zone);
        /* GLT: 1 kWh per quarter hour, gap 10:00–12:00; second source 2 kWh (as 0.002 MWh) everywhere */
        for (DateTime t = day.plusMinutes(15); !t.isAfter(day.plusDays(1)); t = t.plusMinutes(15)) {
            if (!(t.isAfter(day.plusHours(10)) && !t.isAfter(day.plusHours(12)))) env.sample(MAIN_CLEAN, "Value", t, "1");
            env.sample(GAS_CLEAN, "Value", t, "0.002");
        }
        row(env, HIDDEN, HIDDEN_CLEAN, "Fremd", DATA_DIR, "ELECTRICITY", "kWh", false);
        env.rights(HIDDEN, false, false, false, false);
        env.rights(HIDDEN_CLEAN, false, false, false, false);
    }

    static String definition(long second) {
        return "{\"period\":\"PT15M\",\"unit\":\"kWh\",\"sources\":[{\"key\":\"GLT\",\"label\":\"Leittechnik\",\"row\":" + MAIN_CLEAN + "},"
                + "{\"key\":\"MSCONS\",\"row\":" + second + "}]}";
    }

    String previewBody(long second) {
        return "{\"definition\":" + definition(second) + ",\"from\":\"" + day + "\",\"to\":\"" + day.plusDays(1) + "\",\"waitHours\":0}";
    }

    @Test
    public void previewFillsTheGapFromTheNextSource() throws Exception {
        JsonNode p = json(WebMerges.preview(ctx, previewBody(GAS_CLEAN), day.plusDays(5)));
        assertEquals(96, p.get("values").size());
        assertEquals(0, p.get("gaps").asInt());
        assertEquals(88 + 16, p.get("total").asDouble(), 1e-9);
        JsonNode shares = p.get("shares");
        assertEquals("Leittechnik", shares.get(0).get("label").asText());
        assertEquals(88, shares.get(0).get("amount").asDouble(), 1e-9);
        assertEquals(16, shares.get(1).get("amount").asDouble(), 1e-9);
        int mscons = 0;
        for (JsonNode v : p.get("values")) {
            if ("src(MSCONS)".equals(v.get("note").asText())) {
                mscons++;
                assertTrue(v.get("mark").toString(), v.get("mark").toString().contains("MSCONS"));
            }
        }
        assertEquals(8, mscons);
    }

    @Test
    public void hiddenSourceAndInvalidDefinitionAreRefused() throws Exception {
        WebEdit.Reply hidden = call(store -> WebEdit.Reply.ok(WebMerges.preview(ctx, previewBody(HIDDEN_CLEAN), day.plusDays(5))));
        assertEquals(404, hidden.status);
        WebEdit.Reply bad = call(store -> WebEdit.Reply.ok(WebMerges.preview(ctx, "{\"definition\":{\"period\":\"PT5M\",\"sources\":[{\"key\":\"A\",\"row\":" + MAIN_CLEAN + "}]}}", day)));
        assertEquals(400, bad.status);
        assertEquals("DEFINITION", body(bad).get("code").asText());
        WebEdit.Reply tooLong = call(store -> WebEdit.Reply.ok(WebMerges.preview(ctx, "{\"definition\":" + definition(GAS_CLEAN)
                + ",\"from\":\"2026-01-01T00:00:00\",\"to\":\"2026-06-01T00:00:00\"}", day)));
        assertEquals(400, tooLong.status);
        assertEquals("RANGE", body(tooLong).get("code").asText());
    }

    @Test
    public void createReadUpdateSharesAndDelete() throws Exception {
        String create = "{\"name\":\"Strom gesamt\",\"parent\":" + DATA_DIR + ",\"takeOverTotal\":true,\"waitHours\":24,\"definition\":" + definition(GAS_CLEAN) + "}";
        WebEdit.Reply reply = call(store -> WebMerges.create(ctx, create, day.plusDays(2)));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        JsonNode m = json(reply.body);
        long id = m.get("id").asLong();
        long output = m.get("output").asLong();
        assertNotNull(m.get("outputClean"));
        assertEquals("PENDING", m.get("status").asText());
        assertEquals(24, m.get("waitHours").asInt());
        assertTrue(m.get("enabled").asBoolean());
        assertEquals("Leittechnik", m.get("sources").get(0).get("label").asText());
        assertEquals("Hauptzähler Strom", m.get("sources").get(0).get("name").asText());
        JsonObject row = env.object(output);
        assertEquals("Data", row.getJevisClass());
        assertEquals(id, (long) env.parent(output));
        assertEquals("PT15M", env.latest(output, "Period") != null ? env.latest(output, "Period") : "PT15M");
        assertEquals("kWh", env.settings.get(output + ":Value").getInputUnit().getLabel());
        assertEquals("true", env.latest(output, "Counts to Total"));
        assertEquals("false", env.latest(MAIN, "Counts to Total"));
        assertEquals("ELECTRICITY", env.latest(output, "Medium"));
        assertTrue(env.log.stream().anyMatch(l -> l.contains("merge-create")));

        /* same name again */
        assertEquals(400, call(store -> WebMerges.create(ctx, create, day.plusDays(2))).status);

        /* list */
        JsonNode list = json(WebMerges.list(ctx, ORG));
        assertEquals(1, list.get("merges").size());

        /* the job wrote values (simulated): shares per month */
        env.sample(output, "Value", day.plusMinutes(15), "1");
        env.sample(output, "Value", day.plusMinutes(30), "2");
        env.sample(output, "Value", day.plusHours(1), "3");
        env.object(output);
        env.samples.get(output + ":Value").get(day.plusMinutes(15).getMillis()).setNote("src(GLT)");
        env.samples.get(output + ":Value").get(day.plusMinutes(30).getMillis()).setNote("src(MSCONS)");
        env.samples.get(output + ":Value").get(day.plusHours(1).getMillis()).setNote("src(GLT:50,MSCONS:50)");
        JsonNode shares = json(WebMerges.shares(ctx, id, day.toString(), day.plusDays(1).toString(), "MONTH"));
        assertEquals(1, shares.get("lines").size());
        JsonNode line = shares.get("lines").get(0);
        assertEquals("2026-12", line.get("period").asText());
        assertEquals(6, line.get("total").asDouble(), 1e-9);
        assertEquals(2.5, line.get("amounts").get("GLT").asDouble(), 1e-9);
        assertEquals(3.5 / 6, line.get("shares").get("MSCONS").asDouble(), 1e-9);
        /* the value stamped at the range start belongs to the period before: no partial line */
        env.sample(output, "Value", day, "7");
        env.object(output);
        shares = json(WebMerges.shares(ctx, id, day.toString(), day.plusDays(1).toString(), "MONTH"));
        assertEquals(1, shares.get("lines").size());
        assertEquals(6, shares.get("lines").get(0).get("total").asDouble(), 1e-9);
        @SuppressWarnings("unchecked") Map<String, Object> table = (Map<String, Object>) WebMerges.shares(ctx, id, day.toString(), day.plusDays(1).toString(), "YEAR");
        String csv = WebMerges.sharesCsv(table, true);
        assertTrue(csv, csv.contains("Zeitraum;Summe (kWh);Leittechnik (kWh);Leittechnik %"));
        assertTrue(csv, csv.contains("2026;6,000;2,500;41,667"));
        assertTrue(WebMerges.sharesXlsx(table, true).length > 0);

        /* source labels for the analysis marks, also on the clean row */
        assertEquals("Leittechnik", WebMerges.labelsOfRow(env, output).get("GLT"));
        assertEquals("Leittechnik", WebMerges.labelsOfRow(env, m.get("outputClean").asLong()).get("GLT"));
        assertTrue(WebMerges.labelsOfRow(env, MAIN).isEmpty());

        /* update: stale version, then period change */
        String version = m.get("version").asText();
        String update = "{\"name\":\"Strom gesamt\",\"version\":\"%s\",\"waitHours\":24,\"definition\":"
                + definition(GAS_CLEAN).replace("PT15M", "PT1H") + "}";
        assertEquals(409, call(store -> WebMerges.update(ctx, id, String.format(update, "alt"), day.plusDays(3))).status);
        env.sample(id, "Status", day.plusDays(2).plusHours(1), "OK");
        reply = call(store -> WebMerges.update(ctx, id, String.format(update, version), day.plusDays(3)));
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        JsonNode u = json(reply.body);
        assertEquals("PT1H", u.get("period").asText());
        assertEquals("PENDING", u.get("status").asText());
        assertEquals("PT1H", env.latest(output, "Period"));
        assertNotEquals(version, u.get("version").asText());

        /* delete: to the recycle bin with the row */
        String v2 = u.get("version").asText();
        assertEquals(409, call(store -> WebMerges.delete(ctx, id, "alt")).status);
        assertEquals(204, call(store -> WebMerges.delete(ctx, id, v2)).status);
        assertNotNull(env.object(id).getDeleteTS());
    }

    @Test
    public void readOnlyUserMayNotCreate() throws Exception {
        env.sysAdmin = false;
        env.creatable.remove(DATA_DIR);
        String create = "{\"name\":\"X\",\"parent\":" + DATA_DIR + ",\"definition\":" + definition(GAS_CLEAN) + "}";
        assertEquals(403, call(store -> WebMerges.create(ctx, create, day)).status);
    }
}
