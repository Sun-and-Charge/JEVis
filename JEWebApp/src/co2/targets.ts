/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { Target, TargetMode } from '../api/co2'
import { parseUserNumber } from '../edit/edit'

/*
 * Editor of the attribute "Targets" of a data row (R17, docs/CO2-TARGETS.md 1.3): one line per year with the mode
 * (reduction against a base year in percent, or an absolute value in the row's unit). Unknown keys of a stored
 * target are kept; the checks are those of the server (year 2000–2100, one per year, percent −100…100, value ≥ 0,
 * base year before the year).
 */

export interface TargetDraft {
  /** the stored target (unknown keys are sent back), null for a new line */
  original: Target | null
  year: string
  mode: TargetMode
  baseYear: string
  percent: string
  value: string
}

const numText = (v: unknown, locale: string) =>
  typeof v === 'number' && Number.isFinite(v) ? new Intl.NumberFormat(locale, { maximumFractionDigits: 6, useGrouping: false }).format(v) : ''

export function targetDrafts(targets: readonly Target[], locale: string): TargetDraft[] {
  return targets.map((t) => ({
    original: t,
    year: String(t.year),
    mode: t.mode === 'ABSOLUTE' ? 'ABSOLUTE' : 'REDUCTION',
    baseYear: typeof t.baseYear === 'number' ? String(t.baseYear) : '',
    percent: numText(t.percent, locale),
    value: numText(t.value, locale),
  }))
}

/** A new line: the year after the last one (else the current year), reduction against the year before. */
export function newTargetDraft(existing: readonly TargetDraft[], currentYear: number): TargetDraft {
  const years = existing.map((d) => Number(d.year)).filter((y) => Number.isInteger(y))
  const year = years.length ? Math.max(...years) + 1 : currentYear
  return { original: null, year: String(year), mode: 'REDUCTION', baseYear: String(year - 1), percent: '', value: '' }
}

export type TargetProblem = { key: string; values?: Record<string, unknown> }

const KNOWN = ['year', 'mode', 'baseYear', 'percent', 'value']

function intOf(text: string): number | null {
  const s = text.trim()
  return /^\d{1,4}$/.test(s) ? Number(s) : null
}

/** The targets to write (sorted by year), or the problems per line (1-based). */
export function targetsFromDrafts(drafts: readonly TargetDraft[], locale: string): { targets: Target[] } | { problems: TargetProblem[] } {
  const problems: TargetProblem[] = []
  const out: Target[] = []
  const years = new Set<number>()
  drafts.forEach((d, i) => {
    const row = i + 1
    const year = intOf(d.year)
    if (year === null || year < 2000 || year > 2100) {
      problems.push({ key: 'targets.problem.year', values: { row } })
      return
    }
    if (years.has(year)) problems.push({ key: 'targets.problem.twice', values: { year } })
    years.add(year)
    const baseText = d.baseYear.trim()
    const baseYear = baseText ? intOf(baseText) : null
    if (baseText && (baseYear === null || baseYear < 2000 || baseYear >= year)) problems.push({ key: 'targets.problem.baseYear', values: { row } })
    /* unknown keys of the stored target stay; the known ones are rebuilt */
    const rest: Record<string, unknown> = {}
    for (const [k, v] of Object.entries(d.original ?? {})) if (!KNOWN.includes(k)) rest[k] = v
    if (d.mode === 'REDUCTION') {
      if (baseYear === null && !baseText) problems.push({ key: 'targets.problem.baseYearRequired', values: { row } })
      const percent = parseUserNumber(d.percent, locale)
      if (percent === null || percent < -100 || percent > 100) problems.push({ key: 'targets.problem.percent', values: { row } })
      else if (baseYear !== null) out.push({ ...rest, year, mode: 'REDUCTION', baseYear, percent })
    } else {
      const value = parseUserNumber(d.value, locale)
      if (value === null || value < 0) problems.push({ key: 'targets.problem.value', values: { row } })
      else out.push({ ...rest, year, mode: 'ABSOLUTE', value, ...(baseYear !== null ? { baseYear } : {}) })
    }
  })
  if (problems.length) return { problems }
  return { targets: out.sort((a, b) => a.year - b.year) }
}

/** The drafts differ from the stored targets. */
export function targetsDirty(drafts: readonly TargetDraft[], stored: readonly Target[], locale: string): boolean {
  const now = targetDrafts(stored, locale)
  if (now.length !== drafts.length) return true
  return drafts.some((d, i) => {
    const s = now[i]
    return d.year !== s.year || d.mode !== s.mode || d.baseYear !== s.baseYear || (d.mode === 'REDUCTION' ? d.percent !== s.percent : d.value !== s.value)
  })
}
