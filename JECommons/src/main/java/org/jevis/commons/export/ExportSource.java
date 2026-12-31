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
package org.jevis.commons.export;

import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.SampleHistory;
import org.joda.time.DateTime;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Data access of the export (docs/EXPORT-HANDOVER.md) with the rights of the caller: the web service implements it
 * on the database, tests in memory. Objects of the recycle bin are returned like others; the export skips them.
 */
public interface ExportSource {

    /** @return the object (readable or not), null if it does not exist */
    JsonObject object(long id);

    /** @return whether the caller may read the object */
    boolean canRead(JsonObject object);

    /** @return the parent id, null for roots */
    Long parent(long id);

    /** @return the ids of the children (all, readable or not) */
    List<Long> children(long id);

    /** @return the classes by name (with inherited types) */
    Map<String, JsonJEVisClass> classes();

    /** @return the attributes of the object with unit, sample rate, count, first/last time stamp */
    List<JsonAttribute> attributes(long id);

    /**
     * @param from  inclusive, null for no bound
     * @param until inclusive, null for no bound
     * @return the samples, oldest first
     */
    List<JsonSample> samples(long id, String attribute, DateTime from, DateTime until) throws Exception;

    /** @return the content of a file sample, null if the file is missing */
    byte[] file(long id, String attribute, JsonSample sample) throws Exception;

    /** @return all relationships that start or end at the object */
    List<JsonRelationship> relationships(long id);

    /**
     * @return the R11 corrections of the rows changed within the bounds (milliseconds, inclusive), empty if the
     * history table does not exist
     */
    List<SampleHistory.Entry> corrections(Collection<Long> rows, long changedFrom, long changedUntil) throws Exception;

    /** Receives user log entries one by one. */
    interface UserLogSink {
        void accept(JsonUserLogEntry entry) throws Exception;
    }

    /**
     * Hands every user log entry within the bounds (milliseconds, inclusive) to the sink, oldest first; the log of a
     * server can be very large, so it is streamed and never returned as a list.
     */
    void userLog(long from, long until, UserLogSink sink) throws Exception;

    /**
     * Tender point 14: the commands to devices ("Steuerungsprotokoll") whose control point or site is one of the objects,
     * requested within the bounds (milliseconds, inclusive); empty if the table does not exist.
     */
    default List<org.jevis.commons.ws.sql.operation.DeviceCommand> deviceCommands(Collection<Long> objects, long from, long until) throws Exception {
        return java.util.Collections.emptyList();
    }

    /**
     * @return the ids of all rows that are the output of a calculation (also of calculations outside the scope), null
     * to look only at the "Output" objects of the scope
     */
    default java.util.Set<Long> calculationOutputs() {
        return null;
    }

    /** @return whether the job was cancelled; writers stop at the next row */
    default boolean cancelled() {
        return false;
    }
}
