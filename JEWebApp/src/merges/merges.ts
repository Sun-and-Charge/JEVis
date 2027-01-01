/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import type { Merge, MergeDefinition, MergeMarkSource, MergePeriod, MergePreviewValue, MergeRequest, MergeSourceDef, MergeSourceType } from '../api/merges'

/*
 * R07: wizard logic of a merged series (docs/CANONICAL-SERIES.md sections 7 and 12): the draft the form edits, its
 * checks (problem keys of the i18n group `merges.problem`), the request, and the texts of the source marks.
 */

export const MAX_SOURCES = 8
export const MAX_NAME = 100
const KEY = /^[A-Za-z0-9_-]{1,12}$/

export interface SourceDraft {
  uid: string
  key: string
  label: string
  type: MergeSourceType
  /** ROW: the clean row */
  row: number | null
  rowName: string | null
  rowUnit: string | null
  /** INVOICE: the invoice folder and the meter point */
  directory: number | null
  directoryName: string | null
  meterPoint: string
  from: string
  until: string
  /** text as typed (decimal comma allowed), empty = unit conversion */
  factor: string
}

export interface MergeDraft {
  name: string
  period: MergePeriod
  unit: string
  start: string
  waitHours: string
  enabled: boolean
  takeOverTotal: boolean
  parent: number | null
  parentName: string | null
  sources: SourceDraft[]
}

let uidSeq = 0
const newUid = () => `s${++uidSeq}`

export function emptyDraft(): MergeDraft {
  return { name: '', period: 'PT15M', unit: 'kWh', start: '', waitHours: '48', enabled: true, takeOverTotal: true, parent: null, parentName: null, sources: [] }
}

export function emptySource(type: MergeSourceType, used: readonly string[]): SourceDraft {
  return {
    uid: newUid(),
    key: suggestKey(type === 'INVOICE' ? 'RECHNUNG' : 'QUELLE', used),
    label: '',
    type,
    row: null,
    rowName: null,
    rowUnit: null,
    directory: null,
    directoryName: null,
    meterPoint: '',
    from: '',
    until: '',
    factor: '',
  }
}

/** A key from a name: letters/digits only, upper case, at most 12 characters, unique ("GLT", "GLT2", …). */
export function suggestKey(name: string, used: readonly string[]): string {
  const ascii = name
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/ß/g, 'SS')
    .toUpperCase()
    .replace(/[^A-Z0-9_-]/g, '')
  const base = (ascii || 'QUELLE').slice(0, 10)
  const taken = new Set(used.map((u) => u.toUpperCase()))
  if (!taken.has(base)) return base
  for (let i = 2; i < 100; i++) {
    const candidate = base + i
    if (!taken.has(candidate)) return candidate
  }
  return base.slice(0, 8) + Math.floor(Math.random() * 1000)
}

export function draftOf(merge: Merge): MergeDraft {
  return {
    name: merge.name,
    period: merge.period ?? 'PT15M',
    unit: merge.unit ?? '',
    start: merge.start ?? '',
    waitHours: String(merge.waitHours),
    enabled: merge.enabled,
    takeOverTotal: false,
    parent: merge.parent,
    parentName: merge.parentName,
    sources: merge.sources.map((s) => ({
      uid: newUid(),
      key: s.key,
      label: s.label ?? '',
      type: s.type,
      row: s.row ?? null,
      rowName: s.type === 'ROW' ? s.name : null,
      rowUnit: null,
      directory: s.directory ?? null,
      directoryName: s.type === 'INVOICE' ? s.name : null,
      meterPoint: s.meterPoint ?? '',
      from: s.from ?? '',
      until: s.until ?? '',
      factor: s.factor != null ? String(s.factor) : '',
    })),
  }
}

/** A number typed with comma or point; null when empty or invalid. */
export function parseNumber(text: string): number | null {
  const s = text.trim().replace(/\s/g, '')
  if (!s) return null
  const normalised = s.includes(',') ? s.replace(/\./g, '').replace(',', '.') : s
  const n = Number(normalised)
  return Number.isFinite(n) ? n : null
}

/** Moves a source up (-1) or down (+1) in the priority order. */
export function moveSource(sources: SourceDraft[], index: number, step: -1 | 1): void {
  const to = index + step
  if (index < 0 || index >= sources.length || to < 0 || to >= sources.length) return
  const [s] = sources.splice(index, 1)
  sources.splice(to, 0, s)
}

/** The definition of the sources (without the form checks); used for the live preview. */
export function definitionOf(draft: MergeDraft): MergeDefinition {
  return {
    period: draft.period,
    unit: draft.unit.trim(),
    start: draft.start || null,
    sources: draft.sources.map((s): MergeSourceDef => {
      const def: MergeSourceDef = { key: s.key.trim(), type: s.type }
      if (s.label.trim()) def.label = s.label.trim()
      if (s.type === 'ROW') def.row = s.row
      else {
        def.directory = s.directory
        def.meterPoint = s.meterPoint.trim()
      }
      if (s.from) def.from = s.from
      if (s.until) def.until = s.until
      const factor = parseNumber(s.factor)
      if (factor !== null) def.factor = factor
      return def
    }),
  }
}

/** Problems of the sources only (enough for a preview); keys `merges.problem.<code>` with `|detail`. */
export function sourceProblems(draft: MergeDraft): string[] {
  const problems: string[] = []
  if (!draft.sources.length) problems.push('merges.problem.noSources')
  if (draft.sources.length > MAX_SOURCES) problems.push('merges.problem.tooMany')
  if (!draft.unit.trim()) problems.push('merges.problem.unit')
  const seen = new Set<string>()
  for (const s of draft.sources) {
    const key = s.key.trim()
    if (!KEY.test(key)) problems.push(`merges.problem.key|${key || '?'}`)
    else if (seen.has(key.toUpperCase())) problems.push(`merges.problem.keyDuplicate|${key}`)
    seen.add(key.toUpperCase())
    if (s.type === 'ROW' && s.row === null) problems.push(`merges.problem.row|${key}`)
    if (s.type === 'INVOICE' && (s.directory === null || !s.meterPoint.trim())) problems.push(`merges.problem.invoice|${key}`)
    if (s.from && s.until && s.until <= s.from) problems.push(`merges.problem.validity|${key}`)
    if (s.factor.trim()) {
      const f = parseNumber(s.factor)
      if (f === null || f === 0) problems.push(`merges.problem.factor|${key}`)
    }
  }
  return problems
}

/** All problems of the form and, without problems, the request. */
export function draftRequest(draft: MergeDraft, editing: boolean): { problems: string[]; request: MergeRequest | null } {
  const problems = sourceProblems(draft)
  const name = draft.name.trim()
  if (!name) problems.push('merges.problem.name')
  else if (name.length > MAX_NAME) problems.push('merges.problem.nameLong')
  const wait = parseNumber(draft.waitHours)
  if (wait === null || wait < 0 || wait > 744 || !Number.isInteger(wait)) problems.push('merges.problem.wait')
  if (!editing && draft.parent === null) problems.push('merges.problem.parent')
  if (problems.length) return { problems, request: null }
  const request: MergeRequest = { name, definition: definitionOf(draft), waitHours: wait as number, enabled: draft.enabled }
  if (!editing) {
    request.parent = draft.parent as number
    request.takeOverTotal = draft.takeOverTotal
  }
  return { problems, request }
}

type Translate = (key: string, values?: Record<string, unknown>) => string

/** Text of a problem key with its detail ("merges.problem.key|A B" → "Ungültiger Schlüssel „A B“"). */
export function problemText(problem: string, t: Translate): string {
  const [key, detail] = problem.split('|')
  return t(key, { detail: detail ?? '' })
}

/* ---------- source marks ---------- */

/** "Quelle: Leittechnik" or "Quelle: Leittechnik 72 %, MSCONS 28 %" with the labels of the series. */
export function sourceText(sources: readonly MergeMarkSource[], labels: Readonly<Record<string, string>> | null | undefined, de: boolean): string | null {
  if (!sources.length) return null
  const names = sources.map((s) => {
    const name = labels?.[s.key] || s.label || s.key
    return sources.length === 1 ? name : `${name} ${Math.round(s.share * 100)} %`
  })
  return (de ? 'Quelle: ' : 'Source: ') + names.join(', ')
}

/**
 * The mark text with readable source names: the server's first part ("Quelle: …" with keys) is replaced by the text
 * built from the mark's sources and the row's labels; the other parts stay.
 */
export function labelledMarkText(text: string, sources: readonly MergeMarkSource[], labels: Readonly<Record<string, string>> | null | undefined): string {
  if (!sources.length) return text
  const de = !text.startsWith('Source:')
  const own = sourceText(sources, labels, de) as string
  const parts = text.split('; ')
  if (parts.length && /^(Quelle|Source): /.test(parts[0])) parts[0] = own
  else parts.unshift(own)
  return parts.join('; ')
}

/** The source of a value that brought the largest amount (colour of the preview point), null for gaps. */
export function mainSource(value: Pick<MergePreviewValue, 'value' | 'sources'>): string | null {
  if (value.value === null || !value.sources.length) return null
  let best = value.sources[0]
  for (const s of value.sources) if (s.share > best.share) best = s
  return best.key
}

/** Share 0–1 as "72 %" (one decimal below 10 %). */
export function percent(share: number | null | undefined, locale: string): string {
  if (share == null || !Number.isFinite(share)) return '–'
  const p = share * 100
  const digits = Math.abs(p) < 10 && p !== 0 ? 1 : 0
  return `${p.toLocaleString(locale, { minimumFractionDigits: digits, maximumFractionDigits: digits })} %`
}
