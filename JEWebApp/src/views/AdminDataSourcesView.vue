<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { loadDataSources, triggerDataSource, type DataSource } from '../api/datasources'
import { loadObject, setObjectsLanguage, writeAttribute } from '../api/objects'
import { cycleText, dataSourceErrorText, sourcesOf, stateBadge } from '../admin/datasources'
import { tsText } from '../admin/objects'
import { pathText, shortPathText } from '../admin/cleanData'
import { effectiveSite } from '../nav/catalog'
import DataSourceDetail from '../components/datasources/DataSourceDetail.vue'
import SiteFilterSelect from '../components/nav/SiteFilterSelect.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import InfoStrip from '../components/page/InfoStrip.vue'
import LoadingState from '../components/page/LoadingState.vue'
import MoreMenu from '../components/page/MoreMenu.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import TableCount from '../components/page/TableCount.vue'
import type { BadgeVariant } from '../components/page/badge'
import type { SiteFilter } from '../modules/search'
import { useAdminStore } from '../stores/admin'
import { useAuthStore } from '../stores/auth'
import { useNavigationStore } from '../stores/navigation'
import { useNavPrefsStore } from '../stores/navPrefs'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/admin.css'
import '../styles/objects.css'

/*
 * "Verwaltung → Datenquellen" (E10.4): the data sources with the state of their last run, last / next run, cycle and
 * their channels (overdue in red); "Jetzt abrufen" (sources whose class has "Manual Trigger"), "Aktivieren/Deaktivieren" (the generic attribute write of
 * "Enabled") and "Öffnen" (object form). The site of the top bar is the default filter. A click on a row opens the
 * detail view /admin/datasources/<id> with the channel ↔ data row mapping. Finer site roles: users who see the
 * readouts only through their areas (navigation `admin.readouts`, no administration) get the page read-only: actions
 * only where the server answers `canWrite`, no CSV import and no links into the object tree.
 */

const { t, locale } = useI18n()
setObjectsLanguage(locale.value)
watch(locale, (l) => setObjectsLanguage(l))
const auth = useAuthStore()
const admin = useAdminStore()
const nav = useNavigationStore()
const prefs = useNavPrefsStore()
const route = useRoute()
const router = useRouter()

const routeId = (): number | null => {
  const raw = route?.params?.id
  const n = Number(Array.isArray(raw) ? raw[0] : raw)
  return Number.isFinite(n) && n > 0 ? n : null
}
const detailId = ref<number | null>(routeId())
watch(
  () => route?.params?.id,
  () => {
    detailId.value = routeId()
    if (detailId.value == null && state.value !== 'loading') void fetchList()
  },
)

const sources = shallowRef<DataSource[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
/** per source: the message after an action (role=status) or its error */
const notes = ref<Record<number, { ok: boolean; text: string }>>({})
const pending = ref<Record<number, boolean>>({})

/* site filter: the top bar's site is the default */
const site = ref<string>(String(effectiveSite(prefs.site, nav.data)))
watch(
  () => effectiveSite(prefs.site, nav.data),
  (s) => {
    site.value = String(s)
  },
)
/* the site select of the toolbar (SiteFilterSelect works with 'all' or a site id) */
const siteFilter = computed<SiteFilter>({
  get: () => (site.value === 'all' ? 'all' : Number(site.value)),
  set: (v) => (site.value = String(v)),
})
const siteParam = computed(() => (site.value === 'all' ? null : Number(site.value)))
watch(siteParam, () => {
  if (detailId.value == null) void fetchList()
})

async function fetchList() {
  state.value = 'loading'
  try {
    sources.value = sourcesOf(await loadDataSources(auth.http, siteParam.value))
    state.value = 'ready'
  } catch {
    state.value = 'error'
  }
}

onMounted(() => {
  void admin.load()
  if (detailId.value == null) void fetchList()
})
/* readouts through areas: the page without administration */
const readOnly = computed(() => admin.loaded && !admin.visible && !nav.configures && nav.readouts)
const forbidden = computed(() => admin.loaded && !admin.visible && !nav.configures && !nav.readouts)

function setNote(id: number, ok: boolean, text: string) {
  notes.value = { ...notes.value, [id]: { ok, text } }
}

async function withPending(id: number, action: () => Promise<void>) {
  if (pending.value[id]) return
  pending.value = { ...pending.value, [id]: true }
  try {
    await action()
  } finally {
    pending.value = { ...pending.value, [id]: false }
  }
}

function trigger(s: DataSource) {
  void withPending(s.id, async () => {
    try {
      await triggerDataSource(auth.http, s.id)
      sources.value = sources.value.map((x) => (x.id === s.id ? { ...x, manualTrigger: true } : x))
      setNote(s.id, true, t('datasources.triggered'))
    } catch (e) {
      setNote(s.id, false, dataSourceErrorText(e, t))
    }
  })
}

/** Aktivieren / Deaktivieren: the generic write of "Enabled" with the version of that field. */
function toggleEnabled(s: DataSource) {
  void withPending(s.id, async () => {
    try {
      const d = await loadObject(auth.http, s.id)
      const field = d.attributes.find((f) => f.name === 'Enabled')
      if (!field) {
        setNote(s.id, false, t('datasources.noEnabled'))
        return
      }
      const enabled = !(s.enabled === true)
      await writeAttribute(auth.http, s.id, 'Enabled', { value: enabled, version: field.version ?? null })
      sources.value = sources.value.map((x) => (x.id === s.id ? { ...x, enabled } : x))
      setNote(s.id, true, enabled ? t('datasources.enabledNow', { name: s.name }) : t('datasources.disabledNow', { name: s.name }))
    } catch (e) {
      setNote(s.id, false, dataSourceErrorText(e, t))
    }
  })
}

function openDetail(s: DataSource) {
  void router.push({ name: 'adminDataSources', params: { id: s.id } })
}

function onRowKey(e: KeyboardEvent, s: DataSource) {
  if (e.target !== e.currentTarget) return
  if (e.key === 'Enter') {
    e.preventDefault()
    openDetail(s)
  }
}

const badge = (s: DataSource) => stateBadge(s.lastRunState)
const STATE_VARIANT: Record<string, BadgeVariant> = { ok: 'ok', error: 'error', idle: 'neutral', none: 'neutral' }
const badgeVariant = (s: DataSource) => STATE_VARIANT[badge(s).key] ?? 'neutral'
const cycle = (s: DataSource) => cycleText(s.cycleMs, t, locale.value)
</script>

<template>
  <section class="admin-page ds-page" aria-labelledby="ds-title">
    <template v-if="detailId == null">
      <PageHeader :title="t('admin.nav.adminDataSources')" title-id="ds-title" :description="t('datasources.description')">
        <template v-if="!readOnly" #actions>
          <RouterLink :to="{ name: 'adminImport' }" class="btn btn-secondary">{{ t('csvImport.open') }}</RouterLink>
        </template>
      </PageHeader>

      <PageToolbar :label="t('modules.filters')">
        <SiteFilterSelect id="ds-site" v-model="siteFilter" />
      </PageToolbar>
      <InfoStrip v-if="readOnly" class="ds-read-only">{{ t('datasources.readOnly') }}</InfoStrip>
      <ErrorState v-if="forbidden" :retry="false">{{ t('admin.forbidden') }}</ErrorState>

      <LoadingState v-if="state === 'loading'" />
      <ErrorState v-else-if="state === 'error'" @retry="fetchList">{{ t('modules.loadError') }}</ErrorState>
      <template v-else>
        <TableCount v-if="sources.length" :shown="sources.length" :total="sources.length" />
        <EmptyState v-if="!sources.length">{{ t('datasources.empty') }}</EmptyState>
        <div v-else class="mod-table-wrap">
          <table class="mod-table ds-table">
            <caption class="visually-hidden">{{ t('admin.nav.adminDataSources') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('datasources.col.source') }}</th>
                <th scope="col">{{ t('datasources.col.type') }}</th>
                <th scope="col">{{ t('datasources.col.state') }}</th>
                <th scope="col">{{ t('datasources.col.lastRun') }}</th>
                <th scope="col">{{ t('datasources.col.nextRun') }}</th>
                <th scope="col">{{ t('datasources.col.cycle') }}</th>
                <th scope="col">{{ t('datasources.col.channels') }}</th>
                <th scope="col"><span class="visually-hidden">{{ t('datasources.col.actions') }}</span></th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="s in sources"
                :key="s.id"
                class="mod-row ds-row"
                :class="{ 'adm-disabled': s.enabled === false }"
                :data-id="s.id"
                tabindex="0"
                @click="openDetail(s)"
                @keydown="onRowKey($event, s)"
              >
                <th scope="row">
                  <RouterLink :to="{ name: 'adminDataSources', params: { id: s.id } }" class="ds-name" @click.stop>{{ s.name }}</RouterLink>
                  <span v-if="pathText(s.path)" class="muted obj-recalc-path" :title="pathText(s.path)">{{ shortPathText(s.path) }}</span>
                  <StatusBadge v-if="s.enabled === false" variant="neutral" class="adm-badge">{{ t('datasources.disabled') }}</StatusBadge>
                </th>
                <td>{{ s.classLabel || s.className }}</td>
                <td>
                  <StatusBadge :variant="badgeVariant(s)" class="ds-state" :data-state="badge(s).key">{{ t('datasources.state.' + badge(s).key) }}</StatusBadge>
                  <span v-if="badge(s).key === 'error' && s.lastRunMessage" class="ds-error-text">{{ s.lastRunMessage }}</span>
                  <span v-if="s.manualTrigger" class="muted adm-reason-line">{{ t('datasources.triggerPending') }}</span>
                </td>
                <td class="nowrap">{{ tsText(s.lastRun, locale) }}</td>
                <td class="nowrap">{{ tsText(s.nextRun, locale) }}</td>
                <td class="nowrap">{{ cycle(s) }}</td>
                <td class="nowrap ds-channels">
                  <span>{{ t('datasources.channelsTotal', { n: s.channels?.total ?? 0 }) }}</span>
                  <span v-if="s.channels?.overdue" class="ds-overdue">{{ t('datasources.channelsOverdue', { n: s.channels.overdue }) }}</span>
                  <span v-if="s.channels?.withoutTarget" class="ds-without">{{ t('datasources.channelsWithoutTarget', { n: s.channels.withoutTarget }) }}</span>
                  <span v-if="s.lastFailedFile" class="ds-failed" :title="tsText(s.lastFailedFile, locale)">{{ t('datasources.failedFilesBadge') }}</span>
                </td>
                <td class="ds-actions" @click.stop>
                  <span class="adm-actions">
                    <button
                      v-if="s.canWrite && s.hasManualTrigger"
                      type="button"
                      class="btn btn-secondary btn-sm"
                      data-action="trigger"
                      :disabled="pending[s.id]"
                      :aria-label="t('datasources.triggerOf', { name: s.name })"
                      @click="trigger(s)"
                    >
                      {{ t('datasources.trigger') }}
                    </button>
                    <RouterLink v-if="!readOnly" :to="{ name: 'adminObjects', params: { id: s.id } }" class="btn btn-secondary btn-sm" data-action="open" :aria-label="t('datasources.openOf', { name: s.name })">
                      {{ t('datasources.open') }}
                    </RouterLink>
                    <MoreMenu v-if="s.canWrite" small :label="t('datasources.moreOf', { name: s.name })">
                      <button
                        type="button"
                        role="menuitem"
                        data-action="enabled"
                        :disabled="pending[s.id]"
                        :aria-label="t(s.enabled === false ? 'datasources.enableOf' : 'datasources.disableOf', { name: s.name })"
                        @click="toggleEnabled(s)"
                      >
                        {{ s.enabled === false ? t('datasources.enable') : t('datasources.disable') }}
                      </button>
                    </MoreMenu>
                  </span>
                  <span v-if="notes[s.id]" :class="notes[s.id].ok ? 'ds-note' : 'iso-field-error'" :role="notes[s.id].ok ? 'status' : 'alert'">{{ notes[s.id].text }}</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </template>

    <DataSourceDetail v-else :key="detailId" :source-id="detailId" :read-only="readOnly" />
  </section>
</template>
