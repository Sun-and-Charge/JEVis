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

/**
 * An entry a module should open, given to {@code Plugin.openObject}: the object id of the entry and, for the
 * action plan and the nonconformities, the plan it belongs to (e.g. from the tasks widget of a dashboard).
 */
public final class OpenEntry {
    private final Long planId;
    private final long id;

    public OpenEntry(Long planId, long id) {
        this.planId = planId;
        this.id = id;
    }

    public Long getPlanId() {
        return planId;
    }

    public long getId() {
        return id;
    }

    @Override
    public String toString() {
        return "OpenEntry{plan=" + planId + ", id=" + id + "}";
    }
}
