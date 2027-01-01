<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute } from 'vue-router'
import VChart from 'vue-echarts'
import { compare, type CompareKind, type CompareMonth, type CompareResult } from '../api/co2'
import { echartsLocale } from '../analysis/echarts'
import type { PickedRow } from '../analysis/editor'
import { buildXlsxGrid } from '../analysis/fileExport'
import { fileName } from '../analysis/table'
import { co2ErrorText, mediumOptions } from '../co2/co2'
import { compareChartOption, compareCsv, deltaClass, deltaText, estimatedText, exportGrid, fullYear, monthText, pctCell, statusText, valueText, yearLabel } from '../co2/compare'
import RowPickerDialog from '../components/analysis/edit/RowPickerDialog.vue'
import EmptyState from '../components/page/EmptyState.vue'
import ErrorState from '../components/page/ErrorState.vue'
import LoadingState from '../components/page/LoadingState.vue'
import PageHeader from '../components/page/PageHeader.vue'
import StatusBadge from '../components/page/StatusBadge.vue'
import { siteChoices } from '../nav/catalog'
import { useAuthStore } from '../stores/auth'
import { useNavigationStore } from '../stores/navigation'
import { useNavPrefsStore } from '../stores/navPrefs'
import '../styles/modules.css'
import '../styles/edit.css'
import '../styles/marks.css'

/*
 * "Analysen und Kennzahlen → Zielvergleich" (R17, docs/CO2-TARGETS.md 3): a site (sum of the rows marked "Zählt zur
 * Summe") or one data row, consumption or CO₂, the medium for a site's consumption, the year and optionally a
 * normalised row; POST /web/targets/compare. Chart (columns actual with R12 hatching, lines previous year and
 * target), table per month with the deviations ("–" for a missing percentage), the year row up to the last month
 * with a value, CSV / XLSX export. `?row=<id>&name=<name>` preselects a row (link from the targets editor).
 */

const { t, locale } = useI18n()
const auth = useAuthStore()
const nav = useNavigationStore()
const prefs = useNavPrefsStore()
const route = useRoute()

type Picked = { id: number; name: string; object?: boolean }

const sites = computed(() => siteChoices(nav.data, locale.value))
const siteId = ref<string>('')
const row = ref<Picked | null>(null)
const kind = ref<CompareKind>('CONSUMPTION')
const medium = ref('')
const currentYear = new Date().getFullYear()
const year = ref(currentYear)
const years = Array.from({ length: 11 }, (_, i) => currentYear - i)
const normalised = ref<Picked | null>(null)
const picker = ref<null | 'row' | 'normalised'>(null)
const media = computed(() => mediumOptions(t))

/* preselection: a row from the query, else the site of the top bar */
function fromQuery() {
  const raw = route?.query?.row
  const id = Number(Array.isArray(raw) ? raw[0] : raw)
  if (Number.isInteger(id) && id > 0) {
    const name = route.query.name
    row.value = { id, name: (Array.isArray(name) ? name[0] : name) || '#' + id }
    siteId.value = ''
    return true
  }
  return false
}
if (!fromQuery() && typeof prefs.site === 'number') siteId.value = String(prefs.site)
watch(
  () => nav.data,
  () => {
    if (siteId.value && !sites.value.some((s) => String(s.id) === siteId.value)) siteId.value = ''
  },
)

const isSite = computed(() => siteId.value !== '' && row.value === null)
const objectId = computed<number | null>(() => (row.value ? row.value.id : siteId.value ? Number(siteId.value) : null))
const objectName = computed(() => (row.value ? row.value.name : (sites.value.find((s) => String(s.id) === siteId.value)?.name ?? '')))
/* tender point 15: a picked object (cost centre, view, plant, building …) is a total like a site */
const isTotal = computed(() => isSite.value || !!row.value?.object)
const needsMedium = computed(() => isTotal.value && kind.value === 'CONSUMPTION')

function onSite() {
  if (siteId.value) {
    row.value = null
    normalised.value = null
  }
}

function onPick(list: PickedRow[]) {
  const p = list[0]
  const target = picker.value
  picker.value = null
  if (!p) return
  const picked = { id: p.node.id, name: p.node.name }
  if (target === 'normalised') normalised.value = picked
  else {
    row.value = { ...picked, object: !p.node.selectable }
    normalised.value = null
    siteId.value = ''
  }
}

function clearRow() {
  row.value = null
  normalised.value = null
}

/* ---------- comparison ---------- */
const result = shallowRef<CompareResult | null>(null)
/** the request the shown result belongs to (labels, export names) */
const shown = ref<{ name: string; year: number; kind: CompareKind } | null>(null)
const state = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const error = ref<string | null>(null)
const problem = ref<string | null>(null)
let seq = 0

async function show() {
  problem.value = null
  if (objectId.value === null) {
    problem.value = t('compare.noObject')
    return
  }
  if (needsMedium.value && !medium.value) {
    problem.value = t('compare.mediumRequired')
    return
  }
  const current = ++seq
  state.value = 'loading'
  error.value = null
  const request = {
    objectId: objectId.value,
    kind: kind.value,
    year: year.value,
    medium: needsMedium.value ? medium.value : undefined,
    normalisedRowId: row.value && !row.value.object && normalised.value ? normalised.value.id : undefined,
  }
  try {
    const answer = await compare(auth.http, request, locale.value)
    if (current !== seq) return
    result.value = answer
    shown.value = { name: objectName.value, year: request.year, kind: request.kind }
    state.value = 'ready'
  } catch (e) {
    if (current !== seq) return
    error.value = co2ErrorText(e, t)
    state.value = 'error'
  }
}

onMounted(() => {
  if (row.value) void show()
})

const months = computed(() => (result.value && shown.value ? fullYear(result.value, shown.value.year) : []))
const hasValues = computed(() => months.value.some((m) => m.actual !== null || m.previousYear !== null || m.target !== null))
const yearText = computed(() => (result.value && shown.value ? yearLabel(shown.value.year, result.value.months, locale.value, t, result.value.year.lastMonth) : ''))
const anyMarked = computed(() => months.value.some((m) => !!m.status))
const marked = (m: CompareMonth) => statusText(m, t)
/* design system 11: a running month "läuft", an incomplete one is a warning */
const markVariant = (m: CompareMonth) => (m.status === 'INCOMPLETE' ? 'warn' : 'info')
const unitSuffix = computed(() => (result.value?.unit ? ` [${result.value.unit}]` : ''))
const option = computed(() =>
  result.value && shown.value
    ? compareChartOption(result.value, shown.value.year, { actual: t('compare.col.actual'), previous: t('compare.col.previous'), target: t('compare.col.target') }, locale.value, t)
    : null,
)
const initOptions = computed(() => ({ locale: echartsLocale(locale.value) }))
const anyMissingPct = computed(() => {
  const all = [...months.value, ...(result.value ? [result.value.year] : [])]
  return all.some((m) => (m.deltaPrevious !== null && m.deltaPreviousPct === null) || (m.deltaTarget !== null && m.deltaTargetPct === null))
})

/* ---------- export ---------- */
function grid() {
  return exportGrid(
    result.value!,
    shown.value!.year,
    {
      month: t('compare.col.month'),
      actual: t('compare.col.actual'),
      previous: t('compare.col.previous'),
      deltaPrevious: t('compare.exportCol.deltaPrevious'),
      deltaPreviousPct: t('compare.exportCol.deltaPreviousPct'),
      target: t('compare.col.target'),
      deltaTarget: t('compare.exportCol.deltaTarget'),
      deltaTargetPct: t('compare.exportCol.deltaTargetPct'),
      est: t('compare.col.est'),
      status: t('compare.status.column'),
    },
    yearText.value,
    locale.value,
    (v) => statusText(v, t),
  )
}

const baseName = computed(() =>
  shown.value ? fileName(`${t('compare.fileName')} - ${shown.value.name} - ${t('compare.kinds.' + shown.value.kind)} ${shown.value.year}`) : 'compare',
)

function download(blob: Blob, name: string) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

function exportCsv() {
  if (!result.value || !shown.value) return
  download(new Blob([compareCsv(grid(), locale.value)], { type: 'text/csv;charset=utf-8' }), baseName.value + '.csv')
}

function exportXlsx() {
  if (!result.value || !shown.value) return
  const g = grid()
  const bytes = buildXlsxGrid(g.header, g.rows, t('compare.fileName'))
  download(new Blob([bytes as BlobPart], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), baseName.value + '.xlsx')
}

const est = (v: number | null) => estimatedText(v, locale.value, t)
</script>

<template>
  <section class="compare-page" aria-labelledby="compare-title">
    <PageHeader :title="t('modules.compare')" title-id="compare-title" :description="t('compare.description')">
      <template v-if="state === 'ready' && result && shown" #actions>
        <button type="button" class="btn btn-secondary compare-csv" :aria-label="t('compare.export.csvLabel')" :title="t('compare.export.csvLabel')" @click="exportCsv">{{ t('compare.export.csv') }}</button>
        <button type="button" class="btn btn-secondary compare-xlsx" :aria-label="t('compare.export.xlsxLabel')" :title="t('compare.export.xlsxLabel')" @click="exportXlsx">{{ t('compare.export.xlsx') }}</button>
      </template>
    </PageHeader>

    <form class="compare-form" novalidate @submit.prevent="show">
      <fieldset class="compare-object">
        <legend>{{ t('compare.object') }}</legend>
        <p class="edit-hint compare-hint">{{ t('compare.hint') }}</p>
        <div class="edit-field">
          <label for="compare-site">{{ t('compare.site') }}</label>
          <select id="compare-site" v-model="siteId" @change="onSite">
            <option value="">{{ t('compare.noSite') }}</option>
            <option v-for="s in sites" :key="s.id" :value="String(s.id)">{{ '   '.repeat(s.depth) + s.name }}</option>
          </select>
        </div>
        <p class="compare-row-line">
          <span v-if="row" class="compare-row-name">{{ t(row.object ? 'compare.chosenObject' : 'compare.chosenRow', { name: row.name }) }}</span>
          <button type="button" class="btn btn-secondary btn-sm compare-pick-row" @click="picker = 'row'">{{ t('compare.chooseRow') }}</button>
          <button v-if="row" type="button" class="btn btn-ghost btn-sm" @click="clearRow">{{ t('compare.clear') }}</button>
        </p>
      </fieldset>

      <fieldset class="compare-kind">
        <legend>{{ t('compare.kind') }}</legend>
        <label><input v-model="kind" type="radio" name="compare-kind" value="CONSUMPTION" /> {{ t('compare.kinds.CONSUMPTION') }}</label>
        <label><input v-model="kind" type="radio" name="compare-kind" value="CO2" /> {{ t('compare.kinds.CO2') }}</label>
      </fieldset>

      <div v-if="needsMedium" class="edit-field compare-medium">
        <label for="compare-medium">{{ t('compare.medium') }}</label>
        <select id="compare-medium" v-model="medium" aria-describedby="compare-medium-h">
          <option value="" disabled>{{ t('compare.chooseMedium') }}</option>
          <option v-for="m in media" :key="m.value" :value="m.value">{{ m.label }}</option>
        </select>
        <p id="compare-medium-h" class="edit-hint">{{ t('compare.mediumHint') }}</p>
      </div>

      <div class="edit-field compare-year">
        <label for="compare-year">{{ t('compare.year') }}</label>
        <select id="compare-year" v-model.number="year">
          <option v-for="y in years" :key="y" :value="y">{{ y }}</option>
        </select>
      </div>

      <div v-if="row && !row.object" class="edit-field compare-normalised">
        <span class="compare-label">{{ t('compare.normalised') }}</span>
        <p class="compare-row-line">
          <span v-if="normalised" class="compare-normalised-name">{{ normalised.name }}</span>
          <button type="button" class="btn btn-secondary btn-sm compare-pick-normalised" @click="picker = 'normalised'">{{ t('compare.chooseNormalised') }}</button>
          <button v-if="normalised" type="button" class="btn btn-ghost btn-sm" @click="normalised = null">{{ t('compare.clear') }}</button>
        </p>
        <p class="edit-hint">{{ t('compare.normalisedHint') }}</p>
      </div>

      <p v-if="problem" class="alert alert-error compare-problem" role="alert">{{ problem }}</p>
      <div class="edit-actions">
        <button type="submit" class="btn btn-primary compare-show" :disabled="state === 'loading'">{{ t('compare.show') }}</button>
      </div>
    </form>

    <LoadingState v-if="state === 'loading'" kind="chart" />
    <ErrorState v-else-if="state === 'error'" :retry="false" class="compare-error">{{ error || t('compare.error') }}</ErrorState>
    <template v-else-if="state === 'ready' && result && shown">
      <section class="compare-result" aria-labelledby="compare-result-title">
        <header class="compare-result-head">
          <h2 id="compare-result-title">{{ shown.name }} · {{ t('compare.kinds.' + shown.kind) }} {{ shown.year }}<span v-if="result.unit" class="muted"> [{{ result.unit }}]</span></h2>
        </header>

        <div v-if="result.notes.length" class="compare-notes" role="note">
          <strong>{{ t('compare.notes') }}:</strong>
          <ul>
            <li v-for="(n, i) in result.notes" :key="i">{{ n }}</li>
          </ul>
        </div>
        <details v-if="result.rows.length > 1" class="compare-rows">
          <summary>{{ t('compare.rows') }} ({{ result.rows.length }})</summary>
          <ul>
            <li v-for="r in result.rows" :key="r.id">{{ r.name }}</li>
          </ul>
        </details>

        <EmptyState v-if="!hasValues">{{ t('compare.empty') }}</EmptyState>
        <div v-if="option && hasValues" class="compare-chart" role="img" :aria-label="t('compare.chartLabel')">
          <VChart :theme="$chartTheme?.name" :option="option" :init-options="initOptions" :update-options="{ notMerge: true }" autoresize />
        </div>

        <div class="mod-table-wrap">
          <table class="mod-table compare-table">
            <caption class="visually-hidden">{{ t('compare.tableCaption', { name: shown.name, year: shown.year }) }}</caption>
            <thead>
              <tr>
                <th scope="col" rowspan="2">{{ t('compare.col.month') }}</th>
                <th scope="col" rowspan="2" class="num">{{ t('compare.col.actual') }}{{ unitSuffix }}</th>
                <th scope="colgroup" colspan="3" class="compare-group">{{ t('compare.groupPrevious') }}</th>
                <th scope="colgroup" colspan="3" class="compare-group">{{ t('compare.groupTarget') }}</th>
              </tr>
              <tr>
                <th scope="col" class="num">{{ t('compare.col.previous') }}</th>
                <th scope="col" class="num">{{ t('compare.col.delta') }}</th>
                <th scope="col" class="num">{{ t('compare.col.deltaPct') }}</th>
                <th scope="col" class="num">{{ t('compare.col.target') }}</th>
                <th scope="col" class="num">{{ t('compare.col.delta') }}</th>
                <th scope="col" class="num">{{ t('compare.col.deltaPct') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="m in months" :key="m.month" class="compare-month" :class="{ 'is-marked': !!m.status }" :data-month="m.month">
                <th scope="row">
                  {{ monthText(m.month, locale) }}
                  <StatusBadge v-if="marked(m)" class="compare-status" :class="'is-' + m.status!.toLowerCase()" :variant="markVariant(m)">{{ marked(m) }}</StatusBadge>
                </th>
                <td class="num">
                  <span :class="{ 'is-estimated': est(m.est) }">{{ valueText(m.actual, locale) }}</span>
                  <span v-if="est(m.est)" class="est-tag" :title="est(m.est)!">{{ est(m.est) }}</span>
                </td>
                <td class="num">{{ valueText(m.previousYear, locale) }}</td>
                <td class="num" :class="deltaClass(m.deltaPrevious)">{{ deltaText(m.deltaPrevious, locale) }}</td>
                <td class="num compare-pct" :class="deltaClass(m.deltaPreviousPct)">{{ pctCell(m.deltaPrevious, m.deltaPreviousPct, locale) }}</td>
                <td class="num">{{ valueText(m.target, locale) }}</td>
                <td class="num" :class="deltaClass(m.deltaTarget)">{{ deltaText(m.deltaTarget, locale) }}</td>
                <td class="num compare-pct" :class="deltaClass(m.deltaTargetPct)">{{ pctCell(m.deltaTarget, m.deltaTargetPct, locale) }}</td>
              </tr>
            </tbody>
            <tfoot>
              <tr class="compare-year-row">
                <th scope="row">{{ yearText }}</th>
                <td class="num">
                  <span>{{ valueText(result.year.actual, locale) }}</span>
                  <span v-if="est(result.year.est)" class="est-tag" :title="est(result.year.est)!">{{ est(result.year.est) }}</span>
                </td>
                <td class="num">{{ valueText(result.year.previousYear, locale) }}</td>
                <td class="num" :class="deltaClass(result.year.deltaPrevious)">{{ deltaText(result.year.deltaPrevious, locale) }}</td>
                <td class="num compare-pct" :class="deltaClass(result.year.deltaPreviousPct)">{{ pctCell(result.year.deltaPrevious, result.year.deltaPreviousPct, locale) }}</td>
                <td class="num">{{ valueText(result.year.target, locale) }}</td>
                <td class="num" :class="deltaClass(result.year.deltaTarget)">{{ deltaText(result.year.deltaTarget, locale) }}</td>
                <td class="num compare-pct" :class="deltaClass(result.year.deltaTargetPct)">{{ pctCell(result.year.deltaTarget, result.year.deltaTargetPct, locale) }}</td>
              </tr>
            </tfoot>
          </table>
        </div>
        <p v-if="anyMarked" class="muted compare-status-hint">{{ t('compare.statusHint') }}</p>
        <p v-if="anyMissingPct" class="muted compare-dash-hint">{{ t('compare.dashHint') }}</p>
      </section>
    </template>

    <RowPickerDialog
      v-if="picker"
      :present="[]"
      single
      :objects="picker === 'row'"
      :title="picker === 'normalised' ? t('compare.normalisedPickerTitle') : t('compare.rowPickerTitle')"
      @add="onPick"
      @close="picker = null"
    />
  </section>
</template>

<style scoped>
.compare-form {
  display: flex;
  flex-wrap: wrap;
  gap: 0.75rem 1.5rem;
  align-items: flex-start;
  margin: 1rem 0;
}
.compare-form fieldset {
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  padding: 0.5rem 0.75rem;
  margin: 0;
}
.compare-kind label {
  margin-right: 1rem;
}
.compare-form .edit-actions {
  flex-basis: 100%;
}
.compare-row-line {
  display: flex;
  gap: 0.5rem;
  align-items: center;
  flex-wrap: wrap;
  margin: 0.25rem 0;
}
.compare-label {
  display: block;
  font-weight: 600;
}
.compare-result-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 1rem;
  flex-wrap: wrap;
}
.compare-result-head h2 {
  font-size: var(--font-md);
  margin: 0.5rem 0;
}
.compare-chart {
  height: 340px;
  margin: 0.5rem 0 1rem;
}
.compare-group {
  text-align: center;
}
.compare-table .is-worse {
  color: var(--error);
}
.compare-table .is-better {
  color: var(--ok);
}
.compare-table .is-estimated {
  opacity: 0.75;
}
.compare-table .est-tag {
  margin-left: 0.35rem;
}
.compare-status {
  margin-left: var(--space-2);
}
.compare-hint {
  max-width: 48rem;
  margin: 0 0 var(--space-2);
}
.compare-month.is-marked td {
  color: var(--text-muted);
}
.compare-year-row th,
.compare-year-row td {
  font-weight: 600;
  border-top: 2px solid var(--line);
}
.compare-notes ul {
  margin: 0.25rem 0 0.75rem;
  padding-left: 1.25rem;
}
</style>
