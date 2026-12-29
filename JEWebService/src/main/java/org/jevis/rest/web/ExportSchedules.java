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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.NamedResource;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.keyprovider.KeyIdentityProvider;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.export.ExportPart;
import org.jevis.commons.export.ExportRequest;
import org.jevis.commons.export.ExportSchedule;
import org.jevis.commons.mail.MailMessage;
import org.jevis.commons.mail.MailSender;
import org.jevis.commons.mail.MailSettings;
import org.jevis.commons.ws.json.JsonAttribute;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.SampleHistory;
import org.jevis.commons.ws.sql.mail.MailRequestValidator;
import org.jevis.commons.ws.sql.mail.ServerMail;
import org.joda.time.DateTime;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Scheduled exports, class "Data Export Job" (tender point 16, docs/EXPORT-HANDOVER.md "Scheduled exports"): saving
 * through the web API, the runner in the web service and the targets folder, SFTP and e-mail.
 */
final class ExportSchedules {

    private static final Logger logger = LogManager.getLogger(ExportSchedules.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    static final String CLASS = "Data Export Job";
    static final String ENABLED = "Enabled", SCOPE = "Scope", PARTS = "Parts", PERIOD = "Period",
            AGGREGATION = "Aggregation", EXCEL = "Excel", LANGUAGE = "Language", TIME_ZONE = "Time Zone",
            SCHEDULE = "Schedule", TIME = "Time", DAY = "Day", TARGET = "Target", FOLDER = "Folder",
            SFTP_HOST = "SFTP Host", SFTP_PORT = "SFTP Port", SFTP_USER = "SFTP User", SFTP_PASSWORD = "SFTP Password",
            SFTP_KEY = "SFTP Private Key", SFTP_DIRECTORY = "SFTP Directory", SFTP_HOST_KEY = "SFTP Host Key",
            RECIPIENTS = "E-Mail Recipients", RUN_AS = "Run As", LAST_RUN = "Last Run", LAST_STATUS = "Last Status";
    static final List<String> TARGETS = Arrays.asList("FOLDER", "SFTP", "EMAIL");
    static final long TICK_MINUTES = 5;
    static final Duration SFTP_TIMEOUT = Duration.ofSeconds(30);

    private static ScheduledExecutorService executor;
    private static byte[] key;

    private ExportSchedules() {
    }

    // ---------------------------------------------------------------- run as (signature)

    /** @return the HMAC key of the server, created on first use */
    static synchronized byte[] key() throws IOException {
        if (key != null) return key;
        Path file = Config.getExportDir().toPath().resolve("schedule.key");
        if (Files.isRegularFile(file)) {
            key = Base64.getDecoder().decode(new String(Files.readAllBytes(file), StandardCharsets.US_ASCII).trim());
        } else {
            byte[] fresh = new byte[32];
            new SecureRandom().nextBytes(fresh);
            Files.createDirectories(file.getParent());
            Files.write(file, Base64.getEncoder().encode(fresh));
            try {
                file.toFile().setReadable(false, false);
                file.toFile().setReadable(true, true);
            } catch (Exception ignored) {
                /* best effort on file systems without permissions */
            }
            key = fresh;
        }
        return key;
    }

    /** @return {@code <user id>:<HMAC-SHA256(job id:user id)>} */
    static String sign(byte[] key, long jobId, long userId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] h = mac.doFinal((jobId + ":" + userId).getBytes(StandardCharsets.UTF_8));
            return userId + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(h);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** @return the user id of a valid "Run As" value of the job, null if missing or forged */
    static Long verify(byte[] key, long jobId, String runAs) {
        if (runAs == null) return null;
        int colon = runAs.indexOf(':');
        if (colon <= 0) return null;
        try {
            long userId = Long.parseLong(runAs.substring(0, colon));
            byte[] expected = sign(key, jobId, userId).getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(expected, runAs.trim().getBytes(StandardCharsets.UTF_8)) ? userId : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- definition

    /** the settings of a job, read from its latest attribute values */
    static final class Definition {
        long id;
        String name;
        boolean enabled;
        Long scope;
        Set<ExportPart> parts;
        ExportSchedule.Period period;
        ExportRequest.Aggregation aggregation;
        boolean xlsx;
        String language;
        ExportSchedule schedule;
        String target;
        String folder;
        String sftpHost, sftpUser, sftpDirectory, sftpHostKey, sftpPassword, sftpKey;
        int sftpPort = 22;
        List<String> recipients = new ArrayList<>();
        String runAs;
        String lastRun;
        String lastStatus;

        /**
         * @throws ExportRequest.Invalid with the code of the first invalid setting
         */
        static Definition parse(long id, String name, Map<String, String> v, Long defaultScope) {
            Definition d = new Definition();
            d.id = id;
            d.name = name;
            d.enabled = bool(v.get(ENABLED));
            Long scope = SampleHistory.firstTargetId(v.get(SCOPE));
            d.scope = scope != null ? scope : defaultScope;
            try {
                d.parts = ExportPart.parse(v.get(PARTS));
            } catch (IllegalArgumentException e) {
                throw new ExportRequest.Invalid("PARTS", e.getMessage());
            }
            d.period = ExportSchedule.periodOf(v.getOrDefault(PERIOD, "LAST_DAY"));
            if (d.period == null) throw new ExportRequest.Invalid("PERIOD", "Period must be LAST_DAY, LAST_WEEK, LAST_MONTH or LAST_YEAR");
            d.aggregation = ExportRequest.Aggregation.of(v.get(AGGREGATION));
            if (d.aggregation == null) throw new ExportRequest.Invalid("AGGREGATION", "Unknown aggregation");
            d.xlsx = v.get(EXCEL) == null || bool(v.get(EXCEL));
            d.language = "en".equals(v.get(LANGUAGE)) ? "en" : "de";
            d.schedule = ExportSchedule.parse(v.get(SCHEDULE), v.get(TIME), v.get(DAY), v.get(TIME_ZONE));
            d.target = v.get(TARGET) == null ? "" : v.get(TARGET).trim().toUpperCase();
            if (!TARGETS.contains(d.target)) throw new ExportRequest.Invalid("TARGET", "Target must be FOLDER, SFTP or EMAIL");
            d.folder = trim(v.get(FOLDER));
            d.sftpHost = trim(v.get(SFTP_HOST));
            d.sftpUser = trim(v.get(SFTP_USER));
            d.sftpDirectory = trim(v.get(SFTP_DIRECTORY));
            d.sftpHostKey = trim(v.get(SFTP_HOST_KEY));
            d.sftpPassword = v.get(SFTP_PASSWORD);
            d.sftpKey = v.get(SFTP_KEY);
            if (trim(v.get(SFTP_PORT)) != null) {
                try {
                    d.sftpPort = Integer.parseInt(v.get(SFTP_PORT).trim());
                } catch (NumberFormatException e) {
                    throw new ExportRequest.Invalid("SFTP", "Invalid port");
                }
            }
            if (trim(v.get(RECIPIENTS)) != null) {
                for (String address : v.get(RECIPIENTS).split("[;,\\s]+")) if (!address.trim().isEmpty()) d.recipients.add(address.trim());
            }
            d.runAs = v.get(RUN_AS);
            d.lastRun = v.get(LAST_RUN);
            d.lastStatus = v.get(LAST_STATUS);
            return d;
        }

        /** checks the target settings */
        void validateTarget(String targetRoot) {
            switch (target) {
                case "FOLDER":
                    targetFolder(targetRoot, folder);
                    break;
                case "SFTP":
                    if (sftpHost == null || sftpUser == null) throw new ExportRequest.Invalid("SFTP", "Host and user are required");
                    if (empty(sftpPassword) && empty(sftpKey)) throw new ExportRequest.Invalid("SFTP", "A password or a private key is required");
                    if (sftpPort < 1 || sftpPort > 65535) throw new ExportRequest.Invalid("SFTP", "Invalid port");
                    break;
                default:
                    if (recipients.isEmpty()) throw new ExportRequest.Invalid("EMAIL", "At least one recipient is required");
                    try {
                        MailRequestValidator.checkRecipients(recipients);
                    } catch (MailRequestValidator.InvalidMailRequestException e) {
                        throw new ExportRequest.Invalid("EMAIL", e.getMessage());
                    }
            }
        }

        /** @return the export request for a run planned at the time */
        ExportRequest request(DateTime planned) {
            ExportRequest r = new ExportRequest();
            r.scope = scope;
            r.parts = parts;
            r.zone = schedule.zone;
            DateTime[] bounds = ExportSchedule.period(period, planned, schedule.zone);
            r.from = bounds[0];
            r.until = bounds[1];
            r.aggregation = aggregation;
            r.xlsx = xlsx;
            r.language = language;
            r.name = name;
            r.validate();
            return r;
        }
    }

    private static boolean bool(String text) {
        return text != null && ("true".equalsIgnoreCase(text.trim()) || "1".equals(text.trim()));
    }

    private static String trim(String text) {
        return text == null || text.trim().isEmpty() ? null : text.trim();
    }

    private static boolean empty(String text) {
        return text == null || text.isEmpty();
    }

    /**
     * @return the folder below the configured root
     * @throws ExportRequest.Invalid {@code FOLDER_DISABLED} without root, {@code FOLDER} for absolute paths or ".."
     */
    static Path targetFolder(String root, String sub) {
        if (root == null || root.trim().isEmpty()) {
            throw new ExportRequest.Invalid("FOLDER_DISABLED", "Folder targets are off (webservice.export.targetroot)");
        }
        String s = sub == null ? "" : sub.trim().replace('\\', '/');
        if (s.startsWith("/") || s.contains(":") || Arrays.asList(s.split("/")).contains("..")) {
            throw new ExportRequest.Invalid("FOLDER", "The folder must be relative to the export target folder");
        }
        Path base = Paths.get(root).toAbsolutePath().normalize();
        Path target = s.isEmpty() ? base : base.resolve(s).normalize();
        if (!target.startsWith(base)) throw new ExportRequest.Invalid("FOLDER", "The folder must be below the export target folder");
        return target;
    }

    // ---------------------------------------------------------------- reading jobs

    static Map<String, String> values(WebObjects.Env env, long id) {
        Map<String, String> values = new HashMap<>();
        for (JsonAttribute attribute : env.attributes(id)) {
            JsonSample latest = attribute.getLatestValue();
            if (latest != null && latest.getValue() != null) values.put(attribute.getType(), latest.getValue());
        }
        return values;
    }

    /** @return the nearest organisation or building at or above the object */
    static Long site(WebObjects.Env env, long id) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            JsonObject object = env.object(current);
            if (object != null && WebExports.SITE_CLASSES.contains(object.getJevisClass())) return current;
            current = env.parent(current);
        }
        return null;
    }

    static Map<String, Object> json(WebObjects.Env env, JsonObject object) {
        Map<String, String> v = values(env, object.getId());
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", object.getId());
        json.put("name", object.getName());
        json.put("parent", env.parent(object.getId()));
        json.put("enabled", bool(v.get(ENABLED)));
        Long scope = SampleHistory.firstTargetId(v.get(SCOPE));
        json.put("scope", scope != null ? scope : site(env, object.getId()));
        json.put("parts", v.get(PARTS) != null ? Arrays.asList(v.get(PARTS).split("[,;\\s]+")) : Collections.emptyList());
        json.put("period", v.get(PERIOD));
        json.put("aggregation", v.getOrDefault(AGGREGATION, "NONE"));
        json.put("xlsx", v.get(EXCEL) == null || bool(v.get(EXCEL)));
        json.put("language", v.getOrDefault(LANGUAGE, "de"));
        json.put("timeZone", v.get(TIME_ZONE));
        json.put("schedule", v.get(SCHEDULE));
        json.put("time", v.get(TIME));
        json.put("day", v.get(DAY));
        json.put("target", v.get(TARGET));
        json.put("folder", v.get(FOLDER));
        Map<String, Object> sftp = new LinkedHashMap<>();
        sftp.put("host", v.get(SFTP_HOST));
        sftp.put("port", v.get(SFTP_PORT));
        sftp.put("user", v.get(SFTP_USER));
        sftp.put("directory", v.get(SFTP_DIRECTORY));
        sftp.put("hostKey", v.get(SFTP_HOST_KEY));
        sftp.put("hasPassword", !empty(v.get(SFTP_PASSWORD)));
        sftp.put("hasKey", !empty(v.get(SFTP_KEY)));
        json.put("sftp", sftp);
        json.put("recipients", v.get(RECIPIENTS) != null ? Arrays.asList(v.get(RECIPIENTS).split("[;,\\s]+")) : Collections.emptyList());
        Long runAs = null;
        try {
            runAs = verify(key(), object.getId(), v.get(RUN_AS));
        } catch (IOException e) {
            logger.warn("Could not read the schedule key", e);
        }
        Map<String, Object> runAsJson = null;
        if (runAs != null) {
            runAsJson = new LinkedHashMap<>();
            runAsJson.put("id", runAs);
            JsonObject user = env.object(runAs);
            runAsJson.put("account", user != null ? user.getName() : null);
        }
        json.put("runAs", runAsJson);
        json.put("runAsValid", runAs != null);
        json.put("lastRun", v.get(LAST_RUN));
        Object status = v.get(LAST_STATUS);
        try {
            if (status != null) status = MAPPER.readTree((String) status);
        } catch (Exception ignored) {
            /* plain text */
        }
        json.put("lastStatus", status);
        try {
            ExportSchedule schedule = ExportSchedule.parse(v.get(SCHEDULE), v.get(TIME), v.get(DAY), v.get(TIME_ZONE));
            DateTime next = schedule.nextPlanned(DateTime.now());
            json.put("nextRun", next != null ? next.toString() : null);
        } catch (ExportRequest.Invalid e) {
            json.put("nextRun", null);
        }
        json.put("canWrite", env.canWrite(object));
        return json;
    }

    static Map<String, Object> list(WebObjects.Env env, Long site) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject object : env.objects()) {
            if (!CLASS.equals(object.getJevisClass()) || WebObjects.deleted(object) || !env.canRead(object)) continue;
            if (site != null && !below(env, object.getId(), site)) continue;
            list.add(json(env, object));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schedules", list);
        return result;
    }

    private static boolean below(WebObjects.Env env, long id, long ancestor) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            if (current == ancestor) return true;
            current = env.parent(current);
        }
        return false;
    }

    // ---------------------------------------------------------------- saving

    /** @return the attribute values of the body (only the given keys; secrets only if present) */
    static Map<String, String> fromBody(JsonNode body) {
        Map<String, String> v = new LinkedHashMap<>();
        if (body.has("enabled")) v.put(ENABLED, String.valueOf(body.path("enabled").asBoolean()));
        if (body.has("scope")) v.put(SCOPE, body.path("scope").isNull() ? "" : body.path("scope").asText());
        if (body.has("parts")) {
            List<String> parts = new ArrayList<>();
            if (body.path("parts").isArray()) for (JsonNode p : body.path("parts")) parts.add(p.asText());
            else parts.add(body.path("parts").asText());
            v.put(PARTS, String.join(",", parts));
        }
        text(body, "period", PERIOD, v);
        text(body, "aggregation", AGGREGATION, v);
        if (body.has("xlsx")) v.put(EXCEL, String.valueOf(body.path("xlsx").asBoolean()));
        text(body, "language", LANGUAGE, v);
        text(body, "timeZone", TIME_ZONE, v);
        text(body, "schedule", SCHEDULE, v);
        text(body, "time", TIME, v);
        text(body, "day", DAY, v);
        text(body, "target", TARGET, v);
        text(body, "folder", FOLDER, v);
        JsonNode sftp = body.path("sftp");
        text(sftp, "host", SFTP_HOST, v);
        text(sftp, "port", SFTP_PORT, v);
        text(sftp, "user", SFTP_USER, v);
        text(sftp, "directory", SFTP_DIRECTORY, v);
        text(sftp, "hostKey", SFTP_HOST_KEY, v);
        text(sftp, "password", SFTP_PASSWORD, v);
        text(sftp, "privateKey", SFTP_KEY, v);
        if (body.has("recipients")) {
            List<String> list = new ArrayList<>();
            if (body.path("recipients").isArray()) for (JsonNode r : body.path("recipients")) list.add(r.asText());
            else list.add(body.path("recipients").asText());
            v.put(RECIPIENTS, String.join(";", list));
        }
        return v;
    }

    private static void text(JsonNode node, String field, String attribute, Map<String, String> v) {
        if (node.has(field)) v.put(attribute, node.path(field).isNull() ? "" : node.path(field).asText());
    }

    /** {@code POST} (id null) and {@code PUT} of a schedule */
    static WebEdit.Reply save(SQLDataSource ds, WebObjectsSql env, Long id, JsonNode body) throws Exception {
        JsonObject object = null;
        Long parent;
        String name;
        if (id != null) {
            object = env.object(id);
            if (object == null || !CLASS.equals(object.getJevisClass()) || WebObjects.deleted(object) || !env.canRead(object)) {
                return WebEdit.Reply.notFound("Scheduled export not found");
            }
            if (!env.canWrite(object)) return WebAdmin.error(403, "RIGHTS", "No write right on the scheduled export");
            parent = env.parent(id);
            name = body.hasNonNull("name") ? body.path("name").asText().trim() : object.getName();
        } else {
            if (!body.path("parent").canConvertToLong()) return WebAdmin.error(400, "PARENT", "parent is required");
            parent = body.path("parent").asLong();
            JsonObject p = env.object(parent);
            if (p == null || WebObjects.deleted(p) || !env.canRead(p)) return WebEdit.Reply.notFound("Parent not found");
            if (!env.canCreate(p, CLASS)) return WebAdmin.error(403, "RIGHTS", "No right to create a scheduled export here");
            name = body.path("name").asText("").trim();
        }
        if (name.isEmpty()) return WebAdmin.error(400, "NAME", "name is required");

        Map<String, String> current = id != null ? values(env, id) : new HashMap<>();
        Map<String, String> changes = fromBody(body);
        Map<String, String> merged = new HashMap<>(current);
        merged.putAll(changes);
        Long defaultScope = parent != null ? site(env, parent) : null;
        Definition d = Definition.parse(id != null ? id : 0, name, merged, defaultScope);
        if (d.scope == null) throw new ExportRequest.Invalid("SCOPE", "No scope and no site above the parent");
        JsonObject scope = env.object(d.scope);
        if (scope == null || WebObjects.deleted(scope) || !env.canRead(scope)) throw new ExportRequest.Invalid("SCOPE", "Scope not found");
        if (!WebExports.manages(env, d.scope)) {
            return WebAdmin.error(403, "PART_RIGHTS", "Scheduled exports are managed by site managers and Sys Admins");
        }
        d.validateTarget(Config.getExportTargetRoot());

        if (object == null) {
            object = env.create(parent, CLASS, name, null);
        } else if (!name.equals(object.getName())) {
            env.update(object, name, object.getisPublic(), null);
        }
        long jobId = object.getId();
        changes.put(RUN_AS, sign(key(), jobId, env.userId()));
        DateTime now = DateTime.now();
        for (Map.Entry<String, String> e : changes.entrySet()) {
            if (Objects.equals(current.get(e.getKey()), e.getValue())) continue;
            int type = ENABLED.equals(e.getKey()) || EXCEL.equals(e.getKey()) ? JEVisConstants.PrimitiveType.BOOLEAN
                    : DAY.equals(e.getKey()) || SFTP_PORT.equals(e.getKey()) ? JEVisConstants.PrimitiveType.LONG
                    : JEVisConstants.PrimitiveType.STRING;
            if (type == JEVisConstants.PrimitiveType.LONG && e.getValue().isEmpty()) continue;
            env.writeSamples(jobId, e.getKey(), type, new ArrayList<>(Collections.singletonList(WebEdit.sample(now, e.getValue(), null))));
        }
        WebExports.log(ds, "EXPORT", jobId, "web:export-schedule-" + (id == null ? "create" : "change") + " " + jobId);
        return id == null ? WebEdit.Reply.created(json(env, env.object(jobId))) : WebEdit.Reply.ok(json(env, env.object(jobId)));
    }

    static WebEdit.Reply delete(SQLDataSource ds, WebObjectsSql env, long id) throws Exception {
        JsonObject object = env.object(id);
        if (object == null || !CLASS.equals(object.getJevisClass()) || WebObjects.deleted(object) || !env.canRead(object)) {
            return WebEdit.Reply.notFound("Scheduled export not found");
        }
        if (!env.canDelete(object)) return WebAdmin.error(403, "RIGHTS", "No delete right on the scheduled export");
        env.recycle(object);
        WebExports.log(ds, "EXPORT", id, "web:export-schedule-delete " + id);
        return WebEdit.Reply.noContent();
    }

    /** {@code POST schedules/{id}/run}: the caller must manage the scope; runs as the signed user */
    static WebEdit.Reply runNow(SQLDataSource ds, WebObjectsSql env, long id) throws Exception {
        JsonObject object = env.object(id);
        if (object == null || !CLASS.equals(object.getJevisClass()) || WebObjects.deleted(object) || !env.canRead(object)) {
            return WebEdit.Reply.notFound("Scheduled export not found");
        }
        Definition d = Definition.parse(id, object.getName(), values(env, id), site(env, id));
        if (d.scope == null || !WebExports.manages(env, d.scope)) {
            return WebAdmin.error(403, "PART_RIGHTS", "Scheduled exports are run by site managers and Sys Admins");
        }
        Long runAs = verify(key(), id, d.runAs);
        if (runAs == null) return WebAdmin.error(409, "RUN_AS", "The scheduled export has no valid owner, save it again");
        JsonObject user = env.object(runAs);
        ExportJobs.Job job = start(d, DateTime.now(), runAs, user != null ? user.getName() : String.valueOf(runAs));
        WebExports.log(ds, "EXPORT", id, "web:export-schedule-run " + id + " " + job.id);
        return new WebEdit.Reply(202, job.json());
    }

    /** queues the export of the job; the task delivers it and writes the status */
    static ExportJobs.Job start(Definition d, DateTime planned, long userId, String account) throws Exception {
        ExportRequest request = d.request(planned);
        ExportJobs jobs = ExportJobs.get();
        ExportJobs.Job job = new ExportJobs.Job();
        SQLDataSource ds = null;
        String user = account;
        try {
            ds = SQLDataSource.runAs(userId);
            if (user == null) user = ds.getCurrentUser().getAccountName();
            WebObjectsSql env = new WebObjectsSql(ds, false);
            JsonObject scope = env.object(d.scope);
            if (scope == null || !env.canRead(scope)) throw new ExportRequest.Invalid("SCOPE", "Scope not found");
            job = WebExports.job(request, env, userId, user, d.id);
        } finally {
            Config.CloseDS(ds);
        }
        try {
            return jobs.submit(job, WebExports.task(request, userId, user, jobs, (j, zip, result) -> deliver(d, j, zip, result)));
        } catch (ExportJobs.Refused refused) {
            status(d.id, planned, "failed", null, refused.code, refused.getMessage());
            throw refused;
        }
    }

    // ---------------------------------------------------------------- runner

    static synchronized void startRunner() {
        if (executor != null || !Config.isExportSchedulesEnabled()) return;
        ExportJobs.get().onFinished(ExportSchedules::finished);
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "export-schedules");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(() -> {
            try {
                tick(DateTime.now());
            } catch (Throwable t) {
                logger.error("Scheduled exports failed", t);
            }
        }, 2, TICK_MINUTES, TimeUnit.MINUTES);
        logger.info("Scheduled exports enabled, checked every {} minutes", TICK_MINUTES);
    }

    static synchronized void shutdown() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    /** records a failed or cancelled scheduled job in its "Last Status" (done jobs are recorded by the delivery) */
    static void finished(ExportJobs.Job job) {
        if (job.schedule == null || ExportJobs.DONE.equals(job.state)) return;
        String code = job.error != null ? String.valueOf(job.error.get("code")) : job.state.toUpperCase();
        String message = job.error != null ? String.valueOf(job.error.get("message")) : null;
        status(job.schedule, null, job.state, job, code, message);
    }

    /** starts every due job */
    static void tick(DateTime now) throws Exception {
        SQLDataSource system = null;
        List<Definition> due = new ArrayList<>();
        Map<Long, DateTime> planned = new HashMap<>();
        try {
            system = new SQLDataSource(name -> null, false);
            for (JsonObject object : system.getObjects(CLASS, true)) {
                if (WebObjects.deleted(object)) continue;
                Map<String, String> v = new HashMap<>();
                for (JsonAttribute attribute : system.getAttributes(object.getId())) {
                    if (attribute.getLatestValue() != null) v.put(attribute.getType(), attribute.getLatestValue().getValue());
                }
                if (!bool(v.get(ENABLED))) continue;
                Definition d;
                try {
                    d = Definition.parse(object.getId(), object.getName(), v, siteOf(system, object.getId()));
                } catch (ExportRequest.Invalid e) {
                    continue;
                }
                DateTime last = null;
                try {
                    last = d.lastRun != null ? DateTime.parse(d.lastRun) : null;
                } catch (IllegalArgumentException ignored) {
                    /* never run */
                }
                DateTime when = d.schedule.due(now, last);
                if (when == null) continue;
                due.add(d);
                planned.put(d.id, when);
            }
        } finally {
            Config.CloseDS(system);
        }
        for (Definition d : due) {
            DateTime when = planned.get(d.id);
            /* the planned time is stored first, so a failing job is not repeated every 5 minutes */
            status(d.id, when, "queued", null, null, null);
            Long runAs = verify(key(), d.id, d.runAs);
            if (runAs == null || d.scope == null) {
                status(d.id, when, "failed", null, "RUN_AS", "No valid owner; save the scheduled export again in the web app");
                continue;
            }
            try {
                d.validateTarget(Config.getExportTargetRoot());
                start(d, when, runAs, null);
            } catch (ExportRequest.Invalid e) {
                status(d.id, when, "failed", null, e.code, e.getMessage());
            } catch (ExportJobs.Refused e) {
                /* status written by start */
            } catch (Exception e) {
                logger.error("Could not start scheduled export {}", d.id, e);
                status(d.id, when, "failed", null, "ERROR", e.getMessage());
            }
        }
    }

    private static Long siteOf(SQLDataSource ds, long id) throws Exception {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            JsonObject object = ds.getObject(current);
            if (object != null && WebExports.SITE_CLASSES.contains(object.getJevisClass())) return current;
            Long next = null;
            for (org.jevis.commons.ws.json.JsonRelationship rel : ds.getRelationships(current, JEVisConstants.ObjectRelationship.PARENT)) {
                if (rel.getFrom() == current) next = rel.getTo();
            }
            current = next;
        }
        return null;
    }

    /** writes "Last Run" (planned time) and "Last Status" with the server's data source (no user rights needed) */
    static void status(long id, DateTime planned, String state, ExportJobs.Job job, String code, String message) {
        SQLDataSource system = null;
        try {
            system = new SQLDataSource(name -> null, false);
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("state", state);
            s.put("time", DateTime.now().toString());
            if (job != null) {
                s.put("job", job.id);
                s.put("bytes", job.bytes);
                s.put("sha256", job.sha256);
            }
            if (code != null) {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("code", code);
                error.put("message", message);
                s.put("error", error);
            }
            DateTime now = DateTime.now();
            if (planned != null) {
                system.setSamples(id, LAST_RUN, JEVisConstants.PrimitiveType.STRING,
                        new ArrayList<>(Collections.singletonList(WebEdit.sample(now, planned.toString(), null))));
            }
            system.setSamples(id, LAST_STATUS, JEVisConstants.PrimitiveType.STRING,
                    new ArrayList<>(Collections.singletonList(WebEdit.sample(now, MAPPER.writeValueAsString(s), null))));
        } catch (Exception e) {
            logger.error("Could not write the status of scheduled export {}", id, e);
        } finally {
            Config.CloseDS(system);
        }
    }

    // ---------------------------------------------------------------- targets

    static void deliver(Definition d, ExportJobs.Job job, Path zip, ExportJobs.ExportResult result) {
        job.bytes = result.bytes;
        job.sha256 = result.sha256;
        try {
            String where;
            switch (d.target) {
                case "FOLDER":
                    Path folder = targetFolder(Config.getExportTargetRoot(), d.folder);
                    Files.createDirectories(folder);
                    Path part = folder.resolve(job.fileName + ".part");
                    Files.copy(zip, part, StandardCopyOption.REPLACE_EXISTING);
                    Files.move(part, folder.resolve(job.fileName), StandardCopyOption.REPLACE_EXISTING);
                    where = folder.resolve(job.fileName).toString();
                    break;
                case "SFTP":
                    String fingerprint = sftp(d, zip, job.fileName);
                    if (d.sftpHostKey == null && fingerprint != null) storeHostKey(d.id, fingerprint);
                    where = "sftp://" + d.sftpHost + ":" + d.sftpPort + "/" + (d.sftpDirectory != null ? d.sftpDirectory : "");
                    break;
                default:
                    where = mail(d, job, zip);
                    break;
            }
            SQLDataSource system = null;
            try {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("state", "done");
                s.put("time", DateTime.now().toString());
                s.put("job", job.id);
                s.put("bytes", result.bytes);
                s.put("sha256", result.sha256);
                s.put("target", where);
                system = new SQLDataSource(name -> null, false);
                system.setSamples(d.id, LAST_STATUS, JEVisConstants.PrimitiveType.STRING,
                        new ArrayList<>(Collections.singletonList(WebEdit.sample(DateTime.now(), MAPPER.writeValueAsString(s), null))));
            } finally {
                Config.CloseDS(system);
            }
        } catch (Exception e) {
            logger.error("Could not deliver scheduled export {} ({})", d.id, d.target, e);
            status(d.id, null, "failed", job, "TARGET", e.getMessage());
        }
    }

    private static void storeHostKey(long id, String fingerprint) {
        SQLDataSource system = null;
        try {
            system = new SQLDataSource(name -> null, false);
            system.setSamples(id, SFTP_HOST_KEY, JEVisConstants.PrimitiveType.STRING,
                    new ArrayList<>(Collections.singletonList(WebEdit.sample(DateTime.now(), fingerprint, null))));
        } catch (Exception e) {
            logger.warn("Could not store the SFTP host key of {}", id, e);
        } finally {
            Config.CloseDS(system);
        }
    }

    /**
     * Uploads as {@code <file>.part} and renames; the server key is accepted on first use and must stay the same.
     *
     * @return the fingerprint of the server key
     */
    static String sftp(Definition d, Path zip, String fileName) throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        try (SshClient client = SshClient.setUpDefaultClient()) {
            String known = d.sftpHostKey;
            client.setServerKeyVerifier((session, address, serverKey) -> {
                String fingerprint = KeyUtils.getFingerPrint(serverKey);
                seen.set(fingerprint);
                return known == null || known.equals(fingerprint);
            });
            client.setKeyIdentityProvider(KeyIdentityProvider.EMPTY_KEYS_PROVIDER);
            client.start();
            try (ClientSession session = client.connect(d.sftpUser, d.sftpHost, d.sftpPort).verify(SFTP_TIMEOUT).getSession()) {
                if (!empty(d.sftpKey)) {
                    try (InputStream in = new ByteArrayInputStream(d.sftpKey.getBytes(StandardCharsets.UTF_8))) {
                        Iterable<KeyPair> pairs = SecurityUtils.loadKeyPairIdentities(null, NamedResource.ofName("export-key"), in, null);
                        if (pairs != null) for (KeyPair pair : pairs) session.addPublicKeyIdentity(pair);
                    }
                }
                if (!empty(d.sftpPassword)) session.addPasswordIdentity(d.sftpPassword);
                try {
                    session.auth().verify(SFTP_TIMEOUT);
                } catch (IOException e) {
                    if (known != null && seen.get() != null && !known.equals(seen.get())) {
                        throw new IOException("The server key of " + d.sftpHost + " has changed (" + seen.get() + "), transfer refused");
                    }
                    throw e;
                }
                try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(session)) {
                    String dir = d.sftpDirectory == null ? "." : d.sftpDirectory;
                    while (dir.length() > 1 && dir.endsWith("/")) dir = dir.substring(0, dir.length() - 1);
                    String target = dir + "/" + fileName;
                    String part = target + ".part";
                    try (OutputStream out = sftp.write(part)) {
                        Files.copy(zip, out);
                    }
                    sftp.rename(part, target);
                }
            }
        }
        return seen.get();
    }

    /** @return the recipients; the ZIP is attached up to the mail limit, else the mail names the job to download */
    static String mail(Definition d, ExportJobs.Job job, Path zip) throws Exception {
        SQLDataSource system = null;
        try {
            system = new SQLDataSource(name -> null, false);
            MailSettings settings = ServerMail.findDefaultSettings(system);
            if (settings == null || !settings.isValid()) throw new IOException("No mail settings on the server");
            boolean de = "de".equals(d.language);
            long size = Files.size(zip);
            boolean attach = size <= MailRequestValidator.MAX_ATTACHMENT_BYTES;
            StringBuilder text = new StringBuilder();
            text.append(de ? "Geplanter Export „" : "Scheduled export \"").append(d.name).append(de ? "“" : "\"").append("\n\n");
            text.append(de ? "Zeitraum: " : "Period: ").append(job.from).append(" – ").append(job.until).append("\n");
            text.append(de ? "Größe: " : "Size: ").append(size).append(" Bytes\n");
            text.append("SHA-256: ").append(job.sha256).append("\n\n");
            if (!attach) {
                text.append(de ? "Die Datei ist zu groß für eine E-Mail. Sie kann " + Config.getExportKeepDays()
                        + " Tage lang in der Web-App unter Verwaltung → Export heruntergeladen werden (Auftrag " + job.id + ")."
                        : "The file is too large for an e-mail. It can be downloaded in the web app under Administration → Export for "
                        + Config.getExportKeepDays() + " days (job " + job.id + ").");
            }
            MailMessage message = new MailMessage().to(d.recipients)
                    .subject((de ? "JEVis-Export: " : "JEVis export: ") + d.name)
                    .text(text.toString(), false);
            if (attach) message.attach(job.fileName, Files.readAllBytes(zip), "application/zip");
            new MailSender(settings).send(message);
            return "mail:" + String.join(",", d.recipients);
        } finally {
            Config.CloseDS(system);
        }
    }
}
