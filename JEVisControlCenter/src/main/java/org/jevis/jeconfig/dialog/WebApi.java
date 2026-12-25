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
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.commons.co2.EmissionFactors;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.application.navigation.PluginSidebar;

import java.text.NumberFormat;
import java.util.*;

/**
 * Small helpers for Control Center dialogs that work through the {@code /web/...} endpoints of the web service (R19:
 * allocations, object groups, measure savings): texts, language, error messages, the site of an object, numbers.
 */
public final class WebApi {

    private WebApi() {
    }

    public static String text(String key, String german, String english) {
        return PluginSidebar.text(key, german, english);
    }

    public static String lang() {
        return I18n.getInstance().getLocale().getLanguage();
    }

    /** the data source of the object, null if it cannot be read */
    public static JEVisDataSource ds(JEVisObject object) {
        try {
            return object != null ? object.getDataSource() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** the web service data source, null for other data sources */
    public static JEVisDataSourceWS ws(JEVisDataSource ds) {
        return ds instanceof JEVisDataSourceWS ? (JEVisDataSourceWS) ds : null;
    }

    /** the messages of an error answer ({@code {messages, code?}} or {@code {message}}) */
    public static String errorText(JEVisDataSourceWS.JsonAnswer answer) {
        StringBuilder text = new StringBuilder();
        answer.body.path("messages").forEach(m -> text.append(text.length() > 0 ? "\n" : "").append(m.asText()));
        if (text.length() == 0 && answer.body.hasNonNull("message")) text.append(answer.body.get("message").asText());
        if (answer.code == 403 && text.length() == 0) return text("web.dialog.forbidden", "Keine Berechtigung.", "No permission.");
        if (answer.code == 409 && text.length() == 0) {
            return text("web.dialog.conflict", "Inzwischen von jemand anderem geändert. Bitte neu öffnen.", "Changed by someone else meanwhile. Please open it again.");
        }
        return text.length() > 0 ? text.toString() : "HTTP " + answer.code;
    }

    /** the {@code message} texts of a list of {@code {code, message}} notes, one per line */
    public static String messages(JsonNode notes) {
        StringJoiner joiner = new StringJoiner("\n");
        if (notes != null) notes.forEach(n -> joiner.add(n.hasNonNull("message") ? n.get("message").asText() : n.asText()));
        return joiner.toString();
    }

    /** the organisation or building above the object (or the object itself), null if none */
    public static JEVisObject site(JEVisObject object) {
        Set<Long> seen = new HashSet<>();
        JEVisObject current = object;
        try {
            while (current != null && seen.add(current.getID())) {
                if (EmissionFactors.SITE_CLASSES.contains(current.getJEVisClassName())) return current;
                List<JEVisObject> parents = current.getParents();
                current = parents == null || parents.isEmpty() ? null : parents.get(0);
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    /** the number with the given fraction digits in the user's locale, "–" for null */
    public static String number(JsonNode value, int digits) {
        if (value == null || value.isNull() || !value.isNumber()) return "–";
        NumberFormat format = NumberFormat.getNumberInstance(I18n.getInstance().getLocale());
        format.setMinimumFractionDigits(digits);
        format.setMaximumFractionDigits(digits);
        return format.format(value.asDouble());
    }

    /**
     * a number typed by the user, null if empty or invalid: "12,5" and "12.5" are 12.5; with both separators
     * ("1.200,5" or "1,200.5") the user's locale decides
     */
    public static Double parse(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String t = text.trim().replace(" ", "").replace("\u00a0", "");
        try {
            if (t.contains(",") && t.contains(".")) {
                java.text.ParsePosition position = new java.text.ParsePosition(0);
                Number n = NumberFormat.getNumberInstance(I18n.getInstance().getLocale()).parse(t, position);
                return n != null && position.getIndex() == t.length() ? n.doubleValue() : null;
            }
            return Double.parseDouble(t.replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** the ids of the given fields of an answer and of its arrays' objects (e.g. targets[].output) */
    public static void collectIds(JsonNode node, Collection<Long> ids, String... fields) {
        if (node == null || node.isNull()) return;
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value == null || value.isNull()) continue;
            if (value.isNumber()) ids.add(value.asLong());
            else if (value.isObject() && value.path("id").isNumber()) ids.add(value.get("id").asLong());
        }
    }

    /** a medium name of {@link org.jevis.commons.object.DataMedium} for lists */
    public static String mediumText(String medium) {
        if (medium == null) return "";
        switch (medium) {
            case "ELECTRICITY":
                return text("web.medium.electricity", "Strom", "Electricity");
            case "HEAT":
                return text("web.medium.heat", "Wärme", "Heat");
            case "COLD":
                return text("web.medium.cold", "Kälte", "Cooling");
            case "GAS":
                return text("web.medium.gas", "Gas", "Gas");
            case "WATER":
                return text("web.medium.water", "Wasser", "Water");
            case "STEAM":
                return text("web.medium.steam", "Dampf", "Steam");
            case "COMPRESSED_AIR":
                return text("web.medium.compressedair", "Druckluft", "Compressed air");
            case "AIR":
                return text("web.medium.air", "Luft", "Air");
            case "NITROGEN":
                return text("web.medium.nitrogen", "Stickstoff", "Nitrogen");
            case "OIL":
                return text("web.medium.oil", "Heizöl", "Heating oil");
            case "OTHER":
                return text("web.medium.other", "Sonstiges", "Other");
            default:
                return medium;
        }
    }
}
