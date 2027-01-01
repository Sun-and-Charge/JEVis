<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { loadControlPoints, type ControlPoint } from '../api/operation'
import type { ObjectRef } from '../api/objects'
import { pointListOf } from '../operation/operation'
import { siteChoices } from '../nav/catalog'
import { linkSite } from '../nav/useLinkedSite'
import type { SiteChoiceValue } from '../nav/prefs'
import ControlPointCard from '../components/operation/ControlPointCard.vue'
import OperationLogPanel from '../components/operation/OperationLogPanel.vue'
import NewObjectDialog from '../components/objects/NewObjectDialog.vue'
import SiteFilterSelect from '../components/nav/SiteFilterSelect.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import type { SiteFilter } from '../modules/search'
import { useAuthStore } from '../stores/auth'
import { useNavigationStore } from '../stores/navigation'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/operation.css'

/*
 * "Betrieb → Steuerung" (tender point 14, docs/WRITE-BACK.md section 6) with two tabs (?tab=):
 * - "Steuerungen": the control points of the site chosen in the top bar (all readable ones with "Alle") as cards; a
 *   value is set on the card and followed until the JENotifier reports it. `?id=<point>` scrolls to a point.
 * - "Steuerungsprotokoll": the commands with filters and CSV / Excel (`?point=` preselects a point).
 * "Neue Steuerung" opens the generic "Neu" dialog in the site's directory "Steuerungen" (`directory` of GET
 * /web/operation: create right there); the attributes (connection, address, limits …) are then filled in on
 * "Verwaltung → Objekte".
 */

type Tab = 'points' | 'log'
const TABS: Tab[] = ['points', 'log']

const { t, locale } = useI18n()
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const nav = useNavigationStore()

const site = ref<SiteChoiceValue>('all')
const sites = computed(() => siteChoices(nav.data, locale.value))
linkSite(
  () => site.value,
  (v) => (site.value = v),
  (choice) => choice,
  (v) => v,
)
/* the site filter offers no "ohne Standort": its value is always a picker choice */
const siteFilter = computed<SiteFilter>({
  get: () => site.value,
  set: (v) => (site.value = v === 'none' ? 'all' : v),
})

const queryNumber = (v: unknown): number | null => {
  const s = Array.isArray(v) ? v[0] : v
  return typeof s === 'string' && /^\d+$/.test(s) ? Number(s) : null
}
const tab = computed<Tab>(() => (route?.query.tab === 'log' ? 'log' : 'points'))
const focusId = computed(() => queryNumber(route?.query.id))
const logPoint = computed(() => queryNumber(route?.query.point))

function setTab(next: Tab, extra: Record<string, string | undefined> = {}) {
  void router?.replace({ query: { ...route?.query, tab: next === 'points' ? undefined : next, ...extra } })
}
function onTabKey(e: KeyboardEvent, index: number) {
  const step = e.key === 'ArrowRight' ? 1 : e.key === 'ArrowLeft' ? -1 : 0
  if (!step) return
  e.preventDefault()
  const next = TABS[(index + step + TABS.length) % TABS.length]
  setTab(next)
  document.getElementById('op-tab-' + next)?.focus()
}

/* ---- control points ---- */
const points = shallowRef<ControlPoint[]>([])
const directory = shallowRef<{ id: number; name: string | null } | null>(null)
const available = ref(true)
const state = ref<'loading' | 'ready' | 'error'>('loading')
let seq = 0

async function load(quiet = false) {
  const mine = ++seq
  if (!quiet) state.value = 'loading'
  try {
    const answer = pointListOf(await loadControlPoints(auth.http, site.value === 'all' ? null : site.value, locale.value), locale.value === 'de')
    if (mine !== seq) return
    points.value = answer.points
    available.value = answer.available
    directory.value = answer.directory != null ? { id: answer.directory, name: answer.directoryName } : null
    state.value = 'ready'
  } catch {
    if (mine === seq && !quiet) state.value = 'error'
  }
}
watch([site, locale], () => {
  directory.value = null
  void load()
})
onMounted(() => void load())

/* the values (Ist, Soll, last action) are refreshed every 30 s while the page is visible */
const timer = setInterval(() => {
  if (typeof document === 'undefined' || document.visibilityState === 'visible') void load(true)
}, 30000)
onBeforeUnmount(() => clearInterval(timer))

/* ?id=: scroll to the point once it is shown */
watch(
  [focusId, points, tab],
  async ([id]) => {
    if (id == null || tab.value !== 'points' || !points.value.some((p) => p.id === id)) return
    await nextTick()
    const el = document.getElementById('op-point-' + id)
    el?.scrollIntoView?.({ block: 'center' })
    el?.focus?.({ preventScroll: true })
  },
  { immediate: true },
)

function showLog(id: number | null) {
  setTab('log', { point: id == null ? undefined : String(id), id: undefined })
}

/* ---- "Neue Steuerung": the directory "Steuerungen" of the chosen site with the create right (from the list) ---- */
const creating = ref(false)
function afterCreate(objects: ObjectRef[]) {
  creating.value = false
  if (objects.length) void router?.push({ name: 'adminObjects', params: { id: objects[0].id } })
  else void load()
}
const directoryName = computed(() => directory.value?.name || t('operation.directory'))
</script>

<template>
  <section class="op-page" aria-labelledby="op-title">
    <PageHeader :title="t('modules.operation')" title-id="op-title" :description="t('operation.description')">
      <template v-if="tab === 'points'" #actions>
        <button type="button" class="btn btn-secondary op-refresh" :disabled="state === 'loading'" @click="load()">{{ t('operation.refresh') }}</button>
      </template>
      <template v-if="directory && tab === 'points'" #primary>
        <button type="button" class="btn btn-primary op-new" @click="creating = true">{{ t('operation.newPoint') }}</button>
      </template>
    </PageHeader>

    <PageToolbar v-if="sites.length > 1" :label="t('modules.filters')">
      <SiteFilterSelect id="op-site" v-model="siteFilter" />
    </PageToolbar>

    <div class="op-tabs" role="tablist" :aria-label="t('operation.tabsLabel')">
      <button
        v-for="(k, i) in TABS"
        :id="'op-tab-' + k"
        :key="k"
        type="button"
        role="tab"
        class="op-tab"
        :data-tab="k"
        :aria-selected="tab === k ? 'true' : 'false'"
        :aria-controls="'op-panel-' + k"
        :tabindex="tab === k ? 0 : -1"
        @click="setTab(k)"
        @keydown="onTabKey($event, i)"
      >
        {{ t('operation.tab.' + k) }}
      </button>
    </div>

    <div :id="'op-panel-' + tab" role="tabpanel" :aria-labelledby="'op-tab-' + tab">
      <template v-if="tab === 'points'">
        <LoadingState v-if="state === 'loading' && !points.length" kind="cards" :rows="3" />
        <ErrorState v-else-if="state === 'error'" @retry="load()">{{ t('operation.loadError') }}</ErrorState>
        <template v-else>
          <InfoStrip v-if="!available" variant="warn" class="op-unavailable-hint">{{ t('operation.unavailable.NOT_AVAILABLE') }}</InfoStrip>
          <EmptyState v-if="!points.length" class="op-empty">
            {{ t(directory ? 'operation.emptyCreate' : 'operation.empty') }}
            <template v-if="directory" #action><button type="button" class="btn btn-primary" @click="creating = true">{{ t('operation.newPoint') }}</button></template>
          </EmptyState>
          <div v-else class="op-cards">
            <ControlPointCard v-for="p in points" :key="p.id" :point="p" :available="available" :highlighted="p.id === focusId" @changed="load(true)" @log="showLog" />
          </div>
        </template>
      </template>
      <OperationLogPanel v-else :site="site" :points="points" :point="logPoint" @point="(id) => setTab('log', { point: id == null ? undefined : String(id) })" />
    </div>

    <NewObjectDialog v-if="creating && directory" :parent="{ id: directory.id, name: directoryName }" @close="creating = false" @created="afterCreate" />
  </section>
</template>
