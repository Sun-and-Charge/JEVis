/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/*
 * R07: merged series of a meter ("Zusammengeführte Reihe", docs/CANONICAL-SERIES.md section 12): several sources
 * (rows and invoices) by priority and validity into one output row. All calls carry `lang`; errors are
 * `{ messages, code? }` (codes DEFINITION, RANGE, NAME_EXISTS). Answers are normalised here.
 */

export const MERGE_PERIODS = ['PT15M', 'PT1H', 'P1D', 'P1M'] as const
export type MergePeriod = (typeof MERGE_PERIODS)[number]
export type MergeSourceType = 'ROW' | 'INVOICE'

export interface MergeSourceDef {
  key: string
  label?: string | null
  type: MergeSourceType
  row?: number | null
  directory?: number | null
  meterPoint?: string | null
  /** yyyy-MM-dd */
  from?: string | null
  until?: string | null
  factor?: number | null
}

export interface MergeDefinition {
  period: MergePeriod
  unit: string
  start?: string | null
  sources: MergeSourceDef[]
}

export interface MergeSource extends MergeSourceDef {
  label: string | null
  name: string | null
  path: string | null
  missing: boolean
}

export interface MergeSummary {
  id: number
  name: string
  parent: number | null
  parentName: string | null
  period: string | null
  unit: string | null
  sources: number
  enabled: boolean
  status: string | null
  output: number | null
}

export interface Merge {
  id: number
  name: string
  parent: number | null
  parentName: string | null
  parentClass: string | null
  valid: boolean
  period: MergePeriod | null
  unit: string | null
  start: string | null
  sources: MergeSource[]
  waitHours: number
  enabled: boolean
  status: string | null
  statusAt: string | null
  output: number | null
  outputClean: number | null
  canWrite: boolean
  canDelete: boolean
  version: string
}

export interface MergeMarkSource {
  key: string
  label?: string | null
  share: number
}

export interface MergePreviewValue {
  ts: string
  value: number | null
  note: string | null
  provisional: boolean
  sources: MergeMarkSource[]
  text: string | null
}

export interface MergeShare {
  key: string
  label: string
  amount: number
  share: number | null
}

export interface MergeWarning {
  code: string
  key: string | null
  text: string
}

export interface MergePreview {
  period: string
  unit: string | null
  from: string
  to: string
  values: MergePreviewValue[]
  gaps: number
  provisional: number
  total: number
  shares: MergeShare[]
  warnings: MergeWarning[]
}

export interface MergePreviewRequest {
  definition: MergeDefinition
  from?: string
  to?: string
  waitHours?: number
  parent?: number
}

export interface MergeRequest {
  name: string
  definition: MergeDefinition
  waitHours: number
  enabled: boolean
  /** create only */
  parent?: number
  takeOverTotal?: boolean
}

export type ShareBy = 'MONTH' | 'YEAR'

export interface ShareLine {
  period: string | null
  total: number
  values: number
  amounts: Record<string, number>
  shares: Record<string, number | null>
}

export interface MergeShares {
  id: number
  unit: string | null
  by: ShareBy
  sources: { key: string; label: string }[]
  lines: ShareLine[]
  total: ShareLine
}

/* ---------- normalisation ---------- */

const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)
const str = (v: unknown): string | null => (typeof v === 'string' && v.trim() !== '' ? v : null)
const obj = (v: unknown): Record<string, unknown> => (v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {})
const list = (v: unknown): unknown[] => (Array.isArray(v) ? v : [])
const periodOf = (v: unknown): MergePeriod | null => ((MERGE_PERIODS as readonly unknown[]).includes(v) ? (v as MergePeriod) : null)

export function mergeSummariesOf(answer: unknown): MergeSummary[] {
  return list(obj(answer).merges)
    .map(obj)
    .filter((m) => num(m.id) !== null)
    .map((m) => ({
      id: m.id as number,
      name: str(m.name) ?? String(m.id),
      parent: num(m.parent),
      parentName: str(m.parentName),
      period: str(m.period),
      unit: str(m.unit),
      sources: num(m.sources) ?? 0,
      enabled: m.enabled === true,
      status: str(m.status),
      output: num(m.output),
    }))
}

export function mergeSourceOf(v: unknown): MergeSource {
  const s = obj(v)
  return {
    key: str(s.key) ?? '',
    label: str(s.label),
    type: s.type === 'INVOICE' ? 'INVOICE' : 'ROW',
    row: num(s.row),
    directory: num(s.directory),
    meterPoint: str(s.meterPoint),
    from: str(s.from),
    until: str(s.until),
    factor: num(s.factor),
    name: str(s.name),
    path: str(s.path),
    missing: s.missing === true,
  }
}

export function mergeOf(answer: unknown): Merge {
  const m = obj(answer)
  return {
    id: num(m.id) ?? 0,
    name: str(m.name) ?? '',
    parent: num(m.parent),
    parentName: str(m.parentName),
    parentClass: str(m.parentClass),
    valid: m.valid !== false,
    period: periodOf(m.period),
    unit: str(m.unit),
    start: str(m.start),
    sources: list(m.sources).map(mergeSourceOf),
    waitHours: num(m.waitHours) ?? 48,
    enabled: m.enabled === true,
    status: str(m.status),
    statusAt: str(m.statusAt),
    output: num(m.output),
    outputClean: num(m.outputClean),
    canWrite: m.canWrite === true,
    canDelete: m.canDelete === true,
    version: str(m.version) ?? '',
  }
}

export function markSourcesOf(v: unknown): MergeMarkSource[] {
  return list(v)
    .map(obj)
    .filter((s) => str(s.key) !== null && num(s.share) !== null)
    .map((s) => ({ key: s.key as string, label: str(s.label), share: s.share as number }))
}

export function mergePreviewOf(answer: unknown): MergePreview {
  const p = obj(answer)
  return {
    period: str(p.period) ?? '',
    unit: str(p.unit),
    from: str(p.from) ?? '',
    to: str(p.to) ?? '',
    values: list(p.values)
      .map(obj)
      .map((v) => {
        const mark = obj(v.mark)
        return {
          ts: str(v.ts) ?? '',
          value: num(v.value),
          note: str(v.note),
          provisional: v.provisional === true,
          sources: markSourcesOf(mark.sources),
          text: str(mark.text),
        }
      }),
    gaps: num(p.gaps) ?? 0,
    provisional: num(p.provisional) ?? 0,
    total: num(p.total) ?? 0,
    shares: list(p.shares)
      .map(obj)
      .map((s) => ({ key: str(s.key) ?? '', label: str(s.label) ?? str(s.key) ?? '', amount: num(s.amount) ?? 0, share: num(s.share) })),
    warnings: list(p.warnings)
      .map(obj)
      .map((w) => ({ code: str(w.code) ?? '', key: str(w.key), text: str(w.text) ?? str(w.code) ?? '' })),
  }
}

function shareLineOf(v: unknown): ShareLine {
  const l = obj(v)
  const amounts: Record<string, number> = {}
  for (const [k, a] of Object.entries(obj(l.amounts))) amounts[k] = num(a) ?? 0
  const shares: Record<string, number | null> = {}
  for (const [k, s] of Object.entries(obj(l.shares))) shares[k] = num(s)
  return { period: str(l.period), total: num(l.total) ?? 0, values: num(l.values) ?? 0, amounts, shares }
}

export function mergeSharesOf(answer: unknown): MergeShares {
  const s = obj(answer)
  return {
    id: num(s.id) ?? 0,
    unit: str(s.unit),
    by: s.by === 'YEAR' ? 'YEAR' : 'MONTH',
    sources: list(s.sources)
      .map(obj)
      .filter((x) => str(x.key) !== null)
      .map((x) => ({ key: x.key as string, label: str(x.label) ?? (x.key as string) })),
    lines: list(s.lines).map(shareLineOf),
    total: shareLineOf(s.total),
  }
}

/* ---------- calls ---------- */

const q = (lang: string) => `lang=${encodeURIComponent(lang)}`

export async function loadMerges(http: Pick<HttpClient, 'get'>, scope: number | null, lang: string): Promise<MergeSummary[]> {
  return mergeSummariesOf(await http.get<unknown>(`/web/merges?${scope !== null ? `scope=${scope}&` : ''}${q(lang)}`))
}

export async function loadMerge(http: Pick<HttpClient, 'get'>, id: number, lang: string): Promise<Merge> {
  return mergeOf(await http.get<unknown>(`/web/merges/${id}?${q(lang)}`))
}

export async function previewMerge(http: Pick<HttpClient, 'post'>, request: MergePreviewRequest, lang: string, signal?: AbortSignal): Promise<MergePreview> {
  return mergePreviewOf(await http.post<unknown>(`/web/merges/preview?${q(lang)}`, request, signal))
}

export async function createMerge(http: Pick<HttpClient, 'post'>, request: MergeRequest, lang: string): Promise<Merge> {
  return mergeOf(await http.post<unknown>(`/web/merges?${q(lang)}`, request))
}

export async function updateMerge(http: Pick<HttpClient, 'put'>, id: number, version: string, request: MergeRequest, lang: string): Promise<Merge> {
  const { parent: _parent, takeOverTotal: _take, ...rest } = request
  return mergeOf(await http.put<unknown>(`/web/merges/${id}?${q(lang)}`, { version, ...rest }))
}

export function deleteMerge(http: Pick<HttpClient, 'delete'>, id: number, version: string, lang: string): Promise<void> {
  return http.delete<void>(`/web/merges/${id}?version=${encodeURIComponent(version)}&${q(lang)}`)
}

export function sharesPath(id: number, by: ShareBy, lang: string, from?: string | null, to?: string | null, format?: 'csv' | 'xlsx'): string {
  const parts = [`by=${by}`]
  if (from) parts.push(`from=${encodeURIComponent(from)}`)
  if (to) parts.push(`to=${encodeURIComponent(to)}`)
  if (format) parts.push(`format=${format}`)
  parts.push(q(lang))
  return `/web/merges/${id}/shares?${parts.join('&')}`
}

export async function loadMergeShares(http: Pick<HttpClient, 'get'>, id: number, by: ShareBy, lang: string, from?: string | null, to?: string | null): Promise<MergeShares> {
  return mergeSharesOf(await http.get<unknown>(sharesPath(id, by, lang, from, to)))
}

export function downloadMergeShares(http: Pick<HttpClient, 'getBlob'>, id: number, by: ShareBy, format: 'csv' | 'xlsx', lang: string, from?: string | null, to?: string | null): Promise<Blob> {
  return http.getBlob(sharesPath(id, by, lang, from, to, format))
}
