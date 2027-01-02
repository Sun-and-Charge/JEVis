/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import type { HttpClient } from './http'

/* Start page (design system 12, phase 7): GET /web/start — one area per module the user sees. */

export type StartAreaKey = 'alarms' | 'readings' | 'datasources' | 'actions' | 'nonconformities' | 'appointments' | 'maintenance' | 'invoices'

export interface StartLink {
  name: string
  params?: Record<string, string | number>
  query?: Record<string, string>
}

export interface StartItem {
  kind: string
  id: number
  title: string | null
  detail: string | null
  /** due date (yyyy-MM-dd) or time stamp (ISO) */
  time: string | null
  overdue: boolean
  /** data sources: overdue target objects */
  count?: number
  site: { id: number; name: string } | null
  link: StartLink
}

export interface StartArea {
  key: StartAreaKey | string
  count: number
  /** entries the area could list (data sources: sources, while count = overdue data points) */
  entries?: number
  items: StartItem[]
  link: StartLink
}

export interface StartPage {
  scope: { id: number; name: string } | null
  areas: StartArea[]
}

export function startPath(scope: number | null, lang: string, timeZone: string): string {
  const p = new URLSearchParams({ lang, timeZone })
  if (scope != null) p.set('scope', String(scope))
  return `/web/start?${p.toString()}`
}

export function loadStart(http: Pick<HttpClient, 'get'>, scope: number | null, lang: string, timeZone: string): Promise<StartPage> {
  return http.get<StartPage>(startPath(scope, lang, timeZone))
}

/** more entries than listed: "Alle anzeigen" */
export function hasMore(area: StartArea): boolean {
  return (area.entries ?? area.count) > area.items.length
}

/** route location of a start link (params and query only if present) */
export function startRoute(link: StartLink): { name: string; params?: Record<string, string>; query?: Record<string, string> } {
  const route: { name: string; params?: Record<string, string>; query?: Record<string, string> } = { name: link.name }
  if (link.params && Object.keys(link.params).length) {
    route.params = Object.fromEntries(Object.entries(link.params).map(([k, v]) => [k, String(v)]))
  }
  if (link.query && Object.keys(link.query).length) route.query = { ...link.query }
  return route
}
