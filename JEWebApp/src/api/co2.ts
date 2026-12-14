/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/*
 * R17: CO₂ factors, totals and the target comparison (docs/CO2-TARGETS.md, 2.2). All calls carry `lang`; errors are
 * `{ "messages": [...] }` (E2). Answers are normalised here (tolerant of missing keys) so the views work with
 * complete objects.
 */

/** Media of the "Medium" attribute (Dynamic Enum `DataMedium`). */
export const DATA_MEDIA = ['ELECTRICITY', 'HEAT', 'COLD', 'GAS', 'WATER', 'STEAM', 'COMPRESSED_AIR', 'AIR', 'NITROGEN', 'OIL', 'OTHER'] as const
export type DataMedium = (typeof DATA_MEDIA)[number]

export type RowStatus = 'OK' | 'MISSING' | 'CHANGED' | 'NO_MEDIUM' | 'NO_FACTOR' | 'NO_ENERGY_UNIT' | 'NESTED'
export type FactorReason = 'OVERRIDE' | 'SITE_TABLE' | 'NO_MEDIUM' | 'NO_FACTOR'

/** GET /web/co2/sites */
export interface Co2SiteSummary {
  id: number
  name: string
  factors: number
  co2Rows: number
}

/** A value of a factor: g/kWh valid from the date until the next value. */
export interface FactorValue {
  /** ISO date (yyyy-MM-dd, a time part is cut off) */
  validFrom: string
  value: number | null
}

export interface EmissionFactor {
  id: number
  name: string
  medium: string | null
  source: string | null
  unit: string | null
  values: FactorValue[]
  /** another factor of the same medium in the site wins (oldest object) */
  conflict: boolean
  /** write right on the factor (missing = allowed; the server checks anyway) */
  canWrite: boolean
}

export interface Co2Row {
  /** the Clean Data row */
  id: number
  /** its Data object (Emission Factor override, Counts to Total) */
  dataId: number | null
  name: string
  path: string | null
  medium: string | null
  /** without a medium: the one its name or folder suggests (only a suggestion) */
  suggestedMedium: string | null
  unit: string | null
  kwhFactor: number | null
  countsToTotal: boolean
  factorId: number | null
  factorReason: FactorReason | string | null
  co2RowId: number | null
  co2CalcId: number | null
  status: RowStatus | string
  /** counts to the total, and a parent or child row of the same medium counts too (warning only) */
  nested: boolean
  /** write right on the row's Data object ("Zählt zur Summe", medium) */
  canWrite: boolean
}

/** A plan medium with its own factor whose data medium has no factor in the site table yet (4). */
export interface PlanSuggestion {
  planId: number | null
  planName: string
  mediumId: string
  mediumName: string
  dataMedium: string
  /** the plan's own factor in kg/kWh */
  co2: number
}

export interface Co2Site {
  site: { id: number; name: string }
  factors: EmissionFactor[]
  rows: Co2Row[]
  planSuggestions: PlanSuggestion[]
  /** may create factors below the site (missing = allowed) */
  canEditFactors: boolean
}

/** One factor of PUT factors; values not sent stay, `delete: true` removes a sample. */
export interface FactorWrite {
  id?: number
  medium: string
  name?: string
  source?: string
  values: { validFrom: string; value?: number; delete?: boolean }[]
}

export type SetupAction = 'CREATE' | 'UPDATE' | 'SKIP'

export interface SetupPreviewItem {
  rowId: number
  /** name of the row (else looked up in the site's rows) */
  name: string | null
  action: SetupAction | string
  reason: string | null
  calcName: string | null
  outputName: string | null
  expression: string | null
}

export interface SetupResult {
  created: number
  updated: number
  skipped: number
  failed: { rowId: number; message: string }[]
}

/* ---------- targets ---------- */

export type TargetMode = 'REDUCTION' | 'ABSOLUTE'

/** One yearly target; unknown keys of the stored JSON are kept (sent back unchanged). */
export interface Target {
  year: number
  mode: TargetMode
  baseYear?: number | null
  percent?: number | null
  value?: number | null
  [key: string]: unknown
}

export interface RowTargets {
  targets: Target[]
  unit: string | null
  /** write right on the row's Data object (missing = allowed; the server checks anyway) */
  canWrite: boolean
}

/* ---------- comparison ---------- */

export type CompareKind = 'CONSUMPTION' | 'CO2'

export interface CompareRequest {
  objectId: number
  kind: CompareKind
  year: number
  medium?: string
  normalisedRowId?: number
}

export interface CompareValues {
  actual: number | null
  previousYear: number | null
  target: number | null
  deltaPrevious: number | null
  deltaPreviousPct: number | null
  deltaTarget: number | null
  deltaTargetPct: number | null
  /** estimated share 0…1 (R12) */
  est: number | null
  /** a marked month: values without deviations, not in the year (running month, total with missing rows) */
  status?: CompareStatus | null
  /** a total: rows with a value in the month and all rows */
  rowsWithValue?: number | null
  rowCount?: number | null
}

export type CompareStatus = 'RUNNING' | 'INCOMPLETE'

export interface CompareYear extends CompareValues {
  /** yyyy-MM of the last month in the year row, null if none */
  lastMonth?: string | null
}

export interface CompareMonth extends CompareValues {
  /** yyyy-MM */
  month: string
}

export interface CompareResult {
  unit: string | null
  rows: { id: number; name: string }[]
  months: CompareMonth[]
  year: CompareYear
  notes: string[]
}

/* ---------- normalisation ---------- */

const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)
const int = (v: unknown): number | null => (typeof v === 'number' && Number.isInteger(v) ? v : null)
const str = (v: unknown): string | null => (typeof v === 'string' && v.trim() !== '' ? v : null)
const obj = (v: unknown): Record<string, unknown> => (v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {})
const list = (v: unknown): unknown[] => (Array.isArray(v) ? v : [])

/** yyyy-MM-dd of an ISO date or date-time ('' if none). */
export function isoDay(v: unknown): string {
  const s = typeof v === 'string' ? v.trim() : ''
  const m = /^(\d{4}-\d{2}-\d{2})/.exec(s)
  return m ? m[1] : ''
}

export function siteSummaries(answer: unknown): Co2SiteSummary[] {
  const raw = Array.isArray(answer) ? answer : list(obj(answer).sites)
  return raw
    .map(obj)
    .filter((s) => int(s.id) !== null)
    .map((s) => ({ id: s.id as number, name: str(s.name) ?? String(s.id), factors: int(s.factors) ?? 0, co2Rows: int(s.co2Rows) ?? 0 }))
}

function factorOf(raw: unknown): EmissionFactor | null {
  const f = obj(raw)
  if (int(f.id) === null) return null
  const values = list(f.values)
    .map(obj)
    .map((v) => ({ validFrom: isoDay(v.validFrom), value: num(v.value) }))
    .filter((v) => v.validFrom)
    .sort((a, b) => a.validFrom.localeCompare(b.validFrom))
  return { id: f.id as number, name: str(f.name) ?? '', medium: str(f.medium), source: str(f.source), unit: str(f.unit), values, conflict: f.conflict === true, canWrite: f.canWrite !== false }
}

function rowOf(raw: unknown): Co2Row | null {
  const r = obj(raw)
  if (int(r.id) === null) return null
  const path = Array.isArray(r.path) ? (r.path as unknown[]).filter((x) => typeof x === 'string').join(' › ') : str(r.path)
  return {
    id: r.id as number,
    dataId: int(r.dataId),
    name: str(r.name) ?? String(r.id),
    path: path || null,
    medium: str(r.medium),
    suggestedMedium: str(r.medium) ? null : str(r.suggestedMedium),
    unit: str(r.unit),
    kwhFactor: num(r.kwhFactor),
    countsToTotal: r.countsToTotal === true,
    factorId: int(r.factorId),
    factorReason: str(r.factorReason),
    co2RowId: int(r.co2RowId),
    co2CalcId: int(r.co2CalcId),
    status: str(r.status) ?? 'OK',
    nested: r.nested === true || r.status === 'NESTED',
    canWrite: r.canWrite !== false,
  }
}

function suggestionOf(raw: unknown): PlanSuggestion | null {
  const s = obj(raw)
  const dataMedium = str(s.dataMedium)
  const co2 = num(s.co2) ?? num(s.value)
  if (!dataMedium || co2 === null) return null
  const plan = obj(s.plan)
  const mediumId = str(s.mediumId) ?? str(s.id) ?? str(s.mediumName) ?? str(s.name) ?? dataMedium
  return {
    planId: int(s.planId) ?? int(plan.id),
    planName: str(s.planName) ?? str(plan.name) ?? '',
    mediumId,
    mediumName: str(s.mediumName) ?? str(s.name) ?? mediumId,
    dataMedium,
    co2,
  }
}

/** The answer of GET /web/co2/sites/{id} with every key present. */
export function co2SiteOf(answer: unknown, id: number): Co2Site {
  const a = obj(answer)
  const site = obj(a.site)
  return {
    site: { id: int(site.id) ?? id, name: str(site.name) ?? '' },
    factors: list(a.factors).map(factorOf).filter((f): f is EmissionFactor => f !== null),
    rows: list(a.rows).map(rowOf).filter((r): r is Co2Row => r !== null),
    planSuggestions: list(a.planSuggestions).map(suggestionOf).filter((s): s is PlanSuggestion => s !== null),
    canEditFactors: a.canEditFactors !== false,
  }
}

export function previewOf(answer: unknown): SetupPreviewItem[] {
  const raw = Array.isArray(answer) ? answer : list(obj(answer).items)
  return raw
    .map(obj)
    .filter((p) => int(p.rowId) !== null)
    .map((p) => ({ rowId: p.rowId as number, name: str(p.name), action: str(p.action) ?? 'SKIP', reason: str(p.reason), calcName: str(p.calcName), outputName: str(p.outputName), expression: str(p.expression) }))
}

export function setupResultOf(answer: unknown): SetupResult {
  const a = obj(answer)
  return {
    created: int(a.created) ?? 0,
    updated: int(a.updated) ?? 0,
    skipped: int(a.skipped) ?? 0,
    failed: list(a.failed)
      .map(obj)
      .map((f) => ({ rowId: int(f.rowId) ?? 0, message: str(f.message) ?? '' })),
  }
}

export function rowTargetsOf(answer: unknown): RowTargets {
  const a = obj(answer)
  const targets = list(a.targets)
    .map(obj)
    .filter((t) => int(t.year) !== null)
    .map((t) => ({ ...t, year: t.year as number, mode: t.mode === 'ABSOLUTE' ? 'ABSOLUTE' : 'REDUCTION' }) as Target)
    .sort((x, y) => x.year - y.year)
  return { targets, unit: str(a.unit), canWrite: a.canWrite !== false }
}

function valuesOf(raw: unknown): CompareValues {
  const v = obj(raw)
  return {
    actual: num(v.actual),
    previousYear: num(v.previousYear),
    target: num(v.target),
    deltaPrevious: num(v.deltaPrevious),
    deltaPreviousPct: num(v.deltaPreviousPct),
    deltaTarget: num(v.deltaTarget),
    deltaTargetPct: num(v.deltaTargetPct),
    est: num(v.est),
    status: v.status === 'RUNNING' || v.status === 'INCOMPLETE' ? v.status : null,
    rowsWithValue: int(v.rowsWithValue),
    rowCount: int(v.rowCount),
  }
}

/** the year row's last month: yyyy-MM, null for none, undefined when the server does not send it */
function lastMonthOf(year: Record<string, unknown>): string | null | undefined {
  if (!('lastMonth' in year)) return undefined
  const v = year.lastMonth
  return typeof v === 'string' && /^\d{4}-\d{2}/.test(v) ? v.slice(0, 7) : null
}

export function compareResultOf(answer: unknown): CompareResult {
  const a = obj(answer)
  return {
    unit: str(a.unit),
    rows: list(a.rows)
      .map(obj)
      .filter((r) => int(r.id) !== null)
      .map((r) => ({ id: r.id as number, name: str(r.name) ?? String(r.id) })),
    months: list(a.months)
      .map(obj)
      .filter((m) => typeof m.month === 'string' && /^\d{4}-\d{2}/.test(m.month))
      .map((m) => ({ month: (m.month as string).slice(0, 7), ...valuesOf(m) }))
      .sort((x, y) => x.month.localeCompare(y.month)),
    year: { ...valuesOf(a.year), lastMonth: lastMonthOf(obj(a.year)) },
    notes: list(a.notes).filter((n): n is string => typeof n === 'string' && n.trim() !== ''),
  }
}

/* ---------- calls ---------- */

const q = (lang: string) => `lang=${encodeURIComponent(lang)}`

export async function loadCo2Sites(http: Pick<HttpClient, 'get'>, lang: string): Promise<Co2SiteSummary[]> {
  return siteSummaries(await http.get<unknown>(`/web/co2/sites?${q(lang)}`))
}

export async function loadCo2Site(http: Pick<HttpClient, 'get'>, id: number, lang: string): Promise<Co2Site> {
  return co2SiteOf(await http.get<unknown>(`/web/co2/sites/${id}?${q(lang)}`), id)
}

export function saveFactors(http: Pick<HttpClient, 'put'>, siteId: number, factors: FactorWrite[], lang: string): Promise<unknown> {
  return http.put<unknown>(`/web/co2/sites/${siteId}/factors?${q(lang)}`, factors)
}

export async function previewSetup(http: Pick<HttpClient, 'post'>, siteId: number, rowIds: number[], lang: string): Promise<SetupPreviewItem[]> {
  return previewOf(await http.post<unknown>(`/web/co2/sites/${siteId}/setup/preview?${q(lang)}`, { rowIds }))
}

export async function runSetup(http: Pick<HttpClient, 'post'>, siteId: number, rowIds: number[], lang: string): Promise<SetupResult> {
  return setupResultOf(await http.post<unknown>(`/web/co2/sites/${siteId}/setup?${q(lang)}`, { rowIds }))
}

/** "Zählt zur Summe" of one row (written on its Data object). */
export function setCountsToTotal(http: Pick<HttpClient, 'put'>, rowId: number, value: boolean, lang: string): Promise<unknown> {
  return http.put<unknown>(`/web/rows/${rowId}/counts-to-total?${q(lang)}`, { value })
}

/** "Zählt zur Summe" of several rows of a site. */
export function setCountsToTotalBulk(http: Pick<HttpClient, 'put'>, siteId: number, items: { rowId: number; value: boolean }[], lang: string): Promise<unknown> {
  return http.put<unknown>(`/web/co2/sites/${siteId}/counts-to-total?${q(lang)}`, items)
}

/** The medium of one row (written on its Data object); a `DataMedium` name. */
export function setMedium(http: Pick<HttpClient, 'put'>, rowId: number, medium: string, lang: string): Promise<unknown> {
  return http.put<unknown>(`/web/rows/${rowId}/medium?${q(lang)}`, { medium })
}

/** The medium of several rows of a site, all or nothing. */
export function setMediumBulk(http: Pick<HttpClient, 'put'>, siteId: number, items: { rowId: number; medium: string }[], lang: string): Promise<unknown> {
  return http.put<unknown>(`/web/co2/sites/${siteId}/medium?${q(lang)}`, items)
}

export async function loadTargets(http: Pick<HttpClient, 'get'>, rowId: number, lang: string): Promise<RowTargets> {
  return rowTargetsOf(await http.get<unknown>(`/web/targets/rows/${rowId}?${q(lang)}`))
}

export function saveTargets(http: Pick<HttpClient, 'put'>, rowId: number, targets: Target[], lang: string): Promise<unknown> {
  return http.put<unknown>(`/web/targets/rows/${rowId}?${q(lang)}`, { targets })
}

/** The comparison; `medium` and `normalisedRowId` are only sent when given. */
export async function compare(http: Pick<HttpClient, 'post'>, request: CompareRequest, lang: string): Promise<CompareResult> {
  const body: CompareRequest = { objectId: request.objectId, kind: request.kind, year: request.year }
  if (request.medium) body.medium = request.medium
  if (request.normalisedRowId != null) body.normalisedRowId = request.normalisedRowId
  return compareResultOf(await http.post<unknown>(`/web/targets/compare?${q(lang)}`, body))
}
