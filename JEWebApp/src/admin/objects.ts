/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { HttpError } from '../api/http'
import type {
  AttributeField,
  ClassOption,
  CopyJob,
  ExpressionInput,
  ExpressionValue,
  FieldOption,
  ObjectDetail,
  ObjectRef,
  RootGroup,
  Sample,
  SearchHit,
  TargetRef,
  Template,
  TreeNode,
  UnitValue,
} from '../api/objects'
import { fromDateTimeInput, isoWithOffset, parseUserNumber, toDateTimeInput, writeErrorText, areaErrorCode } from '../edit/edit'
import { configProblem } from './cleanData'

/*
 * Pure helpers of "Verwaltung → Objekte" (E10.2): the visible rows of the lazily loaded tree, the answers of the
 * server in their tolerated shapes, and per attribute editor the form value ("draft") with its conversion to the
 * value that is written and its checks.
 */

type T = (key: string, values?: Record<string, unknown>) => string

/* ---------- tree ---------- */

/** Display name of a node: the local name in the user's language, else the name. */
export function nodeName(n: Pick<TreeNode, 'name' | 'localName'>): string {
  return (n.localName && n.localName.trim()) || n.name
}

/** Ids of the collecting folders at the top of the object tree (negative: never an object id). */
export const ROOT_GROUP_IDS: Record<RootGroup, number> = { PLUGINS: -1, GROUPS: -2, OTHER: -3 }

/** True for a collecting folder of the tree (not an object: no actions, not selectable). */
export function isVirtualNode(n: Pick<TreeNode, 'id'> & { virtual?: boolean }): boolean {
  return !!n.virtual || n.id < 0
}

/**
 * Collects the roots that are only on top because their parent is not readable (`rootGroup` of GET tree) into
 * collapsed folders "Module (Plugins)", "Gruppen", "Weitere" after the real roots; a folder only when it has entries.
 * Display only: the objects keep their ids, the folders get negative ids and their entries as children.
 */
export function groupRoots(nodes: readonly TreeNode[], label: (group: RootGroup, count: number) => string): { roots: TreeNode[]; children: Map<number, TreeNode[]> } {
  const real: TreeNode[] = []
  const groups = new Map<RootGroup, TreeNode[]>()
  for (const n of nodes) {
    const g = n.rootGroup
    if (g === 'PLUGINS' || g === 'GROUPS' || g === 'OTHER') {
      const list = groups.get(g) ?? []
      list.push(n)
      groups.set(g, list)
    } else real.push(n)
  }
  const children = new Map<number, TreeNode[]>()
  const roots = [...real]
  for (const g of ['PLUGINS', 'GROUPS', 'OTHER'] as RootGroup[]) {
    const list = groups.get(g)
    if (!list?.length) continue
    const id = ROOT_GROUP_IDS[g]
    roots.push({
      id,
      name: label(g, list.length),
      jevisClass: '',
      isDirectory: true,
      hasChildren: true,
      canWrite: false,
      canCreate: false,
      canDelete: false,
      virtual: true,
      rootGroup: g,
    })
    children.set(id, list)
  }
  return { roots, children }
}

export interface TreeRow {
  node: TreeNode
  level: number
  parent: number | null
  posinset: number
  setsize: number
}

/** The rows of the tree as shown: roots and the children of expanded nodes, depth first. */
export function visibleRows(roots: readonly TreeNode[], children: ReadonlyMap<number, readonly TreeNode[]>, expanded: ReadonlySet<number>): TreeRow[] {
  const rows: TreeRow[] = []
  const seen = new Set<number>()
  const walk = (list: readonly TreeNode[], level: number, parent: number | null) => {
    list.forEach((node, i) => {
      rows.push({ node, level, parent, posinset: i + 1, setsize: list.length })
      if (expanded.has(node.id) && !seen.has(node.id)) {
        seen.add(node.id)
        const kids = children.get(node.id)
        if (kids) walk(kids, level + 1, node.id)
      }
    })
  }
  walk(roots, 1, null)
  return rows
}

/** Ids of the answer of GET tree/path: ids, nodes or `{path|ids}`. */
export function pathIds(answer: unknown): number[] {
  const list = Array.isArray(answer)
    ? answer
    : answer && typeof answer === 'object'
      ? ((answer as Record<string, unknown>).path ?? (answer as Record<string, unknown>).ids ?? [])
      : []
  if (!Array.isArray(list)) return []
  return list.map((x) => (typeof x === 'number' ? x : x && typeof x === 'object' ? (x as { id?: unknown }).id : Number(x))).filter((x): x is number => typeof x === 'number' && Number.isFinite(x))
}

/** Path of a search hit as text ("Musterwerk › Zähler"). */
export function hitPath(hit: SearchHit): string {
  if (Array.isArray(hit.path)) return hit.path.join(' › ')
  return hit.path ?? ''
}

/** Replaces a node (fresh rights / names) in all loaded lists. */
export function replaceNode(roots: TreeNode[], children: Map<number, TreeNode[]>, node: Partial<TreeNode> & { id: number }): TreeNode[] {
  const patch = (list: TreeNode[]) => list.map((n) => (n.id === node.id ? { ...n, ...node } : n))
  for (const [k, list] of children) children.set(k, patch(list))
  return patch(roots)
}

/* ---------- answers ---------- */

/** The allowed classes and the default class of GET objects/{id}/classes (without those the caller may not create). */
export function normalizeClasses(answer: unknown): { classes: ClassOption[]; defaultName: string | null } {
  const obj = answer && typeof answer === 'object' && !Array.isArray(answer) ? (answer as Record<string, unknown>) : null
  const raw = Array.isArray(answer) ? answer : Array.isArray(obj?.classes) ? (obj!.classes as unknown[]) : []
  const classes = raw.filter((c): c is ClassOption => !!c && typeof c === 'object' && typeof (c as ClassOption).name === 'string' && (c as ClassOption).canCreate !== false)
  const marked = classes.find((c) => c.default === true || c.isDefault === true)
  const fromObj = obj && typeof obj.default === 'string' ? obj.default : null
  return { classes, defaultName: marked?.name ?? fromObj ?? classes[0]?.name ?? null }
}

/** The id sent as `template` (the server sends `{id, label}`). */
export function templateName(tpl: Template): string {
  return typeof tpl === 'string' ? tpl : (tpl.id ?? tpl.name ?? '')
}

export function templateLabel(tpl: Template): string {
  return typeof tpl === 'string' ? tpl : tpl.label || templateName(tpl)
}

/** Objects in an answer: a list, `{objects|created}` or one object. */
export function objectsOf(answer: unknown): ObjectRef[] {
  const obj = answer && typeof answer === 'object' && !Array.isArray(answer) ? (answer as Record<string, unknown>) : null
  const raw = Array.isArray(answer) ? answer : Array.isArray(obj?.objects) ? obj!.objects : Array.isArray(obj?.created) ? obj!.created : obj && typeof obj.id === 'number' ? [obj] : []
  return (raw as unknown[])
    .map((o) => (o && typeof o === 'object' && 'object' in o ? (o as { object: unknown }).object : o))
    .filter((o): o is ObjectRef => !!o && typeof o === 'object' && typeof (o as ObjectRef).id === 'number')
    .map((o) => ({ id: o.id, name: String(o.name ?? o.id), jevisClass: o.jevisClass ?? null }))
}

/** Samples of GET …/samples (list or `{samples}`), newest first. */
export function samplesOf(answer: unknown): Sample[] {
  const raw = Array.isArray(answer) ? answer : answer && typeof answer === 'object' && Array.isArray((answer as { samples?: unknown }).samples) ? (answer as { samples: unknown[] }).samples : []
  return (raw as Sample[])
    .filter((s) => s && typeof s === 'object' && typeof s.ts === 'string')
    .sort((a, b) => Date.parse(b.ts) - Date.parse(a.ts))
}

/** Is the value an ObjectDetail (GET objects/{id}, also a 409 body)? */
export function isObjectDetail(v: unknown): v is ObjectDetail {
  return !!v && typeof v === 'object' && Array.isArray((v as ObjectDetail).attributes) && !!(v as ObjectDetail).object
}

/** The current object of a 409 answer, null if the body has none. */
export function conflictDetail(e: unknown): ObjectDetail | null {
  if (!(e instanceof HttpError) || e.status !== 409) return null
  const json = e.json<Record<string, unknown>>()
  if (isObjectDetail(json)) return json
  if (json && isObjectDetail(json.current)) return json.current
  return null
}

/** The version in a write answer, undefined if there is none. */
export function versionOf(answer: unknown): ObjectDetail['version'] | undefined {
  if (answer && typeof answer === 'object' && 'version' in answer) return (answer as { version: ObjectDetail['version'] }).version
  return undefined
}

/**
 * Progress of a copy job in percent: copied samples of `total` samples, or created objects of `totalObjects` when
 * nothing is copied but objects (null while the totals are unknown).
 */
export function jobProgress(job: CopyJob | null | undefined): number | null {
  if (!job) return null
  if (job.state === 'done') return 100
  const ratio = (done: unknown, total: unknown) => {
    const d = Number(done)
    const n = Number(total)
    return Number.isFinite(n) && n > 0 && Number.isFinite(d) ? d / n : null
  }
  const r = ratio(job.samples, job.total) ?? ratio(job.objects, job.totalObjects)
  return r == null ? null : Math.max(0, Math.min(100, Math.round(r * 100)))
}

export function jobFinished(job: CopyJob | null | undefined): boolean {
  return !!job && job.state !== 'running'
}

/** Names of objects created with a count (" 1", " 2" appended for more than one, as the server does). */
export function numberedNames(name: string, count: number): string[] {
  const base = name.trim()
  if (count <= 1) return [base]
  return Array.from({ length: count }, (_, i) => `${base} ${i + 1}`)
}

export function validCount(count: unknown): boolean {
  return typeof count === 'number' && Number.isInteger(count) && count >= 1 && count <= 99
}

/* ---------- errors ---------- */

const KNOWN = ['CLASS_NOT_ALLOWED', 'INTO_ITSELF', 'JOB_RUNNING', 'NAME', 'INVALID_VALUE', 'TARGET', 'TOO_LARGE', 'TOO_MANY', 'NOT_RECALCULABLE']

/** Message of a failed object write: known code, else the server's message, else the general write error. */
export function objectErrorText(e: unknown, t: T): string {
  if (e instanceof HttpError) {
    const json = e.json<Record<string, unknown>>()
    const code = json && typeof json === 'object' && typeof json.code === 'string' ? json.code : null
    const message = json && typeof json.message === 'string' ? json.message.trim() : ''
    if (code === 'INVALID_VALUE' && message) return `${t('objects.error.INVALID_VALUE')} (${message})`
    if (code && KNOWN.includes(code)) return t('objects.error.' + code)
    if (e.status === 413) return t('objects.error.TOO_LARGE')
    /* area rules (finer site roles): translated by code, without the English message */
    if (areaErrorCode(e)) return writeErrorText(e, t)
    if (message && (e.status === 400 || e.status === 403)) return `${writeErrorText(e, t, 'objects.error.conflict')} (${message})`
  }
  return writeErrorText(e, t, 'objects.error.conflict')
}

/* ---------- units ---------- */

/** Formulas of a unit without dimension ("one", also with the prefix name glued in front). */
const DIMENSIONLESS = /^(none)?(one|1)?$/i

/**
 * Display text of a unit: its label, else its formula without "·"; '' for a dimensionless unit ("one", "NONEone").
 * The prefix is the name of the prefix (NONE, KILO) and never shown.
 */
export function unitText(u: UnitValue | undefined): string {
  if (u == null) return ''
  const text = (typeof u === 'string' ? u : u.label || u.formula || '').trim()
  if (DIMENSIONLESS.test(text)) return ''
  return typeof u === 'string' || u.label ? text : text.replace(/·/g, '')
}

/** The entry of the unit list that a stored unit is (same label, or same formula when it has no label). */
export function unitOptionOf<T extends { label: string; formula: string }>(options: readonly T[], u: UnitValue | undefined): T | null {
  const label = unitText(u)
  if (!label) return options.find((o) => !o.label) ?? null
  const byLabel = options.find((o) => o.label === label)
  if (byLabel) return byLabel
  const formula = u && typeof u === 'object' ? u.formula : null
  return formula ? (options.find((o) => o.formula === formula && unitText(o) === label) ?? null) : null
}

/** Periods offered as sample rates. */
export const COMMON_PERIODS = ['PT1M', 'PT5M', 'PT15M', 'PT30M', 'PT1H', 'P1D', 'P1W', 'P1M', 'P1Y']

const ISO_PERIOD = /^P(?!$)(\d+Y)?(\d+M)?(\d+W)?(\d+D)?(T(?=\d)(\d+H)?(\d+M)?(\d+(\.\d+)?S)?)?$/i

/** ISO 8601 period (PT15M, P1D, P1M) — also "P0D"/"PT0S" for "no period". */
export function isPeriod(text: string): boolean {
  return ISO_PERIOD.test(text.trim())
}

/* ---------- editors ---------- */

export interface GpsDraft {
  lat: string
  lon: string
  ele: string
}

export interface CalendarDraft {
  country: string
  state: string
}

export interface FileDraft {
  file: File | null
}

export interface ExpressionDraft {
  expression: string
  inputs: ExpressionInput[]
}

export type Draft = string | boolean | string[] | GpsDraft | CalendarDraft | FileDraft | ExpressionDraft

/** Editors that keep the value only as write-only secret. */
export const PASSWORD_EDITORS = ['password', 'passwordHash']
export const FILE_EDITORS = ['file', 'html']
/** Editors whose history values can be edited inline in the "Verlauf" panel. */
export const SIMPLE_EDITORS = ['text', 'textarea', 'number', 'integer', 'boolean', 'period', 'timezone', 'language', 'enum', 'dynamicEnum', 'selection', 'date', 'time']

/** Fields that offer "gültig ab": periods and attributes with validity AT_DATE. */
export function needsValidFrom(f: Pick<AttributeField, 'editor' | 'validity'>): boolean {
  return f.editor === 'period' || (f.validity ?? '').toUpperCase() === 'AT_DATE'
}

/** Option value and label. */
export function optionValue(o: FieldOption): string {
  return typeof o === 'string' ? o : o.value
}

export function optionLabel(o: FieldOption): string {
  return typeof o === 'string' ? o : o.label || o.value
}

const pad = (n: number) => String(n).padStart(2, '0')

/** A number for an input field in the user's locale (decimal comma in German). */
export function numberText(n: unknown, locale: string): string {
  const v = typeof n === 'number' ? n : typeof n === 'string' && n.trim() !== '' ? Number(n) : NaN
  if (!Number.isFinite(v)) return n == null ? '' : String(n)
  /* 15 significant digits drop binary rounding noise (11.714559999999999 → 11.71456) and keep every real digit */
  const s = String(Number(v.toPrecision(15)))
  return locale.startsWith('de') ? s.replace('.', ',') : s
}

function asBool(v: unknown): boolean {
  return v === true || v === 1 || v === '1' || (typeof v === 'string' && v.trim().toLowerCase() === 'true')
}

function asText(v: unknown): string {
  if (v == null) return ''
  if (typeof v === 'string') return v
  if (typeof v === 'number' || typeof v === 'boolean') return String(v)
  return JSON.stringify(v)
}

/**
 * 'YYYY-MM-DD' of a date value. The server sends the stored text, which the Control Center writes as a full ISO
 * date-time (midnight in the server's zone, e.g. "2026-04-02T00:00:00.000+02:00"): its date part is the date.
 */
export function dateText(v: unknown): string {
  if (v == null || v === '') return ''
  if (typeof v === 'string' && /^\d{4}-\d{2}-\d{2}/.test(v)) return v.slice(0, 10)
  const ms = typeof v === 'number' ? v : Date.parse(String(v))
  if (!Number.isFinite(ms)) return ''
  const d = new Date(ms)
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

/** datetime-local value of a date-time value. */
export function dateTimeText(v: unknown): string {
  if (v == null || v === '') return ''
  const ms = typeof v === 'number' ? v : Date.parse(String(v))
  return Number.isFinite(ms) ? toDateTimeInput(ms) : ''
}

/**
 * 'HH:mm' or 'HH:mm:ss' of a time value: a plain time, or the time part of the full ISO date-time the Control
 * Center stores ("2026-04-02T07:30:00.000+02:00", wall time of the server's zone).
 */
export function timeText(v: unknown): string {
  const s = asText(v)
  const m = /^(\d{1,2}):(\d{2})(?::(\d{2}))?/.exec(s.includes('T') ? s.slice(s.indexOf('T') + 1) : s)
  if (!m) return ''
  return `${pad(Number(m[1]))}:${m[2]}${m[3] && m[3] !== '00' ? ':' + m[3] : ''}`
}

/** Values of a multi selection (array or text separated by ';' or ','). */
export function multiValues(v: unknown): string[] {
  if (Array.isArray(v)) return v.map(asText).filter(Boolean)
  return asText(v)
    .split(/[;,]/)
    .map((s) => s.trim())
    .filter(Boolean)
}

/** The targets of an objectTarget / attributeTarget value ("12;13:Value"). */
export function parseTargets(text: string): { id: number; attribute: string | null }[] {
  return text
    .split(';')
    .map((s) => s.trim())
    .filter(Boolean)
    .map((s) => {
      const i = s.indexOf(':')
      const id = Number(i < 0 ? s : s.slice(0, i))
      return { id, attribute: i < 0 ? null : s.slice(i + 1).trim() || null }
    })
}

export function formatTargets(list: readonly { id: number; attribute?: string | null }[]): string {
  return list.map((x) => (x.attribute ? `${x.id}:${x.attribute}` : String(x.id))).join(';')
}

const TARGETS = /^\s*\d+(:[^;:]+)?\s*(;\s*\d+(:[^;:]+)?\s*)*$/

/** Resolved targets of a field (the server's `target`). */
export function fieldTargets(f: Pick<AttributeField, 'target'>): TargetRef[] {
  const raw = f.target
  if (raw == null || typeof raw === 'string') return []
  return (Array.isArray(raw) ? raw : [raw]).filter((x) => x && typeof x.id === 'number')
}

export function emptyGps(): GpsDraft {
  return { lat: '', lon: '', ele: '' }
}

function exprOf(v: unknown): ExpressionDraft {
  const e = v && typeof v === 'object' ? (v as Partial<ExpressionValue>) : null
  return {
    expression: e ? asText(e.expression ?? '') : asText(v),
    inputs: Array.isArray(e?.inputs)
      ? e!.inputs.map((i) => ({
          id: i.id ?? null,
          identifier: i.identifier ?? '',
          target: i.target ?? null,
          inputType: i.inputType ?? null,
          ...(i.targetName ? { targetName: i.targetName } : {}),
          ...(i.targetParentName ? { targetParentName: i.targetParentName } : {}),
        }))
      : [],
  }
}

/** Pretty JSON text of a json value (string or object); the text itself if it is not JSON. */
export function prettyJson(v: unknown): string {
  if (v == null || v === '') return ''
  if (typeof v === 'string') {
    try {
      return JSON.stringify(JSON.parse(v), null, 2)
    } catch {
      return v
    }
  }
  return JSON.stringify(v, null, 2)
}

/** Error text of JSON input, null if it is valid (or empty). */
export function jsonProblem(text: string): string | null {
  if (!text.trim()) return null
  try {
    JSON.parse(text)
    return null
  } catch (e) {
    return e instanceof Error ? e.message : String(e)
  }
}

let zones: string[] | null = null
/** The IANA time zones of the browser (empty if it cannot list them). */
export function timeZones(): string[] {
  if (zones) return zones
  const intl = Intl as unknown as { supportedValuesOf?: (k: string) => string[] }
  try {
    zones = typeof intl.supportedValuesOf === 'function' ? intl.supportedValuesOf('timeZone') : []
  } catch {
    zones = []
  }
  if (zones.length && !zones.includes('UTC')) zones = ['UTC', ...zones]
  return zones
}

/** Variables used in an expression (#{name}), without the constants Pi and E. */
export function expressionVariables(expression: string): string[] {
  const out = new Set<string>()
  for (const m of expression.matchAll(/#\{([^}]+)\}/g)) {
    const name = m[1].trim()
    if (name && name !== 'Pi' && name !== 'E') out.add(name)
  }
  return [...out]
}

/** The form value of a field. Passwords start empty (write-only), files without a chosen file. */
export function initialDraft(f: AttributeField, locale: string): Draft {
  const v = f.value
  switch (f.editor) {
    case 'boolean':
      return asBool(v)
    case 'number':
    case 'integer':
      return numberText(v, locale)
    case 'date':
      return dateText(v)
    case 'datetime':
      return dateTimeText(v)
    case 'time':
      return timeText(v)
    case 'multiSelection':
      return multiValues(v)
    case 'calendar': {
      const [country = '', state = ''] = asText(v).split(',')
      return { country: country.trim(), state: state.trim() }
    }
    case 'password':
    case 'passwordHash':
      return ''
    case 'file':
    case 'html':
      return { file: null }
    case 'gps': {
      const g = v && typeof v === 'object' ? (v as Record<string, unknown>) : null
      return g ? { lat: numberText(g.lat, locale), lon: numberText(g.lon, locale), ele: g.ele == null ? '' : numberText(g.ele, locale) } : emptyGps()
    }
    case 'json':
      return prettyJson(v)
    case 'expression':
      return exprOf(v)
    default:
      return asText(v)
  }
}

/** Has the user changed the field? */
export function isDraftDirty(f: AttributeField, draft: Draft, locale: string): boolean {
  if (PASSWORD_EDITORS.includes(f.editor)) return typeof draft === 'string' && draft !== ''
  if (FILE_EDITORS.includes(f.editor)) return !!(draft as FileDraft).file
  return JSON.stringify(draft) !== JSON.stringify(initialDraft(f, locale))
}

export type Conversion = { value: unknown } | { problem: string; values?: Record<string, unknown> }

/**
 * The value to write for a form value, or the i18n key of its problem. Files are uploaded separately (value: the
 * File). Values keep the shape the server sent (a multi selection sent as list goes back as list, JSON sent as text
 * goes back as text).
 */
export function draftValue(f: AttributeField, draft: Draft, locale: string): Conversion {
  const text = typeof draft === 'string' ? draft.trim() : ''
  switch (f.editor) {
    case 'boolean':
      return { value: draft === true }
    case 'number': {
      const n = parseUserNumber(text, locale)
      return n == null ? { problem: 'objects.problem.number' } : { value: n }
    }
    case 'integer': {
      const n = parseUserNumber(text, locale)
      return n == null || !Number.isInteger(n) ? { problem: 'objects.problem.integer' } : { value: n }
    }
    case 'date':
      return /^\d{4}-\d{2}-\d{2}$/.test(text) ? { value: text } : { problem: 'objects.problem.date' }
    case 'datetime': {
      const ms = fromDateTimeInput(text)
      return ms == null ? { problem: 'objects.problem.datetime' } : { value: isoWithOffset(ms) }
    }
    case 'time':
      return /^([01]\d|2[0-3]):[0-5]\d(:[0-5]\d)?$/.test(text) ? { value: text } : { problem: 'objects.problem.time' }
    case 'period':
      return isPeriod(text) ? { value: text.toUpperCase() } : { problem: 'objects.problem.period' }
    case 'timezone': {
      const list = timeZones()
      if (!text) return { problem: 'objects.problem.timezone' }
      return list.length && !list.includes(text) ? { problem: 'objects.problem.timezone' } : { value: text }
    }
    case 'multiSelection': {
      const list = draft as string[]
      return { value: Array.isArray(f.value) ? [...list] : list.join(';') }
    }
    case 'calendar': {
      const c = draft as CalendarDraft
      const country = c.country.trim().toUpperCase()
      if (!country) return c.state.trim() ? { problem: 'objects.problem.calendar' } : { value: '' }
      return { value: c.state.trim() ? `${country},${c.state.trim()}` : country }
    }
    case 'objectTarget':
    case 'attributeTarget':
      if (!text) return { value: '' }
      return TARGETS.test(text) ? { value: text.replace(/\s+/g, '') } : { problem: 'objects.problem.target' }
    case 'password':
    case 'passwordHash':
      return text ? { value: draft as string } : { problem: 'objects.problem.password' }
    case 'file':
    case 'html': {
      const file = (draft as FileDraft).file
      return file ? { value: file } : { problem: 'objects.problem.file' }
    }
    case 'gps': {
      const g = draft as GpsDraft
      const lat = parseUserNumber(g.lat, locale)
      const lon = parseUserNumber(g.lon, locale)
      const ele = g.ele.trim() ? parseUserNumber(g.ele, locale) : null
      if (lat == null || lat < -90 || lat > 90) return { problem: 'objects.problem.lat' }
      if (lon == null || lon < -180 || lon > 180) return { problem: 'objects.problem.lon' }
      if (g.ele.trim() && ele == null) return { problem: 'objects.problem.ele' }
      return { value: ele == null ? { lat, lon } : { lat, lon, ele } }
    }
    case 'json': {
      if (!text) return { value: typeof f.value === 'string' || f.value == null ? '' : null }
      const problem = jsonProblem(text)
      if (problem) return { problem: 'objects.problem.json', values: { reason: problem } }
      const parsed = JSON.parse(text)
      /* limits, gap filling and delta: the checks of the server (E10.3) */
      const invalid = configProblem(f.schema, parsed)
      if (invalid) return invalid
      return { value: f.value != null && typeof f.value === 'object' ? parsed : JSON.stringify(parsed) }
    }
    case 'expression': {
      const e = draft as ExpressionDraft
      const ids = e.inputs.map((i) => i.identifier.trim())
      if (ids.some((x) => !x)) return { problem: 'objects.problem.identifier' }
      const dup = ids.find((x, i) => ids.indexOf(x) !== i)
      if (dup) return { problem: 'objects.problem.identifierTwice', values: { name: dup } }
      if (e.inputs.some((i) => !i.target || !TARGETS.test(i.target))) return { problem: 'objects.problem.inputTarget' }
      const unknown = expressionVariables(e.expression).filter((v) => !ids.includes(v))
      if (unknown.length) return { problem: 'objects.problem.variable', values: { names: unknown.join(', ') } }
      return { value: { expression: e.expression, inputs: e.inputs.map((i) => ({ ...(i.id != null ? { id: i.id } : {}), identifier: i.identifier.trim(), target: i.target, inputType: i.inputType || null })) } }
    }
    default:
      return { value: typeof draft === 'string' ? draft : asText(draft) }
  }
}

/**
 * A number for display in the user's locale: with `decimals` (the "Decimal Places" of the data row) exactly that many
 * decimals, else at most 6, trailing zeros dropped (15.994879999999998 → "15,99488").
 */
export function numberDisplay(v: unknown, locale: string, decimals?: number | null): string {
  const n = typeof v === 'number' ? v : typeof v === 'string' && v.trim() !== '' ? Number(v) : NaN
  if (!Number.isFinite(n)) return asText(v)
  const d = typeof decimals === 'number' && Number.isInteger(decimals) && decimals >= 0 && decimals <= 12 ? decimals : null
  return n.toLocaleString(locale, d == null ? { maximumFractionDigits: 6 } : { minimumFractionDigits: d, maximumFractionDigits: d })
}

/** Short text of a value (form header, history list); numbers with `decimals` (see {@link numberDisplay}). */
export function valueText(f: Pick<AttributeField, 'editor'>, v: unknown, locale: string, t: T, decimals?: number | null): string {
  if (v == null || v === '') return '–'
  switch (f.editor) {
    case 'boolean':
      return asBool(v) ? t('admin.yes') : t('admin.no')
    case 'number':
      return numberDisplay(v, locale, decimals)
    case 'integer':
      return numberDisplay(v, locale, 0)
    case 'password':
    case 'passwordHash':
      return '••••••'
    case 'file':
    case 'html':
    case 'gps':
      if (typeof v === 'object' && v && 'fileName' in v) return String((v as { fileName: unknown }).fileName)
      if (typeof v === 'object' && v && 'lat' in v) {
        const g = v as { lat: number; lon: number; ele?: number }
        return [g.lat, g.lon, g.ele].filter((x) => x != null).join(' / ')
      }
      return asText(v)
    case 'expression':
      return v && typeof v === 'object' ? asText((v as ExpressionValue).expression) : asText(v)
    default: {
      const s = asText(v)
      return s.length > 120 ? s.slice(0, 120) + '…' : s
    }
  }
}

/** Readable name of a target with its parent ("Zähler › Bereinigte Daten"). */
export function targetLabel(name: string | null | undefined, parentName?: string | null): string {
  if (!name) return ''
  return parentName ? `${parentName} › ${name}` : name
}

/* ---------- descriptions ---------- */

const SAFE_TAGS = new Set(['P', 'BR', 'UL', 'OL', 'LI', 'B', 'I', 'EM', 'STRONG', 'CODE'])
const DROP_TAGS = new Set(['SCRIPT', 'STYLE', 'IFRAME', 'OBJECT', 'EMBED', 'TEMPLATE', 'NOSCRIPT', 'SVG', 'MATH', 'HEAD', 'TITLE'])

const escapeHtml = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')

/**
 * A class description as safe HTML: the descriptions may contain HTML (e.g. "<p> … <ul><li>"). Only p, br, ul, ol,
 * li, b, i, em, strong and code are kept, without any attribute; other elements are replaced by their text, script
 * and similar elements dropped. Plain text is escaped, its line breaks kept. '' for no description.
 */
export function descriptionHtml(text: string | null | undefined): string {
  if (!text || !text.trim()) return ''
  if (!/<[a-z!/]/i.test(text)) return escapeHtml(text.trim()).replace(/\n/g, '<br>')
  if (typeof DOMParser === 'undefined') return escapeHtml(text.replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim())
  const doc = new DOMParser().parseFromString(`<body>${text}</body>`, 'text/html')
  const out: string[] = []
  const walk = (node: Node) => {
    node.childNodes.forEach((child) => {
      if (child.nodeType === 3) out.push(escapeHtml(child.textContent ?? ''))
      else if (child.nodeType === 1) {
        const tag = (child as Element).tagName.toUpperCase()
        if (DROP_TAGS.has(tag)) return
        if (SAFE_TAGS.has(tag)) {
          const name = tag.toLowerCase()
          if (name === 'br') {
            out.push('<br>')
            return
          }
          out.push(`<${name}>`)
          walk(child)
          out.push(`</${name}>`)
        } else walk(child)
      }
    })
  }
  walk(doc.body)
  return out.join('').trim()
}

/** Instant as local text ("02.12.2026, 14:15"). */
export function tsText(ts: string | null | undefined, locale: string): string {
  if (!ts) return '–'
  const ms = Date.parse(ts)
  return Number.isFinite(ms) ? new Date(ms).toLocaleString(locale, { dateStyle: 'medium', timeStyle: 'short' }) : ts
}

/** "gültig ab" as ISO for the request, null for "now", undefined if the input is invalid. */
export function validFromIso(text: string): string | null | undefined {
  if (!text.trim()) return null
  const ms = fromDateTimeInput(text)
  return ms == null ? undefined : isoWithOffset(ms)
}

export function fileSizeText(size: number | null | undefined, locale: string): string {
  if (size == null || !Number.isFinite(size)) return ''
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toLocaleString(locale, { maximumFractionDigits: 1 })} KB`
  return `${(size / 1024 / 1024).toLocaleString(locale, { maximumFractionDigits: 1 })} MB`
}

export const MAX_UPLOAD = 20 * 1024 * 1024

/** Languages offered for local names (the app's languages plus those already set). */
export function nameLanguages(localNames: Record<string, string> | null | undefined, appLocales: readonly string[]): string[] {
  const set = new Set<string>(appLocales)
  for (const k of Object.keys(localNames ?? {})) set.add(k)
  return [...set]
}

/** Local names without empty entries. */
export function cleanLocalNames(names: Record<string, string>): Record<string, string> {
  const out: Record<string, string> = {}
  for (const [k, v] of Object.entries(names)) if (v.trim()) out[k] = v.trim()
  return out
}
