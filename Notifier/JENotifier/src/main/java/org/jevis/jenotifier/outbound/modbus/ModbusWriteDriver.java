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
package org.jevis.jenotifier.outbound.modbus;

import com.intelligt.modbus.jlibmodbus.Modbus;
import com.intelligt.modbus.jlibmodbus.exception.ModbusIOException;
import com.intelligt.modbus.jlibmodbus.exception.ModbusNumberException;
import com.intelligt.modbus.jlibmodbus.exception.ModbusProtocolException;
import com.intelligt.modbus.jlibmodbus.master.ModbusMaster;
import com.intelligt.modbus.jlibmodbus.master.ModbusMasterFactory;
import com.intelligt.modbus.jlibmodbus.tcp.TcpParameters;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.driver.DataCollectorTypes;
import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandResult;
import org.jevis.jenotifier.command.ControlValues;
import org.jevis.jenotifier.outbound.ConnectionInfo;
import org.jevis.jenotifier.outbound.ConnectionPool;
import org.jevis.jenotifier.outbound.OutboundDriver;

import java.net.InetAddress;
import java.util.Collections;
import java.util.List;

/**
 * Modbus TCP write driver (jlibmodbus, as the Modbus data source): reads the old value (FC 01 coils, FC 03 holding
 * registers), writes (FC 05 coil, FC 06 one register, FC 16 two registers) and reads back. Host, Port (default 502),
 * Connection Timeout and Read Timeout (seconds, default 10) come from the "Modbus Master" object. Address format see
 * {@link ModbusAddress}, data types see {@link ModbusFormat}.
 */
public class ModbusWriteDriver implements OutboundDriver {
    private static final Logger logger = LogManager.getLogger(ModbusWriteDriver.class);

    public static final String CONNECTION_CLASS = "Modbus Master";
    static final int DEFAULT_PORT = 502;
    static final int DEFAULT_TIMEOUT_SECONDS = 10;

    private final ConnectionPool<ModbusMaster> pool = new ConnectionPool<>("Modbus", ModbusMaster::disconnect);

    static {
        Modbus.setAutoIncrementTransactionId(true);
    }

    @Override
    public String name() {
        return "Modbus TCP";
    }

    @Override
    public List<String> connectionClasses() {
        return Collections.singletonList(CONNECTION_CLASS);
    }

    @Override
    public CommandResult write(Command command, ConnectionInfo connection) throws Exception {
        ModbusAddress address;
        ModbusFormat format = null;
        Object value = command.parsedValue();
        boolean coilValue = false;
        int[] registers = null;
        try {
            address = ModbusAddress.parse(command.address);
            if (address.table == ModbusAddress.Table.COIL) {
                coilValue = toBoolean(value);
            } else {
                format = ModbusFormat.parse(command.dataType);
                double number = value instanceof Boolean ? (((Boolean) value) ? 1 : 0) : (Double) value;
                registers = format.encode(number);
            }
        } catch (IllegalArgumentException e) {
            return CommandResult.failed(e.getMessage());
        }

        String host = connection.value(DataCollectorTypes.DataSource.DataServer.HOST, null);
        if (host == null) return CommandResult.failed("No host in connection " + connection);
        int port = connection.intValue(DataCollectorTypes.DataSource.DataServer.PORT, DEFAULT_PORT);
        int connectTimeout = seconds(connection.intValue(DataCollectorTypes.DataSource.DataServer.CONNECTION_TIMEOUT, DEFAULT_TIMEOUT_SECONDS));
        int readTimeout = (int) Math.min(seconds(connection.intValue(DataCollectorTypes.DataSource.DataServer.READ_TIMEOUT,
                DEFAULT_TIMEOUT_SECONDS)), command.budgetMillis());
        String fingerprint = host + ":" + port + "/" + connectTimeout + "/" + readTimeout;

        boolean bool = command.valueType == Command.ValueType.BOOLEAN;
        for (int attempt = 1; ; attempt++) {
            boolean reused = pool.isOpen(connection.id);
            boolean written = false;
            String oldValue = null;
            String oldError = null;
            ModbusMaster master = null;
            try {
                master = pool.acquire(connection.id, fingerprint, () -> open(host, port, connectTimeout, readTimeout));
                try {
                    oldValue = read(master, address, format, bool);
                } catch (ModbusProtocolException e) {
                    oldError = describe(e);
                    logger.info("Modbus {} {}: old value not readable: {}", connection, address, oldError);
                }
                if (address.table == ModbusAddress.Table.COIL) {
                    master.writeSingleCoil(address.unit, address.address, coilValue);
                } else if (registers.length == 1) {
                    master.writeSingleRegister(address.unit, address.address, registers[0]);
                } else {
                    master.writeMultipleRegisters(address.unit, address.address, registers);
                }
                written = true;
                String readback = null;
                String message = oldError != null ? "Old value not readable: " + oldError : null;
                try {
                    readback = read(master, address, format, bool);
                } catch (ModbusProtocolException e) {
                    message = (message != null ? message + "; " : "") + "Read back failed: " + describe(e);
                }
                return CommandResult.written(oldValue, readback, message);
            } catch (ModbusProtocolException e) {
                return CommandResult.failed(oldValue, describe(e));
            } catch (ModbusIOException | ModbusNumberException e) {
                pool.invalidate(connection.id);
                if (!written && reused && attempt == 1) {
                    /* e.g. the device closed the kept connection: once more with a new one */
                    logger.info("Modbus {}: connection lost ({}), connecting again", connection, e.toString());
                    continue;
                }
                return written
                        ? CommandResult.written(oldValue, null, "Read back failed: " + CommandResult.describe(e))
                        : CommandResult.failed(oldValue, "Modbus " + host + ":" + port + ": " + CommandResult.describe(e));
            } finally {
                pool.release(connection.id);
            }
        }
    }

    private static int seconds(int seconds) {
        return (seconds > 0 ? seconds : DEFAULT_TIMEOUT_SECONDS) * 1000;
    }

    private static ModbusMaster open(String host, int port, int connectTimeout, int readTimeout) throws Exception {
        TcpParameters parameters = new TcpParameters();
        parameters.setHost(InetAddress.getByName(host));
        parameters.setPort(port);
        parameters.setKeepAlive(true);
        parameters.setConnectionTimeout(connectTimeout);
        ModbusMaster master = ModbusMasterFactory.createModbusMasterTCP(parameters);
        master.setResponseTimeout(readTimeout);
        master.connect();
        logger.info("Modbus: connected to {}:{}", host, port);
        return master;
    }

    private static String read(ModbusMaster master, ModbusAddress address, ModbusFormat format, boolean bool)
            throws ModbusProtocolException, ModbusNumberException, ModbusIOException {
        if (address.table == ModbusAddress.Table.COIL) {
            boolean[] coils = master.readCoils(address.unit, address.address, 1);
            return coils != null && coils.length > 0 ? String.valueOf(coils[0]) : null;
        }
        int[] regs = master.readHoldingRegisters(address.unit, address.address, format.type.registers);
        if (bool) return String.valueOf(format.decode(regs).doubleValue() != 0);
        return format.format(regs);
    }

    static boolean toBoolean(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        double d = (Double) value;
        if (d == 0) return false;
        if (d == 1) return true;
        throw new IllegalArgumentException("A coil takes 0 or 1, not " + ControlValues.format(d));
    }

    static String describe(ModbusProtocolException e) {
        return e.getException() != null
                ? "Modbus exception " + e.getException().getValue() + " (" + e.getException().name() + ")"
                : CommandResult.describe(e);
    }

    @Override
    public void closeIdle(long idleMillis) {
        pool.closeIdle(idleMillis);
    }

    @Override
    public void close() {
        pool.closeAll();
    }
}
