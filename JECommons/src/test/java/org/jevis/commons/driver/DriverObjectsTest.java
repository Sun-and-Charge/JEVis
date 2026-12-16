/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.driver;

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.api.JEVisType;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;

import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.function.BiFunction;

import static org.junit.Assert.*;

/** Driver helpers and the "Last Readout" of drivers with status values (OPC UA, Loytec). */
public class DriverObjectsTest {

    @SuppressWarnings("unchecked")
    static <T> T proxy(Class<T> type, String label, BiFunction<String, Object[], Object> answer) {
        return (T) Proxy.newProxyInstance(DriverObjectsTest.class.getClassLoader(), new Class[]{type}, (p, m, args) -> {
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

    static JEVisClass cls(String name) {
        return proxy(JEVisClass.class, name, (m, a) -> {
            if ("getName".equals(m)) return name;
            throw new UnsupportedOperationException(m);
        });
    }

    /** an object whose children are listed per class name */
    static JEVisObject object(long id, Map<String, List<JEVisObject>> children) {
        return proxy(JEVisObject.class, "object " + id, (m, a) -> {
            switch (m) {
                case "getID":
                    return id;
                case "getChildren":
                    try {
                        return new ArrayList<>(children.getOrDefault(((JEVisClass) a[0]).getName(), Collections.emptyList()));
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                default:
                    throw new UnsupportedOperationException(m);
            }
        });
    }

    @Test
    public void channelsOfAllDirectories() throws Exception {
        JEVisObject a = object(3, Collections.emptyMap());
        JEVisObject b = object(4, Collections.emptyMap());
        JEVisObject c = object(5, Collections.emptyMap());
        JEVisObject first = object(1, Collections.singletonMap("EMail Channel", Arrays.asList(a, b)));
        JEVisObject second = object(2, Collections.singletonMap("EMail Channel", Arrays.asList(c, a)));
        JEVisObject server = object(0, Collections.singletonMap("EMail Channel Directory", Arrays.asList(first, second)));
        List<JEVisObject> channels = DriverObjects.channelsInDirectories(server, cls("EMail Channel Directory"), cls("EMail Channel"));
        assertEquals("the second directory too, each channel once", Arrays.asList(a, b, c), channels);
        assertTrue(DriverObjects.channelsInDirectories(object(9, Collections.emptyMap()), cls("EMail Channel Directory"), cls("EMail Channel")).isEmpty());
    }

    static Parser parser(ParserReport report) {
        return new Parser() {
            @Override
            public void initialize(JEVisObject parserObject) {
            }

            @Override
            public void parse(List<InputStream> input, DateTimeZone timezone) {
            }

            @Override
            public List<Result> getResult() {
                return Collections.emptyList();
            }

            @Override
            public ParserReport getReport() {
                return report;
            }
        };
    }

    @Test
    public void parserWithoutReportHasNoErrors() {
        assertFalse("MSCONS used to return no report and the drivers failed after the import", DriverObjects.hasErrors(parser(null)));
        assertFalse(DriverObjects.hasErrors(parser(new ParserReport())));
        assertFalse(DriverObjects.hasErrors(null));
    }

    // ---------------------------------------------------------------- Last Readout with status values

    private final List<String> lastReadouts = new ArrayList<>();
    private final List<DateTime> statusLog = new ArrayList<>();

    private JEVisObject channel() {
        JEVisType statusType = proxy(JEVisType.class, "Status Log", (m, a) -> {
            throw new UnsupportedOperationException(m);
        });
        JEVisAttribute status = proxy(JEVisAttribute.class, "Status Log", (m, a) -> {
            if ("addSamples".equals(m)) {
                try {
                    for (Object s : (List<?>) a[0]) statusLog.add(((JEVisSample) s).getTimestamp());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return 0;
            }
            throw new UnsupportedOperationException(m);
        });
        JEVisAttribute readout = proxy(JEVisAttribute.class, "Last Readout", (m, a) -> {
            switch (m) {
                case "deleteSamplesBetween":
                    return true;
                case "buildSample": {
                    String value = String.valueOf(a[1]);
                    return proxy(JEVisSample.class, "sample", (m2, a2) -> {
                        if ("commit".equals(m2)) {
                            lastReadouts.add(value);
                            return null;
                        }
                        throw new UnsupportedOperationException(m2);
                    });
                }
                default:
                    throw new UnsupportedOperationException(m);
            }
        });
        JEVisClass channelClass = proxy(JEVisClass.class, "OPC UA Channel", (m, a) -> {
            if ("getType".equals(m)) return statusType;
            throw new UnsupportedOperationException(m);
        });
        return proxy(JEVisObject.class, "channel", (m, a) -> {
            switch (m) {
                case "getJEVisClass":
                    return channelClass;
                case "getAttribute":
                    if (a[0] == statusType) return status;
                    if ("Last Readout".equals(a[0])) return readout;
                    throw new UnsupportedOperationException("attribute " + a[0]);
                default:
                    throw new UnsupportedOperationException(m);
            }
        });
    }

    static JEVisSample status(DateTime ts) {
        return proxy(JEVisSample.class, "status " + ts, (m, a) -> {
            if ("getTimestamp".equals(m)) return ts;
            throw new UnsupportedOperationException(m);
        });
    }

    static Importer importer(DateTime answer) {
        return new Importer() {
            @Override
            public DateTime importResult(List<Result> result) {
                return answer;
            }

            @Override
            public void initialize(JEVisObject dataSource) {
            }

            @Override
            public Object getLatestDatapoint() {
                return null;
            }

            @Override
            public boolean getOverwrite() {
                return false;
            }
        };
    }

    @Test
    public void failedImportKeepsLastReadoutAlthoughStatusValuesCame() {
        DateTime t = new DateTime(2026, 12, 16, 10, 0);
        List<Result> values = Collections.singletonList(new Result("1:Value", 1.0, t.minusHours(1)));
        JEVisImporterAdapter.importResults(values, Arrays.asList(status(t.minusMinutes(5)), status(t.minusMinutes(30))), importer(null), channel());
        assertEquals("status values are logged", 2, statusLog.size());
        assertTrue("Last Readout unchanged, the values are read again", lastReadouts.isEmpty());
    }

    @Test
    public void lastReadoutIsTheNewestOfValuesAndStatus() {
        DateTime t = new DateTime(2026, 12, 16, 10, 0);
        List<Result> values = Collections.singletonList(new Result("1:Value", 1.0, t.minusHours(1)));
        /* status values not sorted: the newest counts */
        JEVisImporterAdapter.importResults(values, Arrays.asList(status(t.minusMinutes(5)), status(t.minusMinutes(30))), importer(t.minusHours(1)), channel());
        assertEquals(Collections.singletonList(t.minusMinutes(5).toString()), lastReadouts);
        lastReadouts.clear();
        /* only status values (no values in the window): Last Readout moves on to them */
        JEVisImporterAdapter.importResults(Collections.emptyList(), Collections.singletonList(status(t)), importer(null), channel());
        assertEquals(Collections.singletonList(t.toString()), lastReadouts);
    }
}
