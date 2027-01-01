/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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

import org.junit.Test;

import java.util.Map;

import static org.jevis.rest.web.FakeEditStore.obj;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Design system 4.1: modules shown by right, not by count. */
public class WebModuleAccessTest {

    private static FakeEditStore store() {
        return new FakeEditStore().add(
                obj(1, "Demo", "Organization", 0),
                obj(10, "Musterwerk", "Building", 1),
                obj(11, "Termine", "Appointment Directory", 10),
                obj(12, "Berichte", "Report Directory", 10),
                obj(13, "Alarme", "Alarm Directory", 10),
                obj(14, "Rechnungen", "Energy Invoices Directory", 10),
                obj(15, "Lieferanten", "Energy Supply Directory", 10));
    }

    @Test
    public void readingAFolderIsEnoughOnlyWhereTheWebCannotCreate() throws Exception {
        Map<String, Object> access = WebModuleAccess.moduleAccess(store());
        /* appointments: readable folder; reports/alarms/invoices/contracts/certificates need the create right */
        assertEquals(Map.of("appointments", true), access);
    }

    @Test
    public void createRightsOpenTheModules() throws Exception {
        FakeEditStore store = store();
        store.create.add(12L);
        store.create.add(13L);
        store.create.add(14L);
        store.create.add(15L);
        store.create.add(10L);
        Map<String, Object> access = WebModuleAccess.moduleAccess(store);
        for (String key : new String[]{"appointments", "reports", "alarms", "invoices", "contracts", "certificates"}) {
            assertTrue(key, Boolean.TRUE.equals(access.get(key)));
        }
        assertEquals(null, access.get("maintenance"));
        assertEquals(null, access.get("meters"));
    }
}
