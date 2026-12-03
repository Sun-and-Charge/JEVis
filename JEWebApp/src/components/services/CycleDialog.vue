<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { updateService, type Service } from '../../api/services'
import { CYCLE_UNITS, cycleInput, cycleParts, isConflict, serviceErrorText, type CycleUnit } from '../../admin/services'
import { useBusy } from '../../edit/edit'
import { useAuthStore } from '../../stores/auth'
import EditDialog from '../edit/EditDialog.vue'

/*
 * "Zyklus ändern …" (E10.5, Sys Admin): the cycle time of a service as number + unit (Sekunden / Minuten / Stunden),
 * 10 s to 7 days. Sends the version of "Cycle Time"; a 409 is handed to the page, which reloads the list.
 */

const props = defineProps<{ service: Service }>()
const emit = defineEmits<{ close: []; saved: [service: Service]; conflict: [] }>()

const { t } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `svc-cycle-${Math.random().toString(36).slice(2, 9)}`

const start = cycleParts(props.service.cycleMs)
const value = ref(start.value)
const unit = ref<CycleUnit>(start.unit)
const problem = ref<string | null>(null)
const error = ref<string | null>(null)

const dirty = computed(() => value.value.trim() !== start.value || unit.value !== start.unit)

async function save() {
  problem.value = null
  error.value = null
  const input = cycleInput(value.value, unit.value)
  if ('problem' in input) {
    problem.value = t(input.problem, input.values ?? {})
    return
  }
  await run(async () => {
    try {
      const answer = await updateService(auth.http, props.service.id, { cycleMs: input.ms, versions: { 'Cycle Time': props.service.versions?.['Cycle Time'] ?? null } })
      emit('saved', answer && typeof answer === 'object' && typeof answer.id === 'number' ? answer : { ...props.service, cycleMs: input.ms })
    } catch (e) {
      if (isConflict(e)) {
        emit('conflict')
        return
      }
      error.value = serviceErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="t('services.cycleDialog.title', { name: service.name })" :busy="busy" @close="emit('close')">
    <form :id="uid + '-form'" novalidate @submit.prevent="save">
      <div class="svc-cycle-fields">
        <div class="edit-field">
          <label :for="uid + '-value'">{{ t('services.cycleDialog.value') }}</label>
          <input :id="uid + '-value'" v-model="value" type="text" inputmode="decimal" autocomplete="off" :disabled="busy" autofocus />
        </div>
        <div class="edit-field">
          <label :for="uid + '-unit'">{{ t('services.cycleDialog.unit') }}</label>
          <select :id="uid + '-unit'" v-model="unit" :disabled="busy">
            <option v-for="u in CYCLE_UNITS" :key="u" :value="u">{{ t('services.cycleDialog.units.' + u) }}</option>
          </select>
        </div>
      </div>
      <p class="edit-hint">{{ t('services.cycleDialog.hint') }}</p>
      <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>
    <template #footer>
      <button type="button" class="edit-btn edit-left" :disabled="busy" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button type="submit" class="btn btn-primary edit-submit" :form="uid + '-form'" :disabled="busy || !dirty">{{ busy ? t('edit.saving') : t('edit.save') }}</button>
    </template>
  </EditDialog>
</template>
