/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */

/** Answer of GET /web/navigation. */
export interface NavItem {
  id: number
  name: string
  /** localized names by language code */
  names: Record<string, string>
}

export interface NavSite extends NavItem {
  className: 'Organization' | 'Building' | string
  parentId: number | null
  analyses: NavItem[]
  dashboards: NavItem[]
}

export interface Navigation {
  user: { id: number; name: string; sysAdmin: boolean }
  sites: NavSite[]
  other: { analyses: NavItem[]; dashboards: NavItem[] }
  /** the user's start dashboard (if readable), opened after login */
  startDashboard?: number | null
  /** number of readable appointments / maintenance entries (W4.1), plans (W4.2) and register objects (W4.3), notes (W4.4), alarms (W4.5), reports (W4.6), contracts and invoices (W4.7), cost calculations (W4.8); missing on older servers */
  modules?: NavModuleCounts | null
  /** design system 4.1: modules the user may use without entries (create right in one of their folders) */
  moduleAccess?: Record<string, boolean> | null
  /** the counts per site id ("none": entries without site), for the site chosen in the top bar (2026-12-15) */
  modulesBySite?: Record<string, NavModuleCounts> | null
  /** what the user may administer; the web app takes the "Verwaltung" group from /web/admin/scope */
  admin?: NavAdmin | null
}

/** The counts of the answer: the modules plus the readouts of the data sources (finer site roles, not a module). */
export type NavModuleCounts = Partial<ModuleCounts> & {
  /** checked target objects of the readable data sources */
  readouts?: number
  /** overdue target objects (badge) */
  readoutsOpen?: number
}

export interface NavAdmin {
  users?: boolean
  objects?: boolean
  datasources?: boolean
  import?: boolean
  services?: boolean
  /** finer site roles: the user sees the readouts of data sources (Sys Admin, site manager, "Daten"/"Konfiguration" edit) */
  readouts?: boolean
}

/** Readouts of the data sources (finer site roles): checked target objects and the overdue ones. */
export interface ReadoutCounts {
  total: number
  open: number
}

/**
 * The readout counts (`readouts`/`readoutsOpen` of `modules`, or added up from `modulesBySite` for the sites for
 * which `within` is true, like the other counts of the site picker).
 */
export function readoutCounts(nav: Pick<Navigation, 'modules' | 'modulesBySite'> | null, within?: (siteId: number) => boolean): ReadoutCounts {
  const n = (v: unknown) => (typeof v === 'number' && v > 0 ? v : 0)
  const bySite = nav?.modulesBySite
  if (!within || !bySite) {
    const m = nav?.modules
    return { total: n(m?.readouts), open: n(m?.readoutsOpen) }
  }
  const sum = { total: 0, open: 0 }
  for (const [key, counts] of Object.entries(bySite)) {
    const id = Number(key)
    if (!Number.isInteger(id) || !within(id)) continue
    sum.total += n(counts?.readouts)
    sum.open += n(counts?.readoutsOpen)
  }
  return sum
}

/**
 * Finer site roles (user 2026-12-17): users with "Konfiguration" (edit) but no administration get "Objekte",
 * "Datenquellen" and "CSV-Import" (`admin.objects` of the navigation; every action there follows their rights).
 */
export function configures(nav: Pick<Navigation, 'admin'> | null): boolean {
  return nav?.admin?.objects === true
}

/** The user sees the readouts (`admin.readouts` of the navigation). */
export function seesReadouts(nav: Pick<Navigation, 'admin'> | null): boolean {
  return nav?.admin?.readouts === true
}

export interface ModuleCounts {
  appointments: number
  maintenance: number
  actionPlans: number
  nonconformities: number
  legal: number
  /** readable meters, base data objects and equipment (W4.3) */
  meters: number
  basedata: number
  equipment: number
  /** readable "Data Notes" objects (W4.4) */
  notes: number
  /** readable, enabled "Alarm Configuration" objects (W4.5) */
  alarms: number
  /** unconfirmed alarms logged in the last 7 days (menu badge, not a module of its own) */
  alarmsOpen: number
  /** readable reports, not in the recycle bin (W4.6) */
  reports: number
  /** readable contract objects plus accounting configurations, and readable energy invoices (W4.7) */
  contracts: number
  invoices: number
  /** readable accounting configurations plus result calculation templates (W4.8) */
  costs: number
  /** BA-07: readable energy certificates */
  certificates: number
  /** E8.1 meter reading: meters the user may read in; servers without the count use the readable meters */
  readings: number
  /** E8.5: contradictory readings to review (menu badge of "Ablesung", not a module of its own) */
  readingsReview: number
  /** tender point 14: readable control points ("Steuerungen"); the page "Steuerung" is hidden when 0 */
  operation: number
}

/** Module counts with missing values as 0 (the menu shows only modules with entries). */
export function moduleCounts(nav: Pick<Navigation, 'modules'> | null): ModuleCounts {
  const n = (v: unknown) => (typeof v === 'number' && v > 0 ? v : 0)
  const m = nav?.modules
  return {
    appointments: n(m?.appointments),
    maintenance: n(m?.maintenance),
    actionPlans: n(m?.actionPlans),
    nonconformities: n(m?.nonconformities),
    legal: n(m?.legal),
    meters: n(m?.meters),
    basedata: n(m?.basedata),
    equipment: n(m?.equipment),
    notes: n(m?.notes),
    alarms: n(m?.alarms),
    alarmsOpen: n(m?.alarmsOpen),
    reports: n(m?.reports),
    contracts: n(m?.contracts),
    invoices: n(m?.invoices),
    costs: n(m?.costs),
    certificates: n(m?.certificates),
    readings: n(m?.readings) || n(m?.meters),
    readingsReview: n(m?.readingsReview),
    operation: n(m?.operation),
  }
}

/**
 * The counts of the sites for which `within` is true (the site chosen in the top bar and below), added up from
 * `modulesBySite`; the counts of all sites without that list (older server).
 */
export function siteModuleCounts(nav: Pick<Navigation, 'modules' | 'modulesBySite'> | null, within: (siteId: number) => boolean): ModuleCounts {
  const bySite = nav?.modulesBySite
  if (!bySite) return moduleCounts(nav)
  const sum: Record<string, number> = {}
  for (const [key, counts] of Object.entries(bySite)) {
    const id = Number(key)
    if (!Number.isInteger(id) || !within(id)) continue
    for (const [k, v] of Object.entries(counts ?? {})) if (typeof v === 'number' && v > 0) sum[k] = (sum[k] ?? 0) + v
  }
  return moduleCounts({ modules: sum as Partial<ModuleCounts> })
}

/** Counts that are badges of another module, not modules of their own. */
export const BADGE_COUNTS = ['alarmsOpen', 'readingsReview'] as const

/** True if the menu shows at least one module. */
export function hasModules(counts: ModuleCounts): boolean {
  return Object.entries(counts).some(([key, n]) => !(BADGE_COUNTS as readonly string[]).includes(key) && n > 0)
}

export interface SiteNode {
  site: NavSite
  children: SiteNode[]
}

export function localName(item: NavItem, locale: string): string {
  return item.names?.[locale] || item.name
}

/** Nests the flat site list by parentId (sites whose parent is not in the list become roots). */
export function buildSiteTree(sites: NavSite[]): SiteNode[] {
  const nodes = new Map<number, SiteNode>()
  for (const site of sites) nodes.set(site.id, { site, children: [] })
  const roots: SiteNode[] = []
  for (const node of nodes.values()) {
    const parent = node.site.parentId != null ? nodes.get(node.site.parentId) : undefined
    if (parent && parent !== node) parent.children.push(node)
    else roots.push(node)
  }
  return roots
}

/** Total number of analyses and dashboards of a site including its sub-sites. */
export function itemCount(node: SiteNode): number {
  return node.site.analyses.length + node.site.dashboards.length + node.children.reduce((sum, child) => sum + itemCount(child), 0)
}

/** Id of the start dashboard to open instead of the home page, or null (only right after login / reload on home). */
export function startDashboardFor(nav: Pick<Navigation, 'startDashboard'> | null, routeName: unknown): number | null {
  const id = nav?.startDashboard
  return routeName === 'home' && typeof id === 'number' && id > 0 ? id : null
}

/** Modules usable without entries (navigation `moduleAccess`; only `true` values count). */
export function moduleAccess(nav: Pick<Navigation, 'moduleAccess'> | null): Partial<Record<keyof ModuleCounts, boolean>> {
  const out: Partial<Record<keyof ModuleCounts, boolean>> = {}
  for (const [key, value] of Object.entries(nav?.moduleAccess ?? {})) if (value === true) out[key as keyof ModuleCounts] = true
  return out
}
