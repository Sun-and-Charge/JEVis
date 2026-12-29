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

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.*;

/**
 * Deletion record of an organisation (tender point 16).
 */
public class PurgeRecordPdfTest {

    private static PurgeRecordPdf.Record record(boolean handover) {
        PurgeRecordPdf.Record r = new PurgeRecordPdf.Record();
        r.id = "20261228-101500_4711";
        r.organisationId = 4711;
        r.organisationName = "Musterwerk GmbH";
        r.organisationPath = "Kunden / Musterwerk GmbH";
        r.time = "2026-12-28T10:15:00.000+01:00";
        r.userId = 1;
        r.account = "admin";
        r.userName = "Erika Mustermann";
        r.reason = "Vertragsende";
        r.counts.put("objects", 120L);
        r.counts.put("values", 3_500_000L);
        r.deletedUsers.add("muster.user (Id 900)");
        r.keptUsers.add("berater (Id 901, außerhalb / outside)");
        r.groups.add("Musterwerk Leser (Id 902)");
        if (handover) {
            r.handoverJob = "job-1";
            r.handoverFinished = "2026-12-27T18:00:00.000+01:00";
            r.handoverSha256 = "cd".repeat(32);
        }
        for (int i = 0; i < 80; i++) r.deletedUsers.add("nutzer" + i + " (Id " + (1000 + i) + ")");
        return r;
    }

    @Test
    public void pdfContent() throws Exception {
        byte[] pdf = PurgeRecordPdf.pdf(record(true));
        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertTrue("long lists continue on a second page", document.getNumberOfPages() >= 2);
            String text = new PDFTextStripper().getText(document);
            assertTrue(text.contains("Musterwerk GmbH (Id 4711)"));
            assertTrue(text.contains("Erika Mustermann"));
            assertTrue(text.contains("Vertragsende"));
            assertTrue(text.contains("3500000"));
            assertTrue(text.contains("muster.user (Id 900)"));
            assertTrue(text.contains("berater (Id 901"));
            assertTrue(text.contains("cd".repeat(32)));
            assertTrue(text.contains("nutzer79"));
        }
        try (PDDocument document = Loader.loadPDF(PurgeRecordPdf.pdf(record(false)))) {
            assertTrue(new PDFTextStripper().getText(document).contains("Keines vorhanden"));
        }
    }

    @Test
    public void json() {
        Map<String, Object> json = record(true).json();
        assertEquals("20261228-101500_4711", json.get("id"));
        assertNotNull(json.get("latestHandover"));
        assertNull(record(false).json().get("latestHandover"));
    }

    @Test
    public void unknownCharacters() throws Exception {
        PurgeRecordPdf.Record r = record(false);
        r.organisationName = "Werk \u4e2d\u6587 \u2713";
        assertTrue(PurgeRecordPdf.pdf(r).length > 0);
        assertTrue(OrganisationPurge.recordPdf("../x") == null);
        assertTrue(OrganisationPurge.recordPdf("20261228-101500_4711; rm") == null);
    }
}
