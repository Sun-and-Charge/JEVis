/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import type { EChartsOption } from 'echarts'
import { escapeHtml, formatDateTime, formatNumber } from '../analysis/format'
import type { MergePreview } from '../api/merges'
import { mainSource } from './merges'
import { chart as tc } from '../theme/chartColors'

/*
 * R07: chart of the preview of a merged series: one bar series per source (the value coloured by the source that
 * brought most of it), provisional values lighter, gaps empty; the tooltip names the shares.
 */

/** colours of the sources in priority order (brand-neutral, distinguishable) */
export const SOURCE_COLORS = ['#00538a', '#e8a33d', '#3a8f5c', '#9b59b6', '#c0392b', '#16a085', '#7f8c8d', '#d35400']

export function sourceColor(index: number): string {
  return SOURCE_COLORS[index % SOURCE_COLORS.length]
}

/** Points per source key: [ms, value, provisional] of the values whose main source it is. */
export function pointsBySource(preview: Pick<MergePreview, 'values'>, keys: readonly string[]): Map<string, [number, number, boolean][]> {
  const map = new Map<string, [number, number, boolean][]>(keys.map((k) => [k, []]))
  for (const v of preview.values) {
    const key = mainSource(v)
    const ms = Date.parse(v.ts)
    if (key === null || v.value === null || Number.isNaN(ms)) continue
    if (!map.has(key)) map.set(key, [])
    map.get(key)!.push([ms, v.value, v.provisional])
  }
  return map
}

export function mergePreviewOption(preview: MergePreview, labels: Readonly<Record<string, string>>, keys: readonly string[], locale: string): EChartsOption {
  const unit = preview.unit ?? ''
  const byTime = new Map(preview.values.map((v) => [Date.parse(v.ts), v]))
  const points = pointsBySource(preview, keys)
  const order = [...points.keys()]
  return {
    animation: false,
    textStyle: { fontFamily: tc.font, color: tc.ink },
    grid: { left: 8, right: 16, top: 36, bottom: 8, containLabel: true },
    legend: { type: 'scroll', top: 0, left: 0, textStyle: { color: tc.muted } },
    xAxis: { type: 'time', axisLine: { lineStyle: { color: tc.line } }, axisLabel: { color: tc.muted, hideOverlap: true }, splitLine: { show: false } },
    yAxis: {
      type: 'value',
      name: unit,
      nameTextStyle: { color: tc.muted, align: 'left' },
      splitLine: { lineStyle: { color: tc.line } },
      axisLabel: { color: tc.muted, formatter: (v: number) => formatNumber(v, locale, { min: 0, max: 2 }) },
    },
    tooltip: {
      trigger: 'axis',
      confine: true,
      formatter: (raw: unknown) => {
        const first = (Array.isArray(raw) ? raw[0] : raw) as { value?: [number, number] } | undefined
        if (!first?.value) return ''
        const v = byTime.get(first.value[0])
        if (!v || v.value === null) return ''
        const lines = [`<div style="font-weight:600">${escapeHtml(formatDateTime(first.value[0], locale))}</div>`,
          `<div><b>${escapeHtml(formatNumber(v.value, locale, { min: 0, max: 3 }))}</b> ${escapeHtml(unit)}</div>`]
        if (v.text) lines.push(`<div style="color:${tc.muted}">${escapeHtml(v.text)}</div>`)
        return lines.join('')
      },
    },
    series: order.map((key) => {
      const index = keys.indexOf(key)
      const color = sourceColor(index < 0 ? keys.length : index)
      return {
        type: 'bar',
        name: labels[key] ?? key,
        stack: 'merge',
        barMaxWidth: 18,
        itemStyle: { color },
        data: (points.get(key) ?? []).map(([ms, value, provisional]) => ({ value: [ms, value], itemStyle: provisional ? { color, opacity: 0.45 } : undefined })),
      }
    }),
  }
}
