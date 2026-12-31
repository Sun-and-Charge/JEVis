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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.export.ExportSource;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.SampleHistory;
import org.jevis.commons.ws.sql.operation.DeviceCommand;
import org.jevis.commons.ws.sql.operation.DeviceCommandSqlStore;
import org.jevis.commons.ws.sql.userlog.UserLogService;
import org.joda.time.DateTime;

import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * The export's data access on the database with the rights of the data source's user (tender point 16).
 */
final class ExportSqlSource implements ExportSource {

    private static final Logger logger = LogManager.getLogger(ExportSqlSource.class);
    private static final int CORRECTION_CHUNK = 1000;

    private final SQLDataSource ds;
    private final WebObjectsSql env;
    private final BooleanSupplier cancelled;

    ExportSqlSource(SQLDataSource ds, WebObjectsSql env, BooleanSupplier cancelled) {
        this.ds = ds;
        this.env = env;
        this.cancelled = cancelled;
    }

    WebObjectsSql env() {
        return env;
    }

    @Override
    public JsonObject object(long id) {
        return env.object(id);
    }

    @Override
    public boolean canRead(JsonObject object) {
        return env.canRead(object);
    }

    @Override
    public Long parent(long id) {
        return env.parent(id);
    }

    @Override
    public List<Long> children(long id) {
        return env.children(id);
    }

    @Override
    public Map<String, JsonJEVisClass> classes() {
        return env.classes();
    }

    @Override
    public List<JsonAttribute> attributes(long id) {
        List<JsonAttribute> list = env.attributes(id);
        return list != null ? list : Collections.emptyList();
    }

    @Override
    public List<JsonSample> samples(long id, String attribute, DateTime from, DateTime until) throws Exception {
        List<JsonSample> list = ds.getSamples(id, attribute, from, until, Long.MAX_VALUE);
        return list != null ? list : Collections.emptyList();
    }

    @Override
    public byte[] file(long id, String attribute, JsonSample sample) throws Exception {
        return env.file(id, attribute, sample);
    }

    @Override
    public List<JsonRelationship> relationships(long id) {
        return ds.getRelationships(id);
    }

    @Override
    public List<SampleHistory.Entry> corrections(Collection<Long> rows, long changedFrom, long changedUntil) throws Exception {
        if (!SampleHistory.isAvailable(ds.getConnection())) return Collections.emptyList();
        List<Long> list = new ArrayList<>(rows);
        List<SampleHistory.Entry> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i += CORRECTION_CHUNK) {
            SampleHistory.Filter filter = new SampleHistory.Filter();
            filter.objects = list.subList(i, Math.min(list.size(), i + CORRECTION_CHUNK));
            filter.changedFrom = changedFrom == Long.MIN_VALUE ? null : changedFrom;
            filter.changedUntil = changedUntil == Long.MAX_VALUE ? null : changedUntil;
            filter.limit = Integer.MAX_VALUE;
            result.addAll(SampleHistory.read(ds.getConnection(), filter));
        }
        return result;
    }

    @Override
    public void userLog(long from, long until, UserLogSink sink) throws Exception {
        UserLogService.stream(ds, from <= 0 ? null : from, until == Long.MAX_VALUE ? null : until, sink::accept);
    }

    @Override
    public List<DeviceCommand> deviceCommands(Collection<Long> objects, long from, long until) throws Exception {
        DeviceCommandSqlStore store = new DeviceCommandSqlStore(ds.getConnection());
        if (!store.isAvailable() || objects.isEmpty()) return Collections.emptyList();
        Map<Long, DeviceCommand> found = new TreeMap<>();
        List<Long> list = new ArrayList<>(objects);
        for (int i = 0; i < list.size(); i += CORRECTION_CHUNK) {
            List<Long> chunk = list.subList(i, Math.min(list.size(), i + CORRECTION_CHUNK));
            for (int pass = 0; pass < 2; pass++) {
                DeviceCommand.Filter filter = new DeviceCommand.Filter();
                if (pass == 0) filter.points = chunk;
                else filter.sites = chunk;
                filter.from = from == Long.MIN_VALUE ? null : from;
                filter.until = until == Long.MAX_VALUE ? null : until;
                filter.limit = Integer.MAX_VALUE;
                for (DeviceCommand c : store.query(filter)) found.put(c.id, c);
            }
        }
        return new ArrayList<>(found.values());
    }

    @Override
    public Set<Long> calculationOutputs() {
        try {
            return SampleHistory.calculationOutputs(ds.getConnection());
        } catch (Exception e) {
            logger.warn("Could not read the calculation outputs, using those of the scope", e);
            return null;
        }
    }

    @Override
    public boolean cancelled() {
        return cancelled != null && cancelled.getAsBoolean();
    }
}
