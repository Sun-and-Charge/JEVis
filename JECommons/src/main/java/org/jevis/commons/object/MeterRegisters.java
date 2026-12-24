/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.object;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rules for the registers of a meter with several registers (class "Meter Register" below a "Measurement
 * Instrument", R05): kinds, which registers are read by hand, which count to the consumption, and the guesses used
 * when registers are taken over from the channels of a data source. See docs/METER-REGISTERS.md.
 */
public final class MeterRegisters {

    /**
     * Kind of a register, stored as its name in the attribute "Kind"
     */
    public enum Kind {
        TOTAL, HT, NT, ENERGY, VOLUME, REACTIVE, FLOW, TEMPERATURE, OTHER;

        /**
         * @return the kind of a stored value (case-insensitive, trimmed), {@link #OTHER} for empty or unknown values
         */
        public static Kind parse(String value) {
            if (value == null) return OTHER;
            String name = value.trim().toUpperCase(Locale.ROOT);
            for (Kind kind : values()) {
                if (kind.name().equals(name)) return kind;
            }
            return OTHER;
        }

        /**
         * @return whether registers of this kind are counter readings (read by hand, exchanged with the meter)
         */
        public boolean isCounterKind() {
            return this == TOTAL || this == HT || this == NT || this == ENERGY || this == VOLUME;
        }
    }

    /**
     * How a channel found next to the main register's channel belongs to the meter
     */
    public enum Match {
        /**
         * same device: same market location (MSCONS), same mapping identifier (CSV, XML, XLSX) or the same prefix of
         * the node id / path / trend id
         */
        DEVICE,
        /**
         * only the same data source folder; proposed but not preselected
         */
        SOURCE
    }

    /**
     * Attributes holding the device and register of a channel, by priority; MSCONS and mapping identifiers are
     * handled first ({@link #channelKey})
     */
    static final String[] IDENTIFIER_ATTRIBUTES = {"Node ID", "Trend ID", "Data Point Path", "Source Id", "Value Column",
            "Index"};
    static final String[] MSCONS_ATTRIBUTES = {"Messlukation", "Messlokation"};
    static final String MAPPING_IDENTIFIER = "Mapping Identifier";
    static final String[] VALUE_ATTRIBUTES = {"Value Index", "Value Identifier"};

    private static final Pattern OBIS = Pattern.compile("(?:\\d{1,3}-\\d{1,3}:)?(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})(?:[.*&]\\d{1,3})?");
    private static final Pattern SEPARATOR = Pattern.compile("[./|:;_\\-\\s\\[\\]=]");

    private MeterRegisters() {
    }

    /**
     * @param kind    kind of the register
     * @param counter whether its row is a counter ("Conversion to Differential" of the clean data)
     * @return whether the register is read by hand (reading page, rounds, route sheet) and exchanged with the meter:
     * counter kinds, and {@link Kind#OTHER} when its row is a counter
     */
    public static boolean isRead(Kind kind, boolean counter) {
        if (kind == null) return counter;
        return kind.isCounterKind() || (kind == Kind.OTHER && counter);
    }

    /**
     * Default of "Counts to Consumption" for a new register.
     *
     * @param kind  kind of the new register
     * @param kinds kinds of all registers of the meter (including the new one)
     * @return HT, NT and energy count; a total only without HT/NT registers; a volume only without an energy register;
     * flow, temperature and other kinds never
     */
    public static boolean defaultCounts(Kind kind, Collection<Kind> kinds) {
        if (kind == null) return false;
        switch (kind) {
            case HT:
            case NT:
            case ENERGY:
                return true;
            case TOTAL:
                return !kinds.contains(Kind.HT) && !kinds.contains(Kind.NT);
            case VOLUME:
                return !kinds.contains(Kind.ENERGY);
            default:
                return false;
        }
    }

    /**
     * Guess of the kind of a register from its code and unit.
     *
     * @param code OBIS code (e.g. {@code 1-0:1.8.1}, {@code 1.8.2}), M-Bus record or other identifier, may be null
     * @param unit unit of the row, may be null
     * @return REACTIVE for OBIS reactive energy codes (3.8.e to 8.8.e), HT/NT/TOTAL for other OBIS cumulative codes
     * (x.8.1, x.8.2, other x.8.e), otherwise by the unit: reactive energy (varh) REACTIVE, energy units ENERGY, volumes
     * VOLUME, flow rates FLOW, temperatures TEMPERATURE; else OTHER
     */
    public static Kind guessKind(String code, String unit) {
        String obis = obis(code);
        if (obis != null) {
            String[] cde = obis.split("\\.");
            if ("8".equals(cde[1])) {
                int c = Integer.parseInt(cde[0]);
                if (c >= 3 && c <= 8) return Kind.REACTIVE;
                if ("1".equals(cde[2])) return Kind.HT;
                if ("2".equals(cde[2])) return Kind.NT;
                return Kind.TOTAL;
            }
        }
        String u = unit == null ? "" : unit.trim().toLowerCase(Locale.ROOT).replace("\u00b3", "3").replace(" ", "");
        if (u.isEmpty()) return Kind.OTHER;
        if (u.contains("/")) {
            return u.startsWith("m3") || u.startsWith("l") ? Kind.FLOW : Kind.OTHER;
        }
        switch (u) {
            case "wh": case "kwh": case "mwh": case "gwh": case "j": case "kj": case "mj": case "gj":
                return Kind.ENERGY;
            case "varh": case "kvarh": case "mvarh":
                return Kind.REACTIVE;
            case "m3": case "l": case "liter": case "litre": case "hl": case "nm3":
                return Kind.VOLUME;
            case "\u00b0c": case "degc": case "c": case "k": case "\u00b0f":
                return Kind.TEMPERATURE;
            default:
                return Kind.OTHER;
        }
    }

    /**
     * @return "C.D.E" of an OBIS code in the text, or null
     */
    static String obis(String code) {
        if (code == null) return null;
        Matcher m = OBIS.matcher(code.trim());
        if (!m.find()) return null;
        return m.group(1) + "." + m.group(2) + "." + m.group(3);
    }

    /**
     * Device and register of a channel or data point, from its latest attribute values.
     */
    public static final class ChannelKey {
        /**
         * the device the channel reads (market location, mapping identifier, prefix of the node id …), null if
         * unknown
         */
        public final String device;
        /**
         * the register within the device (OBIS code, value index, full node id …), null if unknown
         */
        public final String code;

        ChannelKey(String device, String code) {
            this.device = blankToNull(device);
            this.code = blankToNull(code);
        }
    }

    /**
     * @param attributes latest values of the channel's attributes by name (other attributes are ignored)
     * @return device and register of the channel: MSCONS "Messlokation|OBIS" split at "|"; CSV/XML/XLSX mapping
     * identifier and value index/identifier; other drivers the identifier attribute (node id, trend id, path …) as code
     * and its part before the last separator as device
     */
    public static ChannelKey channelKey(Map<String, String> attributes) {
        if (attributes == null) return new ChannelKey(null, null);
        String mscons = first(attributes, MSCONS_ATTRIBUTES);
        if (mscons != null) {
            int bar = mscons.indexOf('|');
            return bar < 0 ? new ChannelKey(mscons.trim(), null)
                    : new ChannelKey(mscons.substring(0, bar).trim(), mscons.substring(bar + 1).trim());
        }
        String mapping = first(attributes, MAPPING_IDENTIFIER);
        if (mapping != null) return new ChannelKey(mapping.trim(), first(attributes, VALUE_ATTRIBUTES));
        String id = first(attributes, IDENTIFIER_ATTRIBUTES);
        if (id == null) return new ChannelKey(null, null);
        id = id.trim();
        return new ChannelKey(prefix(id), id);
    }

    /**
     * @return the part of an identifier before its last separator (without trailing separators), null if there is
     * none
     */
    static String prefix(String id) {
        Matcher m = SEPARATOR.matcher(id);
        int last = -1;
        while (m.find()) last = m.start();
        if (last <= 0) return null;
        String prefix = id.substring(0, last);
        while (!prefix.isEmpty() && SEPARATOR.matcher(prefix.substring(prefix.length() - 1)).matches()) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }
        return prefix.isEmpty() ? null : prefix;
    }

    /**
     * @return how a sibling channel (same parent and class as the main register's channel) belongs to the meter
     */
    public static Match match(ChannelKey main, ChannelKey sibling) {
        if (main != null && sibling != null && main.device != null && main.device.equalsIgnoreCase(sibling.device)) {
            return Match.DEVICE;
        }
        return Match.SOURCE;
    }

    private static String first(Map<String, String> attributes, String... names) {
        for (String name : names) {
            for (Map.Entry<String, String> e : attributes.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && blankToNull(e.getValue()) != null) {
                    return e.getValue();
                }
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }
}
