/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of Notifier.
 * <p>
 * Notifier is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * Notifier is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * Notifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * Notifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier.command;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.task.LogTaskManager;
import org.jevis.commons.task.Task;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The command loop of a JENotifier instance (docs/WRITE-BACK.md §5 "Two loops"): heartbeat and long poll in a row,
 * the claimed commands run on a worker pool with at most one command per connection object at a time, the result goes
 * back to the web service.
 * <p>
 * Errors back off from 5 s doubling to 60 s; an endpoint that does not exist (404, an older web service) is logged
 * once and polled again every 60 s. An answer without commands that comes back at once (a server that does not wait)
 * is followed by a short pause, so the loop never spins.
 */
public class CommandLoop {
    private static final Logger logger = LogManager.getLogger(CommandLoop.class);

    public static final int WAIT_SECONDS = 25;
    static final long BACKOFF_START_MS = 5_000;
    static final long BACKOFF_MAX_MS = 60_000;
    static final long NOT_FOUND_DELAY_MS = 60_000;
    /** an empty answer faster than this counts as "the server did not wait" */
    static final long MIN_EMPTY_POLL_MS = 1_000;
    static final int RESULT_ATTEMPTS = 3;
    static final long DISABLED_DELAY_MS = 30_000;

    /** waits; tests replace it */
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final CommandClient client;
    private final CommandExecutor executor;
    private final Supplier<Heartbeat> heartbeat;
    private final ExecutorService workers;
    private final Sleeper sleeper;
    private final LongSupplier clock;

    private final Object lock = new Object();
    /** connection keys with a running worker */
    private final Set<Long> busy = new HashSet<>();
    /** commands waiting for their connection */
    private final Map<Long, Deque<Command>> waiting = new HashMap<>();
    private final AtomicInteger openCommands = new AtomicInteger();

    private volatile boolean running;
    private volatile Thread thread;
    private long backoff = BACKOFF_START_MS;
    private boolean notFoundLogged = false;
    private volatile BooleanSupplier enabled = () -> true;
    private boolean disabledLogged = false;

    public CommandLoop(CommandClient client, CommandExecutor executor, int threads, Supplier<Heartbeat> heartbeat) {
        this(client, executor, threads, heartbeat, Thread::sleep, System::currentTimeMillis);
    }

    public CommandLoop(CommandClient client, CommandExecutor executor, int threads, Supplier<Heartbeat> heartbeat,
                       Sleeper sleeper, LongSupplier clock) {
        this.client = client;
        this.executor = executor;
        this.heartbeat = heartbeat;
        this.sleeper = sleeper;
        this.clock = clock;
        AtomicInteger n = new AtomicInteger();
        this.workers = Executors.newFixedThreadPool(Math.max(1, threads), r -> {
            Thread t = new Thread(r, "JENotifier command " + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /** the "Enable" switch of the service: while it is off, the loop neither polls nor sends heartbeats */
    public void setEnabledCheck(BooleanSupplier enabled) {
        this.enabled = enabled != null ? enabled : () -> true;
    }

    /** starts the loop in its own thread */
    public synchronized void start() {
        if (running) return;
        running = true;
        Thread t = new Thread(this::run, "JENotifier command loop");
        t.setDaemon(true);
        thread = t;
        t.start();
        logger.info("Command loop started");
    }

    /** stops polling and waits up to 10 s for running commands */
    public void stop() {
        running = false;
        Thread t = thread;
        if (t != null) t.interrupt();
        workers.shutdown();
        try {
            if (!workers.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.warn("Command workers still running after 10 s, interrupting");
                workers.shutdownNow();
            }
        } catch (InterruptedException e) {
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        }
        logger.info("Command loop stopped");
    }

    public boolean isRunning() {
        return running;
    }

    private void run() {
        while (running) {
            long delay = runOnce();
            if (delay > 0 && running) {
                try {
                    sleeper.sleep(delay);
                } catch (InterruptedException e) {
                    if (!running) break;
                }
            }
        }
    }

    /**
     * One round: heartbeat, poll, hand the commands to the workers.
     *
     * @return how long to wait before the next round (0 = at once)
     */
    long runOnce() {
        boolean on;
        try {
            on = enabled.getAsBoolean();
        } catch (RuntimeException e) {
            on = true;
        }
        if (!on) {
            if (!disabledLogged) {
                disabledLogged = true;
                logger.info("Service disabled, device commands are not polled");
            }
            return DISABLED_DELAY_MS;
        }
        if (disabledLogged) {
            disabledLogged = false;
            logger.info("Service enabled again, polling device commands");
        }
        long started = clock.getAsLong();
        List<Command> commands;
        try {
            client.heartbeat(heartbeat.get());
            commands = client.poll(WAIT_SECONDS);
        } catch (CommandClient.CommandClientException e) {
            if (e.isNotFound()) {
                if (!notFoundLogged) {
                    notFoundLogged = true;
                    logger.warn("The web service has no JENotifier command endpoint (404: {}); device commands are not "
                            + "processed, trying again every {} s", e.getMessage(), NOT_FOUND_DELAY_MS / 1000);
                }
                return NOT_FOUND_DELAY_MS;
            }
            long delay = backoff;
            backoff = Math.min(backoff * 2, BACKOFF_MAX_MS);
            logger.warn("Command poll failed (HTTP {}): {}; next try in {} s", e.getStatus(), e.getMessage(), delay / 1000);
            return delay;
        } catch (RuntimeException e) {
            long delay = backoff;
            backoff = Math.min(backoff * 2, BACKOFF_MAX_MS);
            logger.error("Command poll failed; next try in {} s", delay / 1000, e);
            return delay;
        }
        if (notFoundLogged) {
            logger.info("The JENotifier command endpoint answers again");
            notFoundLogged = false;
        }
        backoff = BACKOFF_START_MS;
        for (Command command : commands) dispatch(command);
        if (commands.isEmpty() && clock.getAsLong() - started < MIN_EMPTY_POLL_MS) return MIN_EMPTY_POLL_MS;
        return 0;
    }

    /** the key that serialises commands: the connection id, or a key of its own for commands without connection */
    private static long key(Command command) {
        return command.connectionId != null ? command.connectionId : -1L - command.id;
    }

    void dispatch(Command command) {
        logger.info("Command claimed: {}", command);
        openCommands.incrementAndGet();
        long key = key(command);
        synchronized (lock) {
            if (busy.contains(key)) {
                waiting.computeIfAbsent(key, k -> new ArrayDeque<>()).add(command);
                return;
            }
            busy.add(key);
        }
        try {
            workers.submit(() -> work(key, command));
        } catch (RuntimeException e) {
            /* pool shut down */
            synchronized (lock) {
                busy.remove(key);
            }
            openCommands.decrementAndGet();
            logger.warn("Command {} not executed, the loop is stopping", command.id);
        }
    }

    private void work(long key, Command first) {
        Command command = first;
        while (command != null) {
            execute(command);
            openCommands.decrementAndGet();
            synchronized (lock) {
                Deque<Command> queue = waiting.get(key);
                command = queue != null ? queue.poll() : null;
                if (command == null) {
                    waiting.remove(key);
                    busy.remove(key);
                }
            }
        }
    }

    /** the name of the command's task in the service status */
    static String taskName(Command command) {
        String point = command.controlPointName != null ? command.controlPointName : "Control point " + command.controlPointId;
        return point + " = " + command.value;
    }

    /**
     * @return the id of the command's task in the service status: the negative command id (object ids are positive)
     */
    static long taskId(Command command) {
        return -command.id;
    }

    private void execute(Command command) {
        long started = clock.getAsLong();
        /* like the export jobs: one task per command in the service status; negative id so a command never
           replaces the task of an export object with the same number */
        Task task = LogTaskManager.getInstance().buildNewTask(taskId(command), taskName(command));
        task.setStatus(Task.Status.STARTED);
        CommandResult result;
        try {
            result = executor.execute(command);
            if (result == null) result = CommandResult.failed("No result from the driver");
        } catch (Throwable t) {
            logger.error("Command {} failed", command.id, t);
            result = CommandResult.failed(CommandResult.describe(t));
            if (t instanceof Exception) task.setException((Exception) t);
        }
        if (result.message != null) task.addStep(result.status.name(), result.message);
        task.setStatus(result.status == CommandResult.Status.WRITTEN ? Task.Status.FINISHED : Task.Status.FAILED);
        logger.info("Command {} on point {} ({}): {} in {} ms", command.id, command.controlPointId,
                command.controlPointName, result, clock.getAsLong() - started);
        postResult(command, result);
    }

    private void postResult(Command command, CommandResult result) {
        long delay = 2_000;
        for (int attempt = 1; attempt <= RESULT_ATTEMPTS; attempt++) {
            try {
                client.postResult(command.id, result);
                return;
            } catch (CommandClient.CommandClientException e) {
                boolean clientError = e.getStatus() >= 400 && e.getStatus() < 500;
                logger.warn("Result of command {} not accepted (attempt {}, HTTP {}): {}", command.id, attempt,
                        e.getStatus(), e.getMessage());
                if (clientError || attempt == RESULT_ATTEMPTS) return;
            } catch (RuntimeException e) {
                logger.error("Result of command {} could not be sent (attempt {})", command.id, attempt, e);
                if (attempt == RESULT_ATTEMPTS) return;
            }
            try {
                sleeper.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            delay *= 2;
        }
    }

    /** commands claimed and not yet reported */
    public int openCommands() {
        return openCommands.get();
    }
}
