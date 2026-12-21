/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.web;

import org.jevis.commons.ws.json.JsonObject;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/**
 * Who may send push messages: Sys Admins and the users of the JENotifier/JEAlarm service objects.
 */
public class ResourceWebPushTest {

    private static JsonObject object(long id, String cls) {
        JsonObject o = new JsonObject();
        o.setId(id);
        o.setJevisClass(cls);
        return o;
    }

    private static final JsonObject NOTIFIER = object(1, "JENotifier");
    private static final JsonObject ALARM = object(2, "JEAlarm");
    private static final JsonObject DEMO = object(3, "JEDemo");
    private static final JsonObject FOLDER = object(4, "Directory");

    @Test
    public void sysAdminMaySend() {
        assertTrue(ResourceWebPush.maySend(true, Collections.emptyList(), o -> false));
    }

    @Test
    public void writerOfTheNotifierOrAlarmServiceMaySend() {
        List<JsonObject> all = Arrays.asList(FOLDER, NOTIFIER, ALARM, DEMO);
        assertTrue(ResourceWebPush.maySend(false, all, o -> o == NOTIFIER));
        assertTrue(ResourceWebPush.maySend(false, all, o -> o == ALARM));
    }

    @Test
    public void readersAndOtherServicesMayNot() {
        List<JsonObject> all = Arrays.asList(FOLDER, NOTIFIER, ALARM, DEMO);
        assertFalse(ResourceWebPush.maySend(false, all, o -> false));
        assertFalse("write right on another service or a folder is not enough",
                ResourceWebPush.maySend(false, all, o -> o == DEMO || o == FOLDER));
    }

    @Test
    public void serviceObjectInTheRecycleBinDoesNotCount() {
        JsonObject deleted = object(5, "JENotifier");
        deleted.setDeleteTS("2026-12-21T10:00:00Z");
        assertFalse(ResourceWebPush.maySend(false, Collections.singletonList(deleted), o -> true));
    }
}
