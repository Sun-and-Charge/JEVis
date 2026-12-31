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
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.export.ExportPart;
import org.jevis.commons.export.ExportRunner;
import org.jevis.commons.export.PurgePlan;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonRelationship;
import org.jevis.commons.ws.sql.CachedAccessControl;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.JEVisUserSQL;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.SampleHistory;
import org.jevis.commons.ws.sql.operation.DeviceCommandSqlStore;
import org.jevis.commons.ws.sql.userlog.UserLogService;
import org.joda.time.DateTime;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.stream.Stream;

/**
 * "Delete organisation" (tender point 16, docs/EXPORT-HANDOVER.md section 5): preview with counts, typed
 * confirmation, permanent deletion of the subtree and the exclusive users, deletion record as PDF and JSON.
 * Sys Admins only.
 */
final class OrganisationPurge {

    private static final Logger logger = LogManager.getLogger(OrganisationPurge.class);
    static final String RECORDS = "purge-records";
    private static final int CHUNK = 1000;

    private OrganisationPurge() {
    }

    /** the plan with everything read from the database */
    static final class Preview {
        PurgePlan plan;
        Map<Long, JsonObject> objects;
        Map<String, Long> counts = new LinkedHashMap<>();
        ExportJobs.Job handover;
    }

    static Preview preview(SQLDataSource ds, long id) throws Exception {
        Map<Long, JsonObject> objects = new HashMap<>();
        for (JsonObject object : ds.getObjects()) objects.put(object.getId(), object);
        for (JsonObject object : ds.getDeletedObjects()) objects.put(object.getId(), object);
        Map<Long, List<Long>> children = new HashMap<>();
        Map<Long, Long> parents = new HashMap<>();
        List<JsonRelationship> memberships = new ArrayList<>();
        for (JsonRelationship rel : ds.getRelationshipTable().getAll()) {
            int type = rel.getType();
            if (type == JEVisConstants.ObjectRelationship.PARENT) {
                parents.put(rel.getFrom(), rel.getTo());
                children.computeIfAbsent(rel.getTo(), k -> new ArrayList<>()).add(rel.getFrom());
            } else if (type == JEVisConstants.ObjectRelationship.DELETED_PARENT) {
                children.computeIfAbsent(rel.getTo(), k -> new ArrayList<>()).add(rel.getFrom());
            } else if (WebEdit.isMembership(type)) {
                memberships.add(rel);
            }
        }
        Set<Long> sysAdmins = new HashSet<>();
        for (JEVisUserSQL user : CachedAccessControl.getInstance(ds, true).getUsers().values()) {
            if (user.isSysAdmin()) sysAdmins.add(user.getUserID());
        }
        Preview preview = new Preview();
        preview.objects = objects;
        preview.plan = PurgePlan.plan(id, objects, children, parents, memberships, sysAdmins, ds.getCurrentUser().getUserID());
        preview.counts = counts(ds, preview.plan, objects);
        preview.handover = ExportJobs.get().latestDone(id, ExportPart.JEX.id());
        return preview;
    }

    static Map<String, Long> counts(SQLDataSource ds, PurgePlan plan, Map<Long, JsonObject> objects) throws Exception {
        long rows = 0, notes = 0, alarms = 0, users = 0, groups = 0;
        for (long id : plan.subtree) {
            JsonObject object = objects.get(id);
            if (object == null) continue;
            String c = object.getJevisClass();
            if (SampleHistory.RAW_CLASSES.contains(c) || SampleHistory.DERIVED_CLASSES.contains(c)) rows++;
            if ("Data Notes".equals(c)) notes++;
            if ("Alarm Configuration".equals(c)) alarms++;
        }
        for (PurgePlan.User user : plan.users) if ("delete".equals(user.action)) users++;
        groups = plan.groups.size();
        List<Long> all = new ArrayList<>(plan.subtree);
        long values = count(ds, "SELECT COUNT(*) FROM sample WHERE object IN ", all);
        long corrections = SampleHistory.isAvailable(ds.getConnection())
                ? count(ds, "SELECT COUNT(*) FROM " + SampleHistory.TABLE + " WHERE object IN ", all) : 0;
        long[] files = files(all);
        /* tender point 14: the commands of the control points and of the sites (Steuerungsprotokoll) */
        DeviceCommandSqlStore commandStore = new DeviceCommandSqlStore(ds.getConnection());
        long deviceCommands = commandStore.isAvailable() ? commandStore.countForObjects(all) : 0;
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("objects", (long) plan.subtree.size());
        counts.put("rows", rows);
        counts.put("values", values);
        counts.put("files", files[0]);
        counts.put("fileBytes", files[1]);
        counts.put("notes", notes);
        counts.put("alarmConfigurations", alarms);
        counts.put("corrections", corrections);
        counts.put("deviceCommands", deviceCommands);
        counts.put("users", users);
        counts.put("groups", groups);
        return counts;
    }

    private static long count(SQLDataSource ds, String sql, List<Long> ids) throws Exception {
        long total = 0;
        for (int i = 0; i < ids.size(); i += CHUNK) {
            List<Long> chunk = ids.subList(i, Math.min(ids.size(), i + CHUNK));
            StringBuilder in = new StringBuilder("(");
            for (int j = 0; j < chunk.size(); j++) in.append(j > 0 ? "," : "").append("?");
            in.append(")");
            try (PreparedStatement ps = ds.getConnection().prepareStatement(sql + in)) {
                for (int j = 0; j < chunk.size(); j++) ps.setLong(j + 1, chunk.get(j));
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) total += rs.getLong(1);
                }
            }
        }
        return total;
    }

    /** @return {number of files, bytes} in the file folders of the objects */
    private static long[] files(List<Long> ids) {
        long[] result = {0, 0};
        File root = Config.getFileDir();
        for (Long id : ids) {
            Path dir = new File(root, String.valueOf(id)).toPath();
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(Files::isRegularFile).forEach(p -> {
                    result[0]++;
                    try {
                        result[1] += Files.size(p);
                    } catch (IOException ignored) {
                        /* counted without size */
                    }
                });
            } catch (IOException e) {
                logger.warn("Could not count the files of {}", id, e);
            }
        }
        return result;
    }

    static Map<String, Object> json(Preview p, SQLDataSource ds) {
        Map<String, Object> json = new LinkedHashMap<>();
        JsonObject org = p.objects.get(p.plan.organisation);
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("id", p.plan.organisation);
        o.put("name", org != null ? org.getName() : null);
        o.put("path", path(p.objects, p.plan.organisation, ds));
        json.put("organisation", o);
        json.put("counts", p.counts);
        List<Map<String, Object>> users = new ArrayList<>();
        for (PurgePlan.User u : p.plan.users) {
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("id", u.id);
            user.put("account", u.account);
            user.put("name", userName(ds, u.id, u.account));
            user.put("inside", u.inside);
            user.put("exclusive", u.exclusive);
            user.put("action", u.action);
            users.add(user);
        }
        json.put("users", users);
        List<Map<String, Object>> groups = new ArrayList<>();
        for (PurgePlan.Group g : p.plan.groups) {
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("id", g.id);
            group.put("name", g.name);
            group.put("inside", true);
            group.put("membersOutside", g.membersOutside);
            groups.add(group);
        }
        json.put("groups", groups);
        List<Map<String, Object>> blockers = new ArrayList<>();
        for (PurgePlan.Blocker b : p.plan.blockers) blockers.add(b.json());
        json.put("blockers", blockers);
        Map<String, Object> handover = null;
        if (p.handover != null) {
            handover = new LinkedHashMap<>();
            handover.put("job", p.handover.id);
            handover.put("finished", p.handover.finished);
            handover.put("sha256", p.handover.sha256);
        }
        json.put("latestHandover", handover);
        json.put("confirmName", org != null ? org.getName() : null);
        return json;
    }

    private static String path(Map<Long, JsonObject> objects, long id, SQLDataSource ds) {
        LinkedList<String> names = new LinkedList<>();
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            JsonObject object = objects.get(current);
            if (object == null) break;
            names.addFirst(object.getName());
            Long next = null;
            for (JsonRelationship rel : ds.getRelationships(current, JEVisConstants.ObjectRelationship.PARENT)) {
                if (rel.getFrom() == current) next = rel.getTo();
            }
            current = next;
        }
        return String.join(" / ", names);
    }

    private static String userName(SQLDataSource ds, long id, String fallback) {
        try {
            String first = ServerMailValue.value(ds, id, "First Name");
            String last = ServerMailValue.value(ds, id, "Last Name");
            String name = ((first != null ? first : "") + " " + (last != null ? last : "")).trim();
            return name.isEmpty() ? fallback : name;
        } catch (Exception e) {
            return fallback;
        }
    }

    /** reads the latest value of a user attribute */
    static final class ServerMailValue {
        static String value(SQLDataSource ds, long id, String attribute) {
            return org.jevis.commons.ws.sql.mail.ServerMail.value(ds, id, attribute);
        }
    }

    /** @return the record of the purge (before the deletion, from the preview) */
    static PurgeRecordPdf.Record record(Preview p, long userId, String account, String userName, String reason, DateTime now,
                                        String server, String organisationPath) {
        PurgeRecordPdf.Record r = new PurgeRecordPdf.Record();
        JsonObject org = p.objects.get(p.plan.organisation);
        r.id = now.toString("yyyyMMdd-HHmmss") + "_" + p.plan.organisation;
        r.organisationId = p.plan.organisation;
        r.organisationName = org != null ? org.getName() : String.valueOf(p.plan.organisation);
        r.organisationPath = organisationPath;
        r.time = now.toString();
        r.userId = userId;
        r.account = account;
        r.userName = userName;
        r.reason = reason;
        r.server = server;
        r.counts.putAll(p.counts);
        for (PurgePlan.User u : p.plan.users) {
            String text = u.account + " (Id " + u.id + (u.inside ? "" : ", außerhalb / outside") + ")";
            if ("delete".equals(u.action)) r.deletedUsers.add(text);
            else r.keptUsers.add(text);
        }
        for (PurgePlan.Group g : p.plan.groups) r.groups.add(g.name + " (Id " + g.id + ")");
        if (p.handover != null) {
            r.handoverJob = p.handover.id;
            r.handoverFinished = p.handover.finished;
            r.handoverSha256 = p.handover.sha256;
        }
        return r;
    }

    /** {@code POST …/purge}: checks, deletes, writes the record */
    static WebEdit.Reply purge(SQLDataSource ds, long id, JsonNode body) throws Exception {
        Preview p = preview(ds, id);
        JsonObject org = p.objects.get(id);
        if (org == null) return WebEdit.Reply.notFound("Organisation not found");
        String confirm = body.path("confirmName").asText("").trim();
        if (!confirm.equals(org.getName() != null ? org.getName().trim() : null)) {
            return WebAdmin.error(400, "CONFIRM", "The confirmation does not match the organisation name");
        }
        if (!p.plan.allowed()) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", "BLOCKED");
            error.put("message", "The organisation cannot be deleted yet");
            List<Map<String, Object>> blockers = new ArrayList<>();
            for (PurgePlan.Blocker b : p.plan.blockers) blockers.add(b.json());
            error.put("blockers", blockers);
            return new WebEdit.Reply(409, error);
        }
        String reason = body.path("reason").asText("").trim();
        if (reason.length() > 1000) reason = reason.substring(0, 1000);

        /* guard: what the database deletion would remove must lie in the plan */
        Map<Long, JsonObject> roots = new LinkedHashMap<>();
        for (Long root : p.plan.deleteRoots()) {
            Set<Long> ids = ds.getObjectTable().subtreeForDelete(root);
            try {
                p.plan.check(ids);
            } catch (IllegalStateException e) {
                logger.error("Deletion of organisation {} refused: {}", id, e.getMessage());
                return WebAdmin.error(409, "BLOCKED", "The deletion would reach objects outside the organisation: " + e.getMessage());
            }
            roots.put(root, p.objects.get(root));
        }

        JEVisUserSQL user = ds.getCurrentUser();
        String userName = ((user.getFirstName() != null ? user.getFirstName() : "") + " "
                + (user.getLastName() != null ? user.getLastName() : "")).trim();
        String server;
        try {
            server = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            server = null;
        }
        DateTime now = DateTime.now();
        PurgeRecordPdf.Record record = record(p, user.getUserID(), user.getAccountName(), userName.isEmpty() ? null : userName,
                reason, now, server, path(p.objects, id, ds));

        /* device_command has no foreign key (the audit survives the deletion of a point): delete the site's rows */
        DeviceCommandSqlStore commandStore = new DeviceCommandSqlStore(ds.getConnection());
        if (commandStore.isAvailable()) {
            record.counts.put("deviceCommandsDeleted", commandStore.deleteForObjects(p.plan.subtree));
        }
        Set<Long> deleted = new LinkedHashSet<>();
        for (Map.Entry<Long, JsonObject> root : roots.entrySet()) {
            if (root.getValue() == null) continue;
            deleted.addAll(ds.deleteObject(root.getValue()));
        }
        try {
            CachedAccessControl.getInstance(ds, true).invalidate();
        } catch (Exception e) {
            logger.error("Could not invalidate the access control", e);
        }
        record.counts.put("objectsDeleted", (long) deleted.size());

        Path dir = Config.getExportDir().toPath().resolve(RECORDS);
        Files.createDirectories(dir);
        Map<String, Object> json = record.json();
        ExportJobs.MAPPER.writeValue(dir.resolve(record.id + ".json").toFile(), json);
        String sha = null;
        try {
            Path pdfFile = dir.resolve(record.id + ".pdf");
            Files.write(pdfFile, PurgeRecordPdf.pdf(record));
            sha = ExportRunner.sha256(pdfFile);
            json.put("sha256", sha);
            ExportJobs.MAPPER.writeValue(dir.resolve(record.id + ".json").toFile(), json);
        } catch (Exception e) {
            logger.error("Could not write the PDF of deletion record {}", record.id, e);
        }
        UserLogService.log(ds, user, "PURGE_ORGANISATION", id, "web:admin-purge " + id + ":" + record.organisationName
                + " objects=" + deleted.size() + " values=" + record.counts.get("values") + " record=" + record.id + " sha256=" + sha);
        logger.warn("Organisation {} ({}) deleted for good by {}: {} objects", id, record.organisationName, user.getAccountName(), deleted.size());

        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("id", record.id);
        rec.put("file", record.id + ".pdf");
        rec.put("sha256", sha);
        result.put("record", rec);
        result.put("counts", record.counts);
        return WebEdit.Reply.ok(result);
    }

    static Map<String, Object> records() throws IOException {
        Path dir = Config.getExportDir().toPath().resolve(RECORDS);
        List<Map<String, Object>> list = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                for (Path file : (Iterable<Path>) files.filter(f -> f.getFileName().toString().endsWith(".json")).sorted(Comparator.reverseOrder())::iterator) {
                    try {
                        JsonNode node = ExportJobs.MAPPER.readTree(file.toFile());
                        Map<String, Object> entry = new LinkedHashMap<>();
                        entry.put("id", node.path("id").asText());
                        entry.put("organisation", ExportJobs.MAPPER.convertValue(node.path("organisation"), Map.class));
                        entry.put("time", node.path("time").asText());
                        entry.put("by", ExportJobs.MAPPER.convertValue(node.path("by"), Map.class));
                        entry.put("sha256", node.path("sha256").asText());
                        list.add(entry);
                    } catch (Exception e) {
                        logger.warn("Could not read deletion record {}", file, e);
                    }
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", list);
        return result;
    }

    /** @return the PDF of a record, null if the id is invalid or unknown */
    static Path recordPdf(String id) {
        if (id == null || !id.matches("[0-9]{8}-[0-9]{6}_[0-9]+")) return null;
        Path file = Config.getExportDir().toPath().resolve(RECORDS).resolve(id + ".pdf");
        return Files.isRegularFile(file) ? file : null;
    }
}
