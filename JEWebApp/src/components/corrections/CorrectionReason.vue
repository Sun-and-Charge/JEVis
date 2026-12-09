<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { REASON_MAX, reasonProblem } from '../../corrections/corrections'
import '../../styles/corrections.css'

/*
 * R11: the required field "Grund der Korrektur" wherever an existing value is overwritten or deleted. The caller
 * disables its confirm button while the reason is empty (`reasonOk`); a too long text or control characters are
 * shown here.
 */

const props = withDefaults(defineProps<{ modelValue: string; disabled?: boolean; max?: number; label?: string; placeholder?: string }>(), { max: REASON_MAX })
const emit = defineEmits<{ 'update:modelValue': [value: string] }>()
const { t } = useI18n()
const uid = `corr-reason-${Math.random().toString(36).slice(2, 9)}`

/* only the problems a user can fix while typing; "required" is shown by the disabled button and the hint */
const problem = computed(() => {
  const p = reasonProblem(props.modelValue, props.max)
  return p && p !== 'required' ? t('corrections.reason.' + p, { max: props.max }) : null
})
</script>

<template>
  <div class="edit-field corr-reason">
    <label :for="uid">{{ label ?? t('corrections.reason.label') }} <span class="corr-required" aria-hidden="true">*</span></label>
    <textarea
      :id="uid"
      :value="modelValue"
      rows="2"
      :maxlength="max"
      required
      aria-required="true"
      :placeholder="placeholder ?? t('corrections.reason.placeholder')"
      :disabled="disabled"
      :aria-invalid="problem ? 'true' : undefined"
      :aria-describedby="uid + '-hint'"
      @input="emit('update:modelValue', ($event.target as HTMLTextAreaElement).value)"
    ></textarea>
    <p :id="uid + '-hint'" class="edit-hint">{{ t('corrections.reason.hint') }}</p>
    <p v-if="problem" class="iso-field-error" role="alert">{{ problem }}</p>
  </div>
</template>
