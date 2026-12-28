/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'
import type { RoundOptionPerson } from './readingRounds'

/** Newest PDF output of a report (GET /web/reports). */
export interface ReportLatest {
  /** time of the PDF sample, ISO 8601 with offset */
  timestamp: string
  pdf: boolean
  /** an XLSX within one minute of the PDF exists */
  xlsx: boolean
  /** a Word report (Word template, R04) within one minute of the PDF exists */
  docx?: boolean
  /** stored file name of the PDF */
  name: string
}

/** One report of GET /web/reports (class "Report" or a subclass such as "Periodic Report"). */
export interface ReportSummary {
  id: number
  name: string
  className: string
  /** names below the building/organisation down to the parent of the report; null if empty */
  path: string | null
  /** next readable building above the report */
  /* path: the readable objects above the building (for the order) */
  site: { id: number; name: string; names?: Record<string, string>; path?: string[] | null } | null
  enabled: boolean
  /** latest "Schedule" sample as stored (DAILY, MONTHLY, …), null if none */
  schedule: string | null
  /** newest PDF output, null if the report has none yet (shown disabled like in the Control Center) */
  latest: ReportLatest | null
  /** number of PDF outputs */
  count: number
  /** latest Run Status (tender point 07), null if none */
  status?: RunStatus | null
  /** write right on the report ("Bearbeiten", "Jetzt ausführen") */
  canWrite?: boolean
}

/** Answer of GET /web/reports: sorted by site, path and name. */
export interface ReportList {
  reports: ReportSummary[]
}

/** One output of a report: the PDF and the XLSX written within one minute of it. */
export interface ReportOutput {
  /** time of the PDF sample (ts of format pdf) */
  timestamp: string
  /** stored file name of the PDF */
  name: string
  /** time of the matching XLSX sample (ts of format xlsx), null if none */
  xlsx: string | null
  /** time of the matching Word report (ts of format docx), null/missing if none (R04) */
  docx?: string | null
}

/** Answer of GET /web/reports/{id}/files: newest first. */
export interface ReportFiles {
  id: number
  name: string
  files: ReportOutput[]
}

export type ReportFormat = 'pdf' | 'xlsx' | 'docx'

type GetClient = Pick<HttpClient, 'get'>
type BlobClient = Pick<HttpClient, 'getBlob'>

export const REPORTS_PATH = '/web/reports'

export function reportFilesPath(id: number): string {
  return `/web/reports/${id}/files`
}

/** Path of one output; without ts the newest. inline: Content-Disposition inline (PDF preview). */
export function reportFilePath(id: number, format: ReportFormat, ts?: string | null, inline = false): string {
  const p = new URLSearchParams({ format })
  if (ts) p.set('ts', ts)
  if (inline) p.set('inline', 'true')
  return `/web/reports/${id}/file?${p.toString()}`
}

export function loadReports(http: GetClient): Promise<ReportList> {
  return http.get<ReportList>(REPORTS_PATH)
}

export function loadReportFiles(http: GetClient, id: number): Promise<ReportFiles> {
  return http.get<ReportFiles>(reportFilesPath(id))
}

export function loadReportFile(http: BlobClient, id: number, format: ReportFormat, ts?: string | null, inline = false): Promise<Blob> {
  return http.getBlob(reportFilePath(id, format, ts, inline))
}

/* ---------- R04 report on demand ---------- */

export type OnDemandStatus = 'PENDING' | 'RUNNING' | 'DONE' | 'FAILED' | 'EXPIRED'

/** A period that can be requested (start of the report's schedule period, end = start of the next one). */
export interface OnDemandPeriod {
  start: string
  end: string
  /** the running, not yet complete period */
  current: boolean
}

/** One request of GET /web/reports/{id}/on-demand, newest first. */
export interface OnDemandRequest {
  id: string
  /** NOW ("Jetzt ausführen", tender point 07) has no start until the period is known */
  start: string | null
  /** PERIOD (on demand) or NOW ("Jetzt ausführen"); missing: on demand */
  kind?: string | null
  end: string | null
  requestedAt: string | null
  requestedByName: string | null
  /** requested by the logged-in user */
  mine: boolean
  mail: boolean
  status: OnDemandStatus
  /** error text of JEReport for FAILED */
  message?: string | null
  statusAt?: string | null
  pdf: boolean
  xlsx: boolean
  /** Word report (Word template, R04) */
  docx?: boolean
}

/** Answer of GET /web/reports/{id}/on-demand. */
export interface OnDemandState {
  id: number
  name: string
  /** DAILY … YEARLY; null: the report cannot be requested (custom or no schedule) */
  schedule: string | null
  /** time zone of the report, the periods are given in it */
  timeZone: string
  /** write right on the report and a schedule that can be requested */
  canRequest: boolean
  /** why not: 'schedule' or 'rights' */
  reason: 'schedule' | 'rights' | null
  /** newest first, the first is the running period */
  periods: OnDemandPeriod[]
  requests: OnDemandRequest[]
}

type PostClient = Pick<HttpClient, 'post'>

export function onDemandPath(id: number): string {
  return `/web/reports/${id}/on-demand`
}

export function onDemandFilePath(id: number, requestId: string, format: ReportFormat): string {
  return `/web/reports/${id}/on-demand/${encodeURIComponent(requestId)}/file?format=${format}`
}

export function loadOnDemand(http: GetClient, id: number): Promise<OnDemandState> {
  return http.get<OnDemandState>(onDemandPath(id))
}

/** 400 invalid period, 403 no write right, 429 three requests are already open */
export function requestOnDemand(http: PostClient, id: number, body: { start: string; mail: boolean }): Promise<OnDemandRequest> {
  return http.post<OnDemandRequest>(onDemandPath(id), body)
}

export function loadOnDemandFile(http: BlobClient, id: number, requestId: string, format: ReportFormat): Promise<Blob> {
  return http.getBlob(onDemandFilePath(id, requestId, format))
}

/* ---------- tender point 07: report editor ---------- */

export type RunStatusCode = 'OK' | 'WAITING' | 'SKIPPED' | 'FAILED' | 'RUNNING'

/** Latest "Run Status" sample of a report (JEReport): one per change of status or period. */
export interface RunStatus {
  status: RunStatusCode | string
  /** WAITING: the rows without data; FAILED: short error text */
  message?: string | null
  periodStart?: string | null
  periodEnd?: string | null
  /** time of the run */
  at?: string | null
  kind?: 'SCHEDULED' | 'NOW' | string | null
}

/** A report folder ("Report Directory") the caller may create reports in (GET /web/reports/directories). */
export interface ReportDirectory {
  id: number
  name: string
  /** folders between the site and this one, null if none */
  path?: string | null
  site: { id: number; name: string } | null
}

export interface ObjectRef {
  id: number
  name: string
}

/** One row ("Datenreihe") = one Report Link with its attribute and period configuration (contract section 1). */
export interface ReportRow {
  /** the Report Link; missing for new rows */
  linkId?: number | null
  /** id of the data row (Report Link "JEVis ID"); the server may send the object with its name */
  object: number | (ObjectRef & { path?: string | null; missing?: boolean })
  /** name of the data row, when the server sends it next to the id */
  objectName?: string | null
  attribute: string
  title: string
  /** template variable name (r1, r2, …); generated by the server for new rows */
  variable?: string | null
  aggregation: string
  manipulation: string
  /** CURRENT, LAST, ALL, FIXED/<fixed period>, RELATIVE/<fixed period>, … as stored */
  period: string
  optional: boolean
  previousYear: boolean
}

export interface ReportGeneral {
  enabled: boolean
  /** DAILY … YEARLY or CUSTOM */
  schedule: string
  /** first period start of the next run (Start Record), ISO 8601 with offset */
  startRecord: string | null
  timeZone: string
  pdf: boolean
  customSchedule: ObjectRef | null
}

export interface ReportRecipients {
  enabled: boolean
  addresses: string[]
  cc: string[]
  bcc: string[]
  users: ObjectRef[]
  groups: ObjectRef[]
  subject: string
  message: string
}

export interface TemplateFile {
  ts: string
  name: string
}

export interface TemplateCheck {
  /** variables of the template without a row */
  unknown: string[]
  /** rows the template does not use */
  unused: string[]
}

export interface ReportTemplate {
  /** generated standard template (regenerated on save) */
  standard: boolean
  xlsx: TemplateFile | null
  docx: TemplateFile | null
  check: TemplateCheck | null
}

/** GET /web/reports/{id}/config (also the answer of POST /web/reports and PUT …/config). */
export interface ReportConfig {
  id: number
  name: string
  version: string
  canWrite: boolean
  canDelete: boolean
  general: ReportGeneral
  rows: ReportRow[]
  recipients: ReportRecipients
  template: ReportTemplate
  status: RunStatus | null
  lastReport: { ts: string } | null
  /** users and groups that can be chosen as recipients (as the alarm settings), if the server sends them */
  people?: RoundOptionPerson[]
  site?: { id: number; name: string } | null
}

/** A row of PUT …/config: the object as id. */
export type ReportRowBody = Omit<ReportRow, 'object' | 'objectName'> & { object: number }

/** PUT …/config: missing blocks stay unchanged. Users and groups as ids (as the alarm settings). */
export interface ReportConfigBody {
  version: string
  name?: string
  general?: Omit<ReportGeneral, 'customSchedule'> & { customSchedule: number | null }
  rows?: ReportRowBody[]
  recipients?: Omit<ReportRecipients, 'users' | 'groups'> & { users: number[]; groups: number[] }
}

export const REPORT_DIRECTORIES_PATH = '/web/reports/directories'

export const reportConfigPath = (id: number) => `/web/reports/${id}/config`
export const reportTemplatePath = (id: number) => `/web/reports/${id}/template`

/** The server answers a list or {directories: [...]}. */
export async function loadReportDirectories(http: GetClient): Promise<ReportDirectory[]> {
  const answer = await http.get<ReportDirectory[] | { directories?: ReportDirectory[] }>(REPORT_DIRECTORIES_PATH)
  const list = Array.isArray(answer) ? answer : (answer?.directories ?? [])
  return list.filter((d) => d && typeof d.id === 'number')
}

/** 409: a report with this name exists in the folder. */
export function createReport(http: PostClient, body: { directoryId: number; name: string }): Promise<ReportConfig> {
  return http.post<ReportConfig>(REPORTS_PATH, body)
}

export function loadReportConfig(http: GetClient, id: number): Promise<ReportConfig> {
  return http.get<ReportConfig>(reportConfigPath(id))
}

/** 409: changed meanwhile (version), 400: invalid (messages). */
export function saveReportConfig(http: Pick<HttpClient, 'put'>, id: number, body: ReportConfigBody): Promise<ReportConfig> {
  return http.put<ReportConfig>(reportConfigPath(id), body)
}

export function deleteReport(http: Pick<HttpClient, 'delete'>, id: number, version: string): Promise<void> {
  return http.delete(`/web/reports/${id}?version=${encodeURIComponent(version)}`)
}

export type TemplateKind = 'xlsx' | 'docx'

/** Own template (multipart: file, kind); answer = template block with the check. */
export function uploadReportTemplate(http: Pick<HttpClient, 'postForm'>, id: number, kind: TemplateKind, file: File): Promise<ReportTemplate> {
  const form = new FormData()
  form.append('file', file, file.name)
  form.append('kind', kind)
  return http.postForm<ReportTemplate>(reportTemplatePath(id), form)
}

export function deleteWordTemplate(http: Pick<HttpClient, 'delete'>, id: number): Promise<ReportTemplate | void> {
  return http.delete<ReportTemplate | void>(`${reportTemplatePath(id)}/docx`)
}

/** Regenerates the standard template from the saved rows (replaces an uploaded one). */
export function restoreStandardTemplate(http: PostClient, id: number): Promise<ReportTemplate> {
  return http.post<ReportTemplate>(`${reportTemplatePath(id)}/standard`)
}

export function reportTemplateFilePath(id: number, kind: TemplateKind): string {
  return `${reportTemplatePath(id)}?kind=${kind}`
}

export function loadReportTemplate(http: BlobClient, id: number, kind: TemplateKind): Promise<Blob> {
  return http.getBlob(reportTemplateFilePath(id, kind))
}

/** "Jetzt ausführen": the last complete period, saved as the latest report and mailed. 409 one is open, 400 schedule. */
export function runReportNow(http: PostClient, id: number): Promise<OnDemandRequest | void> {
  return http.post<OnDemandRequest | void>(`/web/reports/${id}/run-now`)
}
