/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { FALLBACK_COLORS } from '../analysis/model'
import type { AnalysisConfig, AnalysisDataRequest, AnalysisDefinition } from '../api/analysis'
import type { DashboardRowConfig, WidgetConfig } from '../api/dashboard'
import { toDefinition, toDraft } from '../analysis/editor'
import { toIsoLocal } from '../analysis/settings'
import { widgetKind, widgetLink, type WidgetKind } from './widgets'

/*
 * Tender point 06: history popup of a value widget. A click (or Enter) on a Value, Gauge, Linear Gauge, Battery, Shape
 * or String Value widget shows the row's curve over the widget interval, loaded with the unsaved-analysis preview
 * (POST /web/analyses/preview/data, one LINE chart with the row).
 */

export const HISTORY_KINDS: readonly WidgetKind[] = ['value', 'gauge', 'linearGauge', 'battery', 'shape', 'string']

/** The readable rows of a widget that can be shown in the popup. */
export function historyRows(widget: Pick<WidgetConfig, 'rows'>): DashboardRowConfig[] {
  return (widget.rows ?? []).filter((r) => r && r.readable !== false && Number(r.objectId) > 0 && !!r.attribute)
}

/** The widget opens the popup: a value kind with a readable row, no own link, not while editing. */
export function hasHistory(widget: Pick<WidgetConfig, 'type' | 'rows' | 'config'>, editing = false): boolean {
  if (editing) return false
  if (!HISTORY_KINDS.includes(widgetKind(widget.type))) return false
  if (widgetLink(widget)) return false
  return historyRows(widget).length > 0
}

const DAY = 86_400_000

/** Automatic aggregation of dashboards (WEB-API: under 6 days none, under 27 days hourly, under 364 days daily, else weekly). */
export function autoAggregation(from: number, to: number): string {
  const days = (to - from) / DAY
  if (!(days >= 6)) return 'NONE'
  if (days < 27) return 'HOURLY'
  if (days < 364) return 'DAILY'
  return 'WEEKLY'
}

/** Key of the row in the preview answer (chart 0). */
export const historyKey = (row: Pick<DashboardRowConfig, 'objectId' | 'attribute'>) => `0-${row.objectId}-${row.attribute}`

export interface HistoryRowRef {
  objectId: number
  attribute: string
  name?: string | null
  color?: string | null
  unit?: string | null
  decimalDigits?: number | null
  calculation?: boolean
  unitPrefix?: string | null
  unitFormula?: string | null
  unitLabel?: string | null
  /** R12: marks of values with estimated shares (the widget's "showEstimated") */
  showEstimated?: boolean
}

/**
 * An unsaved analysis (id 0) with one LINE chart of the row (chart id 0, row key as the preview answers it). Used by
 * the history popup and by "In Analyse öffnen" (route rowAnalysis); the request body is `toDefinition(toDraft(…))`.
 */
export function rowAnalysisConfig(row: HistoryRowRef, name: string): AnalysisConfig {
  return {
    id: 0,
    name,
    names: {},
    chartsPerScreen: 1,
    horizontalPies: 3,
    horizontalTables: 3,
    autoSize: true,
    defaults: { timeFrame: 'TODAY', aggregation: 'NONE', manipulation: 'NONE' },
    version: null,
    canWrite: false,
    canDelete: false,
    directoryId: null,
    forcedInterval: '',
    dayFilter: { weekdays: '', holidays: false, dates: '' },
    limitLines: [],
    charts: [
      {
        id: 0,
        name,
        type: 'LINE',
        minFractionDigits: 2,
        maxFractionDigits: 2,
        height: -1,
        orientation: 'HORIZONTAL',
        fixYAxisToZero: false,
        xAxisTitle: null,
        yAxisTitle: null,
        groupingInterval: 30,
        colorMapping: 'GREEN_YELLOW_RED',
        rows: [
          {
            key: historyKey(row),
            objectId: Number(row.objectId),
            attribute: row.attribute,
            name: row.name ?? null,
            color: row.color ?? FALLBACK_COLORS[0],
            axis: 0,
            chartType: 'DEFAULT',
            unit: row.unit ?? null,
            decimalDigits: typeof row.decimalDigits === 'number' ? row.decimalDigits : -1,
            calculation: !!row.calculation,
            bubbleType: 'NONE',
            readable: true,
            unitPrefix: row.unitPrefix ?? null,
            unitFormula: row.unitFormula ?? null,
            unitLabel: row.unitLabel ?? null,
            showEstimated: row.showEstimated === true,
          },
        ],
      },
    ],
  }
}

/** Definition of the preview request for an unsaved analysis config. */
export function configDefinition(config: AnalysisConfig, name: string): AnalysisDefinition {
  return toDefinition(toDraft(config, name))
}

/** Request of the preview: the widget interval (CUSTOM), automatic aggregation. */
/**
 * Period of the history popup: the dashboard's period, but never beyond now. A period running into the future (e.g.
 * "this week" up to Sunday) would otherwise show the hours without data as consumption 0. Without a usable period:
 * the last 24 hours.
 */
export function historySpan(from: number | null, to: number | null, now: number): { from: number; to: number } {
  if (from != null && to != null && to > from && from < now) return { from, to: Math.min(to, now) }
  return { from: now - 86_400_000, to: now }
}

export function historyRequest(from: number, to: number, timeZone: string, lang?: string): AnalysisDataRequest {
  const request: AnalysisDataRequest = {
    timeFrame: 'CUSTOM',
    from: toIsoLocal(new Date(from)),
    to: toIsoLocal(new Date(to)),
    aggregation: autoAggregation(from, to),
    manipulation: 'NONE',
    timeZone,
  }
  if (lang) request.lang = lang
  return request
}

/** Route of "In Analyse öffnen": the analysis view of the row (unsaved) with the interval. */
export function rowAnalysisRoute(row: Pick<DashboardRowConfig, 'objectId' | 'attribute' | 'name'>, from: number, to: number) {
  const query: Record<string, string> = {
    attribute: row.attribute,
    tf: 'CUSTOM',
    from: toIsoLocal(new Date(from)),
    to: toIsoLocal(new Date(to)),
    agg: autoAggregation(from, to),
    man: 'NONE',
  }
  if (row.name) query.name = row.name
  return { name: 'rowAnalysis', params: { row: Number(row.objectId) }, query }
}

/**
 * Definition of the popup's preview: without unit fields (the row keeps its own unit; the dashboard's unit label
 * may not fit the row) and, with `plain`, without the calculation flag. The dashboard (like the Control Center)
 * keeps the flag only if a calculation targets the row, else it shows the plain row; the preview answers 400
 * "is not calculated" instead, so the popup then asks again with `plain`.
 */
export function historyDefinition(config: AnalysisConfig, plain = false): AnalysisDefinition {
  const definition = configDefinition(config, config.name)
  for (const chart of definition.charts ?? []) {
    for (const row of (chart.rows ?? []) as unknown as Record<string, unknown>[]) {
      delete row.unit
      delete row.unitPrefix
      delete row.unitFormula
      delete row.unitLabel
      if (plain) row.calculation = false
    }
  }
  return definition
}

/** Whether a preview error is the "row is not calculated" answer (then the plain row is shown). */
export function notCalculated(body: string | null | undefined): boolean {
  return !!body && /is not calculated/.test(body)
}
