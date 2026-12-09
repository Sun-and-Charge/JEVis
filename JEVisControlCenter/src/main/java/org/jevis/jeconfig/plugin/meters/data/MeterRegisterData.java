/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.meters.data;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.classes.JC;
import org.jevis.commons.object.MeterRegisters;
import org.jevis.commons.object.ValueFormat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One "Meter Register" below a meter (R05, docs/METER-REGISTERS.md) with its latest attribute values and its data
 * row, as shown in the register section of the meter panel and asked for in the meter exchange.
 */
public class MeterRegisterData {

    private static final Logger logger = LogManager.getLogger(MeterRegisterData.class);
    static final String CLEAN_DATA = "Clean Data";
    static final String DIFFERENTIAL = "Conversion to Differential";

    private final JEVisObject object;
    private final String name;
    private final String code;
    private final MeterRegisters.Kind kind;
    private final boolean countsToConsumption;
    private final Integer decimals;
    private final String remarks;
    private final Long rowId;
    private final JEVisObject row;
    private boolean main;
    private boolean duplicate;

    MeterRegisterData(JEVisObject object, String name, String code, MeterRegisters.Kind kind, boolean countsToConsumption,
                      Integer decimals, String remarks, Long rowId, JEVisObject row) {
        this.object = object;
        this.name = name;
        this.code = code;
        this.kind = kind;
        this.countsToConsumption = countsToConsumption;
        this.decimals = decimals;
        this.remarks = remarks;
        this.rowId = rowId;
        this.row = row;
    }

    /**
     * @return the registers of a meter in the order of the contract: main register first, then by kind, then name;
     * a second register with the same row as an earlier one (by id) is flagged {@link #isDuplicate()}
     */
    public static List<MeterRegisterData> load(JEVisDataSource ds, JEVisObject meter) {
        List<MeterRegisterData> result = new ArrayList<>();
        try {
            JEVisClass registerClass = ds.getJEVisClass(JC.MeterRegister.name);
            if (registerClass == null || meter == null) return result;
            Long mainRow = mainRowId(meter);
            List<JEVisObject> children = new ArrayList<>(meter.getChildren(registerClass, true));
            children.sort(Comparator.comparing(JEVisObject::getID));
            Set<Long> seen = new HashSet<>();
            for (JEVisObject register : children) {
                Long rowId = parseTargetId(latest(register, JC.MeterRegister.a_Target));
                JEVisObject row = null;
                if (rowId != null) {
                    try {
                        row = ds.getObject(rowId);
                    } catch (Exception e) {
                        logger.debug("Row {} of register {} not readable", rowId, register.getID());
                    }
                }
                MeterRegisterData data = new MeterRegisterData(register, register.getName(),
                        latest(register, JC.MeterRegister.a_Code),
                        MeterRegisters.Kind.parse(latest(register, JC.MeterRegister.a_Kind)),
                        "true".equalsIgnoreCase(trim(latest(register, JC.MeterRegister.a_CountsToConsumption)))
                                || "1".equals(trim(latest(register, JC.MeterRegister.a_CountsToConsumption))),
                        ValueFormat.parse(latest(register, JC.MeterRegister.a_DecimalPlaces)),
                        latest(register, JC.MeterRegister.a_Remarks), rowId, row);
                data.main = rowId != null && rowId.equals(mainRow);
                data.duplicate = rowId != null && !seen.add(rowId);
                if (data.duplicate) data.main = false;
                result.add(data);
            }
            sort(result);
        } catch (Exception e) {
            logger.error("Could not load the registers of {}", meter, e);
        }
        return result;
    }

    /**
     * Sorts registers: main register first, then by kind (order of {@link MeterRegisters.Kind}), then by name.
     */
    public static void sort(List<MeterRegisterData> registers) {
        registers.sort(Comparator.comparing((MeterRegisterData r) -> !r.main)
                .thenComparing(r -> r.kind.ordinal())
                .thenComparing(r -> r.name == null ? "" : r.name, String.CASE_INSENSITIVE_ORDER));
    }

    /**
     * @return the id of the row the meter's "Online ID" points to, null if none
     */
    public static Long mainRowId(JEVisObject meter) {
        return parseTargetId(latest(meter, JC.MeasurementInstrument.a_OnlineID));
    }

    /**
     * @param target target string such as {@code 4711:Value}, {@code 4711} or {@code 4711:Value;4712:Value}
     * @return the id of the first target object, null if there is none
     */
    public static Long parseTargetId(String target) {
        if (target == null) return null;
        String first = target.trim();
        int semicolon = first.indexOf(';');
        if (semicolon >= 0) first = first.substring(0, semicolon).trim();
        int colon = first.indexOf(':');
        if (colon >= 0) first = first.substring(0, colon).trim();
        if (first.isEmpty()) return null;
        try {
            return Long.parseLong(first);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * @return the latest value of an attribute as text, null if the attribute or a sample is missing
     */
    public static String latest(JEVisObject object, String attributeName) {
        if (object == null) return null;
        try {
            JEVisAttribute attribute = object.getAttribute(attributeName);
            if (attribute == null || !attribute.hasSample()) return null;
            JEVisSample sample = attribute.getLatestSample();
            return sample == null ? null : sample.getValueAsString();
        } catch (Exception e) {
            logger.debug("Could not read {} of {}", attributeName, object, e);
            return null;
        }
    }

    /**
     * @return whether a raw data row is a counter: its "Clean Data" child converts to differential values
     */
    public static boolean isCounter(JEVisDataSource ds, JEVisObject row) {
        if (row == null) return false;
        try {
            JEVisClass cleanClass = ds.getJEVisClass(CLEAN_DATA);
            if (cleanClass == null) return false;
            for (JEVisObject clean : row.getChildren(cleanClass, true)) {
                if ("true".equalsIgnoreCase(trim(latest(clean, DIFFERENTIAL)))) return true;
            }
        } catch (Exception e) {
            logger.debug("Could not check whether {} is a counter", row, e);
        }
        return false;
    }

    /**
     * @return the unit of a row's "Value" (display unit, else the unit of the latest sample), "" if unknown
     */
    public static String unit(JEVisObject row) {
        if (row == null) return "";
        try {
            JEVisAttribute value = row.getAttribute("Value");
            if (value == null) return "";
            if (value.getDisplayUnit() != null && value.getDisplayUnit().getLabel() != null && !value.getDisplayUnit().getLabel().trim().isEmpty()) {
                return value.getDisplayUnit().getLabel().trim();
            }
            JEVisSample latest = value.getLatestSample();
            if (latest != null && latest.getUnit() != null && latest.getUnit().getLabel() != null) {
                return latest.getUnit().getLabel().trim();
            }
        } catch (Exception e) {
            logger.debug("Could not read the unit of {}", row, e);
        }
        return "";
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    /**
     * @return the latest value of the register's row with unit, formatted with the register's decimal places (else
     * those of the row and its meter), "" if there is none
     */
    public String lastValueText() {
        if (row == null) return "";
        try {
            JEVisAttribute value = row.getAttribute("Value");
            if (value == null || !value.hasSample()) return "";
            JEVisSample latest = value.getLatestSample();
            Double number = latest.getValueAsDouble();
            if (number == null) return "";
            int places = decimals != null ? decimals : ValueFormat.decimals(row);
            String unit = unit(row);
            return ValueFormat.numberFormat(places).format(number) + (unit.isEmpty() ? "" : " " + unit);
        } catch (Exception e) {
            logger.debug("Could not read the last value of {}", row, e);
            return "";
        }
    }

    /**
     * @return whether the register is read by hand and exchanged with the meter ({@link MeterRegisters#isRead});
     * the main register is always read
     */
    public boolean isRead(JEVisDataSource ds) {
        if (main) return true;
        return MeterRegisters.isRead(kind, kind == MeterRegisters.Kind.OTHER && isCounter(ds, row));
    }

    public JEVisObject getObject() {
        return object;
    }

    public String getName() {
        return name;
    }

    public String getCode() {
        return code;
    }

    public MeterRegisters.Kind getKind() {
        return kind;
    }

    public boolean isCountsToConsumption() {
        return countsToConsumption;
    }

    public Integer getDecimals() {
        return decimals;
    }

    public String getRemarks() {
        return remarks;
    }

    public Long getRowId() {
        return rowId;
    }

    /**
     * @return the row object, null when the register has no target or the row is not readable
     */
    public JEVisObject getRow() {
        return row;
    }

    public boolean isMain() {
        return main;
    }

    public boolean isDuplicate() {
        return duplicate;
    }
}
