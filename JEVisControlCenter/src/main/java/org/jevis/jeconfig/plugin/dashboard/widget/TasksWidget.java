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
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisObject;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.navigation.OpenEntry;
import org.jevis.jeconfig.plugin.dashboard.DashboardControl;
import org.jevis.jeconfig.plugin.dashboard.config2.ConfigTab;
import org.jevis.jeconfig.plugin.dashboard.config2.Size;
import org.jevis.jeconfig.plugin.dashboard.config2.TasksNode;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetConfigDialog;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetPojo;
import org.joda.time.DateTime;
import org.joda.time.Interval;
import org.joda.time.LocalDate;
import org.joda.time.format.DateTimeFormat;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.jevis.jeconfig.plugin.dashboard.widget.VideoWidget.text;

/**
 * Tasks widget (tender point 05): open entries of the action plan, nonconformities, maintenance, appointments and
 * reading rounds the user may read, from {@code GET /web/tasks} (independent of the dashboard time frame). A click
 * opens the entry in its module; reading rounds open in the web app (the Control Center has no reading module).
 */
public class TasksWidget extends Widget {

    public static final String WIDGET_ID = "Tasks";
    public static final String TASKS_NODE_NAME = "tasks";
    private static final Logger logger = LogManager.getLogger(TasksWidget.class);
    private static final Color OVERDUE = Color.web("#c62828");
    private static final Color MUTED = Color.web("#5f6b7a");
    private final ObjectMapper mapper = new ObjectMapper();
    private final VBox list = new VBox(2);
    private final ScrollPane scrollPane = new ScrollPane(list);
    private TasksNode tasksNode = new TasksNode();
    private TaskList lastList = TaskList.empty();

    public TasksWidget(DashboardControl control, WidgetPojo config) {
        super(control, config);
        setId(WIDGET_ID);
    }

    static String kindText(String kind) {
        if (kind == null) return "";
        switch (kind) {
            case "ACTION":
                return text("plugin.dashboard.taskswidget.kind.action", "Maßnahme", "Action");
            case "NONCONFORMITY":
                return text("plugin.dashboard.taskswidget.kind.nonconformity", "Abweichung", "Nonconformity");
            case "MAINTENANCE":
                return text("plugin.dashboard.taskswidget.kind.maintenance", "Wartung", "Maintenance");
            case "APPOINTMENT":
                return text("plugin.dashboard.taskswidget.kind.appointment", "Termin", "Appointment");
            case "READING":
                return text("plugin.dashboard.taskswidget.kind.reading", "Ablesung", "Meter reading");
            default:
                return kind;
        }
    }

    @Override
    public void debug() {
    }

    @Override
    public WidgetPojo createDefaultConfig() {
        WidgetPojo widgetPojo = new WidgetPojo();
        widgetPojo.setTitle(text("plugin.dashboard.taskswidget.newname", "Aufgaben", "Tasks"));
        widgetPojo.setType(typeID());
        widgetPojo.setSize(new Size(control.getActiveDashboard().yGridInterval * 10, control.getActiveDashboard().xGridInterval * 12));
        return widgetPojo;
    }

    @Override
    public void updateData(Interval interval) {
        Platform.runLater(() -> showAlertOverview(false, ""));
        showProgressIndicator(true);
        try {
            String query = tasksNode.query(I18n.getInstance().getLocale().getLanguage());
            TaskList taskList;
            if (query == null) {
                taskList = TaskList.empty();
            } else if (getDataSource() instanceof JEVisDataSourceWS) {
                taskList = TaskList.parse(((JEVisDataSourceWS) getDataSource()).getJson(query));
            } else {
                throw new IllegalStateException("The tasks need the web service connection");
            }
            lastList = taskList;
            Platform.runLater(this::render);
        } catch (Exception ex) {
            logger.error("Failed to load the tasks of widget {}", config.getUuid(), ex);
            Platform.runLater(() -> showAlertOverview(true, ex.getMessage()));
        } finally {
            showProgressIndicator(false);
        }
    }

    private void render() {
        list.getChildren().clear();
        Font base = Font.font(config.getFontSize() > 0 ? config.getFontSize() : 13);
        if (lastList.items.isEmpty()) {
            Label empty = new Label(text("plugin.dashboard.taskswidget.empty", "Keine offenen Aufgaben", "No open tasks"));
            empty.setTextFill(MUTED);
            empty.setFont(base);
            empty.setPadding(new Insets(8));
            list.getChildren().add(empty);
            return;
        }
        LocalDate today = new LocalDate();
        for (TaskList.Item item : lastList.items) {
            list.getChildren().add(row(item, today, base));
        }
        if (lastList.more() > 0) {
            Label more = new Label(String.format(text("plugin.dashboard.taskswidget.more", "+ %d weitere", "+ %d more"), lastList.more()));
            more.setTextFill(MUTED);
            more.setFont(base);
            more.setPadding(new Insets(4, 8, 4, 8));
            list.getChildren().add(more);
        }
    }

    private Node row(TaskList.Item item, LocalDate today, Font base) {
        Label kind = new Label(kindText(item.kind));
        kind.setFont(Font.font(base.getSize() * 0.8));
        kind.setPadding(new Insets(1, 6, 1, 6));
        kind.setStyle("-fx-background-color: #e8edf3; -fx-background-radius: 8; -fx-text-fill: #1a2a45;");
        kind.setMinWidth(Region.USE_PREF_SIZE);

        Label title = new Label(item.heading());
        title.setFont(Font.font(base.getFamily(), FontWeight.BOLD, base.getSize()));
        title.setTextFill(config.getFontColor());
        title.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(title, Priority.ALWAYS);

        Label due = new Label(dueText(item, today));
        due.setFont(base);
        due.setTextFill(item.overdue ? OVERDUE : MUTED);
        due.setMinWidth(Region.USE_PREF_SIZE);

        HBox first = new HBox(6, kind, title, due);
        first.setAlignment(Pos.CENTER_LEFT);

        List<String> details = new ArrayList<>();
        if (item.detail != null && !item.detail.isEmpty()) details.add(item.detail);
        if (tasksNode.isShowSite() && item.site != null && !item.site.isEmpty()) details.add(item.site);
        if (tasksNode.isShowResponsible() && item.responsible != null && !item.responsible.isEmpty()) details.add(item.responsible);
        VBox box = new VBox(1, first);
        if (!details.isEmpty()) {
            Label second = new Label(String.join(" · ", details));
            second.setFont(Font.font(base.getSize() * 0.85));
            second.setTextFill(MUTED);
            box.getChildren().add(second);
        }
        box.setPadding(new Insets(4, 8, 4, 8));
        box.setStyle("-fx-border-color: transparent transparent #e3e7ec transparent;");
        box.setCursor(Cursor.HAND);
        Tooltip.install(box, new Tooltip(kindText(item.kind) + ": " + item.heading() + (item.status != null ? " (" + item.status + ")" : "")));
        box.setOnMouseClicked(event -> {
            if (!control.editableProperty.get()) open(item);
        });
        return box;
    }

    private static String dueText(TaskList.Item item, LocalDate today) {
        if (item.due == null) return "";
        String date = DateTimeFormat.forPattern("dd.MM.yyyy").print(item.due);
        if (item.overdue) {
            return String.format(text("plugin.dashboard.taskswidget.overdue", "überfällig seit %s", "overdue since %s"), date);
        }
        if (item.due.equals(today)) return text("plugin.dashboard.taskswidget.today", "heute fällig", "due today");
        return String.format(text("plugin.dashboard.taskswidget.due", "fällig %s", "due %s"), date);
    }

    /** opens the entry in its module, reading rounds in the web app */
    private void open(TaskList.Item item) {
        try {
            switch (item.kind) {
                case "ACTION":
                    JEConfig.openObjectInPlugin("Action Plugin", new OpenEntry(item.planId, item.id));
                    break;
                case "NONCONFORMITY":
                    JEConfig.openObjectInPlugin("Deviation Plugin", new OpenEntry(item.planId, item.id));
                    break;
                case "MAINTENANCE":
                    JEConfig.openObjectInPlugin("Maintenance Plugin", new OpenEntry(null, item.id));
                    break;
                case "APPOINTMENT":
                    JEConfig.openObjectInPlugin("Appointment Plugin", new OpenEntry(null, item.id));
                    break;
                case "READING":
                    if (getDataSource() instanceof JEVisDataSourceWS && java.awt.Desktop.isDesktopSupported()) {
                        String host = ((JEVisDataSourceWS) getDataSource()).getHost();
                        URI uri = new URI(host.replaceAll("/+$", "") + "/app/readings?round=" + item.id);
                        new Thread(() -> {
                            try {
                                java.awt.Desktop.getDesktop().browse(uri);
                            } catch (Exception ex) {
                                logger.error("Could not open {}", uri, ex);
                            }
                        }, "open-reading-round").start();
                    }
                    break;
                default:
                    break;
            }
        } catch (Exception ex) {
            logger.error("Could not open task {} {}", item.kind, item.id, ex);
        }
    }

    @Override
    public void updateLayout() {
    }

    @Override
    public void updateConfig() {
        Platform.runLater(() -> {
            Background bgColor = new Background(new BackgroundFill(this.config.getBackgroundColor(), CornerRadii.EMPTY, Insets.EMPTY));
            list.setBackground(bgColor);
            scrollPane.setStyle("-fx-background: transparent; -fx-background-color: transparent;");
            render();
        });
    }

    @Override
    public boolean isStatic() {
        return false;
    }

    @Override
    public List<DateTime> getMaxTimeStamps() {
        return new ArrayList<>();
    }

    @Override
    public void init() {
        try {
            JsonNode node = this.config.getConfigNode(TASKS_NODE_NAME);
            if (node != null) {
                tasksNode = mapper.treeToValue(node, TasksNode.class);
            }
        } catch (Exception ex) {
            logger.error("Failed to read tasks widget config", ex);
        }
        scrollPane.setFitToWidth(true);
        scrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        setGraphic(scrollPane);
    }

    @Override
    public void openConfig() {
        WidgetConfigDialog widgetConfigDialog = new WidgetConfigDialog(this);
        widgetConfigDialog.addGeneralTabsDataModel(null);
        widgetConfigDialog.addTab(new TasksTab());

        Optional<ButtonType> result = widgetConfigDialog.showAndWait();
        if (result.isPresent() && result.get() == ButtonType.OK) {
            try {
                widgetConfigDialog.commitSettings();
                control.updateWidget(this);
            } catch (Exception ex) {
                logger.error(ex);
            }
        }
    }

    /** settings: sources, scope, status, days, limit, shown columns */
    private class TasksTab extends Tab implements ConfigTab {
        private final Map<String, CheckBox> sources = new LinkedHashMap<>();
        private final ComboBox<String> status = new ComboBox<>(FXCollections.observableArrayList(TasksNode.STATUSES));
        private final Spinner<Integer> days = new Spinner<>(0, 366, 14);
        private final Spinner<Integer> limit = new Spinner<>(1, 100, 10);
        private final CheckBox showSite = new CheckBox(text("plugin.dashboard.taskswidget.showsite", "Standort anzeigen", "Show site"));
        private final CheckBox showResponsible = new CheckBox(text("plugin.dashboard.taskswidget.showresponsible", "Verantwortliche anzeigen", "Show responsible person"));
        private final CheckBox scopeBox = new CheckBox(text("plugin.dashboard.taskswidget.scope", "Nur unterhalb von", "Only below"));
        private final Label scopeLabel = new Label();
        private long scopeID;

        TasksTab() {
            super(text("plugin.dashboard.taskswidget.tab", "Aufgaben", "Tasks"));
            VBox sourceBox = new VBox(4);
            for (String source : TasksNode.ALL_SOURCES) {
                CheckBox box = new CheckBox(kindText(source));
                box.setSelected(tasksNode.getSources().contains(source));
                sources.put(source, box);
                sourceBox.getChildren().add(box);
            }
            status.setConverter(new StringConverter<String>() {
                @Override
                public String toString(String value) {
                    if ("OVERDUE".equals(value)) return text("plugin.dashboard.taskswidget.status.overdue", "Nur überfällige", "Overdue only");
                    if ("OPEN".equals(value)) return text("plugin.dashboard.taskswidget.status.open", "Alle offenen", "All open");
                    return text("plugin.dashboard.taskswidget.status.due", "Fällig in den nächsten Tagen", "Due within the next days");
                }

                @Override
                public String fromString(String string) {
                    return string;
                }
            });
            status.setValue(tasksNode.getStatus());
            days.getValueFactory().setValue(tasksNode.getDays());
            days.setEditable(true);
            days.disableProperty().bind(status.valueProperty().isNotEqualTo("DUE"));
            limit.getValueFactory().setValue(tasksNode.getLimit());
            limit.setEditable(true);
            showSite.setSelected(tasksNode.isShowSite());
            showResponsible.setSelected(tasksNode.isShowResponsible());

            scopeID = tasksNode.getScopeID();
            scopeBox.setSelected(scopeID > 0);
            updateScopeLabel();
            Button choose = new Button(text("plugin.dashboard.taskswidget.choose", "Auswählen …", "Choose …"));
            choose.disableProperty().bind(scopeBox.selectedProperty().not());
            choose.setOnAction(event -> chooseScope());

            GridPane grid = new GridPane();
            grid.setPadding(new Insets(10));
            grid.setHgap(8);
            grid.setVgap(8);
            int row = 0;
            grid.add(new Label(text("plugin.dashboard.taskswidget.sources", "Anzeigen", "Show")), 0, row);
            grid.add(sourceBox, 1, row++);
            grid.add(new Label(text("plugin.dashboard.taskswidget.status", "Status", "Status")), 0, row);
            grid.add(status, 1, row++);
            grid.add(new Label(text("plugin.dashboard.taskswidget.days", "Tage im Voraus", "Days ahead")), 0, row);
            grid.add(days, 1, row++);
            grid.add(new Label(text("plugin.dashboard.taskswidget.limit", "Höchstens Einträge", "Maximum entries")), 0, row);
            grid.add(limit, 1, row++);
            grid.add(scopeBox, 0, row);
            grid.add(new HBox(8, scopeLabel, choose), 1, row++);
            grid.add(showSite, 1, row++);
            grid.add(showResponsible, 1, row);
            setContent(grid);
        }

        private void updateScopeLabel() {
            String name = text("plugin.dashboard.taskswidget.scope.all", "alle lesbaren Einträge", "all readable entries");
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
                List<org.jevis.api.JEVisClass> classes = new ArrayList<>();
                for (String name : new String[]{"Building", "Organization", "Directory"}) {
                    try {
                        org.jevis.api.JEVisClass jeVisClass = getDataSource().getJEVisClass(name);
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
                logger.error("Could not choose the scope of the tasks widget", ex);
            }
        }

        @Override
        public void commitChanges() {
            List<String> selected = new ArrayList<>();
            sources.forEach((source, box) -> {
                if (box.isSelected()) selected.add(source);
            });
            tasksNode.setSources(selected);
            tasksNode.setStatus(status.getValue());
            tasksNode.setDays(days.getValue());
            tasksNode.setLimit(limit.getValue());
            tasksNode.setShowSite(showSite.isSelected());
            tasksNode.setShowResponsible(showResponsible.isSelected());
            tasksNode.setScopeID(scopeBox.isSelected() ? scopeID : -1L);
        }
    }

    @Override
    public String typeID() {
        return WIDGET_ID;
    }

    @Override
    public ObjectNode toNode() {
        ObjectNode dashBoardNode = super.createDefaultNode();
        dashBoardNode.set(TASKS_NODE_NAME, mapper.valueToTree(tasksNode));
        return dashBoardNode;
    }

    @Override
    public ImageView getImagePreview() {
        return JEConfig.getImage(Icon.PNG_CHECK_ALL, this.previewSize.getHeight(), this.previewSize.getWidth());
    }
}
