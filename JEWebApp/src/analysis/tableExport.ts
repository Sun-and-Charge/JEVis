/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { buildXlsxBook, type SheetCell, type SheetData } from './fileExport'
import { localTimestamp } from './format'
import type { ChartView, RowView } from './model'
import { rowStats } from './quickValues'
import { buildTimeTable, CSV_BOM, csvField, csvNumber, csvSeparators, rowTotalOf, timestampSum } from './table'

/*
 * Export dialog of a chart (item 04 C): the values (always), optionally the calculated columns, the sums (sum per
 * timestamp as column "Summe", sum / average per column as last line), the statistics (min, max, avg, sum, count,
 * first, last per row) and the notes (one note column after each row). XLSX: sheet "Werte" and, with statistics,
 * sheet "Statistik"; CSV: the statistics as a block after an empty line.
 */

export interface ExportOptions {
  formulas: boolean
  sums: boolean
  statistics: boolean
  notes: boolean
}

export interface ExportTexts {
  time: string
  sum: string
  /** header of a note column, e.g. "Notiz Halle 1" */
  noteOf: (name: string) => string
  /** sheet names */
  values: string
  statistics: string
  stats: { name: string; min: string; max: string; avg: string; sum: string; count: string; first: string; last: string; unit: string }
}

export interface ExportContent {
  values: SheetData
  statistics: SheetData | null
}

const header = (row: Pick<RowView, 'name' | 'unit'>) => (row.unit ? `${row.name} [${row.unit}]` : row.name)

/** The columns exported: the readable rows, then (option) the calculated columns. */
export function exportColumns(chart: Pick<ChartView, 'rows' | 'formulas'>, options: Pick<ExportOptions, 'formulas'>): RowView[] {
  return [...chart.rows.filter((r) => r.readable), ...(options.formulas ? (chart.formulas ?? []) : [])]
}

/** The sheets of an export (shared by CSV and XLSX). */
export function exportContent(chart: Pick<ChartView, 'rows' | 'formulas'>, options: ExportOptions, texts: ExportTexts): ExportContent {
  const columns = exportColumns(chart, options)
  const table = buildTimeTable(columns)
  const head: string[] = [texts.time]
  columns.forEach((c) => {
    head.push(header(c))
    if (options.notes) head.push(texts.noteOf(c.name))
  })
  const sumUnit = columns.find((c) => c.unit)?.unit ?? ''
  if (options.sums) head.push(sumUnit ? `${texts.sum} [${sumUnit}]` : texts.sum)

  const lines: SheetCell[][] = table.timestamps.map((ts, i) => {
    const cells: SheetCell[] = [{ time: ts }]
    columns.forEach((_, c) => {
      cells.push(table.values[c][i] ?? null)
      if (options.notes) cells.push(table.notes[c][i] ?? null)
    })
    if (options.sums) cells.push(timestampSum(table, i, (c) => !!columns[c].formula))
    return cells
  })
  if (options.sums && table.timestamps.length) {
    const all = table.timestamps.map((_, i) => i)
    const totals = columns.map((c, i) => rowTotalOf(c, table.values[i], all))
    const cells: SheetCell[] = [texts.sum]
    totals.forEach((v) => {
      cells.push(v)
      if (options.notes) cells.push(null)
    })
    const numbers = totals.filter((v, c): v is number => v != null && !columns[c].formula)
    cells.push(numbers.length ? numbers.reduce((a, b) => a + b, 0) : null)
    lines.push(cells)
  }

  let statistics: SheetData | null = null
  if (options.statistics) {
    const s = texts.stats
    statistics = {
      name: texts.statistics,
      header: [s.name, s.min, s.max, s.avg, s.sum, s.count, s.first, s.last, s.unit],
      rows: columns.map((c) => {
        const st = rowStats(c)
        return [c.name, st.min, st.max, st.avg, st.sum, st.count, st.first, st.last, c.unit || null]
      }),
      firstWidth: 34,
    }
  }
  return { values: { name: texts.values, header: head, rows: lines }, statistics }
}

function csvLine(cells: readonly SheetCell[], field: string, decimal: string): string {
  return cells
    .map((v) => {
      if (v == null) return ''
      if (typeof v === 'number') return Number.isFinite(v) ? csvNumber(v, decimal) : ''
      if (typeof v === 'string') return csvField(v, field)
      return localTimestamp(v.time)
    })
    .join(field)
}

/** CSV of an export: UTF-8 with BOM and CRLF, separators of the language; statistics after an empty line. */
export function exportCsv(content: ExportContent, locale: string): string {
  const { field, decimal } = csvSeparators(locale)
  const lines = [content.values.header.map((h) => csvField(h, field)).join(field), ...content.values.rows.map((r) => csvLine(r, field, decimal))]
  if (content.statistics) {
    lines.push('')
    lines.push(content.statistics.header.map((h) => csvField(h, field)).join(field))
    for (const r of content.statistics.rows) lines.push(csvLine(r, field, decimal))
  }
  return CSV_BOM + lines.join('\r\n') + '\r\n'
}

/** XLSX of an export: sheet "Werte", with statistics also sheet "Statistik". */
export function exportXlsx(content: ExportContent): Uint8Array {
  return buildXlsxBook(content.statistics ? [content.values, content.statistics] : [content.values])
}
