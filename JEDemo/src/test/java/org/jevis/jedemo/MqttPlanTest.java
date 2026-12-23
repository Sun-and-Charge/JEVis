/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import org.jevis.mqtt.Sparkplug;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;

import static org.junit.Assert.*;

public class MqttPlanTest {

    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    static final Instant T = Instant.parse("2026-12-23T10:00:00Z");

    static final String CONFIG = "{\"host\":\"127.0.0.1\",\"port\":1883,\"user\":\"jevis-demo\",\"publications\":["
            + "{\"row\":1,\"topic\":\"demo/musterwerk/wallbox/leistung\",\"format\":\"PLAIN\",\"decimals\":2},"
            + "{\"row\":2,\"topic\":\"demo/musterwerk/heizung/pumpe\",\"format\":\"TEXT\",\"threshold\":0.5},"
            + "{\"row\":3,\"topic\":\"demo/musterwerk/raum1\",\"format\":\"JSON\"},"
            + "{\"row\":4,\"topic\":\"spBv1.0/Demo/DDATA/musterwerk/zaehler1\",\"format\":\"SPARKPLUG_B\",\"metric\":\"Zaehler/Energie\"},"
            + "{\"row\":5,\"topic\":\"spBv1.0/Demo/DDATA/musterwerk/zaehler1\",\"format\":\"SPARKPLUG_B\",\"metric\":\"Zaehler/Leistung\"},"
            + "{\"row\":6,\"topic\":\"demo/#\",\"format\":\"PLAIN\"},"
            + "{\"row\":7,\"topic\":\"demo/x\",\"format\":\"SPARKPLUG_B\",\"metric\":\"m\"}]}";

    static List<MqttPlan.Value> vals(double... v) {
        List<MqttPlan.Value> list = new ArrayList<>();
        for (int i = 0; i < v.length; i++) list.add(new MqttPlan.Value(T.plusSeconds(900L * i), v[i]));
        return list;
    }

    @Test
    public void configLeavesOutBrokenEntries() {
        List<String> problems = new ArrayList<>();
        MqttPlan.Config c = MqttPlan.parse(CONFIG, problems);
        assertEquals(5, c.publications.size());
        assertEquals(2, problems.size());
        assertTrue(problems.get(0).contains("wildcards"));
        assertTrue(problems.get(1).contains("Sparkplug"));
        assertNull(MqttPlan.parse("", problems));
        assertNull(MqttPlan.parse("{kaputt", problems));
    }

    @Test
    public void messagesPerFormat() throws Exception {
        MqttPlan.Config c = MqttPlan.parse(CONFIG, new ArrayList<>());
        Map<Long, List<MqttPlan.Value>> values = new HashMap<>();
        values.put(1L, vals(3.14159, 2.71828));
        values.put(2L, vals(0.0, 1.0));
        values.put(3L, vals(20.5, 20.75));
        values.put(4L, vals(1000.0, 1001.5));
        values.put(5L, vals(6.0, 6.5));
        int[] seq = {255};
        List<MqttPlan.Message> m = MqttPlan.messages(c.publications, values, BERLIN, seq);
        /* plain 1, text 1, json 2, sparkplug birth + 2 data */
        assertEquals(7, m.size());
        assertEquals("2.72", new String(m.get(0).payload, StandardCharsets.UTF_8));
        assertEquals("ON", new String(m.get(1).payload, StandardCharsets.UTF_8));
        assertEquals("{\"value\":20.5,\"ts\":\"2026-12-23T11:00:00+01:00\"}", new String(m.get(2).payload, StandardCharsets.UTF_8));

        /* Sparkplug: read back with the driver's decoder; data by alias, names from the birth */
        assertEquals("spBv1.0/Demo/DBIRTH/musterwerk/zaehler1", m.get(4).topic);
        Sparkplug.Payload birth = Sparkplug.decode(m.get(4).payload);
        assertEquals(Long.valueOf(255), birth.seq);
        Map<Long, String> aliases = Sparkplug.aliases(birth);
        assertEquals("Zaehler/Energie", aliases.get(1L));
        assertEquals("Zaehler/Leistung", aliases.get(2L));
        Sparkplug.Payload first = Sparkplug.decode(m.get(5).payload);
        assertEquals(Long.valueOf(0), first.seq);
        assertEquals(T.toEpochMilli(), first.timestamp.longValue());
        assertEquals(2, first.metrics.size());
        assertNull(first.metrics.get(0).name);
        assertEquals("Zaehler/Energie", Sparkplug.name(first.metrics.get(0), aliases));
        assertEquals(1000.0, first.metrics.get(0).value);
        assertEquals(1001.5, Sparkplug.decode(m.get(6).payload).metrics.get(0).value);
        assertEquals(2, seq[0]);
    }

    @Test
    public void rowsWithoutNewValuesSendNothing() throws Exception {
        MqttPlan.Config c = MqttPlan.parse(CONFIG, new ArrayList<>());
        assertTrue(MqttPlan.messages(c.publications, new HashMap<>(), BERLIN, new int[]{0}).isEmpty());
    }

    @Test
    public void stateRoundTrip() {
        Map<Long, Instant> state = new TreeMap<>();
        state.put(4L, T);
        assertEquals(state, MqttPlan.parseState(MqttPlan.formatState(state)));
        assertTrue(MqttPlan.parseState("kaputt").isEmpty());
    }
}
