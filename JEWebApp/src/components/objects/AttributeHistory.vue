<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { deleteSample, deleteSampleRange, loadSamples, writeAttribute, type AttributeField, type DependentsReset, type Sample } from '../../api/objects'
import type { Version } from '../../api/admin'
import { draftValue, initialDraft, objectErrorText, samplesOf, SIMPLE_EDITORS, tsText, unitText, valueText, versionOf, type Draft } from '../../admin/objects'
import { fromDateTimeInput, isoWithOffset, useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import EditDialog from '../edit/EditDialog.vue'
import { correctedCount, reasonOk } from '../../corrections/corrections'
import CorrectedMarker from '../corrections/CorrectedMarker.vue'
import CorrectionDetailDialog from '../corrections/CorrectionDetailDialog.vue'
import CorrectionReason from '../corrections/CorrectionReason.vue'
import EstimatedTag from '../marks/EstimatedTag.vue'
import { asMark } from '../../analysis/marks'

/*
 * "Verlauf" of one attribute (E10.2) in a side panel: the samples newest first (100), a value changed at its time
 * (PUT with `from`), one sample or a time range deleted after a question. Writing needs the write right, deleting the
 * delete right on the object. R11: changing or deleting a value needs "Grund der Korrektur"; corrected values of
 * "Value" are marked, a click shows their changes. R12: estimated / marked values get the tag "geschätzt 38 %".
 */

const props = defineProps<{
  objectId: number
  field: AttributeField
  version: Version
  canWrite: boolean
  canDelete: boolean
  /** decimals of numbers ("Decimal Places" of the data row), else up to 6 */
  decimals?: number | null
}>()
const emit = defineEmits<{ close: []; changed: [] }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `obj-hist-${Math.random().toString(36).slice(2, 9)}`

const samples = shallowRef<Sample[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const message = ref<string | null>(null)
const error = ref<string | null>(null)
let version = props.version

const editable = computed(() => props.canWrite && SIMPLE_EDITORS.includes(props.field.editor))
const editing = ref<string | null>(null)
const editDraft = ref<Draft>('')
const editProblem = ref<string | null>(null)
/* R11: reason of a change (edit) or a delete (one sample or a range) */
const editReason = ref('')
const deleteReason = ref('')
const detailOf = ref<Sample | null>(null)
const corrected = (s: Sample) => (props.field.name === 'Value' ? correctedCount(s) : 0)
const markOfSample = (s: Sample) => asMark(s.mark)
/* only the values ("Value") keep a correction history; other attributes need no reason */
const needsReason = computed(() => props.field.name === 'Value')
const reasonGiven = (text: string) => !needsReason.value || reasonOk(text)

const confirmOne = ref<Sample | null>(null)
const rangeFrom = ref('')
const rangeUntil = ref('')
const rangeProblem = ref<string | null>(null)
const confirmRange = ref(false)
const confirmError = ref<string | null>(null)
/* E10.3: deleting a range of "Value" also resets the derived rows (clean data, calculations) from its start */
const offerDependents = computed(() => props.field.name === 'Value')
const withDependents = ref(offerDependents.value)

/** `dependents: {rows, samples}` of the answer of a range delete, null without. */
function dependentsOf(answer: unknown): DependentsReset | null {
  const d = answer && typeof answer === 'object' ? (answer as { dependents?: unknown }).dependents : null
  if (!d || typeof d !== 'object') return null
  const rows = Number((d as DependentsReset).rows)
  const count = Number((d as DependentsReset).samples)
  return Number.isFinite(rows) ? { rows, samples: Number.isFinite(count) ? count : 0 } : null
}

const title = computed(() => t('objects.historyTitle', { name: props.field.label || props.field.name }))
/* numbers are shown in the display unit (as the Control Center's sample table) */
const unit = computed(() => (['number', 'integer'].includes(props.field.editor) ? unitText(props.field.displayUnit) || unitText(props.field.inputUnit) : ''))
const isNumber = computed(() => ['number', 'integer'].includes(props.field.editor))

async function load() {
  state.value = 'loading'
  try {
    samples.value = samplesOf(await loadSamples(auth.http, props.objectId, props.field.name, { limit: 100 }))
    state.value = 'ready'
  } catch {
    state.value = 'error'
  }
}

onMounted(load)

function startEdit(s: Sample) {
  editing.value = s.ts
  editDraft.value = initialDraft({ ...props.field, value: s.value }, locale.value)
  editProblem.value = null
  editReason.value = ''
}

async function saveEdit(s: Sample) {
  const conv = draftValue({ ...props.field, value: s.value }, editDraft.value, locale.value)
  if ('problem' in conv) {
    editProblem.value = t(conv.problem, conv.values ?? {})
    return
  }
  if (!reasonGiven(editReason.value)) {
    editProblem.value = t('corrections.reason.required')
    return
  }
  await run(async () => {
    try {
      const answer = await writeAttribute(auth.http, props.objectId, props.field.name, { value: conv.value, from: s.ts, version, reason: needsReason.value ? editReason.value : null })
      version = versionOf(answer) ?? version
      editing.value = null
      message.value = t('objects.sampleSaved')
      emit('changed')
      await load()
    } catch (e) {
      editProblem.value = objectErrorText(e, t)
    }
  })
}

async function doDeleteOne() {
  const s = confirmOne.value
  if (!s || !reasonGiven(deleteReason.value)) return
  await run(async () => {
    try {
      await deleteSample(auth.http, props.objectId, props.field.name, s.ts, needsReason.value ? deleteReason.value : null)
      confirmOne.value = null
      message.value = t('objects.sampleDeleted')
      emit('changed')
      await load()
    } catch (e) {
      confirmError.value = objectErrorText(e, t)
    }
  })
}

function askRange() {
  rangeProblem.value = null
  const from = fromDateTimeInput(rangeFrom.value)
  const until = fromDateTimeInput(rangeUntil.value)
  if (from == null || until == null || until < from) {
    rangeProblem.value = t('objects.problem.range')
    return
  }
  confirmError.value = null
  deleteReason.value = ''
  confirmRange.value = true
}

function askOne(s: Sample) {
  confirmError.value = null
  deleteReason.value = ''
  confirmOne.value = s
}

async function doDeleteRange() {
  const from = isoWithOffset(fromDateTimeInput(rangeFrom.value)!)
  const until = isoWithOffset(fromDateTimeInput(rangeUntil.value)!)
  if (!reasonGiven(deleteReason.value)) return
  await run(async () => {
    try {
      const answer = await deleteSampleRange(auth.http, props.objectId, props.field.name, from, until, withDependents.value, needsReason.value ? deleteReason.value : null)
      confirmRange.value = false
      const dep = dependentsOf(answer)
      message.value = dep
        ? t('objects.rangeDeletedDependents', { rows: dep.rows, samples: dep.samples.toLocaleString(locale.value) }, dep.rows)
        : t('objects.rangeDeleted')
      emit('changed')
      await load()
    } catch (e) {
      confirmError.value = objectErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="title" :busy="busy" class="obj-panel-backdrop" @close="emit('close')">
    <p v-if="message" class="alert alert-ok edit-result" role="status">{{ message }}</p>
    <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('modules.loadError') }} <button type="button" class="btn-link" @click="load">{{ t('modules.retry') }}</button>
    </p>
    <template v-else>
      <p v-if="!samples.length" class="muted">{{ t('objects.noSamples') }}</p>
      <table v-else class="mod-table obj-history">
        <caption class="visually-hidden">{{ title }}</caption>
        <thead>
          <tr>
            <th scope="col">{{ t('objects.col.time') }}</th>
            <th scope="col" :class="{ 'obj-num': isNumber }">{{ unit ? t('objects.col.valueIn', { unit }) : t('objects.col.value') }}</th>
            <th scope="col"><span class="visually-hidden">{{ t('objects.col.actions') }}</span></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="s in samples" :key="s.ts">
            <th scope="row" class="obj-ts">{{ tsText(s.ts, locale) }}</th>
            <td :class="{ 'obj-num': isNumber && editing !== s.ts }">
              <template v-if="editing === s.ts">
                <input
                  v-if="typeof editDraft === 'boolean'"
                  type="checkbox"
                  :checked="editDraft"
                  :aria-label="t('objects.col.value')"
                  @change="editDraft = ($event.target as HTMLInputElement).checked"
                />
                <input v-else :value="typeof editDraft === 'string' ? editDraft : ''" type="text" @input="editDraft = ($event.target as HTMLInputElement).value" :aria-label="t('objects.col.value')" @keydown.enter.prevent="saveEdit(s)" />
                <CorrectionReason v-if="needsReason" v-model="editReason" :disabled="busy" />
                <p v-if="editProblem" class="iso-field-error" role="alert">{{ editProblem }}</p>
              </template>
              <template v-else>
                {{ valueText(field, s.value, locale, t, decimals) }}
                <CorrectedMarker v-if="corrected(s) > 0" :time="tsText(s.ts, locale)" :count="corrected(s)" @open="detailOf = s" />
                <EstimatedTag v-if="markOfSample(s)" :mark="markOfSample(s)!" />
                <span v-if="s.note" class="muted obj-note">{{ s.note }}</span>
              </template>
            </td>
            <td class="obj-row-actions">
              <template v-if="editing === s.ts">
                <button type="button" class="btn btn-secondary btn-sm" :disabled="busy || !reasonGiven(editReason)" @click="saveEdit(s)">{{ t('edit.save') }}</button>
                <button type="button" class="btn btn-secondary btn-sm" :disabled="busy" @click="editing = null">{{ t('edit.cancel') }}</button>
              </template>
              <template v-else>
                <button v-if="editable" type="button" class="btn btn-secondary btn-sm" :disabled="busy" @click="startEdit(s)">{{ t('objects.edit') }}</button>
                <button v-if="canDelete" type="button" class="btn btn-secondary btn-sm is-danger" :disabled="busy" @click="askOne(s)">
                  {{ t('objects.delete') }}
                </button>
              </template>
            </td>
          </tr>
        </tbody>
      </table>
      <p v-if="samples.length >= 100" class="edit-hint">{{ t('objects.historyLimit') }}</p>

      <fieldset v-if="canDelete" class="obj-range">
        <legend>{{ t('objects.deleteRange') }}</legend>
        <div class="obj-inline">
          <span class="edit-field">
            <label :for="uid + '-from'">{{ t('objects.from') }}</label>
            <input :id="uid + '-from'" v-model="rangeFrom" type="datetime-local" />
          </span>
          <span class="edit-field">
            <label :for="uid + '-until'">{{ t('objects.until') }}</label>
            <input :id="uid + '-until'" v-model="rangeUntil" type="datetime-local" />
          </span>
          <button type="button" class="btn btn-secondary is-danger" :disabled="busy" @click="askRange">{{ t('objects.deleteRangeButton') }}</button>
        </div>
        <label v-if="offerDependents" class="adm-check obj-dependents">
          <input v-model="withDependents" type="checkbox" :disabled="busy" :aria-describedby="uid + '-deph'" /> {{ t('objects.dependents') }}
        </label>
        <p v-if="offerDependents" :id="uid + '-deph'" class="edit-hint">{{ t('objects.dependentsHint') }}</p>
        <p v-if="rangeProblem" class="iso-field-error" role="alert">{{ rangeProblem }}</p>
      </fieldset>
    </template>
    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.close') }}</button>
    </template>
  </EditDialog>

  <ConfirmDialog
    v-if="confirmOne"
    :title="t('objects.deleteSampleTitle')"
    :message="t('objects.deleteSampleQuestion', { time: tsText(confirmOne.ts, locale) })"
    :confirm-label="t('objects.delete')"
    :busy="busy"
    :error="confirmError"
    :confirm-disabled="!reasonGiven(deleteReason)"
    danger
    @confirm="doDeleteOne"
    @cancel="confirmOne = null"
  >
    <CorrectionReason v-if="needsReason" v-model="deleteReason" :disabled="busy" />
  </ConfirmDialog>
  <ConfirmDialog
    v-if="confirmRange"
    :title="t('objects.deleteRangeTitle')"
    :message="t('objects.deleteRangeQuestion', { from: tsText(isoWithOffset(fromDateTimeInput(rangeFrom)!), locale), until: tsText(isoWithOffset(fromDateTimeInput(rangeUntil)!), locale) })"
    :confirm-label="t('objects.delete')"
    :busy="busy"
    :error="confirmError"
    :confirm-disabled="!reasonGiven(deleteReason)"
    danger
    @confirm="doDeleteRange"
    @cancel="confirmRange = false"
  >
    <CorrectionReason v-if="needsReason" v-model="deleteReason" :disabled="busy" />
  </ConfirmDialog>
  <CorrectionDetailDialog v-if="detailOf" :row-id="objectId" :from="detailOf.ts" :time="tsText(detailOf.ts, locale)" @close="detailOf = null" />
</template>
