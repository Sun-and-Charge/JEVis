<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
/* Aggregation choice: the fixed steps plus "Eigenes Intervall …" with amount and unit (item 04 B). The value is the
   step name or the ISO duration of the free interval (analysis/interval.ts). */
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { FREE_UNITS, MAX_AMOUNT, freeIntervalFrom, freeIntervalText, parseFreeInterval, type FreeUnit } from '../../analysis/interval'

const FREE = '__free'

const props = defineProps<{
  id: string
  value: string | null | undefined
  options: readonly string[]
  optionLabel: (value: string) => string
  selectClass?: string
}>()
const emit = defineEmits<{ update: [value: string] }>()
const { t } = useI18n()

const free = computed(() => parseFreeInterval(props.value))
/* a stored value that is neither in the list nor a free interval stays selectable (e.g. MINUTELY) */
const extra = computed(() => (props.value && !free.value && !props.options.includes(props.value) ? props.value : null))
const selected = computed(() => (free.value ? FREE : (props.value ?? '')))

function onSelect(value: string) {
  if (value === FREE) emit('update', freeIntervalText(freeIntervalFrom(props.value)))
  else emit('update', value)
}

function onAmount(text: string) {
  const amount = Number(text)
  if (!free.value || !Number.isFinite(amount) || amount < 1) return
  emit('update', freeIntervalText({ amount, unit: free.value.unit }))
}

function onUnit(unit: string) {
  if (!free.value) return
  emit('update', freeIntervalText({ amount: free.value.amount, unit: unit as FreeUnit }))
}
</script>

<template>
  <div class="agg-select">
    <select :id="id" :value="selected" :class="selectClass" @change="onSelect(($event.target as HTMLSelectElement).value)">
      <option v-if="extra" :value="extra">{{ optionLabel(extra) }}</option>
      <option v-for="o in options" :key="o" :value="o">{{ optionLabel(o) }}</option>
      <option :value="FREE">{{ t('analysis.freeInterval.option') }}</option>
    </select>
    <div v-if="free" class="agg-free" :title="t('analysis.freeInterval.hint')">
      <input
        :id="id + '-amount'"
        class="agg-amount"
        type="number"
        min="1"
        :max="MAX_AMOUNT"
        step="1"
        :value="free.amount"
        :aria-label="t('analysis.freeInterval.amount')"
        @change="onAmount(($event.target as HTMLInputElement).value)"
      />
      <select :id="id + '-unit'" class="agg-unit" :value="free.unit" :aria-label="t('analysis.freeInterval.unit')" @change="onUnit(($event.target as HTMLSelectElement).value)">
        <option v-for="u in FREE_UNITS" :key="u" :value="u">{{ t(`analysis.freeInterval.units.${u}`) }}</option>
      </select>
    </div>
  </div>
</template>

<style scoped>
.agg-select {
  display: flex;
  flex-wrap: wrap;
  gap: 0.35rem;
  align-items: center;
}

.agg-free {
  display: flex;
  gap: 0.35rem;
}

.agg-amount {
  width: 4.5rem;
}

select,
input {
  font: inherit;
  font-size: var(--font-base);
  color: var(--text);
  height: 2.25rem;
  padding: 0 0.5rem;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-md);
  background: var(--surface);
  max-width: 100%;
}
</style>
