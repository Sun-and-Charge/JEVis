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
package org.jevis.jeconfig.plugin.operation;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A control point ("Steuerung", tender point 14) as {@code GET /web/operation} lists it (docs/WRITE-BACK.md section 4):
 * limits, labels, rights and the latest setpoint. No JavaFX, so that it is tested on its own.
 */
public final class ControlPoint {

    public static final String NUMBER = "NUMBER";
    public static final String BOOLEAN = "BOOLEAN";

    public final long id;
    public final String name;
    public final String path;
    /** {@link #NUMBER} or {@link #BOOLEAN} */
    public final String valueType;
    public final String unit;
    public final Double min;
    public final Double max;
    /** allowed increment counted from {@link #min} (or 0); null or 0 = any */
    public final Double step;
    public final String labelOn;
    public final String labelOff;
    public final boolean enabled;
    public final boolean confirm;
    public final boolean canOperate;
    /** why the point cannot be operated now ({@code DISABLED}, {@code NOTIFIER_UNREACHABLE}) or null */
    public final String unavailable;
    /** the latest setpoint as text (the "Sollwert" row), null if none */
    public final String setpoint;
    /** the latest read back value as text, null if none or hidden */
    public final String actual;
    /** id of the open command (PENDING/CLAIMED), null if none */
    public final Long openCommand;

    private ControlPoint(JsonNode json) {
        this.id = json.path("id").asLong(-1);
        this.name = text(json, "name");
        this.path = text(json, "path");
        String type = text(json, "valueType");
        this.valueType = BOOLEAN.equalsIgnoreCase(type) ? BOOLEAN : NUMBER;
        this.unit = text(json, "unit");
        this.min = number(json, "min");
        this.max = number(json, "max");
        this.step = number(json, "step");
        String on = text(json.path("labels"), "on");
        String off = text(json.path("labels"), "off");
        this.labelOn = on != null ? on : "Ein";
        this.labelOff = off != null ? off : "Aus";
        this.enabled = json.path("enabled").asBoolean(true);
        this.confirm = json.path("confirm").asBoolean(true);
        this.canOperate = json.path("canOperate").asBoolean(false);
        this.unavailable = text(json, "unavailable");
        this.setpoint = text(json.path("setpoint"), "value");
        this.actual = text(json.path("actual"), "value");
        JsonNode open = json.get("openCommand");
        this.openCommand = open != null && open.hasNonNull("id") ? open.get("id").asLong() : null;
    }

    /** one entry of {@code points} of {@code GET /web/operation} */
    public static ControlPoint of(JsonNode json) {
        return json == null || json.isNull() || !json.hasNonNull("id") ? null : new ControlPoint(json);
    }

    /** the point with this id from the answer of {@code GET /web/operation}, null if the user cannot read it */
    public static ControlPoint find(JsonNode list, long id) {
        if (list == null) return null;
        for (JsonNode node : list.path("points")) {
            if (node.path("id").asLong(-1) == id) return of(node);
        }
        return null;
    }

    public boolean isBoolean() {
        return BOOLEAN.equals(valueType);
    }

    /** "path / name" for selection lists */
    public String label() {
        String n = name != null ? name : "#" + id;
        return path != null && !path.isEmpty() ? path + " / " + n : n;
    }

    /** the setpoint as number (booleans 1/0), null if none */
    public Double setpointNumber() {
        return ControlPointValues.toNumber(setpoint);
    }

    private static String text(JsonNode json, String field) {
        JsonNode node = json == null ? null : json.get(field);
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        String t = node.asText();
        return t == null || t.trim().isEmpty() ? null : t.trim();
    }

    private static Double number(JsonNode json, String field) {
        JsonNode node = json.get(field);
        if (node == null || node.isNull()) return null;
        if (node.isNumber()) return node.asDouble();
        return ControlPointValues.toNumber(node.asText());
    }

    @Override
    public String toString() {
        return "ControlPoint{" + id + " " + label() + ", " + valueType + "}";
    }
}
