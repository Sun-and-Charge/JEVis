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
const siteValue = computed({
  get: () => String(site.value),
  set: (v: string) => (site.value = v === 'all' ? 'all' : Number(v)),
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
    <div class="mod-head">
      <h1 id="op-title">{{ t('modules.operation') }}</h1>
      <span class="op-head-actions">
        <button v-if="directory && tab === 'points'" type="button" class="btn btn-primary op-new" @click="creating = true">{{ t('operation.newPoint') }}</button>
        <button v-if="tab === 'points'" type="button" class="edit-btn op-refresh" :disabled="state === 'loading'" @click="load()">{{ t('operation.refresh') }}</button>
      </span>
    </div>
    <p class="muted">{{ t('operation.intro') }}</p>

    <fieldset v-if="sites.length > 1" class="mod-filters">
      <legend class="visually-hidden">{{ t('modules.filters') }}</legend>
      <div class="control">
        <label for="op-site">{{ t('modules.site') }}</label>
        <select id="op-site" v-model="siteValue">
          <option value="all">{{ t('modules.allSites') }}</option>
          <option v-for="s in sites" :key="s.id" :value="String(s.id)">{{ '   '.repeat(s.depth) + s.name }}</option>
        </select>
      </div>
    </fieldset>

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
        <p v-if="state === 'loading' && !points.length" class="muted" role="status">{{ t('operation.loading') }}</p>
        <div v-else-if="state === 'error'" class="alert alert-error" role="alert">
          {{ t('operation.loadError') }}
          <button type="button" class="btn-link" @click="load()">{{ t('modules.retry') }}</button>
        </div>
        <template v-else>
          <p v-if="!available" class="alert alert-error" role="status">{{ t('operation.unavailable.NOT_AVAILABLE') }}</p>
          <p v-if="!points.length" class="muted op-empty">{{ t(directory ? 'operation.emptyCreate' : 'operation.empty') }}</p>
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
