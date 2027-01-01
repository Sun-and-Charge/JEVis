/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import type { Navigation } from '../api/navigation'
import { PATH_SEPARATOR, siteChoices, type SiteChoice } from '../nav/catalog'

/** A group of a single-site list (meter directory, base data folder, …) with the site it belongs to. */
export interface SiteGroup {
  site: { id: number; name: string; names?: Record<string, string> } | null
}

/**
 * The sites of the given groups as choices of the site select (design system 5): in the order and nesting of the
 * navigation, sites the navigation does not know at the end; indented only below other offered sites.
 */
export function groupSites(groups: readonly SiteGroup[], nav: Pick<Navigation, 'sites'> | null, locale: string): SiteChoice[] {
  const names = new Map<number, string>()
  for (const g of groups) if (g.site && !names.has(g.site.id)) names.set(g.site.id, g.site.names?.[locale] ?? g.site.name)
  const known = siteChoices(nav, locale).filter((s) => names.has(s.id))
  const extra = [...names].filter(([id]) => !known.some((s) => s.id === id)).map(([id, name]) => ({ id, name, path: name, depth: 0 }))
  const list = [...known, ...extra]
  return list.map((s) => ({ ...s, depth: list.filter((o) => s.path.startsWith(o.path + PATH_SEPARATOR)).length }))
}

/** The groups of a single-site list for the chosen site; groups without a site belong to none and are always shown. */
export function groupsOfSite<G extends SiteGroup>(groups: readonly G[], site: number | null): G[] {
  return groups.filter((g) => !g.site || g.site.id === site)
}
