/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEStatus.
 * <p>
 * JEStatus is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEStatus is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEStatus. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEStatus is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jestatus;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.datasource.ReadoutCheck;
import org.joda.time.DateTime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The overdue readouts below the entry point after {@link ReadoutCheck} (the same rule as the web app's data source
 * and services pages): one entry per overdue target object of an enabled data source.
 */
public class ReadoutScan {
    private static final Logger logger = LogManager.getLogger(ReadoutScan.class);

    /** an overdue target object (a channel with its own target or a data point) */
    public static final class Entry {
        public final JEVisObject targetObject;
        public final JEVisObject channel;
        public final List<JEVisObject> rows;
        public final ReadoutCheck.Reason reason;
        /** the newest value of the late row, else the last readout (null if there is none) */
        public final DateTime lastTimestamp;

        Entry(JEVisObject targetObject, JEVisObject channel, List<JEVisObject> rows, ReadoutCheck.Reason reason, DateTime lastTimestamp) {
            this.targetObject = targetObject;
            this.channel = channel;
            this.rows = rows;
            this.reason = reason;
            this.lastTimestamp = lastTimestamp;
        }
    }

    private final JEVisDataSource ds;
    private final Long serviceHours;
    private final DateTime now;
    private final Map<String, Map<String, Boolean>> isA = new HashMap<>();
    private final List<JEVisObject> checkedRows = new ArrayList<>();

    /** @param serviceHours "Latest reported" of the JEStatus service, null if not set */
    public ReadoutScan(JEVisDataSource ds, Long serviceHours, DateTime now) {
        this.ds = ds;
        this.serviceHours = serviceHours;
        this.now = now;
    }

    /** the rows the target objects of enabled data sources point to (checked here, left out of the other tables) */
    public List<JEVisObject> getCheckedRows() {
        return checkedRows;
    }

    public List<Entry> scan(JEVisObject entryPoint) {
        List<Entry> entries = new ArrayList<>();
        for (JEVisObject source : dataSources(entryPoint)) {
            try {
                if (!"true".equalsIgnoreCase(latestString(source, ReadoutCheck.ATTRIBUTE_ENABLED))) continue;
                Long limit = ReadoutCheck.limitHours(ReadoutCheck.hours(latestString(source, ReadoutCheck.ATTRIBUTE_LATEST_REPORTED)), serviceHours);
                for (ReadoutCheck.Found<JEVisObject> found : ReadoutCheck.targetObjects(tree(), source, ReadoutScan::name)) {
                    Entry entry = check(found, limit);
                    if (entry != null) entries.add(entry);
                }
            } catch (Exception e) {
                logger.error("Could not check data source {}", name(source), e);
            }
        }
        return entries;
    }

    private Entry check(ReadoutCheck.Found<JEVisObject> found, Long limit) throws JEVisException {
        List<ReadoutCheck.Target> targets = ReadoutCheck.targets(latestString(found.object, found.attribute));
        if (targets == null || targets.isEmpty()) return null;
        List<ReadoutCheck.Row> rows = new ArrayList<>();
        Map<ReadoutCheck.Row, JEVisObject> rowObjects = new LinkedHashMap<>();
        for (ReadoutCheck.Target target : targets) {
            JEVisObject row = ds.getObject(target.id);
            DateTime newest = null;
            String period = null;
            if (row != null) {
                if (!checkedRows.contains(row)) checkedRows.add(row);
                JEVisAttribute attribute = row.getAttribute(target.attributeOrValue());
                JEVisSample latest = attribute != null ? attribute.getLatestSample() : null;
                newest = latest != null ? latest.getTimestamp() : null;
                period = latestString(row, ReadoutCheck.ATTRIBUTE_PERIOD);
            }
            ReadoutCheck.Row r = new ReadoutCheck.Row(target.id, target.attributeOrValue(), newest, ReadoutCheck.period(period));
            rows.add(r);
            rowObjects.put(r, row);
        }
        DateTime readout = found.channel != null ? ReadoutCheck.time(latestString(found.channel, ReadoutCheck.ATTRIBUTE_LAST_READOUT)) : null;
        ReadoutCheck.Reason reason = ReadoutCheck.overdue(limit, found.channel != null, readout, rows, now);
        if (reason == null) return null;

        DateTime last = readout;
        if (reason == ReadoutCheck.Reason.ROW_LATE) {
            for (ReadoutCheck.Row row : rows) {
                if (limit != null && ReadoutCheck.rowLate(row.newest, row.period, limit, now)) {
                    last = row.newest;
                    break;
                }
            }
        }
        List<JEVisObject> rowList = new ArrayList<>();
        for (JEVisObject row : rowObjects.values()) if (row != null) rowList.add(row);
        return new Entry(found.object, found.channel, rowList, reason, last);
    }

    private ReadoutCheck.Tree<JEVisObject> tree() {
        return new ReadoutCheck.Tree<JEVisObject>() {
            @Override
            public long id(JEVisObject object) {
                return object.getID();
            }

            @Override
            public List<JEVisObject> children(JEVisObject object) {
                return ReadoutScan.children(object);
            }

            @Override
            public boolean isDataSource(JEVisObject object) {
                return is(object, ReadoutCheck.CLASS_DATA_SOURCE);
            }

            @Override
            public boolean isChannel(JEVisObject object) {
                return is(object, ReadoutCheck.CLASS_CHANNEL);
            }

            @Override
            public String targetAttribute(JEVisObject object) {
                for (String name : ReadoutCheck.TARGET_ATTRIBUTES) {
                    try {
                        if (object.getAttribute(name) != null) return name;
                    } catch (Exception e) {
                        /* next name */
                    }
                }
                return null;
            }
        };
    }

    /** the data sources at and below the entry point (also those below a data source) */
    List<JEVisObject> dataSources(JEVisObject entryPoint) {
        List<JEVisObject> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        List<JEVisObject> todo = new ArrayList<>(Collections.singletonList(entryPoint));
        while (!todo.isEmpty()) {
            JEVisObject object = todo.remove(0);
            if (object == null || !seen.add(object.getID())) continue;
            if (is(object, ReadoutCheck.CLASS_DATA_SOURCE)) result.add(object);
            todo.addAll(children(object));
        }
        return result;
    }

    private static List<JEVisObject> children(JEVisObject object) {
        try {
            List<JEVisObject> children = object.getChildren();
            return children != null ? children : Collections.emptyList();
        } catch (Exception e) {
            logger.error("Could not read the children of {}", name(object), e);
            return Collections.emptyList();
        }
    }

    /** the class of the object is the class or inherits it */
    private boolean is(JEVisObject object, String className) {
        try {
            JEVisClass cls = object.getJEVisClass();
            if (cls == null) return false;
            return isA.computeIfAbsent(className, k -> new HashMap<>()).computeIfAbsent(cls.getName(), n -> inherits(cls, className));
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean inherits(JEVisClass cls, String className) {
        Set<String> seen = new HashSet<>();
        JEVisClass current = cls;
        try {
            while (current != null && seen.add(current.getName())) {
                if (className.equals(current.getName())) return true;
                current = current.getInheritance();
            }
        } catch (Exception e) {
            logger.error("Could not read the inheritance of {}", cls, e);
        }
        return false;
    }

    private static String latestString(JEVisObject object, String attributeName) {
        try {
            JEVisAttribute attribute = object.getAttribute(attributeName);
            if (attribute == null) return null;
            JEVisSample sample = attribute.getLatestSample();
            return sample != null ? sample.getValueAsString() : null;
        } catch (Exception e) {
            return null;
        }
    }

    static String name(JEVisObject object) {
        try {
            return object.getName();
        } catch (Exception e) {
            return String.valueOf(object.getID());
        }
    }
}
