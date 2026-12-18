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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jevis.jeconfig.export.ImportPlacement.Action;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

/** Import of archives from another class model: placement of objects and the grouped report. Neutral data. */
public class ImportPlacementTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void missingClassIsSkipped() {
        assertEquals(Action.SKIP_NO_CLASS, ImportPlacement.decide(false, false, false, false, false, false));
    }

    @Test
    public void resumeReusesTheObjectOfTheEarlierRun() {
        assertEquals(Action.REUSE, ImportPlacement.decide(true, true, false, true, false, true));
    }

    @Test
    public void classAllowedOncePerParentIsMergedIntoTheExistingObject() {
        /* e.g. "Monitored Object Directory" below an organisation that already has one */
        assertEquals(Action.REUSE, ImportPlacement.decide(true, false, true, true, true, true));
        /* the existing one was already taken by another archive object: created as a second one, with a warning */
        assertEquals(Action.CREATE_OUTSIDE_MODEL, ImportPlacement.decide(true, false, true, true, false, true));
        /* none there yet */
        assertEquals(Action.CREATE, ImportPlacement.decide(true, false, true, true, false, false));
    }

    @Test
    public void classOutsideTheModelIsCreatedAnyway() {
        /* e.g. "View Directory" below a building: the subtree is no longer lost */
        assertEquals(Action.CREATE_OUTSIDE_MODEL, ImportPlacement.decide(true, false, false, true, false, false));
        assertEquals(Action.CREATE_OUTSIDE_MODEL, ImportPlacement.decide(true, false, false, false, false, false));
        assertEquals(Action.CREATE, ImportPlacement.decide(true, false, true, false, false, false));
    }

    @Test
    public void groupsCountMessagesOfOneKindWithFewExamples() {
        ImportGroups groups = new ImportGroups();
        for (int i = 0; i < 500; i++) groups.add("INFO", "Ältere Zielverweise übersprungen", "Kanal " + (i % 7));
        groups.add("WARNUNG", "Klasse 'Ordner X' angelegt", "Ordner 1");
        groups.add("FEHLER", "Klasse 'Neu' fehlt", "Objekt A");
        groups.add("FEHLER", "Klasse 'Neu' fehlt", "Objekt A");
        List<String> lines = groups.lines();
        assertEquals(3, lines.size());
        assertEquals("FEHLER: Klasse 'Neu' fehlt – 2× (z. B. Objekt A)", lines.get(0));
        assertTrue(lines.get(1).startsWith("WARNUNG: "));
        assertEquals("INFO: Ältere Zielverweise übersprungen – 500× (z. B. Kanal 0; Kanal 1; Kanal 2)", lines.get(2));
    }

    @Test
    public void skippedRelationshipsToTheSameMissingObjectGiveOneLine() {
        ImportGroups groups = new ImportGroups();
        for (long object = 1; object <= 1000; object++) {
            groups.add("WARNUNG", ImportGroups.unresolvedRelationship(100, List.of(900L)), object + " → 900");
        }
        for (int type = 101; type <= 105; type++) {
            groups.add("WARNUNG", ImportGroups.unresolvedRelationship(type, List.of(800L, 900L)), "800 → 900");
        }
        groups.add("INFO", "Beziehungen nicht importierter Objekte übersprungen", "5 → 1");
        List<String> lines = groups.lines();
        assertEquals(3, lines.size());
        assertEquals("WARNUNG: Eigentümer-Beziehung (Zugriffsrecht) zu Objekt 900 übersprungen (weder im Archiv noch auf "
                + "diesem Server); Zugriff bitte neu einrichten – 1000× (z. B. 1 → 900; 2 → 900; 3 → 900)", lines.get(0));
        assertEquals("WARNUNG: Gruppenmitgliedschaft (Lesen/Schreiben/Ausführen/Anlegen/Löschen) zu Objekt 800 und 900 "
                + "übersprungen (weder im Archiv noch auf diesem Server); Zugriff bitte neu einrichten – 5× (z. B. 800 → 900)", lines.get(1));
        assertEquals("INFO: Beziehungen nicht importierter Objekte übersprungen – 1× (z. B. 5 → 1)", lines.get(2));
        assertEquals("Beziehung (Typ 7) zu Objekt 3 übersprungen (weder im Archiv noch auf diesem Server)",
                ImportGroups.unresolvedRelationship(7, List.of(3L)));
    }

    @Test
    public void completeReportIsWrittenNextToTheArchive() throws Exception {
        java.io.File dir = temp.newFolder("archiv");
        org.joda.time.DateTime now = new org.joda.time.DateTime(2026, 12, 18, 17, 5, 9);
        Path file = TreeExporter.writeReportFile(dir, "Export Gebäude.jex", "Import", "Zeile 1\nZeile 2", now);
        assertEquals(dir.toPath().resolve("Export_Gebäude_Import-Bericht_20261218-170509.txt"), file);
        assertEquals("Zeile 1\nZeile 2", new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8));

        java.io.File missing = new java.io.File(dir, "gibt-es-nicht");
        Path fallback = TreeExporter.writeReportFile(missing, "a.jex", "Import", "x", now);
        assertNotNull(fallback);
        assertEquals(new java.io.File(System.getProperty("java.io.tmpdir")).toPath().resolve("a_Import-Bericht_20261218-170509.txt"), fallback);
        Files.delete(fallback);
    }

    @Test
    public void countsArchiveObjectsBelowAFolder() throws Exception {
        Path root = temp.getRoot().toPath();
        Files.createDirectories(root.resolve("35/40"));
        Files.write(root.resolve("35/o_40.json"), new byte[0]);
        Files.write(root.resolve("35/40/o_41.json"), new byte[0]);
        Files.write(root.resolve("35/40/a_41_Value.json"), new byte[0]);
        assertEquals(2, TreeExporter.countArchiveObjects(root.resolve("35")));
        assertEquals(0, TreeExporter.countArchiveObjects(root.resolve("99")));
    }

    @Test
    public void latestTimestampOfATargetHistory() throws Exception {
        String json = "[{\"t\":\"2016-07-18T15:57:13.000+02:00\",\"v\":\"2414\"},{\"t\":\"2023-03-27T17:40:53.000+02:00\",\"v\":\"21534\"},"
                + "{\"t\":\"kaputt\",\"v\":\"1\"}]";
        long latest = TreeExporter.latestTimestamp(new ObjectMapper().readTree(json));
        assertEquals(org.joda.time.DateTime.parse("2023-03-27T17:40:53.000+02:00").getMillis(), latest);
    }
}
