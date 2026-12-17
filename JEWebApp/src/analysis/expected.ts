/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { ExpectedBand } from '../api/analysis'
import type { ChartView, RowView, XyType } from './model'

/*
 * Expected band ("Erwartungsbereich", docs/WEB-API.md "Anomaly detection"): a view option per row of a saved analysis
 * (not stored). The learned expected value is drawn as a dashed line and lower / upper as a light band in the row's
 * colour behind the values: a transparent series with the lower values and, stacked on it, the width of the band as an
 * area (ECharts fills a stacked area down to the series below it).
 */

/** [epoch milliseconds, expected, lower, upper, shown value?], all finite; the value is left out when unknown */
export type BandPoint = [number, number, number, number] | [number, number, number, number, number]

/** Colour of the markers on values outside the band. */
export const OUTSIDE_COLOR = '#d32f2f'

/** State of the band of one row in the view. */
export type ExpectedBandState = { state: 'loading' } | { state: 'error' } | { state: 'ready'; band: ExpectedBand }

/** Row types the band is offered for (stacked rows are drawn on other rows, logical rows are 0/1). */
export const BAND_ROW_TYPES: readonly XyType[] = ['LINE', 'AREA', 'COLUMN', 'SCATTER']

/** Whether a chart offers the band at all: numeric charts with a time axis (not tables, pies, …, not sorted values). */
export const chartOffersBand = (chart: Pick<ChartView, 'kind'>, sorted: boolean) => chart.kind === 'xy' && !sorted

/** Whether a row of such a chart can show the band. */
/** calculated columns (04 C) have no object of their own, so no expected band */
export const rowOffersBand = (row: Pick<RowView, 'type' | 'state' | 'readable' | 'formula'>) =>
  row.readable && row.state === 'OK' && !row.formula && BAND_ROW_TYPES.includes(row.type)

const finite = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v)

/** The drawable points of a band answer (gaps left out, lower ≤ upper). */
export function bandPoints(band: ExpectedBand | null | undefined): BandPoint[] {
  const out: BandPoint[] = []
  for (const p of band?.points ?? []) {
    if (!Array.isArray(p)) continue
    const [t, expected, lower, upper, value] = p
    if (!finite(t) || !finite(expected) || !finite(lower) || !finite(upper)) continue
    const band: BandPoint = [t, expected, Math.min(lower, upper), Math.max(lower, upper)]
    out.push(finite(value) ? [...band, value] : band)
  }
  return out
}

/** Hint under the chart: still learning / no band, or the band could not be loaded; null while loading or when drawn. */
export function bandHint(s: ExpectedBandState | undefined): 'learning' | 'error' | null {
  if (!s || s.state === 'loading') return null
  if (s.state === 'error') return 'error'
  const status = s.band.status
  if (status === 'ERROR' || status === 'NO_PERMISSION') return 'error'
  if (s.band.learning || !bandPoints(s.band).length) return 'learning'
  return null
}

/** The drawn points per row key (only rows whose band is loaded and has points). */
export function bandsByRow(bands: Record<string, ExpectedBandState>): Record<string, BandPoint[]> {
  const out: Record<string, BandPoint[]> = {}
  for (const [key, s] of Object.entries(bands)) {
    if (s.state !== 'ready') continue
    const points = bandPoints(s.band)
    if (points.length) out[key] = points
  }
  return out
}

/** The shown values above or below the band: [epoch milliseconds, value]. */
export function outsidePoints(points: BandPoint[]): [number, number][] {
  const out: [number, number][] = []
  for (const p of points) {
    const value = p[4]
    if (value !== undefined && (value > p[3] || value < p[2])) out.push([p[0], value])
  }
  return out
}

/**
 * The series of a row's band (behind the values: lower z). They carry the row's name, so hiding the row in the
 * legend hides its band too. Values outside the band get a red marker (above the values, only if there are any). The
 * last one (dashed expected line) has the band in its values for the tooltip.
 */
export function expectedSeries(row: Pick<RowView, 'key' | 'name' | 'color' | 'axis'>, points: BandPoint[]): Record<string, unknown>[] {
  const stack = `expected-${row.key}`
  const common = {
    type: 'line',
    name: row.name,
    yAxisIndex: row.axis,
    color: row.color,
    showSymbol: false,
    symbol: 'none',
    silent: true,
    legendHoverLink: false,
    z: 1,
    animation: false,
  }
  const outside = outsidePoints(points)
  const markers = outside.length
    ? [
        {
          ...common,
          id: `${stack}-outside`,
          type: 'scatter',
          data: outside,
          symbol: 'circle',
          symbolSize: 6,
          itemStyle: { color: OUTSIDE_COLOR, borderColor: '#ffffff', borderWidth: 1 },
          z: 4,
          tooltip: { show: false },
        },
      ]
    : []
  return [
    {
      ...common,
      id: `${stack}-lower`,
      stack,
      data: points.map(([t, , lower]) => [t, lower]),
      lineStyle: { opacity: 0 },
      tooltip: { show: false },
    },
    {
      ...common,
      id: `${stack}-range`,
      stack,
      data: points.map(([t, , lower, upper]) => [t, upper - lower]),
      lineStyle: { opacity: 0 },
      areaStyle: { color: row.color, opacity: 0.14 },
      tooltip: { show: false },
    },
    ...markers,
    {
      ...common,
      id: `${stack}-value`,
      data: points.map(([t, expected, lower, upper]) => [t, expected, lower, upper]),
      lineStyle: { color: row.color, width: 1.5, type: 'dashed', opacity: 0.85 },
    },
  ]
}
