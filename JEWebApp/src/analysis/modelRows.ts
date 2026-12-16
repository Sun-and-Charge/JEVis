/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { Sample } from '../api/analysis'
import type { ModelAggregation, ModelPeriod, RegressionModelInfo } from '../api/regressionModels'
import type { RowView } from './model'

/*
 * Item 04 A in the analysis: which model a chart shows, deviation and CUSUM from the measured and the expected row
 * (computed in the browser over the shown period), the monthly table and the checks of the "Als Modell speichern"
 * form.
 */

export interface ModelInChart {
  model: RegressionModelInfo
  /** the measured row (target) of the chart, null if not shown */
  measured: RowView | null
  /** the Erwartungswert row of the chart, null if not shown */
  expected: RowView | null
}

/** the models of a chart: any model whose output or target row is shown */
export function modelsInChart(rows: readonly RowView[], models: readonly RegressionModelInfo[]): ModelInChart[] {
  const result: ModelInChart[] = []
  for (const model of models) {
    const shown = (id: number | undefined) => id !== undefined && (model.targetRows.includes(id) || id in model.outputRows)
    if (!rows.some((r) => shown(r.objectId))) continue
    const measured = rows.find((r) => r.objectId !== undefined && model.targetRows.includes(r.objectId)) ?? null
    const expected = rows.find((r) => r.objectId !== undefined && model.outputRows[String(r.objectId)] === 'EXPECTED') ?? null
    result.push({ model, measured, expected })
  }
  return result
}

const numeric = (s: Sample) => (typeof s[1] === 'number' && Number.isFinite(s[1]) ? s[1] : null)

/** deviation (measured − expected) at the timestamps both rows have, and its running sum (CUSUM) */
export function deviation(measured: readonly Sample[], expected: readonly Sample[]): { ts: number; measured: number; expected: number; delta: number; cusum: number }[] {
  const exp = new Map<number, number>()
  for (const s of expected) {
    const v = numeric(s)
    if (v !== null) exp.set(s[0], v)
  }
  const out: { ts: number; measured: number; expected: number; delta: number; cusum: number }[] = []
  let sum = 0
  for (const s of [...measured].sort((a, b) => a[0] - b[0])) {
    const m = numeric(s)
    const e = exp.get(s[0])
    if (m === null || e === undefined) continue
    sum += m - e
    out.push({ ts: s[0], measured: m, expected: e, delta: m - e, cusum: sum })
  }
  return out
}

export interface MonthRow {
  /** yyyy-MM */
  month: string
  measured: number
  expected: number
  delta: number
  /** null if expected is 0 */
  deltaPercent: number | null
  cusum: number
}

/** monthly sums of measured and expected (month of the timestamp in the time zone), with Δ, Δ % and CUSUM */
export function monthlyTable(points: ReturnType<typeof deviation>, timeZone: string): MonthRow[] {
  const fmt = new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit' })
  const months = new Map<string, { measured: number; expected: number }>()
  for (const p of points) {
    const key = fmt.format(new Date(p.ts)).slice(0, 7)
    const m = months.get(key) ?? { measured: 0, expected: 0 }
    m.measured += p.measured
    m.expected += p.expected
    months.set(key, m)
  }
  let cusum = 0
  return [...months.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([month, m]) => {
      const delta = m.measured - m.expected
      cusum += delta
      return { month, measured: m.measured, expected: m.expected, delta, deltaPercent: m.expected !== 0 ? delta / Math.abs(m.expected) : null, cusum }
    })
}

/** the model aggregation for the analysis aggregation, null if the analysis has none of DAILY/WEEKLY/MONTHLY */
export function modelAggregation(aggregation: string | null | undefined): ModelAggregation | null {
  return aggregation === 'DAILY' || aggregation === 'WEEKLY' || aggregation === 'MONTHLY' ? aggregation : null
}

/**
 * DAILY, WEEKLY or MONTHLY from the typical spacing (median) of the values, null otherwise; the default of the model
 * aggregation when the analysis itself is not aggregated (monthly readings -> month)
 */
export function aggregationOfSamples(samples: readonly Sample[]): ModelAggregation | null {
  const gaps: number[] = []
  for (let i = 1; i < samples.length; i++) gaps.push(samples[i][0] - samples[i - 1][0])
  if (gaps.length === 0) return null
  gaps.sort((a, b) => a - b)
  const hours = gaps[Math.floor(gaps.length / 2)] / 3_600_000
  if (hours >= 23 && hours <= 25) return 'DAILY'
  if (hours >= 167 && hours <= 169) return 'WEEKLY'
  if (hours >= 28 * 24 - 1 && hours <= 31 * 24 + 1) return 'MONTHLY'
  return null
}

/** yyyy-MM-dd of an instant in the time zone */
export function isoDate(ms: number, timeZone: string): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date(ms))
}

/** exclusive end date (yyyy-mm-dd) for a period ending at {@code ms}: the day after the last day the period touches
 * (a view to 30.11. 23:59:59 ends on 01.12.; a view to 01.12. 00:00 too) */
export function exclusiveEndDate(ms: number, timeZone: string): string {
  const last = isoDate(ms - 1, timeZone)
  const d = new Date(last + 'T12:00:00Z')
  d.setUTCDate(d.getUTCDate() + 1)
  return d.toISOString().slice(0, 10)
}

export interface ModelForm {
  name: string
  aggregation: ModelAggregation | ''
  mode: 'FIXED' | 'RELATIVE'
  from: string
  to: string
  count: number | null
  unit: 'months' | 'weeks' | 'days'
}

export type ModelFormProblem = 'name' | 'nameLength' | 'aggregation' | 'dates' | 'order' | 'count'

const ISO_DAY = /^\d{4}-\d{2}-\d{2}$/
const LIMITS = { months: 120, weeks: 520, days: 3660 }

/** the problems of the form (empty = ok); the name only when it is needed (save, not preview) */
export function formProblems(form: ModelForm, withName: boolean): ModelFormProblem[] {
  const problems: ModelFormProblem[] = []
  const name = form.name.trim()
  if (withName && !name) problems.push('name')
  if (withName && name.length > 100) problems.push('nameLength')
  if (!form.aggregation) problems.push('aggregation')
  if (form.mode === 'FIXED') {
    if (!ISO_DAY.test(form.from) || !ISO_DAY.test(form.to)) problems.push('dates')
    else if (form.from >= form.to) problems.push('order')
  } else if (form.count === null || !Number.isInteger(form.count) || form.count < 1 || form.count > LIMITS[form.unit]) {
    problems.push('count')
  }
  return problems
}

export function periodOf(form: ModelForm): ModelPeriod {
  return form.mode === 'FIXED' ? { mode: 'FIXED', from: form.from, to: form.to } : { mode: 'RELATIVE', [form.unit]: form.count }
}
