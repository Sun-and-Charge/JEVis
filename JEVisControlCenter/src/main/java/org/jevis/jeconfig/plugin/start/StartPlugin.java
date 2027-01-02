/**
 * Copyright (C) 2027 Sun and Charge Germany GmbH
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
package org.jevis.jeconfig.plugin.start;

import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToolBar;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.Constants;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.Plugin;
import org.jevis.jeconfig.application.navigation.Sites;
import org.jevis.jeconfig.dialog.WebApi;
import org.jevis.commons.i18n.I18n;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * "Start" (design system 12, phase 7): the first module of the sidebar, opened at program start unless the user has a
 * start dashboard. The same content as the start page of the web app from {@code GET /web/start} for the chosen site:
 * tiles with the open items of the modules the user sees and the most urgent entries per area. A tile or an entry
 * opens the module (the opener gets the plugin class name of {@link StartPage#MODULES}).
 */
public class StartPlugin implements Plugin, Sites.SiteAware {

    public static final String PLUGIN_NAME = "Start Plugin";
    private static final Logger logger = LogManager.getLogger(StartPlugin.class);

    private final StringProperty name = new SimpleStringProperty();
    private final StringProperty uuid = new SimpleStringProperty("*NO_ID*");
    private JEVisDataSource ds;
    private final Consumer<String> opener;
    private final VBox content = new VBox(16);
    private final Label description = new Label();
    private final FlowPane tiles = new FlowPane(12, 12);
    private final VBox body = new VBox(16);
    private ScrollPane view;
    private ToolBar toolBar;
    private int request;
    private boolean loaded;

    public StartPlugin(JEVisDataSource ds, String name, Consumer<String> opener) {
        this.ds = ds;
        this.name.set(name);
        this.opener = opener;
    }

    static String t(String key, String german, String english) {
        return WebApi.text("plugin.start." + key, german, english);
    }

    @Override
    public Node getContentNode() {
        if (view == null) {
            Label title = new Label(t("title", "Start", "Start"));
            title.getStyleClass().add("overview-title");
            description.getStyleClass().add("overview-card-site");
            description.setWrapText(true);
            content.getStyleClass().add("overview-pane");
            content.setPadding(new Insets(20, 24, 24, 24));
            content.getChildren().addAll(new VBox(4, title, description), body);
            view = new ScrollPane(content);
            view.setFitToWidth(true);
            view.getStyleClass().add("overview-scroll");
        }
        return view;
    }

    /** loads the open items of the chosen site in the background */
    public void reload() {
        getContentNode();
        description.setText(t("description", "Offene Punkte aus Ihren Modulen.", "Open items from your modules."));
        if (!(ds instanceof JEVisDataSourceWS)) {
            showMessage(t("error", "Die offenen Punkte konnten nicht geladen werden.", "The open items could not be loaded."), true);
            return;
        }
        JEVisDataSourceWS ws = (JEVisDataSourceWS) ds;
        long site = Sites.chosen();
        int mine = ++request;
        if (body.getChildren().isEmpty()) showMessage(t("loading", "Wird geladen …", "Loading …"), false);
        Task<StartPage> task = new Task<StartPage>() {
            @Override
            protected StartPage call() throws Exception {
                String path = "web/start?lang=" + WebApi.lang() + "&timeZone="
                        + URLEncoder.encode(ZoneId.systemDefault().getId(), StandardCharsets.UTF_8.name())
                        + (site > 0 ? "&scope=" + site : "");
                return StartPage.of(ws.getJson(path));
            }
        };
        task.setOnSucceeded(event -> {
            if (mine == request) show(task.getValue());
        });
        task.setOnFailed(event -> {
            if (mine != request) return;
            logger.warn("Could not load the start page", task.getException());
            showMessage(t("error", "Die offenen Punkte konnten nicht geladen werden.", "The open items could not be loaded."), true);
        });
        Thread thread = new Thread(task, "start-page");
        thread.setDaemon(true);
        thread.start();
    }

    private void showMessage(String text, boolean retry) {
        Label label = new Label(text);
        label.getStyleClass().add("overview-empty");
        HBox box = new HBox(12, label);
        box.setAlignment(Pos.CENTER_LEFT);
        if (retry) {
            Button again = new Button(t("retry", "Erneut versuchen", "Try again"));
            again.setOnAction(event -> reload());
            box.getChildren().add(again);
        }
        body.getChildren().setAll(box);
    }

    private void show(StartPage page) {
        loaded = true;
        if (page.scopeName != null) {
            description.setText(String.format(t("descriptionSite", "Offene Punkte am Standort %s.", "Open items at the site %s."), page.scopeName));
        }
        List<Node> nodes = new ArrayList<>();
        tiles.getChildren().clear();
        for (StartPage.Area area : page.areas) tiles.getChildren().add(tile(area));
        if (!page.areas.isEmpty()) nodes.add(section(t("tiles", "Offene Punkte", "Open items"), tiles));
        if (page.allDone()) {
            Label done = new Label(t("allDone", "Alles erledigt: keine offenen Punkte.", "All done: no open items."));
            done.getStyleClass().addAll("overview-empty", "start-all-done");
            nodes.add(done);
        }
        List<StartPage.Area> urgent = page.urgent();
        if (!urgent.isEmpty()) {
            FlowPane cards = new FlowPane(12, 12);
            for (StartPage.Area area : urgent) cards.getChildren().add(card(area));
            nodes.add(section(t("urgent", "Dringend", "Urgent"), cards));
        }
        if (nodes.isEmpty()) {
            showMessage(t("nothing", "Keine Module mit offenen Punkten freigegeben.", "No modules with open items shared."), false);
            return;
        }
        body.getChildren().setAll(nodes);
    }

    private static VBox section(String heading, Node node) {
        Label label = new Label(heading);
        label.getStyleClass().add("overview-section");
        return new VBox(8, label, node);
    }

    private static String areaLabel(String key) {
        switch (key) {
            case "alarms": return t("area.alarms", "Offene Alarme", "Open alarms");
            case "readings": return t("area.readings", "Fällige Ablesungen", "Due readings");
            case "datasources": return t("area.datasources", "Überfällige Datenquellen", "Overdue data sources");
            case "actions": return t("area.actions", "Fällige Maßnahmen", "Due actions");
            case "nonconformities": return t("area.nonconformities", "Fällige Abweichungen", "Due nonconformities");
            case "appointments": return t("area.appointments", "Fällige Termine", "Due appointments");
            case "maintenance": return t("area.maintenance", "Fällige Wartungen", "Due maintenance");
            case "invoices": return t("area.invoices", "Rechnungsabweichungen", "Invoice deviations");
            default: return key;
        }
    }

    private static String areaNote(String key) {
        switch (key) {
            case "alarms": return t("note.alarms", "letzte 7 Tage", "last 7 days");
            case "datasources": return t("note.datasources", "Datenpunkte ohne neue Werte", "data points without new values");
            case "invoices": return t("note.invoices", "geprüft in den letzten 30 Tagen", "checked in the last 30 days");
            default: return t("note.days", "nächste 14 Tage", "next 14 days");
        }
    }

    private Button tile(StartPage.Area area) {
        Label label = new Label(areaLabel(area.key));
        label.getStyleClass().add("start-tile-label");
        Label value = new Label(String.valueOf(area.count));
        value.getStyleClass().add("start-tile-value");
        Label note = new Label(areaNote(area.key));
        note.getStyleClass().add("start-tile-note");
        VBox box = new VBox(2, label, value, note);
        Button tile = new Button(null, box);
        tile.getStyleClass().addAll("start-tile", "start-tile-" + area.variant());
        tile.setAlignment(Pos.TOP_LEFT);
        tile.setPrefWidth(200);
        tile.setMinWidth(Region.USE_PREF_SIZE);
        tile.setOnAction(event -> open(area));
        return tile;
    }

    private VBox card(StartPage.Area area) {
        Label heading = new Label(areaLabel(area.key));
        heading.getStyleClass().add("overview-card-name");
        VBox card = new VBox(6, heading);
        card.getStyleClass().add("start-card");
        card.setPrefWidth(340);
        card.setMinWidth(Region.USE_PREF_SIZE);
        ZoneId zone = ZoneId.systemDefault();
        for (StartPage.Item item : area.items) {
            Hyperlink title = new Hyperlink(item.title != null ? item.title : "–");
            title.getStyleClass().add("start-item-title");
            title.setOnAction(event -> open(area));
            title.setWrapText(true);
            List<String> meta = new ArrayList<>();
            if (item.overdue && !"alarms".equals(area.key) && !"datasources".equals(area.key)) meta.add(t("overdue", "Überfällig", "Overdue"));
            if ("DATA_SOURCE".equals(item.kind) && item.count > 0) {
                meta.add(item.count == 1 ? t("overdueTarget", "1 Datenpunkt überfällig", "1 data point overdue")
                        : String.format(t("overdueTargets", "%d Datenpunkte überfällig", "%d data points overdue"), item.count));
            } else if (item.detail != null) {
                meta.add(item.detail);
            }
            if (item.site != null && Sites.chosen() == 0) meta.add(item.site);
            String time = StartPage.formatTime(item.time, zone, I18n.getInstance().getLocale());
            if (!time.isEmpty()) meta.add(time);
            Label metaLabel = new Label(String.join(" · ", meta));
            metaLabel.getStyleClass().add("overview-card-site");
            metaLabel.setWrapText(true);
            VBox entry = new VBox(0, title, metaLabel);
            entry.getStyleClass().add("start-item");
            card.getChildren().add(entry);
        }
        if (area.hasMore()) {
            Hyperlink all = new Hyperlink(String.format(t("showAll", "Alle anzeigen (%d)", "Show all (%d)"), area.entries));
            all.setOnAction(event -> open(area));
            card.getChildren().add(all);
        }
        return card;
    }

    private void open(StartPage.Area area) {
        String module = area.module();
        if (module != null && opener != null) opener.accept(module);
    }

    @Override
    public void siteChanged() {
        reload();
    }

    @Override
    public void setHasFocus() {
        if (!loaded) reload();
    }

    @Override
    public void lostFocus() {
    }

    @Override
    public Node getToolbar() {
        if (toolBar == null) {
            Button refresh = new Button(t("reload", "Aktualisieren", "Refresh"), JEConfig.getSVGImage(Icon.REFRESH, 18, 18));
            refresh.setOnAction(event -> reload());
            toolBar = new ToolBar(refresh);
        }
        return toolBar;
    }

    @Override
    public void updateToolbar() {
    }

    @Override
    public void handleRequest(int cmdType) {
        if (cmdType == Constants.Plugin.Command.RELOAD) reload();
    }

    @Override
    public boolean supportsRequest(int cmdType) {
        return cmdType == Constants.Plugin.Command.RELOAD;
    }

    @Override
    public Region getIcon() {
        return JEConfig.getSVGImage(Icon.HOME, Plugin.IconSize, Plugin.IconSize, Icon.CSS_PLUGIN);
    }

    @Override
    public int getPrefTapPos() {
        return -1;
    }

    @Override
    public String getClassName() {
        return PLUGIN_NAME;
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
        return uuid.get();
    }

    @Override
    public void setUUID(String id) {
        uuid.set(id);
    }

    @Override
    public String getToolTip() {
        return t("tooltip", "Offene Punkte aus allen Modulen", "Open items from all modules");
    }

    @Override
    public StringProperty uuidProperty() {
        return uuid;
    }

    @Override
    public Node getMenu() {
        return null;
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
    public void fireCloseEvent() {
    }

    @Override
    public void openObject(Object object) {
    }
}
