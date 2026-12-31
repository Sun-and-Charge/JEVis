/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JENotifier.
 * <p>
 * JENotifier is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JENotifier is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JENotifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JENotifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier.command;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

/**
 * The command loop against a fake web service: claim, execute, result; one command per connection; backoff.
 */
public class CommandLoopTest {

    /** answers of the fake web service, in order; an exception is thrown, a list returned */
    static class FakeClient implements CommandClient {
        final Deque<Object> polls = new ArrayDeque<>();
        final List<Heartbeat> heartbeats = new CopyOnWriteArrayList<>();
        final Map<Long, CommandResult> results = new ConcurrentHashMap<>();
        final AtomicInteger pollCount = new AtomicInteger();
        final Deque<CommandClientException> resultErrors = new ArrayDeque<>();
        final AtomicInteger resultAttempts = new AtomicInteger();
        volatile CountDownLatch resultLatch = new CountDownLatch(0);

        @Override
        public synchronized List<Command> poll(int waitSeconds) throws CommandClientException {
            pollCount.incrementAndGet();
            assertEquals(CommandLoop.WAIT_SECONDS, waitSeconds);
            Object next = polls.poll();
            if (next instanceof CommandClientException) throw (CommandClientException) next;
            @SuppressWarnings("unchecked")
            List<Command> list = next == null ? Collections.emptyList() : (List<Command>) next;
            return list;
        }

        @Override
        public void heartbeat(Heartbeat heartbeat) {
            heartbeats.add(heartbeat);
        }

        @Override
        public void postResult(long commandId, CommandResult result) throws CommandClientException {
            resultAttempts.incrementAndGet();
            CommandClientException e;
            synchronized (this) {
                e = resultErrors.poll();
            }
            if (e != null) throw e;
            results.put(commandId, result);
            resultLatch.countDown();
        }
    }

    private final List<Long> sleeps = new CopyOnWriteArrayList<>();
    private final AtomicLong now = new AtomicLong(1_000_000);
    private CommandLoop loop;

    @After
    public void stop() {
        if (loop != null) loop.stop();
    }

    private CommandLoop loop(FakeClient client, CommandExecutor executor, int threads) {
        loop = new CommandLoop(client, executor, threads,
                () -> new Heartbeat("test", "host.example", executor.connectionClasses()),
                sleeps::add, now::get);
        return loop;
    }

    static Command command(long id, Long connection) {
        return Command.builder().id(id).value("21.5").controlPointId(100 + id).controlPointName("Musterpunkt " + id)
                .address("ns=2;s=Setpoint").connection(connection, "MQTT Broker").build();
    }

    static CommandExecutor executor(java.util.function.Function<Command, CommandResult> f) {
        return new CommandExecutor() {
            @Override
            public CommandResult execute(Command command) {
                return f.apply(command);
            }

            @Override
            public List<String> connectionClasses() {
                return Collections.singletonList("MQTT Broker");
            }
        };
    }

    @Test
    public void claimExecuteResult() throws Exception {
        FakeClient client = new FakeClient();
        client.polls.add(List.of(command(1, 10L)));
        client.resultLatch = new CountDownLatch(1);
        CommandLoop l = loop(client, executor(c -> CommandResult.written("20", c.value, null)), 2);

        assertEquals(0, l.runOnce());
        assertTrue(client.resultLatch.await(5, TimeUnit.SECONDS));

        CommandResult r = client.results.get(1L);
        assertEquals(CommandResult.Status.WRITTEN, r.status);
        assertEquals("20", r.oldValue);
        assertEquals("21.5", r.readbackValue);
        assertEquals(1, client.heartbeats.size());
        org.jevis.commons.task.Task task = org.jevis.commons.task.LogTaskManager.getInstance().getTask(-1L);
        assertEquals("Musterpunkt 1 = 21.5", task.getTaskName());
        assertEquals(org.jevis.commons.task.Task.Status.FINISHED, task.getStatus());
        assertEquals("host.example", client.heartbeats.get(0).host);
        assertEquals(List.of("MQTT Broker"), client.heartbeats.get(0).drivers);
        assertEquals(Map.of("status", "WRITTEN", "oldValue", "20", "readbackValue", "21.5"),
                withoutNulls(r.toJson()));
    }

    private static Map<String, Object> withoutNulls(Map<String, Object> m) {
        Map<String, Object> copy = new java.util.HashMap<>();
        m.forEach((k, v) -> {
            if (v != null) copy.put(k, v);
        });
        return copy;
    }

    @Test
    public void executorExceptionIsFailedResult() throws Exception {
        FakeClient client = new FakeClient();
        client.polls.add(List.of(command(2, 10L)));
        client.resultLatch = new CountDownLatch(1);
        CommandLoop l = loop(client, executor(c -> {
            throw new IllegalStateException("device unreachable");
        }), 1);
        l.runOnce();
        assertTrue(client.resultLatch.await(5, TimeUnit.SECONDS));
        assertEquals(CommandResult.Status.FAILED, client.results.get(2L).status);
        assertEquals("device unreachable", client.results.get(2L).message);
        assertEquals(org.jevis.commons.task.Task.Status.FAILED,
                org.jevis.commons.task.LogTaskManager.getInstance().getTask(-2L).getStatus());
    }

    @Test
    public void onlyOneCommandPerConnectionAtATime() throws Exception {
        FakeClient client = new FakeClient();
        client.polls.add(List.of(command(1, 10L), command(2, 10L), command(3, 10L), command(4, 20L), command(5, null)));
        client.resultLatch = new CountDownLatch(5);
        Map<Long, AtomicInteger> running = new ConcurrentHashMap<>();
        Map<Long, Integer> maxPerConnection = new ConcurrentHashMap<>();
        AtomicInteger total = new AtomicInteger();
        AtomicInteger maxTotal = new AtomicInteger();
        List<Long> orderOn10 = new CopyOnWriteArrayList<>();
        CommandLoop l = loop(client, executor(c -> {
            long key = c.connectionId != null ? c.connectionId : -1;
            int n = running.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
            maxPerConnection.merge(key, n, Math::max);
            maxTotal.accumulateAndGet(total.incrementAndGet(), Math::max);
            if (key == 10) orderOn10.add(c.id);
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            running.get(key).decrementAndGet();
            total.decrementAndGet();
            return CommandResult.written(null, c.value, null);
        }), 4);

        l.runOnce();
        assertTrue(client.resultLatch.await(10, TimeUnit.SECONDS));
        assertEquals(5, client.results.size());
        assertEquals(Integer.valueOf(1), maxPerConnection.get(10L));
        assertTrue("different connections run in parallel", maxTotal.get() >= 2);
        assertEquals("commands of one connection keep their order", List.of(1L, 2L, 3L), orderOn10);
        assertEquals(0, l.openCommands());
    }

    @Test
    public void notFoundIsLoggedOnceAndPolledEveryMinute() {
        FakeClient client = new FakeClient();
        for (int i = 0; i < 3; i++) client.polls.add(new CommandClient.CommandClientException(404, "not found"));
        CommandLoop l = loop(client, executor(c -> null), 1);
        assertEquals(CommandLoop.NOT_FOUND_DELAY_MS, l.runOnce());
        assertEquals(CommandLoop.NOT_FOUND_DELAY_MS, l.runOnce());
        assertEquals(CommandLoop.NOT_FOUND_DELAY_MS, l.runOnce());
        assertEquals(3, client.pollCount.get());
    }

    @Test
    public void errorsBackOffAndSuccessResets() {
        FakeClient client = new FakeClient();
        for (int i = 0; i < 6; i++) client.polls.add(new CommandClient.CommandClientException(500, "server error"));
        client.polls.add(List.of());
        client.polls.add(new CommandClient.CommandClientException(0, "connection refused"));
        CommandLoop l = loop(client, executor(c -> null), 1);
        List<Long> delays = new ArrayList<>();
        for (int i = 0; i < 6; i++) delays.add(l.runOnce());
        assertEquals(List.of(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L), delays);
        now.addAndGet(25_000);
        /* the successful poll took no time in the fake: counted as "the server did not wait" */
        assertEquals(CommandLoop.MIN_EMPTY_POLL_MS, l.runOnce());
        assertEquals(5_000L, l.runOnce());
    }

    @Test
    public void emptyAnswerAfterWaitingPollsAgainAtOnce() {
        FakeClient client = new FakeClient() {
            @Override
            public synchronized List<Command> poll(int waitSeconds) {
                now.addAndGet(waitSeconds * 1000L);
                return Collections.emptyList();
            }
        };
        CommandLoop l = loop(client, executor(c -> null), 1);
        assertEquals(0, l.runOnce());
    }

    @Test
    public void disabledServiceDoesNotPoll() {
        FakeClient client = new FakeClient();
        CommandLoop l = loop(client, executor(c -> null), 1);
        l.setEnabledCheck(() -> false);
        assertEquals(CommandLoop.DISABLED_DELAY_MS, l.runOnce());
        assertEquals(0, client.pollCount.get());
        assertTrue(client.heartbeats.isEmpty());
    }

    @Test
    public void resultIsRetriedOnServerErrorButNotOnClientError() throws Exception {
        FakeClient client = new FakeClient();
        client.resultErrors.add(new CommandClient.CommandClientException(503, "busy"));
        client.polls.add(List.of(command(7, 10L)));
        client.resultLatch = new CountDownLatch(1);
        CommandLoop l = loop(client, executor(c -> CommandResult.written(null, null, null)), 1);
        l.runOnce();
        assertTrue(client.resultLatch.await(5, TimeUnit.SECONDS));
        assertEquals(2, client.resultAttempts.get());
        assertTrue(sleeps.contains(2_000L));

        FakeClient client2 = new FakeClient();
        client2.resultErrors.add(new CommandClient.CommandClientException(409, "already TIMEOUT"));
        client2.polls.add(List.of(command(8, 10L)));
        loop.stop();
        CommandLoop l2 = loop(client2, executor(c -> CommandResult.written(null, null, null)), 1);
        l2.runOnce();
        l2.stop();
        assertEquals(1, client2.resultAttempts.get());
        assertTrue(client2.results.isEmpty());
    }

    @Test
    public void startedLoopProcessesAndStops() throws Exception {
        FakeClient client = new FakeClient();
        client.polls.add(List.of(command(9, 30L)));
        client.resultLatch = new CountDownLatch(1);
        loop = new CommandLoop(client, executor(c -> CommandResult.written(null, "1", null)), 1,
                () -> new Heartbeat("test", "host.example", List.of()), ms -> Thread.sleep(Math.min(ms, 20)),
                System::currentTimeMillis);
        loop.start();
        assertTrue(client.resultLatch.await(5, TimeUnit.SECONDS));
        loop.stop();
        assertFalse(loop.isRunning());
    }
}
