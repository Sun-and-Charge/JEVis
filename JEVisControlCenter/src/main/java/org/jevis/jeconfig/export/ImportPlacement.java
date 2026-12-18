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
package org.jevis.jeconfig.export;

/**
 * Where an archive object goes when it is imported below a parent. The archive may come from another JEVis version
 * whose class model differs: objects outside this server's model are still created (the server accepts them), so
 * whole subtrees are no longer lost; classes allowed only once per parent are merged into the existing object.
 */
public final class ImportPlacement {

    public enum Action {
        /** the object of an earlier run ("Fortsetzen") or the existing object of a class allowed once per parent */
        REUSE,
        CREATE,
        /** created although this server's class model does not list the class below the parent's class */
        CREATE_OUTSIDE_MODEL,
        /** the class does not exist on this server: the object and its subtree are skipped */
        SKIP_NO_CLASS
    }

    private ImportPlacement() {
    }

    /**
     * @param classExists        the class exists on this server
     * @param resumeMatch        "Fortsetzen" found the object of the earlier run (same name and class)
     * @param validChild         the class model allows the class below the parent's class
     * @param unique             the class is allowed only once per parent
     * @param freeSameClassChild the parent already has an object of the class that no other archive object took
     * @param anySameClassChild  the parent already has an object of the class
     */
    public static Action decide(boolean classExists, boolean resumeMatch, boolean validChild, boolean unique,
                                boolean freeSameClassChild, boolean anySameClassChild) {
        if (!classExists) return Action.SKIP_NO_CLASS;
        if (resumeMatch) return Action.REUSE;
        if (unique && freeSameClassChild) return Action.REUSE;
        if (!validChild || (unique && anySameClassChild)) return Action.CREATE_OUTSIDE_MODEL;
        return Action.CREATE;
    }
}
