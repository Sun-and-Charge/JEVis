<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import VChart from 'vue-echarts'
import { loadSavings, updateIsoItem, type Action, type Savings } from '../../api/iso'
import { HttpError } from '../../api/http'
import { modelsOfSite, type RegressionModelInfo } from '../../api/regressionModels'
import { echartsLocale } from '../../analysis/echarts'
import type { PickedRow } from '../../analysis/editor'
import { co2ErrorText } from '../../co2/co2'
import { monthText } from '../../co2/compare'
import { writeErrorKind } from '../../edit/edit'
import type { ActionRow } from '../../iso/actions'
import { formatIsoDate } from '../../iso/format'
import {
  amountText,
  baselineDraftOf,
  baselineWrite,
  hasMonths,
  monthStatusText,
  pctText,
  plannedUnitOf,
  r2Text,
  savingsCache,
  savingsChartOption,
  savingsStatusText,
  type BaselineDraft,
} from '../../iso/savings'
import { useAuthStore } from '../../stores/auth'
import RowPickerDialog from '../analysis/edit/RowPickerDialog.vue'
import '../../styles/savings.css'

/*
 * Section "Einsparung" of an action (R19 part 3, docs/R19-ALLOCATION-GROUPS-SAVINGS.md 3.3): planned saving (the
 * hand-entered consumption change) next to the measured saving against a baseline (a regression model of the site or
 * a normalised row), the chart expected vs measured with the cumulative saving (CUSUM) from the start and the monthly
 * table. Users with the write right set the baseline here (PUT …/items/{id} with the field `Baseline`).
 */

const props = defineProps<{ row: ActionRow }>()
const emit = defineEmits<{ updated: [item: Action] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()

const a = computed(() => props.row.item)
const sid = (name: string) => `act-${a.value.id}-sav-${name}`

/* ---------- savings ---------- */
const savings = shallowRef<Savings | null>(null)
const state = ref<'loading' | 'ready' | 'error'>('loading')
const loadError = ref<string | null>(null)
let seq = 0

async function load() {
  const current = ++seq
  state.value = 'loading'
  try {
    const answer = await loadSavings(auth.http, a.value.id)
    if (current !== seq) return
    savings.value = answer
    savingsCache.set(a.value.id, answer)
    state.value = 'ready'
  } catch (e) {
    if (current !== seq) return
    loadError.value = co2ErrorText(e, t)
    state.value = 'error'
  }
}

watch(
  () => [a.value.id, JSON.stringify(a.value.baseline ?? null), a.value.doneDate, a.value.plannedDate],
  () => void load(),
  { immediate: true },
)

const s = computed(() => savings.value)
const hasBaseline = computed(() => !!a.value.baseline)
const statusText = computed(() => (s.value ? savingsStatusText(s.value, t) : null))
const planned = computed(() => plannedUnitOf(a.value.consumption?.unit, s.value?.unit))
const plannedUnit = computed(() => planned.value.unit)
const option = computed(() =>
  s.value && hasMonths(s.value)
    ? savingsChartOption(s.value, { expected: t('savings.col.expected'), measured: t('savings.col.measured'), cumulative: t('savings.col.cumulative') }, locale.value, t)
    : null,
)
const initOptions = computed(() => ({ locale: echartsLocale(locale.value) }))
const amount = (v: number | null | undefined) => amountText(v, s.value?.unit, locale.value)
const date = (v: string | null | undefined) => formatIsoDate(v ?? null, locale.value)

/* ---------- baseline form ---------- */
const editing = ref(false)
const draft = ref<BaselineDraft>(baselineDraftOf(null))
const models = shallowRef<RegressionModelInfo[] | null>(null)
const modelsError = ref(false)
const picking = ref(false)
const busy = ref(false)
const formProblems = ref<string[]>([])
const saveError = ref<string | null>(null)

async function loadModels() {
  const site = props.row.plan.site
  if (!site) {
    models.value = []
    return
  }
  modelsError.value = false
  try {
    models.value = await modelsOfSite(auth.http, site.id, locale.value)
  } catch {
    models.value = []
    modelsError.value = true
  }
}

function openForm() {
  draft.value = baselineDraftOf(a.value.baseline)
  formProblems.value = []
  saveError.value = null
  editing.value = true
  if (models.value === null) void loadModels()
}

function onPick(list: PickedRow[]) {
  picking.value = false
  const p = list[0]
  if (p) draft.value = { ...draft.value, row: { id: p.node.id, name: p.node.name } }
}

async function write(value: unknown) {
  if (!a.value.version) return
  busy.value = true
  saveError.value = null
  try {
    const item = await updateIsoItem<Action>(auth.http, 'actions', a.value.id, a.value.version, { Baseline: value })
    savingsCache.delete(a.value.id)
    editing.value = false
    emit('updated', item)
  } catch (e) {
    if (writeErrorKind(e) === 'conflict') {
      const current = e instanceof HttpError ? e.json<Action>() : null
      if (current && typeof current === 'object' && current.id === a.value.id) emit('updated', current)
      saveError.value = t('savings.conflict')
    } else {
      saveError.value = co2ErrorText(e, t)
    }
  } finally {
    busy.value = false
  }
}

function save() {
  const { value, problems } = baselineWrite(draft.value)
  formProblems.value = problems
  if (value) void write(value)
}

function removeBaseline() {
  void write(null)
}

const modelLabel = (m: RegressionModelInfo) => (m.rSquared !== null ? `${m.name} (R² ${r2Text(m.rSquared, locale.value)})` : m.name)
</script>

<template>
  <section class="iso-section sav-section" :aria-labelledby="sid('title')">
    <h3 :id="sid('title')">{{ t('savings.title') }}</h3>

    <dl class="mod-dl sav-figures">
      <dt>{{ t('savings.planned') }}</dt>
      <dd class="num-text">
        {{ a.consumption?.diff != null ? amountText(a.consumption.diff, plannedUnit + '/a', locale) : t('modules.none') }}
        <span v-if="a.consumption?.diff != null && s?.unit && !planned.comparable" class="muted sav-not-comparable">
          ({{ t('savings.notComparable', { planned: plannedUnit + '/a', measured: s.unit }) }})</span
        >
      </dd>
      <template v-if="s && s.total && s.status !== 'NO_BASELINE'">
        <dt>{{ t('savings.measured') }}</dt>
        <dd class="num-text sav-measured">
          {{ amount(s.total.saving) || t('modules.none') }}
          <span v-if="s.total.savingPct !== null" class="muted"> ({{ pctText(s.total.savingPct, locale) }})</span>
        </dd>
        <dt>{{ t('savings.perYear') }}</dt>
        <dd class="num-text">{{ s.total.perYear !== null ? amountText(s.total.perYear, s.unit ? s.unit + '/a' : null, locale) : t('modules.none') }}</dd>
      </template>
      <template v-if="s && s.mode">
        <dt>{{ t('savings.baseline') }}</dt>
        <dd>
          <template v-if="s.mode === 'MODEL' && s.model">
            {{ t('savings.baselineModel', { name: s.model.name ?? '#' + s.model.id }) }}
            <span v-if="s.model.rSquared !== null" class="muted"> · R² {{ r2Text(s.model.rSquared, locale) }}</span>
            <span v-if="s.model.period?.from" class="muted"> · {{ t('savings.modelPeriod', { from: date(s.model.period.from), to: date(s.model.period.to) }) }}</span>
          </template>
          <template v-else-if="s.mode === 'ROW'">
            {{ t('savings.baselineRow', { value: amount(s.baseline) || '–' }) }}
          </template>
        </dd>
        <dt>{{ t('savings.from') }}</dt>
        <dd>{{ date(s.from) || t('modules.none') }}<span v-if="s.until" class="muted"> – {{ date(s.until) }}</span></dd>
      </template>
    </dl>

    <p v-if="state === 'loading' && !s" class="muted" role="status">{{ t('savings.loading') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ loadError || t('savings.error') }}
      <button type="button" class="btn btn-ghost btn-sm retry" @click="load">{{ t('modules.retry') }}</button>
    </p>
    <p v-if="statusText" class="sav-status" :class="'is-' + s!.status.toLowerCase()" role="note">{{ statusText }}</p>
    <ul v-if="s && s.warnings.length && s.status !== 'MODEL_OUTSIDE'" class="sav-warnings">
      <li v-for="w in s.warnings" :key="w">{{ t('savings.status.' + w) }}</li>
    </ul>

    <template v-if="s && s.months.length">
      <div v-if="option" class="sav-chart" role="img" :aria-label="t('savings.chartLabel')">
        <VChart :theme="$chartTheme?.name" :option="option" :init-options="initOptions" :update-options="{ notMerge: true }" autoresize />
      </div>
      <div class="iso-mini-wrap">
        <table class="iso-mini sav-table">
          <caption>{{ t('savings.tableCaption') }}<template v-if="s.unit"> ({{ s.unit }})</template></caption>
          <thead>
            <tr>
              <th scope="col">{{ t('savings.col.month') }}</th>
              <th scope="col" class="num">{{ t('savings.col.expected') }}</th>
              <th scope="col" class="num">{{ t('savings.col.measured') }}</th>
              <th scope="col" class="num">{{ t('savings.col.saving') }}</th>
              <th scope="col" class="num">{{ t('savings.col.savingPct') }}</th>
              <th scope="col" class="num">{{ t('savings.col.cumulative') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="m in s.months" :key="m.month" :class="{ 'is-marked': !!m.status }" :data-month="m.month">
              <th scope="row">
                {{ monthText(m.month, locale) }}
                <span v-if="monthStatusText(m, t)" class="compare-status sav-month-status">{{ monthStatusText(m, t) }}</span>
              </th>
              <td class="num">{{ amountText(m.expected, null, locale) }}</td>
              <td class="num">{{ amountText(m.measured, null, locale) }}</td>
              <td class="num">{{ amountText(m.saving, null, locale) }}</td>
              <td class="num">{{ pctText(m.savingPct, locale) }}</td>
              <td class="num">{{ amountText(m.cumulative, null, locale) }}</td>
            </tr>
          </tbody>
          <tfoot v-if="s.total">
            <tr>
              <th scope="row">{{ t('savings.total', { days: s.total.days ?? 0 }) }}</th>
              <td></td>
              <td></td>
              <td class="num">{{ amountText(s.total.saving, null, locale) }}</td>
              <td class="num">{{ pctText(s.total.savingPct, locale) }}</td>
              <td></td>
            </tr>
          </tfoot>
        </table>
      </div>
      <p v-if="s.months.some((m) => m.status === 'RUNNING')" class="muted sav-hint">{{ t('savings.runningHint') }}</p>
    </template>

    <p v-if="a.canWrite && !editing" class="sav-actions">
      <button type="button" class="btn btn-secondary btn-sm sav-edit" @click="openForm">{{ hasBaseline ? t('savings.edit') : t('savings.set') }}</button>
    </p>

    <form v-if="editing" class="sav-form" novalidate @submit.prevent="save">
      <fieldset class="sav-mode">
        <legend>{{ t('savings.form.mode') }}</legend>
        <label><input v-model="draft.mode" type="radio" :name="sid('mode')" value="MODEL" /> {{ t('savings.form.MODEL') }}</label>
        <label><input v-model="draft.mode" type="radio" :name="sid('mode')" value="ROW" /> {{ t('savings.form.ROW') }}</label>
      </fieldset>

      <div v-if="draft.mode === 'MODEL'" class="edit-field">
        <label :for="sid('model')">{{ t('savings.form.model') }}</label>
        <select :id="sid('model')" v-model="draft.model" :disabled="models === null" :aria-describedby="sid('model-h')">
          <option :value="null" disabled>{{ models === null ? t('savings.form.modelsLoading') : t('savings.form.chooseModel') }}</option>
          <option v-for="m in models ?? []" :key="m.calc" :value="m.calc">{{ modelLabel(m) }}</option>
        </select>
        <p :id="sid('model-h')" class="edit-hint">
          {{ modelsError ? t('savings.form.modelsError') : models && !models.length ? t('savings.form.noModels') : t('savings.form.modelHint') }}
        </p>
      </div>

      <div v-else class="edit-field">
        <span class="sav-label">{{ t('savings.form.row') }}</span>
        <p class="sav-row-line">
          <span v-if="draft.row" class="sav-row-name">{{ draft.row.name }}</span>
          <button type="button" class="btn btn-secondary btn-sm sav-pick-row" @click="picking = true">{{ t('savings.form.chooseRow') }}</button>
        </p>
        <p class="edit-hint">{{ t('savings.form.rowHint') }}</p>
      </div>

      <div class="edit-field">
        <label :for="sid('from')">{{ t('savings.form.from') }}</label>
        <input :id="sid('from')" v-model="draft.from" type="date" :aria-describedby="sid('from-h')" />
        <p :id="sid('from-h')" class="edit-hint">{{ t('savings.form.fromHint', { date: date(a.doneDate) || t('savings.form.noDoneDate') }) }}</p>
      </div>

      <div v-if="draft.mode === 'ROW'" class="edit-field">
        <label :for="sid('months')">{{ t('savings.form.months') }}</label>
        <input :id="sid('months')" v-model="draft.baselineMonths" type="number" min="1" max="36" step="1" />
      </div>

      <label class="sav-note"><input v-model="draft.writeNote" type="checkbox" /> {{ t('savings.form.writeNote') }}</label>

      <ul v-if="formProblems.length" class="alert alert-error sav-problems" role="alert">
        <li v-for="p in formProblems" :key="p">{{ t(p) }}</li>
      </ul>
      <p v-if="saveError" class="alert alert-error" role="alert">{{ saveError }}</p>
      <div class="edit-actions sav-form-actions">
        <button type="submit" class="btn btn-primary sav-save" :disabled="busy">{{ busy ? t('edit.saving') : t('edit.save') }}</button>
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="editing = false">{{ t('edit.cancel') }}</button>
        <button v-if="hasBaseline" type="button" class="btn btn-danger sav-remove" :disabled="busy" @click="removeBaseline">{{ t('savings.form.remove') }}</button>
      </div>
    </form>

    <RowPickerDialog v-if="picking" :present="[]" single :title="t('savings.form.rowPickerTitle')" @add="onPick" @close="picking = false" />
  </section>
</template>
