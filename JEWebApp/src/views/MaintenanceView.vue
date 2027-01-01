<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import SiteFilterSelect from '../components/nav/SiteFilterSelect.vue'
import { useLinkedSiteFilter } from '../nav/useLinkedSite'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import TableCount from '../components/page/TableCount.vue'
import type { BadgeVariant } from '../components/page/badge'
import { filterShowing, revealEntry, useDeepLink } from '../nav/deepLink'
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadMaintenance, setMaintenanceStatus, type MaintenanceEntry, type MaintenanceList, type MaintenanceStatus } from '../api/modules'
import { useBusy, writeErrorKind, writeErrorText } from '../edit/edit'
import { localName } from '../api/navigation'
import MaintenanceDetails from '../components/modules/MaintenanceDetails.vue'
import { formatDuration, formatPeriod } from '../modules/dates'
import { DEFAULT_MAINTENANCE_FILTER, filterMaintenance, maintenanceState, sortMaintenance, type MaintenanceFilter } from '../modules/maintenance'
import { useNarrow } from '../modules/useNarrow'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/edit.css'

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const narrow = useNarrow()

const list = shallowRef<MaintenanceList | null>(null)
const state = ref<'loading' | 'ready' | 'error'>('loading')
const filter = reactive<MaintenanceFilter>({ ...DEFAULT_MAINTENANCE_FILTER })
useLinkedSiteFilter(filter)
const expanded = ref(new Set<number>())
let seq = 0

async function fetchList() {
  const current = ++seq
  state.value = 'loading'
  try {
    const result = await loadMaintenance(auth.http)
    if (current !== seq) return
    list.value = result
    state.value = 'ready'
  } catch {
    if (current !== seq) return
    state.value = 'error'
  }
}

onMounted(fetchList)

const all = computed(() => list.value?.entries ?? [])
const hasEntriesWithoutSite = computed(() => all.value.some((e) => !e.site))
const rows = computed(() => sortMaintenance(filterMaintenance(all.value, filter, locale.value)))

/* deep link ?id= (Tasks widget): show the entry with its details */
useDeepLink(
  () => !!list.value,
  async ({ id }) => {
    const entry = all.value.find((x) => x.id === id)
    if (!entry) return
    const shown = filterShowing(
      { ...filter },
      [{ text: '', type: 'all' }, { site: entry.site ? entry.site.id : 'all' }, { status: 'all' }],
      (f) => filterMaintenance([entry], f, locale.value).length > 0,
    )
    Object.assign(filter, shown)
    if (!expanded.value.has(id)) expanded.value = new Set([...expanded.value, id])
    await revealEntry('mt', id)
  },
)

function toggle(id: number) {
  const next = new Set(expanded.value)
  if (!next.delete(id)) next.add(id)
  expanded.value = next
}

function stateLabel(e: MaintenanceEntry): string {
  return t('maintenance.state.' + maintenanceState(e))
}

function typeLabel(e: MaintenanceEntry): string {
  if (!e.type) return t('modules.none')
  const key = 'maintenance.types.' + e.type
  return te(key) ? t(key) : e.type
}

function siteLabel(e: MaintenanceEntry): string {
  return e.site ? localName(e.site, locale.value) : t('modules.none')
}

const statusOptions = ['active', 'done', 'all'] as const
const typeOptions = ['MAINTENANCE', 'KNOWN_ISSUE'] as const

/* design system 11: in progress = warn (service affected now), planned = info, done = ok, unknown = neutral */
const STATE_BADGE: Record<string, BadgeVariant> = { inProgress: 'warn', planned: 'info', done: 'ok' }
const stateVariant = (e: MaintenanceEntry): BadgeVariant => STATE_BADGE[maintenanceState(e)] ?? 'neutral'

/* ---- E1: status change ---- */

const anyWritable = computed(() => all.value.some((e) => e.canWrite && !!e.version))
const message = ref<{ ok: boolean; text: string } | null>(null)
const { busy, run } = useBusy()

function replace(entry: MaintenanceEntry) {
  if (!list.value) return
  list.value = { ...list.value, entries: list.value.entries.map((e) => (e.id === entry.id ? entry : e)) }
}

async function changeStatus(e: MaintenanceEntry, status: MaintenanceStatus) {
  message.value = null
  await run(async () => {
    try {
      const updated = await setMaintenanceStatus(auth.http, e.id, status, e.version!)
      if (updated && typeof updated === 'object' && updated.id === e.id) replace(updated)
      else void fetchList()
      message.value = { ok: true, text: t('moduleEdit.statusSaved', { title: e.title, status: t('moduleEdit.statusOption.' + status) }) }
    } catch (err) {
      const kind = writeErrorKind(err)
      message.value = { ok: false, text: kind === 'conflict' ? t('moduleEdit.conflict') : writeErrorText(err, t) }
      if (kind === 'conflict' || kind === 'notFound') void fetchList()
    }
  })
}
</script>

<template>
  <section class="maintenance" aria-labelledby="mt-title">
    <PageHeader :title="t('modules.maintenance')" title-id="mt-title" :description="t('maintenance.description')">
    </PageHeader>
    <InfoStrip v-if="list" class="read-only">{{ anyWritable ? t('moduleEdit.hint') : t('modules.readOnly') }}</InfoStrip>
    <p v-if="message" class="alert edit-result mt-message" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">{{ message.text }}</p>

    <LoadingState v-if="state === 'loading' && !list" />
    <ErrorState v-else-if="state === 'error'" @retry="fetchList">{{ t('modules.loadError') }}</ErrorState>

    <template v-if="list">
      <fieldset class="page-toolbar">
        <legend class="visually-hidden">{{ t('modules.filters') }}</legend>
        <SiteFilterSelect id="mt-site" v-model="filter.site" :without-site="hasEntriesWithoutSite" />
        <div class="control search">
          <label for="mt-search">{{ t('modules.search') }}</label>
          <input id="mt-search" v-model="filter.text" type="search" :placeholder="t('modules.searchPlaceholder')" />
        </div>
        <div class="control">
          <span class="seg-label" aria-hidden="true">{{ t('modules.status') }}</span>
          <div class="mod-seg" role="radiogroup" :aria-label="t('modules.status')">
            <label v-for="s in statusOptions" :key="s">
              <input v-model="filter.status" type="radio" name="mt-status" :value="s" />
              {{ t('maintenance.filter.' + s) }}
            </label>
          </div>
        </div>
        <div class="control">
          <label for="mt-type">{{ t('maintenance.type') }}</label>
          <select id="mt-type" v-model="filter.type">
            <option value="all">{{ t('maintenance.allTypes') }}</option>
            <option v-for="ty in typeOptions" :key="ty" :value="ty">{{ t('maintenance.types.' + ty) }}</option>
          </select>
        </div>
      </fieldset>

      <TableCount v-if="all.length" :shown="rows.length" :total="all.length" />
      <EmptyState v-if="!rows.length" :kind="all.length ? 'filtered' : 'empty'">{{ t('maintenance.empty') }}</EmptyState>

      <ul v-else-if="narrow" class="mod-cards">
        <li v-for="e in rows" :key="e.id" class="mod-card" :class="'is-' + maintenanceState(e)">
          <h2>{{ e.title }}</h2>
          <dl class="mod-dl">
            <dt>{{ t('maintenance.col.status') }}</dt>
            <dd><StatusBadge :variant="stateVariant(e)">{{ stateLabel(e) }}</StatusBadge></dd>
            <dt>{{ t('maintenance.col.type') }}</dt>
            <dd>{{ typeLabel(e) }}</dd>
            <dt>{{ t('maintenance.col.period') }}</dt>
            <dd>{{ formatPeriod(e.start, e.end, locale) || t('modules.none') }}</dd>
            <dt>{{ t('maintenance.col.duration') }}</dt>
            <dd>{{ formatDuration(e.durationMinutes, locale) || t('modules.none') }}</dd>
            <dt>{{ t('maintenance.col.impact') }}</dt>
            <dd>{{ e.impact || t('modules.none') }}</dd>
            <dt>{{ t('maintenance.col.site') }}</dt>
            <dd>{{ siteLabel(e) }}</dd>
          </dl>
          <button
            type="button"
            class="mod-toggle"
            :aria-expanded="expanded.has(e.id)"
            :aria-controls="'mt-c-' + e.id"
            :aria-label="t('modules.showDetails', { title: e.title })"
            @click="toggle(e.id)"
          >
            <span class="chevron" aria-hidden="true">›</span>{{ t('modules.details') }}
          </button>
          <div v-if="expanded.has(e.id)" :id="'mt-c-' + e.id" class="mod-details">
            <MaintenanceDetails :entry="e" :busy="busy" @status="(s: MaintenanceStatus) => changeStatus(e, s)" />
          </div>
        </li>
      </ul>

      <div v-else class="mod-table-wrap">
        <table class="mod-table">
          <caption class="visually-hidden">{{ t('maintenance.title') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('maintenance.col.type') }}</th>
              <th scope="col">{{ t('maintenance.col.title') }}</th>
              <th scope="col">{{ t('maintenance.col.period') }}</th>
              <th scope="col">{{ t('maintenance.col.duration') }}</th>
              <th scope="col">{{ t('maintenance.col.status') }}</th>
              <th scope="col">{{ t('maintenance.col.impact') }}</th>
              <th scope="col">{{ t('maintenance.col.site') }}</th>
            </tr>
          </thead>
          <tbody>
            <template v-for="e in rows" :key="e.id">
              <tr class="mod-row" :class="'is-' + maintenanceState(e)">
                <td>{{ typeLabel(e) }}</td>
                <th scope="row" class="row-title">
                  <button
                    type="button"
                    class="mod-toggle"
                    :aria-expanded="expanded.has(e.id)"
                    :aria-controls="'mt-d-' + e.id"
                    :title="t('modules.showDetails', { title: e.title })"
                    @click="toggle(e.id)"
                  >
                    <span class="chevron" aria-hidden="true">›</span><span>{{ e.title }}</span>
                  </button>
                </th>
                <td class="nowrap">{{ formatPeriod(e.start, e.end, locale) || t('modules.none') }}</td>
                <td class="nowrap">{{ formatDuration(e.durationMinutes, locale) || t('modules.none') }}</td>
                <td><StatusBadge :variant="stateVariant(e)">{{ stateLabel(e) }}</StatusBadge></td>
                <td class="impact">{{ e.impact || t('modules.none') }}</td>
                <td>{{ siteLabel(e) }}</td>
              </tr>
              <tr v-if="expanded.has(e.id)" :id="'mt-d-' + e.id" class="mod-detail">
                <td colspan="7"><MaintenanceDetails :entry="e" :busy="busy" @status="(s: MaintenanceStatus) => changeStatus(e, s)" /></td>
              </tr>
            </template>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>

<style scoped>
.seg-label {
  font-size: var(--font-xs);
  font-weight: 600;
  color: var(--text-muted);
  margin-bottom: var(--space-1);
}

.row-title {
  font-weight: inherit;
  text-align: left;
  padding: var(--space-2) var(--space-2);
  border-bottom: 1px solid var(--line);
  vertical-align: top;
  color: inherit;
  font-size: inherit;
  white-space: normal;
  min-width: 12rem;
}

.impact {
  white-space: pre-line;
  min-width: 10rem;
}
</style>
