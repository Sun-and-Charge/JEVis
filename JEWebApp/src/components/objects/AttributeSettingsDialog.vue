<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { loadUnits, saveAttributeSettings, type AttributeField, type UnitOption, type UnitValue } from '../../api/objects'
import { COMMON_PERIODS, isPeriod, objectErrorText, unitOptionOf, unitText } from '../../admin/objects'
import { useBusy } from '../../edit/edit'
import { useLeaveGuard } from '../../edit/useLeaveGuard'
import { useAuthStore } from '../../stores/auth'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import EditDialog from '../edit/EditDialog.vue'

/*
 * "Einheiten" of one attribute (E10.2, as the Control Center's AttributeUnitExtension): input and display unit from
 * the units of the server (GET units, stored as the Control Center stores them; a stored unit that is not in the
 * list stays selectable), input and display sample rate (ISO period, empty = none).
 */

const props = defineProps<{ objectId: number; field: AttributeField; canWrite: boolean }>()
const emit = defineEmits<{ close: []; saved: [] }>()

const { t, te } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `obj-units-${Math.random().toString(36).slice(2, 9)}`
const id = (s: string) => `${uid}-${s}`

/** select value of a stored unit that is not in the list */
const CURRENT = '#current'

const units = shallowRef<UnitOption[]>([])
const unitState = ref<'loading' | 'ready' | 'error'>('loading')

function keyOf(u: UnitValue | undefined): string {
  const option = unitOptionOf(units.value, u)
  if (option) return option.label
  return unitText(u) ? CURRENT : ''
}

const initial = ref({
  inputUnit: keyOf(props.field.inputUnit),
  displayUnit: keyOf(props.field.displayUnit),
  inputSampleRate: props.field.inputSampleRate ?? '',
  displaySampleRate: props.field.displaySampleRate ?? '',
})
const form = ref({ ...initial.value })
const problem = ref<string | null>(null)
const error = ref<string | null>(null)

async function loadUnitList() {
  unitState.value = 'loading'
  try {
    const answer = await loadUnits(auth.http)
    units.value = Array.isArray(answer) ? answer.filter((u) => u && typeof u.label === 'string') : []
    unitState.value = 'ready'
  } catch {
    unitState.value = 'error'
  }
  /* the selection follows the list; unchanged rates stay */
  const keys = { inputUnit: keyOf(props.field.inputUnit), displayUnit: keyOf(props.field.displayUnit) }
  initial.value = { ...initial.value, ...keys }
  form.value = { ...form.value, ...keys }
}
onMounted(loadUnitList)

/** the units by group ("none" first, without heading) */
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
const hasNone = computed(() => units.value.some((u) => !u.label))

const dirty = computed(() => (Object.keys(initial.value) as (keyof typeof initial.value)[]).some((k) => form.value[k].trim() !== initial.value[k]))
const { leaveAsk, confirmDrop } = useLeaveGuard(dirty)

async function requestClose() {
  if (busy.value) return
  if (await confirmDrop()) emit('close')
}

/** An unchanged unit keeps the server's shape; a chosen one goes back as the list has it ({label, formula, prefix}). */
function unit(key: string, initialKey: string, original: UnitValue | undefined): UnitValue {
  if (key === initialKey || key === CURRENT) return original ?? null
  const option = units.value.find((u) => u.label === key)
  return option ? { label: option.label, formula: option.formula, prefix: option.prefix } : null
}

async function save() {
  problem.value = null
  error.value = null
  for (const k of ['inputSampleRate', 'displaySampleRate'] as const) {
    const v = form.value[k].trim()
    if (v && !isPeriod(v)) {
      problem.value = t('objects.problem.period')
      return
    }
  }
  await run(async () => {
    try {
      await saveAttributeSettings(auth.http, props.objectId, props.field.name, {
        inputUnit: unit(form.value.inputUnit, initial.value.inputUnit, props.field.inputUnit),
        displayUnit: unit(form.value.displayUnit, initial.value.displayUnit, props.field.displayUnit),
        inputSampleRate: form.value.inputSampleRate.trim().toUpperCase() || null,
        displaySampleRate: form.value.displaySampleRate.trim().toUpperCase() || null,
      })
      emit('saved')
    } catch (e) {
      error.value = objectErrorText(e, t)
    }
  })
}
</script>

<template>
  <EditDialog :title="t('objects.unitsTitle', { name: field.label || field.name })" :busy="busy" @close="requestClose">
    <form :id="id('form')" novalidate @submit.prevent="save">
      <div class="iso-edit-grid">
        <div v-for="k in (['inputUnit', 'displayUnit'] as const)" :key="k" class="edit-field">
          <label :for="id(k)">{{ t('objects.field.' + k) }}</label>
          <select :id="id(k)" v-model="form[k]" :disabled="!canWrite || unitState !== 'ready'">
            <option v-if="form[k] === CURRENT || initial[k] === CURRENT" :value="CURRENT">{{ t('objects.currentUnit', { unit: unitText(field[k]) }) }}</option>
            <option v-if="hasNone || !form[k]" value="">{{ t('objects.noUnit') }}</option>
            <optgroup v-for="g in groups" :key="g.group" :label="g.label">
              <option v-for="u in g.list" :key="u.label" :value="u.label">{{ u.label }}</option>
            </optgroup>
          </select>
        </div>
        <div class="edit-field">
          <label :for="id('ir')">{{ t('objects.field.inputSampleRate') }}</label>
          <input :id="id('ir')" v-model="form.inputSampleRate" type="text" :list="id('periods')" placeholder="PT15M" :readonly="!canWrite" />
        </div>
        <div class="edit-field">
          <label :for="id('dr')">{{ t('objects.field.displaySampleRate') }}</label>
          <input :id="id('dr')" v-model="form.displaySampleRate" type="text" :list="id('periods')" placeholder="PT15M" :readonly="!canWrite" />
        </div>
      </div>
      <datalist :id="id('periods')">
        <option v-for="p in COMMON_PERIODS" :key="p" :value="p" />
      </datalist>
      <p v-if="unitState === 'loading'" class="muted" role="status">{{ t('admin.loading') }}</p>
      <p v-else-if="unitState === 'error'" class="alert alert-error" role="alert">
        {{ t('objects.unitsLoadError') }} <button type="button" class="btn-link" @click="loadUnitList">{{ t('modules.retry') }}</button>
      </p>
      <p class="edit-hint">{{ t('objects.periodHint') }}</p>
      <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>
    <template #footer>
      <button type="button" class="edit-btn edit-left" :disabled="busy" @click="requestClose">{{ dirty ? t('edit.cancel') : t('edit.close') }}</button>
      <button v-if="canWrite" type="submit" class="btn btn-primary edit-submit" :form="id('form')" :disabled="busy || !dirty">{{ busy ? t('edit.saving') : t('edit.save') }}</button>
    </template>
  </EditDialog>
  <ConfirmDialog
    v-if="leaveAsk"
    :title="t('registerEdit.leave.title')"
    :message="t('registerEdit.leave.message')"
    :confirm-label="t('registerEdit.leave.confirm')"
    danger
    @confirm="leaveAsk?.(true)"
    @cancel="leaveAsk?.(false)"
  />
</template>
