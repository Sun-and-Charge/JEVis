/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import { loadDirectories as fetchDirectories, type AnalysisDirectory } from '../api/analysis'
import { loadDashboardDirectories as fetchDashboardDirectories, type DashboardDirectory } from '../api/dashboardEdit'
import { moduleAccess, moduleCounts, readoutCounts, configures as configuresNav, seesReadouts, siteModuleCounts, type Navigation } from '../api/navigation'
import { isSiteWithin, setSiteParents } from '../modules/search'
import { effectiveSite } from '../nav/catalog'
import { useNavPrefsStore } from './navPrefs'
import { useAuthStore } from './auth'

export const useNavigationStore = defineStore('navigation', () => {
  const data = ref<Navigation | null>(null)
  const loading = ref(false)
  const failed = ref(false)

  /* the site filters of the modules include sub-sites */
  watch(data, (nav) => setSiteParents(nav?.sites ?? []), { immediate: true })

  const counts = computed(() => {
    const sites = data.value?.sites ?? []
    const other = data.value?.other
    return {
      sites: sites.length,
      analyses: sites.reduce((n, s) => n + s.analyses.length, 0) + (other?.analyses.length ?? 0),
      dashboards: sites.reduce((n, s) => n + s.dashboards.length, 0) + (other?.dashboards.length ?? 0),
    }
  })

  /** readable appointments / maintenance entries: the menu shows only modules with entries */
  const modules = computed(() => moduleCounts(data.value))
  const moduleAccessMap = computed(() => moduleAccess(data.value))
  /** the counts of the site chosen in the top bar and below (sidebar numbers; which modules are shown follows `modules`) */
  const siteModules = computed(() => {
    const choice = effectiveSite(useNavPrefsStore().site, data.value)
    if (choice === 'all') return modules.value
    return siteModuleCounts(data.value, (id) => isSiteWithin(id, choice))
  })

  /** finer site roles: whether the user sees the readouts, and their counts for the site chosen in the top bar */
  const readouts = computed(() => seesReadouts(data.value))
  /* finer site roles: "Objekte", "Datenquellen", "CSV-Import" for "Konfiguration" (edit) without administration */
  const configures = computed(() => configuresNav(data.value))
  const siteReadouts = computed(() => {
    const choice = effectiveSite(useNavPrefsStore().site, data.value)
    return choice === 'all' ? readoutCounts(data.value) : readoutCounts(data.value, (id) => isSiteWithin(id, choice))
  })

  async function load(): Promise<void> {
    loading.value = true
    failed.value = false
    try {
      data.value = await useAuthStore().http.get<Navigation>('/web/navigation')
    } catch {
      failed.value = true
    } finally {
      loading.value = false
    }
  }

  /* E3: the "Analyses Directory" objects (target of new analyses and "Speichern unter"); loaded on demand */
  const directories = ref<AnalysisDirectory[] | null>(null)
  let directoriesLoading: Promise<void> | null = null
  const creatableDirectories = computed(() => (directories.value ?? []).filter((d) => d.canCreate))

  /** Loads the directories once (again with `force`); an error leaves the list empty (no "Neue Analyse"). */
  function loadDirectories(force = false): Promise<void> {
    if (directories.value && !force) return Promise.resolve()
    if (!directoriesLoading) {
      directoriesLoading = fetchDirectories(useAuthStore().http)
        .then((list) => {
          directories.value = Array.isArray(list) ? list.filter((d) => d && typeof d.id === 'number') : []
        })
        .catch(() => {
          directories.value = []
        })
        .finally(() => {
          directoriesLoading = null
        })
    }
    return directoriesLoading
  }

  /* E4: the "Dashboard Directory" objects (target of new dashboards and "Speichern unter"); loaded on demand */
  const dashboardDirectories = ref<DashboardDirectory[] | null>(null)
  let dashboardDirectoriesLoading: Promise<void> | null = null
  const creatableDashboardDirectories = computed(() => (dashboardDirectories.value ?? []).filter((d) => d.canCreate))

  /** Loads the dashboard directories once (again with `force`); an error leaves the list empty. */
  function loadDashboardDirectories(force = false): Promise<void> {
    if (dashboardDirectories.value && !force) return Promise.resolve()
    if (!dashboardDirectoriesLoading) {
      dashboardDirectoriesLoading = fetchDashboardDirectories(useAuthStore().http)
        .then((list) => {
          dashboardDirectories.value = Array.isArray(list) ? list.filter((d) => d && typeof d.id === 'number') : []
        })
        .catch(() => {
          dashboardDirectories.value = []
        })
        .finally(() => {
          dashboardDirectoriesLoading = null
        })
    }
    return dashboardDirectoriesLoading
  }

  function reset(): void {
    data.value = null
    directories.value = null
    dashboardDirectories.value = null
  }

  return {
    data,
    counts,
    siteModules,
    moduleAccess: moduleAccessMap,
    modules,
    readouts,
    configures,
    siteReadouts,
    loading,
    failed,
    load,
    reset,
    directories,
    creatableDirectories,
    loadDirectories,
    dashboardDirectories,
    creatableDashboardDirectories,
    loadDashboardDirectories,
  }
})
