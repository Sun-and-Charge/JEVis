<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026, 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import NavIcon from '../components/nav/NavIcon.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import KpiTile from '../components/page/KpiTile.vue'
import KpiTiles from '../components/page/KpiTiles.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import { hasMore, loadStart, startRoute, type StartArea, type StartItem, type StartPage } from '../api/start'
import { browserTimeZone } from '../analysis/settings'
import { formatLocal } from '../modules/dates'
import { useSiteScope } from '../nav/useLinkedSite'
import { catalog, entryRoute, favouriteEntries, recentEntries } from '../nav/catalog'
import { useAuthStore } from '../stores/auth'
import { useNavigationStore } from '../stores/navigation'
import { useNavPrefsStore } from '../stores/navPrefs'
import '../styles/overview.css'

/*
 * Start page (design system 12, phase 7) for users without a start dashboard (the shell opens that one after login)
 * and via the menu entry "Start": tiles with the open items of the modules the user sees (GET /web/start, the site of
 * the top bar), the most urgent entries per area, then the favourite and recently opened dashboards and analyses.
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const nav = useNavigationStore()
const prefs = useNavPrefsStore()

/* only entries of the site chosen in the top bar (and below) */
const scope = useSiteScope()
const all = computed(() =>
  [...catalog(nav.data, 'dashboard', locale.value), ...catalog(nav.data, 'analysis', locale.value)].filter((e) =>
    scope.contains(e.siteId == null ? null : { id: e.siteId }),
  ),
)
const favourites = computed(() => favouriteEntries(all.value, prefs.favourites))
const recent = computed(() => recentEntries(all.value, prefs.recent))
const startDashboard = computed(() => {
  const id = nav.data?.startDashboard
  return typeof id === 'number' && id > 0 ? id : null
})

/* ---- open items ---- */
const start = ref<StartPage | null>(null)
const loading = ref(false)
const failed = ref(false)
let request = 0

async function load() {
  const mine = ++request
  loading.value = true
  failed.value = false
  try {
    const page = await loadStart(auth.http, scope.choice.value === 'all' ? null : scope.choice.value, locale.value, browserTimeZone())
    if (mine === request) start.value = page
  } catch {
    if (mine === request) {
      failed.value = true
      start.value = null
    }
  } finally {
    if (mine === request) loading.value = false
  }
}
watch([() => scope.choice.value, locale], load, { immediate: true })

const areas = computed<StartArea[]>(() => start.value?.areas ?? [])
const allDone = computed(() => areas.value.length > 0 && areas.value.every((a) => a.count === 0))
const urgent = computed(() => areas.value.filter((a) => a.items.length > 0))

const VARIANT: Record<string, 'error' | 'warn'> = { alarms: 'error', datasources: 'error' }
const variant = (a: StartArea) => (a.count > 0 ? (VARIANT[a.key] ?? 'warn') : 'ok')
const areaLabel = (a: StartArea) => t('start.area.' + a.key)

function itemDetail(item: StartItem): string {
  const parts: string[] = []
  if (item.kind === 'DATA_SOURCE' && item.count) parts.push(t('start.overdueTargets', item.count))
  else if (item.detail) parts.push(item.detail)
  if (item.site?.name && scope.choice.value === 'all') parts.push(item.site.name)
  return parts.join(' · ')
}
const itemTime = (item: StartItem) => (item.time ? formatLocal(item.time, locale.value) : '')
</script>

<template>
  <section class="home" aria-labelledby="home-title">
    <PageHeader
      :title="t('start.title')"
      title-id="home-title"
      :description="scope.name.value ? t('start.descriptionSite', { site: scope.name.value }) : t('start.description')"
    >
      <template v-if="startDashboard" #actions>
        <RouterLink :to="{ name: 'dashboard', params: { id: startDashboard } }" class="btn btn-secondary home-start-dashboard">{{ t('start.startDashboard') }}</RouterLink>
      </template>
    </PageHeader>

    <LoadingState v-if="loading && !start" kind="cards" :rows="4" />
    <ErrorState v-else-if="failed" @retry="load">{{ t('start.error') }}</ErrorState>
    <template v-else-if="start">
      <KpiTiles v-if="areas.length" :label="t('start.tiles')" class="home-tiles">
        <KpiTile
          v-for="a in areas"
          :key="a.key"
          :label="areaLabel(a)"
          :value="a.count"
          :note="t('start.note.' + a.key)"
          :variant="variant(a)"
          :to="startRoute(a.link)"
          :class="'home-tile-' + a.key"
        />
      </KpiTiles>
      <EmptyState v-if="allDone" class="home-all-done">{{ t('start.allDone') }}</EmptyState>

      <section v-if="urgent.length" class="home-section home-urgent" aria-labelledby="home-urgent">
        <h2 id="home-urgent">{{ t('start.urgent') }}</h2>
        <div class="home-urgent-grid">
          <article v-for="a in urgent" :key="a.key" class="home-urgent-card" :class="'home-urgent-' + a.key" :aria-labelledby="'home-urgent-' + a.key">
            <h3 :id="'home-urgent-' + a.key">{{ areaLabel(a) }}</h3>
            <ul>
              <li v-for="item in a.items" :key="item.kind + item.id">
                <RouterLink :to="startRoute(item.link)" class="home-item-title">{{ item.title || '–' }}</RouterLink>
                <span class="home-item-meta">
                  <StatusBadge v-if="item.overdue && a.key !== 'alarms' && a.key !== 'datasources'" variant="warn">{{ t('start.overdue') }}</StatusBadge>
                  <span v-if="itemDetail(item)">{{ itemDetail(item) }}</span>
                  <time v-if="item.time" :datetime="item.time">{{ itemTime(item) }}</time>
                </span>
              </li>
            </ul>
            <RouterLink v-if="hasMore(a)" :to="startRoute(a.link)" class="home-show-all">{{ t('start.showAll', { n: a.entries ?? a.count }) }}</RouterLink>
          </article>
        </div>
      </section>
    </template>

    <template v-if="nav.data">
      <section class="home-section home-favourites" aria-labelledby="home-favourites">
        <h2 id="home-favourites">{{ t('home.favourites') }}</h2>
        <ul v-if="favourites.length" class="ov-grid">
          <li v-for="e in favourites" :key="e.key" class="ov-card">
            <RouterLink :to="entryRoute(e)" class="ov-link">
              <span class="ov-name">{{ e.name }}</span>
              <span class="ov-site"><span class="visually-hidden">{{ t('overview.kind.' + e.kind) }} · </span>{{ e.sitePath ?? t('overview.other') }}</span>
            </RouterLink>
            <button type="button" class="ov-star" aria-pressed="true" :aria-label="t('overview.favouriteOf', { name: e.name })" :title="t('overview.removeFavourite', { name: e.name })" @click="prefs.toggleFavourite(e.key)">
              <NavIcon name="star" filled />
            </button>
          </li>
        </ul>
        <p v-else class="muted">{{ t('home.noFavourites') }}</p>
      </section>

      <section class="home-section home-recent" aria-labelledby="home-recent">
        <h2 id="home-recent">{{ t('home.recent') }}</h2>
        <div v-if="recent.length" class="ov-recent">
          <ul>
            <li v-for="e in recent" :key="e.key">
              <RouterLink :to="entryRoute(e)" :title="e.sitePath ?? undefined">
                <NavIcon :name="e.kind" /><span class="visually-hidden">{{ t('overview.kind.' + e.kind) }}: </span>{{ e.name }}
              </RouterLink>
            </li>
          </ul>
        </div>
        <p v-else class="muted">{{ t('home.noRecent') }}</p>
      </section>

      <p class="home-links">
        <RouterLink v-if="nav.counts.dashboards" :to="{ name: 'dashboards' }">{{ t('home.allDashboards') }}</RouterLink>
        <RouterLink v-if="nav.counts.analyses" :to="{ name: 'analyses' }">{{ t('home.allAnalyses') }}</RouterLink>
      </p>
    </template>
  </section>
</template>
