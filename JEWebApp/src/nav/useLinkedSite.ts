/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { computed, watch, type Ref } from 'vue'
import { isSiteWithin, type SiteFilter } from '../modules/search'
import { useNavigationStore } from '../stores/navigation'
import { useNavPrefsStore } from '../stores/navPrefs'
import { useI18n } from 'vue-i18n'
import { effectiveSite, siteChoices } from './catalog'
import type { SiteChoiceValue } from './prefs'

/**
 * Links a module's own site choice with the site picker in the top bar (one site choice for the whole app, user
 * 2026-12-15): the module starts with the picker's site and follows it live; choosing a site (or "Alle") in the
 * module sets the picker. Local values without a picker counterpart (e.g. "ohne Standort") stay local.
 *
 * @param read     the module's current value
 * @param write    sets the module's value
 * @param toLocal  the module value for a picker choice
 * @param toChoice the picker choice for a module value, undefined if it has none
 */
export function linkSite<T>(
  read: () => T,
  write: (value: T) => void,
  toLocal: (choice: SiteChoiceValue) => T,
  toChoice: (value: T) => SiteChoiceValue | undefined,
): void {
  const nav = useNavigationStore()
  const prefs = useNavPrefsStore()
  const picked = () => effectiveSite(prefs.site, nav.data)
  /* toLocal may depend on data loaded later (e.g. the sites a page offers): watched as a whole */
  const wanted = () => toLocal(picked())
  write(wanted())
  watch(wanted, (local) => {
    if (read() !== local) write(local)
  })
  watch(read, (value) => {
    /* a value that only mirrors the picker (also when the page cannot show the picked site) is not sent back */
    if (value === wanted()) return
    const choice = toChoice(value)
    if (choice !== undefined && choice !== picked()) prefs.setSite(choice)
  })
}

/** {@link linkSite} for the site filters of the module lists ('all', 'none' or a site id). */
export function useLinkedSiteFilter(filter: { site: SiteFilter }): void {
  linkSite(
    () => filter.site,
    (v) => (filter.site = v),
    (choice) => choice,
    (v) => (v === 'none' ? undefined : v),
  )
}

/**
 * {@link linkSite} for a site ref where null means all sites (administration pages).
 *
 * @param offered the sites the page can show; a picked site outside them shows all
 */
export function useLinkedSiteRef(site: { value: number | null }, offered: () => readonly { id: number }[]): void {
  linkSite(
    () => site.value,
    (v) => (site.value = v),
    (choice) => (choice !== 'all' && offered().some((s) => s.id === choice) ? choice : null),
    (v) => (v === null ? 'all' : v),
  )
}

/** The site chosen in the top bar and whether a site lies in it (itself or below; without site only with "Alle"). */
export function useSiteScope() {
  const { locale } = useI18n()
  const nav = useNavigationStore()
  const prefs = useNavPrefsStore()
  const choice = computed<SiteChoiceValue>(() => effectiveSite(prefs.site, nav.data))
  const contains = (site: { id: number } | null | undefined): boolean =>
    choice.value === 'all' || (site != null && isSiteWithin(site.id, choice.value))
  /** name of the chosen site (null for "Alle") */
  const name = computed(() => {
    const c = choice.value
    return c === 'all' ? null : (siteChoices(nav.data, locale.value).find((s) => s.id === c)?.name ?? null)
  })
  return { choice, contains, name }
}

/**
 * Plans of the ISO modules for the chosen site: only the plans of the site (and below) are offered; a single plan is
 * selected right away, a selected plan outside the site falls back to all plans of the site.
 */
export function useSitePlans<P extends { id: number; site: { id: number } | null }>(
  plans: Ref<readonly P[]>,
  filter: { plan: number | 'all' },
) {
  const scope = useSiteScope()
  const shown = computed(() => plans.value.filter((p) => scope.contains(p.site)))
  watch(
    shown,
    (list) => {
      if (list.length === 1) filter.plan = list[0].id
      else if (filter.plan !== 'all' && !list.some((p) => p.id === filter.plan)) filter.plan = 'all'
    },
    { immediate: true },
  )
  return { scope, shown }
}
