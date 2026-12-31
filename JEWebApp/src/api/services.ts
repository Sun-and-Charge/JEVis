/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'
import { adminQuery } from './objects'

/*
 * Service status and health of the data pipeline (E10.5, docs/WEB-API.md "E10.5 service status"): all below
 * /web/admin with `lang`. Sys Admins see and change the services; site managers see them read-only.
 */

const BASE = '/web/admin'

export type ServiceState = 'RUNNING' | 'IDLE' | 'STOPPED' | 'SILENT' | 'UNUSED'

/** One service of GET services. */
export interface Service {
  id: number
  name: string
  className: string
  classLabel?: string | null
  enabled?: boolean | null
  /** "Cycle Time" in milliseconds */
  cycleMs?: number | null
  /** "Max Number Threads", null if none */
  maxThreads?: number | null
  /** from the latest "Status" sample; null without one */
  state?: ServiceState | string | null
  /** first sample of the current run of equal states */
  stateSince?: string | null
  /** time of the latest "Status" sample */
  lastReport?: string | null
  /** the service writes "running" at the start of every run */
  perRun?: boolean | null
  /**
   * tender point 14: JENotifier instances only, the last heartbeat of the command loop (in memory of the web service);
   * null while the instance has not reported since the web service started
   */
  notifier?: NotifierHeartbeat | null
  /** latest sample times of the writable fields (Sys Admins only) */
  versions?: { Enable?: string | null; 'Cycle Time'?: string | null } | null
}

/** Heartbeat of a JENotifier instance (POST /web/notifier/{id}/heartbeat). */
export interface NotifierHeartbeat {
  lastSeen?: string | null
  /** seen within the last two minutes */
  reachable?: boolean | null
  /** the instance for control points without their own JENotifier (and for the mail jobs) */
  default?: boolean | null
  host?: string | null
  /** Sys Admins only */
  version?: string | null
  drivers?: string[] | null
}

/** A file store of the web service host. */
export interface DiskStore {
  name?: string | null
  mount: string
  totalBytes: number
  freeBytes: number
}

export interface ServicesAnswer {
  services: Service[]
  canWrite: boolean
  disk?: DiskStore[] | null
}

/** Body of PUT services/{id}: only the given fields are written. */
export interface ServiceUpdate {
  enabled?: boolean
  cycleMs?: number
  versions: { Enable?: string | null; 'Cycle Time'?: string | null }
}

export interface HealthList<T> {
  total: number
  items: T[]
}

export interface HealthSource {
  id: number
  name: string
  path?: string[] | string | null
  state?: string | null
  message?: string | null
  lastRun?: string | null
  overdueChannels?: number | null
  withoutTarget?: number | null
  /** newest file with parser errors of the last 7 days */
  lastFailedFile?: string | null
}

export interface HealthCleanData {
  id: number
  name: string
  path?: string[] | string | null
  rawId?: number | null
  rawLast?: string | null
  cleanLast?: string | null
  lagMs?: number | null
  periodMs?: number | null
  canWrite?: boolean
}

export interface HealthCalculation {
  id: number
  name: string
  path?: string[] | string | null
  outputs?: { id: number; name: string; last?: string | null }[] | null
  inputsLast?: string | null
  lagMs?: number | null
  canWrite?: boolean
}

export interface FailedRequest {
  period?: string | null
  requestedAt?: string | null
  message?: string | null
}

export interface HealthReport {
  id: number
  name: string
  path?: string[] | string | null
  startRecord?: string | null
  schedule?: string | null
  overdueSince?: string | null
  lastOutput?: string | null
  failedRequests?: FailedRequest[] | null
}

export interface Health {
  checkedAt?: string | null
  sources: HealthList<HealthSource>
  cleanData: HealthList<HealthCleanData>
  calculations: HealthList<HealthCalculation>
  reports: HealthList<HealthReport>
}

export function loadServices(http: Pick<HttpClient, 'get'>): Promise<ServicesAnswer> {
  return http.get<ServicesAnswer>(`${BASE}/services` + adminQuery({}))
}

export function updateService(http: Pick<HttpClient, 'put'>, id: number, body: ServiceUpdate): Promise<Service> {
  return http.put<Service>(`${BASE}/services/${id}` + adminQuery({}), body)
}

export function loadHealth(http: Pick<HttpClient, 'get'>, site?: number | null): Promise<Health> {
  return http.get<Health>(`${BASE}/health` + adminQuery({ site: site ?? null }))
}
