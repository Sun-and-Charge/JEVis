<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { configForm, configJson, type ConfigForm, type DeltaForm, type GapEntryForm, type LimitsForm, type MinMaxForm } from '../../admin/cleanData'
import GapFillingEditor from './GapFillingEditor.vue'

/*
 * Structured editor of a clean data JSON configuration (E10.3): limits (min / max of steps 1 and 2 in the unit of
 * "Value"), gap filling (the entries) and delta (min / max in percent and one gap filling entry). The value stays the
 * Control Center's JSON text (`text`): every change writes the whole text again, with all other keys unchanged. The
 * typed texts are kept while the text is the one this editor wrote (so "12," stays while typing).
 */

const props = withDefaults(defineProps<{ schema: string; text: string; disabled?: boolean; unit?: string | null; inputId?: string; describedBy?: string; labelledBy?: string }>(), {
  disabled: false,
  unit: null,
  inputId: undefined,
  describedBy: undefined,
  labelledBy: undefined,
})
const emit = defineEmits<{ 'update:text': [text: string] }>()

const { t, locale } = useI18n()
const uid = props.inputId ?? `clean-${Math.random().toString(36).slice(2, 9)}`
const id = (s: string) => `${uid}${s ? '-' + s : ''}`

const names = { step: (n: number) => t('objects.clean.stepName', { n }) }
const form = shallowRef<ConfigForm | null>(configForm(props.schema, props.text, locale.value, names))
let written: string | null = null

watch(
  () => props.text,
  (text) => {
    if (text === written) return
    written = null
    form.value = configForm(props.schema, text, locale.value, names)
  },
)

function write(next: ConfigForm) {
  form.value = next
  written = JSON.stringify(configJson(next, locale.value), null, 2)
  emit('update:text', written)
}

const limits = () => form.value as LimitsForm
const delta = () => form.value as DeltaForm

function setStep(index: 0 | 1, change: Partial<MinMaxForm>) {
  const f = limits()
  const steps = f.steps.map((s, i) => (i === index ? { ...s, ...change } : s)) as LimitsForm['steps']
  write({ ...f, steps })
}

function setGap(entries: GapEntryForm[]) {
  write({ schema: 'gapFilling', entries })
}

function setDelta(change: Partial<DeltaForm>) {
  write({ ...delta(), ...change })
}

const unitSuffix = computed(() => (props.unit ? ` (${props.unit})` : ''))
</script>

<template>
  <div v-if="form" class="obj-clean" role="group" :aria-labelledby="labelledBy" :aria-describedby="describedBy">
    <!-- limits: steps 1 and 2 -->
    <template v-if="form.schema === 'limits'">
      <p class="edit-hint">{{ t('objects.clean.limitsHint') }}</p>
      <div v-for="(s, i) in form.steps" :key="i" class="obj-clean-step" role="group" :aria-labelledby="id('st' + i)">
        <span :id="id('st' + i)" class="obj-sub-label">{{ t('objects.clean.limitStep' + (i + 1)) }}</span>
        <div class="obj-clean-grid">
          <span class="edit-field">
            <label :for="i === 0 ? id('') : id('min' + i)">{{ t('objects.clean.min') }}{{ unitSuffix }}</label>
            <input
              :id="i === 0 ? id('') : id('min' + i)"
              type="text"
              inputmode="decimal"
              :value="s.min"
              :readonly="disabled"
              @input="setStep(i as 0 | 1, { min: ($event.target as HTMLInputElement).value })"
            />
          </span>
          <span class="edit-field">
            <label :for="id('max' + i)">{{ t('objects.clean.max') }}{{ unitSuffix }}</label>
            <input :id="id('max' + i)" type="text" inputmode="decimal" :value="s.max" :readonly="disabled" @input="setStep(i as 0 | 1, { max: ($event.target as HTMLInputElement).value })" />
          </span>
        </div>
      </div>
    </template>

    <!-- gap filling: the entries -->
    <template v-else-if="form.schema === 'gapFilling'">
      <p class="edit-hint">{{ t('objects.clean.gapHint') }}</p>
      <GapFillingEditor :entries="form.entries" :disabled="disabled" @update:entries="setGap" />
    </template>

    <!-- delta: min / max in percent and the substitute -->
    <template v-else-if="form.schema === 'delta'">
      <p class="edit-hint">{{ t('objects.clean.deltaHint') }}</p>
      <div class="obj-clean-grid">
        <span class="edit-field">
          <label :for="id('')">{{ t('objects.clean.deltaMin') }}</label>
          <input :id="id('')" type="text" inputmode="decimal" :value="form.min" :readonly="disabled" @input="setDelta({ min: ($event.target as HTMLInputElement).value })" />
        </span>
        <span class="edit-field">
          <label :for="id('dmax')">{{ t('objects.clean.deltaMax') }}</label>
          <input :id="id('dmax')" type="text" inputmode="decimal" :value="form.max" :readonly="disabled" @input="setDelta({ max: ($event.target as HTMLInputElement).value })" />
        </span>
      </div>
      <GapFillingEditor :entries="[form.maxConfig]" :disabled="disabled" fixed :label="t('objects.clean.deltaSubstitute')" @update:entries="setDelta({ maxConfig: $event[0] })" />
    </template>
  </div>
</template>
