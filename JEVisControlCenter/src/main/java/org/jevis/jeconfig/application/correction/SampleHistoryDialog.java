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
package org.jevis.jeconfig.application.correction;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import org.jevis.jeapi.ws.SampleHistoryEntry;
import org.jevis.jeconfig.application.navigation.PluginSidebar;
import org.jevis.jeconfig.application.ui.SucDialog;
import org.joda.time.DateTime;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.util.List;
import java.util.function.Function;

/**
 * „Änderungsverlauf“ of one time stamp (R11): old → new value, kind, user, changed at, reason and source of each
 * correction, newest first.
 */
public final class SampleHistoryDialog {

    private static final DateTimeFormatter FORMAT = DateTimeFormat.forPattern("yyyy-MM-dd HH:mm:ss");

    private SampleHistoryDialog() {
    }

    /** tooltip/marker text of a time stamp with corrections, e.g. „2 Korrekturen“ */
    public static String markerText(int count) {
        return count == 1 ? text("correction.marker.one", "1 Korrektur", "1 correction")
                : String.format(text("correction.marker.many", "%d Korrekturen", "%d corrections"), count);
    }

    /**
     * tooltip of a corrected value in the analysis table: number of corrections and the newest one
     * (old → new, user, reason); null when there is none
     */
    public static String summary(List<SampleHistoryEntry> entries) {
        if (entries == null || entries.isEmpty()) return null;
        SampleHistoryEntry newest = entries.get(0);
        StringBuilder sb = new StringBuilder(markerText(entries.size()));
        sb.append('\n').append(Corrections.change(newest, text("correction.kind.deleted", "gelöscht", "deleted")));
        if (newest.getUser() != null) sb.append(" · ").append(newest.getUser());
        DateTime changed = newest.getChangedAtAsDateTime();
        if (changed != null) sb.append(" · ").append(FORMAT.print(changed.toDateTime(org.joda.time.DateTimeZone.getDefault())));
        if (newest.getReason() != null && !newest.getReason().isEmpty()) {
            sb.append('\n').append(text("correction.history.reason", "Grund", "Reason")).append(": ").append(newest.getReason());
        }
        return sb.toString();
    }

    /** shows the entries; on the JavaFX thread */
    public static void show(String rowName, DateTime timestamp, List<SampleHistoryEntry> entries) {
        String title = text("correction.history.title", "Änderungsverlauf", "Change history");
        String description = (rowName == null ? "" : rowName + " · ") + (timestamp == null ? "" : FORMAT.print(timestamp));
        SucDialog<?> dialog = SucDialog.result(title, description, SucDialog.Size.L);

        TableView<SampleHistoryEntry> table = new TableView<>(FXCollections.observableArrayList(entries));
        table.setPlaceholder(new Label(text("correction.history.empty", "Keine Korrekturen zu diesem Zeitpunkt.", "No corrections at this time.")));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        String deleted = text("correction.kind.deleted", "gelöscht", "deleted");
        table.getColumns().add(column(text("correction.history.change", "Alt → Neu", "Old → new"), 180,
                entry -> Corrections.change(entry, deleted)));
        table.getColumns().add(column(text("correction.history.kind", "Art", "Kind"), 90, SampleHistoryDialog::kindText));
        table.getColumns().add(column(text("correction.history.user", "Benutzer", "User"), 120, SampleHistoryEntry::getUser));
        table.getColumns().add(column(text("correction.history.changedat", "Geändert am", "Changed at"), 140, entry -> {
            DateTime changed = entry.getChangedAtAsDateTime();
            return changed == null ? entry.getChangedAt() : FORMAT.print(changed.toDateTime(org.joda.time.DateTimeZone.getDefault()));
        }));
        table.getColumns().add(column(text("correction.history.reason", "Grund", "Reason"), 220, SampleHistoryEntry::getReason));
        table.getColumns().add(column(text("correction.history.note", "Notiz alt → neu", "Note old → new"), 160, entry -> {
            String oldNote = entry.getOldNote() == null ? "" : entry.getOldNote();
            String newNote = entry.getNewNote() == null ? "" : entry.getNewNote();
            return oldNote.equals(newNote) ? oldNote : oldNote + " → " + newNote;
        }));
        table.getColumns().add(column(text("correction.history.source", "Quelle", "Source"), 80, SampleHistoryEntry::getSource));
        table.setPrefHeight(320);

        dialog.setBody(table);
        dialog.showAndWait();
    }

    static String kindText(SampleHistoryEntry entry) {
        if (entry.isDelete()) return text("correction.kind.delete", "Gelöscht", "Deleted");
        return text("correction.kind.update", "Geändert", "Changed");
    }

    private static TableColumn<SampleHistoryEntry, String> column(String name, double width, Function<SampleHistoryEntry, String> value) {
        TableColumn<SampleHistoryEntry, String> column = new TableColumn<>(name);
        column.setPrefWidth(width);
        column.setCellValueFactory(param -> new ReadOnlyStringWrapper(value.apply(param.getValue())));
        return column;
    }

    private static String text(String key, String german, String english) {
        return PluginSidebar.text(key, german, english);
    }
}
