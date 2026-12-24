/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVis.
 * <p>
 * JEVis is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation in version 3.
 * <p>
 * JEVis is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with JEVis. If not, see
 * <http://www.gnu.org/licenses/>.
 */
package org.jevis.utilmd;

import java.util.ArrayList;
import java.util.List;

/**
 * R08: the master data of one UTILMD transaction (IDE+24) that matter for meters: market and metering location, valid
 * from, meters with number and type, OBIS registers, transformer factors, delivery direction and balancing method.
 * Public fields, so it is stored as JSON on the parser and read again by the web service.
 */
public class UtilmdRecord {

    public static class Meter {
        /** Gerätenummer (SEQ+Z03, CCI+++E13, CAV+Z30) */
        public String number;
        /** Zählertyp code (AHZ, WSZ, LAZ, MAZ, MME, EHZ, IVA, MRL) */
        public String type;
        /** ERZ one direction, ZRZ two directions */
        public String direction;
        /** ETZ, ZTZ, NTZ: number of tariff registers */
        public String tariffs;
        /** Messlokation of the meter (RFF+Z19) */
        public String meteringLocation;
    }

    public static class Register {
        /** OBIS code, e.g. 1-1:1.8.0 (SEQ+Z20 PIA+5 ...:SRW) */
        public String obis;
        /** Gerätenummer of the meter (RFF+MG) */
        public String meter;
        public String meteringLocation;
        public String marketLocation;
        /** Zählwerksbezeichnung (CCI+++Z63), e.g. HT */
        public String name;
    }

    public static class Transformer {
        /** MIW current, MUW voltage, MPW combined, MBW block current */
        public String kind;
        /** ratio, e.g. 100 (none for voltage transformers) */
        public String factor;
        public List<String> meters = new ArrayList<>();
    }

    /** DTM+137 of the message, else the UNB date (ISO, UTC) */
    public String created;
    /** BGM document code (E01 Anmeldung, E03 Änderung, Z14 Stammdaten, ...) */
    public String document;
    public String documentNumber;
    /** UNH version, e.g. S2.2 */
    public String version;
    public String sender;
    public String recipient;
    /** IDE+24 */
    public String transaction;
    /** RFF+Z13 Prüfidentifikator, e.g. 55620 */
    public String checkId;
    /** STS+7 Transaktionsgrund */
    public String reason;
    /** DTM+157 "Änderung zum", else 92 "Beginn zum", else Z25 "Verwendung der Daten ab" (ISO, UTC) */
    public String validFrom;
    /** DTM+93 "Ende zum" */
    public String validUntil;
    /** LOC+Z16 Marktlokation (11 digits) */
    public String marketLocation;
    /** LOC+Z17 Messlokationen (33 characters) */
    public List<String> meteringLocations = new ArrayList<>();
    /** CCI+Z30: Z07 consumption, Z06 generation */
    public String deliveryDirection;
    /** derived: RLM (forecast on values, CCI+++ZC0) or SLP (forecast on profiles, CCI+++ZA6) */
    public String balancing;
    /** CAV after CCI+++ZA6: E02 SLP/SEP, E14 TLP/TEP, Z36 TEP with reference measurement */
    public List<String> profiles = new ArrayList<>();
    /** CCI+++Z83: Z52 iMS, Z53 kME/mME, Z68 no measurement */
    public String measurement;
    /** CCI+++E03: E03 extra high ... E06 low voltage */
    public String voltageLevel;
    /** QTY+31 estimated annual quantity (kWh) */
    public String annualQuantity;
    public List<Meter> meters = new ArrayList<>();
    public List<Register> registers = new ArrayList<>();
    public List<Transformer> transformers = new ArrayList<>();
    /** segments or groups not read (for the user: "Nicht ausgewertet") */
    public List<String> skipped = new ArrayList<>();
}
