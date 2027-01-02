<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { saveFactors, type EmissionFactor } from '../../api/co2'
import { co2ErrorText, dayText, factorDraft, factorWrite, mediumLabel, mediumOptions, newValueDraft, type FactorDraft } from '../../co2/co2'
import { useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'

/*
 * R17: create or change a CO₂ factor of a site (PUT /web/co2/sites/{id}/factors): medium, name, source and the
 * values (g/kWh) with their "gültig ab". Only new and changed values are sent; a removed value is deleted.
 */

const props = defineProps<{ siteId: number; factor: EmissionFactor | null }>()
const emit = defineEmits<{ close: []; saved: [name: string] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()

const uid = `co2-f-${Math.random().toString(36).slice(2, 9)}`
const draft = ref<FactorDraft>(factorDraft(props.factor, locale.value))
const problems = ref<string[]>([])
const error = ref<string | null>(null)
const media = computed(() => mediumOptions(t))
const title = computed(() => (props.factor ? t('co2.dialog.editTitle', { name: props.factor.name || mediumLabel(props.factor.medium, t) }) : t('co2.dialog.newTitle')))

function addValue() {
  draft.value = { ...draft.value, values: [...draft.value.values, newValueDraft()] }
}

function removeValue(index: number) {
  const v = draft.value.values[index]
  const values = v.original === null ? draft.value.values.filter((_, i) => i !== index) : draft.value.values.map((x, i) => (i === index ? { ...x, deleted: !x.deleted } : x))
  draft.value = { ...draft.value, values }
}

async function save() {
  problems.value = []
  error.value = null
  const result = factorWrite(draft.value, locale.value)
  if ('problems' in result) {
    problems.value = result.problems.map((p) => t(p.key, p.values ?? {}))
    return
  }
  await run(async () => {
    try {
      await saveFactors(auth.http, props.siteId, [result.write], locale.value)
      emit('saved', draft.value.name.trim() || mediumLabel(draft.value.medium, t))
    } catch (e) {
      error.value = co2ErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="title" :busy="busy" wide @close="emit('close')">
    <form :id="uid + '-form'" class="co2-factor-form" novalidate @submit.prevent="save">
      <div class="edit-field">
        <label :for="uid + '-medium'">{{ t('co2.dialog.medium') }}</label>
        <select :id="uid + '-medium'" v-model="draft.medium" :disabled="busy" required>
          <option value="" disabled>{{ t('co2.dialog.chooseMedium') }}</option>
          <option v-for="m in media" :key="m.value" :value="m.value">{{ m.label }}</option>
        </select>
      </div>
      <div class="edit-field">
        <label :for="uid + '-name'">{{ t('co2.dialog.name') }}</label>
        <input :id="uid + '-name'" v-model="draft.name" type="text" :disabled="busy" :aria-describedby="uid + '-name-h'" />
        <p :id="uid + '-name-h'" class="edit-hint">{{ t('co2.dialog.nameHint') }}</p>
      </div>
      <div class="edit-field">
        <label :for="uid + '-source'">{{ t('co2.dialog.source') }}</label>
        <input :id="uid + '-source'" v-model="draft.source" type="text" :disabled="busy" :aria-describedby="uid + '-source-h'" />
        <p :id="uid + '-source-h'" class="edit-hint">{{ t('co2.dialog.sourceHint') }}</p>
      </div>

      <fieldset class="co2-values">
        <legend>{{ t('co2.dialog.values') }}</legend>
        <p class="edit-hint">{{ t('co2.dialog.valuesHint') }}</p>
        <table class="mod-table co2-values-table">
          <thead>
            <tr>
              <th scope="col">{{ t('co2.dialog.validFrom') }}</th>
              <th scope="col">{{ t('co2.dialog.value') }}</th>
              <th scope="col"><span class="visually-hidden">{{ t('co2.factors.col.actions') }}</span></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(v, i) in draft.values" :key="i" class="co2-value" :class="{ 'is-deleted': v.deleted }">
              <td>
                <input v-model="v.validFrom" type="date" :disabled="busy || v.deleted" :aria-label="t('co2.dialog.validFrom') + ' ' + (i + 1)" />
              </td>
              <td>
                <input v-model="v.value" type="text" inputmode="decimal" class="num" :disabled="busy || v.deleted" :aria-label="t('co2.dialog.value') + ' ' + (i + 1)" />
                <span v-if="v.deleted" class="muted"> {{ t('co2.dialog.deleted') }}</span>
              </td>
              <td>
                <button
                  type="button"
                  class="btn btn-secondary btn-sm"
                  data-action="remove-value"
                  :disabled="busy"
                  :aria-label="v.deleted ? t('co2.dialog.restore') : t('co2.dialog.removeOf', { date: v.validFrom ? dayText(v.validFrom, locale) : String(i + 1) })"
                  @click="removeValue(i)"
                >
                  {{ v.deleted ? t('co2.dialog.restore') : t('co2.dialog.remove') }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
        <button type="button" class="btn btn-secondary btn-sm" data-action="add-value" :disabled="busy" @click="addValue">{{ t('co2.dialog.addValue') }}</button>
      </fieldset>

      <ul v-if="problems.length" class="alert alert-error co2-problems" role="alert">
        <li v-for="(p, i) in problems" :key="i">{{ p }}</li>
      </ul>
      <p v-if="error" class="alert alert-error" role="alert">{{ error }}</p>
    </form>

    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button type="submit" :form="uid + '-form'" class="btn btn-primary edit-submit" :disabled="busy">{{ busy ? t('edit.saving') : t('co2.dialog.save') }}</button>
    </template>
  </EditDialog>
</template>

<style scoped>
.co2-values {
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  padding: 0.5rem 0.75rem 0.75rem;
  margin: 0.75rem 0;
}
.co2-values-table input {
  width: 100%;
  min-width: 8rem;
}
.co2-value.is-deleted td:not(:last-child) {
  text-decoration: line-through;
  opacity: 0.6;
}
.co2-problems {
  margin: 0.5rem 0;
  padding-left: 1.5rem;
}
</style>
