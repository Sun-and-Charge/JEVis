/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { RowFault, WidgetData } from '../api/dashboard'
import type { WidgetKind } from './widgets'

/*
 * Tender point 06: faults of the rows of a widget (open alarm, overdue data, value outside the limits), shown as a
 * badge in the widget corner and listed in the history popup. Worst first: alarm, overdue, limits.
 */

export const FAULT_ORDER = ['ALARM', 'OVERDUE', 'LIMITS'] as const

/** Badge colours: alarm red, overdue orange, limits yellow. */
export const FAULT_COLORS: Readonly<Record<string, string>> = { ALARM: '#c62828', OVERDUE: '#ef6c00', LIMITS: '#f9a825' }

/** Widget kinds whose rows can have faults (value widgets). */
export const FAULT_KINDS: readonly WidgetKind[] = ['value', 'gauge', 'linearGauge', 'battery', 'shape', 'ranking', 'table', 'pie', 'string']

const rank = (kind: string) => {
  const i = (FAULT_ORDER as readonly string[]).indexOf(kind)
  return i < 0 ? FAULT_ORDER.length : i
}

/** A fault of a row with the row it belongs to. */
export interface WidgetFault extends RowFault {
  /** key of the row */
  row: string
}

/** All faults of the rows of a widget, worst first (then oldest first); duplicates of one row and kind once. */
export function widgetFaults(data: WidgetData | null | undefined): WidgetFault[] {
  const seen = new Set<string>()
  const out: WidgetFault[] = []
  for (const row of data?.rows ?? []) {
    for (const f of row.faults ?? []) {
      if (!f || typeof f.kind !== 'string') continue
      const id = row.key + '|' + f.kind
      if (seen.has(id)) continue
      seen.add(id)
      out.push({ ...f, row: row.key })
    }
  }
  return out.sort((a, b) => rank(a.kind) - rank(b.kind) || String(a.since ?? '').localeCompare(String(b.since ?? '')))
}

/** The worst fault kind of a widget, null if it has none. */
export function worstFault(faults: readonly RowFault[]): string | null {
  return faults.length ? [...faults].sort((a, b) => rank(a.kind) - rank(b.kind))[0].kind : null
}

export function faultColor(kind: string | null | undefined): string | null {
  return kind ? FAULT_COLORS[kind] ?? FAULT_COLORS.LIMITS : null
}

/** Faults of one row by key. */
export function rowFaults(data: WidgetData | null | undefined, key: string): RowFault[] {
  return widgetFaults(data).filter((f) => f.row === key)
}
