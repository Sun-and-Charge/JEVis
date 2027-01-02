<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, getCurrentInstance, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadTargets, saveTargets, type RowTargets } from '../../api/co2'
import { co2ErrorText } from '../../co2/co2'
import { newTargetDraft, targetDrafts, targetsDirty, targetsFromDrafts, type TargetDraft } from '../../co2/targets'
import { useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'

/*
 * R17: the attribute "Targets" of a Data / Clean Data row in the object form (docs/CO2-TARGETS.md 1.3): one line per
 * year (year, kind, base year, percent or value in the row's unit), GET / PUT /web/targets/rows/{id}. Saved on its
 * own (not with the form's "Speichern"); the server checks again and answers `{ messages }`.
 */

const props = defineProps<{ rowId: number; rowName: string; canWrite: boolean }>()
const emit = defineEmits<{ saved: [] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()

const uid = `tg-${Math.random().toString(36).slice(2, 9)}`
const stored = shallowRef<RowTargets | null>(null)
const drafts = ref<TargetDraft[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const problems = ref<string[]>([])
const error = ref<string | null>(null)
const info = ref<string | null>(null)

const appRouter = getCurrentInstance()?.appContext.config.globalProperties.$router as { hasRoute?: (name: string) => boolean } | undefined
const canCompare = !!appRouter && typeof appRouter.hasRoute === 'function' && appRouter.hasRoute('compare')

const writable = computed(() => props.canWrite && stored.value?.canWrite !== false)
const ro = computed(() => !writable.value || busy.value)
const unit = computed(() => stored.value?.unit ?? '')
const dirty = computed(() => !!stored.value && targetsDirty(drafts.value, stored.value.targets, locale.value))

async function load() {
  state.value = 'loading'
  try {
    stored.value = await loadTargets(auth.http, props.rowId, locale.value)
    drafts.value = targetDrafts(stored.value.targets, locale.value)
    state.value = 'ready'
  } catch {
    state.value = 'error'
  }
}

onMounted(load)

function add() {
  drafts.value = [...drafts.value, newTargetDraft(drafts.value, new Date().getFullYear())]
  info.value = null
}

function remove(index: number) {
  drafts.value = drafts.value.filter((_, i) => i !== index)
  info.value = null
}

function discard() {
  if (stored.value) drafts.value = targetDrafts(stored.value.targets, locale.value)
  problems.value = []
  error.value = null
}

async function save() {
  problems.value = []
  error.value = null
  info.value = null
  const result = targetsFromDrafts(drafts.value, locale.value)
  if ('problems' in result) {
    problems.value = result.problems.map((p) => t(p.key, p.values ?? {}))
    return
  }
  await run(async () => {
    try {
      await saveTargets(auth.http, props.rowId, result.targets, locale.value)
      await load()
      info.value = t('targets.saved')
      emit('saved')
    } catch (e) {
      error.value = co2ErrorText(e, t)
    }
  })
}

const label = (d: TargetDraft, i: number) => d.year || String(i + 1)
</script>

<template>
  <fieldset class="obj-targets" data-field="Targets">
    <legend>{{ t('targets.title') }}</legend>
    <p class="edit-hint">{{ t('targets.hint') }}</p>
    <p v-if="state === 'loading'" class="muted" role="status">{{ t('targets.loading') }}</p>
    <p v-else-if="state === 'error'" class="alert alert-error" role="alert">
      {{ t('targets.loadError') }}
      <button type="button" class="btn-link" @click="load">{{ t('modules.retry') }}</button>
    </p>
    <template v-else>
      <p v-if="!drafts.length" class="muted targets-empty">{{ t('targets.empty') }}</p>
      <table v-else class="mod-table targets-table">
        <thead>
          <tr>
            <th scope="col">{{ t('targets.col.year') }}</th>
            <th scope="col">{{ t('targets.col.mode') }}</th>
            <th scope="col">{{ t('targets.col.baseYear') }}</th>
            <th scope="col">{{ t('targets.col.amount') }}</th>
            <th scope="col"><span class="visually-hidden">{{ t('targets.col.actions') }}</span></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(d, i) in drafts" :key="i" class="target-line">
            <td><input v-model="d.year" type="text" inputmode="numeric" maxlength="4" class="target-year" :disabled="ro" :aria-label="t('targets.yearOf', { row: i + 1 })" /></td>
            <td>
              <select v-model="d.mode" class="target-mode" :disabled="ro" :aria-label="t('targets.modeOf', { year: label(d, i) })">
                <option value="REDUCTION">{{ t('targets.mode.REDUCTION') }}</option>
                <option value="ABSOLUTE">{{ t('targets.mode.ABSOLUTE') }}</option>
              </select>
            </td>
            <td>
              <input
                v-model="d.baseYear"
                type="text"
                inputmode="numeric"
                maxlength="4"
                class="target-base"
                :placeholder="d.mode === 'ABSOLUTE' ? t('targets.baseOptional') : undefined"
                :disabled="ro"
                :aria-label="t('targets.baseYearOf', { year: label(d, i) })"
              />
            </td>
            <td class="nowrap">
              <template v-if="d.mode === 'REDUCTION'">
                <input v-model="d.percent" type="text" inputmode="decimal" class="num target-percent" :disabled="ro" :aria-label="t('targets.percentOf', { year: label(d, i) })" /> %
              </template>
              <template v-else>
                <input v-model="d.value" type="text" inputmode="decimal" class="num target-value" :disabled="ro" :aria-label="t('targets.valueOf', { year: label(d, i) })" />
                {{ unit }}
              </template>
            </td>
            <td>
              <button v-if="writable" type="button" class="btn btn-secondary btn-sm target-remove" :disabled="busy" :aria-label="t('targets.removeOf', { year: label(d, i) })" @click="remove(i)">
                {{ t('targets.remove') }}
              </button>
            </td>
          </tr>
        </tbody>
      </table>
      <ul v-if="problems.length" class="alert alert-error targets-problems" role="alert">
        <li v-for="(p, i) in problems" :key="i">{{ p }}</li>
      </ul>
      <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>
      <p v-if="info" class="alert alert-ok edit-result" role="status">{{ info }}</p>
      <p class="obj-inline targets-actions">
        <button v-if="writable" type="button" class="btn btn-secondary btn-sm target-add" :disabled="busy" @click="add">{{ t('targets.add') }}</button>
        <button v-if="writable && dirty" type="button" class="btn btn-secondary btn-sm target-discard" :disabled="busy" @click="discard">{{ t('targets.discard') }}</button>
        <button v-if="writable" type="button" class="btn btn-primary target-save" :disabled="busy || !dirty" @click="save">{{ busy ? t('edit.saving') : t('targets.save') }}</button>
        <RouterLink v-if="canCompare && stored?.targets.length" :id="uid + '-cmp'" :to="{ name: 'compare', query: { row: String(rowId), name: rowName } }" class="btn btn-secondary btn-sm">
          {{ t('targets.compare') }}
        </RouterLink>
      </p>
    </template>
  </fieldset>
</template>

<style scoped>
.obj-targets {
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  padding: 0.5rem 0.75rem 0.75rem;
  margin: 0.75rem 0;
}
.targets-table input.target-year,
.targets-table input.target-base {
  width: 5rem;
}
.targets-table select.target-mode {
  font: inherit;
  font-size: var(--font-base);
  padding: 0.4rem 0.5rem;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-md);
  background: var(--surface);
  color: var(--text);
}
.targets-table input.target-percent,
.targets-table input.target-value {
  width: 8rem;
}
.targets-actions {
  display: flex;
  gap: 0.5rem;
  flex-wrap: wrap;
  align-items: center;
}
.targets-problems {
  padding-left: 1.5rem;
}
</style>
