/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2027 Sun and Charge Germany GmbH */
import { computed, ref, watch, type Ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useNavigationStore } from '../stores/navigation'
import { useNavPrefsStore } from '../stores/navPrefs'
import { effectiveSite, siteChoices, type SiteChoice } from './catalog'
import type { SiteChoiceValue } from './prefs'
import { isSiteWithin } from '../modules/search'

/**
 * The site of a single-site page for a picker choice (design system 5): the picked site if the page offers it, else
 * a site the page offers below the picked one (an organisation without own entries), else the last single site used,
 * else the first offered site; null only when the page offers no site at all.
 *
 * @param within containment test (site, ancestor); default: the navigation's site tree
 */
export function singleSiteFor(
  choice: SiteChoiceValue,
  lastSite: number | null,
  offered: readonly { id: number }[],
  current: number | null = null,
  within: (site: number, ancestor: number) => boolean = isSiteWithin,
): number | null {
  const has = (id: number | null) => id != null && offered.some((s) => s.id === id)
  if (choice !== 'all' && has(choice)) return choice
  if (choice !== 'all') {
    if (current != null && has(current) && within(current, choice)) return current
    const below = offered.find((s) => within(s.id, choice))
    if (below) return below.id
  }
  if (choice === 'all' && has(current)) return current
  if (has(lastSite)) return lastSite
  return offered[0]?.id ?? null
}

/**
 * Site of a single-site page (Umlagen, Messstellen, Freigaben, …): never empty, linked two-way with the top bar
 * picker. Choosing a site here sets the picker; a picked site the page offers is taken over; "Alle Standorte" in the
 * picker keeps the page's site. A site taken automatically (fallback) does not change the picker.
 *
 * @param offered the sites the page can show (default: all sites of the navigation)
 */
export function useSingleSite(offered?: () => readonly SiteChoice[]): { site: Ref<number | null>; options: Ref<readonly SiteChoice[]> } {
  const nav = useNavigationStore()
  const prefs = useNavPrefsStore()
  const { locale } = useI18n()
  const options = computed<readonly SiteChoice[]>(() => (offered ? offered() : siteChoices(nav.data, locale.value)))
  const picked = () => effectiveSite(prefs.site, nav.data)
  const site = ref<number | null>(singleSiteFor(picked(), prefs.lastSite, options.value))
  /* the value last set by this composable itself: only other values (the user's choice) go to the picker */
  let automatic: number | null = site.value
  watch([picked, options], () => {
    const next = singleSiteFor(picked(), prefs.lastSite, options.value, site.value)
    if (next !== site.value) {
      automatic = next
      site.value = next
    }
  })
  watch(site, (value) => {
    if (value === automatic) return
    automatic = null
    if (value != null && value !== picked()) prefs.setSite(value)
  })
  return { site, options }
}
