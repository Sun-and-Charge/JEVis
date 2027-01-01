/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { AnalysisChartConfig, AnalysisConfig, AnalysisData, AnalysisRowData, LimitLine, RowNote, RowStats, RowTimeOffset, Sample } from '../api/analysis'
import { decimalsFor, type Decimals } from './format'
import { rowNotes } from './notes'
import { shownMarks, withSourceLabels } from './marks'
import { correctedTimes } from '../corrections/corrections'
import { drawsFormulas, FORMULA_COLOR, showsFormulas } from './formulas'

/** Row types that can be drawn in one chart with a time axis. */
export type XyType = 'LINE' | 'AREA' | 'STACKED_AREA' | 'COLUMN' | 'STACKED_COLUMN' | 'SCATTER' | 'LOGICAL' | 'BUBBLE'

/** How a whole chart is drawn. */
export type ChartKind = 'xy' | 'bar' | 'pie' | 'heatmap' | 'bubble' | 'table' | 'regression'

export type TableOrientation = 'vertical' | 'horizontal'

export type RowState = 'OK' | 'NO_DATA' | 'NO_PERMISSION' | 'ERROR'

export interface RowView {
  key: string
  /** display name, unique within the chart (legend toggling works by name) */
  name: string
  color: string
  axis: 0 | 1
  type: XyType
  unit: string
  decimals: Decimals
  state: RowState
  message: string | null
  samples: Sample[]
  stats: RowStats | null
  readable: boolean
  /** role in a bubble chart: X, Y, SIZE or NONE */
  bubbleType: string
  /** value of a pie slice computed by the server (pie rows come without samples) */
  pieValue: number | null
  /** notes of the row (markers on the curve); empty or missing without notes */
  notes?: RowNote[]
  /** E1: object of the row (data row id for notes and manual values) */
  objectId?: number
  /** E1: the user may add notes to the row */
  canAddNote?: boolean
  /** E1: raw data row the user may enter values for */
  canEnter?: boolean
  /** R11: time stamps (epoch ms) of corrected values (marker in table and tooltip) */
  corrected?: Set<number>
  /** item 04 C: attribute of the row object (references of calculated columns) */
  attribute?: string
  /** item 04 C: the column is calculated by the server from other rows of the chart */
  formula?: { id: string; expression: string; showInChart: boolean }
}

export interface ChartView {
  id: number
  name: string
  kind: ChartKind
  /** the chart type of the configuration (normalised) */
  type: string
  orientation: TableOrientation
  decimals: Decimals
  fixYAxisToZero: boolean
  xAxisTitle: string | null
  yAxisTitle: string | null
  groupingInterval: number
  colorMapping: string
  height: number
  rows: RowView[]
  /** E3: limit lines of the analysis (charts with a time axis) */
  limitLines?: LimitLine[]
  /** E3: table options of the Control Center (table charts) */
  showColumnSums?: boolean
  showRowSums?: boolean
  coloringEnabled?: boolean
  filterEnabled?: boolean
  filterTexts?: Record<string, string>
  /** item 04 C: calculated columns (only for chart types that show them) */
  formulas?: RowView[]
}

/** Fallback colours for rows without a colour (Control Center like). */
export const FALLBACK_COLORS = ['#00538a', '#e0a100', '#2e7d32', '#b3261e', '#6a3d9a', '#00838f', '#8d6e63', '#c2185b', '#5b6576', '#9e9d24']

const XY_TYPES: readonly string[] = ['LINE', 'AREA', 'STACKED_AREA', 'COLUMN', 'STACKED_COLUMN', 'SCATTER', 'LOGICAL', 'BUBBLE']

export function chartKind(type: string): ChartKind {
  switch (type) {
    case 'BAR':
      return 'bar'
    case 'PIE':
      return 'pie'
    case 'HEAT_MAP':
      return 'heatmap'
    case 'BUBBLE':
      return 'bubble'
    case 'REGRESSION':
      return 'regression'
    case 'TABLE':
    case 'TABLE_V':
    case 'TABLE_H':
      return 'table'
    default:
      return 'xy'
  }
}

/** TABLE_H: timestamps as columns, TABLE_V and TABLE: timestamps as lines. */
export function tableOrientation(type: string): TableOrientation {
  return type === 'TABLE_H' ? 'horizontal' : 'vertical'
}

/** Effective type of a row in a chart with a time axis: DEFAULT is the chart's type, types that cannot be mixed are lines. */
export function rowType(chartType: string, rowChartType: string | null | undefined): XyType {
  const type = !rowChartType || rowChartType === 'DEFAULT' ? chartType : rowChartType
  if (XY_TYPES.includes(type)) return type as XyType
  if (type === 'BAR') return 'COLUMN'
  return 'LINE'
}

function normaliseType(type: string | null | undefined): string {
  return type && type !== 'DEFAULT' ? type : 'LINE'
}

function rowState(data: AnalysisRowData | undefined, readable: boolean): RowState {
  if (!readable) return 'NO_PERMISSION'
  if (!data) return 'NO_DATA'
  switch (data.status) {
    case 'OK':
      return (data.samples && data.samples.length) || typeof data.pieValue === 'number' ? 'OK' : 'NO_DATA'
    case 'NO_PERMISSION':
      return 'NO_PERMISSION'
    case 'ERROR':
      return 'ERROR'
    default:
      return 'NO_DATA'
  }
}

/** The samples of a row; a pie row (only a value) becomes one sample at the start of the time frame (CSV, table). */
function rowSamples(d: AnalysisRowData | undefined, data: AnalysisData | null): Sample[] {
  const samples = d?.samples ?? []
  if (samples.length || typeof d?.pieValue !== 'number') return samples
  const start = data ? Date.parse(data.from) : NaN
  return Number.isNaN(start) ? [] : [[start, d.pieValue, null]]
}

/** "Strom (-1 Jahr)": a shifted row is marked in the legend, so it is not mistaken for current values. */
export function withOffset(name: string, offset: RowTimeOffset | null | undefined, offsetName?: (offset: RowTimeOffset) => string): string {
  return offset?.amount && offsetName ? `${name} (${offsetName(offset)})` : name
}

function uniqueName(name: string, used: Set<string>): string {
  let result = name
  for (let i = 2; used.has(result); i++) result = `${name} (${i})`
  used.add(result)
  return result
}

/** R11: `corrected` only when the row has corrected values (keeps the view model of other rows unchanged). */
function correctedOf(list: unknown): { corrected?: Set<number> } {
  const set = correctedTimes(list)
  return set.size ? { corrected: set } : {}
}

/** Limit lines with a finite value (others cannot be drawn). */
function limitLines(lines: LimitLine[] | null | undefined): LimitLine[] {
  return (lines ?? []).filter((l) => l && typeof l.value === 'number' && Number.isFinite(l.value))
}

/**
 * Joins the configuration and the data answer of an analysis into one view model per chart.
 * `noAccessName` is the name shown for rows the user may not read.
 */
/**
 * @param offsetName text of a row's time offset for the legend, e.g. "-1 Jahr" (tender point 03); without it no hint
 */
export function buildChartViews(config: AnalysisConfig, data: AnalysisData | null, noAccessName: string, offsetName?: (offset: RowTimeOffset) => string): ChartView[] {
  const dataCharts = new Map((data?.charts ?? []).map((c) => [c.id, c]))
  return (config.charts ?? []).map((chart: AnalysisChartConfig) => {
    const type = normaliseType(chart.type)
    const dataRows = new Map((dataCharts.get(chart.id)?.rows ?? []).map((r) => [r.key, r]))
    const used = new Set<string>()
    const rows = (chart.rows ?? []).map((row, index): RowView => {
      const d = dataRows.get(row.key)
      const readable = row.readable !== false
      const state = rowState(d, readable)
      /* R12: marks of estimated values only for rows with showEstimated (off by default) */
      /* R07: the values of a merged series always show where they come from (labels of the series) */
      const labels = d?.sourceLabels && Object.keys(d.sourceLabels).length ? d.sourceLabels : null
      const shown = shownMarks(row.showEstimated || labels !== null, state === 'OK' ? withSourceLabels(rowSamples(d, data), labels) : [], state === 'OK' ? (d?.stats ?? null) : null)
      return {
        key: row.key,
        name: uniqueName(withOffset(readable && row.name ? row.name : noAccessName, row.timeOffset, offsetName), used),
        color: row.color || FALLBACK_COLORS[index % FALLBACK_COLORS.length],
        axis: row.axis === 1 ? 1 : 0,
        type: rowType(type, row.chartType),
        unit: (d?.unit ?? row.unit ?? '') || '',
        decimals: decimalsFor(chart, row.decimalDigits),
        state,
        message: state === 'ERROR' ? (d?.message ?? null) : null,
        samples: shown.samples,
        stats: shown.stats,
        readable,
        bubbleType: row.bubbleType ?? 'NONE',
        pieValue: state === 'OK' && typeof d?.pieValue === 'number' ? d.pieValue : null,
        notes: readable ? rowNotes(d?.notes) : [],
        objectId: row.objectId,
        attribute: row.attribute || 'Value',
        canAddNote: readable && (row.canAddNote === true || d?.canAddNote === true),
        canEnter: readable && (row.canEnter === true || d?.canEnter === true),
        ...correctedOf(state === 'OK' ? d?.corrected : null),
      }
    })
    /* formula columns have no own switch: their marks are shown when a row of the chart shows marks */
    const formulaMarks = (chart.rows ?? []).some((r) => r.showEstimated === true)
    const dataFormulas = new Map((dataCharts.get(chart.id)?.formulas ?? []).map((f) => [f.id, f]))
    const formulas = showsFormulas(type)
      ? (chart.formulaColumns ?? []).map((f): RowView => {
          const d = dataFormulas.get(f.id)
          const state = rowState(d, true)
          const shown = shownMarks(formulaMarks, state === 'OK' ? (d?.samples ?? []) : [], state === 'OK' ? (d?.stats ?? null) : null)
          const unit = f.unit || d?.unit || ''
          return {
            key: d?.key ?? `${chart.id}-${f.id}`,
            name: uniqueName(f.name || d?.name || f.id, used),
            color: f.color || d?.color || FORMULA_COLOR,
            axis: formulaAxis(unit, rows),
            // drawn as a dashed line; in column charts as own columns (not stacked)
            type: type === 'COLUMN' || type === 'STACKED_COLUMN' ? 'COLUMN' : 'LINE',
            unit,
            decimals: decimalsFor(chart, f.decimalDigits),
            state,
            message: state === 'ERROR' ? (d?.message ?? null) : null,
            samples: shown.samples,
            stats: shown.stats,
            readable: true,
            bubbleType: 'NONE',
            pieValue: null,
            notes: [],
            formula: { id: f.id, expression: f.expression ?? '', showInChart: drawsFormulas(type) && !!f.showInChart },
          }
        })
      : []
    return {
      id: chart.id,
      name: chart.name ?? '',
      kind: chartKind(type),
      type,
      orientation: tableOrientation(type),
      decimals: decimalsFor(chart, -1),
      fixYAxisToZero: !!chart.fixYAxisToZero,
      xAxisTitle: chart.xAxisTitle || null,
      yAxisTitle: chart.yAxisTitle || null,
      groupingInterval: chart.groupingInterval > 0 ? chart.groupingInterval : 1,
      colorMapping: chart.colorMapping || 'GREEN_YELLOW_RED',
      height: chart.height,
      rows,
      limitLines: chartKind(type) === 'xy' ? limitLines(config.limitLines) : [],
      showColumnSums: !!chart.showColumnSums,
      showRowSums: !!chart.showRowSums,
      coloringEnabled: !!chart.coloringEnabled,
      filterEnabled: !!chart.filterEnabled,
      filterTexts: chart.filterTexts ?? {},
      formulas,
    }
  })
}

/** Item 04 C: the columns of a table (rows, then calculated columns). */
/**
 * Axis of a calculated column in a chart: the axis of a row with the same unit; a different unit gets the right axis
 * while it is free (so MWh next to kWh does not lie flat on the left axis), else the left one.
 */
export function formulaAxis(unit: string, rows: readonly Pick<RowView, 'unit' | 'axis'>[]): 0 | 1 {
  const same = rows.find((r) => (r.unit || '') === unit)
  if (same) return same.axis
  return rows.some((r) => r.axis === 1) ? 0 : 1
}

export function tableColumns(chart: Pick<ChartView, 'rows' | 'formulas'>): RowView[] {
  return chart.formulas?.length ? [...chart.rows, ...chart.formulas] : chart.rows
}

/** Item 04 C: the rows drawn in a chart (rows, then the calculated columns with "Auch im Diagramm zeigen"). */
export function drawnRows(chart: Pick<ChartView, 'rows' | 'formulas'>): RowView[] {
  const shown = (chart.formulas ?? []).filter((f) => f.formula?.showInChart)
  return shown.length ? [...chart.rows, ...shown] : chart.rows
}

/** Numeric samples of a row (text values and gaps are left out). */
export function numericSamples(row: RowView): [number, number, string | null][] {
  const out: [number, number, string | null][] = []
  for (const s of row.samples) {
    if (typeof s[1] === 'number' && Number.isFinite(s[1])) out.push([s[0], s[1], s[2] ?? null])
  }
  return out
}

/** Value of a row as one number (pie slice, bar): the sum for quantities, otherwise the single value or the average. */
export function rowTotal(row: RowView): number | null {
  if (row.state !== 'OK') return null
  if (row.pieValue != null) return row.pieValue
  if (row.stats?.sum != null) return row.stats.sum
  const values = numericSamples(row)
  if (values.length === 1) return values[0][1]
  return row.stats?.avg ?? null
}

/** Last numeric value of a row (bar chart, like the Control Center). */
export function lastValue(row: RowView): number | null {
  const values = numericSamples(row)
  return values.length ? values[values.length - 1][1] : null
}
