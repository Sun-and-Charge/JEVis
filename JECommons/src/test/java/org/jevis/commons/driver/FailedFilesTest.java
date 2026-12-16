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
import org.jevis.api.JEVisFile;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.joda.time.DateTime;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.jevis.commons.driver.DriverObjectsTest.proxy;
import static org.junit.Assert.*;

/** Files with parser errors: kept at the channel, then deleted from the source; temporary errors keep them there. */
public class FailedFilesTest {

    private static final DateTime NOW = new DateTime(2026, 12, 16, 10, 0);

    /** stored samples of "Failed Files": time stamp -> [file name, note] */
    private final TreeMap<DateTime, String[]> stored = new TreeMap<>();
    private final List<DateTime[]> deletes = new ArrayList<>();
    private boolean hasAttribute = true;

    private JEVisObject channel() {
        JEVisAttribute attribute = proxy(JEVisAttribute.class, "Failed Files", (m, a) -> {
            switch (m) {
                case "hasSample":
                    return !stored.isEmpty();
                case "getTimestampOfFirstSample":
                    return stored.isEmpty() ? null : stored.firstKey();
                case "getSamples": {
                    List<JEVisSample> list = new ArrayList<>();
                    for (Map.Entry<DateTime, String[]> e : stored.subMap((DateTime) a[0], true, (DateTime) a[1], true).entrySet()) {
                        list.add(proxy(JEVisSample.class, "sample", (m2, a2) -> {
                            if ("getNote".equals(m2)) return e.getValue()[1];
                            throw new UnsupportedOperationException(m2);
                        }));
                    }
                    return list;
                }
                case "buildSample": {
                    DateTime ts = (DateTime) a[0];
                    JEVisFile file = (JEVisFile) a[1];
                    String note = (String) a[2];
                    return proxy(JEVisSample.class, "new", (m2, a2) -> {
                        if ("commit".equals(m2)) {
                            stored.put(ts, new String[]{file.getFilename(), note});
                            return null;
                        }
                        throw new UnsupportedOperationException(m2);
                    });
                }
                case "deleteSamplesBetween": {
                    deletes.add(new DateTime[]{(DateTime) a[0], (DateTime) a[1]});
                    stored.headMap((DateTime) a[1], true).clear();
                    return true;
                }
                default:
                    throw new UnsupportedOperationException(m);
            }
        });
        return proxy(JEVisObject.class, "channel", (m, a) -> {
            switch (m) {
                case "getAttribute":
                    return hasAttribute && FailedFiles.ATTRIBUTE.equals(a[0]) ? attribute : null;
                case "getID":
                    return 7L;
                case "getName":
                    return "Tagesdatei";
                default:
                    throw new UnsupportedOperationException(m);
            }
        });
    }

    private static ParserReport errors(int n) {
        ParserReport report = new ParserReport();
        for (int i = 1; i <= n; i++) report.addError(new LineError(i + 1, 7, new NumberFormatException("For input string: \"n/a\""), "Wert nicht lesbar"));
        return report;
    }

    private static List<FailedFiles.Input> files(String... names) {
        List<FailedFiles.Input> list = new ArrayList<>();
        for (String name : names) list.add(new FailedFiles.Input(name, ("Inhalt von " + name).getBytes(StandardCharsets.UTF_8)));
        return list;
    }

    @Test
    public void reportKeepsItsErrors() {
        ParserReport report = errors(25);
        assertEquals("addError used to drop every error", 25, report.errors().size());
        String summary = report.summary(20);
        assertTrue(summary.startsWith("Zeile 2, Spalte 7: Wert nicht lesbar (NumberFormatException: For input string: \"n/a\")"));
        assertTrue(summary.endsWith("… 5 weitere Fehler"));
        assertEquals("no line, no column", "Datei leer", ParserReport.describe(new LineError(-1, null, null, "Datei leer")));
    }

    @Test
    public void whatHappensWithTheFiles() {
        assertEquals(FailedFiles.Action.DELETE, FailedFiles.action(false, Arrays.asList(new ParserReport(), null)));
        assertEquals(FailedFiles.Action.STORE_AND_DELETE, FailedFiles.action(false, Arrays.asList(new ParserReport(), errors(1))));
        assertEquals("a parser failed: read again", FailedFiles.Action.KEEP, FailedFiles.action(true, Collections.singletonList(new ParserReport())));
        ParserReport retry = errors(1);
        retry.setRetry(true);
        assertEquals("server not reachable (e-invoice): read again", FailedFiles.Action.KEEP, FailedFiles.action(false, Collections.singletonList(retry)));
    }

    @Test
    public void filesWithErrorsAreKeptOnceThenDeleted() {
        List<ParserReport> reports = Collections.singletonList(errors(2));
        assertTrue(FailedFiles.settle(channel(), false, reports, () -> files("a.csv", "b.csv"), NOW));
        assertEquals(2, stored.size());
        String[] first = stored.firstEntry().getValue();
        assertEquals("a.csv", first[0]);
        assertTrue(first[1].startsWith("Datei: a.csv · "));
        assertTrue(first[1].contains("Teil einer Lieferung mit 2 Dateien"));
        assertTrue(first[1].contains("Zeile 2, Spalte 7: Wert nicht lesbar"));

        /* the same file again (left on the source, read again): not kept twice */
        assertTrue(FailedFiles.settle(channel(), false, reports, () -> files("a.csv"), NOW.plusHours(1)));
        assertEquals(2, stored.size());

        /* without errors nothing is kept; the files may go */
        assertTrue(FailedFiles.settle(channel(), false, Collections.singletonList(new ParserReport()), () -> {
            throw new AssertionError("files are read only when copies are needed");
        }, NOW));
        /* temporary errors: keep on the source, no copy */
        assertFalse(FailedFiles.settle(channel(), true, reports, () -> files("c.csv"), NOW));
        assertEquals(2, stored.size());
    }

    @Test
    public void withoutTheAttributeTheFilesStayOnTheSource() {
        hasAttribute = false;
        assertFalse("class files not updated: do not delete unseen", FailedFiles.settle(channel(), false,
                Collections.singletonList(errors(1)), () -> files("a.csv"), NOW));
    }

    @Test
    public void copiesOlderThan90DaysAreRemoved() {
        FailedFiles.settle(channel(), false, Collections.singletonList(errors(1)), () -> files("alt.csv"), NOW.minusDays(100));
        FailedFiles.settle(channel(), false, Collections.singletonList(errors(1)), () -> files("neu.csv"), NOW.minusDays(10));
        deletes.clear();
        FailedFiles.cleanup(channel(), NOW);
        assertEquals(1, deletes.size());
        assertEquals(NOW.minusDays(FailedFiles.KEEP_DAYS), deletes.get(0)[1]);
        assertEquals(1, stored.size());
        assertEquals("neu.csv", stored.firstEntry().getValue()[0]);
        deletes.clear();
        FailedFiles.cleanup(channel(), NOW);
        assertTrue("nothing old left: no delete request", deletes.isEmpty());
    }

    @Test
    public void longErrorListsAreCut() {
        ParserReport report = new ParserReport();
        for (int i = 0; i < 200; i++) report.addError(new LineError(i, 1, null, "Ein sehr langer Fehlertext, der die Notiz in der Adresse des Uploads füllt"));
        String note = FailedFiles.note(files("x.csv").get(0), 1, Collections.singletonList(report));
        assertEquals(FailedFiles.MAX_NOTE, note.length());
        assertTrue(note.endsWith("…"));
    }
}
