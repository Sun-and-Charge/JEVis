/**
 * Copyright (C) 2009 - 2015 Envidatec GmbH <info@envidatec.com>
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
package org.jevis.jeconfig;

import org.jevis.jeconfig.application.navigation.NavigationStore;
import org.jevis.jeconfig.application.navigation.Sites;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.BorderPane;
import org.jevis.api.JEVisObject;
import org.jevis.jeconfig.application.navigation.PluginSidebar;
import org.jevis.jeconfig.application.navigation.QuickSearch;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.Boxes.AnalysesComboBox;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.AnchorPane;
import javafx.util.Duration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.application.tools.JEVisHelp;
import org.jevis.jeconfig.map.MapViewPlugin;
import org.jevis.jeconfig.plugin.accounting.AccountingPlugin;
import org.jevis.jeconfig.plugin.action.ActionPlugin;
import org.jevis.jeconfig.plugin.appointment.AppointmentPlugin;
import org.jevis.jeconfig.plugin.alarms.AlarmPlugin;
import org.jevis.jeconfig.plugin.basedata.BaseDataPlugin;
import org.jevis.jeconfig.plugin.charts.ChartPlugin;
import org.jevis.jeconfig.plugin.dashboard.DashBordPlugIn;
import org.jevis.jeconfig.plugin.dtrc.TRCPlugin;
import org.jevis.jeconfig.plugin.equipment.EquipmentPlugin;
import org.jevis.jeconfig.plugin.legal.LegalCatasdrePlugin;
import org.jevis.jeconfig.plugin.loadprofile.LoadProfilePlugin;
import org.jevis.jeconfig.plugin.meters.MeterPlugin;
import org.jevis.jeconfig.plugin.maintenance.MaintenancePlugin;
import org.jevis.jeconfig.plugin.nonconformities.NonconformitiesPlugin;
import org.jevis.jeconfig.plugin.notes.NotesPlugin;
import org.jevis.jeconfig.plugin.object.ObjectPlugin;
import org.jevis.jeconfig.plugin.reports.ReportPlugin;
import org.jevis.jeconfig.tool.DraggableTab;

import java.util.*;

/**
 * The PluginManger controls the view of the different Plugins
 *
 * @author Florian Simon <florian.simon@envidatec.com>
 */
public class PluginManager {

    private static final Logger logger = LogManager.getLogger(PluginManager.class);
    private final List<Plugin> _plugins = new ArrayList<>();
    private final JEVisDataSource _ds;
    private final Number _tabPosOld = 0;
    private final AnchorPane toolbar = new AnchorPane();
    private final SimpleObjectProperty<Plugin> selectedPluginProperty = new SimpleObjectProperty<>();
    /* site picker (2026-12-15): modules opened before reload their lists for the new site, the open one at once */
    private final java.util.Set<Plugin> visitedPlugins = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private final java.util.Set<Plugin> siteStalePlugins = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    {
        NavigationStore.siteProperty().addListener((observable, oldValue, newValue) -> Platform.runLater(() -> {
            Plugin active = selectedPluginProperty.getValue();
            for (Plugin plugin : visitedPlugins) {
                if (plugin != active && plugin instanceof Sites.SiteAware) siteStalePlugins.add(plugin);
            }
            if (active instanceof Sites.SiteAware) {
                try {
                    ((Sites.SiteAware) active).siteChanged();
                } catch (Exception e) {
                    logger.error("Could not show the new site in {}", active.getClassName(), e);
                }
            }
        }));
    }
    private final TabPane tabPane = new TabPane();
    /* J25.5: grouped sidebar next to the tab pane, whose tab headers are hidden (docs/DESIGN-CC.md) */
    private final BorderPane view = new BorderPane();
    private PluginSidebar sidebar;
    private TopMenu menu;

    public PluginManager(JEVisDataSource _ds) {
        this._ds = _ds;
        //TabPaneDetacher.create().makeTabsDetachable(tabPane);
    }

    public void addPlugin(Plugin plugin) {
        this._plugins.add(plugin);
    }

    public void removePlugin(Plugin plugin) {
        this._plugins.remove(plugin);
    }

    public List<Plugin> getPlugins() {
        return this._plugins;
    }

    /**
     * Fetch all Installed Plugins from Source and from JEVis Server
     * <p>
     * NOTE: Dynamic JEVis Server plugins are not supported for now
     *
     * @return
     */
    public List<Plugin> getInstalledPlugins() {
        List<Plugin> plugins = new ArrayList<>();


//        plugins.add(new SCADAPlugin(_ds));
        plugins.add(new org.jevis.jeconfig.plugin.classes.ClassPlugin(this._ds, I18n.getInstance().getString("plugin.classes.title")));
        plugins.add(new org.jevis.jeconfig.plugin.unit.UnitPlugin(this._ds, I18n.getInstance().getString("plugin.units.title")));
        plugins.add(new MapViewPlugin(this._ds, I18n.getInstance().getString("plugin.map.title")));

//        plugins.add(new LoytecBrowser(_ds));

        return plugins;
    }


    public void openInPlugin(String plugInName, Object object) {
        this._plugins.forEach(plugin -> {
            if (plugin.getClassName().equals(plugInName)) {
                plugin.openObject(object);
                this.tabPane.getTabs().forEach(tab -> {
                    if (tab.getText() != null && tab.getText().equals(plugin.getName())) {
                        this.tabPane.getSelectionModel().select(tab);
                    }
                });
                /* the module tabs of the sidebar navigation carry no text */
                selectPlugin(plugin);
            }
        });
    }

    /**
     * Add all plugins based on the JEVis usersettings
     *
     * @param user
     */
    /**
     * The dashboard module is only useful if the user can see a dashboard or create the first one.
     */
    private boolean showDashboardPlugin(JEVisUser user) {
        try {
            JEVisClass dashboardClass = this._ds.getJEVisClass(DashBordPlugIn.CLASS_ANALYSIS);
            if (!this._ds.getObjects(dashboardClass, false).isEmpty()) {
                return true;
            }
            JEVisClass directoryClass = this._ds.getJEVisClass(DashBordPlugIn.CLASS_ANALYSIS_DIR);
            for (JEVisObject directory : this._ds.getObjects(directoryClass, false)) {
                if (user.canCreate(directory.getID(), DashBordPlugIn.CLASS_ANALYSIS)) {
                    return true;
                }
            }
            return false;
        } catch (Exception ex) {
            logger.error("Could not check dashboard permissions, showing the dashboard module", ex);
            return true;
        }
    }

    public void addPluginsByUserSetting(JEVisUser user) {
        List<Plugin> enabledPlugins = new ArrayList<>();

        try {
            JEVisClass pluginClass = this._ds.getJEVisClass("Control Center Plugin");

            List<JEVisObject> pluginObjs = _ds.getObjects(pluginClass, true);
            if (pluginObjs == null || pluginObjs.isEmpty()) {
                logger.info("Warning No Plugins installed");
                this._plugins.add(new ObjectPlugin(_ds, I18n.getInstance().getString("plugin.object.title")));
                return;
            }

            if (user.isSysAdmin()) {
                this._plugins.addAll(Arrays.asList(
                        new ObjectPlugin(_ds, I18n.getInstance().getString("plugin.object.title")),
                        new ChartPlugin(this._ds, I18n.getInstance().getString("plugin.graph.title")),
                        new DashBordPlugIn(this._ds, I18n.getInstance().getString("plugin.dashboard.title")),
                        new ReportPlugin(this._ds, I18n.getInstance().getString("plugin.reports.title")),
                        new AlarmPlugin(this._ds, I18n.getInstance().getString("plugin.alarms.title")),
                        new NotesPlugin(this._ds, I18n.getInstance().getString("plugin.notes.title")),
                        new MeterPlugin(this._ds, I18n.getInstance().getString("plugin.meters.title")),
                        new BaseDataPlugin(this._ds, I18n.getInstance().getString("plugin.basedata.title")),
                        new EquipmentPlugin(this._ds, I18n.getInstance().getString("plugin.equipment.title")),
                        new AccountingPlugin(this._ds, I18n.getInstance().getString("plugin.accounting.title")),
                        new ActionPlugin(this._ds, I18n.getInstance().getString("plugin.action.name")),
                        new AppointmentPlugin(this._ds, I18n.getInstance().getString("plugin.appointments.name")),
                        new org.jevis.jeconfig.plugin.certificate.CertificatePlugin(this._ds, org.jevis.jeconfig.application.navigation.PluginSidebar.text("plugin.certificates.name", "Energieausweise", "Energy certificates")),
                        new MaintenancePlugin(this._ds, I18n.getInstance().getString("plugin.maintenance.name")),
                        new NonconformitiesPlugin(this._ds, I18n.getInstance().getString("plugin.nonconformities.name")),
                        new LegalCatasdrePlugin(this._ds, I18n.getInstance().getString("plugin.indexoflegalprovisions.name")),
                        new LoadProfilePlugin(this._ds, I18n.getInstance().getString("plugin.loadprofile.name")),
                        new TRCPlugin(this._ds)
                ));
                addStartPlugin();
                return;
            } else {
                for (JEVisObject plugObj : pluginObjs) {
                    try {
                        JEVisAttribute enabled = plugObj.getAttribute("Enable");
                        if (enabled == null) {
                            continue;
                        }
                        JEVisSample value = enabled.getLatestSample();
                        if (value != null) {
                            if (value.getValueAsBoolean() || (plugObj.getJEVisClassName().equals(ObjectPlugin.PLUGIN_NAME) && user.isSysAdmin())) {
                                if (plugObj.getJEVisClassName().equals(ObjectPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new ObjectPlugin(_ds, I18n.getInstance().getString("plugin.object.title")));
                                } else if (plugObj.getJEVisClassName().equals(ChartPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new ChartPlugin(this._ds, I18n.getInstance().getString("plugin.graph.title")));
                                } else if (plugObj.getJEVisClassName().equals(DashBordPlugIn.PLUGIN_NAME)) {
                                    if (showDashboardPlugin(user)) {
                                        enabledPlugins.add(new DashBordPlugIn(this._ds, I18n.getInstance().getString("plugin.dashboard.title")));
                                    }
                                } else if (plugObj.getJEVisClassName().equals(ReportPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new ReportPlugin(this._ds, I18n.getInstance().getString("plugin.reports.title")));
                                } else if (plugObj.getJEVisClassName().equals(AlarmPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new AlarmPlugin(this._ds, I18n.getInstance().getString("plugin.alarms.title")));
                                } else if (plugObj.getJEVisClassName().equals(NotesPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new NotesPlugin(this._ds, I18n.getInstance().getString("plugin.notes.title")));
                                } else if (plugObj.getJEVisClassName().equals(MeterPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new MeterPlugin(this._ds, I18n.getInstance().getString("plugin.meters.title")));
                                } else if (plugObj.getJEVisClassName().equals(BaseDataPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new BaseDataPlugin(this._ds, I18n.getInstance().getString("plugin.basedata.title")));
                                } else if (plugObj.getJEVisClassName().equals(EquipmentPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new EquipmentPlugin(this._ds, I18n.getInstance().getString("plugin.equipment.title")));
                                } else if (plugObj.getJEVisClassName().equals(AccountingPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new AccountingPlugin(this._ds, I18n.getInstance().getString("plugin.accounting.title")));
                                } else if (plugObj.getJEVisClassName().equals(ActionPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new ActionPlugin(this._ds, I18n.getInstance().getString("plugin.action.name")));
                                } else if (plugObj.getJEVisClassName().equals(AppointmentPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new AppointmentPlugin(this._ds, I18n.getInstance().getString("plugin.appointments.name")));
                                } else if (plugObj.getJEVisClassName().equals(org.jevis.jeconfig.plugin.certificate.CertificatePlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new org.jevis.jeconfig.plugin.certificate.CertificatePlugin(this._ds, org.jevis.jeconfig.application.navigation.PluginSidebar.text("plugin.certificates.name", "Energieausweise", "Energy certificates")));
                                } else if (plugObj.getJEVisClassName().equals(MaintenancePlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new MaintenancePlugin(this._ds, I18n.getInstance().getString("plugin.maintenance.name")));
                                } else if (plugObj.getJEVisClassName().equals(NonconformitiesPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new NonconformitiesPlugin(this._ds, I18n.getInstance().getString("plugin.nonconformities.name")));
                                } else if (plugObj.getJEVisClassName().equals(LegalCatasdrePlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new LegalCatasdrePlugin(this._ds, I18n.getInstance().getString("plugin.indexoflegalprovisions.name")));
                                } else if (plugObj.getJEVisClassName().equals(LoadProfilePlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new LoadProfilePlugin(this._ds, I18n.getInstance().getString("plugin.loadprofile.name")));
                                } else if (plugObj.getJEVisClassName().equals(TRCPlugin.PLUGIN_NAME)) {
                                    enabledPlugins.add(new TRCPlugin(this._ds));
                                } else if (plugObj.getJEVisClassName().equals(org.jevis.jeconfig.plugin.meters.MeterPlugin.PLUGIN_NAME)) {

                                }
                            }
                        }
                    } catch (Exception ex) {
                        ex.printStackTrace();
                    }
                }

                /* finer site roles: modules without a readable directory are hidden, as in the web app */
                org.jevis.jeconfig.application.navigation.PluginVisibility.filter(this._ds, false, enabledPlugins);
                this._plugins.addAll(enabledPlugins);
                addStartPlugin();
            }

            if (this._plugins.isEmpty()) {
                this._plugins.add(new ObjectPlugin(_ds, I18n.getInstance().getString("plugin.object.title")));
            }

            try {
                Comparator<Plugin> pluginComparator = Comparator.comparingInt(Plugin::getPrefTapPos);
                this._plugins.sort(pluginComparator);
            } catch (Exception ignored) {
            }
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    /**
     * Design system 12 (phase 7): "Start" as the first module, for every user of the web service (the server shows only
     * the modules the user sees). A tile opens its module, "datasources" the readouts list of the sidebar.
     */
    private void addStartPlugin() {
        if (!(this._ds instanceof org.jevis.jeapi.ws.JEVisDataSourceWS)) return;
        this._plugins.add(0, new org.jevis.jeconfig.plugin.start.StartPlugin(this._ds,
                org.jevis.jeconfig.application.navigation.PluginSidebar.text("plugin.start.name", "Start", "Start"), this::openModule));
    }

    /** opens the module by its plugin class name ("datasources": the overdue readouts of the sidebar) */
    private void openModule(String className) {
        if ("datasources".equals(className)) {
            if (this.sidebar != null) this.sidebar.showReadouts();
            return;
        }
        for (Plugin plugin : this._plugins) {
            if (className.equals(plugin.getClassName())) {
                selectPlugin(plugin);
                return;
            }
        }
    }

    /**
     * The module opened at program start: the dashboards if the user has a start dashboard (as the web app after
     * login), else the first module ("Start").
     */
    private Plugin initialPlugin() {
        Plugin first = this._plugins.get(0);
        if (!(first instanceof org.jevis.jeconfig.plugin.start.StartPlugin)) return first;
        try {
            JEVisAttribute start = this._ds.getCurrentUser().getUserObject().getAttribute("Start dashboard");
            JEVisSample latest = start != null ? start.getLatestSample() : null;
            if (latest != null && latest.getValueAsString() != null && !latest.getValueAsString().trim().isEmpty()) {
                for (Plugin plugin : this._plugins) if (plugin instanceof DashBordPlugIn) return plugin;
            }
        } catch (Exception e) {
            logger.debug("Could not read the start dashboard", e);
        }
        return first;
    }

    public void setWatermark(boolean water) {
        boolean _watermark = water;
    }

    public Tab getActiveTab() {
        return this.tabPane.getSelectionModel().getSelectedItem();
    }

    public TabPane getTabPane() {
        return this.tabPane;
    }

    public Node getView() {

        this.tabPane.setSide(Side.LEFT);
        this.tabPane.getStyleClass().addAll("plugin-tab-pane", "nav-sidebar");
        this.sidebar = new PluginSidebar(this._plugins, plugin -> this.tabPane.getTabs().forEach(tab -> {
            if (tab instanceof DraggableTab && ((DraggableTab) tab).getPlugin() == plugin) {
                this.tabPane.getSelectionModel().select(tab);
            }
        }));
        /* "Auslesung": overdue readouts as a badge, loaded in the background every five minutes */
        this.sidebar.startReadouts(this._ds);

//        this.toolbar.setStyle("-fx-background-color: #CCFF99;");
        this.toolbar.getStyleClass().add("tool-bar");
        /* magic number based on the biggest toolbar, so it is not changing size wile switching plugin*/
        this.toolbar.setMinHeight(55);
        this.toolbar.setMaxHeight(55);
//        AnchorPane.setTopAnchor(toolbar, 0.0);
//        AnchorPane.setLeftAnchor(toolbar, 0.0);
//        AnchorPane.setRightAnchor(toolbar, 0.0);
//        AnchorPane.setBottomAnchor(toolbar, 0.0);

        for (Plugin plugin : this._plugins) {
            try {
                DraggableTab pluginTab = new DraggableTab(plugin.getName(), plugin.getIcon(), plugin);
                //Tab pluginTab = new Tab(plugin.getName());
                //pluginTab.setGraphic(plugin.getIcon());
                pluginTab.setClosable(false);
                pluginTab.setTooltip(new Tooltip(plugin.getToolTip()));

                pluginTab.setContent(plugin.getContentNode());

                /*
                 * Special case Alarming beginning
                 */
                if (plugin instanceof AlarmPlugin) {
                    AlarmPlugin alarmPlugin = (AlarmPlugin) plugin;
                    Timeline flasher = new Timeline(

                            new KeyFrame(Duration.seconds(0.5), e -> {
                                pluginTab.setStyle("");
                                sidebar.setAttention(plugin, false);
                            }),

                            new KeyFrame(Duration.seconds(1.0), e -> {
                                pluginTab.setStyle("-tab-text-color: -suc-error;");
                                sidebar.setAttention(plugin, true);
                            })
                    );
                    flasher.setCycleCount(Animation.INDEFINITE);

                    alarmPlugin.hasAlarmsProperty().addListener((observable, oldValue, newValue) -> {
                        Platform.runLater(() -> {
                            if (newValue) {
                                flasher.play();
                            } else {
                                flasher.stop();
                                pluginTab.setStyle("");
                                sidebar.setAttention(plugin, false);
                            }
                        });
                    });
                    /** Start Loading Alarms in the background after a delay **/
                    Timer updateTimer = new Timer(true);
                    updateTimer.schedule(new TimerTask() {
                        @Override
                        public void run() {
                            Platform.runLater(plugin::setHasFocus);
                        }
                    }, 4000);

                }

                this.tabPane.getTabs().add(pluginTab);

                pluginTab.setOnClosed(t -> {
                    Plugin plugin1 = this._plugins.get(this._tabPosOld.intValue());
                    this._plugins.remove(plugin1);
                });


            } catch (Exception ex) {
                ex.printStackTrace();
            }

        }

        this.selectedPluginProperty.addListener((observable, oldValue, newValue) -> Platform.runLater(() -> {
//                        toolbar.getChildren().removeAll();
            if (newValue != null) {
                try {
                    Node pluginToolbar = newValue.getToolbar();
                    PluginManager.this.toolbar.getChildren().setAll(pluginToolbar);
                    AnchorPane.setTopAnchor(pluginToolbar, 0.0);
                    AnchorPane.setLeftAnchor(pluginToolbar, 0.0);
                    AnchorPane.setRightAnchor(pluginToolbar, 0.0);
                    AnchorPane.setBottomAnchor(pluginToolbar, 0.0);
                    PluginManager.this.menu.setPlugin(newValue);
                    newValue.setHasFocus();
                    /* the site was changed while another module was open: this one shows the new site now */
                    visitedPlugins.add(newValue);
                    if (siteStalePlugins.remove(newValue) && newValue instanceof Sites.SiteAware) {
                        ((Sites.SiteAware) newValue).siteChanged();
                    }
                    /**
                     * for now, we have to disable the function to keep the status over multiple plugins
                     *  because the TaskMonitor will make trouble with the tooltips.
                     */
                    JEVisHelp.getInstance().showHelpTooltips(false);
                    JEVisHelp.getInstance().showInfoTooltips(false);
                    JEVisHelp.getInstance().setActivePlugin(newValue.getClass().getSimpleName());
                    menu.setPlugin(newValue);
                } catch (Exception ex) {
                    logger.error("Error while switching plugin: {}", ex, ex);
                }


            }

        }));

        this.tabPane.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, newValue) -> {
            /* an open editor belongs to the module it was opened in; keep the module when the user keeps the changes */
            if (org.jevis.jeconfig.application.ui.SidePanel.get().isOpen() && !org.jevis.jeconfig.application.ui.SidePanel.get().requestClose()) {
                javafx.application.Platform.runLater(() -> this.tabPane.getSelectionModel().select(oldValue));
                return;
            }
            this.getSelectedPlugin().lostFocus();
            if (newValue instanceof DraggableTab) {
                this.selectedPluginProperty.setValue(((DraggableTab) newValue).getPlugin());
                this.sidebar.select(((DraggableTab) newValue).getPlugin());
            }
        });

        selectedPluginProperty.setValue(_plugins.get(0));
        this.sidebar.select(_plugins.get(0));
        /* design system 12: the start dashboard first (the tab listener switches module and sidebar) */
        Plugin initial = initialPlugin();
        if (initial != _plugins.get(0)) selectPlugin(initial);
        JEVisHelp.getInstance().setActivePlugin(_plugins.getClass().getSimpleName());

        this.view.setLeft(this.sidebar);
        this.view.setCenter(this.tabPane);
        /* editor drawer of the modules (docs/DESIGN-CC.md), hidden until an editor opens */
        this.view.setRight(org.jevis.jeconfig.application.ui.SidePanel.get());
        return this.view;
    }

    /** shows the module (sidebar and search) */
    public void selectPlugin(Plugin plugin) {
        this.tabPane.getTabs().forEach(tab -> {
            if (tab instanceof DraggableTab && ((DraggableTab) tab).getPlugin() == plugin) {
                this.tabPane.getSelectionModel().select(tab);
            }
        });
    }

    /**
     * Opens a dashboard or an analysis found by the search: dashboards through the dashboard module, analyses by
     * selecting them in the analysis list of the analysis module (with its current time frame and aggregation).
     */
    public void openNavigationObject(JEVisObject object) {
        try {
            if (QuickSearch.CLASS_DASHBOARD.equals(object.getJEVisClassName())) {
                openInPlugin(DashBordPlugIn.PLUGIN_NAME, object);
                return;
            }
            for (Plugin plugin : this._plugins) {
                if (plugin instanceof ChartPlugin) {
                    ChartPlugin chartPlugin = (ChartPlugin) plugin;
                    selectPlugin(plugin);
                    AnalysesComboBox box = chartPlugin.getToolBarView().getAnalysesComboBox();
                    Thread waiter = new Thread(() -> {
                        /* the module fills its list when it is shown for the first time */
                        for (int i = 0; i < 50; i++) {
                            if (box.getItems().contains(object)) break;
                            try {
                                Thread.sleep(200);
                            } catch (InterruptedException e) {
                                return;
                            }
                        }
                        Platform.runLater(() -> box.getSelectionModel().select(object));
                    }, "open-analysis");
                    waiter.setDaemon(true);
                    waiter.start();
                    return;
                }
            }
        } catch (Exception ex) {
            logger.error("Could not open {}", object, ex);
        }
    }

    /** the main area (sidebar and modules) as returned by {@link #getView()} */
    public Node getViewNode() {
        return this.view;
    }

    Plugin getSelectedPlugin() {
        return this.selectedPluginProperty.getValue();
    }

    public Node getToolbar() {
        return this.toolbar;
//        return getSelectedPlugin().getToolbar();
    }

    public void setMenuBar(TopMenu menu) {
        this.menu = menu;
    }
}
