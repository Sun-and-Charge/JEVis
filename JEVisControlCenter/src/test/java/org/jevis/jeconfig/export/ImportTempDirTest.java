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

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class ImportTempDirTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void closeDeletesTheUnpackedArchive() throws Exception {
        Path root = temp.getRoot().toPath();
        ImportTempDir dir = ImportTempDir.create(root);
        Files.createDirectories(dir.dir.resolve("a/b"));
        Files.write(dir.dir.resolve("a/b/samples.json"), new byte[1000]);
        assertTrue(Files.exists(dir.dir));
        dir.close();
        assertFalse(Files.exists(dir.dir));
    }

    @Test
    public void leftoversAreRemovedButNotARunningImport() throws Exception {
        Path root = temp.getRoot().toPath();
        /* left by a killed import: lock file present but not held */
        Path killed = Files.createDirectory(root.resolve(ImportTempDir.PREFIX + "1"));
        Files.write(killed.resolve(ImportTempDir.LOCK_FILE), new byte[0]);
        Files.write(killed.resolve("object.json"), new byte[500]);
        /* other folders in the temp directory stay */
        Path other = Files.createDirectory(root.resolve("import123"));

        try (ImportTempDir running = ImportTempDir.create(root)) {
            assertFalse(Files.exists(killed));
            assertTrue(Files.exists(other));
            /* the lock of the running import keeps it */
            ImportTempDir.cleanLeftovers(root);
            assertTrue(Files.exists(running.dir));
        }
    }
}
