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
package org.jevis.jeconfig.dialog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.commons.object.DataMedium;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.TreeSelectionDialog;
import org.jevis.jeconfig.application.jevistree.UserSelection;
import org.jevis.jeconfig.application.ui.Confirm;
import org.jevis.jeconfig.application.ui.Notify;
import org.jevis.jeconfig.application.ui.SucDialog;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.jevis.jeconfig.dialog.WebApi.text;

/**
 * R19 object groups in the Control Center (docs R19 2.4): create and edit a freely named group of rows and objects,
 * stored by the web service ({@code /web/groups}) as a sum row; preview of the resolved rows, status CHANGED with
 * "Abgleichen", delete. The comparison of groups is in the web app only.
 */
public final class ObjectGroupDialog {
    public static final String CLASS_GROUP = "Object Group";
    public static final String CLASS_DIRECTORY = "Object Group Directory";
    private static final Logger logger = LogManager.getLogger(ObjectGroupDialog.class);
    /** data row classes: a member of these classes is a ROW, everything else an OBJECT */
    private static final List<String> ROW_CLASSES = Arrays.asList("Data", "Clean Data", "Base Data", "Math Data", "Forecast Data");
    private static final List<String> AGGREGATIONS = Arrays.asList("", "QUARTER_HOURLY", "HOURLY", "DAILY", "MONTHLY");
    private static final List<String> UNITS = Arrays.asList("kWh", "MWh", "Wh", "GWh", "m³", "l", "kg", "t");

    private final JEVisDataSource ds;
    private final JEVisDataSourceWS ws;
    private final JsonNode existing;
    private final Long groupId;
    /** organisation or building of a new group */
    private final Long scope;

    private final TextField name = new TextField();
    private final ComboBox<String> medium = new ComboBox<>();
    private final ComboBox<String> unit = new ComboBox<>();
    private final ComboBox<String> aggregation = new ComboBox<>();
    private final ListView<Member> members = new ListView<>();
    private final Label area = new Label();
    private Long areaId;
    private final TableView<JsonNode> resolved = new TableView<>();
    private final Label notes = new Label();
    private final Label error = new Label();
    private SucDialog<ButtonType> dialog;

    /** a member of the group */
    static final class Member {
        final long id;
        final String kind;
        final String label;

        Member(long id, String kind, String label) {
            this.id = id;
            this.kind = kind;
            this.label = label;
        }

        @Override
        public String toString() {
            return ("ROW".equals(kind) ? text("plugin.group.kind.row", "Reihe: ", "Row: ") : text("plugin.group.kind.object", "Objekt (gezählte Reihen): ", "Object (counted rows): ")) + label;
        }
    }

    private ObjectGroupDialog(JEVisDataSource ds, JsonNode existing, Long groupId, Long scope) {
        this.ds = ds;
        this.ws = WebApi.ws(ds);
        this.existing = existing;
        this.groupId = groupId;
        this.scope = scope;
    }

    /** whether the tree object can hold a new group (organisation, building or group directory) */
    public static boolean canHold(JEVisObject object) {
        try {
            String c = object.getJEVisClassName();
            return "Organization".equals(c) || "Building".equals(c) || CLASS_DIRECTORY.equals(c);
        } catch (Exception e) {
            return false;
        }
    }

    /** a new group below the organisation or building (for a group directory: the one above it) */
    public static void create(JEVisObject place) {
        JEVisDataSourceWS ws = WebApi.ws(WebApi.ds(place));
        if (ws == null) {
            Notify.error(text("plugin.group.nows", "Objektgruppen brauchen die Verbindung zum Webservice.", "Object groups need the connection to the web service."));
            return;
        }
        JEVisObject site = WebApi.site(place);
        new ObjectGroupDialog(WebApi.ds(place), null, null, site != null ? site.getID() : null).open();
    }

    /** edit, sync or delete a group */
    public static void edit(JEVisObject group) {
        JEVisDataSourceWS ws = WebApi.ws(WebApi.ds(group));
        if (ws == null) {
            Notify.error(text("plugin.group.nows", "Objektgruppen brauchen die Verbindung zum Webservice.", "Object groups need the connection to the web service."));
            return;
        }
        JsonNode read = read(ws, group.getID());
        if (read == null) return;
        new ObjectGroupDialog(WebApi.ds(group), read, group.getID(), null).open();
    }

    private static JsonNode read(JEVisDataSourceWS ws, long id) {
        try {
            return ws.getJson("web/groups/" + id + "?lang=" + WebApi.lang());
        } catch (JEVisException e) {
            Notify.error(text("plugin.group.readerror", "Die Gruppe kann nicht gelesen werden: ", "The group cannot be read: ") + e.getMessage());
            return null;
        }
    }

    private void open() {
        boolean edit = existing != null;
        dialog = new SucDialog<>(edit ? text("plugin.group.edittitle", "Objektgruppe bearbeiten", "Edit object group")
                : text("plugin.group.title", "Objektgruppe anlegen", "Create object group"),
                text("plugin.group.hint", "Eine Gruppe fasst Reihen und Objekte (Standorte, Gebäude, Ordner, Zähler) zu einer Summenreihe zusammen. Ein Objekt trägt seine Reihen mit „Zählt zur Summe“ und dem Medium der Gruppe bei; neue Zähler kommen so automatisch dazu. Die Summenreihe zählt nicht zur Summe.",
                        "A group adds rows and objects (sites, buildings, folders, meters) to one sum row. An object contributes its rows with “Counts to total” and the group's medium, so new meters join automatically. The sum row does not count to the total."),
                SucDialog.Size.L);

        medium.getItems().add("");
        for (DataMedium m : DataMedium.values()) medium.getItems().add(m.name());
        medium.setConverter(converter(m -> m == null || m.isEmpty() ? text("plugin.group.nomedium", "– (nur Reihen)", "– (rows only)") : WebApi.mediumText(m)));
        unit.getItems().addAll(UNITS);
        unit.setEditable(true);
        aggregation.getItems().addAll(AGGREGATIONS);
        aggregation.setConverter(converter(ObjectGroupDialog::aggregationText));
        aggregation.setValue("");
        members.setPrefHeight(160);
        members.setPlaceholder(new Label(text("plugin.group.nomembers", "Noch keine Mitglieder", "No members yet")));
        Button addMembers = new Button(text("plugin.group.addmembers", "Mitglieder hinzufügen …", "Add members …"));
        Button removeMember = new Button(text("plugin.group.removemember", "Entfernen", "Remove"));
        removeMember.disableProperty().bind(members.getSelectionModel().selectedItemProperty().isNull());
        addMembers.setOnAction(e -> addMembers());
        removeMember.setOnAction(e -> {
            members.getItems().remove(members.getSelectionModel().getSelectedItem());
            dialog.dirtyProperty().set(true);
        });
        Button pickArea = new Button(text("plugin.group.pickarea", "Flächenreihe wählen …", "Choose area row …"));
        Button clearArea = new Button(text("plugin.group.cleararea", "Keine", "None"));
        pickArea.setOnAction(e -> pickArea());
        clearArea.setOnAction(e -> {
            areaId = null;
            area.setText(text("plugin.group.noarea", "Keine (kein Vergleich pro m²)", "None (no comparison per m²)"));
            dialog.dirtyProperty().set(true);
        });
        area.setText(text("plugin.group.noarea", "Keine (kein Vergleich pro m²)", "None (no comparison per m²)"));
        notes.setWrapText(true);
        error.setWrapText(true);
        error.setStyle("-fx-text-fill: -suc-error;");
        buildResolvedTable();
        Button preview = new Button(text("plugin.group.preview", "Vorschau", "Preview"));
        preview.setOnAction(e -> preview());

        VBox status = new VBox(6);
        if (edit) {
            fill(existing);
            showStatus(status);
        } else {
            unit.setValue("kWh");
            medium.setValue("ELECTRICITY");
        }

        VBox body = new VBox(12, status,
                labeled(text("plugin.group.name", "Name der Gruppe", "Group name"), name),
                new HBox(12, labeled(text("plugin.group.medium", "Medium", "Medium"), medium),
                        labeled(text("plugin.group.unit", "Einheit der Summe", "Unit of the sum"), unit),
                        labeled(text("plugin.group.aggregation", "Zeitraster der Summe", "Period of the sum"), aggregation)),
                labeled(text("plugin.group.members", "Mitglieder", "Members"), new VBox(6, members, new HBox(8, addMembers, removeMember))),
                labeled(text("plugin.group.area", "Fläche (für den Vergleich pro m², optional)", "Area (for the comparison per m², optional)"), hbox(area, pickArea, clearArea)),
                preview, resolved, notes, error);
        body.setPadding(new Insets(4, 0, 4, 0));
        dialog.setBody(body);

        Button save = dialog.addPrimary(edit ? text("plugin.group.save", "Speichern", "Save") : text("plugin.group.create", "Gruppe anlegen", "Create group"));
        if (edit && existing.path("canDelete").asBoolean(false)) {
            Button delete = dialog.addDestructive(new ButtonType(text("plugin.group.delete", "Löschen", "Delete"), ButtonBar.ButtonData.LEFT));
            delete.addEventFilter(ActionEvent.ACTION, e -> {
                if (!delete()) e.consume();
            });
        }
        dialog.addCancel();
        if (edit && !existing.path("canWrite").asBoolean(true)) {
            save.setDisable(true);
            error.setText(text("plugin.group.readonly", "Keine Schreibberechtigung (oder ein Mitglied ist für Sie nicht lesbar).", "No write permission (or a member is not readable for you)."));
        }
        save.addEventFilter(ActionEvent.ACTION, e -> {
            if (!save()) e.consume();
        });
        javafx.beans.InvalidationListener changed = o -> dialog.dirtyProperty().set(true);
        name.textProperty().addListener(changed);
        medium.valueProperty().addListener(changed);
        unit.valueProperty().addListener(changed);
        aggregation.valueProperty().addListener(changed);
        dialog.dirtyProperty().set(false);
        dialog.open();
    }

    private void fill(JsonNode g) {
        name.setText(g.path("name").asText(""));
        medium.setValue(g.hasNonNull("medium") ? g.get("medium").asText() : "");
        unit.setValue(g.path("unit").asText(""));
        aggregation.setValue(g.hasNonNull("aggregation") ? g.get("aggregation").asText() : "");
        List<Member> list = new ArrayList<>();
        for (JsonNode m : g.path("members")) {
            String label = m.hasNonNull("name") ? m.get("name").asText() : "#" + m.path("id").asText();
            if (m.hasNonNull("path")) label += " – " + m.get("path").asText();
            if (m.path("missing").asBoolean(false)) label += text("plugin.group.missing", " (fehlt)", " (missing)");
            list.add(new Member(m.path("id").asLong(), m.path("kind").asText(), label));
        }
        members.getItems().setAll(list);
        JsonNode a = g.get("area");
        if (a != null && a.path("id").isNumber()) {
            areaId = a.get("id").asLong();
            area.setText(a.path("name").asText("#" + areaId));
        }
        List<JsonNode> rows = new ArrayList<>();
        g.path("resolved").forEach(rows::add);
        resolved.getItems().setAll(rows);
        notes.setText(noteText(g));
    }

    private void showStatus(VBox box) {
        box.getChildren().clear();
        String s = existing.path("status").asText("OK");
        if (!"CHANGED".equals(s) && !"BROKEN".equals(s)) {
            box.setManaged(false);
            return;
        }
        Label label = new Label("CHANGED".equals(s)
                ? text("plugin.group.changed", "Die Mitglieder haben sich geändert (", "The members changed (")
                + existing.path("added").size() + text("plugin.group.changed2", " Reihen neu, ", " rows new, ")
                + existing.path("removed").size() + text("plugin.group.changed3", " entfallen). „Abgleichen“ schreibt die Summenberechnung neu.", " gone). “Sync” rewrites the sum calculation.")
                : text("plugin.group.broken", "Berechnung oder Summenreihe der Gruppe fehlt.", "The group's calculation or sum row is missing."));
        label.setWrapText(true);
        label.setStyle("-fx-text-fill: -suc-warning;");
        box.getChildren().add(label);
        if ("CHANGED".equals(s) && existing.path("canWrite").asBoolean(false)) {
            Button sync = new Button(text("plugin.group.sync", "Abgleichen", "Sync"));
            sync.setOnAction(e -> sync());
            box.getChildren().add(sync);
        }
    }

    private static <T> StringConverter<T> converter(java.util.function.Function<T, String> toText) {
        return new StringConverter<T>() {
            @Override
            public String toString(T t) {
                return toText.apply(t);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }

    static String aggregationText(String a) {
        if (a == null || a.isEmpty()) return text("plugin.group.agg.auto", "Automatisch (gröbstes Raster der Reihen)", "Automatic (coarsest period of the rows)");
        switch (a) {
            case "QUARTER_HOURLY":
                return text("plugin.group.agg.quarter", "Viertelstunde", "Quarter hour");
            case "HOURLY":
                return text("plugin.group.agg.hour", "Stunde", "Hour");
            case "MONTHLY":
                return text("plugin.group.agg.month", "Monat", "Month");
            default:
                return text("plugin.group.agg.day", "Tag", "Day");
        }
    }

    private static VBox labeled(String label, javafx.scene.Node field) {
        return new VBox(4, new Label(label), field);
    }

    private static HBox hbox(javafx.scene.Node... nodes) {
        HBox box = new HBox(8, nodes);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    private void buildResolvedTable() {
        TableColumn<JsonNode, String> rowName = new TableColumn<>(text("plugin.group.col.row", "Reihe", "Row"));
        rowName.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().path("name").asText("")));
        rowName.setPrefWidth(360);
        TableColumn<JsonNode, String> rowMedium = new TableColumn<>(text("plugin.group.col.medium", "Medium", "Medium"));
        rowMedium.setCellValueFactory(c -> new ReadOnlyStringWrapper(WebApi.mediumText(c.getValue().path("medium").asText(null))));
        rowMedium.setPrefWidth(110);
        TableColumn<JsonNode, String> rowUnit = new TableColumn<>(text("plugin.group.col.unit", "Einheit", "Unit"));
        rowUnit.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().path("unit").asText("")));
        rowUnit.setPrefWidth(80);
        TableColumn<JsonNode, String> factor = new TableColumn<>(text("plugin.group.col.factor", "Faktor", "Factor"));
        factor.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().path("factor").isNumber() && c.getValue().get("factor").asDouble() != 1.0
                ? String.valueOf(c.getValue().get("factor").asDouble()) : "1"));
        factor.setPrefWidth(80);
        resolved.getColumns().setAll(Arrays.asList(rowName, rowMedium, rowUnit, factor));
        resolved.setPrefHeight(200);
        resolved.setPlaceholder(new Label(text("plugin.group.nopreview", "„Vorschau“ zeigt die Reihen, die in die Summe eingehen.", "“Preview” shows the rows that go into the sum.")));
    }

    private static String noteText(JsonNode answer) {
        StringJoiner joiner = new StringJoiner("\n");
        String n = WebApi.messages(answer.get("notes"));
        if (!n.isEmpty()) joiner.add(n);
        int hidden = answer.path("hiddenMembers").asInt(0);
        if (hidden > 0) joiner.add(hidden + text("plugin.group.hidden", " Mitglieder sind für Sie nicht lesbar und werden nicht angezeigt.", " members are not readable for you and are not shown."));
        return joiner.toString();
    }

    private void addMembers() {
        try {
            TreeSelectionDialog selection = new TreeSelectionDialog(ds, new ArrayList<JEVisClass>(), SelectionMode.MULTIPLE);
            selection.showAndWait();
            if (selection.getResponse() != Response.OK) return;
            Set<Long> present = new HashSet<>();
            members.getItems().forEach(m -> present.add(m.id));
            for (UserSelection s : selection.getUserSelection()) {
                JEVisObject o = s.getSelectedObject();
                if (o == null || !present.add(o.getID())) continue;
                String kind = ROW_CLASSES.contains(o.getJEVisClassName()) ? "ROW" : "OBJECT";
                String label = o.getName();
                if ("Clean Data".equals(o.getJEVisClassName()) && !o.getParents().isEmpty()) label = o.getParents().get(0).getName() + " / " + label;
                members.getItems().add(new Member(o.getID(), kind, label));
            }
            dialog.dirtyProperty().set(true);
        } catch (Exception e) {
            logger.error("Could not add members", e);
        }
    }

    private void pickArea() {
        try {
            List<JEVisClass> classes = new ArrayList<>();
            for (String c : Arrays.asList("Base Data", "Data", "Clean Data")) {
                JEVisClass jc = ds.getJEVisClass(c);
                if (jc != null) classes.add(jc);
            }
            TreeSelectionDialog selection = new TreeSelectionDialog(ds, classes, SelectionMode.SINGLE);
            selection.showAndWait();
            if (selection.getResponse() == Response.OK && !selection.getUserSelection().isEmpty()) {
                JEVisObject o = selection.getUserSelection().get(0).getSelectedObject();
                if (o != null) {
                    areaId = o.getID();
                    area.setText(o.getName());
                    dialog.dirtyProperty().set(true);
                }
            }
        } catch (Exception e) {
            logger.error("Could not choose the area row", e);
        }
    }

    private ObjectNode request(boolean withName) {
        List<String> problems = new ArrayList<>();
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        if (withName && name.getText().trim().isEmpty()) problems.add(text("plugin.group.problem.name", "Bitte einen Namen eingeben.", "Please enter a name."));
        body.put("name", name.getText().trim());
        if (medium.getValue() != null && !medium.getValue().isEmpty()) body.put("medium", medium.getValue());
        String u = unit.getEditor() != null && unit.isEditable() ? unit.getEditor().getText() : unit.getValue();
        if (u != null && !u.trim().isEmpty()) body.put("unit", u.trim());
        if (aggregation.getValue() != null && !aggregation.getValue().isEmpty()) body.put("aggregation", aggregation.getValue());
        if (members.getItems().isEmpty()) problems.add(text("plugin.group.problem.members", "Bitte mindestens ein Mitglied hinzufügen.", "Please add at least one member."));
        ArrayNode list = body.putArray("members");
        for (Member m : members.getItems()) list.addObject().put("id", m.id).put("kind", m.kind);
        if (areaId != null) body.put("area", areaId);
        if (existing != null) body.put("version", existing.path("version").asText(""));
        else if (scope != null) body.put("scope", scope);
        if (!problems.isEmpty()) {
            error.setText(String.join("\n", problems));
            return null;
        }
        return body;
    }

    private void preview() {
        error.setText("");
        notes.setText("");
        ObjectNode body = request(false);
        if (body == null) return;
        try {
            JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer("web/groups/preview?lang=" + WebApi.lang(), body);
            if (answer.code != 200) {
                error.setText(WebApi.errorText(answer));
                return;
            }
            List<JsonNode> rows = new ArrayList<>();
            answer.body.path("rows").forEach(rows::add);
            resolved.getItems().setAll(rows);
            StringJoiner text = new StringJoiner("\n");
            text.add(rows.size() + text("plugin.group.rowcount", " Reihen in der Summe", " rows in the sum")
                    + (answer.body.hasNonNull("unit") ? " (" + answer.body.get("unit").asText() + ")" : "")
                    + (answer.body.hasNonNull("aggregation") ? ", " + aggregationText(answer.body.get("aggregation").asText()) : ""));
            String n = noteText(answer.body);
            if (!n.isEmpty()) text.add(n);
            notes.setText(text.toString());
            StringJoiner problems = new StringJoiner("\n");
            for (JsonNode p : answer.body.path("problems")) {
                String line = p.path("message").asText("");
                if (p.has("units")) line += " " + p.get("units").toString();
                problems.add(line);
            }
            error.setText(problems.toString());
        } catch (JEVisException e) {
            error.setText(e.getMessage());
        }
    }

    private boolean save() {
        error.setText("");
        ObjectNode body = request(true);
        if (body == null) return false;
        try {
            JEVisDataSourceWS.JsonAnswer answer = existing == null
                    ? ws.postJsonAnswer("web/groups?lang=" + WebApi.lang(), body)
                    : ws.putJsonAnswer("web/groups/" + groupId + "?lang=" + WebApi.lang(), body);
            if (answer.code != 200 && answer.code != 201) {
                String text = WebApi.errorText(answer);
                if (answer.body.has("units")) text += " " + answer.body.get("units").toString();
                error.setText(text);
                return false;
            }
            dialog.dirtyProperty().set(false);
            refreshTree(answer.body);
            Notify.success(existing == null
                    ? text("plugin.group.created", "Die Gruppe wurde angelegt. Die Summenreihe wird im nächsten Berechnungslauf gefüllt.", "The group was created. The sum row is filled in the next calculation run.")
                    : text("plugin.group.saved", "Die Gruppe wurde gespeichert.", "The group was saved."));
            return true;
        } catch (JEVisException e) {
            error.setText(e.getMessage());
            return false;
        }
    }

    private void sync() {
        error.setText("");
        try {
            ObjectNode body = JsonNodeFactory.instance.objectNode().put("version", existing.path("version").asText(""));
            JEVisDataSourceWS.JsonAnswer answer = ws.postJsonAnswer("web/groups/" + groupId + "/sync?lang=" + WebApi.lang(), body);
            if (answer.code != 200) {
                error.setText(WebApi.errorText(answer));
                return;
            }
            refreshTree(answer.body);
            Notify.success(text("plugin.group.synced", "Die Gruppe wurde abgeglichen; die Summenreihe wird neu berechnet.", "The group was synced; the sum row is calculated again."));
            dialog.dirtyProperty().set(false);
            dialog.close();
        } catch (JEVisException e) {
            error.setText(e.getMessage());
        }
    }

    private boolean delete() {
        if (!Confirm.ask(text("plugin.group.deleteq", "Gruppe löschen?", "Delete the group?"),
                text("plugin.group.deletec", "Die Gruppe und ihre Summenberechnung kommen in den Papierkorb. Die Summenreihe bleibt mit ihren Werten erhalten.",
                        "The group and its sum calculation go to the recycle bin. The sum row stays with its values."),
                text("plugin.group.delete", "Löschen", "Delete"), true)) return false;
        try {
            String version = URLEncoder.encode(existing.path("version").asText(""), StandardCharsets.UTF_8.name());
            JEVisDataSourceWS.JsonAnswer answer = ws.deleteJsonAnswer("web/groups/" + groupId + "?version=" + version + "&lang=" + WebApi.lang());
            if (answer.code != 204 && answer.code != 200) {
                error.setText(WebApi.errorText(answer));
                return false;
            }
            dialog.dirtyProperty().set(false);
            List<Long> gone = new ArrayList<>(Collections.singletonList(groupId));
            if (existing.path("calc").isNumber()) gone.add(existing.get("calc").asLong());
            ws.deletedOnServer(gone);
            Notify.success(text("plugin.group.deleted", "Die Gruppe wurde gelöscht.", "The group was deleted."));
            return true;
        } catch (Exception e) {
            error.setText(e.getMessage());
            return false;
        }
    }

    private void refreshTree(JsonNode answer) {
        try {
            List<Long> ids = new ArrayList<>();
            WebApi.collectIds(answer, ids, "id", "calc", "output", "outputClean");
            ws.refreshObjects(ids);
        } catch (Exception e) {
            logger.error("Could not load the group objects", e);
        }
    }
}
