/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.export;

import java.util.*;

/**
 * The selectable parts of an export (tender point 16, docs/EXPORT-HANDOVER.md), each with a German and English name
 * and description that the web page shows unchanged.
 */
public enum ExportPart {

    VALUES_RAW("values-raw", false, true, false,
            "Rohwerte", "Raw values",
            "Gespeicherte Werte der Rohdatenreihen (Daten, Textdaten, Basisdaten), die keine Ausgabe einer Berechnung sind, im gewählten Zeitraum, je Wert eine Zeile mit Pfad, Einheit und Notiz.",
            "Stored values of the raw data rows (Data, String Data, Base Data) that are not the output of a calculation, within the period, one line per value with path, unit and note.",
            "values/raw.csv"),
    VALUES_CLEAN("values-clean", false, true, true,
            "Bereinigte Werte", "Clean values",
            "Werte der bereinigten Datenreihen (Clean Data, Prognosen) im Zeitraum, wahlweise verdichtet (Viertelstunde bis Jahr; Mengen summiert, sonst Mittelwert).",
            "Values of the clean data rows (Clean Data, forecasts) within the period, optionally aggregated (quarter hour to year; quantities summed, else averaged).",
            "values/clean.csv"),
    VALUES_CALCULATED("values-calculated", false, true, true,
            "Berechnete Werte", "Calculated values",
            "Werte der Rechenreihen (Math Data) und der Ausgabereihen von Berechnungen im Zeitraum, wahlweise verdichtet.",
            "Values of the math data rows and of the output rows of calculations within the period, optionally aggregated.",
            "values/calculated.csv"),
    READINGS("readings", false, true, false,
            "Zählerstände", "Meter readings",
            "Abgelesene bzw. ausgelesene Zählerstände aller Register der Messgeräte im Zeitraum, mit Zähler, Gerätenummer, Registercode und Zielreihe.",
            "Readings of every register of the measurement instruments within the period, with meter, device number, register code and target row.",
            "readings/readings.csv"),
    METADATA("metadata", false, false, false,
            "Stammdaten und Struktur", "Metadata and structure",
            "Alle Objekte mit Id, übergeordnetem Objekt, lesbarem Pfad, Klasse und Übersetzungen; Attribute mit Einheit, Periode und letztem Wert; Zähler mit Registern und Zielreihen; der Baum als JSON.",
            "All objects with id, parent, readable path, class and local names; attributes with unit, period and latest value; meters with registers and target rows; the tree as JSON.",
            "metadata/objects.csv, metadata/attributes.csv, metadata/meters.csv, metadata/tree.json"),
    NOTES("notes", false, true, false,
            "Notizen", "Notes",
            "Notizen zu Datenreihen (Zeitpunkt, Text, Schlagwort, Verfasser) im Zeitraum.",
            "Notes on data rows (time, text, tag, author) within the period.",
            "notes/notes.csv"),
    ALARMS("alarms", false, true, false,
            "Alarme", "Alarms",
            "Alarmprotokoll aller Alarmkonfigurationen im Zeitraum (eine Zeile je Alarm mit Ist-, Soll-Wert und Quittierstatus) und der vollständige Verlauf der Quittierungen.",
            "Alarm log of every alarm configuration within the period (one line per alarm with actual and limit value and acknowledgement state) and the complete acknowledgement history.",
            "alarms/alarms.csv, alarms/acknowledgements.csv"),
    CORRECTIONS("corrections", false, true, false,
            "Korrekturen", "Corrections",
            "Nachvollziehbare Korrekturen der Rohwerte (alter und neuer Wert, wer, wann, Begründung), Änderungen im Zeitraum.",
            "Traceable corrections of raw values (old and new value, who, when, reason), changes within the period.",
            "corrections/corrections.csv"),
    USER_LOG("user-log", true, true, false,
            "Benutzerprotokoll", "User log",
            "Protokollierte Benutzeraktionen zu Objekten des Bereichs oder von Benutzern des Bereichs im Zeitraum (nur Standortverwalter und Systemadministratoren).",
            "Logged user actions on objects of the scope or by users of the scope within the period (site managers and Sys Admins only).",
            "user-log/user-log.csv"),
    OPERATIONS("operations", true, true, false,
            "Steuerungsprotokoll", "Operation log",
            "Befehle an Geräte über die Steuerungen des Bereichs im Zeitraum (wer, wann, welcher Wert, alter und rückgemeldeter Wert, Status, Meldung; nur Standortverwalter und Systemadministratoren).",
            "Commands to devices through the control points of the scope within the period (who, when, which value, old and read-back value, status, message; site managers and Sys Admins only).",
            "operations/commands.csv"),
    REPORTS("reports", false, true, false,
            "Berichtsdateien", "Report files",
            "Alle erzeugten Berichtsdateien (Excel, PDF, Word, auch auf Anforderung erzeugte) im Zeitraum als Dateien mit Verzeichnis.",
            "All generated report files (Excel, PDF, Word, also on-demand outputs) within the period as files with an index.",
            "reports/index.csv, reports/files/…"),
    CONFIGURATION("configuration", false, false, false,
            "Konfiguration", "Configuration",
            "Berechnungen mit Formel und Eingangspfaden, Einstellungen der Datenbereinigung, Datenquellen und Kanäle (ohne Passwörter), Alarm- und Berichtskonfigurationen als JSON; für Verwalter auch Benutzer, Gruppen und Rechte des Bereichs (ohne Passwörter und API-Schlüssel).",
            "Calculations with formula and input paths, clean data settings, data sources and channels (without passwords), alarm and report configurations as JSON; for managers also users, groups and rights of the scope (without passwords and API keys).",
            "configuration/*.json"),
    JEX("jex", true, false, false,
            "JEVis-Archiv (.jex)", "JEVis archive (.jex)",
            "Der vollständige Teilbaum mit allen Attributen, Werten, Dateien und Beziehungen im Archivformat des Control Centers zum Wiedereinlesen in JEVis (ohne Passwörter).",
            "The complete subtree with all attributes, values, files and relationships in the Control Center archive format for re-import into JEVis (without passwords).",
            "jex/<name>.jex");

    private final String id;
    private final boolean needsManager;
    private final boolean period;
    private final boolean aggregation;
    private final String nameDe, nameEn, descriptionDe, descriptionEn;
    private final String files;

    ExportPart(String id, boolean needsManager, boolean period, boolean aggregation, String nameDe, String nameEn,
               String descriptionDe, String descriptionEn, String files) {
        this.id = id;
        this.needsManager = needsManager;
        this.period = period;
        this.aggregation = aggregation;
        this.nameDe = nameDe;
        this.nameEn = nameEn;
        this.descriptionDe = descriptionDe;
        this.descriptionEn = descriptionEn;
        this.files = files;
    }

    public String id() {
        return id;
    }

    /** only for site managers of the scope and Sys Admins */
    public boolean needsManager() {
        return needsManager;
    }

    /** the part uses the period of the request */
    public boolean usesPeriod() {
        return period;
    }

    /** the part can be aggregated */
    public boolean usesAggregation() {
        return aggregation;
    }

    public String name(String language) {
        return "de".equals(language) ? nameDe : nameEn;
    }

    public String description(String language) {
        return "de".equals(language) ? descriptionDe : descriptionEn;
    }

    public String files() {
        return files;
    }

    /** @return the part with the id, null if unknown */
    public static ExportPart of(String id) {
        if (id == null) return null;
        for (ExportPart part : values()) if (part.id.equalsIgnoreCase(id.trim())) return part;
        return null;
    }

    /** @return the parts of the list that need a manager */
    public static List<ExportPart> managerParts(Collection<ExportPart> parts) {
        List<ExportPart> result = new ArrayList<>();
        for (ExportPart part : parts) if (part.needsManager) result.add(part);
        return result;
    }

    // ---------------------------------------------------------------- presets

    /** a named selection of parts */
    public enum Preset {
        HANDOVER("handover", "Übergabepaket", "Handover package",
                "Alles zur Übergabe bei Vertragsende: alle Teile einschließlich Benutzerprotokoll und JEVis-Archiv.",
                "Everything for the handover at contract end: all parts including the user log and the JEVis archive.",
                EnumSet.allOf(ExportPart.class)),
        DATA("data", "Messdaten", "Measured data",
                "Roh-, bereinigte und berechnete Werte, Zählerstände und die Stammdaten dazu.",
                "Raw, clean and calculated values, meter readings and the metadata for them.",
                EnumSet.of(VALUES_RAW, VALUES_CLEAN, VALUES_CALCULATED, READINGS, METADATA)),
        DOCUMENTATION("documentation", "Dokumentation", "Documentation",
                "Stammdaten, Notizen, Alarme, Korrekturen, Berichtsdateien und Konfiguration.",
                "Metadata, notes, alarms, corrections, report files and configuration.",
                EnumSet.of(METADATA, NOTES, ALARMS, CORRECTIONS, REPORTS, CONFIGURATION));

        private final String id;
        private final String nameDe, nameEn, descriptionDe, descriptionEn;
        private final Set<ExportPart> parts;

        Preset(String id, String nameDe, String nameEn, String descriptionDe, String descriptionEn, Set<ExportPart> parts) {
            this.id = id;
            this.nameDe = nameDe;
            this.nameEn = nameEn;
            this.descriptionDe = descriptionDe;
            this.descriptionEn = descriptionEn;
            this.parts = Collections.unmodifiableSet(parts);
        }

        public String id() {
            return id;
        }

        public String name(String language) {
            return "de".equals(language) ? nameDe : nameEn;
        }

        public String description(String language) {
            return "de".equals(language) ? descriptionDe : descriptionEn;
        }

        public Set<ExportPart> parts() {
            return parts;
        }

        public boolean needsManager() {
            return !managerParts(parts).isEmpty();
        }

        public static Preset of(String id) {
            if (id == null) return null;
            for (Preset preset : values()) if (preset.id.equalsIgnoreCase(id.trim())) return preset;
            return null;
        }
    }

    /**
     * Parses a list of part ids or one preset id (schedules store "handover" or "values-raw,metadata").
     *
     * @return the parts in enum order
     * @throws IllegalArgumentException for unknown ids or an empty list
     */
    public static Set<ExportPart> parse(Collection<String> ids) {
        EnumSet<ExportPart> result = EnumSet.noneOf(ExportPart.class);
        if (ids != null) {
            for (String id : ids) {
                if (id == null || id.trim().isEmpty()) continue;
                Preset preset = Preset.of(id);
                if (preset != null) {
                    result.addAll(preset.parts());
                    continue;
                }
                ExportPart part = of(id);
                if (part == null) throw new IllegalArgumentException("Unknown export part: " + id);
                result.add(part);
            }
        }
        if (result.isEmpty()) throw new IllegalArgumentException("No export part selected");
        return result;
    }

    /** @see #parse(Collection) */
    public static Set<ExportPart> parse(String commaList) {
        return parse(commaList == null ? Collections.emptyList() : Arrays.asList(commaList.split("[,;\\s]+")));
    }

    /** @return the ids as comma list (schedules) */
    public static String join(Collection<ExportPart> parts) {
        StringJoiner joiner = new StringJoiner(",");
        for (ExportPart part : parts) joiner.add(part.id);
        return joiner.toString();
    }
}
