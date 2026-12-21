/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/*
 * R11 traceable corrections (docs/CORRECTIONS.md "Reading the history"): the changes of the values of one row and
 * the overview of all rows below a site with its CSV/XLSX export.
 */

export type CorrectionKind = 'UPDATE' | 'DELETE'

/** One recorded change of a sample (old → new value, who, when, why). */
export interface Correction {
  id: number
  /** the sample's time stamp, ISO 8601 with offset */
  timestamp: string
  kind: CorrectionKind | string
  /** formatted like the row history (decimals of the row) */
  oldValue: string | number | null
  oldNote?: string | null
  /** null for DELETE */
  newValue: string | number | null
  newNote?: string | null
  /** ISO 8601 with offset */
  changedAt: string
  user: string | null
  reason: string | null
  /** web:entry, web:review, web:import, web:admin, web:delete, web:invoice, cc, app, api */
  source: string
  oldRaw?: string | null
  newRaw?: string | null
}

/** Answer of GET /web/rows/{id}/corrections. */
export interface RowCorrections {
  rowId: number
  name: string
  unit: string | null
  corrections: Correction[]
}

/** An entry of the overview: a change with its row. */
export interface CorrectionEntry extends Correction {
  rowId: number
  rowName: string
  /** names from the site down to the row ("Musterwerk › Halle 1 › Strom") */
  path: string | null
  unit: string | null
}

/** Answer of GET /web/corrections. */
export interface CorrectionList {
  corrections: CorrectionEntry[]
  total: number
  /** names of the users with changes (choices of the user filter) */
  users?: string[]
}

type GetClient = Pick<HttpClient, 'get'>

/** The changes of one row, newest change first; `from`/`until` limit the time stamps of the samples. */
export function loadRowCorrections(http: GetClient, rowId: number, range: { from?: string | null; until?: string | null } = {}, lang?: string): Promise<RowCorrections> {
  const p = new URLSearchParams()
  if (range.from) p.set('from', range.from)
  if (range.until) p.set('until', range.until)
  if (lang) p.set('lang', lang)
  const q = p.toString()
  return http.get<RowCorrections>(`/web/rows/${rowId}/corrections${q ? '?' + q : ''}`)
}

/** The overview; `query` is the query string of {@link correctionsQuery} (without "?"). */
export function loadCorrections(http: GetClient, query: string): Promise<unknown> {
  return http.get<unknown>(`/web/corrections${query ? '?' + query : ''}`)
}

/** The export file (CSV or XLSX) with the Bearer token; `path` from {@link correctionsExportPath}. */
export function downloadCorrections(http: Pick<HttpClient, 'getBlob'>, path: string): Promise<Blob> {
  return http.getBlob(path)
}
