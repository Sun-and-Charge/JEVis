/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of the JEVis Control Center.
 * <p>
 * The JEVis Control Center is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation in version 3.
 * <p>
 * The JEVis Control Center is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even
 * the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with the JEVis Control Center. If not, see
 * <http://www.gnu.org/licenses/>.
 * <p>
 * The JEVis Control Center is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.tool;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisObject;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.joda.time.DateTime;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * "Neu berechnen" deletes the derived values through the web service ({@code POST /web/admin/objects/{id}/recalculate},
 * docs/WEB-API.md "Recalculation"): the write right on the derived rows is enough there, while deleting samples
 * through the object interface needs the delete right, which site areas at "Bearbeiten" do not give. The Control
 * Center then computes as before, without deleting again.
 */
public final class ServerRecalculation {

    private static final Logger logger = LogManager.getLogger(ServerRecalculation.class);

    private ServerRecalculation() {
    }

    /**
     * Deletes the values of the derived rows of the object (Clean/Math/Forecast Data: itself and its dependents;
     * Calculation: its outputs and their dependents) from {@code from} on, all if null.
     *
     * @return true if the web service did it; false if it could not (older server, no right, error): then the caller
     * deletes locally as before
     */
    public static boolean reset(JEVisObject object, DateTime from) {
        if (object == null) return false;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", from != null ? from.toString() : null);
        try {
            if (!(object.getDataSource() instanceof JEVisDataSourceWS)) return false;
            JEVisDataSourceWS ws = (JEVisDataSourceWS) object.getDataSource();
            JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer("web/admin/objects/" + object.getID() + "/recalculate", body);
            if (answer.code != 200) {
                logger.warn("Recalculation of {}:{} through the web service answered {}", object.getName(), object.getID(), answer.code);
                return false;
            }
            int failed = answer.body != null ? answer.body.path("failed").size() : 0;
            logger.info("Recalculation of {}:{}: {} rows, {} values deleted by the web service, {} failed", object.getName(),
                    object.getID(), answer.body != null ? answer.body.path("rows").asInt() : 0,
                    answer.body != null ? answer.body.path("samples").asInt() : 0, failed);
            return true;
        } catch (Exception e) {
            logger.warn("Recalculation of {}:{} through the web service failed", object.getName(), object.getID(), e);
            return false;
        }
    }
}
