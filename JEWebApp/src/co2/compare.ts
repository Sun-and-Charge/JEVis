/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { EChartsOption } from 'echarts'
import type { CompareMonth, CompareResult, CompareValues } from '../api/co2'
import { escapeHtml, formatNumber } from '../analysis/format'
import { ESTIMATED_DECAL } from '../analysis/options'
import { CSV_BOM, csvField, csvNumber, csvSeparators } from '../analysis/table'
import { sharePercent } from '../analysis/marks'

/*
 * "Analysen und Kennzahlen → Zielvergleich" (R17, docs/CO2-TARGETS.md 2.2 and 3): texts of the table (a missing
 * percentage is "–", the absolute deviation stays), the year row's "bis einschließlich <Monat>", the chart (columns
 * actual with R12 hatching, lines previous year and target) and the CSV / XLSX export.
 */

type T = (key: string, values?: Record<string, unknown>) => string

export const DASH = '–'

const DECIMALS = { min: 0, max: 2 }

/** A value of the table; '' for null (no value in the month). */
export function valueText(v: number | null | undefined, locale: string): string {
  return typeof v === 'number' && Number.isFinite(v) ? formatNumber(v, locale, DECIMALS) : ''
}

/** A deviation with sign ("+1.234", "−56"); '' for null. */
export function deltaText(v: number | null | undefined, locale: string): string {
  if (typeof v !== 'number' || !Number.isFinite(v)) return ''
  const text = formatNumber(Math.abs(v), locale, DECIMALS)
  if (text === formatNumber(0, locale, DECIMALS)) return text
  return (v > 0 ? '+' : '−') + text
}

/**
 * A percentage deviation with sign and one decimal ("+5,3 %"); "–" when it is null (reference 0 or missing: the
 * server sends null, the absolute deviation is shown alone).
 */
export function percentText(v: number | null | undefined, locale: string): string {
  if (typeof v !== 'number' || !Number.isFinite(v)) return DASH
  const text = formatNumber(Math.abs(v), locale, { min: 1, max: 1 })
  const zero = formatNumber(0, locale, { min: 1, max: 1 })
  return `${text === zero ? '' : v > 0 ? '+' : '−'}${text} %`
}

/**
 * The percentage cell of a deviation: '' when there is no deviation at all (no actual value or no reference), "–"
 * when only the percentage is missing (reference 0), else the percentage.
 */
export function pctCell(delta: number | null | undefined, pct: number | null | undefined, locale: string): string {
  const has = (v: number | null | undefined) => typeof v === 'number' && Number.isFinite(v)
  if (!has(delta) && !has(pct)) return ''
  return percentText(pct, locale)
}

/** Deviation class: above the reference is worse (consumption / CO₂), below is better. */
export function deltaClass(v: number | null | undefined): string {
  if (typeof v !== 'number' || !Number.isFinite(v) || v === 0) return ''
  return v > 0 ? 'is-worse' : 'is-better'
}

/** Month name of "2026-03" ("März 2026" or, short, "Mär"). */
export function monthText(month: string, locale: string, short = false): string {
  const m = /^(\d{4})-(\d{2})/.exec(month)
  if (!m) return month
  const d = new Date(Date.UTC(+m[1], +m[2] - 1, 1))
  return new Intl.DateTimeFormat(locale, short ? { month: 'short', timeZone: 'UTC' } : { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(d)
}

/** The last month with an actual value (the year row sums up to it), null if none. */
export function lastActualMonth(months: readonly CompareMonth[]): string | null {
  let last: string | null = null
  for (const m of months) if (m.actual !== null) last = m.month
  return last
}

/**
 * Label of the year row: "Jahr 2026", and while the year runs "Jahr 2026 (bis einschließlich März)" – the year sums
 * only the complete months with an actual value; {@code lastMonth} is the server's last month of the year row
 * (running and incomplete months are left out), else the last month with an actual value.
 */
export function yearLabel(year: number, months: readonly CompareMonth[], locale: string, t: T, lastMonth?: string | null): string {
  const last = lastMonth !== undefined ? lastMonth : lastActualMonth(months)
  if (!last || last === `${year}-12`) return t('compare.yearRow', { year })
  return t('compare.yearRowUntil', { year, month: monthText(last, locale).replace(/\s*\d{4}$/, '') })
}

/** "läuft noch" / "unvollständig (1 von 2 Zeilen)" of a marked month, null when it is not marked. */
export function statusText(m: Pick<CompareValues, 'status' | 'rowsWithValue' | 'rowCount'>, t: T): string | null {
  if (m.status === 'RUNNING') return t('compare.status.RUNNING')
  if (m.status === 'INCOMPLETE') return t('compare.status.INCOMPLETE', { with: m.rowsWithValue ?? 0, count: m.rowCount ?? 0 })
  return null
}

/** The twelve months of the year, filled with empty values where the answer has none. */
export function fullYear(result: Pick<CompareResult, 'months'>, year: number): CompareMonth[] {
  const byMonth = new Map(result.months.map((m) => [m.month, m]))
  const empty: CompareValues = { actual: null, previousYear: null, target: null, deltaPrevious: null, deltaPreviousPct: null, deltaTarget: null, deltaTargetPct: null, est: null }
  return Array.from({ length: 12 }, (_, i) => {
    const month = `${year}-${String(i + 1).padStart(2, '0')}`
    return byMonth.get(month) ?? { month, ...empty }
  })
}

/** "geschätzt 38 %" of a month, null when nothing is estimated. */
export function estimatedText(est: number | null | undefined, locale: string, t: T): string | null {
  return typeof est === 'number' && est > 0 ? t('marks.estimated', { percent: sharePercent(est, locale) }) : null
}

/* ---------- export ---------- */

export interface ExportHeader {
  month: string
  actual: string
  previous: string
  deltaPrevious: string
  deltaPreviousPct: string
  target: string
  deltaTarget: string
  deltaTargetPct: string
  est: string
  /** the note column (running / incomplete); without it the export has no such column */
  status?: string
}

const withUnit = (text: string, unit: string | null) => (unit ? `${text} [${unit}]` : text)

/** Header and cells of the export: numbers stay numbers (null = empty), the estimated share in percent. */
export function exportGrid(
  result: CompareResult,
  year: number,
  header: ExportHeader,
  yearText: string,
  locale: string,
  status?: (m: CompareValues) => string | null,
): { header: string[]; rows: (string | number | null)[][] } {
  const u = result.unit
  const head = [
    header.month,
    withUnit(header.actual, u),
    withUnit(header.previous, u),
    withUnit(header.deltaPrevious, u),
    header.deltaPreviousPct,
    withUnit(header.target, u),
    withUnit(header.deltaTarget, u),
    header.deltaTargetPct,
    header.est,
  ]
  const withStatus = header.status !== undefined && status !== undefined
  if (withStatus) head.push(header.status!)
  const round1 = (v: number | null) => (v === null ? null : Math.round(v * 10) / 10)
  const line = (label: string, v: CompareValues): (string | number | null)[] => {
    const cells: (string | number | null)[] = [
    label,
    v.actual,
    v.previousYear,
    v.deltaPrevious,
    round1(v.deltaPreviousPct),
    v.target,
    v.deltaTarget,
    round1(v.deltaTargetPct),
    typeof v.est === 'number' && v.est > 0 ? Math.round(v.est * 1000) / 10 : null,
    ]
    if (withStatus) cells.push(status!(v))
    return cells
  }
  const rows = fullYear(result, year).map((m) => line(monthText(m.month, locale), m))
  rows.push(line(yearText, result.year))
  return { header: head, rows }
}

/** CSV (separators of the locale, BOM, CRLF) of the export grid. */
export function compareCsv(grid: { header: string[]; rows: (string | number | null)[][] }, locale: string): string {
  const { field, decimal } = csvSeparators(locale)
  const lines = [grid.header.map((h) => csvField(h, field)).join(field)]
  for (const row of grid.rows) lines.push(row.map((v) => (v === null ? '' : typeof v === 'number' ? csvNumber(v, decimal) : csvField(v, field))).join(field))
  return CSV_BOM + lines.join('\r\n') + '\r\n'
}

/* ---------- chart ---------- */

const INK = '#1a2a45'
const MUTED = '#5b6576'
const LINE = '#d9dee6'
const ACTUAL = '#00538a'
const PREVIOUS = '#9aa3b2'
const TARGET = '#c0392b'
const FONT = 'Montserrat, Segoe UI, Arial, sans-serif'

export interface ChartLabels {
  actual: string
  previous: string
  target: string
}

/** Columns "Ist" (estimated months lighter and hatched), lines "Vorjahr" and "Ziel" over the twelve months. */
export function compareChartOption(result: CompareResult, year: number, labels: ChartLabels, locale: string, t: T): EChartsOption {
  const months = fullYear(result, year)
  const unit = result.unit ?? ''
  const suffix = unit ? ' ' + unit : ''
  const value = (v: number | null) => (v === null ? '' : escapeHtml(formatNumber(v, locale, DECIMALS) + suffix))
  return {
    animation: false,
    textStyle: { fontFamily: FONT, color: INK },
    grid: { left: 8, right: 16, top: 40, bottom: 8, containLabel: true },
    legend: { top: 0, textStyle: { color: INK } },
    xAxis: {
      type: 'category',
      data: months.map((m) => monthText(m.month, locale, true)),
      axisLine: { lineStyle: { color: LINE } },
      axisLabel: { color: MUTED },
    },
    yAxis: {
      type: 'value',
      name: unit,
      nameTextStyle: { color: MUTED, align: 'left' },
      splitLine: { lineStyle: { color: LINE } },
      axisLabel: { color: MUTED, formatter: (v: number) => formatNumber(v, locale, { min: 0, max: 0 }) },
    },
    tooltip: {
      trigger: 'axis',
      confine: true,
      formatter: (raw: unknown) => {
        const list = (Array.isArray(raw) ? raw : [raw]) as { dataIndex?: number }[]
        const m = months[list[0]?.dataIndex ?? -1]
        if (!m) return ''
        const est = estimatedText(m.est, locale, t)
        const marked = statusText(m, t)
        const lines = [
          `<div style="font-weight:600">${escapeHtml(monthText(m.month, locale))}${marked ? ` <span style="color:${MUTED};font-weight:400">(${escapeHtml(marked)})</span>` : ''}</div>`,
          `<div>${escapeHtml(labels.actual)}: <b>${value(m.actual) || DASH}</b>${est ? ` <span style="color:${MUTED}">(${escapeHtml(est)})</span>` : ''}</div>`,
          `<div>${escapeHtml(labels.previous)}: ${value(m.previousYear) || DASH}</div>`,
          `<div>${escapeHtml(labels.target)}: ${value(m.target) || DASH}</div>`,
        ]
        return lines.join('')
      },
    },
    series: [
      {
        type: 'bar',
        name: labels.actual,
        color: ACTUAL,
        barMaxWidth: 36,
        /* estimated months lighter and hatched (R12); running / incomplete months lighter with a dashed outline */
        data: months.map((m) =>
          m.actual === null
            ? null
            : m.status
              ? { value: m.actual, itemStyle: { opacity: 0.4, borderColor: ACTUAL, borderType: 'dashed', borderWidth: 1 } }
              : typeof m.est === 'number' && m.est > 0
                ? { value: m.actual, itemStyle: { opacity: 0.55, decal: ESTIMATED_DECAL } }
                : m.actual,
        ),
      },
      {
        type: 'line',
        name: labels.previous,
        color: PREVIOUS,
        symbolSize: 6,
        lineStyle: { width: 2, type: 'dashed' },
        connectNulls: false,
        data: months.map((m) => m.previousYear),
      },
      {
        type: 'line',
        name: labels.target,
        color: TARGET,
        symbol: 'diamond',
        symbolSize: 7,
        lineStyle: { width: 2 },
        connectNulls: false,
        data: months.map((m) => m.target),
      },
    ],
  } as EChartsOption
}
