/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/*
 * Item 04 A: regression models saved as rows "Erwartungswert" and "Abweichung" (docs/WEB-API.md "Regression model
 * rows"). The fit runs on the server over the aggregated values; answers are normalised here.
 */

export const MODEL_AGGREGATIONS = ['DAILY', 'WEEKLY', 'MONTHLY'] as const
export type ModelAggregation = (typeof MODEL_AGGREGATIONS)[number]
export type ModelRole = 'EXPECTED' | 'DEVIATION'

export interface ModelPeriod {
  mode: 'FIXED' | 'RELATIVE'
  /** ISO dates [from, to); for RELATIVE the resolved dates of the last fit */
  from?: string | null
  to?: string | null
  months?: number | null
  weeks?: number | null
  days?: number | null
}

export interface ModelRequest {
  name?: string
  target: number
  drivers: number[]
  aggregation: ModelAggregation
  period: ModelPeriod
}

export interface ModelFit {
  ok: boolean
  problem: string | null
  period: { from: string; to: string } | null
  coefficients: number[]
  p: number[]
  n: number
  rSquared: number | null
  adjustedRSquared: number | null
  cvRmse: number | null
  expression: string | null
}

export interface RegressionModelInfo {
  calc: number
  name: string
  target: number
  drivers: { id: number; identifier: string }[]
  aggregation: string
  period: ModelPeriod
  coefficients: number[]
  n: number
  rSquared: number | null
  cvRmse: number | null
  fittedAt: string | null
  fittedBy: string | null
  version: string | null
  canWrite: boolean
  /** data or clean data id → role of the output row */
  outputRows: Record<string, ModelRole>
  /** clean data id of the target and its data id */
  targetRows: number[]
  /** read only: data in the model period changed since the fit */
  changed: boolean | null
  /** read only: the period a recalculation would use */
  current: { from: string; to: string } | null
}

const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)
const nums = (v: unknown): number[] => (Array.isArray(v) ? v.map((x) => (typeof x === 'number' ? x : NaN)) : [])
const str = (v: unknown): string | null => (typeof v === 'string' ? v : null)
const range = (v: unknown): { from: string; to: string } | null => {
  const o = v as { from?: unknown; to?: unknown } | null
  return o && typeof o.from === 'string' && typeof o.to === 'string' ? { from: o.from, to: o.to } : null
}

export function fitOf(answer: unknown): ModelFit {
  const a = (answer ?? {}) as Record<string, unknown>
  return {
    ok: a.ok === true,
    problem: str(a.problem),
    period: range(a.period),
    coefficients: nums(a.coefficients),
    p: nums(a.p),
    n: num(a.n) ?? 0,
    rSquared: num(a.rSquared),
    adjustedRSquared: num(a.adjustedRSquared),
    cvRmse: num(a.cvRmse),
    expression: str(a.expression),
  }
}

export function modelOf(answer: unknown): RegressionModelInfo {
  const a = (answer ?? {}) as Record<string, unknown>
  const rows: Record<string, ModelRole> = {}
  for (const [k, v] of Object.entries((a.outputRows ?? {}) as Record<string, unknown>)) {
    if (v === 'EXPECTED' || v === 'DEVIATION') rows[k] = v
  }
  const p = (a.period ?? {}) as Record<string, unknown>
  return {
    calc: num(a.calc) ?? 0,
    name: str(a.name) ?? '',
    target: num(a.target) ?? 0,
    drivers: Array.isArray(a.drivers)
      ? (a.drivers as Record<string, unknown>[]).map((d) => ({ id: num(d?.id) ?? 0, identifier: str(d?.identifier) ?? '' }))
      : [],
    aggregation: str(a.aggregation) ?? 'DAILY',
    period: {
      mode: p.mode === 'RELATIVE' ? 'RELATIVE' : 'FIXED',
      from: str(p.from),
      to: str(p.to),
      months: num(p.months),
      weeks: num(p.weeks),
      days: num(p.days),
    },
    coefficients: nums(a.coefficients),
    n: num(a.n) ?? 0,
    rSquared: num(a.rSquared),
    cvRmse: num(a.cvRmse),
    fittedAt: str(a.fittedAt),
    fittedBy: str(a.fittedBy),
    version: str(a.version),
    canWrite: a.canWrite === true,
    outputRows: rows,
    targetRows: Array.isArray(a.targetRows) ? (a.targetRows as unknown[]).flatMap((x) => (typeof x === 'number' ? [x] : [])) : [],
    changed: typeof a.changed === 'boolean' ? a.changed : null,
    current: range(a.current),
  }
}

export function modelsOf(answer: unknown): RegressionModelInfo[] {
  const list = (answer as { models?: unknown } | null)?.models
  return Array.isArray(list) ? list.map(modelOf) : []
}

const q = (lang: string) => `lang=${encodeURIComponent(lang)}`

export async function previewModel(http: Pick<HttpClient, 'post'>, request: ModelRequest, lang: string): Promise<ModelFit> {
  return fitOf(await http.post(`/web/regression-models/preview?${q(lang)}`, request))
}

export async function createModel(http: Pick<HttpClient, 'post'>, request: ModelRequest, lang: string): Promise<RegressionModelInfo> {
  return modelOf(await http.post(`/web/regression-models?${q(lang)}`, request))
}

/** the models that involve one of the rows (target, driver or output) */
export async function modelsForRows(http: Pick<HttpClient, 'get'>, rows: number[], lang: string): Promise<RegressionModelInfo[]> {
  const ids = [...new Set(rows.filter((r) => Number.isFinite(r) && r > 0))]
  if (!ids.length) return []
  return modelsOf(await http.get(`/web/regression-models?${ids.map((r) => 'row=' + r).join('&')}&${q(lang)}`))
}

export async function readModel(http: Pick<HttpClient, 'get'>, calc: number, lang: string): Promise<RegressionModelInfo> {
  return modelOf(await http.get(`/web/regression-models/${calc}?${q(lang)}`))
}

export async function refitModel(http: Pick<HttpClient, 'post'>, calc: number, version: string | null, lang: string): Promise<RegressionModelInfo> {
  return modelOf(await http.post(`/web/regression-models/${calc}/refit?${q(lang)}`, { version }))
}

/** R19: the models of a site (baseline of an action's measured saving) */
export async function modelsOfSite(http: Pick<HttpClient, 'get'>, site: number, lang: string): Promise<RegressionModelInfo[]> {
  return modelsOf(await http.get(`/web/regression-models?site=${site}&${q(lang)}`))
}
