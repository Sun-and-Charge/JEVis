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
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.commons.object.MeterRegisters;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Aus Datenquelle übernehmen" (R05): proposes registers from the channels next to the channels that write a row of
 * the meter, with the rules of the web service's candidates endpoint (docs/METER-REGISTERS.md), computed in the
 * Control Center with {@link MeterRegisters}.
 */
public final class MeterRegisterCandidates {

    private static final Logger logger = LogManager.getLogger(MeterRegisterCandidates.class);

    /**
     * attributes holding the target row of a channel
     */
    static final String[] TARGET_ATTRIBUTES = {"Target", "Target ID", "Target Id"};
    /**
     * attributes read for {@link MeterRegisters#channelKey}
     */
    static final String[] KEY_ATTRIBUTES = {"Messlukation", "Messlokation", "Mapping Identifier", "Value Index",
            "Value Identifier", "Node ID", "Trend ID", "Data Point Path", "Source Id", "Value Column", "Index"};

    private MeterRegisterCandidates() {
    }

    /**
     * A channel or data point with its target row, as found in the data source.
     */
    public static final class Channel {
        final JEVisObject object;
        final long id;
        final String name;
        final String className;
        final Long rowId;
        final String rowName;
        final String unit;
        final MeterRegisters.ChannelKey key;

        public Channel(JEVisObject object, long id, String name, String className, Long rowId, String rowName, String unit,
                       Map<String, String> attributes) {
            this.object = object;
            this.id = id;
            this.name = name;
            this.className = className;
            this.rowId = rowId;
            this.rowName = rowName;
            this.unit = unit;
            this.key = MeterRegisters.channelKey(attributes);
        }
    }

    /**
     * A proposed register.
     */
    public static final class Candidate {
        private final Channel channel;
        private final String code;
        private final MeterRegisters.Kind kind;
        private final String name;
        private final MeterRegisters.Match match;
        private final boolean main;
        private boolean countsToConsumption;

        Candidate(Channel channel, String code, MeterRegisters.Kind kind, String name, MeterRegisters.Match match, boolean main) {
            this.channel = channel;
            this.code = code;
            this.kind = kind;
            this.name = name;
            this.match = match;
            this.main = main;
        }

        public String getChannelName() {
            return channel.name;
        }

        public String getChannelClassName() {
            return channel.className;
        }

        public Long getRowId() {
            return channel.rowId;
        }

        public String getRowName() {
            return channel.rowName;
        }

        public String getUnit() {
            return channel.unit;
        }

        public String getCode() {
            return code;
        }

        public MeterRegisters.Kind getKind() {
            return kind;
        }

        public String getName() {
            return name;
        }

        public MeterRegisters.Match getMatch() {
            return match;
        }

        /**
         * @return whether the candidate describes the main register (its row is the meter's "Online ID" row)
         */
        public boolean isMain() {
            return main;
        }

        public boolean isCountsToConsumption() {
            return countsToConsumption;
        }
    }

    /**
     * Pure part of the rules.
     *
     * @param meterChannels  channels whose target is a row of the meter (main row or a register row)
     * @param siblings       channels with the same parent and class as one of the meter channels (the meter channels
     *                       themselves included), with readable rows
     * @param registerRows   rows of the meter's existing "Meter Register" objects; these are not proposed
     * @param mainRow        row of the meter's "Online ID", may be null
     * @param existingKinds  kinds of the meter's existing registers
     * @return candidates, one per row, {@code DEVICE} first, then by kind and name
     */
    public static List<Candidate> assemble(List<Channel> meterChannels, List<Channel> siblings, Set<Long> registerRows,
                                           Long mainRow, Collection<MeterRegisters.Kind> existingKinds) {
        Map<Long, Candidate> byRow = new LinkedHashMap<>();
        for (Channel sibling : siblings) {
            if (sibling.rowId == null || registerRows.contains(sibling.rowId) || byRow.containsKey(sibling.rowId)) {
                continue;
            }
            MeterRegisters.Match match = MeterRegisters.Match.SOURCE;
            for (Channel meterChannel : meterChannels) {
                if (MeterRegisters.match(meterChannel.key, sibling.key) == MeterRegisters.Match.DEVICE) {
                    match = MeterRegisters.Match.DEVICE;
                    break;
                }
            }
            boolean main = sibling.rowId.equals(mainRow);
            /* the meter's own channels belong to the device even without a key */
            if (main || meterChannels.stream().anyMatch(c -> c.id == sibling.id)) match = MeterRegisters.Match.DEVICE;
            String code = sibling.key.code;
            MeterRegisters.Kind kind = MeterRegisters.guessKind(code, sibling.unit);
            String name = kind == MeterRegisters.Kind.HT || kind == MeterRegisters.Kind.NT ? kind.name()
                    : (sibling.rowName != null && !sibling.rowName.trim().isEmpty() ? sibling.rowName : sibling.name);
            byRow.put(sibling.rowId, new Candidate(sibling, code, kind, name, match, main));
        }
        List<MeterRegisters.Kind> kinds = new ArrayList<>(existingKinds);
        for (Candidate candidate : byRow.values()) {
            if (candidate.match == MeterRegisters.Match.DEVICE) kinds.add(candidate.kind);
        }
        List<Candidate> result = new ArrayList<>(byRow.values());
        for (Candidate candidate : result) {
            candidate.countsToConsumption = MeterRegisters.defaultCounts(candidate.kind, kinds);
        }
        result.sort(Comparator.comparing((Candidate c) -> c.match.ordinal())
                .thenComparing(c -> !c.main)
                .thenComparing(c -> c.kind.ordinal())
                .thenComparing(c -> c.name == null ? "" : c.name, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    /**
     * @return whether objects of this class are channels or data points of a data source
     */
    static boolean isChannelClass(String className) {
        if (className == null) return false;
        return className.endsWith("Channel") || className.endsWith("Data Point") || className.equals("SQL Request");
    }

    /**
     * Scans the data source: the objects of the channel classes once, then only the children of the parents of the
     * meter's channels.
     *
     * @param registers the meter's registers ({@link MeterRegisterData#load})
     */
    public static List<Candidate> find(JEVisDataSource ds, JEVisObject meter, List<MeterRegisterData> registers) throws Exception {
        Long mainRow = MeterRegisterData.mainRowId(meter);
        Set<Long> registerRows = new HashSet<>();
        List<MeterRegisters.Kind> kinds = new ArrayList<>();
        for (MeterRegisterData register : registers) {
            if (register.getRowId() != null) registerRows.add(register.getRowId());
            kinds.add(register.getKind());
        }
        Set<Long> meterRows = new HashSet<>(registerRows);
        if (mainRow != null) meterRows.add(mainRow);
        if (meterRows.isEmpty()) return new ArrayList<>();

        /* 1. channels whose target is a row of the meter */
        List<JEVisObject> meterChannelObjects = new ArrayList<>();
        for (JEVisClass channelClass : ds.getJEVisClasses()) {
            if (!isChannelClass(channelClass.getName())) continue;
            for (JEVisObject channel : ds.getObjects(channelClass, false)) {
                Long rowId = targetRow(channel);
                if (rowId != null && meterRows.contains(rowId)) meterChannelObjects.add(channel);
            }
        }

        /* 2. their siblings: same parent, same class */
        Map<Long, JEVisObject> rowCache = new HashMap<>();
        List<Channel> meterChannels = new ArrayList<>();
        Map<Long, Channel> siblings = new LinkedHashMap<>();
        Set<String> scanned = new HashSet<>();
        for (JEVisObject channel : meterChannelObjects) {
            meterChannels.add(toChannel(ds, channel, rowCache));
            JEVisObject parent = channel.getParent();
            if (parent == null) continue;
            String className = channel.getJEVisClassName();
            if (!scanned.add(parent.getID() + "|" + className)) continue;
            for (JEVisObject sibling : parent.getChildren(channel.getJEVisClass(), false)) {
                if (!className.equals(sibling.getJEVisClassName())) continue;
                if (!ds.getCurrentUser().canRead(sibling.getID())) continue;
                Channel info = toChannel(ds, sibling, rowCache);
                if (info.rowId == null || info.rowName == null) continue;
                siblings.putIfAbsent(sibling.getID(), info);
            }
        }
        return assemble(meterChannels, new ArrayList<>(siblings.values()), registerRows, mainRow, kinds);
    }

    private static Channel toChannel(JEVisDataSource ds, JEVisObject channel, Map<Long, JEVisObject> rowCache) throws Exception {
        Long rowId = targetRow(channel);
        JEVisObject row = null;
        if (rowId != null) {
            if (rowCache.containsKey(rowId)) {
                row = rowCache.get(rowId);
            } else {
                try {
                    row = ds.getObject(rowId);
                    if (row != null && !ds.getCurrentUser().canRead(row.getID())) row = null;
                } catch (Exception e) {
                    logger.debug("Row {} not readable", rowId);
                }
                rowCache.put(rowId, row);
            }
        }
        Map<String, String> attributes = new HashMap<>();
        for (String name : KEY_ATTRIBUTES) {
            String value = MeterRegisterData.latest(channel, name);
            if (value != null) attributes.put(name, value);
        }
        return new Channel(channel, channel.getID(), channel.getName(), channel.getJEVisClassName(), rowId,
                row == null ? null : row.getName(), row == null ? null : MeterRegisterData.unit(row), attributes);
    }

    private static Long targetRow(JEVisObject channel) {
        for (String name : TARGET_ATTRIBUTES) {
            Long id = MeterRegisterData.parseTargetId(MeterRegisterData.latest(channel, name));
            if (id != null) return id;
        }
        return null;
    }
}
