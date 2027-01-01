/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { defineComponent, h, nextTick, reactive, ref } from 'vue'
import { beforeEach, describe, expect, it } from 'vitest'
import { siteModuleCounts } from '../src/api/navigation'
import { i18n } from '../src/i18n'
import { menuGroups } from '../src/nav/menu'
import { matchesSite, setSiteParents, type SiteFilter } from '../src/modules/search'
import { useLinkedSiteFilter, useLinkedSiteRef, useSiteScope } from '../src/nav/useLinkedSite'
import { useAuthStore } from '../src/stores/auth'
import { useNavigationStore } from '../src/stores/navigation'
import { useNavPrefsStore } from '../src/stores/navPrefs'
import { item, navigation } from './fixtures/nav'

/* One site choice for the whole app (user 2026-12-15): module filters follow the top-bar picker and set it. */

/** Runs `setup` inside a component (the composables need an active instance and the stores). */
function withSetup<T>(setup: () => T): T {
  let result!: T
  mount(defineComponent({ setup: () => ((result = setup()), () => h('div')) }), { global: { plugins: [i18n] } })
  return result
}

beforeEach(() => {
  window.localStorage.clear()
  setActivePinia(createPinia())
  useAuthStore().user = { id: 7, name: 'Muster' }
  /* Muster AG (1) › Musterwerk (2) › Halle 2 (3); Lager Nord (4) */
  useNavigationStore().data = navigation()
})

describe('matchesSite', () => {
  it('includes the sub-sites of the chosen site', () => {
    expect(matchesSite(item(3, 'Halle 2'), 1)).toBe(true)
    expect(matchesSite(item(3, 'Halle 2'), 2)).toBe(true)
    expect(matchesSite(item(2, 'Musterwerk'), 3)).toBe(false)
    expect(matchesSite(item(4, 'Lager Nord'), 1)).toBe(false)
    expect(matchesSite(null, 1)).toBe(false)
    expect(matchesSite(null, 'none')).toBe(true)
    expect(matchesSite(item(4, 'Lager Nord'), 'all')).toBe(true)
  })

  it('stops at a cycle in the site tree', () => {
    setSiteParents([
      { id: 10, parentId: 11 },
      { id: 11, parentId: 10 },
    ])
    expect(matchesSite(item(10, 'A'), 12)).toBe(false)
    setSiteParents(navigation().sites)
  })
})

describe('useLinkedSiteFilter', () => {
  it('starts with the picker, follows it and sets it', async () => {
    const prefs = useNavPrefsStore()
    prefs.setSite(2)
    const filter = reactive<{ site: SiteFilter }>({ site: 'all' })
    withSetup(() => useLinkedSiteFilter(filter))
    expect(filter.site).toBe(2)

    prefs.setSite(4)
    await nextTick()
    expect(filter.site).toBe(4)

    filter.site = 'all'
    await nextTick()
    expect(prefs.site).toBe('all')

    /* "ohne Standort" has no picker counterpart: stays local */
    filter.site = 'none'
    await nextTick()
    expect(prefs.site).toBe('all')
  })

  it('ignores a stored site that no longer exists', () => {
    useNavPrefsStore().setSite(999)
    const filter = reactive<{ site: SiteFilter }>({ site: 2 })
    withSetup(() => useLinkedSiteFilter(filter))
    expect(filter.site).toBe('all')
  })
})

describe('useLinkedSiteRef', () => {
  it('shows all for a site the page does not offer, without resetting the picker', async () => {
    const prefs = useNavPrefsStore()
    prefs.setSite(4)
    const offered = ref([{ id: 2 }])
    const site = ref<number | null>(2)
    withSetup(() => useLinkedSiteRef(site, () => offered.value))
    await nextTick()
    expect(site.value).toBeNull()
    expect(prefs.site).toBe(4)

    /* the page's sites arrive later: the picked site is taken over */
    offered.value = [{ id: 2 }, { id: 4 }]
    await nextTick()
    expect(site.value).toBe(4)

    site.value = 2
    await nextTick()
    expect(prefs.site).toBe(2)
  })
})

describe('useSiteScope', () => {
  it('contains the chosen site and its sub-sites, names the site', async () => {
    const prefs = useNavPrefsStore()
    const scope = withSetup(() => useSiteScope())
    expect(scope.contains(null)).toBe(true)
    expect(scope.name.value).toBeNull()
    prefs.setSite(2)
    await nextTick()
    expect(scope.contains({ id: 3 })).toBe(true)
    expect(scope.contains({ id: 4 })).toBe(false)
    expect(scope.contains(null)).toBe(false)
    expect(scope.name.value).toBe('Musterwerk')
  })
})

describe('sidebar counts of the chosen site', () => {
  const nav = () =>
    navigation({
      modules: { ...navigation().modules, alarms: 3, alarmsOpen: 5, meters: 9 },
      modulesBySite: { '2': { alarms: 1, alarmsOpen: 2, meters: 4 }, '3': { alarmsOpen: 1, meters: 2 }, '4': { meters: 3, alarms: 2 }, none: { alarmsOpen: 2 } },
    })

  it('adds up the site and its sub-sites', () => {
    const counts = siteModuleCounts(nav(), (id) => id === 2 || id === 3)
    expect(counts.meters).toBe(6)
    expect(counts.alarmsOpen).toBe(3)
    expect(counts.alarms).toBe(1)
    expect(counts.notes).toBe(0)
  })

  it('falls back to all counts without the per-site list', () => {
    expect(siteModuleCounts(navigation({ modulesBySite: undefined }), () => false).meters).toBe(navigation().modules!.meters)
  })

  it('keeps the modules of all sites in the menu, with the numbers of the site', () => {
    const all = useNavigationStore()
    all.data = nav()
    useNavPrefsStore().setSite(4)
    const groups = menuGroups(all.modules, { shown: all.siteModules })
    const alarms = groups.flatMap((g) => g.modules).find((m) => m.key === 'alarms')!
    expect(alarms.count).toBe(2)
    expect(alarms.open).toBe(0)
    expect(groups.flatMap((g) => g.modules).some((m) => m.key === 'appointments')).toBe(true)
  })
})
