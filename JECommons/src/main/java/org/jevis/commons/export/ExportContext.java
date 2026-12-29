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

import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.format.DateTimeFormatter;
import org.joda.time.format.ISODateTimeFormat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * State of one export run: the request, the objects of the scope, paths, the staged files and the counts for the
 * manifest.
 */
public final class ExportContext {

    /** a staged file of the package */
    public static final class FileEntry {
        public final String path;
        public final ExportPart part;
        /** data rows of a table, -1 for other files */
        public long rows = -1;
        public long bytes;
        public String sha256;

        FileEntry(String path, ExportPart part) {
            this.path = path;
            this.part = part;
        }
    }

    /** receives the progress of the run */
    public interface Progress {
        void update(ExportPart part, int done, int total);
    }

    /** thrown when the job was cancelled or the staged files grow above the limit */
    public static final class Stop extends RuntimeException {
        public final String code;

        public Stop(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    public final ExportSource source;
    public final ExportRequest request;
    public final Path dir;
    public final boolean manager;
    public final JsonObject scope;
    public final ExportPaths paths;
    public final ExportClasses classes;
    public final DateTimeFormatter iso;
    /** readable objects of the scope outside the recycle bin, depth first, the scope first */
    public final List<JsonObject> objects = new ArrayList<>();
    /** ids of {@link #objects} */
    public final Set<Long> ids = new HashSet<>();
    public final List<FileEntry> files = new ArrayList<>();
    public final Map<String, Long> counts = new LinkedHashMap<>();
    public final List<String> warnings = new ArrayList<>();
    public final List<String> xlsxSkipped = new ArrayList<>();
    public int skippedUnreadable;
    /** "object id:attribute" of the secrets left out */
    public final Set<String> secrets = new TreeSet<>();
    public long maxBytes = Long.MAX_VALUE;
    public Progress progress = (part, done, total) -> {
    };
    private long stagedBytes;

    /**
     * Collects the objects of the scope (readable, not in the recycle bin).
     *
     * @param manager the caller is site manager of the scope or Sys Admin
     */
    public ExportContext(ExportSource source, ExportRequest request, Path dir, boolean manager) {
        this.source = source;
        this.request = request;
        this.dir = dir;
        this.manager = manager;
        this.scope = source.object(request.scope);
        if (scope == null || !source.canRead(scope) || deleted(scope)) {
            throw new ExportRequest.Invalid("SCOPE", "Scope " + request.scope + " not found");
        }
        this.paths = new ExportPaths(source, request.scope, request.language);
        this.classes = new ExportClasses(source.classes());
        this.iso = ISODateTimeFormat.dateTime().withZone(request.zone);
        Deque<Long> stack = new ArrayDeque<>();
        stack.push(request.scope);
        Set<Long> seen = new HashSet<>();
        while (!stack.isEmpty()) {
            long id = stack.pop();
            if (!seen.add(id)) continue;
            JsonObject object = source.object(id);
            if (object == null || deleted(object)) continue;
            if (source.canRead(object)) {
                objects.add(object);
                ids.add(id);
            } else {
                skippedUnreadable++;
            }
            List<Long> children = new ArrayList<>(source.children(id));
            children.sort(Comparator.reverseOrder());
            for (Long child : children) stack.push(child);
        }
    }

    /** @return whether the object is in the recycle bin */
    public static boolean deleted(JsonObject object) {
        return object.getDeleteTS() != null && !object.getDeleteTS().trim().isEmpty();
    }

    /** @return the readable objects of the scope of the class or its heirs */
    public List<JsonObject> ofClass(String... bases) {
        List<String> list = Arrays.asList(bases);
        List<JsonObject> result = new ArrayList<>();
        for (JsonObject object : objects) if (classes.isAny(object.getJevisClass(), list)) result.add(object);
        return result;
    }

    /** @return the readable object of the scope, null otherwise */
    public JsonObject inScope(Long id) {
        return id != null && ids.contains(id) ? source.object(id) : null;
    }

    /** @return the time stamp in the request time zone */
    public String time(long millis) {
        return iso.print(millis);
    }

    /** @return the time stamp of the sample in the request time zone, the text as stored if it cannot be parsed */
    public String time(JsonSample sample) {
        Long millis = millis(sample);
        return millis != null ? time(millis) : sample.getTs();
    }

    public static Long millis(JsonSample sample) {
        if (sample == null || sample.getTs() == null) return null;
        try {
            return JsonFactory.sampleDTF.parseDateTime(sample.getTs()).getMillis();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** records a secret attribute that was left out */
    public void secret(long id, String attribute) {
        secrets.add(id + ":" + attribute);
    }

    public void count(String key, long n) {
        counts.merge(key, n, Long::sum);
    }

    /** @throws Stop if the job was cancelled */
    public void checkCancelled() {
        if (source.cancelled()) throw new Stop("CANCELLED", "The export was cancelled");
    }

    /** @return a new table in the staging folder, registered for the manifest */
    public ExportTable table(String path, ExportPart part, List<String> columns, String... numeric) throws IOException {
        files.add(new FileEntry(path, part));
        return new ExportTable(dir.resolve(path), columns, Arrays.asList(numeric));
    }

    /** registers a finished table: rows, XLSX copy if wanted and possible */
    public void finish(ExportTable table, String path, String sheetName) throws IOException {
        table.close();
        FileEntry entry = entry(path);
        entry.rows = table.rows();
        added(dir.resolve(path));
        if (request.xlsx) {
            String xlsxPath = path.replaceAll("\\.csv$", ".xlsx");
            if (ExportTable.toXlsx(table.file(), table.rows(), table.numericColumns(), dir.resolve(xlsxPath), sheetName)) {
                FileEntry x = new FileEntry(xlsxPath, entry.part);
                x.rows = table.rows();
                files.add(x);
                added(dir.resolve(xlsxPath));
            } else {
                xlsxSkipped.add(path);
            }
        }
    }

    /** @return the path of a new non-table file in the staging folder, registered for the manifest */
    public Path file(String path, ExportPart part) throws IOException {
        files.add(new FileEntry(path, part));
        Path target = dir.resolve(path);
        Files.createDirectories(target.getParent());
        return target;
    }

    /** counts the size of a staged file against the limit */
    public void added(Path file) throws IOException {
        stagedBytes += Files.size(file);
        if (stagedBytes > maxBytes) throw new Stop("TOO_LARGE", "The export is larger than " + maxBytes + " bytes");
    }

    private FileEntry entry(String path) {
        for (FileEntry entry : files) if (entry.path.equals(path)) return entry;
        throw new IllegalStateException("Unknown file " + path);
    }

    /** @return the period bounds of the request, null without */
    public DateTime from() {
        return request.from;
    }

    public DateTime until() {
        return request.until;
    }

    /** @return true if the time lies in the period of the request (bounds included; no bound = open) */
    public boolean inPeriod(long millis) {
        return (request.from == null || millis >= request.from.getMillis())
                && (request.until == null || millis <= request.until.getMillis());
    }
}
