/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.Chart.ChartElements;

import de.gsi.chart.Chart;
import de.gsi.chart.XYChart;
import de.gsi.chart.axes.Axis;
import de.gsi.chart.renderer.spi.AbstractDataSetManagement;
import de.gsi.dataset.DataSet;
import javafx.collections.ObservableList;
import javafx.geometry.Orientation;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws the expected band ("Erwartungsbereich") of one row: the band as a light fill and the expected value as a
 * dashed line in the row colour. Its data sets carry the expected value as y and the band as negative and positive
 * y error ({@link ExpectedBandSupport#dataSet}). Added as first renderer, so the band lies behind the values.
 * <p>
 * Own renderer instead of the error surface of {@code ErrorDataSetRenderer}: chartfx 11.2 fills that surface with a
 * hatch pattern, not a plain translucent colour.
 */
public class ExpectedBandRenderer extends AbstractDataSetManagement<ExpectedBandRenderer> {
    static final double FILL_OPACITY = 0.16;
    static final double LINE_OPACITY = 0.85;
    /** markers on the shown values outside the band */
    static final Color OUTSIDE_COLOR = Color.web("#d32f2f");
    static final double MARKER_RADIUS = 3;

    private final Color color;
    /** null: draws the band; otherwise draws only these markers {x, value} (added last, so above the values) */
    private final double[][] markers;

    public ExpectedBandRenderer(Color rowColor, Axis xAxis, Axis yAxis) {
        this(rowColor, xAxis, yAxis, null);
    }

    /** the renderer of the red markers on the values outside the band ({@link ExpectedBandSupport#outside}) */
    public static ExpectedBandRenderer markers(double[][] outside, Axis xAxis, Axis yAxis) {
        return new ExpectedBandRenderer(null, xAxis, yAxis, outside);
    }

    private ExpectedBandRenderer(Color rowColor, Axis xAxis, Axis yAxis, double[][] markers) {
        this.color = rowColor != null ? rowColor : Color.GRAY;
        this.markers = markers;
        if (xAxis != null) getAxes().add(xAxis);
        if (yAxis != null) getAxes().add(yAxis);
        setShowInLegend(false);
    }

    @Override
    protected ExpectedBandRenderer getThis() {
        return this;
    }

    @Override
    public Canvas drawLegendSymbol(DataSet dataSet, int dsIndex, int width, int height) {
        return null;
    }

    @Override
    public List<DataSet> render(GraphicsContext gc, Chart chart, int dataSetOffset, ObservableList<DataSet> datasets) {
        List<DataSet> drawn = new ArrayList<>();
        if (!(chart instanceof XYChart)) return drawn;
        XYChart xyChart = (XYChart) chart;
        Axis xAxis = getFirstAxis(Orientation.HORIZONTAL, xyChart);
        Axis yAxis = getFirstAxis(Orientation.VERTICAL, xyChart);
        if (xAxis == null || yAxis == null) return drawn;

        gc.save();
        try {
            if (markers != null) {
                /* the data sets only say whether the row is shown */
                if (!getDatasets().isEmpty()) drawMarkers(gc, xAxis, yAxis);
                return drawn;
            }
            for (DataSet dataSet : getDatasets()) {
                if (!dataSet.isVisible()) continue;
                dataSet.lock().readLockGuard(() -> draw(gc, dataSet, xAxis, yAxis));
                drawn.add(dataSet);
            }
        } finally {
            gc.restore();
        }
        return drawn;
    }

    private void drawMarkers(GraphicsContext gc, Axis xAxis, Axis yAxis) {
        gc.setFill(OUTSIDE_COLOR);
        gc.setStroke(Color.WHITE);
        gc.setLineWidth(1);
        for (int i = 0; i < markers[0].length; i++) {
            double x = xAxis.getDisplayPosition(markers[0][i]);
            double y = yAxis.getDisplayPosition(markers[1][i]);
            if (Double.isNaN(x) || Double.isNaN(y)) continue;
            gc.fillOval(x - MARKER_RADIUS, y - MARKER_RADIUS, 2 * MARKER_RADIUS, 2 * MARKER_RADIUS);
            gc.strokeOval(x - MARKER_RADIUS, y - MARKER_RADIUS, 2 * MARKER_RADIUS, 2 * MARKER_RADIUS);
        }
    }

    private void draw(GraphicsContext gc, DataSet dataSet, Axis xAxis, Axis yAxis) {
        int n = dataSet.getDataCount();
        if (n == 0) return;
        double[] x = new double[n];
        double[] y = new double[n];
        double[] polygonX = new double[2 * n];
        double[] polygonY = new double[2 * n];
        boolean errors = dataSet instanceof de.gsi.dataset.DataSetError;
        for (int i = 0; i < n; i++) {
            double xValue = dataSet.get(DataSet.DIM_X, i);
            double yValue = dataSet.get(DataSet.DIM_Y, i);
            double lower = errors ? yValue - ((de.gsi.dataset.DataSetError) dataSet).getErrorNegative(DataSet.DIM_Y, i) : yValue;
            double upper = errors ? yValue + ((de.gsi.dataset.DataSetError) dataSet).getErrorPositive(DataSet.DIM_Y, i) : yValue;
            x[i] = xAxis.getDisplayPosition(xValue);
            y[i] = yAxis.getDisplayPosition(yValue);
            polygonX[i] = x[i];
            polygonY[i] = yAxis.getDisplayPosition(lower);
            polygonX[2 * n - 1 - i] = x[i];
            polygonY[2 * n - 1 - i] = yAxis.getDisplayPosition(upper);
        }

        if (n > 1) {
            gc.setFill(color.deriveColor(0, 1, 1, FILL_OPACITY));
            gc.setFillRule(FillRule.NON_ZERO);
            gc.fillPolygon(polygonX, polygonY, 2 * n);
        }

        gc.setStroke(color.deriveColor(0, 1, 1, LINE_OPACITY));
        gc.setLineWidth(1.2);
        gc.setLineDashes(6, 4);
        gc.setLineCap(StrokeLineCap.BUTT);
        gc.setLineJoin(StrokeLineJoin.ROUND);
        if (n > 1) {
            gc.strokePolyline(x, y, n);
        } else {
            /* a single slot: a short mark instead of an invisible point */
            gc.strokeLine(x[0] - 4, y[0], x[0] + 4, y[0]);
            gc.strokeLine(x[0], polygonY[0], x[0], polygonY[1]);
        }
        gc.setLineDashes((double[]) null);
    }
}
