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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.export.ExportContext;
import org.jevis.commons.export.ExportRequest;
import org.joda.time.DateTime;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;

/**
 * Export jobs of the web service (tender point 16, docs/EXPORT-HANDOVER.md section 3): a bounded pool, one queued or
 * running job per user, state in {@code jobs/<id>/job.json} next to the ZIP, expiry of the ZIP after the keep days.
 */
final class ExportJobs {

    private static final Logger logger = LogManager.getLogger(ExportJobs.class);
    static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    static final String QUEUED = "queued", RUNNING = "running", DONE = "done", FAILED = "failed",
            CANCELLED = "cancelled", EXPIRED = "expired";
    static final int QUEUE = 20;
    /** job.json is kept this long (the deletion record refers to the SHA-256 of handover packages) */
    static final long KEEP_RECORD_MILLIS = 400L * 24 * 3600 * 1000;
    static final long MIN_FREE_BYTES = 1024L * 1024 * 1024;
    static final String JOB_FILE = "job.json";

    /** what the job does: writes the ZIP, returns size and checksum */
    interface Task {
        ExportResult run(Job job, Path staging, Path zip) throws Exception;
    }

    static final class ExportResult {
        long bytes;
        String sha256;
    }

    /** a job; the fields are the JSON of the contract */
    static final class Job {
        public String id;
        public String name;
        public String state = QUEUED;
        public Map<String, Object> scope = new LinkedHashMap<>();
        public List<String> parts = new ArrayList<>();
        public String from, until, timeZone, aggregation, language;
        /** whole period (from/until null) */
        public boolean allTime;
        public boolean xlsx;
        public Map<String, Object> createdBy = new LinkedHashMap<>();
        public String created, started, finished, expires;
        public Map<String, Object> progress = new LinkedHashMap<>();
        public Long bytes;
        public String sha256;
        public String fileName;
        public Map<String, Object> error;
        public Long schedule;

        long userId() {
            Object id = createdBy.get("id");
            return id instanceof Number ? ((Number) id).longValue() : -1;
        }

        long scopeId() {
            Object id = scope.get("id");
            return id instanceof Number ? ((Number) id).longValue() : -1;
        }

        boolean active() {
            return QUEUED.equals(state) || RUNNING.equals(state);
        }

        Map<String, Object> json() {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = MAPPER.convertValue(this, LinkedHashMap.class);
            return map;
        }
    }

    /** an error of the contract */
    static final class Refused extends Exception {
        final int status;
        final String code;
        final Job job;

        Refused(int status, String code, String message, Job job) {
            super(message);
            this.status = status;
            this.code = code;
            this.job = job;
        }
    }

    private static ExportJobs instance;

    private final Path dir;
    private final int keepDays;
    private final ThreadPoolExecutor pool;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final Map<String, Future<?>> futures = new ConcurrentHashMap<>();
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();
    private ScheduledExecutorService cleanup;
    /** called after every job (scheduled exports record failures) */
    private volatile java.util.function.Consumer<Job> finished = job -> {
    };

    void onFinished(java.util.function.Consumer<Job> listener) {
        this.finished = listener != null ? listener : job -> {
        };
    }

    ExportJobs(Path dir, int threads, int keepDays) {
        this.dir = dir;
        this.keepDays = keepDays;
        this.pool = new ThreadPoolExecutor(threads, threads, 1, TimeUnit.MINUTES, new LinkedBlockingQueue<>(QUEUE), r -> {
            Thread thread = new Thread(r, "export-job");
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            return thread;
        });
        load();
    }

    /** starts the job manager of the web service (Main) */
    static synchronized ExportJobs start(Path dir, int threads, int keepDays) {
        if (instance == null) {
            instance = new ExportJobs(dir, threads, keepDays);
            instance.cleanup = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "export-cleanup");
                thread.setDaemon(true);
                return thread;
            });
            instance.cleanup.scheduleWithFixedDelay(() -> instance.cleanup(System.currentTimeMillis()), 0, 1, TimeUnit.HOURS);
        }
        return instance;
    }

    static synchronized ExportJobs get() {
        if (instance == null) {
            start(org.jevis.commons.ws.sql.Config.getExportDir().toPath(), org.jevis.commons.ws.sql.Config.getExportThreads(),
                    org.jevis.commons.ws.sql.Config.getExportKeepDays());
        }
        return instance;
    }

    static synchronized void shutdown() {
        if (instance != null) {
            instance.pool.shutdownNow();
            if (instance.cleanup != null) instance.cleanup.shutdownNow();
            instance = null;
        }
    }

    Path dir() {
        return dir;
    }

    private Path jobDir(String id) {
        return dir.resolve("jobs").resolve(id);
    }

    /** reads the jobs on disk; queued and running jobs of an earlier start failed */
    private void load() {
        Path root = dir.resolve("jobs");
        if (!Files.isDirectory(root)) return;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
            for (Path jobDir : stream) {
                Path file = jobDir.resolve(JOB_FILE);
                if (!Files.isRegularFile(file)) continue;
                try {
                    Job job = MAPPER.readValue(file.toFile(), Job.class);
                    if (job.active()) {
                        fail(job, "INTERRUPTED", "The web service was restarted while the job was " + job.state);
                        deleteTree(jobDir.resolve("work"));
                    }
                    jobs.put(job.id, job);
                } catch (Exception e) {
                    logger.warn("Could not read export job {}", file, e);
                }
            }
        } catch (IOException e) {
            logger.error("Could not read the export jobs in {}", root, e);
        }
    }

    private void save(Job job) {
        try {
            Path jobDir = jobDir(job.id);
            Files.createDirectories(jobDir);
            Path tmp = jobDir.resolve(JOB_FILE + ".tmp");
            MAPPER.writeValue(tmp.toFile(), job);
            Files.move(tmp, jobDir.resolve(JOB_FILE), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            logger.error("Could not save export job {}", job.id, e);
        }
    }

    private void fail(Job job, String code, String message) {
        job.state = FAILED;
        job.finished = DateTime.now().toString();
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        job.error = error;
        save(job);
    }

    /**
     * Queues the job.
     *
     * @throws Refused {@code 409 JOB_RUNNING} if the user has a queued or running job, {@code 503 BUSY} if the queue
     *                 is full
     */
    synchronized Job submit(Job job, Task task) throws Refused {
        for (Job other : jobs.values()) {
            if (other.active() && other.userId() == job.userId()) throw new Refused(409, "JOB_RUNNING", "A job of the user is still running", other);
        }
        job.id = UUID.randomUUID().toString();
        job.state = QUEUED;
        job.created = DateTime.now().toString();
        jobs.put(job.id, job);
        save(job);
        try {
            futures.put(job.id, pool.submit(() -> execute(job, task)));
        } catch (RejectedExecutionException e) {
            jobs.remove(job.id);
            deleteTree(jobDir(job.id));
            throw new Refused(503, "BUSY", "Too many export jobs, try again later", null);
        }
        return job;
    }

    private void execute(Job job, Task task) {
        Path jobDir = jobDir(job.id);
        Path staging = jobDir.resolve("work");
        try {
            if (cancelled.contains(job.id)) return;
            job.state = RUNNING;
            job.started = DateTime.now().toString();
            save(job);
            Files.createDirectories(staging);
            if (staging.toFile().getUsableSpace() < MIN_FREE_BYTES) {
                fail(job, "DISK_FULL", "Less than 1 GiB free disk space");
                return;
            }
            Path zip = jobDir.resolve(job.fileName);
            ExportResult result = task.run(job, staging, zip);
            job.bytes = result.bytes;
            job.sha256 = result.sha256;
            job.state = DONE;
            job.finished = DateTime.now().toString();
            job.expires = DateTime.now().plusDays(keepDays).toString();
            job.progress.clear();
            save(job);
            logger.info("Export job {} done: {} bytes", job.id, job.bytes);
        } catch (ExportContext.Stop stop) {
            if ("CANCELLED".equals(stop.code)) {
                job.state = CANCELLED;
                job.finished = DateTime.now().toString();
                save(job);
            } else {
                fail(job, stop.code, stop.getMessage());
            }
            deleteZip(job);
        } catch (ExportRequest.Invalid invalid) {
            fail(job, invalid.code, invalid.getMessage());
            deleteZip(job);
        } catch (Throwable t) {
            logger.error("Export job {} failed", job.id, t);
            fail(job, "ERROR", t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            deleteZip(job);
        } finally {
            deleteTree(staging);
            futures.remove(job.id);
            cancelled.remove(job.id);
            try {
                finished.accept(job);
            } catch (Exception e) {
                logger.warn("Listener of export job {} failed", job.id, e);
            }
        }
    }

    /** @return whether the job was cancelled (checked by the export while it runs) */
    boolean isCancelled(String id) {
        return cancelled.contains(id);
    }

    /** progress of a running job (not saved to disk on every update) */
    void progress(Job job, String part, int done, int total) {
        Map<String, Object> progress = new LinkedHashMap<>();
        progress.put("part", part);
        progress.put("done", done);
        progress.put("total", total);
        job.progress = progress;
    }

    Job job(String id) {
        return id == null ? null : jobs.get(id);
    }

    /** @return the jobs, newest first; of one user or all (null) */
    List<Job> list(Long userId) {
        List<Job> result = new ArrayList<>();
        for (Job job : jobs.values()) if (userId == null || job.userId() == userId) result.add(job);
        result.sort(Comparator.comparing((Job j) -> j.created != null ? j.created : "").reversed());
        return result;
    }

    /** @return the latest finished job of the scope that contains the given part */
    Job latestDone(long scope, String part) {
        Job best = null;
        for (Job job : jobs.values()) {
            if (job.scopeId() != scope || job.sha256 == null || !(DONE.equals(job.state) || EXPIRED.equals(job.state))) continue;
            if (part != null && !job.parts.contains(part)) continue;
            if (best == null || (job.finished != null && job.finished.compareTo(best.finished) > 0)) best = job;
        }
        return best;
    }

    /** @return the ZIP of a finished job, null if there is none */
    Path zip(Job job) {
        if (!DONE.equals(job.state) || job.fileName == null) return null;
        Path zip = jobDir(job.id).resolve(job.fileName);
        return Files.isRegularFile(zip) ? zip : null;
    }

    /** cancels a queued or running job, or removes the ZIP of a finished one */
    synchronized void delete(Job job) {
        if (job.active()) {
            cancelled.add(job.id);
            Future<?> future = futures.get(job.id);
            if (QUEUED.equals(job.state) && future != null && future.cancel(false)) {
                job.state = CANCELLED;
                job.finished = DateTime.now().toString();
                save(job);
                futures.remove(job.id);
            }
            return;
        }
        deleteZip(job);
        if (DONE.equals(job.state)) {
            job.state = EXPIRED;
            save(job);
        }
    }

    private void deleteZip(Job job) {
        if (job.fileName == null) return;
        try {
            Files.deleteIfExists(jobDir(job.id).resolve(job.fileName));
        } catch (IOException e) {
            logger.warn("Could not delete the ZIP of job {}", job.id, e);
        }
    }

    /** removes expired ZIPs and old job records */
    synchronized void cleanup(long now) {
        for (Job job : new ArrayList<>(jobs.values())) {
            try {
                if (DONE.equals(job.state) && job.expires != null && DateTime.parse(job.expires).getMillis() < now) {
                    deleteZip(job);
                    job.state = EXPIRED;
                    save(job);
                }
                String end = job.finished != null ? job.finished : job.created;
                if (!job.active() && end != null && DateTime.parse(end).getMillis() + KEEP_RECORD_MILLIS < now) {
                    deleteTree(jobDir(job.id));
                    jobs.remove(job.id);
                }
            } catch (Exception e) {
                logger.warn("Could not clean up export job {}", job.id, e);
            }
        }
    }

    static void deleteTree(Path path) {
        if (path == null || !Files.exists(path)) return;
        try (Stream<Path> walk = Files.walk(path)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    logger.warn("Could not delete {}", p);
                }
            });
        } catch (IOException e) {
            logger.warn("Could not delete {}", path, e);
        }
    }

    /** waits for the running jobs (tests) */
    void awaitIdle(long millis) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            boolean active = false;
            for (Job job : jobs.values()) active |= job.active();
            if (!active) return;
            Thread.sleep(20);
        }
    }
}
