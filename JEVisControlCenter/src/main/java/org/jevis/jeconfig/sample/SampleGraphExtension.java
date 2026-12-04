/**
 * Copyright (C) 2014 Envidatec GmbH <info@envidatec.com>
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
package org.jevis.jeconfig.sample;

import de.gsi.chart.XYChart;
import de.gsi.chart.axes.AxisLabelOverlapPolicy;
import de.gsi.chart.axes.AxisMode;
import de.gsi.chart.axes.spi.DefaultNumericAxis;
import de.gsi.chart.axes.spi.format.DefaultTimeFormatter;
import de.gsi.chart.plugins.Zoomer;
import de.gsi.chart.renderer.LineStyle;
import de.gsi.chart.renderer.spi.ErrorDataSetRenderer;
import de.gsi.dataset.spi.DoubleDataSet;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.layout.BorderPane;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisSample;
import org.jevis.commons.classes.JC;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.unit.UnitManager;
import org.jevis.jeconfig.application.Chart.ChartElements.CustomStringConverter;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

/**
 * @author Florian Simon <florian.simon@envidatec.com>
 */
public class SampleGraphExtension implements SampleEditorExtension {
    private static final Logger logger = LogManager.getLogger(SampleGraphExtension.class);
    private final static String TITLE = "Graph";
    private final BorderPane _view = new BorderPane();
    private JEVisAttribute _att;
    private List<JEVisSample> _samples;
    private boolean _dataChanged = true;

    public SampleGraphExtension(JEVisAttribute att) {
        _att = att;
    }

    private void buildGui(JEVisAttribute attribute, List<JEVisSample> samples) {

        BorderPane bp = new BorderPane();
        bp.setPadding(new Insets(10));
        bp.setStyle("-fx-background-color: transparent");

        try {
            String className = attribute.getObject().getJEVisClassName();
            if (JC.Data.name.equals(className) || JC.Data.CleanData.name.equals(className)
                    || JC.Data.BaseData.name.equals(className) || JC.Data.ForecastData.name.equals(className)
                    || JC.Data.MathData.name.equals(className)) {

                DateTime firstTS = null;
                DateTime lastTS = null;
                boolean hasNonZeroValue = false;
                DoubleDataSet dataSet = new DoubleDataSet(attribute.getObject().getName());
                for (JEVisSample jeVisSample : samples) {
                    try {
                        DateTime timestamp = jeVisSample.getTimestamp();
                        Double value = jeVisSample.getValueAsDouble();
                        if (timestamp == null || value == null || !Double.isFinite(value)) {
                            continue;
                        }
                        dataSet.add(timestamp.getMillis() / 1000.0, value);
                        hasNonZeroValue |= value != 0;

                        if (firstTS == null || timestamp.isBefore(firstTS)) {
                            firstTS = timestamp;
                        }
                        if (lastTS == null || timestamp.isAfter(lastTS)) {
                            lastTS = timestamp;
                        }
                    } catch (JEVisException e) {
                        logger.debug("Could not read sample for graph", e);
                    }
                }
                if (dataSet.getDataCount() == 0) {
                    return;
                }

                boolean singleTimestamp = firstTS.isEqual(lastTS);
                DateTimeFormatter dtfOutLegend = DateTimeFormat.forPattern("EE. dd.MM.yyyy HH:mm");
                String overall = dtfOutLegend.print(firstTS);
                if (!singleTimestamp) {
                    overall += " " + I18n.getInstance().getString("plugin.graph.chart.valueaxis.until")
                            + " " + dtfOutLegend.print(lastTS);
                }

                final DefaultNumericAxis xAxis = new DefaultNumericAxis(" ", I18n.getInstance().getString("plugin.graph.chart.dateaxis.title") + " " + overall);
                xAxis.setOverlapPolicy(AxisLabelOverlapPolicy.SKIP_ALT);
                xAxis.setAutoRangeRounding(false);
                xAxis.setTimeAxis(true);
                if (singleTimestamp) {
                    double timestamp = firstTS.getMillis() / 1000.0;
                    xAxis.setAutoRanging(false);
                    xAxis.set(timestamp - 60, timestamp + 60);
                    xAxis.setTickUnit(30);
                }
                DefaultTimeFormatter axisLabelFormatter = (DefaultTimeFormatter) xAxis.getAxisLabelFormatter();
                Instant instant = Instant.now();
                ZoneId systemZone = ZoneId.systemDefault();
                ZoneOffset currentOffsetForMyZone = systemZone.getRules().getOffset(instant);
                axisLabelFormatter.setTimeZoneOffset(currentOffsetForMyZone);

                final DefaultNumericAxis yAxis = new DefaultNumericAxis();

                final XYChart chart = new XYChart(xAxis, yAxis);
                chart.getPlugins().add(new Zoomer(AxisMode.X));
                chart.setStyle("-fx-font-size: 12px;");
                chart.setLegendVisible(false);
                chart.setAnimated(false);

                yAxis.setAutoRangeRounding(true);
                yAxis.setForceZeroInRange(true);
                yAxis.setAutoGrowRanging(hasNonZeroValue);
                yAxis.setAutoRanging(hasNonZeroValue);
                if (!hasNonZeroValue) {
                    yAxis.set(-1, 1);
                    yAxis.setTickUnit(0.5);
                }
                yAxis.setTickLabelFormatter(new CustomStringConverter(2, 2));
                yAxis.setAnimated(false);
                yAxis.setName("");
                yAxis.setUnit(UnitManager.getInstance().format(attribute.getDisplayUnit()));

                ErrorDataSetRenderer renderer = new ErrorDataSetRenderer();
                renderer.setPolyLineStyle(LineStyle.AREA);
                renderer.setDrawMarker(singleTimestamp);
                chart.getDatasets().add(dataSet);

                chart.getRenderers().set(0, renderer);

                bp.setCenter(chart);
                _view.setCenter(bp);
            }
        } catch (JEVisException e) {
            logger.error("Could not build sample graph", e);
        }
    }

    @Override
    public boolean isForAttribute(JEVisAttribute obj) {
        return true;
    }

    @Override
    public Node getView() {
        return _view;
    }

    @Override
    public String getTitle() {
        return TITLE;
    }

    @Override
    public void setSamples(final JEVisAttribute att, final List<JEVisSample> samples) {
        _samples = samples;
        _att = att;
        _dataChanged = true;
    }

    @Override
    public void setDateTimeZone(DateTimeZone dateTimeZone) {

    }

    @Override
    public void disableEditing(boolean disable) {
        //TODO
    }

    @Override
    public void update() {
        Platform.runLater(() -> {
            if (_dataChanged) {
                _view.setCenter(null);
                if (_samples != null && !_samples.isEmpty()) {
                    buildGui(_att, _samples);
                }
                _dataChanged = false;
            }
        });
    }

    @Override
    public boolean sendOKAction() {
        return false;
    }
}
