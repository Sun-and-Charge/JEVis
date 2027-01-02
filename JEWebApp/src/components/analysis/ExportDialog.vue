<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ChartView } from '../../analysis/model'
import type { ExportOptions } from '../../analysis/tableExport'
import EditDialog from '../edit/EditDialog.vue'

/*
 * Export dialog of a chart (item 04 C): format CSV or XLSX and the content – values (always), calculated columns
 * (default on), sums, statistics, notes. The chart builds and downloads the file.
 */

const props = defineProps<{ chart: ChartView; format?: 'csv' | 'xlsx' }>()
const emit = defineEmits<{ close: []; export: [format: 'csv' | 'xlsx', options: ExportOptions] }>()
const { t } = useI18n()

const uid = `exp-${Math.random().toString(36).slice(2, 9)}`
const format = ref<'csv' | 'xlsx'>(props.format ?? 'xlsx')
const hasFormulas = computed(() => !!props.chart.formulas?.length)
const hasNotes = computed(() => props.chart.rows.some((r) => r.readable && r.samples.some((s) => s[2])))
const options = ref<ExportOptions>({
  formulas: true,
  sums: !!(props.chart.showRowSums || props.chart.showColumnSums),
  statistics: false,
  notes: false,
})

function submit() {
  emit('export', format.value, { ...options.value, formulas: hasFormulas.value && options.value.formulas })
}
</script>

<template>
  <EditDialog :title="t('tableCalc.export.title')" @close="emit('close')">
    <form :id="uid + '-form'" class="export-form" novalidate @submit.prevent="submit">
      <p class="export-chart">{{ chart.name }}</p>
      <fieldset class="export-group">
        <legend>{{ t('tableCalc.export.format') }}</legend>
        <label class="export-check"><input v-model="format" type="radio" value="xlsx" :name="uid + '-format'" class="export-xlsx" autofocus /> {{ t('tableCalc.export.xlsx') }}</label>
        <label class="export-check"><input v-model="format" type="radio" value="csv" :name="uid + '-format'" class="export-csv" /> {{ t('tableCalc.export.csv') }}</label>
      </fieldset>
      <fieldset class="export-group">
        <legend>{{ t('tableCalc.export.content') }}</legend>
        <label class="export-check"><input type="checkbox" checked disabled /> {{ t('tableCalc.export.values') }}</label>
        <label v-if="hasFormulas" class="export-check"><input v-model="options.formulas" type="checkbox" class="export-formulas" /> {{ t('tableCalc.export.formulas') }}</label>
        <label class="export-check"><input v-model="options.sums" type="checkbox" class="export-sums" /> {{ t('tableCalc.export.sums') }}</label>
        <label class="export-check"><input v-model="options.statistics" type="checkbox" class="export-statistics" /> {{ t('tableCalc.export.statistics') }}</label>
        <label class="export-check" :class="{ muted: !hasNotes }"><input v-model="options.notes" type="checkbox" class="export-notes" /> {{ t('tableCalc.export.notes') }}</label>
      </fieldset>
    </form>
    <template #footer>
      <button type="button" class="btn btn-secondary" @click="emit('close')">{{ t('edit.cancel') }}</button>
      <button type="submit" class="btn btn-primary export-submit" :form="uid + '-form'">{{ t('tableCalc.export.download') }}</button>
    </template>
  </EditDialog>
</template>

<style scoped>
.export-form {
  display: grid;
  gap: 0.75rem;
}

.export-chart {
  margin: 0;
  font-weight: 600;
  overflow-wrap: anywhere;
}

.export-group {
  display: grid;
  gap: 0.35rem;
  margin: 0;
  padding: 0.5rem 0.75rem 0.65rem;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
}

.export-group legend {
  padding: 0 0.25rem;
  font-size: var(--font-xs);
  font-weight: 600;
  color: var(--text-muted);
}

.export-check {
  display: flex;
  align-items: center;
  gap: 0.45rem;
  font-size: var(--font-base);
}

.export-check input:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 1px;
}
</style>
