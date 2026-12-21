/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { EChartsOption } from 'echarts'
import { escapeHtml, formatDateTime, formatNumber } from '../analysis/format'
import { expectedSeries, type BandPoint } from '../analysis/expected'
import { sampleAt } from '../analysis/notes'
import type { RowSamples } from '../api/notes'

/*
 * Small chart of a data row around a note (W4.4): the raw values from one day before to one day after the note,
 * a vertical line at the note time and a pin on the value at that time.
 */

export const DAY_MS = 86_400_000

/** Time window of the detail chart: ±1 day around the note. */
export function noteWindow(ts: number): { from: number; to: number } {
  return { from: ts - DAY_MS, to: ts + DAY_MS }
}

/** Numeric samples (text values and gaps left out), sorted by time. */
export function numericRowSamples(samples: RowSamples['samples'] | null | undefined): [number, number][] {
  const out: [number, number][] = []
  for (const s of samples ?? []) {
    if (Array.isArray(s) && typeof s[0] === 'number' && typeof s[1] === 'number' && Number.isFinite(s[1])) out.push([s[0], s[1]])
  }
  return out.sort((a, b) => a[0] - b[0])
}

/** Decimals for the axis and tooltip: up to 3, fewer for large values. */
function decimalsOf(values: readonly [number, number][]): { min: number; max: number } {
  const max = Math.max(0, ...values.map(([, v]) => Math.abs(v)))
  return { min: 0, max: max >= 1000 ? 1 : max >= 10 ? 2 : 3 }
}

const INK = '#1a2a45'
const MUTED = '#5b6576'
const LINE = '#d9dee6'
const ACCENT = '#00538a'
const SUN = '#ffde00'
const LIMIT = '#b3261e'
const FONT = 'Montserrat, Segoe UI, Arial, sans-serif'

export interface NoteChartContext {
  locale: string
  /** "Notiz" */
  noteLabel: string
  /** optional horizontal limit line (alarms: the "Soll-Wert"); the y axis is widened to show it */
  limit?: { value: number; label: string } | null
  /** optional expected band of the row (alarms of a learned pattern rule), drawn behind the values */
  band?: { points: BandPoint[]; label: string; day?: ((ms: number) => string | null) | null } | null
}

/** ECharts option of the detail chart; `samples` numeric and sorted (see {@link numericRowSamples}). */
export function noteChartOption(samples: readonly [number, number][], ts: number, name: string, unit: string | null, ctx: NoteChartContext): EChartsOption {
  const { from, to } = noteWindow(ts)
  const decimals = decimalsOf(samples)
  const suffix = unit ? ' ' + unit : ''
  const at = sampleAt(samples, ts)
  const limit = ctx.limit && Number.isFinite(ctx.limit.value) ? ctx.limit : null
  const band = ctx.band?.points.length ? ctx.band : null
  const bandSeries = band ? expectedSeries({ key: 'row', name, color: ACCENT, axis: 0 }, band.points) : []
  const bandValue = new Map(band ? band.points.map((p) => [p[0], p] as const) : [])
  const markData: Record<string, unknown>[] = [{ xAxis: ts }]
  if (limit) {
    markData.push({
      yAxis: limit.value,
      lineStyle: { color: LIMIT, type: 'dashed', width: 1.5 },
      label: { show: true, position: 'insideStartTop', formatter: limit.label, color: LIMIT, fontFamily: FONT, fontWeight: 600 },
    })
  }
  return {
    animation: false,
    textStyle: { fontFamily: FONT, color: INK },
    grid: { left: 8, right: 16, top: 28, bottom: 8, containLabel: true },
    xAxis: {
      type: 'time',
      min: from,
      max: to,
      axisLine: { lineStyle: { color: LINE } },
      axisLabel: { color: MUTED, hideOverlap: true },
      splitLine: { show: false },
    },
    yAxis: {
      type: 'value',
      scale: true,
      min: limit ? (e: { min: number }) => Math.min(e.min, limit.value) : undefined,
      max: limit ? (e: { max: number }) => Math.max(e.max, limit.value) : undefined,
      name: unit ?? '',
      nameTextStyle: { color: MUTED, align: 'left' },
      splitLine: { lineStyle: { color: LINE } },
      axisLabel: { color: MUTED, formatter: (v: number) => formatNumber(v, ctx.locale, decimals) },
    },
    tooltip: {
      trigger: 'axis',
      confine: true,
      formatter: (raw: unknown) => {
        type P = { seriesIndex?: number; value?: number[] }
        const params = (Array.isArray(raw) ? raw : [raw]) as P[]
        /* the row is series 0; the band series come after it (only the dashed expected line has a tooltip) */
        const p = params.find((x) => (x?.seriesIndex ?? 0) === 0 && x?.value) ?? params.find((x) => x?.value)
        if (!p?.value) return ''
        const t = p.value[0]
        const f = (x: number) => escapeHtml(formatNumber(x, ctx.locale, decimals))
        const e = bandValue.get(t)
        const dayText = e && band?.day ? band.day(t) : null
        const day = dayText ? `<div style="color:${MUTED}">${escapeHtml(dayText)}</div>` : ''
        const expected = e && band ? `<div style="color:${MUTED}">${escapeHtml(band.label)}: <b>${f(e[1])}</b>${escapeHtml(suffix)} (${f(e[2])} – ${f(e[3])})</div>${day}` : ''
        const value = (p.seriesIndex ?? 0) === 0 ? `<div>${escapeHtml(name)}: <b>${f(p.value[1])}</b>${escapeHtml(suffix)}</div>` : ''
        return value || expected ? `<div style="font-weight:600">${escapeHtml(formatDateTime(t, ctx.locale))}</div>${value}${expected}` : ''
      },
    },
    series: [
      {
        type: 'line',
        name,
        data: samples.map(([t, v]) => [t, v]),
        color: ACCENT,
        showSymbol: samples.length <= 60,
        symbolSize: 4,
        lineStyle: { width: 2 },
        sampling: samples.length > 2000 ? 'lttb' : undefined,
        markLine: {
          silent: true,
          symbol: 'none',
          animation: false,
          lineStyle: { color: INK, type: 'dashed', width: 1.5 },
          label: { show: true, position: 'insideEndTop', formatter: ctx.noteLabel, color: INK, fontFamily: FONT, fontWeight: 600 },
          data: markData,
        },
        markPoint: at
          ? {
              symbol: 'pin',
              symbolSize: 30,
              animation: false,
              silent: true,
              itemStyle: { color: SUN, borderColor: INK, borderWidth: 1.5 },
              label: { show: false },
              data: [{ name: 'note', coord: [ts, at[1]] }],
            }
          : undefined,
      },
      ...bandSeries,
    ],
  } as EChartsOption
}
