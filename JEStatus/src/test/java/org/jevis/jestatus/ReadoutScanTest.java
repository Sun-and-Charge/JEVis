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

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.joda.time.DateTime;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.*;

import static org.junit.Assert.*;

/**
 * The JEStatus readout table ("Auslesung") for every kind of driver, with the same cases as the web service test
 * ({@code WebDataSourcesTest.overdueForEveryKindOfDriver}), so the mail and the web app list the same entries.
 */
public class ReadoutScanTest {

    /** class name -> class it inherits (null = none) */
    private final Map<String, String> inherits = new HashMap<>();
    /** class name -> attributes of the class */
    private final Map<String, Set<String>> types = new HashMap<>();
    private final Map<Long, String> names = new HashMap<>();
    private final Map<Long, String> classes = new HashMap<>();
    private final Map<Long, List<Long>> children = new HashMap<>();
    /** "id:attribute" -> latest value and its time stamp */
    private final Map<String, String> values = new HashMap<>();
    private final Map<String, DateTime> timestamps = new HashMap<>();
    private final Map<Long, JEVisObject> objects = new HashMap<>();
    private JEVisDataSource ds;
    private DateTime now;

    private void cls(String name, String parent, String... attributes) {
        inherits.put(name, parent);
        types.put(name, new HashSet<>(Arrays.asList(attributes)));
    }

    /** the attributes of a class including the inherited ones */
    private Set<String> attributes(String cls) {
        Set<String> result = new HashSet<>();
        Set<String> seen = new HashSet<>();
        for (String c = cls; c != null && seen.add(c); c = inherits.get(c)) result.addAll(types.getOrDefault(c, Collections.emptySet()));
        return result;
    }

    private void add(long id, String name, String cls, Long parent) {
        names.put(id, name);
        classes.put(id, cls);
        if (parent != null) children.computeIfAbsent(parent, k -> new ArrayList<>()).add(id);
    }

    private void set(long id, String attribute, String value) {
        set(id, attribute, value, now.minusDays(30));
    }

    private void set(long id, String attribute, String value, DateTime timestamp) {
        values.put(id + ":" + attribute, value);
        timestamps.put(id + ":" + attribute, timestamp);
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(Class<T> type, java.util.function.BiFunction<String, Object[], Object> answer, String label) {
        return (T) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{type}, (p, m, args) -> {
            switch (m.getName()) {
                case "equals":
                    return p == args[0];
                case "hashCode":
                    return System.identityHashCode(p);
                case "toString":
                    return label;
                default:
                    return answer.apply(m.getName(), args);
            }
        });
    }

    private JEVisClass jevisClass(String name) {
        if (name == null) return null;
        return proxy(JEVisClass.class, (method, args) -> {
            switch (method) {
                case "getName":
                    return name;
                case "getInheritance":
                    return jevisClass(inherits.get(name));
                default:
                    throw new UnsupportedOperationException(method);
            }
        }, name);
    }

    private JEVisSample sample(String key) {
        return proxy(JEVisSample.class, (method, args) -> {
            switch (method) {
                case "getValueAsString":
                    return values.get(key);
                case "getTimestamp":
                    return timestamps.get(key);
                default:
                    throw new UnsupportedOperationException(method);
            }
        }, key);
    }

    private JEVisObject object(long id) {
        if (!names.containsKey(id)) return null;
        return objects.computeIfAbsent(id, i -> proxy(JEVisObject.class, (method, args) -> {
            switch (method) {
                case "getID":
                    return id;
                case "getName":
                    return names.get(id);
                case "getJEVisClass":
                    return jevisClass(classes.get(id));
                case "getJEVisClassName":
                    return classes.get(id);
                case "getChildren": {
                    List<JEVisObject> list = new ArrayList<>();
                    for (Long child : children.getOrDefault(id, Collections.emptyList())) list.add(object(child));
                    return list;
                }
                case "getAttribute": {
                    String attribute = (String) args[0];
                    if (!attributes(classes.get(id)).contains(attribute)) return null;
                    String key = id + ":" + attribute;
                    return proxy(JEVisAttribute.class, (m, a) -> {
                        switch (m) {
                            case "getLatestSample":
                                return values.containsKey(key) ? sample(key) : null;
                            case "hasSample":
                                return values.containsKey(key);
                            default:
                                throw new UnsupportedOperationException(m);
                        }
                    }, key);
                }
                default:
                    throw new UnsupportedOperationException(method);
            }
        }, names.get(id)));
    }

    static final long ORG = 1, SOURCE = 10, DIR = 11, OPC = 12, OPC_STATUS = 13, DWD = 14, ECP = 15, FTP = 16, PARSER = 17,
            CSV_FRESH = 18, CSV_STALE = 19, INVOICE = 20, INVOICE_PARSER = 21, NEVER = 22, MULTI = 23, ASYNC = 24, NESTED = 25,
            NESTED_CHANNEL = 26, MSCONS = 27, SQL = 28, DISABLED = 29, DISABLED_CHANNEL = 30, EMPTY = 31;
    static final long R_QUARTER = 100, R_STALE = 101, R_DAY = 102, R_FORECAST = 103, R_ASYNC = 104, R_MONTH = 105;

    @Before
    public void setUp() {
        now = DateTime.now();
        cls("Organization", null);
        cls("Data Directory", null);
        cls("Data Source", null, "Enabled", "Latest reported", "Last Run");
        cls("Data Server", "Data Source");
        cls("OPC UA Server", "Data Server");
        cls("Channel Directory", null);
        cls("Channel", null, "Last Readout");
        cls("OPC UA Channel", "Channel", "Target ID");
        cls("DWD Channel", "Channel", "Target");
        cls("ECP Channel", "Channel", "Target");
        cls("SQL Request", "Channel", "Target");
        cls("FTP Channel", "Channel");
        cls("CSV Parser", null);
        cls("CSV Data Point", null, "Target");
        cls("MSCONS Data Point", null, "Target");
        cls("E-Invoice Parser", null, "Target Directory");
        cls("Data", null, "Value", "Period");

        add(ORG, "Musterwerk", "Organization", null);
        add(SOURCE, "Mischbetrieb", "OPC UA Server", ORG);
        add(DIR, "Kanäle", "Channel Directory", SOURCE);
        add(OPC, "OPC Zähler", "OPC UA Channel", DIR);
        add(OPC_STATUS, "OPC nur Status", "OPC UA Channel", DIR);
        add(DWD, "DWD Tageswerte", "DWD Channel", DIR);
        add(ECP, "Prognose", "ECP Channel", DIR);
        add(SQL, "SQL Abfrage", "SQL Request", DIR);
        add(FTP, "FTP Tagesdatei", "FTP Channel", DIR);
        add(PARSER, "CSV", "CSV Parser", FTP);
        add(CSV_FRESH, "Spalte frisch", "CSV Data Point", PARSER);
        add(CSV_STALE, "Spalte alt", "CSV Data Point", PARSER);
        add(MSCONS, "MSCONS Monat", "MSCONS Data Point", PARSER);
        add(INVOICE, "Rechnungen", "FTP Channel", DIR);
        add(INVOICE_PARSER, "E-Rechnung", "E-Invoice Parser", INVOICE);
        add(NEVER, "Neu", "OPC UA Channel", DIR);
        add(MULTI, "Mehrere Reihen", "OPC UA Channel", DIR);
        add(ASYNC, "Ereignisse", "OPC UA Channel", DIR);
        add(EMPTY, "Ohne Ziel", "OPC UA Channel", DIR);
        add(NESTED, "Unterquelle", "OPC UA Server", DIR);
        add(NESTED_CHANNEL, "Unterkanal", "OPC UA Channel", NESTED);
        add(DISABLED, "Abgeschaltet", "OPC UA Server", ORG);
        add(DISABLED_CHANNEL, "Alter Kanal", "OPC UA Channel", DISABLED);
        for (long r : new long[]{R_QUARTER, R_STALE, R_DAY, R_FORECAST, R_ASYNC, R_MONTH}) add(r, "Reihe " + r, "Data", ORG);

        set(SOURCE, "Enabled", "true");
        set(NESTED, "Enabled", "true");
        set(DISABLED, "Enabled", "false");
        set(R_QUARTER, "Period", "PT15M");
        set(R_QUARTER, "Value", "1", now.minusMinutes(30));
        set(R_STALE, "Period", "PT15M");
        set(R_STALE, "Value", "1", now.minusDays(3));
        set(R_DAY, "Period", "P1D");
        set(R_DAY, "Value", "1", now.minusHours(40));
        set(R_FORECAST, "Period", "PT15M");
        set(R_FORECAST, "Value", "1", now.plusDays(2));
        set(R_ASYNC, "Period", "PT0S");
        set(R_ASYNC, "Value", "1", now.minusDays(20));
        set(R_MONTH, "Period", "P1M");
        set(R_MONTH, "Value", "1", now.minusMonths(1).withDayOfMonth(1).withTimeAtStartOfDay());

        set(OPC, "Target ID", R_QUARTER + ":Value");
        set(OPC, "Last Readout", now.minusHours(1).toString());
        set(OPC_STATUS, "Target ID", String.valueOf(R_STALE));
        set(OPC_STATUS, "Last Readout", now.minusMinutes(10).toString());
        set(DWD, "Target", String.valueOf(R_DAY));
        set(DWD, "Last Readout", now.minusHours(40).toString());
        set(ECP, "Target", String.valueOf(R_FORECAST));
        set(ECP, "Last Readout", now.plusDays(2).toString());
        set(SQL, "Target", String.valueOf(R_STALE));
        set(SQL, "Last Readout", now.minusDays(3).toString());
        set(FTP, "Last Readout", now.minusHours(2).toString());
        set(CSV_FRESH, "Target", String.valueOf(R_QUARTER));
        set(CSV_STALE, "Target", R_STALE + ":Value");
        set(MSCONS, "Target", String.valueOf(R_MONTH));
        set(INVOICE, "Last Readout", now.minusDays(25).toString());
        set(NEVER, "Target ID", String.valueOf(R_QUARTER));
        set(MULTI, "Target ID", R_QUARTER + ":Value;" + R_STALE + ":Value");
        set(MULTI, "Last Readout", now.minusHours(1).toString());
        set(ASYNC, "Target ID", String.valueOf(R_ASYNC));
        set(ASYNC, "Last Readout", now.minusHours(2).toString());
        set(EMPTY, "Target ID", "");
        set(EMPTY, "Last Readout", now.minusDays(10).toString());
        set(NESTED_CHANNEL, "Target ID", String.valueOf(R_QUARTER));
        set(NESTED_CHANNEL, "Last Readout", now.minusDays(2).toString("yyyy-MM-dd HH:mm:ss"));
        set(DISABLED_CHANNEL, "Target ID", String.valueOf(R_STALE));

        ds = proxy(JEVisDataSource.class, (method, args) -> {
            if ("getObject".equals(method)) return object((Long) args[0]);
            throw new UnsupportedOperationException(method);
        }, "ds");
    }

    private Map<String, String> scan(Long serviceHours) {
        Map<String, String> result = new TreeMap<>();
        for (ReadoutScan.Entry e : new ReadoutScan(ds, serviceHours, now).scan(object(ORG))) {
            result.put(e.targetObject.getName(), e.reason.name());
        }
        return result;
    }

    @Test
    public void everyKindOfDriver() {
        Map<String, String> expected = new TreeMap<>();
        /* OPC UA / Loytec / Revolution Pi: status values only, the row stopped */
        expected.put("OPC nur Status", "ROW_LATE");
        /* SQL request: nothing read for three days */
        expected.put("SQL Abfrage", "READOUT_LATE");
        /* FTP/sFTP/HTTP/e-mail/folder: one column of the file stopped */
        expected.put("Spalte alt", "ROW_LATE");
        /* new channel, never read */
        expected.put("Neu", "NO_READOUT");
        /* several rows in one target, one stopped */
        expected.put("Mehrere Reihen", "ROW_LATE");
        /* the nested source on its own, old JEVis time format */
        expected.put("Unterkanal", "READOUT_LATE");
        /* not listed: OPC Zähler (fresh), DWD daily values (40 h, grace of two days), EC-Predictor (future), CSV column
           fresh, MSCONS monthly value of last month, asynchronous row with a fresh readout, channel without target,
           e-invoice channel without target objects, the disabled source */
        assertEquals(expected, scan(24L));
    }

    @Test
    public void limitsOfSourceAndService() {
        /* without own value: the service value; a long one lets the SQL request pass */
        assertFalse(scan(96L).containsKey("SQL Abfrage"));
        /* without service value: 24 h */
        assertTrue(scan(null).containsKey("SQL Abfrage"));
        /* an own value on the source wins over the service */
        set(SOURCE, "Latest reported", "96");
        assertFalse(scan(24L).containsKey("SQL Abfrage"));
        /* 0 switches the check off for the source (the nested source keeps the service value) */
        set(SOURCE, "Latest reported", "0");
        assertEquals(Collections.singleton("Unterkanal"), scan(24L).keySet());
    }

    @Test
    public void checkedRowsAndLastTimestamp() {
        ReadoutScan scan = new ReadoutScan(ds, 24L, now);
        List<ReadoutScan.Entry> entries = scan.scan(object(ORG));
        Set<Long> rows = new HashSet<>();
        for (JEVisObject row : scan.getCheckedRows()) rows.add(row.getID());
        assertTrue("all rows of enabled sources, also the second row of a multi-row target",
                rows.containsAll(Arrays.asList(R_QUARTER, R_STALE, R_DAY, R_FORECAST, R_ASYNC, R_MONTH)));
        for (ReadoutScan.Entry e : entries) {
            if (e.targetObject.getID() == NEVER) assertNull("never read", e.lastTimestamp);
            if (e.targetObject.getID() == MULTI) {
                assertEquals("the newest value of the late row", now.minusDays(3).getMillis(), e.lastTimestamp.getMillis());
                assertEquals(2, e.rows.size());
            }
        }
    }
}
