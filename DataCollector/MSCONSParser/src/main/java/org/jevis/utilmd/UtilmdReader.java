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

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.util.*;

/**
 * R08: reads the meter related master data from UTILMD Strom messages (EDI@Energy MIG UTILMD Strom S2.2, consolidated
 * version of 19.11.2026; older versions use the same segments for these data). Line numbers in comments refer to that
 * document's text. One {@link UtilmdRecord} per transaction (IDE+24). Groups other than the ones below are skipped;
 * the "expected" / "existing in the system" variants of a group (e.g. SEQ+Z80/Z81 for Z01) are not read.
 */
public final class UtilmdReader {

    /** SEQ groups read: Z01 MaLo data, Z02 OBIS of the MaLo, Z03 meter, Z04 transformer, Z18 MeLo data, Z20 OBIS of the meter */
    static final Set<String> GROUPS = new HashSet<>(Arrays.asList("Z01", "Z02", "Z03", "Z04", "Z18", "Z20"));
    private static final DateTimeFormatter MINUTES = DateTimeFormat.forPattern("yyyyMMddHHmm").withZoneUTC();
    private static final DateTimeFormatter DAY = DateTimeFormat.forPattern("yyyyMMdd");
    private static final DateTimeZone GERMANY = DateTimeZone.forID("Europe/Berlin");

    private UtilmdReader() {
    }

    /** @throws IllegalArgumentException when the text holds no UTILMD message */
    public static List<UtilmdRecord> read(String text) {
        List<Edifact.Segment> segments = Edifact.parse(text);
        List<UtilmdRecord> records = new ArrayList<>();
        String interchangeDate = null;
        boolean utilmd = false;
        /* message header values copied into each transaction */
        UtilmdRecord header = null;
        UtilmdRecord record = null;
        String group = null, cci = null;
        Object current = null;
        Map<String, String> validFrom = new HashMap<>();

        for (Edifact.Segment s : segments) {
            switch (s.tag) {
                case "UNB":
                    interchangeDate = s.get(4, 0).length() == 6 ? "20" + s.get(4, 0) + s.get(4, 1) : null;
                    continue;
                case "UNH":
                    if (!s.get(2, 0).startsWith("UTILMD")) {
                        header = null;
                        continue;
                    }
                    utilmd = true;
                    finish(record, validFrom, records);
                    record = null;
                    header = new UtilmdRecord();
                    header.version = s.get(2, 4);
                    header.created = interchangeDate != null ? time(interchangeDate, "203") : null;
                    continue;
                case "UNT":
                    finish(record, validFrom, records);
                    record = null;
                    header = null;
                    continue;
                default:
                    break;
            }
            if (header == null) continue;
            if (record == null) {
                /* message level, before the first transaction */
                switch (s.tag) {
                    case "BGM":
                        header.document = s.get(1);
                        header.documentNumber = s.get(2);
                        break;
                    case "DTM":
                        if ("137".equals(s.get(1, 0))) header.created = time(s.get(1, 1), s.get(1, 2));
                        break;
                    case "NAD":
                        if ("MS".equals(s.get(1))) header.sender = s.get(2, 0);
                        if ("MR".equals(s.get(1))) header.recipient = s.get(2, 0);
                        break;
                    default:
                        break;
                }
                if (!"IDE".equals(s.tag)) continue;
            }
            switch (s.tag) {
                case "IDE":
                    /* L2572: IDE+24+<Vorgangs-ID> starts a transaction */
                    finish(record, validFrom, records);
                    record = copyHeader(header);
                    record.transaction = s.get(2);
                    group = null;
                    current = null;
                    cci = null;
                    break;
                case "DTM": {
                    String q = s.get(1, 0);
                    if (group == null && Arrays.asList("157", "92", "76", "Z25", "93").contains(q)) {
                        validFrom.put(q, time(s.get(1, 1), s.get(1, 2)));
                    }
                    break;
                }
                case "STS":
                    if ("7".equals(s.get(1)) && record.reason == null) record.reason = s.get(3);
                    break;
                case "LOC":
                    /* L4024 Z16 Marktlokation, L4225 Z17 Messlokation */
                    if ("Z16".equals(s.get(1)) && record.marketLocation == null) record.marketLocation = s.get(2);
                    if ("Z17".equals(s.get(1)) && !record.meteringLocations.contains(s.get(2))) record.meteringLocations.add(s.get(2));
                    break;
                case "SEQ":
                    group = GROUPS.contains(s.get(1)) ? s.get(1) : "skip";
                    if ("skip".equals(group) && !record.skipped.contains("SEQ+" + s.get(1))) record.skipped.add("SEQ+" + s.get(1));
                    cci = null;
                    current = newObject(group, record);
                    break;
                case "RFF":
                    if ("Z13".equals(s.get(1, 0))) record.checkId = s.get(1, 1);
                    else reference(group, current, s.get(1, 0), s.get(1, 1));
                    break;
                case "PIA":
                    /* L14255: PIA+5+1-1?:1.8.1:SRW (released ':' kept in the OBIS code) */
                    if ("5".equals(s.get(1)) && current instanceof UtilmdRecord.Register) {
                        ((UtilmdRecord.Register) current).obis = s.get(2, 0);
                    }
                    break;
                case "CCI":
                    cci = characteristic(group, record, current, s);
                    break;
                case "CAV":
                    value(group, record, current, cci, s);
                    break;
                case "QTY":
                    if ("Z01".equals(group) && "31".equals(s.get(1, 0))) record.annualQuantity = s.get(1, 1);
                    break;
                default:
                    break;
            }
        }
        finish(record, validFrom, records);
        if (!utilmd) throw new IllegalArgumentException("keine UTILMD-Nachricht (UNH fehlt)");
        return records;
    }

    private static UtilmdRecord copyHeader(UtilmdRecord h) {
        UtilmdRecord r = new UtilmdRecord();
        r.created = h.created;
        r.document = h.document;
        r.documentNumber = h.documentNumber;
        r.version = h.version;
        r.sender = h.sender;
        r.recipient = h.recipient;
        return r;
    }

    private static void finish(UtilmdRecord record, Map<String, String> validFrom, List<UtilmdRecord> records) {
        if (record == null) return;
        for (String q : new String[]{"157", "92", "Z25", "76"}) {
            if (validFrom.get(q) != null) {
                record.validFrom = validFrom.get(q);
                break;
            }
        }
        record.validUntil = validFrom.get("93");
        validFrom.clear();
        records.add(record);
    }

    private static Object newObject(String group, UtilmdRecord record) {
        switch (group) {
            case "Z03": {
                UtilmdRecord.Meter m = new UtilmdRecord.Meter();
                record.meters.add(m);
                return m;
            }
            case "Z02":
            case "Z20": {
                UtilmdRecord.Register r = new UtilmdRecord.Register();
                if ("Z02".equals(group)) r.marketLocation = record.marketLocation;
                record.registers.add(r);
                return r;
            }
            case "Z04": {
                UtilmdRecord.Transformer t = new UtilmdRecord.Transformer();
                record.transformers.add(t);
                return t;
            }
            default:
                return null;
        }
    }

    private static void reference(String group, Object current, String qualifier, String id) {
        if (current instanceof UtilmdRecord.Meter) {
            /* L13586 RFF+Z19 Messlokation of the meter */
            if ("Z19".equals(qualifier)) ((UtilmdRecord.Meter) current).meteringLocation = id;
        } else if (current instanceof UtilmdRecord.Register) {
            UtilmdRecord.Register r = (UtilmdRecord.Register) current;
            /* L14100 RFF+MG meter number, L14138 Z19 MeLo, L14175 Z18 MaLo */
            if ("MG".equals(qualifier)) r.meter = id;
            if ("Z19".equals(qualifier)) r.meteringLocation = id;
            if ("Z18".equals(qualifier) && r.marketLocation == null) r.marketLocation = id;
        } else if (current instanceof UtilmdRecord.Transformer) {
            if ("MG".equals(qualifier)) ((UtilmdRecord.Transformer) current).meters.add(id);
        }
    }

    /** @return the characteristic the following CAV segments describe */
    private static String characteristic(String group, UtilmdRecord record, Object current, Edifact.Segment s) {
        if ("Z01".equals(group) && "Z30".equals(s.get(1))) {
            /* L7293 CCI+Z30++Z06 generation / Z07 consumption */
            record.deliveryDirection = s.get(3);
            return null;
        }
        if ("Z20".equals(group) && "Z63".equals(s.get(3, 0)) && current instanceof UtilmdRecord.Register) {
            /* L14537 CCI+++Z63:::HT register name */
            ((UtilmdRecord.Register) current).name = s.get(3, 3);
            return null;
        }
        if ("Z01".equals(group)) {
            /* L7997 ZC0 forecast on values (RLM), ZA6 on profiles (SLP) */
            if ("ZC0".equals(s.get(3, 0))) record.balancing = "RLM";
            if ("ZA6".equals(s.get(3, 0))) record.balancing = "SLP";
        }
        return s.get(3, 0);
    }

    private static void value(String group, UtilmdRecord record, Object current, String cci, Edifact.Segment s) {
        String code = s.get(1, 0);
        if ("Z01".equals(group)) {
            if ("ZA6".equals(cci) || "ZC0".equals(cci)) {
                if (!code.isEmpty()) record.profiles.add(code);
            } else if ("Z83".equals(cci)) {
                record.measurement = code;
            } else if ("E03".equals(cci)) {
                record.voltageLevel = code;
            }
        } else if ("Z03".equals(group) && "E13".equals(cci) && current instanceof UtilmdRecord.Meter) {
            UtilmdRecord.Meter m = (UtilmdRecord.Meter) current;
            /* L13742 CAV+Z30:::<number>:<continuation>, L13716 type, L13823 ERZ/ZRZ, L13785 ETZ/ZTZ/NTZ */
            if ("Z30".equals(code)) m.number = s.get(1, 3) + s.get(1, 4);
            else if ("ERZ".equals(code) || "ZRZ".equals(code)) m.direction = code;
            else if ("ETZ".equals(code) || "ZTZ".equals(code) || "NTZ".equals(code)) m.tariffs = code;
            else if (Arrays.asList("AHZ", "WSZ", "LAZ", "MAZ", "MME", "EHZ", "IVA", "MRL").contains(code)) m.type = code;
        } else if ("Z04".equals(group) && current instanceof UtilmdRecord.Transformer) {
            /* L14747 CAV+MIW:::100 kind and factor */
            if (Arrays.asList("MIW", "MPW", "MBW", "MUW").contains(code)) {
                ((UtilmdRecord.Transformer) current).kind = code;
                String factor = s.get(1, 3);
                ((UtilmdRecord.Transformer) current).factor = factor.isEmpty() ? null : factor;
            }
        }
    }

    /** DTM value as ISO UTC: format 303 yyyyMMddHHmm+zz (offset in hours), 203 yyyyMMddHHmm (UTC), 102 yyyyMMdd (German day) */
    static String time(String value, String format) {
        try {
            if ("102".equals(format)) return DAY.withZone(GERMANY).parseDateTime(value.substring(0, 8)).withZone(DateTimeZone.UTC).toString();
            DateTime t = MINUTES.parseDateTime(value.substring(0, 12));
            if (value.length() > 12) {
                int hours = Integer.parseInt(value.substring(12).replace("+", ""));
                t = t.minusHours(hours);
            }
            return t.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
