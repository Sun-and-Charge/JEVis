/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { HttpError } from '../api/http'
import type { DiskStore, Health, HealthList, Service, ServicesAnswer } from '../api/services'
import { errorCode } from './datasources'
import { objectErrorText } from './objects'

/*
 * Pure helpers of "Verwaltung → Dienste" (E10.5): the state badge of a service, the counts of the tiles, the cycle
 * dialog (number + unit, 10 s … 7 days), the disk rows and the answers in their tolerated shapes.
 */

type T = (key: string, values?: Record<string, unknown>, plural?: number) => string

const SECOND = 1000
const MINUTE = 60 * SECOND
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR

/* ---------- state ---------- */

export type ServiceBadgeKey = 'running' | 'idle' | 'stopped' | 'silent' | 'unused' | 'none'

export interface ServiceBadge {
  key: ServiceBadgeKey
  /** class of the shared badge style */
  cls: string
  /** counts as a problem (tile "Dienste") */
  problem: boolean
}

/**
 * The badge of a service: läuft / wartet / gestoppt / keine Meldung / nicht verwendet / –. A problem is an enabled
 * service that is stopped or silent; a disabled or unused service (a left-over object that no process uses while
 * another object of its class reports) is never a problem.
 */
export function serviceBadge(s: Pick<Service, 'state' | 'enabled'>): ServiceBadge {
  const enabled = s.enabled !== false
  switch ((s.state ?? '').toString().toUpperCase()) {
    case 'RUNNING':
      return { key: 'running', cls: 'is-done', problem: false }
    case 'IDLE':
      return { key: 'idle', cls: 'is-idle', problem: false }
    case 'STOPPED':
      return { key: 'stopped', cls: enabled ? 'is-overdue' : 'is-unknown', problem: enabled }
    case 'SILENT':
      return { key: 'silent', cls: enabled ? 'is-overdue' : 'is-unknown', problem: enabled }
    case 'UNUSED':
      return { key: 'unused', cls: 'is-unknown', problem: false }
    default:
      return { key: 'none', cls: 'is-unknown', problem: false }
  }
}

/* ---------- answers ---------- */

function num(v: unknown): number {
  const n = Number(v)
  return Number.isFinite(n) ? n : 0
}

function isObject(v: unknown): v is Record<string, unknown> {
  return !!v && typeof v === 'object'
}

/** The answer of GET services (`{services, canWrite, disk}` or a plain list). */
export function servicesOf(answer: unknown): ServicesAnswer {
  const raw = Array.isArray(answer) ? answer : isObject(answer) && Array.isArray(answer.services) ? answer.services : []
  const services = (raw as Service[]).filter((s) => isObject(s) && typeof s.id === 'number')
  const canWrite = isObject(answer) && answer.canWrite === true
  const disk = isObject(answer) && Array.isArray(answer.disk) ? (answer.disk as DiskStore[]).filter((d) => isObject(d) && typeof d.mount === 'string') : null
  return { services, canWrite, disk }
}

function listOf<X extends { id: number }>(v: unknown): HealthList<X> {
  const items = isObject(v) && Array.isArray(v.items) ? (v.items as X[]).filter((x) => isObject(x) && typeof x.id === 'number') : []
  const total = isObject(v) && Number.isFinite(Number(v.total)) && v.total != null ? Math.max(num(v.total), items.length) : items.length
  return { total, items }
}

/** The answer of GET health with every list present. */
export function healthOf(answer: unknown): Health {
  const a = isObject(answer) ? answer : {}
  return {
    checkedAt: typeof a.checkedAt === 'string' ? a.checkedAt : null,
    sources: listOf(a.sources),
    cleanData: listOf(a.cleanData),
    calculations: listOf(a.calculations),
    reports: listOf(a.reports),
  }
}

/* ---------- tiles ---------- */

export interface TileCounts {
  services: { total: number; problems: number }
  sources: { total: number; errors: number; overdue: number }
  cleanData: number
  calculations: number
  reports: number
}

/** The numbers of the head tiles. Errors / overdue of the sources are counted in the listed entries. */
export function tileCounts(services: readonly Service[], health: Health | null): TileCounts {
  const items = health?.sources.items ?? []
  return {
    services: { total: services.length, problems: services.filter((s) => serviceBadge(s).problem).length },
    sources: {
      total: health?.sources.total ?? 0,
      errors: items.filter((x) => (x.state ?? '').toUpperCase() === 'ERROR').length,
      overdue: items.filter((x) => num(x.overdueChannels) > 0).length,
    },
    cleanData: health?.cleanData.total ?? 0,
    calculations: health?.calculations.total ?? 0,
    reports: health?.reports.total ?? 0,
  }
}

/* ---------- durations ---------- */

/** A lag as text ("3 Stunden", "2 Tage", "45 Minuten"); '–' without a value. */
export function durationText(ms: number | null | undefined, t: T): string {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms < 0) return '–'
  if (ms >= 2 * DAY) {
    const n = Math.round(ms / DAY)
    return t('services.duration.days', { n }, n)
  }
  if (ms >= 2 * HOUR) {
    const n = Math.round(ms / HOUR)
    return t('services.duration.hours', { n }, n)
  }
  const n = Math.max(1, Math.round(ms / MINUTE))
  return t('services.duration.minutes', { n }, n)
}

/* ---------- cycle dialog ---------- */

export type CycleUnit = 's' | 'min' | 'h'

export const CYCLE_UNITS: readonly CycleUnit[] = ['s', 'min', 'h']
const UNIT_MS: Record<CycleUnit, number> = { s: SECOND, min: MINUTE, h: HOUR }

export const MIN_CYCLE_MS = 10 * SECOND
export const MAX_CYCLE_MS = 7 * DAY

/** The dialog's start values of a cycle: the largest unit that divides it evenly (seconds otherwise). */
export function cycleParts(ms: number | null | undefined): { value: string; unit: CycleUnit } {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms <= 0) return { value: '', unit: 'min' }
  for (const unit of ['h', 'min'] as const) {
    if (ms % UNIT_MS[unit] === 0) return { value: String(ms / UNIT_MS[unit]), unit }
  }
  return { value: String(Math.round((ms / SECOND) * 1000) / 1000), unit: 's' }
}

export type CycleInput = { ms: number } | { problem: string; values?: Record<string, unknown> }

/**
 * The cycle in milliseconds from the dialog's number (comma or point as decimal separator) and unit, or the i18n key
 * of the problem: not a positive number, below 10 s or above 7 days. The result is a whole number of milliseconds.
 */
export function cycleInput(value: string, unit: CycleUnit): CycleInput {
  const text = value.trim().replace(',', '.')
  if (!/^\d+(\.\d+)?$/.test(text)) return { problem: 'services.cycleDialog.problem.number' }
  const ms = Math.round(Number(text) * UNIT_MS[unit])
  if (!Number.isFinite(ms) || ms <= 0) return { problem: 'services.cycleDialog.problem.number' }
  if (ms < MIN_CYCLE_MS || ms > MAX_CYCLE_MS) return { problem: 'services.cycleDialog.problem.range' }
  return { ms }
}

/* ---------- disk ---------- */

export interface DiskRow {
  mount: string
  name: string
  totalBytes: number
  freeBytes: number
  /** free share 0 … 100, one decimal */
  freePct: number
  /** below 10 % free */
  low: boolean
}

export const LOW_DISK_PCT = 10

export function diskRows(disk: readonly DiskStore[] | null | undefined): DiskRow[] {
  return (disk ?? []).map((d) => {
    const total = num(d.totalBytes)
    const free = Math.min(Math.max(num(d.freeBytes), 0), total)
    const freePct = total > 0 ? Math.round((free / total) * 1000) / 10 : 0
    return { mount: d.mount, name: d.name ?? '', totalBytes: total, freeBytes: free, freePct, low: freePct < LOW_DISK_PCT }
  })
}

/** Bytes as text in binary units ("465,8 GB"). */
export function bytesText(bytes: number | null | undefined, locale: string): string {
  if (typeof bytes !== 'number' || !Number.isFinite(bytes) || bytes < 0) return '–'
  const units = ['B', 'KB', 'MB', 'GB', 'TB', 'PB']
  let v = bytes
  let i = 0
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024
    i++
  }
  return `${v.toLocaleString(locale, { maximumFractionDigits: i === 0 ? 0 : 1 })} ${units[i]}`
}

/* ---------- errors ---------- */

/** A 409 of PUT services/{id}: the service was changed in between. */
export function isConflict(e: unknown): boolean {
  return e instanceof HttpError && e.status === 409
}

/** Message of a failed write on the services page. */
export function serviceErrorText(e: unknown, t: T): string {
  if (errorCode(e) === 'BAD_CYCLE') return t('services.error.BAD_CYCLE')
  if (isConflict(e)) return t('services.error.conflict')
  return objectErrorText(e, t)
}

/* ---------- tender point 14: JENotifier instances ---------- */

export interface NotifierInfo {
  /** 'reachable' | 'unreachable' | 'unseen' (no heartbeat since the web service started) */
  state: 'reachable' | 'unreachable' | 'unseen'
  lastSeen: string | null
  host: string | null
  version: string | null
  drivers: string[]
  isDefault: boolean
}

/** The heartbeat of a JENotifier service row; null for other services (the server sends `notifier` only for them). */
export function notifierInfo(s: Service): NotifierInfo | null {
  if (!('notifier' in s)) return null
  const n = s.notifier
  if (!isObject(n)) return { state: 'unseen', lastSeen: null, host: null, version: null, drivers: [], isDefault: false }
  return {
    state: n.reachable === true ? 'reachable' : 'unreachable',
    lastSeen: typeof n.lastSeen === 'string' ? n.lastSeen : null,
    host: typeof n.host === 'string' && n.host ? n.host : null,
    version: typeof n.version === 'string' && n.version ? n.version : null,
    drivers: Array.isArray(n.drivers) ? n.drivers.filter((d): d is string => typeof d === 'string' && !!d) : [],
    isDefault: n.default === true,
  }
}
