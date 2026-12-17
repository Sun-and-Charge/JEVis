/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.Chart.Charts;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.unit.UnitManager;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.Chart.ChartElements.BarChartSerie;
import org.jevis.jeconfig.application.Chart.ChartElements.TableEntry;
import org.jevis.jeconfig.application.Chart.ChartElements.XYChartSerie;
import org.jevis.jeconfig.application.Chart.ChartType;
import org.jevis.jeconfig.application.Chart.data.ChartDataRow;
import org.jevis.jeconfig.application.Chart.data.ChartModel;
import org.jevis.jeconfig.application.tools.ColorHelper;
import org.joda.time.DateTime;
import org.joda.time.Period;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public class BarChart implements Chart {
    private static final Logger logger = LogManager.getLogger(BarChart.class);
    private final ChartModel chartModel;
    private final JEVisDataSource ds;
    AtomicReference<DateTime> timeStampOfFirstSample = new AtomicReference<>(DateTime.now());
    AtomicReference<DateTime> timeStampOfLastSample = new AtomicReference<>(new DateTime(1990, 1, 1, 0, 0, 0));
    NumberAxis y1Axis = new NumberAxis();
    NumberAxis y2Axis = new NumberAxis();
    private String unit;
    private final List<ChartDataRow> chartDataRows = new ArrayList<>();
    private final List<BarChartSerie> barChartSerieList = new ArrayList<>();
    private javafx.scene.chart.BarChart barChart;
    private final List<Color> hexColors = new ArrayList<>();
    private DateTime valueForDisplay;
    private final ObservableList<TableEntry> tableData = FXCollections.observableArrayList();
    private Region barChartRegion;
    private Period period;
    private Region areaChartRegion;
    private final boolean asDuration = false;
    private AtomicReference<ManipulationMode> manipulationMode;
    private DateTime nearest;
    /* item 04 C: calculated columns with "Auch im Diagramm zeigen" as extra bars (value, entry, colour) */
    private final List<XYChart.Data<Number, String>> formulaBars = new ArrayList<>();
    private final List<TableEntry> formulaEntries = new ArrayList<>();
    private final List<Color> formulaColors = new ArrayList<>();

    public BarChart(JEVisDataSource ds, ChartModel chartModel) {
        this.ds = ds;
        this.chartModel = chartModel;

        double totalJob = this.chartModel.getChartData().size();

        JEConfig.getStatusBar().startProgressJob(org.jevis.jeconfig.application.Chart.Charts.XYChart.JOB_NAME, totalJob, I18n.getInstance().getString("plugin.graph.message.startupdate"));

        init();
    }

    private void init() {
        manipulationMode = new AtomicReference<>(ManipulationMode.NONE);
        java.util.Map<org.jevis.jeconfig.application.Chart.data.ChartData, Double> barValues = new java.util.IdentityHashMap<>();
        List<org.jevis.jeconfig.application.Chart.data.ChartData> rows = new ArrayList<>();

        chartModel.getChartData().forEach(chartData -> {
            ChartDataRow chartDataRow = new ChartDataRow(ds, chartData);
            chartDataRow.setCustomWorkDay(chartModel.isCustomWorkDay());

            try {
                BarChartSerie serie = new BarChartSerie(chartModel, chartDataRow, true);
                barChartSerieList.add(serie);
                rows.add(chartDataRow);
                barValues.put(chartDataRow, serie.getData().getXValue().doubleValue());
                hexColors.add(chartData.getColor());

            } catch (JEVisException e) {
                e.printStackTrace();
            }
        });

        if (chartDataRows != null && chartDataRows.size() > 0) {
            unit = UnitManager.getInstance().format(chartDataRows.get(0).getUnit());
            if (unit.equals("")) unit = I18n.getInstance().getString("plugin.graph.chart.valueaxis.nounit");
        }

        addFormulaBars(rows, barValues);

        NumberAxis numberAxis = new NumberAxis();
        CategoryAxis catAxis = new CategoryAxis();

        barChart = new javafx.scene.chart.BarChart<>(numberAxis, catAxis);

        barChart.setTitle(chartModel.getChartName());
        barChart.setAnimated(false);
        barChart.setLegendVisible(false);
        barChart.getXAxis().setAutoRanging(true);
        //barChart.getXAxis().setLabel(I18n.getInstance().getString("plugin.graph.chart.dateaxis.title"));
        /* J25.5: horizontal value labels and no category grid lines, as in the other analysis charts */
        barChart.getXAxis().setTickLabelRotation(0);
        barChart.setHorizontalGridLinesVisible(false);
        barChart.getXAxis().setLabel(unit);

        //initializeZoom();
//        setTimer();
        addSeriesToChart();
    }

    private void addFormulaBars(List<org.jevis.jeconfig.application.Chart.data.ChartData> rows,
                                java.util.Map<org.jevis.jeconfig.application.Chart.data.ChartData, Double> barValues) {
        for (org.jevis.commons.chart.FormulaColumnDefinition definition : chartModel.getFormulaColumns()) {
            if (!definition.isShowInChart()) continue;
            try {
                Double value = org.jevis.jeconfig.application.Chart.data.FormulaColumnSupport.evaluateSingle(definition.getExpression(), rows, barValues::get);
                if (value == null) continue;
                String name = org.jevis.jeconfig.application.Chart.data.FormulaColumnSupport.MARK + " " + definition.getName();
                Color color = org.jevis.jeconfig.application.Chart.data.FormulaDataRow.color(definition.getColor());
                org.jevis.jeconfig.application.Chart.data.ChartData first =
                        org.jevis.jeconfig.application.Chart.data.FormulaColumnSupport.firstReferencedRow(definition.getExpression(), rows);
                String unit = definition.getUnit() != null && !definition.getUnit().trim().isEmpty() ? definition.getUnit().trim()
                        : (first != null ? UnitManager.getInstance().format(first.getUnit()) : "");
                java.text.NumberFormat nf = definition.getDecimalDigits() > -1
                        ? org.jevis.commons.object.ValueFormat.numberFormat(definition.getDecimalDigits())
                        : chartModel.getNumberFormat(first);
                TableEntry entry = new TableEntry(name);
                entry.setColor(color);
                entry.setValue(nf.format(value) + (unit.isEmpty() ? "" : " " + unit));
                formulaBars.add(new XYChart.Data<>(value, name));
                formulaEntries.add(entry);
                formulaColors.add(color);
            } catch (Exception e) {
                logger.error("Could not compute calculated column '{}'", definition.getName(), e);
            }
        }
    }

    public void addSeriesToChart() {
        javafx.scene.chart.XYChart.Series<Number, String> serie = new XYChart.Series<>();
        for (BarChartSerie barChartSerie : barChartSerieList) {
            /* the bar node exists only after the data point is shown: colour it then (applyColors ran too early,
               all bars had the default colour) */
            XYChart.Data<Number, String> data = barChartSerie.getData();
            Color color = barChartSerie.getTableEntry().getColor();
            data.nodeProperty().addListener((observable, oldNode, newNode) -> {
                if (newNode != null && color != null) newNode.setStyle("-fx-bar-fill: " + ColorHelper.toRGBCode(color) + ";");
            });
            Platform.runLater(() -> {
                serie.getData().add(data);
                tableData.add(barChartSerie.getTableEntry());
            });
        }
        for (int i = 0; i < formulaBars.size(); i++) {
            XYChart.Data<Number, String> data = formulaBars.get(i);
            Color color = formulaColors.get(i);
            TableEntry entry = formulaEntries.get(i);
            /* calculated columns: lighter bar with a dashed outline */
            data.nodeProperty().addListener((observable, oldNode, newNode) -> {
                if (newNode != null) newNode.setStyle("-fx-bar-fill: " + ColorHelper.toRGBCode(color.deriveColor(0, 1, 1, 0.45))
                        + "; -fx-border-color: " + ColorHelper.toRGBCode(color) + "; -fx-border-style: segments(6, 4); -fx-border-width: 1.5;");
            });
            Platform.runLater(() -> {
                serie.getData().add(data);
                tableData.add(entry);
            });
        }
        barChart.getData().add(serie);
    }

    @Override
    public ObservableList<TableEntry> getTableData() {
        return tableData;
    }

    @Override
    public Period getPeriod() {
        return period;
    }

    @Override
    public void setPeriod(Period period) {
        this.period = period;
    }

    @Override
    public void setRegion(Region region) {
        barChartRegion = region;
    }

    @Override
    public List<ChartDataRow> getChartDataRows() {
        return chartDataRows;
    }

    @Override
    public ChartModel getChartModel() {
        return chartModel;
    }

    @Override
    public List<XYChartSerie> getXyChartSerieList() {
        return null;
    }

    @Override
    public String getChartName() {
        return chartModel.getChartName();
    }

    @Override
    public void setTitle(String s) {

    }

    @Override
    public Integer getChartId() {
        return chartModel.getChartId();
    }

    @Override
    public void updateTable(MouseEvent mouseEvent, DateTime valueForDisplay) {

    }

    @Override
    public void updateTableZoom(double lowerBound, double upperBound) {

    }

    @Override
    public void applyColors() {
        for (int i = 0; i < hexColors.size(); i++) {
            Color currentColor = hexColors.get(i);
            String hexColor = ColorHelper.toRGBCode(currentColor);
//            String preIdent = ".default-color" + i;
//            Node node = barChart.lookup(preIdent + ".chart-bar");
            Node node = ((javafx.scene.chart.XYChart.Series<Number, String>) barChart.getData().get(0)).getData().get(i).getNode();
            if (node != null) {
                node.setStyle("-fx-bar-fill: " + hexColor + ";");
            }
        }
    }

    @Override
    public de.gsi.chart.Chart getChart() {
        return null;
    }

    @Override
    public void setChart(de.gsi.chart.Chart chart) {
        if (chart == null) {
            this.barChart = null;
        }
    }

    @Override
    public ChartType getChartType() {
        return ChartType.BAR;
    }

    @Override
    public Region getRegion() {
        return barChart;
    }


}