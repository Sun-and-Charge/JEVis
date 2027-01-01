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

import org.jevis.commons.appointment.Appointment;
import org.jevis.commons.certificate.EnergyCertificate;
import org.jevis.commons.maintenance.MaintenanceEntry;
import org.jevis.commons.ws.json.JsonObject;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Design system section 4.1 ("visible by right, not by count"): the modules a user may use although they have no
 * readable entries yet, so the sidebar shows them and "Neu" is reachable in an empty module. A module counts when the
 * user can create entries in one of its folders (the same check as its create endpoint), or, for modules the web
 * app cannot create entries in (appointments, maintenance), can read its folder. Only {@code true} values are listed.
 * One pass over the readable objects per folder class; no samples are read.
 */
final class WebModuleAccess {

    private WebModuleAccess() {
    }

    static Map<String, Object> moduleAccess(WebEdit.Store store) throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        ResourceWebRegisters.Classes classes = store.classes();
        WebEdit.Rights rights = store.rights();
        Map<String, Object> access = new LinkedHashMap<>();

        put(access, "appointments", any(lookup, single(Appointment.DIRECTORY_CLASS_NAME), dir -> true));
        put(access, "maintenance", any(lookup, single(MaintenanceEntry.DIRECTORY_CLASS_NAME), dir -> true));
        put(access, "meters", any(lookup, single(ResourceWebRegisters.CLASS_MEASUREMENT_DIRECTORY),
                dir -> rights.canCreate(dir, ResourceWebRegisters.CLASS_MEASUREMENT_DIRECTORY)
                        || !ResourceWebEditRegisters.creatableMeterClasses(dir, lookup, classes, rights).isEmpty()));
        put(access, "alarms", any(lookup, withHeirs(classes, ResourceWebEditAlarms.CLASS_DIRECTORY),
                dir -> rights.canCreate(dir, ResourceWebEditAlarms.CLASS_CONFIGURATION)));
        put(access, "reports", any(lookup, withHeirs(classes, ResourceWebEditReports.CLASS_REPORT_DIRECTORY),
                dir -> rights.canCreate(dir, ResourceWebEditReports.CLASS_PERIODIC)));
        boolean contracts = any(lookup, single(ResourceWebEditConfigurations.CLASS_DIRECTORY),
                dir -> rights.canCreate(dir, ResourceWebEditConfigurations.CLASS_CONFIGURATION));
        for (Map.Entry<String, String> kind : ResourceWebEditContracts.DIRECTORIES.entrySet()) {
            if (contracts) break;
            for (String cls : ResourceWebEditContracts.CREATE_CLASSES.getOrDefault(kind.getKey(), Collections.emptyList())) {
                contracts = any(lookup, single(kind.getValue()), dir -> rights.canCreate(dir, cls));
                if (contracts) break;
            }
        }
        put(access, "contracts", contracts);
        put(access, "invoices", any(lookup, single(org.jevis.rest.invoice.InvoiceImport.CLASS_DIRECTORY),
                dir -> rights.canCreate(dir, org.jevis.rest.invoice.InvoiceImport.CLASS_INVOICE)));
        put(access, "certificates", any(lookup, withHeirs(classes, ResourceWebCertificates.CLASS_BUILDING), building -> {
            JsonObject dir = ResourceWebCertificates.directory(lookup, building);
            return dir != null ? rights.canCreate(dir, EnergyCertificate.CLASS_NAME)
                    : rights.canCreate(building, EnergyCertificate.DIRECTORY_CLASS_NAME);
        }));
        return access;
    }

    private static void put(Map<String, Object> access, String key, boolean value) {
        if (value) access.put(key, true);
    }

    private static Set<String> single(String cls) {
        return Collections.singleton(cls);
    }

    private static Set<String> withHeirs(ResourceWebRegisters.Classes classes, String cls) {
        Set<String> set = new java.util.HashSet<>(classes.withHeirs(cls));
        set.add(cls);
        return set;
    }

    private static boolean any(ResourceWebModules.Lookup lookup, Collection<String> classNames, Predicate<JsonObject> test) {
        for (JsonObject object : ResourceWebRegisters.readableOfClasses(lookup, classNames)) {
            if (!ResourceWebIso.isDeleted(object) && test.test(object)) return true;
        }
        return false;
    }
}
