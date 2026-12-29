/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { ExportPartInfo, ExportPresetInfo } from '../../src/api/exports'

/* Tender point 16: parts and presets as GET /web/exports/parts sends them (neutral placeholder texts). */

export const PARTS: ExportPartInfo[] = [
  { id: 'values-raw', name: 'Rohwerte', description: 'Werte der Rohdatenreihen.', needsManager: false, period: true, aggregation: false },
  { id: 'values-clean', name: 'Bereinigte Werte', description: 'Werte der bereinigten Reihen.', needsManager: false, period: true, aggregation: true },
  { id: 'metadata', name: 'Stammdaten und Struktur', description: 'Alle Objekte mit Pfad.', needsManager: false, period: false, aggregation: false },
  { id: 'user-log', name: 'Benutzerprotokoll', description: 'Einträge des Benutzerprotokolls.', needsManager: true, period: true, aggregation: false },
  { id: 'jex', name: 'JEVis-Archiv (.jex)', description: 'Der ganze Teilbaum zum Wiedereinlesen.', needsManager: true, period: false, aggregation: false },
]

export const PRESETS: ExportPresetInfo[] = [
  { id: 'handover', name: 'Übergabepaket', description: 'Alle Inhalte.', parts: PARTS.map((p) => p.id), needsManager: true },
  { id: 'data', name: 'Daten', description: 'Werte und Stammdaten.', parts: ['values-raw', 'values-clean', 'metadata'], needsManager: false },
]
