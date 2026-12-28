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
import org.jevis.commons.report.template.StandardReportTemplate;
import org.jevis.commons.report.template.TemplateCheck;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.jevis.rest.web.FakeEditStore.ZONE;
import static org.jevis.rest.web.FakeEditStore.json;
import static org.jevis.rest.web.FakeEditStore.obj;
import static org.junit.Assert.*;

/** Tender point 07: the report editor endpoints with the in-memory store; neutral test data. */
public class ResourceWebEditReportsTest {

    static final long BUILDING = 1, REPORT_DIR = 10, OTHER_DIR = 11, DATA_DIR = 20, STROM = 21, GAS = 22, LINK_STROM = 23;
    static final long USER = 30, GROUP = 31, CUSTOM = 40;
    static final DateTime NOW = new DateTime(2026, 12, 28, 10, 0, ZONE);

    FakeEditStore store;

    @Before
    public void setUp() {
        store = new FakeEditStore();
        store.type("Building", null).type("Report Directory", null).type("Periodic Report", "Report")
                .type("Report", null).type("Clean Data", null).type("Link", null).type("User", null).type("Group", null);
        store.add(obj(BUILDING, "Musterwerk", "Building", 0),
                obj(REPORT_DIR, "Berichte", "Report Directory", BUILDING),
                obj(OTHER_DIR, "Archiv", "Report Directory", BUILDING),
                obj(DATA_DIR, "Daten", "Directory", BUILDING),
                obj(STROM, "Strom - Gesamt", "Clean Data", DATA_DIR),
                obj(GAS, "Gas", "Clean Data", DATA_DIR),
                obj(LINK_STROM, "Strom (Verknüpfung)", "Link", BUILDING),
                obj(USER, "erika", "User", BUILDING),
                obj(GROUP, "Energieteam", "Group", BUILDING),
                obj(CUSTOM, "Geschäftsjahr", "Custom Period", BUILDING));
        store.links.put(LINK_STROM, STROM);
        store.create.add(REPORT_DIR);
        store.write.add(REPORT_DIR);
        store.delete.add(REPORT_DIR);
    }

    long createReport() throws Exception {
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebEditReports.create(s,
                "{\"directoryId\":" + REPORT_DIR + ",\"name\":\"Monatsbericht Musterwerk\"}", "de", NOW));
        assertEquals(String.valueOf(reply.body), 201, reply.status);
        return json(reply).get("id").asLong();
    }

    JsonNode config(long id, DateTime now) throws Exception {
        WebEdit.Reply reply = WebEdit.call(store, s -> ResourceWebEditReports.config(s, id, now));
        assertEquals(200, reply.status);
        return json(reply);
    }

    WebEdit.Reply put(long id, String body, DateTime now) throws Exception {
        return WebEdit.call(store, s -> ResourceWebEditReports.update(s, id, body, "de", now));
    }

    JsonObject child(long parent, String jevisClass) {
        for (JsonObject o : store.objects) {
            if (o.getParent() == parent && jevisClass.equals(o.getJevisClass()) && o.getDeleteTS() == null) return o;
        }
        return null;
    }

    JsonObject linkWithVariable(String variable) {
        for (JsonObject o : store.objects) {
            JsonSample v = store.latest(o.getId(), "Template Variable Name");
            if ("Report Link".equals(o.getJevisClass()) && v != null && variable.equals(v.getValue())) return o;
        }
        return null;
    }

    String value(long id, String attribute) {
        JsonSample sample = store.latest(id, attribute);
        return sample != null ? sample.getValue() : null;
    }

    byte[] template(long report) {
        JsonSample sample = store.latest(report, "Template");
        return store.file(report, "Template", sample);
    }

    @Test
    public void directoriesWithCreateRight() throws Exception {
        JsonNode body = json(WebEdit.call(store, ResourceWebEditReports::directories));
        assertEquals(1, body.get("directories").size());
        JsonNode dir = body.get("directories").get(0);
        assertEquals(REPORT_DIR, dir.get("id").asLong());
        assertEquals("Musterwerk", dir.get("site").get("name").asText());
    }

    @Test
    public void createWithDefaults() throws Exception {
        long id = createReport();
        JsonObject report = store.object(id);
        assertEquals("Periodic Report", report.getJevisClass());
        assertEquals("false", value(id, "Enabled"));
        assertEquals("MONTHLY", value(id, "Schedule"));
        assertEquals("2026-12-01T00:00:00.000+0100", value(id, "Start Record"));
        assertEquals("Europe/Berlin", value(id, "Time Zone"));
        assertEquals("true", value(id, "PDF"));
        assertNotNull(child(id, "Report Link Directory"));
        JsonObject mail = child(id, "E-Mail Notification");
        assertNotNull(mail);
        assertEquals("false", value(mail.getId(), "Enabled"));
        assertEquals(StandardReportTemplate.NOTE, store.latest(id, "Template").getNote());
        assertTrue(store.logs.stream().anyMatch(l -> l.contains("web:report-create")));

        JsonNode config = config(id, NOW);
        assertEquals("Monatsbericht Musterwerk", config.get("name").asText());
        assertEquals("MONTHLY", config.get("general").get("schedule").asText());
        assertEquals("2026-12-01T00:00:00.000+01:00", config.get("general").get("startRecord").asText());
        assertEquals(0, config.get("rows").size());
        assertTrue(config.get("template").get("standard").asBoolean());
        assertFalse(config.get("recipients").get("enabled").asBoolean());
        assertEquals("2026-11-01T00:00:00.000+01:00", config.get("runNow").get("start").asText());
        assertEquals("2026-12-01T00:00:00.000+01:00", config.get("runNow").get("end").asText());
        assertTrue(config.get("people").size() >= 2);
        assertTrue(config.get("status").isNull());
    }

    @Test
    public void createRefused() throws Exception {
        createReport();
        WebEdit.Reply twice = WebEdit.call(store, s -> ResourceWebEditReports.create(s,
                "{\"directoryId\":" + REPORT_DIR + ",\"name\":\"monatsbericht musterwerk\"}", "de", NOW));
        assertEquals(409, twice.status);
        WebEdit.Reply noRight = WebEdit.call(store, s -> ResourceWebEditReports.create(s,
                "{\"directoryId\":" + OTHER_DIR + ",\"name\":\"X\"}", "de", NOW));
        assertEquals(403, noRight.status);
        WebEdit.Reply noName = WebEdit.call(store, s -> ResourceWebEditReports.create(s,
                "{\"directoryId\":" + REPORT_DIR + "}", "de", NOW));
        assertEquals(400, noName.status);
    }

    @Test
    public void rowsWithPreviousYearAndTemplate() throws Exception {
        long id = createReport();
        String version = config(id, NOW).get("version").asText();
        DateTime later = NOW.plusMinutes(1);
        WebEdit.Reply reply = put(id, "{\"version\":\"" + version + "\",\"rows\":["
                + "{\"object\":" + LINK_STROM + ",\"title\":\"Strom gesamt\",\"aggregation\":\"MONTHLY\",\"manipulation\":\"NONE\",\"period\":\"CURRENT\",\"optional\":false,\"previousYear\":true},"
                + "{\"object\":" + GAS + ",\"title\":\"Gas\",\"aggregation\":\"daily\",\"period\":\"FIXED/YEAR\",\"optional\":true}]}", later);
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        JsonNode config = json(reply);
        assertNotEquals(version, config.get("version").asText());
        JsonNode rows = config.get("rows");
        assertEquals(2, rows.size());
        assertEquals("r1", rows.get(0).get("variable").asText());
        assertEquals(STROM, rows.get(0).get("object").get("id").asLong());
        assertEquals("Strom - Gesamt", rows.get(0).get("object").get("name").asText());
        assertEquals("Strom gesamt", rows.get(0).get("title").asText());
        assertTrue(rows.get(0).get("previousYear").asBoolean());
        assertEquals("MONTHLY", rows.get(0).get("aggregation").asText());
        assertEquals("r2", rows.get(1).get("variable").asText());
        assertEquals("DAILY", rows.get(1).get("aggregation").asText());
        assertEquals("FIXED/YEAR", rows.get(1).get("period").asText());
        assertTrue(rows.get(1).get("optional").asBoolean());

        JsonObject r1 = linkWithVariable("r1");
        assertEquals(String.valueOf(STROM), value(r1.getId(), "JEVis ID"));
        assertEquals("false", value(r1.getId(), "Calculation"));
        JsonObject attribute = child(r1.getId(), "Report Attribute");
        assertEquals("Value", value(attribute.getId(), "Attribute Name"));
        JsonObject period = child(attribute.getId(), "Report Period Configuration");
        assertEquals("CURRENT", value(period.getId(), "Period"));
        assertEquals("NONE", value(period.getId(), "Fixed Period"));
        assertEquals("NONE", value(period.getId(), "Override Schedule"));

        JsonObject vj = linkWithVariable("r1_vj");
        assertEquals("Strom gesamt (Vorjahr)", vj.getName());
        JsonObject vjPeriod = child(child(vj.getId(), "Report Attribute").getId(), "Report Period Configuration");
        assertEquals("RELATIVE", value(vjPeriod.getId(), "Period"));
        assertEquals("YEAR", value(vjPeriod.getId(), "Fixed Period"));
        assertEquals("MONTHLY", value(vjPeriod.getId(), "Aggregation"));
        assertEquals("true", value(vj.getId(), "Optional"));

        assertEquals(Arrays.asList("r1", "r1_vj", "r2"), TemplateCheck.variablesInOrder(template(id)));
        assertEquals(StandardReportTemplate.NOTE, store.latest(id, "Template").getNote());
        JsonNode check = config.get("template").get("check");
        assertEquals(0, check.get("unknown").size());
        assertEquals(0, check.get("unused").size());

        /* reorder, drop the previous year and remove the gas row; a new row gets the next free variable */
        String v2 = config.get("version").asText();
        DateTime third = later.plusMinutes(1);
        long linkR1 = rows.get(0).get("linkId").asLong();
        long linkR2 = rows.get(1).get("linkId").asLong();
        reply = put(id, "{\"version\":\"" + v2 + "\",\"rows\":["
                + "{\"object\":" + GAS + ",\"title\":\"Gas neu\"},"
                + "{\"linkId\":" + linkR1 + ",\"object\":" + STROM + ",\"title\":\"Strom gesamt\",\"aggregation\":\"MONTHLY\",\"period\":\"CURRENT\",\"previousYear\":false}]}", third);
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        rows = json(reply).get("rows");
        assertEquals(2, rows.size());
        assertEquals("r3", rows.get(0).get("variable").asText());
        assertEquals("r1", rows.get(1).get("variable").asText());
        assertFalse(rows.get(1).get("previousYear").asBoolean());
        assertTrue(store.recycled.contains(linkR2));
        assertTrue(store.recycled.contains(vj.getId()));
        assertEquals(Arrays.asList("r3", "r1"), TemplateCheck.variablesInOrder(template(id)));
    }

    @Test
    public void versionConflictAndValidation() throws Exception {
        long id = createReport();
        WebEdit.Reply stale = put(id, "{\"version\":\"2020-01-01T00:00:00.000+01:00\",\"name\":\"Neu\"}", NOW);
        assertEquals(409, stale.status);
        assertEquals("Monatsbericht Musterwerk", json(stale).get("name").asText());
        String version = config(id, NOW).get("version").asText();
        WebEdit.Reply bad = put(id, "{\"version\":\"" + version + "\",\"rows\":[{\"object\":" + DATA_DIR + "},"
                + "{\"object\":" + GAS + ",\"period\":\"FIXED\"},{\"object\":" + GAS + ",\"aggregation\":\"MINUTELY\"}],"
                + "\"general\":{\"schedule\":\"CUSTOM\"}}", NOW);
        assertEquals(400, bad.status);
        String messages = json(bad).get("messages").toString();
        assertTrue(messages, messages.contains("no readable data row"));
        assertTrue(messages, messages.contains("invalid period"));
        assertTrue(messages, messages.contains("aggregation"));
        assertTrue(messages, messages.contains("CUSTOM needs a customSchedule"));
        StringBuilder many = new StringBuilder("{\"version\":\"" + version + "\",\"rows\":[");
        for (int i = 0; i < 101; i++) many.append(i > 0 ? "," : "").append("{\"object\":").append(GAS).append("}");
        assertEquals(400, put(id, many.append("]}").toString(), NOW).status);
        store.write.remove(id);
        assertEquals(403, put(id, "{\"version\":\"" + version + "\"}", NOW).status);
    }

    @Test
    public void generalAndRecipients() throws Exception {
        long id = createReport();
        String version = config(id, NOW).get("version").asText();
        DateTime later = NOW.plusMinutes(1);
        WebEdit.Reply reply = put(id, "{\"version\":\"" + version + "\",\"name\":\"Monatsbericht\",\"general\":{\"enabled\":true,"
                + "\"schedule\":\"CUSTOM\",\"customSchedule\":" + CUSTOM + ",\"startRecord\":\"2026-10-01T06:00:00.000+02:00\",\"pdf\":false},"
                + "\"recipients\":{\"enabled\":true,\"addresses\":[\"energie@example.com\"],\"users\":[" + USER + "],\"groups\":[" + GROUP + "],"
                + "\"subject\":\"Monatsbericht\",\"message\":\"Anbei der Bericht.\"}}", later);
        store.type("Custom Period", null);
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        assertEquals("true", value(id, "Enabled"));
        assertEquals("CUSTOM", value(id, "Schedule"));
        assertEquals(String.valueOf(CUSTOM), value(id, "Custom Schedule Object"));
        assertEquals("2026-10-01T06:00:00.000+0200", value(id, "Start Record"));
        assertEquals("false", value(id, "PDF"));
        assertTrue(store.renames.contains(id + " Monatsbericht"));
        JsonObject mail = child(id, "E-Mail Notification");
        assertEquals("true", value(mail.getId(), "Enabled"));
        assertEquals("energie@example.com", value(mail.getId(), "Recipients"));
        assertEquals(USER + ":Value", value(mail.getId(), "Recipient Users"));
        assertEquals(GROUP + ":Value", value(mail.getId(), "Recipient Groups"));
        JsonNode recipients = json(reply).get("recipients");
        assertEquals(USER, recipients.get("users").get(0).get("id").asLong());
        assertEquals("Energieteam", recipients.get("groups").get(0).get("name").asText());
        assertEquals("Anbei der Bericht.", recipients.get("message").asText());
        assertEquals(CUSTOM, json(reply).get("general").get("customSchedule").get("id").asLong());
        assertTrue(json(reply).get("runNow").isNull());

        WebEdit.Reply invalidMail = put(id, "{\"version\":\"" + json(reply).get("version").asText()
                + "\",\"recipients\":{\"addresses\":[\"kein-mail\"]}}", later.plusMinutes(1));
        assertEquals(400, invalidMail.status);
    }

    @Test
    public void uploadedTemplateIsKept() throws Exception {
        long id = createReport();
        byte[] own = StandardReportTemplate.build("x", Collections.singletonList(new StandardReportTemplate.Row("r7", "Fremd", null)), Locale.GERMAN);
        WebEdit.Reply upload = WebEdit.call(store, s -> ResourceWebEditReports.upload(s, id, "xlsx", "Meine Vorlage.xlsx", own, NOW.plusMinutes(1)));
        assertEquals(String.valueOf(upload.body), 200, upload.status);
        JsonNode template = json(upload);
        assertFalse(template.get("standard").asBoolean());
        assertEquals("Meine Vorlage.xlsx", template.get("xlsx").get("name").asText());
        assertEquals("r7", template.get("check").get("unknown").get(0).asText());
        assertEquals(StandardReportTemplate.NOTE_UPLOADED, store.latest(id, "Template").getNote());

        String version = config(id, NOW).get("version").asText();
        assertEquals(200, put(id, "{\"version\":\"" + version + "\",\"rows\":[{\"object\":" + GAS + "}]}", NOW.plusMinutes(2)).status);
        /* the own template is not replaced */
        assertArrayEquals(own, template(id));
        JsonNode check = config(id, NOW).get("template").get("check");
        assertEquals("r1", check.get("unused").get(0).asText());

        assertEquals(400, WebEdit.call(store, s -> ResourceWebEditReports.upload(s, id, "xlsx", "a.xlsx", "kein Excel".getBytes(), NOW)).status);
        assertEquals(400, WebEdit.call(store, s -> ResourceWebEditReports.upload(s, id, "pdf", "a.pdf", own, NOW)).status);

        WebEdit.Reply standard = WebEdit.call(store, s -> ResourceWebEditReports.standard(s, id, "de", NOW.plusMinutes(3)));
        assertEquals(200, standard.status);
        assertTrue(json(standard).get("standard").asBoolean());
        assertEquals(Collections.singletonList("r1"), TemplateCheck.variablesInOrder(template(id)));

        Object download = ResourceWebEditReports.download(store, id, "xlsx");
        assertTrue(download instanceof ResourceWebEditReports.Download);
        assertEquals("Monatsbericht Musterwerk.xlsx", ((ResourceWebEditReports.Download) download).name);
        assertEquals(404, ((WebEdit.Reply) ResourceWebEditReports.download(store, id, "docx")).status);
    }

    @Test
    public void wordTemplate() throws Exception {
        long id = createReport();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (org.apache.poi.xwpf.usermodel.XWPFDocument doc = new org.apache.poi.xwpf.usermodel.XWPFDocument()) {
            doc.createParagraph().createRun().setText("Bericht");
            doc.write(out);
        }
        WebEdit.Reply upload = WebEdit.call(store, s -> ResourceWebEditReports.upload(s, id, "docx", "Bericht.docx", out.toByteArray(), NOW));
        assertEquals(200, upload.status);
        assertEquals("Bericht.docx", json(upload).get("docx").get("name").asText());
        WebEdit.Reply removed = WebEdit.call(store, s -> ResourceWebEditReports.deleteDocx(s, id));
        assertEquals(200, removed.status);
        assertTrue(json(removed).get("docx").isNull());
        assertNull(store.latest(id, "Template DOCX"));
    }

    @Test
    public void deleteWithVersion() throws Exception {
        long id = createReport();
        String version = config(id, NOW).get("version").asText();
        assertEquals(409, WebEdit.call(store, s -> ResourceWebEditReports.delete(s, id, "2020-01-01T00:00:00.000+01:00")).status);
        assertEquals(204, WebEdit.call(store, s -> ResourceWebEditReports.delete(s, id, version)).status);
        assertTrue(store.recycled.contains(id));
        assertEquals(404, WebEdit.call(store, s -> ResourceWebEditReports.config(s, id, NOW)).status);
    }

    @Test
    public void runStatusInConfigAndList() throws Exception {
        long id = createReport();
        store.sample(id, "Run Status", NOW, "{\"status\":\"WAITING\",\"message\":\"No new data: Gas\",\"periodStart\":\"2026-11-01T00:00:00.000+01:00\","
                + "\"periodEnd\":\"2026-12-01T00:00:00.000+01:00\",\"at\":\"2026-12-28T10:00:00.000+01:00\",\"kind\":\"SCHEDULED\"}", null);
        JsonNode status = config(id, NOW).get("status");
        assertEquals("WAITING", status.get("status").asText());
        assertEquals("No new data: Gas", status.get("message").asText());
        assertEquals("SCHEDULED", status.get("kind").asText());
        assertNull(ResourceWebReports.runStatus("kaputt"));
        assertNull(ResourceWebReports.runStatus(null));
    }

    @Test
    public void periodTexts() {
        assertEquals("CURRENT", ResourceWebEditReports.periodText(null, null));
        assertEquals("RELATIVE/YEAR", ResourceWebEditReports.periodText("RELATIVE", "YEAR"));
        assertEquals("LAST", ResourceWebEditReports.periodText("LAST", "MONTH"));
        assertArrayEquals(new String[]{"FIXED_TO_REPORT_END", "MONTH"}, ResourceWebEditReports.parsePeriod("fixed_to_report_end/month"));
        assertArrayEquals(new String[]{"ALL", "NONE"}, ResourceWebEditReports.parsePeriod("ALL"));
        assertNull(ResourceWebEditReports.parsePeriod("RELATIVE"));
        assertNull(ResourceWebEditReports.parsePeriod("CURRENT/YEAR"));
        assertNull(ResourceWebEditReports.parsePeriod("FIXED/NONE"));
        assertEquals(Long.valueOf(12), ResourceWebEditReports.targetId("12:Value"));
        assertNull(ResourceWebEditReports.targetId("x"));
        assertEquals("a_b.xlsx", ResourceWebEditReports.fileName("a/b", "xlsx"));
    }
    @Test
    public void dataRowStandsForItsCleanDataAndOtherLinksAreKnown() throws Exception {
        store.type("Data", null).type("Energy Management Link", null);
        store.add(obj(50, "Strom - Bezug", "Data", DATA_DIR), obj(51, "Bereinigte Daten", "Clean Data", 50));
        long id = createReport();
        String version = config(id, NOW).get("version").asText();
        WebEdit.Reply reply = put(id, "{\"version\":\"" + version + "\",\"rows\":[{\"object\":50}]}", NOW.plusMinutes(1));
        assertEquals(String.valueOf(reply.body), 200, reply.status);
        JsonNode row = json(reply).get("rows").get(0);
        assertEquals(51, row.get("object").get("id").asLong());
        assertEquals("Strom - Bezug", row.get("object").get("name").asText());
        assertEquals("Strom - Bezug", row.get("title").asText());

        long directory = child(id, "Report Link Directory").getId();
        store.add(obj(52, "Energiemanagement", "Energy Management Link", directory));
        store.sample(52, "Template Name", NOW, "enms", null);
        assertEquals(java.util.Collections.singleton("enms"), ResourceWebEditReports.stored(store, store.object(id)).otherVariables);
    }
}
