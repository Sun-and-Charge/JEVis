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

import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import org.jevis.api.JEVisObject;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;

import java.util.ArrayList;
import java.util.List;

import static org.jevis.jeconfig.dialog.WebApi.text;

/**
 * R19 entries of the object tree context menu: "Nach Fläche umlegen …" on data rows and Calculation Directories,
 * "Umlage bearbeiten …" on an Allocation, "Objektgruppe anlegen …" on organisations, buildings and group directories,
 * "Objektgruppe bearbeiten …" on an Object Group. Only with a web service connection.
 */
public final class AllocationGroupMenu {

    private AllocationGroupMenu() {
    }

    public static List<MenuItem> treeItems(JEVisObject obj) {
        List<MenuItem> items = new ArrayList<>();
        if (obj == null || WebApi.ws(WebApi.ds(obj)) == null) return items;
        String c;
        try {
            c = obj.getJEVisClassName();
        } catch (Exception e) {
            return items;
        }
        if (AllocationDialog.isSource(obj)) {
            items.add(item(text("plugin.allocation.menu", "Nach Fläche umlegen …", "Allocate by area …"), Icon.UNIT, () -> AllocationDialog.create(obj)));
        } else if ("Calculation Directory".equals(c)) {
            items.add(item(text("plugin.allocation.menunew", "Umlage anlegen …", "New allocation …"), Icon.UNIT, () -> AllocationDialog.createIn(obj)));
        } else if (AllocationDialog.CLASS_ALLOCATION.equals(c)) {
            items.add(item(text("plugin.allocation.menuedit", "Umlage bearbeiten …", "Edit allocation …"), Icon.EDIT, () -> AllocationDialog.edit(obj)));
        }
        if (ObjectGroupDialog.canHold(obj)) {
            items.add(item(text("plugin.group.menu", "Objektgruppe anlegen …", "New object group …"), Icon.SUM, () -> ObjectGroupDialog.create(obj)));
        } else if (ObjectGroupDialog.CLASS_GROUP.equals(c)) {
            items.add(item(text("plugin.group.menuedit", "Objektgruppe bearbeiten …", "Edit object group …"), Icon.EDIT, () -> ObjectGroupDialog.edit(obj)));
        }
        /* R07 merged series of a meter */
        if (SeriesMergeDialog.canHold(obj)) {
            items.add(item(text("plugin.merge.menu", "Zusammengeführte Reihe anlegen …", "New merged series …"), Icon.SUM, () -> SeriesMergeDialog.create(obj)));
        } else if (SeriesMergeDialog.CLASS_MERGE.equals(c)) {
            items.add(item(text("plugin.merge.menuedit", "Zusammengeführte Reihe bearbeiten …", "Edit merged series …"), Icon.EDIT, () -> SeriesMergeDialog.edit(obj)));
        }
        if (!items.isEmpty()) items.add(0, new SeparatorMenuItem());
        return items;
    }

    private static MenuItem item(String label, String icon, Runnable action) {
        MenuItem item = new MenuItem(label, JEConfig.getSVGImage(icon, 20, 20));
        item.setOnAction(e -> action.run());
        return item;
    }
}
