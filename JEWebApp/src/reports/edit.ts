/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { invalidMails, mailsText, MESSAGE_MAX, splitMails, splitPeople, SUBJECT_MAX } from '../alarms/settings'
import type { RowTreeNode } from '../api/analysis'
import type { BadgeVariant } from '../components/page/badge'
import type { RoundOptionPerson } from '../api/readingRounds'
import type {
  OnDemandPeriod,
  ReportConfig,
  ReportConfigBody,
  ReportRecipients,
  ReportRow,
  ReportRowBody,
  RunStatus,
} from '../api/reports'
import { nameProblem } from '../registers/edit'

/*
 * Report editor (tender point 07, docs/REPORT-EDITOR.md): the form of "Bericht bearbeiten" (Allgemein, Datenreihen,
 * Empfänger), the checks before a save, the body of PUT …/config (only the changed blocks), the run status texts and
 * the time conversion of "Nächster Zeitraum ab" in the report's time zone.
 */

export interface Problem {
  key: string
  params?: Record<string, unknown>
}

/* ------------------------------------------------------------------ choices */

/** Schedules a report can be run for ("Jetzt ausführen", on demand). */
export const RUN_SCHEDULES = ['DAILY', 'WEEKLY', 'MONTHLY', 'QUARTERLY', 'YEARLY'] as const
/** "eigener Kalender": a Custom Schedule Object */
export const CUSTOM_SCHEDULE = 'CUSTOM'
export const AGGREGATIONS = ['NONE', 'HOURLY', 'DAILY', 'WEEKLY', 'MONTHLY', 'QUARTERLY', 'YEARLY'] as const
export const MANIPULATIONS = [
  'NONE',
  'AVERAGE',
  'SUM',
  'MIN',
  'MAX',
  'MEDIAN',
  'RUNNING_MEAN',
  'CENTRIC_RUNNING_MEAN',
  'SORTED_MIN',
  'SORTED_MAX',
  'CUMULATE',
  'GEOMETRIC_MEAN',
] as const
/** Period modes of a row (JECommons PeriodMode); CURRENT = the report period */
export const PERIOD_MODES = ['CURRENT', 'LAST', 'ALL', 'FIXED', 'FIXED_TO_REPORT_END', 'RELATIVE'] as const
/** modes that need a fixed period */
export const PERIOD_NEEDS_FIXED: readonly string[] = ['FIXED', 'FIXED_TO_REPORT_END', 'RELATIVE']
export const FIXED_PERIODS = ['QUARTER_HOUR', 'HOUR', 'DAY', 'WEEK', 'MONTH', 'QUARTER', 'YEAR', 'THREEYEARS', 'FIVEYEARS', 'TENYEARS'] as const
export const MAX_ROWS = 100
export const TITLE_MAX = 100

export const canRunNow = (schedule: string | null | undefined): boolean => (RUN_SCHEDULES as readonly string[]).includes((schedule ?? '').toUpperCase())

/** The list of a select plus a stored value it does not know (kept as is). */
export function optionsWith(list: readonly string[], current: string | null | undefined): string[] {
  const out = [...list]
  if (current && !out.includes(current)) out.push(current)
  return out
}

/** "FIXED/YEAR" → {mode: FIXED, fixed: YEAR}; empty → CURRENT. */
export function splitPeriod(period: string | null | undefined): { mode: string; fixed: string } {
  const text = (period ?? '').trim()
  if (!text) return { mode: 'CURRENT', fixed: '' }
  const i = text.indexOf('/')
  return i < 0 ? { mode: text, fixed: '' } : { mode: text.slice(0, i), fixed: text.slice(i + 1) }
}

/** The stored period of a mode and fixed period; modes that need one get YEAR when none is chosen. */
export function joinPeriod(mode: string, fixed: string): string {
  if (!PERIOD_NEEDS_FIXED.includes(mode)) return mode
  return `${mode}/${fixed || 'YEAR'}`
}

/* ------------------------------------------------------------------ the form */

export interface RowForm {
  /** local key of the row in the table */
  key: string
  linkId: number | null
  object: number
  objectName: string
  attribute: string
  title: string
  variable: string | null
  aggregation: string
  manipulation: string
  period: string
  optional: boolean
  previousYear: boolean
}

export interface RecipientsForm {
  enabled: boolean
  /** users and groups (ids) */
  people: number[]
  addresses: string
  cc: string
  bcc: string
  subject: string
  message: string
}

export interface ReportForm {
  name: string
  enabled: boolean
  schedule: string
  /** "YYYY-MM-DDTHH:mm" in the report's time zone, '' if none */
  startRecord: string
  timeZone: string
  pdf: boolean
  rows: RowForm[]
  recipients: RecipientsForm
}

let keySeq = 0
const nextKey = () => `row-${++keySeq}`

export const objectIdOf = (row: Pick<ReportRow, 'object'>): number => (typeof row.object === 'number' ? row.object : Number(row.object?.id))

export function objectNameOf(row: Pick<ReportRow, 'object' | 'objectName'>): string {
  if (row.objectName) return row.objectName
  return typeof row.object === 'object' && row.object ? (row.object.name ?? '') : ''
}

function rowForm(r: ReportRow): RowForm {
  return {
    key: r.linkId != null ? `link-${r.linkId}` : nextKey(),
    linkId: r.linkId ?? null,
    object: objectIdOf(r),
    objectName: objectNameOf(r),
    attribute: r.attribute || 'Value',
    title: r.title ?? '',
    variable: r.variable ?? null,
    aggregation: r.aggregation || 'NONE',
    manipulation: r.manipulation || 'NONE',
    period: r.period || 'CURRENT',
    optional: !!r.optional,
    previousYear: !!r.previousYear,
  }
}

function recipientsForm(r: ReportRecipients | null | undefined): RecipientsForm {
  return {
    enabled: !!r?.enabled,
    people: [...(r?.users ?? []), ...(r?.groups ?? [])].map((p) => p.id).filter((id) => typeof id === 'number'),
    addresses: mailsText(r?.addresses),
    cc: mailsText(r?.cc),
    bcc: mailsText(r?.bcc),
    subject: r?.subject ?? '',
    message: r?.message ?? '',
  }
}

export function reportForm(c: ReportConfig): ReportForm {
  const g = c.general
  const timeZone = g?.timeZone || 'Europe/Berlin'
  return {
    name: c.name ?? '',
    enabled: !!g?.enabled,
    schedule: g?.schedule || 'MONTHLY',
    startRecord: g?.startRecord ? zonedInput(g.startRecord, timeZone) : '',
    timeZone,
    pdf: !!g?.pdf,
    rows: (c.rows ?? []).map(rowForm),
    recipients: recipientsForm(c.recipients),
  }
}

export function cloneReportForm(f: ReportForm): ReportForm {
  return { ...f, rows: f.rows.map((r) => ({ ...r })), recipients: { ...f.recipients, people: [...f.recipients.people] } }
}

/** A new row from the row picker (links are resolved to their target by the picker). */
export function newRowForm(node: Pick<RowTreeNode, 'id' | 'name'>, attribute: string, schedule?: string): RowForm {
  return {
    key: nextKey(),
    linkId: null,
    object: node.id,
    objectName: node.name,
    attribute: attribute || 'Value',
    title: (node.name ?? '').slice(0, TITLE_MAX),
    variable: null,
    aggregation: defaultAggregation(schedule),
    manipulation: 'NONE',
    period: 'CURRENT',
    optional: false,
    previousYear: false,
  }
}

/** Aggregation of a new row: one value per day for monthly and weekly reports, per month for longer ones. */
export function defaultAggregation(schedule: string | null | undefined): string {
  switch ((schedule ?? '').toUpperCase()) {
    case 'DAILY':
      return 'HOURLY'
    case 'WEEKLY':
    case 'MONTHLY':
      return 'DAILY'
    case 'QUARTERLY':
    case 'YEARLY':
      return 'MONTHLY'
    default:
      return 'NONE'
  }
}

/** The row moved by delta (−1 up, +1 down); the same list if it cannot move. */
export function moveRow<T>(rows: readonly T[], index: number, delta: number): T[] {
  const to = index + delta
  if (index < 0 || index >= rows.length || to < 0 || to >= rows.length) return [...rows]
  const out = [...rows]
  const [row] = out.splice(index, 1)
  out.splice(to, 0, row)
  return out
}

/* ------------------------------------------------------------------ changes and body */

export type ReportBlock = 'name' | 'general' | 'rows' | 'recipients'

const rowKey = (r: RowForm) =>
  [r.linkId, r.object, r.attribute, r.title.trim(), r.aggregation, r.manipulation, r.period, r.optional, r.previousYear]
const generalKey = (f: ReportForm) => [f.enabled, f.schedule, f.startRecord, f.timeZone, f.pdf]
const recipientsKey = (r: RecipientsForm) => [
  r.enabled,
  [...r.people].sort((a, b) => a - b),
  splitMails(r.addresses),
  splitMails(r.cc),
  splitMails(r.bcc),
  r.subject.trim(),
  r.message.replace(/\r\n/g, '\n').trim(),
]
const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b)

/** The blocks that differ from the loaded form. */
export function reportChanges(initial: ReportForm, form: ReportForm): Set<ReportBlock> {
  const out = new Set<ReportBlock>()
  if (initial.name.trim() !== form.name.trim()) out.add('name')
  if (!same(generalKey(initial), generalKey(form))) out.add('general')
  if (!same(initial.rows.map(rowKey), form.rows.map(rowKey))) out.add('rows')
  if (!same(recipientsKey(initial.recipients), recipientsKey(form.recipients))) out.add('recipients')
  return out
}

export interface ReportProblems {
  name?: Problem
  startRecord?: Problem
  schedule?: Problem
  /** rows: no row, too many */
  rows?: Problem
  /** per row key */
  row: Record<string, Problem>
  addresses?: Problem
  cc?: Problem
  bcc?: Problem
  subject?: Problem
  message?: Problem
}

export const hasProblems = (p: ReportProblems): boolean => Object.keys(p).some((k) => k !== 'row' && p[k as keyof ReportProblems]) || Object.keys(p.row).length > 0

/** Checks the form as the server does (contract section 4). */
export function checkReport(form: ReportForm, opts: { customSchedule: boolean }): ReportProblems {
  const p: ReportProblems = { row: {} }
  const name = nameProblem(form.name)
  if (name) p.name = name
  if (form.schedule === CUSTOM_SCHEDULE ? !opts.customSchedule : !canRunNow(form.schedule)) p.schedule = { key: 'reportEdit.problem.schedule' }
  if (form.startRecord && zonedIso(form.startRecord, form.timeZone) == null) p.startRecord = { key: 'reportEdit.problem.startRecord' }
  if (form.rows.length > MAX_ROWS) p.rows = { key: 'reportEdit.problem.tooManyRows', params: { max: MAX_ROWS } }
  for (const r of form.rows) {
    if (!Number.isInteger(r.object) || r.object <= 0) p.row[r.key] = { key: 'reportEdit.problem.rowObject' }
    else if (!r.title.trim()) p.row[r.key] = { key: 'reportEdit.problem.rowTitle' }
    else if (r.title.trim().length > TITLE_MAX) p.row[r.key] = { key: 'reportEdit.problem.rowTitleLength', params: { max: TITLE_MAX } }
  }
  for (const k of ['addresses', 'cc', 'bcc'] as const) {
    const bad = invalidMails(form.recipients[k])
    if (bad.length) p[k] = { key: 'reportEdit.problem.mails', params: { list: bad.join(', ') } }
  }
  if (form.recipients.subject.trim().length > SUBJECT_MAX) p.subject = { key: 'reportEdit.problem.subjectLength', params: { max: SUBJECT_MAX } }
  if (form.recipients.message.length > MESSAGE_MAX) p.message = { key: 'reportEdit.problem.messageLength', params: { max: MESSAGE_MAX } }
  return p
}

export function rowBody(r: RowForm): ReportRowBody {
  const body: ReportRowBody = {
    object: r.object,
    attribute: r.attribute,
    title: r.title.trim(),
    aggregation: r.aggregation,
    manipulation: r.manipulation,
    period: r.period,
    optional: r.optional,
    previousYear: r.previousYear,
  }
  if (r.linkId != null) body.linkId = r.linkId
  if (r.variable) body.variable = r.variable
  return body
}

/** Body of PUT …/config with the changed blocks; null when nothing changed. */
export function reportBody(
  initial: ReportForm,
  form: ReportForm,
  opts: {
    version: string
    customSchedule: number | null
    people: readonly RoundOptionPerson[]
    known: { users: readonly { id: number; name: string | null; kind: string }[]; groups: readonly { id: number; name: string | null; kind: string }[] }
  },
): ReportConfigBody | null {
  const changes = reportChanges(initial, form)
  if (!changes.size) return null
  const body: ReportConfigBody = { version: opts.version }
  if (changes.has('name')) body.name = form.name.trim()
  if (changes.has('general')) {
    body.general = {
      enabled: form.enabled,
      schedule: form.schedule,
      startRecord: form.startRecord ? zonedIso(form.startRecord, form.timeZone) : null,
      timeZone: form.timeZone,
      pdf: form.pdf,
      customSchedule: form.schedule === CUSTOM_SCHEDULE ? opts.customSchedule : null,
    }
  }
  if (changes.has('rows')) body.rows = form.rows.map(rowBody)
  if (changes.has('recipients')) {
    const r = form.recipients
    const split = splitPeople(r.people, opts.people, opts.known)
    body.recipients = {
      enabled: r.enabled,
      addresses: splitMails(r.addresses),
      cc: splitMails(r.cc),
      bcc: splitMails(r.bcc),
      users: split.users,
      groups: split.groups,
      subject: r.subject.trim(),
      message: r.message.replace(/\r\n/g, '\n'),
    }
  }
  return body
}

/**
 * Own unsaved changes on top of a newer version (409 "Weiter bearbeiten", reload after a template upload): the
 * changed blocks of the form are kept, the others are taken from the server.
 */
export function mergeReportForm(initial: ReportForm, form: ReportForm, server: ReportForm): ReportForm {
  const changes = reportChanges(initial, form)
  const out = cloneReportForm(server)
  if (changes.has('name')) out.name = form.name
  if (changes.has('general')) Object.assign(out, { enabled: form.enabled, schedule: form.schedule, startRecord: form.startRecord, timeZone: form.timeZone, pdf: form.pdf })
  if (changes.has('rows')) out.rows = form.rows.map((r) => ({ ...r }))
  if (changes.has('recipients')) out.recipients = { ...form.recipients, people: [...form.recipients.people] }
  return out
}

/* ------------------------------------------------------------------ time zone of "Nächster Zeitraum ab" */

const pad = (n: number, len = 2) => String(n).padStart(len, '0')

function wallParts(ms: number, timeZone: string): number[] | null {
  try {
    const parts = new Intl.DateTimeFormat('en-US', {
      timeZone,
      hourCycle: 'h23',
      year: 'numeric',
      month: 'numeric',
      day: 'numeric',
      hour: 'numeric',
      minute: 'numeric',
      second: 'numeric',
    }).formatToParts(new Date(ms))
    const get = (type: string) => Number(parts.find((p) => p.type === type)?.value)
    return [get('year'), get('month'), get('day'), get('hour') % 24, get('minute'), get('second')]
  } catch {
    return null
  }
}

/** Value of a datetime-local input: the instant as wall time in the time zone ("2026-12-01T00:00"), '' if invalid. */
export function zonedInput(iso: string, timeZone: string): string {
  const ms = Date.parse(iso)
  if (Number.isNaN(ms)) return ''
  const p = wallParts(ms, timeZone)
  if (!p) return ''
  return `${pad(p[0], 4)}-${pad(p[1])}-${pad(p[2])}T${pad(p[3])}:${pad(p[4])}`
}

/** The wall time "YYYY-MM-DDTHH:mm" in the time zone as ISO 8601 with offset; null if invalid. */
export function zonedIso(value: string, timeZone: string): string | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})/.exec(value ?? '')
  if (!m) return null
  const wall = Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]), Number(m[4]), Number(m[5]))
  if (Number.isNaN(wall)) return null
  /* offset of the zone at that time: two passes for the change of summer time */
  let guess = wall
  for (let i = 0; i < 2; i++) {
    const p = wallParts(guess, timeZone)
    if (!p) return null
    const asUtc = Date.UTC(p[0], p[1] - 1, p[2], p[3], p[4], p[5])
    guess = wall - (asUtc - guess)
  }
  const p = wallParts(guess, timeZone)
  if (!p) return null
  const offset = Math.round((Date.UTC(p[0], p[1] - 1, p[2], p[3], p[4], p[5]) - guess) / 60000)
  const sign = offset >= 0 ? '+' : '-'
  const abs = Math.abs(offset)
  return `${pad(p[0], 4)}-${pad(p[1])}-${pad(p[2])}T${pad(p[3])}:${pad(p[4])}:00${sign}${pad(Math.floor(abs / 60))}:${pad(abs % 60)}`
}

/** Time zones of the select: the browser's list (if any) plus the stored one. */
export function timeZones(current: string): string[] {
  let list: string[] = []
  try {
    const intl = Intl as unknown as { supportedValuesOf?: (key: string) => string[] }
    list = intl.supportedValuesOf ? intl.supportedValuesOf('timeZone') : []
  } catch {
    list = []
  }
  if (!list.length) list = ['Europe/Berlin', 'UTC']
  return optionsWith(list, current)
}

/* ------------------------------------------------------------------ run status, run now */

export type RunStatusKind = 'ok' | 'waiting' | 'skipped' | 'failed' | 'running' | 'unknown'

export function runStatusKind(s: Pick<RunStatus, 'status'> | null | undefined): RunStatusKind | null {
  if (!s || !s.status) return null
  switch (String(s.status).toUpperCase()) {
    case 'OK':
      return 'ok'
    case 'WAITING':
      return 'waiting'
    case 'SKIPPED':
      return 'skipped'
    case 'FAILED':
      return 'failed'
    case 'RUNNING':
      return 'running'
    default:
      return 'unknown'
  }
}

/** Design system 11: badge variant of a run status. */
export function runStatusVariant(kind: RunStatusKind): BadgeVariant {
  return ({ ok: 'ok', waiting: 'info', running: 'info', skipped: 'neutral', failed: 'error', unknown: 'neutral' } as const)[kind]
}

/** Design system 11: badge variant of a report request ("Bericht auf Anforderung"). */
export function requestStatusVariant(status: string): BadgeVariant {
  return ({ PENDING: 'info', RUNNING: 'info', DONE: 'ok', FAILED: 'error', EXPIRED: 'neutral' } as Record<string, BadgeVariant>)[status] ?? 'neutral'
}

/**
 * Tooltip / detail text of a run status: "Zeitraum 01.11.2026 – 01.12.2026 · 01.12.2026, 06:00 · <message>"; the
 * parts that are missing are left out.
 */
export function runStatusDetail(
  s: RunStatus | null | undefined,
  formatTime: (ms: number) => string,
  t: (key: string, values?: Record<string, unknown>) => string,
): string {
  if (!s) return ''
  const time = (iso: string | null | undefined) => {
    const ms = iso ? Date.parse(iso) : NaN
    return Number.isNaN(ms) ? '' : formatTime(ms)
  }
  const parts: string[] = []
  const from = time(s.periodStart)
  const to = time(s.periodEnd)
  if (from) parts.push(t('reports.status.period', { from, to: to || '…' }))
  const at = time(s.at)
  if (at) parts.push(t(s.kind === 'NOW' ? 'reports.status.atNow' : 'reports.status.at', { time: at }))
  if (s.message && String(s.message).trim()) parts.push(String(s.message).trim())
  return parts.join(' · ')
}

/** Recipients of a run (people and addresses, without cc / bcc); 0 when the notification is off. */
export function recipientCount(r: Pick<ReportRecipients, 'enabled' | 'addresses' | 'users' | 'groups'> | null | undefined): number {
  if (!r || !r.enabled) return 0
  return (r.users?.length ?? 0) + (r.groups?.length ?? 0) + (r.addresses?.filter(Boolean).length ?? 0)
}

/** The period "Jetzt ausführen" renders: the last complete one of the schedule. */
export function lastCompletePeriod(periods: readonly OnDemandPeriod[]): OnDemandPeriod | null {
  return periods.find((p) => !p.current) ?? null
}

/** File name of a template download: "<report>_Vorlage.xlsx" or the stored name. */
export function templateFileName(stored: string | null | undefined, reportName: string, kind: 'xlsx' | 'docx'): string {
  const name = (stored ?? '').trim()
  if (name && name.toLowerCase().endsWith('.' + kind)) return name
  const base = (reportName || 'Bericht').replace(/[\/:*?"<>|]+/g, '').trim().replace(/\s+/g, '_')
  return `${base || 'Bericht'}_Vorlage.${kind}`
}
