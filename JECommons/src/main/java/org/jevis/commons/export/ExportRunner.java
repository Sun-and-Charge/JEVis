/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.joda.time.DateTime;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Runs an export (docs/EXPORT-HANDOVER.md): writes the selected parts into a staging folder, adds README.md,
 * manifest.json and SHA256SUMS, and packs everything into one ZIP.
 */
public final class ExportRunner {

    public static final String FORMAT = "jevis-export";
    public static final int FORMAT_VERSION = 1;
    public static final String README = "README.md";
    public static final String MANIFEST = "manifest.json";
    public static final String CHECKSUMS = "SHA256SUMS";

    /** result of a run */
    public static final class Result {
        public Path zip;
        public long bytes;
        public String sha256;
        public Map<String, Object> manifest;
    }

    /** who started the export, for the manifest */
    public static final class Creator {
        public final long id;
        public final String account;

        public Creator(long id, String account) {
            this.id = id;
            this.account = account;
        }
    }

    private ExportRunner() {
    }

    /**
     * @param zip the ZIP to write; the parts are staged in {@link ExportContext#dir} (left filled, the caller removes it)
     */
    public static Result run(ExportContext ctx, Creator creator, String jobId, Path zip) throws Exception {
        Path staging = ctx.dir;
        for (ExportPart part : ctx.request.parts) {
            ctx.checkCancelled();
            if (part.needsManager() && !ctx.manager) {
                throw new ExportRequest.Invalid("PART_RIGHTS", "Part " + part.id() + " needs a site manager");
            }
            ctx.progress.update(part, 0, 1);
            switch (part) {
                case VALUES_RAW:
                case VALUES_CLEAN:
                case VALUES_CALCULATED:
                    DataParts.values(ctx, part);
                    break;
                case READINGS:
                    DataParts.readings(ctx);
                    break;
                case METADATA:
                    StructureParts.metadata(ctx);
                    break;
                case NOTES:
                    DataParts.notes(ctx);
                    break;
                case ALARMS:
                    DataParts.alarms(ctx);
                    break;
                case CORRECTIONS:
                    DataParts.corrections(ctx);
                    break;
                case USER_LOG:
                    DataParts.userLog(ctx);
                    break;
                case OPERATIONS:
                    DataParts.operations(ctx);
                    break;
                case REPORTS:
                    StructureParts.reports(ctx);
                    break;
                case CONFIGURATION:
                    StructureParts.configuration(ctx);
                    break;
                case JEX:
                    JexWriter.write(ctx);
                    break;
                default:
                    break;
            }
        }
        for (ExportContext.FileEntry entry : ctx.files) {
            Path file = staging.resolve(entry.path);
            entry.bytes = Files.size(file);
            entry.sha256 = sha256(file);
        }
        Map<String, Object> manifest = manifest(ctx, creator, jobId);
        ObjectMapper json = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        json.writeValue(staging.resolve(MANIFEST).toFile(), manifest);
        Files.write(staging.resolve(README), readme(ctx, manifest).getBytes(StandardCharsets.UTF_8));
        List<String> all = new ArrayList<>();
        for (ExportContext.FileEntry entry : ctx.files) all.add(entry.path);
        all.add(MANIFEST);
        all.add(README);
        StringBuilder sums = new StringBuilder();
        for (String path : all) {
            String sha = sha256For(ctx, path, staging);
            sums.append(sha).append("  ").append(path).append('\n');
        }
        Files.write(staging.resolve(CHECKSUMS), sums.toString().getBytes(StandardCharsets.UTF_8));
        all.add(CHECKSUMS);

        Files.createDirectories(zip.toAbsolutePath().getParent());
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.setComment(FORMAT + " " + FORMAT_VERSION);
            for (String path : all) {
                ctx.checkCancelled();
                zos.putNextEntry(new ZipEntry(path));
                Files.copy(staging.resolve(path), zos);
                zos.closeEntry();
            }
        }
        Result result = new Result();
        result.zip = zip;
        result.bytes = Files.size(zip);
        result.sha256 = sha256(zip);
        result.manifest = manifest;
        return result;
    }

    private static String sha256For(ExportContext ctx, String path, Path staging) throws IOException {
        for (ExportContext.FileEntry entry : ctx.files) if (entry.path.equals(path) && entry.sha256 != null) return entry.sha256;
        return sha256(staging.resolve(path));
    }

    /** @return the SHA-256 of the file as lower-case hex */
    public static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = in.read(buffer)) > 0) digest.update(buffer, 0, n);
            return hex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // ---------------------------------------------------------------- manifest and README

    static Map<String, Object> manifest(ExportContext ctx, Creator creator, String jobId) {
        ExportRequest r = ctx.request;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("format", FORMAT);
        m.put("formatVersion", FORMAT_VERSION);
        m.put("created", ctx.time(System.currentTimeMillis()));
        if (creator != null) {
            Map<String, Object> by = new LinkedHashMap<>();
            by.put("id", creator.id);
            by.put("account", creator.account);
            m.put("createdBy", by);
        }
        m.put("job", jobId);
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("id", ctx.scope.getId());
        scope.put("name", ctx.paths.name(ctx.scope));
        scope.put("className", ctx.scope.getJevisClass());
        scope.put("path", ctx.paths.path(ctx.scope.getId()));
        m.put("scope", scope);
        m.put("from", r.from != null ? ctx.iso.print(r.from) : null);
        m.put("until", r.until != null ? ctx.iso.print(r.until) : null);
        m.put("allTime", r.allTime);
        m.put("timeZone", r.zone.getID());
        m.put("aggregation", r.aggregation.name());
        m.put("language", r.language);
        m.put("xlsx", r.xlsx);
        List<String> parts = new ArrayList<>();
        for (ExportPart part : r.parts) parts.add(part.id());
        m.put("parts", parts);
        List<Map<String, Object>> files = new ArrayList<>();
        for (ExportContext.FileEntry entry : ctx.files) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("path", entry.path);
            f.put("part", entry.part.id());
            if (entry.rows >= 0) f.put("rows", entry.rows);
            f.put("bytes", entry.bytes);
            f.put("sha256", entry.sha256);
            files.add(f);
        }
        m.put("files", files);
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("objects", (long) ctx.objects.size());
        counts.putAll(ctx.counts);
        m.put("counts", counts);
        m.put("skippedUnreadable", ctx.skippedUnreadable);
        m.put("secretsSkipped", ctx.secrets.size());
        m.put("xlsxSkipped", ctx.xlsxSkipped);
        m.put("warnings", ctx.warnings.size() > 1000 ? ctx.warnings.subList(0, 1000) : ctx.warnings);
        return m;
    }

    static String readme(ExportContext ctx, Map<String, Object> manifest) {
        boolean de = "de".equals(ctx.request.language);
        ExportRequest r = ctx.request;
        StringBuilder sb = new StringBuilder();
        String nl = "\n";
        sb.append("# ").append(de ? "JEVis-Export: " : "JEVis export: ").append(ctx.paths.path(ctx.scope.getId())).append(nl).append(nl);
        sb.append(de ? "- Erstellt: " : "- Created: ").append(manifest.get("created")).append(nl);
        Object by = manifest.get("createdBy");
        if (by instanceof Map) sb.append(de ? "- Von: " : "- By: ").append(((Map<?, ?>) by).get("account")).append(nl);
        sb.append(de ? "- Bereich: " : "- Scope: ").append(ctx.paths.path(ctx.scope.getId())).append(" (id ")
                .append(ctx.scope.getId()).append(", ").append(ctx.scope.getJevisClass()).append(")").append(nl);
        if (r.allTime && r.needsPeriod()) {
            sb.append(de ? "- Zeitraum: gesamt (alle vorhandenen Werte)" : "- Period: whole (all existing values)").append(nl);
        } else if (r.from != null) {
            sb.append(de ? "- Zeitraum: " : "- Period: ").append(ctx.iso.print(r.from)).append(" – ").append(ctx.iso.print(r.until))
                    .append(" (").append(r.zone.getID()).append(")").append(nl);
        }
        sb.append(de ? "- Verdichtung: " : "- Aggregation: ").append(r.aggregation.name()).append(nl);
        sb.append(de ? "- Objekte: " : "- Objects: ").append(ctx.objects.size());
        if (ctx.skippedUnreadable > 0) {
            sb.append(de ? " (" + ctx.skippedUnreadable + " ohne Leserecht ausgelassen)" : " (" + ctx.skippedUnreadable + " without read right left out)");
        }
        sb.append(nl).append(nl);

        sb.append(de ? "## Exportmatrix" : "## Export matrix").append(nl).append(nl);
        sb.append(de ? "| Teil | Enthalten | Dateien | Inhalt |" : "| Part | Included | Files | Content |").append(nl);
        sb.append("|---|---|---|---|").append(nl);
        for (ExportPart part : ExportPart.values()) {
            boolean included = r.parts.contains(part);
            sb.append("| ").append(part.name(r.language)).append(" (`").append(part.id()).append("`) | ")
                    .append(included ? (de ? "ja" : "yes") : (de ? "nein" : "no")).append(" | ")
                    .append(included ? part.files() : "").append(" | ").append(part.description(r.language)).append(" |").append(nl);
        }
        sb.append(nl);

        sb.append(de ? "## Formate" : "## Formats").append(nl).append(nl);
        if (de) {
            sb.append("- CSV: UTF-8 mit BOM, Trennzeichen `;`, Zeilenende CRLF, Felder mit `;`, `\"` oder Zeilenumbruch in Anführungszeichen.").append(nl);
            sb.append("- Zahlen mit Dezimal**punkt** `.` ohne Tausendertrennzeichen (in deutschem Excel über „Daten → Aus Text/CSV“ einlesen oder die `.xlsx` öffnen).").append(nl);
            sb.append("- Zeitstempel ISO 8601 mit Zeitzonenversatz in ").append(r.zone.getID()).append(", z. B. `2026-11-06T00:15:00.000+01:00`.").append(nl);
            sb.append("- Pfade: Namen vom Standort bis zum Objekt, getrennt durch ` / `; die Id steht immer in einer eigenen Spalte. `…` = Objekt ohne Leserecht.").append(nl);
            sb.append("- XLSX: gleiche Spalten, nur bis 1 048 575 Zeilen.").append(nl);
            sb.append("- Konfiguration als JSON; Passwörter, Passwort-Hashes und API-Schlüssel sind nie enthalten (").append(ctx.secrets.size()).append(" geheime Attribute ausgelassen).").append(nl);
            sb.append("- `jex/*.jex`: im Control Center mit „Importieren“ unter dem Zielobjekt wieder einlesen (Passwörter danach neu setzen).").append(nl);
            sb.append("- Verdichtete Werte: Mengen summiert (`sum`), sonst Mittelwert (`avg`), Zeitstempel = Beginn des Intervalls.").append(nl);
        } else {
            sb.append("- CSV: UTF-8 with BOM, separator `;`, line end CRLF, fields with `;`, `\"` or line breaks in quotes.").append(nl);
            sb.append("- Numbers with decimal point `.` and no thousands separator.").append(nl);
            sb.append("- Time stamps ISO 8601 with offset in ").append(r.zone.getID()).append(", e.g. `2026-11-06T00:15:00.000+01:00`.").append(nl);
            sb.append("- Paths: names from the site down to the object, separated by ` / `; the id is always in its own column. `…` = object without read right.").append(nl);
            sb.append("- XLSX: same columns, only up to 1 048 575 rows.").append(nl);
            sb.append("- Configuration as JSON; passwords, password hashes and API keys are never included (").append(ctx.secrets.size()).append(" secret attributes left out).").append(nl);
            sb.append("- `jex/*.jex`: import in the Control Center with \"Import\" on the target object (set passwords again afterwards).").append(nl);
            sb.append("- Aggregated values: quantities summed (`sum`), else averaged (`avg`), time stamp = start of the interval.").append(nl);
        }
        if (!ctx.xlsxSkipped.isEmpty()) {
            sb.append(de ? "- Ohne XLSX (zu viele Zeilen): " : "- Without XLSX (too many rows): ").append(String.join(", ", ctx.xlsxSkipped)).append(nl);
        }
        sb.append(nl);

        sb.append(de ? "## Anzahlen" : "## Counts").append(nl).append(nl);
        Object counts = manifest.get("counts");
        if (counts instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) counts).entrySet()) sb.append("- ").append(e.getKey()).append(": ").append(e.getValue()).append(nl);
        }
        sb.append(nl);
        if (!ctx.warnings.isEmpty()) {
            sb.append(de ? "## Hinweise" : "## Warnings").append(nl).append(nl);
            int n = 0;
            for (String w : ctx.warnings) {
                if (n++ >= 100) {
                    sb.append("- … (").append(ctx.warnings.size() - 100).append(de ? " weitere in manifest.json)" : " more in manifest.json)").append(nl);
                    break;
                }
                sb.append("- ").append(w).append(nl);
            }
            sb.append(nl);
        }

        sb.append(de ? "## Prüfsummen (SHA-256)" : "## Checksums (SHA-256)").append(nl).append(nl);
        sb.append(de ? "Alle Dateien einschließlich manifest.json und dieser Datei stehen in `SHA256SUMS` (prüfen mit `sha256sum -c SHA256SUMS`)."
                : "All files including manifest.json and this file are listed in `SHA256SUMS` (check with `sha256sum -c SHA256SUMS`).").append(nl).append(nl);
        sb.append("| ").append(de ? "Datei" : "File").append(" | ").append(de ? "Zeilen" : "Rows").append(" | Bytes | SHA-256 |").append(nl);
        sb.append("|---|---|---|---|").append(nl);
        for (ExportContext.FileEntry entry : ctx.files) {
            sb.append("| ").append(entry.path).append(" | ").append(entry.rows >= 0 ? String.valueOf(entry.rows) : "").append(" | ")
                    .append(entry.bytes).append(" | `").append(entry.sha256).append("` |").append(nl);
        }
        return sb.toString();
    }

    /** @return a file name for the ZIP: name (or scope name) and time */
    public static String fileName(String name, DateTime time) {
        String base = StructureParts.safeName(name == null || name.trim().isEmpty() ? "Export" : name.trim())
                .replaceAll("[\\s/]+", "_");
        if (base.length() > 80) base = base.substring(0, 80);
        return base + "_" + time.toString("yyyy-MM-dd_HHmm") + ".zip";
    }
}
