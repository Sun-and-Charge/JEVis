/**
 * Copyright (C) 2015 Envidatec GmbH <info@envidatec.com>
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
package org.jevis.jeconfig.plugin.charts;

import org.jevis.jeconfig.application.Chart.ChartPluginElements.Boxes.AnalysesComboBox;
import org.jevis.jeconfig.application.navigation.Sites;

import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TextArea;
import com.google.common.util.concurrent.AtomicDouble;
import de.gsi.chart.axes.AxisMode;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.concurrent.Service;
import javafx.concurrent.Task;
import javafx.concurrent.Worker;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.utils.AlphanumComparator;
import org.jevis.jeconfig.Constants;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.Plugin;
import org.jevis.jeconfig.application.Chart.AnalysisTimeFrame;
import org.jevis.jeconfig.application.Chart.ChartElements.*;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.DataPointNoteDialog;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.DataPointTableViewPointer;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.TableTopDatePicker;
import org.jevis.jeconfig.application.Chart.ChartType;
import org.jevis.jeconfig.application.Chart.Charts.*;
import org.jevis.jeconfig.application.ui.Notify;
import org.jevis.jeconfig.application.Chart.TimeFrame;
import org.jevis.jeconfig.application.Chart.data.*;
import org.jevis.jeconfig.application.tools.JEVisHelp;
import org.jevis.jeconfig.dialog.*;
import org.jevis.jeconfig.plugin.AnalysisRequest;
import org.joda.time.DateTime;
import org.joda.time.Period;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Main chart/analysis plugin for JEConfig.
 *
 * <p>Manages the full chart rendering lifecycle:
 * <ul>
 *   <li>Loading and persisting analysis configurations via {@link AnalysisHandler}</li>
 *   <li>Creating and laying out chart UI components for all {@link ChartType} variants</li>
 *   <li>Coordinating asynchronous data loading through the central {@link org.jevis.jeconfig.application.statusbar.Statusbar} task queue</li>
 *   <li>Cross-chart interactions (linked zoom, mouse-over pointer, note dialogs)</li>
 *   <li>Export to CSV, PDF, and image formats</li>
 *   <li>Optional auto-reload timer via {@link Service}</li>
 * </ul>
 *
 * <p><b>Thread safety:</b> All UI mutations must occur on the JavaFX Application Thread.
 * Background chart rendering tasks are submitted to the Statusbar executor; post-processing
 * runs on the FX thread via {@link #runFinalUpdates()}.
 *
 * @author Florian Simon {@literal <florian.simon@envidatec.com>}
 */
public class ChartPlugin implements Plugin, Sites.SiteAware {

    private static final Logger logger = LogManager.getLogger(ChartPlugin.class);
    public static String PLUGIN_NAME = "Graph Plugin";
    public static String ANALYSIS_CLASS = "Analysis";
    public static String JOB_NAME = "Chart Update";

    /**
     * Height factor subtracted per chart when computing available chart area.
     */
    private static final double HEATMAP_HEIGHT_FACTOR = 8.5;
    /**
     * Minimum height reserved for table header rows (caption + borders).
     */
    private static final double MIN_TABLE_HEADER_HEIGHT = 30.0;
    /**
     * Approximate height per data row in a table chart.
     */
    private static final double MIN_TABLE_ROW_HEIGHT = 25.0;
    /**
     * Minimum auto-size height for normal (non-logical) charts.
     */
    private static final double AUTO_MIN_SIZE_NORMAL = 240.0;
    /**
     * Minimum auto-size height for logical charts.
     */
    private static final double AUTO_MIN_SIZE_LOGICAL = 50.0;

    private final DoubleProperty zoomDurationMillis = new SimpleDoubleProperty(750.0);
    private final ToolBarView toolBarView;
    private final AnalysisHandler analysisHandler = new AnalysisHandler();
    private final FavoriteAnalysisHandler favoriteAnalysisHandler = new FavoriteAnalysisHandler();
    private final XYChartAxisAligner axisAligner = new XYChartAxisAligner();
    private final DataModel dataModel;
    private final StringProperty name = new SimpleStringProperty("Graph");
    private final StringProperty id = new SimpleStringProperty("*NO_ID*");
    private final String tooltip = I18n.getInstance().getString("pluginmanager.graph.tooltip");
    private final ScrollPane sp = new ScrollPane();
    private final VBox vBox = new VBox();
    private org.jevis.jeconfig.application.navigation.OverviewPane overview;
    private final BorderPane border = new BorderPane(sp);

    private final HashMap<Integer, Chart> allCharts = new HashMap<>();
    private final Image taskImage = JEConfig.getImage(Icon.PNG_CHART);
    private final DataSettings dataSettings;
    Map<Chart, List<ChartDataRow>> dataRowMap = new TreeMap<Chart, List<ChartDataRow>>() {
        @Override
        public Comparator<? super Chart> comparator() {
            return new ChartComparator();
        }
    };
    private JEVisDataSource ds;
    private ToolBar toolBar;
    private boolean firstStart = true;
    private Double xAxisLowerBound;
    private Double xAxisUpperBound;
    private boolean zoomed = false;
    private boolean periodInfoRegistered = false;
    private boolean temporary = false;
    private WorkDays workDays;
    private long finalSeconds = 60L;
    private final Service<Void> service = new Service<Void>() {
        @Override
        protected Task<Void> createTask() {
            return new Task<Void>() {
                @Override
                protected Void call() {
                    try {
                        TimeUnit.SECONDS.sleep(finalSeconds);
                        Platform.runLater(() -> {
                            handleRequest(Constants.Plugin.Command.RELOAD);
                        });

                    } catch (InterruptedException e) {
                        logger.warn("Reload Service stopped.");
                        cancelled();
                    }
                    succeeded();

                    return null;
                }
            };
        }
    };

    public ChartPlugin(JEVisDataSource ds, String newName) {
        this.dataModel = new DataModel();
        this.dataSettings = new DataSettings();
        this.toolBarView = new ToolBarView(dataModel, ds, this);
        this.dataSettings.setCurrentAnalysisProperty(toolBarView.getAnalysesComboBox().valueProperty());

        this.dataSettings.setAnalysisTimeFrame(new AnalysisTimeFrame(ds, this, TimeFrame.TODAY));

        getToolbar();

        this.vBox.setStyle("-fx-faint-focus-color: transparent; -fx-focus-color: transparent;");
        /* charts as panels on the page background (J25.5) */
        this.vBox.getStyleClass().add("suc-analysis-charts");
        this.sp.setStyle("-fx-faint-focus-color: transparent; -fx-focus-color: transparent;");
        this.sp.setFitToWidth(true);
        this.sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        this.sp.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);

        this.ds = ds;
        this.name.set(newName);

        // Debounce resize events — rapid changes during window drag fire a single update after 200 ms
        PauseTransition resizeDebounce = new PauseTransition(Duration.millis(200));
        resizeDebounce.setOnFinished(e -> {
            if (dataModel.getChartModels() == null || dataModel.getChartModels().isEmpty()) return;
            boolean hasHeatMap = dataModel.getChartModels().stream()
                    .anyMatch(m -> m.getChartType() == ChartType.HEAT_MAP);
            if (hasHeatMap) {
                update();
            } else {
                autoSize();
            }
        });
        border.heightProperty().addListener((observable, oldValue, newValue) -> {
            if (!oldValue.equals(0.0) && dataModel.getChartModels() != null && !dataModel.getChartModels().isEmpty()) {
                resizeDebounce.playFromStart();
            }
        });
        border.widthProperty().addListener((observable, oldValue, newValue) -> {
            if (!oldValue.equals(0.0) && dataModel.getChartModels() != null && !dataModel.getChartModels().isEmpty()) {
                resizeDebounce.playFromStart();
            }
        });

//        border.setStyle("-fx-background-color: " + Constants.Color.LIGHT_GREY2 + "; -fx-faint-focus-color: transparent; -fx-focus-color: transparent;");

        dataSettings.currentAnalysisProperty().addListener((observableValue, jeVisObject, t1) -> {
            if (t1 != null) {

                dataSettings.setWorkDays(new WorkDays(t1));
                analysisHandler.loadDataModel(t1, dataModel);

                update();
            }
        });


    }

    @Override
    public String getClassName() {
        return PLUGIN_NAME;
    }

    @Override
    public void siteChanged() {
        /* refresh the analysis list for the new site (the overview follows the site itself); without the selection
         * listener, so re-selecting the open analysis does not load it again */
        if (firstStart) return;
        toolBarView.removeAnalysisComboBoxListener();
        try {
            toolBarView.getAnalysesComboBox().updateListAnalyses();
        } finally {
            toolBarView.addAnalysisComboBoxListener();
        }
    }

    @Override
    public void setHasFocus() {

        if (firstStart) {
            firstStart = false;

            Platform.runLater(() -> toolBarView.getAnalysesComboBox().updateListAnalyses());
            showOverview();
        }
    }

    /**
     * Shows the overview page of the analyses (J25.5 stage 4): search, site, favourites, recently opened, all
     * analyses by site; "Neue Analyse" and the load dialog with time frame as actions.
     */
    public void showOverview() {
        if (overview == null) {
            Button newAnalysis = new Button(I18n.getInstance().getString("plugin.graph.analysis.new"));
            newAnalysis.setOnAction(event -> handleRequest(Constants.Plugin.Command.NEW));
            Button loadDialog = new Button(org.jevis.jeconfig.application.navigation.PluginSidebar.text(
                    "plugin.graph.analysis.loadwithperiod", "Mit Zeitraum laden …", "Load with period …"));
            loadDialog.setOnAction(event -> openDialog());
            overview = new org.jevis.jeconfig.application.navigation.OverviewPane(ds, ANALYSIS_CLASS,
                    I18n.getInstance().getString("plugin.graph.title"), this::selectAnalysis, newAnalysis, loadDialog);
        }
        this.sp.setContent(overview);
        overview.refresh();
        overview.focusSearch();
    }

    /** opens the analysis with the current time frame and aggregation, as a selection in the analysis list */
    private void selectAnalysis(JEVisObject analysis) {
        AnalysesComboBox box = toolBarView.getAnalysesComboBox();
        Thread waiter = new Thread(() -> {
            for (int i = 0; i < 50 && !box.getItems().contains(analysis); i++) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    return;
                }
            }
            Platform.runLater(() -> {
                if (analysis.equals(box.getSelectionModel().getSelectedItem())) {
                    /* the same analysis again: show it again instead of the overview */
                    handleRequest(Constants.Plugin.Command.RELOAD);
                } else {
                    box.getSelectionModel().select(analysis);
                }
            });
        }, "open-analysis");
        waiter.setDaemon(true);
        waiter.start();
    }

    /**
     * Factory method: creates the concrete {@link Chart} implementation for the given model's {@link ChartType}.
     *
     * @param ds         active JEVis data source
     * @param chartModel model describing the chart to construct
     * @return a new chart instance ready to have data loaded via {@code createChart()}
     */
    public static Chart getChart(JEVisDataSource ds, ChartModel chartModel) {

        switch (chartModel.getChartType()) {
            case LOGICAL:
                return new LogicalChart(ds, chartModel);
            default:
            case LINE:
                return new LineChart(ds, chartModel);
            case BAR:
                return new BarChart(ds, chartModel);
            case COLUMN:
                return new ColumnChart(ds, chartModel);
            case STACKED_COLUMN:
                return new StackedColumnChart(ds, chartModel);
            case BUBBLE:
                return new BubbleChart(ds, chartModel);
            case SCATTER:
                return new ScatterChart(ds, chartModel);
            case PIE:
                return new PieChart(ds, chartModel);
            case TABLE:
                return new TableChart(ds, chartModel);
            case TABLE_V:
                return new TableChartV(ds, chartModel);
            case TABLE_H:
                return new TableChartH(ds, chartModel);
            case HEAT_MAP:
                return new HeatMapChart(ds, chartModel);
            case AREA:
                return new AreaChart(ds, chartModel);
            case STACKED_AREA:
                return new StackedAreaChart(ds, chartModel);
            case REGRESSION:
                return new RegressionChart(ds, chartModel);
        }
    }

    @Override
    public String getName() {
        return name.get();
    }

    @Override
    public void setName(String value) {
        name.set(value);
    }

    @Override
    public StringProperty nameProperty() {
        return name;
    }

    @Override
    public String getUUID() {
        return id.get();
    }

    @Override
    public void setUUID(String newid) {
        id.set(newid);
    }

    @Override
    public String getToolTip() {
        return tooltip;
    }

    @Override
    public StringProperty uuidProperty() {
        return id;
    }

    @Override
    public Node getMenu() {
        return null;
    }

    @Override
    public Node getToolbar() {
        if (toolBar == null) {
            toolBar = toolBarView.getToolbar();
        }
        return toolBar;
    }

    @Override
    public void updateToolbar() {
        toolBarView.updateLayout();
    }

    @Override
    public JEVisDataSource getDataSource() {
        return ds;
    }

    @Override
    public void setDataSource(JEVisDataSource ds) {
        this.ds = ds;
    }

    @Override
    public boolean supportsRequest(int cmdType) {
        switch (cmdType) {
            case Constants.Plugin.Command.SAVE:
                return true;
            case Constants.Plugin.Command.DELETE:
                return true;
            case Constants.Plugin.Command.EXPAND:
                return false;
            case Constants.Plugin.Command.NEW:
                return true;
            case Constants.Plugin.Command.RELOAD:
                return true;
            case Constants.Plugin.Command.ADD_TABLE:
                return false;
            case Constants.Plugin.Command.EDIT_TABLE:
                return false;
            case Constants.Plugin.Command.CREATE_WIZARD:
                return false;
            case Constants.Plugin.Command.FIND_OBJECT:
                return false;
            case Constants.Plugin.Command.PASTE:
                return false;
            case Constants.Plugin.Command.COPY:
                return false;
            case Constants.Plugin.Command.CUT:
                return false;
            case Constants.Plugin.Command.FIND_AGAIN:
                return false;
            default:
                return false;
        }
    }

    private void openDialog() {

        LoadAnalysisDialog dialog = new LoadAnalysisDialog(this, ds, toolBarView.getAnalysesComboBox().getItems());

        dialog.setOnCloseRequest(event -> {
            JEVisHelp.getInstance().deactivatePluginModule();
            if (dialog.getResponse() == Response.NEW) {

                handleRequest(Constants.Plugin.Command.NEW);

            } else if (dialog.getResponse() == Response.LOAD) {
                Platform.runLater(() -> toolBarView.setDisableToolBarIcons(false));
            }

            if (dataSettings.getCurrentAnalysis() != null) {
                Platform.runLater(() -> toolBarView.setDisableToolBarIcons(false));
            } else {
                Platform.runLater(() -> toolBarView.setDisableToolBarIcons(true));
            }
        });

        Platform.runLater(() -> toolBarView.setDisableToolBarIcons(true));
        dialog.show();
        Platform.runLater(() -> dialog.getFilterInput().requestFocus());

        JEVisHelp.getInstance().registerHotKey((Stage) dialog.getDialogPane().getScene().getWindow());
        JEVisHelp.getInstance().setActiveSubModule(LoadAnalysisDialog.class.getSimpleName());

    }

    @Override
    public void fireCloseEvent() {
    }

    /**
     * Convenience overload that reads the current chart model state and delegates
     * to {@link #autoSize(Double, double, Integer, VBox)}.
     * <p>
     * Determines the appropriate minimum chart height based on chart type
     * (logical charts use a smaller minimum than standard charts), then invokes
     * the full auto-size logic against the current {@code border} height.
     */
    private void autoSize() {
        Integer chartsPerScreen = dataModel.getChartsPerScreen();

        AtomicDouble autoMinSize = new AtomicDouble(0);

        if (!dataModel.getChartModels().isEmpty()) {
            double maxHeight = border.getHeight();

            for (ChartModel chartModel : dataModel.getChartModels()) {
                if (chartModel.getChartType().equals(ChartType.LOGICAL)) {
                    autoMinSize.set(AUTO_MIN_SIZE_LOGICAL);
                } else {
                    autoMinSize.set(AUTO_MIN_SIZE_NORMAL);
                }
            }

            autoSize(autoMinSize.get(), maxHeight, chartsPerScreen, vBox);
        }
    }

    @Override
    public Node getContentNode() {
        return border;
    }

    @Override
    public Region getIcon() {
        return JEConfig.getSVGImage(Icon.GRAPH, Plugin.IconSize, Plugin.IconSize, Icon.CSS_PLUGIN);
    }

    /**
     * Dispatches a toolbar/menu command to this plugin.
     * <p>
     * Recognised command codes are defined as constants in the {@link Plugin} interface
     * (e.g. {@code Plugin.Command.SAVE}, {@code Plugin.Command.NEW}, …).
     * Unknown codes are silently ignored.
     *
     * @param cmdType the command identifier
     */
    @Override
    public void handleRequest(int cmdType) {
        try {
            switch (cmdType) {
                case Constants.Plugin.Command.SAVE:
                    SaveAnalysisDialog saveAnalysisDialog = new SaveAnalysisDialog(ds, dataSettings, this, toolBarView);
                    saveAnalysisDialog.show();
                    break;
                case Constants.Plugin.Command.DELETE:
                    new DeleteAnalysisDialog(ds, dataSettings, toolBarView.getAnalysesComboBox());
                    break;
                case Constants.Plugin.Command.EXPAND:
                    break;
                case Constants.Plugin.Command.NEW:
                    new NewAnalysisDialog(ds, dataModel, this, toolBarView.getChanged());
                    break;
                case Constants.Plugin.Command.RELOAD:
                    try {
                        for (ChartModel chartModel : dataModel.getChartModels()) {
                            for (ChartData chartData : chartModel.getChartData()) {
                                ChartDataRow chartDataRow = new ChartDataRow(ds, chartData);
                                ds.reloadAttribute(chartDataRow.getAttribute());
                            }
                        }
                    } catch (Exception e) {
                        logger.error("Error while reloading attributes", e);
                    }

                    JEVisObject currentAnalysis = dataSettings.getCurrentAnalysis();
                    ManipulationMode currentManipulationMode = dataSettings.getManipulationMode();
                    AggregationInterval currentAggregationPeriod = dataSettings.getAggregationInterval();
                    AnalysisTimeFrame currentTimeframe = dataSettings.getAnalysisTimeFrame();
                    currentTimeframe.updateDates();

                    toolBarView.getAnalysesComboBox().updateListAnalyses();

                    dataSettings.setManipulationMode(currentManipulationMode);
                    dataSettings.setAggregationInterval(currentAggregationPeriod);
                    dataSettings.setAnalysisTimeFrame(currentTimeframe);

                    dataSettings.setCurrentAnalysis(null);
                    dataSettings.setCurrentAnalysis(currentAnalysis);

                    break;
                case Constants.Plugin.Command.ADD_TABLE:
                    break;
                case Constants.Plugin.Command.EDIT_TABLE:
                    break;
                case Constants.Plugin.Command.CREATE_WIZARD:
                    break;
                case Constants.Plugin.Command.FIND_OBJECT:
                    break;
                case Constants.Plugin.Command.PASTE:
                    break;
                case Constants.Plugin.Command.COPY:
                    break;
                case Constants.Plugin.Command.CUT:
                    break;
                case Constants.Plugin.Command.FIND_AGAIN:
                    break;
            }
        } catch (Exception ex) {
            logger.error("handleRequest failed for command: {}", cmdType, ex);
        }

    }

    /**
     * Attaches completion listeners to all outstanding XYChart tasks and calls
     * {@link #runFinalUpdates()} once every pending task has reached a terminal state
     * (SUCCEEDED, FAILED, or CANCELLED). Must be called on the FX thread.
     */
    private void scheduleFinalUpdates() {
        List<Task<?>> pendingXYTasks = new ArrayList<>();
        JEConfig.getStatusBar().getTaskList().forEach((t, owner) -> {
            if (XYChart.class.getName().equals(owner)) {
                pendingXYTasks.add(t);
            }
        });

        if (pendingXYTasks.isEmpty()) {
            runFinalUpdates();
            return;
        }

        AtomicInteger remaining = new AtomicInteger(pendingXYTasks.size());
        for (Task<?> t : pendingXYTasks) {
            Worker.State currentState = t.getState();
            if (currentState == Worker.State.SUCCEEDED
                    || currentState == Worker.State.FAILED
                    || currentState == Worker.State.CANCELLED) {
                // Task already finished before we attached a listener
                if (remaining.decrementAndGet() == 0) {
                    runFinalUpdates();
                    return;
                }
            } else {
                t.stateProperty().addListener((obs, oldState, newState) -> {
                    if (newState == Worker.State.SUCCEEDED
                            || newState == Worker.State.FAILED
                            || newState == Worker.State.CANCELLED) {
                        if (remaining.decrementAndGet() == 0) {
                            Platform.runLater(this::runFinalUpdates);
                        }
                    }
                });
            }
        }
    }

    /**
     * Post-processing executed on the FX thread once all chart rendering tasks are complete.
     * Wires cross-chart listeners, triggers auto-sizing, and shows regression results if requested.
     */
    private void runFinalUpdates() {
        toolBarView.updateLayout();

        StringBuilder allFormulas = new StringBuilder();
        for (Map.Entry<Integer, Chart> entry : allCharts.entrySet()) {
            dataRowMap.put(entry.getValue(), entry.getValue().getChartDataRows());

            List<Chart> notActive = new ArrayList<>(allCharts.values());
            notActive.remove(entry.getValue());
            ChartType chartType = entry.getValue().getChartType();

            setupListener(entry.getValue(), notActive, chartType);

            if (entry.getValue() instanceof XYChart && toolBarView.getToolBarSettings().isCalculateRegression()) {
                allFormulas.append(((XYChart) entry.getValue()).getRegressionFormula().toString());
            }
        }

        autoSize();
        alignChartAxes();

        if (toolBarView.getToolBarSettings().isCalculateRegression()) {
            org.jevis.jeconfig.application.ui.SucDialog<ButtonType> infoBox = org.jevis.jeconfig.application.ui.SucDialog.result(
                    I18n.getInstance().getString("dialog.regression.title"), I18n.getInstance().getString("dialog.regression.headertext"),
                    org.jevis.jeconfig.application.ui.SucDialog.Size.M);
            TextArea textArea = new TextArea(allFormulas.toString());
            textArea.setWrapText(true);
            textArea.setPrefWidth(450);
            textArea.setPrefHeight(200);
            infoBox.getDialogPane().setContent(textArea);
            infoBox.show();
        }

        JEConfig.getStatusBar().finishProgressJob(ChartPlugin.class.getName(), "");
        JEConfig.getStatusBar().getPopup().hide();
    }

    /**
     * Aligns the plot areas of all stacked XY charts by giving their left and right y-axes the same width (#2347).
     */
    private void alignChartAxes() {
        List<de.gsi.chart.Chart> xyCharts = new ArrayList<>();
        for (Chart chart : allCharts.values()) {
            if (chart instanceof XYChart && !(chart instanceof TableChart) && !(chart instanceof TableChartH)
                    && !(chart instanceof TableChartV) && !(chart instanceof BubbleChart)) {
                de.gsi.chart.Chart fxChart = chart.getChart();
                if (fxChart != null && !xyCharts.contains(fxChart)) {
                    xyCharts.add(fxChart);
                }
            }
        }
        axisAligner.setCharts(xyCharts);
    }

    public Map<Chart, List<ChartDataRow>> getDataRowMap() {
        return dataRowMap;
    }

    /**
     * Rebuilds all charts from the current {@link DataModel}.
     *
     * <p>This method:
     * <ol>
     *   <li>Cancels any in-progress XYChart rendering tasks</li>
     *   <li>Clears the existing chart scene graph</li>
     *   <li>Creates new chart containers and submits async rendering tasks to the Statusbar executor</li>
     *   <li>Calls {@link #scheduleFinalUpdates()} to wire listeners and auto-size once all tasks complete</li>
     * </ol>
     *
     * <p>Must be called on the JavaFX Application Thread.
     */
    public void update() {

        try {
            double totalJob = dataModel.getChartModels().size();

            JEConfig.getStatusBar().startProgressJob(ChartPlugin.JOB_NAME, totalJob, I18n.getInstance().getString("plugin.graph.message.startupdate"));
        } catch (Exception ex) {
            logger.error("Could not initialize progress job", ex);
        }

        JEConfig.getStatusBar().getTaskList().forEach((task, s) -> {
            if (s.equals(XYChart.class.getName())) {
                task.cancel(true);
            }
        });

        zoomed = false;
        setxAxisLowerBound(null);
        setxAxisUpperBound(null);

        Platform.runLater(() -> {
            vBox.getChildren().clear();
            sp.setContent(vBox);
//            try {
//                tp.hide();
//            } catch (Exception ignored) {
//            }
        });

        allCharts.forEach((integer, chart) -> {
            if (chart.getChart() != null) {
                chart.getChart().getPlugins().forEach(chartPlugin -> chartPlugin.getChartChildren().clear());
                chart.getChart().getPlugins().clear();
                chart.getChart().getRenderers().clear();
                chart.getChart().getAllDatasets().clear();
                chart.setChart(null);
                chart.setRegion(null);
            }
        });

        allCharts.clear();
        dataRowMap.clear();
        periodInfoRegistered = false;

        Integer horizontalPies = dataModel.getHorizontalPies();
        Integer horizontalTables = dataModel.getHorizontalTables();
        int countOfPies = (int) dataModel.getChartModels().stream().filter(charts -> charts.getChartType() == ChartType.PIE).count();
        int countOfTables = (int) dataModel.getChartModels().stream().filter(charts -> charts.getChartType() == ChartType.TABLE).count();

//        Platform.runLater(() -> {

        AtomicDouble autoMinSize = new AtomicDouble(0);
        double autoMinSizeNormal = 220;
        double autoMinSizeLogical = 50;

        if (!dataModel.getChartModels().isEmpty()) {

            List<HBox> pieFrames = new ArrayList<>();
            List<HBox> tableFrames = new ArrayList<>();

            AlphanumComparator ac = new AlphanumComparator();
            try {
                dataModel.getChartModels().sort((s1, s2) -> ac.compare(s1.getChartName(), s2.getChartName()));
            } catch (Exception e) {
            }

            int noOfPie = 0;
            int noOfTable = 0;
            int currentPieFrame = 0;
            int currentTableFrame = 0;

            DayFilter dayFilter = dataModel.createDayFilter();
            for (ChartModel chartModel : dataModel.getChartModels()) {
                chartModel.setCustomWorkDay(toolBarView.getToolBarSettings().isCustomWorkday());
                chartModel.getChartData().forEach(chartData -> {
                    if (!chartData.isIntervalEnabled()) {
                        chartData.setIntervalStart(dataSettings.getAnalysisTimeFrame().getStart());
                        chartData.setIntervalEnd(dataSettings.getAnalysisTimeFrame().getEnd());
                    }

                    chartData.setAggregationInterval(dataSettings.getAggregationInterval());
                    chartData.setManipulationMode(dataSettings.getManipulationMode());
                    chartData.setDayFilter(dayFilter);
                });

                if (chartModel.getChartType().equals(ChartType.LOGICAL)) {
                    autoMinSize.set(autoMinSizeLogical);
                } else {
                    autoMinSize.set(autoMinSizeNormal);
                }

                BorderPane bp = new BorderPane();
                /* card with border and radius from Styles.css (J25.5) */
                bp.getStyleClass().add("suc-chart-panel");

//                    bp.setMinHeight(autoMinSize.get());

//                bp.setMaxWidth(sp.getMaxWidth() - 4);

                Chart chart = null;
                if (chartModel.getChartType() != ChartType.LOGICAL) {
                    chart = getChart(ds, chartModel);
                    allCharts.put(chartModel.getChartId(), chart);
                }

                if (chartModel.getChartType() != ChartType.TABLE && chartModel.getChartType() != ChartType.TABLE_V && chartModel.getChartType() != ChartType.TABLE_H) {
                    switch (chartModel.getChartType()) {
                        case BAR:
                        case PIE:
                        case HEAT_MAP:
//                        case BUBBLE:
                            if (chart != null) {
                                bp.setCenter(chart.getRegion());
                                if (!dataModel.isAutoSize()) {
                                    bp.setPrefHeight(chartModel.getHeight());
                                }
                            }
                            break;
                        case LOGICAL:
                            createLogicalCharts(bp, chartModel);
                            break;
                        default:
                            if (chart != null) {
                                bp.setCenter(chart.getChart());
                                if (!dataModel.isAutoSize()) {
                                    bp.setPrefHeight(chartModel.getHeight());
                                }
                            }
                            break;
                    }
                } else if (chart != null) {
//                    ScrollPane scrollPane = new ScrollPane();

                    TableHeader tableHeader = new TableHeader(chartModel, chart);
                    tableHeader.maxWidthProperty().bind(bp.widthProperty());

//                    scrollPane.setContent(tableHeader);
//                    scrollPane.setFitToHeight(true);
//                    scrollPane.setFitToWidth(true);
//                    scrollPane.hbarPolicyProperty().setValue(ScrollPane.ScrollBarPolicy.NEVER);
//                    scrollPane.vbarPolicyProperty().setValue(ScrollPane.ScrollBarPolicy.AS_NEEDED);
//                    bp.setCenter(scrollPane);
                }

                if (chartModel.getChartType() != ChartType.PIE && chartModel.getChartType() != ChartType.HEAT_MAP
                        && chartModel.getChartType() != ChartType.LOGICAL && chart != null) {
                    TableHeader tableHeader = new TableHeader(chartModel, chart);
                    tableHeader.maxWidthProperty().bind(bp.widthProperty());

                    if (chartModel.getChartType() != ChartType.TABLE && chartModel.getChartType() != ChartType.TABLE_V
                            && chartModel.getChartType() != ChartType.TABLE_H) {
                        /* Grafana-like panel (J25.5): header with title and period, legend table under the chart */
                        bp.setTop(createPanelHeader(chart));
                        tableHeader.getStyleClass().add("suc-legend-table");
                        bp.setBottom(tableHeader);
                        registerPeriodInfo(tableHeader);
                    } else if (chartModel.getChartType() == ChartType.TABLE) {
                        TableChart tableChart = (TableChart) chart;
                        bp.setTop(tableChart.getTopPicker());

                    } else if (chartModel.getChartType() == ChartType.TABLE_V || chartModel.getChartType() == ChartType.TABLE_H) {

                        Label titleLabel = new Label(chartModel.getChartName());
                        titleLabel.setStyle("-fx-font-size: 14px;-fx-font-weight: bold;");
                        titleLabel.setAlignment(Pos.CENTER);

                        Region spacer = new Region();

                        HBox hBox = new HBox(8, titleLabel, spacer);


                        hBox.setAlignment(Pos.CENTER);
                        hBox.setMaxHeight(titleLabel.getLayoutBounds().getHeight() * 1.25);
                        HBox.setHgrow(spacer, Priority.ALWAYS);

                        TableView tableHeaderTable;
                        Node quickValueBar;
                        if (chart instanceof TableChartV) {
                            TableChartV tableChart = (TableChartV) chart;
                            tableHeaderTable = new TableHeaderTable(chart.getXyChartSerieList());
                            hBox.getChildren().add(tableChart.getFilterEnabledBox());
                            tableChart.setTableHeader((TableHeaderTable) tableHeaderTable);
                            quickValueBar = tableChart.getQuickValueBar();
                        } else {
                            TableChartH tableChartH = (TableChartH) chart;
                            tableHeaderTable = new TableView<TableHSample>();
                            tableChartH.setTableHeader(tableHeaderTable);
                            hBox.getChildren().add(tableChartH.getFilterEnabledBox());
                            quickValueBar = tableChartH.getQuickValueBar();
                        }

                        tableHeaderTable.prefWidthProperty().bind(bp.widthProperty());
                        /* item 04 C: quick values of the selected cells below the table */
                        VBox tableBox = new VBox(tableHeaderTable);
                        VBox.setVgrow(tableHeaderTable, Priority.ALWAYS);
                        if (quickValueBar != null) tableBox.getChildren().add(quickValueBar);
                        SplitPane vBox = new SplitPane();
                        vBox.setOrientation(Orientation.VERTICAL);
                        vBox.getItems().addAll(hBox, tableBox);
                        bp.setCenter(vBox);
                    }
                } else if (chartModel.getChartType() != ChartType.LOGICAL) {
                    bp.setTop(null);
                    bp.setBottom(null);
                }

                DragResizerXY.makeResizable(bp);

                bp.heightProperty().addListener((observable, oldValue, newValue) -> {
                    if (newValue != null && !newValue.equals(oldValue)) {
                        try {
                            chartModel.setHeight(newValue.doubleValue());
                        } catch (Exception e) {
                        }
                    }
                });

                Separator sep = new Separator();
                sep.setOrientation(Orientation.HORIZONTAL);
                /* invisible gap between the panels; autoSize still counts one separator per chart */
                sep.getStyleClass().add("suc-chart-gap");
                if (chartModel.getChartType() == ChartType.PIE) {

                    if (pieFrames.isEmpty()) {
                        HBox hBox = new HBox();
                        hBox.setFillHeight(true);
                        pieFrames.add(hBox);
                    }

                    HBox hBox = null;
                    if (currentPieFrame < pieFrames.size()) {
                        hBox = pieFrames.get(currentPieFrame);
                    } else {
                        hBox = new HBox();
                        hBox.setFillHeight(true);
                        pieFrames.add(hBox);
                    }
                    hBox.getChildren().add(bp);
                    HBox.setHgrow(bp, Priority.ALWAYS);
                    noOfPie++;

                    if (noOfPie == horizontalPies || noOfPie == countOfPies) {
                        int finalCurrentPieFrame = currentPieFrame;
                        Platform.runLater(() -> vBox.getChildren().addAll(
                                pieFrames.get(finalCurrentPieFrame),
                                sep));
                        currentPieFrame++;
                    }
                } else if (chartModel.getChartType() == ChartType.TABLE) {

                    if (tableFrames.isEmpty()) {
                        HBox hBox = new HBox();
                        hBox.setFillHeight(true);
                        tableFrames.add(hBox);
                    }

                    HBox hBox;
                    if (currentTableFrame < tableFrames.size()) {
                        hBox = tableFrames.get(currentTableFrame);
                    } else {
                        hBox = new HBox();
                        hBox.setFillHeight(true);
                        tableFrames.add(hBox);
                    }
                    hBox.getChildren().add(bp);
                    HBox.setHgrow(bp, Priority.ALWAYS);
                    noOfTable++;

                    if (noOfTable == horizontalTables || noOfTable == countOfTables) {
                        int finalCurrentTableFrame = currentTableFrame;
                        Platform.runLater(() -> vBox.getChildren().addAll(
                                tableFrames.get(finalCurrentTableFrame),
                                sep));

                        currentTableFrame++;
                    }
                } else {
                    Platform.runLater(() -> vBox.getChildren().addAll(
                            bp,
                            sep));
                }

                JEConfig.getStatusBar().progressProgressJob(ChartPlugin.JOB_NAME, 1, I18n.getInstance().getString("plugin.graph.message.finishedchart") + " ");
            }
        }

        allCharts.forEach((key, value) -> {
            if (value instanceof XYChart) {
                XYChart xyChart = (XYChart) value;
                if (xyChart.getChartType() != ChartType.LOGICAL) {
                    xyChart.setUserLimitLines(dataModel.getLimitLines());
                    xyChart.createChart(getToolBarView().getToolBarSettings(), getDataSettings());
                }
            }
        });

        scheduleFinalUpdates();
    }

    /**
     * Distributes available height among chart nodes in the given {@code vBox}.
     * <p>
     * Rules applied (in priority order):
     * <ol>
     *   <li>If only one chart is present or {@code autoSize} is {@code true}, every chart fills
     *       the full available height.</li>
     *   <li>If {@code chartsPerScreen} is set and more than one chart exists, height is divided
     *       evenly, with heat-map overhead ({@link #HEATMAP_HEIGHT_FACTOR}) subtracted first.</li>
     *   <li>If total preferred height exceeds {@code maxHeight}, every chart is shrunk to
     *       {@code autoMinSize}, then free space is redistributed equally.</li>
     * </ol>
     * All layout mutations are dispatched to the JavaFX Application Thread via
     * {@link javafx.application.Platform#runLater}.
     *
     * @param autoMinSize     minimum height assigned to each chart node when space is tight
     * @param maxHeight       total available height of the chart area
     * @param chartsPerScreen how many charts should be visible without scrolling, may be {@code null}
     * @param vBox            the container whose children are to be resized
     */
    private void autoSize(Double autoMinSize, double maxHeight, Integer chartsPerScreen, VBox vBox) {
        double totalPrefHeight; /**
         * If auto size is on or if its only one chart scale the chart to maximize screen size
         */
        int noOfCharts = dataModel.getChartModels().size();

        Map<Node, Double> maxHeightMap = new HashMap<>();
        Map<Node, Double> prefHeightMap = new HashMap<>();

        if (noOfCharts == 1 || dataModel.isAutoSize()) {
            /**
             * If all children take more space than the maximum available size
             * set all on min size. after this the free space will be reallocated
             */
            totalPrefHeight = calculationTotalPrefSize(vBox);

            if (chartsPerScreen != null && noOfCharts > 1) {
                ObservableList<Node> children = vBox.getChildren();

                double height = border.getHeight() - (HEATMAP_HEIGHT_FACTOR * noOfCharts);

                long shownRows = children.stream().filter(child -> child instanceof BorderPane || child instanceof HBox).count();
                final int perScreen = (int) Math.max(1, Math.min(chartsPerScreen, shownRows));

                for (Node node : children) {
                    if (node instanceof BorderPane) {
                        BorderPane borderPane = (BorderPane) node;
                        boolean isLogical = false;
                        boolean isTableV = false;

                        ObservableList<Node> borderChildren = borderPane.getChildren();
                        for (Node node1 : borderChildren) {
                            if (node1 instanceof VBox) {
                                isLogical = true;

                                for (Node node2 : ((VBox) node1).getChildren()) {
                                    if (node2 instanceof de.gsi.chart.XYChart) {
//                                        Platform.runLater(() -> ((de.gsi.chart.XYChart) node2).setMaxHeight((height) / (chartsPerScreen * 3)));
                                        maxHeightMap.put(node2, height / (perScreen * 3));
                                    } else if (node2 instanceof HBox) {
                                        isLogical = false;
                                        isTableV = true;
                                        break;
                                    }
                                }

                                break;
                            }
                        }

                        if (!isLogical && !isTableV) {
                            /* XY panels: header on top, legend table at the bottom (J25.5); logical charts: table on top */
                            TableHeader top = borderPane.getBottom() instanceof TableHeader
                                    ? (TableHeader) borderPane.getBottom() : (TableHeader) borderPane.getTop();
                            double headerHeight = borderPane.getTop() instanceof HBox ? ((HBox) borderPane.getTop()).getHeight() : 0;
                            double heightTop = top.getHeight() + headerHeight + borderPane.getInsets().getTop() + borderPane.getInsets().getBottom();

                            if (top.getItems().size() == 0) {
                                Chart chart = allCharts.get(top.getChartId());
                                heightTop = MIN_TABLE_HEADER_HEIGHT + (MIN_TABLE_ROW_HEIGHT * chart.getChartDataRows().size());
                            }

                            for (Node child : borderChildren) {
                                if (child instanceof de.gsi.chart.XYChart) {
                                    de.gsi.chart.XYChart xyChart = (de.gsi.chart.XYChart) child;
                                    double v = (height / perScreen) - heightTop;
//                                    Platform.runLater(() -> xyChart.setPrefHeight(v));
                                    prefHeightMap.put(xyChart, v);
                                }
                            }
                        } else if (isTableV) {
                            double v = height / perScreen;
                            for (Node node1 : borderChildren) {
                                if (node1 instanceof VBox) {
                                    VBox vBox1 = (VBox) node1;
//                                    Platform.runLater(() -> vBox1.setPrefHeight(v));
                                    prefHeightMap.put(vBox1, v);
                                }
                            }
                        }
                    } else if (node instanceof HBox) {
//                        Platform.runLater(() -> ((HBox) node).setPrefHeight(height / chartsPerScreen));
                        prefHeightMap.put(node, height / perScreen);
                    }
                }
            } else {
                if (totalPrefHeight > maxHeight) {
                    for (Node node : vBox.getChildren()) {
                        if (node instanceof BorderPane) {
//                            Platform.runLater(() -> ((BorderPane) node).setPrefHeight(autoMinSize));
                            prefHeightMap.put(node, autoMinSize);
                        } else if (node instanceof HBox) {
//                            Platform.runLater(() -> ((HBox) node).setPrefHeight(autoMinSize));
                            prefHeightMap.put(node, autoMinSize);
                        }
                    }
                }

                /**
                 * Recalculate total prefsize
                 */
                totalPrefHeight = calculationTotalPrefSize(vBox);

                /**
                 * Reallocate free space equal to all children
                 */
                if (totalPrefHeight < maxHeight) {
                    /** size/2 because there is a separator for every chart **/
                    final double freeSpacePart = (maxHeight - totalPrefHeight) / (vBox.getChildren().size() / 2);
                    for (Node node : vBox.getChildren()) {
                        if (node instanceof Pane) {
//                            Platform.runLater(() -> ((Pane) node).setPrefHeight(((Pane) node).getPrefHeight() + freeSpacePart));
                            prefHeightMap.put(node, ((Pane) node).getPrefHeight() + freeSpacePart);
                        }
                    }
                }
            }
        }
//        }

        Platform.runLater(() -> {
            try {
                maxHeightMap.forEach((node, aDouble) -> {
                    if (node instanceof de.gsi.chart.XYChart) {
                        de.gsi.chart.XYChart xyChart = (de.gsi.chart.XYChart) node;
                        xyChart.setMaxHeight(aDouble);
                    }
                });
                prefHeightMap.forEach((node, aDouble) -> {
                    if (node instanceof HBox) {
                        HBox hBox = (HBox) node;
                        hBox.setPrefHeight(aDouble);
                    } else if (node instanceof VBox) {
                        VBox vBox1 = (VBox) node;
                        vBox1.setPrefHeight(aDouble);
                    } else if (node instanceof BorderPane) {
                        BorderPane borderPane = (BorderPane) node;
                        borderPane.setPrefHeight(aDouble);
                    } else if (node instanceof Pane) {
                        Pane pane = (Pane) node;
                        pane.setPrefHeight(aDouble);
                    } else if (node instanceof de.gsi.chart.XYChart) {
                        de.gsi.chart.XYChart xyChart = (de.gsi.chart.XYChart) node;
                        xyChart.setPrefHeight(aDouble);
                    }
                });
                vBox.toFront();
            } catch (Exception e) {
                logger.error("Could not auto size", e);
            }
        });
    }

    @Override
    public int getPrefTapPos() {
        return 2;
    }

    /**
     * Wires cross-chart interaction listeners for a single chart after rendering completes.
     * <p>
     * For XY-type charts, registers zoom/pan axis listeners that keep all charts in
     * {@code notActive} synchronised with the axis range of {@code cv}. For table charts
     * and other non-XY types, no listeners are attached.
     *
     * @param cv        the chart whose axis changes should propagate to peers
     * @param notActive all other visible charts that should mirror axis changes
     * @param chartType the rendering type of {@code cv}, used to select the correct listener strategy
     */
    private void setupListener(Chart cv, List<Chart> notActive, ChartType chartType) {
        if (cv.getChart() != null) {
            switch (chartType) {
                /**
                 * Area, Line and Scatter use same listeners -> no break
                 */
                case AREA:
                case STACKED_AREA:
                case LINE:
                case SCATTER:
                case LOGICAL:
                case COLUMN:
                case STACKED_COLUMN:
                case BUBBLE:
                    setupNoteDialog(cv);

                    setupMouseMoved(cv, notActive);

                    setupLinkedZoom(cv, notActive);

                    break;
                case TABLE:
                    TableChart chart = (TableChart) cv;
                    TableTopDatePicker tableTopDatePicker = chart.getTableTopDatePicker();
                    ComboBox<DateTime> datePicker = tableTopDatePicker.getDatePicker();
                    ChartDataRow singleRow = chart.getSingleRow();
                    datePicker.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, newValue) -> {
                        if (datePicker.getSelectionModel().selectedIndexProperty().get() < singleRow.getSamples().size()
                                && datePicker.getSelectionModel().selectedIndexProperty().get() > -1 && !chart.isBlockDatePickerEvent()) {

                            cv.updateTable(null, newValue);

                            notActive.forEach(na -> {
                                if (!na.getChartType().equals(ChartType.PIE)
                                        && !na.getChartType().equals(ChartType.BAR)
                                        && !na.getChartType().equals(ChartType.BUBBLE)
                                        && !na.getChartType().equals(ChartType.COLUMN)) {
                                    na.updateTable(null, newValue);
                                }
                            });
                        }
                    });

                    tableTopDatePicker.getLeftImage().setOnMouseClicked(event -> {
                        int i = datePicker.getSelectionModel().getSelectedIndex() - 1;
                        if (i > -1) {
                            Platform.runLater(() -> datePicker.getSelectionModel().select(i));
                        }
                    });

                    tableTopDatePicker.getRightImage().setOnMouseClicked(event -> {
                        int i = datePicker.getSelectionModel().getSelectedIndex() + 1;
                        if (i < datePicker.getItems().size()) {
                            Platform.runLater(() -> datePicker.getSelectionModel().select(i));
                        }
                    });
                    break;

                case BAR:
                    break;
                case PIE:
                    break;
                case HEAT_MAP:
                    break;
                default:
                    break;
            }
        }
    }

    /**
     * Opens the analysis identified by {@code object} in this plugin.
     * <p>
     * If {@code object} is a {@link JEVisObject} representing an analysis, the plugin loads
     * its data model and triggers a chart rebuild. On the first call the toolbar's analysis
     * combo-box is also refreshed. Unrecognised object types are silently ignored.
     *
     * @param object the analysis {@link JEVisObject} to open, or any other object (ignored)
     */
    @Override
    public void openObject(Object object) {
        try {
            if (firstStart) {
                Platform.runLater(() -> toolBarView.getAnalysesComboBox().updateListAnalyses());
            }

            firstStart = false;

            if (object instanceof AnalysisRequest) {

                /**
                 * clear old model
                 */
                dataModel.reset();

                AnalysisRequest analysisRequest = (AnalysisRequest) object;
                JEVisObject jeVisObject = analysisRequest.getObject();
                if (jeVisObject.getJEVisClassName().equals("Analysis")) {

                    dataSettings.setManipulationMode(analysisRequest.getManipulationMode());
                    dataSettings.setAggregationPeriod(analysisRequest.getAggregationPeriod());
                    AnalysisTimeFrame analysisTimeFrame = new AnalysisTimeFrame(ds, this, TimeFrame.CUSTOM);
                    analysisTimeFrame.setStart(analysisRequest.getStartDate());
                    analysisTimeFrame.setEnd(analysisRequest.getEndDate());
                    dataSettings.setAnalysisTimeFrame(analysisTimeFrame);

                    dataSettings.setCurrentAnalysis(null);
                    dataSettings.setCurrentAnalysis(analysisRequest.getObject());

                    Platform.runLater(() -> toolBarView.setChanged(false));

                } else if (jeVisObject.getJEVisClassName().equals("Data") || jeVisObject.getJEVisClassName().equals("Clean Data")
                        || jeVisObject.getJEVisClassName().equals("Math Data") || jeVisObject.getJEVisClassName().equals("Forecast Data")) {


                    ChartData chartData = new ChartData();
                    chartData.setId(jeVisObject.getID());
                    chartData.setObjectName(jeVisObject);
                    chartData.setAttributeString("Value");
                    chartData.setUnit(jeVisObject.getAttribute("Value").getDisplayUnit());
                    chartData.setColor(Color.BLUE);

                    chartData.setIntervalStart(analysisRequest.getStartDate());
                    chartData.setIntervalEnd(analysisRequest.getEndDate());

                    ChartModel chartModel = new ChartModel();
                    chartModel.setChartName(jeVisObject.getLocalName(I18n.getInstance().getLocale().getLanguage()));
                    chartModel.setChartId(0);
                    chartModel.setChartType(analysisRequest.getChartType() != null ? analysisRequest.getChartType() : ChartType.AREA);
                    chartModel.getChartData().add(chartData);

                    AnalysisTimeFrame analysisTimeFrame = new AnalysisTimeFrame(ds, this, TimeFrame.CUSTOM);
                    analysisTimeFrame.setStart(analysisRequest.getStartDate());
                    analysisTimeFrame.setEnd(analysisRequest.getEndDate());
                    dataSettings.setAnalysisTimeFrame(analysisTimeFrame);
                    /* the analysis applies its global aggregation/manipulation to every row, so take the requested ones */
                    if (analysisRequest.getAggregationPeriod() != null) {
                        dataSettings.setAggregationPeriod(analysisRequest.getAggregationPeriod());
                    }
                    if (analysisRequest.getManipulationMode() != null) {
                        dataSettings.setManipulationMode(analysisRequest.getManipulationMode());
                    }

                    dataModel.getChartModels().add(chartModel);

                    analysisHandler.saveDataModel(ds.getCurrentUser().getUserObject(), dataModel);

                    Platform.runLater(() -> getToolBarView().getAnalysesComboBox().updateListAnalyses());

                    dataSettings.setCurrentAnalysis(null);
                    dataSettings.setCurrentAnalysis(ds.getCurrentUser().getUserObject());

                    Platform.runLater(() -> toolBarView.getPickerCombo().updateCellFactory());


                }

                Platform.runLater(() -> toolBarView.setDisableToolBarIcons(false));
            }


        } catch (Exception ex) {
            logger.error(ex);
        }
    }

    /**
     * Opens the given analysis {@link JEVisObject} with pre-configured {@link DataSettings}.
     * <p>
     * Overrides the current manipulation mode, aggregation period, and time-frame with the
     * values from {@code dataSettings} before loading the analysis.
     *
     * @param object       the analysis {@link JEVisObject} to load
     * @param dataSettings pre-configured time/aggregation/manipulation settings to apply
     */
    public void openObject(JEVisObject object, DataSettings dataSettings) {
        try {
            if (firstStart) {
                Platform.runLater(() -> toolBarView.getAnalysesComboBox().updateListAnalyses());
            }

            firstStart = false;
            dataModel.reset();

            getDataSettings().setManipulationMode(dataSettings.getManipulationMode());
            getDataSettings().setAggregationInterval(dataSettings.getAggregationInterval());
            getDataSettings().setAnalysisTimeFrame(dataSettings.getAnalysisTimeFrame());

            getDataSettings().setCurrentAnalysis(null);
            getDataSettings().setCurrentAnalysis(object);

            Platform.runLater(() -> toolBarView.setChanged(false));
            Platform.runLater(() -> toolBarView.setDisableToolBarIcons(false));

        } catch (Exception ex) {
            logger.error(ex);
        }
    }

    private void setupMouseMoved(Chart cv, List<Chart> notActive) {

        DataPointTableViewPointer dataPointTableViewPointer = new DataPointTableViewPointer(cv, notActive);
        cv.getChart().getPlugins().add(dataPointTableViewPointer);
    }

    /**
     * Registers the info tooltip of the period column only for the first visible table header
     * of a chart update, instead of once for every (re)built table header.
     */
    /**
     * Panel header of an XY chart (J25.5): the chart title left, the shown period small and muted next to it. The
     * chartfx title above the plot is hidden, its text is shown here.
     */
    private HBox createPanelHeader(Chart chart) {
        Label title = new Label();
        title.getStyleClass().add("suc-chart-title");
        Label period = new Label();
        period.getStyleClass().add("suc-chart-period");

        if (chart.getChart() != null) {
            title.textProperty().bind(chart.getChart().titleProperty());
            Pane chartTitlePane = chart.getChart().getTitleLegendPane(de.gsi.chart.ui.geometry.Side.TOP);
            chartTitlePane.setVisible(false);
            chartTitlePane.setManaged(false);
        }
        if (chart instanceof XYChart) {
            period.textProperty().bind(((XYChart) chart).periodTextProperty());
        }

        HBox header = new HBox(title, period);
        header.getStyleClass().add("suc-chart-header");
        addModelLinks(header, chart);
        return header;
    }

    /**
     * Item 04 A: "Als Modell speichern …" on a regression chart, and one link per regression model whose target or
     * output rows the chart shows (details, CUSUM, monthly table, "Neu berechnen").
     */
    private void addModelLinks(HBox header, Chart chart) {
        if (chart == null || chart.getChartModel() == null) return;
        if (chart instanceof RegressionChart) {
            RegressionChart regression = (RegressionChart) chart;
            Hyperlink save = new Hyperlink(RegressionModelDialogs.text("plugin.graph.model.saveopen", "Als Modell speichern …", "Save as model …"));
            save.setOnAction(e -> {
                if (regression.getFittedTarget() == null) {
                    Notify.info(RegressionModelDialogs.text("plugin.graph.model.nofit", "Die Regression hat noch kein Ergebnis.", "The regression has no result yet."));
                    return;
                }
                RegressionModelDialogs.save(ds, regression.getFittedTarget(), regression.getFittedDrivers(), null);
            });
            header.getChildren().add(save);
        }
        if (!(chart instanceof XYChart)) return;
        List<Long> ids = new ArrayList<>();
        chart.getChartModel().getChartData().forEach(data -> ids.add(data.getId()));
        RegressionModelDialogs.loadModels(ds, ids, models -> {
            for (com.fasterxml.jackson.databind.JsonNode model : models) {
                Hyperlink link = new Hyperlink(RegressionModelDialogs.text("plugin.graph.model.title", "Modell: ", "Model: ") + model.path("name").asText());
                link.setOnAction(e -> RegressionModelDialogs.show(ds, model, ((XYChart) chart).getChartDataRows(), null));
                header.getChildren().add(link);
            }
        });
    }

    private void registerPeriodInfo(TableHeader tableHeader) {
        if (periodInfoRegistered || tableHeader.getPeriodLabel() == null) return;

        JEVisHelp.getInstance().addInfoControl(ChartPlugin.class.getSimpleName(), "", JEVisHelp.LAYOUT.HORIZONTAL_TOP_LEFT, tableHeader.getPeriodLabel());
        periodInfoRegistered = true;
    }

    private void setupLinkedZoom(Chart ac, List<Chart> notActive) {

        /* without linked zoom every chart zooms on its own */
        List<Chart> linkedCharts = toolBarView.getToolBarSettings().isLinkedZoom() ? notActive : new ArrayList<>();
        MultiChartZoomer multiChartZoomer = new MultiChartZoomer(this, AxisMode.X, linkedCharts, ac);
        multiChartZoomer.setSliderVisible(false);
        ac.getChart().getPlugins().add(multiChartZoomer);
    }

    private double calculationTotalPrefSize(Pane pane) {
        double totalPrefHight = 0;
        for (Node node : pane.getChildren()) {
            if (node instanceof Separator) {
                /** Separator has no preSize so tested a working one, the real size can only be taken after rendering **/
                totalPrefHight += 4.5;
            } else if (node instanceof Region) {
                totalPrefHight += ((Region) node).getPrefHeight();
            }
        }
        return totalPrefHight;
    }

    private void setupNoteDialog(Chart cv) {
        XYChart xyChart = (XYChart) cv;
        cv.getChart().getPlugins().add(new DataPointNoteDialog(xyChart.getXyChartSerieList(), this, cv));
    }

    public VBox getvBox() {
        return vBox;
    }

    public Double getxAxisLowerBound() {
        return xAxisLowerBound;
    }

    public void setxAxisLowerBound(Double xAxisLowerBound) {
        this.xAxisLowerBound = xAxisLowerBound;
    }

    public Double getxAxisUpperBound() {
        return xAxisUpperBound;
    }

    public void setxAxisUpperBound(Double xAxisUpperBound) {
        this.xAxisUpperBound = xAxisUpperBound;
    }

    public boolean isZoomed() {
        return zoomed;
    }

    public void setZoomed(boolean zoomed) {
        this.zoomed = zoomed;
    }

    @Override
    public void lostFocus() {

    }

    public HashMap<Integer, Chart> getAllCharts() {
        return allCharts;
    }

    public ToolBarView getToolBarView() {
        return toolBarView;
    }

    private void createLogicalCharts(BorderPane bp, ChartModel chartModel) {
        List<LogicalChart> subCharts = new ArrayList<>();
        VBox vboxSubs = new VBox();

        AlphanumComparator ac = new AlphanumComparator();
        ObservableList<TableEntry> allEntries = FXCollections.observableArrayList();

        for (ChartData chartData : chartModel.getChartData()) {
            ChartDataRow chartDataRow = new ChartDataRow(ds, chartData);
            chartDataRow.setCustomWorkDay(chartModel.isCustomWorkDay());

            List<ChartDataRow> dataRows = Collections.singletonList(chartDataRow);
            Chart subView = getChart(ds, chartModel);

            subView.getTableData().addListener((ListChangeListener<? super TableEntry>) c -> {
                while (c.next())
                    if (c.wasAdded() && c.getAddedSize() > 0) {
                        allEntries.add(c.getAddedSubList().get(0));
                        Platform.runLater(() -> allEntries.sort((o1, o2) -> ac.compare(o1.getName(), o2.getName())));
                    }
            });

            LogicalChart logicalChart = (LogicalChart) subView;
            logicalChart.createChart(dataRows, getToolBarView().getToolBarSettings(), getDataSettings(), true);
            subCharts.add(logicalChart);
        }

        subCharts.sort((o1, o2) -> ac.compare(o1.getChartDataRows().get(0).getName(), o2.getChartDataRows().get(0).getName()));
        subCharts.forEach(subChart -> vboxSubs.getChildren().add(subChart.getChart()));

        Double minValue = Double.MAX_VALUE;
        Double maxValue = -Double.MAX_VALUE;

        for (LogicalChart logicalChart : subCharts) {
            if (subCharts.indexOf(logicalChart) > 0) {
                Platform.runLater(() -> logicalChart.getChart().setTitle(null));
            }

            ChartDataRow chartDataRow = logicalChart.getChartDataRows().get(0);
            chartDataRow.setColor(ColorTable.color_list[subCharts.indexOf(logicalChart)]);
            chartDataRow.calcMinAndMax();
            double min = chartDataRow.getMin().getValue();
            double max = chartDataRow.getMax().getValue();
            minValue = Math.min(minValue, min);
            maxValue = Math.max(maxValue, max);
        }

        allEntries.sort((o1, o2) -> ac.compare(o1.getName(), o2.getName()));
        TableHeader tableHeader = new TableHeader(chartModel, allEntries);
        bp.setTop(tableHeader);
        registerPeriodInfo(tableHeader);

        if (!minValue.equals(Double.MAX_VALUE) && !maxValue.equals(-Double.MAX_VALUE)) {
            for (LogicalChart logicalChart : subCharts) {
                logicalChart.getY1Axis().setAutoRanging(false);
                logicalChart.getY1Axis().set(minValue, maxValue);
            }
        }

        bp.setCenter(vboxSubs);
        subCharts.forEach(logicalChart -> allCharts.put(((chartModel.getChartId() + 1) * 10) + subCharts.indexOf(logicalChart), logicalChart));
    }

    public WorkDays getWorkDays() {
        return workDays;
    }

    public Boolean getTemporary() {
        return temporary;
    }

    public void setTemporary(Boolean temporary) {
        this.temporary = temporary;
    }

    public void setTimer() {
        if (service.isRunning()) {
            service.cancel();
            service.reset();
        }
        Period p = null;
//        for (ChartDataRow chartDataRow : getSelectedData()) {
//            List<JEVisSample> samples = chartDataRow.getSamples();
//            if (samples.size() > 0) {
//                try {
//                    p = new Period(samples.get(0).getTimestamp(), samples.get(1).getTimestamp());
//                } catch (JEVisException e) {
//                    logger.error(e);
//                }
//                break;
//            }
//        }
        if (p != null) {
            Long seconds = null;
            try {
                seconds = p.toStandardDuration().getStandardSeconds();
                seconds = seconds / 2;
            } catch (Exception e) {
                logger.error(e);
            }
            if (seconds == null) seconds = 60L;

            org.jevis.jeconfig.application.ui.Notify.info(I18n.getInstance().getString("plugin.graph.toolbar.timer.settimer")
                    + " " + seconds + " " + I18n.getInstance().getString("plugin.graph.toolbar.timer.settimer2"));

            finalSeconds = seconds;
        }

        service.start();
    }

    public void stopTimer() {
        service.cancel();
        service.reset();
    }

    public Service<Void> getService() {
        return service;
    }

    public DataSettings getDataSettings() {
        return dataSettings;
    }

    public DataModel getDataModel() {
        return dataModel;
    }

    public AnalysisHandler getAnalysisHandler() {
        return analysisHandler;
    }

    public FavoriteAnalysisHandler getFavoriteAnalysisHandler() {
        return favoriteAnalysisHandler;
    }

    static class ChartComparator implements Comparator<Chart> {
        private final AlphanumComparator alphanumComparator = new AlphanumComparator();

        @Override
        public int compare(Chart o1, Chart o2) {
            return o1.getChartName().compareTo(o2.getChartName());
        }
    }
}
