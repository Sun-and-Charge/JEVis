<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { createModel, MODEL_AGGREGATIONS, previewModel, type ModelFit, type ModelRequest, type RegressionModelInfo } from '../../api/regressionModels'
import { formatNumber } from '../../analysis/format'
import type { RowView } from '../../analysis/model'
import { aggregationOfSamples, exclusiveEndDate, formProblems, isoDate, modelAggregation, periodOf, type ModelForm } from '../../analysis/modelRows'
import { useBusy, writeErrorText } from '../../edit/edit'
import { serverMessages } from '../../iso/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'

/*
 * Item 04 A "Als Modell speichern …": the regression of the chart (target and drivers) becomes the rows
 * "<Name> – Erwartungswert" and "<Name> – Abweichung" with frozen coefficients. The server fits again over the
 * chosen model period (fixed dates or the last n months/weeks/days, which move on "Neu berechnen").
 */

const props = defineProps<{ target: RowView; drivers: RowView[]; aggregation: string; from: number | null; to: number | null; timeZone: string }>()
const emit = defineEmits<{ close: []; created: [model: RegressionModelInfo] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `model-${Math.random().toString(36).slice(2, 9)}`

const form = reactive<ModelForm>({
  name: props.target.name,
  aggregation: modelAggregation(props.aggregation) ?? aggregationOfSamples(props.target.samples) ?? '',
  mode: 'FIXED',
  from: props.from !== null ? isoDate(props.from, props.timeZone) : '',
  to: props.to !== null ? exclusiveEndDate(props.to, props.timeZone) : '',
  count: 12,
  unit: 'months',
})
const fit = shallowRef<ModelFit | null>(null)
const error = ref<string | null>(null)
const problems = computed(() => formProblems(form, true))
const previewProblems = computed(() => formProblems(form, false))

function request(): ModelRequest {
  return {
    name: form.name.trim(),
    target: props.target.objectId!,
    drivers: props.drivers.map((d) => d.objectId!),
    aggregation: form.aggregation as ModelRequest['aggregation'],
    period: periodOf(form),
  }
}

function errorText(e: unknown): string {
  const messages = serverMessages(e)
  return messages.length ? messages.join(' ') : writeErrorText(e, t)
}

async function preview() {
  error.value = null
  await run(async () => {
    try {
      fit.value = await previewModel(auth.http, request(), locale.value)
    } catch (e) {
      error.value = errorText(e)
    }
  })
}

async function save() {
  error.value = null
  await run(async () => {
    try {
      emit('created', await createModel(auth.http, request(), locale.value))
    } catch (e) {
      error.value = errorText(e)
    }
  })
}

const fixed = (v: number | null, digits: number) => (v === null ? '–' : formatNumber(v, locale.value, { min: digits, max: digits }))
const problemText = (p: string | null) => (p ? t('analysis.model.fitProblem.' + p) : '')
</script>

<template>
  <EditDialog :title="t('analysis.model.saveTitle')" :busy="busy" @close="emit('close')">
    <p class="edit-hint">{{ t('analysis.model.saveHint', { target: target.name, drivers: drivers.map((d) => d.name).join(', ') }) }}</p>
    <div class="edit-field">
      <label :for="uid + '-name'">{{ t('analysis.model.name') }}</label>
      <input :id="uid + '-name'" v-model="form.name" class="model-name" type="text" maxlength="100" :disabled="busy" autofocus required />
      <p class="edit-hint">{{ t('analysis.model.nameHint', { name: form.name.trim() || '…' }) }}</p>
    </div>
    <div class="edit-field">
      <label :for="uid + '-agg'">{{ t('analysis.model.aggregation') }}</label>
      <select :id="uid + '-agg'" v-model="form.aggregation" class="model-aggregation" :disabled="busy">
        <option value="" disabled>{{ t('analysis.model.chooseAggregation') }}</option>
        <option v-for="a in MODEL_AGGREGATIONS" :key="a" :value="a">{{ t('analysis.model.agg.' + a) }}</option>
      </select>
    </div>
    <fieldset class="edit-field model-period">
      <legend>{{ t('analysis.model.period') }}</legend>
      <label class="model-mode"><input v-model="form.mode" type="radio" value="FIXED" :disabled="busy" /> {{ t('analysis.model.fixed') }}</label>
      <div v-if="form.mode === 'FIXED'" class="model-dates">
        <label>{{ t('analysis.model.from') }} <input v-model="form.from" class="model-from" type="date" :disabled="busy" /></label>
        <label>{{ t('analysis.model.to') }} <input v-model="form.to" class="model-to" type="date" :disabled="busy" /></label>
      </div>
      <label class="model-mode"><input v-model="form.mode" type="radio" value="RELATIVE" :disabled="busy" /> {{ t('analysis.model.relative') }}</label>
      <div v-if="form.mode === 'RELATIVE'" class="model-dates">
        <input v-model.number="form.count" class="model-count" type="number" min="1" step="1" :aria-label="t('analysis.model.count')" :disabled="busy" />
        <select v-model="form.unit" class="model-unit" :aria-label="t('analysis.model.unit')" :disabled="busy">
          <option value="months">{{ t('analysis.model.months') }}</option>
          <option value="weeks">{{ t('analysis.model.weeks') }}</option>
          <option value="days">{{ t('analysis.model.days') }}</option>
        </select>
        <p class="edit-hint">{{ t('analysis.model.relativeHint') }}</p>
      </div>
    </fieldset>
    <ul v-if="problems.length && (form.name || problems.some((p) => p !== 'name'))" class="edit-warnings model-problems">
      <li v-for="p in problems" :key="p">{{ t('analysis.model.problem.' + p) }}</li>
    </ul>
    <div v-if="fit" class="model-fit" role="status">
      <p v-if="!fit.ok" class="alert alert-error">{{ problemText(fit.problem) }}</p>
      <dl v-else class="edit-facts">
        <dt>{{ t('analysis.model.fitPeriod') }}</dt>
        <dd>{{ fit.period ? `${fit.period.from} – ${fit.period.to}` : '–' }}</dd>
        <dt>{{ t('analysis.regression.n') }}</dt>
        <dd>{{ fit.n }}</dd>
        <dt>R²</dt>
        <dd>{{ fixed(fit.rSquared, 3) }}</dd>
        <dt>CV(RMSE)</dt>
        <dd>{{ fit.cvRmse === null ? '–' : fixed(fit.cvRmse * 100, 1) + ' %' }}</dd>
        <dt>{{ t('analysis.model.expression') }}</dt>
        <dd><code>{{ fit.expression }}</code></dd>
      </dl>
    </div>
    <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>

    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button type="button" class="btn btn-secondary model-preview" :disabled="busy || previewProblems.length > 0" @click="preview">{{ t('analysis.model.preview') }}</button>
      <button type="button" class="btn btn-primary edit-submit model-save" :disabled="busy || problems.length > 0" @click="save">
        {{ busy ? t('analysis.model.saving') : t('analysis.model.save') }}
      </button>
    </template>
  </EditDialog>
</template>

<style scoped>
.model-period {
  border: 0;
  padding: 0;
}

.model-period legend {
  font-weight: 600;
  margin-bottom: 0.3rem;
}

.model-mode {
  display: flex;
  align-items: center;
  gap: 0.4rem;
  margin: 0.3rem 0;
}

.model-mode input {
  width: auto;
  margin: 0;
}

.model-dates {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem 1rem;
  align-items: center;
  margin: 0 0 0.4rem 1.5rem;
}

.model-dates input[type='number'] {
  width: 6rem;
}

.model-dates select,
.model-dates input {
  width: auto;
}

.model-fit code {
  overflow-wrap: anywhere;
}
</style>
