<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import VChart from 'vue-echarts'
import { compareGroups, loadGroup, loadGroups, type Group, type GroupCompareKind, type GroupCompareResult, type GroupSummary } from '../api/groups'
import { echartsLocale } from '../analysis/echarts'
import { buildXlsxGrid } from '../analysis/fileExport'
import { fileName } from '../analysis/table'
import { co2ErrorText } from '../co2/co2'
import { compareCsv, deltaClass, deltaText, monthText, pctCell, statusText, valueText } from '../co2/compare'
import GroupEditor from '../components/groups/GroupEditor.vue'
import { groupChartOption, groupColor, groupExportGrid, groupYear, groupYearLabel, hasValues, MAX_COMPARE, MIN_COMPARE, shownUnit } from '../groups/groups'
import { saveBlob } from '../iso/download'
import { siteChoices } from '../nav/catalog'
import { useAuthStore } from '../stores/auth'
import { useNavigationStore } from '../stores/navigation'
import { useNavPrefsStore } from '../stores/navPrefs'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/allocations.css'

/*
 * "Analysen und Kennzahlen → Gruppenvergleich" (R19 part 2, docs/R19-ALLOCATION-GROUPS-SAVINGS.md 2.3/2.4): the groups
 * of an organisation or site, 2–8 of them compared per month (consumption or CO₂, absolute or per m²) with the
 * previous year as on the Zielvergleich page (running / incomplete months marked, not in the year row), CSV / XLSX
 * export, and the group editor (create, edit, sync, delete).
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const nav = useNavigationStore()
const prefs = useNavPrefsStore()

const sites = computed(() => siteChoices(nav.data, locale.value))
const scopeId = ref<string>('')
watch(
  () => [nav.data, prefs.site] as const,
  () => {
    if (scopeId.value) return
    if (typeof prefs.site === 'number') scopeId.value = String(prefs.site)
    else if (sites.value.length) scopeId.value = String(sites.value[0].id)
  },
  { immediate: true },
)

/* ---------- groups of the scope ---------- */
const groups = shallowRef<GroupSummary[] | null>(null)
const groupsState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const groupsError = ref<string | null>(null)
const chosen = ref<number[]>([])
let seq = 0

async function loadList() {
  const id = Number(scopeId.value)
  if (!id) {
    groups.value = null
    groupsState.value = 'idle'
    return
  }
  const current = ++seq
  groupsState.value = 'loading'
  try {
    const list = await loadGroups(auth.http, id, locale.value)
    if (current !== seq) return
    groups.value = list
    chosen.value = chosen.value.filter((g) => list.some((x) => x.id === g))
    if (!chosen.value.length) chosen.value = list.slice(0, MAX_COMPARE).map((g) => g.id)
    groupsState.value = 'ready'
  } catch (e) {
    if (current !== seq) return
    groupsError.value = co2ErrorText(e, t)
    groupsState.value = 'error'
  }
}
watch([scopeId, locale], () => void loadList(), { immediate: true })

function toggle(id: number, on: boolean) {
  if (on && !chosen.value.includes(id)) chosen.value = [...chosen.value, id]
  else if (!on) chosen.value = chosen.value.filter((x) => x !== id)
}
const tooMany = computed(() => chosen.value.length > MAX_COMPARE)

/* ---------- comparison ---------- */
const currentYear = new Date().getFullYear()
const year = ref(currentYear)
const years = Array.from({ length: 11 }, (_, i) => currentYear - i)
const kind = ref<GroupCompareKind>('CONSUMPTION')
const perArea = ref(false)
const result = shallowRef<GroupCompareResult | null>(null)
const state = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const error = ref<string | null>(null)
const problem = ref<string | null>(null)
let compareSeq = 0

async function show() {
  problem.value = null
  if (chosen.value.length < MIN_COMPARE || chosen.value.length > MAX_COMPARE) {
    problem.value = t('groups.compare.chooseCount', { min: MIN_COMPARE, max: MAX_COMPARE })
    return
  }
  const current = ++compareSeq
  state.value = 'loading'
  try {
    const answer = await compareGroups(auth.http, { groupIds: chosen.value, year: year.value, kind: kind.value, perArea: perArea.value }, locale.value)
    if (current !== compareSeq) return
    result.value = answer
    state.value = 'ready'
  } catch (e) {
    if (current !== compareSeq) return
    error.value = co2ErrorText(e, t)
    state.value = 'error'
  }
}

const r = computed(() => result.value)
const option = computed(() => (r.value && hasValues(r.value) ? groupChartOption(r.value, r.value.perArea, locale.value, t) : null))
const initOptions = computed(() => ({ locale: echartsLocale(locale.value) }))
const yearsOf = computed(() => (r.value ? r.value.groups.map((g) => groupYear(g, r.value!.year)) : []))
const months = computed(() => (r.value ? Array.from({ length: 12 }, (_, i) => `${r.value!.year}-${String(i + 1).padStart(2, '0')}`) : []))
const cols = computed(() => (r.value?.perArea ? 5 : 4))
const unitOf = (u: string | null) => (u ? ` [${u}]` : '')
const perAreaText = (v: number | null) => (typeof v === 'number' ? new Intl.NumberFormat(locale.value, { maximumFractionDigits: 3 }).format(v) : '')

/* ---------- export ---------- */
function grid() {
  return groupExportGrid(
    r.value!,
    {
      month: t('groups.compare.col.month'),
      actual: t('groups.compare.col.actual'),
      previous: t('groups.compare.col.previous'),
      delta: t('groups.compare.col.delta'),
      deltaPct: t('groups.compare.col.deltaPct'),
      perArea: t('groups.compare.col.perArea'),
      status: t('groups.compare.col.status'),
    },
    locale.value,
    t,
  )
}
const baseName = computed(() => (r.value ? fileName(`${t('groups.compare.fileName')} - ${t('groups.compare.kinds.' + r.value.kind)} ${r.value.year}`) : 'groups'))

function exportCsv() {
  if (!r.value) return
  saveBlob(new Blob([compareCsv(grid(), locale.value)], { type: 'text/csv;charset=utf-8' }), baseName.value + '.csv')
}

function exportXlsx() {
  if (!r.value) return
  const g = grid()
  const bytes = buildXlsxGrid(g.header, g.rows, t('groups.compare.fileName'))
  saveBlob(new Blob([bytes as BlobPart], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), baseName.value + '.xlsx')
}

/* ---------- editor ---------- */
const editor = ref<null | { group: Group | null }>(null)
const editorLoading = ref(false)
const message = ref<{ ok: boolean; text: string } | null>(null)

async function openEditor(id: number | null) {
  message.value = null
  if (id === null) {
    editor.value = { group: null }
    return
  }
  editorLoading.value = true
  try {
    editor.value = { group: await loadGroup(auth.http, id, locale.value) }
  } catch (e) {
    message.value = { ok: false, text: co2ErrorText(e, t) }
  } finally {
    editorLoading.value = false
  }
}

function onSaved(g: Group) {
  const created = editor.value?.group === null
  editor.value = null
  message.value = { ok: true, text: t(created ? 'groups.created' : 'groups.saved', { name: g.name }) }
  if (created && !chosen.value.includes(g.id)) chosen.value = [...chosen.value, g.id]
  void loadList()
}

function onDeleted(name: string) {
  editor.value = null
  message.value = { ok: true, text: t('groups.deleted', { name }) }
  void loadList()
}
</script>

<template>
  <section class="group-compare-page" aria-labelledby="grp-title">
    <div class="mod-head">
      <h1 id="grp-title">{{ t('modules.groupCompare') }}</h1>
      <button v-if="scopeId" type="button" class="btn btn-primary grp-new" @click="openEditor(null)">{{ t('groups.new') }}</button>
    </div>
    <p class="muted">{{ t('groups.intro') }}</p>

    <div class="grp-scope">
      <div class="edit-field">
        <label for="grp-scope">{{ t('groups.scope') }}</label>
        <select id="grp-scope" v-model="scopeId" :aria-describedby="'grp-scope-h'">
          <option v-for="s in sites" :key="s.id" :value="String(s.id)">{{ '   '.repeat(s.depth) + s.name }}</option>
        </select>
        <p id="grp-scope-h" class="edit-hint">{{ t('groups.scopeHint') }}</p>
      </div>
    </div>
    <p v-if="message" class="alert edit-result" :class="message.ok ? 'alert-ok' : 'alert-error'" :role="message.ok ? 'status' : 'alert'">{{ message.text }}</p>

    <p v-if="groupsState === 'loading' && !groups" class="muted" role="status">{{ t('groups.loading') }}</p>
    <div v-else-if="groupsState === 'error'" class="alert alert-error" role="alert">
      {{ groupsError || t('modules.loadError') }}
      <button type="button" class="btn-link retry" @click="loadList">{{ t('modules.retry') }}</button>
    </div>
    <p v-else-if="groups && !groups.length" class="muted grp-empty">{{ t('groups.empty') }}</p>
    <template v-else-if="groups">
      <fieldset class="grp-choose">
        <legend class="visually-hidden">{{ t('groups.choose') }}</legend>
        <p class="muted">{{ t('groups.chooseHint', { min: MIN_COMPARE, max: MAX_COMPARE }) }}</p>
        <ul class="grp-list">
          <li v-for="g in groups" :key="g.id">
            <label>
              <input type="checkbox" :checked="chosen.includes(g.id)" @change="toggle(g.id, ($event.target as HTMLInputElement).checked)" />
              <strong>{{ g.name }}</strong>
              <span class="grp-meta">
                · {{ g.medium ? t('co2.medium.' + g.medium) : t('groups.field.noMedium') }}<template v-if="g.unit"> · {{ g.unit }}</template> · {{ t('groups.rowsCount', { n: g.rows }) }}
              </span>
            </label>
            <span v-if="g.status !== 'OK'" :class="'alloc-status is-' + g.status.toLowerCase()">{{ t('groups.status.' + g.status) }}</span>
            <button type="button" class="edit-btn is-small grp-edit" :disabled="editorLoading" :aria-label="t('groups.editLabel', { name: g.name })" @click="openEditor(g.id)">
              {{ t('groups.edit') }}
            </button>
          </li>
        </ul>
      </fieldset>

      <form class="grp-form" novalidate @submit.prevent="show">
        <fieldset>
          <legend>{{ t('groups.compare.kind') }}</legend>
          <label><input v-model="kind" type="radio" name="grp-kind" value="CONSUMPTION" /> {{ t('groups.compare.kinds.CONSUMPTION') }}</label>
          <label><input v-model="kind" type="radio" name="grp-kind" value="CO2" /> {{ t('groups.compare.kinds.CO2') }}</label>
        </fieldset>
        <div class="edit-field">
          <label for="grp-year">{{ t('groups.compare.year') }}</label>
          <select id="grp-year" v-model.number="year">
            <option v-for="y in years" :key="y" :value="y">{{ y }}</option>
          </select>
        </div>
        <label class="grp-per-area"><input v-model="perArea" type="checkbox" /> {{ t('groups.compare.perArea') }}</label>
        <p v-if="tooMany" class="alert alert-error" role="alert">{{ t('groups.compare.chooseCount', { min: MIN_COMPARE, max: MAX_COMPARE }) }}</p>
        <p v-if="problem" class="alert alert-error" role="alert">{{ problem }}</p>
        <div class="edit-actions">
          <button type="submit" class="btn btn-primary grp-show" :disabled="state === 'loading'">{{ t('groups.compare.show') }}</button>
        </div>
      </form>
    </template>

    <p v-if="state === 'loading'" class="muted" role="status">{{ t('groups.compare.loading') }}</p>
    <div v-else-if="state === 'error'" class="alert alert-error" role="alert">{{ error || t('groups.compare.error') }}</div>
    <section v-else-if="state === 'ready' && r" class="grp-result" aria-labelledby="grp-result-title">
      <header class="grp-result-head">
        <h2 id="grp-result-title">
          {{ t('groups.compare.kinds.' + r.kind) }} {{ r.year }}<template v-if="r.perArea"> · {{ t('groups.compare.perArea') }}</template>
          <span v-if="r.unit" class="muted"> [{{ shownUnit(r.unit, r.perArea) }}]</span>
        </h2>
        <span class="grp-exports">
          <button type="button" class="edit-btn is-small grp-csv" :aria-label="t('groups.compare.csvLabel')" :title="t('groups.compare.csvLabel')" @click="exportCsv">CSV</button>
          <button type="button" class="edit-btn is-small grp-xlsx" :aria-label="t('groups.compare.xlsxLabel')" :title="t('groups.compare.xlsxLabel')" @click="exportXlsx">Excel</button>
        </span>
      </header>
      <div v-if="r.notes.length" class="grp-notes" role="note">
        <strong>{{ t('groups.compare.notes') }}:</strong>
        <ul>
          <li v-for="(n, i) in r.notes" :key="i">{{ n }}</li>
        </ul>
      </div>
      <p v-if="!hasValues(r)" class="muted">{{ t('groups.compare.empty') }}</p>
      <div v-if="option" class="grp-chart" role="img" :aria-label="t('groups.compare.chartLabel')">
        <VChart :theme="$chartTheme?.name" :option="option" :init-options="initOptions" :update-options="{ notMerge: true }" autoresize />
      </div>

      <div class="mod-table-wrap">
        <table class="mod-table grp-table">
          <caption class="visually-hidden">{{ t('groups.compare.caption', { year: r.year }) }}</caption>
          <thead>
            <tr>
              <th scope="col" rowspan="2">{{ t('groups.compare.col.month') }}</th>
              <th v-for="(g, gi) in r.groups" :key="g.id" scope="colgroup" :colspan="cols" class="grp-group">
                <span class="grp-swatch" :style="{ background: groupColor(gi) }" aria-hidden="true"></span>{{ g.name }}<span v-if="g.unit" class="muted"> [{{ g.unit }}]</span>
              </th>
            </tr>
            <tr>
              <template v-for="g in r.groups" :key="'h' + g.id">
                <th scope="col" class="num">{{ t('groups.compare.col.actual') }}</th>
                <th scope="col" class="num">{{ t('groups.compare.col.previous') }}</th>
                <th scope="col" class="num">{{ t('groups.compare.col.delta') }}</th>
                <th scope="col" class="num">{{ t('groups.compare.col.deltaPct') }}</th>
                <th v-if="r.perArea" scope="col" class="num">{{ t('groups.compare.col.perArea') }}{{ unitOf(shownUnit(g.unit, true)) }}</th>
              </template>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(month, mi) in months" :key="month" :data-month="month">
              <th scope="row">{{ monthText(month, locale) }}</th>
              <template v-for="(g, gi) in r.groups" :key="g.id + month">
                <td class="num" :class="{ 'is-marked': !!yearsOf[gi][mi].status }">
                  {{ valueText(yearsOf[gi][mi].actual, locale) }}
                  <span v-if="statusText(yearsOf[gi][mi], t)" class="grp-mark">{{ statusText(yearsOf[gi][mi], t) }}</span>
                </td>
                <td class="num">{{ valueText(yearsOf[gi][mi].previousYear, locale) }}</td>
                <td class="num" :class="deltaClass(yearsOf[gi][mi].deltaPrevious)">{{ deltaText(yearsOf[gi][mi].deltaPrevious, locale) }}</td>
                <td class="num" :class="deltaClass(yearsOf[gi][mi].deltaPreviousPct)">{{ pctCell(yearsOf[gi][mi].deltaPrevious, yearsOf[gi][mi].deltaPreviousPct, locale) }}</td>
                <td v-if="r.perArea" class="num">{{ perAreaText(yearsOf[gi][mi].perArea) }}</td>
              </template>
            </tr>
          </tbody>
          <tfoot>
            <tr>
              <th scope="row">{{ t('groups.compare.yearRow', { year: r.year }) }}</th>
              <template v-for="g in r.groups" :key="'y' + g.id">
                <td class="num">
                  {{ valueText(g.year.actual, locale) }}
                  <span class="grp-mark">{{ groupYearLabel(g, r.year, locale, t) }}</span>
                </td>
                <td class="num">{{ valueText(g.year.previousYear, locale) }}</td>
                <td class="num" :class="deltaClass(g.year.deltaPrevious)">{{ deltaText(g.year.deltaPrevious, locale) }}</td>
                <td class="num" :class="deltaClass(g.year.deltaPreviousPct)">{{ pctCell(g.year.deltaPrevious, g.year.deltaPreviousPct, locale) }}</td>
                <td v-if="r.perArea" class="num">{{ perAreaText(g.year.perArea) }}</td>
              </template>
            </tr>
          </tfoot>
        </table>
      </div>
      <p class="muted">{{ t('groups.compare.statusHint') }}</p>
    </section>

    <GroupEditor v-if="editor && scopeId" :scope="Number(scopeId)" :group="editor.group" @saved="onSaved" @deleted="onDeleted" @close="editor = null" />
  </section>
</template>
