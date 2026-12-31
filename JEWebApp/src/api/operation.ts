/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/*
 * Tender point 14 "Steuerung" (docs/WRITE-BACK.md section 4): control points ("Steuerungen") of a site, commands that
 * write a value to the device through a JENotifier instance, the audit "Steuerungsprotokoll" and the connections for the
 * control point form. Error answers carry `{code, message}` (and `command` for OPEN_COMMAND / NOT_CANCELLABLE).
 */

export type ValueType = 'NUMBER' | 'BOOLEAN'
export type CommandStatus = 'PENDING' | 'CLAIMED' | 'WRITTEN' | 'FAILED' | 'TIMEOUT' | 'CANCELLED'
export type Unavailable = 'DISABLED' | 'NOTIFIER_UNREACHABLE'
/** where a command was requested */
export type CommandSource = 'web' | 'web-widget' | 'cc' | 'cc-widget' | 'api' | 'schedule' | 'cc-direct'

export interface TimedValue {
  value: string | number | null
  /** ISO 8601 with offset */
  ts: string
}

/** One command (also an entry of the Steuerungsprotokoll with `pointName` / `pointPath`). */
export interface DeviceCommand {
  id: number
  point: number
  site: number | null
  /** as stored: number with '.' or `true` / `false` */
  value: string
  status: CommandStatus | string
  /** WRITTEN, FAILED, TIMEOUT or CANCELLED */
  final: boolean
  userId?: number | null
  user: string | null
  requestedAt: string
  source: CommandSource | string | null
  reason: string | null
  notifier?: number | null
  claimedAt?: string | null
  finishedAt?: string | null
  oldValue: string | null
  readbackValue: string | null
  message: string | null
  target?: string | null
  /** seconds */
  timeout?: number | null
  /** log only */
  pointName?: string | null
  pointPath?: string | null
}

/** One control point of GET /web/operation. */
export interface ControlPoint {
  id: number
  name: string
  /** names from the site down to the parent, " / " separated */
  path: string
  site: number | null
  valueType: ValueType
  unit: string | null
  min: number | null
  max: number | null
  /** allowed increment, counted from `min` (or 0); null/0 = any */
  step: number | null
  labels: { on: string; off: string }
  enabled: boolean
  /** ask before writing (old and new value) */
  confirm: boolean
  /** execute right on the point */
  canOperate: boolean
  /** write right on the point (configure) */
  canEdit: boolean
  /** may change the direct release "Steuern" (Sys Admin, site manager, Steuerung ≥ Bearbeiten) */
  canRelease: boolean
  connection: number | null
  notifier: number | null
  /** why it cannot be operated now; null = available */
  unavailable: Unavailable | null
  /** latest value of the "Sollwert" row */
  setpoint: TimedValue | null
  /** latest value of the Read Back Row (null without one or without read right) */
  actual: TimedValue | null
  /** the Read Back Row exists but the user may not read it */
  actualHidden: boolean
  openCommand: DeviceCommand | null
  last: { status: CommandStatus | string; ts: string; user: string | null; value: string | null } | null
}

export interface ControlPointList {
  site: number | null
  points: ControlPoint[]
  /** false while the table device_command is missing (no commands possible) */
  available: boolean
  /** the site's "Steuerungen" directory for "Neue Steuerung" (create right there), null if none or without site */
  directory: number | null
  directoryName: string | null
}

/** A user of the release dialog; `level` (OPERATE, EDIT, DELETE) for the users of the area "Steuerung". */
export interface ReleaseUser {
  id: number
  account: string
  name: string
  level?: string | null
}

/** GET /web/operation/{id}/release */
export interface PointRelease {
  point: { id: number; name: string } | null
  site: { id: number; name: string } | null
  /** the group "<point> – Steuern", null until the first release */
  group: { id: number; name: string } | null
  canChange: boolean
  /** released directly on this point */
  users: ReleaseUser[]
  /** operate through the area "Steuerung" of the site (read-only here) */
  viaArea: ReleaseUser[]
  /** users that can be released */
  candidates: ReleaseUser[]
}

/** Body of POST /web/operation/{id}/commands. */
export interface CommandRequest {
  value: number | boolean | string
  reason?: string
  source?: 'web' | 'web-widget'
}

/** Answer of GET /web/operation/log (500 per page, `next` = `before` of the next page). */
export interface OperationLog {
  commands: DeviceCommand[]
  next: number | null
}

export interface Connection {
  id: number
  name: string
  className: string
  /** OPC UA Server, MQTT Broker or Modbus Master */
  kind: string
  path: string
}

type Get = Pick<HttpClient, 'get'>

const q = (params: Record<string, string | number | null | undefined>): string => {
  const p = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) if (v !== null && v !== undefined && v !== '') p.set(k, String(v))
  const s = p.toString()
  return s ? '?' + s : ''
}

/** The readable control points below the site (all readable ones without site). */
export function loadControlPoints(http: Get, site: number | null, lang?: string): Promise<ControlPointList> {
  return http.get<ControlPointList>('/web/operation' + q({ site, lang }))
}

/** 202 with the PENDING command; refusals as HttpError with `{code, message, command?}`. */
export function sendCommand(http: Pick<HttpClient, 'post'>, point: number, body: CommandRequest, lang?: string): Promise<DeviceCommand> {
  return http.post<DeviceCommand>(`/web/operation/${point}/commands` + q({ lang }), body)
}

export function loadCommand(http: Get, id: number): Promise<DeviceCommand> {
  return http.get<DeviceCommand>(`/web/operation/commands/${id}`)
}

/** Cancels a PENDING command (409 NOT_CANCELLABLE once claimed). */
export function cancelCommand(http: Pick<HttpClient, 'delete'>, id: number): Promise<DeviceCommand> {
  return http.delete<DeviceCommand>(`/web/operation/commands/${id}`)
}

/** One page of the Steuerungsprotokoll; `query` from operationLogQuery (without "?"). */
export function loadOperationLog(http: Get, query: string): Promise<OperationLog> {
  return http.get<OperationLog>('/web/operation/log' + (query ? '?' + query : ''))
}

/** CSV or XLSX of the whole matching range; `path` from operationLogExportPath. */
export function downloadOperationLog(http: Pick<HttpClient, 'getBlob'>, path: string): Promise<Blob> {
  return http.getBlob(path)
}

/** Direct release and the users who operate via the area (Sys Admins, site managers, Steuerung ≥ Bearbeiten). */
export function loadRelease(http: Get, point: number): Promise<PointRelease> {
  return http.get<PointRelease>(`/web/operation/${point}/release`)
}

/** Replaces the direct release list; answers the release as GET. */
export function saveRelease(http: Pick<HttpClient, 'put'>, point: number, users: number[]): Promise<PointRelease> {
  return http.put<PointRelease>(`/web/operation/${point}/release`, { users })
}

export function loadConnections(http: Get, site: number | null, lang?: string): Promise<{ connections: Connection[] }> {
  return http.get<{ connections: Connection[] }>('/web/operation/connections' + q({ site, lang }))
}
