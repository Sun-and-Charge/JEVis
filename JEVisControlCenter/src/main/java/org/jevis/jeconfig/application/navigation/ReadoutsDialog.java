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

import com.fasterxml.jackson.databind.JsonNode;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.scene.control.*;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.application.ui.SucDialog;

import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;

/**
 * Read-only list of the overdue readouts ("Auslesung" in the navigation; the Control Center has no data source page):
 * per site the overdue channels and data points with data source, target, last readout and "Überfällig seit", from
 * {@code GET /web/admin/datasources?site=} and {@code /web/admin/datasources/{id}}. No actions.
 */
public final class ReadoutsDialog {

    private static final Logger logger = LogManager.getLogger(ReadoutsDialog.class);

    private ReadoutsDialog() {
    }

    public static void show(JEVisDataSourceWS ds, OverdueReadouts readouts, long chosenSite) {
        SucDialog<ButtonType> dialog = SucDialog.result(PluginSidebar.text("navigation.readouts.title", "Überfällige Auslesungen", "Overdue readouts"),
                PluginSidebar.text("navigation.readouts.intro", "Kanäle und Datenpunkte, deren letzte Auslesung älter ist als die Grenze ihrer Datenquelle.",
                        "Channels and data points whose last readout is older than the limit of their data source."), SucDialog.Size.L);
        ObservableList<OverdueReadouts.Line> lines = FXCollections.observableArrayList();
        TableView<OverdueReadouts.Line> table = new TableView<>(lines);
        table.setPlaceholder(new Label(text("navigation.readouts.loading")));
        table.setPrefHeight(460);
        /* the columns share the dialog width (their widths are weights): no horizontal scroll bar */
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        ZoneId zone = ZoneId.systemDefault();
        table.getColumns().add(column(text("navigation.readouts.column.site"), l -> l.site, 130));
        table.getColumns().add(column(text("navigation.readouts.column.source"), l -> l.source, 160));
        table.getColumns().add(column(text("navigation.readouts.column.channel"), l -> l.channel, 190));
        table.getColumns().add(column(text("navigation.readouts.column.target"), l -> l.target, 200));
        table.getColumns().add(column(text("navigation.readouts.column.lastreadout"), l -> OverdueReadouts.format(l.lastReadout, zone), 120));
        table.getColumns().add(column(text("navigation.readouts.column.overduesince"),
                l -> l.overdueSince != null ? OverdueReadouts.format(l.overdueSince, zone) : reason(l), 170));
        table.setRowFactory(t -> new TableRow<OverdueReadouts.Line>() {
            @Override
            protected void updateItem(OverdueReadouts.Line line, boolean empty) {
                super.updateItem(line, empty);
                setTooltip(empty || line == null || line.reason == null ? null : new Tooltip(reason(line)));
            }
        });
        Label count = new Label();
        VBox body = new VBox(8, count, table);
        VBox.setVgrow(table, Priority.ALWAYS);
        dialog.setBody(body);

        Task<List<OverdueReadouts.Line>> task = new Task<List<OverdueReadouts.Line>>() {
            @Override
            protected List<OverdueReadouts.Line> call() throws Exception {
                return load(ds, readouts, chosenSite);
            }
        };
        task.setOnSucceeded(e -> {
            lines.setAll(task.getValue());
            table.setPlaceholder(new Label(text("navigation.readouts.none")));
            count.setText(String.format(text("navigation.readouts.count"), lines.size()));
        });
        task.setOnFailed(e -> {
            logger.warn("Could not load the overdue readouts", task.getException());
            String message = task.getException() != null ? task.getException().getMessage() : "";
            table.setPlaceholder(new Label(String.format(text("navigation.readouts.error"), message)));
        });
        Thread thread = new Thread(task, "overdue-readouts-list");
        thread.setDaemon(true);
        thread.start();
        dialog.show();
    }

    /** the lines per site, deepest site first for the fetch (a source is listed under its nearest site) */
    static List<OverdueReadouts.Line> load(JEVisDataSourceWS ds, OverdueReadouts readouts, long chosenSite) throws Exception {
        String lang = I18n.getInstance().getLocale().getLanguage();
        Map<Long, String> siteOfSource = new LinkedHashMap<>();
        for (OverdueReadouts.Site site : readouts.sitesToLoad(chosenSite)) {
            JsonNode list = ds.getJson("web/admin/datasources?site=" + site.id + "&lang=" + lang);
            for (Long source : OverdueReadouts.sourcesWithOverdue(list)) siteOfSource.putIfAbsent(source, site.name);
        }
        if (chosenSite == 0) {
            /* data sources without site */
            JsonNode list = ds.getJson("web/admin/datasources?lang=" + lang);
            for (Long source : OverdueReadouts.sourcesWithOverdue(list)) {
                siteOfSource.putIfAbsent(source, text("navigation.overview.nosite"));
            }
        }
        List<OverdueReadouts.Line> result = new ArrayList<>();
        for (Map.Entry<Long, String> entry : siteOfSource.entrySet()) {
            JsonNode detail = ds.getJson("web/admin/datasources/" + entry.getKey() + "?lang=" + lang);
            result.addAll(OverdueReadouts.lines(entry.getValue(), detail, text("navigation.readouts.notarget")));
        }
        return result;
    }

    private static String reason(OverdueReadouts.Line line) {
        if (line.reason == null) return "–";
        String key = "navigation.readouts.reason." + line.reason.toLowerCase(Locale.ROOT);
        String limit = line.limitHours != null ? String.valueOf(line.limitHours) : "–";
        String pattern = text(key);
        return pattern.contains("%s") ? String.format(pattern, limit) : pattern;
    }

    private static String text(String key) {
        return I18n.getInstance().getString(key);
    }

    private static TableColumn<OverdueReadouts.Line, String> column(String title, Function<OverdueReadouts.Line, String> value, double width) {
        TableColumn<OverdueReadouts.Line, String> column = new TableColumn<>(title);
        column.setCellValueFactory(p -> new ReadOnlyStringWrapper(value.apply(p.getValue())));
        column.setPrefWidth(width);
        return column;
    }
}
