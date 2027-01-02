<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ControlPoint } from '../../api/operation'
import { limitsText, parseNumberInput, valueProblem, valueProblemText, valueText } from '../../operation/operation'
import EditDialog from '../edit/EditDialog.vue'

/*
 * Tender point 14: "Wert von <alt> auf <neu> setzen?" with an optional reason before a command is sent. Without
 * `value` (dashboard Value Editor) the dialog asks for the new number first; the server checks the value again.
 */

const props = defineProps<{ point: ControlPoint; value?: number | boolean | null; old: number | boolean | null; busy?: boolean; error?: string | null }>()
const emit = defineEmits<{ confirm: [payload: { value: number | boolean; reason: string }]; cancel: [] }>()
const { t, locale } = useI18n()
const uid = `op-dlg-${Math.random().toString(36).slice(2, 9)}`

const entry = computed(() => props.value == null)
const typed = ref(props.old != null && typeof props.old === 'number' ? String(props.old).replace('.', locale.value === 'de' ? ',' : '.') : '')
const reason = ref('')
const parsed = computed(() => (entry.value ? parseNumberInput(typed.value) : null))
const chosen = computed<number | boolean | null>(() => (entry.value ? parsed.value : (props.value ?? null)))
const problem = computed(() => {
  if (!entry.value || props.point.valueType === 'BOOLEAN') return null
  if (typed.value.trim() === '') return null
  const p = valueProblem(props.point, parsed.value)
  return p ? valueProblemText(p, t, locale.value) : null
})
const limits = computed(() => limitsText(props.point, t, locale.value))
const show = (v: unknown) => valueText(props.point, v, locale.value)
const question = computed(() => t('operation.confirm.question', { old: show(props.old), new: chosen.value == null ? '…' : show(chosen.value) }))
const ok = computed(() => chosen.value != null && !problem.value)

function confirm() {
  if (!ok.value || props.busy) return
  emit('confirm', { value: chosen.value as number | boolean, reason: reason.value.trim() })
}
</script>

<template>
  <EditDialog :title="t('operation.confirm.title', { name: point.name })" :busy="busy" :described-by="uid + '-q'" @close="emit('cancel')">
    <form class="op-dialog" @submit.prevent="confirm">
      <template v-if="entry">
        <label :for="uid + '-value'" class="op-label">{{ t('operation.confirm.newValue') }}<template v-if="point.unit"> ({{ point.unit }})</template></label>
        <input :id="uid + '-value'" v-model="typed" type="text" inputmode="decimal" autocomplete="off" autofocus :aria-invalid="!!problem" :aria-describedby="uid + '-limits ' + uid + '-problem'" />
        <p :id="uid + '-limits'" class="edit-hint">{{ limits }}</p>
        <p :id="uid + '-problem'" class="iso-field-error" role="status">{{ problem }}</p>
      </template>
      <p :id="uid + '-q'" class="edit-message op-question">{{ question }}</p>
      <label :for="uid + '-reason'" class="op-label">{{ t('operation.confirm.reason') }}</label>
      <input :id="uid + '-reason'" v-model="reason" type="text" maxlength="500" autocomplete="off" :placeholder="t('operation.confirm.reasonPlaceholder')" />
      <p v-if="error" class="alert alert-error edit-error" role="alert">{{ error }}</p>
      <button type="submit" class="visually-hidden" tabindex="-1" aria-hidden="true">{{ t('operation.set') }}</button>
    </form>
    <template #footer>
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="emit('cancel')">{{ t('edit.cancel') }}</button>
      <button type="button" class="btn btn-primary edit-submit op-confirm" :disabled="busy || !ok" :autofocus="!entry" @click="confirm">
        {{ busy ? t('operation.sending') : t('operation.set') }}
      </button>
    </template>
  </EditDialog>
</template>
