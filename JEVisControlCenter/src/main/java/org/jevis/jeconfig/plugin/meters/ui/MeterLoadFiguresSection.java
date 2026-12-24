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
package org.jevis.jeconfig.plugin.meters.ui;

import com.fasterxml.jackson.databind.JsonNode;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.commons.i18n.I18n;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.NumberFormat;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import static org.jevis.jeconfig.plugin.meters.ui.MeterRegisterDialog.text;

/**
 * Section "Lastgang-Kennzahlen" of the meter side panel (R15, docs/LOAD-PROFILE-FIGURES.md): monthly figures of an
 * electricity load profile from {@code GET web/load-figures/meters/{id}} (read-only), year selector, CSV export. Loaded
 * when the section is opened.
 */
public class MeterLoadFiguresSection extends VBox {

    private static final Logger logger = LogManager.getLogger(MeterLoadFiguresSection.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM. HH:mm");

    private final JEVisDataSource ds;
    private final JEVisObject meter;
    private final ComboBox<Integer> year = new ComboBox<>();
    private final TableView<JsonNode> table = new TableView<>();
    private final Label info = new Label();
    private final Button export = new Button(text("plugin.meters.loadfigures.export", "Als CSV speichern", "Save as CSV"));
    private final NumberFormat number = NumberFormat.getNumberInstance(I18n.getInstance().getLocale());
    private final List<TableColumn<JsonNode, String>> columns = new ArrayList<>();
    private JsonNode answer;
    private boolean loaded;

    public MeterLoadFiguresSection(JEVisDataSource ds, JEVisObject meter) {
        super(8);
        this.ds = ds;
        this.meter = meter;
        number.setMaximumFractionDigits(1);
        number.setMinimumFractionDigits(1);

        int now = java.time.Year.now().getValue();
        for (int y = now; y >= now - 5; y--) year.getItems().add(y);
        year.getSelectionModel().select(Integer.valueOf(now));
        year.valueProperty().addListener((o, a, b) -> load());

        column(text("plugin.meters.loadfigures.month", "Monat", "Month"), 80, this::monthName);
        column(text("plugin.meters.loadfigures.active", "Wirkarbeit", "Active energy"), 90, n -> num(n.get("active")));
        column(text("plugin.meters.loadfigures.activeht", "davon HT", "of which HT"), 80, n -> num(n.get("activeHT")));
        column(text("plugin.meters.loadfigures.reactive", "Blindarbeit", "Reactive energy"), 90, n -> num(n.get("reactive")));
        column(text("plugin.meters.loadfigures.cosphi", "cos φ", "cos φ"), 60, n -> n.hasNonNull("cosPhi") ? String.format(I18n.getInstance().getLocale(), "%.3f", n.get("cosPhi").asDouble()) : "–");
        column(text("plugin.meters.loadfigures.peak", "Spitze", "Peak"), 110, n -> peak(n.get("peak")));
        column(text("plugin.meters.loadfigures.peakht", "Spitze HT", "Peak HT"), 110, n -> peak(n.get("peakHT")));
        column(text("plugin.meters.loadfigures.peakhlzf", "Spitze HLZF", "Peak HLZF"), 110, n -> peak(n.get("peakHLZF")));
        column(text("plugin.meters.loadfigures.hours", "Benutzungsstunden", "Full-load hours"), 90, n -> n.hasNonNull("fullLoadHours") ? String.valueOf(Math.round(n.get("fullLoadHours").asDouble())) : "–");
        column(text("plugin.meters.loadfigures.excess", "Blindarbeit Überschuss", "Reactive excess"), 100, n -> num(n.get("reactiveExcess")));
        column(text("plugin.meters.loadfigures.cost", "Kosten", "Cost"), 80, n -> num(n.get("reactiveCost")));
        table.getColumns().addAll(columns);
        table.setPrefHeight(330);
        table.setPlaceholder(new Label(text("plugin.meters.loadfigures.loading", "Wird geladen …", "Loading …")));
        table.setRowFactory(view -> new TableRow<JsonNode>() {
            @Override
            protected void updateItem(JsonNode item, boolean empty) {
                super.updateItem(item, empty);
                setStyle(item == null || empty ? "" : item.path("month").asInt() == 0 ? "-fx-font-weight: bold;"
                        : item.path("running").asBoolean() ? "-fx-opacity: 0.6;" : "");
            }
        });
        info.setWrapText(true);
        info.getStyleClass().add("suc-form-hint");
        export.setDisable(true);
        export.setOnAction(e -> exportCsv());

        HBox top = new HBox(8, new Label(text("plugin.meters.loadfigures.year", "Jahr", "Year")), year, export);
        top.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(top, table, info);
        VBox.setVgrow(table, Priority.ALWAYS);
    }

    /**
     * @return whether the meter can have load profile figures (electricity meter class)
     */
    public static boolean applies(JEVisObject meter) {
        try {
            org.jevis.api.JEVisClass c = meter.getJEVisClass();
            while (c != null) {
                if ("Electricity Measurement Instrument".equals(c.getName())) return true;
                c = c.getInheritance();
            }
        } catch (Exception e) {
            logger.debug("Could not read the class of {}", meter, e);
        }
        return false;
    }

    /** loads the figures once (called when the section is opened) */
    public void loadOnce() {
        if (loaded) return;
        loaded = true;
        load();
    }

    private void load() {
        Integer y = year.getValue();
        if (y == null) return;
        if (!(ds instanceof org.jevis.jeapi.ws.JEVisDataSourceWS)) {
            info.setText(text("plugin.meters.loadfigures.nows", "Nur mit Verbindung zum Webservice verfügbar.", "Only available with a web service connection."));
            return;
        }
        table.getItems().clear();
        export.setDisable(true);
        String lang = I18n.getInstance().getLocale().getLanguage();
        new Thread(() -> {
            try {
                JsonNode json = ((org.jevis.jeapi.ws.JEVisDataSourceWS) ds).getJson(
                        "web/load-figures/meters/" + meter.getID() + "?year=" + y + "&lang=" + lang);
                Platform.runLater(() -> show(json));
            } catch (JEVisException e) {
                String message = e.getCode() == 404
                        ? text("plugin.meters.loadfigures.none", "Kein Lastgang: die Datenreihe der Online-ID hat keine Werte von höchstens einer Stunde.",
                        "No load profile: the row of the Online ID has no values of at most one hour.")
                        : e.getMessage();
                Platform.runLater(() -> {
                    table.setPlaceholder(new Label(message));
                    info.setText("");
                });
            } catch (Exception e) {
                logger.error("Could not load the load profile figures of {}", meter.getID(), e);
                Platform.runLater(() -> table.setPlaceholder(new Label(e.getMessage())));
            }
        }, "load-figures-" + meter.getID()).start();
    }

    private void show(JsonNode json) {
        answer = json;
        List<JsonNode> rows = new ArrayList<>();
        json.path("months").forEach(rows::add);
        if (json.hasNonNull("total")) rows.add(json.get("total"));
        table.setItems(FXCollections.observableArrayList(rows));
        table.setPlaceholder(new Label(text("plugin.meters.loadfigures.empty", "Keine Werte im Jahr.", "No values in the year.")));
        export.setDisable(rows.isEmpty());
        JsonNode units = json.path("units");
        JsonNode settings = json.path("settings");
        StringBuilder text = new StringBuilder();
        text.append(String.format(text("plugin.meters.loadfigures.units", "Einheiten: %s, %s, Spitzen in %s.", "Units: %s, %s, peaks in %s."),
                units.path("energy").asText(""), units.path("reactiveEnergy").asText("–"), units.path("power").asText("")));
        text.append("\n");
        if ("configuration".equals(settings.path("source").asText())) {
            text.append(String.format(text("plugin.meters.loadfigures.source", "Zeiten und Freianteil aus der Kostenrechnung „%s“.", "Times and free share from the cost configuration \"%s\"."),
                    settings.path("configuration").path("name").asText("")));
        } else {
            text.append(text("plugin.meters.loadfigures.default", "Keine Kostenrechnung mit dieser Marktlokation: HT Mo-Fr 06:00-22:00, kein Hochlastzeitfenster, Freianteil 50 %.",
                    "No cost configuration with this market location: HT Mo-Fr 06:00-22:00, no high-load windows, free share 50 %."));
        }
        text.append("\nHT: ").append(settings.path("htTimes").asText("–"));
        text.append("\nHLZF: ").append(settings.path("hlzf").asText("–"));
        for (JsonNode w : json.path("warnings")) text.append("\n⚠ ").append(w.path("text").asText(w.path("type").asText()));
        info.setText(text.toString());
    }

    private void column(String title, double width, Function<JsonNode, String> value) {
        TableColumn<JsonNode, String> column = new TableColumn<>(title);
        column.setPrefWidth(width);
        column.setSortable(false);
        column.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue() == null ? "" : value.apply(c.getValue())));
        if (!columns.isEmpty()) column.setStyle("-fx-alignment: CENTER-RIGHT;");
        columns.add(column);
    }

    private String monthName(JsonNode n) {
        int m = n.path("month").asInt();
        if (m == 0) return text("plugin.meters.loadfigures.total", "Jahr", "Year");
        String name = java.time.Month.of(m).getDisplayName(TextStyle.SHORT, I18n.getInstance().getLocale());
        if (n.path("running").asBoolean()) name += " *";
        return name;
    }

    private String num(JsonNode n) {
        return n == null || n.isNull() ? "–" : number.format(n.asDouble());
    }

    private String peak(JsonNode n) {
        if (n == null || n.isNull()) return "–";
        String at = "";
        try {
            at = " (" + OffsetDateTime.parse(n.path("at").asText()).format(TIME) + ")";
        } catch (Exception e) {
            logger.debug("Invalid peak time {}", n);
        }
        return number.format(n.path("value").asDouble()) + at;
    }

    private void exportCsv() {
        if (answer == null) return;
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("Lastgang-Kennzahlen_" + meter.getID() + "_" + year.getValue() + ".csv");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV", "*.csv"));
        File file = chooser.showSaveDialog(getScene() != null ? getScene().getWindow() : null);
        if (file == null) return;
        StringBuilder csv = new StringBuilder();
        List<String> head = new ArrayList<>();
        for (TableColumn<JsonNode, String> c : columns) head.add(c.getText());
        csv.append(String.join(";", head)).append("\r\n");
        for (JsonNode row : table.getItems()) {
            List<String> cells = new ArrayList<>();
            for (TableColumn<JsonNode, String> c : columns) cells.add(c.getCellData(row).replace(";", ","));
            csv.append(String.join(";", cells)).append("\r\n");
        }
        try {
            Files.write(file.toPath(), ("\uFEFF" + csv).getBytes(StandardCharsets.UTF_8));
            org.jevis.jeconfig.application.ui.Notify.success(text("plugin.meters.loadfigures.saved", "Gespeichert", "Saved"));
        } catch (Exception e) {
            org.jevis.jeconfig.application.ui.Notify.error(e.getMessage(), e);
        }
    }
}
