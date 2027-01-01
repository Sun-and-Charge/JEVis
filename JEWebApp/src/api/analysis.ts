/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/** `ChartType` of the Control Center (chart type and row type). */
export type ChartType =
  | 'AREA'
  | 'LOGICAL'
  | 'LINE'
  | 'BAR'
  | 'COLUMN'
  | 'BUBBLE'
  | 'SCATTER'
  | 'PIE'
  | 'TABLE'
  | 'HEAT_MAP'
  | 'DEFAULT'
  | 'TABLE_V'
  | 'STACKED_AREA'
  | 'STACKED_COLUMN'
  | 'TABLE_H'

export interface AnalysisRowConfig {
  key: string
  objectId: number
  attribute: string
  /** null when the row is not readable */
  name: string | null
  color: string | null
  axis: number
  chartType: ChartType | string
  unit: string | null
  /** overrides the decimals of the chart when >= 0 */
  decimalDigits: number
  calculation: boolean
  /** role in a bubble chart: X, Y, SIZE or NONE */
  bubbleType?: string
  readable: boolean
  /** E1: the user may add notes to the row */
  canAddNote?: boolean
  /** E1: raw data row the user may enter values for */
  canEnter?: boolean
  /** E1: class of the row object */
  rowClass?: string | null
  /** E3: stored unit (`unit` stays the display label) */
  unitPrefix?: string | null
  unitFormula?: string | null
  unitLabel?: string | null
  /** E3: the calculation whose output is the row (set by the server) */
  calculationId?: number | null
  /** E3: own time frame of the row */
  interval?: RowInterval | null
  /** tender point 03: where the values come from relative to the chart (e.g. -1 YEARS) */
  timeOffset?: RowTimeOffset | null
  /** R12: show the marks of values with estimated shares (tag, grey italic); absent = off */
  showEstimated?: boolean
  /** E3: custom CSS of the row (table cells in the Control Center) */
  css?: string | null
}

/** E3: own time frame of a row (as stored: ISO date-times). */
export const TIME_OFFSET_UNITS = ['MINUTES', 'HOURS', 'DAYS', 'WEEKS', 'MONTHS', 'YEARS'] as const
export type TimeOffsetUnit = (typeof TIME_OFFSET_UNITS)[number]

/** Tender point 03: relative time reference of a row, e.g. { amount: -1, unit: 'YEARS' } (last year) */
export interface RowTimeOffset {
  amount: number
  unit: TimeOffsetUnit
}

export interface RowInterval {
  enabled: boolean
  start: string | null
  end: string | null
}

/** E3: horizontal limit line of an analysis (drawn on its axis in all charts with a time axis). */
export interface LimitLine {
  value: number
  label: string
  color: string
  /** 0 = left, 1 = right axis */
  axis: number
  /** NONE, ABOVE or BELOW */
  fill: string
}

/** E3: day filter as stored: ISO weekdays "6,7", holidays, dates "2026-12-24,2026-12-31". */
export interface DayFilterConfig {
  weekdays: string
  holidays: boolean
  dates: string
}

export interface AnalysisChartConfig {
  id: number
  name: string
  type: ChartType | string
  minFractionDigits: number
  maxFractionDigits: number
  height: number
  orientation: string
  fixYAxisToZero: boolean
  xAxisTitle: string | null
  yAxisTitle: string | null
  groupingInterval: number
  colorMapping: string
  rows: AnalysisRowConfig[]
  /** E3 (all optional for older servers) */
  fractionDigitsAuto?: boolean | null
  filterEnabled?: boolean
  coloringEnabled?: boolean
  showColumnSums?: boolean
  showRowSums?: boolean
  /** HH:mm:ss or null */
  dayStart?: string | null
  dayEnd?: string | null
  /** filter text per column title (row name) of table charts */
  filterTexts?: Record<string, string> | null
  /** item 04 C: calculated columns of the chart (missing on older servers) */
  formulaColumns?: FormulaColumn[] | null
}

/**
 * Item 04 C: a calculated column ("Berechnete Spalte") of a chart. `expression`: basic arithmetic over references
 * `[objectId]` / `[objectId:attribute]` to rows of the same chart; computed by the server per timestamp.
 */
export interface FormulaColumn {
  /** unique within the chart (f1, f2, …), stable across renames */
  id: string
  name: string
  expression: string
  /** free label (default on the server: unit of the first referenced row) */
  unit?: string | null
  /** -1 = as the chart */
  decimalDigits?: number
  color?: string | null
  /** also drawn as a series in line, area, column and bar charts */
  showInChart?: boolean
}

export interface AnalysisDefaults {
  timeFrame: string
  aggregation: string
  manipulation: string
}

/** Answer of GET /web/analyses/{id}. */
export interface AnalysisConfig {
  id: number
  name: string
  names: Record<string, string>
  chartsPerScreen: number
  horizontalPies: number
  horizontalTables: number
  autoSize: boolean
  defaults: AnalysisDefaults
  charts: AnalysisChartConfig[]
  /** E3: timestamp of the stored analysis ("none" if never saved); sent back on changes */
  version?: string | null
  canWrite?: boolean
  canDelete?: boolean
  /** parent "Analyses Directory" (null if the parent is something else) */
  directoryId?: number | null
  forcedInterval?: string | null
  dayFilter?: DayFilterConfig | null
  limitLines?: LimitLine[] | null
}

/** Request of POST /web/analyses/{id}/data. */
export interface AnalysisDataRequest {
  timeFrame: string
  from: string | null
  to: string | null
  aggregation: string
  manipulation: string
  timeZone: string
  /** R12: language of the mark texts (de/en) */
  lang?: string
}

export type RowStatus = 'OK' | 'NO_DATA' | 'NO_PERMISSION' | 'ERROR'

/**
 * R12: mark of an estimated or otherwise marked value, built by the server from the note (the app never parses note
 * tokens). `est` 0–1: share of the value that is estimated; `text` in the request language.
 */
export interface ValueMark {
  est: number
  kinds: string[]
  text: string
  /** R07: shares of the sources of a merged series' value (0–1 each) */
  sources?: { key: string; label?: string | null; share: number }[]
}

/** [epoch milliseconds, value (number or text), note, R12: mark (only for marked values)] */
export type Sample = [number, number | string | null, string | null, ValueMark?]

export interface RowStats {
  min: number | null
  max: number | null
  avg: number | null
  /** only for quantities */
  sum: number | null
  count: number
  /** item 04 C: value at the first / last timestamp with a value, and those timestamps (epoch ms) */
  first?: number | null
  firstTs?: number | null
  last?: number | null
  lastTs?: number | null
  /** R12: value-weighted estimated share of the shown values (0–1), missing when 0 */
  est?: number
}

/** A note of a data row within the time frame (W4.4); tags are tag ids. */
export interface RowNote {
  timestamp: number
  text: string
  tags: string[]
  user: string | null
  /** E1: `<notesObject>-<epoch ms>` as in GET /web/notes (needed to change the note) */
  id?: string
  /** E1: the "Data Notes" object of the note */
  notesObject?: number
  canEdit?: boolean
  canDelete?: boolean
  version?: string | null
}

export interface AnalysisRowData {
  key: string
  status: RowStatus | string
  message?: string | null
  unit?: string | null
  samples?: Sample[]
  stats?: RowStats | null
  /** rows of pie charts: the value of the slice (then without samples) */
  pieValue?: number | null
  /** notes of the row, oldest first (W4.4; missing on older servers and for pie rows) */
  notes?: RowNote[]
  /** E1: class of the row object (null if not readable) */
  rowClass?: string | null
  /** E1: the user may add notes to the row */
  canAddNote?: boolean
  /** E1: raw "Data" / "Base Data" row with write right (manual values) */
  canEnter?: boolean
  /** R11: time stamps (epoch ms or ISO) of corrected values in the period; clean data rows: period starts */
  corrected?: (number | string)[]
  /** R07: readable names of the source keys when the row is the output of a merged series */
  sourceLabels?: Record<string, string>
}

/** Item 04 C: a calculated column in the data answer (the shape of a row plus its id, name and colour). */
export interface AnalysisFormulaData extends AnalysisRowData {
  id: string
  name?: string | null
  color?: string | null
  formula?: true
}

export interface AnalysisChartData {
  id: number
  rows: AnalysisRowData[]
  /** item 04 C: calculated columns of the chart */
  formulas?: AnalysisFormulaData[]
}

/** Answer of POST /web/analyses/{id}/data. */
export interface AnalysisData {
  from: string
  to: string
  charts: AnalysisChartData[]
}

/** The parts of the HTTP client that are used here (tests pass a stub). */
export type JsonClient = Pick<HttpClient, 'get' | 'post'>
export type WriteClient = Pick<HttpClient, 'get' | 'post' | 'put' | 'delete'>

export function loadAnalysis(http: JsonClient, id: number): Promise<AnalysisConfig> {
  return http.get<AnalysisConfig>(`/web/analyses/${id}`)
}

export function loadAnalysisData(http: JsonClient, id: number, request: AnalysisDataRequest): Promise<AnalysisData> {
  return http.post<AnalysisData>(`/web/analyses/${id}/data`, request)
}

/** [epoch milliseconds, expected, lower, upper, shown value (missing in older answers)] */
export type ExpectedPoint = [number, number | null, number | null, number | null, (number | null)?]

/** Answer of POST /web/analyses/{id}/expected: the expected band of one row (docs/WEB-API.md "Anomaly detection"). */
export interface ExpectedBand {
  row: string
  status: RowStatus | string
  /** the rule still learns (too little history) */
  learning: boolean
  /** the settings come from an "Erwartungswert" alarm rule of the row (else defaults) */
  fromRule: boolean
  settings?: { weeks: number; sensitivity: string; learning?: string; temperatureRow?: number | null } | null
  points: ExpectedPoint[]
  /** temperature model of the newest shown time stamp; missing when the band is not temperature-adjusted */
  temperature?: ExpectedTemperature | null
  /** shown days with a daily mean temperature or a factor ≠ 1 */
  days?: ExpectedDay[] | null
}

/** Temperature model of an expected band (docs/ALARMS-OUTAGE.md "Seasons and outside temperature"). */
export interface ExpectedTemperature {
  mode: 'HEATING' | 'COOLING' | 'BOTH' | string
  /** coefficient of determination of the fit, 0–1 */
  r2: number
}

/** One day of a temperature-adjusted band: the band is multiplied by `factor`; `temperature` is the daily mean (°C). */
export interface ExpectedDay {
  /** local date "yyyy-MM-dd" (time zone of the request) */
  date: string
  factor: number
  temperature: number | null
}

/** Expected band of a row of a saved analysis: body as for `/data` plus the row key (not for the unsaved preview). */
export function loadExpectedBand(http: Pick<HttpClient, 'post'>, id: number, request: AnalysisDataRequest, row: string): Promise<ExpectedBand> {
  return http.post<ExpectedBand>(`/web/analyses/${id}/expected`, { ...request, row })
}

/**
 * Expected band of a data row's stored values (no aggregation) between two instants, at most 93 days; 404 when the
 * row is not readable. Used by the alarm detail of "Erwartungswert" alarms.
 */
export function loadRowExpectedBand(http: Pick<HttpClient, 'get'>, rowId: number, from: number, to: number, timeZone?: string): Promise<ExpectedBand> {
  const p = new URLSearchParams({ from: new Date(from).toISOString(), to: new Date(to).toISOString() })
  if (timeZone) p.set('timeZone', timeZone)
  return http.get<ExpectedBand>(`/web/rows/${rowId}/expected?${p.toString()}`)
}

/* ---------------------------------------------------------------- E3: editing */

/** A row of the definition sent to the server (the GET shape without the read-only keys). */
export interface RowDefinition {
  objectId: number
  attribute: string
  name?: string | null
  color?: string | null
  axis?: number
  chartType?: string
  unitPrefix?: string | null
  unitFormula?: string | null
  unitLabel?: string | null
  decimalDigits?: number
  calculation?: boolean
  bubbleType?: string
  interval?: RowInterval | null
  /** tender point 03: where the values come from relative to the chart; null: as the chart */
  timeOffset?: RowTimeOffset | null
  /** R12: show the marks of values with estimated shares; absent = off */
  showEstimated?: boolean
  css?: string | null
}

export interface ChartDefinition {
  id: number
  name: string
  type: string
  minFractionDigits: number
  maxFractionDigits: number
  fractionDigitsAuto: boolean | null
  height: number
  orientation: string
  fixYAxisToZero: boolean
  xAxisTitle: string | null
  yAxisTitle: string | null
  groupingInterval: number
  colorMapping: string
  filterEnabled: boolean
  coloringEnabled: boolean
  showColumnSums: boolean
  showRowSums: boolean
  dayStart: string | null
  dayEnd: string | null
  filterTexts: Record<string, string>
  rows: RowDefinition[]
  /** item 04 C */
  formulaColumns: FormulaColumn[]
}

/** The editable part of an analysis (body of PUT / POST / preview). */
export interface AnalysisDefinition {
  chartsPerScreen: number
  horizontalPies: number
  horizontalTables: number
  autoSize: boolean
  forcedInterval: string
  dayFilter: DayFilterConfig
  limitLines: LimitLine[]
  charts: ChartDefinition[]
}

/** GET /web/analyses/directories */
export interface AnalysisDirectory {
  id: number
  name: string
  /** "Org / Building / Analysen" */
  path: string
  canCreate: boolean
}

/** GET /web/rows/tree */
export interface RowTreeNode {
  id: number
  name: string
  class: string
  hasChildren: boolean
  selectable: boolean
  /** display unit of "Value" */
  unit?: string | null
  attributes?: string[]
  /** search hits: path of the object */
  path?: string | null
  /** tender point 15: the node is a link (its id); `id`, `class`, `selectable` … are those of the target */
  link?: number | null
  /** a link whose target is missing or not readable */
  missing?: boolean
}

/** GET /web/rows/{id}/units */
export interface UnitOption {
  prefix: string | null
  formula: string | null
  label: string | null
}

/** 409 answer of create / rename / copy with a name that exists in the directory. */
export interface NameTaken {
  nameTaken: true
  id: number
}

const lang = (locale: string) => `lang=${encodeURIComponent(locale)}`

export function loadDirectories(http: JsonClient): Promise<AnalysisDirectory[]> {
  return http.get<AnalysisDirectory[]>('/web/analyses/directories')
}

export function loadRowTree(http: JsonClient, locale: string, parent?: number | null, q?: string): Promise<RowTreeNode[]> {
  const params = [parent != null ? `parent=${parent}` : '', q ? `q=${encodeURIComponent(q)}` : '', lang(locale)].filter(Boolean)
  return http.get<RowTreeNode[]>(`/web/rows/tree?${params.join('&')}`)
}

export function loadRowUnits(http: JsonClient, objectId: number, attribute: string): Promise<UnitOption[]> {
  return http.get<UnitOption[]>(`/web/rows/${objectId}/units?attribute=${encodeURIComponent(attribute)}`)
}

/**
 * Data of an unsaved definition (live preview). `id`: the analysis being edited (the server then resolves the time
 * frame with its workday and lets its stored unreadable rows answer NO_PERMISSION, as for saving).
 */
export function loadPreviewData(
  http: Pick<HttpClient, 'post'>,
  definition: AnalysisDefinition,
  request: AnalysisDataRequest,
  signal?: AbortSignal,
  id?: number,
): Promise<AnalysisData> {
  const body: Record<string, unknown> = { definition, ...request }
  if (id != null) body.id = id
  return http.post<AnalysisData>('/web/analyses/preview/data', body, signal)
}

/** Tender point 06: history of a stored dashboard row (keeps its calculation); answer like {@link loadPreviewData}. */
export function loadDashboardHistory(
  http: Pick<HttpClient, 'post'>,
  dashboardId: number,
  uuid: number | string,
  key: string,
  request: AnalysisDataRequest,
  signal?: AbortSignal,
): Promise<AnalysisData> {
  const q = new URLSearchParams({ uuid: String(uuid), key })
  return http.post<AnalysisData>(`/web/dashboards/${dashboardId}/history?${q}`, { ...request }, signal)
}

export function createAnalysis(http: WriteClient, locale: string, directoryId: number, name: string, definition: AnalysisDefinition): Promise<AnalysisConfig> {
  return http.post<AnalysisConfig>(`/web/analyses?${lang(locale)}`, { directoryId, name, definition })
}

export function updateAnalysis(http: WriteClient, locale: string, id: number, version: string, definition: AnalysisDefinition, name?: string): Promise<AnalysisConfig> {
  const body: Record<string, unknown> = { version, definition }
  if (name !== undefined) body.name = name
  return http.put<AnalysisConfig>(`/web/analyses/${id}?${lang(locale)}`, body)
}

export function copyAnalysis(http: WriteClient, locale: string, id: number, directoryId: number, name: string, definition?: AnalysisDefinition): Promise<AnalysisConfig> {
  const body: Record<string, unknown> = { directoryId, name }
  if (definition) body.definition = definition
  return http.post<AnalysisConfig>(`/web/analyses/${id}/copy?${lang(locale)}`, body)
}

export function deleteAnalysis(http: WriteClient, id: number, version: string): Promise<void> {
  return http.delete(`/web/analyses/${id}?version=${encodeURIComponent(version)}`)
}
