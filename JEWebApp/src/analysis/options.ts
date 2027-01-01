/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { EChartsOption } from 'echarts'
import { escapeHtml, formatDate, formatDateTime, formatMonth, formatNumber, formatValue } from './format'
import { expectedSeries, type BandPoint } from './expected'
import { buildHeatMap, colorScale } from './heatmap'
import type { LimitLine, ValueMark } from '../api/analysis'
import { isEstimated, markOf, marksByTime } from './marks'
import { drawnRows, lastValue, numericSamples, rowTotal, type ChartView, type RowView, type XyType } from './model'
import { noteMarkers, noteMarkPoint } from './notes'
import { regression } from './regression'
import { chart as tc } from '../theme/chartColors'

/** Texts and locale for the chart options. */
export interface OptionContext {
  locale: string
  labels: {
    noData: string
    noPermission: string
    error: string
    /** "Anzahl" (bubble size) */
    count: string
    /** "Notiz" (tooltip of the note markers) */
    note?: string
    /** "Modell" (modelled values of a regression chart) */
    model?: string
    /** "Erwartet" (tooltip of the expected band) */
    expected?: string
    /** R11: "korrigiert" (tooltip of corrected values) */
    corrected?: string
  }
  /** name of a note tag id (default: the id) */
  tagName?: (id: string) => string
  /** E1: lines of rows that may get notes react to clicks (also without symbols) */
  noteClicks?: boolean
  /** load duration curve: the values are sorted (manipulation SORTED_MIN/MAX), the x axis shows hours instead of dates */
  duration?: { label: string }
  /** expected bands per row key (view option of a saved analysis, charts with a time axis) */
  bands?: Record<string, BandPoint[]>
  /** tooltip text of a band's day per row key, e.g. "Tagesmittel 2,4 °C · erwartet +18 %" (temperature-adjusted bands) */
  bandDays?: Record<string, (ms: number) => string | null>
  /** R12: legend text of a row's estimated share, e.g. "davon geschätzt 23 %" (null: not shown) */
  estimatedShare?: (est: number) => string | null
}

/**
 * Sorted values carry made-up time stamps (first + i · period). For the load duration curve each value becomes the
 * hours covered up to and including it: (i + 1) · period.
 */
export function durationSamples(samples: [number, number, string | null][]): [number, number, string | null][] {
  if (samples.length === 0) return samples
  const step = samples.length > 1 ? samples[1][0] - samples[0][0] : 3_600_000
  return samples.map(([, v, note], i) => [((i + 1) * step) / 3_600_000, v, note])
}


/** Short text for a row that has no values, or null for OK rows. */
export function stateText(row: Pick<RowView, 'state' | 'message'>, ctx: OptionContext): string | null {
  switch (row.state) {
    case 'NO_DATA':
      return ctx.labels.noData
    case 'NO_PERMISSION':
      return ctx.labels.noPermission
    case 'ERROR':
      return row.message ? `${ctx.labels.error}: ${row.message}` : ctx.labels.error
    default:
      return null
  }
}

/** Legend with greyed entries (and a short text) for rows without values. */
function legend(rows: RowView[], ctx: OptionContext): EChartsOption['legend'] {
  const suffix = new Map<string, string>()
  /* R12: "davon geschätzt 23 %" of rows with estimated values */
  const estimated = new Map<string, string>()
  for (const row of rows) {
    const text = stateText(row, ctx)
    if (text) suffix.set(row.name, text)
    const est = row.state === 'OK' && row.stats?.est ? ctx.estimatedShare?.(row.stats.est) : null
    if (est) estimated.set(row.name, est)
  }
  // rich text instead of a text style per item: ECharts then measures the greyed entries correctly
  const rich = (text: string) => text.replace(/[{}|]/g, ' ')
  return {
    type: 'scroll',
    top: 0,
    left: 0,
    right: 0,
    icon: 'roundRect',
    itemWidth: 14,
    itemHeight: 8,
    textStyle: { color: tc.ink, fontFamily: 'Montserrat, Segoe UI, Arial, sans-serif', rich: { off: { color: tc.grey }, est: { color: tc.muted } } },
    data: rows.map((row) => (suffix.has(row.name) ? { name: row.name, itemStyle: { color: tc.grey, opacity: 0.5 } } : { name: row.name })),
    formatter: (name: string) =>
      suffix.has(name)
        ? `{off|${rich(name)} (${rich(suffix.get(name)!)})}`
        : estimated.has(name)
          ? `${rich(name)} {est|(${rich(estimated.get(name)!)})}`
          : name,
  }
}

function axisUnits(rows: RowView[], axis: 0 | 1): string {
  return [...new Set(rows.filter((r) => r.axis === axis && r.readable && r.unit).map((r) => r.unit))].join(', ')
}

function valueLabelFormatter(chart: ChartView, ctx: OptionContext) {
  return (value: number) => formatNumber(value, ctx.locale, { min: 0, max: Math.max(chart.decimals.max, 0) })
}

const baseText = { fontFamily: 'Montserrat, Segoe UI, Arial, sans-serif', color: tc.ink }

function valueLine(row: RowView, value: unknown, note: string | null, ctx: OptionContext, marker: string, ts?: number, mark?: ValueMark | null): string {
  const v = typeof value === 'number' || typeof value === 'string' ? formatValue(value, ctx.locale, row.decimals) : ''
  const unit = row.unit ? ' ' + escapeHtml(row.unit) : ''
  /* R12: a marked value shows the readable text of its mark instead of the raw note tokens */
  const noteText = mark
    ? `<div style="color:${tc.muted};margin-left:14px;font-style:italic">${escapeHtml(mark.text)}</div>`
    : note
      ? `<div style="color:${tc.muted};margin-left:14px">${escapeHtml(note)}</div>`
      : ''
  /* R11: a corrected value is marked (the table shows its changes on click) */
  const corrected = ts != null && row.corrected?.has(ts) ? ` <span style="color:#b07d00;font-weight:600">● ${escapeHtml(ctx.labels.corrected ?? 'corrected')}</span>` : ''
  return `<div>${marker}${escapeHtml(row.name)}: <b>${escapeHtml(v)}</b>${unit}${corrected}</div>${noteText}`
}

/** Tooltip line of the expected band: "Erwartet: 12,3 kWh (10,1 – 14,5)", with the day's temperature when adjusted. */
function expectedLine(row: RowView, value: unknown[] | undefined, ctx: OptionContext): string {
  const [ts, expected, lower, upper] = value ?? []
  if (typeof expected !== 'number') return ''
  const f = (v: unknown) => (typeof v === 'number' ? escapeHtml(formatValue(v, ctx.locale, row.decimals)) : '')
  const unit = row.unit ? ' ' + escapeHtml(row.unit) : ''
  const dayText = typeof ts === 'number' ? ctx.bandDays?.[row.key]?.(ts) : null
  const day = dayText ? `<div style="color:${tc.muted};margin-left:14px">${escapeHtml(dayText)}</div>` : ''
  return `<div style="color:${tc.muted};margin-left:14px">${escapeHtml(ctx.labels.expected ?? 'Expected')}: <b>${f(expected)}</b>${unit} (${f(lower)} – ${f(upper)})</div>${day}`
}

interface TooltipParam {
  seriesIndex?: number
  seriesName?: string
  marker?: unknown
  value?: unknown
  axisValue?: unknown
  name?: string
  percent?: number
  dataIndex?: number
}

const markerOf = (p: TooltipParam) => (typeof p.marker === 'string' ? p.marker : '')

/** R12: hatching of estimated bars (with reduced opacity, so they also read as lighter without colour vision) */
export const ESTIMATED_DECAL = {
  symbol: 'rect',
  symbolSize: 1,
  color: 'rgba(255, 255, 255, 0.55)',
  dashArrayX: [1, 0],
  dashArrayY: [2, 3],
  rotation: -Math.PI / 4,
}

/**
 * R12: data items of a series; estimated values become objects with their own style: bars lighter and hatched,
 * line and scatter points hollow and lighter. Unmarked values stay plain tuples.
 */
export function markedData(
  data: [number, number, string | null][],
  marks: Map<number, ValueMark>,
  kind: 'line' | 'bar' | 'scatter',
): unknown[] {
  if (!marks.size) return data
  return data.map((item) => {
    if (!isEstimated(marks.get(item[0]))) return item
    if (kind === 'bar') return { value: item, itemStyle: { opacity: 0.55, decal: ESTIMATED_DECAL } }
    return { value: item, symbol: 'emptyCircle', itemStyle: { opacity: 0.75 } }
  })
}

function seriesFor(row: RowView, data: [number, number, string | null][], stackCount: Map<string, number>, marks: Map<number, ValueMark> = new Map()): Record<string, unknown> {
  const many = data.length > 60
  const base: Record<string, unknown> = {
    name: row.name,
    id: row.key,
    yAxisIndex: row.axis,
    color: row.color,
    data,
    emphasis: { focus: 'series' },
  }
  const type: XyType = row.type
  switch (type) {
    case 'AREA':
    case 'STACKED_AREA':
    case 'LINE':
    case 'LOGICAL': {
      Object.assign(base, {
        type: 'line',
        showSymbol: !many,
        symbolSize: 5,
        sampling: data.length > 2000 ? 'lttb' : undefined,
        lineStyle: { width: 2 },
        data: markedData(data, marks, 'line'),
      })
      if (type === 'LOGICAL') base.step = 'end'
      if (type === 'AREA') base.areaStyle = { opacity: 0.25 }
      if (type === 'STACKED_AREA') {
        base.areaStyle = { opacity: 0.6 }
        base.stack = 'area-' + row.axis
      }
      break
    }
    case 'COLUMN':
    case 'STACKED_COLUMN':
      Object.assign(base, { type: 'bar', barMaxWidth: 28, data: markedData(data, marks, 'bar') })
      if (type === 'STACKED_COLUMN') base.stack = 'column-' + row.axis
      break
    default:
      // SCATTER, and BUBBLE rows inside a chart with a time axis
      Object.assign(base, { type: 'scatter', symbolSize: 7, large: data.length > 2000, data: markedData(data, marks, 'scatter') })
  }
  if (base.stack) stackCount.set(base.stack as string, (stackCount.get(base.stack as string) ?? 0) + 1)
  /* item 04 C: calculated columns are dashed lines, so they are not mistaken for measured rows */
  if (row.formula && base.type === 'line') base.lineStyle = { width: 2, type: 'dashed' }
  return base
}

/**
 * Note markers (markPoint) on the series of rows with notes. Stacked rows sit on the sum of the rows stacked below
 * them at the same time (ECharts stacks in series order).
 */
function addNoteMarkers(rows: RowView[], samples: [number, number, string | null][][], series: Record<string, unknown>[], ctx: OptionContext) {
  const below = new Map<string, Map<number, number>[]>()
  const tooltip = { locale: ctx.locale, title: ctx.labels.note ?? 'Note', tagName: ctx.tagName ?? ((id: string) => id) }
  rows.forEach((row, i) => {
    const stack = series[i].stack as string | undefined
    const lower = stack ? (below.get(stack) ?? []) : []
    if (row.notes?.length) {
      const offset = (t: number) => lower.reduce((sum, values) => sum + (values.get(t) ?? 0), 0)
      const markPoint = noteMarkPoint(noteMarkers(samples[i], row.notes, offset), row.name, row.color, tooltip)
      if (markPoint) series[i].markPoint = markPoint
    }
    if (stack) below.set(stack, [...lower, new Map(samples[i].map(([t, v]) => [t, v]))])
  })
}

/**
 * Limit lines of the analysis (E3, `UserLimitLine` of the Control Center): per axis one series without data that
 * carries the horizontal lines (markLine) and the filled areas above / below them (markArea, up to the extreme value
 * of the rows on that axis). Lines of the right axis go to the left one when the chart has no right axis. `ranges`:
 * per axis the lowest / highest limit and whether it lies outside the values.
 */
export function limitLineSeries(
  chart: Pick<ChartView, 'limitLines' | 'decimals'>,
  rows: RowView[],
  samples: [number, number, string | null][][],
  twoAxes: boolean,
  ctx: OptionContext,
): { series: Record<string, unknown>[]; ranges: Map<number, { min: number; max: number; below: boolean; above: boolean }> } {
  const series: Record<string, unknown>[] = []
  const ranges = new Map<number, { min: number; max: number; below: boolean; above: boolean }>()
  const lines = (chart.limitLines ?? []).filter((l) => Number.isFinite(l.value))
  for (const axis of twoAxes ? [0, 1] : [0]) {
    const own: LimitLine[] = lines.filter((l) => (twoAxes ? (l.axis === 1 ? 1 : 0) === axis : true))
    if (!own.length) continue
    let dataMin = Infinity
    let dataMax = -Infinity
    rows.forEach((row, i) => {
      if (row.axis !== axis && twoAxes) return
      for (const [, v] of samples[i]) {
        dataMin = Math.min(dataMin, v)
        dataMax = Math.max(dataMax, v)
      }
    })
    const values = own.map((l) => l.value)
    const min = Math.min(...values)
    const max = Math.max(...values)
    ranges.set(axis, { min, max, below: Number.isFinite(dataMin) && min < dataMin, above: Number.isFinite(dataMax) && max > dataMax })
    const areas = own
      .filter((l) => l.fill === 'ABOVE' || l.fill === 'BELOW')
      .map((l) => {
        const from = l.fill === 'ABOVE' ? l.value : Math.min(Number.isFinite(dataMin) ? dataMin : l.value, l.value)
        const to = l.fill === 'ABOVE' ? Math.max(Number.isFinite(dataMax) ? dataMax : l.value, l.value) : l.value
        return [{ yAxis: from, itemStyle: { color: l.color, opacity: 0.12 } }, { yAxis: to }]
      })
      .filter(([a, b]) => b.yAxis > a.yAxis)
    series.push({
      type: 'line',
      id: `limits-${axis}`,
      name: `limits-${axis}`,
      yAxisIndex: axis,
      data: [],
      silent: true,
      legendHoverLink: false,
      tooltip: { show: false },
      markLine: {
        silent: true,
        symbol: 'none',
        animation: false,
        data: own.map((l) => ({
          yAxis: l.value,
          name: l.label,
          lineStyle: { color: l.color, type: 'dashed', width: 1.5 },
          label: {
            position: 'insideEndTop',
            color: l.color,
            fontFamily: baseText.fontFamily,
            formatter: l.label || formatNumber(l.value, ctx.locale, { min: 0, max: Math.max(chart.decimals.max, 0) }),
          },
        })),
      },
      markArea: areas.length ? { silent: true, animation: false, data: areas } : undefined,
    })
  }
  return { series, ranges }
}

/** LINE, AREA, STACKED_AREA, COLUMN, STACKED_COLUMN, SCATTER, LOGICAL (also mixed per row): time axis, 1 or 2 y axes. */
export function xyOption(chart: ChartView, ctx: OptionContext): EChartsOption {
  const rows = chart.rows
  const stackCount = new Map<string, number>()
  const duration = ctx.duration
  const samples = rows.map((row) => (duration ? durationSamples(numericSamples(row)) : numericSamples(row)))
  /* R12: marks by time stamp (the sorted values of a load duration curve have made-up time stamps: no marks) */
  const marks = rows.map((row) => (duration ? new Map<number, ValueMark>() : marksByTime(row.samples)))
  const series = rows.map((row, i) => seriesFor(row, samples[i], stackCount, marks[i]))
  if (!duration) addNoteMarkers(rows, samples, series, ctx)
  if (ctx.noteClicks) {
    rows.forEach((row, i) => {
      if (series[i].type === 'line' && row.canAddNote) series[i].triggerLineEvent = true
    })
  }
  const twoAxes = rows.some((r) => r.axis === 1)
  const onlyLogical = rows.length > 0 && rows.every((r) => r.type === 'LOGICAL')
  const hasBars = rows.some((r) => r.type === 'COLUMN' || r.type === 'STACKED_COLUMN')
  const limits = limitLineSeries(chart, rows, samples, twoAxes, ctx)
  const yAxis = [0, 1].slice(0, twoAxes ? 2 : 1).map((axis) => {
    const name = axis === 0 && chart.yAxisTitle ? chart.yAxisTitle : axisUnits(rows, axis as 0 | 1)
    const fixedMin = chart.fixYAxisToZero || onlyLogical ? 0 : undefined
    const range = limits.ranges.get(axis)
    return {
      type: 'value' as const,
      name,
      nameTextStyle: { ...baseText, color: tc.muted, align: axis === 0 ? ('left' as const) : ('right' as const) },
      position: axis === 0 ? ('left' as const) : ('right' as const),
      scale: !chart.fixYAxisToZero && !hasBars,
      // limit lines outside the values widen the axis, so they stay visible
      min: fixedMin ?? (range?.below ? (v: { min: number }) => Math.min(v.min, range.min) : undefined),
      max: onlyLogical ? 1 : range?.above ? (v: { max: number }) => Math.max(v.max, range.max) : undefined,
      interval: onlyLogical ? 1 : undefined,
      splitLine: { show: axis === 0, lineStyle: { color: tc.line } },
      axisLabel: { ...baseText, color: tc.muted, formatter: valueLabelFormatter(chart, ctx) },
    }
  })
  series.push(...limits.series)
  /* expected bands (behind the values); the dashed expected line shows its band in the tooltip */
  const bandRows = new Map<number, RowView>()
  if (!duration && ctx.bands) {
    for (const row of rows) {
      const points = ctx.bands[row.key]
      if (!points?.length) continue
      const added = expectedSeries(row, points)
      series.push(...added)
      bandRows.set(series.length - 1, row)
    }
  }
  const byIndex = rows
  return {
    animation: false,
    textStyle: baseText,
    legend: legend(rows, ctx),
    grid: { left: 8, right: twoAxes ? 8 : 16, top: 56, bottom: 56 },
    xAxis: duration
      ? {
          type: 'value',
          name: chart.xAxisTitle || duration.label,
          nameLocation: 'middle',
          nameGap: 28,
          min: 0,
          axisLine: { lineStyle: { color: tc.line } },
          axisLabel: { ...baseText, color: tc.muted, hideOverlap: true, formatter: (v: number) => formatNumber(v, ctx.locale, { min: 0, max: 0 }) },
          splitLine: { show: false },
        }
      : {
          type: 'time',
          name: chart.xAxisTitle ?? undefined,
          nameLocation: 'middle',
          nameGap: 28,
          axisLine: { lineStyle: { color: tc.line } },
          axisLabel: { ...baseText, color: tc.muted, hideOverlap: true },
          splitLine: { show: false },
        },
    yAxis,
    tooltip: {
      trigger: rows.every((r) => r.type === 'SCATTER' || r.type === 'BUBBLE') ? 'item' : 'axis',
      confine: true,
      axisPointer: { type: 'line' },
      formatter: (raw: unknown) => {
        const params = (Array.isArray(raw) ? raw : [raw]) as TooltipParam[]
        if (!params.length) return ''
        const first = params[0].value as unknown[] | undefined
        const ts = Number(params[0].axisValue ?? first?.[0])
        const lines = params.map((p) => {
          const bandRow = bandRows.get(p.seriesIndex ?? -1)
          if (bandRow) return expectedLine(bandRow, p.value as unknown[] | undefined, ctx)
          const row = byIndex[p.seriesIndex ?? -1]
          const value = p.value as unknown[] | undefined
          const ts = duration ? undefined : Number(value?.[0])
          const mark = ts != null ? marks[p.seriesIndex ?? -1]?.get(ts) : undefined
          return row ? valueLine(row, value?.[1], (value?.[2] as string | null) ?? null, ctx, markerOf(p), ts, mark) : ''
        })
        const head = duration ? `${formatNumber(ts, ctx.locale, { min: 0, max: 2 })} h` : formatDateTime(ts, ctx.locale)
        return `<div style="font-weight:600;margin-bottom:4px">${escapeHtml(head)}</div>${lines.join('')}`
      },
    },
    dataZoom: [
      { type: 'inside', xAxisIndex: 0, filterMode: 'none' },
      { type: 'slider', xAxisIndex: 0, filterMode: 'none', height: 18, bottom: 6, brushSelect: false, labelFormatter: '' },
    ],
    series: series as EChartsOption['series'],
  } as EChartsOption
}

/** R12: mark of the last numeric value of a row (the value of the BAR chart). */
function lastMark(row: RowView): ValueMark | null {
  for (let i = row.samples.length - 1; i >= 0; i--) {
    const s = row.samples[i]
    if (typeof s[1] === 'number' && Number.isFinite(s[1])) return markOf(s)
  }
  return null
}

/** BAR: horizontal bars, one per row (its last value), like the Control Center. */
export function barOption(chart: ChartView, ctx: OptionContext): EChartsOption {
  const rows = chart.rows.filter((r) => lastValue(r) !== null)
  const units = [...new Set(rows.map((r) => r.unit).filter(Boolean))].join(', ')
  return {
    animation: false,
    textStyle: baseText,
    grid: { left: 8, right: 24, top: 16, bottom: 32 },
    xAxis: {
      type: 'value',
      name: chart.yAxisTitle || units,
      nameLocation: 'middle',
      nameGap: 26,
      nameTextStyle: { color: tc.muted },
      min: chart.fixYAxisToZero ? 0 : undefined,
      splitLine: { lineStyle: { color: tc.line } },
      axisLabel: { color: tc.muted, formatter: valueLabelFormatter(chart, ctx), hideOverlap: true },
    },
    yAxis: {
      type: 'category',
      inverse: true,
      data: rows.map((r) => r.name),
      axisLabel: { color: tc.ink, width: 160, overflow: 'truncate' },
      axisLine: { lineStyle: { color: tc.line } },
    },
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: (raw: unknown) => {
        const p = raw as TooltipParam
        const row = rows[p.dataIndex ?? -1]
        return row ? valueLine(row, p.value, null, ctx, markerOf(p), undefined, lastMark(row)) : ''
      },
    },
    series: [
      {
        type: 'bar',
        barMaxWidth: 32,
        data: rows.map((r) => ({
          value: lastValue(r)!,
          itemStyle: isEstimated(lastMark(r)) ? { color: r.color, opacity: 0.55, decal: ESTIMATED_DECAL } : { color: r.color },
        })),
        label: {
          show: true,
          position: 'right',
          color: tc.ink,
          formatter: (p: { dataIndex: number; value: unknown }) => formatValue(p.value as number, ctx.locale, rows[p.dataIndex].decimals),
        },
      },
    ],
  } as EChartsOption
}

/** PIE: one slice per row, its sum (quantities) or its single value / average. */
export function pieOption(chart: ChartView, ctx: OptionContext): EChartsOption {
  const rows = chart.rows
  // rows without a positive value stay in the data as '-' (not drawn) so the legend shows them
  const slices = rows.map((row) => {
    const value = rowTotal(row)
    return { row, value: value !== null && value > 0 ? value : null }
  })
  return {
    animation: false,
    textStyle: baseText,
    legend: legend(rows, ctx),
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: (raw: unknown) => {
        const p = raw as TooltipParam
        const slice = slices[p.dataIndex ?? -1]
        if (!slice || slice.value === null) return ''
        const percent = formatNumber(p.percent ?? 0, ctx.locale, { min: 1, max: 1 })
        return valueLine(slice.row, slice.value, null, ctx, markerOf(p)) + `<div style="color:${tc.muted}">${percent} %</div>`
      },
    },
    series: [
      {
        type: 'pie',
        top: 40,
        radius: ['38%', '70%'],
        avoidLabelOverlap: true,
        itemStyle: { borderColor: '#fff', borderWidth: 2 },
        label: {
          color: tc.ink,
          formatter: (p: { percent?: number; name?: string }) => `${p.name}\n${formatNumber(p.percent ?? 0, ctx.locale, { min: 0, max: 1 })} %`,
        },
        data: slices.map(({ row, value }) => ({ name: row.name, value: value ?? '-', itemStyle: { color: row.color } })),
      },
    ],
  } as EChartsOption
}

const pad2 = (n: number) => String(n).padStart(2, '0')

/** HEAT_MAP: first row with values; lines = days (or months), columns = time of day (or day of month). */
export function heatMapOption(chart: ChartView, ctx: OptionContext, from?: number | null, to?: number | null): EChartsOption {
  const row = chart.rows.find((r) => r.state === 'OK' && numericSamples(r).length > 0)
  if (!row) {
    return { animation: false, legend: legend(chart.rows, ctx), series: [] } as EChartsOption
  }
  const matrix = buildHeatMap(
    numericSamples(row).map(([t, v]) => [t, v]),
    row.stats?.sum != null,
    from,
    to,
  )
  const xLabels = matrix.columns.map((c) =>
    matrix.mode === 'intraday' ? `${pad2(Math.floor(c / 60))}:${pad2(c % 60)}` : matrix.mode === 'monthDays' ? String(c) : '',
  )
  const yLabels = matrix.lines.map((l) =>
    matrix.mode === 'intraday' ? formatDate(l, ctx.locale) : matrix.mode === 'monthDays' ? formatMonth(l, ctx.locale) : formatDateTime(l, ctx.locale),
  )
  const many = yLabels.length > 31
  return {
    animation: false,
    textStyle: baseText,
    grid: { left: 8, right: many ? 36 : 16, top: 8, bottom: 92 },
    tooltip: {
      confine: true,
      formatter: (raw: unknown) => {
        const p = raw as { value?: [number, number, number] }
        if (!p.value) return ''
        const [x, y, v] = p.value
        const head = matrix.mode === 'list' ? yLabels[y] : `${yLabels[y]} ${xLabels[x]}`
        return `<div style="font-weight:600;margin-bottom:4px">${escapeHtml(head)}</div>` + valueLine(row, v, null, ctx, '')
      },
    },
    xAxis: { type: 'category', data: xLabels, splitArea: { show: false }, axisLabel: { color: tc.muted, hideOverlap: true } },
    yAxis: { type: 'category', data: yLabels, inverse: true, axisLabel: { color: tc.muted, hideOverlap: true } },
    visualMap: {
      type: 'continuous',
      min: matrix.min ?? 0,
      max: matrix.max ?? 1,
      calculable: true,
      orient: 'horizontal',
      left: 'center',
      bottom: 0,
      itemHeight: 160,
      itemWidth: 12,
      text: [row.unit, ''],
      textStyle: { color: tc.muted },
      formatter: (v: unknown) => formatNumber(Number(v), ctx.locale, row.decimals),
      inRange: { color: colorScale(chart.colorMapping) },
    },
    dataZoom: many
      ? [
          { type: 'inside', yAxisIndex: 0 },
          { type: 'slider', yAxisIndex: 0, right: 4, width: 14, labelFormatter: '' },
        ]
      : undefined,
    series: [{ type: 'heatmap', name: row.name, data: matrix.cells, emphasis: { itemStyle: { borderColor: tc.ink, borderWidth: 1 } } }],
  } as EChartsOption
}

/**
 * Points of a bubble chart like the Control Center's: the values of the first row (x) are grouped in steps of the
 * grouping interval; per group, y is the average of the other row's samples at the same timestamps and the bubble
 * size is the number of samples. With only one row, y is that number.
 */
export function bubblePoints(xRow: RowView, yRow: RowView | null, interval: number): { x: number; y: number; count: number }[] {
  const step = interval > 0 ? interval : 1
  const yByTime = new Map(yRow ? numericSamples(yRow).map(([t, v]) => [t, v]) : [])
  const groups = new Map<number, { count: number; ySum: number; yN: number }>()
  for (const [t, v] of numericSamples(xRow)) {
    const x = Math.floor(v / step) * step
    const g = groups.get(x) ?? { count: 0, ySum: 0, yN: 0 }
    g.count++
    const y = yByTime.get(t)
    if (y !== undefined) {
      g.ySum += y
      g.yN++
    }
    groups.set(x, g)
  }
  return [...groups.entries()]
    .sort((a, b) => a[0] - b[0])
    .filter(([, g]) => !yRow || g.yN > 0)
    .map(([x, g]) => ({ x, y: yRow ? g.ySum / g.yN : g.count, count: g.count }))
}

/**
 * The x row and the y rows of a bubble chart: the row marked X (else the first row) and the rows marked Y (else all
 * other rows), like the bubble type of the Control Center.
 */
export function bubbleRoles(rows: RowView[]): { xRow: RowView | undefined; yRows: RowView[] } {
  const xRow = rows.find((r) => r.bubbleType === 'X') ?? rows[0]
  const marked = rows.filter((r) => r !== xRow && r.bubbleType === 'Y')
  return { xRow, yRows: marked.length ? marked : rows.filter((r) => r !== xRow) }
}

/** BUBBLE: x = values of the x row, one bubble series per y row. */
export function bubbleOption(chart: ChartView, ctx: OptionContext): EChartsOption {
  const { xRow, yRows } = bubbleRoles(chart.rows)
  if (!xRow) return { series: [] }
  const targets: (RowView | null)[] = yRows.length ? yRows : [null]
  const pointSets = targets.map((y) => bubblePoints(xRow, y, chart.groupingInterval))
  const maxCount = Math.max(1, ...pointSets.flat().map((p) => p.count))
  const size = (count: number) => 8 + 32 * Math.sqrt(count / maxCount)
  const yUnit = yRows.length ? axisUnits(yRows, 0) || axisUnits(yRows, 1) : ctx.labels.count
  return {
    animation: false,
    textStyle: baseText,
    legend: legend(yRows.length ? [xRow, ...yRows] : [xRow], ctx),
    grid: { left: 8, right: 24, top: 56, bottom: 40 },
    xAxis: {
      type: 'value',
      scale: true,
      name: chart.xAxisTitle || (xRow.unit ? `${xRow.name} [${xRow.unit}]` : xRow.name),
      nameLocation: 'middle',
      nameGap: 26,
      nameTextStyle: { color: tc.muted },
      axisLabel: { color: tc.muted, formatter: valueLabelFormatter(chart, ctx) },
      splitLine: { lineStyle: { color: tc.line } },
    },
    yAxis: {
      type: 'value',
      scale: !chart.fixYAxisToZero,
      min: chart.fixYAxisToZero ? 0 : undefined,
      name: chart.yAxisTitle || yUnit,
      nameTextStyle: { color: tc.muted, align: 'left' },
      axisLabel: { color: tc.muted, formatter: valueLabelFormatter(chart, ctx) },
      splitLine: { lineStyle: { color: tc.line } },
    },
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: (raw: unknown) => {
        const p = raw as TooltipParam
        const value = p.value as [number, number, number] | undefined
        if (!value) return ''
        const yRow = targets[p.seriesIndex ?? -1]
        const xText = valueLine(xRow, value[0], null, ctx, '')
        const yText = yRow
          ? valueLine(yRow, value[1], null, ctx, markerOf(p))
          : `<div>${escapeHtml(ctx.labels.count)}: <b>${value[1]}</b></div>`
        return xText + yText + `<div style="color:${tc.muted}">${escapeHtml(ctx.labels.count)}: ${value[2]}</div>`
      },
    },
    series: pointSets.map((points, i) => ({
      type: 'scatter',
      name: targets[i]?.name ?? xRow.name,
      color: (targets[i] ?? xRow).color,
      itemStyle: { opacity: 0.7 },
      symbolSize: (v: number[]) => size(v[2]),
      data: points.map((p) => [p.x, p.y, p.count]),
    })),
  } as EChartsOption
}

/**
 * REGRESSION: the measured values of the target row and the values of the model over time (the drivers have other
 * units and are listed in the regression summary below the chart). Without a valid model only the target is drawn.
 */
export function regressionOption(chart: ChartView, ctx: OptionContext): EChartsOption {
  const result = regression(chart.rows)
  const target = result.ok ? result.fit.target : (result.target ?? chart.rows[0])
  if (!target) return { series: [] }
  const rows: RowView[] = [{ ...target, axis: 0, type: 'LINE' }]
  if (result.ok) {
    rows.push({
      ...target,
      key: target.key + '#model',
      name: `${ctx.labels.model ?? 'Model'}: ${target.name}`,
      color: tc.ink,
      axis: 0,
      type: 'LINE',
      notes: [],
      canAddNote: false,
      /* the model has no estimated share of its own */
      stats: target.stats ? { ...target.stats, est: undefined } : null,
      samples: result.fit.points.map(([t, , modelled]) => [t, modelled, null]),
    })
  }
  const option = xyOption({ ...chart, rows, limitLines: [] }, { ...ctx, noteClicks: false, bands: undefined })
  const series = option.series as Record<string, unknown>[]
  if (series[1]) series[1].lineStyle = { width: 2, type: 'dashed' }
  return option
}

/** ECharts option for a chart (not for table charts). `from`/`to`: resolved time frame (heat map lines). */
export function chartOption(chart: ChartView, ctx: OptionContext, from?: number | null, to?: number | null): EChartsOption | null {
  /* item 04 C: calculated columns with "Auch im Diagramm zeigen" as extra series (line, area, column, bar) */
  const drawn = chart.formulas?.some((f) => f.formula?.showInChart) ? { ...chart, rows: drawnRows(chart) } : chart
  switch (chart.kind) {
    case 'xy':
      return xyOption(drawn, ctx)
    case 'bar':
      return barOption(drawn, ctx)
    case 'pie':
      return pieOption(chart, ctx)
    case 'heatmap':
      return heatMapOption(chart, ctx, from, to)
    case 'bubble':
      return bubbleOption(chart, ctx)
    case 'regression':
      return regressionOption(chart, ctx)
    default:
      return null
  }
}
