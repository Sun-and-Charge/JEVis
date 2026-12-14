/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { DATA_MEDIA, type EmissionFactor, type FactorValue, type FactorWrite, type PlanSuggestion } from '../api/co2'
import { parseUserNumber, writeErrorText } from '../edit/edit'
import { serverMessages } from '../iso/edit'

/*
 * Pure helpers of "Verwaltung → CO₂-Faktoren" (R17, docs/CO2-TARGETS.md 3): media, status badges, the factor
 * editor's drafts and their write, plan suggestions and the name match of action plan media (2.1).
 */

type T = (key: string, values?: Record<string, unknown>) => string

/** Label of a data medium ("Strom"); an unknown name as it is, '–' for none. */
export function mediumLabel(medium: string | null | undefined, t: T): string {
  if (!medium) return '–'
  return (DATA_MEDIA as readonly string[]).includes(medium) ? t('co2.medium.' + medium) : medium
}

/** Media as select options in the order of the enum. */
export function mediumOptions(t: T): { value: string; label: string }[] {
  return DATA_MEDIA.map((m) => ({ value: m, label: t('co2.medium.' + m) }))
}

/* ---------- name match of action plan media (as EmissionFactors.planMedium) ---------- */

const PLAN_NAMES: [string, string[]][] = [
  ['ELECTRICITY', ['strom', 'electricity', 'elektrizitat']],
  ['GAS', ['gas', 'erdgas', 'natural gas']],
  ['HEAT', ['warme', 'fernwarme', 'heat', 'district heating']],
  ['COLD', ['kalte', 'cold', 'cooling']],
  ['OIL', ['heizol', 'ol', 'oil', 'heating oil']],
  ['STEAM', ['dampf', 'steam']],
  ['COMPRESSED_AIR', ['druckluft', 'compressed air']],
  ['WATER', ['wasser', 'water']],
]

/** Lower case without umlauts / accents and surrounding blanks ("Fernwärme" → "fernwarme"). */
export function plainName(name: string): string {
  return name
    .trim()
    .toLowerCase()
    .replace(/ß/g, 'ss')
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/\s+/g, ' ')
}

/** The data medium a plan medium name stands for, null if none (the server decides; this is the display). */
export function planMediumMatch(name: string | null | undefined): string | null {
  if (!name) return null
  const plain = plainName(name)
  for (const [medium, names] of PLAN_NAMES) if (names.includes(plain)) return medium
  return null
}

/* ---------- status badges ---------- */

export type StatusKey = 'OK' | 'MISSING' | 'CHANGED' | 'NO_MEDIUM' | 'NO_FACTOR' | 'NO_ENERGY_UNIT' | 'NESTED' | 'UNKNOWN'

/** Badge of a row status with the class of the shared badge style. */
export function statusBadge(status: string | null | undefined): { key: StatusKey; cls: string } {
  switch (status) {
    case 'OK':
      return { key: 'OK', cls: 'is-done' }
    case 'MISSING':
      return { key: 'MISSING', cls: 'is-inProgress' }
    case 'CHANGED':
      return { key: 'CHANGED', cls: 'is-dueSoon' }
    case 'NO_MEDIUM':
    case 'NO_FACTOR':
    case 'NO_ENERGY_UNIT':
      return { key: status, cls: 'is-unknown' }
    case 'NESTED':
      return { key: 'NESTED', cls: 'is-overdue' }
    default:
      return { key: 'UNKNOWN', cls: 'is-unknown' }
  }
}

/** Rows the wizard works on without a selection: those whose CO₂ row is missing or out of date. */
export const SETUP_STATUSES = ['MISSING', 'CHANGED']

export function isSetupCandidate(status: string | null | undefined): boolean {
  return SETUP_STATUSES.includes(status ?? '')
}

/* ---------- factor values ---------- */

/** "ab 01.01.2026" style date of a yyyy-MM-dd day (the day as written, no time zone shift). */
export function dayText(day: string, locale: string): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(day)
  if (!m) return day
  return new Intl.DateTimeFormat(locale, { day: '2-digit', month: '2-digit', year: 'numeric', timeZone: 'UTC' }).format(new Date(Date.UTC(+m[1], +m[2] - 1, +m[3])))
}

/** A factor value as text: "380 g/kWh"; '–' without a value. */
export function factorValueText(value: number | null | undefined, locale: string, unit = 'g/kWh'): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '–'
  return `${new Intl.NumberFormat(locale, { maximumFractionDigits: 3 }).format(value)} ${unit}`
}

/** The value valid on a day (last value with validFrom ≤ day), null before the first one. */
export function valueAt(values: readonly FactorValue[], day: string): FactorValue | null {
  let found: FactorValue | null = null
  for (const v of [...values].sort((a, b) => a.validFrom.localeCompare(b.validFrom))) if (v.validFrom <= day) found = v
  return found
}

/** Today in the browser as yyyy-MM-dd. */
export function todayDay(now: Date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`
}

/* ---------- factor editor ---------- */

export interface ValueDraft {
  /** the stored validFrom of an existing value, null for a new one */
  original: string | null
  originalValue: number | null
  validFrom: string
  value: string
  deleted: boolean
}

export interface FactorDraft {
  id: number | null
  medium: string
  name: string
  source: string
  values: ValueDraft[]
}

const numberText = (v: number | null, locale: string) => (v == null ? '' : new Intl.NumberFormat(locale, { maximumFractionDigits: 6, useGrouping: false }).format(v))

/** Draft of an existing factor, or of a new one (`null`). */
export function factorDraft(f: EmissionFactor | null, locale: string): FactorDraft {
  if (!f) return { id: null, medium: '', name: '', source: '', values: [newValueDraft()] }
  return {
    id: f.id,
    medium: f.medium ?? '',
    name: f.name,
    source: f.source ?? '',
    values: f.values.map((v) => ({ original: v.validFrom, originalValue: v.value, validFrom: v.validFrom, value: numberText(v.value, locale), deleted: false })),
  }
}

export function newValueDraft(validFrom = ''): ValueDraft {
  return { original: null, originalValue: null, validFrom, value: '', deleted: false }
}

export type FactorProblem = { key: string; values?: Record<string, unknown> }

/**
 * The write of a factor draft: only new and changed values, deleted ones with `delete: true` (a moved date deletes
 * the old sample and writes the new one). Problems (no medium, bad date or value, a date twice) instead.
 */
export function factorWrite(draft: FactorDraft, locale: string): { write: FactorWrite } | { problems: FactorProblem[] } {
  const problems: FactorProblem[] = []
  if (!draft.medium) problems.push({ key: 'co2.problem.medium' })
  const values: FactorWrite['values'] = []
  const days = new Set<string>()
  const kept = draft.values.filter((v) => !v.deleted)
  kept.forEach((v, i) => {
    const row = i + 1
    if (!/^\d{4}-\d{2}-\d{2}$/.test(v.validFrom)) {
      problems.push({ key: 'co2.problem.validFrom', values: { row } })
      return
    }
    const n = parseUserNumber(v.value, locale)
    if (n === null || n < 0) {
      problems.push({ key: 'co2.problem.value', values: { row } })
      return
    }
    if (days.has(v.validFrom)) problems.push({ key: 'co2.problem.twice', values: { day: dayText(v.validFrom, locale) } })
    days.add(v.validFrom)
    if (v.original === v.validFrom && v.originalValue === n) return
    values.push({ validFrom: v.validFrom, value: n })
  })
  if (!kept.length && draft.id === null) problems.push({ key: 'co2.problem.noValue' })
  if (problems.length) return { problems }
  /* deleted values and moved dates: the old sample goes (unless a kept value uses that day again) */
  for (const v of draft.values) {
    if (v.original === null) continue
    const moved = !v.deleted && v.original !== v.validFrom
    if ((v.deleted || moved) && !days.has(v.original)) values.push({ validFrom: v.original, delete: true })
  }
  const write: FactorWrite = { medium: draft.medium, name: draft.name.trim() || undefined, source: draft.source.trim() || undefined, values }
  if (draft.id !== null) write.id = draft.id
  return { write }
}

/* ---------- plan suggestions ---------- */

/** The factor write that takes a plan medium's own factor: kg/kWh → g/kWh, valid from 01.01. of the year. */
export function suggestionWrite(s: PlanSuggestion, year: number, sourceText: string): FactorWrite {
  return {
    medium: s.dataMedium,
    name: s.mediumName,
    source: sourceText,
    values: [{ validFrom: `${year}-01-01`, value: Math.round(s.co2 * 1000 * 1e6) / 1e6 }],
  }
}

/* ---------- errors ---------- */

/** Text of a failed request: the server's `{ messages }` (400), else the general write error. */
export function co2ErrorText(e: unknown, t: T): string {
  const messages = serverMessages(e)
  return messages.length ? messages.join(' ') : writeErrorText(e, t)
}
