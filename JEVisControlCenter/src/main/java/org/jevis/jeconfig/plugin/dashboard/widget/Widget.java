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
package org.jevis.jeconfig.plugin.dashboard.widget;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.CacheHint;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.effect.DropShadow;
import javafx.scene.effect.GaussianBlur;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.Modality;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.Chart.data.ChartDataRow;
import org.jevis.jeconfig.plugin.dashboard.DashboardControl;
import org.jevis.jeconfig.plugin.dashboard.WidgetMoveResizeSupport;
import org.jevis.jeconfig.plugin.dashboard.config2.JsonNames;
import org.jevis.jeconfig.plugin.dashboard.config2.Size;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetPojo;
import org.jevis.jeconfig.plugin.dashboard.datahandler.DataModelDataHandler;
import org.joda.time.DateTime;
import org.joda.time.Interval;

import java.util.*;


/**
 * Abstract base class for all dashboard widgets.
 *
 * <p>Each concrete widget subclass must implement:
 * <ul>
 *   <li>{@link #updateData(Interval)} — reload data from JEVis for the given time interval</li>
 *   <li>{@link #updateConfig()} — apply the current {@link #config} POJO to the widget's visual state</li>
 *   <li>{@link #makeContent()} — build the widget's main content node</li>
 *   <li>{@link #typeID()} — return the widget's unique type identifier (e.g. {@code "Value"})</li>
 *   <li>{@link #isStatic()} — return {@code true} for decorative widgets that never load data</li>
 * </ul>
 *
 * <p>The widget overlay stack (from bottom to top): content → alert → edit/drag overlay.
 * Moving and resizing with the mouse is wired automatically via {@link WidgetMoveResizeSupport}.
 */
public abstract class Widget extends Region {
    private static final Logger logger = LogManager.getLogger(Widget.class);
    public final DashboardControl control;
    private final String TYPE = "type";
    private final org.jevis.api.JEVisDataSource jeVisDataSource;
    private final Size size = new Size(100, 150);
    private final AnchorPane contentRoot = new AnchorPane();
    private final AnchorPane editPane = new AnchorPane();
    private final AnchorPane alertPane = new AnchorPane();
    /* tender point 06: badge of the worst fault of the widget's rows (open alarm, overdue data, outside limits) */
    private final AnchorPane faultPane = new AnchorPane();
    private final Label faultBadge = new Label("!");
    /** room kept free on the right for the fault badge (18 px badge + 4 px margin + 2 px gap), as in the web app */
    private static final double BADGE_SPACE = 24.0;
    private volatile List<Faults.Fault> faults = new ArrayList<>();
    private volatile Map<Long, List<Faults.Fault>> faultsById = new HashMap<>();
    private final StackPane loadingPane = new StackPane();
    private final BooleanProperty editable = new SimpleBooleanProperty(false);
    private final ProgressIndicator progressIndicator = new ProgressIndicator();
    private final Label label = new Label();
    private final Tooltip tt = new Tooltip("");
    /* every widget has its own move/resize state */
    private final WidgetMoveResizeSupport moveResizeSupport = new WidgetMoveResizeSupport(this);
    public WidgetPojo config;
    public Size previewSize = new Size(28, 28);
    protected DataModelDataHandler sampleHandler;
    double widthCache;
    /* the node set by setGraphic(), needed to round its corners with a clip */
    private Node graphicNode;
    double heightCache;

    public Widget(DashboardControl control, WidgetPojo config) {
        super();
        logger.debug("new Widget with config");
        this.control = control;
        this.jeVisDataSource = control.getDataSource();

        if (config != null) {
            this.config = config;
        } else {
            this.config = createDefaultConfig();
        }


        initLayout();
        setCacheHint(CacheHint.QUALITY);
        setCache(true);
    }

    @Override
    protected double computePrefWidth(double height) {
        return widthCache != 0 ? widthCache : super.computePrefWidth(height);
    }

    @Override
    protected double computePrefHeight(double width) {
        return heightCache != 0 ? heightCache : super.computePrefHeight(width);
    }
    public DashboardControl getControl() {
        return this.control;
    }

    private void initLayout() {
        logger.debug("initLayout() {}", config.getTitle());
        makeDragDropOverlay();
        makeWindowForm();
        /** disabled because the animation eats a lot of performance for bigger Dashboards**/
        //makeLoadingOverlay();
        makeAlertOverlay();
        makeFaultOverlay();

        this.getChildren().addAll(
                this.contentRoot,
                this.alertPane,
                this.faultPane,
                this.editPane
                //this.loadingPane
        );
        moveResizeSupport.install();

        this.layoutYProperty().addListener((observable, oldValue, newValue) -> {
            this.config.setyPosition(newValue.doubleValue());
        });

        this.layoutXProperty().addListener((observable, oldValue, newValue) -> {
            this.config.setxPosition(newValue.doubleValue());
        });


        setOnMouseClicked(event -> {
            if ((event.getButton() == MouseButton.PRIMARY) && (event.getClickCount() == 1)) {
                if (event.isShiftDown()) {
                    debug();
                    event.consume();
                } else if (!this.editable.get() && HISTORY_TYPES.contains(typeID())) {
                    /* widgets without an own click handler (Shape); the others call openHistory() themselves */
                    openHistory();
                }
            }
        });


        updateConfig(this.config);
        logger.debug("initLayout() done {}", config.getTitle());
    }

    abstract public void debug();

    /** widget types whose rows get fault badges (tender point 06) */
    public static final Set<String> FAULT_TYPES = new HashSet<>(Arrays.asList("Value", "Gauge", "LinearGauge", "Battery",
            "Shape", "String Value", "Table", "Pie", "Ranking"));
    /** widget types that open the history popup on a click in view mode */
    public static final Set<String> HISTORY_TYPES = new HashSet<>(Arrays.asList("Value", "Gauge", "LinearGauge", "Battery",
            "Shape", "String Value"));

    /** @return the data rows whose faults the widget shows (empty for other widget types) */
    public List<ChartDataRow> faultRows() {
        if (!FAULT_TYPES.contains(typeID()) || this.sampleHandler == null) return new ArrayList<>();
        return new ArrayList<>(this.sampleHandler.getChartDataRows());
    }

    /** @return the object ids of {@link #faultRows()} */
    public Set<Long> faultObjectIds() {
        Set<Long> ids = new LinkedHashSet<>();
        for (ChartDataRow row : faultRows()) {
            try {
                if (row.getObject() != null) ids.add(row.getObject().getID());
            } catch (Exception ex) {
                logger.debug("No object of a row of widget {}", config.getUuid(), ex);
            }
        }
        return ids;
    }

    /** @return the current faults of the widget's rows, worst first */
    public List<Faults.Fault> getFaults() {
        return faults;
    }

    /** @return the faults by row object id of the last request */
    public Map<Long, List<Faults.Fault>> getFaultsById() {
        return faultsById;
    }

    /** Sets the faults from the answer of {@code GET /web/rows/faults} (any thread). */
    public void setFaults(Map<Long, List<Faults.Fault>> byId) {
        List<Faults.Fault> list = Faults.of(faultObjectIds(), byId);
        this.faults = list;
        this.faultsById = byId != null ? byId : new HashMap<>();
        Platform.runLater(() -> {
            boolean show = !list.isEmpty();
            faultPane.setVisible(show);
            if (show) {
                faultBadge.setStyle("-fx-background-color: " + Faults.color(list.get(0).kind) + "; -fx-background-radius: 9;"
                        + " -fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 11px; -fx-alignment: center;");
                StringBuilder text = new StringBuilder();
                for (Faults.Fault f : list) {
                    if (text.length() > 0) text.append('\n');
                    text.append(f.text);
                }
                faultBadge.setTooltip(new Tooltip(text.toString()));
                faultBadge.setAccessibleText(text.toString());
            }
            placeGraphic();
            onFaults(list);
        });
    }

    /** Called on the FX thread after the faults changed (Shape: fault colour). */
    protected void onFaults(List<Faults.Fault> faults) {
    }

    /** Opens the history popup of the widget's rows (view mode only). */
    public void openHistory() {
        if (this.editable.get() || control.editableProperty.get()) return;
        HistoryDialog.open(this);
    }

    private void makeFaultOverlay() {
        this.faultPane.setVisible(false);
        this.faultPane.setPickOnBounds(false);
        faultBadge.setMinSize(18, 18);
        faultBadge.setPrefSize(18, 18);
        faultBadge.setMaxSize(18, 18);
        /* the widget (a Region) lays its children out at their preferred size: as wide as the content, badge right */
        this.faultPane.prefWidthProperty().bind(this.contentRoot.widthProperty());
        this.faultPane.setPrefHeight(26);
        this.faultPane.getChildren().add(faultBadge);
        AnchorPane.setRightAnchor(faultBadge, 4d);
        AnchorPane.setTopAnchor(faultBadge, 4d);
    }

    abstract public WidgetPojo createDefaultConfig();


    public void updateConfig(WidgetPojo config) {
        logger.debug("updateConfig: '{}',{},{}", config.getTitle(), config.hashCode(), (config != null));
        this.config = config;

        setNodeSize(this.config.getSize().getWidth(), this.config.getSize().getHeight());
        setBorder(this.config.getBorderSize());
        layoutXProperty().set(this.config.getxPosition());
        layoutYProperty().set(this.config.getyPosition());


        if (this.config.getShowShadow()) {
            DropShadow dropShadow = new DropShadow();
            dropShadow.setRadius(5.0);
            dropShadow.setOffsetX(3.0);
            dropShadow.setOffsetY(3.0);
            dropShadow.setColor(Color.BLACK);
            this.contentRoot.setEffect(dropShadow);
        } else {
            this.contentRoot.setEffect(null);
        }

        if (!config.getTooltip().equals("")) {
            tt.setText(config.getTooltip());
            Tooltip.install(this, this.tt);
        } else {
            tt.setText("");
            Tooltip.uninstall(this, this.tt);
        }

        try {
            setBackgroundColor(this.config.getBackgroundColor());
            //updateConfig();

        } catch (Exception ex) {
            logger.debug(ex);
        }
    }


    public void setGlow(boolean glow, boolean ishighlightModus) {

        Platform.runLater(() -> {
//            logger.debug("[{}] setGlow: {},{}", getConfig().getUuid(), glow, ishighlightModus);
            this.setEffect(null);

            if (glow) {
                DropShadow borderGlow = new DropShadow();
                borderGlow.setOffsetY(-0f);
                borderGlow.setOffsetX(-0f);
                borderGlow.setColor(Color.BLUE);
                borderGlow.setWidth(30);
                borderGlow.setHeight(30);

                this.setEffect(borderGlow);
            } else if (ishighlightModus) {

                GaussianBlur gaussianBlur = new GaussianBlur();
                gaussianBlur.setRadius(5d);
                this.setEffect(gaussianBlur);

            }
        });

    }

    public WidgetPojo getConfig() {
        return this.config;
    }

    /**
     * @return the decimal places for the values of a data row (upstream issue #1194): the decimal digits of the data
     * point in this widget if set, then the explicit setting of the widget, otherwise the decimal places of the data
     * row (see {@link WidgetPojo#isDecimalsAuto()})
     */
    public int getDecimals(ChartDataRow dataRow) {
        if (dataRow != null && dataRow.getDecimalDigits() > -1) {
            return dataRow.getDecimalDigits();
        }
        if (dataRow != null && this.config.isDecimalsAuto()) {
            return dataRow.dataRowDecimals();
        }
        return this.config.getDecimals() != null ? this.config.getDecimals() : WidgetPojo.DEFAULT_DECIMALS;
    }


    public JEVisDataSource getDataSource() {
        return this.jeVisDataSource;
    }


    public void setEditable(boolean editable) {
//        logger.debug("Widget setEditable {}", editable);
        moveResizeSupport.setEnabled(editable);
        this.editPane.setVisible(editable);
        this.editable.setValue(editable);
    }

    public void showAlertOverview(boolean show, String message) {
        Platform.runLater(() -> {
            this.alertPane.setVisible(show);
            Tooltip tooltip = new Tooltip(message);
            label.setTooltip(tooltip);
        });

    }

    private void makeAlertOverlay() {
        this.alertPane.setVisible(false);
        label.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        Region alert = JEConfig.getSVGImage(Icon.Warning, 16d, 16d, Icon.CSS_WARNING);
        label.setGraphic(alert);
        this.alertPane.getChildren().add(label);
        AnchorPane.setLeftAnchor(alert, 8d);
        AnchorPane.setTopAnchor(alert, 8d);
    }

    /**
     * @deprecated
     */
    @Deprecated
    private void makeLoadingOverlay() {
        this.loadingPane.setVisible(false);
        progressIndicator.setMaxSize(100, 100);
        this.loadingPane.getChildren().add(progressIndicator);
        StackPane.setAlignment(progressIndicator, Pos.CENTER);
        this.loadingPane.setBackground(new Background(new BackgroundFill(Color.WHITE, new CornerRadii(0), new Insets(0, 0, 0, 0))));
        this.loadingPane.setOpacity(0.4);
    }

    private void makeDragDropOverlay() {
        this.editPane.setVisible(false);

        this.editPane.setBackground(new Background(new BackgroundFill(Color.GREY, new CornerRadii(0), new Insets(0, 0, 0, 0))));
        this.editPane.setOpacity(0.0);//0.7


        final ContextMenu contextMenu = new ContextMenu();
        MenuItem delete = new MenuItem("Delete", JEConfig.getSVGImage(Icon.DELETE, 18, 18));
        delete.setOnAction(new EventHandler<ActionEvent>() {
            @Override
            public void handle(ActionEvent e) {
                Widget.this.control.removeWidget(Widget.this);
            }
        });
        MenuItem configItem = new MenuItem("Open Configuration", JEConfig.getSVGImage(Icon.SETTINGS, 18, 18));
        configItem.setOnAction(new EventHandler<ActionEvent>() {
            @Override
            public void handle(ActionEvent e) {
                try {
                    Widget.this.openConfig();
                } catch (Exception ex) {
                    logger.error("Failed to open widget config from context menu", ex);
                }
            }
        });

        MenuItem layerUPItem = new MenuItem("Layer UP", JEConfig.getSVGImage(Icon.ARROW_UP, 18, 18));
        layerUPItem.setOnAction(new EventHandler<ActionEvent>() {
            @Override
            public void handle(ActionEvent e) {
                try {
                    Widget.this.getConfig().setLayer(Widget.this.getConfig().getLayer() + 1);
                    //debugLayers();
                    control.redrawDashboardPane();
                } catch (Exception ex) {
                    logger.error("Failed to move widget layer up", ex);
                }
            }
        });


        MenuItem layerDownItem = new MenuItem("Layer Down", JEConfig.getSVGImage(Icon.ARROW_DOWN, 18, 18));
        layerDownItem.setOnAction(new EventHandler<ActionEvent>() {
            @Override
            public void handle(ActionEvent e) {
                try {
                    Widget.this.getConfig().setLayer(Widget.this.getConfig().getLayer() - 1);
                    control.redrawDashboardPane();
                } catch (Exception ex) {
                    logger.error("Failed to move widget layer down", ex);
                }
            }
        });

        GridPane gridPane = new GridPane();
        gridPane.setHgap(8);
        gridPane.setVgap(8);
        gridPane.setPadding(new Insets(0, 5, 0, 5));
        //Label typeLabel = new Label("Type:");
        Label idLabel = new Label("ID:");
        //gridPane.add(typeLabel, 0, 0);
        gridPane.add(idLabel, 0, 1);
        //gridPane.add(new Label(typeID()), 1, 0);
        gridPane.add(new Label(getConfig().getUuid() + ""), 1, 1);

        CustomMenuItem infoMenuItem = new CustomMenuItem(gridPane);
        infoMenuItem.setHideOnClick(false);
        infoMenuItem.setDisable(true);

        SeparatorMenuItem separatorMenuItem = new SeparatorMenuItem();


        contextMenu.getItems().addAll(infoMenuItem, separatorMenuItem, configItem, layerUPItem, layerDownItem, new SeparatorMenuItem(), delete);

        //this.editPane.setMouseTransparent(false);
        this.editPane.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                try {
                    Widget.this.openConfig();
                    event.consume();
                } catch (Exception ex) {
                    logger.error("Failed to open widget config on double-click", ex);
                }
            }

            if ((event.getButton() == MouseButton.PRIMARY) && (event.getClickCount() == 1)) {
                if (event.isControlDown()) {
                    List<Widget> toToggle = new ArrayList<>();
                    toToggle.add(this);
                    control.addToWidgetSelection(toToggle);
                    event.consume();
                } else if (event.isAltDown()) {
                    logger.debug("Is alt selected: " + this);
                    control.setSelectAllFromType(this);
                    event.consume();
                } else {
                    control.setSelectedWidget(this);
                    event.consume();
                }
            }


            if (event.getButton().equals(MouseButton.SECONDARY)) {
                if (event.isShiftDown()) {
                    /* debug help to show json */
                    try {
                        Alert.AlertType alertAlertType;
                        org.jevis.jeconfig.application.ui.SucDialog<javafx.scene.control.ButtonType> alert = org.jevis.jeconfig.application.ui.SucDialog.result("", null, org.jevis.jeconfig.application.ui.SucDialog.Size.L);
                        alert.initModality(Modality.NONE);
                        alert.setResizable(true);
                        alert.setTitle("Widget: " + getConfig().getTitle());

                        ObjectMapper objectMapper = new ObjectMapper();
                        TextArea textArea = new TextArea(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(this.toNode()));
                        textArea.setPrefColumnCount(40);
                        textArea.setPrefRowCount(20);
                        textArea.setEditable(false);
                        textArea.setWrapText(true);
                        alert.getDialogPane().setContent(textArea);
                        alert.show();
                        event.consume();
                    } catch (Exception ex) {
                        logger.error("Failed to show widget JSON debug info", ex);
                    }

                } else {
                    contextMenu.show(this.editPane, event.getScreenX(), event.getScreenY());
                    event.consume();
                }

            }

        });


    }

    private void debugLayers() {
        logger.debug("Layers:");
        control.getWidgets().stream().sorted((o1, o2) -> o1.getConfig().getLayer().compareTo(o2.getConfig().getLayer())).forEach(widget -> {
            logger.debug("L: " + widget.getConfig().getLayer() + "  " + widget.getConfig().getTitle());
        });
    }

    public void setNodeSize(double width, double height) {

        logger.debug("setNodeSize: old w:{}/h:{}  new w:{}/h:{}", this.getWidth(), this.getHeight(), width, height);
        logger.debug("setNodePos : old x:{}/y:{}", this.getLayoutX(), this.getLayoutY());

        Platform.runLater(() -> {
            this.contentRoot.setMaxHeight(height);
            this.contentRoot.setMinHeight(height);
            this.contentRoot.setPrefHeight(height);

            this.contentRoot.setMinWidth(width);
            this.contentRoot.setMinWidth(width);
            this.contentRoot.setPrefWidth(width);


            this.editPane.setMaxHeight(height);
            this.editPane.setMinHeight(height);
            this.editPane.setPrefHeight(height);

            this.editPane.setMinWidth(width);
            this.editPane.setMinWidth(width);
            this.editPane.setPrefWidth(width);


            this.loadingPane.setMaxHeight(height);
            this.loadingPane.setMinHeight(height);
            this.loadingPane.setPrefHeight(height);

            this.loadingPane.setMinWidth(width);
            this.loadingPane.setMinWidth(width);
            this.loadingPane.setPrefWidth(width);

            setMaxWidth(width);
            setMinWidth(width);
            setPrefWidth(width);

            setMaxHeight(height);
            setMinHeight(height);
            setPrefHeight(height);

            size.setHeight(height);
            size.setWidth(width);
            this.config.setSize(size);
            /* performance workaround, update y/x if the drag&Drop event moves and resize at the same time */
            this.config.setxPosition(getLayoutX());
            this.config.setyPosition(getLayoutY());
        });
    }


    private void makeWindowForm() {
        setBackgroundColor(this.config.getBackgroundColor());
    }

    private void setBackgroundColor(Color color) {
        Background bgColor = new Background(new BackgroundFill(color, getCornerRadii(), Insets.EMPTY));
        this.contentRoot.setBackground(bgColor);
    }

    private CornerRadii getCornerRadii() {
        double radius = this.config != null ? this.config.getCornerRadius() : 0d;
        return radius > 0 ? new CornerRadii(radius) : CornerRadii.EMPTY;
    }

    /**
     * Rounds the corners of the widget content. Most widgets paint their own (rectangular) background,
     * so the content node is clipped to the rounded shape inside the border.
     */
    private void updateGraphicClip() {
        if (this.graphicNode == null) {
            return;
        }
        double radius = this.config != null ? this.config.getCornerRadius() : 0d;
        if (radius <= 0) {
            this.graphicNode.setClip(null);
            return;
        }

        double borderWidth = 0d;
        if (this.config.getBorderSize() != null) {
            borderWidth = Math.max(0d, this.config.getBorderSize().getTop());
        }
        /* the content is already laid out inside the border (AnchorPane insets), so the clip follows its own bounds */
        final Node node = this.graphicNode;
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(Bindings.createDoubleBinding(() -> node.getLayoutBounds().getWidth(), node.layoutBoundsProperty()));
        clip.heightProperty().bind(Bindings.createDoubleBinding(() -> node.getLayoutBounds().getHeight(), node.layoutBoundsProperty()));
        double innerRadius = Math.max(0d, radius - borderWidth);
        clip.setArcWidth(innerRadius * 2);
        clip.setArcHeight(innerRadius * 2);
        this.graphicNode.setClip(clip);
    }

    public abstract ImageView getImagePreview();


    private void setBorder(BorderWidths newValue) {
        Color borderColor = this.config != null && this.config.getBorderColor() != null ? this.config.getBorderColor() : Color.BLACK;
        this.contentRoot.setBorder(new Border(new BorderStroke(borderColor,
                BorderStrokeStyle.SOLID, getCornerRadii(), newValue)));
        updateGraphicClip();
    }

    public void showProgressIndicator(boolean show) {
        Platform.runLater(() -> {
            try {
                if (show) {
                    loadingPane.setVisible(true);
                } else {
                    logger.debug("Hide loading: widget: {}", getConfig().getUuid());
                    loadingPane.setVisible(false);
                }
            } catch (Exception ex) {
                logger.error(ex);
            }
        });


    }

    public void setGraphic(Node node) {
        this.contentRoot.getChildren().clear();
        this.contentRoot.getChildren().add(node);
        if (this.graphicNode != null && this.graphicNode != node) {
            this.graphicNode.setClip(null);
        }
        this.graphicNode = node;
        updateGraphicClip();
        AnchorPane.setBottomAnchor(node, 0.0);
        AnchorPane.setTopAnchor(node, 0.0);
        AnchorPane.setLeftAnchor(node, 0.0);
        placeGraphic();
    }

    /** Right edge of the content: widgets with a text value keep it clear of the fault badge in the corner. */
    private void placeGraphic() {
        if (this.graphicNode == null) return;
        boolean reserve = reservesBadgeSpace() && this.faultPane.isVisible();
        AnchorPane.setRightAnchor(this.graphicNode, reserve ? BADGE_SPACE : 0.0);
    }

    /** @return true if the widget shows a text value that the fault badge would cover (Value, String Value) */
    protected boolean reservesBadgeSpace() {
        return false;
    }

    /**
     * This function will be called if a new Value arrives
     */
    public abstract void updateData(Interval interval);

    public abstract void updateLayout();

    public abstract void updateConfig();

    /**
     * returns true if the content is static and does not need an updateData()
     *
     * @return
     */
    public abstract boolean isStatic();


    /**
     * @return
     */
    public abstract List<DateTime> getMaxTimeStamps();

    /**
     * Init will be called ones if the the widget will be created
     */
    public abstract void init();


    /**
     * Unique ID of this Widget for CSS
     */
    public abstract String typeID();

    public void openConfig() {
    }


    public abstract ObjectNode toNode();

    public ObjectNode createDefaultNode() {
        ObjectMapper mapper = new ObjectMapper();

        ObjectNode widgetNode = mapper.createObjectNode();
        widgetNode
                .put(JsonNames.Widget.UUID, this.config.getUuid())
                .put(JsonNames.Widget.TYPE, typeID())
                .put(JsonNames.Widget.TITLE, this.config.getTitle())
                .put(JsonNames.Widget.TOOLTIP, this.config.getTooltip())
                .put(JsonNames.Widget.BACKGROUND_COLOR, this.config.getBackgroundColor().toString())
                .put(JsonNames.Widget.FONT_COLOR, this.config.getFontColor().toString())
                .put(JsonNames.Widget.FONT_SIZE, this.config.getFontSize())
                .put(JsonNames.Widget.FONT_WEIGHT, this.config.getFontWeight().toString())
                .put(JsonNames.Widget.FONT_POSTURE, this.config.getFontPosture().toString())
                .put(JsonNames.Widget.FONT_UNDERLINED, this.config.getFontUnderlined())
                .put(JsonNames.Widget.TITLE_POSITION, this.config.getTitlePosition().toString())
                .put(JsonNames.Widget.BORDER_SIZE, this.config.getBorderSize().getTop())
                .put(JsonNames.Widget.BORDER_COLOR, this.config.getBorderColor().toString())
                .put(JsonNames.Widget.CORNER_RADIUS, this.config.getCornerRadius())
                .put(JsonNames.Widget.SHOW_SHADOW, this.config.getShowShadow())
                .put(JsonNames.Widget.LAYER, this.config.getLayer())
                .put(JsonNames.Widget.WIDTH, this.config.getSize().getWidth())
                .put(JsonNames.Widget.HEIGHT, this.config.getSize().getHeight())
                .put(JsonNames.Widget.DECIMALS, this.config.getDecimals())
                .put(JsonNames.Widget.SHOW_VALUE, this.config.getShowValue())
                .put(JsonNames.Widget.X_POS, this.config.getxPosition())
                .put(JsonNames.Widget.Y_POS, this.config.getyPosition())
                .put(JsonNames.Widget.FIXED_TIMEFRAME, this.config.getFixedTimeframe())
                .put(JsonNames.Widget.FORCED_TIMEFRAME, this.config.getForcedTimeFrame());
        if (this.config.getDecimalsAuto() != null) {
            widgetNode.put(JsonNames.Widget.DECIMALS_AUTO, this.config.getDecimalsAuto());
        }
        /* R12: written only when on (absent = off), like the web app */
        if (this.config.getShowEstimated()) {
            widgetNode.put(JsonNames.Widget.SHOW_ESTIMATED, true);
        }

        return widgetNode;
    }

    public Tooltip getTt() {
        return tt;
    }

    public Double getXPos() {
        return getConfig().getxPosition();
    }

    public Double getYPos() {
        return getConfig().getyPosition();
    }


    @Override
    public boolean equals(Object object) {
        if (object instanceof Widget) {
            Widget otherObject = (Widget) object;
            if (otherObject.getConfig() != null && this.getConfig() != null) {
                return (otherObject.getConfig().getUuid() == this.getConfig().getUuid());
            }
        }

        return false;
    }

    @Override
    public Widget clone() {
        try {
            logger.debug("Clone Widget: " + config);
            ObjectNode json = this.toNode();
            WidgetPojo newConfig = new WidgetPojo(json);
            return Widgets.createWidget(typeID(), control, newConfig);
        } catch (Exception e) {
            logger.error("Failed to clone widget", e);
        }
        return null;
    }
}
