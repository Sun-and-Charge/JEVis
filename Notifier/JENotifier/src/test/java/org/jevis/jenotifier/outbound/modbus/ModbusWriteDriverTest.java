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
package org.jevis.jenotifier.outbound.modbus;

import com.intelligt.modbus.jlibmodbus.data.DataHolder;
import com.intelligt.modbus.jlibmodbus.data.ModbusCoils;
import com.intelligt.modbus.jlibmodbus.data.ModbusHoldingRegisters;
import com.intelligt.modbus.jlibmodbus.slave.ModbusSlave;
import com.intelligt.modbus.jlibmodbus.slave.ModbusSlaveFactory;
import com.intelligt.modbus.jlibmodbus.tcp.TcpParameters;
import org.jevis.jenotifier.command.Command;
import org.jevis.jenotifier.command.CommandResult;
import org.jevis.jenotifier.outbound.ConnectionInfo;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Address and data type handling, and the driver against a jlibmodbus TCP slave on a free localhost port.
 */
public class ModbusWriteDriverTest {

    private ModbusSlave slave;
    private ModbusHoldingRegisters holding;
    private ModbusCoils coils;
    private ModbusWriteDriver driver;
    private ConnectionInfo connection;

    @Before
    public void startSlave() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        holding = new ModbusHoldingRegisters(100);
        coils = new ModbusCoils(16);
        listen();
        driver = new ModbusWriteDriver();
        connection = new ConnectionInfo(31, "Modbus Musterwerk", List.of("Modbus Master", "Data Server"),
                Map.of("Host", "127.0.0.1", "Port", String.valueOf(port), "Connection Timeout", "5", "Read Timeout", "5"), null);
    }

    private int port;

    private void listen() throws Exception {
        TcpParameters parameters = new TcpParameters();
        parameters.setHost(InetAddress.getLoopbackAddress());
        parameters.setPort(port);
        parameters.setKeepAlive(true);
        slave = ModbusSlaveFactory.createModbusSlaveTCP(parameters);
        slave.setServerAddress(1);
        DataHolder holder = new DataHolder();
        holder.setHoldingRegisters(holding);
        holder.setCoils(coils);
        slave.setDataHolder(holder);
        slave.listen();
    }

    @After
    public void stopSlave() throws Exception {
        if (driver != null) driver.close();
        if (slave != null) slave.shutdown();
    }

    private static Command command(String address, String dataType, Command.ValueType type, String value) {
        return Command.builder().id(1).value(value).valueType(type).dataType(dataType).address(address)
                .timeoutSeconds(10).connection(31L, "Modbus Master").build();
    }

    @Test
    public void addresses() {
        ModbusAddress a = ModbusAddress.parse("1:holding:9");
        assertEquals(1, a.unit);
        assertEquals(ModbusAddress.Table.HOLDING, a.table);
        assertEquals(9, a.address);
        assertEquals(40010, ModbusAddress.parse("1:holding:40010").address);
        assertEquals(65535, ModbusAddress.parse("1:holding:65535").address);
        assertEquals(9, ModbusAddress.parse(" 1 : HOLDING : 9 ").address);
        assertEquals(10, ModbusAddress.parse("2:coil:10").address);
        assertEquals(ModbusAddress.Table.COIL, ModbusAddress.parse("2:coil:10").table);
        for (String bad : new String[]{null, "", "1:holding", "1:input:5", "300:coil:1", "1:coil:70000", "1:holding:65536", "x:coil:1", "1:holding:-1"}) {
            try {
                ModbusAddress.parse(bad);
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                /* ok */
            }
        }
    }

    @Test
    public void formats() {
        ModbusFormat int16 = ModbusFormat.parse(null);
        assertEquals(ModbusFormat.Type.INT16, int16.type);
        assertArrayEquals(new int[]{0xFFFF}, int16.encode(-1));
        assertEquals(-1L, int16.decode(new int[]{0xFFFF}));
        assertEquals(65535L, ModbusFormat.parse("uint16").decode(new int[]{0xFFFF}));
        assertArrayEquals(new int[]{0x3412}, ModbusFormat.parse("uint16 BADC").encode(0x1234));

        ModbusFormat f = ModbusFormat.parse("float32");
        assertArrayEquals(new int[]{0x41AC, 0x0000}, f.encode(21.5));
        assertArrayEquals(new int[]{0x0000, 0x41AC}, ModbusFormat.parse("float32-CDAB").encode(21.5));
        assertArrayEquals(new int[]{0xAC41, 0x0000}, ModbusFormat.parse("float32_badc").encode(21.5));
        assertArrayEquals(new int[]{0x0000, 0xAC41}, ModbusFormat.parse("float32:DCBA").encode(21.5));
        assertEquals("21.5", ModbusFormat.parse("float32 DCBA").format(new int[]{0x0000, 0xAC41}));

        ModbusFormat int32 = ModbusFormat.parse("int32");
        assertArrayEquals(new int[]{0xFFFE, 0x7960}, int32.encode(-100000));
        assertEquals(-100000L, int32.decode(new int[]{0xFFFE, 0x7960}));
        assertEquals(4294967295L, ModbusFormat.parse("uint32").decode(new int[]{0xFFFF, 0xFFFF}));

        for (Object[] bad : new Object[][]{{"int16", 32768.0}, {"int16", 1.5}, {"uint16", -1.0}, {"uint32", 4294967296.0}, {"float32", 1e39}}) {
            try {
                ModbusFormat.parse((String) bad[0]).encode((Double) bad[1]);
                fail("accepted " + bad[1] + " as " + bad[0]);
            } catch (IllegalArgumentException expected) {
                /* ok */
            }
        }
        try {
            ModbusFormat.parse("double");
            fail();
        } catch (IllegalArgumentException expected) {
            /* ok */
        }
    }

    @Test
    public void writesHoldingRegisterAndReadsBack() throws Exception {
        holding.set(9, 18);
        CommandResult r = driver.write(command("1:holding:9", "int16", Command.ValueType.NUMBER, "21"), connection);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("18", r.oldValue);
        assertEquals("21", r.readbackValue);
        assertEquals(21, holding.get(9).intValue());

        /* the kept connection is used for the next command */
        r = driver.write(command("1:holding:20", "float32 CDAB", Command.ValueType.NUMBER, "21.5"), connection);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("0", r.oldValue);
        assertEquals("21.5", r.readbackValue);
        assertEquals(0x0000, holding.get(20).intValue());
        assertEquals(0x41AC, holding.get(21).intValue());

        r = driver.write(command("1:holding:30", "uint32", Command.ValueType.NUMBER, "70000"), connection);
        assertEquals("70000", r.readbackValue);
        assertEquals(1, holding.get(30).intValue());
        assertEquals(70000 - 65536, holding.get(31).intValue());

        r = driver.write(command("1:holding:40", null, Command.ValueType.BOOLEAN, "true"), connection);
        assertEquals("false", r.oldValue);
        assertEquals("true", r.readbackValue);
        assertEquals(1, holding.get(40).intValue());
    }

    @Test
    public void writesCoil() throws Exception {
        CommandResult r = driver.write(command("1:coil:3", null, Command.ValueType.BOOLEAN, "1"), connection);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("false", r.oldValue);
        assertEquals("true", r.readbackValue);
        assertTrue(coils.get(3));
        r = driver.write(command("1:coil:3", null, Command.ValueType.NUMBER, "0"), connection);
        assertEquals("true", r.oldValue);
        assertEquals("false", r.readbackValue);
        r = driver.write(command("1:coil:3", null, Command.ValueType.NUMBER, "2"), connection);
        assertEquals(CommandResult.Status.FAILED, r.status);
    }

    @Test
    public void deviceErrorsAreFailed() throws Exception {
        CommandResult r = driver.write(command("1:holding:500", "int16", Command.ValueType.NUMBER, "1"), connection);
        assertEquals(CommandResult.Status.FAILED, r.status);
        assertTrue(r.message, r.message.contains("Modbus exception 2"));
        assertNull(r.oldValue);

        r = driver.write(command("1:holding:5", "int16", Command.ValueType.NUMBER, "1.5"), connection);
        assertEquals(CommandResult.Status.FAILED, r.status);
        assertTrue(r.message, r.message.contains("not an integer"));

        ConnectionInfo closed = new ConnectionInfo(32, "Modbus aus", List.of("Modbus Master"),
                Map.of("Host", "127.0.0.1", "Port", "1", "Connection Timeout", "2"), null);
        r = driver.write(command("1:holding:5", "int16", Command.ValueType.NUMBER, "1"), closed);
        assertEquals(CommandResult.Status.FAILED, r.status);
    }

    @Test
    public void reconnectsAfterTheDeviceRestarted() throws Exception {
        assertEquals(CommandResult.Status.WRITTEN,
                driver.write(command("1:holding:1", null, Command.ValueType.NUMBER, "5"), connection).status);
        slave.shutdown();
        Thread.sleep(200);
        listen();
        CommandResult r = driver.write(command("1:holding:1", null, Command.ValueType.NUMBER, "6"), connection);
        assertEquals(r.toString(), CommandResult.Status.WRITTEN, r.status);
        assertEquals("6", r.readbackValue);
    }
}
