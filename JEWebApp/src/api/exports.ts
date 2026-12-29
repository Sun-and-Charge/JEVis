/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/*
 * Exports, handover package, scheduled exports and "delete organisation" (tender point 16, docs/EXPORT-HANDOVER.md
 * section 4 and 5): /web/exports for the jobs and schedules, /web/admin/organisations/{id}/purge… and
 * /web/admin/purges for the deletion (Sys Admins only). The server checks every right; the answers say what the
 * caller may do (`canManage`, `needsManager`, `sysAdmin`, `canWrite`).
 */

const BASE = '/web/exports'

/* ---------------------------------------------------------------- parts and scopes */

/** One part of GET /web/exports/parts (name and description in the requested language). */
export interface ExportPartInfo {
  id: string
  name: string
  description: string
  /** only for site managers of the scope and Sys Admins */
  needsManager: boolean
  /** uses the period from/until */
  period: boolean
  /** uses the aggregation */
  aggregation: boolean
  files?: string[]
}

export interface ExportPresetInfo {
  id: string
  name: string
  description: string
  parts: string[]
  needsManager: boolean
}

export interface ExportLimits {
  keepDays?: number
  maxBytes?: number
  xlsxMaxRows?: number
  maxYears?: number
  /** the server has a target root for the folder target of scheduled exports */
  folderTarget?: boolean
  /** scheduled exports are switched on */
  schedules?: boolean
}

export interface PartsAnswer {
  parts: ExportPartInfo[]
  presets: ExportPresetInfo[]
  aggregations: string[]
  limits: ExportLimits
}

/** A readable organisation or building (GET /web/exports/scopes). */
export interface ExportScope {
  id: number
  name: string
  className: string
  path: string
  /** handover parts and scheduled exports allowed (site manager or Sys Admin) */
  canManage: boolean
}

export interface ScopesAnswer {
  sysAdmin: boolean
  scopes: ExportScope[]
}

/* ---------------------------------------------------------------- jobs */

export type ExportJobState = 'queued' | 'running' | 'done' | 'failed' | 'cancelled' | 'expired'

export interface ExportJob {
  id: string
  name: string
  state: ExportJobState | string
  scope: { id: number; name?: string | null; path?: string | null }
  parts: string[]
  from?: string | null
  until?: string | null
  /** whole period (from/until null) */
  allTime?: boolean
  timeZone?: string | null
  aggregation?: string | null
  xlsx?: boolean
  language?: string | null
  createdBy?: { id?: number; account?: string | null } | null
  created?: string | null
  started?: string | null
  finished?: string | null
  expires?: string | null
  progress?: { part?: string | null; done?: number | null; total?: number | null } | null
  bytes?: number | null
  sha256?: string | null
  fileName?: string | null
  error?: { code?: string | null; message?: string | null } | null
  schedule?: number | null
}

/** Body of POST /web/exports. */
export interface ExportRequestBody {
  scope: number
  parts?: string[]
  preset?: string
  from?: string
  until?: string
  /** whole period: all existing values */
  allTime?: boolean
  timeZone: string
  aggregation: string
  xlsx: boolean
  language: string
  name?: string
}

/* ---------------------------------------------------------------- schedules */

export type SchedulePeriod = 'LAST_DAY' | 'LAST_WEEK' | 'LAST_MONTH' | 'LAST_YEAR'
export type ScheduleRhythm = 'DAILY' | 'WEEKLY' | 'MONTHLY'
export type ScheduleTarget = 'FOLDER' | 'SFTP' | 'EMAIL'

export interface ScheduleStatus {
  state?: string | null
  time?: string | null
  job?: string | null
  bytes?: number | null
  sha256?: string | null
  target?: string | null
  error?: { code?: string | null; message?: string | null } | null
}

/** One scheduled export ("Data Export Job"). Secrets are never sent back, only `hasPassword` / `hasKey`. */
export interface ExportSchedule {
  id: number
  name: string
  parent: number | null
  enabled: boolean
  scope: number | null
  parts: string[]
  period: SchedulePeriod | string | null
  aggregation: string | null
  xlsx: boolean
  language: string | null
  timeZone: string | null
  schedule: ScheduleRhythm | string | null
  time: string | null
  day: string | number | null
  target: ScheduleTarget | string | null
  folder: string | null
  sftp: { host: string | null; port: string | number | null; user: string | null; directory: string | null; hostKey: string | null; hasPassword: boolean; hasKey: boolean } | null
  recipients: string[]
  runAs: { id: number; account: string | null } | null
  runAsValid: boolean
  lastRun: string | null
  /** JSON status of the last run, or plain text of an older version */
  lastStatus: ScheduleStatus | string | null
  nextRun: string | null
  canWrite: boolean
}

/**
 * Body of POST/PUT schedules. `sftp.password` / `sftp.privateKey`: missing keeps the stored secret, "" removes it,
 * a text sets it.
 */
export interface ScheduleBody {
  parent?: number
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
  folder?: string
  sftp?: { host: string; port: string; user: string; directory: string; hostKey?: string; password?: string; privateKey?: string }
  recipients?: string[]
}

/* ---------------------------------------------------------------- delete organisation */

export interface PurgeCounts {
  objects?: number
  rows?: number
  values?: number
  files?: number
  fileBytes?: number
  notes?: number
  alarmConfigurations?: number
  corrections?: number
  users?: number
  groups?: number
  objectsDeleted?: number
}

export interface PurgeUser {
  id: number
  account: string
  name?: string | null
  /** the user object lies inside the organisation */
  inside: boolean
  /** all memberships are in groups of the organisation */
  exclusive: boolean
  action: 'delete' | 'keep' | string
}

export interface PurgeGroup {
  id: number
  name: string
  inside: boolean
  membersOutside: number
}

export interface PurgeBlocker {
  code: string
  id?: number | null
  name?: string | null
  message?: string | null
}

export interface PurgePreview {
  organisation: { id: number; name: string | null; path?: string | null }
  counts: PurgeCounts
  users: PurgeUser[]
  groups: PurgeGroup[]
  blockers: PurgeBlocker[]
  latestHandover: { job: string; finished?: string | null; sha256?: string | null } | null
  confirmName: string | null
}

export interface PurgeResult {
  record: { id: string; file: string; sha256: string | null }
  counts: PurgeCounts
}

export interface PurgeRecord {
  id: string
  organisation: { id?: number; name?: string | null; path?: string | null } | null
  time: string | null
  by: { id?: number; account?: string | null; name?: string | null } | null
  sha256: string | null
}

/* ---------------------------------------------------------------- calls */

type Get = Pick<HttpClient, 'get'>

export function loadParts(http: Get, locale: string): Promise<PartsAnswer> {
  return http.get<PartsAnswer>(`${BASE}/parts?lang=${encodeURIComponent(locale)}`)
}

export function loadScopes(http: Get): Promise<ScopesAnswer> {
  return http.get<ScopesAnswer>(`${BASE}/scopes`)
}

/** Own jobs, newest first; `all` (Sys Admins) the jobs of everybody. */
export function loadJobs(http: Get, all = false): Promise<{ jobs: ExportJob[] }> {
  return http.get<{ jobs: ExportJob[] }>(all ? `${BASE}?all=true` : BASE)
}

/** 202 with the job; 400 SCOPE/PARTS/PERIOD/AGGREGATION, 403 PART_RIGHTS, 409 JOB_RUNNING, 503 BUSY. */
export function createExport(http: Pick<HttpClient, 'post'>, body: ExportRequestBody): Promise<ExportJob> {
  return http.post<ExportJob>(BASE, body)
}

/** Cancels a queued or running job, or deletes the ZIP of a finished one. */
export function deleteExport(http: Pick<HttpClient, 'delete'>, id: string): Promise<void> {
  return http.delete<void>(`${BASE}/${encodeURIComponent(id)}`)
}

/** A signed download link of the ZIP, valid 5 minutes, usable without Authorization header. */
export interface ExportLink {
  url: string
  expiresAt: string
}

/**
 * Signed link to the ZIP (409 NOT_READY before "done", 410 EXPIRED): the browser downloads the file itself, the
 * web app never holds it in memory (packages can be several GB). API key clients use `GET …/{id}/download`.
 */
export function exportLink(http: Pick<HttpClient, 'post'>, id: string): Promise<ExportLink> {
  return http.post<ExportLink>(`${BASE}/${encodeURIComponent(id)}/link`, {})
}

export function loadSchedules(http: Get, site?: number | null): Promise<{ schedules: ExportSchedule[] }> {
  return http.get<{ schedules: ExportSchedule[] }>(site != null ? `${BASE}/schedules?site=${site}` : `${BASE}/schedules`)
}

export function createSchedule(http: Pick<HttpClient, 'post'>, body: ScheduleBody): Promise<ExportSchedule> {
  return http.post<ExportSchedule>(`${BASE}/schedules`, body)
}

export function updateSchedule(http: Pick<HttpClient, 'put'>, id: number, body: ScheduleBody): Promise<ExportSchedule> {
  return http.put<ExportSchedule>(`${BASE}/schedules/${id}`, body)
}

/** Into the recycle bin. */
export function deleteSchedule(http: Pick<HttpClient, 'delete'>, id: number): Promise<void> {
  return http.delete<void>(`${BASE}/schedules/${id}`)
}

/** "Jetzt ausführen": 202 with the job; 409 RUN_AS / JOB_RUNNING, 503 BUSY. */
export function runSchedule(http: Pick<HttpClient, 'post'>, id: number): Promise<ExportJob> {
  return http.post<ExportJob>(`${BASE}/schedules/${id}/run`, {})
}

export function loadPurgePreview(http: Get, organisation: number): Promise<PurgePreview> {
  return http.get<PurgePreview>(`/web/admin/organisations/${organisation}/purge-preview`)
}

/** Deletes the organisation for good: 400 CONFIRM, 409 BLOCKED. */
export function purgeOrganisation(http: Pick<HttpClient, 'post'>, organisation: number, confirmName: string, reason: string): Promise<PurgeResult> {
  return http.post<PurgeResult>(`/web/admin/organisations/${organisation}/purge`, { confirmName, reason })
}

export function loadPurges(http: Get): Promise<{ records: PurgeRecord[] }> {
  return http.get<{ records: PurgeRecord[] }>('/web/admin/purges')
}

export function downloadPurgePdf(http: Pick<HttpClient, 'getBlob'>, id: string): Promise<Blob> {
  return http.getBlob(`/web/admin/purges/${encodeURIComponent(id)}/pdf`)
}
