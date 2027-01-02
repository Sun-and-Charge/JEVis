<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { applyBulk, loadUnits, previewBulk, type BulkPreview, type BulkResult, type UnitOption } from '../../api/objects'
import { BULK_CHOICES, bulkRequest, bulkValueText, emptyBulkForm, pathText, shortPathText, type BulkForm, type GapEntryForm } from '../../admin/cleanData'
import { COMMON_PERIODS, objectErrorText } from '../../admin/objects'
import { useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'

/* design system 8: the panel asks before unsaved entries are discarded */
const editDialog = ref<InstanceType<typeof EditDialog> | null>(null)
import GapFillingEditor from './GapFillingEditor.vue'

/*
 * "Massenänderung …" (E10.3, as the Control Center's "Rekursiv" menu): one change for the object and everything
 * below it — limits (manual or automatic from the values of a range), gap filling, multiplier / differential, unit /
 * period, enable / disable. The server lists the affected objects with before → after (and those skipped for lack of
 * the write right); "Übernehmen" writes them. Nothing is recalculated; the result offers "Neu berechnen" where the
 * start object can be recalculated.
 */

const props = defineProps<{ objectId: number; name: string; canRecalc?: boolean }>()
const emit = defineEmits<{ close: []; done: [result: BulkResult]; recalc: [] }>()

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `obj-bulk-${Math.random().toString(36).slice(2, 9)}`
const id = (s: string) => `${uid}-${s}`

const form = ref<BulkForm>(emptyBulkForm(locale.value, [t('objects.clean.stepName', { n: 1 }), t('objects.clean.stepName', { n: 2 })]))
const problem = ref<string | null>(null)
const error = ref<string | null>(null)
const preview = shallowRef<BulkPreview | null>(null)
/** the request the preview was made for (a changed form needs a new preview) */
const previewKey = ref<string | null>(null)
const result = shallowRef<BulkResult | null>(null)

const request = computed(() => bulkRequest(form.value, locale.value))
const requestKey = computed(() => JSON.stringify(request.value))
watch(requestKey, (k) => {
  if (preview.value && k !== previewKey.value) preview.value = null
})

/* ---------- units (as the units dialog) ---------- */
const units = shallowRef<UnitOption[]>([])
const unitState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const unitKey = ref('')
const NONE_UNIT = '#none'

async function loadUnitList() {
  unitState.value = 'loading'
  try {
    const answer = await loadUnits(auth.http)
    units.value = Array.isArray(answer) ? answer.filter((u) => u && typeof u.label === 'string') : []
    unitState.value = 'ready'
  } catch {
    unitState.value = 'error'
  }
}
watch(
  () => form.value.choice,
  (c) => {
    if (c === 'unitPeriod' && unitState.value === 'idle') void loadUnitList()
  },
)
const groups = computed(() => {
  const map = new Map<string, UnitOption[]>()
  for (const u of units.value) {
    if (!u.label) continue
    const list = map.get(u.group) ?? []
    list.push(u)
    map.set(u.group, list)
  }
  return [...map.entries()].map(([group, list]) => ({ group, label: te('objects.unitGroup.' + group) ? t('objects.unitGroup.' + group) : group, list }))
})
function setUnit(key: string) {
  unitKey.value = key
  const none = units.value.find((u) => !u.label)
  const option = key === NONE_UNIT ? (none ?? { label: '', formula: '', prefix: 'NONE' }) : units.value.find((u) => u.label === key)
  form.value = { ...form.value, unit: key && option ? { label: option.label, formula: option.formula, prefix: option.prefix } : null }
}

function setGap(entries: GapEntryForm[]) {
  form.value = { ...form.value, gapEntries: entries }
}

/* ---------- preview and apply ---------- */
async function loadPreview() {
  problem.value = null
  error.value = null
  const r = request.value
  if ('problem' in r) {
    problem.value = t(r.problem, r.values ?? {})
    return
  }
  await run(async () => {
    try {
      const answer = await previewBulk(auth.http, props.objectId, r.action, r.options)
      preview.value = { ...answer, objects: Array.isArray(answer?.objects) ? answer.objects : [] }
      previewKey.value = requestKey.value
    } catch (e) {
      error.value = objectErrorText(e, t)
    }
  })
}

async function apply() {
  const r = request.value
  if (!preview.value || 'problem' in r || previewKey.value !== requestKey.value) return
  error.value = null
  await run(async () => {
    try {
      result.value = await applyBulk(auth.http, props.objectId, r.action, r.options)
      emit('done', result.value)
    } catch (e) {
      error.value = objectErrorText(e, t)
    }
  })
}

const allowedCount = computed(() => preview.value?.allowedCount ?? preview.value?.objects.filter((o) => o.allowed).length ?? 0)
const reasonText = (reason: string | null | undefined) => (reason ? (te('objects.recalc.reason.' + reason) ? t('objects.recalc.reason.' + reason) : reason) : t('objects.recalc.skipped'))
const valueText = (v: unknown) => bulkValueText(v, locale.value, t)
/* the recalculation fits changes of the values' processing, not units or enabling */
const offerRecalc = computed(() => props.canRecalc === true && !!result.value?.changed && ['limitsManual', 'limitsAuto', 'gapFilling', 'multiplier'].includes(form.value.choice))
</script>

<template>
  <EditDialog ref="editDialog" panel guard :title="t('objects.bulk.title', { name })" :busy="busy" wide class="obj-preview-backdrop" @close="emit('close')">
    <template v-if="!result">
      <p class="edit-hint">{{ t('objects.bulk.hint') }}</p>
      <form :id="id('form')" novalidate @submit.prevent="loadPreview">
        <div class="edit-field">
          <label :for="id('choice')">{{ t('objects.bulk.action') }}</label>
          <select :id="id('choice')" v-model="form.choice" :disabled="busy">
            <option v-for="c in BULK_CHOICES" :key="c" :value="c">{{ t('objects.bulk.choice.' + c) }}</option>
          </select>
        </div>

        <!-- limits, manual -->
        <div v-if="form.choice === 'limitsManual'" class="obj-clean-grid">
          <span v-for="k in (['step1Min', 'step1Max', 'step2Min', 'step2Max'] as const)" :key="k" class="edit-field">
            <label :for="id(k)">{{ t('objects.bulk.field.' + k) }}</label>
            <input :id="id(k)" v-model="form[k]" type="text" inputmode="decimal" :disabled="busy" />
          </span>
        </div>

        <!-- limits, automatic -->
        <template v-else-if="form.choice === 'limitsAuto'">
          <p class="edit-hint">{{ t('objects.bulk.autoHint') }}</p>
          <div class="obj-clean-grid">
            <span class="edit-field">
              <label :for="id('af')">{{ t('objects.from') }}</label>
              <input :id="id('af')" v-model="form.autoFrom" type="datetime-local" :disabled="busy" />
            </span>
            <span class="edit-field">
              <label :for="id('au')">{{ t('objects.until') }}</label>
              <input :id="id('au')" v-model="form.autoUntil" type="datetime-local" :disabled="busy" />
            </span>
            <span class="edit-field">
              <label :for="id('tmin')">{{ t('objects.bulk.field.toleranceMin') }}</label>
              <input :id="id('tmin')" v-model="form.toleranceMin" type="text" inputmode="decimal" :disabled="busy" />
            </span>
            <span class="edit-field">
              <label :for="id('tmax')">{{ t('objects.bulk.field.toleranceMax') }}</label>
              <input :id="id('tmax')" v-model="form.toleranceMax" type="text" inputmode="decimal" :disabled="busy" />
            </span>
          </div>
          <label class="adm-check"><input v-model="form.minZero" type="checkbox" :disabled="busy" /> {{ t('objects.bulk.field.minZero') }}</label>
        </template>

        <!-- gap filling -->
        <GapFillingEditor v-else-if="form.choice === 'gapFilling'" :entries="form.gapEntries" :disabled="busy" @update:entries="setGap" />

        <!-- multiplier / differential -->
        <div v-else-if="form.choice === 'multiplier'" class="obj-clean-grid">
          <span class="edit-field">
            <label :for="id('mul')">{{ t('objects.bulk.field.multiplier') }}</label>
            <input :id="id('mul')" v-model="form.multiplier" type="text" inputmode="decimal" :disabled="busy" :aria-describedby="id('mulh')" />
            <span :id="id('mulh')" class="edit-hint">{{ t('objects.bulk.emptyUnchanged') }}</span>
          </span>
          <span class="edit-field">
            <label :for="id('diff')">{{ t('objects.bulk.field.differential') }}</label>
            <select :id="id('diff')" v-model="form.differential" :disabled="busy">
              <option value="">{{ t('objects.bulk.unchanged') }}</option>
              <option value="true">{{ t('admin.yes') }}</option>
              <option value="false">{{ t('admin.no') }}</option>
            </select>
          </span>
          <span class="edit-field">
            <label :for="id('vf')">{{ t('objects.validFrom') }}<span class="iso-req" aria-hidden="true"> *</span></label>
            <input :id="id('vf')" v-model="form.validFrom" type="datetime-local" :disabled="busy" />
          </span>
        </div>

        <!-- unit / period -->
        <template v-else-if="form.choice === 'unitPeriod'">
          <div class="obj-clean-grid">
            <span class="edit-field">
              <label :for="id('unit')">{{ t('objects.bulk.field.unit') }}</label>
              <select :id="id('unit')" :value="unitKey" :disabled="busy || unitState !== 'ready'" @change="setUnit(($event.target as HTMLSelectElement).value)">
                <option value="">{{ t('objects.bulk.unchanged') }}</option>
                <option :value="NONE_UNIT">{{ t('objects.noUnit') }}</option>
                <optgroup v-for="g in groups" :key="g.group" :label="g.label">
                  <option v-for="u in g.list" :key="u.label" :value="u.label">{{ u.label }}</option>
                </optgroup>
              </select>
            </span>
            <span class="edit-field">
              <label :for="id('period')">{{ t('objects.bulk.field.period') }}</label>
              <input :id="id('period')" v-model="form.period" type="text" :list="id('periods')" placeholder="PT15M" :disabled="busy" :aria-describedby="id('ph')" />
              <span :id="id('ph')" class="edit-hint">{{ t('objects.bulk.emptyUnchanged') }}</span>
            </span>
            <span class="edit-field">
              <label :for="id('pvf')">{{ t('objects.validFrom') }}</label>
              <input :id="id('pvf')" v-model="form.validFrom" type="datetime-local" :disabled="busy" :aria-describedby="id('pvfh')" />
              <span :id="id('pvfh')" class="edit-hint">{{ t('objects.bulk.periodValidFrom') }}</span>
            </span>
          </div>
          <datalist :id="id('periods')">
            <option v-for="p in COMMON_PERIODS" :key="p" :value="p" />
          </datalist>
          <p class="edit-hint">{{ t('objects.bulk.unitHint') }}</p>
          <p v-if="unitState === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
          <p v-else-if="unitState === 'error'" class="alert alert-error" role="alert">
            {{ t('objects.unitsLoadError') }} <button type="button" class="btn-link" @click="loadUnitList">{{ t('modules.retry') }}</button>
          </p>
        </template>

        <!-- enable / disable -->
        <template v-else-if="form.choice === 'enabled'">
          <fieldset class="edit-field">
            <legend>{{ t('objects.bulk.field.enabled') }}</legend>
            <label class="adm-check"><input v-model="form.enabled" type="radio" :value="true" :name="id('en')" :disabled="busy" /> {{ t('objects.bulk.enable') }}</label>
            <label class="adm-check"><input v-model="form.enabled" type="radio" :value="false" :name="id('en')" :disabled="busy" /> {{ t('objects.bulk.disable') }}</label>
          </fieldset>
          <div class="edit-field">
            <label :for="id('class')">{{ t('objects.bulk.field.className') }}</label>
            <input :id="id('class')" v-model="form.className" type="text" :list="id('classes')" :placeholder="t('objects.bulk.allClasses')" :disabled="busy" />
            <datalist :id="id('classes')">
              <option v-for="c in ['Data', 'Clean Data', 'Math Data', 'Forecast Data', 'Calculation']" :key="c" :value="c" />
            </datalist>
          </div>
        </template>

        <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
        <button type="submit" class="btn btn-secondary" :disabled="busy">{{ t('objects.bulk.preview') }}</button>
      </form>

      <section v-if="preview" class="obj-bulk-preview" :aria-label="t('objects.bulk.previewTitle')">
        <p v-if="!preview.objects.length" class="muted" role="status">{{ t('objects.bulk.noObjects') }}</p>
        <template v-else>
          <p role="status">{{ t('objects.bulk.summary', { n: allowedCount, total: preview.count ?? preview.objects.length }) }}</p>
          <div class="obj-inputs-wrap">
            <table class="mod-table obj-bulk-table">
              <caption class="visually-hidden">{{ t('objects.bulk.previewTitle') }}</caption>
              <thead>
                <tr>
                  <th scope="col">{{ t('objects.bulk.col.object') }}</th>
                  <th scope="col">{{ t('objects.col.class') }}</th>
                  <th scope="col">{{ t('objects.bulk.col.before') }}</th>
                  <th scope="col">{{ t('objects.bulk.col.after') }}</th>
                  <th scope="col">{{ t('objects.recalc.col.state') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="o in preview.objects" :key="o.id" :class="{ 'is-skipped': !o.allowed }">
                  <th scope="row">
                    {{ o.name }} <span class="muted">({{ o.id }})</span>
                    <span v-if="pathText(o.path)" class="muted obj-recalc-path" :title="pathText(o.path)">{{ shortPathText(o.path) }}</span>
                  </th>
                  <td>{{ o.classLabel || o.className || '' }}</td>
                  <td>{{ valueText(o.before) }}</td>
                  <td>{{ valueText(o.after) }}</td>
                  <td>{{ o.allowed ? t('objects.bulk.willChange') : reasonText(o.reason) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </section>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </template>

    <section v-else class="obj-bulk-result" :aria-label="t('objects.bulk.resultTitle')">
      <p class="alert alert-ok edit-result" role="status">{{ t('objects.bulk.result', { n: result.changed }, result.changed) }}</p>
      <template v-if="result.failed?.length">
        <h3 class="adm-subtitle">{{ t('objects.bulk.failed') }}</h3>
        <ul class="obj-job-errors">
          <li v-for="f in result.failed" :key="f.id" class="iso-field-error">{{ f.name }} ({{ f.id }}){{ f.error ? ': ' + f.error : '' }}</li>
        </ul>
      </template>
      <p class="edit-hint">
        {{ t('objects.bulk.noRecalc') }}
        <button v-if="offerRecalc" type="button" class="btn-link" @click="emit('recalc')">{{ t('objects.recalc.button') }}</button>
      </p>
    </section>

    <template #footer>
      <template v-if="!result">
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="editDialog?.requestClose()">{{ t('edit.cancel') }}</button>
        <button type="button" class="btn btn-primary edit-submit" :disabled="busy || !preview || !allowedCount" @click="apply">
          {{ busy ? t('edit.saving') : t('objects.bulk.apply') }}
        </button>
      </template>
      <button v-else type="button" class="btn btn-primary edit-submit" @click="emit('close')">{{ t('edit.close') }}</button>
    </template>
  </EditDialog>
</template>
