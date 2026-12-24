/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { HttpError } from '../api/http'
import type { DataSource, DataSourceDetail, MissingDays, NewTargetObjectRequest, ResolvedTarget, TargetClass, TargetObject, UnitRef } from '../api/datasources'
import type { AttributeField } from '../api/objects'
import { draftValue, initialDraft, isDraftDirty, isPeriod, objectErrorText, type Draft } from './objects'
import { pathText } from './cleanData'

/*
 * Pure helpers of "Verwaltung → Datenquellen" (E10.4): the state badge, the cycle as text, the answers in their
 * tolerated shapes, the target attribute of a target object and the request of "Neuer Kanal mit Datenreihe".
 */

type T = (key: string, values?: Record<string, unknown>, plural?: number) => string

/* ---------- state ---------- */

export type BadgeKey = 'ok' | 'error' | 'idle' | 'none'

/** The badge of the last run: OK / Fehler / Leerlauf / – with the class of the shared badge style. */
export function stateBadge(state: string | null | undefined): { key: BadgeKey; cls: string } {
  switch ((state ?? '').toUpperCase()) {
    case 'OK':
      return { key: 'ok', cls: 'is-done' }
    case 'ERROR':
      return { key: 'error', cls: 'is-overdue' }
    case 'IDLE':
      return { key: 'idle', cls: 'is-idle' }
    default:
      return { key: 'none', cls: 'is-unknown' }
  }
}

const SECOND = 1000
const MINUTE = 60 * SECOND
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR

/** ms in the unit if that gives at most two decimals, else null */
function inUnit(ms: number, unit: number): number | null {
  const v = ms / unit
  const r = Math.round(v * 100) / 100
  return Math.abs(v - r) < 1e-9 ? r : null
}

/**
 * The read cycle as text ("alle 15 Minuten", "alle 7,5 Minuten", "stündlich", "täglich"); '–' without a cycle.
 * Whole days, hours or minutes first; then minutes with up to two decimals (450 s → "alle 7,5 Minuten"); else
 * seconds or ms.
 */
export function cycleText(ms: number | null | undefined, t: T, locale = 'de-DE'): string {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms <= 0) return '–'
  if (ms % DAY === 0) return t('datasources.cycle.days', { n: ms / DAY }, ms / DAY)
  if (ms % HOUR === 0) return t('datasources.cycle.hours', { n: ms / HOUR }, ms / HOUR)
  if (ms % MINUTE === 0) return t('datasources.cycle.minutes', { n: ms / MINUTE }, ms / MINUTE)
  const fraction = (key: string, n: number) => t(key, { n: n.toLocaleString(locale, { maximumFractionDigits: 2 }) }, 2)
  if (ms > MINUTE && ms < DAY) {
    const m = inUnit(ms, MINUTE)
    if (m !== null) return fraction('datasources.cycle.minutes', m)
  }
  if (ms % SECOND === 0) return t('datasources.cycle.seconds', { n: ms / SECOND }, ms / SECOND)
  return t('datasources.cycle.ms', { n: ms }, ms)
}

/**
 * Why a target object is overdue, as tooltip of the badge (server rule ReadoutCheck: never read, last readout too old,
 * a row without new values); null for an unknown or missing reason.
 */
export function overdueReasonText(reason: string | null | undefined, limitHours: number | null | undefined, t: T): string | null {
  if (reason !== 'NO_READOUT' && reason !== 'READOUT_LATE' && reason !== 'ROW_LATE') return null
  return t(`datasources.overdueReason.${reason}`, { hours: typeof limitHours === 'number' ? limitHours : 24 })
}

/**
 * R08: one line for the incomplete days of a target row ("2 Tage mit Lücken …" / "Vollständig …") and the days as
 * tooltip ("05.12.2026: 0 von 96"); null when the row is not checked.
 */
export function missingDaysText(m: MissingDays | null | undefined, locale: string, t: T): { text: string; title: string | null; gaps: boolean } | null {
  if (!m) return null
  const days = Math.round((Date.parse(m.until) - Date.parse(m.from)) / 86_400_000) + 1
  if (!m.count) return { text: t('datasources.missingDays.none', { days }), title: null, gaps: false }
  const fmt = new Intl.DateTimeFormat(locale, { day: '2-digit', month: '2-digit', year: 'numeric', timeZone: 'UTC' })
  const title = m.days.map((d) => t('datasources.missingDays.day', { date: fmt.format(new Date(d.date + 'T00:00:00Z')), found: d.found, expected: d.expected })).join('\n')
  return { text: t('datasources.missingDays.some', { n: m.count, days }, m.count), title, gaps: true }
}

/* ---------- answers ---------- */

function num(v: unknown): number {
  const n = Number(v)
  return Number.isFinite(n) ? n : 0
}

function normalizeSource<S extends DataSource>(s: S): S {
  const c = s.channels
  return { ...s, channels: { total: num(c?.total), overdue: num(c?.overdue), withoutTarget: num(c?.withoutTarget) } }
}

/** The sources of GET datasources (`{sources}` or a list). */
export function sourcesOf(answer: unknown): DataSource[] {
  const raw = Array.isArray(answer) ? answer : answer && typeof answer === 'object' && Array.isArray((answer as { sources?: unknown }).sources) ? (answer as { sources: unknown[] }).sources : []
  return (raw as DataSource[]).filter((s) => s && typeof s === 'object' && typeof s.id === 'number').map(normalizeSource)
}

/** A source of GET datasources/{id} with its target objects. */
export function sourceDetailOf(answer: unknown): DataSourceDetail | null {
  if (!answer || typeof answer !== 'object' || typeof (answer as DataSource).id !== 'number') return null
  const d = answer as DataSourceDetail
  const targets = Array.isArray(d.targets) ? d.targets.filter((x) => x && typeof x.id === 'number') : []
  const containers = Array.isArray(d.containers) ? d.containers.filter((c) => c && typeof c.id === 'number' && typeof c.name === 'string') : []
  return {
    ...normalizeSource(d),
    targets: targets.map((x) => ({ ...x, targets: Array.isArray(x.targets) ? x.targets.filter((r) => r && typeof r.id === 'number') : [] })),
    containers,
  }
}

/** The parents offered for a new channel: the source, its directories/file channels/parsers and its channels (each once). */
export function channelParents(detail: Pick<DataSourceDetail, 'id' | 'name' | 'targets' | 'containers'>): { id: number; name: string }[] {
  const out = [{ id: detail.id, name: detail.name }]
  const seen = new Set([detail.id])
  /* directories, file channels and parsers below the source, shown with their path */
  for (const c of detail.containers ?? []) {
    if (seen.has(c.id)) continue
    seen.add(c.id)
    out.push({ id: c.id, name: [...(c.path ?? []), c.name].join(' › ') })
  }
  for (const x of detail.targets) {
    const c = x.channel
    if (c && !seen.has(c.id)) {
      seen.add(c.id)
      out.push({ id: c.id, name: c.name })
    }
  }
  return out
}

/** Text of a resolved target: "Name (id · attribute)"; a missing one is marked by the caller. */
export function targetText(r: ResolvedTarget): string {
  const attr = r.attribute && r.attribute !== 'Value' ? ' · ' + r.attribute : ''
  return r.name ? `${r.name}${attr}` : `${r.id}${attr}`
}

/** Path of a target object below its source ("Kanäle › Kanal 1"). */
export function objectPath(x: Pick<TargetObject, 'path'>): string {
  return pathText(x.path)
}

/* ---------- target attribute ---------- */

/** The names of the target attribute, in the order the server checks them. */
export const TARGET_ATTRIBUTES = ['Target', 'Target ID', 'Target Id']

/**
 * The target attribute field of a target object's form (null if it has none): the one the server names
 * (`targetAttribute` of the detail), else the first of Target, Target ID, Target Id.
 */
export function targetField(fields: readonly AttributeField[], named?: string | null): AttributeField | null {
  if (named) {
    const f = fields.find((x) => x.name === named)
    if (f) return f
  }
  for (const name of TARGET_ATTRIBUTES) {
    const f = fields.find((x) => x.name === name)
    if (f) return f
  }
  return null
}

/** The value written as new target: "<id>:<attribute>", only the id for object targets. */
export function targetValue(field: Pick<AttributeField, 'editor'>, pick: { id: number; attribute: string | null }): string {
  if (field.editor === 'objectTarget' || !pick.attribute) return String(pick.id)
  return `${pick.id}:${pick.attribute}`
}

/* ---------- new channel with data row ---------- */

export interface NewChannelForm {
  parent: number | null
  className: string | null
  name: string
  /** the form values of the class's fields (by attribute name) */
  drafts: Record<string, Draft>
  rowParent: number | null
  rowName: string
  unit: UnitRef | null
  period: string
  cleanData: boolean
}

export function emptyChannelForm(parent: number | null): NewChannelForm {
  return { parent, className: null, name: '', drafts: {}, rowParent: null, rowName: '', unit: null, period: '', cleanData: true }
}

/** The empty form values of a class's fields. */
export function initialDrafts(fields: readonly AttributeField[], locale: string): Record<string, Draft> {
  const out: Record<string, Draft> = {}
  for (const f of fields) out[f.name] = initialDraft(f, locale)
  return out
}

/** Classes offered for a target object below a parent: those the user may create there. */
export function targetClassOptions(classes: readonly TargetClass[]): TargetClass[] {
  return classes.filter((c) => c && typeof c.name === 'string' && c.canCreate !== false)
}

/** The target classes of GET objects/{id}/target-classes (list or `{classes}`). */
export function targetClassesOf(answer: unknown): TargetClass[] {
  const raw = Array.isArray(answer) ? answer : answer && typeof answer === 'object' && Array.isArray((answer as { classes?: unknown }).classes) ? (answer as { classes: unknown[] }).classes : []
  return (raw as TargetClass[])
    .filter((c) => c && typeof c === 'object' && typeof c.name === 'string')
    .map((c) => ({ ...c, fields: Array.isArray(c.fields) ? c.fields.filter((f) => f && typeof f.name === 'string' && !TARGET_ATTRIBUTES.includes(f.name)) : [] }))
}

export type ChannelRequest = { parent: number; request: NewTargetObjectRequest } | { problem: string; values?: Record<string, unknown>; field?: string }

/**
 * The request of "Neuer Kanal mit Datenreihe", or the i18n key of the first problem. Only the fields the user filled
 * in are sent (empty values are skipped by the server anyway), converted as the object form does.
 */
export function newChannelRequest(form: NewChannelForm, fields: readonly AttributeField[] = [], locale = 'de'): ChannelRequest {
  if (form.parent == null) return { problem: 'datasources.problem.parent' }
  if (!form.className) return { problem: 'datasources.problem.className' }
  const name = form.name.trim()
  if (!name) return { problem: 'datasources.problem.name' }
  const attributes: Record<string, unknown> = {}
  for (const f of fields) {
    const draft = form.drafts[f.name]
    if (draft === undefined || !isDraftDirty(f, draft, locale)) continue
    const conv = draftValue(f, draft, locale)
    if ('problem' in conv) return { problem: conv.problem, values: conv.values, field: f.name }
    attributes[f.name] = conv.value
  }
  if (form.rowParent == null) return { problem: 'datasources.problem.rowParent' }
  const rowName = form.rowName.trim() || name
  const period = form.period.trim().toUpperCase()
  if (period && !isPeriod(period)) return { problem: 'objects.problem.period' }
  const row: NewTargetObjectRequest['row'] = { parent: form.rowParent, name: rowName, cleanData: form.cleanData }
  if (form.unit) row.unit = form.unit
  if (period) row.period = period
  return { parent: form.parent, request: { className: form.className, name, attributes, row } }
}

/* ---------- errors ---------- */

const KNOWN = ['NOT_A_DATA_SOURCE', 'NOT_A_TARGET_CLASS', 'NO_TARGET', 'IMPORT_EXPIRED', 'NO_TIMESTAMP', 'BAD_FORMAT', 'TOO_LARGE']

/** The code of an error answer (`code` or `error`), null if there is none. */
export function errorCode(e: unknown): string | null {
  if (!(e instanceof HttpError)) return null
  const json = e.json<Record<string, unknown>>()
  if (!json || typeof json !== 'object') return null
  const code = typeof json.code === 'string' ? json.code : typeof json.error === 'string' ? json.error : null
  return code
}

/** Message of a failed request of the data source pages: E10.4 codes, else as the object writes. */
export function dataSourceErrorText(e: unknown, t: T): string {
  const code = errorCode(e)
  if (code && KNOWN.includes(code)) {
    const json = e instanceof HttpError ? e.json<Record<string, unknown>>() : null
    const message = json && typeof json.message === 'string' ? json.message.trim() : ''
    const base = t('datasources.error.' + code)
    return message && code !== 'IMPORT_EXPIRED' && code !== 'TOO_LARGE' ? `${base} (${message})` : base
  }
  return objectErrorText(e, t)
}
