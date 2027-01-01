<!-- SPDX-License-Identifier: GPL-3.0-only · Copyright (C) 2026 Sun and Charge Germany GmbH -->
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatDateTime, formatNumber } from '../../analysis/format'
import { tableColumns, type ChartView, type RowView } from '../../analysis/model'
import { difference, rangeStats, rowStats, shownRange, type ValueStats } from '../../analysis/quickValues'
import { readableExpression, viewRowRefs } from '../../analysis/formulas'
import { rowOffersBand } from '../../analysis/expected'
import { stateText, type OptionContext } from '../../analysis/options'
import { estimatedShareText } from '../../analysis/marks'
import '../../styles/marks.css'
import '../../styles/tableCalc.css'

/*
 * `bandable`: the chart offers the expected band per row; `banded`: row keys whose band is switched on.
 * Item 04 C: calculated columns are listed after the rows (mark "ƒ"); count, first and last value and last − first;
 * `zoom`: the zoomed time range of the chart, the statistics are then those of that range.
 */
const props = defineProps<{ chart: ChartView; ctx: OptionContext; bandable?: boolean; banded?: readonly string[]; zoom?: { from: number; to: number } | null }>()
/* E1: note / manual value for a row (the view opens the dialog); expected band on / off; item 04 C: whole period again */
const emit = defineEmits<{ addNote: [row: RowView]; entry: [row: RowView]; band: [row: RowView]; resetZoom: [] }>()
const canBand = (row: RowView) => props.bandable === true && rowOffersBand(row)
const hasActions = computed(() => props.chart.rows.some((r) => r.canEnter || (r.canAddNote && props.chart.kind === 'xy') || canBand(r)))
const { t, locale } = useI18n()

const lines = computed(() => tableColumns(props.chart))
const stats = computed(() => {
  const map = new Map<string, ValueStats>()
  for (const row of lines.value) map.set(row.key, props.zoom ? rangeStats(row, props.zoom.from, props.zoom.to) : rowStats(row))
  return map
})
const st = (row: RowView) => stats.value.get(row.key)!
const hasSum = computed(() => lines.value.some((r) => r.stats?.sum != null))
const fmt = (row: RowView, v: number | null | undefined) => formatNumber(v, locale.value, row.decimals)
const count = (row: RowView) => formatNumber(st(row).count, locale.value, { min: 0, max: 0 })
const at = (ts: number | null) => (ts != null ? t('tableCalc.stats.at', { time: formatDateTime(ts, locale.value) }) : undefined)
const refs = computed(() => viewRowRefs(props.chart.rows))
const formulaTitle = (row: RowView) => t('tableCalc.calculatedTitle', { expression: readableExpression(row.formula?.expression ?? '', refs.value) })
const zoomText = computed(() => {
  if (!props.zoom) return ''
  const shown = shownRange(lines.value, props.zoom)
  return t('tableCalc.zoom.hint', { from: formatDateTime(shown.from, locale.value), to: formatDateTime(shown.to, locale.value) })
})
const valueCols = computed(() => (hasSum.value ? 8 : 7))
/** R12: "davon geschätzt 23 %" of rows with estimated values */
const estShare = (row: RowView) => (row.state === 'OK' ? estimatedShareText(row.stats?.est, locale.value, t) : null)
</script>

<template>
  <p v-if="zoom" class="zoom-hint" role="status">
    <span>{{ zoomText }}</span>
    <button type="button" class="btn-link zoom-reset" @click="emit('resetZoom')">{{ t('tableCalc.zoom.reset') }}</button>
  </p>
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
          <th scope="col">{{ t('tableCalc.stats.count') }}</th>
          <th scope="col">{{ t('tableCalc.stats.first') }}</th>
          <th scope="col">{{ t('tableCalc.stats.last') }}</th>
          <th scope="col">{{ t('tableCalc.stats.diff') }}</th>
          <th scope="col" class="unit">{{ t('analysis.summary.unit') }}</th>
          <th v-if="hasActions" scope="col" class="actions"><span class="visually-hidden">{{ t('alarmEdit.actions') }}</span></th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in lines" :key="row.key" :class="{ off: row.state !== 'OK', formula: !!row.formula }">
          <th scope="row" class="name">
            <span class="swatch" :style="{ background: row.state === 'OK' ? row.color : 'var(--line)' }" aria-hidden="true" />
            <span v-if="row.formula" class="fx-badge" :title="formulaTitle(row)"
              ><span aria-hidden="true">{{ t('tableCalc.badge') }}</span><span class="visually-hidden">{{ formulaTitle(row) }}</span></span
            >{{ row.name }}
            <span v-if="estShare(row)" class="est-share">{{ estShare(row) }}</span>
          </th>
          <template v-if="row.state === 'OK'">
            <td>{{ fmt(row, st(row).min) }}</td>
            <td>{{ fmt(row, st(row).max) }}</td>
            <td>{{ fmt(row, st(row).avg) }}</td>
            <td v-if="hasSum">{{ fmt(row, st(row).sum) }}</td>
            <td class="count">{{ count(row) }}</td>
            <td class="first" :title="at(st(row).firstTs)">{{ fmt(row, st(row).first) }}</td>
            <td class="last" :title="at(st(row).lastTs)">{{ fmt(row, st(row).last) }}</td>
            <td class="diff">{{ fmt(row, difference(st(row))) }}</td>
          </template>
          <td v-else :colspan="valueCols" class="state" :class="{ error: row.state === 'ERROR' }">{{ stateText(row, ctx) }}</td>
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
  font-size: var(--font-sm);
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
  font-size: var(--font-xs);
  color: var(--text-muted);
  border-bottom-color: var(--text);
}

th.name {
  text-align: left;
  font-weight: 600;
  white-space: normal;
  min-width: 9rem;
}

.unit {
  text-align: left;
  color: var(--text-muted);
}

.swatch {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: var(--radius-sm);
  margin-right: 0.45rem;
  vertical-align: baseline;
}

tr.formula th.name {
  font-weight: 500;
}

tr.off th.name {
  color: var(--text-muted);
  font-weight: 400;
}

td.state {
  text-align: left;
  color: var(--text-muted);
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
  font-size: var(--font-xs);
  font-weight: 600;
  color: var(--text);
  padding: 0.15rem 0.45rem;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  cursor: pointer;
}

.act:hover {
  border-color: var(--text);
}

.act.on {
  color: var(--surface);
  background: var(--brand);
  border-color: var(--text);
}

.act:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 1px;
}

tbody tr:last-child th,
tbody tr:last-child td {
  border-bottom: none;
}
</style>
