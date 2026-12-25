/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { Allocation, AllocationBasis, AllocationRequest, AllocationTargetRequest, ShareStep } from '../api/allocations'
import { formatNumber } from '../analysis/format'
import { parseUserNumber } from '../edit/edit'

/*
 * "Analysen und Kennzahlen → Umlagen" (R19 part 1): the share table (one column per valid-from date of the area rows,
 * a share holds until the next date), the wizard's draft and its request, and the client checks before a preview.
 */

/* ---------- share table ---------- */

export interface ShareSeries {
  key: string
  name: string
  history: readonly ShareStep[]
  /** the rest row "Rest / Allgemeinfläche" */
  rest?: boolean
}

export interface ShareTable {
  /** yyyy-MM-dd of the columns; null = from the beginning */
  dates: (string | null)[]
  rows: { key: string; name: string; rest: boolean; percents: (number | null)[] }[]
  /** Σ of all rows per column (100 with a rest row) */
  sums: (number | null)[]
}

const dateRank = (d: string | null) => (d === null ? '' : d)

/** The share of a series at a date: the last step valid at or before the date, null if none. */
export function shareAt(history: readonly ShareStep[], date: string | null): number | null {
  let found: number | null = null
  let foundAt: string | null | undefined
  for (const step of history) {
    if (dateRank(step.validFrom) > dateRank(date)) continue
    if (foundAt === undefined || dateRank(step.validFrom) >= dateRank(foundAt)) {
      found = step.percent
      foundAt = step.validFrom
    }
  }
  return found
}

/** Columns = all valid-from dates of the series (sorted, "from the beginning" first), rows = the series. */
export function shareTable(series: readonly ShareSeries[]): ShareTable {
  const set = new Set<string | null>()
  for (const s of series) for (const step of s.history) set.add(step.validFrom)
  const dates = [...set].sort((a, b) => dateRank(a).localeCompare(dateRank(b)))
  const rows = series.map((s) => ({ key: s.key, name: s.name, rest: !!s.rest, percents: dates.map((d) => shareAt(s.history, d)) }))
  const sums = dates.map((_, i) => {
    const values = rows.map((r) => r.percents[i]).filter((v): v is number => v !== null)
    return values.length ? Math.round(values.reduce((a, b) => a + b, 0) * 1e6) / 1e6 : null
  })
  return { dates, rows, sums }
}

/** The series of a stored allocation (targets, then the rest). */
export function allocationSeries(a: Pick<Allocation, 'targets' | 'rest'>): ShareSeries[] {
  const list: ShareSeries[] = a.targets.map((t) => ({ key: t.key, name: t.name, history: t.share }))
  if (a.rest) list.push({ key: 'rest', name: a.rest.name, history: a.rest.share, rest: true })
  return list
}

/** "12,5 %" (up to two decimals); '' for null. */
export function percentText(v: number | null | undefined, locale: string): string {
  return typeof v === 'number' && Number.isFinite(v) ? `${formatNumber(v, locale, { min: 0, max: 2 })} %` : ''
}

/** Column head: "ab 01.03.2026", or "von Beginn" for null. */
export function dateHead(date: string | null, locale: string, t: (key: string, values?: Record<string, unknown>) => string): string {
  if (date === null) return t('allocations.share.fromStart')
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(date)
  const text = m ? new Intl.DateTimeFormat(locale, { day: '2-digit', month: '2-digit', year: 'numeric', timeZone: 'UTC' }).format(new Date(Date.UTC(+m[1], +m[2] - 1, +m[3]))) : date
  return t('allocations.share.from', { date: text })
}

/* ---------- wizard draft ---------- */

export type AreaMode = 'ROW' | 'NEW'

export interface DraftTarget {
  uid: string
  /** key of a stored target (kept on PUT) */
  key?: string
  name: string
  areaMode: AreaMode
  area: number | null
  newName: string
  newValue: string
  /** yyyy-MM-dd */
  newValidFrom: string
  percent: string
}

export interface AllocationDraft {
  name: string
  source: { id: number; name: string; unit: string | null } | null
  basis: AllocationBasis
  total: number | null
  /** a new total area (AREA only); when set, `total` is ignored */
  totalNew: { name: string; value: string; validFrom: string } | null
  targets: DraftTarget[]
}

export const MAX_TARGETS = 30
export const MAX_NAME = 100

let uidCounter = 0
const newUid = () => `t${++uidCounter}-${Math.random().toString(36).slice(2, 7)}`

export function emptyTarget(name = ''): DraftTarget {
  return { uid: newUid(), name, areaMode: 'ROW', area: null, newName: '', newValue: '', newValidFrom: '', percent: '' }
}

export function emptyDraft(): AllocationDraft {
  return { name: '', source: null, basis: 'AREA', total: null, totalNew: null, targets: [emptyTarget(), emptyTarget()] }
}

/** The draft of a stored allocation (edit). */
export function draftOf(a: Allocation, locale: string): AllocationDraft {
  return {
    name: a.name,
    source: a.source ? { id: a.source.id, name: a.source.name ?? '#' + a.source.id, unit: a.source.unit } : null,
    basis: a.basis,
    total: a.total?.id ?? null,
    totalNew: null,
    targets: a.targets.map((t) => ({
      ...emptyTarget(t.name),
      key: t.key,
      area: t.area?.id ?? null,
      percent: t.percent === null ? '' : formatNumber(t.percent, locale, { min: 0, max: 6 }).replace(/\s/g, ''),
    })),
  }
}

/** The rest of a percentage draft (100 − Σ p), null when a percentage is missing or invalid. */
export function restPercent(draft: Pick<AllocationDraft, 'targets'>, locale: string): number | null {
  let sum = 0
  for (const t of draft.targets) {
    const p = parseUserNumber(t.percent, locale)
    if (p === null) return null
    sum += p
  }
  return Math.round((100 - sum) * 1e6) / 1e6
}

export type DraftResult = { request: AllocationRequest; problems: [] } | { request: null; problems: string[] }

/**
 * The request of a draft and the problems that keep it from a preview (i18n keys with values as `key|value`): name,
 * source, at least one target, unique target names, the area row / new area or the percentage of each target.
 */
export function draftRequest(draft: AllocationDraft, locale: string): DraftResult {
  const problems: string[] = []
  const name = draft.name.trim()
  if (!name) problems.push('allocations.problem.name')
  else if (name.length > MAX_NAME) problems.push('allocations.problem.nameLong')
  if (!draft.source) problems.push('allocations.problem.source')
  if (!draft.targets.length) problems.push('allocations.problem.noTargets')
  if (draft.targets.length > MAX_TARGETS) problems.push('allocations.problem.tooMany')
  const seen = new Set<string>()
  const targets: AllocationTargetRequest[] = []
  for (const [i, t] of draft.targets.entries()) {
    const n = i + 1
    const tName = t.name.trim()
    if (!tName) {
      problems.push(`allocations.problem.targetName|${n}`)
      continue
    }
    if (tName.length > MAX_NAME) problems.push(`allocations.problem.targetNameLong|${n}`)
    const lower = tName.toLocaleLowerCase(locale)
    if (seen.has(lower)) problems.push(`allocations.problem.targetDuplicate|${tName}`)
    seen.add(lower)
    const target: AllocationTargetRequest = { name: tName }
    if (t.key) target.key = t.key
    if (draft.basis === 'AREA') {
      if (t.areaMode === 'ROW') {
        if (t.area === null) problems.push(`allocations.problem.area|${tName}`)
        else target.area = t.area
      } else {
        const value = parseUserNumber(t.newValue, locale)
        if (value === null || !(value > 0)) problems.push(`allocations.problem.newValue|${tName}`)
        if (!/^\d{4}-\d{2}-\d{2}$/.test(t.newValidFrom)) problems.push(`allocations.problem.newValidFrom|${tName}`)
        if (value !== null && value > 0 && /^\d{4}-\d{2}-\d{2}$/.test(t.newValidFrom)) {
          target.newArea = { name: t.newName.trim() || tName, value, validFrom: t.newValidFrom }
        }
      }
    } else {
      const p = parseUserNumber(t.percent, locale)
      if (p === null || !(p > 0) || p > 100) problems.push(`allocations.problem.percent|${tName}`)
      else target.percent = p
    }
    targets.push(target)
  }
  let totalNew: AllocationRequest['totalNew']
  if (draft.basis === 'AREA' && draft.totalNew) {
    const value = parseUserNumber(draft.totalNew.value, locale)
    const dateOk = /^\d{4}-\d{2}-\d{2}$/.test(draft.totalNew.validFrom)
    if (value === null || !(value > 0)) problems.push('allocations.problem.totalValue')
    if (!dateOk) problems.push('allocations.problem.totalValidFrom')
    if (value !== null && value > 0 && dateOk) totalNew = { name: draft.totalNew.name.trim(), value, validFrom: draft.totalNew.validFrom }
  }
  if (draft.basis === 'PERCENT') {
    const rest = restPercent(draft, locale)
    if (rest !== null && rest < 0) problems.push('allocations.problem.over100')
  }
  if (problems.length || !draft.source) return { request: null, problems }
  const request: AllocationRequest = { name, source: draft.source.id, basis: draft.basis, targets }
  if (draft.basis === 'AREA' && totalNew) request.totalNew = totalNew
  else if (draft.basis === 'AREA' && draft.total !== null) request.total = draft.total
  return { request, problems: [] }
}

/** Translates a problem of {@link draftRequest} (`key|value`). */
export function problemText(problem: string, t: (key: string, values?: Record<string, unknown>) => string): string {
  const [key, value] = problem.split('|')
  return t(key, { value: value ?? '' })
}
