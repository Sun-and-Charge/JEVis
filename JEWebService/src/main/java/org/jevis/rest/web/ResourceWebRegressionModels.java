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

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.joda.time.Period;
import org.jevis.commons.chart.*;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.local.LocalDataSource;
import org.joda.time.DateTime;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Regression model rows (item 04 A): preview, create, list, read and recalculate; docs/WEB-API.md
 * "Regression model rows". The logic is in {@link WebRegressionModels}.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebRegressionModels {

    @POST
    @Path("regression-models/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response preview(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "preview a regression model",
                (ctx, ds) -> WebEdit.Reply.ok(WebRegressionModels.preview(ctx, series(ds), body, DateTime.now())));
    }

    @POST
    @Path("regression-models")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response create(@Context HttpHeaders headers, @QueryParam("lang") String lang, String body) {
        return ResourceWebObjects.run(headers, lang, "create a regression model",
                (ctx, ds) -> WebRegressionModels.create(ctx, series(ds), body, DateTime.now()));
    }

    @GET
    @Path("regression-models")
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@Context HttpHeaders headers, @QueryParam("lang") String lang, @QueryParam("site") Long site,
                         @QueryParam("row") List<Long> rows) {
        return ResourceWebObjects.run(headers, lang, "list regression models",
                (ctx, ds) -> WebEdit.Reply.ok(WebRegressionModels.list(ctx, site, rows != null ? rows : new ArrayList<>())));
    }

    @GET
    @Path("regression-models/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response read(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id) {
        return ResourceWebObjects.run(headers, lang, "read the regression model " + id,
                (ctx, ds) -> WebEdit.Reply.ok(WebRegressionModels.read(ctx, series(ds), id, DateTime.now())));
    }

    @POST
    @Path("regression-models/{id}/refit")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response refit(@Context HttpHeaders headers, @QueryParam("lang") String lang, @PathParam("id") long id, String body) {
        return ResourceWebObjects.run(headers, lang, "recalculate the regression model " + id,
                (ctx, ds) -> WebRegressionModels.refit(ctx, series(ds), id, body, DateTime.now()));
    }

    /** the aggregated values of a row as the analysis loads them (RowDataLoader) */
    static WebRegressionModels.Series series(SQLDataSource sql) {
        JEVisDataSource ds = new LocalDataSource(sql);
        RowDataLoader loader = new RowDataLoader(ds);
        return new WebRegressionModels.Series() {
            @Override
            public SortedMap<Long, Double> load(long rowId, String aggregation, DateTime from, DateTime to) throws Exception {
                return values(loader, rowId, aggregation, from, to);
            }

            @Override
            public DateTime dataEnd(long rowId) throws Exception {
                JEVisObject object = ds.getObject(rowId);
                JEVisAttribute value = object != null ? object.getAttribute("Value") : null;
                JEVisSample latest = value != null ? value.getLatestSample() : null;
                if (latest == null) return null;
                Period period = CleanDataObject.getPeriodForDate(object, latest.getTimestamp());
                return period != null ? latest.getTimestamp().plus(period) : latest.getTimestamp();
            }
        };
    }

    private static SortedMap<Long, Double> values(RowDataLoader loader, long rowId, String aggregation, DateTime from, DateTime to) {
        RowDefinition row = new RowDefinition();
        row.setKey("r" + rowId);
        row.setObjectId(rowId);
        row.setAttribute("Value");
        EvaluationSettings settings = new EvaluationSettings().setZone(from.getZone())
                .setAggregationInterval(AggregationInterval.of(AggregationPeriod.valueOf(aggregation)))
                .setManipulation(ManipulationMode.NONE);
        RowResult result = loader.load(row, AnalysisChartType.LINE, new TimeRange(from, to), null, settings);
        SortedMap<Long, Double> values = new TreeMap<>();
        if (result.getSamples() != null) {
            for (ChartSample s : result.getSamples()) {
                if (s.getValue() instanceof Number) values.put(s.getMillis(), s.getDouble());
            }
        }
        return values;
    }
}
