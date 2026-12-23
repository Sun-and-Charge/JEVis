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
package org.jevis.jeconfig.plugin.dashboard.widget;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import netscape.javascript.JSObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisObject;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.navigation.PluginSidebar;
import org.jevis.jeconfig.plugin.dashboard.DashBordPlugIn;
import org.jevis.jeconfig.plugin.dashboard.DashboardControl;
import org.jevis.jeconfig.plugin.dashboard.config2.ConfigTab;
import org.jevis.jeconfig.plugin.dashboard.config2.MapNode;
import org.jevis.jeconfig.plugin.dashboard.config2.Size;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetConfigDialog;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetPojo;
import org.jevis.jeconfig.plugin.object.ObjectPlugin;
import org.joda.time.DateTime;
import org.joda.time.Interval;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Map widget (tender point 06): the places (buildings, organisations with coordinates) below a scope object on a map
 * with their status, shown by the web app's embed page {@code /app/embed/map} in a WebView. The page gets the access
 * token in the URL fragment and a fresh one from the bridge {@code window.jevisToken()}; {@code window.jevisOpen(kind,
 * id)} opens a dashboard in the dashboard plugin or a place in the configuration plugin.
 */
public class MapWidget extends Widget {

    public static final String WIDGET_ID = "Map";
    public static final String MAP_NODE_NAME = "map";
    private static final Logger logger = LogManager.getLogger(MapWidget.class);
    /** counts the loads of this widget, see {@link #load(boolean)} */
    private int loadCount = 0;
    /** a token valid for less than this is refreshed before it goes to the page */
    private static final long TOKEN_MIN_SECONDS = 60;
    private final ObjectMapper mapper = new ObjectMapper();
    private final StackPane rootPane = new StackPane();
    private final Label message = new Label();
    /** strong reference: the WebView only keeps a weak one to objects set with setMember */
    private final Bridge bridge = new Bridge();
    private MapNode mapNode = new MapNode();
    private WebView webView;
    private String loadedPath;

    public MapWidget(DashboardControl control, WidgetPojo config) {
        super(control, config);
        setId(WIDGET_ID);
    }

    static String text(String key, String de, String en) {
        return PluginSidebar.text(key, de, en);
    }

    /** JS bridge of the embed page; public for the WebView's reflection. Never logs the token. */
    public class Bridge {
        /** @return a valid access token of the current login, null for Basic auth or SSO */
        public String token() {
            try {
                if (getDataSource() instanceof JEVisDataSourceWS) {
                    return ((JEVisDataSourceWS) getDataSource()).getFreshAccessToken(TOKEN_MIN_SECONDS);
                }
            } catch (Exception ex) {
                logger.warn("Could not get an access token for the map widget");
            }
            return null;
        }

        /** "dashboard": opens the dashboard in the dashboard plugin; "object" or "overview": the object in the configuration plugin */
        public void open(String kind, String id) {
            long objectId;
            try {
                objectId = (long) Double.parseDouble(id);
            } catch (Exception ex) {
                return;
            }
            Platform.runLater(() -> {
                try {
                    JEVisObject object = getDataSource().getObject(objectId);
                    if (object == null) return;
                    if ("dashboard".equals(kind)) {
                        JEConfig.openObjectInPlugin(DashBordPlugIn.PLUGIN_NAME, object);
                    } else if ("object".equals(kind) || "overview".equals(kind)) {
                        JEConfig.openObjectInPlugin(ObjectPlugin.PLUGIN_NAME, object);
                    }
                } catch (Exception ex) {
                    logger.error("Could not open {} {} from the map widget", kind, objectId, ex);
                }
            });
        }
    }

    @Override
    public void debug() {
    }

    @Override
    public WidgetPojo createDefaultConfig() {
        WidgetPojo widgetPojo = new WidgetPojo();
        widgetPojo.setTitle(text("plugin.dashboard.mapwidget.newname", "Neue Karte", "New map"));
        widgetPojo.setType(typeID());
        widgetPojo.setSize(new Size(control.getActiveDashboard().yGridInterval * 12, control.getActiveDashboard().xGridInterval * 16));
        widgetPojo.setBorderSize(BorderWidths.EMPTY);
        return widgetPojo;
    }

    @Override
    public void updateData(Interval interval) {
    }

    @Override
    public void updateLayout() {
    }

    @Override
    public void updateConfig() {
        Platform.runLater(() -> {
            rootPane.setBackground(new Background(new BackgroundFill(this.config.getBackgroundColor(), CornerRadii.EMPTY, Insets.EMPTY)));
            load(false);
        });
    }

    /** Loads the embed page with the current settings (FX thread); unchanged settings only with {@code force}. */
    private void load(boolean force) {
        if (webView == null) return;
        if (!(getDataSource() instanceof JEVisDataSourceWS)) {
            showMessage(text("plugin.dashboard.mapwidget.nows", "Die Karte braucht eine Verbindung zum Web-Service.", "The map needs a connection to the web service."));
            return;
        }
        String path = mapNode.embedPath();
        if (!force && path.equals(loadedPath)) return;
        String token = bridge.token();
        if (token == null) {
            showMessage(text("plugin.dashboard.mapwidget.notoken",
                    "Die Karte braucht eine Anmeldung mit Token (nicht Basic-Auth oder SSO).",
                    "The map needs a token login (not Basic auth or SSO)."));
            return;
        }
        String host = ((JEVisDataSourceWS) getDataSource()).getHost().replaceAll("/+$", "");
        loadedPath = path;
        message.setVisible(false);
        webView.setVisible(true);
        /* the address holds the token: never log it */
        /* each load its own address: a second load of the same address that differs only in the fragment (the
           token) is a jump within the page for WebKit and cancels the running load (empty map, seen 2026-12-22) */
        String separator = path.contains("?") ? "&" : "?";
        webView.getEngine().load(host + path + separator + "load=" + (++loadCount) + MapNode.tokenFragment(token));
    }

    private void showMessage(String text) {
        message.setText(text);
        message.setVisible(true);
        if (webView != null) webView.setVisible(false);
    }

    /** sets the bridge functions on the page's window, before the page's own scripts where possible */
    private void installBridge(WebEngine engine) {
        try {
            JSObject window = (JSObject) engine.executeScript("window");
            window.setMember("jevisBridge", bridge);
            engine.executeScript("window.jevisToken = function () { return window.jevisBridge.token(); };"
                    + "window.jevisOpen = function (kind, id) { window.jevisBridge.open(String(kind), String(id)); };");
        } catch (Exception ex) {
            logger.debug("Could not install the map bridge", ex);
        }
    }

    @Override
    public boolean isStatic() {
        return true;
    }

    @Override
    public List<DateTime> getMaxTimeStamps() {
        return new ArrayList<>();
    }

    @Override
    public void init() {
        try {
            JsonNode node = this.config.getConfigNode(MAP_NODE_NAME);
            if (node != null) {
                mapNode = mapper.treeToValue(node, MapNode.class);
            }
        } catch (Exception ex) {
            logger.error("Failed to read map widget config", ex);
        }
        message.setWrapText(true);
        message.setTextFill(Color.web("#5f6b7a"));
        message.setPadding(new Insets(8));
        message.setVisible(false);

        webView = new WebView();
        webView.setContextMenuEnabled(false);
        WebEngine engine = webView.getEngine();
        engine.documentProperty().addListener((o, oldValue, document) -> {
            if (document != null) installBridge(engine);
        });
        engine.getLoadWorker().stateProperty().addListener((o, oldValue, state) -> {
            if (state == Worker.State.SUCCEEDED) {
                installBridge(engine);
            } else if (state == Worker.State.FAILED) {
                loadedPath = null;
                showMessage(text("plugin.dashboard.mapwidget.error", "Die Karte kann nicht geladen werden.", "The map cannot be loaded."));
            }
        });
        rootPane.getChildren().setAll(webView, message);

        /* release the page when the widget leaves the dashboard, load it again when it comes back */
        rootPane.sceneProperty().addListener((o, oldValue, scene) -> {
            if (scene == null) {
                loadedPath = null;
                webView.getEngine().load("about:blank");
            } else {
                load(false);
            }
        });
        setGraphic(rootPane);
    }

    @Override
    public void openConfig() {
        WidgetConfigDialog widgetConfigDialog = new WidgetConfigDialog(this);
        widgetConfigDialog.addGeneralTabsDataModel(null);
        widgetConfigDialog.addTab(new MapTab());

        Optional<ButtonType> result = widgetConfigDialog.showAndWait();
        if (result.isPresent() && result.get() == ButtonType.OK) {
            try {
                widgetConfigDialog.commitSettings();
                control.updateWidget(this);
                Platform.runLater(() -> load(true));
            } catch (Exception ex) {
                logger.error(ex);
            }
        }
    }

    /** settings tab: scope, zoom (automatic or fixed), centre, status colours */
    private class MapTab extends Tab implements ConfigTab {
        private final CheckBox scopeBox = new CheckBox(text("plugin.dashboard.mapwidget.scope", "Nur unterhalb von", "Only below"));
        private final Label scopeLabel = new Label();
        private final CheckBox autoZoom = new CheckBox(text("plugin.dashboard.mapwidget.autozoom", "Zoom automatisch an die Orte anpassen", "Fit the zoom to the places"));
        private final Spinner<Integer> zoom = new Spinner<>(MapNode.MIN_ZOOM, MapNode.MAX_ZOOM, 12);
        private final CheckBox centreBox = new CheckBox(text("plugin.dashboard.mapwidget.centre", "Fester Mittelpunkt", "Fixed centre"));
        private final TextField lat = new TextField();
        private final TextField lon = new TextField();
        private final Label centreError = new Label();
        private final CheckBox showStatus = new CheckBox(text("plugin.dashboard.mapwidget.status", "Status farbig anzeigen", "Show the status in colour"));
        private long scopeID;

        MapTab() {
            super(text("plugin.dashboard.mapwidget.tab", "Karte", "Map"));
            scopeID = mapNode.getObjectID();
            scopeBox.setSelected(scopeID > 0);
            updateScopeLabel();
            Button choose = new Button(text("plugin.dashboard.mapwidget.choose", "Auswählen …", "Choose …"));
            choose.disableProperty().bind(scopeBox.selectedProperty().not());
            choose.setOnAction(event -> chooseScope());

            autoZoom.setSelected(mapNode.getZoom() < 0);
            if (mapNode.getZoom() > 0) zoom.getValueFactory().setValue(mapNode.getZoom());
            zoom.disableProperty().bind(autoZoom.selectedProperty());
            zoom.setEditable(true);

            centreBox.setSelected(mapNode.hasCentre());
            if (mapNode.hasCentre()) {
                lat.setText(String.format(Locale.ROOT, "%.6f", mapNode.getLat()));
                lon.setText(String.format(Locale.ROOT, "%.6f", mapNode.getLon()));
            }
            lat.setPromptText(text("plugin.dashboard.mapwidget.lat", "Breite, z. B. 50.1109", "Latitude, e.g. 50.1109"));
            lon.setPromptText(text("plugin.dashboard.mapwidget.lon", "Länge, z. B. 8.6821", "Longitude, e.g. 8.6821"));
            lat.disableProperty().bind(centreBox.selectedProperty().not());
            lon.disableProperty().bind(centreBox.selectedProperty().not());
            centreError.setTextFill(Color.web("#c62828"));
            centreError.setWrapText(true);
            showStatus.setSelected(mapNode.isShowStatus());
            lat.textProperty().addListener((o, oldValue, value) -> validateCentre());
            lon.textProperty().addListener((o, oldValue, value) -> validateCentre());
            centreBox.selectedProperty().addListener((o, oldValue, value) -> validateCentre());

            GridPane grid = new GridPane();
            grid.setPadding(new Insets(10));
            grid.setHgap(8);
            grid.setVgap(8);
            int row = 0;
            grid.add(scopeBox, 0, row);
            grid.add(new HBox(8, scopeLabel, choose), 1, row++);
            grid.add(autoZoom, 0, row++, 2, 1);
            grid.add(new Label(text("plugin.dashboard.mapwidget.zoom", "Zoomstufe (1–18)", "Zoom level (1–18)")), 0, row);
            grid.add(zoom, 1, row++);
            grid.add(centreBox, 0, row++, 2, 1);
            grid.add(new Label(text("plugin.dashboard.mapwidget.latlabel", "Breite", "Latitude")), 0, row);
            grid.add(lat, 1, row++);
            grid.add(new Label(text("plugin.dashboard.mapwidget.lonlabel", "Länge", "Longitude")), 0, row);
            grid.add(lon, 1, row++);
            grid.add(centreError, 1, row++);
            grid.add(showStatus, 0, row++, 2, 1);
            Label hint = new Label(text("plugin.dashboard.mapwidget.hint",
                    "Die Karte zeigt Liegenschaften und Organisationen mit Breite und Länge.",
                    "The map shows buildings and organisations with latitude and longitude."));
            hint.setWrapText(true);
            hint.setTextFill(Color.web("#5f6b7a"));
            grid.add(hint, 0, row, 2, 1);
            setContent(grid);
        }

        /** inline check of the centre: both numbers, latitude -90..90, longitude -180..180 */
        private void validateCentre() {
            String error = "";
            if (centreBox.isSelected()) {
                Double latitude = parse(lat.getText());
                Double longitude = parse(lon.getText());
                if (latitude == null || longitude == null || Math.abs(latitude) > 90d || Math.abs(longitude) > 180d) {
                    error = text("plugin.dashboard.mapwidget.centre.invalid",
                            "Breite muss zwischen -90 und 90, Länge zwischen -180 und 180 liegen; sonst passt die Karte den Ausschnitt an.",
                            "Latitude must be between -90 and 90, longitude between -180 and 180; otherwise the map fits the view.");
                }
            }
            centreError.setText(error);
        }

        private void updateScopeLabel() {
            String name = text("plugin.dashboard.mapwidget.scope.all", "alle lesbaren Orte", "all readable places");
            if (scopeID > 0) {
                try {
                    JEVisObject object = getDataSource().getObject(scopeID);
                    name = object != null ? object.getName() + " [" + scopeID + "]" : "[" + scopeID + "]";
                } catch (Exception ex) {
                    name = "[" + scopeID + "]";
                }
            }
            scopeLabel.setText(name);
        }

        private void chooseScope() {
            try {
                List<JEVisClass> classes = new ArrayList<>();
                for (String name : new String[]{"Building", "Organization", "Directory"}) {
                    try {
                        JEVisClass jeVisClass = getDataSource().getJEVisClass(name);
                        if (jeVisClass != null) classes.add(jeVisClass);
                    } catch (Exception ignored) {
                    }
                }
                org.jevis.jeconfig.application.Chart.ChartPluginElements.TreeSelectionDialog dialog =
                        new org.jevis.jeconfig.application.Chart.ChartPluginElements.TreeSelectionDialog(getDataSource(), classes, SelectionMode.SINGLE);
                dialog.setOnCloseRequest(event -> {
                    if (dialog.getResponse() == org.jevis.jeconfig.dialog.Response.OK
                            && !dialog.getTreeView().getSelectedObjects().isEmpty()) {
                        scopeID = dialog.getTreeView().getSelectedObjects().get(0).getID();
                        updateScopeLabel();
                    }
                });
                dialog.show();
            } catch (Exception ex) {
                logger.error("Could not choose the scope of the map widget", ex);
            }
        }

        @Override
        public void commitChanges() {
            mapNode.setObjectID(scopeBox.isSelected() ? scopeID : -1L);
            mapNode.setZoom(autoZoom.isSelected() ? -1 : zoom.getValue());
            Double latitude = centreBox.isSelected() ? parse(lat.getText()) : null;
            Double longitude = centreBox.isSelected() ? parse(lon.getText()) : null;
            mapNode.setCentre(latitude, longitude);
            mapNode.setShowStatus(showStatus.isSelected());
        }

        private Double parse(String value) {
            try {
                return value == null || value.trim().isEmpty() ? null : Double.parseDouble(value.trim().replace(',', '.'));
            } catch (NumberFormatException ex) {
                return null;
            }
        }
    }

    @Override
    public String typeID() {
        return WIDGET_ID;
    }

    @Override
    public ObjectNode toNode() {
        ObjectNode dashBoardNode = super.createDefaultNode();
        dashBoardNode.set(MAP_NODE_NAME, mapper.valueToTree(mapNode));
        return dashBoardNode;
    }

    @Override
    public ImageView getImagePreview() {
        return JEConfig.getImage(Icon.PNG_IMAGE, this.previewSize.getHeight(), this.previewSize.getWidth());
    }
}
