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
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Line;
import javafx.scene.text.Font;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.TreeSelectionDialog;
import org.jevis.jeconfig.application.Chart.data.ChartData;
import org.jevis.jeconfig.application.Chart.data.ChartDataRow;
import org.jevis.jeconfig.application.Chart.data.ChartModel;
import org.jevis.jeconfig.dialog.Response;
import org.jevis.jeconfig.plugin.dashboard.DashboardControl;
import org.jevis.jeconfig.plugin.dashboard.config2.*;
import org.jevis.jeconfig.plugin.dashboard.datahandler.DataModelDataHandler;
import org.jevis.jeconfig.plugin.dashboard.datahandler.DataModelWidget;
import org.joda.time.DateTime;
import org.joda.time.Interval;

import java.text.NumberFormat;
import java.util.*;

import static org.jevis.jeconfig.plugin.dashboard.widget.VideoWidget.text;

/**
 * Ranking widget (tender point 05): one bar per data row (building, area, meter) with its value over the interval like
 * the value widget, optionally divided by a divisor per row (a row, its latest sample at or before the end of the
 * interval, or a fixed value), sorted, with top n, an average line and colours by rank, target or row colour.
 */
public class RankingWidget extends Widget implements DataModelWidget {

    public static final String WIDGET_ID = "Ranking";
    public static final String RANKING_NODE_NAME = "ranking";
    private static final Logger logger = LogManager.getLogger(RankingWidget.class);
    private static final Color MUTED = Color.web("#5f6b7a");
    private final ObjectMapper mapper = new ObjectMapper();
    private final VBox list = new VBox(4);
    private final StackPane rootPane = new StackPane();
    private final Pane averageLayer = new Pane();
    private DataModelDataHandler sampleHandler;
    private RankingNode rankingNode = new RankingNode();
    private Boolean customWorkday = true;
    private RankingModel.View view;

    public RankingWidget(DashboardControl control, WidgetPojo config) {
        super(control, config);
        setId(WIDGET_ID);
    }

    @Override
    public void debug() {
    }

    @Override
    public WidgetPojo createDefaultConfig() {
        WidgetPojo widgetPojo = new WidgetPojo();
        widgetPojo.setTitle(text("plugin.dashboard.rankingwidget.newname", "Rangliste", "Ranking"));
        widgetPojo.setType(typeID());
        widgetPojo.setSize(new Size(control.getActiveDashboard().yGridInterval * 10, control.getActiveDashboard().xGridInterval * 16));
        return widgetPojo;
    }

    /** The row keys of the data handler (as the server assigns them) in the order of {@code getChartDataRows()}. */
    private List<String> rowKeys() {
        List<long[]> rows = new ArrayList<>();
        List<String> attributes = new ArrayList<>();
        List<ChartData> data = new ArrayList<>();
        for (ChartModel chartModel : sampleHandler.getDataModel().getChartModels()) {
            for (ChartData chartData : chartModel.getChartData()) {
                rows.add(new long[]{chartModel.getChartId(), chartData.getId()});
                attributes.add(chartData.getAttributeString());
                data.add(chartData);
            }
        }
        List<String> keys = RankingModel.rowKeys(rows, attributes);
        List<String> result = new ArrayList<>();
        boolean[] used = new boolean[keys.size()];
        for (ChartDataRow row : sampleHandler.getChartDataRows()) {
            String key = null;
            for (int i = 0; i < keys.size(); i++) {
                if (!used[i] && data.get(i).getId() == row.getId()
                        && Objects.equals(data.get(i).getAttributeString(), row.getAttributeString())) {
                    used[i] = true;
                    key = keys.get(i);
                    break;
                }
            }
            result.add(key != null ? key : "-1-" + row.getId() + "-" + row.getAttributeString());
        }
        return result;
    }

    @Override
    public void updateData(Interval interval) {
        Platform.runLater(() -> showAlertOverview(false, ""));
        if (sampleHandler == null) return;
        showProgressIndicator(true);
        try {
            sampleHandler.setAutoAggregation(true);
            sampleHandler.update(interval);
            Interval shown = sampleHandler.getDuration() != null ? sampleHandler.getDuration() : interval;
            DateTime end = shown != null ? shown.getEnd() : DateTime.now();

            List<String> keys = rowKeys();
            List<RankingModel.Input> inputs = new ArrayList<>();
            List<ChartDataRow> rows = sampleHandler.getChartDataRows();
            for (int i = 0; i < rows.size(); i++) {
                ChartDataRow row = rows.get(i);
                row.setCustomWorkDay(customWorkday);
                String key = keys.get(i);
                Double value = null;
                RankingModel.State state = RankingModel.State.NO_DATA;
                try {
                    List<JEVisSample> samples = row.getSamples();
                    if (!samples.isEmpty()) {
                        value = samples.get(0).getValueAsDouble();
                        state = RankingModel.State.OK;
                    }
                } catch (Exception ex) {
                    state = RankingModel.State.ERROR;
                    logger.warn("Could not read the value of row {} of ranking widget {}", key, config.getUuid(), ex);
                }
                RankingNode.Divisor divisor = rankingNode.divisorOf(key);
                Double divisorValue = divisor != null && divisor.getValue() == null && divisor.getDivisorObjectID() != null
                        ? divisorValue(divisor, end) : null;
                String name = row.getName();
                inputs.add(new RankingModel.Input(key, name, value, row.getUnitLabel(), state, row.getColor(), divisorValue, getDecimals(row)));
            }
            view = RankingModel.view(rankingNode, inputs);
            Platform.runLater(this::render);
        } catch (Exception ex) {
            logger.error("Failed to update ranking widget {}", config.getUuid(), ex);
            Platform.runLater(() -> showAlertOverview(true, ex.getMessage()));
        } finally {
            showProgressIndicator(false);
        }
    }

    /** @return the latest sample at or before {@code end} of the divisor row, null if missing or not readable */
    private Double divisorValue(RankingNode.Divisor divisor, DateTime end) {
        try {
            JEVisObject object = getDataSource().getObject(divisor.getDivisorObjectID());
            if (object == null) return null;
            JEVisAttribute attribute = object.getAttribute(divisor.getAttribute() != null ? divisor.getAttribute() : "Value");
            if (attribute == null) return null;
            JEVisSample latest = attribute.getLatestSample();
            if (latest == null) return null;
            if (!latest.getTimestamp().isAfter(end)) return latest.getValueAsDouble();
            DateTime first = attribute.getTimestampOfFirstSample();
            if (first == null || first.isAfter(end)) return null;
            List<JEVisSample> samples = attribute.getSamples(first, end);
            return samples.isEmpty() ? null : samples.get(samples.size() - 1).getValueAsDouble();
        } catch (Exception ex) {
            logger.warn("Could not read divisor {} of ranking widget {}", divisor.getObjectID(), config.getUuid(), ex);
            return null;
        }
    }

    private void render() {
        list.getChildren().clear();
        averageLayer.getChildren().clear();
        if (view == null) return;
        Font base = Font.font(config.getFontSize() > 0 ? config.getFontSize() : 13);
        NumberFormat format = NumberFormat.getNumberInstance(org.jevis.commons.i18n.I18n.getInstance().getLocale());
        List<Region> tracks = new ArrayList<>();
        for (RankingModel.Entry entry : view.entries) {
            Label rank = new Label(entry.getRank() != null ? entry.getRank() + "." : "–");
            rank.setMinWidth(28);
            rank.setFont(base);
            rank.setTextFill(MUTED);

            Label name = new Label(entry.name != null ? entry.name : "–");
            name.setFont(base);
            name.setTextFill(config.getFontColor());
            name.setMinWidth(60);
            name.setPrefWidth(160);
            name.setMaxWidth(220);

            Region bar = new Region();
            bar.setBackground(new Background(new BackgroundFill(entry.getColor(), new CornerRadii(3), Insets.EMPTY)));
            bar.setMinHeight(14);
            bar.setPrefHeight(base.getSize() + 4);
            StackPane track = new StackPane(bar);
            track.setAlignment(Pos.CENTER_LEFT);
            HBox.setHgrow(track, Priority.ALWAYS);
            track.setMinWidth(40);
            bar.maxWidthProperty().bind(track.widthProperty().multiply(entry.getShare()));
            bar.prefWidthProperty().bind(bar.maxWidthProperty());
            tracks.add(track);

            String valueText;
            if (entry.value == null) {
                valueText = "–";
            } else {
                int decimals = Math.max(0, entry.decimals);
                format.setMinimumFractionDigits(decimals);
                format.setMaximumFractionDigits(decimals);
                valueText = format.format(entry.value) + (entry.unit != null && !entry.unit.isEmpty() ? " " + entry.unit : "");
            }
            Label value = new Label(valueText);
            value.setFont(base);
            value.setTextFill(entry.value == null ? MUTED : config.getFontColor());
            value.setMinWidth(Region.USE_PREF_SIZE);

            HBox line = new HBox(8, rank, name, track, value);
            line.setAlignment(Pos.CENTER_LEFT);
            if (entry.value == null && entry.state == RankingModel.State.NO_DIVISOR) {
                Tooltip.install(line, new Tooltip(text("plugin.dashboard.rankingwidget.nodivisor",
                        "Kein Divisor (fehlt, 0 oder nicht lesbar)", "No divisor (missing, 0 or not readable)")));
            }
            list.getChildren().add(line);
        }
        if (view.more > 0) {
            Label more = new Label(String.format(text("plugin.dashboard.taskswidget.more", "+ %d weitere", "+ %d more"), view.more));
            more.setTextFill(MUTED);
            more.setFont(base);
            list.getChildren().add(more);
        }
        if (view.average != null && view.averageShare != null && !tracks.isEmpty()) {
            int decimals = view.entries.isEmpty() ? 2 : Math.max(0, view.entries.get(0).decimals);
            format.setMinimumFractionDigits(decimals);
            format.setMaximumFractionDigits(decimals);
            Label average = new Label(text("plugin.dashboard.rankingwidget.average", "Mittelwert", "Average") + ": "
                    + format.format(view.average) + (view.unit.isEmpty() ? "" : " " + view.unit));
            average.setTextFill(MUTED);
            average.setFont(Font.font(base.getSize() * 0.9));
            list.getChildren().add(average);
            /* dashed line at the average over all bar tracks */
            Region firstTrack = tracks.get(0);
            Region lastTrack = tracks.get(tracks.size() - 1);
            Line line = new Line();
            line.getStrokeDashArray().addAll(4d, 4d);
            line.setStroke(Color.web("#1a2a45"));
            line.setStrokeWidth(1.2);
            line.setManaged(false);
            Runnable place = () -> {
                try {
                    javafx.geometry.Bounds a = averageLayer.sceneToLocal(firstTrack.localToScene(firstTrack.getBoundsInLocal()));
                    javafx.geometry.Bounds b = averageLayer.sceneToLocal(lastTrack.localToScene(lastTrack.getBoundsInLocal()));
                    double x = a.getMinX() + a.getWidth() * view.averageShare;
                    line.setStartX(x);
                    line.setEndX(x);
                    line.setStartY(a.getMinY() - 2);
                    line.setEndY(b.getMaxY() + 2);
                } catch (Exception ignored) {
                }
            };
            firstTrack.boundsInParentProperty().addListener((o, oldValue, newValue) -> place.run());
            lastTrack.boundsInParentProperty().addListener((o, oldValue, newValue) -> place.run());
            firstTrack.widthProperty().addListener((o, oldValue, newValue) -> place.run());
            averageLayer.getChildren().add(line);
            Platform.runLater(place);
        }
    }

    @Override
    public void updateLayout() {
    }

    @Override
    public void updateConfig() {
        Platform.runLater(() -> {
            rootPane.setBackground(new Background(new BackgroundFill(this.config.getBackgroundColor(), CornerRadii.EMPTY, Insets.EMPTY)));
            render();
        });
    }

    @Override
    public boolean isStatic() {
        return false;
    }

    @Override
    public List<DateTime> getMaxTimeStamps() {
        return sampleHandler != null ? sampleHandler.getMaxTimeStamps() : new ArrayList<>();
    }

    @Override
    public void init() {
        sampleHandler = new DataModelDataHandler(getDataSource(), this.control, this.config, WIDGET_ID);
        sampleHandler.setMultiSelect(true);
        try {
            JsonNode node = this.config.getConfigNode(RANKING_NODE_NAME);
            if (node != null) {
                rankingNode = mapper.treeToValue(node, RankingNode.class);
            }
        } catch (Exception ex) {
            logger.error("Failed to read ranking widget config", ex);
        }
        list.setPadding(new Insets(8));
        ScrollPane scrollPane = new ScrollPane(list);
        scrollPane.setFitToWidth(true);
        scrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scrollPane.setStyle("-fx-background: transparent; -fx-background-color: transparent;");
        averageLayer.setMouseTransparent(true);
        averageLayer.setPickOnBounds(false);
        rootPane.getChildren().setAll(scrollPane, averageLayer);
        setGraphic(rootPane);
    }

    @Override
    public void openConfig() {
        WidgetConfigDialog widgetConfigDialog = new WidgetConfigDialog(this);
        widgetConfigDialog.addGeneralTabsDataModel(sampleHandler);
        sampleHandler.setAutoAggregation(true);
        widgetConfigDialog.addTab(new RankingTab());
        widgetConfigDialog.requestFirstTabFocus();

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

    private enum DivisorKind {NONE, ROW, FIXED}

    /** settings: order, top n, average, colours and the divisor per row */
    private class RankingTab extends Tab implements ConfigTab {
        private final ComboBox<String> order = new ComboBox<>(FXCollections.observableArrayList("DESC", "ASC"));
        private final Spinner<Integer> top = new Spinner<>(0, 1000, 0);
        private final CheckBox showAverage = new CheckBox(text("plugin.dashboard.rankingwidget.showaverage", "Mittelwertlinie anzeigen", "Show average line"));
        private final ComboBox<String> colorMode = new ComboBox<>(FXCollections.observableArrayList("RANK", "TARGET", "SINGLE"));
        private final TextField target = new TextField();
        private final ColorPicker goodColor = new ColorPicker();
        private final ColorPicker badColor = new ColorPicker();
        private final List<DivisorRow> divisorRows = new ArrayList<>();

        RankingTab() {
            super(text("plugin.dashboard.rankingwidget.tab", "Rangliste", "Ranking"));
            order.setConverter(converter(v -> "ASC".equals(v)
                    ? text("plugin.dashboard.rankingwidget.order.asc", "Kleinster Wert zuerst", "Smallest first")
                    : text("plugin.dashboard.rankingwidget.order.desc", "Größter Wert zuerst", "Largest first")));
            order.setValue(rankingNode.getOrder());
            top.getValueFactory().setValue(rankingNode.getTop());
            top.setEditable(true);
            showAverage.setSelected(rankingNode.isShowAverage());
            colorMode.setConverter(converter(v -> {
                if ("TARGET".equals(v)) return text("plugin.dashboard.rankingwidget.color.target", "Nach Zielwert", "By target");
                if ("SINGLE".equals(v)) return text("plugin.dashboard.rankingwidget.color.single", "Farbe der Datenreihe", "Row colour");
                return text("plugin.dashboard.rankingwidget.color.rank", "Nach Rang (niedrig = gut)", "By rank (low = good)");
            }));
            colorMode.setValue(rankingNode.getColorMode());
            target.setText(rankingNode.getTarget() != null ? String.valueOf(rankingNode.getTarget()) : "");
            target.disableProperty().bind(colorMode.valueProperty().isNotEqualTo("TARGET"));
            goodColor.setValue(RankingModel.color(rankingNode.getGoodColor(), RankingNode.DEFAULT_GOOD_COLOR));
            badColor.setValue(RankingModel.color(rankingNode.getBadColor(), RankingNode.DEFAULT_BAD_COLOR));

            GridPane grid = new GridPane();
            grid.setPadding(new Insets(10));
            grid.setHgap(8);
            grid.setVgap(8);
            int r = 0;
            grid.add(new Label(text("plugin.dashboard.rankingwidget.order", "Sortierung", "Order")), 0, r);
            grid.add(order, 1, r++);
            grid.add(new Label(text("plugin.dashboard.rankingwidget.top", "Nur die ersten (0 = alle)", "Only the first (0 = all)")), 0, r);
            grid.add(top, 1, r++);
            grid.add(showAverage, 1, r++);
            grid.add(new Label(text("plugin.dashboard.rankingwidget.colormode", "Farben", "Colours")), 0, r);
            grid.add(colorMode, 1, r++);
            grid.add(new Label(text("plugin.dashboard.rankingwidget.target", "Zielwert", "Target")), 0, r);
            grid.add(target, 1, r++);
            grid.add(new Label(text("plugin.dashboard.rankingwidget.good", "Gut", "Good")), 0, r);
            grid.add(goodColor, 1, r++);
            grid.add(new Label(text("plugin.dashboard.rankingwidget.bad", "Schlecht", "Bad")), 0, r);
            grid.add(badColor, 1, r++);

            Label divisorTitle = new Label(text("plugin.dashboard.rankingwidget.divisors",
                    "Divisor je Datenreihe (z. B. Fläche oder Mitarbeiter)", "Divisor per row (e.g. floor area or employees)"));
            divisorTitle.setStyle("-fx-font-weight: bold;");
            grid.add(divisorTitle, 0, r++, 2, 1);
            GridPane divisors = new GridPane();
            divisors.setHgap(6);
            divisors.setVgap(6);
            List<String> keys = rowKeys();
            List<ChartDataRow> rows = sampleHandler.getChartDataRows();
            for (int i = 0; i < rows.size(); i++) {
                DivisorRow divisorRow = new DivisorRow(keys.get(i), rows.get(i).getName(), rankingNode.divisorOf(keys.get(i)));
                divisorRows.add(divisorRow);
                divisorRow.addTo(divisors, i);
            }
            if (rows.isEmpty()) {
                Label none = new Label(text("plugin.dashboard.rankingwidget.norows",
                        "Erst Datenreihen hinzufügen und speichern, dann hier die Divisoren festlegen.",
                        "Add and save data rows first, then set the divisors here."));
                none.setWrapText(true);
                divisors.add(none, 0, 0);
            }
            grid.add(divisors, 0, r, 2, 1);
            ScrollPane scroll = new ScrollPane(grid);
            scroll.setFitToWidth(true);
            setContent(scroll);
        }

        private StringConverter<String> converter(java.util.function.Function<String, String> f) {
            return new StringConverter<String>() {
                @Override
                public String toString(String value) {
                    return f.apply(value);
                }

                @Override
                public String fromString(String string) {
                    return string;
                }
            };
        }

        @Override
        public void commitChanges() {
            rankingNode.setOrder(order.getValue());
            rankingNode.setTop(top.getValue());
            rankingNode.setShowAverage(showAverage.isSelected());
            rankingNode.setColorMode(colorMode.getValue());
            rankingNode.setTarget(parse(target.getText()));
            rankingNode.setGoodColor(goodColor.getValue().toString());
            rankingNode.setBadColor(badColor.getValue().toString());
            /* only divisors of rows the widget still has (the general tab is committed first) */
            Set<String> current = new HashSet<>(rowKeys());
            List<RankingNode.Divisor> list = new ArrayList<>();
            for (DivisorRow row : divisorRows) {
                RankingNode.Divisor divisor = row.toDivisor();
                if (divisor != null && current.contains(divisor.getRow())) list.add(divisor);
            }
            rankingNode.setDivisors(list);
        }
    }

    private static Double parse(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            return Double.parseDouble(text.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** editor of the divisor of one row: none, a row (object picker) or a fixed value, plus its unit */
    private class DivisorRow {
        final String key;
        final String name;
        final ComboBox<DivisorKind> kind = new ComboBox<>(FXCollections.observableArrayList(DivisorKind.values()));
        final Button choose = new Button(text("plugin.dashboard.taskswidget.choose", "Auswählen …", "Choose …"));
        final Label objectLabel = new Label();
        final TextField value = new TextField();
        final TextField unit = new TextField();
        Long objectID;
        String attribute = "Value";

        DivisorRow(String key, String name, RankingNode.Divisor divisor) {
            this.key = key;
            this.name = name;
            kind.setConverter(new StringConverter<DivisorKind>() {
                @Override
                public String toString(DivisorKind k) {
                    if (k == DivisorKind.ROW) return text("plugin.dashboard.rankingwidget.divisor.row", "Datenreihe", "Data row");
                    if (k == DivisorKind.FIXED) return text("plugin.dashboard.rankingwidget.divisor.fixed", "Fester Wert", "Fixed value");
                    return text("plugin.dashboard.rankingwidget.divisor.none", "Kein Divisor", "No divisor");
                }

                @Override
                public DivisorKind fromString(String string) {
                    return DivisorKind.NONE;
                }
            });
            if (divisor != null && divisor.getDivisorObjectID() != null) {
                kind.setValue(DivisorKind.ROW);
                objectID = divisor.getDivisorObjectID();
                attribute = divisor.getAttribute() != null ? divisor.getAttribute() : "Value";
            } else if (divisor != null && divisor.getValue() != null) {
                kind.setValue(DivisorKind.FIXED);
                value.setText(String.valueOf(divisor.getValue()));
            } else {
                kind.setValue(DivisorKind.NONE);
            }
            unit.setText(divisor != null ? divisor.getUnit() : "");
            unit.setPromptText(text("plugin.dashboard.rankingwidget.divisor.unit", "Einheit, z. B. m²", "Unit, e.g. m²"));
            unit.setPrefColumnCount(6);
            value.setPrefColumnCount(8);
            updateObjectLabel();
            choose.visibleProperty().bind(kind.valueProperty().isEqualTo(DivisorKind.ROW));
            objectLabel.visibleProperty().bind(kind.valueProperty().isEqualTo(DivisorKind.ROW));
            value.visibleProperty().bind(kind.valueProperty().isEqualTo(DivisorKind.FIXED));
            unit.disableProperty().bind(kind.valueProperty().isEqualTo(DivisorKind.NONE));
            choose.setOnAction(event -> chooseObject());
        }

        void addTo(GridPane grid, int row) {
            Label label = new Label(name != null ? name : key);
            label.setMaxWidth(200);
            grid.add(label, 0, row);
            grid.add(kind, 1, row);
            grid.add(new HBox(6, choose, objectLabel, value), 2, row);
            grid.add(unit, 3, row);
        }

        private void updateObjectLabel() {
            String text = "";
            if (objectID != null) {
                try {
                    JEVisObject object = getDataSource().getObject(objectID);
                    text = object != null ? object.getName() + " [" + objectID + "]" : "[" + objectID + "]";
                } catch (Exception ex) {
                    text = "[" + objectID + "]";
                }
            }
            objectLabel.setText(text);
        }

        private void chooseObject() {
            try {
                List<JEVisClass> classes = new ArrayList<>();
                for (String name : TreeSelectionDialog.allCleanData) {
                    try {
                        JEVisClass jeVisClass = getDataSource().getJEVisClass(name);
                        if (jeVisClass != null) classes.add(jeVisClass);
                    } catch (Exception ignored) {
                    }
                }
                TreeSelectionDialog dialog = new TreeSelectionDialog(getDataSource(), classes, SelectionMode.SINGLE);
                dialog.setOnCloseRequest(event -> {
                    if (dialog.getResponse() == Response.OK && !dialog.getTreeView().getSelectedObjects().isEmpty()) {
                        objectID = dialog.getTreeView().getSelectedObjects().get(0).getID();
                        attribute = "Value";
                        updateObjectLabel();
                    }
                });
                dialog.show();
            } catch (Exception ex) {
                logger.error("Could not choose the divisor row", ex);
            }
        }

        RankingNode.Divisor toDivisor() {
            if (kind.getValue() == DivisorKind.ROW && objectID != null) {
                return new RankingNode.Divisor(key, objectID, attribute, null, unit.getText());
            }
            if (kind.getValue() == DivisorKind.FIXED) {
                Double v = parse(value.getText());
                if (v != null) return new RankingNode.Divisor(key, null, null, v, unit.getText());
            }
            return null;
        }
    }

    @Override
    public DataModelDataHandler getDataHandler() {
        return sampleHandler;
    }

    @Override
    public void setDataHandler(DataModelDataHandler dataHandler) {
        this.sampleHandler = dataHandler;
    }

    @Override
    public void setCustomWorkday(Boolean customWorkday) {
        this.customWorkday = customWorkday;
    }

    /** tender point 06: the faults of the ranked rows (own data handler, not the one of Widget) */
    @Override
    public java.util.List<org.jevis.jeconfig.application.Chart.data.ChartDataRow> faultRows() {
        return this.sampleHandler != null ? new java.util.ArrayList<>(this.sampleHandler.getChartDataRows()) : new java.util.ArrayList<>();
    }

    @Override
    public String typeID() {
        return WIDGET_ID;
    }

    @Override
    public ObjectNode toNode() {
        ObjectNode dashBoardNode = super.createDefaultNode();
        dashBoardNode.set(JsonNames.Widget.DATA_HANDLER_NODE, sampleHandler.toJsonNode());
        dashBoardNode.set(RANKING_NODE_NAME, mapper.valueToTree(rankingNode));
        return dashBoardNode;
    }

    @Override
    public ImageView getImagePreview() {
        return JEConfig.getImage(Icon.PNG_CHART, this.previewSize.getHeight(), this.previewSize.getWidth());
    }
}
