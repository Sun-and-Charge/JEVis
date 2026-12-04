/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEAlarm.
 * <p>
 * JEAlarm is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEAlarm is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEAlarm. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEAlarm is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jealarm;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Push of alarm mails (R10, docs/PUSH.md). */
class AlarmPushTest {

    private static JEVisObject notification(String users, String groups) throws Exception {
        JEVisObject notification = mock(JEVisObject.class);
        attribute(notification, "Recipient Users", users);
        attribute(notification, "Recipient Groups", groups);
        return notification;
    }

    private static void attribute(JEVisObject object, String name, String value) throws Exception {
        if (value == null) return;
        JEVisAttribute attribute = mock(JEVisAttribute.class);
        JEVisSample sample = mock(JEVisSample.class);
        when(sample.getValueAsString()).thenReturn(value);
        when(attribute.hasSample()).thenReturn(true);
        when(attribute.getLatestSample()).thenReturn(sample);
        when(object.getAttribute(name)).thenReturn(attribute);
    }

    @Test
    void recipientsAreTheUsersAndGroupsOfTheNotification() throws Exception {
        assertEquals(Arrays.asList(41L, 42L, 44L), AlarmPush.recipients(notification("41;42", "44, 41")));
        assertEquals(Collections.emptyList(), AlarmPush.recipients(notification(null, null)));
    }

    @Test
    void sendsTheKindToTheRecipients() throws Exception {
        JEVisDataSourceWS ds = mock(JEVisDataSourceWS.class);
        when(ds.postJson(eq("web/push/send"), any())).thenReturn(new ObjectMapper().readTree("{\"sent\":2}"));
        int sent = AlarmPush.push(ds, notification("41", "44"), "ALARM", 23684L, Collections.singletonMap("count", "3"));
        assertEquals(2, sent);
        verify(ds).postJson(eq("web/push/send"), argThat(body -> {
            Map<?, ?> map = (Map<?, ?>) body;
            return map.get("to").equals(Arrays.asList(41L, 44L)) && "ALARM".equals(map.get("kind"))
                    && Long.valueOf(23684L).equals(map.get("id"));
        }));
    }

    @Test
    void noRecipientsNoOtherDataSourceAndFailuresSendNothing() throws Exception {
        JEVisDataSourceWS ds = mock(JEVisDataSourceWS.class);
        assertEquals(0, AlarmPush.push(ds, notification(null, null), "ALARM", 1L, Collections.emptyMap()));
        verify(ds, never()).postJson(any(), any());

        assertEquals(0, AlarmPush.push(mock(JEVisDataSource.class), notification("41", null), "ALARM", 1L, Collections.emptyMap()));

        when(ds.postJson(any(), any())).thenThrow(new JEVisException("[503] no table", 503));
        assertEquals(0, AlarmPush.push(ds, notification("41", null), "OUTAGE", 1L, Collections.emptyMap()));
    }
}
