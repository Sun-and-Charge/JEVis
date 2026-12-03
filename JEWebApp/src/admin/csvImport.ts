/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { DetectedColumn, ImportRequest, ImportResultRow, ImportTarget, ParseRequest, TimestampSpec, UploadedFile } from '../api/datasources'
import { MAX_UPLOAD } from './objects'
import { pathText } from './cleanData'

/*
 * Pure helpers of the CSV/XLSX import (E10.4): the settings and the column roles prefilled from the detected format,
 * the checks of each step and the request body of POST import/preview and POST import.
 */

export const IMPORT_STEPS = ['file', 'format', 'columns', 'preview', 'result'] as const
export type ImportStep = (typeof IMPORT_STEPS)[number]

export const IMPORT_ACCEPT = '.csv,.txt,.xlsx'
export const MAX_VALUE_COLUMNS = 50
export const DEFAULT_TIMEZONE = 'Europe/Berlin'

/** Delimiters offered (value, i18n key of its name). */
export const DELIMITERS: { value: string; key: string }[] = [
  { value: ';', key: 'semicolon' },
  { value: ',', key: 'comma' },
  { value: '\t', key: 'tab' },
  { value: '|', key: 'pipe' },
  { value: ' ', key: 'space' },
]

/** Date/time patterns offered (Java DateTimeFormatter; "ISO" for ISO timestamps). */
export const DATE_TIME_FORMATS = ['dd.MM.yyyy HH:mm', 'dd.MM.yyyy HH:mm:ss', 'yyyy-MM-dd HH:mm', 'yyyy-MM-dd HH:mm:ss', 'dd/MM/yyyy HH:mm', 'MM/dd/yyyy HH:mm', 'ISO']
export const DATE_FORMATS = ['dd.MM.yyyy', 'yyyy-MM-dd', 'dd/MM/yyyy', 'MM/dd/yyyy', 'dd.MM.yy']
export const TIME_FORMATS = ['HH:mm', 'HH:mm:ss', 'H:mm']

export type ColumnRole = 'dateTime' | 'date' | 'time' | 'value' | 'ignore'
export const COLUMN_ROLES: ColumnRole[] = ['dateTime', 'date', 'time', 'value', 'ignore']

export interface ColumnSetting {
  index: number
  header: string
  kind: string
  role: ColumnRole
  format: string
  /** value columns: the chosen data row */
  target: { id: number; name: string; attribute: string } | null
}

export interface FormatSettings {
  sheet: string
  charset: string
  delimiter: string
  quote: string
  headerRows: string
  decimalSeparator: '.' | ','
  thousandSeparator: string
  timezone: string
}

/** The browser's time zone, else Europe/Berlin. */
export function browserTimezone(): string {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || DEFAULT_TIMEZONE
  } catch {
    return DEFAULT_TIMEZONE
  }
}

/** Is the file name one of the accepted types? */
export function acceptedFile(name: string): boolean {
  return /\.(csv|txt|xlsx)$/i.test(name.trim())
}

/** The i18n key of a problem with the chosen file, null if it can be uploaded. */
export function fileProblem(file: { name: string; size: number }): string | null {
  if (!acceptedFile(file.name)) return 'csvImport.problem.fileType'
  if (file.size > MAX_UPLOAD) return 'csvImport.problem.fileSize'
  return null
}

export function isXlsx(name: string | null | undefined): boolean {
  return /\.xlsx$/i.test((name ?? '').trim())
}

/** The format settings prefilled from the detected format. */
export function initialFormat(file: Pick<UploadedFile, 'detected' | 'sheets'>, timezone = DEFAULT_TIMEZONE): FormatSettings {
  const d = file.detected ?? { columns: [] }
  const headerRows = typeof d.headerRows === 'number' && d.headerRows >= 0 ? d.headerRows : 1
  return {
    sheet: file.sheets?.[0] ?? '',
    charset: d.charset ?? '',
    delimiter: d.delimiter ?? ';',
    quote: d.quote ?? '"',
    headerRows: String(headerRows),
    decimalSeparator: d.decimalSeparator === '.' ? '.' : ',',
    thousandSeparator: d.thousandSeparator === '.' || d.thousandSeparator === ',' ? d.thousandSeparator : '',
    timezone,
  }
}

/**
 * The column roles prefilled from the detected kinds: the first DATETIME column is the timestamp; without one the
 * first DATE and TIME columns; NUMBER columns are values; everything else is ignored. `row` (a data row chosen
 * before, e.g. from its form) becomes the target of the first value column.
 */
export function initialColumns(columns: readonly DetectedColumn[], row: ColumnSetting['target'] = null): ColumnSetting[] {
  const hasDateTime = columns.some((c) => c.kind === 'DATETIME')
  let dateTimeTaken = false
  let dateTaken = false
  let timeTaken = false
  let rowGiven = false
  return columns.map((c) => {
    let role: ColumnRole = 'ignore'
    if (c.kind === 'DATETIME' && !dateTimeTaken) {
      role = 'dateTime'
      dateTimeTaken = true
    } else if (!hasDateTime && c.kind === 'DATE' && !dateTaken) {
      role = 'date'
      dateTaken = true
    } else if (!hasDateTime && c.kind === 'TIME' && !timeTaken) {
      role = 'time'
      timeTaken = true
    } else if (c.kind === 'NUMBER') role = 'value'
    let target: ColumnSetting['target'] = null
    if (role === 'value' && row && !rowGiven) {
      target = row
      rowGiven = true
    }
    return { index: c.index, header: (c.header ?? '').trim(), kind: c.kind, role, format: c.format ?? defaultFormat(role), target }
  })
}

/**
 * The columns after the file was read anew (POST import/parse): a column at the same position with the same header
 * keeps the user's role, format and data row; the others are prefilled as after the upload.
 */
export function mergeColumns(previous: readonly ColumnSetting[], columns: readonly DetectedColumn[], row: ColumnSetting['target'] = null): ColumnSetting[] {
  const fresh = initialColumns(columns, previous.some((c) => c.target && row && c.target.id === row.id) ? null : row)
  return fresh.map((c) => {
    const old = previous.find((p) => p.index === c.index && p.header === c.header)
    return old ? { ...old, kind: c.kind } : c
  })
}

/** The body of POST import/parse for the format settings, null while they are invalid. */
export function parseRequest(token: string, f: FormatSettings, xlsx: boolean): ParseRequest | null {
  if (formatProblem(f, xlsx)) return null
  const body: ParseRequest = { token, headerRows: Number(String(f.headerRows).trim()), decimalSeparator: f.decimalSeparator }
  if (xlsx) {
    if (f.sheet) body.sheet = f.sheet
  } else {
    body.delimiter = f.delimiter
    body.quote = f.quote
    if (f.charset) body.charset = f.charset
  }
  if (f.thousandSeparator) body.thousandSeparator = f.thousandSeparator
  return body
}

/** The format proposed when a column gets a role (the detected one is kept by the caller). */
export function defaultFormat(role: ColumnRole): string {
  switch (role) {
    case 'dateTime':
      return DATE_TIME_FORMATS[0]
    case 'date':
      return DATE_FORMATS[0]
    case 'time':
      return TIME_FORMATS[0]
    default:
      return ''
  }
}

export function needsFormat(role: ColumnRole): boolean {
  return role === 'dateTime' || role === 'date' || role === 'time'
}

/** Name of a column: its header, else "Spalte <n>" (1-based). */
export function columnName(c: Pick<ColumnSetting, 'header' | 'index'>, t: (key: string, values?: Record<string, unknown>) => string): string {
  return c.header || t('csvImport.columnN', { n: c.index + 1 })
}

export type Problem = { problem: string; values?: Record<string, unknown> }

/** The i18n key of the first problem of the format settings, null if they are fine. */
export function formatProblem(f: FormatSettings, xlsx: boolean): Problem | null {
  const rows = String(f.headerRows).trim()
  if (!/^\d+$/.test(rows) || Number(rows) > 1000) return { problem: 'csvImport.problem.headerRows' }
  if (!xlsx && !f.delimiter) return { problem: 'csvImport.problem.delimiter' }
  if (f.thousandSeparator && f.thousandSeparator === f.decimalSeparator) return { problem: 'csvImport.problem.thousand' }
  if (!f.timezone.trim()) return { problem: 'csvImport.problem.timezone' }
  return null
}

/** The timestamp of the request, or the problem of the column roles. */
export function timestampSpec(columns: readonly ColumnSetting[]): TimestampSpec | Problem {
  const of = (role: ColumnRole) => columns.filter((c) => c.role === role)
  const dt = of('dateTime')
  const d = of('date')
  const tm = of('time')
  if (dt.length > 1 || d.length > 1 || tm.length > 1) return { problem: 'csvImport.problem.timestampTwice' }
  if (dt.length && (d.length || tm.length)) return { problem: 'csvImport.problem.timestampMixed' }
  const fmt = (c: ColumnSetting) => c.format.trim()
  if (dt.length) {
    if (!fmt(dt[0])) return { problem: 'csvImport.problem.format', values: { name: dt[0].header || dt[0].index + 1 } }
    return { dateTime: { column: dt[0].index, format: fmt(dt[0]) } }
  }
  if (d.length && tm.length) {
    for (const c of [d[0], tm[0]]) if (!fmt(c)) return { problem: 'csvImport.problem.format', values: { name: c.header || c.index + 1 } }
    return { date: { column: d[0].index, format: fmt(d[0]) }, time: { column: tm[0].index, format: fmt(tm[0]) } }
  }
  if (d.length) return { problem: 'csvImport.problem.timeMissing' }
  if (tm.length) return { problem: 'csvImport.problem.dateMissing' }
  return { problem: 'csvImport.problem.noTimestamp' }
}

/** The problem of the column settings, null if the preview can be requested. */
export function columnsProblem(columns: readonly ColumnSetting[]): Problem | null {
  const ts = timestampSpec(columns)
  if ('problem' in ts) return ts
  const values = columns.filter((c) => c.role === 'value')
  if (!values.length) return { problem: 'csvImport.problem.noValue' }
  if (values.length > MAX_VALUE_COLUMNS) return { problem: 'csvImport.problem.tooManyColumns', values: { n: MAX_VALUE_COLUMNS } }
  const open = values.find((c) => !c.target)
  if (open) return { problem: 'csvImport.problem.noTarget', values: { name: open.header || open.index + 1 } }
  return null
}

/** The body of POST import/preview and POST import, or the first problem. */
export function importRequest(
  token: string,
  format: FormatSettings,
  columns: readonly ColumnSetting[],
  options: { conflict: 'keep' | 'overwrite'; recalculate: boolean; note?: string; xlsx?: boolean },
): { request: ImportRequest } | Problem {
  const fp = formatProblem(format, options.xlsx === true)
  if (fp) return fp
  const cp = columnsProblem(columns)
  if (cp) return cp
  const timestamp = timestampSpec(columns) as TimestampSpec
  const request: ImportRequest = {
    token,
    delimiter: format.delimiter,
    quote: format.quote,
    headerRows: Number(String(format.headerRows).trim()),
    decimalSeparator: format.decimalSeparator,
    timezone: format.timezone.trim(),
    timestamp,
    columns: columns.filter((c) => c.role === 'value').map((c) => ({ column: c.index, target: `${c.target!.id}:${c.target!.attribute || 'Value'}` })),
    conflict: options.conflict,
    recalculate: options.recalculate,
  }
  if (options.xlsx && format.sheet) request.sheet = format.sheet
  if (format.charset) request.charset = format.charset
  if (format.thousandSeparator) request.thousandSeparator = format.thousandSeparator
  if (options.note && options.note.trim()) request.note = options.note.trim()
  return { request }
}

/** Display name of an import target (preview or result): name with path, else "<id>:<attribute>". */
export function importTargetText(target: ImportResultRow['target'] | ImportTarget | null | undefined): string {
  if (target == null) return '–'
  if (typeof target === 'string' || typeof target === 'number') return String(target)
  const attr = target.attribute && target.attribute !== 'Value' ? ' · ' + target.attribute : ''
  return (target.name || String(target.id)) + attr
}

export function importTargetPath(target: ImportResultRow['target'] | ImportTarget | null | undefined): string {
  return target && typeof target === 'object' ? pathText(target.path) : ''
}

/** Totals of an import result. */
export function resultTotals(rows: readonly Pick<ImportResultRow, 'written' | 'kept' | 'failed'>[]): { written: number; kept: number; failed: number } {
  const sum = (k: 'written' | 'kept' | 'failed') => rows.reduce((s, r) => s + (Number(r[k]) || 0), 0)
  return { written: sum('written'), kept: sum('kept'), failed: sum('failed') }
}
