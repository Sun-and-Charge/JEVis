<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ExportPresetInfo } from '../../api/exports'
import { matchingPreset, presetAllowed, presetSelection, togglePart, type PartChoice } from '../../admin/exports'

/*
 * The parts of an export (tender point 16), each with its description from the server (GET /web/exports/parts) and
 * the presets as buttons ("Übergabepaket" selects all parts). Parts only for site managers and Sys Admins stay
 * visible but locked, with a hint, when the user does not manage the scope.
 */

const props = defineProps<{
  parts: PartChoice[]
  presets: ExportPresetInfo[]
  modelValue: string[]
  canManage: boolean
  idPrefix: string
  disabled?: boolean
  invalid?: boolean
}>()
const emit = defineEmits<{ 'update:modelValue': [value: string[]] }>()
const { t } = useI18n()

const current = computed(() => matchingPreset(props.modelValue, props.presets))

function toggle(id: string, on: boolean) {
  emit('update:modelValue', togglePart(props.modelValue, id, on, props.parts))
}

function choose(preset: ExportPresetInfo) {
  emit('update:modelValue', presetSelection(preset, props.parts))
}
</script>

<template>
  <fieldset class="exp-parts" :aria-invalid="invalid ? 'true' : undefined" :aria-describedby="invalid ? idPrefix + '-parts-error' : undefined">
    <legend>{{ t('exports.parts.title') }}<span class="iso-req" aria-hidden="true"> *</span></legend>
    <div class="exp-presets" role="group" :aria-label="t('exports.parts.presets')">
      <button
        v-for="p in presets"
        :key="p.id"
        type="button"
        class="btn btn-secondary btn-sm exp-preset"
        :data-preset="p.id"
        :aria-pressed="current === p.id ? 'true' : 'false'"
        :disabled="disabled || !presetAllowed(p, canManage)"
        :title="p.description + (presetAllowed(p, canManage) ? '' : ' – ' + t('exports.parts.managerOnly'))"
        @click="choose(p)"
      >
        {{ p.name }}
      </button>
      <button type="button" class="btn btn-secondary btn-sm" data-preset="none" :disabled="disabled || !modelValue.length" @click="emit('update:modelValue', [])">
        {{ t('exports.parts.none') }}
      </button>
    </div>
    <ul class="exp-part-list">
      <li v-for="p in parts" :key="p.id" class="exp-part" :class="{ 'is-locked': p.locked }" :data-part="p.id">
        <input
          :id="idPrefix + '-part-' + p.id"
          type="checkbox"
          :checked="modelValue.includes(p.id)"
          :disabled="disabled || (p.locked && !modelValue.includes(p.id))"
          :aria-describedby="idPrefix + '-desc-' + p.id"
          @change="toggle(p.id, ($event.target as HTMLInputElement).checked)"
        />
        <label class="exp-part-name" :for="idPrefix + '-part-' + p.id">{{ p.name }}</label>
        <span :id="idPrefix + '-desc-' + p.id" class="exp-part-desc">
          {{ p.description }}
          <template v-if="p.locked"> {{ t('exports.parts.managerOnly') }}</template>
        </span>
        <span v-if="p.period || p.aggregation || p.needsManager" class="exp-part-tags">
          <span v-if="p.period" class="mod-badge">{{ t('exports.parts.tagPeriod') }}</span>
          <span v-if="p.aggregation" class="mod-badge">{{ t('exports.parts.tagAggregation') }}</span>
          <span v-if="p.needsManager" class="mod-badge">{{ t('exports.parts.tagManager') }}</span>
        </span>
      </li>
    </ul>
    <p v-if="invalid" :id="idPrefix + '-parts-error'" class="iso-field-error">{{ t('exports.problem.parts') }}</p>
  </fieldset>
</template>
