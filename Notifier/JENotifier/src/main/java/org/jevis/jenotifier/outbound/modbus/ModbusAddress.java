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

/**
 * The address of a Modbus control point: {@code <unit>:<table>:<address>}, table {@code coil} or {@code holding}.
 * <p>
 * The address is the 0-based protocol offset sent on the wire (as the Modbus data source and jlibmodbus use it), so
 * {@code 1:holding:9} is the 10th holding register of unit 1. No Modicon numbers (4xxxx): 0 to 65535.
 */
public final class ModbusAddress {

    public enum Table {COIL, HOLDING}

    public final int unit;
    public final Table table;
    /** 0-based protocol address */
    public final int address;

    ModbusAddress(int unit, Table table, int address) {
        this.unit = unit;
        this.table = table;
        this.address = address;
    }

    /**
     * @throws IllegalArgumentException for an invalid address
     */
    public static ModbusAddress parse(String text) {
        if (text == null) throw new IllegalArgumentException("No Modbus address");
        String[] parts = text.trim().split("\\s*:\\s*");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Modbus address must be <unit>:<table>:<address>, e.g. 1:holding:9: " + text);
        }
        int unit = number(parts[0], "unit", text);
        if (unit < 0 || unit > 255) throw new IllegalArgumentException("Modbus unit must be 0-255: " + text);
        Table table;
        switch (parts[1].toLowerCase()) {
            case "coil":
            case "coils":
                table = Table.COIL;
                break;
            case "holding":
            case "hr":
                table = Table.HOLDING;
                break;
            default:
                throw new IllegalArgumentException("Modbus table must be coil or holding: " + text);
        }
        int address = number(parts[2], "address", text);
        if (address < 0 || address > 65535) throw new IllegalArgumentException("Modbus address must be 0-65535: " + text);
        return new ModbusAddress(unit, table, address);
    }

    private static int number(String part, String what, String text) {
        try {
            return Integer.parseInt(part.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Modbus " + what + " is not a number: " + text);
        }
    }

    @Override
    public String toString() {
        return unit + ":" + table.name().toLowerCase() + ":" + address;
    }
}
