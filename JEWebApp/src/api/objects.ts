/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { ValueMark } from './analysis'
import type { HttpClient } from './http'
import type { Version } from './admin'

/*
 * Object tree and generic attribute form (E10.2, docs/WEB-API.md "E10.2 object tree and generic attribute form"): all
 * under /web/admin. The server checks every right; the answers mark what the caller may do (canWrite, canCreate,
 * canDelete) and the UI only hides or disables accordingly. Writes take the `version` of the read object and answer
 * 409 with the current state when it changed meanwhile.
 */

export interface ObjectRef {
  id: number
  name: string
  jevisClass?: string | null
  /** link target: it lies in the recycle bin */
  deleted?: boolean
}

/** One node of GET tree (also the base of an object). */
export interface TreeNode {
  id: number
  name: string
  localName?: string | null
  jevisClass: string
  classLabel?: string | null
  icon?: string | null
  isDirectory?: boolean
  isLink?: boolean
  link?: ObjectRef | null
  /** where the values come from: output of a calculation, target of a data source object, else none */
  origin?: RowOrigin | null
  hasChildren: boolean
  canWrite: boolean
  canCreate: boolean
  canDelete: boolean
  /**
   * roots only: the collecting folder of an object that is on top only because its parent is not readable
   * (Control Center modules, the user's groups, others); null for real roots
   */
  rootGroup?: RootGroup | null
  /** a collecting folder made by the client (negative id), not an object */
  virtual?: boolean
}

export type RootGroup = 'PLUGINS' | 'GROUPS' | 'OTHER'

/** A hit of GET tree/search: the object with the names of its path (root first). */
export interface SearchHit extends Partial<TreeNode> {
  id: number
  name: string
  path?: string[] | string | null
}

export type EditorKind =
  | 'text'
  | 'textarea'
  | 'number'
  | 'integer'
  | 'boolean'
  | 'date'
  | 'datetime'
  | 'time'
  | 'period'
  | 'timezone'
  | 'language'
  | 'calendar'
  | 'enum'
  | 'dynamicEnum'
  | 'selection'
  | 'multiSelection'
  | 'objectTarget'
  | 'attributeTarget'
  | 'password'
  | 'passwordHash'
  | 'file'
  | 'html'
  | 'gps'
  | 'json'
  | 'expression'

/** An option of an enum / selection editor: plain value or value with label. */
export type FieldOption = string | { value: string; label?: string | null }

/** A unit as the server sends it: a label, or a JEVis unit object. */
export type UnitValue = string | { label?: string | null; formula?: string | null; prefix?: string | null } | null

export interface FileValue {
  fileName: string
  size?: number | null
  /** download path below /web/admin (with `ts`) */
  url?: string | null
  /** secret key file (MQTT client key, SSH private key) without write right: no download */
  locked?: boolean
  /** html: the text of the file (up to 1 MB) */
  content?: string | null
}

export interface ExpressionInput {
  /** id of the "Input" child object; absent for a new input */
  id?: number | null
  identifier: string
  /** attribute target "<id>:<attribute>" */
  target: string | null
  /** one of CalcInputType: PERIODIC, STATIC, NON_PERIODIC, ASYNC */
  inputType?: string | null
  /** the server's resolved name of the target (read only) */
  targetName?: string | null
  /** the name of the target's parent (read only) */
  targetParentName?: string | null
  canWrite?: boolean
}

export interface ExpressionValue {
  expression: string | null
  inputs: ExpressionInput[]
  /** variables of the expression without an input (read only) */
  unknownVariables?: string[]
  /** the input types (CalcInputType) with their labels of /i18n */
  inputTypes?: FieldOption[]
}

/** A resolved target of objectTarget / attributeTarget / integer target selectors. */
export interface TargetRef {
  id: number
  name?: string | null
  /** the name of the target's parent */
  parentName?: string | null
  attribute?: string | null
}

export interface AttributeField {
  name: string
  label?: string | null
  description?: string | null
  primitiveType?: string | null
  guiType?: string | null
  editor: EditorKind
  /** LAST or AT_DATE */
  validity?: string | null
  value: unknown
  /** time of the latest sample (ISO) */
  ts?: string | null
  note?: string | null
  /** 1 if the attribute has samples, 0 if not (a flag of the database, not a count) */
  sampleCount?: number | null
  inputUnit?: UnitValue
  displayUnit?: UnitValue
  inputSampleRate?: string | null
  displaySampleRate?: string | null
  options?: FieldOption[] | null
  target?: TargetRef[] | TargetRef | string | null
  readOnly?: boolean
  /** passwords: whether one is set (the value is never sent) */
  isSet?: boolean
  /** json: the configuration model (gapFilling, limits, …) */
  schema?: string | null
  /** version of the field (hash of its latest sample): sent with PUT attributes/{name}, 409 answers the field */
  version?: Version
}

export interface ObjectInfo extends TreeNode {
  localNames?: Record<string, string> | null
  isPublic?: boolean
  parent?: ObjectRef | null
}

/** The output of a calculation (E10.3): the target of its first `Output` child. */
export interface CalculationOutput {
  id: number
  attribute?: string | null
  name: string
  /** names from the root (list) or text */
  path?: string[] | string | null
  className?: string | null
}

export interface CalculationInfo {
  output: CalculationOutput | null
  /** number of Output children (the web edits only the first) */
  outputs: number
  canWrite: boolean
}

/** "Stand" of a data row (E10.3): last "Value" sample, for Clean Data the last raw sample of the parent Data. */
export interface ProgressInfo {
  last: string | null
  raw?: string | null
}

export interface ObjectDetail {
  object: ObjectInfo
  attributes: AttributeField[]
  /** a link: the target whose attributes `attributes` are (writes go there), else null */
  attributesOf?: ObjectRef | null
  /** version of the object (name, local names, public, parent, deleted): for rename, move, delete */
  version: Version
  canWrite: boolean
  canDelete: boolean
  canCreate: boolean
  /** class Calculation (E10.3) */
  calculation?: CalculationInfo | null
  /** Data, Clean Data, Math Data, Forecast Data, Calculation (E10.3) */
  progress?: ProgressInfo | null
  /** Data and String Data (E10.4): the target objects (channels, data points) that write into this row */
  sources?: RowSource[] | null
  /** rows with a value: the calculations writing into the row (or into the row it belongs to, `via`) */
  calculatedBy?: CalculationLink[] | null
  /** rows with a value: the calculations with an input on the row or on a row below it (`via`) */
  usedIn?: CalculationLink[] | null
}

export type RowOrigin = 'calculation' | 'channel'

/** A calculation linked to a row (`calculatedBy` / `usedIn` of GET objects/{id}). */
export interface CalculationLink {
  id: number
  name: string
  path?: string[] | null
  /** `usedIn`: the identifier of the input */
  variable?: string | null
  /** the row below (usedIn) or above (calculatedBy) through which the link runs, null = the object itself */
  via?: { id: number; name: string } | null
}

/** A target object whose target references a data row (E10.4, `sources` of GET objects/{id}). */
export interface RowSource {
  id: number
  name: string
  className?: string | null
  classLabel?: string | null
  dataSource?: { id: number; name: string } | null
  /** the referenced attribute of the row */
  attribute?: string | null
  /** the target attribute of the source object */
  targetAttribute?: string | null
}

/* ---------- E10.3 recalculation and bulk changes ---------- */

export type RecalcRole = 'CLEAN' | 'MATH' | 'FORECAST' | 'CALC_OUTPUT'

export interface RecalcRow {
  id: number
  name: string
  path?: string[] | string | null
  className?: string | null
  role: RecalcRole | string
  /** "Value" samples from `from` (or all) */
  samples: number
  first?: string | null
  last?: string | null
  /** write right on the row; else `reason` (NO_RIGHT) and the row is skipped */
  allowed: boolean
  reason?: string | null
}

export interface RecalcPreview {
  from: string | null
  rows: RecalcRow[]
  calculations?: { id: number; name: string; enabled?: boolean | null }[]
}

export interface FailedRow {
  id: number
  name: string
  error?: string | null
}

export interface RecalcResult {
  rows: number
  samples: number
  failed?: FailedRow[]
}

export type BulkAction = 'limits' | 'gapFilling' | 'multiplier' | 'unitPeriod' | 'enabled'

export interface BulkRow {
  id: number
  name: string
  path?: string[] | string | null
  className?: string | null
  /** class name in the user's language */
  classLabel?: string | null
  before?: unknown
  after?: unknown
  allowed: boolean
  reason?: string | null
}

export interface BulkPreview {
  action: BulkAction | string
  objects: BulkRow[]
  count: number
  allowedCount: number
}

export interface BulkResult {
  changed: number
  failed?: FailedRow[]
}

/** The dependents reset by "Zeitraum löschen" with `dependents=true`. */
export interface DependentsReset {
  rows: number
  samples: number
}

export interface Sample {
  ts: string
  value: unknown
  note?: string | null
  /** R11: number of recorded changes at this time stamp (omitted when 0) */
  corrected?: number
  /** R12: mark of an estimated / marked value (only when marked) */
  mark?: ValueMark
}

export interface AttributeSettings {
  inputUnit: UnitValue
  displayUnit: UnitValue
  inputSampleRate: string | null
  displaySampleRate: string | null
}

/** A unit of GET units, as the Control Center stores it. */
export interface UnitOption {
  /** energy, power, volume, flow, mass, temperature, pressure, electric, time, length, other, none */
  group: string
  label: string
  formula: string
  prefix: string
}

/** A template of NewObjectDialog; the server sends `{id, label}`. */
export type Template = string | { id?: string; name?: string; label?: string | null }

export interface ClassOption {
  name: string
  label?: string | null
  icon?: string | null
  isDirectory?: boolean
  templates?: Template[] | null
  /** the default class of NewObjectDialog */
  default?: boolean
  isDefault?: boolean
  unique?: boolean
  /** create right below the parent for this class */
  canCreate?: boolean
}

export interface NewObjectRequest {
  parent: number
  jevisClass: string
  name: string
  localNames?: Record<string, string>
  count?: number
  withCleanData?: boolean
  template?: string | null
}

export interface CopyRequest {
  parent: number
  name?: string | null
  count?: number
  recursive: boolean
  withValues: boolean
  withSettings: boolean
  remapTargets: boolean
}

export type JobState = 'running' | 'done' | 'failed' | 'cancelled'

export interface CopyJob {
  job?: string
  state: JobState
  /** objects created so far / to create */
  objects?: number | null
  totalObjects?: number | null
  /** samples copied so far / to copy */
  samples?: number | null
  total?: number | null
  /** name of the object being copied (null when finished) */
  current?: string | null
  created?: ObjectRef[] | null
  errors?: string[] | null
}

const BASE = '/web/admin'

let language: string | null = null

/**
 * The language of the answers (labels, local names) and of renames/creates (the name in this language becomes the
 * base name): sent as `lang` with every request once set; the view sets the app's locale.
 */
export function setObjectsLanguage(lang: string | null): void {
  language = lang || null
}

/** Query of a /web/admin request with the language (`lang`) appended; also used by api/datasources. */
export function adminQuery(params: Record<string, string | number | null | undefined>): string {
  return query(params)
}

function query(params: Record<string, string | number | null | undefined>): string {
  const parts = Object.entries({ ...params, lang: language })
    .filter(([, v]) => v !== null && v !== undefined && v !== '')
    .map(([k, v]) => `${k}=${encodeURIComponent(String(v))}`)
  return parts.length ? '?' + parts.join('&') : ''
}

const attr = (id: number, name: string) => `${BASE}/objects/${id}/attributes/${encodeURIComponent(name)}`

/* ---------- tree ---------- */

export function treePath(parent?: number | null): string {
  return `${BASE}/tree` + query({ parent: parent ?? null })
}

/** The readable children of an object; without parent the roots. */
export function loadTree(http: Pick<HttpClient, 'get'>, parent?: number | null): Promise<TreeNode[]> {
  return http.get<TreeNode[]>(treePath(parent))
}

/** The ids from a root to the object (answer: list of ids, or of nodes, or `{path}`). */
export function loadTreePath(http: Pick<HttpClient, 'get'>, id: number): Promise<unknown> {
  return http.get<unknown>(`${BASE}/tree/path` + query({ id }))
}

export function searchTree(http: Pick<HttpClient, 'get'>, q: string, jevisClass?: string | null, limit = 50): Promise<SearchHit[]> {
  return http.get<SearchHit[]>(`${BASE}/tree/search` + query({ q: q.trim(), class: jevisClass ?? null, limit }))
}

/* ---------- units and class icons ---------- */

/** The units offered for input and display unit. */
export function loadUnits(http: Pick<HttpClient, 'get'>): Promise<UnitOption[]> {
  return http.get<UnitOption[]>(`${BASE}/units` + query({}))
}

export function classIconPath(jevisClass: string): string {
  return `${BASE}/classes/${encodeURIComponent(jevisClass)}/icon`
}

/** The icon of a class (404 if it has none). */
export function loadClassIcon(http: Pick<HttpClient, 'getBlob'>, jevisClass: string): Promise<Blob> {
  return http.getBlob(classIconPath(jevisClass))
}

/* ---------- object ---------- */

export function loadObject(http: Pick<HttpClient, 'get'>, id: number): Promise<ObjectDetail> {
  return http.get<ObjectDetail>(`${BASE}/objects/${id}` + query({}))
}

export function renameObject(
  http: Pick<HttpClient, 'put'>,
  id: number,
  change: { name: string; localNames: Record<string, string>; isPublic?: boolean; version: Version },
): Promise<unknown> {
  return http.put<unknown>(`${BASE}/objects/${id}` + query({}), change)
}

export function writeAttribute(
  http: Pick<HttpClient, 'put'>,
  id: number,
  name: string,
  body: { value: unknown; from?: string | null; note?: string | null; version: Version; reason?: string | null },
): Promise<unknown> {
  const payload: Record<string, unknown> = { value: body.value, version: body.version }
  if (body.from) payload.from = body.from
  if (body.note) payload.note = body.note
  /* R11: a write at an existing time stamp overwrites it */
  if (body.reason && body.reason.trim()) payload.reason = body.reason.trim()
  return http.put<unknown>(attr(id, name) + query({}), payload)
}

export function attributeFilePath(id: number, name: string, ts?: string | null): string {
  return attr(id, name) + '/file' + query({ ts: ts ?? null })
}

export function downloadAttributeFile(http: Pick<HttpClient, 'getBlob'>, id: number, name: string, ts?: string | null): Promise<Blob> {
  return http.getBlob(attributeFilePath(id, name, ts))
}

/** Raw bytes, always as application/octet-stream (the file's own type could be a form or JSON type). */
export function uploadAttributeFile(http: Pick<HttpClient, 'postBlob'>, id: number, name: string, file: Blob, fileName: string, from?: string | null): Promise<unknown> {
  const raw = file.type === 'application/octet-stream' ? file : file.slice(0, file.size, 'application/octet-stream')
  return http.postBlob<unknown>(attr(id, name) + '/file' + query({ from: from ?? null, filename: fileName }), raw)
}

export function saveAttributeSettings(http: Pick<HttpClient, 'put'>, id: number, name: string, settings: AttributeSettings): Promise<unknown> {
  return http.put<unknown>(attr(id, name) + '/settings' + query({}), settings)
}

export function samplesPath(id: number, name: string, range: { from?: string | null; until?: string | null; limit?: number | null } = {}): string {
  return attr(id, name) + '/samples' + query({ from: range.from ?? null, until: range.until ?? null, limit: range.limit ?? null })
}

/** History of an attribute, newest first (answer: list or `{samples}`). */
export function loadSamples(http: Pick<HttpClient, 'get'>, id: number, name: string, range: { from?: string | null; until?: string | null; limit?: number | null } = {}): Promise<unknown> {
  return http.get<unknown>(samplesPath(id, name, range))
}

export function deleteSample(http: Pick<HttpClient, 'delete'>, id: number, name: string, ts: string, reason?: string | null): Promise<unknown> {
  return http.delete<unknown>(attr(id, name) + '/samples' + query({ ts, reason: reason?.trim() || null }))
}

/** Deletes a time range; `dependents` (attribute "Value") also resets the derived rows from `from` (E10.3). */
export function deleteSampleRange(http: Pick<HttpClient, 'delete'>, id: number, name: string, from: string, until: string, dependents = false, reason?: string | null): Promise<unknown> {
  return http.delete<unknown>(attr(id, name) + '/samples' + query({ from, until, dependents: dependents ? 'true' : null, reason: reason?.trim() || null }))
}

/* ---------- E10.3 calculation output, recalculation, bulk changes ---------- */

/**
 * Sets the target of the calculation's first Output (`target` "<id>[:<attribute>]") or creates a Data row in the
 * directory `createIn` and uses it; answers the new GET objects/{id}.
 */
export function setCalculationOutput(
  http: Pick<HttpClient, 'put'>,
  id: number,
  body: { target: string; version: Version } | { createIn: number; version: Version },
): Promise<ObjectDetail> {
  return http.put<ObjectDetail>(`${BASE}/objects/${id}/calculation/output` + query({}), body)
}

export function previewRecalculation(http: Pick<HttpClient, 'post'>, id: number, from: string | null): Promise<RecalcPreview> {
  return http.post<RecalcPreview>(`${BASE}/objects/${id}/recalculate/preview` + query({}), { from })
}

export function recalculate(http: Pick<HttpClient, 'post'>, id: number, from: string | null): Promise<RecalcResult> {
  return http.post<RecalcResult>(`${BASE}/objects/${id}/recalculate` + query({}), { from })
}

export function previewBulk(http: Pick<HttpClient, 'post'>, id: number, action: BulkAction, options: Record<string, unknown>): Promise<BulkPreview> {
  return http.post<BulkPreview>(`${BASE}/objects/${id}/bulk/preview` + query({}), { action, options })
}

export function applyBulk(http: Pick<HttpClient, 'post'>, id: number, action: BulkAction, options: Record<string, unknown>): Promise<BulkResult> {
  return http.post<BulkResult>(`${BASE}/objects/${id}/bulk` + query({}), { action, options })
}

/* ---------- create, move, delete, link ---------- */

/** Classes allowed below the object (answer: list, or `{classes, default}`). */
export function loadClasses(http: Pick<HttpClient, 'get'>, id: number): Promise<unknown> {
  return http.get<unknown>(`${BASE}/objects/${id}/classes` + query({}))
}

export function createObjects(http: Pick<HttpClient, 'post'>, request: NewObjectRequest): Promise<unknown> {
  return http.post<unknown>(`${BASE}/objects` + query({}), request)
}

export function moveObject(http: Pick<HttpClient, 'post'>, id: number, parent: number, version: Version): Promise<unknown> {
  return http.post<unknown>(`${BASE}/objects/${id}/move` + query({}), { parent, version })
}

export function deleteObject(http: Pick<HttpClient, 'delete'>, id: number, version: Version): Promise<unknown> {
  return http.delete<unknown>(`${BASE}/objects/${id}` + query({ version: version ?? null }))
}

export function linkObject(http: Pick<HttpClient, 'post'>, id: number, parent: number, name: string): Promise<unknown> {
  return http.post<unknown>(`${BASE}/objects/${id}/link` + query({}), { parent, name })
}

/* ---------- copy jobs ---------- */

export function startCopy(http: Pick<HttpClient, 'post'>, id: number, request: CopyRequest): Promise<{ job: string | number }> {
  return http.post<{ job: string | number }>(`${BASE}/objects/${id}/copy` + query({}), request)
}

export function loadJob(http: Pick<HttpClient, 'get'>, job: string | number): Promise<CopyJob> {
  return http.get<CopyJob>(`${BASE}/jobs/${encodeURIComponent(String(job))}`)
}

export function cancelJob(http: Pick<HttpClient, 'delete'>, job: string | number): Promise<unknown> {
  return http.delete<unknown>(`${BASE}/jobs/${encodeURIComponent(String(job))}`)
}
