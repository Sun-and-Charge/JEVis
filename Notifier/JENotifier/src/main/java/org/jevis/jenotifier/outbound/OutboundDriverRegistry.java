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
package org.jevis.jenotifier.outbound;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandExecutor;
import org.jevis.jenotifier.command.CommandResult;
import org.jevis.jenotifier.outbound.modbus.ModbusWriteDriver;
import org.jevis.jenotifier.outbound.mqtt.MqttWriteDriver;
import org.jevis.jenotifier.outbound.opcua.OpcUaWriteDriver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The outbound drivers of a JENotifier instance, like the driver registry of the JEDataCollector: finds the driver for
 * the class of the connection object (or one of its parent classes), validates the command and runs it. Closes
 * connections idle for {@value #IDLE_MILLIS} ms.
 */
public class OutboundDriverRegistry implements CommandExecutor, AutoCloseable {
    private static final Logger logger = LogManager.getLogger(OutboundDriverRegistry.class);

    public static final long IDLE_MILLIS = 5 * 60_000L;
    static final long SWEEP_MILLIS = 30_000L;

    private final List<OutboundDriver> drivers = new ArrayList<>();
    private final ConnectionProvider connections;
    private ScheduledExecutorService sweeper;

    public OutboundDriverRegistry(ConnectionProvider connections) {
        this.connections = connections;
    }

    /** the registry with the built-in drivers OPC UA, MQTT and Modbus TCP */
    public static OutboundDriverRegistry withBuiltInDrivers(ConnectionProvider connections) {
        OutboundDriverRegistry registry = new OutboundDriverRegistry(connections);
        registry.register(new OpcUaWriteDriver());
        registry.register(new MqttWriteDriver());
        registry.register(new ModbusWriteDriver());
        return registry;
    }

    public OutboundDriverRegistry register(OutboundDriver driver) {
        drivers.add(driver);
        return this;
    }

    /** the driver for the class or the nearest parent class, null if none */
    public OutboundDriver find(List<String> classNames) {
        for (String className : classNames) {
            for (OutboundDriver d : drivers) if (d.supports(className)) return d;
        }
        return null;
    }

    @Override
    public List<String> connectionClasses() {
        List<String> classes = new ArrayList<>();
        for (OutboundDriver d : drivers) classes.addAll(d.connectionClasses());
        return Collections.unmodifiableList(classes);
    }

    @Override
    public CommandResult execute(Command command) {
        if (command.connectionId == null) return CommandResult.failed("The control point has no connection");
        if (command.address == null || command.address.isEmpty()) return CommandResult.failed("The control point has no address");
        try {
            command.parsedValue();
        } catch (IllegalArgumentException e) {
            return CommandResult.failed("Invalid value for " + command.valueType + ": " + e.getMessage());
        }
        ConnectionInfo connection;
        try {
            connection = connections.load(command.connectionId);
        } catch (Exception e) {
            logger.warn("Connection {} of command {} could not be read", command.connectionId, command.id, e);
            return CommandResult.failed("Connection object " + command.connectionId + " could not be read: " + CommandResult.describe(e));
        }
        OutboundDriver driver = find(connection.classNames);
        if (driver == null) {
            return CommandResult.failed("No write driver for connection class " + connection.className());
        }
        try {
            return driver.write(command, connection);
        } catch (Exception e) {
            logger.warn("{} write of command {} failed", driver.name(), command.id, e);
            return CommandResult.failed(CommandResult.describe(e));
        }
    }

    /** starts closing idle connections every 30 s */
    public synchronized void startIdleSweeper() {
        if (sweeper != null) return;
        sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "JENotifier idle connections");
            t.setDaemon(true);
            return t;
        });
        sweeper.scheduleWithFixedDelay(() -> closeIdle(IDLE_MILLIS), SWEEP_MILLIS, SWEEP_MILLIS, TimeUnit.MILLISECONDS);
    }

    public void closeIdle(long idleMillis) {
        for (OutboundDriver d : drivers) {
            try {
                d.closeIdle(idleMillis);
            } catch (Exception e) {
                logger.warn("{}: closing idle connections failed", d.name(), e);
            }
        }
    }

    @Override
    public synchronized void close() {
        if (sweeper != null) {
            sweeper.shutdownNow();
            sweeper = null;
        }
        for (OutboundDriver d : drivers) {
            try {
                d.close();
            } catch (Exception e) {
                logger.warn("{}: closing failed", d.name(), e);
            }
        }
    }
}
