/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { HttpError } from '../api/http'
import type { ExportJob, ExportPartInfo, ExportPresetInfo, ExportRequestBody, ExportSchedule, ExportScope, PurgePreview, ScheduleBody, ScheduleStatus } from '../api/exports'

/*
 * Pure helpers of "Verwaltung → Export" (tender point 16): part selection and presets, the export form and its checks,
 * job states and polling, the schedule form (secrets write-only) and the typed confirmation of "Organisation löschen".
 */

/* ---------------------------------------------------------------- tabs */

export type ExportTab = 'exports' | 'schedules' | 'purge'

/** `?tab=` of the page; tabs the user does not get fall back to "exports". */
export function parseTab(value: unknown, allowed: readonly ExportTab[]): ExportTab {
  const v = Array.isArray(value) ? value[0] : value
  return typeof v === 'string' && (allowed as readonly string[]).includes(v) ? (v as ExportTab) : 'exports'
}

/** "Export" for everybody, "Geplante Exporte" for site managers and Sys Admins, "Organisation löschen" for Sys Admins. */
export function exportTabs(manages: boolean, sysAdmin: boolean): ExportTab[] {
  const tabs: ExportTab[] = ['exports']
  if (manages || sysAdmin) tabs.push('schedules')
  if (sysAdmin) tabs.push('purge')
  return tabs
}

/* ---------------------------------------------------------------- parts */

export interface PartChoice extends ExportPartInfo {
  /** the part may not be chosen for the scope (handover parts without managing it) */
  locked: boolean
}

export function partChoices(parts: readonly ExportPartInfo[], canManage: boolean): PartChoice[] {
  return parts.map((p) => ({ ...p, locked: p.needsManager === true && !canManage }))
}

/** The selection with one part switched on or off, in the server's order; locked parts cannot be switched on. */
export function togglePart(selected: readonly string[], id: string, on: boolean, parts: readonly PartChoice[]): string[] {
  const set = new Set(selected)
  const part = parts.find((p) => p.id === id)
  if (on && part && !part.locked) set.add(id)
  else if (!on) set.delete(id)
  return parts.map((p) => p.id).filter((p) => set.has(p))
}

/** The parts of a preset that the user may choose (the page can still change the selection). */
export function presetSelection(preset: Pick<ExportPresetInfo, 'parts'>, parts: readonly PartChoice[]): string[] {
  const want = new Set(preset.parts)
  return parts.filter((p) => want.has(p.id) && !p.locked).map((p) => p.id)
}

/** A preset may be chosen: it needs no manager rights, or the user manages the scope. */
export function presetAllowed(preset: Pick<ExportPresetInfo, 'needsManager'>, canManage: boolean): boolean {
  return !preset.needsManager || canManage
}

/** The preset that matches the selection exactly, null for another combination. */
export function matchingPreset(selected: readonly string[], presets: readonly ExportPresetInfo[]): string | null {
  const set = new Set(selected)
  const hit = presets.find((p) => p.parts.length === set.size && p.parts.every((id) => set.has(id)))
  return hit ? hit.id : null
}

/** Part ids of a stored selection: a preset id (scheduled exports may store "data" or "handover") becomes its parts. */
export function expandParts(ids: readonly string[], presets: readonly Pick<ExportPresetInfo, 'id' | 'parts'>[]): string[] {
  const out: string[] = []
  for (const id of ids) {
    const preset = presets.find((p) => p.id === id)
    for (const part of preset ? preset.parts : [id]) if (!out.includes(part)) out.push(part)
  }
  return out
}

/** Locked parts drop out when the scope changes to one the user does not manage. */
export function withoutLocked(selected: readonly string[], parts: readonly PartChoice[]): string[] {
  const allowed = new Set(parts.filter((p) => !p.locked).map((p) => p.id))
  return selected.filter((id) => allowed.has(id))
}

export const usesPeriod = (selected: readonly string[], parts: readonly ExportPartInfo[]) => parts.some((p) => p.period && selected.includes(p.id))
export const usesAggregation = (selected: readonly string[], parts: readonly ExportPartInfo[]) => parts.some((p) => p.aggregation && selected.includes(p.id))

/* ---------------------------------------------------------------- export form */

export interface ExportForm {
  scope: number | null
  /** optional object id below the scope (a subtree) */
  subtree: string
  parts: string[]
  from: string
  until: string
  /** whole period: all existing values (from/until are ignored) */
  allTime: boolean
  aggregation: string
  xlsx: boolean
  name: string
}

export type ExportProblem = 'scope' | 'subtree' | 'parts' | 'from' | 'until' | 'order' | 'years'

const DATE = /^\d{4}-\d{2}-\d{2}$/

/** "yyyy-MM-dd" of a local date. */
export function dateInput(d: Date): string {
  return `${String(d.getFullYear()).padStart(4, '0')}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

/** The form at the start: the scope, nothing chosen, the current year up to today. */
export function emptyExportForm(scope: number | null, today = new Date()): ExportForm {
  return { scope, subtree: '', parts: [], from: `${today.getFullYear()}-01-01`, until: dateInput(today), allTime: false, aggregation: 'NONE', xlsx: true, name: '' }
}

export function exportProblems(form: ExportForm, parts: readonly ExportPartInfo[], maxYears = 20): ExportProblem[] {
  const problems: ExportProblem[] = []
  if (form.scope == null) problems.push('scope')
  if (form.subtree.trim() && !/^\d+$/.test(form.subtree.trim())) problems.push('subtree')
  if (!form.parts.length) problems.push('parts')
  if (usesPeriod(form.parts, parts) && !form.allTime) {
    const from = DATE.test(form.from)
    const until = DATE.test(form.until)
    if (!from) problems.push('from')
    if (!until) problems.push('until')
    if (from && until) {
      if (form.from > form.until) problems.push('order')
      else if (Number(form.until.slice(0, 4)) - Number(form.from.slice(0, 4)) > maxYears) problems.push('years')
    }
  }
  return problems
}

/** The body of POST /web/exports for a valid form. */
export function exportBody(form: ExportForm, parts: readonly ExportPartInfo[], timeZone: string, language: string): ExportRequestBody {
  const subtree = form.subtree.trim()
  const body: ExportRequestBody = {
    scope: subtree ? Number(subtree) : (form.scope as number),
    parts: [...form.parts],
    timeZone,
    aggregation: usesAggregation(form.parts, parts) ? form.aggregation : 'NONE',
    xlsx: form.xlsx,
    language,
  }
  if (usesPeriod(form.parts, parts)) {
    if (form.allTime) body.allTime = true
    else {
      body.from = form.from
      body.until = form.until
    }
  }
  if (form.name.trim()) body.name = form.name.trim()
  return body
}

/** The browser's time zone (requests and schedules), Europe/Berlin if unknown. */
export function browserTimeZone(): string {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || 'Europe/Berlin'
  } catch {
    return 'Europe/Berlin'
  }
}

/** Scope by id; sites first in the order of the server (by path). */
export function scopeById(scopes: readonly ExportScope[], id: number | null): ExportScope | null {
  return id == null ? null : (scopes.find((s) => s.id === id) ?? null)
}

/* ---------------------------------------------------------------- jobs */

/** the job list is reloaded this often while a job waits or runs */
export const POLL_MS = 3000

export const ACTIVE_STATES = ['queued', 'running'] as const

export function isActive(job: Pick<ExportJob, 'state'>): boolean {
  return (ACTIVE_STATES as readonly string[]).includes(job.state)
}

/** Polling goes on while a job waits or runs. */
export function anyActive(jobs: readonly Pick<ExportJob, 'state'>[] | null | undefined): boolean {
  return !!jobs?.some(isActive)
}

export type JobBadgeKey = 'queued' | 'running' | 'done' | 'failed' | 'cancelled' | 'expired' | 'unknown'

export function jobBadge(state: string | null | undefined): { key: JobBadgeKey; cls: string } {
  switch (state) {
    case 'queued':
      return { key: 'queued', cls: 'is-unknown' }
    case 'running':
      return { key: 'running', cls: 'is-inProgress' }
    case 'done':
      return { key: 'done', cls: 'is-done' }
    case 'failed':
      return { key: 'failed', cls: 'is-overdue' }
    case 'cancelled':
      return { key: 'cancelled', cls: '' }
    case 'expired':
      return { key: 'expired', cls: '' }
    default:
      return { key: 'unknown', cls: 'is-unknown' }
  }
}

/** Progress of a running job in percent, null without counts. */
export function progressPercent(job: Pick<ExportJob, 'progress'>): number | null {
  const done = job.progress?.done
  const total = job.progress?.total
  if (typeof done !== 'number' || typeof total !== 'number' || total <= 0) return null
  return Math.max(0, Math.min(100, Math.round((done / total) * 100)))
}

/** First characters of a SHA-256 for the table (the full value in the title and the README). */
export function shortSha(sha: string | null | undefined): string {
  return sha ? sha.slice(0, 12) + '…' : '–'
}

/** The job replaces its entry in the list (or comes first). */
export function upsertJob(jobs: readonly ExportJob[], job: ExportJob): ExportJob[] {
  return jobs.some((j) => j.id === job.id) ? jobs.map((j) => (j.id === job.id ? job : j)) : [job, ...jobs]
}

/* ---------------------------------------------------------------- errors */

/** The `code` of an error answer, null without one. */
export function errorCode(e: unknown): string | null {
  if (!(e instanceof HttpError)) return null
  const json = e.json<Record<string, unknown>>()
  const code = json && typeof json === 'object' ? json.code : null
  return typeof code === 'string' ? code : null
}

/** The codes with an own text (`exports.error.<code>`); others fall back to the status. */
export const KNOWN_ERRORS = [
  'SCOPE', 'PARTS', 'PERIOD', 'AGGREGATION', 'PART_RIGHTS', 'JOB_RUNNING', 'BUSY', 'NOT_READY', 'EXPIRED',
  'NAME', 'PARENT', 'SCHEDULE', 'TARGET', 'SFTP', 'EMAIL', 'FOLDER', 'FOLDER_DISABLED', 'RIGHTS', 'RUN_AS',
  'CONFIRM', 'BLOCKED', 'SYS_ADMIN',
] as const

/** Translated text of a failed call: the code's text plus the server's message for the input errors. */
export function exportErrorText(e: unknown, t: (key: string, values?: Record<string, unknown>) => string): string {
  const code = errorCode(e)
  if (code && (KNOWN_ERRORS as readonly string[]).includes(code)) {
    const message = e instanceof HttpError ? e.json<{ message?: unknown }>()?.message : null
    const detail = ['SCOPE', 'PARTS', 'PERIOD', 'SCHEDULE', 'SFTP', 'EMAIL', 'FOLDER'].includes(code) && typeof message === 'string' && message ? ` (${message})` : ''
    return t('exports.error.' + code) + detail
  }
  if (e instanceof HttpError) {
    if (e.status === 401) return t('edit.error.session')
    if (e.status === 403) return t('edit.error.forbidden')
    if (e.status === 404) return t('exports.error.notFound')
    if (e.status === 410) return t('exports.error.EXPIRED')
  }
  return t('exports.error.failed')
}

/* ---------------------------------------------------------------- schedules */

export const PERIODS = ['LAST_DAY', 'LAST_WEEK', 'LAST_MONTH', 'LAST_YEAR'] as const
export const RHYTHMS = ['DAILY', 'WEEKLY', 'MONTHLY'] as const
export const TARGETS = ['FOLDER', 'SFTP', 'EMAIL'] as const

/** "Passwort/Schlüssel": keep the stored one, set a new one, or remove it. */
export type SecretMode = 'keep' | 'set' | 'remove'

export interface ScheduleForm {
  id: number | null
  name: string
  enabled: boolean
  scope: number | null
  parts: string[]
  period: string
  aggregation: string
  xlsx: boolean
  language: string
  timeZone: string
  schedule: string
  time: string
  day: string
  target: string
  folder: string
  sftpHost: string
  sftpPort: string
  sftpUser: string
  sftpDirectory: string
  sftpHostKey: string
  /** a stored fingerprint is reset (the next connection stores the new one) */
  resetHostKey: boolean
  hasPassword: boolean
  hasKey: boolean
  passwordMode: SecretMode
  password: string
  keyMode: SecretMode
  privateKey: string
  recipients: string
}

export function newScheduleForm(scope: number | null, language: string, timeZone: string): ScheduleForm {
  return {
    id: null,
    name: '',
    enabled: true,
    scope,
    parts: [],
    period: 'LAST_MONTH',
    aggregation: 'NONE',
    xlsx: true,
    language,
    timeZone,
    schedule: 'MONTHLY',
    time: '02:00',
    day: '1',
    target: 'EMAIL',
    folder: '',
    sftpHost: '',
    sftpPort: '22',
    sftpUser: '',
    sftpDirectory: '',
    sftpHostKey: '',
    resetHostKey: false,
    hasPassword: false,
    hasKey: false,
    passwordMode: 'set',
    password: '',
    keyMode: 'set',
    privateKey: '',
    recipients: '',
  }
}

const str = (v: unknown, fallback = ''): string => (v == null ? fallback : String(v))

/** The form of a stored schedule; secrets are never in it (only whether one is stored). */
export function scheduleForm(s: ExportSchedule, fallbackTimeZone: string): ScheduleForm {
  const hasPassword = s.sftp?.hasPassword === true
  const hasKey = s.sftp?.hasKey === true
  return {
    id: s.id,
    name: s.name ?? '',
    enabled: s.enabled !== false,
    scope: s.scope ?? null,
    parts: Array.isArray(s.parts) ? s.parts.filter((p) => !!p) : [],
    period: str(s.period, 'LAST_DAY'),
    aggregation: str(s.aggregation, 'NONE'),
    xlsx: s.xlsx !== false,
    language: str(s.language, 'de'),
    timeZone: str(s.timeZone) || fallbackTimeZone,
    schedule: str(s.schedule, 'DAILY').toUpperCase(),
    time: str(s.time, '02:00'),
    day: str(s.day, '1'),
    target: str(s.target, 'EMAIL').toUpperCase(),
    folder: str(s.folder),
    sftpHost: str(s.sftp?.host),
    sftpPort: str(s.sftp?.port, '22') || '22',
    sftpUser: str(s.sftp?.user),
    sftpDirectory: str(s.sftp?.directory),
    sftpHostKey: str(s.sftp?.hostKey),
    resetHostKey: false,
    hasPassword,
    hasKey,
    passwordMode: hasPassword ? 'keep' : 'set',
    password: '',
    keyMode: hasKey ? 'keep' : 'set',
    privateKey: '',
    recipients: Array.isArray(s.recipients) ? s.recipients.filter((r) => !!r).join(', ') : '',
  }
}

/** Split recipients at comma, semicolon or white space. */
export function recipientList(text: string): string[] {
  return text
    .split(/[;,\s]+/)
    .map((r) => r.trim())
    .filter((r) => r.length > 0)
}

const MAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/

export type ScheduleProblem = 'name' | 'scope' | 'parts' | 'time' | 'day' | 'folder' | 'sftpHost' | 'sftpUser' | 'sftpPort' | 'sftpSecret' | 'recipients'

export function scheduleProblems(f: ScheduleForm): ScheduleProblem[] {
  const problems: ScheduleProblem[] = []
  if (!f.name.trim()) problems.push('name')
  if (f.scope == null) problems.push('scope')
  if (!f.parts.length) problems.push('parts')
  if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(f.time.trim())) problems.push('time')
  if (f.schedule !== 'DAILY') {
    const day = Number(f.day)
    const max = f.schedule === 'WEEKLY' ? 7 : 28
    if (!Number.isInteger(day) || day < 1 || day > max) problems.push('day')
  }
  if (f.target === 'FOLDER') {
    const folder = f.folder.trim()
    if (!folder || folder.startsWith('/') || folder.startsWith('\\') || /(^|[\\/])\.\.([\\/]|$)/.test(folder) || /^[a-zA-Z]:/.test(folder)) problems.push('folder')
  } else if (f.target === 'SFTP') {
    if (!f.sftpHost.trim()) problems.push('sftpHost')
    if (!f.sftpUser.trim()) problems.push('sftpUser')
    const port = Number(f.sftpPort)
    if (!Number.isInteger(port) || port < 1 || port > 65535) problems.push('sftpPort')
    const password = f.passwordMode === 'keep' ? f.hasPassword : f.passwordMode === 'set' && f.password.length > 0
    const key = f.keyMode === 'keep' ? f.hasKey : f.keyMode === 'set' && f.privateKey.trim().length > 0
    if (!password && !key) problems.push('sftpSecret')
  } else {
    const list = recipientList(f.recipients)
    if (!list.length || list.some((r) => !MAIL.test(r))) problems.push('recipients')
  }
  return problems
}

/**
 * Body of POST/PUT: a secret is only sent when it is set anew ("" when removed); "keep" leaves it out, so the
 * server keeps the stored one. A new schedule goes below its scope (the class is valid below sites).
 */
export function scheduleBody(f: ScheduleForm): ScheduleBody {
  const body: ScheduleBody = {
    name: f.name.trim(),
    enabled: f.enabled,
    scope: f.scope,
    parts: [...f.parts],
    period: f.period,
    aggregation: f.aggregation,
    xlsx: f.xlsx,
    language: f.language,
    timeZone: f.timeZone,
    schedule: f.schedule,
    time: f.time.trim(),
    day: f.schedule === 'DAILY' ? '' : String(Number(f.day)),
    target: f.target,
  }
  if (f.id == null && f.scope != null) body.parent = f.scope
  if (f.target === 'FOLDER') body.folder = f.folder.trim()
  if (f.target === 'SFTP') {
    const sftp: NonNullable<ScheduleBody['sftp']> = { host: f.sftpHost.trim(), port: String(Number(f.sftpPort)), user: f.sftpUser.trim(), directory: f.sftpDirectory.trim() }
    if (f.resetHostKey) sftp.hostKey = ''
    if (f.passwordMode === 'set' && f.password.length > 0) sftp.password = f.password
    else if (f.passwordMode === 'remove') sftp.password = ''
    if (f.keyMode === 'set' && f.privateKey.trim()) sftp.privateKey = f.privateKey
    else if (f.keyMode === 'remove') sftp.privateKey = ''
    body.sftp = sftp
  }
  if (f.target === 'EMAIL') body.recipients = recipientList(f.recipients)
  return body
}

/** The last status as an object (older versions wrote plain text). */
export function statusOf(s: Pick<ExportSchedule, 'lastStatus'>): ScheduleStatus | null {
  const v = s.lastStatus
  if (v == null || v === '') return null
  if (typeof v === 'string') return { state: 'failed', error: { message: v } }
  return v
}

/* ---------------------------------------------------------------- delete organisation */

/** The typed name matches the organisation name (trimmed, case sensitive, as the server checks). */
export function confirmMatches(typed: string, name: string | null | undefined): boolean {
  const want = (name ?? '').trim()
  return want.length > 0 && typed.trim() === want
}

/** The delete button is enabled: no blockers, the name is typed exactly and a reason is given. */
export function canPurge(preview: Pick<PurgePreview, 'blockers' | 'confirmName' | 'organisation'> | null, typed: string, reason: string): boolean {
  if (!preview) return false
  if (preview.blockers?.length) return false
  if (!reason.trim()) return false
  return confirmMatches(typed, preview.confirmName ?? preview.organisation?.name)
}

/** The organisations among the scopes (only they can be deleted). */
export function organisations(scopes: readonly ExportScope[]): ExportScope[] {
  return scopes.filter((s) => s.className === 'Organization')
}

/** Design system 11: the badge variant of the state classes of {@link jobBadge} and the schedules. */
export function stateVariant(cls: string | null | undefined): 'ok' | 'info' | 'warn' | 'error' | 'neutral' {
  switch (cls) {
    case 'is-done':
      return 'ok'
    case 'is-inProgress':
      return 'info'
    case 'is-dueSoon':
      return 'warn'
    case 'is-overdue':
      return 'error'
    default:
      return 'neutral'
  }
}
