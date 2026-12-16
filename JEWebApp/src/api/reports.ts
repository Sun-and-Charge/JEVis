/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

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
  start: string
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
