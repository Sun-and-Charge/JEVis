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
package org.jevis.jenotifier.outbound;

import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandResult;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

public class OutboundDriverRegistryTest {

    static final class RecordingDriver implements OutboundDriver {
        final List<Command> written = new ArrayList<>();
        int idleCalls;
        boolean closed;
        RuntimeException failure;

        @Override
        public String name() {
            return "Test";
        }

        @Override
        public List<String> connectionClasses() {
            return Collections.singletonList("MQTT Broker");
        }

        @Override
        public CommandResult write(Command command, ConnectionInfo connection) {
            if (failure != null) throw failure;
            written.add(command);
            return CommandResult.written("1", command.value, connection.value("Host"));
        }

        @Override
        public void closeIdle(long idleMillis) {
            idleCalls++;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private final Map<Long, ConnectionInfo> objects = new HashMap<>();
    private final RecordingDriver driver = new RecordingDriver();
    private final OutboundDriverRegistry registry = new OutboundDriverRegistry(id -> {
        ConnectionInfo info = objects.get(id);
        if (info == null) throw new IllegalStateException("object " + id + " not readable");
        return info;
    }).register(driver);

    private static Command command(String value, Long connection) {
        return Command.builder().id(1).value(value).address("demo/set").connection(connection, "MQTT Broker").build();
    }

    @Test
    public void runsTheDriverOfTheClassOrAParentClass() {
        objects.put(5L, new ConnectionInfo(5, "Broker", List.of("MQTT Broker"), Map.of("Host", "broker.example"), null));
        objects.put(6L, new ConnectionInfo(6, "Sub", List.of("Musterbroker", "MQTT Broker"), Map.of("Host", "sub.example"), null));
        assertEquals("broker.example", registry.execute(command("20", 5L)).message);
        assertEquals("sub.example", registry.execute(command("20", 6L)).message);
        assertEquals(2, driver.written.size());
        assertEquals(List.of("MQTT Broker"), registry.connectionClasses());
    }

    @Test
    public void invalidCommandsFailWithoutTheDriver() {
        objects.put(5L, new ConnectionInfo(5, "Broker", List.of("MQTT Broker"), Map.of(), null));
        objects.put(7L, new ConnectionInfo(7, "FTP", List.of("FTP Server", "Data Server"), Map.of(), null));
        assertFailed(registry.execute(command("20", null)), "no connection");
        assertFailed(registry.execute(command("abc", 5L)), "Invalid value");
        assertFailed(registry.execute(Command.builder().id(2).value("1").connection(5L, "MQTT Broker").build()), "no address");
        assertFailed(registry.execute(command("20", 99L)), "could not be read");
        assertFailed(registry.execute(command("20", 7L)), "No write driver for connection class FTP Server");
        assertTrue(driver.written.isEmpty());
    }

    @Test
    public void driverExceptionsAreFailedResults() {
        objects.put(5L, new ConnectionInfo(5, "Broker", List.of("MQTT Broker"), Map.of(), null));
        driver.failure = new IllegalStateException("broker down");
        assertFailed(registry.execute(command("20", 5L)), "broker down");
    }

    @Test
    public void idleAndClose() {
        registry.closeIdle(1000);
        assertEquals(1, driver.idleCalls);
        registry.close();
        assertTrue(driver.closed);
    }

    private static void assertFailed(CommandResult r, String text) {
        assertEquals(CommandResult.Status.FAILED, r.status);
        assertTrue(r.message, r.message.contains(text));
    }

    @Test
    public void poolReusesReopensAndClosesIdle() throws Exception {
        AtomicLong clock = new AtomicLong(0);
        List<String> closed = new ArrayList<>();
        ConnectionPool<String> pool = new ConnectionPool<>("Test", closed::add, clock::get);
        int[] opened = {0};
        String a = pool.acquire(1, "fp1", () -> "c" + (++opened[0]));
        pool.release(1);
        assertSame(a, pool.acquire(1, "fp1", () -> "c" + (++opened[0])));
        pool.release(1);
        assertEquals(1, opened[0]);

        String b = pool.acquire(1, "fp2", () -> "c" + (++opened[0]));
        assertEquals("c2", b);
        assertEquals(List.of("c1"), closed);

        clock.set(10 * 60_000);
        pool.closeIdle(OutboundDriverRegistry.IDLE_MILLIS);
        assertTrue("in use: not closed", pool.isOpen(1));
        pool.release(1);
        pool.closeIdle(OutboundDriverRegistry.IDLE_MILLIS);
        assertTrue("just used: not closed", pool.isOpen(1));
        clock.addAndGet(OutboundDriverRegistry.IDLE_MILLIS);
        pool.closeIdle(OutboundDriverRegistry.IDLE_MILLIS);
        assertFalse(pool.isOpen(1));
        assertEquals(List.of("c1", "c2"), closed);

        pool.acquire(2, "x", () -> "c3");
        pool.invalidate(2);
        assertEquals(List.of("c1", "c2", "c3"), closed);
    }
}
