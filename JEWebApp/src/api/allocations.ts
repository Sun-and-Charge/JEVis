/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/*
 * R19 part 1: allocation of a consumption row by area or percentage ("Umlage", docs/R19-ALLOCATION-GROUPS-SAVINGS.md
 * 1.3 and "As built"). All calls carry `lang`; errors are `{ messages, code? }`. Answers are normalised here so the
 * views work with complete objects.
 */

export type AllocationBasis = 'AREA' | 'PERCENT'
export type AllocationStatus = 'OK' | 'CHANGED' | 'BROKEN'

export interface RowRef {
  id: number
  name: string | null
  unit: string | null
}

export interface ShareStep {
  /** yyyy-MM-dd, null = from the beginning */
  validFrom: string | null
  percent: number | null
}

export interface AllocationSummary {
  id: number
  name: string
  source: RowRef | null
  basis: AllocationBasis
  targets: number
  rest: boolean
  enabled: boolean
  status: AllocationStatus
}

export interface AllocationTarget {
  key: string
  name: string
  area: RowRef | null
  percent: number | null
  output: number | null
  outputClean: number | null
  calc: number | null
  share: ShareStep[]
}

export interface AllocationRest {
  name: string
  output: number | null
  outputClean: number | null
  calc: number | null
  share: ShareStep[]
}

export interface Allocation {
  id: number
  name: string
  source: RowRef | null
  basis: AllocationBasis
  total: RowRef | null
  targets: AllocationTarget[]
  rest: AllocationRest | null
  dataDir: number | null
  enabled: boolean
  status: AllocationStatus
  canWrite: boolean
  canDelete: boolean
  version: string | null
}

export interface AreaRow {
  id: number
  name: string
  path: string
  unit: string | null
  value: number | null
  validFrom: string | null
}

export interface AreaSuggestion {
  buildingId: number
  name: string
  value: number | null
}

export interface AreaChoices {
  areas: AreaRow[]
  suggestions: AreaSuggestion[]
}

export interface NewArea {
  name: string
  value: number
  /** yyyy-MM-dd */
  validFrom: string
}

/** A target of a request: AREA with `area` (row id) or `newArea`, PERCENT with `percent`; `key` keeps a target on PUT. */
export interface AllocationTargetRequest {
  key?: string
  name: string
  area?: number
  newArea?: NewArea
  percent?: number
}

export interface AllocationRequest {
  name: string
  source: number
  basis: AllocationBasis
  total?: number
  /** a new total area row created on save (AREA only, instead of `total`) */
  totalNew?: NewArea
  targets: AllocationTargetRequest[]
}

export interface CodeMessage {
  code: string
  message: string
}

export interface PreviewObject {
  action: 'CREATE' | 'UPDATE' | string
  kind: string
  name: string
  path: string
}

export interface AllocationPreview {
  shares: { key: string; name: string; history: ShareStep[] }[]
  rest: { name: string; history: ShareStep[] } | null
  unit: string | null
  warnings: CodeMessage[]
  problems: CodeMessage[]
  objects: PreviewObject[]
}

/* ---------- normalisation ---------- */

const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)
const str = (v: unknown): string | null => (typeof v === 'string' && v.trim() !== '' ? v : null)
const obj = (v: unknown): Record<string, unknown> => (v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {})
const list = (v: unknown): unknown[] => (Array.isArray(v) ? v : [])
const basisOf = (v: unknown): AllocationBasis => (v === 'PERCENT' ? 'PERCENT' : 'AREA')
const statusOf = (v: unknown): AllocationStatus => (v === 'CHANGED' || v === 'BROKEN' ? v : 'OK')

export function rowRefOf(v: unknown): RowRef | null {
  const o = obj(v)
  const id = num(o.id)
  return id === null ? null : { id, name: str(o.name), unit: str(o.unit) }
}

export function sharesOf(v: unknown): ShareStep[] {
  return list(v)
    .map(obj)
    .map((s) => ({ validFrom: str(s.validFrom), percent: num(s.percent) }))
}

export function codeMessagesOf(v: unknown): CodeMessage[] {
  return list(v).flatMap((x) => {
    if (typeof x === 'string') return [{ code: x, message: x }]
    const o = obj(x)
    const code = str(o.code)
    const message = str(o.message)
    return code || message ? [{ code: code ?? '', message: message ?? code ?? '' }] : []
  })
}

export function allocationSummariesOf(answer: unknown): AllocationSummary[] {
  return list(obj(answer).allocations)
    .map(obj)
    .filter((a) => num(a.id) !== null)
    .map((a) => ({
      id: a.id as number,
      name: str(a.name) ?? String(a.id),
      source: rowRefOf(a.source),
      basis: basisOf(a.basis),
      targets: num(a.targets) ?? 0,
      rest: a.rest === true,
      enabled: a.enabled !== false,
      status: statusOf(a.status),
    }))
}

export function allocationOf(answer: unknown): Allocation {
  const a = obj(answer)
  const restRaw = a.rest && typeof a.rest === 'object' ? obj(a.rest) : null
  return {
    id: num(a.id) ?? 0,
    name: str(a.name) ?? '',
    source: rowRefOf(a.source),
    basis: basisOf(a.basis),
    total: rowRefOf(a.total),
    targets: list(a.targets)
      .map(obj)
      .map((t, i) => ({
        key: str(t.key) ?? 't' + (i + 1),
        name: str(t.name) ?? '',
        area: rowRefOf(t.area),
        percent: num(t.percent),
        output: num(t.output),
        outputClean: num(t.outputClean),
        calc: num(t.calc),
        share: sharesOf(t.share),
      })),
    rest: restRaw
      ? { name: str(restRaw.name) ?? '', output: num(restRaw.output), outputClean: num(restRaw.outputClean), calc: num(restRaw.calc), share: sharesOf(restRaw.share) }
      : null,
    dataDir: num(a.dataDir),
    enabled: a.enabled !== false,
    status: statusOf(a.status),
    canWrite: a.canWrite === true,
    canDelete: a.canDelete === true,
    version: str(a.version),
  }
}

export function areaChoicesOf(answer: unknown): AreaChoices {
  const a = obj(answer)
  return {
    areas: list(a.areas)
      .map(obj)
      .filter((r) => num(r.id) !== null)
      .map((r) => ({ id: r.id as number, name: str(r.name) ?? String(r.id), path: str(r.path) ?? '', unit: str(r.unit), value: num(r.value), validFrom: str(r.validFrom) })),
    suggestions: list(a.suggestions)
      .map(obj)
      .filter((s) => num(s.buildingId) !== null)
      .map((s) => ({ buildingId: s.buildingId as number, name: str(s.name) ?? '', value: num(s.value) })),
  }
}

export function allocationPreviewOf(answer: unknown): AllocationPreview {
  const a = obj(answer)
  const rest = a.rest && typeof a.rest === 'object' ? obj(a.rest) : null
  return {
    shares: list(a.shares)
      .map(obj)
      .map((s, i) => ({ key: str(s.key) ?? 't' + (i + 1), name: str(s.name) ?? '', history: sharesOf(s.history) })),
    rest: rest ? { name: str(rest.name) ?? '', history: sharesOf(rest.history) } : null,
    unit: str(a.unit),
    warnings: codeMessagesOf(a.warnings),
    problems: codeMessagesOf(a.problems),
    objects: list(a.objects)
      .map(obj)
      .map((o) => ({ action: str(o.action) ?? '', kind: str(o.kind) ?? '', name: str(o.name) ?? '', path: str(o.path) ?? '' })),
  }
}

/* ---------- calls ---------- */

const q = (lang: string) => `lang=${encodeURIComponent(lang)}`

export async function loadAllocations(http: Pick<HttpClient, 'get'>, siteId: number, lang: string): Promise<AllocationSummary[]> {
  return allocationSummariesOf(await http.get<unknown>(`/web/allocations?site=${siteId}&${q(lang)}`))
}

export async function loadAllocation(http: Pick<HttpClient, 'get'>, id: number, lang: string): Promise<Allocation> {
  return allocationOf(await http.get<unknown>(`/web/allocations/${id}?${q(lang)}`))
}

export async function loadAreaChoices(http: Pick<HttpClient, 'get'>, siteId: number, lang: string): Promise<AreaChoices> {
  return areaChoicesOf(await http.get<unknown>(`/web/allocations/areas?site=${siteId}&${q(lang)}`))
}

export async function previewAllocation(http: Pick<HttpClient, 'post'>, request: AllocationRequest, lang: string, signal?: AbortSignal): Promise<AllocationPreview> {
  return allocationPreviewOf(await http.post<unknown>(`/web/allocations/preview?${q(lang)}`, request, signal))
}

export async function createAllocation(http: Pick<HttpClient, 'post'>, request: AllocationRequest, lang: string): Promise<Allocation> {
  return allocationOf(await http.post<unknown>(`/web/allocations?${q(lang)}`, request))
}

export async function updateAllocation(http: Pick<HttpClient, 'put'>, id: number, version: string, request: AllocationRequest, lang: string): Promise<Allocation> {
  return allocationOf(await http.put<unknown>(`/web/allocations/${id}?${q(lang)}`, { version, ...request }))
}

export function deleteAllocation(http: Pick<HttpClient, 'delete'>, id: number, version: string, deleteRows: boolean, lang: string): Promise<void> {
  return http.delete<void>(`/web/allocations/${id}?version=${encodeURIComponent(version)}&deleteRows=${deleteRows}&${q(lang)}`)
}
