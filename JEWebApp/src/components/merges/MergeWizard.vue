<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2027 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import VChart from 'vue-echarts'
import { echartsLocale } from '../../analysis/echarts'
import type { PickedRow } from '../../analysis/editor'
import { formatNumber } from '../../analysis/format'
import { HttpError } from '../../api/http'
import { createMerge, MERGE_PERIODS, previewMerge, updateMerge, type Merge, type MergePreview } from '../../api/merges'
import { co2ErrorText } from '../../co2/co2'
import { serverMessages } from '../../iso/edit'
import { mergePreviewOption, sourceColor } from '../../merges/chart'
import {
  definitionOf,
  draftOf,
  draftRequest,
  emptyDraft,
  emptySource,
  MAX_SOURCES,
  moveSource,
  percent,
  problemText,
  sourceProblems,
  suggestKey,
  type MergeDraft,
  type SourceDraft,
} from '../../merges/merges'
import { useAuthStore } from '../../stores/auth'
import RowPickerDialog from '../analysis/edit/RowPickerDialog.vue'
import EditDialog from '../edit/EditDialog.vue'

/* design system 8: the panel asks before unsaved entries are discarded */
const editDialog = ref<InstanceType<typeof EditDialog> | null>(null)

/*
 * Wizard of a merged series (R07, docs/CANONICAL-SERIES.md section 7): sources (clean rows or invoices of a meter
 * point), order and validity, target period and unit, live preview with the share of each source, and where the
 * series is stored. Editing sends the version (409 = changed elsewhere, reloaded by the page).
 */

const props = defineProps<{ merge?: Merge | null; initialParent?: { id: number; name: string } | null }>()
const emit = defineEmits<{ saved: [merge: Merge]; close: []; conflict: [] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const uid = `merge-${Math.random().toString(36).slice(2, 8)}`

const editing = computed(() => !!props.merge)
const draft = ref<MergeDraft>(props.merge ? draftOf(props.merge) : emptyDraft())
if (!props.merge && props.initialParent) {
  draft.value.parent = props.initialParent.id
  draft.value.parentName = props.initialParent.name
}

const STEPS = ['sources', 'order', 'target', 'preview', 'save'] as const
type Step = (typeof STEPS)[number]
const step = ref<Step>(editing.value ? 'order' : 'sources')
const stepIndex = computed(() => STEPS.indexOf(step.value))
const go = (s: Step) => (step.value = s)

/* ---------- pickers ---------- */
type PickerTarget = { kind: 'row' | 'directory'; source: SourceDraft } | { kind: 'parent' }
const picker = ref<PickerTarget | null>(null)
const usedKeys = () => draft.value.sources.map((s) => s.key)

function addSource(type: 'ROW' | 'INVOICE') {
  if (draft.value.sources.length >= MAX_SOURCES) return
  const s = emptySource(type, usedKeys())
  draft.value.sources.push(s)
  picker.value = { kind: type === 'ROW' ? 'row' : 'directory', source: s }
}

function removeSource(i: number) {
  draft.value.sources.splice(i, 1)
}

function onPick(list: PickedRow[]) {
  const target = picker.value
  picker.value = null
  const p = list[0]
  if (!target || !p) return
  if (target.kind === 'parent') {
    draft.value.parent = p.node.id
    draft.value.parentName = p.node.name
    return
  }
  const s = draft.value.sources.find((x) => x.uid === target.source.uid)
  if (!s) return
  if (target.kind === 'row') {
    s.row = p.node.id
    s.rowName = p.node.name
    s.rowUnit = p.node.unit ?? null
    const others = draft.value.sources.filter((x) => x.uid !== s.uid).map((x) => x.key)
    if (/^QUELLE\d*$/.test(s.key)) s.key = suggestKey(p.node.name, others)
    if (!s.label) s.label = p.node.name
    if (draft.value.sources[0]?.uid === s.uid && p.node.unit && !editing.value) draft.value.unit = p.node.unit
  } else {
    s.directory = p.node.id
    s.directoryName = p.node.name
  }
}

function closePicker() {
  const target = picker.value
  picker.value = null
  /* a new source without a row or folder is dropped again */
  if (target && target.kind !== 'parent') {
    const s = target.source
    if ((s.type === 'ROW' && s.row === null) || (s.type === 'INVOICE' && s.directory === null)) {
      const i = draft.value.sources.findIndex((x) => x.uid === s.uid)
      if (i >= 0 && !s.meterPoint) draft.value.sources.splice(i, 1)
    }
  }
}

/* ---------- live preview (on the preview step) ---------- */
const problems = computed(() => sourceProblems(draft.value))
const preview = shallowRef<MergePreview | null>(null)
const previewState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const previewError = ref<string[]>([])
const previewFrom = ref('')
const previewTo = ref('')
let timer: ReturnType<typeof setTimeout> | null = null
let controller: AbortController | null = null

function schedulePreview() {
  if (timer) clearTimeout(timer)
  controller?.abort()
  if (step.value !== 'preview' || problems.value.length) {
    if (problems.value.length) {
      preview.value = null
      previewState.value = 'idle'
    }
    return
  }
  timer = setTimeout(async () => {
    controller = new AbortController()
    const mine = controller
    previewState.value = 'loading'
    const wait = Number(draft.value.waitHours)
    try {
      const answer = await previewMerge(
        auth.http,
        {
          definition: definitionOf(draft.value),
          ...(previewFrom.value ? { from: previewFrom.value + 'T00:00:00' } : {}),
          ...(previewTo.value ? { to: previewTo.value + 'T00:00:00' } : {}),
          ...(Number.isInteger(wait) && wait >= 0 ? { waitHours: wait } : {}),
          ...(draft.value.parent !== null ? { parent: draft.value.parent } : {}),
        },
        locale.value,
        mine.signal,
      )
      if (mine.signal.aborted) return
      preview.value = answer
      previewError.value = []
      previewState.value = 'ready'
    } catch (e) {
      if (mine.signal.aborted) return
      const messages = serverMessages(e)
      previewError.value = messages.length ? messages : e instanceof HttpError && e.status === 404 ? [t('merges.preview.notReadable')] : [co2ErrorText(e, t)]
      preview.value = null
      previewState.value = 'error'
    }
  }, 400)
}
watch(() => [step.value, JSON.stringify(definitionOf(draft.value)), draft.value.waitHours, previewFrom.value, previewTo.value], schedulePreview, { immediate: true })
onBeforeUnmount(() => {
  if (timer) clearTimeout(timer)
  controller?.abort()
})

const labels = computed<Record<string, string>>(() => Object.fromEntries(draft.value.sources.map((s) => [s.key, s.label || s.key])))
const keys = computed(() => draft.value.sources.map((s) => s.key))
/* the range the server chose when no dates are set (the last days up to the newest source value) */
const shownRange = computed(() => {
  if (!preview.value || !preview.value.from || !preview.value.to) return ''
  const f = new Date(preview.value.from)
  const e = new Date(new Date(preview.value.to).getTime() - 1)
  if (isNaN(f.getTime()) || isNaN(e.getTime())) return ''
  const d = (x: Date) => x.toLocaleDateString(locale.value)
  return d(f) + ' – ' + d(e)
})
const option = computed(() => (preview.value && preview.value.values.length ? mergePreviewOption(preview.value, labels.value, keys.value, locale.value) : null))
const initOptions = computed(() => ({ locale: echartsLocale(locale.value) }))
const fmt = (v: number) => formatNumber(v, locale.value, { min: 0, max: 2 })

/* ---------- save ---------- */
const checked = computed(() => draftRequest(draft.value, editing.value))
const busy = ref(false)
const saveError = ref<string | null>(null)

async function save() {
  saveError.value = null
  const request = checked.value.request
  if (!request) return
  busy.value = true
  try {
    const saved = props.merge
      ? await updateMerge(auth.http, props.merge.id, props.merge.version, request, locale.value)
      : await createMerge(auth.http, request, locale.value)
    emit('saved', saved)
  } catch (e) {
    if (e instanceof HttpError && e.status === 409) {
      saveError.value = t('merges.wizard.conflict')
      emit('conflict')
    } else {
      saveError.value = co2ErrorText(e, t)
    }
  } finally {
    busy.value = false
  }
}

const title = computed(() => (editing.value ? t('merges.wizard.editTitle', { name: props.merge!.name }) : t('merges.wizard.newTitle')))
const canNext = computed(() => {
  if (step.value === 'sources' || step.value === 'order' || step.value === 'target') return draft.value.sources.length > 0
  return true
})
function next() {
  const i = stepIndex.value
  if (i < STEPS.length - 1) step.value = STEPS[i + 1]
}
function back() {
  const i = stepIndex.value
  if (i > 0) step.value = STEPS[i - 1]
}
</script>

<template>
  <EditDialog ref="editDialog" panel guard :title="title" :busy="busy" wide @close="emit('close')">
    <form :id="uid + '-form'" class="merge-form" novalidate @submit.prevent="stepIndex === STEPS.length - 1 ? save() : next()">
      <ol class="merge-steps" :aria-label="t('merges.wizard.steps')">
        <li v-for="(s, i) in STEPS" :key="s">
          <button type="button" class="merge-step" :class="{ 'is-current': s === step, 'is-done': i < stepIndex }" :aria-current="s === step ? 'step' : undefined" @click="go(s)">
            <span class="merge-step-n">{{ i + 1 }}</span> {{ t('merges.step.' + s) }}
          </button>
        </li>
      </ol>

      <!-- 1: sources -->
      <section v-if="step === 'sources'" class="merge-section">
        <p class="edit-hint">{{ t('merges.sources.hint') }}</p>
        <ul v-if="draft.sources.length" class="merge-source-list">
          <li v-for="(s, i) in draft.sources" :key="s.uid" class="merge-source">
            <span class="merge-dot" :style="{ background: sourceColor(i) }" aria-hidden="true"></span>
            <span class="merge-source-name">
              <template v-if="s.type === 'ROW'">{{ s.rowName ?? t('merges.sources.noRow') }}<span v-if="s.rowUnit" class="muted"> [{{ s.rowUnit }}]</span></template>
              <template v-else>{{ t('merges.sources.invoice') }}: {{ s.directoryName ?? t('merges.sources.noDirectory') }}</template>
            </span>
            <span class="mod-badge">{{ t('merges.type.' + s.type) }}</span>
            <button type="button" class="btn btn-secondary btn-sm" @click="picker = { kind: s.type === 'ROW' ? 'row' : 'directory', source: s }">{{ t('merges.sources.change') }}</button>
            <button type="button" class="btn btn-secondary btn-sm" :aria-label="t('merges.sources.remove', { name: s.label || s.key })" :title="t('merges.sources.remove', { name: s.label || s.key })" @click="removeSource(i)">×</button>
            <div v-if="s.type === 'INVOICE'" class="edit-field merge-meterpoint">
              <label :for="uid + '-mp-' + s.uid">{{ t('merges.field.meterPoint') }}</label>
              <input :id="uid + '-mp-' + s.uid" v-model="s.meterPoint" type="text" maxlength="60" autocomplete="off" />
            </div>
          </li>
        </ul>
        <p v-else class="muted">{{ t('merges.sources.none') }}</p>
        <p class="merge-row-line">
          <button type="button" class="btn btn-secondary merge-add-row" :disabled="draft.sources.length >= MAX_SOURCES" @click="addSource('ROW')">{{ t('merges.sources.addRow') }}</button>
          <button type="button" class="btn btn-secondary merge-add-invoice" :disabled="draft.sources.length >= MAX_SOURCES" @click="addSource('INVOICE')">{{ t('merges.sources.addInvoice') }}</button>
        </p>
      </section>

      <!-- 2: order and validity -->
      <section v-else-if="step === 'order'" class="merge-section">
        <p class="edit-hint">{{ t('merges.order.hint') }}</p>
        <ol class="merge-order">
          <li v-for="(s, i) in draft.sources" :key="s.uid" class="merge-order-item">
            <div class="merge-order-head">
              <span class="merge-dot" :style="{ background: sourceColor(i) }" aria-hidden="true"></span>
              <strong>{{ i + 1 }}. {{ s.type === 'ROW' ? (s.rowName ?? '–') : t('merges.sources.invoice') + ' ' + s.meterPoint }}</strong>
              <span class="merge-order-move">
                <button type="button" class="btn btn-secondary btn-sm" :disabled="i === 0" :aria-label="t('merges.order.up', { name: s.label || s.key })" @click="moveSource(draft.sources, i, -1)">↑</button>
                <button type="button" class="btn btn-secondary btn-sm" :disabled="i === draft.sources.length - 1" :aria-label="t('merges.order.down', { name: s.label || s.key })" @click="moveSource(draft.sources, i, 1)">↓</button>
              </span>
            </div>
            <div class="merge-grid">
              <div class="edit-field">
                <label :for="uid + '-k-' + s.uid">{{ t('merges.field.key') }}</label>
                <input :id="uid + '-k-' + s.uid" v-model="s.key" type="text" maxlength="12" autocomplete="off" />
              </div>
              <div class="edit-field">
                <label :for="uid + '-l-' + s.uid">{{ t('merges.field.label') }}</label>
                <input :id="uid + '-l-' + s.uid" v-model="s.label" type="text" maxlength="60" autocomplete="off" />
              </div>
              <div class="edit-field">
                <label :for="uid + '-f-' + s.uid">{{ t('merges.field.from') }}</label>
                <input :id="uid + '-f-' + s.uid" v-model="s.from" type="date" />
              </div>
              <div class="edit-field">
                <label :for="uid + '-u-' + s.uid">{{ t('merges.field.until') }}</label>
                <input :id="uid + '-u-' + s.uid" v-model="s.until" type="date" />
              </div>
              <div class="edit-field">
                <label :for="uid + '-x-' + s.uid">{{ t('merges.field.factor') }}</label>
                <input :id="uid + '-x-' + s.uid" v-model="s.factor" type="text" inputmode="decimal" autocomplete="off" :placeholder="t('merges.field.factorAuto')" />
              </div>
            </div>
          </li>
        </ol>
        <p class="edit-hint">{{ t('merges.order.validityHint') }}</p>
      </section>

      <!-- 3: target period and unit -->
      <section v-else-if="step === 'target'" class="merge-section merge-grid">
        <div class="edit-field">
          <label :for="uid + '-period'">{{ t('merges.field.period') }}</label>
          <select :id="uid + '-period'" v-model="draft.period">
            <option v-for="p in MERGE_PERIODS" :key="p" :value="p">{{ t('merges.period.' + p) }}</option>
          </select>
        </div>
        <div class="edit-field">
          <label :for="uid + '-unit'">{{ t('merges.field.unit') }}</label>
          <input :id="uid + '-unit'" v-model="draft.unit" type="text" maxlength="20" autocomplete="off" />
        </div>
        <div class="edit-field">
          <label :for="uid + '-start'">{{ t('merges.field.start') }}</label>
          <input :id="uid + '-start'" v-model="draft.start" type="date" />
        </div>
        <div class="edit-field">
          <label :for="uid + '-wait'">{{ t('merges.field.wait') }}</label>
          <input :id="uid + '-wait'" v-model="draft.waitHours" type="text" inputmode="numeric" autocomplete="off" />
        </div>
        <p class="edit-hint merge-wide">{{ t('merges.target.hint') }}</p>
      </section>

      <!-- 4: preview -->
      <section v-else-if="step === 'preview'" class="merge-section merge-preview" aria-live="polite">
        <div class="merge-grid">
          <div class="edit-field">
            <label :for="uid + '-pf'">{{ t('merges.preview.from') }}</label>
            <input :id="uid + '-pf'" v-model="previewFrom" type="date" />
          </div>
          <div class="edit-field">
            <label :for="uid + '-pt'">{{ t('merges.preview.to') }}</label>
            <input :id="uid + '-pt'" v-model="previewTo" type="date" />
          </div>
        </div>
        <ul v-if="problems.length" class="alloc-missing merge-problems">
          <li v-for="p in problems" :key="p">{{ problemText(p, t) }}</li>
        </ul>
        <p v-else-if="previewState === 'loading' && !preview" class="muted" role="status">{{ t('merges.preview.loading') }}</p>
        <ul v-else-if="previewState === 'error'" class="alert alert-error" role="alert">
          <li v-for="(m, i) in previewError" :key="i">{{ m }}</li>
        </ul>
        <template v-if="preview && !problems.length">
          <ul v-if="preview.warnings.length" class="merge-warnings">
            <li v-for="(w, i) in preview.warnings" :key="i">{{ w.text }}</li>
          </ul>
          <p class="merge-summary">
            {{ t('merges.preview.summary', { total: fmt(preview.total), unit: preview.unit ?? '', n: preview.values.length }) }}
            <span v-if="shownRange" class="muted">({{ shownRange }})</span>
            <span v-if="preview.gaps" class="mod-badge is-warn">{{ t('merges.preview.gaps', { n: preview.gaps }) }}</span>
            <span v-if="preview.provisional" class="mod-badge">{{ t('merges.preview.provisional', { n: preview.provisional }) }}</span>
          </p>
          <div v-if="option" class="merge-chart">
            <VChart :theme="$chartTheme?.name" :option="option" :init-options="initOptions" autoresize />
          </div>
          <p v-else class="muted">{{ t('merges.preview.empty') }}</p>
          <table class="mod-table merge-share-table">
            <caption class="visually-hidden">{{ t('merges.preview.sharesCaption') }}</caption>
            <thead>
              <tr>
                <th scope="col">{{ t('merges.shares.source') }}</th>
                <th scope="col" class="num">{{ t('merges.shares.amount') }}<span v-if="preview.unit"> [{{ preview.unit }}]</span></th>
                <th scope="col" class="num">{{ t('merges.shares.share') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="s in preview.shares" :key="s.key">
                <th scope="row"><span class="merge-dot" :style="{ background: sourceColor(Math.max(0, keys.indexOf(s.key))) }" aria-hidden="true"></span> {{ labels[s.key] ?? s.label }}</th>
                <td class="num">{{ fmt(s.amount) }}</td>
                <td class="num">{{ percent(s.share, locale) }}</td>
              </tr>
            </tbody>
          </table>
        </template>
      </section>

      <!-- 5: name and place -->
      <section v-else class="merge-section">
        <div class="edit-field">
          <label :for="uid + '-name'">{{ t('merges.field.name') }}</label>
          <input :id="uid + '-name'" v-model="draft.name" type="text" maxlength="100" autocomplete="off" />
        </div>
        <div class="edit-field">
          <span class="alloc-label">{{ t('merges.field.parent') }}</span>
          <p class="merge-row-line">
            <span v-if="draft.parentName">{{ draft.parentName }}</span>
            <span v-else class="muted">{{ t('merges.field.noParent') }}</span>
            <button v-if="!editing" type="button" class="btn btn-secondary btn-sm merge-pick-parent" @click="picker = { kind: 'parent' }">{{ t('merges.field.chooseParent') }}</button>
          </p>
          <p class="edit-hint">{{ editing ? t('merges.field.parentFixed') : t('merges.field.parentHint') }}</p>
        </div>
        <label v-if="!editing" class="merge-check"><input v-model="draft.takeOverTotal" type="checkbox" /> {{ t('merges.field.takeOverTotal') }}</label>
        <p v-if="!editing" class="edit-hint">{{ t('merges.field.takeOverTotalHint') }}</p>
        <label class="merge-check"><input v-model="draft.enabled" type="checkbox" /> {{ t('merges.field.enabled') }}</label>
        <ul v-if="checked.problems.length" class="alloc-missing merge-problems">
          <li v-for="p in checked.problems" :key="p">{{ problemText(p, t) }}</li>
        </ul>
      </section>

      <p v-if="saveError" class="alert alert-error" role="alert">{{ saveError }}</p>
    </form>
    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="editDialog?.requestClose()">{{ t('edit.cancel') }}</button>
      <button v-if="stepIndex > 0" type="button" class="btn btn-secondary merge-back" :disabled="busy" @click="back">{{ t('merges.wizard.back') }}</button>
      <button v-if="stepIndex < STEPS.length - 1" type="button" class="btn btn-primary merge-next" :disabled="!canNext" @click="next">{{ t('merges.wizard.next') }}</button>
      <button v-else type="submit" :form="uid + '-form'" class="btn btn-primary edit-submit merge-save" :disabled="busy || !checked.request">
        {{ busy ? t('edit.saving') : editing ? t('edit.save') : t('merges.wizard.create') }}
      </button>
    </template>
  </EditDialog>
  <RowPickerDialog
    v-if="picker"
    :present="[]"
    single
    :objects="picker.kind !== 'row'"
    :title="picker.kind === 'row' ? t('merges.picker.row') : picker.kind === 'directory' ? t('merges.picker.directory') : t('merges.picker.parent')"
    @add="onPick"
    @close="closePicker"
  />
</template>

<style scoped>
.merge-steps { display: flex; flex-wrap: wrap; gap: 4px; list-style: none; padding: 0; margin: 0 0 12px; }
.merge-step { border: 1px solid var(--line); background: transparent; border-radius: 16px; padding: 4px 10px; cursor: pointer; font: inherit; color: inherit; }
.merge-step.is-current { background: var(--brand); color: var(--on-brand); border-color: transparent; }
.merge-step.is-done { border-color: var(--ok); }
.merge-step-n { font-weight: 600; }
.merge-section { display: flex; flex-direction: column; gap: 8px; }
.merge-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 8px 12px; }
.merge-wide { grid-column: 1 / -1; }
.merge-source-list, .merge-order { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 8px; }
.merge-source { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.merge-meterpoint { flex-basis: 100%; }
.merge-order-item { border: 1px solid var(--line); border-radius: var(--radius-md); padding: 8px; }
.merge-order-head { display: flex; align-items: center; gap: 8px; margin-bottom: 6px; }
.merge-order-move { margin-left: auto; display: flex; gap: 4px; }
.merge-dot { display: inline-block; width: 10px; height: 10px; border-radius: 50%; }
.merge-row-line { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.merge-chart { height: 260px; }
.merge-check { display: flex; align-items: center; gap: 6px; }
.merge-warnings { color: var(--warn); }
</style>
