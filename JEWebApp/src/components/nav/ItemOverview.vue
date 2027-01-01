<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, reactive, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { catalog, effectiveSite, entryRoute, filterCatalog, recentEntries, siteChoices, type CatalogEntry, type OverviewFilter } from '../../nav/catalog'
import type { ItemKind } from '../../nav/prefs'
import { useNavigationStore } from '../../stores/navigation'
import { useNavPrefsStore } from '../../stores/navPrefs'
import NavIcon from './NavIcon.vue'
import EmptyState from '../page/EmptyState.vue'
import ErrorState from '../page/ErrorState.vue'
import LoadingState from '../page/LoadingState.vue'
import PageHeader from '../page/PageHeader.vue'
import PageToolbar from '../page/PageToolbar.vue'
import TableCount from '../page/TableCount.vue'
import '../../styles/modules.css'
import '../../styles/overview.css'

/*
 * Overview of all dashboards or analyses (pages "Dashboards" / "Analysen"): cards (a list on phone width) with the
 * site path and a favourite star, search by name, site filter (default: the site of the top bar, sub-sites
 * included), "Nur Favoriten" and the recently opened items. Items without site follow under "Weitere". Design system
 * 6/7: page header with the slots `actions` (secondary, e.g. "Papierkorb") and `primary` ("Neue Analyse" / "Neues
 * Dashboard"), toolbar site – search – filter, count, empty/loading/error states.
 */

const props = defineProps<{ kind: ItemKind }>()
const { t, locale } = useI18n()
const nav = useNavigationStore()
const prefs = useNavPrefsStore()

const filter = reactive<OverviewFilter>({ text: '', site: effectiveSite(prefs.site, nav.data), favouritesOnly: false })

/* the site of the top bar is the default; changing it there changes the filter here (the navigation may load later) */
watch(
  () => effectiveSite(prefs.site, nav.data),
  (site) => {
    filter.site = site
  },
)

/* title = the menu label */
const title = computed(() => t(props.kind === 'dashboard' ? 'nav.dashboards' : 'nav.analyses'))
const description = computed(() => t('overview.description.' + props.kind))
const entries = computed(() => catalog(nav.data, props.kind, locale.value))
const shown = computed(() => filterCatalog(entries.value, filter, prefs.favouriteSet, nav.data, locale.value))
const withSite = computed(() => shown.value.filter((e) => e.siteId != null))
const other = computed(() => shown.value.filter((e) => e.siteId == null))
const sites = computed(() => siteChoices(nav.data, locale.value))
const recent = computed(() => recentEntries([...catalog(nav.data, 'dashboard', locale.value), ...catalog(nav.data, 'analysis', locale.value)], prefs.recent))

const siteValue = computed({
  get: () => String(filter.site),
  set: (v: string) => {
    filter.site = v === 'all' ? 'all' : Number(v)
  },
})

const indent = (depth: number) => '   '.repeat(depth)
const uid = 'ov-' + props.kind
function resetFilter() {
  Object.assign(filter, { text: '', site: effectiveSite(prefs.site, nav.data), favouritesOnly: false })
}

const starLabel = (e: CatalogEntry) => t(prefs.isFavourite(e.key) ? 'overview.removeFavourite' : 'overview.addFavourite', { name: e.name })
</script>

<template>
  <section class="overview" :aria-labelledby="uid + '-title'">
    <PageHeader :title="title" :title-id="uid + '-title'" :description="description">
      <template v-if="$slots.actions" #actions><slot name="actions" /></template>
      <template v-if="$slots.primary" #primary><slot name="primary" /></template>
    </PageHeader>

    <LoadingState v-if="nav.loading && !nav.data" kind="cards" :rows="3" />
    <ErrorState v-else-if="nav.failed" @retry="nav.load()">{{ t('nav.error') }}</ErrorState>
    <EmptyState v-else-if="nav.data && !entries.length">{{ t(kind === 'dashboard' ? 'overview.noDashboards' : 'overview.noAnalyses') }}</EmptyState>

    <template v-else-if="nav.data">
      <PageToolbar class="mod-filters" :label="t('modules.filters')">
        <div v-if="sites.length > 1" class="control ov-control">
          <label :for="uid + '-site'">{{ t('overview.site') }}</label>
          <select :id="uid + '-site'" v-model="siteValue">
            <option value="all">{{ t('overview.allSites') }}</option>
            <option v-for="s in sites" :key="s.id" :value="String(s.id)">{{ indent(s.depth) + s.name }}</option>
          </select>
        </div>
        <div class="control search">
          <label :for="uid + '-search'">{{ t('modules.search') }}</label>
          <input :id="uid + '-search'" v-model="filter.text" type="search" :placeholder="t('overview.searchPlaceholder')" :aria-label="t('overview.searchLabel')" autocomplete="off" />
        </div>
        <div class="control">
          <button type="button" class="ov-toggle" :aria-pressed="filter.favouritesOnly" @click="filter.favouritesOnly = !filter.favouritesOnly">
            <NavIcon name="star" :filled="filter.favouritesOnly" /> {{ t('overview.favouritesOnly') }}
          </button>
        </div>
      </PageToolbar>

      <section v-if="recent.length" class="ov-recent" :aria-labelledby="uid + '-recent'">
        <h2 :id="uid + '-recent'">{{ t('overview.recent') }}:</h2>
        <ul>
          <li v-for="e in recent" :key="e.key">
            <RouterLink :to="entryRoute(e)" :title="e.sitePath ?? undefined">
              <NavIcon :name="e.kind" /><span class="visually-hidden">{{ t('overview.kind.' + e.kind) }}: </span>{{ e.name }}
            </RouterLink>
          </li>
        </ul>
      </section>

      <TableCount class="ov-total" :shown="shown.length" :total="entries.length" />
      <EmptyState v-if="!shown.length" kind="filtered">
        {{ t('overview.empty') }}
        <template #action><button type="button" class="btn btn-secondary ov-reset" @click="resetFilter">{{ t('overview.resetFilter') }}</button></template>
      </EmptyState>
      <ul v-if="withSite.length" class="ov-grid">
        <li v-for="e in withSite" :key="e.key" class="ov-card">
          <RouterLink :to="entryRoute(e)" class="ov-link">
            <span class="ov-name">{{ e.name }}</span>
            <span class="ov-site">{{ e.sitePath }}</span>
          </RouterLink>
          <button type="button" class="ov-star" :aria-pressed="prefs.isFavourite(e.key)" :aria-label="t('overview.favouriteOf', { name: e.name })" :title="starLabel(e)" @click="prefs.toggleFavourite(e.key)">
            <NavIcon name="star" :filled="prefs.isFavourite(e.key)" />
          </button>
        </li>
      </ul>
      <section v-if="other.length" class="ov-other" :aria-labelledby="uid + '-other'">
        <h2 :id="uid + '-other'">{{ t('overview.other') }}</h2>
        <ul class="ov-grid">
          <li v-for="e in other" :key="e.key" class="ov-card">
            <RouterLink :to="entryRoute(e)" class="ov-link">
              <span class="ov-name">{{ e.name }}</span>
              <span class="ov-site">{{ t('overview.noSite') }}</span>
            </RouterLink>
            <button type="button" class="ov-star" :aria-pressed="prefs.isFavourite(e.key)" :aria-label="t('overview.favouriteOf', { name: e.name })" :title="starLabel(e)" @click="prefs.toggleFavourite(e.key)">
              <NavIcon name="star" :filled="prefs.isFavourite(e.key)" />
            </button>
          </li>
        </ul>
      </section>
    </template>
  </section>
</template>
