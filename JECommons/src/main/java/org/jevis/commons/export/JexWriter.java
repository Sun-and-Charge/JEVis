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

import com.fasterxml.jackson.core.JsonEncoding;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.ws.json.*;
import org.joda.time.DateTime;
import org.joda.time.format.DateTimeFormat;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes the subtree of the scope as Control Center archive (.jex, format version 2) that the Control Center's
 * import ({@code TreeExporter.importFromFile}) reads: {@code o_<id>.json} per object with its children in the folder
 * {@code <id>/}, {@code a_<id>_<attribute>.json} with all samples, file samples as
 * {@code a_<id>_<attribute>/<yyyyMMddHHmmssSSS>/<file>}, {@code relationships.json} and {@code export-manifest.json}.
 * Unlike the Control Center, secrets (GUI type "Password") are left out too, and objects the caller cannot read are
 * skipped (their readable children are written below the nearest written ancestor).
 */
public final class JexWriter {

    public static final int FORMAT_VERSION = 2;
    public static final String EXPORTER_REVISION = "web-export-2026-12-28";
    static final String RELATIONSHIPS_FILE = "relationships.json";
    static final String MANIFEST_FILE = "export-manifest.json";
    private static final String FILE_DATE_FORMAT = "yyyyMMddHHmmssSSS";

    private final ExportContext ctx;
    private final ObjectMapper mapper = new ObjectMapper();
    long objects, attributes, samples, fileSamples, relationships, secrets;

    public JexWriter(ExportContext ctx) {
        this.ctx = ctx;
        mapper.getFactory().disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);
    }

    /** writes the archive to the file */
    public void write(Path file) throws Exception {
        Map<Long, List<JsonObject>> children = new HashMap<>();
        List<JsonObject> roots = new ArrayList<>();
        for (JsonObject object : ctx.objects) {
            Long holder = object.getId() == ctx.request.scope ? null : writtenAncestor(object.getId());
            if (holder == null) roots.add(object);
            else children.computeIfAbsent(holder, k -> new ArrayList<>()).add(object);
        }
        try (OutputStream out = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(out)) {
            int[] done = {0};
            for (JsonObject root : roots) writeObject(zip, root, "", children, done);
            writeRelationships(zip);
            writeManifest(zip, ctx.objects.size());
        }
    }

    private Long writtenAncestor(long id) {
        Set<Long> seen = new HashSet<>();
        Long current = ctx.source.parent(id);
        while (current != null && seen.add(current)) {
            if (ctx.ids.contains(current)) return current;
            if (current == ctx.request.scope) return null;
            current = ctx.source.parent(current);
        }
        return null;
    }

    private void writeObject(ZipOutputStream zip, JsonObject object, String folder, Map<Long, List<JsonObject>> children,
                             int[] done) throws Exception {
        ctx.checkCancelled();
        ctx.progress.update(ExportPart.JEX, done[0]++, ctx.objects.size());
        long id = object.getId();
        zip.putNextEntry(new ZipEntry(folder + "o_" + id + ".json"));
        mapper.writeValue(zip, objectJson(object));
        zip.closeEntry();
        objects++;

        if (!"Link".equals(object.getJevisClass())) {
            for (JsonAttribute attribute : ctx.source.attributes(id)) {
                String name = attribute.getType();
                if (name == null || name.trim().isEmpty() || name.contains("/") || name.contains("\\") || name.contains("..")) {
                    ctx.warnings.add("Attribute name not usable in the archive: " + id + ":" + name);
                    continue;
                }
                if (ctx.classes.isSecret(object.getJevisClass(), name, attribute.getPrimitiveType())) {
                    ctx.secret(id, name);
                    secrets++;
                    continue;
                }
                if (attribute.getPrimitiveType() == JEVisConstants.PrimitiveType.FILE) {
                    writeFiles(zip, folder, id, attribute);
                } else {
                    zip.putNextEntry(new ZipEntry(folder + "a_" + id + "_" + name + ".json"));
                    writeAttribute(zip, id, attribute);
                    zip.closeEntry();
                    attributes++;
                }
            }
        }
        for (JsonObject child : children.getOrDefault(id, Collections.emptyList())) {
            writeObject(zip, child, folder + id + "/", children, done);
        }
    }

    /** @return the object file content: name, class, local names */
    ObjectNode objectJson(JsonObject object) {
        ObjectNode node = mapper.createObjectNode();
        node.put("name", object.getName());
        node.put("class", object.getJevisClass());
        ArrayNode lang = node.putArray("lang");
        if (object.getI18n() != null) {
            for (JsonI18n i18n : object.getI18n()) {
                if (i18n.getKey() == null || i18n.getValue() == null) continue;
                lang.addObject().put(i18n.getKey(), i18n.getValue());
            }
        }
        return node;
    }

    private void writeAttribute(OutputStream out, long id, JsonAttribute attribute) throws Exception {
        JsonGenerator gen = mapper.getFactory().createGenerator(out, JsonEncoding.UTF8);
        gen.setCodec(mapper);
        gen.writeStartObject();
        gen.writeStringField("attribute", attribute.getType());
        if (attribute.getInputSampleRate() != null && !attribute.getInputSampleRate().isEmpty()) {
            gen.writeStringField("sampleRate", attribute.getInputSampleRate());
        }
        if (attribute.getInputUnit() != null) gen.writeObjectField("unit", attribute.getInputUnit());
        gen.writeArrayFieldStart("samples");
        for (DateTime[] window : DataParts.windows(time(attribute.getBegins()), time(attribute.getEnds()))) {
            for (JsonSample sample : ctx.source.samples(id, attribute.getType(), window[0], window[1])) {
                Long millis = ExportContext.millis(sample);
                if (millis == null) continue;
                gen.writeStartObject();
                gen.writeStringField("t", new DateTime(millis, ctx.request.zone).toString());
                gen.writeStringField("v", sample.getValue());
                gen.writeStringField("n", sample.getNote() != null ? sample.getNote() : "");
                gen.writeEndObject();
                samples++;
            }
        }
        gen.writeEndArray();
        gen.writeEndObject();
        gen.flush();
    }

    private static DateTime time(String ts) {
        if (ts == null || ts.isEmpty()) return null;
        try {
            return JsonFactory.sampleDTF.parseDateTime(ts);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void writeFiles(ZipOutputStream zip, String folder, long id, JsonAttribute attribute) throws Exception {
        boolean any = false;
        Set<String> used = new HashSet<>();
        for (JsonSample sample : ctx.source.samples(id, attribute.getType(), null, null)) {
            Long millis = ExportContext.millis(sample);
            byte[] content = ctx.source.file(id, attribute.getType(), sample);
            if (millis == null || content == null) {
                ctx.warnings.add("File sample without content skipped in the archive: " + id + ":" + attribute.getType() + " at " + sample.getTs());
                continue;
            }
            String entry = folder + "a_" + id + "_" + attribute.getType() + "/"
                    + DateTimeFormat.forPattern(FILE_DATE_FORMAT).print(new DateTime(millis, ctx.request.zone)) + "/"
                    + StructureParts.safeName(sample.getValue());
            if (!used.add(entry)) continue;
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(content);
            zip.closeEntry();
            fileSamples++;
            any = true;
        }
        if (any) attributes++;
    }

    private void writeRelationships(ZipOutputStream zip) throws IOException {
        List<JsonRelationship> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonObject object : ctx.objects) {
            for (JsonRelationship rel : ctx.source.relationships(object.getId())) {
                if (rel.getType() == JEVisConstants.ObjectRelationship.PARENT
                        || rel.getType() == JEVisConstants.ObjectRelationship.DELETED_PARENT) continue;
                if (seen.add(rel.getFrom() + "_" + rel.getTo() + "_" + rel.getType())) {
                    JsonRelationship copy = new JsonRelationship();
                    copy.setFrom(rel.getFrom());
                    copy.setTo(rel.getTo());
                    copy.setType(rel.getType());
                    list.add(copy);
                }
            }
        }
        zip.putNextEntry(new ZipEntry(RELATIONSHIPS_FILE));
        mapper.writeValue(zip, list);
        zip.closeEntry();
        relationships = list.size();
    }

    private void writeManifest(ZipOutputStream zip, int expected) throws IOException {
        ObjectNode manifest = mapper.createObjectNode();
        manifest.put("formatVersion", FORMAT_VERSION);
        manifest.put("exporterRevision", EXPORTER_REVISION);
        manifest.put("created", new DateTime(ctx.request.zone).toString());
        manifest.put("complete", objects == expected);
        manifest.put("objectsExpected", expected);
        manifest.put("objectsWritten", objects);
        manifest.put("attributesWritten", attributes);
        manifest.put("samplesWritten", samples);
        manifest.put("fileSamplesWritten", fileSamples);
        manifest.put("relationshipsWritten", relationships);
        manifest.put("passwordAttributesSkipped", secrets);
        manifest.put("unreadableObjectsSkipped", ctx.skippedUnreadable);
        manifest.putArray("rootObjectIds").add(ctx.request.scope);
        zip.putNextEntry(new ZipEntry(MANIFEST_FILE));
        mapper.writeValue(zip, manifest);
        zip.closeEntry();
    }

    static void write(ExportContext ctx) throws Exception {
        String name = StructureParts.zipName(ctx.paths.name(ctx.scope)).replace(' ', '_');
        String path = "jex/" + name + ".jex";
        Path file = ctx.file(path, ExportPart.JEX);
        JexWriter writer = new JexWriter(ctx);
        writer.write(file);
        ctx.added(file);
        ctx.count("jex.objects", writer.objects);
        ctx.count("jex.samples", writer.samples);
        ctx.count("jex.fileSamples", writer.fileSamples);
        ctx.count("jex.relationships", writer.relationships);
    }
}
