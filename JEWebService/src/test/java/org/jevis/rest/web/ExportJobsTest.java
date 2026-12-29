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

import org.jevis.commons.export.ExportContext;
import org.joda.time.DateTime;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * Export jobs (tender point 16): one job per user, done/failed/cancelled, expiry, restart.
 */
public class ExportJobsTest {

    private Path dir;
    private ExportJobs jobs;

    @Before
    public void setUp() throws Exception {
        dir = Files.createTempDirectory("export-jobs-test");
        jobs = new ExportJobs(dir, 2, 7);
    }

    @After
    public void tearDown() {
        ExportJobs.deleteTree(dir);
    }

    private static ExportJobs.Job job(long user, long scope) {
        ExportJobs.Job job = new ExportJobs.Job();
        job.name = "Musterwerk";
        job.createdBy.put("id", user);
        job.createdBy.put("account", "muster");
        job.scope.put("id", scope);
        job.parts.add("jex");
        job.fileName = "Musterwerk.zip";
        return job;
    }

    private static ExportJobs.ExportResult write(Path zip) throws Exception {
        Files.write(zip, "zip".getBytes(StandardCharsets.UTF_8));
        ExportJobs.ExportResult result = new ExportJobs.ExportResult();
        result.bytes = 3;
        result.sha256 = "ab".repeat(32);
        return result;
    }

    @Test
    public void oneJobPerUserAndDone() throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        ExportJobs.Job first = jobs.submit(job(10, 1), (job, staging, zip) -> {
            assertTrue(Files.isDirectory(staging));
            go.await(10, TimeUnit.SECONDS);
            return write(zip);
        });
        try {
            jobs.submit(job(10, 1), (job, staging, zip) -> write(zip));
            fail("second job of the same user must be refused");
        } catch (ExportJobs.Refused e) {
            assertEquals(409, e.status);
            assertEquals("JOB_RUNNING", e.code);
            assertEquals(first.id, e.job.id);
        }
        ExportJobs.Job other = jobs.submit(job(11, 1), (job, staging, zip) -> write(zip));
        go.countDown();
        jobs.awaitIdle(10_000);
        assertEquals(ExportJobs.DONE, first.state);
        assertEquals(ExportJobs.DONE, other.state);
        assertNotNull(jobs.zip(first));
        assertFalse("work folder removed", Files.exists(dir.resolve("jobs").resolve(first.id).resolve("work")));
        assertEquals(1, jobs.list(10L).size());
        assertEquals(2, jobs.list(null).size());
        assertNotNull(jobs.latestDone(1, "jex"));
        assertNull(jobs.latestDone(1, "values-raw"));
    }

    @Test
    public void failuresAndCancel() throws Exception {
        ExportJobs.Job tooLarge = jobs.submit(job(20, 1), (job, staging, zip) -> {
            throw new ExportContext.Stop("TOO_LARGE", "too large");
        });
        jobs.awaitIdle(10_000);
        assertEquals(ExportJobs.FAILED, tooLarge.state);
        assertEquals("TOO_LARGE", tooLarge.error.get("code"));

        ExportJobs.Job broken = jobs.submit(job(20, 1), (job, staging, zip) -> {
            throw new IllegalStateException("kaputt");
        });
        jobs.awaitIdle(10_000);
        assertEquals("ERROR", broken.error.get("code"));

        CountDownLatch started = new CountDownLatch(1);
        ExportJobs.Job cancelled = jobs.submit(job(20, 1), (job, staging, zip) -> {
            started.countDown();
            while (!jobs.isCancelled(job.id)) Thread.sleep(10);
            throw new ExportContext.Stop("CANCELLED", "cancelled");
        });
        assertTrue(started.await(10, TimeUnit.SECONDS));
        jobs.delete(cancelled);
        jobs.awaitIdle(10_000);
        assertEquals(ExportJobs.CANCELLED, cancelled.state);
        assertNull(jobs.zip(cancelled));
    }

    @Test
    public void expiryAndRestart() throws Exception {
        ExportJobs.Job done = jobs.submit(job(30, 2), (job, staging, zip) -> write(zip));
        jobs.awaitIdle(10_000);
        Path zip = jobs.zip(done);
        assertNotNull(zip);

        jobs.cleanup(DateTime.now().plusDays(8).getMillis());
        assertEquals(ExportJobs.EXPIRED, done.state);
        assertFalse(Files.exists(zip));
        assertNotNull("checksum kept for the deletion record", jobs.latestDone(2, "jex"));

        /* a job that was running when the service stopped */
        ExportJobs.Job running = job(31, 2);
        running.id = "00000000-0000-0000-0000-000000000001";
        running.state = ExportJobs.RUNNING;
        Path runningDir = dir.resolve("jobs").resolve(running.id);
        Files.createDirectories(runningDir.resolve("work"));
        ExportJobs.MAPPER.writeValue(runningDir.resolve(ExportJobs.JOB_FILE).toFile(), running);

        ExportJobs restarted = new ExportJobs(dir, 2, 7);
        ExportJobs.Job loaded = restarted.job(running.id);
        assertEquals(ExportJobs.FAILED, loaded.state);
        assertEquals("INTERRUPTED", loaded.error.get("code"));
        assertFalse(Files.exists(runningDir.resolve("work")));
        assertEquals(ExportJobs.EXPIRED, restarted.job(done.id).state);

        restarted.cleanup(DateTime.now().plusDays(401).getMillis());
        assertNull(restarted.job(done.id));
        assertFalse(Files.exists(dir.resolve("jobs").resolve(done.id)));
    }
}
