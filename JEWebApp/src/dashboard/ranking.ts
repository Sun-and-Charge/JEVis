/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { WidgetConfig, WidgetData } from '../api/dashboard'
import { cssColor, mixColor } from './style'
import { widgetRows } from './values'

/*
 * Ranking widget (tender point 05, docs/WEB-API.md "Dashboard widgets Video, Tasks, Ranking"): one entry per row with
 * its value over the widget interval (as the Value widget), optionally divided by a divisor per row (a row read by the
 * server or a fixed number). Sorting, top n, average and colours are computed here, like percent and limit colours.
 */

export type RankingOrder = 'DESC' | 'ASC'
export type RankingColorMode = 'RANK' | 'TARGET' | 'SINGLE'

export interface RankingDivisor {
  /** key of the widget row it belongs to */
  row: string
  objectId: number | null
  attribute: string | null
  /** fixed divisor (used instead of a row) */
  value: number | null
  unit: string | null
  readable: boolean
}

export interface RankingConfig {
  order: RankingOrder
  /** only the first n entries, 0 = all */
  top: number
  showAverage: boolean
  colorMode: RankingColorMode
  target: number | null
  goodColor: string
  badColor: string
  divisors: RankingDivisor[]
}

export const DEFAULT_GOOD_COLOR = '#2e7d32'
export const DEFAULT_BAD_COLOR = '#c62828'

export type RankingState = 'OK' | 'NO_DATA' | 'NO_PERMISSION' | 'ERROR' | 'NO_DIVISOR'

export interface RankingEntry {
  key: string
  name: string | null
  /** ratio (value ÷ divisor) or the value itself without divisor; null = shown as "–" */
  value: number | null
  unit: string
  state: RankingState
  /** 1 … n for entries with a value */
  rank: number | null
  color: string
  /** bar length 0 … 1 of the largest shown value */
  share: number
  /** decimals of the row (decimalDigits) */
  decimalDigits?: number | null
}

export interface RankingView {
  entries: RankingEntry[]
  /** entries left out by `top` */
  more: number
  /** mean of the shown values (null without values or when switched off) */
  average: number | null
  /** share of the average on the bar scale */
  averageShare: number | null
  /** common unit of the shown values, if they all have the same */
  unit: string
}

const finite = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)

/** The normalised `config` of a Ranking widget (GET /web/dashboards/{id}) with defaults. */
export function rankingConfig(config: Record<string, unknown> | null | undefined): RankingConfig {
  const c = config ?? {}
  const divisors = (Array.isArray(c.divisors) ? c.divisors : [])
    .filter((d): d is Record<string, unknown> => typeof d === 'object' && d !== null && typeof (d as { row?: unknown }).row === 'string')
    .map((d) => ({
      row: String(d.row),
      objectId: finite(d.objectId) != null && (d.objectId as number) > 0 ? (d.objectId as number) : null,
      attribute: typeof d.attribute === 'string' ? d.attribute : null,
      value: finite(d.value),
      unit: typeof d.unit === 'string' && d.unit ? d.unit : null,
      readable: d.readable !== false,
    }))
  const mode = String(c.colorMode ?? 'RANK').toUpperCase()
  return {
    order: String(c.order ?? 'DESC').toUpperCase() === 'ASC' ? 'ASC' : 'DESC',
    top: Math.max(0, Math.trunc(finite(c.top) ?? 0)),
    showAverage: c.showAverage !== false,
    colorMode: mode === 'TARGET' || mode === 'SINGLE' ? mode : 'RANK',
    target: finite(c.target),
    goodColor: cssColor(c.goodColor) ?? DEFAULT_GOOD_COLOR,
    badColor: cssColor(c.badColor) ?? DEFAULT_BAD_COLOR,
    divisors,
  }
}

/** Divisor of a row: the fixed value, else the value the server read (null if missing, 0 or not readable). */
export function divisorOf(divisor: RankingDivisor | undefined, data: WidgetData | null | undefined): { value: number | null; used: boolean } {
  if (!divisor || (divisor.value == null && divisor.objectId == null)) return { value: null, used: false }
  if (divisor.value != null) return { value: divisor.value !== 0 ? divisor.value : null, used: true }
  if (!divisor.readable) return { value: null, used: true }
  const d = data?.divisors?.[divisor.row]
  const v = d && d.status === 'OK' ? finite(d.value) : null
  return { value: v != null && v !== 0 ? v : null, used: true }
}

/**
 * The shown entries of a Ranking widget: sorted by value (`order`), entries without value at the end, at most `top`
 * entries, with rank, bar share, colour and the average of the shown values.
 */
export function rankingView(widget: Pick<WidgetConfig, 'rows' | 'config'>, data: WidgetData | null | undefined): RankingView {
  const cfg = rankingConfig(widget.config)
  const byRow = new Map(cfg.divisors.map((d) => [d.row, d]))
  const all: RankingEntry[] = widgetRows(widget, data).map((row) => {
    const readable = row.config.readable !== false
    const divisor = byRow.get(row.config.key)
    const div = divisorOf(divisor, data)
    let state: RankingState = row.state
    let value = row.value
    let unit = row.unit
    if (state === 'OK' && value != null && div.used) {
      if (div.value == null) {
        state = 'NO_DIVISOR'
        value = null
      } else {
        value = value / div.value
      }
      unit = divisor?.unit ? `${row.unit || ''}/${divisor.unit}` : row.unit
    }
    if (state !== 'OK') value = null
    return {
      key: row.config.key,
      name: readable ? row.config.name || null : null,
      value,
      unit,
      state,
      rank: null,
      color: cssColor(row.config.color) ?? '#00538a',
      share: 0,
      decimalDigits: row.config.decimalDigits,
    }
  })
  const valued = all.filter((e) => e.value != null)
  const rest = all.filter((e) => e.value == null)
  valued.sort((a, b) => (cfg.order === 'ASC' ? a.value! - b.value! : b.value! - a.value!))
  valued.forEach((e, i) => (e.rank = i + 1))

  /* colours: low is good; RANK spreads good → bad over the values from the lowest to the highest */
  const n = valued.length
  for (const e of valued) {
    if (cfg.colorMode === 'RANK') {
      const lowIndex = cfg.order === 'ASC' ? e.rank! - 1 : n - e.rank!
      e.color = mixColor(cfg.goodColor, cfg.badColor, n > 1 ? lowIndex / (n - 1) : 0) ?? cfg.goodColor
    } else if (cfg.colorMode === 'TARGET' && cfg.target != null) {
      e.color = e.value! <= cfg.target ? cfg.goodColor : cfg.badColor
    }
  }

  const sorted = [...valued, ...rest]
  const shown = cfg.top > 0 ? sorted.slice(0, cfg.top) : sorted
  const values = shown.filter((e) => e.value != null).map((e) => e.value!)
  const max = values.reduce((m, v) => Math.max(m, Math.abs(v)), 0)
  for (const e of shown) e.share = e.value != null && max > 0 ? Math.max(0, e.value) / max : 0
  const average = cfg.showAverage && values.length ? values.reduce((s, v) => s + v, 0) / values.length : null
  const units = new Set(shown.filter((e) => e.value != null).map((e) => e.unit))
  return {
    entries: shown,
    more: sorted.length - shown.length,
    average,
    averageShare: average != null && max > 0 ? Math.max(0, average) / max : null,
    unit: units.size === 1 ? [...units][0] : '',
  }
}

/**
 * The key of a stored row as the server's reader assigns it (AnalysisReader.finish: `<chartId>-<objectId>-<attribute>`,
 * later duplicates get `-2`, `-3` …), for the divisors of the editor.
 */
export function rawRowKeys(chartModels: readonly { chartId?: number; chartData?: readonly { id: number; attributeString: string }[] }[] | undefined): string[] {
  const keys = new Set<string>()
  const result: string[] = []
  for (const chart of chartModels ?? []) {
    for (const row of chart.chartData ?? []) {
      const base = `${chart.chartId ?? -1}-${row.id}-${row.attributeString}`
      let key = base
      let i = 2
      while (keys.has(key)) key = `${base}-${i++}`
      keys.add(key)
      result.push(key)
    }
  }
  return result
}

/** A divisor as stored in the widget block (`ranking.divisors`, CC key names; `objectID` a string or null). */
export interface StoredDivisor {
  row: string
  objectID: string | null
  attribute: string | null
  value: number | null
  unit: string | null
}

/** The stored divisors that still belong to one of `keys` (rows of the widget), one per row. */
export function storedDivisors(stored: unknown, keys: readonly string[]): StoredDivisor[] {
  const seen = new Set<string>()
  const list: StoredDivisor[] = []
  for (const e of Array.isArray(stored) ? stored : []) {
    if (typeof e !== 'object' || e === null) continue
    const d = e as Record<string, unknown>
    const row = typeof d.row === 'string' ? d.row : null
    if (!row || !keys.includes(row) || seen.has(row)) continue
    seen.add(row)
    const id = Number(d.objectID)
    const value = typeof d.value === 'number' && Number.isFinite(d.value) ? d.value : null
    list.push({
      row,
      objectID: Number.isFinite(id) && id > 0 ? String(Math.trunc(id)) : null,
      attribute: typeof d.attribute === 'string' && d.attribute ? d.attribute : null,
      value,
      unit: typeof d.unit === 'string' && d.unit ? d.unit : null,
    })
  }
  return list
}

/**
 * The divisors after setting (or with `divisor` null removing) the one of `row`, in the order of `keys`; entries of
 * rows the widget no longer has are dropped.
 */
export function withDivisor(stored: unknown, keys: readonly string[], row: string, divisor: Omit<StoredDivisor, 'row'> | null): StoredDivisor[] {
  const byRow = new Map(storedDivisors(stored, keys).map((d) => [d.row, d]))
  if (divisor && (divisor.objectID || divisor.value != null)) byRow.set(row, { row, ...divisor })
  else byRow.delete(row)
  return keys.filter((k) => byRow.has(k)).map((k) => byRow.get(k)!)
}
