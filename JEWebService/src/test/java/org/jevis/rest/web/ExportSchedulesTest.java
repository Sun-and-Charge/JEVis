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

import org.jevis.commons.export.ExportPart;
import org.jevis.commons.export.ExportRequest;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Scheduled exports (tender point 16): signed owner, settings and folder target.
 */
public class ExportSchedulesTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);

    @Test
    public void runAsSignature() {
        String runAs = ExportSchedules.sign(KEY, 500, 42);
        assertTrue(runAs.startsWith("42:"));
        assertEquals(Long.valueOf(42), ExportSchedules.verify(KEY, 500, runAs));
        assertNull("copied to another job", ExportSchedules.verify(KEY, 501, runAs));
        assertNull("other user", ExportSchedules.verify(KEY, 500, "1" + runAs.substring(2)));
        assertNull("forged", ExportSchedules.verify(KEY, 500, "42:abc"));
        assertNull(ExportSchedules.verify(KEY, 500, null));
        assertNull(ExportSchedules.verify("another key 0123456789abcdef012".getBytes(StandardCharsets.US_ASCII), 500, runAs));
    }

    private static Map<String, String> values() {
        Map<String, String> v = new HashMap<>();
        v.put(ExportSchedules.ENABLED, "true");
        v.put(ExportSchedules.PARTS, "data");
        v.put(ExportSchedules.PERIOD, "LAST_MONTH");
        v.put(ExportSchedules.AGGREGATION, "DAY");
        v.put(ExportSchedules.TIME_ZONE, "Europe/Berlin");
        v.put(ExportSchedules.SCHEDULE, "MONTHLY");
        v.put(ExportSchedules.TIME, "02:30");
        v.put(ExportSchedules.DAY, "1");
        v.put(ExportSchedules.TARGET, "email");
        v.put(ExportSchedules.RECIPIENTS, "export@example.org; archiv@example.org");
        return v;
    }

    @Test
    public void definition() {
        ExportSchedules.Definition d = ExportSchedules.Definition.parse(500, "Monatsexport", values(), 7L);
        assertTrue(d.enabled);
        assertEquals(Long.valueOf(7), d.scope);
        assertTrue(d.parts.contains(ExportPart.VALUES_RAW));
        assertEquals("EMAIL", d.target);
        assertEquals(2, d.recipients.size());
        d.validateTarget(null);

        DateTimeZone berlin = DateTimeZone.forID("Europe/Berlin");
        ExportRequest r = d.request(new DateTime(2026, 12, 1, 2, 30, berlin));
        assertEquals(new DateTime(2026, 11, 1, 0, 0, berlin), r.from);
        assertTrue(r.until.isBefore(new DateTime(2026, 12, 1, 0, 0, berlin).plusMillis(1)));
        assertEquals(ExportRequest.Aggregation.DAY, r.aggregation);

        Map<String, String> v = values();
        v.put(ExportSchedules.SCOPE, "99");
        assertEquals(Long.valueOf(99), ExportSchedules.Definition.parse(500, "x", v, 7L).scope);

        assertInvalid("TARGET", ExportSchedules.TARGET, "FTP");
        assertInvalid("PARTS", ExportSchedules.PARTS, "everything");
        assertInvalid("SCHEDULE", ExportSchedules.DAY, "31");
        assertInvalid("PERIOD", ExportSchedules.PERIOD, "LAST_DECADE");
    }

    private static void assertInvalid(String code, String attribute, String value) {
        Map<String, String> v = values();
        v.put(attribute, value);
        try {
            ExportSchedules.Definition.parse(500, "x", v, 7L);
            fail(attribute + "=" + value + " must be refused");
        } catch (ExportRequest.Invalid e) {
            assertEquals(code, e.code);
        }
    }

    @Test
    public void targets() {
        Map<String, String> v = values();
        v.put(ExportSchedules.TARGET, "SFTP");
        v.put(ExportSchedules.SFTP_HOST, "sftp.example.org");
        v.put(ExportSchedules.SFTP_USER, "export");
        ExportSchedules.Definition sftp = ExportSchedules.Definition.parse(500, "x", v, 7L);
        try {
            sftp.validateTarget(null);
            fail("SFTP without password or key");
        } catch (ExportRequest.Invalid e) {
            assertEquals("SFTP", e.code);
        }
        v.put(ExportSchedules.SFTP_PASSWORD, "pw");
        ExportSchedules.Definition.parse(500, "x", v, 7L).validateTarget(null);

        v.put(ExportSchedules.RECIPIENTS, "");
        v.put(ExportSchedules.TARGET, "EMAIL");
        try {
            ExportSchedules.Definition.parse(500, "x", v, 7L).validateTarget(null);
            fail("e-mail without recipients");
        } catch (ExportRequest.Invalid e) {
            assertEquals("EMAIL", e.code);
        }

        try {
            ExportSchedules.targetFolder(null, "a");
            fail("folder targets are off without a root");
        } catch (ExportRequest.Invalid e) {
            assertEquals("FOLDER_DISABLED", e.code);
        }
        Path root = Paths.get("exportziel").toAbsolutePath().normalize();
        assertEquals(root.resolve("werk").resolve("monat"), ExportSchedules.targetFolder(root.toString(), "werk/monat"));
        for (String bad : new String[]{"../aussen", "werk/../../aussen", "/etc", "C:/Windows"}) {
            try {
                ExportSchedules.targetFolder(root.toString(), bad);
                fail(bad + " must be refused");
            } catch (ExportRequest.Invalid e) {
                assertEquals("FOLDER", e.code);
            }
        }
    }

    /** the web page reads the parts, presets and which targets the server offers from GET /web/exports/parts */
    @Test
    public void partsAnswer() {
        Map<String, Object> answer = WebExports.parts("en");
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> parts = (java.util.List<Map<String, Object>>) answer.get("parts");
        assertEquals(ExportPart.values().length, parts.size());
        Map<String, Object> jex = parts.stream().filter(p -> "jex".equals(p.get("id"))).findFirst().orElseThrow(AssertionError::new);
        assertEquals(Boolean.TRUE, jex.get("needsManager"));
        assertFalse(String.valueOf(jex.get("description")).isEmpty());
        @SuppressWarnings("unchecked")
        Map<String, Object> limits = (Map<String, Object>) answer.get("limits");
        assertEquals("no target root configured: no folder target", Boolean.FALSE, limits.get("folderTarget"));
        assertEquals(Boolean.TRUE, limits.get("schedules"));
    }
}
