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

import org.jevis.jenotifier.command.ControlValues;

/**
 * Data type and byte order of holding registers: {@code int16} (default), {@code uint16}, {@code int32},
 * {@code uint32}, {@code float32}, optionally followed by the byte order of the value's big-endian bytes A B C D:
 * {@code ABCD} (default, Modbus standard: high word first), {@code CDAB} (word swap), {@code BADC} (byte swap),
 * {@code DCBA} (little endian), separated by blank, '-', '_' or ':', e.g. {@code float32 CDAB}. For 16-bit types only
 * the byte swap matters ({@code BADC}/{@code DCBA}).
 */
public final class ModbusFormat {

    public enum Type {
        INT16(1), UINT16(1), INT32(2), UINT32(2), FLOAT32(2);

        public final int registers;

        Type(int registers) {
            this.registers = registers;
        }
    }

    public enum Order {ABCD, CDAB, BADC, DCBA}

    public final Type type;
    public final Order order;

    ModbusFormat(Type type, Order order) {
        this.type = type;
        this.order = order;
    }

    /**
     * @throws IllegalArgumentException for an unknown type or order
     */
    public static ModbusFormat parse(String text) {
        if (text == null || text.trim().isEmpty() || text.trim().equalsIgnoreCase("auto")) {
            return new ModbusFormat(Type.INT16, Order.ABCD);
        }
        String[] parts = text.trim().split("[\\s:_-]+");
        if (parts.length > 2) throw new IllegalArgumentException("Unknown Modbus data type: " + text);
        Type type;
        switch (parts[0].toLowerCase()) {
            case "int16":
            case "int":
                type = Type.INT16;
                break;
            case "uint16":
                type = Type.UINT16;
                break;
            case "int32":
                type = Type.INT32;
                break;
            case "uint32":
                type = Type.UINT32;
                break;
            case "float32":
            case "float":
                type = Type.FLOAT32;
                break;
            default:
                throw new IllegalArgumentException("Unknown Modbus data type (int16, uint16, int32, uint32, float32): " + text);
        }
        Order order = Order.ABCD;
        if (parts.length == 2) {
            try {
                order = Order.valueOf(parts[1].toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown Modbus byte order (ABCD, CDAB, BADC, DCBA): " + text);
            }
        }
        return new ModbusFormat(type, order);
    }

    /**
     * The registers for the value.
     *
     * @throws IllegalArgumentException if the value does not fit the type (fraction for integers, out of range)
     */
    public int[] encode(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) throw new IllegalArgumentException("Not a finite number: " + value);
        long bits;
        switch (type) {
            case INT16:
                bits = integral(value, -32768, 32767) & 0xFFFFL;
                break;
            case UINT16:
                bits = integral(value, 0, 65535);
                break;
            case INT32:
                bits = integral(value, Integer.MIN_VALUE, Integer.MAX_VALUE) & 0xFFFFFFFFL;
                break;
            case UINT32:
                bits = integral(value, 0, 0xFFFFFFFFL);
                break;
            default:
                if (Math.abs(value) > Float.MAX_VALUE) throw new IllegalArgumentException(value + " out of range for float32");
                bits = Float.floatToIntBits((float) value) & 0xFFFFFFFFL;
        }
        byte[] b = type.registers == 1
                ? new byte[]{(byte) (bits >> 8), (byte) bits}
                : new byte[]{(byte) (bits >> 24), (byte) (bits >> 16), (byte) (bits >> 8), (byte) bits};
        b = reorder(b);
        int[] regs = new int[type.registers];
        for (int i = 0; i < regs.length; i++) regs[i] = ((b[2 * i] & 0xFF) << 8) | (b[2 * i + 1] & 0xFF);
        return regs;
    }

    /** the value of the registers (as read with FC 03) */
    public Number decode(int[] regs) {
        if (regs == null || regs.length < type.registers) throw new IllegalArgumentException("Expected " + type.registers + " registers");
        byte[] b = new byte[type.registers * 2];
        for (int i = 0; i < type.registers; i++) {
            b[2 * i] = (byte) (regs[i] >> 8);
            b[2 * i + 1] = (byte) regs[i];
        }
        b = reorder(b);
        long bits = 0;
        for (byte x : b) bits = (bits << 8) | (x & 0xFF);
        switch (type) {
            case INT16:
                return (long) (short) bits;
            case UINT16:
                return bits;
            case INT32:
                return (long) (int) bits;
            case UINT32:
                return bits;
            default:
                return Float.intBitsToFloat((int) bits);
        }
    }

    /** the decoded value as text */
    public String format(int[] regs) {
        return ControlValues.format(decode(regs));
    }

    /* the permutations are their own inverse, so encode and decode use the same one */
    private byte[] reorder(byte[] b) {
        if (b.length == 2) {
            return order == Order.BADC || order == Order.DCBA ? new byte[]{b[1], b[0]} : b;
        }
        switch (order) {
            case CDAB:
                return new byte[]{b[2], b[3], b[0], b[1]};
            case BADC:
                return new byte[]{b[1], b[0], b[3], b[2]};
            case DCBA:
                return new byte[]{b[3], b[2], b[1], b[0]};
            default:
                return b;
        }
    }

    private long integral(double value, long min, long max) {
        if (!ControlValues.isIntegral(value)) {
            throw new IllegalArgumentException(ControlValues.format(value) + " is not an integer, data type " + type.name().toLowerCase());
        }
        if (value < min || value > max) {
            throw new IllegalArgumentException(ControlValues.format(value) + " out of range for " + type.name().toLowerCase() + " (" + min + " to " + max + ")");
        }
        return (long) value;
    }

    @Override
    public String toString() {
        return type.name().toLowerCase() + " " + order;
    }
}
