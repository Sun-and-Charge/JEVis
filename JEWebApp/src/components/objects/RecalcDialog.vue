<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { previewRecalculation, recalculate, type RecalcPreview, type RecalcResult } from '../../api/objects'
import { pathText, shortPathText, recalcFrom, recalcTotals } from '../../admin/cleanData'
import { objectErrorText, tsText } from '../../admin/objects'
import { useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'

/*
 * "Neu berechnen …" (E10.3): "Ab" a date and time or "Alle Werte", the preview of the server (the derived rows that
 * are reset: role, values in the range, first / last value, rows skipped for lack of the write right, the
 * calculations involved), then "Ausführen" deletes the derived values; JEDataProcessor and JECalc compute them again
 * in their next cycle. Plain Data rows are never touched (the server decides).
 */

const props = defineProps<{ objectId: number; name: string }>()
const emit = defineEmits<{ close: []; done: [result: RecalcResult] }>()

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `obj-recalc-${Math.random().toString(36).slice(2, 9)}`
const id = (s: string) => `${uid}-${s}`

const all = ref(false)
const fromInput = ref('')
const problem = ref<string | null>(null)
const error = ref<string | null>(null)
const preview = shallowRef<RecalcPreview | null>(null)
/** the "from" the preview was made for */
const previewFrom = ref<string | null | undefined>(undefined)
const result = shallowRef<RecalcResult | null>(null)

const totals = computed(() => recalcTotals(preview.value?.rows ?? []))
const from = computed(() => recalcFrom(all.value, fromInput.value))
/* a changed range needs a new preview */
watch(from, () => {
  if (preview.value && from.value !== previewFrom.value) preview.value = null
})

const roleText = (role: string) => (te('objects.recalc.role.' + role) ? t('objects.recalc.role.' + role) : role)
const reasonText = (reason: string | null | undefined) => (reason ? (te('objects.recalc.reason.' + reason) ? t('objects.recalc.reason.' + reason) : reason) : t('objects.recalc.skipped'))
const n = (v: number | null | undefined) => (v == null ? '–' : Number(v).toLocaleString(locale.value))

async function loadPreview() {
  problem.value = null
  error.value = null
  const f = from.value
  if (f === undefined) {
    problem.value = t('objects.recalc.problem.from')
    return
  }
  await run(async () => {
    try {
      const answer = await previewRecalculation(auth.http, props.objectId, f)
      preview.value = { ...answer, rows: Array.isArray(answer?.rows) ? answer.rows : [], calculations: Array.isArray(answer?.calculations) ? answer.calculations : [] }
      previewFrom.value = f
    } catch (e) {
      error.value = objectErrorText(e, t)
    }
  })
}

async function execute() {
  if (!preview.value || from.value !== previewFrom.value) return
  error.value = null
  const f = previewFrom.value ?? null
  await run(async () => {
    try {
      result.value = await recalculate(auth.http, props.objectId, f)
      emit('done', result.value)
    } catch (e) {
      error.value = objectErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="t('objects.recalc.title', { name })" :busy="busy" wide class="obj-preview-backdrop" @close="emit('close')">
    <template v-if="!result">
      <p class="edit-hint">{{ t('objects.recalc.hint') }}</p>
      <form :id="id('form')" novalidate @submit.prevent="loadPreview">
        <fieldset class="edit-field obj-recalc-range">
          <legend>{{ t('objects.recalc.range') }}</legend>
          <label class="adm-check"><input v-model="all" type="radio" :value="false" :name="id('mode')" :disabled="busy" /> {{ t('objects.recalc.fromLabel') }}</label>
          <input
            :id="id('from')"
            v-model="fromInput"
            type="datetime-local"
            :disabled="busy || all"
            :aria-label="t('objects.recalc.fromLabel')"
          />
          <label class="adm-check"><input v-model="all" type="radio" :value="true" :name="id('mode')" :disabled="busy" /> {{ t('objects.recalc.all') }}</label>
        </fieldset>
        <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
        <button type="submit" class="btn btn-secondary" :disabled="busy">{{ t('objects.recalc.preview') }}</button>
      </form>

      <section v-if="preview" class="obj-recalc-preview" :aria-label="t('objects.recalc.previewTitle')">
        <p v-if="!preview.rows.length" class="muted" role="status">{{ t('objects.recalc.noRows') }}</p>
        <template v-else>
          <p role="status">{{ t('objects.recalc.summary', { rows: totals.rows, samples: n(totals.samples) }) }}<template v-if="totals.skipped"> · {{ t('objects.recalc.skippedCount', { n: totals.skipped }, totals.skipped) }}</template></p>
          <div class="obj-inputs-wrap">
            <table class="mod-table obj-recalc-table">
              <caption class="visually-hidden">{{ t('objects.recalc.previewTitle') }}</caption>
              <thead>
                <tr>
                  <th scope="col">{{ t('objects.recalc.col.row') }}</th>
                  <th scope="col">{{ t('objects.recalc.col.role') }}</th>
                  <th scope="col" class="obj-num">{{ t('objects.recalc.col.samples') }}</th>
                  <th scope="col">{{ t('objects.recalc.col.range') }}</th>
                  <th scope="col">{{ t('objects.recalc.col.state') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="r in preview.rows" :key="r.id" :class="{ 'is-skipped': !r.allowed }">
                  <th scope="row">
                    {{ r.name }} <span class="muted">({{ r.id }})</span>
                    <span v-if="pathText(r.path)" class="muted obj-recalc-path" :title="pathText(r.path)">{{ shortPathText(r.path) }}</span>
                  </th>
                  <td>{{ roleText(r.role) }}</td>
                  <td class="obj-num">{{ n(r.samples) }}</td>
                  <td class="obj-recalc-span">
                    <template v-if="r.first || r.last">{{ r.first ? tsText(r.first, locale) : '–' }}<br />{{ t('objects.recalc.until') }} {{ r.last ? tsText(r.last, locale) : '–' }}</template>
                    <template v-else>–</template>
                  </td>
                  <td>{{ r.allowed ? t('objects.recalc.willReset') : reasonText(r.reason) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
        <template v-if="preview.calculations?.length">
          <h3 class="adm-subtitle">{{ t('objects.recalc.calculations') }}</h3>
          <ul class="obj-recalc-calcs">
            <li v-for="c in preview.calculations" :key="c.id">
              {{ c.name }} <span class="muted">({{ c.id }})</span><span v-if="c.enabled === false" class="muted"> · {{ t('objects.recalc.calcDisabled') }}</span>
            </li>
          </ul>
        </template>
      </section>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </template>

    <section v-else class="obj-recalc-result" :aria-label="t('objects.recalc.resultTitle')">
      <p class="alert alert-ok edit-result" role="status">{{ t('objects.recalc.result', { rows: result.rows, samples: n(result.samples) }) }}</p>
      <p class="edit-hint">{{ t('objects.recalc.resultHint') }}</p>
      <template v-if="result.failed?.length">
        <h3 class="adm-subtitle">{{ t('objects.recalc.failed') }}</h3>
        <ul class="obj-job-errors">
          <li v-for="f in result.failed" :key="f.id" class="iso-field-error">{{ f.name }} ({{ f.id }}){{ f.error ? ': ' + f.error : '' }}</li>
        </ul>
      </template>
    </section>

    <template #footer>
      <template v-if="!result">
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
        <button type="button" class="btn btn-primary edit-submit" :disabled="busy || !preview || !totals.rows" @click="execute">
          {{ busy ? t('objects.recalc.running') : t('objects.recalc.execute') }}
        </button>
      </template>
      <button v-else type="button" class="btn btn-primary edit-submit" @click="emit('close')">{{ t('edit.close') }}</button>
    </template>
  </EditDialog>
</template>
