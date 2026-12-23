/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { AnalysisChartConfig, AnalysisRowConfig, RowStats, RowStatus, Sample, ValueMark } from './analysis'
import type { HttpClient } from './http'
import type { MapData } from './map'

/** `FIT_WIDTH`, `FIT_HEIGHT`, `FIT_SCREEN` or a factor (1.0 = native size). */
export type DashboardZoom = 'FIT_WIDTH' | 'FIT_HEIGHT' | 'FIT_SCREEN' | number

export interface DashboardBackground {
  color: string | null
  /** an image can be loaded from GET /web/dashboards/{id}/background */
  image: boolean
  /** DEFAULT (top left, native size), REPEAT, STRETCH */
  mode: string
}

export interface DashboardTimeFrameOption {
  /** P1D, P1W, …, CUSTOM or the object id of a custom period of the server */
  id: string
  /** name of a custom period */
  name?: string | null
  custom: boolean
}

export interface WidgetStyle {
  background: string | null
  fontColor: string | null
  fontSize: number | null
  /** JavaFX FontWeight name (NORMAL, BOLD, …) */
  fontWeight: string | null
  italic: boolean
  underline: boolean
  /** JavaFX Pos name (TOP_LEFT … BOTTOM_RIGHT) */
  titlePosition: string | null
  borderSize: number | null
  borderColor: string | null
  cornerRadius: number | null
  shadow: boolean
}

/** A data row of a widget: the fields of an analysis row; axis and chart type only where they matter. */
export type DashboardRowConfig = Omit<AnalysisRowConfig, 'axis' | 'chartType'> & Partial<Pick<AnalysisRowConfig, 'axis' | 'chartType'>>

/** Link of a link or image widget. */
export interface WidgetLink {
  kind: 'ANALYSIS' | 'DASHBOARD' | 'REPORT' | string
  id: number
  /** time frame id of the dashboard to open the target with (null = the one of the dashboard) */
  timeFrame: string | null
  readable: boolean
}

export interface WidgetConfig {
  /** id within the dashboard (references of other widgets use it) */
  uuid: string
  type: string
  x: number
  y: number
  width: number
  height: number
  layer: number
  title: string | null
  tooltip: string | null
  style: WidgetStyle
  decimals: number | null
  decimalsAuto: boolean
  showValue: boolean
  /** R12: Value and Table widgets show the marks of values with estimated shares (key "showEstimated", off by default) */
  showEstimated?: boolean
  /** own fixed time frame (e.g. LASTVALUE, P1M), null = the dashboard's */
  timeFrame: string | null
  rows: DashboardRowConfig[]
  /** only Chart widgets */
  chart: AnalysisChartConfig | null
  /** type specific, see docs/WEB-API.md */
  config: Record<string, unknown>
  /** E4: input widgets the user may write (write right on the row's object) */
  canEnter?: boolean
}

/** Answer of GET /web/dashboards/{id}. */
export interface DashboardConfig {
  id: number
  name: string
  names: Record<string, string>
  width: number
  height: number
  zoom: DashboardZoom | string
  background: DashboardBackground | null
  /** seconds */
  updateRate: number
  timeFrame: string
  timeFrames: DashboardTimeFrameOption[]
  widgets: WidgetConfig[]
  /** E4: timestamp of the latest "Data Model File" sample ("none" if never saved) */
  version?: string
  canWrite?: boolean
  canDelete?: boolean
  /** parent "Dashboard Directory", null if the parent is something else */
  directoryId?: number | null
}

/** Request of POST /web/dashboards/{id}/data. */
export interface DashboardDataRequest {
  timeFrame: string
  /** reference time of the period, null = now */
  date: string | null
  from: string | null
  to: string | null
  timeZone: string
  /** R12: language of the mark texts (de/en) */
  lang?: string
}

export interface WidgetRowData {
  key: string
  status: RowStatus | string
  message?: string | null
  unit?: string | null
  /** one value for the interval */
  value?: number | null
  /** R12: Value widgets: mark of the value when it is (partly) estimated or marked */
  mark?: ValueMark
  /** text of String Value and input widgets */
  text?: string | null
  lastTimestamp?: string | null
  /** Chart widgets */
  samples?: Sample[]
  stats?: RowStats | null
  /** tender point 06: open alarm, overdue data, value outside the limits (empty if none) */
  faults?: RowFault[]
}

/** Tender point 06: kinds of a row fault, worst first. */
export type FaultKind = 'ALARM' | 'OVERDUE' | 'LIMITS'

/** Tender point 06: a fault of a row (POST …/data, `rows[].faults`). */
export interface RowFault {
  kind: FaultKind | string
  /** ISO date-time */
  since?: string | null
  text?: string | null
}

/** Tender point 05: sources of a Tasks widget. */
export type TaskKind = 'ACTION' | 'NONCONFORMITY' | 'MAINTENANCE' | 'APPOINTMENT' | 'READING'

/** One open entry of a Tasks widget (POST …/data, `tasks.items`). */
export interface TaskItem {
  kind: TaskKind | string
  id: number
  planId?: number | null
  number?: string | null
  title: string
  detail?: string | null
  /** yyyy-MM-dd */
  due?: string | null
  overdue: boolean
  status?: string | null
  responsible?: string | null
  site?: { id: number; name: string } | null
  /** route of the web app opening the entry */
  link?: { name: string; query?: Record<string, string | number> } | null
}

export interface TaskList {
  items: TaskItem[]
  /** all matching entries (items are at most `limit`) */
  total: number
}

/** Divisor of a Ranking entry (POST …/data, `divisors` by row key). */
export interface DivisorData {
  value: number | null
  status: 'OK' | 'NO_DATA' | 'NO_PERMISSION' | string
  timestamp?: string | null
}

export interface WidgetData {
  from?: string | null
  to?: string | null
  rows?: WidgetRowData[]
  alarmCount?: number | null
  /** Tasks widgets */
  tasks?: TaskList | null
  /** Ranking widgets: divisors read from rows, by row key */
  divisors?: Record<string, DivisorData> | null
  /** tender point 06: Map widgets, the GET /web/map answer for the widget's scope */
  map?: MapData | null
}

/** Answer of POST /web/dashboards/{id}/data. */
export interface DashboardData {
  from: string
  to: string
  /** reference times for the arrows of the time frame bar (next null: would start in the future) */
  previous: string | null
  next: string | null
  /** by widget uuid; only widgets with data */
  widgets: Record<string, WidgetData>
}

export type DashboardClient = Pick<HttpClient, 'get' | 'post' | 'getBlob'>

export function loadDashboard(http: Pick<HttpClient, 'get'>, id: number): Promise<DashboardConfig> {
  return http.get<DashboardConfig>(`/web/dashboards/${id}`)
}

export function loadDashboardData(http: Pick<HttpClient, 'post'>, id: number, request: DashboardDataRequest): Promise<DashboardData> {
  return http.post<DashboardData>(`/web/dashboards/${id}/data`, request)
}

export const backgroundPath = (dashboardId: number) => `/web/dashboards/${dashboardId}/background`
export const objectImagePath = (objectId: number) => `/web/objects/${objectId}/image`
export const objectVideoPath = (objectId: number) => `/web/objects/${objectId}/video`
