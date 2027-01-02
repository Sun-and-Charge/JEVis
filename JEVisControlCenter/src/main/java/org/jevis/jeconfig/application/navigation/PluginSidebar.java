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
package org.jevis.jeconfig.application.navigation;

import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.concurrent.Task;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.Plugin;
import org.jevis.jeconfig.application.ui.ReducedMotion;

import java.util.*;
import java.util.function.Consumer;
import java.util.prefs.Preferences;

/**
 * Grouped, collapsible navigation of the Control Center modules (J25.5 stage 2, docs/DESIGN-CC.md), as in the web
 * app: Dashboards, Analysen, groups ISO 50001 / Betrieb / Anlagen / Finanzen, then Berichte and Konfiguration.
 * Modules without a known place go to "Weitere". Icon-only mode and collapsed groups are user preferences.
 * <p>
 * "Auslesung" above the collapse toggle (finer site roles): the overdue readouts of the chosen site as a badge, for the
 * users the web service shows them to ({@code admin.readouts} of {@code GET /web/navigation}); loaded at start and every
 * five minutes, hidden when the answer fails. The badge blinks unless "Bewegungen reduzieren" is set; a click opens the
 * read-only list ({@link ReadoutsDialog}).
 */
public class PluginSidebar extends VBox {

    private static final Preferences PREFERENCES = Preferences.userRoot().node("JEVis.JEConfig.Navigation");
    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private static final PseudoClass COMPACT = PseudoClass.getPseudoClass("compact");
    private static final PseudoClass ATTENTION = PseudoClass.getPseudoClass("attention");
    private static final Logger logger = LogManager.getLogger(PluginSidebar.class);
    private static final Duration READOUTS_REFRESH = Duration.minutes(5);

    /** group key → plugin class names (Plugin.getClassName(), which differs from PLUGIN_NAME for some modules); a null key
     * means: no group header */
    private static final List<Map.Entry<String, List<String>>> LAYOUT = Arrays.asList(
            /* design system 4.1: the same groups, order and labels as the web app */
            new AbstractMap.SimpleEntry<>(null, Arrays.asList("Start Plugin", "Dashboard Plugin")),
            new AbstractMap.SimpleEntry<>("analytics", Arrays.asList("Graph Plugin", "Report Plugin", "Load Profile Plugin")),
            new AbstractMap.SimpleEntry<>("iso", Arrays.asList("Action Plugin", "Action Plan Plugin", "Deviation Plugin", "Nonconformities Plugin", "Index of Legal Provisions Plugin", "Energy Certificate Plugin")),
            new AbstractMap.SimpleEntry<>("operation", Arrays.asList("Alarm Plugin", "Appointment Plugin", "Maintenance Plugin", "Notes Plugin")),
            new AbstractMap.SimpleEntry<>("assets", Arrays.asList("Meter Plugin", "Base Data Plugin", "Equipment Plugin")),
            new AbstractMap.SimpleEntry<>("finance", Arrays.asList("Accounting Plugin", "Template Result Calculation Plugin")),
            new AbstractMap.SimpleEntry<>("admin", Arrays.asList("Configuration Plugin"))
    );

    private final Map<Plugin, Button> buttons = new LinkedHashMap<>();
    private final List<Label> groupHeaders = new ArrayList<>();
    /* bodies of the groups by key, for the readouts entry */
    private final Map<String, VBox> groupBodies = new HashMap<>();
    private Label readoutsOnlyHeader;
    private final Button compactToggle = new Button();
    private boolean compact = PREFERENCES.getBoolean("compact", false);
    /* "Auslesung": overdue readouts */
    private final Button readoutsButton = new Button();
    private final Region readoutsIcon = JEConfig.getSVGImage(Icon.FILE_DOWNLOAD, Plugin.IconSize, Plugin.IconSize, Icon.CSS_PLUGIN);
    private final Label readoutsName = new Label(text("navigation.readouts", "Datenquellen", "Data sources"));
    private final Label readoutsBadge = new Label();
    private final FadeTransition readoutsBlink = new FadeTransition(Duration.millis(500), readoutsBadge);
    private OverdueReadouts readouts = OverdueReadouts.hidden();
    private Timeline readoutsTimer;

    public PluginSidebar(List<Plugin> plugins, Consumer<Plugin> onSelect) {
        getStyleClass().add("plugin-sidebar");
        VBox items = new VBox();
        items.getStyleClass().add("plugin-sidebar-items");

        Set<Plugin> placed = new HashSet<>();
        for (Map.Entry<String, List<String>> group : LAYOUT) {
            List<Plugin> members = new ArrayList<>();
            for (String className : group.getValue()) {
                for (Plugin plugin : plugins) {
                    if (className.equals(safeClassName(plugin)) && placed.add(plugin)) members.add(plugin);
                }
            }
            addGroup(items, group.getKey(), members, onSelect);
        }
        List<Plugin> rest = new ArrayList<>();
        for (Plugin plugin : plugins) if (!placed.contains(plugin)) rest.add(plugin);
        addGroup(items, "more", rest, onSelect);

        ScrollPane scroll = new ScrollPane(items);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("plugin-sidebar-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        compactToggle.getStyleClass().add("plugin-sidebar-toggle");
        compactToggle.setMaxWidth(Double.MAX_VALUE);
        compactToggle.setOnAction(event -> setCompact(!compact));

        buildReadouts();
        /* design system 4.1: the overdue readouts as "Datenquellen" in "Verwaltung", else at the end of "Zähler und
           Daten" (the group is added for it) */
        VBox readoutsHome = groupBodies.get("admin");
        if (readoutsHome == null) readoutsHome = groupBodies.get("assets");
        if (readoutsHome == null) {
            addGroup(items, "assets", Collections.emptyList(), onSelect, true);
            readoutsHome = groupBodies.get("assets");
            /* only the readouts in it: the header is shown with them */
            readoutsOnlyHeader = groupHeaders.get(groupHeaders.size() - 1);
        }
        readoutsHome.getChildren().add(readoutsButton);

        getChildren().addAll(scroll, compactToggle);
        setCompact(compact);
    }

    private void buildReadouts() {
        readoutsButton.getStyleClass().addAll("plugin-sidebar-item", "plugin-sidebar-readouts");
        readoutsButton.setMaxWidth(Double.MAX_VALUE);
        readoutsButton.setAlignment(Pos.CENTER_LEFT);
        readoutsButton.setFocusTraversable(false);
        readoutsButton.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        readoutsName.getStyleClass().add("plugin-sidebar-readouts-name");
        readoutsBadge.getStyleClass().add("plugin-sidebar-badge");
        readoutsBadge.setMinWidth(Region.USE_PREF_SIZE);
        /* 1 s cycle: fade out and in */
        readoutsBlink.setFromValue(1.0);
        readoutsBlink.setToValue(0.25);
        readoutsBlink.setAutoReverse(true);
        readoutsBlink.setCycleCount(Animation.INDEFINITE);
        readoutsButton.setOnAction(event -> {
            JEVisDataSource ds = JEConfig.getDataSource();
            if (ds instanceof JEVisDataSourceWS) ReadoutsDialog.show((JEVisDataSourceWS) ds, readouts, Sites.chosen());
        });
        ReducedMotion.property().addListener((o, before, now) -> updateReadouts());
        NavigationStore.siteProperty().addListener((o, before, now) -> updateReadouts());
        updateReadouts();
    }

    /**
     * Loads the overdue readouts now and every five minutes in the background (REST v1 {@code GET /web/navigation}).
     */
    public void startReadouts(JEVisDataSource ds) {
        if (!(ds instanceof JEVisDataSourceWS) || readoutsTimer != null) return;
        JEVisDataSourceWS ws = (JEVisDataSourceWS) ds;
        readoutsTimer = new Timeline(new KeyFrame(Duration.ZERO, event -> loadReadouts(ws)), new KeyFrame(READOUTS_REFRESH));
        readoutsTimer.setCycleCount(Animation.INDEFINITE);
        readoutsTimer.play();
    }

    private void loadReadouts(JEVisDataSourceWS ds) {
        Task<OverdueReadouts> task = new Task<OverdueReadouts>() {
            @Override
            protected OverdueReadouts call() throws Exception {
                return OverdueReadouts.of(ds.getJson("web/navigation"));
            }
        };
        task.setOnSucceeded(event -> setReadouts(task.getValue()));
        task.setOnFailed(event -> {
            logger.debug("Could not load the overdue readouts", task.getException());
            setReadouts(OverdueReadouts.hidden());
        });
        Thread thread = new Thread(task, "overdue-readouts");
        thread.setDaemon(true);
        thread.start();
    }

    /** opens the overdue readouts list (start module tile "Überfällige Datenquellen") */
    public void showReadouts() {
        if (readoutsButton.isVisible()) readoutsButton.fire();
    }

    /** shows the answer of the navigation (hidden for users without readouts) */
    public void setReadouts(OverdueReadouts readouts) {
        this.readouts = readouts == null ? OverdueReadouts.hidden() : readouts;
        updateReadouts();
    }

    private void updateReadouts() {
        boolean visible = readouts.isVisible();
        readoutsButton.setVisible(visible);
        readoutsButton.setManaged(visible);
        if (readoutsOnlyHeader != null) {
            readoutsOnlyHeader.setVisible(visible && !compact);
            readoutsOnlyHeader.setManaged(visible && !compact);
        }
        int open = readouts.open(Sites.chosen());
        readoutsBadge.setText(String.valueOf(open));
        readoutsBadge.setVisible(open > 0);
        readoutsBadge.setManaged(open > 0);
        readoutsButton.pseudoClassStateChanged(ATTENTION, open > 0);
        String name = text("navigation.readouts", "Datenquellen", "Data sources");
        readoutsButton.setTooltip(new Tooltip(open > 0
                ? name + " – " + String.format(text("navigation.readouts.tooltip", "%d überfällige Auslesungen", "%d overdue readouts"), open)
                : name));
        if (visible && open > 0 && !ReducedMotion.isReduced()) {
            if (readoutsBlink.getStatus() != Animation.Status.RUNNING) readoutsBlink.playFromStart();
        } else {
            readoutsBlink.stop();
            readoutsBadge.setOpacity(1.0);
        }
    }

    /** name and badge in a row, or (icon-only mode) the badge on the icon */
    private void layoutReadouts() {
        if (compact) {
            StackPane stack = new StackPane(readoutsIcon, readoutsBadge);
            StackPane.setAlignment(readoutsBadge, Pos.TOP_RIGHT);
            stack.setMinSize(28, 22);
            readoutsButton.setGraphic(stack);
        } else {
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            HBox row = new HBox(8, readoutsIcon, readoutsName, spacer, readoutsBadge);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setMaxWidth(Double.MAX_VALUE);
            row.setPrefWidth(180);
            readoutsButton.setGraphic(row);
        }
        readoutsButton.setAlignment(compact ? Pos.CENTER : Pos.CENTER_LEFT);
        updateReadouts();
    }

    private static String safeClassName(Plugin plugin) {
        try {
            return plugin.getClassName();
        } catch (Exception e) {
            return "";
        }
    }

    private void addGroup(VBox items, String key, List<Plugin> members, Consumer<Plugin> onSelect) {
        addGroup(items, key, members, onSelect, false);
    }

    private void addGroup(VBox items, String key, List<Plugin> members, Consumer<Plugin> onSelect, boolean evenEmpty) {
        if (members.isEmpty() && !evenEmpty) return;
        VBox body = new VBox();
        if (key != null) groupBodies.put(key, body);
        if (key != null) {
            Label header = new Label(groupName(key));
            header.getStyleClass().add("plugin-sidebar-group");
            header.setMaxWidth(Double.MAX_VALUE);
            boolean collapsed = PREFERENCES.getBoolean("collapsed." + key, false);
            body.setVisible(!collapsed);
            body.setManaged(!collapsed);
            header.setText((collapsed ? "▸ " : "▾ ") + groupName(key));
            header.setOnMouseClicked(event -> {
                boolean nowCollapsed = body.isVisible();
                body.setVisible(!nowCollapsed);
                body.setManaged(!nowCollapsed);
                header.setText((nowCollapsed ? "▸ " : "▾ ") + groupName(key));
                PREFERENCES.putBoolean("collapsed." + key, nowCollapsed);
            });
            groupHeaders.add(header);
            items.getChildren().add(header);
        }
        for (Plugin plugin : members) {
            Button button = new Button(plugin.getName());
            Region icon = plugin.getIcon();
            if (icon != null) button.setGraphic(icon);
            button.getStyleClass().add("plugin-sidebar-item");
            button.setAlignment(Pos.CENTER_LEFT);
            button.setMaxWidth(Double.MAX_VALUE);
            button.setFocusTraversable(false);
            Tooltip tooltip = new Tooltip(plugin.getName());
            button.setTooltip(tooltip);
            button.setOnAction(event -> onSelect.accept(plugin));
            buttons.put(plugin, button);
            body.getChildren().add(button);
        }
        items.getChildren().add(body);
    }

    private static String groupName(String key) {
        switch (key) {
            case "analytics":
                return text("navigation.group.analytics", "Auswertungen", "Analytics");
            case "admin":
                return text("navigation.group.admin", "Verwaltung", "Administration");
            case "iso":
                return text("navigation.group.iso", "ISO 50001", "ISO 50001");
            case "operation":
                return text("navigation.group.operation", "Betrieb", "Operation");
            case "assets":
                return text("navigation.group.assets", "Zähler und Daten", "Meters and data");
            case "finance":
                return text("navigation.group.finance", "Finanzen", "Finance");
            default:
                return text("navigation.group.more", "Weitere", "More");
        }
    }

    /** text from the language files, with a built-in German/English fallback while the key is missing there */
    public static String text(String key, String german, String english) {
        String value = I18n.getInstance().getString(key);
        if (value != null && !value.startsWith("*") && !value.equals(key)) return value;
        return "de".equals(I18n.getInstance().getLocale().getLanguage()) ? german : english;
    }

    /** icon-only mode: names as tooltips, group headers hidden */
    public void setCompact(boolean compact) {
        this.compact = compact;
        PREFERENCES.putBoolean("compact", compact);
        pseudoClassStateChanged(COMPACT, compact);
        buttons.values().forEach(button -> button.setContentDisplay(compact ? ContentDisplay.GRAPHIC_ONLY : ContentDisplay.LEFT));
        groupHeaders.forEach(header -> {
            header.setVisible(!compact);
            header.setManaged(!compact);
        });
        compactToggle.setText(compact ? "»" : "« " + text("navigation.collapse", "Einklappen", "Collapse"));
        layoutReadouts();
        setPrefWidth(compact ? 48 : 210);
        setMinWidth(compact ? 48 : 210);
        setMaxWidth(compact ? 48 : 210);
    }

    public void select(Plugin plugin) {
        buttons.forEach((p, button) -> button.pseudoClassStateChanged(SELECTED, p == plugin));
    }

    /** marks a module that needs attention (e.g. open alarms) */
    public void setAttention(Plugin plugin, boolean attention) {
        Button button = buttons.get(plugin);
        if (button != null) button.pseudoClassStateChanged(ATTENTION, attention);
    }
}
