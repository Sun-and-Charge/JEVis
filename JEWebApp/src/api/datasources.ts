/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'
import { adminQuery, type AttributeField } from './objects'

/*
 * Data sources, channels and CSV/XLSX import (E10.4, docs/WEB-API.md "E10.4 data sources, channels and CSV import"):
 * all below /web/admin with `lang`. The server checks every right; the answers mark what the caller may do.
 */

const BASE = '/web/admin'

export type RunState = 'OK' | 'ERROR' | 'IDLE'

export interface ChannelCounts {
  total: number
  overdue: number
  withoutTarget: number
}

/** One data source of GET datasources. */
export interface DataSource {
  id: number
  name: string
  className: string
  classLabel?: string | null
  /** names from the root (list) or text */
  path?: string[] | string | null
  enabled?: boolean | null
  manualTrigger?: boolean | null
  /** the class has "Manual Trigger" ("Jetzt abrufen" is possible) */
  hasManualTrigger?: boolean | null
  /** "Read Cycle" in milliseconds */
  cycleMs?: number | null
  timezone?: string | null
  lastRun?: string | null
  lastRunState?: RunState | string | null
  lastRunMessage?: string | null
  nextRun?: string | null
  latestReportedHours?: number | null
  /** the limit in force: the source value, else the JEStatus service value, else 24; null = not checked */
  limitHours?: number | null
  channels?: ChannelCounts | null
  canWrite?: boolean
  /** time of the newest file a parser could not read (kept at its channel, "Failed Files"); null = none */
  lastFailedFile?: string | null
}

/** A file a parser could not read without errors, kept at the channel for 90 days ("Failed Files"). */
export interface FailedFile {
  channel: { id: number; name: string }
  /** time stamp of the copy (download key) */
  ts: string
  name: string
  /** first line of the note: name, size, checksum */
  info?: string | null
  /** the parser errors (rest of the note) */
  errors?: string | null
}

/** A target of a target object (`"<id>[:<attribute>]"`, resolved). */
export interface ResolvedTarget {
  id: number
  attribute?: string | null
  name?: string | null
  path?: string[] | string | null
  className?: string | null
  /** the object does not exist or is not readable (then only the id is given) */
  missing?: boolean
  /** R08: incomplete days of a row whose period divides a day (null = not checked, e.g. monthly or async rows) */
  missingDays?: MissingDays | null
}

/** R08: days with fewer values than the period requires, yesterday and the days before. */
export interface MissingDays {
  from: string
  until: string
  count: number
  days: { date: string; found: number; expected: number }[]
}

/** A target object (channel or data point) below a source. */
export interface TargetObject {
  id: number
  name: string
  className: string
  classLabel?: string | null
  channel?: { id: number; name: string } | null
  /** names from the source to the object, excluding the source */
  path?: string[] | string | null
  lastReadout?: string | null
  overdue?: boolean
  /** why it is overdue (ReadoutCheck): NO_READOUT, READOUT_LATE or ROW_LATE */
  overdueReason?: string | null
  targets?: ResolvedTarget[] | null
  /** the attribute to PUT for "Ziel ändern" (Target, Target ID or Target Id) */
  targetAttribute?: string | null
  /** the stored target text */
  targetValue?: string | null
  canWrite?: boolean
}

/** An object below the source that can hold new channels or data points (directories, file channels, parsers). */
export interface SourceContainer {
  id: number
  name: string
  className?: string
  classLabel?: string
  /** names from the source to the object, excluding both */
  path?: string[]
}

export interface DataSourceDetail extends DataSource {
  targets: TargetObject[]
  containers?: SourceContainer[]
  failedFiles?: FailedFile[]
}

/** A class allowed below an object that has a target attribute (GET objects/{id}/target-classes). */
export interface TargetClass {
  name: string
  label?: string | null
  icon?: string | null
  targetAttribute?: string | null
  canCreate?: boolean
  /** E10.2 fields without value (no target, Last Readout, passwords, files, HTML, GPS) */
  fields?: AttributeField[] | null
}

export interface UnitRef {
  label: string
  formula: string
  prefix: string
}

export interface NewTargetObjectRequest {
  className: string
  name: string
  attributes: Record<string, unknown>
  row: { parent: number; name: string; unit?: UnitRef; period?: string; cleanData: boolean }
}

export interface NewTargetObjectResult {
  object: { id: number; name: string }
  row: { id: number; name: string }
  clean?: { id: number } | null
}

export function loadDataSources(http: Pick<HttpClient, 'get'>, site?: number | null): Promise<{ sources: DataSource[] }> {
  return http.get<{ sources: DataSource[] }>(`${BASE}/datasources` + adminQuery({ site: site ?? null }))
}

export function loadDataSource(http: Pick<HttpClient, 'get'>, id: number): Promise<DataSourceDetail> {
  return http.get<DataSourceDetail>(`${BASE}/datasources/${id}` + adminQuery({}))
}

/** "Jetzt abrufen": Manual Trigger = true; the DataCollector picks it up in its next cycle. */
export function triggerDataSource(http: Pick<HttpClient, 'post'>, id: number): Promise<{ manualTrigger: boolean }> {
  return http.post<{ manualTrigger: boolean }>(`${BASE}/datasources/${id}/trigger` + adminQuery({}), {})
}

export function loadTargetClasses(http: Pick<HttpClient, 'get'>, parent: number): Promise<TargetClass[]> {
  return http.get<TargetClass[]>(`${BASE}/objects/${parent}/target-classes` + adminQuery({}))
}

/** "Neuer Kanal mit Datenreihe": the target object below `parent`, the data row and the target, all or nothing. */
export function createTargetObject(http: Pick<HttpClient, 'post'>, parent: number, request: NewTargetObjectRequest): Promise<NewTargetObjectResult> {
  return http.post<NewTargetObjectResult>(`${BASE}/objects/${parent}/target-object` + adminQuery({}), request)
}

/* ---------- MQTT topic browser ---------- */

export interface MqttItem {
  name: string
  value: unknown
  type?: string
}

export interface MqttTopic {
  topic: string
  count: number
  retained: boolean
  /** the last payload, UTF-8 text or hex, at most 500 characters */
  payload: string
  encoding: 'utf8' | 'hex'
  truncated: boolean
  /** suggested channel format */
  format: 'PLAIN' | 'JSON' | 'SPARKPLUG_B'
  /** PLAIN payload that is a number, else null */
  numeric: number | null
  /** numeric JSON leaves */
  paths: { path: string; value: unknown }[]
  /** Sparkplug B metrics (aliases resolved from births seen) */
  metrics: MqttItem[]
}

export interface MqttBrowseResult {
  filter: string
  seconds: number
  messages: number
  more: boolean
  topics: MqttTopic[]
}

/** Listens on the broker of an MQTT Broker source for some seconds (write right on the source). */
export function browseMqtt(http: Pick<HttpClient, 'post'>, id: number, request: { filter?: string; seconds?: number }): Promise<MqttBrowseResult> {
  return http.post<MqttBrowseResult>(`${BASE}/datasources/${id}/mqtt/browse` + adminQuery({}), request)
}

/* ---------- CSV/XLSX import ---------- */

export type ColumnKind = 'DATETIME' | 'DATE' | 'TIME' | 'NUMBER' | 'TEXT' | 'EMPTY'

export interface DetectedColumn {
  index: number
  header?: string | null
  kind: ColumnKind | string
  format?: string | null
}

export interface DetectedFormat {
  charset?: string | null
  delimiter?: string | null
  quote?: string | null
  headerRows?: number | null
  decimalSeparator?: string | null
  thousandSeparator?: string | null
  columns: DetectedColumn[]
}

export interface UploadedFile {
  token: string
  fileName: string
  sheets?: string[] | null
  detected: DetectedFormat
  /** the first 50 rows after the header rows, raw */
  rows: string[][]
  /** number of data rows after the header rows */
  totalRows?: number | null
}

/** Body of POST import/parse: the uploaded file read anew with these settings (missing ones detected). */
export interface ParseRequest {
  token: string
  sheet?: string
  charset?: string
  delimiter?: string
  quote?: string
  headerRows?: number
  decimalSeparator?: '.' | ','
  thousandSeparator?: string
}

export type TimestampSpec = { dateTime: { column: number; format: string } } | { date: { column: number; format: string }; time: { column: number; format: string } }

export interface ImportRequest {
  token: string
  sheet?: string
  charset?: string
  delimiter: string
  quote: string
  headerRows: number
  decimalSeparator: '.' | ','
  thousandSeparator?: string
  timezone: string
  timestamp: TimestampSpec
  columns: { column: number; target: string }[]
  conflict: 'keep' | 'overwrite'
  recalculate: boolean
  note?: string
  /** R11 (apply only): the preview's plausibility warnings were checked */
  confirmWarnings?: boolean
  /** R11 (apply only): why existing values are overwritten (required when conflicts are overwritten) */
  reason?: string
}

export interface ImportTarget {
  id: number
  attribute?: string | null
  name?: string | null
  path?: string[] | string | null
  unit?: string | null
}

export interface PreviewRow {
  column: number
  target: ImportTarget
  values: number
  first?: string | null
  last?: string | null
  conflicts: number
  errors: number
  allowed: boolean
  reason?: string | null
  /** R11: number of plausibility warnings of the row */
  warnings?: number | null
  /** R11: the first warnings `{timestamp, value, code, text}` (see `importRowWarnings`) */
  firstWarnings?: unknown
}

export interface ParseError {
  line: number
  column?: number | null
  message: string
}

export interface ImportPreview {
  rows: PreviewRow[]
  skippedLines?: number | null
  errors?: ParseError[] | null
  samples?: { line: number; timestamp: string; values: unknown[] }[] | null
}

export interface ImportResultRow {
  column: number
  target: ImportTarget | string | number | null
  written: number
  kept: number
  failed: number
  allowed?: boolean
  reason?: string | null
}

export interface ImportResult {
  rows: ImportResultRow[]
  dependents?: { rows: number; samples: number } | null
}

export function uploadImportFile(http: Pick<HttpClient, 'postForm'>, file: File): Promise<UploadedFile> {
  const form = new FormData()
  form.append('file', file, file.name)
  return http.postForm<UploadedFile>(`${BASE}/import/files` + adminQuery({}), form)
}

export function parseImportFile(http: Pick<HttpClient, 'post'>, request: ParseRequest): Promise<UploadedFile> {
  return http.post<UploadedFile>(`${BASE}/import/parse` + adminQuery({}), request)
}

export function previewImport(http: Pick<HttpClient, 'post'>, request: ImportRequest): Promise<ImportPreview> {
  return http.post<ImportPreview>(`${BASE}/import/preview` + adminQuery({}), request)
}

export function runImport(http: Pick<HttpClient, 'post'>, request: ImportRequest): Promise<ImportResult> {
  return http.post<ImportResult>(`${BASE}/import` + adminQuery({}), request)
}

/* ---------- R08: UTILMD master data as suggestions for the meters ---------- */

/** One difference of a UTILMD record to its meter. */
export interface MasterDataChange {
  /** "field:<attribute>", "register:<OBIS>" or "mapping:<OBIS>" */
  id: string
  kind: 'FIELD' | 'REGISTER' | 'MAPPING'
  /** meter attribute of a FIELD change (Meter Point, Market Location, Device Number, Balancing Method, Conversion Factor) */
  field?: string | null
  current?: string | null
  proposed?: string | null
  obis?: string | null
  /** register name (REGISTER) or the row id of the register (MAPPING) */
  name?: string | null
}

export interface MasterDataRecord {
  parser: number
  ts: string
  status: 'open' | 'accepted' | 'dismissed'
  note?: string | null
  created?: string | null
  validFrom?: string | null
  document?: string | null
  checkId?: string | null
  transaction?: string | null
  reason?: string | null
  marketLocation?: string | null
  balancing?: string | null
  deliveryDirection?: string | null
  sender?: string | null
  meteringLocations: string[]
  meters: { number?: string | null; type?: string | null }[]
  registers: string[]
  skipped: string[]
  meter: { id: number; name: string } | null
  changes: MasterDataChange[]
  /** the meters of the site, when no meter matches */
  candidates?: { id: number; name: string }[]
}

export interface MasterDataList {
  parsers: number
  canMap: boolean
  records: MasterDataRecord[]
}

export function loadMasterData(http: Pick<HttpClient, 'get'>, id: number): Promise<MasterDataList> {
  return http.get<MasterDataList>(`${BASE}/datasources/${id}/masterdata` + adminQuery({}))
}

export function acceptMasterData(
  http: Pick<HttpClient, 'post'>,
  id: number,
  request: { parser: number; ts: string; meter?: number | null; changes: string[] },
): Promise<{ status: string; applied: MasterDataChange[] }> {
  return http.post(`${BASE}/datasources/${id}/masterdata/accept` + adminQuery({}), request)
}

export function dismissMasterData(http: Pick<HttpClient, 'post'>, id: number, request: { parser: number; ts: string }): Promise<{ status: string }> {
  return http.post(`${BASE}/datasources/${id}/masterdata/dismiss` + adminQuery({}), request)
}
