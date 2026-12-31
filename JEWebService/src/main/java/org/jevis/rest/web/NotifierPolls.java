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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.ConnectionFactory;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.operation.DeviceCommand;
import org.jevis.commons.ws.sql.operation.DeviceCommandSqlStore;

import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Tender point 14: the long polls of the JENotifier instances ({@code GET /web/notifier/{id}/commands?wait=}) and the
 * timeout sweeper. A waiting poll holds neither a request thread nor a database connection: once a second (and at
 * once when a command is inserted in this web service) one cheap query reads the ids of the PENDING commands; only a
 * poll that has not looked at one of them yet runs the full claim (objects, assignment, atomic UPDATE) with the
 * rights of its service user. Every 10 s the open commands past their timeout are set to TIMEOUT.
 */
final class NotifierPolls {

    private static final Logger logger = LogManager.getLogger(NotifierPolls.class);
    static final long TICK_MS = 1000;
    static final long SWEEP_MS = 10_000;

    /** the ids of the PENDING commands (cheap) */
    interface PendingIds {
        Set<Long> get() throws Exception;
    }

    /** the full claim of a waiting poll */
    interface Checker {
        List<Map<String, Object>> claim(Waiter waiter) throws Exception;
    }

    /** sets the open commands past their timeout to TIMEOUT */
    interface Sweeper {
        void sweep() throws Exception;
    }

    /** one waiting poll */
    static final class Waiter {
        final long serviceId;
        final long userId;
        final long deadline;
        final Consumer<List<Map<String, Object>>> reply;
        /** the PENDING commands this poll has looked at already */
        final Set<Long> examined = ConcurrentHashMap.newKeySet();
        final AtomicBoolean busy = new AtomicBoolean();
        final AtomicBoolean done = new AtomicBoolean();

        Waiter(long serviceId, long userId, long deadline, Collection<Long> examined, Consumer<List<Map<String, Object>>> reply) {
            this.serviceId = serviceId;
            this.userId = userId;
            this.deadline = deadline;
            this.reply = reply;
            if (examined != null) this.examined.addAll(examined);
        }
    }

    private static volatile NotifierPolls instance;

    private final PendingIds pending;
    private final Checker checker;
    private final Sweeper sweeper;
    private final Executor workers;
    private final Set<Waiter> waiters = ConcurrentHashMap.newKeySet();
    private ScheduledExecutorService ticker;

    NotifierPolls(PendingIds pending, Checker checker, Sweeper sweeper, Executor workers) {
        this.pending = pending;
        this.checker = checker;
        this.sweeper = sweeper;
        this.workers = workers;
    }

    static NotifierPolls get() {
        if (instance == null) {
            synchronized (NotifierPolls.class) {
                if (instance == null) {
                    ExecutorService pool = Executors.newFixedThreadPool(4, daemon("notifier-poll"));
                    instance = new NotifierPolls(NotifierPolls::sqlPendingIds, NotifierPolls::sqlClaim, NotifierPolls::sqlSweep, pool);
                }
            }
        }
        return instance;
    }

    private static ThreadFactory daemon(String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        };
    }

    synchronized void start() {
        if (ticker != null) return;
        ticker = Executors.newSingleThreadScheduledExecutor(daemon("notifier-ticker"));
        ticker.scheduleWithFixedDelay(this::tickSafe, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS);
        ticker.scheduleWithFixedDelay(this::sweepSafe, SWEEP_MS, SWEEP_MS, TimeUnit.MILLISECONDS);
    }

    synchronized void shutdown() {
        if (ticker != null) ticker.shutdownNow();
        ticker = null;
        for (Waiter w : new ArrayList<>(waiters)) finish(w, new ArrayList<>());
    }

    /** a poll starts waiting */
    void await(Waiter waiter) {
        waiters.add(waiter);
    }

    int waiting() {
        return waiters.size();
    }

    /** a command was inserted: check at once */
    void signal() {
        ScheduledExecutorService t = ticker;
        if (t != null) {
            try {
                t.execute(this::tickSafe);
            } catch (RejectedExecutionException e) {
                logger.debug("Ticker stopped", e);
            }
        }
    }

    private void tickSafe() {
        try {
            tick(System.currentTimeMillis());
        } catch (Throwable t) {
            logger.error("Could not check the waiting JENotifier polls", t);
        }
    }

    private void sweepSafe() {
        try {
            sweeper.sweep();
        } catch (Throwable t) {
            logger.error("Could not check the timeouts of the device commands", t);
        }
    }

    /** answers expired polls with no commands and starts the claim of polls with new PENDING commands */
    void tick(long now) throws Exception {
        for (Waiter w : new ArrayList<>(waiters)) {
            if (now >= w.deadline) finish(w, new ArrayList<>());
        }
        if (waiters.isEmpty()) return;
        Set<Long> ids = pending.get();
        if (ids.isEmpty()) return;
        for (Waiter w : new ArrayList<>(waiters)) {
            if (w.done.get() || w.examined.containsAll(ids)) continue;
            if (w.busy.compareAndSet(false, true)) {
                Set<Long> seen = new HashSet<>(ids);
                workers.execute(() -> {
                    try {
                        List<Map<String, Object>> claimed = checker.claim(w);
                        w.examined.addAll(seen);
                        if (!claimed.isEmpty()) finish(w, claimed);
                    } catch (Throwable t) {
                        logger.error("Could not claim the commands of JENotifier {}", w.serviceId, t);
                        w.examined.addAll(seen);
                    } finally {
                        w.busy.set(false);
                    }
                });
            }
        }
    }

    /** answers the poll once */
    void finish(Waiter w, List<Map<String, Object>> commands) {
        if (!w.done.compareAndSet(false, true)) return;
        waiters.remove(w);
        try {
            w.reply.accept(commands);
        } catch (Throwable t) {
            logger.warn("Could not answer the poll of JENotifier {}", w.serviceId, t);
        }
    }

    // ---------------------------------------------------------------- database

    private static Set<Long> sqlPendingIds() throws Exception {
        Set<Long> ids = new HashSet<>();
        try (Connection connection = ConnectionFactory.getInstance().getConnection()) {
            DeviceCommandSqlStore store = new DeviceCommandSqlStore(connection);
            if (!store.isAvailable()) return ids;
            for (DeviceCommand c : store.pending(WebOperation.CLAIM_SCAN)) ids.add(c.id);
        }
        return ids;
    }

    private static List<Map<String, Object>> sqlClaim(Waiter waiter) throws Exception {
        SQLDataSource ds = null;
        try {
            ds = SQLDataSource.runAs(waiter.userId);
            WebObjects.Ctx ctx = new WebObjects.Ctx(new WebObjectsSql(ds, false), "de");
            return WebOperation.claim(ctx, new ResourceWebOperation.SqlOps(ds), waiter.serviceId);
        } catch (WebEdit.Stop stop) {
            /* the service object is gone or no longer readable: answer with nothing, the next poll gets the error */
            return new ArrayList<>();
        } finally {
            Config.CloseDS(ds);
        }
    }

    private static void sqlSweep() throws Exception {
        try (Connection connection = ConnectionFactory.getInstance().getConnection()) {
            DeviceCommandSqlStore store = new DeviceCommandSqlStore(connection);
            if (!store.isAvailable()) return;
            int count = store.sweep(System.currentTimeMillis());
            if (count > 0) logger.info("{} device command(s) timed out", count);
        }
    }
}
