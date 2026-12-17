/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { ValueMark } from '../api/analysis'
import { formatValue, localTimestamp } from './format'
import { markOf } from './marks'
import type { RowView } from './model'

/** Values of several rows on one common time line (union of all timestamps). */
export interface TimeTable {
  timestamps: number[]
  /** values[row][timestamp index]; null where the row has no sample */
  values: (number | string | null)[][]
  notes: (string | null)[][]
  /** R12: marks[row][timestamp index] of estimated / marked values */
  marks: (ValueMark | null)[][]
}

export function buildTimeTable(rows: Pick<RowView, 'samples'>[]): TimeTable {
  const set = new Set<number>()
  for (const row of rows) for (const s of row.samples) set.add(s[0])
  const timestamps = [...set].sort((a, b) => a - b)
  const index = new Map(timestamps.map((t, i) => [t, i]))
  const values = rows.map(() => new Array<number | string | null>(timestamps.length).fill(null))
  const notes = rows.map(() => new Array<string | null>(timestamps.length).fill(null))
  const marks = rows.map(() => new Array<ValueMark | null>(timestamps.length).fill(null))
  rows.forEach((row, r) => {
    for (const sample of row.samples) {
      const [t, v, note] = sample
      const i = index.get(t)!
      values[r][i] = v ?? null
      notes[r][i] = note ?? null
      marks[r][i] = markOf(sample)
    }
  })
  return { timestamps, values, notes, marks }
}

/** Separators of a CSV file for the locale: German Excel expects ";" and ",", English "," and ".". */
export function csvSeparators(locale: string): { field: string; decimal: string } {
  return locale.toLowerCase().startsWith('de') ? { field: ';', decimal: ',' } : { field: ',', decimal: '.' }
}

/** Quotes a field when needed; text starting with = + - @ is prefixed with ' so spreadsheets do not run it as formula. */
export function csvField(text: string, separator: string): string {
  let value = text
  if (/^[=+\-@\t\r]/.test(value) && !/^-?\d/.test(value)) value = "'" + value
  if (value.includes(separator) || /["\r\n]/.test(value)) value = '"' + value.replace(/"/g, '""') + '"'
  return value
}

/** Number without grouping or exponent, with the decimal separator of the CSV file. */
export function csvNumber(value: number, decimal: string): string {
  // full precision without exponent notation or grouping
  let text = Number.isInteger(value) ? String(value) : String(+value.toPrecision(15))
  if (/e/i.test(text)) text = value.toFixed(20).replace(/0+$/, '').replace(/\.$/, '')
  return decimal === '.' ? text : text.replace('.', decimal)
}

export const CSV_BOM = '﻿'

/**
 * CSV of the rows of a chart: first column the local time (2026-09-01 14:15:00), then one column per row
 * ("name [unit]"). UTF-8 with BOM and CRLF, so Excel opens it with the right encoding.
 */
export function buildCsv(rows: Pick<RowView, 'name' | 'unit' | 'samples'>[], locale: string, timeHeader: string): string {
  const { field, decimal } = csvSeparators(locale)
  const table = buildTimeTable(rows)
  const lines: string[] = []
  lines.push([timeHeader, ...rows.map((r) => (r.unit ? `${r.name} [${r.unit}]` : r.name))].map((h) => csvField(h, field)).join(field))
  table.timestamps.forEach((t, i) => {
    const cells = [localTimestamp(t)]
    for (const column of table.values) {
      const v = column[i]
      cells.push(v == null ? '' : typeof v === 'number' ? csvNumber(v, decimal) : csvField(v, field))
    }
    lines.push(cells.join(field))
  })
  return CSV_BOM + lines.join('\r\n') + '\r\n'
}

/** Formatted cell of a data table. */
export function tableCell(row: Pick<RowView, 'decimals'>, value: number | string | null, locale: string): string {
  return formatValue(value, locale, row.decimals)
}

/** File name part from a chart or analysis name (no characters that file systems reject). */
export function fileName(name: string): string {
  const cleaned = name.replace(/[\\/:*?"<>|\u0000-\u001f]+/g, '_').trim()
  return cleaned || 'chart'
}

/* ---------------------------------------------------------------- E3: table options of the Control Center */

/** The cell text matches a filter text: contained, case-insensitive; numbers also by their plain digits. */
export function cellMatches(value: number | string | null, shown: string, filter: string): boolean {
  const f = filter.trim().toLowerCase()
  if (!f) return true
  if (shown.toLowerCase().includes(f)) return true
  return typeof value === 'number' && String(value).toLowerCase().includes(f.replace(',', '.'))
}

/**
 * Indexes of the timestamps whose cells match the filter of their column (`filters[row]`, '' = no filter), as the
 * filter fields of the Control Center's table (`TableChartV`). `shown(row, index)` is the formatted cell.
 */
export function filterTimestamps(
  table: TimeTable,
  filters: string[],
  shown: (row: number, index: number) => string,
): number[] {
  const active = filters.map((f, r) => [r, f] as const).filter(([, f]) => f && f.trim())
  const result: number[] = []
  for (let i = 0; i < table.timestamps.length; i++) {
    if (active.every(([r, f]) => cellMatches(table.values[r]?.[i] ?? null, shown(r, i), f))) result.push(i)
  }
  return result
}

/**
 * Total of a row over the shown timestamps ("Reihensummen" of the Control Center): the sum for quantities (rows
 * whose statistics have a sum), otherwise the average; null without numbers.
 */
export function rowTotalOf(row: Pick<RowView, 'stats'>, values: (number | string | null)[], indexes: number[]): number | null {
  let sum = 0
  let n = 0
  for (const i of indexes) {
    const v = values[i]
    if (typeof v === 'number' && Number.isFinite(v)) {
      sum += v
      n++
    }
  }
  if (!n) return null
  return row.stats?.sum != null ? sum : sum / n
}

/** Sum over all rows at one timestamp ("Spaltensummen": the extra column "Summe"); null without numbers. */
export function timestampSum(table: TimeTable, index: number, skip?: (column: number) => boolean): number | null {
  let sum = 0
  let any = false
  for (const [c, column] of table.values.entries()) {
    /* calculated columns are left out: they come from rows of the same chart, so they would count twice */
    if (skip?.(c)) continue
    const v = column[index]
    if (typeof v === 'number' && Number.isFinite(v)) {
      sum += v
      any = true
    }
  }
  return any ? sum : null
}

const hex = (c: string): [number, number, number] | null => {
  const m = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})/i.exec(c)
  return m ? [parseInt(m[1], 16), parseInt(m[2], 16), parseInt(m[3], 16)] : null
}

/** Colour at position t (0..1) of a gradient. */
export function gradientColor(stops: string[], t: number): string {
  const colors = stops.map(hex).filter((c): c is [number, number, number] => !!c)
  if (!colors.length) return '#ffffff'
  if (colors.length === 1) return stops[0]
  const x = Math.min(1, Math.max(0, Number.isFinite(t) ? t : 0.5)) * (colors.length - 1)
  const i = Math.min(colors.length - 2, Math.floor(x))
  const f = x - i
  const mix = colors[i].map((a, k) => Math.round(a + (colors[i + 1][k] - a) * f))
  return '#' + mix.map((v) => v.toString(16).padStart(2, '0')).join('')
}

/** Black or white text, whichever reads better on the background. */
export function textOn(background: string): string {
  const c = hex(background)
  if (!c) return 'inherit'
  const [r, g, b] = c.map((v) => {
    const s = v / 255
    return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4
  })
  return 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.35 ? '#1a2a45' : '#ffffff'
}

/**
 * Background colours of the value cells ("Farbliche Einfärbung der Werte"): the position of the value between the
 * smallest and the largest shown value on the colour mapping of the chart; all equal values get the middle.
 */
export function cellColors(table: TimeTable, indexes: number[], stops: string[]): (string | null)[][] {
  let min = Infinity
  let max = -Infinity
  for (const column of table.values) {
    for (const i of indexes) {
      const v = column[i]
      if (typeof v === 'number' && Number.isFinite(v)) {
        min = Math.min(min, v)
        max = Math.max(max, v)
      }
    }
  }
  const range = max - min
  const shown = new Set(indexes)
  return table.values.map((column) =>
    column.map((v, i) =>
      typeof v === 'number' && Number.isFinite(v) && shown.has(i) ? gradientColor(stops, range > 0 ? (v - min) / range : 0.5) : null,
    ),
  )
}
