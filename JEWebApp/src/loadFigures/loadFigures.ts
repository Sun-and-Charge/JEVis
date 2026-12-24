/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { formatNumber } from '../analysis/format'
import { CSV_BOM, csvField, csvNumber, csvSeparators } from '../analysis/table'
import type { LoadFigureMeter, LoadFigures, LoadFigureYear, LoadPeak } from '../api/loadFigures'
import { matchesTerms, searchTerms } from '../modules/search'

/*
 * R15 "Lastgang-Kennzahlen" (docs/LOAD-PROFILE-FIGURES.md): columns of the month table, texts (peaks with date and
 * time in the site's zone), completeness of a month, meter search and the CSV / XLSX grid.
 */

type T = (key: string, values?: Record<string, unknown>) => string

export const DASH = '–'

export type FigureUnit = 'energy' | 'power' | 'reactiveEnergy' | 'reactivePower' | 'hours' | 'cosPhi' | 'cost'

export interface FigureColumn {
  key: keyof LoadFigures
  /** i18n key of the header below loadFigures.col */
  label: string
  unit: FigureUnit
  peak?: boolean
  /** only with a reactive row */
  reactive?: boolean
}

export const FIGURE_COLUMNS: readonly FigureColumn[] = [
  { key: 'activeHT', label: 'activeHT', unit: 'energy' },
  { key: 'activeNT', label: 'activeNT', unit: 'energy' },
  { key: 'active', label: 'active', unit: 'energy' },
  { key: 'reactiveHT', label: 'reactiveHT', unit: 'reactiveEnergy', reactive: true },
  { key: 'reactiveNT', label: 'reactiveNT', unit: 'reactiveEnergy', reactive: true },
  { key: 'reactive', label: 'reactive', unit: 'reactiveEnergy', reactive: true },
  { key: 'cosPhi', label: 'cosPhi', unit: 'cosPhi', reactive: true },
  { key: 'peak', label: 'peak', unit: 'power', peak: true },
  { key: 'peakHT', label: 'peakHT', unit: 'power', peak: true },
  { key: 'peakNT', label: 'peakNT', unit: 'power', peak: true },
  { key: 'peakHLZF', label: 'peakHLZF', unit: 'power', peak: true },
  { key: 'fullLoadHours', label: 'fullLoadHours', unit: 'hours' },
  { key: 'reactiveExcess', label: 'reactiveExcess', unit: 'reactiveEnergy', reactive: true },
  { key: 'reactiveCost', label: 'reactiveCost', unit: 'cost', reactive: true },
]

/** The columns shown: reactive columns only with a reactive row, HLZF only when the settings have windows. */
export function visibleColumns(data: Pick<LoadFigureYear, 'meter' | 'settings'> | null): FigureColumn[] {
  if (!data) return []
  const reactive = !!data.meter.reactive
  const hlzf = !!data.settings?.hlzf
  return FIGURE_COLUMNS.filter((c) => (reactive || !c.reactive) && (hlzf || c.key !== 'peakHLZF') && (c.key !== 'reactiveCost' || data.settings?.price != null))
}

export function unitOf(column: FigureColumn, data: Pick<LoadFigureYear, 'units' | 'settings'>, t: T): string {
  switch (column.unit) {
    case 'energy':
      return data.units?.energy ?? ''
    case 'power':
      return data.units?.power ?? ''
    case 'reactiveEnergy':
      return data.units?.reactiveEnergy ?? ''
    case 'reactivePower':
      return data.units?.reactivePower ?? ''
    case 'hours':
      return 'h'
    case 'cost':
      return data.settings?.costUnit || t('loadFigures.currency')
    default:
      return ''
  }
}

function decimals(column: FigureColumn): { min: number; max: number } {
  if (column.unit === 'cosPhi') return { min: 3, max: 3 }
  if (column.unit === 'cost') return { min: 2, max: 2 }
  if (column.unit === 'hours') return { min: 0, max: 0 }
  return { min: 0, max: 1 }
}

/** The number of a cell (a peak's value), null when empty. */
export function figureNumber(f: LoadFigures, column: FigureColumn): number | null {
  const v = f[column.key] as unknown
  if (v && typeof v === 'object') return typeof (v as LoadPeak).value === 'number' ? (v as LoadPeak).value : null
  return typeof v === 'number' && Number.isFinite(v) ? v : null
}

/** The text of a cell; '' when empty. */
export function figureText(f: LoadFigures, column: FigureColumn, locale: string): string {
  const n = figureNumber(f, column)
  return n === null ? '' : formatNumber(n, locale, decimals(column))
}

/** "12.11.2026, 10:15" in the zone of the site; '' for no time. */
export function peakTime(at: string | null | undefined, locale: string, zone?: string | null): string {
  if (!at) return ''
  const ms = Date.parse(at)
  if (!Number.isFinite(ms)) return at
  try {
    return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short', timeZone: zone || undefined }).format(new Date(ms))
  } catch {
    return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(ms))
  }
}

/** The peak of a peak column, null otherwise. */
export function peakOf(f: LoadFigures, column: FigureColumn): LoadPeak | null {
  if (!column.peak) return null
  const v = f[column.key] as unknown
  return v && typeof v === 'object' ? (v as LoadPeak) : null
}

/** Name of a month (1–12) in the locale ("Januar"). */
export function monthName(month: number, locale: string): string {
  if (!(month >= 1 && month <= 12)) return String(month)
  return new Intl.DateTimeFormat(locale, { month: 'long', timeZone: 'UTC' }).format(new Date(Date.UTC(2026, month - 1, 1)))
}

/** A month without all values (running or gaps). */
export function incomplete(f: Pick<LoadFigures, 'intervals' | 'expectedIntervals' | 'running'>): boolean {
  return !!f.running || (f.expectedIntervals > 0 && f.intervals < f.expectedIntervals)
}

/** The meters matching a search text (name, site, market location). */
export function filterMeters(meters: readonly LoadFigureMeter[], text: string, locale: string): LoadFigureMeter[] {
  const terms = searchTerms(text, locale)
  if (!terms.length) return [...meters]
  return meters.filter((m) => matchesTerms(terms, [m.name, m.site?.name, m.marketLocation], locale))
}

/** The year from the query (?year=), else the current year. */
export function yearOf(value: unknown, now = new Date()): number {
  const n = Number(Array.isArray(value) ? value[0] : value)
  return Number.isInteger(n) && n >= 2000 && n <= 2100 ? n : now.getFullYear()
}

/** A meter id from the query (?meter=), null otherwise. */
export function meterOf(value: unknown): number | null {
  const n = Number(Array.isArray(value) ? value[0] : value)
  return Number.isInteger(n) && n > 0 ? n : null
}

/** Years offered in the selector: the current year and the nine before it. */
export function yearChoices(now = new Date()): number[] {
  const y = now.getFullYear()
  return Array.from({ length: 10 }, (_, i) => y - i)
}

/* ---------- export ---------- */

export interface FigureGrid {
  header: string[]
  rows: (string | number | null)[][]
}

/** The export grid: month, figures, peak times as own columns, values n/m. */
export function figureGrid(data: LoadFigureYear, locale: string, t: T): FigureGrid {
  const columns = visibleColumns(data)
  const header = [t('loadFigures.col.month')]
  for (const c of columns) {
    const unit = unitOf(c, data, t)
    header.push(t('loadFigures.col.' + c.label) + (unit ? ` [${unit}]` : ''))
    if (c.peak) header.push(t('loadFigures.col.' + c.label) + ' – ' + t('loadFigures.col.at'))
  }
  header.push(t('loadFigures.col.intervals'), t('loadFigures.col.expected'))
  const line = (label: string, f: LoadFigures) => {
    const cells: (string | number | null)[] = [label]
    for (const c of columns) {
      cells.push(figureNumber(f, c))
      if (c.peak) cells.push(peakTime(peakOf(f, c)?.at, locale, data.zone) || null)
    }
    cells.push(f.intervals, f.expectedIntervals)
    return cells
  }
  const rows = (data.months ?? []).map((m) => line(monthName(m.month ?? 0, locale), m))
  if (data.total) rows.push(line(t('loadFigures.year', { year: data.year }), data.total))
  return { header, rows }
}

export function figureCsv(grid: FigureGrid, locale: string): string {
  const { field, decimal } = csvSeparators(locale)
  const lines = [grid.header.map((h) => csvField(h, field)).join(field)]
  for (const row of grid.rows) lines.push(row.map((v) => (v === null ? '' : typeof v === 'number' ? csvNumber(v, decimal) : csvField(v, field))).join(field))
  return CSV_BOM + lines.join('\r\n') + '\r\n'
}

/** "Lastgang-Kennzahlen_Zaehler_2026" (letters, digits, - and _ only). */
export function figureFileName(base: string, meter: string, year: number): string {
  const clean = (s: string) => s.normalize('NFKD').replace(/[\u0300-\u036f]/g, '').replace(/[^\w-]+/g, '_').replace(/_+/g, '_').replace(/^_|_$/g, '')
  return [clean(base), clean(meter), String(year)].filter(Boolean).join('_')
}

/* ---------- cost result: values of MAX/MIN inputs with their time (R15) ---------- */

export interface CostExtreme {
  variable: string
  value: number
  at: string | null
}

/** `extremes` of a cost result as a list; accepts a list of {variable, value, at} or a map variable → {value, at}. */
export function costExtremes(value: unknown): CostExtreme[] {
  if (!value) return []
  const out: CostExtreme[] = []
  const add = (variable: unknown, v: unknown) => {
    if (typeof variable !== 'string' || !v || typeof v !== 'object') return
    const e = v as { value?: unknown; at?: unknown }
    if (typeof e.value !== 'number' || !Number.isFinite(e.value)) return
    out.push({ variable, value: e.value, at: typeof e.at === 'string' ? e.at : null })
  }
  if (Array.isArray(value)) {
    for (const e of value) add((e as { variable?: unknown })?.variable, e)
  } else if (typeof value === 'object') {
    for (const [k, v] of Object.entries(value as Record<string, unknown>)) add(k, v)
  }
  return out
}

/** "Spitze_HT: 152,4 am 12.11.2026, 10:15" */
export function extremeText(e: CostExtreme, locale: string, t: T, zone?: string | null): string {
  const value = formatNumber(e.value, locale, { min: 0, max: 2 })
  const at = peakTime(e.at, locale, zone)
  return at ? t('costs.extremeAt', { name: e.variable, value, at }) : `${e.variable}: ${value}`
}

/* ---------- link from the meter details ---------- */

/** Minutes of a simple ISO 8601 period ("PT15M", "PT1H", "P1D"), null if unknown. */
export function periodMinutes(period: string | null | undefined): number | null {
  if (!period) return null
  const m = /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$/.exec(period.trim().toUpperCase())
  if (!m || period.trim().toUpperCase() === 'P' || period.trim().toUpperCase() === 'PT') return null
  const [, d, h, min, s] = m
  return (Number(d ?? 0) * 24 + Number(h ?? 0)) * 60 + Number(min ?? 0) + Number(s ?? 0) / 60
}

/**
 * "Lastgang-Kennzahlen öffnen" in the meter details: electricity meters whose row period is at most one hour (an
 * unknown period shows the link, the page says whether the meter has a load profile).
 */
export function offersLoadFigures(row: { medium?: string | null; period?: string | null; last?: { period?: string | null } | null }): boolean {
  if ((row.medium ?? '').toUpperCase() !== 'ELECTRICITY') return false
  const minutes = periodMinutes(row.last?.period ?? row.period ?? null)
  return minutes === null || (minutes > 0 && minutes <= 60)
}
