/**
 * Copyright (C) JEVis contributors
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

import javafx.scene.control.CheckBox;
import eu.hansolo.fx.charts.tools.Helper;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.concurrent.Task;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.PropertyValueFactory;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisSample;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.Chart.ChartElements.TableHSample;
import org.jevis.jeconfig.application.Chart.ChartElements.TableQuickValues;
import org.jevis.commons.chart.FormulaColumnDefinition;
import org.jevis.jeconfig.application.Chart.data.ChartData;
import org.jevis.jeconfig.application.Chart.data.FormulaColumnSupport;
import javafx.scene.Node;
import javafx.scene.control.TableCell;
import javafx.scene.control.Tooltip;
import org.jevis.jeconfig.application.Chart.ChartElements.TableSerie;
import org.jevis.jeconfig.application.Chart.ChartElements.XYChartSerie;
import org.jevis.jeconfig.application.Chart.Charts.TableCells.ValueTableCell;
import org.jevis.jeconfig.application.Chart.data.ChartDataRow;
import org.jevis.jeconfig.application.Chart.data.ChartModel;
import org.jevis.jeconfig.plugin.charts.DataSettings;
import org.jevis.jeconfig.plugin.charts.ToolBarSettings;

import java.util.*;

/**
 * Horizontal table chart — renders each data series as a single row with the series
 * name, a colour-coded value cell, and the measurement unit.
 * <p>
 * Each series contributes exactly one {@link TableHSample} (the latest sample value).
 * An optional sum row is appended when {@code showColumnSums} is enabled on the
 * {@link ChartModel}.
 * <p>
 * Rendering is performed asynchronously on a background {@link Task} submitted to the
 * central status-bar executor. All JavaFX scene-graph mutations are marshalled back to
 * the Application Thread via {@link javafx.application.Platform#runLater}.
 *
 * @see TableChartV
 * @see TableHSample
 * @see ValueTableCell
 */
public class TableChartH extends XYChart {
    private static final Logger logger = LogManager.getLogger(TableChartH.class);
    private final CheckBox filterEnabledBox = new CheckBox(I18n.getInstance().getString("plugin.dtrc.dialog.limiterlabel"));
    private FilteredList<TableHSample> filteredList;
    private TableColumn<TableHSample, String> nameColumn;
    private TableColumn<TableHSample, Double> valueColumn;
    private TextField nameFilterField = new TextField();
    private TextField valueFilterField = new TextField();
    private TableHSample sumSample;

    private TableView<TableHSample> tableHeader;
    private boolean blockDatePickerEvent = false;
    private Boolean showColumnSums = false;
    private final Map<TableColumn<TableHSample, ?>, String> columnFilter = new HashMap<>();
    private TableQuickValues<TableHSample> quickValues;


    public TableChartH(JEVisDataSource ds, ChartModel chartModel) {
        super(ds, chartModel);
    }

    @Override
    public void createChart(ToolBarSettings toolBarSettings, DataSettings dataSettings, boolean instant) {
        this.chartDataRows = new ArrayList<>();

        if (!instant) {
            Task<?> task = new Task<Void>() {
                @Override
                protected Void call() throws Exception {
                    try {
                        showColumnSums(chartModel.isShowColumnSums());
                        buildChart(toolBarSettings, dataSettings);
                    } catch (Exception e) {
                        this.failed();
                        logger.error("Could not build chart {}", chartModel.getChartName(), e);
                    } finally {
                        succeeded();
                    }
                    return null;
                }
            };

            JEConfig.getStatusBar().addTask(TableChartH.class.getName(), task, taskImage, true);
        } else {
            buildChart(toolBarSettings, dataSettings);
        }
    }

    @Override
    public XYChartSerie generateSerie(Boolean[] changedBoth, ChartDataRow singleRow) throws JEVisException {

        TableSerie serie = new TableSerie(chartModel, singleRow, showIcons);

        getHexColors().add(singleRow.getColor());

        if (serie.getTimeStampOfFirstSample().isBefore(timeStampOfFirstSample.get())) {
            timeStampOfFirstSample.set(serie.getTimeStampOfFirstSample());
            changedBoth[0] = true;
        }

        if (serie.getTimeStampOfLastSample().isAfter(timeStampOfLastSample.get())) {
            timeStampOfLastSample.set(serie.getTimeStampOfLastSample());
            changedBoth[1] = true;
        }

        return serie;
    }

    /**
     * Builds the horizontal table from the current list of {@link XYChartSerie} instances.
     * <p>
     * For each series, the latest sample value is read and wrapped in a {@link TableHSample}.
     * A colour-coded value cell is rendered using the series colour and a normalised
     * value ratio ({@code (value - min) / range}); when all values are equal the ratio
     * defaults to {@code 0.5} to avoid division by zero.
     * An optional sum row is appended when {@code showColumnSums} is enabled.
     * <p>
     * All scene-graph work is dispatched to the JavaFX Application Thread.
     */
    @Override
    public void addSeriesToChart() {
        try {
            tableHeader.getItems().clear();
            Platform.runLater(() -> tableHeader.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY));

            nameColumn = new TableColumn<>();
            nameColumn.setCellValueFactory(new PropertyValueFactory<>("sampleName"));
            nameColumn.setComparator(alphanumComparator);
            nameColumn.setSortable(true);
            nameColumn.setId("name");
            /* item 04 C: calculated columns show their formula as tooltip */
            nameColumn.setCellFactory(param -> new TableCell<TableHSample, String>() {
                @Override
                protected void updateItem(String item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty ? null : item);
                    TableHSample sample = empty || getTableRow() == null ? null : getTableRow().getItem();
                    setTooltip(sample != null && sample.getFormulaTooltip() != null ? new Tooltip(sample.getFormulaTooltip()) : null);
                }
            });

            valueColumn = new TableColumn<>();
            valueColumn.setCellValueFactory(new PropertyValueFactory<>("sampleValue"));
            valueColumn.setCellFactory(new ValueTableCell<>());
            valueColumn.setComparator(Double::compare);
            valueColumn.setSortable(true);
            valueColumn.setId("value");

            // Name column header with filter field
            String nameTitleStr = I18n.getInstance().getString("plugin.graph.table.name");
            String valueTitleStr = I18n.getInstance().getString("plugin.graph.table.value");

            nameFilterField = new TextField();
            nameFilterField.setPromptText(I18n.getInstance().getString("plugin.chart.tablev.filter.prompt"));
            VBox nameGraphic = new VBox(2, new Label(nameTitleStr), nameFilterField);
            nameFilterField.textProperty().addListener((obs, o, n) -> {
                columnFilter.put(nameColumn, n);
                refreshTable();
            });

            // Value column header with filter field
            valueFilterField = new TextField();
            valueFilterField.setPromptText(I18n.getInstance().getString("plugin.chart.tablev.filter.prompt"));
            VBox valueGraphic = new VBox(2, new Label(valueTitleStr), valueFilterField);
            valueFilterField.textProperty().addListener((obs, o, n) -> {
                columnFilter.put(valueColumn, n);
                refreshTable();
            });

            // Apply initial header state based on checkbox
            if (filterEnabledBox.isSelected()) {
                nameColumn.setGraphic(nameGraphic);
                nameColumn.setText("");
                valueColumn.setGraphic(valueGraphic);
                valueColumn.setText("");
            } else {
                nameColumn.setText(nameTitleStr);
                valueColumn.setText(valueTitleStr);
            }

            // Wire filterEnabledBox — toggle column headers and clear filters when disabled
            filterEnabledBox.selectedProperty().addListener((obs, o, enabled) -> {
                if (enabled) {
                    nameColumn.setGraphic(nameGraphic);
                    nameColumn.setText("");
                    valueColumn.setGraphic(valueGraphic);
                    valueColumn.setText("");
                } else {
                    nameColumn.setText(nameTitleStr);
                    nameColumn.setGraphic(null);
                    valueColumn.setText(valueTitleStr);
                    valueColumn.setGraphic(null);
                    columnFilter.clear();
                    refreshTable();
                }
            });

            List<TableHSample> items = new ArrayList<>();

            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            String firstUnit = "";
            Map<ChartData, Double> singleValues = new IdentityHashMap<>();
            Map<ChartData, XYChartSerie> seriesOfRows = new IdentityHashMap<>();

            for (XYChartSerie xyChartSerie : xyChartSerieList) {
                try {
                    xyChartSerie.getSingleRow().setAbsolute(true);
                    xyChartSerie.getSingleRow().setSomethingChanged(true);

                    List<JEVisSample> samples = xyChartSerie.getSingleRow().getSamples();
                    if (samples.isEmpty()) continue;
                    Double value = samples.get(0).getValueAsDouble();
                    if (!xyChartSerie.getSingleRow().isStringData()) {
                        singleValues.put(xyChartSerie.getSingleRow(), value);
                        seriesOfRows.put(xyChartSerie.getSingleRow(), xyChartSerie);
                    }

                    TableHSample tableHSample = new TableHSample(xyChartSerie);
                    if (firstUnit.isEmpty()) firstUnit = tableHSample.getSampleUnit();
                    min = Math.min(min, value);
                    max = Math.max(max, value);

                    items.add(tableHSample);
                } catch (Exception e) {
                    logger.error("Could not build row for series '{}'", xyChartSerie.getTableEntryName(), e);
                }
            }

            /* item 04 C: calculated columns as rows after the data rows, from the single value of each row */
            List<ChartData> rows = new ArrayList<>();
            xyChartSerieList.forEach(serie -> rows.add(serie.getSingleRow()));
            for (FormulaColumnDefinition definition : chartModel.getFormulaColumns()) {
                try {
                    Double value = FormulaColumnSupport.evaluateSingle(definition.getExpression(), rows, singleValues::get);
                    if (value == null) continue;
                    ChartData first = FormulaColumnSupport.firstReferencedRow(definition.getExpression(), rows);
                    String unit = definition.getUnit() != null && !definition.getUnit().trim().isEmpty()
                            ? definition.getUnit().trim()
                            : (first != null && seriesOfRows.get(first) != null ? seriesOfRows.get(first).getUnit() : "");
                    com.ibm.icu.text.NumberFormat formulaNf = com.ibm.icu.text.NumberFormat.getNumberInstance();
                    java.text.NumberFormat digits = definition.getDecimalDigits() > -1
                            ? org.jevis.commons.object.ValueFormat.numberFormat(definition.getDecimalDigits())
                            : chartModel.getNumberFormat(first);
                    formulaNf.setMinimumFractionDigits(digits.getMinimumFractionDigits());
                    formulaNf.setMaximumFractionDigits(digits.getMaximumFractionDigits());
                    String tooltip = I18n.getInstance().getString("plugin.graph.formula.tooltip",
                            FormulaColumnSupport.readable(definition.getExpression(), rows));
                    items.add(new TableHSample(value, FormulaColumnSupport.header(definition.getName(), null), unit, formulaNf, tooltip));
                    min = Math.min(min, value);
                    max = Math.max(max, value);
                } catch (Exception e) {
                    logger.error("Could not compute calculated column '{}'", definition.getName(), e);
                }
            }

            double rangeOfValues = max - min;

            if (chartModel.isColoringEnabled()) {
                for (TableHSample data : items) {
                    // Guard against division by zero when all values are equal
                    double v = (rangeOfValues > 0) ? (data.getSampleValue() - min) / rangeOfValues : 0.5;
                    Color color = Helper.getColorAt(chartModel.getColorMapping().getGradient(), v);
                    data.setSampleColor(color);
                }
            }

            if (showColumnSums) {
                /* calculated columns come from the rows above and would count twice */
                double sum = items.stream().filter(s -> s.getFormulaTooltip() == null).mapToDouble(TableHSample::getSampleValue).sum();
                sumSample = new TableHSample(sum, I18n.getInstance().getString("plugin.graph.table.sum"), firstUnit);
                items.add(sumSample);
            } else {
                sumSample = null;
            }

            ObservableList<TableHSample> values = FXCollections.observableArrayList(items);
            filteredList = new FilteredList<>(values, tableHSample -> true);
            SortedList<TableHSample> sortedList = new SortedList<>(filteredList);
            tableHeader.comparatorProperty().addListener((obs, oldComp, newComp) ->
                    sortedList.setComparator(wrapComparator(newComp)));

            tableHeader.setItems(sortedList);

            Platform.runLater(() -> {
                tableHeader.getColumns().addAll(nameColumn, valueColumn);
                tableHeader.getSortOrder().setAll(valueColumn);
            });

        } catch (Exception e) {
            logger.error("Error while adding Series to chart", e);
        }
    }

    private Comparator<TableHSample> wrapComparator(Comparator<TableHSample> base) {
        return (a, b) -> {
            if (a == sumSample) return 1;
            if (b == sumSample) return -1;
            return base != null ? base.compare(a, b) : 0;
        };
    }

    /**
     * Reapplies the name and value column filters to the table's {@link FilteredList}.
     */
    private void refreshTable() {
        String nameFilter = columnFilter.getOrDefault(nameColumn, "").toLowerCase();
        String valueFilter = columnFilter.getOrDefault(valueColumn, "").toLowerCase();

        filteredList.setPredicate(s -> {
            if (s == sumSample) return true;
            boolean nameOk = nameFilter.isEmpty()
                    || s.getSampleName().toLowerCase().contains(nameFilter);
            boolean valueOk = valueFilter.isEmpty()
                    || s.getNf().format(s.getSampleValue()).contains(valueFilter)
                    || s.getSampleUnit().toLowerCase().contains(valueFilter);
            return nameOk && valueOk;
        });
    }

    @Override
    public void generateYAxis() {
    }

    public boolean isBlockDatePickerEvent() {
        return blockDatePickerEvent;
    }

    public void setBlockDatePickerEvent(boolean blockDatePickerEvent) {
        this.blockDatePickerEvent = blockDatePickerEvent;
    }

    public TableView<TableHSample> getTableHeader() {
        return tableHeader;
    }

    public void setTableHeader(TableView<TableHSample> tableHeader) {
        this.tableHeader = tableHeader;
        this.tableHeader.getColumns().clear();
        /* item 04 C: cell selection with quick values and Ctrl+C */
        this.quickValues = new TableQuickValues<>(tableHeader, new TableQuickValues.CellSource<TableHSample>() {
            /* one line per data row with one value each: no first/last */
            @Override
            public boolean seriesInColumns() {
                return false;
            }

            @Override
            public Double number(TableHSample item, TableColumn<TableHSample, ?> column) {
                return item != null && item != sumSample && column == valueColumn ? item.getSampleValue() : null;
            }

            @Override
            public String unit(TableHSample item, TableColumn<TableHSample, ?> column) {
                return item != null ? item.getSampleUnit() : "";
            }

            @Override
            public String copyNumber(TableHSample item, TableColumn<TableHSample, ?> column, double value) {
                return item.getNf().format(value);
            }
        }, nf);
    }

    /**
     * @return the bar with the quick values of the selected cells, below the table
     */
    public Node getQuickValueBar() {
        return quickValues != null ? quickValues.getBar() : null;
    }

    public void showColumnSums(Boolean showColumnSums) {
        this.showColumnSums = showColumnSums;
    }

    public CheckBox getFilterEnabledBox() {
        return filterEnabledBox;
    }
}
