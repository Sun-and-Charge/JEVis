<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadHealth, loadServices, updateService, type Health, type Service } from '../api/services'
import { setObjectsLanguage } from '../api/objects'
import { bytesText, diskRows, durationText, healthOf, isConflict, notifierInfo, serviceBadge, serviceErrorText, servicesOf, tileCounts } from '../admin/services'
import { cycleText, stateBadge } from '../admin/datasources'
import { tsText } from '../admin/objects'
import { pathText, shortPathText } from '../admin/cleanData'
import { scheduleLabel } from '../reports/reports'
import { effectiveSite, siteChoices } from '../nav/catalog'
import CycleDialog from '../components/services/CycleDialog.vue'
import RecalcDialog from '../components/objects/RecalcDialog.vue'
import { useAdminStore } from '../stores/admin'
import { useAuthStore } from '../stores/auth'
import { useNavigationStore } from '../stores/navigation'
import { useNavPrefsStore } from '../stores/navPrefs'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/admin.css'
import '../styles/objects.css'

/*
 * "Verwaltung → Dienste" (E10.5): the services with their state (läuft / wartet / gestoppt / keine Meldung), the
 * problems of the data pipeline (data sources, stuck clean data rows and calculations, overdue or failed reports) and,
 * for Sys Admins, the disk space of the web service host. Sys Admins enable/disable services and change their cycle;
 * site managers see everything read-only (their sites only). Tiles at the top jump to their section. Finer site roles:
 * users who see the readouts only through their areas (navigation `admin.readouts`) get the data source section only.
 */

const { t, locale } = useI18n()
setObjectsLanguage(locale.value)
watch(locale, (l) => setObjectsLanguage(l))
const auth = useAuthStore()
const admin = useAdminStore()
const nav = useNavigationStore()
const prefs = useNavPrefsStore()

const services = shallowRef<Service[]>([])
const canWrite = ref(false)
const diskRaw = shallowRef<ReturnType<typeof servicesOf>['disk']>(null)
const disk = computed(() => diskRows(diskRaw.value))
const servicesState = ref<'loading' | 'ready' | 'error'>('loading')
const health = shallowRef<Health | null>(null)
const healthState = ref<'loading' | 'ready' | 'error'>('loading')

/** per service: the message after an action (role=status) or its error */
const notes = ref<Record<number, { ok: boolean; text: string }>>({})
const pending = ref<Record<number, boolean>>({})
const cycleOf = shallowRef<Service | null>(null)
const recalc = shallowRef<{ id: number; name: string } | null>(null)

/* site filter of the problem sections: the top bar's site is the default */
const sites = computed(() => siteChoices(nav.data, locale.value))
const site = ref<string>(String(effectiveSite(prefs.site, nav.data)))
watch(
  () => effectiveSite(prefs.site, nav.data),
  (s) => {
    site.value = String(s)
  },
)
const siteParam = computed(() => (site.value === 'all' ? null : Number(site.value)))
watch(siteParam, () => void fetchHealth())

async function fetchServices() {
  servicesState.value = 'loading'
  try {
    const answer = servicesOf(await loadServices(auth.http))
    services.value = answer.services
    canWrite.value = answer.canWrite
    diskRaw.value = answer.disk
    servicesState.value = 'ready'
  } catch {
    servicesState.value = 'error'
  }
}

async function fetchHealth() {
  healthState.value = 'loading'
  try {
    health.value = healthOf(await loadHealth(auth.http, siteParam.value))
    healthState.value = 'ready'
  } catch {
    healthState.value = 'error'
  }
}

function refresh() {
  notes.value = {}
  void fetchServices()
  void fetchHealth()
}

onMounted(() => {
  void admin.load()
  refresh()
})
/* readouts through areas, no administration: only the data source problems */
const readoutsOnly = computed(() => admin.loaded && !admin.visible && nav.readouts)
const forbidden = computed(() => admin.loaded && !admin.visible && !nav.readouts)
const busy = computed(() => servicesState.value === 'loading' || healthState.value === 'loading')

const counts = computed(() => tileCounts(services.value, health.value))
const items = computed(() => health.value ?? healthOf(null))

function setNote(id: number, ok: boolean, text: string) {
  notes.value = { ...notes.value, [id]: { ok, text } }
}

function replaceService(s: Service) {
  services.value = services.value.map((x) => (x.id === s.id ? s : x))
}

/** A 409: the list is loaded anew and the row says so. */
async function onConflict(id: number) {
  cycleOf.value = null
  await fetchServices()
  setNote(id, false, t('services.error.conflict'))
}

async function toggleEnabled(s: Service) {
  if (pending.value[s.id]) return
  pending.value = { ...pending.value, [s.id]: true }
  try {
    const enabled = s.enabled === false
    const answer = await updateService(auth.http, s.id, { enabled, versions: { Enable: s.versions?.Enable ?? null } })
    replaceService(answer && typeof answer === 'object' && typeof answer.id === 'number' ? answer : { ...s, enabled })
    setNote(s.id, true, enabled ? t('services.enabledNow', { name: s.name }) : t('services.disabledNow', { name: s.name }))
  } catch (e) {
    if (isConflict(e)) await onConflict(s.id)
    else setNote(s.id, false, serviceErrorText(e, t))
  } finally {
    pending.value = { ...pending.value, [s.id]: false }
  }
}

function onCycleSaved(s: Service) {
  cycleOf.value = null
  replaceService(s)
  setNote(s.id, true, t('services.cycleSaved', { name: s.name, cycle: cycleText(s.cycleMs, t, locale.value) }))
}

function jump(id: string) {
  const el = document.getElementById(id)
  el?.scrollIntoView?.({ behavior: 'smooth', block: 'start' })
  el?.focus?.({ preventScroll: true })
}

const badge = (s: Service) => serviceBadge(s)
const cycle = (ms: number | null | undefined) => cycleText(ms, t, locale.value)
const ts = (v: string | null | undefined) => tsText(v, locale.value)
const lag = (ms: number | null | undefined) => durationText(ms, t)
const pctText = (p: number) => p.toLocaleString(locale.value, { maximumFractionDigits: 1 }) + ' %'
const more = (shown: number, total: number) => (total > shown ? t('services.more', { shown, total }) : '')
</script>

<template>
  <section class="admin-page svc-page" aria-labelledby="svc-title">
    <div class="mod-head">
      <h1 id="svc-title">{{ t('admin.nav.adminServices') }}</h1>
      <span class="adm-actions">
        <span v-if="health?.checkedAt" class="muted svc-checked">{{ t('services.checkedAt', { time: ts(health.checkedAt) }) }}</span>
        <button type="button" class="edit-btn" data-action="refresh" :disabled="busy" @click="refresh">{{ t('services.refresh') }}</button>
      </span>
    </div>
    <p class="muted adm-hint">{{ t('services.hint') }}</p>
    <p v-if="forbidden" class="alert alert-error" role="alert">{{ t('admin.forbidden') }}</p>

    <div v-if="sites.length > 1" class="edit-field ds-site">
      <label for="svc-site">{{ t('nav.site') }}</label>
      <select id="svc-site" v-model="site">
        <option value="all">{{ t('nav.allSites') }}</option>
        <option v-for="s in sites" :key="s.id" :value="String(s.id)">{{ '   '.repeat(s.depth) + s.name }}</option>
      </select>
    </div>

    <!-- tiles -->
    <ul v-if="!readoutsOnly" class="svc-tiles" :aria-label="t('services.tilesLabel')">
      <li>
        <button type="button" class="svc-tile" data-tile="services" :class="{ 'is-alert': counts.services.problems > 0 }" @click="jump('svc-services')">
          <span class="svc-tile-label">{{ t('services.tile.services') }}</span>
          <span class="svc-tile-value">{{ !counts.services.total ? t('services.tile.noneVisible') : counts.services.problems ? t('services.tile.withProblem', { n: counts.services.problems }, counts.services.problems) : t('services.tile.allOk') }}</span>
        </button>
      </li>
      <li>
        <button type="button" class="svc-tile" data-tile="sources" :class="{ 'is-alert': counts.sources.total > 0 }" @click="jump('svc-sources')">
          <span class="svc-tile-label">{{ t('services.tile.sources') }}</span>
          <span class="svc-tile-value">{{ counts.sources.total ? counts.sources.total : t('services.noProblems') }}</span>
          <span v-if="counts.sources.total" class="svc-tile-sub">{{ t('services.tile.sourcesSub', { errors: counts.sources.errors, overdue: counts.sources.overdue }) }}</span>
        </button>
      </li>
      <li>
        <button type="button" class="svc-tile" data-tile="cleanData" :class="{ 'is-alert': counts.cleanData > 0 }" @click="jump('svc-clean')">
          <span class="svc-tile-label">{{ t('services.tile.cleanData') }}</span>
          <span class="svc-tile-value">{{ counts.cleanData ? t('services.tile.stuck', { n: counts.cleanData }, counts.cleanData) : t('services.noProblems') }}</span>
        </button>
      </li>
      <li>
        <button type="button" class="svc-tile" data-tile="calculations" :class="{ 'is-alert': counts.calculations > 0 }" @click="jump('svc-calcs')">
          <span class="svc-tile-label">{{ t('services.tile.calculations') }}</span>
          <span class="svc-tile-value">{{ counts.calculations ? t('services.tile.stuck', { n: counts.calculations }, counts.calculations) : t('services.noProblems') }}</span>
        </button>
      </li>
      <li>
        <button type="button" class="svc-tile" data-tile="reports" :class="{ 'is-alert': counts.reports > 0 }" @click="jump('svc-reports')">
          <span class="svc-tile-label">{{ t('services.tile.reports') }}</span>
          <span class="svc-tile-value">{{ counts.reports ? t('services.tile.late', { n: counts.reports }, counts.reports) : t('services.noProblems') }}</span>
        </button>
      </li>
    </ul>

    <!-- services -->
    <section v-if="!readoutsOnly" class="svc-section" aria-labelledby="svc-services">
      <h2 id="svc-services" class="adm-subtitle" tabindex="-1">{{ t('services.section.services') }}</h2>
      <p v-if="servicesState === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
      <div v-else-if="servicesState === 'error'" class="alert alert-error" role="alert">
        {{ t('modules.loadError') }}
        <button type="button" class="btn-link" @click="fetchServices">{{ t('modules.retry') }}</button>
      </div>
      <template v-else>
        <p v-if="!services.length" class="muted">{{ canWrite ? t('services.empty') : t('services.emptyReadOnly') }}</p>
        <div v-else class="mod-table-wrap">
          <table class="mod-table svc-table">
            <caption class="visually-hidden">{{ t('services.section.services') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('services.col.service') }}</th>
                <th scope="col">{{ t('services.col.state') }}</th>
                <th scope="col">{{ t('services.col.lastReport') }}</th>
                <th scope="col">{{ t('services.col.cycle') }}</th>
                <th scope="col">{{ t('services.col.threads') }}</th>
                <th scope="col">{{ t('services.col.enabled') }}</th>
                <th v-if="canWrite" scope="col"><span class="visually-hidden">{{ t('services.col.actions') }}</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="s in services" :key="s.id" class="svc-row" :class="{ 'adm-disabled': s.enabled === false }" :data-id="s.id">
                <th scope="row">
                  <span class="svc-name">{{ s.name }}</span>
                  <span v-if="s.classLabel || s.className" class="muted obj-recalc-path">{{ s.classLabel || s.className }}</span>
                  <!-- tender point 14: the command loop of a JENotifier instance (heartbeat) -->
                  <span v-if="notifierInfo(s)" class="svc-notifier adm-block" :data-notifier="notifierInfo(s)!.state">
                    <span class="mod-badge" :class="notifierInfo(s)!.state === 'reachable' ? 'is-done' : notifierInfo(s)!.state === 'unseen' ? 'is-unknown' : 'is-overdue'">{{ t('services.notifier.' + notifierInfo(s)!.state) }}</span>
                    <span v-if="notifierInfo(s)!.isDefault" class="mod-badge">{{ t('services.notifier.default') }}</span>
                    <span v-if="notifierInfo(s)!.lastSeen" class="muted adm-small">{{ t('services.notifier.lastSeen', { time: ts(notifierInfo(s)!.lastSeen) }) }}</span>
                    <span v-if="notifierInfo(s)!.host" class="muted adm-small adm-block">{{ t('services.notifier.host', { host: notifierInfo(s)!.host }) }}</span>
                    <span v-if="notifierInfo(s)!.drivers.length" class="muted adm-small adm-block">{{ t('services.notifier.drivers', { drivers: notifierInfo(s)!.drivers.join(', ') }) }}</span>
                    <span v-if="notifierInfo(s)!.version" class="muted adm-small adm-block">{{ t('services.notifier.version', { version: notifierInfo(s)!.version }) }}</span>
                  </span>
                </th>
                <td>
                  <span class="mod-badge svc-state" :class="badge(s).cls" :data-state="badge(s).key" :title="badge(s).key === 'unused' ? t('services.unusedHint') : undefined">{{ t('services.state.' + badge(s).key) }}</span>
                  <span v-if="s.stateSince && badge(s).key !== 'none'" class="muted adm-reason-line">{{ t('services.since', { time: ts(s.stateSince) }) }}</span>
                </td>
                <td class="nowrap">{{ ts(s.lastReport) }}</td>
                <td class="nowrap">{{ cycle(s.cycleMs) }}</td>
                <td class="adm-num">{{ s.maxThreads ?? '–' }}</td>
                <td>{{ s.enabled === false ? t('services.no') : t('services.yes') }}</td>
                <td v-if="canWrite" class="ds-actions">
                  <span class="adm-actions">
                    <button
                      type="button"
                      class="edit-btn is-small"
                      data-action="enabled"
                      :disabled="pending[s.id]"
                      :aria-label="t(s.enabled === false ? 'services.enableOf' : 'services.disableOf', { name: s.name })"
                      @click="toggleEnabled(s)"
                    >
                      {{ s.enabled === false ? t('services.enable') : t('services.disable') }}
                    </button>
                    <button
                      type="button"
                      class="edit-btn is-small"
                      data-action="cycle"
                      :disabled="pending[s.id]"
                      :aria-label="t('services.changeCycleOf', { name: s.name })"
                      @click="cycleOf = s"
                    >
                      {{ t('services.changeCycle') }}
                    </button>
                  </span>
                  <span v-if="notes[s.id]" :class="notes[s.id].ok ? 'ds-note' : 'iso-field-error'" :role="notes[s.id].ok ? 'status' : 'alert'">{{ notes[s.id].text }}</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </section>

    <!-- problems of the data pipeline -->
    <p v-if="healthState === 'loading'" class="muted" role="status">{{ t('services.checking') }}</p>
    <div v-else-if="healthState === 'error'" class="alert alert-error" role="alert">
      {{ t('modules.loadError') }}
      <button type="button" class="btn-link" @click="fetchHealth">{{ t('modules.retry') }}</button>
    </div>

    <template v-if="healthState === 'ready'">
      <section class="svc-section" aria-labelledby="svc-sources">
        <h2 id="svc-sources" class="adm-subtitle" tabindex="-1">{{ t('services.section.sources') }}</h2>
        <p v-if="!items.sources.items.length" class="muted svc-none">{{ t('services.noProblems') }}</p>
        <div v-else class="mod-table-wrap">
          <table class="mod-table svc-problems" data-section="sources">
            <caption class="visually-hidden">{{ t('services.section.sources') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('datasources.col.source') }}</th>
                <th scope="col">{{ t('datasources.col.state') }}</th>
                <th scope="col">{{ t('datasources.col.lastRun') }}</th>
                <th scope="col">{{ t('datasources.col.channels') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="x in items.sources.items" :key="x.id" :data-id="x.id">
                <th scope="row">
                  <RouterLink :to="{ name: 'adminDataSources', params: { id: x.id } }">{{ x.name }}</RouterLink>
                  <span v-if="pathText(x.path)" class="muted obj-recalc-path" :title="pathText(x.path)">{{ shortPathText(x.path) }}</span>
                </th>
                <td>
                  <span class="mod-badge ds-state" :class="stateBadge(x.state).cls">{{ t('datasources.state.' + stateBadge(x.state).key) }}</span>
                  <span v-if="stateBadge(x.state).key === 'error' && x.message" class="ds-error-text">{{ x.message }}</span>
                </td>
                <td class="nowrap">{{ ts(x.lastRun) }}</td>
                <td class="nowrap ds-channels">
                  <span v-if="x.overdueChannels" class="ds-overdue">{{ t('datasources.channelsOverdue', { n: x.overdueChannels }) }}</span>
                  <span v-if="x.withoutTarget" class="ds-without">{{ t('datasources.channelsWithoutTarget', { n: x.withoutTarget }) }}</span>
                  <span v-if="x.lastFailedFile" class="ds-failed" :title="ts(x.lastFailedFile)">{{ t('datasources.failedFilesBadge') }}</span>
                  <span v-if="!x.overdueChannels && !x.withoutTarget && !x.lastFailedFile">–</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="more(items.sources.items.length, items.sources.total)" class="muted">{{ more(items.sources.items.length, items.sources.total) }}</p>
      </section>

      <section v-if="!readoutsOnly" class="svc-section" aria-labelledby="svc-clean">
        <h2 id="svc-clean" class="adm-subtitle" tabindex="-1">{{ t('services.section.cleanData') }}</h2>
        <p v-if="!items.cleanData.items.length" class="muted svc-none">{{ t('services.noProblems') }}</p>
        <div v-else class="mod-table-wrap">
          <table class="mod-table svc-problems" data-section="cleanData">
            <caption class="visually-hidden">{{ t('services.section.cleanData') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('services.col.row') }}</th>
                <th scope="col">{{ t('services.col.rawLast') }}</th>
                <th scope="col">{{ t('services.col.cleanLast') }}</th>
                <th scope="col">{{ t('services.col.lag') }}</th>
                <th scope="col"><span class="visually-hidden">{{ t('services.col.actions') }}</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="x in items.cleanData.items" :key="x.id" :data-id="x.id">
                <th scope="row">
                  <RouterLink :to="{ name: 'adminObjects', params: { id: x.id } }">{{ x.name }}</RouterLink>
                  <span v-if="pathText(x.path)" class="muted obj-recalc-path" :title="pathText(x.path)">{{ shortPathText(x.path) }}</span>
                </th>
                <td class="nowrap">{{ ts(x.rawLast) }}</td>
                <td class="nowrap">{{ x.cleanLast ? ts(x.cleanLast) : t('services.noValues') }}</td>
                <td class="nowrap svc-lag">{{ lag(x.lagMs) }}</td>
                <td>
                  <button v-if="x.canWrite" type="button" class="edit-btn is-small" data-action="recalc" @click="recalc = { id: x.id, name: x.name }">{{ t('objects.recalc.button') }}</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="more(items.cleanData.items.length, items.cleanData.total)" class="muted">{{ more(items.cleanData.items.length, items.cleanData.total) }}</p>
      </section>

      <section v-if="!readoutsOnly" class="svc-section" aria-labelledby="svc-calcs">
        <h2 id="svc-calcs" class="adm-subtitle" tabindex="-1">{{ t('services.section.calculations') }}</h2>
        <p v-if="!items.calculations.items.length" class="muted svc-none">{{ t('services.noProblems') }}</p>
        <div v-else class="mod-table-wrap">
          <table class="mod-table svc-problems" data-section="calculations">
            <caption class="visually-hidden">{{ t('services.section.calculations') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('services.col.calculation') }}</th>
                <th scope="col">{{ t('services.col.inputsLast') }}</th>
                <th scope="col">{{ t('services.col.outputs') }}</th>
                <th scope="col">{{ t('services.col.lag') }}</th>
                <th scope="col"><span class="visually-hidden">{{ t('services.col.actions') }}</span></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="x in items.calculations.items" :key="x.id" :data-id="x.id">
                <th scope="row">
                  <RouterLink :to="{ name: 'adminObjects', params: { id: x.id } }">{{ x.name }}</RouterLink>
                  <span v-if="pathText(x.path)" class="muted obj-recalc-path" :title="pathText(x.path)">{{ shortPathText(x.path) }}</span>
                </th>
                <td class="nowrap">{{ ts(x.inputsLast) }}</td>
                <td>
                  <ul class="ds-target-list">
                    <li v-for="o in x.outputs ?? []" :key="o.id">
                      <RouterLink :to="{ name: 'adminObjects', params: { id: o.id } }">{{ o.name }}</RouterLink>:
                      {{ o.last ? ts(o.last) : t('services.noValues') }}
                    </li>
                  </ul>
                </td>
                <td class="nowrap svc-lag">{{ lag(x.lagMs) }}</td>
                <td>
                  <button v-if="x.canWrite" type="button" class="edit-btn is-small" data-action="recalc" @click="recalc = { id: x.id, name: x.name }">{{ t('objects.recalc.button') }}</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="more(items.calculations.items.length, items.calculations.total)" class="muted">{{ more(items.calculations.items.length, items.calculations.total) }}</p>
      </section>

      <section v-if="!readoutsOnly" class="svc-section" aria-labelledby="svc-reports">
        <h2 id="svc-reports" class="adm-subtitle" tabindex="-1">{{ t('services.section.reports') }}</h2>
        <p v-if="!items.reports.items.length" class="muted svc-none">{{ t('services.noProblems') }}</p>
        <div v-else class="mod-table-wrap">
          <table class="mod-table svc-problems" data-section="reports">
            <caption class="visually-hidden">{{ t('services.section.reports') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('services.col.report') }}</th>
                <th scope="col">{{ t('services.col.schedule') }}</th>
                <th scope="col">{{ t('services.col.overdueSince') }}</th>
                <th scope="col">{{ t('services.col.lastOutput') }}</th>
                <th scope="col">{{ t('services.col.failed') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="x in items.reports.items" :key="x.id" :data-id="x.id">
                <th scope="row">
                  <RouterLink :to="{ name: 'reports', query: { id: String(x.id) } }">{{ x.name }}</RouterLink>
                  <span v-if="pathText(x.path)" class="muted obj-recalc-path" :title="pathText(x.path)">{{ shortPathText(x.path) }}</span>
                </th>
                <td>{{ scheduleLabel(x.schedule, t) || '–' }}</td>
                <td class="nowrap" :class="{ 'ds-overdue': !!x.overdueSince }">{{ x.overdueSince ? ts(x.overdueSince) : '–' }}</td>
                <td class="nowrap">{{ x.lastOutput ? ts(x.lastOutput) : t('services.noOutput') }}</td>
                <td>
                  <ul v-if="x.failedRequests?.length" class="ds-target-list">
                    <li v-for="(f, i) in x.failedRequests" :key="i">
                      {{ f.period || '–' }} <span class="muted">({{ t('services.requestedAt', { time: ts(f.requestedAt) }) }})</span>
                      <span v-if="f.message" class="ds-error-text">{{ f.message }}</span>
                    </li>
                  </ul>
                  <template v-else>–</template>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="more(items.reports.items.length, items.reports.total)" class="muted">{{ more(items.reports.items.length, items.reports.total) }}</p>
      </section>
    </template>

    <!-- disk space (Sys Admin) -->
    <section v-if="!readoutsOnly && servicesState === 'ready' && diskRaw" class="svc-section" aria-labelledby="svc-disk">
      <h2 id="svc-disk" class="adm-subtitle" tabindex="-1">{{ t('services.section.disk') }}</h2>
      <p class="muted adm-hint">{{ t('services.diskHint') }}</p>
      <p v-if="!disk.length" class="muted">{{ t('services.noDisk') }}</p>
      <div v-else class="mod-table-wrap">
        <table class="mod-table svc-disk">
          <caption class="visually-hidden">{{ t('services.section.disk') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('services.col.mount') }}</th>
              <th scope="col" class="adm-num">{{ t('services.col.size') }}</th>
              <th scope="col" class="adm-num">{{ t('services.col.free') }}</th>
              <th scope="col">{{ t('services.col.freePct') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="d in disk" :key="d.mount" :class="{ 'svc-disk-low': d.low }">
              <th scope="row">
                {{ d.mount }}
                <span v-if="d.name && d.name !== d.mount" class="muted obj-recalc-path">{{ d.name }}</span>
              </th>
              <td class="adm-num nowrap">{{ bytesText(d.totalBytes, locale) }}</td>
              <td class="adm-num nowrap">{{ bytesText(d.freeBytes, locale) }}</td>
              <td class="svc-free">
                <span class="svc-bar" aria-hidden="true"><span class="svc-bar-fill" :style="{ width: d.freePct + '%' }"></span></span>
                <span class="svc-pct">{{ pctText(d.freePct) }}</span>
                <span v-if="d.low" class="visually-hidden">{{ t('services.diskLow') }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <CycleDialog v-if="cycleOf" :service="cycleOf" @close="cycleOf = null" @saved="onCycleSaved" @conflict="onConflict(cycleOf!.id)" />
    <RecalcDialog v-if="recalc" :object-id="recalc.id" :name="recalc.name" @close="recalc = null" />
  </section>
</template>
