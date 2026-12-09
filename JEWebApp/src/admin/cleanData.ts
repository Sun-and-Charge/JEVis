/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { AttributeField, BulkAction, RecalcRow, UnitValue } from '../api/objects'
import { fromDateTimeInput, isoWithOffset, parseUserNumber } from '../edit/edit'
import { numberText } from './objects'

/*
 * Clean data and calculation settings (E10.3, docs/WEB-API.md "E10.3 clean data and calculation settings,
 * recalculation, bulk changes"): the sections of the clean data form, the structured editors of the JSON
 * configurations (limits, gap filling, delta) with their conversion to the Control Center's format, the checks the
 * server also makes, and the requests of the recalculation and the bulk changes. Pure functions, no Vue.
 */

/* ---------- classes and sections ---------- */

export const CLEAN_DATA_CLASS = 'Clean Data'
export const CALCULATION_CLASS = 'Calculation'
/** Classes whose form offers "Neu berechnen …". */
export const RECALC_CLASSES = ['Data', 'Clean Data', 'Math Data', 'Forecast Data', 'Calculation']

export type SectionKey = 'general' | 'limits' | 'delta' | 'gapFilling' | 'alarm' | 'more' | 'calcMain' | 'calcOutput' | 'calcRest' | ''

export interface FormSection {
  key: SectionKey
  fields: AttributeField[]
}

/** Attributes of the named sections of a Clean Data form, in their order (everything else: "Weitere Eigenschaften"). */
export const CLEAN_SECTIONS: { key: SectionKey; names: string[] }[] = [
  {
    key: 'general',
    names: [
      'Enabled',
      'Period',
      'Period Alignment',
      'Period Offset',
      'Value is a Quantity',
      'Conversion to Differential',
      'Value Multiplier',
      'Value Offset',
      'Counter Overflow',
      'Reset By Period',
      'Reset Period',
      'Distribution Reference',
    ],
  },
  { key: 'limits', names: ['Limits Enabled', 'Limits Configuration'] },
  { key: 'delta', names: ['Delta Enabled', 'Delta Config'] },
  { key: 'gapFilling', names: ['GapFilling Enabled', 'Gap Filling Config'] },
  { key: 'alarm', names: ['Alarm Enabled', 'Alarm Config', 'Alarm Log'] },
]

const CALC_MAIN = ['Enabled', 'Expression']
const CALC_REST = ['Static Value', 'All Zero Value']

function pick(fields: readonly AttributeField[], names: readonly string[]): AttributeField[] {
  return names.map((n) => fields.find((f) => f.name === n)).filter((f): f is AttributeField => !!f)
}

/**
 * The sections of the form of a class: Clean Data in the sections of the contract (empty ones left out), Calculation
 * as Enabled + Expression, the output (`calcOutput`, no fields), Static Value + All Zero Value + the rest; any other
 * class one section without heading (key '').
 */
export function formSections(className: string | null | undefined, fields: readonly AttributeField[]): FormSection[] {
  if (className === CLEAN_DATA_CLASS) {
    const used = new Set<string>()
    const out: FormSection[] = []
    for (const s of CLEAN_SECTIONS) {
      const list = pick(fields, s.names)
      list.forEach((f) => used.add(f.name))
      if (list.length) out.push({ key: s.key, fields: list })
    }
    const rest = fields.filter((f) => !used.has(f.name))
    if (rest.length) out.push({ key: 'more', fields: rest })
    return out
  }
  if (className === CALCULATION_CLASS) {
    const main = pick(fields, CALC_MAIN)
    const restNamed = pick(fields, CALC_REST)
    const used = new Set([...main, ...restNamed].map((f) => f.name))
    return [
      { key: 'calcMain', fields: main },
      { key: 'calcOutput', fields: [] },
      { key: 'calcRest', fields: [...restNamed, ...fields.filter((f) => !used.has(f.name))] },
    ]
  }
  return [{ key: '', fields: [...fields] }]
}

/* ---------- gap filling ---------- */

/** GapFillingType without REGRESSION (the processor does not handle it). */
export const GAP_TYPES = ['NONE', 'STATIC', 'INTERPOLATION', 'DEFAULT_VALUE', 'MINIMUM', 'MAXIMUM', 'MEDIAN', 'AVERAGE', 'DELETE']
/** Types that use the reference period, its count and the binding. */
export const REFERENCE_TYPES = ['MINIMUM', 'MAXIMUM', 'MEDIAN', 'AVERAGE', 'DELETE']
export const REFERENCE_PERIODS = ['DAY', 'WEEK', 'MONTH', 'YEAR', 'ALL']
export const BIND_TO = ['NONE', 'WEEKDAY', 'WEEKOFYEAR', 'MONTHOFYEAR']
export const MAX_GAP_ENTRIES = 6

type Json = Record<string, unknown>

/** The form of one JsonGapFillingConfig: texts as typed, the stored object in `raw` (unknown keys are kept). */
export interface GapEntryForm {
  type: string
  /** in seconds (stored in ms) */
  boundary: string
  defaultvalue: string
  referenceperiod: string
  referenceperiodcount: string
  bindtospecific: string
  raw: Json
  /** the texts as read: an untouched text keeps the stored value as it was */
  initial: Record<GapTextKey, string>
}

type GapTextKey = 'type' | 'boundary' | 'defaultvalue' | 'referenceperiod' | 'referenceperiodcount' | 'bindtospecific'
const GAP_KEYS: GapTextKey[] = ['type', 'boundary', 'defaultvalue', 'referenceperiod', 'referenceperiodcount', 'bindtospecific']

const isObj = (v: unknown): v is Json => !!v && typeof v === 'object' && !Array.isArray(v)
const str = (v: unknown): string => (v == null ? '' : typeof v === 'string' ? v : typeof v === 'number' || typeof v === 'boolean' ? String(v) : JSON.stringify(v))

/** A stored number (string or number, decimal point) as number, null if it is none. */
export function storedNumber(v: unknown): number | null {
  if (typeof v === 'number') return Number.isFinite(v) ? v : null
  if (typeof v !== 'string' || !v.trim()) return null
  const n = Number(v.trim())
  return Number.isFinite(n) ? n : null
}

/** Milliseconds (stored) as seconds for the form, in the user's locale. */
export function msToSecondsText(v: unknown, locale: string): string {
  const n = storedNumber(v)
  return n == null ? str(v) : numberText(n / 1000, locale)
}

/** Seconds typed by the user as stored milliseconds (string), null if not a number >= 0. */
export function secondsToMs(text: string, locale: string): string | null {
  const n = parseUserNumber(text, locale)
  if (n == null || n < 0) return null
  return String(Math.round(n * 1000))
}

/** A stored number for the form (decimal comma in German); other text as it is. */
function numberForm(v: unknown, locale: string): string {
  const n = storedNumber(v)
  return n == null ? str(v) : numberText(n, locale)
}

export function gapEntryForm(raw: unknown, locale: string): GapEntryForm {
  const r = isObj(raw) ? { ...raw } : {}
  const form = {
    type: str(r.type).toUpperCase(),
    boundary: msToSecondsText(r.boundary, locale),
    defaultvalue: numberForm(r.defaultvalue, locale),
    referenceperiod: str(r.referenceperiod).toUpperCase(),
    referenceperiodcount: str(r.referenceperiodcount),
    bindtospecific: str(r.bindtospecific).toUpperCase(),
  }
  return { ...form, raw: r, initial: { ...form } }
}

/** A new entry: as the second entry of the Control Center's default (average of the weekday of the last month). */
export function newGapEntry(name: string | null, locale: string, type = 'AVERAGE'): GapEntryForm {
  const raw: Json = { ...(name ? { name } : {}), type, boundary: '2592000000' }
  if (REFERENCE_TYPES.includes(type)) Object.assign(raw, { referenceperiod: 'MONTH', referenceperiodcount: '1', bindtospecific: 'WEEKDAY' })
  const form = gapEntryForm(raw, locale)
  /* a new entry is written completely */
  return { ...form, initial: { type: '', boundary: '', defaultvalue: '', referenceperiod: '', referenceperiodcount: '', bindtospecific: '' } }
}

/** The Control Center's default gap filling (GapFillingEditor.createDefaultConfig). */
export function defaultGapFilling(names: [string, string], locale: string): GapEntryForm[] {
  const first = newGapEntry(names[0], locale, 'INTERPOLATION')
  first.boundary = numberText(3600, locale)
  return [first, newGapEntry(names[1], locale)]
}

/** The entry with a new type; the reference fields get defaults when the type needs them and they are empty. */
export function withGapType(e: GapEntryForm, type: string): GapEntryForm {
  const next = { ...e, type }
  if (REFERENCE_TYPES.includes(type)) {
    if (!next.referenceperiod) next.referenceperiod = 'MONTH'
    if (!next.referenceperiodcount) next.referenceperiodcount = '1'
    if (!next.bindtospecific) next.bindtospecific = 'NONE'
  }
  return next
}

/**
 * The stored object of an entry: `raw` with the changed texts written (numbers as strings with a decimal point as the
 * Control Center writes them, boundary seconds → ms). A text that is not a number is written as typed (the check
 * names it). Untouched texts keep the stored value; an emptied text removes its key.
 */
export function gapEntryJson(e: GapEntryForm, locale: string): Json {
  const out: Json = { ...e.raw }
  for (const k of GAP_KEYS) {
    const text = e[k].trim()
    if (text === e.initial[k].trim()) continue
    if (!text) {
      delete out[k]
      continue
    }
    if (k === 'boundary') out[k] = secondsToMs(text, locale) ?? text
    else if (k === 'defaultvalue') {
      const n = parseUserNumber(text, locale)
      out[k] = n == null ? text : String(n)
    } else out[k] = text
  }
  return out
}

/* ---------- limits and delta ---------- */

export interface MinMaxForm {
  min: string
  max: string
  raw: Json
  initial: { min: string; max: string }
}

export interface LimitsForm {
  schema: 'limits'
  steps: [MinMaxForm, MinMaxForm]
  /** the stored value was a single object (read as step 1) */
  single: boolean
}

export interface GapFillingForm {
  schema: 'gapFilling'
  entries: GapEntryForm[]
}

export interface DeltaForm extends MinMaxForm {
  schema: 'delta'
  maxConfig: GapEntryForm
  /** the stored value had no maxConfig */
  noMaxConfig: boolean
}

export type ConfigForm = LimitsForm | GapFillingForm | DeltaForm

export const STRUCTURED_SCHEMAS = ['limits', 'gapFilling', 'delta']

function minMaxForm(raw: unknown, locale: string): MinMaxForm {
  const r = isObj(raw) ? { ...raw } : {}
  const form = { min: numberForm(r.min, locale), max: numberForm(r.max, locale) }
  return { ...form, raw: r, initial: { ...form } }
}

function minMaxJson(m: MinMaxForm, locale: string): Json {
  const out: Json = { ...m.raw }
  for (const k of ['min', 'max'] as const) {
    const text = m[k].trim()
    if (text === m.initial[k].trim()) continue
    if (!text) delete out[k]
    else {
      const n = parseUserNumber(text, locale)
      out[k] = n == null ? text : typeof m.raw[k] === 'number' ? n : String(n)
    }
  }
  return out
}

/** Names of new entries ("Stufe 1", "Stufe 2"), passed in from the UI. */
export interface ConfigNames {
  step: (n: number) => string
}

/**
 * The form of a JSON configuration, null if the text cannot be shown as form (not JSON, wrong shape, more than six
 * gap filling entries): the raw editor is used then. Empty text = the default of the Control Center.
 */
export function configForm(schema: string | null | undefined, text: string, locale: string, names: ConfigNames): ConfigForm | null {
  let v: unknown = null
  if (text.trim()) {
    try {
      v = JSON.parse(text)
    } catch {
      return null
    }
  }
  switch (schema) {
    case 'limits': {
      if (v != null && !Array.isArray(v) && !isObj(v)) return null
      const list = v == null ? [] : Array.isArray(v) ? v : [v]
      if (list.length > 2 || list.some((x) => !isObj(x))) return null
      const steps = [0, 1].map((i) => minMaxForm(list[i] ?? { name: names.step(i + 1) }, locale)) as [MinMaxForm, MinMaxForm]
      /* a step that is not stored is written only when it gets a value */
      for (let i = list.length; i < 2; i++) steps[i].raw = { ...steps[i].raw, __new: true }
      return { schema: 'limits', steps, single: isObj(v) }
    }
    case 'gapFilling': {
      if (v != null && !Array.isArray(v) && !isObj(v)) return null
      if (v == null) return { schema: 'gapFilling', entries: defaultGapFilling([names.step(1), names.step(2)], locale) }
      const list = Array.isArray(v) ? v : [v]
      if (list.length > MAX_GAP_ENTRIES || list.some((x) => !isObj(x))) return null
      return { schema: 'gapFilling', entries: list.map((x) => gapEntryForm(x, locale)) }
    }
    case 'delta': {
      if (v != null && !isObj(v)) return null
      const r = (v as Json | null) ?? { name: 'Delta Configuration', min: '0', max: '0' }
      if (r.maxConfig != null && !isObj(r.maxConfig)) return null
      const base = minMaxForm(r, locale)
      if (v == null) base.initial = { min: '', max: '' }
      const noMaxConfig = r.maxConfig == null
      const maxConfig = noMaxConfig ? newGapEntry(names.step(2), locale) : gapEntryForm(r.maxConfig, locale)
      return { schema: 'delta', ...base, maxConfig, noMaxConfig }
    }
    default:
      return null
  }
}

/** The stored value of a form (array or object in the Control Center's format). */
export function configJson(form: ConfigForm, locale: string): unknown {
  switch (form.schema) {
    case 'limits': {
      const out: Json[] = []
      form.steps.forEach((s) => {
        const isNew = s.raw.__new === true
        const raw = { ...s.raw }
        delete raw.__new
        const json = minMaxJson({ ...s, raw }, locale)
        if (isNew && json.min === undefined && json.max === undefined) return
        out.push(json)
      })
      return form.single && out.length === 1 ? out[0] : out
    }
    case 'gapFilling':
      return form.entries.map((e) => gapEntryJson(e, locale))
    case 'delta': {
      const out = minMaxJson(form, locale)
      const gap = gapEntryJson(form.maxConfig, locale)
      const touched = GAP_KEYS.some((k) => form.maxConfig[k].trim() !== form.maxConfig.initial[k].trim())
      if (!form.noMaxConfig || touched) out.maxConfig = gap
      return out
    }
  }
}

/* ---------- checks ---------- */

export interface Problem {
  problem: string
  values?: Record<string, unknown>
}

function numberProblem(v: unknown, field: string, n?: number): Problem | null {
  if (v == null || (typeof v === 'string' && !v.trim())) return null
  return storedNumber(v) == null ? { problem: 'objects.clean.problem.number', values: { field, n: n ?? '' } } : null
}

/** Checks one stored gap filling entry as the server does (n: its position, 1 = first). */
export function gapEntryProblem(e: unknown, n: number): Problem | null {
  if (!isObj(e)) return { problem: 'objects.clean.problem.shape' }
  const type = str(e.type).toUpperCase()
  if (!GAP_TYPES.includes(type)) return { problem: 'objects.clean.problem.type', values: { n, type: str(e.type) } }
  if (e.boundary != null && str(e.boundary).trim() !== '') {
    const b = storedNumber(e.boundary)
    if (b == null || b < 0 || !Number.isInteger(b)) return { problem: 'objects.clean.problem.boundary', values: { n } }
  }
  if (type === 'DEFAULT_VALUE') {
    if (storedNumber(e.defaultvalue) == null) return { problem: 'objects.clean.problem.defaultValue', values: { n } }
  } else {
    const p = numberProblem(e.defaultvalue, 'defaultvalue', n)
    if (p) return p
  }
  const needsRef = REFERENCE_TYPES.includes(type)
  const period = str(e.referenceperiod).toUpperCase()
  if ((needsRef || period) && !REFERENCE_PERIODS.includes(period)) return { problem: 'objects.clean.problem.referencePeriod', values: { n } }
  const count = str(e.referenceperiodcount).trim()
  if (needsRef || count) {
    const c = Number(count)
    if (!count || !Number.isInteger(c) || c < 1 || c > 6) return { problem: 'objects.clean.problem.count', values: { n } }
  }
  const bind = str(e.bindtospecific).toUpperCase()
  if ((needsRef || bind) && !BIND_TO.includes(bind)) return { problem: 'objects.clean.problem.bind', values: { n } }
  return null
}

/** Checks a stored configuration of the schemas limits, gapFilling and delta; null for other schemas or if valid. */
export function configProblem(schema: string | null | undefined, v: unknown): Problem | null {
  switch (schema) {
    case 'limits': {
      const list = Array.isArray(v) ? v : [v]
      if (list.length > 2 || list.some((x) => !isObj(x))) return { problem: 'objects.clean.problem.shape' }
      for (let i = 0; i < list.length; i++) {
        const s = list[i] as Json
        const p = numberProblem(s.min, 'min', i + 1) ?? numberProblem(s.max, 'max', i + 1)
        if (p) return p
        const min = storedNumber(s.min)
        const max = storedNumber(s.max)
        if (min != null && max != null && min > max) return { problem: 'objects.clean.problem.minMax', values: { n: i + 1 } }
      }
      return null
    }
    case 'gapFilling': {
      const list = Array.isArray(v) ? v : [v]
      if (list.length > MAX_GAP_ENTRIES) return { problem: 'objects.clean.problem.tooMany', values: { max: MAX_GAP_ENTRIES } }
      for (let i = 0; i < list.length; i++) {
        const p = gapEntryProblem(list[i], i + 1)
        if (p) return p
      }
      return null
    }
    case 'delta': {
      if (!isObj(v)) return { problem: 'objects.clean.problem.shape' }
      const p = numberProblem(v.min, 'min') ?? numberProblem(v.max, 'max')
      if (p) return p
      return v.maxConfig == null ? null : gapEntryProblem(v.maxConfig, 1)
    }
    default:
      return null
  }
}

/* ---------- progress, recalculation ---------- */

/** Path of a row (list of names, root first, or text). */
export function pathText(path: unknown): string {
  if (Array.isArray(path)) return path.map(str).join(' › ')
  return typeof path === 'string' ? path : ''
}

/** Short path for tables: the last `keep` levels with "…" in front when there are more (full path in the tooltip). */
export function shortPathText(path: unknown, keep = 4): string {
  if (!Array.isArray(path) || path.length <= keep) return pathText(path)
  return '… › ' + path.slice(-keep).map(str).join(' › ')
}

/** "from" of a recalculation: null = all values, the ISO time of the input, undefined if the input is invalid. */
export function recalcFrom(all: boolean, input: string): string | null | undefined {
  if (all) return null
  const ms = fromDateTimeInput(input)
  return ms == null ? undefined : isoWithOffset(ms)
}

/** Totals of a preview: rows that are recalculated, their values, skipped rows. */
export function recalcTotals(rows: readonly RecalcRow[]): { rows: number; samples: number; skipped: number } {
  const allowed = rows.filter((r) => r.allowed)
  return { rows: allowed.length, samples: allowed.reduce((s, r) => s + (Number(r.samples) || 0), 0), skipped: rows.length - allowed.length }
}

/* ---------- bulk changes ---------- */

/** The choices of the bulk dialog (limits has two modes). */
export type BulkChoice = 'limitsManual' | 'limitsAuto' | 'gapFilling' | 'multiplier' | 'unitPeriod' | 'enabled'
export const BULK_CHOICES: BulkChoice[] = ['limitsManual', 'limitsAuto', 'gapFilling', 'multiplier', 'unitPeriod', 'enabled']

export interface BulkForm {
  choice: BulkChoice
  step1Min: string
  step1Max: string
  step2Min: string
  step2Max: string
  /** datetime-local */
  autoFrom: string
  autoUntil: string
  minZero: boolean
  toleranceMin: string
  toleranceMax: string
  gapEntries: GapEntryForm[]
  multiplier: string
  /** '' = unchanged, 'true' / 'false' */
  differential: '' | 'true' | 'false'
  validFrom: string
  /** the chosen unit (null = unchanged) */
  unit: UnitValue
  period: string
  enabled: boolean
  className: string
}

export function emptyBulkForm(locale: string, names: [string, string]): BulkForm {
  return {
    choice: 'limitsManual',
    step1Min: '',
    step1Max: '',
    step2Min: '',
    step2Max: '',
    autoFrom: '',
    autoUntil: '',
    minZero: true,
    toleranceMin: numberText(0, locale),
    toleranceMax: numberText(15, locale),
    gapEntries: defaultGapFilling(names, locale),
    multiplier: '',
    differential: '',
    validFrom: '',
    unit: null,
    period: '',
    enabled: true,
    className: '',
  }
}

const ISO_PERIOD = /^P(?!$)(\d+Y)?(\d+M)?(\d+W)?(\d+D)?(T(?=\d)(\d+H)?(\d+M)?(\d+(\.\d+)?S)?)?$/i

/** The request `{action, options}` of a bulk form, or the problem of its input. */
export function bulkRequest(form: BulkForm, locale: string): { action: BulkAction; options: Json } | Problem {
  const num = (text: string) => (text.trim() ? parseUserNumber(text, locale) : null)
  const date = (text: string) => {
    const ms = fromDateTimeInput(text)
    return ms == null ? null : isoWithOffset(ms)
  }
  switch (form.choice) {
    case 'limitsManual': {
      const keys = ['step1Min', 'step1Max', 'step2Min', 'step2Max'] as const
      const options: Json = { mode: 'manual' }
      for (const k of keys) {
        const text = form[k].trim()
        if (!text) continue
        const n = num(text)
        if (n == null) return { problem: 'objects.problem.number' }
        options[k] = n
      }
      if (keys.every((k) => options[k] === undefined)) return { problem: 'objects.bulk.problem.limits' }
      for (const [a, b] of [['step1Min', 'step1Max'], ['step2Min', 'step2Max']] as const) {
        if (typeof options[a] === 'number' && typeof options[b] === 'number' && (options[a] as number) > (options[b] as number))
          return { problem: 'objects.clean.problem.minMax', values: { n: a === 'step1Min' ? 1 : 2 } }
      }
      return { action: 'limits', options }
    }
    case 'limitsAuto': {
      const from = date(form.autoFrom)
      const until = date(form.autoUntil)
      if (!from || !until || Date.parse(until) < Date.parse(from)) return { problem: 'objects.problem.range' }
      const tMin = num(form.toleranceMin) ?? 0
      const tMax = num(form.toleranceMax) ?? 15
      if ((form.toleranceMin.trim() && num(form.toleranceMin) == null) || (form.toleranceMax.trim() && num(form.toleranceMax) == null) || tMin < 0 || tMax < 0)
        return { problem: 'objects.bulk.problem.tolerance' }
      return { action: 'limits', options: { mode: 'auto', from, until, minZero: form.minZero, toleranceMin: tMin, toleranceMax: tMax } }
    }
    case 'gapFilling': {
      if (!form.gapEntries.length) return { problem: 'objects.bulk.problem.gapFilling' }
      const config = form.gapEntries.map((e) => gapEntryJson(e, locale))
      const p = configProblem('gapFilling', config)
      if (p) return p
      return { action: 'gapFilling', options: { config } }
    }
    case 'multiplier': {
      const options: Json = {}
      if (form.multiplier.trim()) {
        const n = num(form.multiplier)
        if (n == null) return { problem: 'objects.problem.number' }
        options.multiplier = n
      }
      if (form.differential) options.differential = form.differential === 'true'
      if (options.multiplier === undefined && options.differential === undefined) return { problem: 'objects.bulk.problem.nothing' }
      const validFrom = date(form.validFrom)
      if (!validFrom) return { problem: 'objects.problem.validFrom' }
      options.validFrom = validFrom
      return { action: 'multiplier', options }
    }
    case 'unitPeriod': {
      const options: Json = {}
      if (form.unit != null) options.unit = form.unit
      const period = form.period.trim().toUpperCase()
      if (period) {
        if (!ISO_PERIOD.test(period)) return { problem: 'objects.problem.period' }
        options.period = period
      }
      if (options.unit === undefined && options.period === undefined) return { problem: 'objects.bulk.problem.nothing' }
      if (period) {
        const validFrom = date(form.validFrom)
        if (!validFrom) return { problem: 'objects.problem.validFrom' }
        options.validFrom = validFrom
      } else if (form.validFrom.trim()) {
        const validFrom = date(form.validFrom)
        if (!validFrom) return { problem: 'objects.problem.validFrom' }
        options.validFrom = validFrom
      }
      return { action: 'unitPeriod', options }
    }
    case 'enabled': {
      const options: Json = { enabled: form.enabled }
      if (form.className.trim()) options.className = form.className.trim()
      return { action: 'enabled', options }
    }
  }
}

/** Short text of a before/after value of the bulk preview. */
export function bulkValueText(v: unknown, locale: string, t: (k: string) => string): string {
  if (v == null || v === '') return '–'
  if (typeof v === 'boolean') return v ? t('admin.yes') : t('admin.no')
  if (typeof v === 'number') return v.toLocaleString(locale, { maximumFractionDigits: 6 })
  if (typeof v === 'string') return v.length > 120 ? v.slice(0, 120) + '…' : v
  if (isObj(v) && ('label' in v || 'formula' in v) && Object.keys(v).every((k) => ['label', 'formula', 'prefix'].includes(k))) return str(v.label || v.formula)
  if (isObj(v)) {
    const parts = Object.entries(v).map(([k, x]) => `${k}: ${bulkValueText(x, locale, t)}`)
    const s = parts.join(', ')
    return s.length > 160 ? s.slice(0, 160) + '…' : s
  }
  const s = JSON.stringify(v)
  return s.length > 160 ? s.slice(0, 160) + '…' : s
}
