<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, nextTick, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import type { PickedRow } from '../../analysis/editor'
import { HttpError } from '../../api/http'
import { createMeterRegister, updateMeterRegister, type MeterRegister } from '../../api/registers'
import { useBusy, writeErrorKind, writeErrorText } from '../../edit/edit'
import { serverMessages } from '../../iso/edit'
import type { RegisterProblem } from '../../registers/edit'
import {
  checkRegisterForm,
  defaultCounts,
  formChanged,
  kindKey,
  REGISTER_DECIMALS_MAX,
  REGISTER_KINDS,
  REGISTER_NAME_MAX,
  registerBody,
  registerForm,
  registerOf,
  type MeterRegisterField,
  type MeterRegisterForm,
} from '../../registers/meterRegisters'
import { useAuthStore } from '../../stores/auth'
import RowPickerDialog from '../analysis/edit/RowPickerDialog.vue'
import ConfirmDialog from '../edit/ConfirmDialog.vue'
import EditDialog from '../edit/EditDialog.vue'
import '../../styles/isoEdit.css'
import '../../styles/registersEdit.css'

/*
 * "Zählwerk hinzufügen" / "Zählwerk bearbeiten" (R05): name, code (OBIS, M-Bus record, …), kind, the register's data
 * row (row picker of E3 in single-select mode), "zählt zum Verbrauch" (a new register gets the default of its kind
 * until the user changes it), decimals and remarks. A change is sent with the register's version; 409 offers the
 * current register ("Neu laden") or keeps the own values ("Weiter bearbeiten"), as the other editors.
 */

const props = defineProps<{
  meterId: number
  meterName: string
  /** the register to change; without it a new one is created */
  register?: MeterRegister | null
  /** the meter's registers (default of "zählt zum Verbrauch") */
  others: readonly MeterRegister[]
}>()
const emit = defineEmits<{ close: []; saved: [register: MeterRegister | null, created: boolean, name: string]; changed: [] }>()

const { t, locale } = useI18n()
const auth = useAuthStore()
const { busy, run } = useBusy()
const uid = `mreg-dlg-${Math.random().toString(36).slice(2, 9)}`
const fid = (field: string) => `${uid}-${field}`

const editing = computed(() => !!props.register?.id)
const current = shallowRef<MeterRegister | null>(props.register ?? null)
const others = computed(() => props.others.filter((r) => r.id == null || r.id !== current.value?.id))
const initial = ref<MeterRegisterForm>(registerForm(current.value, others.value))
const form = ref<MeterRegisterForm>({ ...initial.value })
/* a new register follows the default of its kind until the box is changed by hand */
const countsTouched = ref(editing.value)

const problems = ref<Partial<Record<MeterRegisterField, RegisterProblem>>>({})
const messages = ref<string[]>([])
const error = ref<string | null>(null)
const info = ref<string | null>(null)
const conflict = shallowRef<MeterRegister | null>(null)
const picking = ref(false)

const dirty = computed(() => formChanged(initial.value, form.value))
const title = computed(() => (editing.value ? t('meterRegisters.editTitle', { name: initial.value.name }) : t('meterRegisters.newTitle')))

function set<K extends keyof MeterRegisterForm>(field: K, value: MeterRegisterForm[K]) {
  form.value = { ...form.value, [field]: value }
  info.value = null
  if (problems.value[field as MeterRegisterField]) {
    const next = { ...problems.value }
    delete next[field as MeterRegisterField]
    problems.value = next
  }
}

const onText = (field: MeterRegisterField, e: Event) => set(field, (e.target as HTMLInputElement | HTMLTextAreaElement).value)

function onKind(e: Event) {
  const kind = (e.target as HTMLSelectElement).value as MeterRegisterForm['kind']
  set('kind', kind)
  if (!countsTouched.value) set('countsToConsumption', defaultCounts(kind, others.value))
}

function onCounts(e: Event) {
  countsTouched.value = true
  set('countsToConsumption', (e.target as HTMLInputElement).checked)
}

function picked(rows: PickedRow[]) {
  picking.value = false
  const row = rows[0]
  if (row) set('row', { id: row.node.id, name: row.node.name, unit: row.node.unit ?? null })
}

const rowText = computed(() => {
  const row = form.value.row
  if (!row) return t('registerEdit.target.none')
  return row.unit ? `${row.name} [${row.unit}]` : row.name
})

/* ---- guard ---- */
const leaveAsk = ref<((drop: boolean) => void) | null>(null)
function confirmDrop(): Promise<boolean> {
  if (!dirty.value) return Promise.resolve(true)
  leaveAsk.value?.(false)
  return new Promise((resolve) => {
    leaveAsk.value = (drop: boolean) => {
      leaveAsk.value = null
      resolve(drop)
    }
  })
}

async function requestClose() {
  if (busy.value) return
  if (await confirmDrop()) emit('close')
}

/* ---- save ---- */
async function save() {
  error.value = null
  messages.value = []
  info.value = null
  problems.value = checkRegisterForm(form.value, locale.value)
  const first = (['name', 'decimals'] as const).find((f) => problems.value[f])
  if (first) {
    await nextTick()
    document.getElementById(fid(first))?.focus()
    return
  }
  if (editing.value && !dirty.value) {
    info.value = t('registerEdit.nothingChanged')
    return
  }
  const name = form.value.name.trim()
  await run(async () => {
    try {
      const answer = editing.value
        ? await updateMeterRegister(auth.http, props.meterId, current.value!.id!, registerBody(form.value, locale.value, current.value!.version), locale.value)
        : await createMeterRegister(auth.http, props.meterId, registerBody(form.value, locale.value), locale.value)
      const register = answer && typeof answer === 'object' && typeof answer.name === 'string' ? answer : null
      emit('saved', register, !editing.value, register?.name || name)
    } catch (e) {
      handle(e)
    }
  })
}

function handle(e: unknown) {
  const kind = writeErrorKind(e)
  if (kind === 'conflict' && editing.value) {
    emit('changed')
    const register = registerOf(e instanceof HttpError ? e.json() : null, current.value!.id!)
    if (register) conflict.value = register
    else error.value = t('registerEdit.conflict.noRow')
    return
  }
  if (kind === 'notFound') {
    error.value = writeErrorText(e, t)
    emit('changed')
    return
  }
  if (kind === 'invalid') {
    const list = serverMessages(e)
    if (list.length) {
      messages.value = list
      return
    }
  }
  error.value = writeErrorText(e, t)
}

function reloadFromConflict() {
  const register = conflict.value
  if (register) {
    current.value = register
    initial.value = registerForm(register)
    form.value = { ...initial.value }
  }
  conflict.value = null
  info.value = t('registerEdit.reloaded')
}

function keepEditing() {
  const register = conflict.value
  if (register) {
    /* the own values stay; the server's version becomes the base of the next save */
    current.value = register
    initial.value = registerForm(register)
  }
  conflict.value = null
}

const canSubmit = computed(() => !busy.value && !conflict.value)
const describedBy = (field: MeterRegisterField, hint?: string) => [problems.value[field] ? fid(field) + '-err' : '', hint ?? ''].filter(Boolean).join(' ') || undefined
const problemText = (field: MeterRegisterField) => {
  const p = problems.value[field]
  return p ? t(p.key, p.params ?? {}) : ''
}
</script>

<template>
  <EditDialog :title="title" :busy="busy" class="reg-edit-backdrop mreg-dialog" @close="requestClose">
    <form :id="uid + '-form'" class="mreg-form" novalidate :aria-describedby="messages.length ? uid + '-messages' : undefined" @submit.prevent="save">
      <dl class="edit-facts">
        <dt>{{ t('meterRegisters.meter') }}</dt>
        <dd>{{ meterName }}</dd>
      </dl>

      <div class="edit-field">
        <label :for="fid('name')">{{ t('meterRegisters.field.name') }}</label>
        <input
          :id="fid('name')"
          :value="form.name"
          type="text"
          autocomplete="off"
          required
          autofocus
          :maxlength="REGISTER_NAME_MAX"
          :disabled="busy"
          :aria-invalid="problems.name ? 'true' : undefined"
          :aria-describedby="describedBy('name', fid('name-hint'))"
          @input="onText('name', $event)"
        />
        <p :id="fid('name-hint')" class="edit-hint">{{ t('meterRegisters.field.nameHint') }}</p>
        <p v-if="problems.name" :id="fid('name') + '-err'" class="iso-field-error">{{ problemText('name') }}</p>
      </div>

      <div class="edit-field">
        <label :for="fid('code')">{{ t('meterRegisters.field.code') }}</label>
        <input
          :id="fid('code')"
          :value="form.code"
          type="text"
          autocomplete="off"
          maxlength="200"
          :disabled="busy"
          :aria-describedby="fid('code-hint')"
          @input="onText('code', $event)"
        />
        <p :id="fid('code-hint')" class="edit-hint">{{ t('meterRegisters.field.codeHint') }}</p>
      </div>

      <div class="edit-field">
        <label :for="fid('kind')">{{ t('meterRegisters.field.kind') }}</label>
        <select :id="fid('kind')" :value="form.kind" :disabled="busy" :aria-describedby="fid('kind-hint')" @change="onKind">
          <option v-for="k in REGISTER_KINDS" :key="k" :value="k">{{ t(kindKey(k)) }}</option>
        </select>
        <p :id="fid('kind-hint')" class="edit-hint">{{ t('meterRegisters.field.kindHint') }}</p>
      </div>

      <div class="edit-field reg-edit-target">
        <span :id="fid('row-label')" class="reg-edit-label">{{ t('meterRegisters.field.row') }}</span>
        <div class="reg-target-row">
          <output :id="fid('row-value')" class="reg-target-value mreg-row-value" :class="{ muted: !form.row }" :aria-labelledby="fid('row-label')">{{ rowText }}</output>
          <button
            :id="fid('row')"
            type="button"
            class="btn btn-secondary btn-sm mreg-row-pick"
            :disabled="busy"
            :aria-describedby="fid('row-label') + ' ' + fid('row-value')"
            @click="picking = true"
          >
            {{ form.row ? t('registerEdit.target.change') : t('registerEdit.target.choose') }}
          </button>
          <button
            v-if="form.row"
            type="button"
            class="btn btn-secondary btn-sm is-danger"
            :disabled="busy"
            :aria-label="t('registerEdit.target.clearLabel', { name: t('meterRegisters.field.row') })"
            @click="set('row', null)"
          >
            {{ t('registerEdit.target.clear') }}
          </button>
        </div>
      </div>

      <div class="edit-field">
        <label class="reg-check mreg-counts">
          <input type="checkbox" :checked="form.countsToConsumption" :disabled="busy" :aria-describedby="fid('counts-hint')" @change="onCounts" />
          {{ t('meterRegisters.field.counts') }}
        </label>
        <p :id="fid('counts-hint')" class="edit-hint">{{ t('meterRegisters.field.countsHint') }}</p>
      </div>

      <div class="edit-field">
        <label :for="fid('decimals')">{{ t('meterRegisters.field.decimals') }}</label>
        <input
          :id="fid('decimals')"
          :value="form.decimals"
          type="text"
          inputmode="numeric"
          autocomplete="off"
          :placeholder="t('meterRegisters.field.decimalsPlaceholder')"
          :disabled="busy"
          :aria-invalid="problems.decimals ? 'true' : undefined"
          :aria-describedby="describedBy('decimals', fid('decimals-hint'))"
          @input="onText('decimals', $event)"
        />
        <p :id="fid('decimals-hint')" class="edit-hint">{{ t('meterRegisters.field.decimalsHint', { max: REGISTER_DECIMALS_MAX }) }}</p>
        <p v-if="problems.decimals" :id="fid('decimals') + '-err'" class="iso-field-error">{{ problemText('decimals') }}</p>
      </div>

      <div class="edit-field iso-edit-wide">
        <label :for="fid('remarks')">{{ t('meterRegisters.field.remarks') }}</label>
        <textarea :id="fid('remarks')" :value="form.remarks" maxlength="20000" :disabled="busy" @input="onText('remarks', $event)" />
      </div>

      <div v-if="messages.length" :id="uid + '-messages'" class="alert alert-error iso-messages" role="alert">
        <strong>{{ t('registerEdit.invalidTitle') }}</strong>
        <ul class="edit-warnings">
          <li v-for="(m, i) in messages" :key="i">{{ m }}</li>
        </ul>
      </div>
      <div v-if="conflict" class="alert alert-error reg-conflict" role="alert">
        <strong>{{ t('registerEdit.conflict.title') }}</strong>
        <p>{{ t('meterRegisters.conflict') }}</p>
        <div class="edit-actions">
          <button type="button" class="btn btn-secondary reg-conflict-reload" @click="reloadFromConflict">{{ t('registerEdit.conflict.reload') }}</button>
          <button type="button" class="btn btn-secondary reg-conflict-keep" @click="keepEditing">{{ t('registerEdit.conflict.keep') }}</button>
        </div>
      </div>
      <p v-if="info" class="muted iso-edit-info" role="status">{{ info }}</p>
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
    </form>
    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="requestClose">{{ t('edit.cancel') }}</button>
      <button type="submit" class="btn btn-primary edit-submit" :form="uid + '-form'" :disabled="!canSubmit">
        {{ busy ? t('edit.saving') : editing ? t('edit.save') : t('registerEdit.create') }}
      </button>
    </template>
  </EditDialog>

  <RowPickerDialog v-if="picking" single :present="[]" :title="t('meterRegisters.field.rowPick')" @close="picking = false" @add="picked" />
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
