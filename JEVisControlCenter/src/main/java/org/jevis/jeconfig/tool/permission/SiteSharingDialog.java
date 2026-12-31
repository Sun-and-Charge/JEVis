/**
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
package org.jevis.jeconfig.tool.permission;

import javafx.beans.Observable;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.control.cell.ComboBoxTableCell;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.permission.*;
import org.jevis.commons.permission.SiteAreas.Area;
import org.jevis.commons.permission.SiteAreas.Level;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.TopMenu;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.TreeSelectionDialog;
import org.jevis.jeconfig.dialog.Response;

import java.util.*;

import static org.jevis.jeconfig.tool.permission.PermissionTexts.get;

/**
 * "Zugriff einrichten …": the sharing wizard of a site (OpenJEVis #1211, concept step 2), the same as the web
 * "Freigaben". Sites with areas (finer site roles, {@link SiteAreas}): a table users × seven areas (ISO 50001, Betrieb,
 * Daten, Auswertungen, Konfiguration, Finanzen, Bedienung) with a level per cell (Keine, Ansehen, Bearbeiten, Bearbeiten
 * inkl. Löschen; "Bedienung" also "Bedienen", never set by presets or the row shortcuts), "Verwalten" and row shortcuts; "Daten" shows "inbegriffen" when "Auswertungen" or "Finanzen" imply its
 * view. Sites without areas keep the presets (Nur ansehen, Bearbeiten, Verwalten, one group per preset,
 * {@link SiteSharing}), offer the conversion of the preset groups to areas (preview, then apply) and the area table on
 * request ("Bereiche selbst festlegen", prefilled as the conversion would set it). The plans are built here from a
 * snapshot of the server and executed with {@link RightsPlanExecutor}; only an unchanged preview can be applied.
 */
public class SiteSharingDialog {

    private static final Logger logger = LogManager.getLogger(SiteSharingDialog.class);
    private static final List<SiteSharing.Preset> CHOICES = SiteSharing.Preset.GROUP_PRESETS;
    private static final String CHANGED_STYLE = "-fx-background-color: rgba(255, 190, 0, 0.28);";
    private static final String IMPLIED_STYLE = "-fx-opacity: 0.65; -fx-font-style: italic;";

    private enum PlanKind {SHARE, CONVERT}

    private final JEVisDataSource ds;
    private final JEVisObject location;
    private final Stage stage = new Stage();
    private final ObservableList<UserRow> users = FXCollections.observableArrayList(row -> new Observable[]{row.preset});
    private final ObservableList<AreaRow> areaRows = FXCollections.observableArrayList(row -> new Observable[]{row.wanted});
    private final ObservableList<RightsPlan.Action> preview = FXCollections.observableArrayList();
    private final CheckBox includeSubtree = new CheckBox(get("permission.share.option.subtree"));
    private final Label subtreeHint = new Label(get("permission.share.areas.subtreehint"));
    private final CheckBox convertSubtree = new CheckBox(get("permission.share.areas.subtree"));
    private final Label intro = new Label();
    private final Label levelsText = new Label();
    private final Label groupsInfo = new Label();
    private final Label planTitle = new Label();
    private final Label summary = new Label();
    private final Label warnings = new Label();
    private final Label status = new Label();
    private final ProgressBar progress = new ProgressBar(0);
    private final Button addUsers = new Button(get("permission.share.adduser"));
    private final Button previewButton = new Button(get("permission.template.preview.button"));
    private final Button apply = new Button(get("permission.template.apply"));
    private final Button convertPreview = new Button(get("permission.share.convert.preview"));
    private final Button manualAreas = new Button(get("permission.share.convert.manual"));
    private final Hyperlink backToPresets = new Hyperlink(get("permission.share.areas.back"));
    private final VBox presetBox = new VBox(8);
    private final VBox areaBox = new VBox(8);
    private final VBox convertBox = new VBox(8);
    private final HBox fromPresetsNote = new HBox(8);
    private final TableView<AreaRow> areaTable = new TableView<>(areaRows);
    private final BooleanProperty busy = new SimpleBooleanProperty(false);
    private final BooleanProperty previewValid = new SimpleBooleanProperty(false);
    private RightsModel model;
    private SiteSharing sharing;
    private SiteAreas siteAreas;
    private String locationName;
    private Map<Long, SiteSharing.Preset> current = new LinkedHashMap<>();
    private RightsPlan plan;
    private PlanKind planKind = PlanKind.SHARE;
    /** a site without areas: the admin chose the area table ("Bereiche selbst festlegen") */
    private boolean chooseAreas;

    public SiteSharingDialog(JEVisDataSource ds, JEVisObject location) {
        this.ds = ds;
        this.location = location;
    }

    public void show() {
        stage.setTitle(get("permission.share.title"));
        stage.initOwner(JEConfig.getStage());

        for (Label label : new Label[]{intro, levelsText, groupsInfo, subtreeHint, summary, warnings}) {
            label.setWrapText(true);
            label.setMinHeight(Region.USE_PREF_SIZE);
        }
        subtreeHint.setStyle("-fx-opacity: 0.75;");
        includeSubtree.setSelected(true);
        convertSubtree.setSelected(true);

        buildPresetBox();
        buildAreaBox();
        buildConvertBox();

        TableView<RightsPlan.Action> previewTable = new TableView<>(preview);
        previewTable.setPlaceholder(new Label(get("permission.share.nothing")));
        previewTable.setPrefHeight(280);
        previewTable.setMinHeight(160);
        TableColumn<RightsPlan.Action, String> kindColumn = new TableColumn<>(get("permission.template.column.kind"));
        kindColumn.setCellValueFactory(p -> new ReadOnlyStringWrapper(PermissionTexts.actionKind(p.getValue())));
        kindColumn.setPrefWidth(100);
        TableColumn<RightsPlan.Action, String> whatColumn = new TableColumn<>(get("permission.template.column.what"));
        whatColumn.setCellValueFactory(p -> new ReadOnlyStringWrapper(p.getValue().getCategory() != null
                ? PermissionTexts.category(p.getValue().getCategory()) : PermissionTexts.actionWhat(p.getValue())));
        whatColumn.setPrefWidth(190);
        TableColumn<RightsPlan.Action, String> changeColumn = new TableColumn<>(get("permission.template.column.change"));
        changeColumn.setCellValueFactory(p -> new ReadOnlyStringWrapper(PermissionTexts.planText(p.getValue())));
        changeColumn.setPrefWidth(720);
        TableColumn<RightsPlan.Action, String> resultColumn = new TableColumn<>(get("permission.template.column.result"));
        resultColumn.setCellValueFactory(p -> new ReadOnlyStringWrapper(p.getValue().getError() != null
                ? p.getValue().getError() : (p.getValue().isDone() ? "✓" : "")));
        resultColumn.setPrefWidth(140);
        previewTable.getColumns().addAll(kindColumn, whatColumn, changeColumn, resultColumn);

        warnings.setStyle("-fx-text-fill: #b36b00;");

        addUsers.setOnAction(e -> chooseUsers());
        addUsers.disableProperty().bind(busy);
        previewButton.setOnAction(e -> computePreview());
        previewButton.disableProperty().bind(busy);
        apply.disableProperty().bind(busy.or(previewValid.not()));
        apply.setDefaultButton(true);
        apply.setOnAction(e -> applyPlan());
        Button close = new Button(get("permission.common.close"));
        close.setOnAction(e -> stage.close());
        progress.setPrefWidth(200);
        progress.visibleProperty().bind(busy);

        /* any change invalidates the preview */
        users.addListener((ListChangeListener<UserRow>) c -> previewValid.set(false));
        areaRows.addListener((ListChangeListener<AreaRow>) c -> {
            previewValid.set(false);
            areaTable.refresh();
        });
        includeSubtree.selectedProperty().addListener((o, a, b) -> previewValid.set(false));
        convertSubtree.selectedProperty().addListener((o, a, b) -> previewValid.set(false));

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox bottom = new HBox(8, progress, status, spacer, previewButton, apply, close);
        bottom.setAlignment(Pos.CENTER_LEFT);

        VBox content = new VBox(8,
                intro, levelsText, groupsInfo,
                presetBox, areaBox, new HBox(8, addUsers), includeSubtree, subtreeHint,
                convertBox,
                planTitle, summary, warnings, previewTable);
        content.setPadding(new Insets(12));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        BorderPane root = new BorderPane(scroll);
        root.setBottom(bottom);
        BorderPane.setMargin(bottom, new Insets(8, 12, 12, 12));

        Scene scene = new Scene(root, 1280, 900);
        TopMenu.applyActiveTheme(scene);
        stage.setScene(scene);
        updateMode();
        stage.show();
        load();
    }

    /* ------------------------------------------------------------------ presets (sites without areas) */

    private void buildPresetBox() {
        TableView<UserRow> userTable = new TableView<>(users);
        userTable.setEditable(true);
        userTable.setPrefHeight(220);
        userTable.setPlaceholder(new Label(get("permission.share.nousers")));
        TableColumn<UserRow, String> userName = new TableColumn<>(get("permission.template.column.user"));
        userName.setCellValueFactory(p -> new ReadOnlyStringWrapper(p.getValue().name));
        userName.setPrefWidth(420);
        userName.setEditable(false);
        TableColumn<UserRow, String> userCurrent = new TableColumn<>(get("permission.share.column.current"));
        userCurrent.setCellValueFactory(p -> new ReadOnlyStringWrapper(PermissionTexts.preset(current.get(p.getValue().userId))));
        userCurrent.setPrefWidth(150);
        userCurrent.setEditable(false);
        TableColumn<UserRow, SiteSharing.Preset> userPreset = new TableColumn<>(get("permission.share.column.preset"));
        userPreset.setCellValueFactory(p -> p.getValue().preset);
        userPreset.setCellFactory(ComboBoxTableCell.forTableColumn(new StringConverter<SiteSharing.Preset>() {
            @Override
            public String toString(SiteSharing.Preset preset) {
                return preset == null ? "" : PermissionTexts.preset(preset);
            }

            @Override
            public SiteSharing.Preset fromString(String string) {
                return null;
            }
        }, CHOICES.toArray(new SiteSharing.Preset[0])));
        userPreset.setEditable(true);
        userPreset.setPrefWidth(180);
        TableColumn<UserRow, UserRow> userRemove = new TableColumn<>("");
        userRemove.setCellValueFactory(p -> new ReadOnlyObjectWrapper<>(p.getValue()));
        userRemove.setCellFactory(column -> new TableCell<UserRow, UserRow>() {
            private final Button remove = new Button(get("permission.share.remove"));

            @Override
            protected void updateItem(UserRow row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) {
                    setGraphic(null);
                } else {
                    remove.setOnAction(e -> users.remove(row));
                    remove.disableProperty().bind(busy);
                    setGraphic(remove);
                }
            }
        });
        userRemove.setPrefWidth(120);
        userRemove.setSortable(false);
        userTable.getColumns().addAll(userName, userCurrent, userPreset, userRemove);

        Label removeHint = new Label(get("permission.share.removehint"));
        removeHint.setWrapText(true);
        removeHint.setMinHeight(Region.USE_PREF_SIZE);
        presetBox.getChildren().addAll(title(get("permission.share.users")), userTable, removeHint);
    }

    /* ------------------------------------------------------------------ areas */

    private void buildAreaBox() {
        Label note = new Label(get("permission.share.areas.frompresets"));
        note.setWrapText(true);
        note.setMinHeight(Region.USE_PREF_SIZE);
        HBox.setHgrow(note, Priority.ALWAYS);
        backToPresets.setOnAction(e -> setChooseAreas(false));
        backToPresets.disableProperty().bind(busy);
        fromPresetsNote.getChildren().addAll(note, backToPresets);
        fromPresetsNote.setAlignment(Pos.CENTER_LEFT);
        fromPresetsNote.setPadding(new Insets(6));
        fromPresetsNote.setStyle("-fx-border-color: rgba(128,128,128,0.5); -fx-border-radius: 4;");

        areaTable.setPrefHeight(300);
        areaTable.setPlaceholder(new Label(get("permission.share.nousers")));
        TableColumn<AreaRow, String> userName = new TableColumn<>(get("permission.share.areas.user"));
        userName.setCellValueFactory(p -> new ReadOnlyStringWrapper(p.getValue().name));
        userName.setPrefWidth(240);
        areaTable.getColumns().add(userName);
        for (Area area : Area.values()) areaTable.getColumns().add(areaColumn(area));

        TableColumn<AreaRow, AreaRow> manage = new TableColumn<>(PermissionTexts.preset(SiteSharing.Preset.MANAGE));
        manage.setCellValueFactory(p -> new ReadOnlyObjectWrapper<>(p.getValue()));
        manage.setSortable(false);
        manage.setPrefWidth(80);
        manage.setCellFactory(column -> new TableCell<AreaRow, AreaRow>() {
            private final CheckBox box = new CheckBox();
            private boolean updating;

            {
                box.setOnAction(e -> {
                    AreaRow row = getItem();
                    if (updating || row == null) return;
                    row.wanted.set(row.wanted.get().withManage(box.isSelected()));
                });
                box.disableProperty().bind(busy);
                setAlignment(Pos.CENTER);
            }

            @Override
            protected void updateItem(AreaRow row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) {
                    setGraphic(null);
                    setStyle("");
                    return;
                }
                updating = true;
                box.setSelected(row.wanted.get().manage());
                updating = false;
                boolean changed = row.current.manage() != row.wanted.get().manage();
                setStyle(changed ? CHANGED_STYLE : "");
                box.setTooltip(new Tooltip(changed ? get("permission.share.areas.changed",
                        PermissionTexts.preset(row.current.manage() ? SiteSharing.Preset.MANAGE : SiteSharing.Preset.NONE))
                        : PermissionTexts.preset(SiteSharing.Preset.MANAGE)));
                setGraphic(box);
            }
        });
        areaTable.getColumns().add(manage);

        TableColumn<AreaRow, AreaRow> shortcuts = new TableColumn<>("");
        shortcuts.setCellValueFactory(p -> new ReadOnlyObjectWrapper<>(p.getValue()));
        shortcuts.setSortable(false);
        shortcuts.setPrefWidth(300);
        shortcuts.setCellFactory(column -> new TableCell<AreaRow, AreaRow>() {
            private final HBox buttons = new HBox(4,
                    shortcut(get("permission.share.areas.allview"), Level.VIEW),
                    shortcut(get("permission.share.areas.alledit"), Level.EDIT),
                    shortcut(get("permission.share.areas.allnone"), Level.NONE));

            private Button shortcut(String text, Level level) {
                Button button = new Button(text);
                button.setStyle("-fx-font-size: 11px; -fx-padding: 2 6 2 6;");
                button.disableProperty().bind(busy);
                button.setOnAction(e -> {
                    AreaRow row = getItem();
                    if (row != null) row.wanted.set(row.wanted.get().withAll(level));
                });
                return button;
            }

            @Override
            protected void updateItem(AreaRow row, boolean empty) {
                super.updateItem(row, empty);
                setGraphic(empty || row == null ? null : buttons);
            }
        });
        areaTable.getColumns().add(shortcuts);

        Label impliedHint = new Label(get("permission.share.areas.impliedhint"));
        impliedHint.setWrapText(true);
        impliedHint.setMinHeight(Region.USE_PREF_SIZE);
        areaBox.getChildren().addAll(fromPresetsNote, title(get("permission.share.areas.table")), areaTable, impliedHint);
    }

    /** a column of one area: level choice, "inbegriffen" when another area implies the view, changed cells marked */
    private TableColumn<AreaRow, AreaRow> areaColumn(Area area) {
        TableColumn<AreaRow, AreaRow> column = new TableColumn<>(PermissionTexts.area(area));
        column.setCellValueFactory(p -> new ReadOnlyObjectWrapper<>(p.getValue()));
        column.setSortable(false);
        column.setPrefWidth(150);
        column.setCellFactory(c -> new TableCell<AreaRow, AreaRow>() {
            private final ComboBox<Level> choice = new ComboBox<>(FXCollections.observableArrayList(AreaTable.choices(area)));
            private final Label implied = new Label(get("permission.share.areas.implied"));
            private final VBox box = new VBox(2, choice, implied);
            private boolean updating;

            {
                choice.setConverter(new StringConverter<Level>() {
                    @Override
                    public String toString(Level level) {
                        return PermissionTexts.areaLevel(level);
                    }

                    @Override
                    public Level fromString(String string) {
                        return null;
                    }
                });
                choice.setMaxWidth(Double.MAX_VALUE);
                choice.disableProperty().bind(busy);
                choice.setOnAction(e -> {
                    AreaRow row = getItem();
                    if (updating || row == null || choice.getValue() == null) return;
                    if (row.wanted.get().level(area) != choice.getValue()) {
                        row.wanted.set(row.wanted.get().with(area, choice.getValue()));
                    }
                });
                implied.setStyle(IMPLIED_STYLE);
                box.setFillWidth(true);
            }

            @Override
            protected void updateItem(AreaRow row, boolean empty) {
                super.updateItem(row, empty);
                if (empty || row == null) {
                    setGraphic(null);
                    setStyle("");
                    setTooltip(null);
                    return;
                }
                AreaTable.State wanted = row.wanted.get();
                updating = true;
                choice.setValue(wanted.level(area));
                updating = false;
                boolean impliedOnly = AreaTable.impliedOnly(wanted, area);
                implied.setVisible(impliedOnly);
                implied.setManaged(impliedOnly);
                boolean changed = AreaTable.cellChanged(row.current, wanted, area);
                setStyle(changed ? CHANGED_STYLE : "");
                List<String> tips = new ArrayList<>();
                tips.add(PermissionTexts.area(area) + " – " + row.name);
                if (impliedOnly) {
                    List<String> by = new ArrayList<>();
                    for (Area a : AreaTable.impliedBy(wanted, area)) by.add(PermissionTexts.area(a));
                    tips.add(get("permission.share.areas.impliedby", String.join(", ", by)));
                }
                if (changed) tips.add(get("permission.share.areas.changed", PermissionTexts.areaLevel(row.current.level(area))));
                setTooltip(new Tooltip(String.join("\n", tips)));
                setGraphic(box);
            }
        });
        return column;
    }

    private void buildConvertBox() {
        Label convertIntro = new Label(get("permission.share.convert.intro"));
        convertIntro.setWrapText(true);
        convertIntro.setMinHeight(Region.USE_PREF_SIZE);
        convertPreview.setOnAction(e -> computeConversion());
        convertPreview.disableProperty().bind(busy);
        manualAreas.setOnAction(e -> setChooseAreas(true));
        manualAreas.disableProperty().bind(busy);
        convertBox.getChildren().addAll(new Separator(), title(get("permission.share.convert.title")), convertIntro, convertSubtree,
                new HBox(8, convertPreview, manualAreas), new Separator());
    }

    /** a site without areas: area table (prefilled with the levels of the presets) or back to the presets */
    private void setChooseAreas(boolean on) {
        chooseAreas = on;
        planKind = PlanKind.SHARE;
        plan = null;
        if (siteAreas != null) areaRows.setAll(buildAreaRows(on));
        previewValid.set(false);
        preview.clear();
        summary.setText("");
        warnings.setText("");
        updateMode();
    }

    private boolean usesAreas() {
        return siteAreas != null && siteAreas.usesAreas();
    }

    private boolean areaMode() {
        return usesAreas() || chooseAreas;
    }

    private void updateMode() {
        boolean areas = areaMode();
        boolean loaded = siteAreas != null;
        show(presetBox, !areas);
        show(areaBox, areas);
        show(fromPresetsNote, areas && !usesAreas());
        show(convertBox, loaded && !usesAreas() && !chooseAreas);
        intro.setText(get(areas ? "permission.share.areas.intro" : "permission.share.intro"));
        levelsText.setText(get(areas ? "permission.share.areas.levels" : "permission.share.presets"));
        includeSubtree.setText(get(areas ? "permission.share.areas.subtree" : "permission.share.option.subtree"));
        show(subtreeHint, areas);
        planTitle.setText(get(planKind == PlanKind.CONVERT ? "permission.share.convert.plantitle" : "permission.share.plantitle"));
        apply.setText(get(planKind == PlanKind.CONVERT ? "permission.share.convert.apply" : "permission.template.apply"));
        if (loaded) updateGroupsInfo();
    }

    private static void show(javafx.scene.Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    private List<AreaRow> buildAreaRows(boolean fromPresets) {
        Map<Long, SiteAreas.UserAreas> levels = siteAreas.current();
        Set<Long> ids = new LinkedHashSet<>(current.keySet());
        ids.addAll(levels.keySet());
        List<AreaRow> rows = new ArrayList<>();
        for (Long id : ids) {
            AreaTable.State now = AreaTable.State.of(levels.get(id));
            rows.add(new AreaRow(id, userLabel(id), now, AreaTable.initialWanted(now, current.get(id), fromPresets)));
        }
        rows.sort(Comparator.comparing((AreaRow r) -> r.name, NaturalOrder.NAMES).thenComparingLong(r -> r.userId));
        return rows;
    }

    /* ------------------------------------------------------------------ common */

    private Label title(String text) {
        Label label = new Label(text);
        label.setStyle("-fx-font-weight: bold;");
        return label;
    }

    private String localName(JEVisObject object, String fallback) {
        try {
            String local = object.getLocalName(I18n.getInstance().getLocale().getLanguage());
            if (local != null && !local.trim().isEmpty()) return local.trim();
        } catch (Exception e) {
            logger.debug("No local name for {}", object, e);
        }
        return fallback;
    }

    private String userLabel(long userId) {
        RightsModel.Node node = model == null ? null : model.get(userId);
        if (node == null) return String.valueOf(userId);
        return model.getPath(userId) + " [" + userId + "]";
    }

    /** result of the last apply, shown again after the reload */
    private String lastResult;

    private void load() {
        busy.set(true);
        status.setText(get("permission.check.loading"));
        Task<SiteAreas> task = new Task<SiteAreas>() {
            @Override
            protected SiteAreas call() throws Exception {
                model = RightsModel.fromDataSource(ds, false);
                locationName = localName(location, location.getName());
                sharing = new SiteSharing(model, location.getID(), locationName);
                return new SiteAreas(model, location.getID(), locationName);
            }
        };
        task.setOnSucceeded(e -> {
            siteAreas = task.getValue();
            current = sharing.currentPresets();
            /* keep the admin's choices for users already in the list, add the current members */
            Map<Long, SiteSharing.Preset> keep = new LinkedHashMap<>();
            for (UserRow row : users) keep.put(row.userId, row.preset.get());
            List<UserRow> rows = new ArrayList<>();
            Set<Long> listed = new HashSet<>();
            for (Map.Entry<Long, SiteSharing.Preset> entry : current.entrySet()) {
                SiteSharing.Preset preset = keep.containsKey(entry.getKey()) ? keep.get(entry.getKey()) : entry.getValue();
                rows.add(new UserRow(entry.getKey(), userLabel(entry.getKey()), preset));
                listed.add(entry.getKey());
            }
            for (Map.Entry<Long, SiteSharing.Preset> entry : keep.entrySet()) {
                if (listed.add(entry.getKey())) rows.add(new UserRow(entry.getKey(), userLabel(entry.getKey()), entry.getValue()));
            }
            rows.sort(Comparator.comparing((UserRow r) -> r.name, NaturalOrder.NAMES).thenComparingLong(r -> r.userId));
            users.setAll(rows);
            chooseAreas = false;
            planKind = PlanKind.SHARE;
            areaRows.setAll(buildAreaRows(false));
            updateMode();
            busy.set(false);
            status.setText(lastResult == null ? "" : lastResult);
            lastResult = null;
            computePreview();
        });
        task.setOnFailed(e -> {
            logger.error("Loading rights failed", task.getException());
            busy.set(false);
            status.setText(get("permission.common.error", String.valueOf(task.getException())));
        });
        new Thread(task, "site-sharing-load").start();
    }

    private void updateGroupsInfo() {
        StringBuilder text = new StringBuilder(get("permission.share.location", model.getPath(location.getID())));
        if (areaMode()) {
            text.append("\n").append(get("permission.share.areas.groups")).append(":");
            for (Area area : Area.values()) {
                RightsModel.Node group = siteAreas.getGroup(area);
                text.append("\n").append(PermissionTexts.area(area)).append(": ");
                text.append(group != null ? group.name + " [" + group.id + "]" : get("permission.share.areas.groupnew"));
                List<String> directories = new ArrayList<>();
                for (RightsModel.Node directory : siteAreas.getDirectories(area)) directories.add(directory.name);
                text.append(" (").append(directories.isEmpty() ? get("permission.share.areas.nodirectories")
                        : get("permission.share.areas.directories", String.join(", ", directories))).append(")");
            }
            RightsModel.Node access = siteAreas.getAccessGroup();
            text.append("\n").append(get("permission.area.access")).append(": ")
                    .append(access != null ? access.name + " [" + access.id + "]" : get("permission.share.areas.groupnew"))
                    .append(" (").append(get("permission.share.areas.accesshint")).append(")");
        } else {
            for (SiteSharing.Preset preset : CHOICES) {
                RightsModel.Node group = sharing.getGroup(preset);
                text.append("\n").append(PermissionTexts.preset(preset)).append(": ");
                if (group != null) {
                    text.append(group.name).append(" [").append(group.id).append("]");
                } else {
                    text.append(get("permission.share.group.new", SiteSharing.groupName(locationName, preset)));
                }
            }
        }
        groupsInfo.setText(text.toString());
    }

    private void chooseUsers() {
        try {
            JEVisClass userClass = ds.getJEVisClass(RightsModel.CLASS_USER);
            List<JEVisClass> filter = new ArrayList<>();
            if (userClass != null) filter.add(userClass);
            TreeSelectionDialog dialog = new TreeSelectionDialog(ds, filter, SelectionMode.MULTIPLE);
            dialog.showAndWait();
            if (dialog.getResponse() != Response.OK) return;
            boolean areas = areaMode();
            Set<Long> listed = new HashSet<>();
            if (areas) {
                for (AreaRow row : areaRows) listed.add(row.userId);
            } else {
                for (UserRow row : users) listed.add(row.userId);
            }
            for (JEVisObject object : dialog.getTreeView().getSelectedObjects()) {
                if (object == null || !RightsModel.CLASS_USER.equals(object.getJEVisClassName())) continue;
                if (!listed.add(object.getID())) continue;
                if (areas) {
                    /* as in the web: a new user starts with all areas "Ansehen" */
                    areaRows.add(new AreaRow(object.getID(), userLabel(object.getID()), AreaTable.State.none(),
                            AreaTable.State.all(Level.VIEW, false)));
                } else {
                    users.add(new UserRow(object.getID(), userLabel(object.getID()), SiteSharing.Preset.VIEW));
                }
            }
        } catch (Exception e) {
            logger.error("Could not choose users", e);
            status.setText(get("permission.common.error", String.valueOf(e)));
        }
    }

    /**
     * @return the choices of the preset table; current members removed from the table lose their access (NONE)
     */
    private Map<Long, SiteSharing.Preset> assignments() {
        Map<Long, SiteSharing.Preset> result = new LinkedHashMap<>();
        for (UserRow row : users) {
            result.put(row.userId, row.preset.get() == null ? SiteSharing.Preset.VIEW : row.preset.get());
        }
        for (Long userId : current.keySet()) {
            result.putIfAbsent(userId, SiteSharing.Preset.NONE);
        }
        return result;
    }

    /** the changed rows of the area table (only changed areas, "Verwalten" only when changed) */
    private Map<Long, SiteAreas.UserAreas> areaAssignments() {
        Map<Long, AreaTable.State[]> rows = new LinkedHashMap<>();
        for (AreaRow row : areaRows) rows.put(row.userId, new AreaTable.State[]{row.current, row.wanted.get()});
        return AreaTable.assignments(rows);
    }

    private void computePreview() {
        if (sharing == null || siteAreas == null) return;
        boolean subtree = includeSubtree.isSelected();
        if (areaMode()) {
            Map<Long, SiteAreas.UserAreas> input = areaAssignments();
            SiteAreas planner = siteAreas;
            runPreview(PlanKind.SHARE, () -> planner.plan(input, subtree));
        } else {
            Map<Long, SiteSharing.Preset> input = assignments();
            SiteSharing planner = sharing;
            runPreview(PlanKind.SHARE, () -> planner.plan(input, subtree));
        }
    }

    private void computeConversion() {
        if (siteAreas == null) return;
        boolean subtree = convertSubtree.isSelected();
        SiteAreas planner = siteAreas;
        runPreview(PlanKind.CONVERT, () -> planner.convert(subtree));
    }

    private interface Planner {
        RightsPlan plan() throws Exception;
    }

    private void runPreview(PlanKind kind, Planner planner) {
        busy.set(true);
        Task<RightsPlan> task = new Task<RightsPlan>() {
            @Override
            protected RightsPlan call() throws Exception {
                return planner.plan();
            }
        };
        task.setOnSucceeded(e -> {
            plan = task.getValue();
            planKind = kind;
            updateMode();
            preview.setAll(plan.getActions());
            summary.setText(plan.isEmpty() ? get("permission.share.nothing") : get("permission.template.summary",
                    plan.count(RightsPlan.ActionType.CREATE_OBJECT, null),
                    plan.count(RightsPlan.ActionType.ADD_RELATIONSHIP, null),
                    plan.count(RightsPlan.ActionType.REMOVE_RELATIONSHIP, null)));
            List<String> warningTexts = new ArrayList<>();
            for (String warning : plan.getWarnings()) warningTexts.add(PermissionTexts.warning(warning));
            warnings.setText(String.join("\n", warningTexts));
            busy.set(false);
            previewValid.set(!plan.isEmpty());
        });
        task.setOnFailed(e -> {
            logger.error("Preview failed", task.getException());
            busy.set(false);
            status.setText(get("permission.common.error", String.valueOf(task.getException())));
        });
        new Thread(task, "site-sharing-preview").start();
    }

    private void applyPlan() {
        if (plan == null || plan.isEmpty()) return;
        RightsPlan toApply = plan;
        String action = planKind == PlanKind.CONVERT ? get("permission.share.convert.apply")
                : org.jevis.jeconfig.application.navigation.PluginSidebar.text("dialog.ui.apply", "Anwenden", "Apply");
        if (!org.jevis.jeconfig.application.ui.Confirm.ask(get("permission.share.title"),
                get("permission.template.apply.confirm", toApply.getActions().size()), action, false)) return;

        busy.set(true);
        status.setText(get("permission.template.running"));
        Task<RightsPlanExecutor.Result> task = new Task<RightsPlanExecutor.Result>() {
            @Override
            protected RightsPlanExecutor.Result call() throws Exception {
                return new RightsPlanExecutor(ds).setObjectDelayMs(200).execute(toApply, (done, total, a) -> {
                    updateProgress(done, total);
                    updateMessage(done + " / " + total);
                });
            }
        };
        progress.progressProperty().bind(task.progressProperty());
        status.textProperty().bind(task.messageProperty());
        task.setOnSucceeded(e -> finishApply(task.getValue(), toApply));
        task.setOnFailed(e -> {
            logger.error("Applying site sharing failed", task.getException());
            finishApply(null, toApply);
        });
        new Thread(task, "site-sharing-apply").start();
    }

    private void finishApply(RightsPlanExecutor.Result result, RightsPlan applied) {
        progress.progressProperty().unbind();
        status.textProperty().unbind();
        busy.set(false);
        previewValid.set(false);
        preview.setAll(applied.getActions());
        String text = result == null ? get("permission.common.error", "-")
                : get("permission.common.done", result.getDone(), result.getFailed());
        /* J25.5: the result stays in the status line of this window instead of an extra window */
        lastResult = text + " " + get("permission.template.after");
        status.setText(lastResult);
        load();
    }

    private static class UserRow {
        final long userId;
        final String name;
        final ObjectProperty<SiteSharing.Preset> preset = new SimpleObjectProperty<>();

        UserRow(long userId, String name, SiteSharing.Preset preset) {
            this.userId = userId;
            this.name = name;
            this.preset.set(preset);
        }
    }

    /** a row of the area table: the state stored now and the wanted state */
    private static class AreaRow {
        final long userId;
        final String name;
        final AreaTable.State current;
        final ObjectProperty<AreaTable.State> wanted = new SimpleObjectProperty<>();

        AreaRow(long userId, String name, AreaTable.State current, AreaTable.State wanted) {
            this.userId = userId;
            this.name = name;
            this.current = current;
            this.wanted.set(wanted);
        }
    }
}
