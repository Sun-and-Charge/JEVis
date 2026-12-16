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
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.joda.time.DateTime;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.*;

import static org.junit.Assert.*;

/** The status mail lists the files a parser could not read in the last 7 days, newest first, with the first error. */
public class FailedFilesTableTest {

    private static final DateTime NOW = new DateTime(2026, 12, 16, 8, 0);

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Map<String, Object> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class[]{type}, (p, m, a) -> {
            if (answers.containsKey(m.getName())) {
                Object answer = answers.get(m.getName());
                return answer instanceof java.util.function.Function ? ((java.util.function.Function<Object[], Object>) answer).apply(a) : answer;
            }
            if ("toString".equals(m.getName())) return type.getSimpleName();
            throw new UnsupportedOperationException(m.getName());
        });
    }

    private static JEVisSample sample(DateTime ts, String file, String note) {
        Map<String, Object> m = new HashMap<>();
        m.put("getTimestamp", ts);
        m.put("getValueAsString", file);
        m.put("getNote", note);
        return proxy(JEVisSample.class, m);
    }

    private static JEVisObject channel(long id, List<JEVisSample> samples) {
        Map<String, Object> attr = new HashMap<>();
        attr.put("hasSample", !samples.isEmpty());
        attr.put("getSamples", (java.util.function.Function<Object[], Object>) a -> {
            List<JEVisSample> in = new ArrayList<>();
            for (JEVisSample s : samples) {
                try {
                    DateTime ts = s.getTimestamp();
                    if (!ts.isBefore((DateTime) a[0]) && !ts.isAfter((DateTime) a[1])) in.add(s);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            return in;
        });
        JEVisAttribute attribute = proxy(JEVisAttribute.class, attr);
        Map<String, Object> obj = new HashMap<>();
        obj.put("getAttribute", (java.util.function.Function<Object[], Object>) a -> "Failed Files".equals(a[0]) ? attribute : null);
        obj.put("getID", id);
        obj.put("getName", "Kanal " + id);
        return proxy(JEVisObject.class, obj);
    }

    @Test
    public void lastSevenDaysNewestFirstWithTheFirstError() {
        JEVisObject a = channel(1, Arrays.asList(
                sample(NOW.minusDays(10), "alt.csv", "Datei: alt.csv · 1 Bytes · a\nZeile 2: Datum/Zeit nicht lesbar"),
                sample(NOW.minusDays(2), "tag-1.csv", "Datei: tag-1.csv · 10 Bytes · b\nTeil einer Lieferung mit 2 Dateien; die Fehler gelten für die Lieferung.\nZeile 3, Spalte 7: Wert nicht lesbar")));
        JEVisObject b = channel(2, Collections.singletonList(sample(NOW.minusHours(3), "tag-2.csv", null)));
        JEVisObject none = channel(3, Collections.emptyList());

        List<FailedFilesTable.Line> lines = FailedFilesTable.collect(Arrays.asList(a, b, none), NOW);
        assertEquals(2, lines.size());
        assertEquals("tag-2.csv", lines.get(0).file);
        assertEquals("", lines.get(0).firstError);
        assertEquals("tag-1.csv", lines.get(1).file);
        assertEquals("Zeile 3, Spalte 7: Wert nicht lesbar", lines.get(1).firstError);
    }

    @Test
    public void textsAreEscaped() {
        assertEquals("Wert &lt;leer&gt; &amp; &quot;x&quot;", FailedFilesTable.escape("Wert <leer> & \"x\""));
        assertEquals("", FailedFilesTable.escape(null));
    }
}
