/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { Decimals } from './format'
import type { RowView } from './model'
import type { TimeTable } from './table'

/*
 * Item 04 C, client side: statistics with count and first / last value (also of a zoomed time range), the quick values
 * of a cell selection in a table ("Schnellwerte": sum, average, min, max, count, first, last, last − first) and the
 * copy text of a selection (tab-separated, numbers in the format of the language).
 */

/** Statistics of a row or calculated column, as shown in the statistics table. */
export interface ValueStats {
  min: number | null
  max: number | null
  avg: number | null
  /** only for rows that sum up (quantities) */
  sum: number | null
  count: number
  first: number | null
  firstTs: number | null
  last: number | null
  lastTs: number | null
}

const finite = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v)

/** Statistics of numeric values in time order; `sum` only when `withSum`. */
export function statsOf(values: readonly (readonly [number, number])[], withSum: boolean): ValueStats {
  let min = Infinity
  let max = -Infinity
  let sum = 0
  for (const [, v] of values) {
    min = Math.min(min, v)
    max = Math.max(max, v)
    sum += v
  }
  const n = values.length
  return {
    min: n ? min : null,
    max: n ? max : null,
    avg: n ? sum / n : null,
    sum: n && withSum ? sum : null,
    count: n,
    first: n ? values[0][1] : null,
    firstTs: n ? values[0][0] : null,
    last: n ? values[n - 1][1] : null,
    lastTs: n ? values[n - 1][0] : null,
  }
}

function numeric(row: Pick<RowView, 'samples'>, from = -Infinity, to = Infinity): [number, number][] {
  const out: [number, number][] = []
  for (const s of row.samples) if (finite(s[1]) && s[0] >= from && s[0] <= to) out.push([s[0], s[1]])
  return out.sort((a, b) => a[0] - b[0])
}

/**
 * Statistics of a row over the whole time frame: the server's values (min, max, avg, sum, count, first, last), what
 * an older server does not send is computed from the samples.
 */
export function rowStats(row: Pick<RowView, 'samples' | 'stats'>): ValueStats {
  const own = statsOf(numeric(row), row.stats?.sum != null)
  const s = row.stats
  if (!s) return own
  const pick = (server: number | null | undefined, local: number | null) => (finite(server) ? server : local)
  return {
    min: pick(s.min, own.min),
    max: pick(s.max, own.max),
    avg: pick(s.avg, own.avg),
    sum: finite(s.sum) ? s.sum : null,
    count: finite(s.count) ? s.count : own.count,
    first: pick(s.first, own.first),
    firstTs: pick(s.firstTs, own.firstTs),
    last: pick(s.last, own.last),
    lastTs: pick(s.lastTs, own.lastTs),
  }
}

/** Statistics of the samples of a row between `from` and `to` (inclusive; zoomed range of a chart). */
export function rangeStats(row: Pick<RowView, 'samples' | 'stats'>, from: number, to: number): ValueStats {
  return statsOf(numeric(row, from, to), row.stats?.sum != null)
}

/** last − first, or null. */
export const difference = (s: Pick<ValueStats, 'first' | 'last'>) => (s.first != null && s.last != null ? s.last - s.first : null)

/* ------------------------------------------------------------------ zoom of a chart */

interface ZoomState {
  start?: number
  end?: number
  startValue?: number | string | Date
  endValue?: number | string | Date
}

const toMs = (v: unknown): number | null => {
  if (typeof v === 'number' && Number.isFinite(v)) return v
  if (v instanceof Date) return v.getTime()
  if (typeof v === 'string') {
    const ms = Date.parse(v)
    return Number.isNaN(ms) ? null : ms
  }
  return null
}

/**
 * The zoomed time range of a chart from the dataZoom state of ECharts (values, else percent of the data extent);
 * null when the whole range is shown.
 */
export function zoomRange(state: ZoomState | null | undefined, extent: readonly [number, number] | null): { from: number; to: number } | null {
  if (!state || !extent) return null
  const [min, max] = extent
  const start = finite(state.start) ? state.start : 0
  const end = finite(state.end) ? state.end : 100
  let from = toMs(state.startValue)
  let to = toMs(state.endValue)
  if (from == null || to == null) {
    from = min + ((max - min) * start) / 100
    to = min + ((max - min) * end) / 100
  }
  if (from > to) [from, to] = [to, from]
  if (from <= min && to >= max) return null
  return { from: Math.max(from, min), to: Math.min(to, max) }
}

/**
 * The timestamps actually shown in a zoomed range: first and last sample time of the rows inside it (the slider ends
 * lie between two values, e.g. 10.05. 22:08 for monthly values); the range itself when it holds no sample.
 */
export function shownRange(rows: readonly Pick<RowView, 'samples'>[], range: { from: number; to: number }): { from: number; to: number } {
  let min = Infinity
  let max = -Infinity
  for (const row of rows) {
    for (const s of row.samples) {
      if (s[0] < range.from || s[0] > range.to) continue
      min = Math.min(min, s[0])
      max = Math.max(max, s[0])
    }
  }
  return min <= max ? { from: min, to: max } : range
}

/** Smallest and largest timestamp of the samples of the rows, or null. */
export function timeExtent(rows: readonly Pick<RowView, 'samples'>[]): [number, number] | null {
  let min = Infinity
  let max = -Infinity
  for (const row of rows) {
    for (const s of row.samples) {
      min = Math.min(min, s[0])
      max = Math.max(max, s[0])
    }
  }
  return Number.isFinite(min) ? [min, max] : null
}

/* ------------------------------------------------------------------ cell selection of a table */

/** A cell: index into the shown columns (`cols`) and into the shown timestamps (`times`). */
export interface CellPos {
  c: number
  t: number
}

/** A rectangular selection from the anchor (first click) to the focus (current cell). */
export interface CellSelection {
  anchor: CellPos
  focus: CellPos
}

export function selectionRect(sel: CellSelection): { c0: number; c1: number; t0: number; t1: number } {
  return {
    c0: Math.min(sel.anchor.c, sel.focus.c),
    c1: Math.max(sel.anchor.c, sel.focus.c),
    t0: Math.min(sel.anchor.t, sel.focus.t),
    t1: Math.max(sel.anchor.t, sel.focus.t),
  }
}

export function isSelected(sel: CellSelection | null, c: number, t: number): boolean {
  if (!sel) return false
  const r = selectionRect(sel)
  return c >= r.c0 && c <= r.c1 && t >= r.t0 && t <= r.t1
}

/** Values of the selected cells, in time order and within a time in column order. */
export function selectedValues(table: TimeTable, cols: readonly number[], times: readonly number[], sel: CellSelection): (number | string | null)[] {
  const r = selectionRect(sel)
  const out: (number | string | null)[] = []
  for (let t = r.t0; t <= r.t1 && t < times.length; t++) {
    for (let c = r.c0; c <= r.c1 && c < cols.length; c++) out.push(table.values[cols[c]]?.[times[t]] ?? null)
  }
  return out
}

/** Quick values of a selection: sum, average, min, max, count, first, last, last − first of the numeric cells. */
export interface QuickValues {
  cells: number
  count: number
  sum: number | null
  avg: number | null
  min: number | null
  max: number | null
  first: number | null
  last: number | null
  diff: number | null
}

export function quickValues(values: readonly (number | string | null)[]): QuickValues {
  const numbers = values.filter(finite)
  const s = statsOf(
    numbers.map((v, i) => [i, v] as const),
    true,
  )
  return { cells: values.length, count: s.count, sum: s.sum, avg: s.avg, min: s.min, max: s.max, first: s.first, last: s.last, diff: difference(s) }
}

const copyFormats = new Map<string, Intl.NumberFormat>()

/** A number for the clipboard: the decimals of the column, decimal separator of the language, no grouping. */
export function copyNumber(value: number, locale: string, decimals: Decimals): string {
  const key = `${locale}|${decimals.min}|${decimals.max}`
  let format = copyFormats.get(key)
  if (!format) {
    format = new Intl.NumberFormat(locale, { minimumFractionDigits: decimals.min, maximumFractionDigits: decimals.max, useGrouping: false })
    copyFormats.set(key, format)
  }
  return format.format(value)
}

/**
 * Tab-separated text of a selection as it is shown: vertical tables one line per timestamp, horizontal tables one line
 * per column. Texts lose tabs and line breaks; empty cells stay empty.
 */
export function copyText(
  table: TimeTable,
  cols: readonly number[],
  times: readonly number[],
  sel: CellSelection,
  vertical: boolean,
  locale: string,
  decimalsOf: (col: number) => Decimals,
): string {
  const r = selectionRect(sel)
  const cell = (c: number, t: number) => {
    const v = table.values[cols[c]]?.[times[t]] ?? null
    if (finite(v)) return copyNumber(v, locale, decimalsOf(cols[c]))
    return typeof v === 'string' ? v.replace(/[\t\r\n]+/g, ' ') : ''
  }
  const lines: string[] = []
  if (vertical) {
    for (let t = r.t0; t <= r.t1 && t < times.length; t++) {
      const cells: string[] = []
      for (let c = r.c0; c <= r.c1 && c < cols.length; c++) cells.push(cell(c, t))
      lines.push(cells.join('\t'))
    }
  } else {
    for (let c = r.c0; c <= r.c1 && c < cols.length; c++) {
      const cells: string[] = []
      for (let t = r.t0; t <= r.t1 && t < times.length; t++) cells.push(cell(c, t))
      lines.push(cells.join('\t'))
    }
  }
  return lines.join('\r\n')
}

/** The common unit of the selected columns, or '' when they differ. */
export function commonUnit(columns: readonly Pick<RowView, 'unit'>[]): string {
  const units = new Set(columns.map((c) => c.unit || ''))
  return units.size === 1 ? [...units][0] : ''
}
