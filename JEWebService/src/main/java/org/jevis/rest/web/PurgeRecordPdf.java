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

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

/**
 * The deletion record of an organisation as PDF (tender point 16, docs/EXPORT-HANDOVER.md section 5): what, when, by
 * whom, why, counts, deleted and kept users, groups and the SHA-256 of the latest handover package.
 */
final class PurgeRecordPdf {

    private static final float MARGIN = 50;
    private static final float WIDTH = PDRectangle.A4.getWidth() - 2 * MARGIN;

    private PurgeRecordPdf() {
    }

    /** the content of the record (also stored as JSON next to the PDF) */
    static final class Record {
        String id;
        long organisationId;
        String organisationName;
        String organisationPath;
        String time;
        long userId;
        String account;
        String userName;
        String reason;
        String server;
        Map<String, Long> counts = new LinkedHashMap<>();
        List<String> deletedUsers = new ArrayList<>();
        List<String> keptUsers = new ArrayList<>();
        List<String> groups = new ArrayList<>();
        String handoverJob;
        String handoverFinished;
        String handoverSha256;

        Map<String, Object> json() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id);
            Map<String, Object> org = new LinkedHashMap<>();
            org.put("id", organisationId);
            org.put("name", organisationName);
            org.put("path", organisationPath);
            json.put("organisation", org);
            json.put("time", time);
            Map<String, Object> by = new LinkedHashMap<>();
            by.put("id", userId);
            by.put("account", account);
            by.put("name", userName);
            json.put("by", by);
            json.put("reason", reason);
            json.put("server", server);
            json.put("counts", counts);
            json.put("deletedUsers", deletedUsers);
            json.put("keptUsers", keptUsers);
            json.put("groups", groups);
            Map<String, Object> handover = null;
            if (handoverSha256 != null) {
                handover = new LinkedHashMap<>();
                handover.put("job", handoverJob);
                handover.put("finished", handoverFinished);
                handover.put("sha256", handoverSha256);
            }
            json.put("latestHandover", handover);
            return json;
        }
    }

    /** @return the lines of the record (German / English labels) */
    static List<String[]> lines(Record r) {
        List<String[]> lines = new ArrayList<>();
        lines.add(new String[]{"h", "Löschprotokoll / Deletion record"});
        lines.add(new String[]{"t", "Protokoll-Nr. / Record no.: " + r.id});
        lines.add(new String[]{"t", ""});
        lines.add(new String[]{"b", "Organisation"});
        lines.add(new String[]{"t", r.organisationName + " (Id " + r.organisationId + ")"});
        if (r.organisationPath != null) lines.add(new String[]{"t", "Pfad / Path: " + r.organisationPath});
        lines.add(new String[]{"t", ""});
        lines.add(new String[]{"b", "Zeitpunkt, Ausführender / Time, executed by"});
        lines.add(new String[]{"t", r.time});
        lines.add(new String[]{"t", r.account + (r.userName != null && !r.userName.equals(r.account) ? " (" + r.userName + ")" : "")
                + ", Id " + r.userId + ", Systemadministrator / Sys Admin"});
        if (r.server != null) lines.add(new String[]{"t", "Server: " + r.server});
        lines.add(new String[]{"t", "Begründung / Reason: " + (r.reason != null && !r.reason.isEmpty() ? r.reason : "–")});
        lines.add(new String[]{"t", ""});
        lines.add(new String[]{"b", "Endgültig gelöscht / Permanently deleted"});
        for (Map.Entry<String, Long> e : r.counts.entrySet()) lines.add(new String[]{"t", label(e.getKey()) + ": " + e.getValue()});
        lines.add(new String[]{"t", ""});
        lines.add(new String[]{"b", "Gelöschte Benutzer / Deleted users"});
        if (r.deletedUsers.isEmpty()) lines.add(new String[]{"t", "–"});
        for (String u : r.deletedUsers) lines.add(new String[]{"t", u});
        lines.add(new String[]{"b", "Behaltene Benutzer (nur Mitgliedschaften entfernt) / Kept users (memberships removed)"});
        if (r.keptUsers.isEmpty()) lines.add(new String[]{"t", "–"});
        for (String u : r.keptUsers) lines.add(new String[]{"t", u});
        lines.add(new String[]{"b", "Gelöschte Gruppen / Deleted groups"});
        if (r.groups.isEmpty()) lines.add(new String[]{"t", "–"});
        for (String g : r.groups) lines.add(new String[]{"t", g});
        lines.add(new String[]{"t", ""});
        lines.add(new String[]{"b", "Letztes Übergabepaket / Latest handover package"});
        if (r.handoverSha256 == null) {
            lines.add(new String[]{"t", "Keines vorhanden / none"});
        } else {
            lines.add(new String[]{"t", "Auftrag / Job: " + r.handoverJob + ", " + r.handoverFinished});
            lines.add(new String[]{"t", "SHA-256: " + r.handoverSha256});
        }
        lines.add(new String[]{"t", ""});
        lines.add(new String[]{"s", "Gelöscht wurden die Organisation, alle Objekte darunter (auch im Papierkorb), ihre Werte, Dateien, "
                + "Attribute, Beziehungen, Korrekturverläufe, Notizen und Alarmkonfigurationen. Das Benutzerprotokoll bleibt bis zum "
                + "Ablauf seiner Aufbewahrungsfrist erhalten. / The organisation, all objects below it (also in the recycle bin), "
                + "their values, files, attributes, relationships, correction history, notes and alarm configurations were deleted. "
                + "The user log is kept until its retention time ends."});
        return lines;
    }

    static String label(String key) {
        switch (key) {
            case "objects":
                return "Objekte / Objects";
            case "objectsDeleted":
                return "Davon gelöscht (inkl. Benutzer) / Deleted (incl. users)";
            case "rows":
                return "Datenreihen / Data rows";
            case "values":
                return "Werte (Samples) / Values (samples)";
            case "files":
                return "Dateien / Files";
            case "fileBytes":
                return "Dateigröße (Bytes) / File size (bytes)";
            case "notes":
                return "Notizobjekte / Note objects";
            case "alarmConfigurations":
                return "Alarmkonfigurationen / Alarm configurations";
            case "corrections":
                return "Korrektureinträge / Correction entries";
            case "deviceCommands":
                return "Steuerungsprotokoll-Einträge / Operation log entries";
            case "deviceCommandsDeleted":
                return "Davon Steuerungsprotokoll gelöscht / Operation log entries deleted";
            case "users":
                return "Benutzer / Users";
            case "groups":
                return "Gruppen / Groups";
            default:
                return key;
        }
    }

    static byte[] pdf(Record r) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDDocumentInformation info = document.getDocumentInformation();
            info.setTitle("Löschprotokoll " + r.organisationName);
            info.setAuthor(r.account);
            PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            PDPageContentStream stream = new PDPageContentStream(document, page);
            float y = PDRectangle.A4.getHeight() - MARGIN;
            try {
                for (String[] line : lines(r)) {
                    PDFont font = "h".equals(line[0]) || "b".equals(line[0]) ? bold : regular;
                    float size = "h".equals(line[0]) ? 16 : "s".equals(line[0]) ? 8 : 10;
                    float leading = size * 1.4f;
                    for (String part : wrap(safe(font, line[1]), font, size)) {
                        if (y < MARGIN + leading) {
                            stream.close();
                            page = new PDPage(PDRectangle.A4);
                            document.addPage(page);
                            stream = new PDPageContentStream(document, page);
                            y = PDRectangle.A4.getHeight() - MARGIN;
                        }
                        y -= leading;
                        stream.beginText();
                        stream.setFont(font, size);
                        stream.newLineAtOffset(MARGIN, y);
                        stream.showText(part);
                        stream.endText();
                    }
                    if ("h".equals(line[0])) y -= 6;
                }
            } finally {
                stream.close();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    /** @return the text with characters the font cannot show replaced by '?' */
    static String safe(PDFont font, String text) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            try {
                font.encode(String.valueOf(c));
                sb.append(c);
            } catch (Exception e) {
                sb.append('?');
            }
        }
        return sb.toString();
    }

    private static List<String> wrap(String text, PDFont font, float size) throws IOException {
        List<String> lines = new ArrayList<>();
        if (text.isEmpty()) {
            lines.add("");
            return lines;
        }
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (font.getStringWidth(candidate) / 1000 * size > WIDTH && line.length() > 0) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) lines.add(line.toString());
        return lines;
    }
}
