/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import type { ModuleCounts } from '../api/navigation'

/*
 * Structure of the sidebar: Start, Dashboards, Analysen, four collapsible module groups and Berichte. A module is
 * shown when the navigation counts readable entries for it (as before); a group without visible modules is left out.
 * The route name of a module is its key.
 */

export type ModuleKey = Exclude<keyof ModuleCounts, 'alarmsOpen' | 'readingsReview' | 'operation'>
export type GroupId = 'iso' | 'operations' | 'assets' | 'finance' | 'analytics' | 'admin'

export type NavIconName = GroupId | 'home' | 'dashboard' | 'analysis' | 'reports' | 'collapse' | 'expand' | 'search' | 'star' | 'chevron' | 'site' | 'user'

export interface MenuGroupDef {
  id: GroupId
  modules: readonly ModuleKey[]
}

export const MENU_GROUPS: readonly MenuGroupDef[] = [
  { id: 'iso', modules: ['actionPlans', 'nonconformities', 'legal'] },
  { id: 'operations', modules: ['readings', 'appointments', 'maintenance', 'alarms', 'notes'] },
  { id: 'assets', modules: ['meters', 'basedata', 'equipment', 'certificates'] },
  { id: 'finance', modules: ['contracts', 'invoices', 'costs'] },
  /* R17: "Analysen und Kennzahlen" has only pages (no counted modules) */
  { id: 'analytics', modules: [] },
]

/*
 * R11: pages of a group shown to everyone (not counted modules): "Betrieb → Korrekturen"; R17: "Analysen und
 * Kennzahlen → Zielvergleich". The route name is the key.
 */
export type GroupPageKey = 'operation' | 'corrections' | 'compare' | 'groupCompare' | 'allocations' | 'merges' | 'map' | 'loadFigures'
/* tender point 06: "Anlagen → Karte"; R15: "Anlagen → Lastgang-Kennzahlen"; R19: "Gruppenvergleich" and "Umlagen" */
export const GROUP_PAGES: Readonly<Partial<Record<GroupId, readonly GroupPageKey[]>>> = {
  assets: ['loadFigures', 'map'],
  /* tender point 14: "Steuerung" (control points) placed after "Alarme" (PAGE_AFTER), only with control points (PAGE_COUNT) */
  operations: ['operation', 'corrections'],
  /* R07: "Zusammengeführte Reihen" (merged series of a meter) */
  analytics: ['compare', 'groupCompare', 'allocations', 'merges'],
}

/*
 * R15: a page that belongs to a module: shown only when the module is shown (readable meters) and placed right after
 * it ("Messstellen → Lastgang-Kennzahlen").
 */
export const PAGE_OF_MODULE: Readonly<Partial<Record<GroupPageKey, ModuleKey>>> = {
  loadFigures: 'meters',
}

/*
 * Tender point 14: a page placed after a module of its group ("Steuerung" after "Alarme") without depending on it:
 * when the module is hidden, the page goes before the next visible module of the group (else to the end).
 */
export const PAGE_AFTER: Readonly<Partial<Record<GroupPageKey, ModuleKey>>> = {
  operation: 'alarms',
}

/*
 * Tender point 14: a page shown only when the navigation counts entries for it in the scope of the top bar (the site
 * chosen there, else all sites): "Steuerung" needs readable control points.
 */
export const PAGE_COUNT: Readonly<Partial<Record<GroupPageKey, keyof ModuleCounts>>> = {
  operation: 'operation',
}

/** Modules outside the groups (own sidebar entry). */
export const SINGLE_MODULES: readonly ModuleKey[] = ['reports']

export interface MenuModule {
  key: ModuleKey | GroupPageKey
  /** R11: a page of the group without count (e.g. "Korrekturen") */
  page?: boolean
  /** route name */
  route: string
  /** readable entries (badge, as before) */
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

/* `counts` decide which modules are shown (all sites), `shown` gives the numbers (the site chosen in the top bar) */
function menuModule(key: ModuleKey, counts: ModuleCounts, shown: ModuleCounts = counts): MenuModule | null {
  if (!(counts[key] > 0)) return null
  return { key, route: key, count: shown[key], open: openItems(key, shown) }
}

function groupPage(key: GroupPageKey): MenuModule {
  return { key, route: key, count: 0, open: 0, page: true }
}

/** The pages of the groups with their group (search); with `counts` the counted pages without entries are left out. */
export function groupPages(counts?: ModuleCounts): { key: GroupPageKey; group: GroupId }[] {
  return MENU_GROUPS.flatMap((g) =>
    (GROUP_PAGES[g.id] ?? [])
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

/** Visible groups with their visible modules (empty groups left out); `withPages` adds the pages of the groups (R11). */
export function menuGroups(counts: ModuleCounts, withPages = false, shown: ModuleCounts = counts): MenuGroup[] {
  const groups: MenuGroup[] = []
  for (const def of MENU_GROUPS) {
    const modules = def.modules.map((key) => menuModule(key, counts, shown)).filter((m): m is MenuModule => m !== null)
    if (withPages) {
      for (const key of GROUP_PAGES[def.id] ?? []) {
        const owner = PAGE_OF_MODULE[key]
        const after = PAGE_AFTER[key]
        const counted = PAGE_COUNT[key]
        if (counted && !(shown[counted] > 0)) continue
        if (after) {
          const order = def.modules.indexOf(after)
          const at = modules.findIndex((m) => !m.page && def.modules.indexOf(m.key as ModuleKey) > order)
          if (at >= 0) modules.splice(at, 0, groupPage(key))
          else modules.push(groupPage(key))
          continue
        }
        if (!owner) {
          modules.push(groupPage(key))
          continue
        }
        const at = modules.findIndex((m) => m.key === owner)
        if (at >= 0) modules.splice(at + 1, 0, groupPage(key))
      }
    }
    if (modules.length) groups.push({ id: def.id, modules, open: modules.reduce((n, m) => n + m.open, 0) })
  }
  return groups
}

/** Visible modules outside the groups (Berichte). */
export function singleModules(counts: ModuleCounts, shown: ModuleCounts = counts): MenuModule[] {
  return SINGLE_MODULES.map((key) => menuModule(key, counts, shown)).filter((m): m is MenuModule => m !== null)
}

/** All visible modules in menu order (for the search). */
export function visibleModules(counts: ModuleCounts): MenuModule[] {
  return [...menuGroups(counts).flatMap((g) => g.modules), ...singleModules(counts)]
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
export const ADMIN_PAGES: readonly AdminPageKey[] = ['adminUsers', 'adminGroups', 'adminSharing', 'adminRights', 'adminObjects', 'adminDataSources', 'adminImport', 'adminServices', 'adminCo2', 'adminExport', 'adminApiKeys']

/* finer site roles: the pages of "Konfiguration" (edit) users without administration */
export const CONFIG_PAGES: readonly AdminPageKey[] = ['adminObjects', 'adminDataSources', 'adminImport']

/**
 * The administration pages the user gets: none without administration (except the {@link CONFIG_PAGES} for
 * "Konfiguration" users and "Export" for users who read a site, `exports`), API keys only for Sys Admins.
 */
export function adminPages(visible: boolean, sysAdmin: boolean, configures = false, exports = false): AdminPageKey[] {
  if (!visible) {
    const pages: AdminPageKey[] = configures ? [...CONFIG_PAGES] : []
    if (exports) pages.push('adminExport')
    return pages
  }
  return ADMIN_PAGES.filter((p) => p !== 'adminApiKeys' || sysAdmin)
}

/** Group containing the module of a route, or null. */
export function groupOfRoute(routeName: unknown): GroupId | null {
  if (typeof routeName !== 'string') return null
  if ((ADMIN_PAGES as readonly string[]).includes(routeName)) return 'admin'
  const page = groupPages().find((p) => p.key === routeName)
  if (page) return page.group
  return MENU_GROUPS.find((g) => (g.modules as readonly string[]).includes(routeName))?.id ?? null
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
