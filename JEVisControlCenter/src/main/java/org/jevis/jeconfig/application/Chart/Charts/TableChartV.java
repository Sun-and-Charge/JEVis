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

import javafx.scene.control.CheckBox;
import javafx.scene.control.TextField;
import com.ibm.icu.text.NumberFormat;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import javafx.util.Callback;
import javafx.util.Duration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.calculation.CalcJob;
import org.jevis.commons.chart.ChartSample;
import org.jevis.commons.chart.FormulaColumnDefinition;
import org.jevis.commons.chart.FormulaColumnResult;
import org.jevis.commons.calculation.CalcJobFactory;
import org.jevis.commons.database.SampleHandler;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.datetime.PeriodHelper;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.unit.ChartUnits.QuantityUnits;
import org.jevis.commons.utils.AlphanumComparator;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.Chart.ChartElements.TableHeaderTable;
import org.jevis.jeconfig.application.Chart.ChartElements.TableQuickValues;
import org.jevis.jeconfig.application.Chart.ChartElements.TableSample;
import org.jevis.jeconfig.application.Chart.ChartElements.TableSerie;
import org.jevis.jeconfig.application.Chart.ChartElements.XYChartSerie;
import org.jevis.jeconfig.application.Chart.data.ChartDataRow;
import org.jevis.jeconfig.application.Chart.data.ChartModel;
import org.jevis.jeconfig.application.Chart.data.FormulaColumnSupport;
import org.jevis.jeconfig.application.Chart.data.MarkStyle;
import org.jevis.jeconfig.application.jevistree.methods.DataMethods;
import org.jevis.jeconfig.application.tools.TableViewUtils;
import org.jevis.jeconfig.plugin.charts.DataSettings;
import org.jevis.jeconfig.plugin.charts.ToolBarSettings;
import org.joda.time.DateTime;
import org.joda.time.DateTimeComparator;
import org.joda.time.Period;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Vertical table chart — renders a time-series data set as a scrollable table where
 * each row is a timestamp and each column is a data series.
 * <p>
 * Data flow:
 * <ol>
 *   <li>Each {@link XYChartSerie} is loaded in {@code addSeriesToChart()}, producing a
 *       {@link TableSerie} with one {@link TableSample} per timestamp.</li>
 *   <li>A composite {@code "timestamp|dataIdentifier"} key is used for O(1) sample
 *       lookup across all series.</li>
 *   <li>Optional row-sum and column-sum rows are computed after all series are loaded.</li>
 *   <li>The completed table model is applied to the {@link TableHeaderTable} on the
 *       JavaFX Application Thread after a short {@link PauseTransition} to allow the
 *       table skin to initialise.</li>
 * </ol>
 * Rendering is performed asynchronously on a background {@link Task} submitted to the
 * central status-bar executor.
 *
 * @see TableChartH
 * @see TableSample
 * @see TableSerie
 */
public class TableChartV extends XYChart {
    private static final Logger logger = LogManager.getLogger(TableChartV.class);
    private final DateTime maxDate = new DateTime(9999, 1, 1, 0, 0, 0, 0);
    private final CheckBox filterEnabledBox = new CheckBox(I18n.getInstance().getString("plugin.dtrc.dialog.limiterlabel"));
    private final HashMap<TableColumn<TableSample, ?>, String> columnFilter = new HashMap<>();
    private final HashMap<TableColumn<TableSample, ?>, Node> newGraphicNodes = new HashMap<>();
    private final HashMap<TableColumn<TableSample, ?>, String> columnTitles = new HashMap<>();
    private final List<String> listColumnTitles = new ArrayList<>();
    private ChartDataRow singleRow;
    private TableHeaderTable tableHeader;
    private boolean blockDatePickerEvent = false;
    private Boolean showRowSums = false;
    private Boolean showColumnSums = false;
    private FilteredList<TableSample> filteredList;
    private TableSample sumSample;
    /* item 04 C: calculated columns after the row columns, the value index of each column, the quick values */
    private final List<FormulaColumnResult> formulaResults = new ArrayList<>();
    private final Map<TableColumn<TableSample, ?>, Integer> valueColumns = new HashMap<>();
    private int rowColumnCount = 0;
    private String datePattern = "yyyy-MM-dd HH:mm";
    private TableQuickValues<TableSample> quickValues;

    public TableChartV(JEVisDataSource ds, ChartModel chartModel) {
        super(ds, chartModel);
    }

    @Override
    public void createChart(ToolBarSettings toolBarSettings, DataSettings dataSettings, boolean instant) {
        this.chartDataRows = new ArrayList<>();

        if (!instant) {
            Task task = new Task() {
                @Override
                protected Object call() throws Exception {
                    try {
                        showColumnSums(chartModel.isShowColumnSums());
                        showRowSums(chartModel.isShowRowSums());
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

            JEConfig.getStatusBar().addTask(TableChartV.class.getName(), task, taskImage, true);
        } else {
            buildChart(toolBarSettings, dataSettings);
        }
    }

    @Override
    public XYChartSerie generateSerie(Boolean[] changedBoth, ChartDataRow singleRow) throws JEVisException {
        this.singleRow = singleRow;
        TableSerie serie = new TableSerie(chartModel, singleRow, showIcons);

        getHexColors().add(singleRow.getColor());

        /**
         * check if timestamps are in serie
         */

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
     * Builds the table from the current list of {@link XYChartSerie} instances.
     * <p>
     * For each series a {@link TableSerie} is constructed; samples are inserted into
     * the shared {@code tableSamples} map using a composite
     * {@code "timestamp|dataIdentifier"} key for O(1) cross-column lookup.
     * Optional row-sum and column-sum columns are appended at the end.
     * The final table model is passed to the JavaFX Application Thread via a
     * {@link PauseTransition} to allow the table skin to complete its layout.
     * <p>
     * Called from the background task submitted in the chart rendering pipeline.
     */
    @Override
    public void addSeriesToChart() {
        this.columnFilter.clear();
        this.filterEnabledBox.setSelected(chartModel.isFilterEnabled());
        this.filterEnabledBox.selectedProperty().addListener((observable, oldValue, newValue) -> {
            chartModel.setFilterEnabled(newValue);
            for (Map.Entry<TableColumn<TableSample, ?>, String> entry : columnTitles.entrySet()) {
                TableColumn<TableSample, ?> column = entry.getKey();
                String columnTitle = entry.getValue();

                Node newGraphic = newGraphicNodes.get(column);
                if (newValue) {
                    column.setGraphic(newGraphic);
                    column.setText(null);
                } else {
                    column.setText(columnTitle);
                    column.setGraphic(null);
                }
            }
        });

        AlphanumComparator alphanumComparator = new AlphanumComparator();
        xyChartSerieList.sort((o1, o2) -> alphanumComparator.compare(o1.getTableEntryName(), o2.getTableEntryName()));

        try {
            tableHeader.getItems().clear();
            newGraphicNodes.clear();
            columnTitles.clear();
            listColumnTitles.clear();

            Platform.runLater(() -> tableHeader.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY));

            List<TableColumn<TableSample, ?>> tableColumns = new ArrayList<>();
            // Composite key (timestamp + column identifier) for O(1) lookups
            Map<String, TableSample> tableSamples = new HashMap<>();
            Period p = null;
            JEVisObject object = null;
            JEVisSample latestSample = null;

            for (int serieIdx = 0; serieIdx < xyChartSerieList.size(); serieIdx++) {
                XYChartSerie xyChartSerie = xyChartSerieList.get(serieIdx);
                List<JEVisSample> samples = xyChartSerie.getSingleRow().getSamples();

                if (p == null && samples.size() > 1) {
                    try {
                        p = new Period(samples.get(0).getTimestamp(),
                                samples.get(1).getTimestamp());

                        if (!p.equals(Period.ZERO)) {
                            setPeriod(p);
                            latestSample = samples.get(0);
                            object = latestSample.getAttribute().getObject();

                            break;
                        }
                    } catch (Exception e) {
                        logger.error("Could not get period from samples", e);
                    }
                } else if (xyChartSerie.getSingleRow().getDataProcessor() != null && !samples.isEmpty()) {
                    p = CleanDataObject.getPeriodForDate(xyChartSerie.getSingleRow().getDataProcessor(), samples.get(0).getTimestamp());
                    setPeriod(p);
                    latestSample = samples.get(0);
                    object = latestSample.getAttribute().getObject();
                    break;
                } else if (xyChartSerie.getSingleRow().getObject() != null && !samples.isEmpty()) {
                    p = CleanDataObject.getPeriodForDate(xyChartSerie.getSingleRow().getObject(), samples.get(0).getTimestamp());
                    setPeriod(p);
                    latestSample = samples.get(0);
                    object = latestSample.getAttribute().getObject();
                    break;
                } else if (p == null && samples.size() > 1) {
                    try {
                        p = new Period(samples.get(0).getTimestamp(),
                                samples.get(1).getTimestamp());
                        setPeriod(p);
                        latestSample = samples.get(0);
                        object = latestSample.getAttribute().getObject();

                        break;
                    } catch (Exception e) {
                        logger.error("Could not get period from samples", e);
                    }
                } else if (p == null && samples.size() == 1) {
                    try {
                        p = xyChartSerie.getSingleRow().getPeriod();
                        setPeriod(p);
                        latestSample = samples.get(0);
                        object = latestSample.getAttribute().getObject();
                        break;
                    } catch (Exception e) {
                        logger.error("Could not get period from attribute", e);
                    }
                }
            }

            boolean isCounter = CleanDataObject.isCounter(object, latestSample);
            String normalPattern = PeriodHelper.getFormatString(p, isCounter);

            TableColumn<TableSample, DateTime> dateColumn = buildDateColumn(normalPattern);

            Map<String, Double> rowSums = new HashMap<>();
            boolean nameEqualsExistingColumn = false;

            xyChartSerieList.stream().filter(xyChartSerie -> !listColumnTitles.contains(xyChartSerie.getTableEntryName())).forEach(xyChartSerie -> listColumnTitles.add(xyChartSerie.getTableEntryName()));
            /* calculated columns (item 04 C); not in a consolidated table (several rows with the same name) */
            formulaResults.clear();
            valueColumns.clear();
            if (listColumnTitles.size() == xyChartSerieList.size()) {
                formulaResults.addAll(FormulaColumnSupport.evaluate(chartModel, chartDataRows));
            }
            rowColumnCount = listColumnTitles.size();
            int columnCount = rowColumnCount + formulaResults.size();
            datePattern = normalPattern;
            sumSample = new TableSample(maxDate, columnCount);

            for (int serieIdx2 = 0; serieIdx2 < xyChartSerieList.size(); serieIdx2++) {
                XYChartSerie xyChartSerie = xyChartSerieList.get(serieIdx2);
                int index = serieIdx2;

                TableColumn<TableSample, String> column = new TableColumn<>();

                nameEqualsExistingColumn = columnTitles.values().stream().anyMatch(value -> value.equals(xyChartSerie.getTableEntryName()));

                String dataIdentifier = "";

                try {
                    JEVisObject firstParentalDataObject = DataMethods.getFirstParentalDataObject(xyChartSerie.getSingleRow().getObject());
                    JEVisObject parent = firstParentalDataObject.getParent();
                    if (parent != null && listColumnTitles.size() != xyChartSerieList.size()) {
                        dataIdentifier = parent.getName();
                    }
                } catch (Exception e) {
                    logger.error("Could not determine column identifier", e);
                }

                List<JEVisSample> samples = xyChartSerie.getSingleRow().getSamples();

                int columnIndex = listColumnTitles.stream().filter(columnTitle -> columnTitle.equals(xyChartSerie.getTableEntryName())).findFirst().map(listColumnTitles::indexOf).orElse(index);
                if (!nameEqualsExistingColumn) {
                    sumSample.getColumnNumbers().set(columnIndex, 0d);
                    sumSample.getUnits().set(columnIndex, xyChartSerie.getSingleRow().getUnit());
                    sumSample.getColumnNumbersSize().set(columnIndex, 0L);
                    sumSample.isCalculation().set(columnIndex, xyChartSerie.getSingleRow().isCalculation());
                    sumSample.getCalculationObjects().set(columnIndex, xyChartSerie.getSingleRow().getCalculationObject());
                    sumSample.getChartSeries().set(columnIndex, xyChartSerie);
                    sumSample.getNumberFormats().set(columnIndex, xyChartSerie.getNf());
                }

                for (JEVisSample jeVisSample : samples) {
                    try {
                        DateTime ts = jeVisSample.getTimestamp();
                        String sampleKey = ts.toString() + "|" + dataIdentifier;

                        TableSample tableSample = tableSamples.get(sampleKey);

                        if (tableSample == null || (nameEqualsExistingColumn && !tableSample.getColumnIdentifier().equals(dataIdentifier))) {
                            TableSample nts = new TableSample(ts, columnCount);
                            nts.setColumnIdentifier(dataIdentifier);

                            if (!nts.getChartSeries().contains(xyChartSerie)) {
                                nts.getChartSeries().add(xyChartSerie);
                            }

                            updateSample(xyChartSerie.getNf(), sumSample, xyChartSerie, columnIndex, jeVisSample, nts);

                            tableSamples.put(sampleKey, nts);
                            if (!xyChartSerie.getSingleRow().isStringData()) {
                                rowSums.put(sampleKey, jeVisSample.getValueAsDouble());
                            }
                        } else {
                            updateSample(xyChartSerie.getNf(), sumSample, xyChartSerie, columnIndex, jeVisSample, tableSample);
                            if (!tableSample.getChartSeries().contains(xyChartSerie)) {
                                tableSample.getChartSeries().add(xyChartSerie);
                            }

                            if (!xyChartSerie.getSingleRow().isStringData()) {
                                double aDouble = rowSums.getOrDefault(sampleKey, 0d) + jeVisSample.getValueAsDouble();
                                rowSums.put(sampleKey, aDouble);
                            }
                        }
                    } catch (Exception e) {
                        logger.error(e);
                    }
                }

                column.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(param.getValue().getColumnValues().get(columnIndex)));

                Label columnNameLabel = new Label(xyChartSerie.getTableEntryName());
                columnNameLabel.setAlignment(Pos.CENTER);
                HBox nameLabelBox = new HBox(columnNameLabel);
                nameLabelBox.setAlignment(Pos.CENTER);
                TextField filterField = new TextField();
                filterField.setPromptText(I18n.getInstance().getString("plugin.chart.tablev.filter.prompt"));
                String columnTitle = xyChartSerie.getTableEntryName();
                String savedFilterText = chartModel.getFilterTexts().get(columnTitle);
                if (!nameEqualsExistingColumn && chartModel.isFilterEnabled() && savedFilterText != null && !savedFilterText.isEmpty()) {
                    filterField.setText(savedFilterText);
                    columnFilter.put(column, savedFilterText);
                }
                filterField.textProperty().addListener((observable, oldValue, newValue) -> {
                    if (!newValue.equals(oldValue)) {
                        String s = columnFilter.get(column);
                        if (s != null) columnFilter.remove(column);
                        columnFilter.put(column, newValue);
                        chartModel.getFilterTexts().put(columnTitle, newValue);
                        refreshTable();
                    }
                });

                VBox graphicNode = new VBox(nameLabelBox, filterField);

                if (!nameEqualsExistingColumn) {
                    newGraphicNodes.put(column, graphicNode);
                    columnTitles.put(column, xyChartSerie.getTableEntryName());
                }

                if (filterEnabledBox.isSelected()) {
                    tableHeader.skinProperty().addListener((obs, ol, ne) -> {
                        Pane header = (Pane) tableHeader.lookup("TableHeaderRow");
                        header.minHeightProperty().set(35);
                        header.prefHeightProperty().set(35);
                    });
                    column.setGraphic(graphicNode);
                } else {
                    column.setText(xyChartSerie.getTableEntryName());
                }

                column.setCellFactory(new Callback<TableColumn<TableSample, String>, TableCell<TableSample, String>>() {
                    @Override
                    public TableCell<TableSample, String> call(TableColumn<TableSample, String> param) {
                        return new TableCell<TableSample, String>() {

                            @Override
                            protected void updateItem(String item, boolean empty) {
                                super.updateItem(item, empty);

                                if (item != null && !empty) {
                                    try {
                                        String customCSS = null;
                                        if (xyChartSerie.getSingleRow() != null && xyChartSerie.getSingleRow().getCustomCSS() != null) {
                                            customCSS = xyChartSerie.getSingleRow().getCustomCSS();
                                        }

                                        setText(item);
                                        setStyle("-fx-alignment: CENTER-RIGHT;");
                                        setTooltip(null);

                                        if (getTableRow() != null && getTableRow().getItem() != null) {
                                            TableSample tableSample = (TableSample) getTableRow().getItem();

                                            if (showRowSums && tableSample.equals(sumSample)) {
                                                setStyle("-fx-alignment: CENTER-RIGHT; -fx-font-weight: bold;");
                                            } else if (xyChartSerie.getSampleMap() != null && tableSample.getTimeStamp() != null) {
                                                /* R12: estimated values lighter and italic, the mark text as tooltip */
                                                JEVisSample shown = xyChartSerie.getSampleMap().get(tableSample.getTimeStamp());
                                                ValueMarks marks = shown == null || xyChartSerie.getSingleRow() == null ? ValueMarks.NONE
                                                        : MarkStyle.marks(shown.getNote(), xyChartSerie.getSingleRow().isShowEstimated());
                                                if (!marks.isEmpty()) {
                                                    if (marks.isEstimated()) setStyle(getStyle() + MarkStyle.ESTIMATED_CELL_STYLE);
                                                    setTooltip(new Tooltip(MarkStyle.tag(marks, MarkStyle.language()) + "\n" + MarkStyle.text(marks, xyChartSerie.getSingleRow().getObject())));
                                                }
                                            }
                                        }

                                        if (customCSS != null) {
                                            setStyle(getStyle() + customCSS);
                                        }

                                    } catch (Exception e) {
                                        logger.error(e);
                                    }
                                } else {
                                    /* recycled cells below the last row must not keep the text of an earlier row */
                                    setText(null);
                                    setGraphic(null);
                                    setStyle(null);
                                    setTooltip(null);
                                }
                            }

                        };
                    }
                });

                if (!nameEqualsExistingColumn) {
                    tableColumns.add(column);
                    valueColumns.put(column, columnIndex);
                }
            }

            /* item 04 C: calculated columns after the rows; they have their own column sum but do not count in the
             * sum column (they come from rows of the same chart and would count twice) */
            for (int k = 0; k < formulaResults.size(); k++) {
                FormulaColumnResult result = formulaResults.get(k);
                FormulaColumnDefinition definition = chartModel.getFormulaColumns().get(k);
                int index = rowColumnCount + k;
                NumberFormat formulaNf = formulaFormat(definition);
                String unit = result.getUnit() != null ? result.getUnit().trim() : "";
                sumSample.getNumberFormats().set(index, formulaNf);
                for (ChartSample chartSample : result.getSamples()) {
                    if (!(chartSample.getValue() instanceof Number)) continue;
                    double value = ((Number) chartSample.getValue()).doubleValue();
                    String sampleKey = chartSample.getTimestamp().toString() + "|";
                    TableSample tableSample = tableSamples.get(sampleKey);
                    if (tableSample == null) {
                        tableSample = new TableSample(chartSample.getTimestamp(), columnCount);
                        tableSamples.put(sampleKey, tableSample);
                    }
                    tableSample.getColumnValues().set(index, unit.isEmpty() ? formulaNf.format(value) : formulaNf.format(value) + " " + unit);
                    tableSample.getColumnNumbers().set(index, value);
                    tableSample.getColumnNumbersSize().set(index, 1L);
                    tableSample.getNumberFormats().set(index, formulaNf);
                    tableSample.setNumeric(index);
                    if (showSum || showRowSums || showColumnSums) {
                        sumSample.getColumnNumbers().set(index, sumSample.getColumnNumbers().get(index) + value);
                        sumSample.getColumnNumbersSize().set(index, sumSample.getColumnNumbersSize().get(index) + 1);
                    }
                }
                TableColumn<TableSample, String> formulaColumn = buildFormulaColumn(index, definition, unit);
                tableColumns.add(formulaColumn);
                valueColumns.put(formulaColumn, index);
            }

            Map<Integer, JEVisObject> calculations = new HashMap<>();
            if (showSum || showRowSums || showColumnSums) {
                if (showSum) {
                    showRowSums = true;
                    showColumnSums = true;
                }


                QuantityUnits qu = new QuantityUnits();

                List<Double> columnNumbers = sumSample.getColumnNumbers();
                for (int i = 0; i < columnNumbers.size(); i++) {
                    sumSample.getColumnValues().set(i, columnTotalText(i, qu, calculations));
                }

                if (showRowSums) {
                    String sumKey = sumSample.getUuid().toString();
                    tableSamples.put(sumKey, sumSample);
                    rowSums.put(sumKey, sumSample.getColumnNumbers().subList(0, rowColumnCount).stream().mapToDouble(aDouble -> aDouble).sum());
                }

                if (showColumnSums) {
                    tableSamples.forEach((key, tableSample) -> {
                        Double rowSum = rowSums.getOrDefault(key, 0d);
                        if (!xyChartSerieList.get(0).getSingleRow().getUnit().toString().isEmpty()) {
                            tableSample.getColumnValues().add(nf.format(rowSum) + " " + xyChartSerieList.get(0).getSingleRow().getUnit());
                        } else {
                            tableSample.getColumnValues().add(nf.format(rowSum));
                        }
                    });
                }

                if (showColumnSums) {
                    TableColumn<TableSample, String> column = new TableColumn<>((I18n.getInstance().getString("plugin.graph.table.sum")));
                    column.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(param.getValue().getColumnValues().get(param.getValue().getColumnValues().size() - 1)));

                    column.setCellFactory(new Callback<TableColumn<TableSample, String>, TableCell<TableSample, String>>() {
                        @Override
                        public TableCell<TableSample, String> call(TableColumn<TableSample, String> param) {
                            return new TableCell<TableSample, String>() {
                                @Override
                                protected void updateItem(String item, boolean empty) {
                                    super.updateItem(item, empty);

                                    if (!empty) {
                                        try {
                                            setText(item);
                                            setStyle("-fx-alignment: CENTER-RIGHT; -fx-font-weight: bold;");
                                        } catch (Exception e) {
                                            logger.error(e);
                                        }
                                    } else {
                                        setText(null);
                                        setGraphic(null);
                                        setStyle(null);
                                    }
                                }

                            };
                        }
                    });

                    tableColumns.add(column);
                }
            }

            tableColumns.add(0, dateColumn);

            if (nameEqualsExistingColumn) {
                TableColumn<TableSample, String> identifierColumn = new TableColumn<>();
                identifierColumn.setStyle("-fx-alignment: CENTER;");
                identifierColumn.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(param.getValue().getColumnIdentifier()));
                String identifierColumnTitle = I18n.getInstance().getString("plugin.graph.table.column.identifier");

                Label columnNameLabel = new Label(identifierColumnTitle);
                columnNameLabel.setAlignment(Pos.CENTER);
                HBox nameLabelBox = new HBox(columnNameLabel);
                nameLabelBox.setAlignment(Pos.CENTER);
                TextField filterBox = new TextField();
                filterBox.setPromptText(I18n.getInstance().getString("plugin.chart.tablev.filter.prompt"));
                String savedFilterText = chartModel.getFilterTexts().get(identifierColumnTitle);
                if (chartModel.isFilterEnabled() && savedFilterText != null && !savedFilterText.isEmpty()) {
                    filterBox.setText(savedFilterText);
                    columnFilter.put(identifierColumn, savedFilterText);
                }
                filterBox.textProperty().addListener((observable, oldValue, newValue) -> {
                    if (!newValue.equals(oldValue)) {
                        String s = columnFilter.get(identifierColumn);
                        if (s != null) columnFilter.remove(identifierColumn);
                        columnFilter.put(identifierColumn, newValue);
                        chartModel.getFilterTexts().put(identifierColumnTitle, newValue);
                        refreshTable();
                    }
                });

                VBox graphicNode = new VBox(nameLabelBox, filterBox);
                graphicNode.setMinHeight(nameLabelBox.getLayoutBounds().getHeight() + filterBox.getLayoutBounds().getHeight());

                newGraphicNodes.put(identifierColumn, graphicNode);

                if (filterEnabledBox.isSelected()) {
                    identifierColumn.setGraphic(graphicNode);
                } else {
                    identifierColumn.setText(identifierColumnTitle);
                }

                columnTitles.put(identifierColumn, identifierColumnTitle);
                tableColumns.add(1, identifierColumn);
            }

            ObservableList<TableSample> values = FXCollections.observableArrayList(tableSamples.values());
            values.sort((o1, o2) -> DateTimeComparator.getInstance().compare(o1.getTimeStamp(), o2.getTimeStamp()));

            filteredList = new FilteredList<>(values, s -> true);

            tableHeader.setItems(filteredList);

            createCalculations(calculations, values);

            if (!columnFilter.isEmpty()) {
                refreshTable();
            }

            Platform.runLater(() -> {
                tableHeader.getColumns().clear();
                tableHeader.getColumns().addAll(tableColumns);
                tableHeader.autoFitTable();
                if (tableHeader != null && tableHeader.getSkin() != null && !columnTitles.isEmpty()) {
                    TableViewUtils.addCustomTableMenu(tableHeader, columnTitles);
                }

                // Brief delay so the table skin has time to initialize before forcing a column refresh
                PauseTransition columnRefreshDelay = new PauseTransition(Duration.millis(200));
                columnRefreshDelay.setOnFinished(e -> {
                    if (!tableHeader.getColumns().isEmpty()) {
                        TableColumn<?, ?> firstCol = (TableColumn<?, ?>) tableHeader.getColumns().get(0);
                        firstCol.setVisible(false);
                        firstCol.setVisible(true);
                    }
                });
                columnRefreshDelay.play();
            });

            tableHeader.getVisibleLeafColumns().addListener((ListChangeListener) change -> {
                if (tableHeader != null && tableHeader.getSkin() != null && !columnTitles.isEmpty()) {
                    TableViewUtils.addCustomTableMenu(tableHeader, columnTitles);
                }
            });

        } catch (Exception e) {
            logger.error("Error while adding Series to chart", e);
        }
    }

    /**
     * Resolves and executes EnPI calculation objects for the current time range.
     * <p>
     * Each entry in {@code enpis} is run as a separate background {@link Task}.
     * Computed results are appended to {@code values} and then inserted into the table.
     *
     * @param enpis  map from column index to the JEVis calculation object to execute
     * @param values the shared observable list that backs the table view
     */
    private void createCalculations(Map<Integer, JEVisObject> enpis, ObservableList<TableSample> values) {
        for (Map.Entry<Integer, JEVisObject> entry : enpis.entrySet()) {
            Task<Void> task = new Task<Void>() {
                @Override
                protected Void call() throws Exception {
                    try {
                        CalcJobFactory calcJobCreator = new CalcJobFactory();

                        CalcJob calcJob = calcJobCreator.getCalcJobForTimeFrame(new SampleHandler(), singleRow.getObject().getDataSource(), entry.getValue(),
                                singleRow.getSelectedStart(), singleRow.getSelectedEnd(), true);
                        List<JEVisSample> results = calcJob.getResults();
                        XYChartSerie serie = xyChartSerieList.get(entry.getKey());
                        JEVisUnit unit = serie.getSingleRow().getUnit();

                        if (results.size() == 1) {
                            Platform.runLater(() -> {
                                try {
                                    values.get(values.size() - 1).getColumnValues().set(entry.getKey(), serie.getNf().format(results.get(0).getValueAsDouble()) + " " + unit);
                                } catch (Exception e) {
                                    logger.error("Couldn't get calculation result");
                                }
                            });
                        } else {
                            values.get(values.size() - 1).getColumnValues().set(entry.getKey(), "- " + unit);
                        }
                    } catch (Exception e) {
                        failed();
                    } finally {
                        succeeded();
                        Platform.runLater(tableHeader::refresh);
                    }
                    return null;
                }
            };
            JEConfig.getStatusBar().addTask(TableChartV.class.getName(), task, TableChartV.taskImage, true);
        }
    }

    /**
     * Reapplies all active column filters to the table's {@link FilteredList}.
     * <p>
     * Called whenever the user changes a filter field. The predicate checks every
     * active filter entry in {@code columnFilter} against the corresponding cell value
     * of each {@link TableSample}.
     */
    private void refreshTable() {
        filteredList.setPredicate(tableSample -> {
            boolean showTableSample = true;

            if (tableSample.equals(this.sumSample)) {
                return showTableSample;
            }

            for (Map.Entry<TableColumn<TableSample, ?>, String> entry : columnFilter.entrySet()) {
                TableColumn<TableSample, ?> column = entry.getKey();
                int columnIndex = tableHeader.getColumns().indexOf(column) - 1;
                boolean consolidatedTable = !tableSample.getColumnIdentifier().isEmpty();

                if (consolidatedTable) {
                    columnIndex--;
                }

                String columnFilterValue = entry.getValue();
                if (columnFilterValue == null || columnFilterValue.isEmpty()) continue;

                String columnValue;

                if (consolidatedTable && columnIndex == -1) {
                    columnValue = tableSample.getColumnIdentifier();
                } else {
                    try {
                        Number parse = nf.parse(tableSample.getColumnValues().get(columnIndex));
                        Number parseFilter = nf.parse(columnFilterValue);
                        columnValue = parse.toString();
                        columnFilterValue = parseFilter.toString();
                    } catch (Exception e) {
                        try {
                            columnValue = tableSample.getColumnValues().get(columnIndex); //TableSample has no date column
                        } catch (Exception e1) {
                            columnValue = "";
                            logger.error(e1);
                        }
                    }
                }

                if (!columnValue.toLowerCase().contains(columnFilterValue.toLowerCase())) {
                    showTableSample = false;
                    break;
                }
            }
            return showTableSample;
        });

        List<Double> columnValues = sumSample.getColumnNumbers();
        for (int i = 0; i < columnValues.size(); i++) {
            columnValues.set(i, 0d);
            sumSample.getColumnNumbersSize().set(i, 0L);
        }

        filteredList.forEach(tableSample -> {
            if (!tableSample.equals(sumSample)) {
                List<Double> columnNumbers = tableSample.getColumnNumbers();
                for (int i = 0; i < columnNumbers.size(); i++) {
                    /* calculated columns count only their values */
                    if (i >= rowColumnCount && !tableSample.isNumeric(i)) continue;
                    Double aDouble = columnNumbers.get(i);
                    sumSample.getColumnNumbers().set(i, sumSample.getColumnNumbers().get(i) + aDouble);
                    sumSample.getColumnNumbersSize().set(i, sumSample.getColumnNumbersSize().get(i) + 1);
                }
            }
        });

        QuantityUnits qu = new QuantityUnits();

        List<Double> columnNumbers = sumSample.getColumnNumbers();
        Map<Integer, JEVisObject> calculations = new HashMap<>();
        for (int i = 0; i < columnNumbers.size(); i++) {
            sumSample.getColumnValues().set(i, columnTotalText(i, qu, calculations));
        }

        createCalculations(calculations, filteredList);

        tableHeader.refresh();
    }

    private void updateSample(NumberFormat nf, TableSample sumSample, XYChartSerie xyChartSerie,
                              int index, JEVisSample jeVisSample, TableSample nts) throws JEVisException {
        if (!xyChartSerie.getSingleRow().isStringData()) {
            if (!xyChartSerie.getSingleRow().getUnit().toString().isEmpty()) {
                nts.getColumnValues().set(index, nf.format(jeVisSample.getValueAsDouble()) + " " + xyChartSerie.getSingleRow().getUnit());
                nts.getUnits().set(index, xyChartSerie.getSingleRow().getUnit());
            } else {
                nts.getColumnValues().set(index, nf.format(jeVisSample.getValueAsDouble()));
            }
            nts.getColumnNumbers().set(index, jeVisSample.getValueAsDouble());
            nts.setNumeric(index);
            nts.getColumnNumbersSize().set(index, nts.getColumnNumbersSize().get(index) + 1);
            nts.getNumberFormats().set(index, nf);
            boolean isCalculation = xyChartSerie.getSingleRow().isCalculation();
            if (isCalculation) {
                nts.isCalculation().set(index, true);
                nts.getCalculationObjects().set(index, xyChartSerie.getSingleRow().getCalculationObject());
            }


            if (showSum || showRowSums || showColumnSums) {
                Double oldValue = sumSample.getColumnNumbers().get(index);
                if (oldValue != null) {
                    sumSample.getColumnNumbers().set(index, oldValue + jeVisSample.getValueAsDouble());
                    sumSample.getColumnNumbersSize().set(index, sumSample.getColumnNumbersSize().get(index) + 1);
                } else sumSample.getColumnNumbers().set(index, jeVisSample.getValueAsDouble());
            }
        } else {
            if (!xyChartSerie.getSingleRow().getUnit().toString().isEmpty()) {
                nts.getColumnValues().set(index, jeVisSample.getValueAsString() + " " + xyChartSerie.getSingleRow().getUnit());
                nts.getUnits().set(index, xyChartSerie.getSingleRow().getUnit());
            } else {
                nts.getColumnValues().set(index, jeVisSample.getValueAsString());
            }
        }
    }

    /**
     * The text of the sum line of a column: the sum for quantities (and calculated columns that add up), otherwise the
     * average; calculations get their own result later ({@link #createCalculations}).
     */
    private String columnTotalText(int i, QuantityUnits qu, Map<Integer, JEVisObject> calculations) {
        Double v = sumSample.getColumnNumbers().get(i);
        Long size = sumSample.getColumnNumbersSize().get(i);
        NumberFormat nf = sumSample.getNumberFormats().get(i);

        if (i >= rowColumnCount) {
            int k = i - rowColumnCount;
            if (k >= formulaResults.size() || size == null || size == 0) return "";
            FormulaColumnResult result = formulaResults.get(k);
            double total = FormulaColumnSupport.isSummable(result) ? v : v / size;
            String unit = result.getUnit() != null ? result.getUnit().trim() : "";
            return unit.isEmpty() ? nf.format(total) : nf.format(total) + " " + unit;
        }

        JEVisUnit unit = sumSample.getUnits().get(i);
        boolean isCalculation = sumSample.isCalculation().get(i);

        if (unit != null && !unit.toString().isEmpty()) {
            boolean isQuantity = qu.isQuantityUnit(unit);
            isQuantity = qu.isQuantityIfCleanData(sumSample.getChartSeries().get(i).getSingleRow().getAttribute(), isQuantity);

            if (!isQuantity) {
                v = v / size;
                if (isCalculation) {
                    calculations.put(i, sumSample.getCalculationObjects().get(i));
                }
            }

            return nf.format(v) + " " + unit;
        } else {
            return nf.format(v);
        }
    }

    /**
     * Decimals of a calculated column: its own, else those of its first row in this chart.
     */
    private NumberFormat formulaFormat(FormulaColumnDefinition definition) {
        NumberFormat format = NumberFormat.getNumberInstance();
        java.text.NumberFormat digits;
        if (definition.getDecimalDigits() > -1) {
            digits = org.jevis.commons.object.ValueFormat.numberFormat(definition.getDecimalDigits());
        } else {
            digits = chartModel.getNumberFormat(FormulaColumnSupport.firstReferencedRow(definition.getExpression(), chartDataRows));
        }
        format.setMinimumFractionDigits(digits.getMinimumFractionDigits());
        format.setMaximumFractionDigits(digits.getMaximumFractionDigits());
        return format;
    }

    /**
     * The column of a calculated column: heading "ƒ name [unit]", the readable formula as tooltip.
     */
    private TableColumn<TableSample, String> buildFormulaColumn(int index, FormulaColumnDefinition definition, String unit) {
        TableColumn<TableSample, String> column = new TableColumn<>();
        Label heading = new Label(FormulaColumnSupport.header(definition.getName(), unit));
        heading.setTooltip(new Tooltip(I18n.getInstance().getString("plugin.graph.formula.tooltip",
                FormulaColumnSupport.readable(definition.getExpression(), chartDataRows))));
        column.setGraphic(heading);
        column.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(param.getValue().getColumnValues().get(index)));
        column.setCellFactory(param -> new TableCell<TableSample, String>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (item == null || empty) {
                    setText(null);
                    setStyle(null);
                    return;
                }
                setText(item);
                boolean sumLine = getTableRow() != null && getTableRow().getItem() != null && getTableRow().getItem().equals(sumSample);
                setStyle(sumLine ? "-fx-alignment: CENTER-RIGHT; -fx-font-weight: bold;" : "-fx-alignment: CENTER-RIGHT;");
            }
        });
        return column;
    }

    /**
     * @return the bar with the quick values of the selected cells, below the table
     */
    public Node getQuickValueBar() {
        return quickValues != null ? quickValues.getBar() : null;
    }

    private TableColumn<TableSample, DateTime> buildDateColumn(String normalPattern) {
        TableColumn<TableSample, DateTime> column = new TableColumn<>(I18n.getInstance().getString("plugin.alarm.table.date"));
        column.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(param.getValue().getTimeStamp()));

        column.setCellFactory(new Callback<TableColumn<TableSample, DateTime>, TableCell<TableSample, DateTime>>() {
            @Override
            public TableCell<TableSample, DateTime> call(TableColumn<TableSample, DateTime> param) {
                return new TableCell<TableSample, DateTime>() {

                    @Override
                    protected void updateItem(DateTime item, boolean empty) {
                        super.updateItem(item, empty);

                        if (item == null || empty) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            try {
                                if (item.equals(maxDate)) {
                                    setStyle("-fx-alignment: CENTER-RIGHT; -fx-font-weight: bold;");
                                    setText(I18n.getInstance().getString("plugin.graph.table.sum"));
                                } else {
                                    setStyle("-fx-alignment: CENTER-RIGHT;");
                                    if (workDays.getWorkdayEnd().isBefore(workDays.getWorkdayStart())) {
                                        DateTime modDateTime = item.plusDays(1);
                                        setText(modDateTime.toString(normalPattern));
                                    } else {
                                        setText(item.toString(normalPattern));
                                    }
                                }
                            } catch (Exception e) {
                                logger.error(e);
                            }
                        }
                    }
                };
            }
        });
        return column;
    }

    @Override
    public void generateYAxis() {
    }

    public ChartDataRow getSingleRow() {
        return singleRow;
    }

    public boolean isBlockDatePickerEvent() {
        return blockDatePickerEvent;
    }

    public void setBlockDatePickerEvent(boolean blockDatePickerEvent) {
        this.blockDatePickerEvent = blockDatePickerEvent;
    }

    public TableHeaderTable getTableHeader() {
        return tableHeader;
    }

    @SuppressWarnings("unchecked")
    public void setTableHeader(TableHeaderTable tableHeader) {
        this.tableHeader = tableHeader;
        this.tableHeader.getColumns().clear();
        /* item 04 C: cell selection with quick values and Ctrl+C */
        this.quickValues = new TableQuickValues<>((TableView<TableSample>) tableHeader, new TableQuickValues.CellSource<TableSample>() {
            private Integer index(TableSample item, TableColumn<TableSample, ?> column) {
                if (item == null || item.equals(sumSample)) return null;
                Integer index = valueColumns.get(column);
                return index != null && item.isNumeric(index) ? index : null;
            }

            @Override
            public Double number(TableSample item, TableColumn<TableSample, ?> column) {
                Integer index = index(item, column);
                return index != null ? item.getColumnNumbers().get(index) : null;
            }

            @Override
            public String unit(TableSample item, TableColumn<TableSample, ?> column) {
                Integer index = index(item, column);
                if (index == null) return "";
                if (index >= rowColumnCount) {
                    FormulaColumnResult result = formulaResults.get(index - rowColumnCount);
                    return result.getUnit() != null ? result.getUnit() : "";
                }
                JEVisUnit unit = item.getUnits().get(index);
                return unit != null ? unit.toString() : "";
            }

            @Override
            public String copyNumber(TableSample item, TableColumn<TableSample, ?> column, double value) {
                Integer index = index(item, column);
                return index != null ? item.getNumberFormats().get(index).format(value) : null;
            }

            @Override
            public String text(TableSample item, TableColumn<TableSample, ?> column) {
                Object data = column.getCellData(item);
                if (data instanceof DateTime) {
                    return data.equals(maxDate) ? I18n.getInstance().getString("plugin.graph.table.sum") : ((DateTime) data).toString(datePattern);
                }
                return null;
            }
        }, nf);
    }

    public void showRowSums(Boolean showRowSums) {
        this.showRowSums = showRowSums;
    }

    public void showColumnSums(Boolean showColumnSums) {
        this.showColumnSums = showColumnSums;
    }

    public CheckBox getFilterEnabledBox() {
        return filterEnabledBox;
    }
}
