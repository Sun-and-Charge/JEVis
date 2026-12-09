<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatNumber } from '../../analysis/format'
import type { ChartView, RowView } from '../../analysis/model'
import { rowOffersBand } from '../../analysis/expected'
import { stateText, type OptionContext } from '../../analysis/options'
import { estimatedShareText } from '../../analysis/marks'
import '../../styles/marks.css'

/* `bandable`: the chart offers the expected band per row; `banded`: row keys whose band is switched on */
const props = defineProps<{ chart: ChartView; ctx: OptionContext; bandable?: boolean; banded?: readonly string[] }>()
/* E1: note / manual value for a row (the view opens the dialog); expected band on / off */
const emit = defineEmits<{ addNote: [row: RowView]; entry: [row: RowView]; band: [row: RowView] }>()
const canBand = (row: RowView) => props.bandable === true && rowOffersBand(row)
const hasActions = computed(() => props.chart.rows.some((r) => r.canEnter || (r.canAddNote && props.chart.kind === 'xy') || canBand(r)))
const { t, locale } = useI18n()

const hasSum = computed(() => props.chart.rows.some((r) => r.stats?.sum != null))
/** R12: "davon geschätzt 23 %" of rows with estimated values */
const estShare = (row: RowView) => (row.state === 'OK' ? estimatedShareText(row.stats?.est, locale.value, t) : null)
</script>

<template>
  <div class="scroll">
    <table class="summary">
      <caption class="visually-hidden">{{ t('analysis.summary.caption', { name: chart.name }) }}</caption>
      <thead>
        <tr>
          <th scope="col" class="name">{{ t('analysis.summary.name') }}</th>
          <th scope="col">{{ t('analysis.summary.min') }}</th>
          <th scope="col">{{ t('analysis.summary.max') }}</th>
          <th scope="col">{{ t('analysis.summary.avg') }}</th>
          <th v-if="hasSum" scope="col">{{ t('analysis.summary.sum') }}</th>
          <th scope="col" class="unit">{{ t('analysis.summary.unit') }}</th>
          <th v-if="hasActions" scope="col" class="actions"><span class="visually-hidden">{{ t('alarmEdit.actions') }}</span></th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in chart.rows" :key="row.key" :class="{ off: row.state !== 'OK' }">
          <th scope="row" class="name">
            <span class="swatch" :style="{ background: row.state === 'OK' ? row.color : 'var(--line)' }" aria-hidden="true" />
            {{ row.name }}
            <span v-if="estShare(row)" class="est-share">{{ estShare(row) }}</span>
          </th>
          <template v-if="row.state === 'OK'">
            <td>{{ formatNumber(row.stats?.min, locale, row.decimals) }}</td>
            <td>{{ formatNumber(row.stats?.max, locale, row.decimals) }}</td>
            <td>{{ formatNumber(row.stats?.avg, locale, row.decimals) }}</td>
            <td v-if="hasSum">{{ formatNumber(row.stats?.sum, locale, row.decimals) }}</td>
          </template>
          <td v-else :colspan="hasSum ? 4 : 3" class="state" :class="{ error: row.state === 'ERROR' }">{{ stateText(row, ctx) }}</td>
          <td class="unit">{{ row.unit }}</td>
          <td v-if="hasActions" class="actions">
            <span role="group" class="row-actions" :aria-label="t('noteEdit.actionsFor', { name: row.name })">
              <button v-if="row.canAddNote && chart.kind === 'xy'" type="button" class="act row-note" :aria-label="t('noteEdit.addHere') + ': ' + row.name" @click="emit('addNote', row)">
                {{ t('noteEdit.addHere') }}
              </button>
              <button
                v-if="canBand(row)"
                type="button"
                class="act row-band"
                :class="{ on: banded?.includes(row.key) }"
                :aria-pressed="banded?.includes(row.key) ? 'true' : 'false'"
                :aria-label="t('analysis.band.actionLabel', { name: row.name })"
                :title="t('analysis.band.actionLabel', { name: row.name })"
                @click="emit('band', row)"
              >
                {{ t('analysis.band.action') }}
              </button>
              <button v-if="row.canEnter" type="button" class="act row-entry" :aria-label="t('entry.actionLabel', { name: row.name })" @click="emit('entry', row)">
                {{ t('entry.action') }}
              </button>
            </span>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
</template>

<style scoped>
.scroll {
  overflow-x: auto;
}

.summary {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.85rem;
  font-variant-numeric: tabular-nums;
}

th,
td {
  padding: 0.4rem 0.6rem;
  text-align: right;
  white-space: nowrap;
  border-bottom: 1px solid var(--line);
}

thead th {
  font-weight: 600;
  font-size: 0.75rem;
  color: var(--muted);
  border-bottom-color: var(--blueberry);
}

th.name {
  text-align: left;
  font-weight: 600;
  white-space: normal;
  min-width: 9rem;
}

.unit {
  text-align: left;
  color: var(--muted);
}

.swatch {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 2px;
  margin-right: 0.45rem;
  vertical-align: baseline;
}

tr.off th.name {
  color: var(--muted);
  font-weight: 400;
}

td.state {
  text-align: left;
  color: var(--muted);
  font-style: italic;
  white-space: normal;
}

td.state.error {
  color: var(--error);
  font-style: normal;
}

.actions {
  text-align: right;
  width: 1%;
}

.row-actions {
  display: inline-flex;
  gap: 0.3rem;
}

.act {
  font: inherit;
  font-size: 0.75rem;
  font-weight: 600;
  color: var(--blueberry);
  padding: 0.15rem 0.45rem;
  border: 1px solid var(--line);
  border-radius: var(--radius);
  background: var(--surface);
  cursor: pointer;
}

.act:hover {
  border-color: var(--blueberry);
}

.act.on {
  color: var(--surface);
  background: var(--blueberry);
  border-color: var(--blueberry);
}

.act:focus-visible {
  outline: 3px solid var(--sun);
  outline-offset: 1px;
}

tbody tr:last-child th,
tbody tr:last-child td {
  border-bottom: none;
}
</style>
