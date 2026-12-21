/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { HttpError } from '../api/http'
import type { Correction, CorrectionEntry, CorrectionList } from '../api/corrections'
import { pathText } from '../admin/cleanData'
import { isoWithOffset } from '../edit/edit'

/*
 * R11 traceable corrections (docs/CORRECTIONS.md): the required reason when an existing value is overwritten or
 * deleted, the marker "korrigiert" of corrected samples, and the filters of the overview page with its export.
 */

/** Max. length of a reason (server: varchar 1000). */
export const REASON_MAX = 1000

export type ReasonProblem = 'required' | 'tooLong' | 'invalid'

/** The problem of a reason: blank, too long or with control characters (line breaks are fine); null if fine. */
export function reasonProblem(reason: string | null | undefined, max = REASON_MAX): ReasonProblem | null {
  const text = (reason ?? '').trim()
  if (!text) return 'required'
  if (text.length > max) return 'tooLong'
  // eslint-disable-next-line no-control-regex
  if (/[\u0000-\u0009\u000b\u000c\u000e-\u001f\u007f]/.test(text)) return 'invalid'
  return null
}

/** True if the reason may be sent (the confirm buttons stay disabled otherwise). */
export function reasonOk(reason: string | null | undefined, max = REASON_MAX): boolean {
  return reasonProblem(reason, max) === null
}

/** `{ reason }` with the trimmed reason when one is needed and given, else `{}` (to spread into a body). */
export function reasonField(needed: boolean, reason: string | null | undefined): { reason?: string } {
  const text = (reason ?? '').trim()
  return needed && text ? { reason: text } : {}
}

/** A 400 `{ "error": "reasonRequired" }`: an existing value would be changed without a reason. */
export function isReasonRequired(e: unknown): boolean {
  if (!(e instanceof HttpError) || e.status !== 400) return false
  return e.json<{ error?: unknown }>()?.error === 'reasonRequired'
}

/** The warnings and the reason flag of a 409 of a value entry; null if it is no such answer. */
export function overwriteConflict(e: unknown): { warnings: string[]; reasonRequired: boolean } | null {
  if (!(e instanceof HttpError) || e.status !== 409) return null
  const body = e.json<{ warnings?: unknown; reasonRequired?: unknown }>()
  const list = Array.isArray(body?.warnings) ? body!.warnings.filter((w): w is string => typeof w === 'string' && !!w.trim()) : []
  return { warnings: list, reasonRequired: body?.reasonRequired === true }
}

/* ---------------------------------------------------------------- marker */

/** Number of recorded changes of a history sample (`corrected`, omitted when 0). */
export function correctedCount(sample: { corrected?: unknown } | null | undefined): number {
  const n = Number(sample?.corrected)
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : 0
}

/** Epoch ms of a time stamp (number or ISO text), null if invalid. */
export function timeMs(value: unknown): number | null {
  if (typeof value === 'number') return Number.isFinite(value) ? value : null
  if (typeof value === 'string' && value.trim()) {
    const ms = Date.parse(value)
    return Number.isNaN(ms) ? null : ms
  }
  return null
}

/** The corrected time stamps of an analysis series (`corrected: [...]`, epoch ms or ISO) as a set of epoch ms. */
export function correctedTimes(list: unknown): Set<number> {
  const out = new Set<number>()
  if (!Array.isArray(list)) return out
  for (const v of list) {
    const ms = timeMs(v)
    if (ms != null) out.add(ms)
  }
  return out
}

/** The changes of one sample time stamp (or of the period [from, until] of an aggregated value), newest first. */
export function correctionsAt<C extends Pick<Correction, 'timestamp' | 'changedAt'>>(list: readonly C[] | null | undefined, from: unknown, until?: unknown): C[] {
  const start = timeMs(from)
  const end = until == null ? start : timeMs(until)
  if (start == null || end == null) return []
  return (list ?? [])
    .filter((c) => {
      const ms = timeMs(c.timestamp)
      return ms != null && ms >= start && ms <= end
    })
    .sort((a, b) => (timeMs(b.changedAt) ?? 0) - (timeMs(a.changedAt) ?? 0))
}

/**
 * The period of an analysis value for the detail: from its time stamp to just before the next one of the row
 * (aggregated values cover a period; the server maps clean data rows to their raw parent).
 */
export function valuePeriod(timestamps: readonly number[], index: number): { from: string; until: string } {
  const ts = timestamps[index]
  const next = timestamps[index + 1]
  const end = typeof next === 'number' && next > ts ? next - 1 : ts
  return { from: new Date(ts).toISOString(), until: new Date(end).toISOString() }
}

/* ---------------------------------------------------------------- texts */

export const CORRECTION_KINDS = ['UPDATE', 'DELETE'] as const
export const CORRECTION_SOURCES = ['web:entry', 'web:review', 'web:import', 'web:admin', 'web:delete', 'web:invoice', 'cc', 'app', 'api'] as const

/** i18n key part of a source ("web:entry" → "webEntry"). */
export function sourceKey(source: string | null | undefined): string {
  return (source ?? '').replace(/[:_-]+(\w)/g, (_, c: string) => c.toUpperCase())
}

/** Text of a source, the raw value for unknown ones. */
export function sourceText(source: string | null | undefined, t: (key: string) => string, te: (key: string) => boolean): string {
  const key = 'corrections.source.' + sourceKey(source)
  return source && te(key) ? t(key) : (source ?? '')
}

/** Text of a kind ("Korrigiert" / "Gelöscht"). */
export function kindText(kind: string | null | undefined, t: (key: string) => string): string {
  return kind === 'DELETE' ? t('corrections.kind.DELETE') : t('corrections.kind.UPDATE')
}

/** A value of a change for display ("–" for none). */
export function valueText(value: unknown, unit?: string | null): string {
  if (value == null || value === '') return '–'
  const text = String(value)
  return unit && typeof value === 'number' ? `${text} ${unit}` : text
}

/* ---------------------------------------------------------------- overview */

export const DEFAULT_DAYS = 90
export const PAGE_SIZE = 50

export interface CorrectionFilter {
  /** site id or 'all' */
  site: number | 'all'
  /** yyyy-MM-dd (changedAt from, inclusive) */
  from: string
  /** yyyy-MM-dd (changedAt until, inclusive) */
  until: string
  user: string
  /** '' = all */
  kind: string
  /** '' = all */
  source: string
  text: string
}

const pad = (n: number) => String(n).padStart(2, '0')
const dayText = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`

/** The default filter: the given site, the last 90 days up to today. */
export function defaultCorrectionFilter(site: number | 'all', now = Date.now()): CorrectionFilter {
  const today = new Date(now)
  const start = new Date(today.getFullYear(), today.getMonth(), today.getDate() - DEFAULT_DAYS)
  return { site, from: dayText(start), until: dayText(today), user: '', kind: '', source: '', text: '' }
}

function dayStart(day: string): number | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(day ?? '')
  if (!m) return null
  const d = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]))
  return Number.isNaN(d.getTime()) || d.getDate() !== Number(m[3]) ? null : d.getTime()
}

/** 'ok', or why the period cannot be used ('invalid': a date missing / wrong, 'order': until before from). */
export function periodCheck(filter: Pick<CorrectionFilter, 'from' | 'until'>): 'ok' | 'invalid' | 'order' {
  const from = dayStart(filter.from)
  const until = dayStart(filter.until)
  if (from == null || until == null) return 'invalid'
  return until < from ? 'order' : 'ok'
}

/** Query parameters of GET /web/corrections and its export (local days → ISO with offset, until = end of the day). */
export function correctionsParams(filter: CorrectionFilter, lang: string): URLSearchParams {
  const p = new URLSearchParams()
  if (filter.site !== 'all') p.set('site', String(filter.site))
  const from = dayStart(filter.from)
  const until = dayStart(filter.until)
  if (from != null) p.set('from', isoWithOffset(from))
  if (until != null) {
    const d = new Date(until)
    p.set('until', isoWithOffset(new Date(d.getFullYear(), d.getMonth(), d.getDate(), 23, 59, 59, 999).getTime()))
  }
  if (filter.user.trim()) p.set('user', filter.user.trim())
  if (filter.kind) p.set('kind', filter.kind)
  if (filter.source) p.set('source', filter.source)
  if (filter.text.trim()) p.set('q', filter.text.trim())
  p.set('lang', lang)
  return p
}

/** Query string of one page of the overview. */
export function correctionsQuery(filter: CorrectionFilter, lang: string, page = 0, size = PAGE_SIZE): string {
  const p = correctionsParams(filter, lang)
  p.set('offset', String(Math.max(0, page) * size))
  p.set('limit', String(size))
  return p.toString()
}

export type ExportFormat = 'csv' | 'xlsx'

/** Path of the export with the same filters (no paging). */
export function correctionsExportPath(filter: CorrectionFilter, format: ExportFormat, lang: string): string {
  const p = correctionsParams(filter, lang)
  p.set('format', format)
  return `/web/corrections/export?${p.toString()}`
}

/** File name of the export: "korrekturen-2026-12-09.csv". */
export function exportFileName(format: ExportFormat, base: string, now = Date.now()): string {
  return `${base}-${dayText(new Date(now))}.${format}`
}

const str = (v: unknown): string | null => (typeof v === 'string' ? v : typeof v === 'number' ? String(v) : null)

/** One overview entry from the answer (row fields flat or in `row`). */
export function correctionEntry(raw: unknown): CorrectionEntry | null {
  if (!raw || typeof raw !== 'object') return null
  const r = raw as Record<string, unknown>
  const row = r.row && typeof r.row === 'object' ? (r.row as Record<string, unknown>) : {}
  const rowId = Number(r.rowId ?? row.id)
  const timestamp = str(r.timestamp)
  if (!timestamp) return null
  return {
    id: Number(r.id) || 0,
    timestamp,
    kind: str(r.kind) ?? 'UPDATE',
    oldValue: (r.oldValue as string | number | null) ?? null,
    oldNote: str(r.oldNote),
    newValue: (r.newValue as string | number | null) ?? null,
    newNote: str(r.newNote),
    changedAt: str(r.changedAt) ?? '',
    user: str(r.user),
    reason: str(r.reason),
    source: str(r.source) ?? '',
    rowId: Number.isFinite(rowId) ? rowId : 0,
    rowName: str(r.rowName) ?? str(row.name) ?? str(r.name) ?? '',
    path: pathText(r.path ?? row.path) || null,
    unit: str(r.unit) ?? str(row.unit),
  }
}

/** The overview answer: entries and total (a plain list counts as all). */
export function correctionList(answer: unknown): CorrectionList {
  const a = answer && typeof answer === 'object' ? (answer as Record<string, unknown>) : {}
  const raw = Array.isArray(answer) ? answer : Array.isArray(a.corrections) ? a.corrections : Array.isArray(a.items) ? a.items : []
  const corrections = raw.map(correctionEntry).filter((e): e is CorrectionEntry => e !== null)
  const total = Number(a.total)
  const users = Array.isArray(a.users) ? a.users.filter((u): u is string => typeof u === 'string' && !!u.trim()) : []
  return { corrections, total: Number.isFinite(total) && total >= corrections.length ? total : corrections.length, users }
}

/** Number of pages for a total. */
export function pageCount(total: number, size = PAGE_SIZE): number {
  return Math.max(1, Math.ceil(Math.max(0, total) / size))
}

/* ---------------------------------------------------------------- CSV import plausibility */

export interface ImportWarning {
  timestamp: string | null
  value: string | number | null
  text: string
}

/** Max. warnings listed per row in the import preview. */
export const IMPORT_WARNINGS_SHOWN = 5

/**
 * The warnings of a preview row: `warnings` as the count with the first ones in `firstWarnings` (`{timestamp, value,
 * code, text}`); also a row of the apply's 409 (`count`, `first`) and, leniently, `warnings` as a list.
 */
export function importRowWarnings(row: { warnings?: unknown; warningCount?: unknown; warningList?: unknown; firstWarnings?: unknown; count?: unknown; first?: unknown }): {
  count: number
  first: ImportWarning[]
} {
  const list = Array.isArray(row.firstWarnings)
    ? row.firstWarnings
    : Array.isArray(row.first)
      ? row.first
      : Array.isArray(row.warnings)
        ? row.warnings
        : Array.isArray(row.warningList)
          ? row.warningList
          : []
  const first = list
    .map((w): ImportWarning | null => {
      if (typeof w === 'string') return w.trim() ? { timestamp: null, value: null, text: w } : null
      if (!w || typeof w !== 'object') return null
      const o = w as Record<string, unknown>
      const text = str(o.text) ?? str(o.message) ?? ''
      return { timestamp: str(o.timestamp), value: (o.value as string | number | null) ?? null, text }
    })
    .filter((w): w is ImportWarning => w !== null)
    .slice(0, IMPORT_WARNINGS_SHOWN)
  const declared = Number(row.warningCount ?? (typeof row.warnings === 'number' ? row.warnings : typeof row.count === 'number' ? row.count : NaN))
  const count = Number.isFinite(declared) && declared >= first.length ? declared : list.length
  return { count, first }
}

/**
 * Extra fields of the import apply: `confirmWarnings` when the preview had warnings (the box must be ticked) and
 * `reason` when conflicts are overwritten; or the i18n key of what is missing.
 */
export function importApplyExtras(options: {
  conflict: 'keep' | 'overwrite'
  conflicts: number
  warnings: number
  confirmed: boolean
  reason: string
}): { extras: { confirmWarnings?: true; reason?: string } } | { problem: string } {
  const extras: { confirmWarnings?: true; reason?: string } = {}
  if (options.warnings > 0) {
    if (!options.confirmed) return { problem: 'corrections.import.confirmMissing' }
    extras.confirmWarnings = true
  }
  if (options.conflict === 'overwrite' && options.conflicts > 0) {
    const p = reasonProblem(options.reason)
    if (p) return { problem: 'corrections.reason.' + p }
    extras.reason = options.reason.trim()
  }
  return { extras }
}
