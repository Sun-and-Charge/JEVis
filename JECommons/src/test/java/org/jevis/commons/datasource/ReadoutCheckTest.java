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
package org.jevis.commons.datasource;

import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class ReadoutCheckTest {

    private static final DateTime NOW = new DateTime(2026, 12, 16, 10, 0, DateTimeZone.forID("Europe/Berlin"));

    private static ReadoutCheck.Row row(DateTime newest, String period) {
        return new ReadoutCheck.Row(1, "Value", newest, ReadoutCheck.period(period));
    }

    @Test
    public void limitFromSourceElseServiceElseDefault() {
        assertEquals(Long.valueOf(6), ReadoutCheck.limitHours(6L, 48L));
        assertEquals("no own value: the JEStatus service", Long.valueOf(48), ReadoutCheck.limitHours(null, 48L));
        assertEquals("neither: 24 h", Long.valueOf(24), ReadoutCheck.limitHours(null, null));
        assertNull("0 on the source switches the check off", ReadoutCheck.limitHours(0L, 48L));
        assertNull(ReadoutCheck.limitHours(null, 0L));
        assertEquals(Long.valueOf(24), ReadoutCheck.hours("24.0"));
        assertNull(ReadoutCheck.hours(" "));
    }

    @Test
    public void periodsAndTimes() {
        assertEquals(Period.minutes(15), ReadoutCheck.period("PT15M"));
        assertEquals(Period.months(1), ReadoutCheck.period("P1M"));
        assertNull("zero = asynchronous", ReadoutCheck.period("PT0S"));
        assertNull(ReadoutCheck.period("P0D"));
        assertNull(ReadoutCheck.period(null));
        assertNull(ReadoutCheck.period("weekly"));
        assertEquals(NOW.getMillis(), ReadoutCheck.time(NOW.toString()).getMillis());
        assertNotNull("the old JEVis format", ReadoutCheck.time("2026-12-16 09:00:00"));
        assertNull(ReadoutCheck.time("gestern"));
    }

    @Test
    public void readoutMissingOrOlderThanTheLimit() {
        List<ReadoutCheck.Row> rows = Collections.singletonList(row(NOW.minusMinutes(15), "PT15M"));
        assertEquals(ReadoutCheck.Reason.NO_READOUT, ReadoutCheck.overdue(24L, true, null, rows, NOW));
        assertEquals(ReadoutCheck.Reason.READOUT_LATE, ReadoutCheck.overdue(24L, true, NOW.minusHours(25), rows, NOW));
        assertNull(ReadoutCheck.overdue(24L, true, NOW.minusHours(23), rows, NOW));
        /* the drivers write the time of the newest value: a daily channel read this morning has data of yesterday */
        List<ReadoutCheck.Row> daily = Collections.singletonList(row(NOW.minusHours(34), "P1D"));
        assertNull(ReadoutCheck.overdue(24L, true, NOW.minusHours(34), daily, NOW));
        assertNull(ReadoutCheck.overdue(24L, true, NOW.minusHours(71), daily, NOW));
        assertEquals(ReadoutCheck.Reason.READOUT_LATE, ReadoutCheck.overdue(24L, true, NOW.minusHours(73), daily, NOW));
        /* asynchronous rows: the limit only */
        assertEquals(ReadoutCheck.Reason.READOUT_LATE,
                ReadoutCheck.overdue(24L, true, NOW.minusHours(25), Collections.singletonList(row(NOW.minusHours(25), null)), NOW));
        assertNull("limit off", ReadoutCheck.overdue(null, true, null, rows, NOW));
        assertNull("no rows: not checked (e-invoice parser)", ReadoutCheck.overdue(24L, true, null, Collections.emptyList(), NOW));
        assertNull("no channel: only the rows count", ReadoutCheck.overdue(24L, false, null, rows, NOW));
    }

    @Test
    public void rowLateAfterLimitPlusTwoPeriods() {
        DateTime fresh = NOW.minusHours(1);
        /* 15-minute row stops while "Last Readout" goes on (status values only, another row of the channel) */
        assertEquals(ReadoutCheck.Reason.ROW_LATE,
                ReadoutCheck.overdue(24L, true, fresh, Collections.singletonList(row(NOW.minusHours(25), "PT15M")), NOW));
        assertNull(ReadoutCheck.overdue(24L, true, fresh, Collections.singletonList(row(NOW.minusHours(24), "PT15M")), NOW));
        /* daily row with data of the day before, stamped at its start and delivered late (DWD, MSCONS, mailed
           reports): 71 h old is fine, 73 h is not */
        assertNull(ReadoutCheck.overdue(24L, true, fresh, Collections.singletonList(row(NOW.minusHours(71), "P1D")), NOW));
        assertEquals(ReadoutCheck.Reason.ROW_LATE,
                ReadoutCheck.overdue(24L, true, fresh, Collections.singletonList(row(NOW.minusHours(73), "P1D")), NOW));
        /* monthly row: November stamped 1 Nov is fine in mid-December, October is not */
        assertNull(ReadoutCheck.overdue(24L, true, fresh, Collections.singletonList(row(new DateTime(2026, 11, 1, 0, 0), "P1M")), NOW));
        assertEquals(ReadoutCheck.Reason.ROW_LATE,
                ReadoutCheck.overdue(24L, true, fresh, Collections.singletonList(row(new DateTime(2026, 10, 1, 0, 0), "P1M")), NOW));
        /* asynchronous rows and rows without values only by "Last Readout" */
        assertNull(ReadoutCheck.overdue(24L, true, fresh, Collections.singletonList(row(NOW.minusDays(30), null)), NOW));
        assertNull(ReadoutCheck.overdue(24L, true, fresh, Collections.singletonList(row(null, "PT15M")), NOW));
        /* forecasts in the future */
        assertNull(ReadoutCheck.overdue(24L, true, fresh, Collections.singletonList(row(NOW.plusDays(2), "PT15M")), NOW));
        /* one late row of several is enough */
        assertEquals(ReadoutCheck.Reason.ROW_LATE, ReadoutCheck.overdue(24L, true, fresh,
                Arrays.asList(row(NOW.minusMinutes(15), "PT15M"), row(NOW.minusDays(3), "PT15M")), NOW));
    }

    @Test
    public void targetValues() {
        List<ReadoutCheck.Target> targets = ReadoutCheck.targets("30:Value; 31 ;32:Counter");
        assertEquals(3, targets.size());
        assertEquals("Value", targets.get(1).attributeOrValue());
        assertEquals("Counter", targets.get(2).attribute);
        assertTrue(ReadoutCheck.targets("").isEmpty());
        assertTrue(ReadoutCheck.targets(null).isEmpty());
        assertNull(ReadoutCheck.targets("Zähler A"));
    }

    /** a node of the test tree: id, name, kind (source, channel, other) and target attribute */
    private static final class Node {
        final long id;
        final String name;
        final String kind;
        final String target;
        final List<Node> children = new ArrayList<>();

        Node(long id, String name, String kind, String target) {
            this.id = id;
            this.name = name;
            this.kind = kind;
            this.target = target;
        }

        Node add(Node child) {
            children.add(child);
            return child;
        }
    }

    private static final ReadoutCheck.Tree<Node> TREE = new ReadoutCheck.Tree<Node>() {
        @Override
        public long id(Node object) {
            return object.id;
        }

        @Override
        public List<Node> children(Node object) {
            return object.children;
        }

        @Override
        public boolean isDataSource(Node object) {
            return "source".equals(object.kind);
        }

        @Override
        public boolean isChannel(Node object) {
            return "channel".equals(object.kind);
        }

        @Override
        public String targetAttribute(Node object) {
            return object.target;
        }
    };

    @Test
    public void targetObjectsWithTheirNearestChannel() {
        Node source = new Node(1, "FTP", "source", null);
        Node dir = source.add(new Node(2, "Kanäle", "other", null));
        Node ftp = dir.add(new Node(3, "Tagesdatei", "channel", null));
        Node parser = ftp.add(new Node(4, "CSV Parser", "other", null));
        Node points = parser.add(new Node(5, "Datenpunkte", "other", null));
        points.add(new Node(6, "Spalte 2", "other", "Target"));
        Node opc = dir.add(new Node(7, "Zähler", "channel", "Target ID"));
        dir.add(new Node(8, "Rechnungen", "channel", null));
        Node nested = dir.add(new Node(9, "Unterquelle", "source", null));
        nested.add(new Node(10, "Fremd", "channel", "Target ID"));
        dir.add(opc);

        List<ReadoutCheck.Found<Node>> found = ReadoutCheck.targetObjects(TREE, source, n -> n.name);
        assertEquals("data point, channel; e-invoice channel and the nested source left out; no doubles", 2, found.size());
        assertEquals(6, found.get(0).object.id);
        assertSame(ftp, found.get(0).channel);
        assertEquals(Arrays.asList("Kanäle", "Tagesdatei", "CSV Parser", "Datenpunkte"), found.get(0).path);
        assertSame(opc, found.get(1).object);
        assertSame("a channel with its own target is its own channel", opc, found.get(1).channel);

        Map<Long, Integer> count = new HashMap<>();
        for (ReadoutCheck.Found<Node> f : ReadoutCheck.targetObjects(TREE, nested, n -> n.name)) count.merge(f.object.id, 1, Integer::sum);
        assertEquals(Collections.singletonMap(10L, 1), count);
    }
}
