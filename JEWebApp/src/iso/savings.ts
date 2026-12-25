/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { EChartsOption } from 'echarts'
import { reactive } from 'vue'
import type { Baseline, BaselineWrite, Savings, SavingsMonth } from '../api/iso'
import type { HttpClient } from '../api/http'
import { loadSavings } from '../api/iso'
import { escapeHtml, formatNumber } from '../analysis/format'
import { DASH, monthText } from '../co2/compare'

/*
 * Measured saving of an action against a baseline (R19 part 3): the baseline form of the "Einsparung" section, the
 * chart (expected and measured per month, cumulative saving from the start as a line = CUSUM), status texts and the
 * lazily loaded value of the list column "Einsparung gemessen".
 */

type T = (key: string, values?: Record<string, unknown>) => string

const DECIMALS = { min: 0, max: 1 }

export function amountText(v: number | null | undefined, unit: string | null | undefined, locale: string): string {
  if (typeof v !== 'number' || !Number.isFinite(v)) return ''
  const text = formatNumber(v, locale, DECIMALS)
  return unit ? `${text} ${unit}` : text
}

export function pctText(v: number | null | undefined, locale: string): string {
  return typeof v === 'number' && Number.isFinite(v) ? `${formatNumber(v, locale, { min: 1, max: 1 })} %` : ''
}

/** Text of the answer's status; null for OK. */
export function savingsStatusText(s: Pick<Savings, 'status' | 'from' | 'forecastOnly'>, t: T): string | null {
  switch (s.status) {
    case 'OK':
      return null
    case 'NOT_STARTED':
      return t('savings.status.NOT_STARTED', { date: s.from ?? '' })
    case 'NO_BASELINE':
    case 'MODEL_OUTSIDE':
    case 'NO_DATA':
      return t('savings.status.' + s.status)
    default:
      return s.status
  }
}

/** Text of a month's status (running month, no data). */
export function monthStatusText(m: Pick<SavingsMonth, 'status'>, t: T): string | null {
  if (m.status === 'RUNNING') return t('savings.month.RUNNING')
  if (m.status === 'NO_DATA') return t('savings.month.NO_DATA')
  return m.status
}

/** True when the answer has something to chart. */
export function hasMonths(s: Pick<Savings, 'months'>): boolean {
  return s.months.some((m) => m.expected !== null || m.measured !== null)
}

/* ---------- chart ---------- */

const INK = '#1a2a45'
const MUTED = '#5b6576'
const LINE = '#d9dee6'
const EXPECTED = '#9aa3b2'
const MEASURED = '#00538a'
const CUMULATIVE = '#2e7d32'
const FONT = 'Montserrat, Segoe UI, Arial, sans-serif'

export interface SavingsLabels {
  expected: string
  measured: string
  cumulative: string
}

/**
 * The unit of the planned saving (the hand-entered consumption of the action, kWh/a when the action has none) and
 * whether it can be compared with the measured saving (same unit).
 */
export function plannedUnitOf(consumptionUnit: string | null | undefined, measuredUnit: string | null | undefined): { unit: string; comparable: boolean } {
  const unit = consumptionUnit && consumptionUnit.trim() ? consumptionUnit.trim() : 'kWh'
  const comparable = !measuredUnit || measuredUnit.trim().toLowerCase() === unit.toLowerCase()
  return { unit, comparable }
}

/** Columns expected and measured per month, the cumulative saving as a line on the same axis (same unit). */
export function savingsChartOption(s: Savings, labels: SavingsLabels, locale: string, t: T): EChartsOption {
  const unit = s.unit ?? ''
  const suffix = unit ? ' ' + unit : ''
  const value = (v: number | null) => (v === null ? DASH : escapeHtml(formatNumber(v, locale, DECIMALS) + suffix))
  const months = s.months
  return {
    animation: false,
    textStyle: { fontFamily: FONT, color: INK },
    grid: { left: 8, right: 8, top: 40, bottom: 8, containLabel: true },
    legend: { top: 0, textStyle: { color: INK } },
    xAxis: { type: 'category', data: months.map((m) => monthText(m.month, locale, true) + ' ' + m.month.slice(2, 4)), axisLine: { lineStyle: { color: LINE } }, axisLabel: { color: MUTED } },
    yAxis: [
      {
        type: 'value',
        name: unit,
        nameTextStyle: { color: MUTED, align: 'left' },
        splitLine: { lineStyle: { color: LINE } },
        axisLabel: { color: MUTED, formatter: (v: number) => formatNumber(v, locale, { min: 0, max: 0 }) },
      },
    ],
    tooltip: {
      trigger: 'axis',
      confine: true,
      formatter: (raw: unknown) => {
        const list = (Array.isArray(raw) ? raw : [raw]) as { dataIndex?: number }[]
        const m = months[list[0]?.dataIndex ?? -1]
        if (!m) return ''
        const marked = monthStatusText(m, t)
        return [
          `<div style="font-weight:600">${escapeHtml(monthText(m.month, locale))}${marked ? ` <span style="color:${MUTED};font-weight:400">(${escapeHtml(marked)})</span>` : ''}</div>`,
          `<div>${escapeHtml(labels.expected)}: ${value(m.expected)}</div>`,
          `<div>${escapeHtml(labels.measured)}: <b>${value(m.measured)}</b></div>`,
          `<div>${escapeHtml(t('savings.col.saving'))}: ${value(m.saving)}</div>`,
          `<div>${escapeHtml(labels.cumulative)}: ${value(m.cumulative)}</div>`,
        ].join('')
      },
    },
    series: [
      {
        type: 'bar',
        name: labels.expected,
        color: EXPECTED,
        barMaxWidth: 24,
        data: months.map((m) => (m.expected === null ? null : m.status === 'RUNNING' ? { value: m.expected, itemStyle: { opacity: 0.45 } } : m.expected)),
      },
      {
        type: 'bar',
        name: labels.measured,
        color: MEASURED,
        barMaxWidth: 24,
        data: months.map((m) =>
          m.measured === null ? null : m.status === 'RUNNING' ? { value: m.measured, itemStyle: { opacity: 0.4, borderColor: MEASURED, borderType: 'dashed', borderWidth: 1 } } : m.measured,
        ),
      },
      {
        type: 'line',
        name: labels.cumulative,
        color: CUMULATIVE,
        symbolSize: 6,
        lineStyle: { width: 2 },
        connectNulls: false,
        data: months.map((m) => m.cumulative),
      },
    ],
  } as EChartsOption
}

/* ---------- baseline form ---------- */

export interface BaselineDraft {
  mode: 'MODEL' | 'ROW'
  model: number | null
  row: { id: number; name: string } | null
  /** yyyy-MM-dd or '' (= the done date) */
  from: string
  baselineMonths: string
  writeNote: boolean
}

export function baselineDraftOf(b: Baseline | null | undefined, rowName?: (id: number) => string): BaselineDraft {
  return {
    mode: b?.mode === 'ROW' ? 'ROW' : 'MODEL',
    model: b?.model ?? null,
    row: b?.row ? { id: b.row, name: rowName ? rowName(b.row) : '#' + b.row } : null,
    from: b?.from ?? '',
    baselineMonths: String(b?.baselineMonths ?? 12),
    writeNote: !b?.note,
  }
}

/** The field `Baseline` of the PUT and the problems before saving (i18n keys). */
export function baselineWrite(d: BaselineDraft): { value: BaselineWrite | null; problems: string[] } {
  const problems: string[] = []
  if (d.mode === 'MODEL' && d.model === null) problems.push('savings.problem.model')
  if (d.mode === 'ROW' && d.row === null) problems.push('savings.problem.row')
  if (d.from && !/^\d{4}-\d{2}-\d{2}$/.test(d.from)) problems.push('savings.problem.from')
  const months = Number(d.baselineMonths)
  if (d.mode === 'ROW' && (!Number.isInteger(months) || months < 1 || months > 36)) problems.push('savings.problem.months')
  if (problems.length) return { value: null, problems }
  const value: BaselineWrite = { mode: d.mode, from: d.from || null, writeNote: d.writeNote }
  if (d.mode === 'MODEL') value.model = d.model
  else {
    value.row = d.row!.id
    value.baselineMonths = months
  }
  return { value, problems }
}

/* ---------- list column "Einsparung gemessen" ---------- */

export type CachedSavings = Savings | 'loading' | 'error'

/** Loaded answers by action id (shared by the list column and the detail section). */
export const savingsCache = reactive(new Map<number, CachedSavings>())

/** The measured total of an action for the list ('' while loading, without baseline or without a total). */
export function measuredText(entry: CachedSavings | undefined, locale: string): string {
  if (!entry || entry === 'loading' || entry === 'error') return ''
  if (entry.status !== 'OK' && entry.status !== 'MODEL_OUTSIDE') return ''
  return amountText(entry.total?.saving ?? null, entry.unit, locale)
}

/** Sort value of the column. */
export function measuredValue(entry: CachedSavings | undefined): number | null {
  return entry && entry !== 'loading' && entry !== 'error' ? (entry.total?.saving ?? null) : null
}

const CONCURRENT = 4

/**
 * Loads the savings of the given actions that are not cached yet (only actions with a baseline should be passed),
 * at most {@link CONCURRENT} at a time.
 */
export async function ensureSavings(http: Pick<HttpClient, 'get'>, ids: readonly number[], cache: Map<number, CachedSavings> = savingsCache): Promise<void> {
  const queue = [...new Set(ids)].filter((id) => !cache.has(id))
  for (const id of queue) cache.set(id, 'loading')
  const worker = async () => {
    for (let id = queue.shift(); id !== undefined; id = queue.shift()) {
      try {
        cache.set(id, await loadSavings(http, id))
      } catch {
        cache.set(id, 'error')
      }
    }
  }
  await Promise.all(Array.from({ length: Math.min(CONCURRENT, queue.length) }, worker))
}

/** R² of a model with two decimals ("0,91"); '' for null. */
export function r2Text(v: number | null | undefined, locale: string): string {
  return typeof v === 'number' && Number.isFinite(v) ? formatNumber(v, locale, { min: 2, max: 2 }) : ''
}
