<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { BIND_TO, GAP_TYPES, MAX_GAP_ENTRIES, newGapEntry, REFERENCE_PERIODS, REFERENCE_TYPES, withGapType, type GapEntryForm } from '../../admin/cleanData'

/*
 * Gap filling entries (E10.3, JsonGapFillingConfig as the Control Center's GapFillingEditor): per entry the type
 * (without REGRESSION), the boundary in seconds (stored in ms), the default value (DEFAULT_VALUE only) and the
 * reference period, its count and the binding (MINIMUM, MAXIMUM, MEDIAN, AVERAGE, DELETE). Up to six entries; with
 * `fixed` exactly the given entries (the delta configuration's one entry).
 */

const props = withDefaults(defineProps<{ entries: GapEntryForm[]; disabled?: boolean; fixed?: boolean; label?: string | null }>(), {
  disabled: false,
  fixed: false,
  label: null,
})
const emit = defineEmits<{ 'update:entries': [entries: GapEntryForm[]] }>()

const { t, te, locale } = useI18n()
const uid = `gap-${Math.random().toString(36).slice(2, 9)}`
const id = (i: number, s: string) => `${uid}-${i}-${s}`

const canAdd = computed(() => !props.fixed && !props.disabled && props.entries.length < MAX_GAP_ENTRIES)

function typeLabel(type: string): string {
  return te('objects.clean.gapType.' + type) ? t('objects.clean.gapType.' + type) : type
}

function set(index: number, change: Partial<GapEntryForm>) {
  emit(
    'update:entries',
    props.entries.map((e, i) => (i === index ? { ...e, ...change } : e)),
  )
}

function setType(index: number, type: string) {
  emit(
    'update:entries',
    props.entries.map((e, i) => (i === index ? withGapType(e, type) : e)),
  )
}

function add() {
  if (!canAdd.value) return
  emit('update:entries', [...props.entries, newGapEntry(t('objects.clean.stepName', { n: props.entries.length + 1 }), locale.value)])
}

function remove(index: number) {
  emit(
    'update:entries',
    props.entries.filter((_, i) => i !== index),
  )
}

const entryName = (e: GapEntryForm, i: number) => (typeof e.raw.name === 'string' && e.raw.name.trim() ? e.raw.name : t('objects.clean.stepName', { n: i + 1 }))
</script>

<template>
  <div class="obj-gap">
    <fieldset v-for="(e, i) in entries" :key="i" class="obj-gap-entry">
      <legend>{{ fixed && label ? label : entryName(e, i) }}</legend>
      <div class="obj-clean-grid">
        <span class="edit-field">
          <label :for="id(i, 'type')">{{ t('objects.clean.type') }}</label>
          <select :id="id(i, 'type')" :value="e.type" :disabled="disabled" @change="setType(i, ($event.target as HTMLSelectElement).value)">
            <option v-if="!GAP_TYPES.includes(e.type)" :value="e.type">{{ e.type ? t('objects.clean.unsupportedType', { type: e.type }) : '–' }}</option>
            <option v-for="g in GAP_TYPES" :key="g" :value="g">{{ typeLabel(g) }}</option>
          </select>
        </span>
        <span class="edit-field">
          <label :for="id(i, 'boundary')">{{ t('objects.clean.boundary') }}</label>
          <input
            :id="id(i, 'boundary')"
            type="text"
            inputmode="decimal"
            :value="e.boundary"
            :readonly="disabled"
            :aria-describedby="id(i, 'bh')"
            @input="set(i, { boundary: ($event.target as HTMLInputElement).value })"
          />
          <span :id="id(i, 'bh')" class="edit-hint">{{ t('objects.clean.boundaryHint') }}</span>
        </span>
        <span v-if="e.type === 'DEFAULT_VALUE'" class="edit-field">
          <label :for="id(i, 'default')">{{ t('objects.clean.defaultValue') }}</label>
          <input :id="id(i, 'default')" type="text" inputmode="decimal" :value="e.defaultvalue" :readonly="disabled" @input="set(i, { defaultvalue: ($event.target as HTMLInputElement).value })" />
        </span>
        <template v-if="REFERENCE_TYPES.includes(e.type)">
          <span class="edit-field">
            <label :for="id(i, 'period')">{{ t('objects.clean.referencePeriod') }}</label>
            <select :id="id(i, 'period')" :value="e.referenceperiod" :disabled="disabled" @change="set(i, { referenceperiod: ($event.target as HTMLSelectElement).value })">
              <option v-if="!REFERENCE_PERIODS.includes(e.referenceperiod)" :value="e.referenceperiod">{{ e.referenceperiod || '–' }}</option>
              <option v-for="p in REFERENCE_PERIODS" :key="p" :value="p">{{ t('objects.clean.period.' + p) }}</option>
            </select>
          </span>
          <span class="edit-field">
            <label :for="id(i, 'count')">{{ t('objects.clean.referenceCount') }}</label>
            <select :id="id(i, 'count')" :value="e.referenceperiodcount" :disabled="disabled" @change="set(i, { referenceperiodcount: ($event.target as HTMLSelectElement).value })">
              <option v-if="!['1', '2', '3', '4', '5', '6'].includes(e.referenceperiodcount)" :value="e.referenceperiodcount">{{ e.referenceperiodcount || '–' }}</option>
              <option v-for="n in 6" :key="n" :value="String(n)">{{ n }}</option>
            </select>
          </span>
          <span class="edit-field">
            <label :for="id(i, 'bind')">{{ t('objects.clean.bindTo') }}</label>
            <select :id="id(i, 'bind')" :value="e.bindtospecific" :disabled="disabled" @change="set(i, { bindtospecific: ($event.target as HTMLSelectElement).value })">
              <option v-if="!BIND_TO.includes(e.bindtospecific)" :value="e.bindtospecific">{{ e.bindtospecific || '–' }}</option>
              <option v-for="b in BIND_TO" :key="b" :value="b">{{ t('objects.clean.bind.' + b) }}</option>
            </select>
          </span>
        </template>
      </div>
      <button v-if="!fixed && !disabled" type="button" class="btn btn-secondary btn-sm" :aria-label="t('objects.clean.removeEntryNamed', { name: entryName(e, i) })" @click="remove(i)">
        {{ t('objects.clean.removeEntry') }}
      </button>
    </fieldset>
    <p v-if="!entries.length" class="muted">{{ t('objects.clean.noEntries') }}</p>
    <p v-if="!fixed && !disabled" class="obj-inline">
      <button type="button" class="btn btn-secondary btn-sm" :disabled="!canAdd" @click="add">{{ t('objects.clean.addEntry') }}</button>
      <span v-if="entries.length >= MAX_GAP_ENTRIES" class="edit-hint">{{ t('objects.clean.maxEntries', { max: MAX_GAP_ENTRIES }) }}</span>
    </p>
  </div>
</template>
