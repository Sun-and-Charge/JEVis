/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { ModuleCounts } from '../api/navigation'

/*
 * Structure of the sidebar (design system section 4.1, the same tree as the Control Center): Start and Dashboards,
 * then the groups Auswertungen, ISO 50001, Betrieb, Zähler und Daten, Finanzen and Verwaltung. A module is shown when
 * the user may use it: readable entries, or the right to create entries in one of its folders (`access`, so "Neu" is
 * reachable in an empty module); pages without a module of their own are shown to everyone, some only with entries
 * (PAGE_COUNT). A group without visible entries is left out. Routes are unchanged; the route name of an entry is its
 * key.
 */

export type ModuleKey = Exclude<keyof ModuleCounts, 'alarmsOpen' | 'readingsReview' | 'operation'>
export type GroupId = 'iso' | 'operations' | 'assets' | 'finance' | 'analytics' | 'admin'

export type NavIconName = GroupId | 'home' | 'dashboard' | 'analysis' | 'reports' | 'collapse' | 'expand' | 'search' | 'star' | 'chevron' | 'site' | 'user'

/* pages of a group (no counted module): R11 Korrekturen, R17 Zielvergleich, R19 Gruppenvergleich and Umlagen,
 * 06 Karte, R15 Lastgang-Kennzahlen, 14 Steuerung, R07 Zusammengeführte Reihen */
export type GroupPageKey = 'operation' | 'corrections' | 'compare' | 'groupCompare' | 'allocations' | 'merges' | 'map' | 'loadFigures'

/** An entry of a group: a counted module, a page, or the analyses overview (shown with analyses or a directory). */
export type MenuItemDef = { module: ModuleKey } | { page: GroupPageKey } | { analyses: true }

export interface MenuGroupDef {
  id: GroupId
  items: readonly MenuItemDef[]
}

export const MENU_GROUPS: readonly MenuGroupDef[] = [
  { id: 'analytics', items: [{ analyses: true }, { module: 'reports' }, { page: 'compare' }, { page: 'groupCompare' }, { page: 'loadFigures' }] },
  { id: 'iso', items: [{ module: 'actionPlans' }, { module: 'nonconformities' }, { module: 'legal' }, { module: 'certificates' }] },
  { id: 'operations', items: [{ module: 'alarms' }, { page: 'operation' }, { module: 'appointments' }, { module: 'maintenance' }, { module: 'notes' }] },
  {
    id: 'assets',
    items: [{ module: 'meters' }, { module: 'readings' }, { module: 'basedata' }, { module: 'equipment' }, { page: 'map' }, { page: 'merges' }, { page: 'allocations' }, { page: 'corrections' }],
  },
  { id: 'finance', items: [{ module: 'contracts' }, { module: 'invoices' }, { module: 'costs' }] },
]

/**
 * Pages shown only with entries in the scope of the top bar: "Steuerung" needs readable control points,
 * "Lastgang-Kennzahlen" readable meters.
 */
export const PAGE_COUNT: Readonly<Partial<Record<GroupPageKey, keyof ModuleCounts>>> = {
  operation: 'operation',
  loadFigures: 'meters',
}

/** Modules the user may use without entries (create right in one of their folders; server `moduleAccess`). */
export type ModuleAccess = Partial<Record<ModuleKey, boolean>>

export interface MenuModule {
  key: ModuleKey | GroupPageKey | 'analyses'
  /** a page of the group without count (e.g. "Korrekturen") */
  page?: boolean
  /** route name */
  route: string
  /** readable entries (badge) */
  count: number
  /** open items (alarms: unconfirmed alarms of the last 7 days; readings: readings to review, E8.5); shown as a warning badge */
  open: number
}

export interface MenuGroup {
  id: GroupId
  modules: MenuModule[]
  /** sum of the open-item badges of the group (shown on the collapsed header) */
  open: number
}

export interface MenuOptions {
  /** numbers shown (the site chosen in the top bar); default `counts` */
  shown?: ModuleCounts
  /** modules usable without entries */
  access?: ModuleAccess
  /** the analyses overview is shown (readable analyses or a directory to create one in) */
  analyses?: boolean
  /** with the pages of the groups (else only counted modules, e.g. for the search) */
  withPages?: boolean
}

/* `counts` decide which modules are shown (all sites), `shown` gives the numbers (the site chosen in the top bar) */
function menuModule(key: ModuleKey, counts: ModuleCounts, shown: ModuleCounts, access: ModuleAccess): MenuModule | null {
  if (!(counts[key] > 0) && !access[key]) return null
  return { key, route: key, count: shown[key] ?? 0, open: openItems(key, shown) }
}

function groupPage(key: GroupPageKey | 'analyses'): MenuModule {
  return { key, route: key, count: 0, open: 0, page: true }
}

/** The pages of the groups with their group (search); with `counts` the counted pages without entries are left out. */
export function groupPages(counts?: ModuleCounts): { key: GroupPageKey; group: GroupId }[] {
  return MENU_GROUPS.flatMap((g) =>
    g.items
      .flatMap((item) => ('page' in item ? [item.page] : []))
      .filter((key) => {
        const counted = PAGE_COUNT[key]
        return !counts || !counted || counts[counted] > 0
      })
      .map((key) => ({ key, group: g.id })),
  )
}

/** Open items of a module (warning badge): unconfirmed alarms, readings to review. */
function openItems(key: ModuleKey, counts: ModuleCounts): number {
  if (key === 'alarms') return counts.alarmsOpen
  if (key === 'readings') return counts.readingsReview
  return 0
}

/** Visible groups with their visible entries in menu order (empty groups left out). */
export function menuGroups(counts: ModuleCounts, options: MenuOptions = {}): MenuGroup[] {
  const shown = options.shown ?? counts
  const access = options.access ?? {}
  const groups: MenuGroup[] = []
  for (const def of MENU_GROUPS) {
    const modules: MenuModule[] = []
    for (const item of def.items) {
      if ('module' in item) {
        const m = menuModule(item.module, counts, shown, access)
        if (m) modules.push(m)
      } else if ('page' in item) {
        if (!options.withPages) continue
        const counted = PAGE_COUNT[item.page]
        if (counted && !(shown[counted] > 0)) continue
        modules.push(groupPage(item.page))
      } else if (options.withPages && options.analyses) {
        modules.push(groupPage('analyses'))
      }
    }
    if (modules.length) groups.push({ id: def.id, modules, open: modules.reduce((n, m) => n + m.open, 0) })
  }
  return groups
}

/** All visible modules in menu order (for the search). */
export function visibleModules(counts: ModuleCounts, access: ModuleAccess = {}): MenuModule[] {
  return menuGroups(counts, { access }).flatMap((g) => g.modules)
}

/*
 * E10.1 "Verwaltung": administration pages, shown below the module groups for Sys Admins and site managers (GET
 * /web/admin/scope). "API-Schlüssel" only for Sys Admins. E10.2 "Objekte" (object tree) for the same users
 * (`admin.objects` = Sys Admin or `canManage` on a site), E10.4 "Datenquellen" and "CSV-Import" likewise, E10.5
 * "Dienste" too. The route name of a page is its key.
 */
export type AdminPageKey =
  | 'adminUsers'
  | 'adminGroups'
  | 'adminSharing'
  | 'adminRights'
  | 'adminObjects'
  | 'adminDataSources'
  | 'adminImport'
  | 'adminServices'
  | 'adminCo2'
  | 'adminExport'
  | 'adminApiKeys'
/* R17: "CO₂-Faktoren" (factor table, CO₂ rows, "Zählt zur Summe") for the same users */
/* tender point 15: "Rechteübersicht" (accounts × areas of a site) next to "Wer darf was?" */
/* tender point 16: "Export" (exports, handover package, scheduled exports; "Organisation löschen" for Sys Admins) for
 * every user who reads a site: the server only exports what the user may read */
/* design system 4.1: content pages first (Objekte … Export), then users and rights, API keys last */
export const ADMIN_PAGES: readonly AdminPageKey[] = ['adminObjects', 'adminDataSources', 'adminImport', 'adminServices', 'adminCo2', 'adminExport', 'adminUsers', 'adminGroups', 'adminSharing', 'adminRights', 'adminApiKeys']

/* finer site roles: the pages of "Konfiguration" (edit) users without administration */
export const CONFIG_PAGES: readonly AdminPageKey[] = ['adminObjects', 'adminDataSources', 'adminImport']

/**
 * The administration pages the user gets: none without administration (except the {@link CONFIG_PAGES} for
 * "Konfiguration" users and "Export" for users who read a site, `exports`), API keys only for Sys Admins.
 */
export function adminPages(visible: boolean, sysAdmin: boolean, configures = false, exports = false): AdminPageKey[] {
  if (!visible) return ADMIN_PAGES.filter((p) => (configures && CONFIG_PAGES.includes(p)) || (exports && p === 'adminExport'))
  return ADMIN_PAGES.filter((p) => p !== 'adminApiKeys' || sysAdmin)
}

/** Group containing the module of a route, or null. */
export function groupOfRoute(routeName: unknown): GroupId | null {
  if (typeof routeName !== 'string') return null
  if ((ADMIN_PAGES as readonly string[]).includes(routeName)) return 'admin'
  if (routeName === 'analyses' || routeName === 'analysis') return 'analytics'
  const page = groupPages().find((p) => p.key === routeName)
  if (page) return page.group
  return MENU_GROUPS.find((g) => g.items.some((item) => 'module' in item && item.module === routeName))?.id ?? null
}

/**
 * Remembered open state of the groups after navigating to a route: the group of the route opens (and stays open
 * until the user closes it). Returns the same object when nothing changes.
 */
export function openGroupOfRoute(state: Readonly<Record<string, boolean>>, routeName: unknown): Readonly<Record<string, boolean>> {
  const id = groupOfRoute(routeName)
  return id && state[id] !== true ? { ...state, [id]: true } : state
}

/*
 * Finer site roles: overdue readouts of the data sources. Users with administration see the badge at "Verwaltung →
 * Datenquellen"; users who see the readouts only through their areas ("Daten"/"Konfiguration" edit, navigation
 * `admin.readouts`) get an own entry to the data sources page (read-only) with the badge.
 */
export interface ReadoutsEntry {
  /** route name of the data sources page */
  route: 'adminDataSources'
  /** overdue target objects (badge, blinks when > 0) */
  open: number
  /** an own sidebar entry (no "Verwaltung" group), else the badge goes to "Verwaltung → Datenquellen" */
  standalone: boolean
}

export function readoutsEntry(seesReadouts: boolean, adminVisible: boolean, open: number): ReadoutsEntry | null {
  if (!seesReadouts) return null
  return { route: 'adminDataSources', open: open > 0 ? open : 0, standalone: !adminVisible }
}
