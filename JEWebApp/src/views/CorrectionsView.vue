<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { downloadCorrections, loadCorrections, type CorrectionEntry } from '../api/corrections'
import { tsText } from '../admin/objects'
import {
  CORRECTION_KINDS,
  CORRECTION_SOURCES,
  correctionList,
  correctionsExportPath,
  correctionsQuery,
  defaultCorrectionFilter,
  exportFileName,
  kindText,
  PAGE_SIZE,
  pageCount,
  periodCheck,
  sourceKey,
  sourceText,
  valueText,
  type CorrectionFilter,
  type ExportFormat,
} from '../corrections/corrections'
import { saveBlob } from '../iso/download'
import { effectiveSite, siteChoices } from '../nav/catalog'
import { useAuthStore } from '../stores/auth'
import { useNavigationStore } from '../stores/navigation'
import { useNavPrefsStore } from '../stores/navPrefs'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/corrections.css'

/*
 * "Betrieb → Korrekturen" (R11, docs/CORRECTIONS.md): the recorded changes of measured values of all readable rows
 * below a site (the top bar's site is the default) in a period of the change (default: the last 90 days), filtered
 * by user, kind, source and a search text; newest change first, 50 per page. "CSV" and "Excel" export all matching
 * entries with the same filters.
 */

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const nav = useNavigationStore()
const prefs = useNavPrefsStore()

const sites = computed(() => siteChoices(nav.data, locale.value))
const filter = ref<CorrectionFilter>(defaultCorrectionFilter(effectiveSite(prefs.site, nav.data)))
const siteValue = computed({
  get: () => String(filter.value.site),
  set: (v: string) => (filter.value = { ...filter.value, site: v === 'all' ? 'all' : Number(v) }),
})
/* the top bar's site changes the filter (as the other pages) */
watch(
  () => effectiveSite(prefs.site, nav.data),
  (s) => (filter.value = { ...filter.value, site: s }),
)

const page = ref(0)
const entries = shallowRef<CorrectionEntry[]>([])
const total = ref(0)
/* the users with changes, offered in the user filter */
const users = shallowRef<string[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const range = computed(() => periodCheck(filter.value))
const pages = computed(() => pageCount(total.value))
let seq = 0

async function load() {
  if (range.value !== 'ok') return
  const current = ++seq
  state.value = 'loading'
  try {
    const answer = correctionList(await loadCorrections(auth.http, correctionsQuery(filter.value, locale.value, page.value)))
    if (current !== seq) return
    entries.value = answer.corrections
    total.value = answer.total
    if (answer.users?.length) users.value = answer.users
    state.value = 'ready'
  } catch {
    if (current === seq) state.value = 'error'
  }
}

/* text fields reload after a short pause, the other filters at once */
let timer: ReturnType<typeof setTimeout> | null = null
watch(
  () => JSON.stringify([filter.value.site, filter.value.from, filter.value.until, filter.value.kind, filter.value.source, locale.value]),
  () => {
    page.value = 0
    void load()
  },
)
watch(
  () => JSON.stringify([filter.value.user, filter.value.text]),
  () => {
    if (timer) clearTimeout(timer)
    timer = setTimeout(() => {
      page.value = 0
      void load()
    }, 300)
  },
)
onBeforeUnmount(() => {
  if (timer) clearTimeout(timer)
})
onMounted(load)

function go(to: number) {
  page.value = Math.min(Math.max(0, to), pages.value - 1)
  void load()
}

function resetFilter() {
  filter.value = defaultCorrectionFilter(filter.value.site)
}

/* ---- export ---- */
const exporting = ref<ExportFormat | null>(null)
const exportError = ref<string | null>(null)

async function doExport(format: ExportFormat) {
  if (exporting.value || range.value !== 'ok') return
  exporting.value = format
  exportError.value = null
  try {
    const blob = await downloadCorrections(auth.http, correctionsExportPath(filter.value, format, locale.value))
    saveBlob(blob, exportFileName(format, t('corrections.fileName')))
  } catch {
    exportError.value = t('corrections.exportError')
  } finally {
    exporting.value = null
  }
}

const ts = (v: string | null | undefined) => tsText(v, locale.value)
const value = (e: CorrectionEntry, v: unknown) => valueText(v, e.unit)
const shownFrom = computed(() => page.value * PAGE_SIZE + 1)
const shownTo = computed(() => page.value * PAGE_SIZE + entries.value.length)
const uid = 'corr'
</script>

<template>
  <section class="corr-page" :aria-labelledby="uid + '-title'">
    <div class="mod-head">
      <h1 :id="uid + '-title'">{{ t('corrections.title') }}</h1>
      <span class="corr-actions">
        <button type="button" class="edit-btn" data-export="csv" :disabled="!!exporting || range !== 'ok'" @click="doExport('csv')">
          {{ exporting === 'csv' ? t('corrections.exporting') : t('corrections.exportCsv') }}
        </button>
        <button type="button" class="edit-btn" data-export="xlsx" :disabled="!!exporting || range !== 'ok'" @click="doExport('xlsx')">
          {{ exporting === 'xlsx' ? t('corrections.exporting') : t('corrections.exportXlsx') }}
        </button>
      </span>
    </div>
    <p class="muted">{{ t('corrections.intro') }}</p>
    <p v-if="exportError" class="alert alert-error" role="alert">{{ exportError }}</p>

    <fieldset class="mod-filters corr-filters">
      <legend class="visually-hidden">{{ t('modules.filters') }}</legend>
      <div v-if="sites.length > 1" class="control">
        <label :for="uid + '-site'">{{ t('modules.site') }}</label>
        <select :id="uid + '-site'" v-model="siteValue">
          <option value="all">{{ t('modules.allSites') }}</option>
          <option v-for="s in sites" :key="s.id" :value="String(s.id)">{{ '   '.repeat(s.depth) + s.name }}</option>
        </select>
      </div>
      <div class="control">
        <label :for="uid + '-from'">{{ t('corrections.filter.from') }}</label>
        <input :id="uid + '-from'" v-model="filter.from" type="date" :max="filter.until || undefined" :aria-invalid="range !== 'ok'" :aria-describedby="uid + '-range'" />
      </div>
      <div class="control">
        <label :for="uid + '-until'">{{ t('corrections.filter.until') }}</label>
        <input :id="uid + '-until'" v-model="filter.until" type="date" :min="filter.from || undefined" :aria-invalid="range !== 'ok'" :aria-describedby="uid + '-range'" />
      </div>
      <div class="control">
        <label :for="uid + '-user'">{{ t('corrections.col.user') }}</label>
        <input :id="uid + '-user'" v-model="filter.user" type="text" autocomplete="off" :list="uid + '-users'" />
        <datalist :id="uid + '-users'">
          <option v-for="u in users" :key="u" :value="u" />
        </datalist>
      </div>
      <div class="control">
        <label :for="uid + '-kind'">{{ t('corrections.col.kind') }}</label>
        <select :id="uid + '-kind'" v-model="filter.kind">
          <option value="">{{ t('corrections.filter.all') }}</option>
          <option v-for="k in CORRECTION_KINDS" :key="k" :value="k">{{ kindText(k, t) }}</option>
        </select>
      </div>
      <div class="control">
        <label :for="uid + '-source'">{{ t('corrections.col.source') }}</label>
        <select :id="uid + '-source'" v-model="filter.source">
          <option value="">{{ t('corrections.filter.all') }}</option>
          <option v-for="s in CORRECTION_SOURCES" :key="s" :value="s">{{ t('corrections.source.' + sourceKey(s)) }}</option>
        </select>
      </div>
      <div class="control search">
        <label :for="uid + '-search'">{{ t('modules.search') }}</label>
        <input :id="uid + '-search'" v-model="filter.text" type="search" :placeholder="t('corrections.filter.searchPlaceholder')" />
      </div>
      <div class="control">
        <button type="button" class="edit-btn corr-reset" @click="resetFilter">{{ t('corrections.filter.reset') }}</button>
      </div>
      <p :id="uid + '-range'" class="iso-field-error corr-range-msg" role="status">
        <template v-if="range !== 'ok'">{{ t('corrections.filter.' + range) }}</template>
      </p>
    </fieldset>

    <p v-if="state === 'loading' && !entries.length" class="muted" role="status">{{ t('corrections.loading') }}</p>
    <div v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('corrections.loadError') }}
      <button type="button" class="btn-link" @click="load">{{ t('modules.retry') }}</button>
    </div>
    <p v-else-if="!entries.length" class="muted corr-empty">{{ t('corrections.empty') }}</p>
    <template v-else>
      <p class="mod-count" role="status">{{ t('corrections.count', { from: shownFrom, to: shownTo, total }) }}</p>
      <div class="mod-table-wrap">
        <table class="mod-table corr-table">
          <caption class="visually-hidden">{{ t('corrections.title') }}</caption>
          <thead>
            <tr>
              <th scope="col">{{ t('corrections.col.timestamp') }}</th>
              <th scope="col">{{ t('corrections.col.row') }}</th>
              <th scope="col">{{ t('corrections.col.kind') }}</th>
              <th scope="col" class="num">{{ t('corrections.col.oldValue') }}</th>
              <th scope="col" class="num">{{ t('corrections.col.newValue') }}</th>
              <th scope="col">{{ t('corrections.col.user') }}</th>
              <th scope="col">{{ t('corrections.col.changedAt') }}</th>
              <th scope="col">{{ t('corrections.col.reason') }}</th>
              <th scope="col">{{ t('corrections.col.source') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="e in entries" :key="e.id + ':' + e.changedAt">
              <td class="nowrap">{{ ts(e.timestamp) }}</td>
              <td>
                {{ e.rowName }}
                <span v-if="e.path" class="corr-path">{{ e.path }}</span>
              </td>
              <td><span class="mod-badge" :class="e.kind === 'DELETE' ? 'is-overdue' : 'is-dueSoon'">{{ kindText(e.kind, t) }}</span></td>
              <td class="num">{{ value(e, e.oldValue) }}</td>
              <td class="num">{{ e.kind === 'DELETE' ? '–' : value(e, e.newValue) }}</td>
              <td>{{ e.user || t('modules.none') }}</td>
              <td class="nowrap">{{ ts(e.changedAt) }}</td>
              <td class="corr-reason-text">{{ e.reason || t('modules.none') }}</td>
              <td>{{ sourceText(e.source, t, te) || t('modules.none') }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <nav v-if="pages > 1" class="corr-pager" :aria-label="t('corrections.pager.label')">
        <button type="button" class="edit-btn" data-page="prev" :disabled="page === 0 || state === 'loading'" @click="go(page - 1)">{{ t('corrections.pager.prev') }}</button>
        <span>{{ t('corrections.pager.page', { page: page + 1, pages }) }}</span>
        <button type="button" class="edit-btn" data-page="next" :disabled="page >= pages - 1 || state === 'loading'" @click="go(page + 1)">{{ t('corrections.pager.next') }}</button>
      </nav>
    </template>
  </section>
</template>
