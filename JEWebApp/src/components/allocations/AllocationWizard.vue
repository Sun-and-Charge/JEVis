<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  createAllocation,
  loadAreaChoices,
  previewAllocation,
  updateAllocation,
  type Allocation,
  type AllocationPreview,
  type AreaChoices,
} from '../../api/allocations'
import type { PickedRow } from '../../analysis/editor'
import { formatNumber } from '../../analysis/format'
import { dateHead, draftOf, draftRequest, emptyDraft, emptyTarget, MAX_TARGETS, percentText, problemText, restPercent, shareTable, type AllocationDraft, type ShareSeries } from '../../allocations/allocations'
import { co2ErrorText } from '../../co2/co2'
import { serverMessages } from '../../iso/edit'
import { useAuthStore } from '../../stores/auth'
import RowPickerDialog from '../analysis/edit/RowPickerDialog.vue'
import EditDialog from '../edit/EditDialog.vue'

/* design system 8: the panel asks before unsaved entries are discarded */
const editDialog = ref<InstanceType<typeof EditDialog> | null>(null)

/*
 * Wizard of an allocation (R19 part 1, docs/R19-ALLOCATION-GROUPS-SAVINGS.md 1.3): source row, basis (floor areas or
 * fixed percentages), targets with an area row of the site, a new area or a percentage, and the live preview of the
 * share history including the rest row "Rest / Allgemeinfläche". Saving creates (or rewrites) the calculations and
 * output rows all or nothing; the source of a stored allocation is fixed.
 */

const props = defineProps<{ siteId: number; allocation?: Allocation | null }>()
const emit = defineEmits<{ saved: [allocation: Allocation]; close: [] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const uid = `alloc-${Math.random().toString(36).slice(2, 8)}`

const editing = computed(() => !!props.allocation)
const draft = ref<AllocationDraft>(props.allocation ? draftOf(props.allocation, locale.value) : emptyDraft())
const picker = ref(false)

/* ---------- area rows of the site ---------- */
const areas = shallowRef<AreaChoices | null>(null)
const areasError = ref(false)
onMounted(async () => {
  try {
    areas.value = await loadAreaChoices(auth.http, props.siteId, locale.value)
  } catch {
    areas.value = { areas: [], suggestions: [] }
    areasError.value = true
  }
})
const areaLabel = (a: { name: string; value: number | null; unit: string | null }) =>
  a.value !== null ? `${a.name} (${formatNumber(a.value, locale.value, { min: 0, max: 2 })} ${a.unit ?? 'm²'})` : a.name

function onPick(list: PickedRow[]) {
  picker.value = false
  const p = list[0]
  if (p) draft.value.source = { id: p.node.id, name: p.node.name, unit: p.node.unit ?? null }
}

function addTarget() {
  if (draft.value.targets.length < MAX_TARGETS) draft.value.targets.push(emptyTarget())
}

function removeTarget(i: number) {
  draft.value.targets.splice(i, 1)
}

const rest = computed(() => (draft.value.basis === 'PERCENT' ? restPercent(draft.value, locale.value) : null))

/* ---------- total area: none, an area row or a new one (prefilled from the building area) ---------- */
const totalChoice = computed<number | 'NEW' | null>({
  get: () => (draft.value.totalNew ? 'NEW' : draft.value.total),
  set: (v) => {
    if (v === 'NEW') {
      const s = areas.value?.suggestions[0]
      draft.value.total = null
      draft.value.totalNew = {
        name: s ? t('allocations.field.totalNewNameDefault', { name: s.name }) : '',
        // no thousands separator: "3.250" would read back as 3.25 in German
        value: s?.value != null ? String(Math.round(s.value * 100) / 100).replace('.', locale.value.startsWith('de') ? ',' : '.') : '',
        validFrom: '',
      }
    } else {
      draft.value.totalNew = null
      draft.value.total = v
    }
  },
})

/* ---------- live preview ---------- */
const checked = computed(() => draftRequest(draft.value, locale.value))
const preview = shallowRef<AllocationPreview | null>(null)
const previewState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const previewError = ref<string[]>([])
let timer: ReturnType<typeof setTimeout> | null = null
let controller: AbortController | null = null

function schedulePreview() {
  if (timer) clearTimeout(timer)
  controller?.abort()
  const request = checked.value.request
  if (!request) {
    previewState.value = 'idle'
    preview.value = null
    return
  }
  timer = setTimeout(async () => {
    controller = new AbortController()
    const mine = controller
    previewState.value = 'loading'
    try {
      const answer = await previewAllocation(auth.http, request, locale.value, mine.signal)
      if (mine.signal.aborted) return
      preview.value = answer
      previewError.value = []
      previewState.value = 'ready'
    } catch (e) {
      if (mine.signal.aborted) return
      const messages = serverMessages(e)
      previewError.value = messages.length ? messages : [co2ErrorText(e, t)]
      preview.value = null
      previewState.value = 'error'
    }
  }, 400)
}
watch(() => JSON.stringify(checked.value.request), schedulePreview, { immediate: true })
onBeforeUnmount(() => {
  if (timer) clearTimeout(timer)
  controller?.abort()
})

const table = computed(() => {
  const p = preview.value
  if (!p) return null
  const series: ShareSeries[] = p.shares.map((s) => ({ key: s.key, name: s.name, history: s.history }))
  if (p.rest) series.push({ key: 'rest', name: p.rest.name, history: p.rest.history, rest: true })
  return shareTable(series)
})

/* ---------- save ---------- */
const busy = ref(false)
const saveError = ref<string | null>(null)
const tried = ref(false)

async function save() {
  tried.value = true
  saveError.value = null
  const request = checked.value.request
  if (!request) return
  if (preview.value?.problems.length) {
    saveError.value = preview.value.problems.map((p) => p.message).join(' ')
    return
  }
  busy.value = true
  try {
    const saved = props.allocation
      ? await updateAllocation(auth.http, props.allocation.id, props.allocation.version ?? '', request, locale.value)
      : await createAllocation(auth.http, request, locale.value)
    emit('saved', saved)
  } catch (e) {
    saveError.value = co2ErrorText(e, t)
  } finally {
    busy.value = false
  }
}

const title = computed(() => (editing.value ? t('allocations.wizard.editTitle', { name: props.allocation!.name }) : t('allocations.wizard.newTitle')))
</script>

<template>
  <EditDialog ref="editDialog" panel guard :title="title" :busy="busy" wide @close="emit('close')">
    <form :id="uid + '-form'" class="alloc-form" novalidate @submit.prevent="save">
      <div class="edit-field">
        <label :for="uid + '-name'">{{ t('allocations.field.name') }}</label>
        <input :id="uid + '-name'" v-model="draft.name" type="text" maxlength="100" autocomplete="off" autofocus />
      </div>

      <div class="edit-field">
        <span class="alloc-label">{{ t('allocations.field.source') }}</span>
        <p class="alloc-row-line">
          <span v-if="draft.source" class="alloc-source-name">{{ draft.source.name }}<span v-if="draft.source.unit" class="muted"> [{{ draft.source.unit }}]</span></span>
          <span v-else class="muted">{{ t('allocations.field.noSource') }}</span>
          <button v-if="!editing" type="button" class="btn btn-secondary btn-sm alloc-pick-source" @click="picker = true">{{ t('allocations.field.chooseSource') }}</button>
        </p>
        <p class="edit-hint">{{ editing ? t('allocations.field.sourceFixed') : t('allocations.field.sourceHint') }}</p>
      </div>

      <fieldset class="alloc-basis">
        <legend>{{ t('allocations.field.basis') }}</legend>
        <label><input v-model="draft.basis" type="radio" :name="uid + '-basis'" value="AREA" /> {{ t('allocations.basis.AREA') }}</label>
        <label><input v-model="draft.basis" type="radio" :name="uid + '-basis'" value="PERCENT" /> {{ t('allocations.basis.PERCENT') }}</label>
      </fieldset>

      <div v-if="draft.basis === 'AREA'" class="edit-field">
        <label :for="uid + '-total'">{{ t('allocations.field.total') }}</label>
        <select :id="uid + '-total'" v-model="totalChoice" :aria-describedby="uid + '-total-h'">
          <option :value="null">{{ t('allocations.field.noTotal') }}</option>
          <option v-for="a in areas?.areas ?? []" :key="a.id" :value="a.id">{{ areaLabel(a) }}</option>
          <option value="NEW">{{ t('allocations.field.newTotal') }}</option>
        </select>
        <div v-if="draft.totalNew" class="alloc-total-new">
          <div class="edit-field">
            <label :for="uid + '-tnn'">{{ t('allocations.field.totalNewName') }}</label>
            <input :id="uid + '-tnn'" v-model="draft.totalNew.name" type="text" maxlength="100" autocomplete="off" />
          </div>
          <div class="edit-field">
            <label :for="uid + '-tnv'">{{ t('allocations.field.newValue') }}</label>
            <input :id="uid + '-tnv'" v-model="draft.totalNew.value" type="text" inputmode="decimal" autocomplete="off" />
          </div>
          <div class="edit-field">
            <label :for="uid + '-tnf'">{{ t('allocations.field.newValidFrom') }}</label>
            <input :id="uid + '-tnf'" v-model="draft.totalNew.validFrom" type="date" />
          </div>
        </div>
        <p :id="uid + '-total-h'" class="edit-hint">{{ t('allocations.field.totalHint') }}</p>
        <p v-if="areas?.suggestions.length" class="edit-hint alloc-suggestions">
          {{ t('allocations.field.suggestions') }}
          <span v-for="s in areas.suggestions" :key="s.buildingId" class="alloc-suggestion">{{ s.name }}: {{ s.value !== null ? formatNumber(s.value, locale, { min: 0, max: 2 }) + ' m²' : '–' }}</span>
        </p>
        <p v-if="areasError" class="alert alert-error" role="alert">{{ t('allocations.field.areasError') }}</p>
      </div>

      <fieldset class="alloc-targets">
        <legend>{{ t('allocations.field.targets') }}</legend>
        <ol class="alloc-target-list">
          <li v-for="(tg, i) in draft.targets" :key="tg.uid" class="alloc-target">
            <div class="edit-field">
              <label :for="uid + '-tn-' + tg.uid">{{ t('allocations.field.targetName', { n: i + 1 }) }}</label>
              <input :id="uid + '-tn-' + tg.uid" v-model="tg.name" type="text" maxlength="100" autocomplete="off" />
            </div>
            <template v-if="draft.basis === 'AREA'">
              <div class="edit-field alloc-mode-field">
                <label :for="uid + '-am-' + tg.uid">{{ t('allocations.field.areaMode') }}</label>
                <select :id="uid + '-am-' + tg.uid" v-model="tg.areaMode">
                  <option value="ROW">{{ t('allocations.areaMode.ROW') }}</option>
                  <option value="NEW">{{ t('allocations.areaMode.NEW') }}</option>
                </select>
              </div>
              <div v-if="tg.areaMode === 'ROW'" class="edit-field">
                <label :for="uid + '-ar-' + tg.uid">{{ t('allocations.field.area') }}</label>
                <select :id="uid + '-ar-' + tg.uid" v-model="tg.area">
                  <option :value="null" disabled>{{ t('allocations.field.chooseArea') }}</option>
                  <option v-for="a in areas?.areas ?? []" :key="a.id" :value="a.id">{{ areaLabel(a) }}</option>
                </select>
              </div>
              <template v-else>
                <div class="edit-field">
                  <label :for="uid + '-nn-' + tg.uid">{{ t('allocations.field.newName') }}</label>
                  <input :id="uid + '-nn-' + tg.uid" v-model="tg.newName" type="text" maxlength="100" :placeholder="tg.name" autocomplete="off" />
                </div>
                <div class="edit-field">
                  <label :for="uid + '-nv-' + tg.uid">{{ t('allocations.field.newValue') }}</label>
                  <input :id="uid + '-nv-' + tg.uid" v-model="tg.newValue" type="text" inputmode="decimal" autocomplete="off" />
                </div>
                <div class="edit-field">
                  <label :for="uid + '-nf-' + tg.uid">{{ t('allocations.field.newValidFrom') }}</label>
                  <input :id="uid + '-nf-' + tg.uid" v-model="tg.newValidFrom" type="date" />
                </div>
              </template>
            </template>
            <div v-else class="edit-field">
              <label :for="uid + '-pc-' + tg.uid">{{ t('allocations.field.percent') }}</label>
              <input :id="uid + '-pc-' + tg.uid" v-model="tg.percent" type="text" inputmode="decimal" autocomplete="off" />
            </div>
            <button
              type="button"
              class="btn btn-secondary btn-sm alloc-remove-target"
              :aria-label="t('allocations.field.removeTarget', { name: tg.name || i + 1 })"
              :title="t('allocations.field.removeTarget', { name: tg.name || i + 1 })"
              @click="removeTarget(i)"
            >
              ×
            </button>
          </li>
        </ol>
        <p class="alloc-row-line">
          <button type="button" class="btn btn-secondary btn-sm alloc-add-target" :disabled="draft.targets.length >= MAX_TARGETS" @click="addTarget">{{ t('allocations.field.addTarget') }}</button>
          <span v-if="draft.basis === 'PERCENT' && rest !== null" class="muted alloc-rest-percent">{{ t('allocations.field.restPercent', { percent: percentText(rest, locale) }) }}</span>
        </p>
        <p class="edit-hint">{{ draft.basis === 'AREA' ? t('allocations.field.targetsHintArea') : t('allocations.field.targetsHintPercent') }}</p>
      </fieldset>

      <section class="alloc-preview" :aria-labelledby="uid + '-pv'" aria-live="polite">
        <h3 :id="uid + '-pv'">{{ t('allocations.preview.title') }}</h3>
        <ul v-if="checked.problems.length" class="alloc-missing">
          <li v-for="p in checked.problems" :key="p">{{ problemText(p, t) }}</li>
        </ul>
        <p v-else-if="previewState === 'loading' && !preview" class="muted" role="status">{{ t('allocations.preview.loading') }}</p>
        <ul v-else-if="previewState === 'error'" class="alert alert-error alloc-preview-error" role="alert">
          <li v-for="(m, i) in previewError" :key="i">{{ m }}</li>
        </ul>
        <template v-if="preview && !checked.problems.length">
          <ul v-if="preview.problems.length" class="alert alert-error alloc-problems" role="alert">
            <li v-for="(p, i) in preview.problems" :key="i">{{ p.message }}</li>
          </ul>
          <ul v-if="preview.warnings.length" class="alloc-warnings">
            <li v-for="(w, i) in preview.warnings" :key="i">{{ w.message }}</li>
          </ul>
          <div v-if="table && table.dates.length" class="mod-table-wrap">
            <table class="mod-table alloc-share-table">
              <caption class="visually-hidden">{{ t('allocations.preview.caption') }}</caption>
              <thead>
                <tr>
                  <th scope="col">{{ t('allocations.share.target') }}</th>
                  <th v-for="d in table.dates" :key="String(d)" scope="col" class="num">{{ dateHead(d, locale, t) }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="r in table.rows" :key="r.key" :class="{ 'is-rest': r.rest }">
                  <th scope="row">{{ r.name }}</th>
                  <td v-for="(p, i) in r.percents" :key="i" class="num">{{ percentText(p, locale) || '–' }}</td>
                </tr>
              </tbody>
              <tfoot>
                <tr>
                  <th scope="row">{{ t('allocations.share.sum') }}</th>
                  <td v-for="(p, i) in table.sums" :key="i" class="num">{{ percentText(p, locale) || '–' }}</td>
                </tr>
              </tfoot>
            </table>
          </div>
          <p v-if="!preview.rest" class="edit-hint">{{ t('allocations.preview.noRest') }}</p>
          <details v-if="preview.objects.length" class="alloc-objects">
            <summary>{{ t('allocations.preview.objects', { n: preview.objects.length }) }}</summary>
            <ul>
              <li v-for="(o, i) in preview.objects" :key="i">
                <span class="mod-badge">{{ t('allocations.objectAction.' + o.action, o.action) }}</span> {{ o.name }} <span class="muted">{{ o.path }}</span>
              </li>
            </ul>
          </details>
        </template>
      </section>

      <p v-if="saveError" class="alert alert-error" role="alert">{{ saveError }}</p>
    </form>
    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="editDialog?.requestClose()">{{ t('edit.cancel') }}</button>
      <button type="submit" :form="uid + '-form'" class="btn btn-primary edit-submit alloc-save" :disabled="busy || !checked.request || (tried && !!preview?.problems.length)">
        {{ busy ? t('edit.saving') : editing ? t('edit.save') : t('allocations.wizard.create') }}
      </button>
    </template>
  </EditDialog>
  <RowPickerDialog v-if="picker" :present="[]" single :title="t('allocations.field.sourcePickerTitle')" @add="onPick" @close="picker = false" />
</template>
