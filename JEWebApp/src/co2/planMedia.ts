/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { Co2Source, Medium } from '../api/iso'
import { parseUserNumber } from '../edit/edit'

/*
 * The media of an action plan (attribute "Custom Medium", JSON list `[{id, name, co2, dataMedium?, …}]`) in the
 * object form (R17, docs/CO2-TARGETS.md 4): per medium the "Datenmedium" and the CO₂ factor. A factor from the site
 * table is shown read-only with its source; the plan's own `co2` stays as stored (fallback). Unknown keys are kept.
 */

export type StoredMedium = Record<string, unknown> & { id?: unknown; name?: unknown; co2?: unknown; dataMedium?: unknown }

/** The stored list, or null when the text is not a JSON list of objects (old `;` lists: the generic editor). */
export function parsePlanMedia(text: string): StoredMedium[] | null {
  const s = (text ?? '').trim()
  if (!s) return []
  if (!s.startsWith('[')) return null
  try {
    const parsed = JSON.parse(s) as unknown
    if (!Array.isArray(parsed) || parsed.some((m) => !m || typeof m !== 'object' || Array.isArray(m))) return null
    return parsed as StoredMedium[]
  } catch {
    return null
  }
}

/** The list as stored text (compact, like the Control Center). */
export function planMediaText(media: readonly StoredMedium[]): string {
  return JSON.stringify(media)
}

/** A copy with `dataMedium` set ('' removes the key: the name match applies). */
export function withDataMedium(media: readonly StoredMedium[], index: number, dataMedium: string): StoredMedium[] {
  return media.map((m, i) => {
    if (i !== index) return m
    const next: StoredMedium = { ...m }
    if (dataMedium) next.dataMedium = dataMedium
    else delete next.dataMedium
    return next
  })
}

/** A copy with the plan's own factor (kg/kWh) from the text; a problem key when the text is no number ≥ 0. */
export function withCo2(media: readonly StoredMedium[], index: number, text: string, locale: string): { media: StoredMedium[] } | { problem: string } {
  const n = parseUserNumber(text, locale)
  if (n === null || n < 0) return { problem: 'planMedia.problem.co2' }
  return { media: media.map((m, i) => (i === index ? { ...m, co2: n } : m)) }
}

/** The factor source of a plan medium from GET /web/actionplans (by id, else by name), null if unknown. */
export function sourceOf(stored: StoredMedium, served: readonly Medium[] | null | undefined): { co2: number | null; source: Co2Source } | null {
  if (!served) return null
  const id = typeof stored.id === 'string' ? stored.id : null
  const name = typeof stored.name === 'string' ? stored.name : null
  const m = served.find((x) => (id !== null && x.id === id) || (id === null && name !== null && x.name === name))
  if (!m || !m.co2Source) return null
  return { co2: m.co2, source: m.co2Source }
}
