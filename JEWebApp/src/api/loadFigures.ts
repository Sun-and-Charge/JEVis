/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/*
 * R15 "Lastgang-Kennzahlen" (docs/LOAD-PROFILE-FIGURES.md): electricity meters with a load profile and the monthly
 * figures of one year (active and reactive energy HT/NT, peaks with their time, cos φ, full-load hours, reactive excess).
 */

export interface LoadFigureRow {
  id: number
  name: string
  unit: string | null
  /** ISO 8601 period of the row (e.g. "PT15M"); only for the active row */
  period?: string | null
}

export interface LoadFigureMeter {
  id: number
  name: string
  site: { id: number; name: string } | null
  marketLocation: string | null
  balancingMethod: string | null
  active: LoadFigureRow
  reactive: LoadFigureRow | null
}

export interface LoadPeak {
  value: number
  /** start of the interval, ISO 8601 with offset */
  at: string
}

export interface LoadFigures {
  /** 1–12; 0 or missing for the year row */
  month?: number
  from?: string
  to?: string
  running?: boolean
  active: number | null
  activeHT: number | null
  activeNT: number | null
  reactive: number | null
  reactiveHT: number | null
  reactiveNT: number | null
  peak: LoadPeak | null
  peakHT: LoadPeak | null
  peakNT: LoadPeak | null
  peakHLZF: LoadPeak | null
  cosPhi: number | null
  fullLoadHours: number | null
  freeShare?: number | null
  reactiveFree: number | null
  reactiveExcess: number | null
  price?: number | null
  reactiveCost: number | null
  intervals: number
  expectedIntervals: number
}

export interface LoadFigureSettings {
  source: 'configuration' | 'default' | string
  configuration: { id: number; name: string } | null
  htTimes: string | null
  hlzf: string | null
  freeShare: number | null
  price: number | null
  priceUnit: string | null
  /** currency of the cost columns (the price may be in ct/kvarh, the cost is in €) */
  costUnit?: string | null
}

export interface LoadFigureWarning {
  type: string
  text: string
}

/** Answer of GET /web/load-figures/meters/{id}. */
export interface LoadFigureYear {
  meter: LoadFigureMeter
  year: number
  zone: string
  units: { energy: string | null; power: string | null; reactiveEnergy: string | null; reactivePower: string | null }
  settings: LoadFigureSettings
  months: LoadFigures[]
  total: LoadFigures
  warnings: LoadFigureWarning[]
}

type GetClient = Pick<HttpClient, 'get'>

export function loadFigureMetersPath(site: number | 'all' | null | undefined): string {
  return typeof site === 'number' ? `/web/load-figures/meters?site=${site}` : '/web/load-figures/meters'
}

export function loadFigureYearPath(id: number, year: number, lang: string): string {
  return `/web/load-figures/meters/${id}?${new URLSearchParams({ year: String(year), lang }).toString()}`
}

export function loadFigureMeters(http: GetClient, site: number | 'all' | null | undefined): Promise<LoadFigureMeter[]> {
  return http.get<LoadFigureMeter[]>(loadFigureMetersPath(site))
}

export function loadFigureYear(http: GetClient, id: number, year: number, lang: string): Promise<LoadFigureYear> {
  return http.get<LoadFigureYear>(loadFigureYearPath(id, year, lang))
}
