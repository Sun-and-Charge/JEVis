/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'
import { codeMessagesOf, rowRefOf, type RowRef } from './allocations'
import type { CompareStatus } from './co2'

/*
 * R19 part 2: freely named object groups stored as a sum row, and their comparison (docs/R19-ALLOCATION-GROUPS-SAVINGS.md
 * 2.3 and "As built"). All calls carry `lang`; errors are `{ messages, code?, units? }`.
 */

export type GroupStatus = 'OK' | 'CHANGED' | 'BROKEN'
export type MemberKind = 'ROW' | 'OBJECT'
/** period of the sum row (JECalc's names) */
export const GROUP_AGGREGATIONS = ['QUARTER_HOURLY', 'HOURLY', 'DAILY', 'MONTHLY'] as const
export type GroupAggregation = (typeof GROUP_AGGREGATIONS)[number]

export interface GroupSummary {
  id: number
  name: string
  medium: string | null
  unit: string | null
  members: number
  rows: number
  area: number | null
  output: number | null
  status: GroupStatus
}

export interface GroupMember {
  id: number
  kind: MemberKind
  name: string | null
  path: string | null
  jevisClass: string | null
  missing: boolean
}

export interface ResolvedRow {
  id: number
  name: string
  medium: string | null
  unit: string | null
  /** unit factor to the group's unit, null if it does not convert */
  factor: number | null
  /** members the row comes from */
  members: number[]
}

export interface GroupNote {
  code: string
  rowId: number | null
  memberId: number | null
  message: string
}

export interface GroupProblem {
  code: string
  message: string
  units?: string[]
}

export interface Group {
  id: number
  name: string
  medium: string | null
  unit: string | null
  aggregation: string | null
  members: GroupMember[]
  hiddenMembers: number
  area: RowRef | null
  resolved: ResolvedRow[]
  output: number | null
  outputClean: number | null
  calc: number | null
  scope: number | null
  status: GroupStatus
  added: number[]
  removed: number[]
  notes: GroupNote[]
  problems: GroupProblem[]
  resolvedAt: string | null
  enabled: boolean
  canWrite: boolean
  canDelete: boolean
  version: string | null
}

export interface GroupRequest {
  name: string
  medium?: string
  unit?: string
  aggregation?: string
  members: { id: number; kind: MemberKind }[]
  area?: number
  /** organisation or building the group belongs to (create only) */
  scope?: number
}

export interface GroupPreview {
  rows: ResolvedRow[]
  unit: string | null
  units: string[]
  aggregation: string | null
  problems: GroupProblem[]
  notes: GroupNote[]
  hiddenMembers: number
}

export type GroupCompareKind = 'CONSUMPTION' | 'CO2'

export interface GroupCompareValues {
  actual: number | null
  previousYear: number | null
  deltaPrevious: number | null
  deltaPreviousPct: number | null
  est: number | null
  status: CompareStatus | null
  rowsWithValue: number | null
  rowCount: number | null
  perArea: number | null
}

export interface GroupCompareMonth extends GroupCompareValues {
  month: string
}

export interface GroupCompareGroup {
  id: number
  name: string
  unit: string | null
  area: { validFrom: string | null; value: number | null }[]
  rowCount: number
  months: GroupCompareMonth[]
  year: GroupCompareValues & { lastMonth: string | null }
}

export interface GroupCompareResult {
  unit: string | null
  kind: GroupCompareKind
  year: number
  perArea: boolean
  groups: GroupCompareGroup[]
  notes: string[]
}

/* ---------- normalisation ---------- */

const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)
const str = (v: unknown): string | null => (typeof v === 'string' && v.trim() !== '' ? v : null)
const obj = (v: unknown): Record<string, unknown> => (v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {})
const list = (v: unknown): unknown[] => (Array.isArray(v) ? v : [])
const ids = (v: unknown): number[] => list(v).flatMap((x) => (typeof x === 'number' && Number.isFinite(x) ? [x] : []))
const statusOf = (v: unknown): GroupStatus => (v === 'CHANGED' || v === 'BROKEN' ? v : 'OK')
const strings = (v: unknown): string[] => list(v).filter((x): x is string => typeof x === 'string')

export function groupSummariesOf(answer: unknown): GroupSummary[] {
  return list(obj(answer).groups)
    .map(obj)
    .filter((g) => num(g.id) !== null)
    .map((g) => ({
      id: g.id as number,
      name: str(g.name) ?? String(g.id),
      medium: str(g.medium),
      unit: str(g.unit),
      members: num(g.members) ?? 0,
      rows: num(g.rows) ?? 0,
      area: num(g.area),
      output: num(g.output),
      status: statusOf(g.status),
    }))
}

export function resolvedRowsOf(v: unknown): ResolvedRow[] {
  return list(v)
    .map(obj)
    .filter((r) => num(r.id) !== null)
    .map((r) => ({ id: r.id as number, name: str(r.name) ?? String(r.id), medium: str(r.medium), unit: str(r.unit), factor: num(r.factor), members: ids(r.members) }))
}

export function groupNotesOf(v: unknown): GroupNote[] {
  return list(v)
    .map(obj)
    .map((n) => ({ code: str(n.code) ?? '', rowId: num(n.rowId), memberId: num(n.memberId), message: str(n.message) ?? str(n.code) ?? '' }))
}

export function groupProblemsOf(v: unknown): GroupProblem[] {
  return codeMessagesOf(v).map((p, i) => {
    const units = strings(obj(list(v)[i]).units)
    return units.length ? { ...p, units } : p
  })
}

export function groupOf(answer: unknown): Group {
  const g = obj(answer)
  return {
    id: num(g.id) ?? 0,
    name: str(g.name) ?? '',
    medium: str(g.medium),
    unit: str(g.unit),
    aggregation: str(g.aggregation),
    members: list(g.members)
      .map(obj)
      .filter((m) => num(m.id) !== null)
      .map((m) => ({
        id: m.id as number,
        kind: m.kind === 'OBJECT' ? 'OBJECT' : 'ROW',
        name: str(m.name),
        path: str(m.path),
        jevisClass: str(m.jevisClass),
        missing: m.missing === true,
      })),
    hiddenMembers: num(g.hiddenMembers) ?? 0,
    area: rowRefOf(g.area),
    resolved: resolvedRowsOf(g.resolved),
    output: num(g.output),
    outputClean: num(g.outputClean),
    calc: num(g.calc),
    scope: num(g.scope),
    status: statusOf(g.status),
    added: ids(g.added),
    removed: ids(g.removed),
    notes: groupNotesOf(g.notes),
    problems: groupProblemsOf(g.problems),
    resolvedAt: str(g.resolvedAt),
    enabled: g.enabled !== false,
    canWrite: g.canWrite === true,
    canDelete: g.canDelete === true,
    version: str(g.version),
  }
}

export function groupPreviewOf(answer: unknown): GroupPreview {
  const a = obj(answer)
  return {
    rows: resolvedRowsOf(a.rows),
    unit: str(a.unit),
    units: strings(a.units),
    aggregation: str(a.aggregation),
    problems: groupProblemsOf(a.problems),
    notes: groupNotesOf(a.notes),
    hiddenMembers: num(a.hiddenMembers) ?? 0,
  }
}

function compareValuesOf(v: unknown): GroupCompareValues {
  const m = obj(v)
  return {
    actual: num(m.actual),
    previousYear: num(m.previousYear),
    deltaPrevious: num(m.deltaPrevious),
    deltaPreviousPct: num(m.deltaPreviousPct),
    est: num(m.est),
    status: m.status === 'RUNNING' || m.status === 'INCOMPLETE' ? m.status : null,
    rowsWithValue: num(m.rowsWithValue),
    rowCount: num(m.rowCount),
    perArea: num(m.perArea),
  }
}

export function groupCompareOf(answer: unknown): GroupCompareResult {
  const a = obj(answer)
  return {
    unit: str(a.unit),
    kind: a.kind === 'CO2' ? 'CO2' : 'CONSUMPTION',
    year: num(a.year) ?? new Date().getFullYear(),
    perArea: a.perArea === true,
    groups: list(a.groups)
      .map(obj)
      .filter((g) => num(g.id) !== null)
      .map((g) => {
        const year = obj(g.year)
        const last = year.lastMonth
        return {
          id: g.id as number,
          name: str(g.name) ?? String(g.id),
          unit: str(g.unit),
          area: list(g.area)
            .map(obj)
            .map((x) => ({ validFrom: str(x.validFrom), value: num(x.value) })),
          rowCount: num(g.rowCount) ?? 0,
          months: list(g.months)
            .map(obj)
            .filter((m) => typeof m.month === 'string' && /^\d{4}-\d{2}/.test(m.month))
            .map((m) => ({ month: (m.month as string).slice(0, 7), ...compareValuesOf(m) }))
            .sort((x, y) => x.month.localeCompare(y.month)),
          year: { ...compareValuesOf(year), lastMonth: typeof last === 'string' && /^\d{4}-\d{2}/.test(last) ? last.slice(0, 7) : null },
        }
      }),
    notes: strings(a.notes).filter((n) => n.trim() !== ''),
  }
}

/* ---------- calls ---------- */

const q = (lang: string) => `lang=${encodeURIComponent(lang)}`

export async function loadGroups(http: Pick<HttpClient, 'get'>, scope: number, lang: string): Promise<GroupSummary[]> {
  return groupSummariesOf(await http.get<unknown>(`/web/groups?scope=${scope}&${q(lang)}`))
}

export async function loadGroup(http: Pick<HttpClient, 'get'>, id: number, lang: string): Promise<Group> {
  return groupOf(await http.get<unknown>(`/web/groups/${id}?${q(lang)}`))
}

export async function previewGroup(http: Pick<HttpClient, 'post'>, request: GroupRequest, lang: string, signal?: AbortSignal): Promise<GroupPreview> {
  return groupPreviewOf(await http.post<unknown>(`/web/groups/preview?${q(lang)}`, request, signal))
}

export async function createGroup(http: Pick<HttpClient, 'post'>, request: GroupRequest, lang: string): Promise<Group> {
  return groupOf(await http.post<unknown>(`/web/groups?${q(lang)}`, request))
}

export async function updateGroup(http: Pick<HttpClient, 'put'>, id: number, version: string, request: GroupRequest, lang: string): Promise<Group> {
  return groupOf(await http.put<unknown>(`/web/groups/${id}?${q(lang)}`, { version, ...request }))
}

export async function syncGroup(http: Pick<HttpClient, 'post'>, id: number, version: string, lang: string): Promise<Group> {
  return groupOf(await http.post<unknown>(`/web/groups/${id}/sync?${q(lang)}`, { version }))
}

export function deleteGroup(http: Pick<HttpClient, 'delete'>, id: number, version: string, deleteRows: boolean, lang: string): Promise<void> {
  return http.delete<void>(`/web/groups/${id}?version=${encodeURIComponent(version)}&deleteRows=${deleteRows}&${q(lang)}`)
}

export async function compareGroups(
  http: Pick<HttpClient, 'post'>,
  request: { groupIds: number[]; year: number; kind: GroupCompareKind; perArea: boolean },
  lang: string,
): Promise<GroupCompareResult> {
  return groupCompareOf(await http.post<unknown>(`/web/groups/compare?${q(lang)}`, request))
}
