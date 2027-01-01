<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadCo2Site, loadCo2Sites, saveFactors, setCountsToTotal, setMedium, setMediumBulk, type Co2Row, type Co2Site, type Co2SiteSummary, type EmissionFactor, type SetupResult } from '../api/co2'
import { co2ErrorText, dayText, factorValueText, isSetupCandidate, mediumLabel, mediumOptions, statusBadge, suggestionWrite, todayDay, valueAt } from '../co2/co2'
import FactorDialog from '../components/co2/FactorDialog.vue'
import SetupDialog from '../components/co2/SetupDialog.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import PageToolbar from '../components/page/PageToolbar.vue'
import SiteSelect from '../components/page/SiteSelect.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import type { BadgeVariant } from '../components/page/badge'
import { useSingleSite } from '../nav/useSingleSite'
import { useBusy } from '../edit/edit'
import { useAdminStore } from '../stores/admin'
import { useAuthStore } from '../stores/auth'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/admin.css'

/*
 * "Verwaltung → CO₂-Faktoren" (R17, docs/CO2-TARGETS.md 3): per site the factor table (medium, name, source, values
 * with "gültig ab", conflicts), the consumption rows with medium, unit, "Zählt zur Summe", factor (table or own,
 * link to the object form) and status, the wizard "CO₂-Zeilen anlegen …" (preview → run) and "Faktoren aus
 * Aktionsplänen übernehmen" when plan media have a factor the table lacks. The medium is a select on writable rows;
 * rows without one are listed with the suggestion from their name or folder ("Zeilen ohne Medium", tick and take
 * over). The top bar's site is the default.
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const admin = useAdminStore()
const { busy, run } = useBusy()

const sites = shallowRef<Co2SiteSummary[]>([])
const sitesState = ref<'loading' | 'ready' | 'error'>('loading')
/* single-site page (design system 5): the sites of the CO₂ list, linked with the top bar picker, never empty */
const { site: siteId, options: siteOptions } = useSingleSite(() =>
  sites.value.map((s) => ({ id: s.id, name: `${s.name} (${t('co2.siteCounts', { factors: s.factors, rows: s.co2Rows })})`, path: s.name, depth: 0 })),
)
const data = shallowRef<Co2Site | null>(null)
const state = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const message = ref<{ ok: boolean; text: string; lines?: string[] } | null>(null)
const pendingRow = ref<Record<number, boolean>>({})

const forbidden = computed(() => admin.loaded && !admin.visible)
const today = todayDay()

async function fetchSites() {
  sitesState.value = 'loading'
  try {
    sites.value = await loadCo2Sites(auth.http, locale.value)
    sitesState.value = 'ready'
  } catch {
    sitesState.value = 'error'
  }
}

let seq = 0
async function fetchSite() {
  const id = siteId.value
  if (id === null) {
    data.value = null
    state.value = 'idle'
    return
  }
  const current = ++seq
  if (!data.value || data.value.site.id !== id) state.value = 'loading'
  try {
    const answer = await loadCo2Site(auth.http, id, locale.value)
    if (current !== seq) return
    data.value = answer
    state.value = 'ready'
  } catch {
    if (current === seq) state.value = 'error'
  }
}

watch(siteId, () => {
  message.value = null
  selected.value = new Set()
  unticked.value = new Set()
  void fetchSite()
})
/* design system 11: status of a consumption row as badge variant */
const STATUS_VARIANT: Record<string, BadgeVariant> = { OK: 'ok', MISSING: 'warn', CHANGED: 'info', NESTED: 'warn' }
const statusVariant = (status: string | null | undefined): BadgeVariant => STATUS_VARIANT[statusBadge(status).key] ?? 'neutral'
watch(locale, () => {
  void fetchSites()
  void fetchSite()
})

onMounted(() => {
  void admin.load()
  void fetchSites()
})

/* ---------- factors ---------- */
const factors = computed(() => data.value?.factors ?? [])
const factorById = computed(() => new Map(factors.value.map((f) => [f.id, f])))
const editing = ref<{ factor: EmissionFactor | null } | null>(null)

function currentValue(f: EmissionFactor) {
  return valueAt(f.values, today)
}

function onFactorSaved(name: string) {
  editing.value = null
  message.value = { ok: true, text: t('co2.dialog.saved', { name }) }
  void fetchSite()
  void fetchSites()
}

/* ---------- plan suggestions ---------- */
const suggestions = computed(() => data.value?.planSuggestions ?? [])

async function takeSuggestions() {
  const id = siteId.value
  if (id === null || !suggestions.value.length) return
  message.value = null
  await run(async () => {
    try {
      const year = new Date().getFullYear()
      const writes = suggestions.value.map((s) => suggestionWrite(s, year, t('co2.suggestions.source', { plan: s.planName || s.mediumName })))
      await saveFactors(auth.http, id, writes, locale.value)
      message.value = { ok: true, text: t('co2.suggestions.taken', { n: writes.length }) }
      void fetchSites()
      await fetchSite()
    } catch (e) {
      message.value = { ok: false, text: co2ErrorText(e, t) }
    }
  })
}

/* ---------- rows ---------- */
const rows = computed(() => data.value?.rows ?? [])
const selected = ref<Set<number>>(new Set())

function toggleSelected(r: Co2Row, on: boolean) {
  const next = new Set(selected.value)
  if (on) next.add(r.id)
  else next.delete(r.id)
  selected.value = next
}

async function toggleCounts(r: Co2Row, input: HTMLInputElement) {
  const value = input.checked
  if (pendingRow.value[r.id]) return
  pendingRow.value = { ...pendingRow.value, [r.id]: true }
  message.value = null
  try {
    await setCountsToTotal(auth.http, r.id, value, locale.value)
    if (data.value) data.value = { ...data.value, rows: data.value.rows.map((x) => (x.id === r.id ? { ...x, countsToTotal: value } : x)) }
    message.value = { ok: true, text: t('co2.rows.countsSaved', { name: r.name }) }
    /* the NESTED warnings depend on the other rows */
    void fetchSite()
  } catch (e) {
    message.value = { ok: false, text: co2ErrorText(e, t) }
    /* the switch shows the stored state again */
    input.checked = !value
  } finally {
    pendingRow.value = { ...pendingRow.value, [r.id]: false }
  }
}

function factorText(r: Co2Row): string {
  const f = r.factorId !== null ? factorById.value.get(r.factorId) : undefined
  const name = f ? f.name || mediumLabel(f.medium, t) : r.factorId !== null ? String(r.factorId) : null
  if (!name) return '–'
  return r.factorReason === 'OVERRIDE' ? t('co2.rows.factorOverride', { name }) : t('co2.rows.factorTable', { name })
}

/* ---------- media ---------- */
const media = computed(() => mediumOptions(t))
const withoutMedium = computed(() => rows.value.filter((r) => !r.medium))
/* rows the suggestion can be taken over for; all ticked unless unticked */
const proposals = computed(() => withoutMedium.value.filter((r) => r.suggestedMedium && r.canWrite))
const unticked = ref<Set<number>>(new Set())
const takeRows = computed(() => proposals.value.filter((r) => !unticked.value.has(r.id)))

function toggleTake(r: Co2Row, on: boolean) {
  const next = new Set(unticked.value)
  if (on) next.delete(r.id)
  else next.add(r.id)
  unticked.value = next
}

async function changeMedium(r: Co2Row, select: HTMLSelectElement) {
  const value = select.value
  if (!value || value === r.medium || pendingRow.value[r.id]) return
  pendingRow.value = { ...pendingRow.value, [r.id]: true }
  message.value = null
  try {
    await setMedium(auth.http, r.id, value, locale.value)
    message.value = { ok: true, text: t('co2.rows.mediumSaved', { name: r.name, medium: mediumLabel(value, t) }) }
    /* status, factor and the nested warnings follow the medium */
    await fetchSite()
  } catch (e) {
    message.value = { ok: false, text: co2ErrorText(e, t) }
    select.value = r.medium ?? ''
  } finally {
    pendingRow.value = { ...pendingRow.value, [r.id]: false }
  }
}

async function takeMedia() {
  const id = siteId.value
  const items = takeRows.value.map((r) => ({ rowId: r.id, medium: r.suggestedMedium as string }))
  if (id === null || !items.length) return
  message.value = null
  await run(async () => {
    try {
      await setMediumBulk(auth.http, id, items, locale.value)
      message.value = { ok: true, text: t('co2.media.taken', { n: items.length }) }
      unticked.value = new Set()
      await fetchSite()
    } catch (e) {
      message.value = { ok: false, text: co2ErrorText(e, t) }
    }
  })
}

const statusText = (status: string) => t('co2.status.' + statusBadge(status).key)
const statusHint = (status: string) => t('co2.statusHint.' + statusBadge(status).key) || undefined

/* ---------- wizard ---------- */
const setupOpen = ref(false)
const candidates = computed(() => rows.value.filter((r) => isSetupCandidate(r.status)))
const setupIds = computed(() => [...selected.value])

function onSetupDone(result: SetupResult) {
  setupOpen.value = false
  const names = new Map(rows.value.map((r) => [r.id, r.name]))
  message.value = {
    ok: result.failed.length === 0,
    text: t('co2.setup.done', { created: result.created, updated: result.updated, skipped: result.skipped }),
    lines: result.failed.map((f) => t('co2.setup.failed', { name: names.get(f.rowId) ?? String(f.rowId), message: f.message })),
  }
  selected.value = new Set()
  void fetchSite()
  void fetchSites()
}
</script>

<template>
  <section class="admin-page co2-page" aria-labelledby="co2-title">
    <PageHeader :title="t('admin.nav.adminCo2')" title-id="co2-title" :description="t('co2.description')">
      <template v-if="state === 'ready' && data?.canEditFactors" #primary>
        <button type="button" class="btn btn-primary co2-new-factor" :disabled="busy" @click="editing = { factor: null }">{{ t('co2.factors.new') }}</button>
      </template>
    </PageHeader>
    <ErrorState v-if="forbidden" :retry="false">{{ t('admin.forbidden') }}</ErrorState>

    <LoadingState v-if="sitesState === 'loading'" />
    <ErrorState v-else-if="sitesState === 'error'" @retry="fetchSites">{{ t('modules.loadError') }}</ErrorState>
    <EmptyState v-else-if="!sites.length" kind="noRight">{{ t('co2.noSites') }}</EmptyState>
    <template v-else>
      <PageToolbar :label="t('modules.filters')">
        <SiteSelect id="co2-site" v-model="siteId" :options="siteOptions" :label="t('co2.site')" />
      </PageToolbar>
      <p class="muted adm-hint">{{ t('co2.hint') }}</p>

      <div v-if="message" class="alert edit-result co2-message" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">
        {{ message.text }}
        <ul v-if="message.lines?.length" class="co2-message-lines">
          <li v-for="(line, i) in message.lines" :key="i">{{ line }}</li>
        </ul>
      </div>

      <LoadingState v-if="state === 'loading'" />
      <ErrorState v-else-if="state === 'error'" @retry="fetchSite">{{ t('modules.loadError') }}</ErrorState>
      <template v-else-if="state === 'ready' && data">
        <!-- plan media with an own factor whose medium the table lacks -->
        <section v-if="suggestions.length" class="co2-suggestions" aria-labelledby="co2-sugg-title">
          <h2 id="co2-sugg-title">{{ t('co2.suggestions.title') }}</h2>
          <p class="muted">{{ t('co2.suggestions.hint') }}</p>
          <ul>
            <li v-for="s in suggestions" :key="(s.planId ?? '') + s.mediumId">
              {{ t('co2.suggestions.line', { plan: s.planName || '–', medium: s.mediumName, dataMedium: mediumLabel(s.dataMedium, t), value: factorValueText(s.co2 * 1000, locale) }) }}
            </li>
          </ul>
          <button v-if="data.canEditFactors" type="button" class="btn btn-secondary co2-take" :disabled="busy" @click="takeSuggestions">{{ t('co2.suggestions.take') }}</button>
        </section>

        <!-- factor table -->
        <section class="co2-factors" aria-labelledby="co2-factors-title">
          <h2 id="co2-factors-title">{{ t('co2.factors.title') }}</h2>
          <EmptyState v-if="!factors.length">
            {{ t('co2.factors.empty') }}
            <template v-if="data.canEditFactors" #action>
              <button type="button" class="btn btn-secondary" :disabled="busy" @click="editing = { factor: null }">{{ t('co2.factors.new') }}</button>
            </template>
          </EmptyState>
          <div v-else class="mod-table-wrap">
            <table class="mod-table co2-factor-table">
              <caption class="visually-hidden">{{ t('co2.factors.title') }}</caption>
              <thead>
                <tr>
                  <th scope="col">{{ t('co2.factors.col.medium') }}</th>
                  <th scope="col">{{ t('co2.factors.col.name') }}</th>
                  <th scope="col">{{ t('co2.factors.col.source') }}</th>
                  <th scope="col" class="num">{{ t('co2.factors.col.current') }}</th>
                  <th scope="col">{{ t('co2.factors.col.values') }}</th>
                  <th scope="col"><span class="visually-hidden">{{ t('co2.factors.col.actions') }}</span></th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="f in factors" :key="f.id" class="co2-factor" :data-id="f.id">
                  <th scope="row">
                    {{ mediumLabel(f.medium, t) }}
                    <StatusBadge v-if="f.conflict" variant="warn" class="co2-conflict" :title="t('co2.factors.conflictHint')">{{ t('co2.factors.conflict') }}</StatusBadge>
                  </th>
                  <td>{{ f.name || '–' }}</td>
                  <td>{{ f.source || '–' }}</td>
                  <td class="num nowrap">
                    <template v-if="currentValue(f)">{{ factorValueText(currentValue(f)!.value, locale) }}</template>
                    <span v-else class="muted">{{ t('co2.factors.none') }}</span>
                  </td>
                  <td>
                    <ul class="co2-value-list">
                      <li v-for="v in f.values" :key="v.validFrom">{{ t('co2.factors.validFrom', { date: dayText(v.validFrom, locale) }) }}: {{ factorValueText(v.value, locale) }}</li>
                    </ul>
                  </td>
                  <td>
                    <button v-if="f.canWrite" type="button" class="btn btn-secondary btn-sm" data-action="edit-factor" :disabled="busy" :aria-label="t('co2.factors.editOf', { name: f.name || mediumLabel(f.medium, t) })" @click="editing = { factor: f }">
                      {{ t('co2.factors.edit') }}
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-if="factors.some((f) => f.conflict)" class="muted">{{ t('co2.factors.conflictHint') }}</p>
        </section>

        <!-- rows without a medium, with the suggestions from name or folder -->
        <section v-if="withoutMedium.length" class="co2-media" aria-labelledby="co2-media-title">
          <h2 id="co2-media-title">{{ t('co2.media.title') }}</h2>
          <p class="muted">{{ t('co2.media.hint') }}</p>
          <p class="co2-media-summary">{{ t('co2.media.summary', { without: withoutMedium.length, suggested: withoutMedium.filter((r) => r.suggestedMedium).length }) }}</p>
          <template v-if="proposals.length">
            <ul class="co2-media-list">
              <li v-for="r in proposals" :key="r.id" class="co2-media-item" :data-id="r.id">
                <label>
                  <input
                    type="checkbox"
                    class="co2-media-take"
                    :checked="!unticked.has(r.id)"
                    :disabled="busy"
                    :aria-label="t('co2.media.takeOf', { name: r.name })"
                    @change="toggleTake(r, ($event.target as HTMLInputElement).checked)"
                  />
                  <span>{{ r.name }}</span>
                  <span v-if="r.path" class="muted co2-path-inline">{{ r.path }}</span>
                  <span aria-hidden="true">→</span>
                  <strong>{{ mediumLabel(r.suggestedMedium, t) }}</strong>
                </label>
              </li>
            </ul>
            <button type="button" class="btn btn-secondary co2-media-apply" :disabled="busy || !takeRows.length" @click="takeMedia">
              {{ t('co2.media.take', { n: takeRows.length }) }}
            </button>
          </template>
        </section>

        <!-- consumption rows -->
        <section class="co2-rows" aria-labelledby="co2-rows-title">
          <div class="co2-section-head">
            <h2 id="co2-rows-title">{{ t('co2.rows.title') }}</h2>
            <button type="button" class="btn btn-secondary co2-setup" :disabled="busy || (!selected.size && !candidates.length)" @click="setupOpen = true">
              {{ selected.size ? t('co2.setup.buttonSelected', { n: selected.size }) : t('co2.setup.button') }}
            </button>
          </div>
          <EmptyState v-if="!rows.length">{{ t('co2.rows.empty') }}</EmptyState>
          <div v-else class="mod-table-wrap">
            <table class="mod-table co2-row-table">
              <caption class="visually-hidden">{{ t('co2.rows.title') }}</caption>
              <thead>
                <tr>
                  <th scope="col"><span class="visually-hidden">{{ t('co2.rows.col.select') }}</span></th>
                  <th scope="col">{{ t('co2.rows.col.row') }}</th>
                  <th scope="col">{{ t('co2.rows.col.medium') }}</th>
                  <th scope="col">{{ t('co2.rows.col.unit') }}</th>
                  <th scope="col">{{ t('co2.rows.col.counts') }}</th>
                  <th scope="col">{{ t('co2.rows.col.factor') }}</th>
                  <th scope="col">{{ t('co2.rows.col.status') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="r in rows" :key="r.id" class="co2-row" :data-id="r.id" :data-status="r.status">
                  <td>
                    <input
                      v-if="isSetupCandidate(r.status)"
                      type="checkbox"
                      class="co2-select"
                      :checked="selected.has(r.id)"
                      :aria-label="t('co2.rows.selectOf', { name: r.name })"
                      @change="toggleSelected(r, ($event.target as HTMLInputElement).checked)"
                    />
                  </td>
                  <th scope="row">
                    <RouterLink :to="{ name: 'adminObjects', params: { id: r.id } }">{{ r.name }}</RouterLink>
                    <span v-if="r.path" class="muted co2-path">{{ r.path }}</span>
                  </th>
                  <td>
                    <select
                      v-if="r.canWrite"
                      class="co2-medium"
                      :value="r.medium ?? ''"
                      :disabled="pendingRow[r.id] || busy"
                      :aria-label="t('co2.rows.mediumOf', { name: r.name })"
                      @change="changeMedium(r, $event.target as HTMLSelectElement)"
                    >
                      <option v-if="!r.medium" value="" disabled>{{ t('co2.rows.mediumChoose') }}</option>
                      <option v-for="m in media" :key="m.value" :value="m.value">{{ m.label }}</option>
                    </select>
                    <template v-else>{{ mediumLabel(r.medium, t) }}</template>
                    <span v-if="r.suggestedMedium" class="muted co2-suggested">{{ t('co2.rows.suggested', { medium: mediumLabel(r.suggestedMedium, t) }) }}</span>
                  </td>
                  <td>{{ r.unit ?? '–' }}</td>
                  <td>
                    <label class="co2-switch">
                      <input
                        type="checkbox"
                        role="switch"
                        class="co2-counts"
                        :checked="r.countsToTotal"
                        :disabled="pendingRow[r.id] || !r.canWrite"
                        :aria-label="t('co2.rows.countsOf', { name: r.name })"
                        @change="toggleCounts(r, $event.target as HTMLInputElement)"
                      />
                    </label>
                  </td>
                  <td>
                    <span class="co2-factor-text">{{ factorText(r) }}</span>
                    <RouterLink
                      v-if="r.dataId !== null"
                      :to="{ name: 'adminObjects', params: { id: r.dataId } }"
                      class="co2-override"
                      :aria-label="t('co2.rows.changeOverrideOf', { name: r.name })"
                    >
                      {{ t('co2.rows.changeOverride') }}
                    </RouterLink>
                  </td>
                  <td>
                    <StatusBadge :variant="statusVariant(r.status)" class="co2-status" :title="statusHint(r.status)">{{ statusText(r.status) }}</StatusBadge>
                    <StatusBadge v-if="r.nested && r.status !== 'NESTED'" :variant="statusVariant('NESTED')" class="co2-nested" :title="statusHint('NESTED')">{{ statusText('NESTED') }}</StatusBadge>
                    <RouterLink v-if="r.co2RowId !== null" :to="{ name: 'adminObjects', params: { id: r.co2RowId } }" class="co2-row-link">{{ t('co2.rows.co2Row') }}</RouterLink>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>
      </template>
    </template>

    <FactorDialog v-if="editing && siteId !== null" :site-id="siteId" :factor="editing.factor" @close="editing = null" @saved="onFactorSaved" />
    <SetupDialog v-if="setupOpen && siteId !== null" :site-id="siteId" :row-ids="setupIds" :rows="rows" @close="setupOpen = false" @done="onSetupDone" />
  </section>
</template>

<style scoped>
.co2-page section {
  margin-top: var(--space-5);
}
.co2-section-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
  margin-bottom: var(--space-2);
}
.co2-page h2 {
  font-size: var(--font-md);
  margin: 0;
}
.co2-value-list {
  list-style: none;
  margin: 0;
  padding: 0;
}
.co2-path {
  display: block;
  font-weight: 400;
  font-size: var(--font-sm);
}
.co2-override,
.co2-row-link {
  margin-left: 0.5rem;
  font-size: var(--font-sm);
}
.co2-conflict,
.co2-nested {
  margin-left: 0.4rem;
}
.co2-suggestions {
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  padding: 0.75rem 1rem;
}
.co2-media {
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  padding: 0.75rem 1rem;
}
.co2-media-list {
  list-style: none;
  margin: 0.5rem 0 0.75rem;
  padding: 0;
  max-height: 18rem;
  overflow-y: auto;
}
.co2-media-item label {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 0.4rem;
  padding: 0.15rem 0;
}
.co2-path-inline {
  font-size: var(--font-sm);
}
.co2-medium {
  font: inherit;
  font-size: var(--font-base);
  padding: 0.3rem 0.4rem;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  color: var(--text);
}
.co2-suggested {
  display: block;
  font-size: var(--font-sm);
}
.co2-message-lines {
  margin: 0.25rem 0 0;
  padding-left: 1.25rem;
}
</style>
