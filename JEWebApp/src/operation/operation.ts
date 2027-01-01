/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { CommandStatus, Connection, ControlPoint, ControlPointList, DeviceCommand, OperationLog, PointRelease, ReleaseUser } from '../api/operation'
import { HttpError } from '../api/http'
import { isoWithOffset } from '../edit/edit'

/*
 * Tender point 14 "Steuerung" (docs/WRITE-BACK.md): reading the server answers defensively, the value rules of a
 * control point as the server checks them (min/max, step counted from min or 0), the ± step buttons, polling a command
 * until it is final, the readable texts of the refusals, the filters of the Steuerungsprotokoll and the dashboard widget
 * setting "Auf Anlage schreiben" (widget key `controlPoint`).
 */

type Translate = (key: string, values?: Record<string, unknown>) => string

export const COMMAND_STATUSES: readonly CommandStatus[] = ['PENDING', 'CLAIMED', 'WRITTEN', 'FAILED', 'TIMEOUT', 'CANCELLED']
const FINAL: readonly string[] = ['WRITTEN', 'FAILED', 'TIMEOUT', 'CANCELLED']

/** WRITTEN, FAILED, TIMEOUT and CANCELLED do not change any more. */
export function isFinalStatus(status: unknown): boolean {
  return typeof status === 'string' && FINAL.includes(status)
}

export function isFinal(command: Pick<DeviceCommand, 'status' | 'final'> | null | undefined): boolean {
  return !!command && (command.final === true || isFinalStatus(command.status))
}

/** CSS modifier of a status badge. */
export function statusClass(status: unknown): 'is-ok' | 'is-error' | 'is-warn' | 'is-open' | 'is-muted' {
  if (status === 'WRITTEN') return 'is-ok'
  if (status === 'FAILED') return 'is-error'
  if (status === 'TIMEOUT') return 'is-warn'
  if (status === 'CANCELLED') return 'is-muted'
  return 'is-open'
}

/** Design system 11: badge variant of a command status (written ok, failed error, timeout warn, running info). */
export function statusVariant(status: unknown): 'ok' | 'error' | 'warn' | 'info' | 'neutral' {
  if (status === 'WRITTEN') return 'ok'
  if (status === 'FAILED') return 'error'
  if (status === 'TIMEOUT') return 'warn'
  if (status === 'CANCELLED') return 'neutral'
  return 'info'
}

/* ---------- answers ---------- */

const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)
const num = (v: unknown): number | null => {
  if (typeof v === 'number') return Number.isFinite(v) ? v : null
  if (typeof v === 'string' && v.trim() !== '') {
    const n = Number(v)
    return Number.isFinite(n) ? n : null
  }
  return null
}
const str = (v: unknown): string | null => (typeof v === 'string' ? v : typeof v === 'number' ? String(v) : null)

function timed(v: unknown): ControlPoint['setpoint'] {
  if (!isObject(v) || typeof v.ts !== 'string') return null
  const value = v.value
  return { value: typeof value === 'number' || typeof value === 'string' ? value : null, ts: v.ts }
}

/** A command of an answer (also a log entry), null if it has no id. */
export function commandOf(raw: unknown): DeviceCommand | null {
  if (!isObject(raw) || typeof raw.id !== 'number') return null
  const status = str(raw.status) ?? 'PENDING'
  return {
    id: raw.id,
    point: num(raw.point) ?? 0,
    site: num(raw.site),
    value: str(raw.value) ?? '',
    status,
    final: raw.final === true || isFinalStatus(status),
    userId: num(raw.userId),
    user: str(raw.user),
    requestedAt: str(raw.requestedAt) ?? '',
    source: str(raw.source),
    reason: str(raw.reason),
    notifier: num(raw.notifier),
    claimedAt: str(raw.claimedAt),
    finishedAt: str(raw.finishedAt),
    oldValue: str(raw.oldValue),
    readbackValue: str(raw.readbackValue),
    message: str(raw.message),
    target: str(raw.target),
    timeout: num(raw.timeout),
    pointName: str(raw.pointName),
    pointPath: str(raw.pointPath),
  }
}

/** A control point of GET /web/operation with every field present. */
export function pointOf(raw: unknown, de = true): ControlPoint | null {
  if (!isObject(raw) || typeof raw.id !== 'number') return null
  const labels = isObject(raw.labels) ? raw.labels : {}
  const unavailable = raw.unavailable === 'DISABLED' || raw.unavailable === 'NOTIFIER_UNREACHABLE' ? raw.unavailable : null
  const last = isObject(raw.last) && typeof raw.last.status === 'string'
    ? { status: raw.last.status, ts: str(raw.last.ts) ?? '', user: str(raw.last.user), value: str(raw.last.value) }
    : null
  return {
    id: raw.id,
    name: str(raw.name) ?? String(raw.id),
    path: str(raw.path) ?? '',
    site: num(raw.site),
    valueType: raw.valueType === 'BOOLEAN' ? 'BOOLEAN' : 'NUMBER',
    unit: str(raw.unit),
    min: num(raw.min),
    max: num(raw.max),
    step: num(raw.step),
    labels: { on: str(labels.on) ?? (de ? 'Ein' : 'On'), off: str(labels.off) ?? (de ? 'Aus' : 'Off') },
    enabled: raw.enabled !== false,
    confirm: raw.confirm !== false,
    canOperate: raw.canOperate === true,
    canEdit: raw.canEdit === true,
    canRelease: raw.canRelease === true,
    connection: num(raw.connection),
    notifier: num(raw.notifier),
    unavailable: unavailable ?? (raw.enabled === false ? 'DISABLED' : null),
    setpoint: timed(raw.setpoint),
    actual: timed(raw.actual),
    actualHidden: raw.actualHidden === true,
    openCommand: commandOf(raw.openCommand),
    last,
  }
}

/** The answer of GET /web/operation (an array of points is accepted as well). */
export function pointListOf(answer: unknown, de = true): ControlPointList {
  const raw = Array.isArray(answer) ? answer : isObject(answer) && Array.isArray(answer.points) ? answer.points : []
  const points = raw.map((p) => pointOf(p, de)).filter((p): p is ControlPoint => p !== null)
  return {
    site: isObject(answer) ? num(answer.site) : null,
    points,
    available: !isObject(answer) || answer.available !== false,
    directory: isObject(answer) ? num(answer.directory) : null,
    directoryName: isObject(answer) ? str(answer.directoryName) : null,
  }
}

/* ---------- release "Steuern" on a single point ---------- */

function releaseUsers(v: unknown): ReleaseUser[] {
  if (!Array.isArray(v)) return []
  const out: ReleaseUser[] = []
  for (const u of v) {
    if (!isObject(u) || typeof u.id !== 'number') continue
    const account = str(u.account) ?? String(u.id)
    out.push({ id: u.id, account, name: str(u.name) || account, level: str(u.level) })
  }
  return out
}

const refOf = (v: unknown): { id: number; name: string } | null => (isObject(v) && typeof v.id === 'number' ? { id: v.id, name: str(v.name) ?? String(v.id) } : null)

/** The answer of GET/PUT /web/operation/{id}/release with every field present. */
export function releaseOf(answer: unknown): PointRelease {
  const a = isObject(answer) ? answer : {}
  return {
    point: refOf(a.point),
    site: refOf(a.site),
    group: refOf(a.group),
    canChange: a.canChange === true,
    users: releaseUsers(a.users),
    viaArea: releaseUsers(a.viaArea),
    candidates: releaseUsers(a.candidates),
  }
}

/** "Erika Muster (erika)", or the account alone when it is the name. */
export function releaseUserText(u: Pick<ReleaseUser, 'name' | 'account'>): string {
  return u.name && u.name !== u.account ? `${u.name} (${u.account})` : u.account
}

const RELEASE_CODES: readonly string[] = ['RIGHTS', 'SELF', 'NO_SHARING']

/** A readable text of a refused release change. */
export function releaseErrorText(e: unknown, t: Translate): string {
  const err = operationError(e)
  if (!err) return t('operation.error.network')
  if (err.code && RELEASE_CODES.includes(err.code)) return t('operation.release.error.' + err.code)
  if (err.status === 401) return t('operation.error.session')
  if (err.status === 403) return t('operation.release.error.RIGHTS')
  if (err.status === 404) return t('operation.release.error.notFound')
  return t('operation.error.server', { status: err.status })
}

export function logOf(answer: unknown): OperationLog {
  const raw = isObject(answer) && Array.isArray(answer.commands) ? answer.commands : []
  return {
    commands: raw.map(commandOf).filter((c): c is DeviceCommand => c !== null),
    next: isObject(answer) ? num(answer.next) : null,
  }
}

/** Whether the user can send a command now: execute right, enabled, JENotifier reachable, no open command. */
export function canSend(point: ControlPoint, available = true): boolean {
  return available && point.canOperate && point.enabled && point.unavailable == null && !point.openCommand
}

/* ---------- values ---------- */

/** A number typed with "," or "." as decimal separator; null if it is none. */
export function parseNumberInput(text: string | number | null | undefined): number | null {
  if (typeof text === 'number') return Number.isFinite(text) ? text : null
  if (typeof text !== 'string') return null
  const t = text.trim().replace(/\s/g, '').replace(',', '.')
  if (!/^[+-]?(\d+(\.\d*)?|\.\d+)$/.test(t)) return null
  const n = Number(t)
  return Number.isFinite(n) ? n : null
}

/** Decimals of a step (0.5 → 1, 0.25 → 2, 1 → 0). */
export function decimalsOf(step: number | null | undefined): number {
  if (step == null || !Number.isFinite(step) || step <= 0) return 0
  const text = String(step)
  const e = /e-(\d+)$/.exec(text)
  if (e) return Number(e[1])
  const dot = text.indexOf('.')
  return dot < 0 ? 0 : Math.min(10, text.length - dot - 1)
}

/** Rounds away binary noise (0.1 + 0.2) to the decimals of the step (at least 6 places without a step). */
function tidy(n: number, step: number | null): number {
  const d = step && step > 0 ? decimalsOf(step) : 6
  return Number(n.toFixed(Math.min(10, d)))
}

export type ValueProblem =
  | { key: 'operation.value.notNumber' }
  | { key: 'operation.value.belowMin'; params: { min: number } }
  | { key: 'operation.value.aboveMax'; params: { max: number } }
  | { key: 'operation.value.step'; params: { step: number; base: number } }

/** The checks of the server (WebOperation.normalize): null if the value may be sent. */
export function valueProblem(point: Pick<ControlPoint, 'min' | 'max' | 'step'>, value: number | null): ValueProblem | null {
  if (value == null || !Number.isFinite(value)) return { key: 'operation.value.notNumber' }
  if (point.min != null && value < point.min - 1e-9) return { key: 'operation.value.belowMin', params: { min: point.min } }
  if (point.max != null && value > point.max + 1e-9) return { key: 'operation.value.aboveMax', params: { max: point.max } }
  if (point.step != null && point.step > 0) {
    const base = point.min ?? 0
    const k = (value - base) / point.step
    if (Math.abs(k - Math.round(k)) > 1e-6) return { key: 'operation.value.step', params: { step: point.step, base } }
  }
  return null
}

export function valueProblemText(problem: ValueProblem, t: Translate, locale: string): string {
  if (problem.key === 'operation.value.notNumber') return t(problem.key)
  const f = (n: number) => n.toLocaleString(locale, { maximumFractionDigits: 10 })
  const params = Object.fromEntries(Object.entries(problem.params).map(([k, v]) => [k, f(v)]))
  return t(problem.key, params)
}

/** The next allowed value one step up (+1) or down (−1): on the step grid, within min/max. */
export function stepValue(point: Pick<ControlPoint, 'min' | 'max' | 'step'>, current: number | null, direction: 1 | -1): number {
  const step = point.step != null && point.step > 0 ? point.step : 1
  const base = point.min ?? 0
  let start = current ?? (point.min ?? point.max ?? 0)
  if (!Number.isFinite(start)) start = base
  const k = (start - base) / step
  const onGrid = Math.abs(k - Math.round(k)) <= 1e-6
  /* off the grid: the first press snaps to the next grid value in that direction */
  const index = onGrid ? Math.round(k) + direction : direction > 0 ? Math.ceil(k) : Math.floor(k)
  let next = base + index * step
  if (point.max != null && next > point.max) next = point.max
  if (point.min != null && next < point.min) next = point.min
  return tidy(next, step)
}

/** The value as a boolean (1/0, true/false, on/off); null if it is none. */
export function boolOf(value: unknown): boolean | null {
  if (typeof value === 'boolean') return value
  if (typeof value === 'number') return value !== 0
  if (typeof value === 'string') {
    const t = value.trim().toLowerCase()
    if (t === 'true' || t === 'on') return true
    if (t === 'false' || t === 'off') return false
    const n = Number(t)
    if (t !== '' && Number.isFinite(n)) return n !== 0
  }
  return null
}

/** The value shown as "Soll": the latest setpoint (a newer open command is shown separately). */
export function setpointValue(point: Pick<ControlPoint, 'setpoint' | 'valueType'>): number | boolean | null {
  const v = point.setpoint?.value
  if (v == null) return null
  if (point.valueType === 'BOOLEAN') return boolOf(v)
  return parseNumberInput(typeof v === 'number' ? v : String(v))
}

/** The value the widgets and the ± buttons start from: the actual (read back) value, else the setpoint. */
export function currentValue(point: Pick<ControlPoint, 'setpoint' | 'actual' | 'valueType'>): number | boolean | null {
  const a = point.actual?.value
  if (a != null) {
    const v = point.valueType === 'BOOLEAN' ? boolOf(a) : parseNumberInput(typeof a === 'number' ? a : String(a))
    if (v != null) return v
  }
  return setpointValue(point)
}

/** A value for the user: the labels for booleans, a number with the point's decimals and unit. */
export function valueText(point: Pick<ControlPoint, 'valueType' | 'labels' | 'unit' | 'step'>, value: unknown, locale: string): string {
  if (value == null || value === '') return '–'
  if (point.valueType === 'BOOLEAN') {
    const b = boolOf(value)
    return b == null ? String(value) : b ? point.labels.on : point.labels.off
  }
  const n = typeof value === 'number' ? value : parseNumberInput(String(value))
  if (n == null) return String(value)
  const d = point.step && point.step > 0 ? decimalsOf(point.step) : undefined
  const text = n.toLocaleString(locale, d != null ? { minimumFractionDigits: d, maximumFractionDigits: d } : { maximumFractionDigits: 6 })
  return point.unit ? `${text} ${point.unit}` : text
}

/* ---------- errors ---------- */

export type OperationCode =
  | 'NO_EXECUTE'
  | 'DISABLED'
  | 'INVALID_VALUE'
  | 'OPEN_COMMAND'
  | 'NOTIFIER_UNREACHABLE'
  | 'NOT_AVAILABLE'
  | 'NOT_CANCELLABLE'

export interface OperationError {
  status: number
  code: string | null
  message: string | null
  command: DeviceCommand | null
}

/** The refusal of the server (`{code, message, command?}`), null for other errors (network). */
export function operationError(e: unknown): OperationError | null {
  if (!(e instanceof HttpError)) return null
  const body = e.json<Record<string, unknown>>()
  return {
    status: e.status,
    code: isObject(body) && typeof body.code === 'string' ? body.code : null,
    message: isObject(body) && typeof body.message === 'string' ? body.message : null,
    command: isObject(body) ? commandOf(body.command) : null,
  }
}

const KNOWN_CODES: readonly string[] = ['NO_EXECUTE', 'DISABLED', 'INVALID_VALUE', 'OPEN_COMMAND', 'NOTIFIER_UNREACHABLE', 'NOT_AVAILABLE', 'NOT_CANCELLABLE']

/**
 * A readable German/English text of a refused command: the code's text (INVALID_VALUE with the limits of the point,
 * OPEN_COMMAND with the open command), else by HTTP status.
 */
export function operationErrorText(
  e: unknown,
  t: Translate,
  locale: string,
  point?: Pick<ControlPoint, 'min' | 'max' | 'step' | 'valueType' | 'labels' | 'unit'> | null,
): string {
  const err = operationError(e)
  if (!err) return t('operation.error.network')
  const code = err.code && KNOWN_CODES.includes(err.code) ? err.code : null
  if (code === 'INVALID_VALUE') {
    const limits = point ? limitsText(point, t, locale) : ''
    return t('operation.error.INVALID_VALUE') + (limits ? ' ' + t('operation.error.limits', { limits }) : '') + (err.message ? ` (${err.message})` : '')
  }
  if (code === 'OPEN_COMMAND' || code === 'NOT_CANCELLABLE') {
    const c = err.command
    if (c) {
      const value = point ? valueText(point, c.value, locale) : c.value
      return t('operation.error.' + code + 'With', { user: c.user ?? '–', value, status: t('operation.status.' + c.status) })
    }
    return t('operation.error.' + code)
  }
  if (code) return t('operation.error.' + code)
  if (err.status === 401) return t('operation.error.session')
  if (err.status === 403) return t('operation.error.NO_EXECUTE')
  if (err.status === 404) return t('operation.error.notFound')
  return t('operation.error.server', { status: err.status })
}

/** "16 bis 24 °C, Schritt 0,5" for the hints and INVALID_VALUE. */
export function limitsText(point: Pick<ControlPoint, 'min' | 'max' | 'step' | 'valueType' | 'unit'>, t: Translate, locale: string): string {
  if (point.valueType === 'BOOLEAN') return ''
  const f = (n: number) => n.toLocaleString(locale, { maximumFractionDigits: 10 })
  const unit = point.unit ? ' ' + point.unit : ''
  const parts: string[] = []
  if (point.min != null && point.max != null) parts.push(t('operation.limits.range', { min: f(point.min), max: f(point.max) }) + unit)
  else if (point.min != null) parts.push(t('operation.limits.min', { min: f(point.min) }) + unit)
  else if (point.max != null) parts.push(t('operation.limits.max', { max: f(point.max) }) + unit)
  if (point.step != null && point.step > 0) parts.push(t('operation.limits.step', { step: f(point.step) }))
  return parts.join(', ')
}

/* ---------- polling ---------- */

export interface PollOptions {
  /** milliseconds between two reads (default 1000) */
  interval?: number
  /** gives up after this many milliseconds without a final state (default: timeout of the command + 60 s) */
  maxMs?: number
  sleep?: (ms: number) => Promise<void>
  /** every answer (also the final one) */
  onUpdate?: (command: DeviceCommand) => void
  /** true stops the loop (component unmounted); the last known command is returned */
  stopped?: () => boolean
  now?: () => number
}

const defaultSleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms))

/**
 * Reads the command every second until it is final (WRITTEN, FAILED, TIMEOUT, CANCELLED) and returns it; read errors
 * are tolerated (the next read tries again) until `maxMs`. The server sets TIMEOUT on its own, so the loop ends.
 */
export async function pollCommand(get: (id: number) => Promise<unknown>, start: DeviceCommand, options: PollOptions = {}): Promise<DeviceCommand> {
  const interval = options.interval ?? 1000
  const sleep = options.sleep ?? defaultSleep
  const now = options.now ?? Date.now
  const maxMs = options.maxMs ?? ((start.timeout ?? 30) + 60) * 1000
  const begin = now()
  let current = start
  while (!isFinal(current)) {
    if (options.stopped?.()) return current
    if (now() - begin > maxMs) return current
    await sleep(interval)
    if (options.stopped?.()) return current
    try {
      const next = commandOf(await get(current.id))
      if (next) {
        current = next
        options.onUpdate?.(current)
      }
    } catch {
      /* temporary error: read again */
    }
  }
  return current
}

/* ---------- Steuerungsprotokoll ---------- */

export interface LogFilter {
  site: number | 'all'
  /** control point id, null = all */
  point: number | null
  /** local days YYYY-MM-DD, '' = open */
  from: string
  until: string
  status: CommandStatus | ''
}

const pad = (n: number) => String(n).padStart(2, '0')
const dayText = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`

export function defaultLogFilter(site: number | 'all', now = Date.now(), days = 30): LogFilter {
  const today = new Date(now)
  return { site, point: null, from: dayText(new Date(today.getFullYear(), today.getMonth(), today.getDate() - days)), until: dayText(today), status: '' }
}

function dayStart(day: string): number | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(day ?? '')
  if (!m) return null
  const d = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]))
  return Number.isNaN(d.getTime()) || d.getDate() !== Number(m[3]) || d.getMonth() !== Number(m[2]) - 1 ? null : d.getTime()
}

/** 'ok', or why the period cannot be used ('invalid': a given date is wrong, 'order': until before from). */
export function logPeriodCheck(filter: Pick<LogFilter, 'from' | 'until'>): 'ok' | 'invalid' | 'order' {
  const from = filter.from ? dayStart(filter.from) : null
  const until = filter.until ? dayStart(filter.until) : null
  if ((filter.from && from == null) || (filter.until && until == null)) return 'invalid'
  return from != null && until != null && until < from ? 'order' : 'ok'
}

/** Query parameters of GET /web/operation/log (local days → ISO with offset, until = end of the day). */
export function operationLogParams(filter: LogFilter, lang: string): URLSearchParams {
  const p = new URLSearchParams()
  if (filter.site !== 'all') p.set('site', String(filter.site))
  if (filter.point != null) p.set('point', String(filter.point))
  const from = filter.from ? dayStart(filter.from) : null
  const until = filter.until ? dayStart(filter.until) : null
  if (from != null) p.set('from', isoWithOffset(from))
  if (until != null) {
    const d = new Date(until)
    p.set('until', isoWithOffset(new Date(d.getFullYear(), d.getMonth(), d.getDate(), 23, 59, 59, 999).getTime()))
  }
  if (filter.status) p.set('status', filter.status)
  if (lang) p.set('lang', lang)
  return p
}

/** One page; `before` = `next` of the previous page (keyset paging). */
export function operationLogQuery(filter: LogFilter, lang: string, before?: number | null): string {
  const p = operationLogParams(filter, lang)
  if (before != null) p.set('before', String(before))
  return p.toString()
}

export type LogFormat = 'csv' | 'xlsx'

export function operationLogExportPath(filter: LogFilter, format: LogFormat, lang: string): string {
  const p = operationLogParams(filter, lang)
  p.set('format', format)
  return `/web/operation/log?${p.toString()}`
}

export function logFileName(format: LogFormat, base: string, now = Date.now()): string {
  return `${base}_${dayText(new Date(now))}.${format}`
}

/** i18n key of a command source ("web-widget" → operation.source.webWidget); unknown sources as they are. */
export function sourceText(source: string | null | undefined, t: Translate, te: (key: string) => boolean): string {
  if (!source) return '–'
  const key = 'operation.source.' + source.replace(/-(\w)/g, (_, c: string) => c.toUpperCase())
  return te(key) ? t(key) : source
}

/* ---------- dashboard widgets: "Auf Anlage schreiben" ---------- */

/** The input widgets that can write to a control point. */
export const INPUT_WIDGET_TYPES: readonly string[] = ['Toggle Switch', 'Slider', 'PlusMinus', 'Value Editor']

/* ---------- control point form ---------- */

export const CONTROL_POINT_CLASS = 'Control Point'

/** Whether the attribute of the generic form is the "Connection" of a control point (choice list of connections). */
export function isConnectionField(className: string | null | undefined, attribute: string): boolean {
  return className === CONTROL_POINT_CLASS && attribute === 'Connection'
}

/** The choices of the connection picker from GET /web/operation/connections: "Name (Klasse) – Pfad", value = id. */
export function connectionChoices(answer: unknown): { value: string; label: string }[] {
  const raw = isObject(answer) && Array.isArray(answer.connections) ? answer.connections : []
  const out: { value: string; label: string }[] = []
  for (const c of raw as Partial<Connection>[]) {
    if (!isObject(c) || typeof c.id !== 'number' || !Number.isInteger(c.id) || c.id <= 0) continue
    const name = typeof c.name === 'string' && c.name ? c.name : String(c.id)
    const kind = typeof c.kind === 'string' && c.kind ? ` (${c.kind})` : ''
    const path = typeof c.path === 'string' && c.path ? ` – ${c.path}` : ''
    out.push({ value: String(c.id), label: name + kind + path })
  }
  return out
}

export function isInputWidget(type: unknown): boolean {
  return typeof type === 'string' && INPUT_WIDGET_TYPES.includes(type)
}

/** The control point id of a widget (source key `controlPoint`, also a numeric string); null if none. */
export function controlPointOf(widget: { controlPoint?: unknown } | Record<string, unknown> | null | undefined): number | null {
  const v = (widget as Record<string, unknown> | null | undefined)?.controlPoint
  const n = typeof v === 'number' ? v : typeof v === 'string' && /^\d+$/.test(v.trim()) ? Number(v.trim()) : NaN
  return Number.isInteger(n) && n > 0 ? n : null
}

/** Sets (id) or removes (null) the key `controlPoint` of a widget source in place; other keys stay. */
export function setControlPoint(widget: Record<string, unknown>, id: number | null): void {
  if (id != null && Number.isInteger(id) && id > 0) widget.controlPoint = id
  else delete widget.controlPoint
}

/** uuid → control point id of the input widgets of a dashboard source (`{Widget: [...]}`). */
export function sourceControlPoints(source: unknown): Map<string, number> {
  const out = new Map<string, number>()
  const list = isObject(source) && Array.isArray(source.Widget) ? source.Widget : []
  for (const w of list) {
    if (!isObject(w) || !isInputWidget(w.WidgetType)) continue
    const id = controlPointOf(w)
    if (id != null && w.uuid != null) out.set(String(w.uuid), id)
  }
  return out
}

/**
 * The value a widget action sends: Toggle = the opposite of the current state, PlusMinus = one step (the point's step,
 * else the widget's increment), Slider / Value Editor = the given number. null if nothing can be sent.
 */
export function widgetCommandValue(
  type: string,
  point: Pick<ControlPoint, 'valueType' | 'min' | 'max' | 'step' | 'setpoint' | 'actual'>,
  action: { toggle?: true; direction?: 1 | -1; value?: number | boolean; increment?: number },
): number | boolean | null {
  const current = currentValue(point)
  if (type === 'Toggle Switch' || point.valueType === 'BOOLEAN') {
    if (typeof action.value === 'boolean') return action.value
    return !(current === true)
  }
  if (action.direction) {
    const step = point.step && point.step > 0 ? point.step : action.increment && action.increment > 0 ? action.increment : null
    return stepValue({ ...point, step }, typeof current === 'number' ? current : null, action.direction)
  }
  return typeof action.value === 'number' && Number.isFinite(action.value) ? action.value : null
}
