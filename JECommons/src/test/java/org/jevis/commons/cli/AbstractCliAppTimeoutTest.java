/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the terms of the GNU General Public
 * License as published by the Free Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with JECommons. If not, see
 * <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.cli;

import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.joda.time.DateTime;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Time limit of service jobs ({@link AbstractCliApp#checkForTimeout()}): a job the service lost track of must not
 * block the service for ever (JEDataProcessor hung with "Could not cancel job … NullPointerException").
 */
public class AbstractCliAppTimeoutTest {

    private TestApp app;
    private Thread worker;

    static class TestApp extends AbstractCliApp {
        TestApp() {
            super(new String[0], "test");
        }

        @Override
        protected void addCommands() {
        }

        @Override
        protected void handleAdditionalCommands() {
        }

        @Override
        protected void runSingle(List<Long> ids) {
        }

        @Override
        protected void runServiceHelp() {
        }

        @Override
        protected void runComplete() {
        }
    }

    @Before
    public void setUp() throws Exception {
        app = new TestApp();
        app.setMaxThreadTime(1000L);
        JEVisDataSource ds = mock(JEVisDataSource.class);
        when(ds.getObject(anyLong())).thenReturn(mock(JEVisObject.class));
        app.ds = ds;
    }

    @After
    public void tearDown() throws Exception {
        if (worker != null) {
            worker.interrupt();
            worker.join(5000);
        }
    }

    @Test
    public void jobWithoutTaskIsRemovedInsteadOfBlockingTheService() {
        app.runningJobs.put(23856L, new DateTime().minusHours(2));
        app.plannedJobs.put(23856L, new DateTime().minusHours(2));

        app.checkForTimeout();

        assertTrue("the service can start its next cycle", app.runningJobs.isEmpty());
        assertTrue(app.plannedJobs.isEmpty());
    }

    @Test
    public void jobOverItsTimeIsCancelledAndInterrupted() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        FutureTask<Void> task = new FutureTask<>(() -> {
            app.runningJobs.put(7L, new DateTime().minusHours(1));
            started.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                interrupted.set(true);
            } finally {
                app.runningJobs.remove(7L);
                app.runnables.remove(7L);
            }
        }, null);
        app.runnables.put(7L, task);
        app.plannedJobs.put(7L, new DateTime());
        worker = new Thread(task);
        worker.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));

        app.checkForTimeout();

        assertTrue(task.isCancelled());
        worker.join(5000);
        assertTrue(interrupted.get());
        assertTrue(app.runningJobs.isEmpty());
        assertTrue(app.runnables.isEmpty());
        assertTrue(app.plannedJobs.isEmpty());
    }

    @Test
    public void jobIgnoringTheCancelIsDroppedInTheNextCheck() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FutureTask<Void> task = new FutureTask<>(() -> {
            app.runningJobs.put(8L, new DateTime().minusHours(1));
            started.countDown();
            while (true) {
                try {
                    if (release.await(10, TimeUnit.MILLISECONDS)) break; /* ignores interrupts, like a busy loop */
                } catch (InterruptedException ignored) {
                }
            }
        }, null);
        app.runnables.put(8L, task);
        worker = new Thread(task);
        worker.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));

        app.checkForTimeout();
        assertFalse("still running after the cancel", app.runningJobs.isEmpty());

        app.checkForTimeout(); /* the old code threw a NullPointerException here and kept the job for ever */
        assertTrue(app.runningJobs.isEmpty());
        release.countDown();
    }

    @Test
    public void jobWithinItsTimeIsKept() {
        FutureTask<Void> task = new FutureTask<>(() -> {
        }, null);
        app.runnables.put(9L, task);
        app.runningJobs.put(9L, new DateTime());

        app.checkForTimeout();

        assertFalse(task.isCancelled());
        assertTrue(app.runningJobs.containsKey(9L));
        assertTrue(app.runnables.containsKey(9L));
    }
}
